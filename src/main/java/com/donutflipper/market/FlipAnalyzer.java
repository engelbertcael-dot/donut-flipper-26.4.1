package com.donutflipper.market;

import com.donutflipper.config.FlipperConfig;
import com.donutflipper.util.PriceFormat;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Evaluates Auction House listings for:
 * 1. Instant /ah -> /sell guaranteed arbitrage profit (0% AH tax, including filled Shulker Boxes!)
 * 2. Profitable /ah flips against Watchlist + auto-learned Market Database
 * 3. Scams (overpriced K/M/B suffix bait & fake renamed items)
 */
public class FlipAnalyzer {
    public enum DealTier {
        SELL_ARB("/SELL", 0x00E5FF),
        SNIPE("SNIPE", 0xF5A623),
        BUY("BUY", 0x10B981),
        FAIR("FAIR", 0x38BDF8),
        OVERPRICED("HIGH", 0xF97316),
        SCAM("SCAM", 0xFF2E4C),
        UNKNOWN("NEW", 0x64748B);

        public final String badge;
        public final int color;

        DealTier(String badge, int color) {
            this.badge = badge;
            this.color = color;
        }

        public boolean isProfitable() {
            return this == SELL_ARB || this == SNIPE || this == BUY;
        }

        public boolean isSlashSell() {
            return this == SELL_ARB;
        }

        public boolean isScam() {
            return this == SCAM;
        }
    }

    public record FlipEvaluation(
            AuctionParser.AuctionListing listing,
            DealTier tier,
            double estimatedUnitValue,
            double estimatedTotalResale,
            double netResaleAfterTax,
            double netProfit,
            double roiPercent,
            double slashSellTotal,
            double slashSellProfit,
            double priceMultiplier,
            String scamReason,
            String sourceLabel,
            boolean watchlistTriggered,
            long evaluatedAtMs
    ) {
        public boolean isBuyRecommended() {
            return tier.isProfitable();
        }

        public boolean isSlashSellProfit() {
            return tier.isSlashSell();
        }

        public boolean isScam() {
            return tier.isScam();
        }
    }

    private final FlipperConfig config;
    private final MarketDatabase database;
    private final SellPriceDatabase sellDatabase;
    private final FlipAlertManager alertManager;

    // Active screen's evaluated slots (slotIndex -> FlipEvaluation)
    private final Map<Integer, FlipEvaluation> currentPageEvals = new HashMap<>();
    // Same-page unit prices grouped by marketKey (used for instant peer scam detection even on first scan!)
    private final Map<String, List<Double>> currentPagePricesByKey = new HashMap<>();
    // Deduplicated session history of profitable flips & /sell arbs (signature -> FlipEvaluation)
    private final Map<String, FlipEvaluation> sessionDeals = new LinkedHashMap<>();
    // Deduplicated session history of detected scams (signature -> FlipEvaluation)
    private final Map<String, FlipEvaluation> sessionScams = new LinkedHashMap<>();

    private int lastPageListingCount = 0;
    private boolean currentlyInAuctionScreen = false;
    private String currentScreenTitle = "";

    public FlipAnalyzer(FlipperConfig config, MarketDatabase database, SellPriceDatabase sellDatabase, FlipAlertManager alertManager) {
        this.config = config;
        this.database = database;
        this.sellDatabase = sellDatabase;
        this.alertManager = alertManager;
    }

    /**
     * Scans open container screens:
     * - If DonutSMP /sell menu is open: auto-learns exact /sell server prices.
     * - If /ah is open: two-pass scan evaluating /sell arbitrage, Watchlist/Market flips, and Scams.
     */
    public void scanContainerScreen(AbstractContainerScreen<?> screen) {
        if (!config.enabled) {
            currentlyInAuctionScreen = false;
            currentPageEvals.clear();
            currentPagePricesByKey.clear();
            lastPageListingCount = 0;
            return;
        }

        // Auto-learn exact DonutSMP /sell prices whenever the player opens /sell!
        if (AuctionParser.isSellMenuScreen(screen)) {
            currentlyInAuctionScreen = false;
            currentPageEvals.clear();
            sellDatabase.learnFromSellScreen(screen, config);
            return;
        }

        if (!AuctionParser.isAuctionScreen(screen, config)) {
            currentlyInAuctionScreen = false;
            currentPageEvals.clear();
            currentPagePricesByKey.clear();
            lastPageListingCount = 0;
            return;
        }

        currentlyInAuctionScreen = true;
        currentScreenTitle = screen.getTitle().getString();
        currentPageEvals.clear();
        currentPagePricesByKey.clear();

        // Pass 1: Parse all AH slots on this page
        List<AuctionParser.AuctionListing> pageListings = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            if (slot.container instanceof Inventory) continue;
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) continue;

            AuctionParser.AuctionListing listing = AuctionParser.parseSlot(slot.index, stack);
            if (listing == null) continue;

            // If AH item tooltip also displays server Worth:/Value: lore, auto-learn it for /sell!
            if (config.autoLearnSellPrices && listing.loreWorthTotal() > 0 && !listing.filledShulker()) {
                sellDatabase.learnUnitPrice(
                        listing.itemId(),
                        listing.displayName(),
                        listing.loreWorthTotal() / listing.count(),
                        "Auto (Lore)",
                        config
                );
            }

            pageListings.add(listing);
            if (!listing.filledShulker()) {
                currentPagePricesByKey
                        .computeIfAbsent(listing.marketKey(), k -> new ArrayList<>())
                        .add(listing.unitPrice());
            }
        }

        // Pass 2: Evaluate each listing with /sell arbitrage + peer prices + market history + watchlist
        for (AuctionParser.AuctionListing listing : pageListings) {
            double peerMedian = computePeerMedian(listing.marketKey(), listing.unitPrice());
            FlipEvaluation eval = evaluateListing(listing, peerMedian);
            database.recordObservation(listing, eval.isScam());

            currentPageEvals.put(listing.slotIndex(), eval);

            if (eval.isScam()) {
                boolean isNewScam = !sessionScams.containsKey(listing.signature());
                sessionScams.put(listing.signature(), eval);
                trimMap(sessionScams, 60);
                if (isNewScam) {
                    alertManager.notifyScam(eval);
                }
            } else if (eval.isBuyRecommended()) {
                boolean isNewDeal = !sessionDeals.containsKey(listing.signature());
                sessionDeals.put(listing.signature(), eval);
                trimMap(sessionDeals, 80);
                if (isNewDeal) {
                    alertManager.notifyDeal(eval);
                }
            }
        }

        lastPageListingCount = pageListings.size();
    }

    public void clearCurrentPage() {
        currentlyInAuctionScreen = false;
        currentPageEvals.clear();
        currentPagePricesByKey.clear();
        lastPageListingCount = 0;
    }

    private double computePeerMedian(String marketKey, double selfUnitPrice) {
        List<Double> prices = currentPagePricesByKey.get(marketKey);
        if (prices == null || prices.size() < 3) {
            return -1;
        }
        List<Double> others = new ArrayList<>(prices.size() - 1);
        boolean removedSelf = false;
        for (double p : prices) {
            if (!removedSelf && Math.abs(p - selfUnitPrice) < 0.001) {
                removedSelf = true;
                continue;
            }
            others.add(p);
        }
        if (others.size() < 2) return -1;
        Collections.sort(others);
        int n = others.size();
        int trim = n >= 5 ? Math.max(1, n / 8) : 0;
        int from = trim;
        int to = n - trim;
        int len = to - from;
        int mid = from + len / 2;
        if (len % 2 == 1) {
            return others.get(mid);
        }
        return (others.get(mid - 1) + others.get(mid)) * 0.5;
    }

    /**
     * Computes guaranteed /sell menu payout for this listing (single item, stack, OR all contents of a filled Shulker Box).
     */
    private double computeSlashSellTotal(AuctionParser.AuctionListing listing, StringBuilder sourceOut) {
        double mult = Math.max(1.0, config.sellMultiplier);

        // 1. Filled Shulker Box: sum /sell value of every stack inside the shulker!
        if (listing.filledShulker() && config.scanShulkerContents) {
            double total = 0.0;
            int sellableStacks = 0;
            for (ItemStack inner : listing.shulkerContents()) {
                String innerId = BuiltInRegistries.ITEM.getKey(inner.getItem()).toString();
                double unit = sellDatabase.getEffectiveUnitPrice(innerId, mult);
                if (unit > 0) {
                    total += unit * inner.getCount();
                    sellableStacks++;
                }
            }
            if (sellableStacks > 0 && total > 0) {
                sourceOut.append("/sell Shulker (" + sellableStacks + " stacks @ " + formatMult(mult) + ")");
                return total;
            }
        }

        // 2. Direct lore Worth:/Value: line on the AH item itself
        if (listing.loreWorthTotal() > 0) {
            double total = config.serverShowsMultipliedWorth
                    ? listing.loreWorthTotal()
                    : (listing.loreWorthTotal() * mult);
            sourceOut.append("/sell Lore Worth (" + formatMult(mult) + ")");
            return total;
        }

        // 3. Lookup in SellPriceDatabase
        double effUnit = sellDatabase.getEffectiveUnitPrice(listing.itemId(), mult);
        if (effUnit > 0) {
            SellPriceDatabase.SellPriceEntry entry = sellDatabase.getEntry(listing.itemId());
            String srcTag = entry != null ? entry.source : "/sell";
            sourceOut.append("/sell " + srcTag + " (" + formatMult(mult) + ")");
            return effUnit * listing.count();
        }

        return -1;
    }

    private static String formatMult(double mult) {
        return String.format(Locale.US, "%.1fx", mult);
    }

    /**
     * Evaluates a single parsed AuctionListing for Fake Scams, Instant /sell Arbitrage, Price Scams, and AH Flips.
     */
    public FlipEvaluation evaluateListing(AuctionParser.AuctionListing listing, double pagePeerMedian) {
        long now = System.currentTimeMillis();
        double buyTotal = listing.totalPrice();
        int count = listing.count();

        // 1. Fake Renamed Item / Empty Shulker Bait Scam Check (highest priority!)
        if (config.detectScams && config.detectFakeRenames) {
            String fakeReason = detectFakeRenamedScam(listing);
            if (fakeReason != null) {
                return new FlipEvaluation(
                        listing, DealTier.SCAM, -1, -1, -1, -buyTotal, -100.0,
                        -1, 0, 0.0, fakeReason, "Fake Item Detector", false, now
                );
            }
        }

        // 2. Check /ah -> /sell Instant Arbitrage (0% AH tax, guaranteed instant server cash!)
        StringBuilder sellSrc = new StringBuilder();
        double slashSellTotal = computeSlashSellTotal(listing, sellSrc);
        double slashSellProfit = slashSellTotal > 0 ? (slashSellTotal - buyTotal) : 0.0;

        if (config.enableSlashSellScan && slashSellTotal > 0 && slashSellProfit >= config.minSlashSellProfit) {
            double sellRoi = buyTotal > 0 ? (slashSellProfit / buyTotal) * 100.0 : 0.0;
            return new FlipEvaluation(
                    listing,
                    DealTier.SELL_ARB,
                    slashSellTotal / count,
                    slashSellTotal,
                    slashSellTotal, // 0% tax on /sell!
                    slashSellProfit,
                    sellRoi,
                    slashSellTotal,
                    slashSellProfit,
                    buyTotal / slashSellTotal,
                    "",
                    sellSrc.toString(),
                    false,
                    now
            );
        }

        // 3. Standard Watchlist + Auto-Learned AH Market + Peer Valuation
        WatchlistItem watch = database.findMatchingWatchlist(listing.itemId(), listing.searchableText());
        MarketDatabase.MarketRecord market = database.getMarketRecord(listing.marketKey());
        boolean hasMarket = market != null && market.sampleCount() >= config.minMarketSamples;
        boolean hasPeer = pagePeerMedian > 0;

        double estUnitValue = -1;
        String sourceLabel = "No market data yet";
        boolean watchlistTriggered = false;

        if (listing.filledShulker() && config.scanShulkerContents) {
            double contentsValue = 0.0;
            int valuedStacks = 0;
            for (ItemStack inner : listing.shulkerContents()) {
                String innerId = BuiltInRegistries.ITEM.getKey(inner.getItem()).toString();
                double innerUnit = database.estimateUnitValueForItemId(innerId, config.minMarketSamples);
                if (innerUnit > 0) {
                    contentsValue += innerUnit * inner.getCount();
                    valuedStacks++;
                }
            }
            double boxBase = database.estimateUnitValueForItemId("minecraft:shulker_box", config.minMarketSamples);
            if (boxBase > 0) contentsValue += boxBase;
            if (valuedStacks > 0 && contentsValue > 0) {
                estUnitValue = contentsValue;
                sourceLabel = "Shulker Contents (" + valuedStacks + " valued stacks)";
            }
        }

        if (estUnitValue <= 0) {
            switch (config.valuationMode) {
                case WATCHLIST_ONLY -> {
                    if (watch != null) {
                        estUnitValue = watch.estSellPrice;
                        sourceLabel = "Watchlist (" + watch.displayName + ")";
                        if (watch.maxBuyPrice > 0 && listing.unitPrice() <= watch.maxBuyPrice) {
                            watchlistTriggered = true;
                        }
                    }
                }
                case MARKET_ONLY -> {
                    if (hasMarket) {
                        estUnitValue = market.getMarketMedian();
                        sourceLabel = "AH Market (" + market.sampleCount() + " scans)";
                    } else if (hasPeer) {
                        estUnitValue = pagePeerMedian;
                        sourceLabel = "Same-Page AH Median";
                    }
                }
                case HYBRID -> {
                    if (watch != null && hasMarket) {
                        double marketMed = market.getMarketMedian();
                        double ratio = marketMed > 0 && watch.estSellPrice > 0
                                ? Math.max(marketMed / watch.estSellPrice, watch.estSellPrice / marketMed)
                                : 1.0;
                        estUnitValue = ratio > 2.5 ? marketMed : (marketMed * 0.75 + watch.estSellPrice * 0.25);
                        sourceLabel = "Watchlist + " + market.sampleCount() + " AH scans";
                        if (watch.maxBuyPrice > 0 && listing.unitPrice() <= watch.maxBuyPrice) {
                            watchlistTriggered = true;
                        }
                    } else if (hasPeer && watch != null) {
                        estUnitValue = pagePeerMedian;
                        sourceLabel = "Same-Page AH Median";
                        if (watch.maxBuyPrice > 0 && listing.unitPrice() <= watch.maxBuyPrice) {
                            watchlistTriggered = true;
                        }
                    } else if (watch != null) {
                        estUnitValue = watch.estSellPrice;
                        sourceLabel = "Watchlist (" + watch.displayName + ")";
                        if (watch.maxBuyPrice > 0 && listing.unitPrice() <= watch.maxBuyPrice) {
                            watchlistTriggered = true;
                        }
                    } else if (hasMarket) {
                        estUnitValue = market.getMarketMedian();
                        sourceLabel = "AH Market (" + market.sampleCount() + " scans)";
                    } else if (hasPeer) {
                        estUnitValue = pagePeerMedian;
                        sourceLabel = "Same-Page AH Median";
                    }
                }
            }
        }

        // 4. Dedicated Scam Price Reference (prioritizes same-page peers & live AH median)
        double scamRefUnit = -1;
        String scamRefSource = sourceLabel;
        if (hasPeer) {
            scamRefUnit = pagePeerMedian;
            scamRefSource = "Same-Page AH Median";
        } else if (hasMarket) {
            scamRefUnit = market.getMarketMedian();
            scamRefSource = "AH Market (" + market.sampleCount() + " scans)";
        } else if (estUnitValue > 0) {
            scamRefUnit = estUnitValue;
        }

        if (config.detectScams && scamRefUnit > 0) {
            double multiplier = listing.unitPrice() / scamRefUnit;
            if (multiplier >= config.scamMultiplier) {
                double estTotal = scamRefUnit * count;
                double netResale = estTotal * (1.0 - config.ahTaxPercent / 100.0);
                double netProfit = netResale - buyTotal;
                double roi = buyTotal > 0 ? (netProfit / buyTotal) * 100.0 : -100.0;

                String reason = formatPriceScamReason(multiplier, listing.unitPrice(), scamRefUnit);
                return new FlipEvaluation(
                        listing, DealTier.SCAM, scamRefUnit, estTotal, netResale,
                        netProfit, roi, slashSellTotal, slashSellProfit, multiplier, reason, scamRefSource, false, now
                );
            }
        }

        if (estUnitValue <= 0) {
            int seen = market != null ? market.sampleCount() : 0;
            String waiting = seen > 0
                    ? ("Learning (" + seen + "/" + config.minMarketSamples + " scans)")
                    : "New item (learning)";
            return new FlipEvaluation(listing, DealTier.UNKNOWN, -1, -1, -1, 0, 0, slashSellTotal, slashSellProfit, 1.0, "", waiting, false, now);
        }

        double estTotalResale = estUnitValue * count;
        double taxMultiplier = 1.0 - (config.ahTaxPercent / 100.0);
        double netResale = estTotalResale * taxMultiplier;
        double netProfit = netResale - buyTotal;
        double roiPercent = buyTotal > 0 ? (netProfit / buyTotal) * 100.0 : 0.0;
        double priceMult = listing.unitPrice() / estUnitValue;

        DealTier tier;
        boolean meetsProfitThresholds = netProfit >= config.minProfitDollars && roiPercent >= config.minProfitPercent;

        if ((roiPercent >= config.snipeProfitPercent && netProfit >= config.minProfitDollars)
                || (watchlistTriggered && roiPercent >= config.snipeProfitPercent * 0.8 && netProfit > 0)) {
            tier = DealTier.SNIPE;
        } else if (meetsProfitThresholds || (watchlistTriggered && netProfit > 0)) {
            tier = DealTier.BUY;
        } else if (roiPercent >= -12.0) {
            tier = DealTier.FAIR;
        } else {
            tier = DealTier.OVERPRICED;
        }

        return new FlipEvaluation(
                listing,
                tier,
                estUnitValue,
                estTotalResale,
                netResale,
                netProfit,
                roiPercent,
                slashSellTotal,
                slashSellProfit,
                priceMult,
                "",
                sourceLabel,
                watchlistTriggered,
                now
        );
    }

    private static String formatPriceScamReason(double multiplier, double listedUnit, double fairUnit) {
        String multStr = multiplier >= 100.0
                ? String.format(Locale.US, "%,.0fx", multiplier)
                : String.format(Locale.US, "%.1fx", multiplier);

        if (multiplier >= 500.0 && multiplier <= 2_500.0) {
            return "K/M/B suffix bait! " + multStr + " normal price ("
                    + PriceFormat.format(listedUnit) + " vs " + PriceFormat.format(fairUnit) + ")";
        }
        if (multiplier >= 50.0) {
            return "Extreme overcharge! " + multStr + " normal price ("
                    + PriceFormat.format(listedUnit) + " vs " + PriceFormat.format(fairUnit) + ")";
        }
        return "Overpriced scam! " + multStr + " fair value ("
                + PriceFormat.format(listedUnit) + " vs " + PriceFormat.format(fairUnit) + ")";
    }

    private static String detectFakeRenamedScam(AuctionParser.AuctionListing listing) {
        ItemStack stack = listing.stack();
        Component customNameComp = stack.get(DataComponents.CUSTOM_NAME);
        if (customNameComp == null) return null;

        String customName = PriceFormat.stripFormatting(customNameComp.getString()).toLowerCase(Locale.ROOT);
        if (customName.isEmpty()) return null;

        String id = listing.itemId().toLowerCase(Locale.ROOT);
        String realPretty = AuctionParser.prettifyItemId(id);

        if (customName.contains("spawner") && !id.equals("minecraft:spawner")) {
            return "Fake Spawner! Actual item is " + realPretty;
        }
        if (customName.contains("elytra") && !id.equals("minecraft:elytra")) {
            return "Fake Elytra! Actual item is " + realPretty;
        }
        if (customName.contains("heavy core") && !id.equals("minecraft:heavy_core")) {
            return "Fake Heavy Core! Actual item is " + realPretty;
        }
        if (customName.contains("dragon egg") && !id.equals("minecraft:dragon_egg")) {
            return "Fake Dragon Egg! Actual item is " + realPretty;
        }
        if ((customName.contains("enchanted golden apple") || customName.contains("god apple") || customName.contains("egap"))
                && !id.equals("minecraft:enchanted_golden_apple")) {
            return "Fake God Apple! Actual item is " + realPretty;
        }
        if (customName.contains("totem") && !id.equals("minecraft:totem_of_undying")) {
            return "Fake Totem! Actual item is " + realPretty;
        }
        if (customName.contains("beacon") && !id.equals("minecraft:beacon")) {
            return "Fake Beacon! Actual item is " + realPretty;
        }
        if (customName.contains("netherite block") && !id.equals("minecraft:netherite_block")) {
            return "Fake Netherite Block! Actual item is " + realPretty;
        }
        if (customName.contains("netherite ingot") && !id.equals("minecraft:netherite_ingot")) {
            return "Fake Netherite Ingot! Actual item is " + realPretty;
        }
        if (id.contains("shulker_box") && !listing.filledShulker()) {
            if (customName.contains("kit") || customName.contains("full") || customName.contains("stacked")
                    || customName.contains("max") || customName.contains("stash") || customName.contains("god")
                    || customName.contains("netherite")) {
                return "Empty Shulker Box disguised as a filled kit!";
            }
        }
        return null;
    }

    public FlipEvaluation evaluateStackForTooltip(ItemStack stack) {
        if (!config.enabled) return null;
        AuctionParser.AuctionListing listing = AuctionParser.parseSlot(-1, stack);
        if (listing == null) return null;
        double peerMedian = computePeerMedian(listing.marketKey(), listing.unitPrice());
        return evaluateListing(listing, peerMedian);
    }

    /**
     * Injects sample demo flips: an instant /sell arbitrage, regular AH flips, and a $20M Totem scam.
     */
    public void injectDemoDeals() {
        long now = System.currentTimeMillis();

        // 1. Demo /SELL Instant Arbitrage: 64x Bone Block listed for $500K, /sell pays $768K+ (at 1.0x+ mult)!
        double mult = Math.max(1.0, config.sellMultiplier);
        double boneSell = 12_000.0 * 64.0 * mult;
        double boneBuy = Math.round(boneSell * 0.65);
        double boneProfit = boneSell - boneBuy;
        String sellSig = "demo_sell|bone_block|" + Math.round(boneBuy) + "|" + System.nanoTime();
        AuctionParser.AuctionListing sellListing = new AuctionParser.AuctionListing(
                6, new ItemStack(Items.BONE_BLOCK, 64), "minecraft:bone_block", "minecraft:bone_block",
                "Bone Block", "Bone Block", 64, boneBuy, boneBuy / 64.0, -1,
                "KelpFarmer", "23h 59m", false, List.of(), sellSig
        );
        FlipEvaluation sellEval = new FlipEvaluation(
                sellListing, DealTier.SELL_ARB, boneSell / 64.0, boneSell, boneSell,
                boneProfit, (boneProfit / boneBuy) * 100.0, boneSell, boneProfit,
                boneBuy / boneSell, "", "/sell Preset (" + formatMult(mult) + ")", false, now + 2
        );
        sessionDeals.put(sellSig, sellEval);
        alertManager.notifyDeal(sellEval);

        // 2. Demo Watchlist AH flips
        addDemoDeal(new ItemStack(Items.ELYTRA), "minecraft:elytra", "Elytra", 1, 390_000_000, 560_000_000, "DonutTrader", 11, true, now);
        addDemoDeal(new ItemStack(Items.SPAWNER), "minecraft:spawner", "Skeleton Spawner", 4, 4_800_000, 8_000_000, "FarmKing99", 14, true, now - 15_000);

        // 3. Demo SCAM: $20M Totem when normal is $20K
        String scamSig = "demo_scam|totem|20000000|" + System.nanoTime();
        AuctionParser.AuctionListing scamListing = new AuctionParser.AuctionListing(
                18, new ItemStack(Items.TOTEM_OF_UNDYING), "minecraft:totem_of_undying", "minecraft:totem_of_undying",
                "Totem of Undying", "Totem of Undying", 1, 20_000_000, 20_000_000, -1,
                "SketchySeller", "23h 58m", false, List.of(), scamSig
        );
        String reason = formatPriceScamReason(1000.0, 20_000_000, 20_000);
        FlipEvaluation scamEval = new FlipEvaluation(
                scamListing, DealTier.SCAM, 20_000, 20_000, 19_600,
                -19_980_400, -99.9, 15_000 * mult, 15_000 * mult - 20_000_000,
                1000.0, reason, "Demo Same-Page AH Median", false, now + 1
        );
        sessionScams.put(scamSig, scamEval);
        alertManager.notifyScam(scamEval);
    }

    private void addDemoDeal(ItemStack stack, String itemId, String name, int count, double buyTotal, double estResale, String seller, int slot, boolean watchHit, long ts) {
        String sig = "demo|" + itemId + "|" + Math.round(buyTotal) + "|" + System.nanoTime();
        AuctionParser.AuctionListing listing = new AuctionParser.AuctionListing(
                slot, stack, itemId, itemId, name, name, count, buyTotal, buyTotal / count, -1,
                seller, "23h 59m", false, List.of(), sig
        );
        double netResale = estResale * (1.0 - config.ahTaxPercent / 100.0);
        double profit = netResale - buyTotal;
        double roi = (profit / buyTotal) * 100.0;
        DealTier tier = roi >= config.snipeProfitPercent ? DealTier.SNIPE : DealTier.BUY;
        FlipEvaluation eval = new FlipEvaluation(listing, tier, estResale / count, estResale, netResale, profit, roi, -1, 0, buyTotal / estResale, "", "Demo Watchlist", watchHit, ts);
        sessionDeals.put(sig, eval);
    }

    private static void trimMap(Map<String, FlipEvaluation> map, int max) {
        while (map.size() > max) {
            String firstKey = map.keySet().iterator().next();
            map.remove(firstKey);
        }
    }

    public FlipEvaluation getSlotEvaluation(int slotIndex) {
        return currentPageEvals.get(slotIndex);
    }

    public List<FlipEvaluation> getCurrentPageFlips() {
        List<FlipEvaluation> flips = new ArrayList<>();
        for (FlipEvaluation eval : currentPageEvals.values()) {
            if (eval.isBuyRecommended()) {
                flips.add(eval);
            }
        }
        // Put guaranteed /SELL arbitrages first, then highest profit!
        flips.sort(Comparator.comparing((FlipEvaluation e) -> !e.isSlashSellProfit())
                .thenComparingDouble(FlipEvaluation::netProfit).reversed());
        return flips;
    }

    public List<FlipEvaluation> getCurrentPageSlashSellCount() {
        List<FlipEvaluation> list = new ArrayList<>();
        for (FlipEvaluation eval : currentPageEvals.values()) {
            if (eval.isSlashSellProfit()) list.add(eval);
        }
        return list;
    }

    public List<FlipEvaluation> getCurrentPageScams() {
        List<FlipEvaluation> scams = new ArrayList<>();
        for (FlipEvaluation eval : currentPageEvals.values()) {
            if (eval.isScam()) {
                scams.add(eval);
            }
        }
        scams.sort(Comparator.comparingDouble(FlipEvaluation::priceMultiplier).reversed());
        return scams;
    }

    public List<FlipEvaluation> getSessionDeals() {
        List<FlipEvaluation> list = new ArrayList<>(sessionDeals.values());
        list.sort(Comparator.comparingLong(FlipEvaluation::evaluatedAtMs).reversed());
        return list;
    }

    public List<FlipEvaluation> getSessionScams() {
        List<FlipEvaluation> list = new ArrayList<>(sessionScams.values());
        list.sort(Comparator.comparingLong(FlipEvaluation::evaluatedAtMs).reversed());
        return list;
    }

    public void removeSessionDeal(String signature) {
        sessionDeals.remove(signature);
        sessionScams.remove(signature);
    }

    public void clearSessionDeals() {
        sessionDeals.clear();
        sessionScams.clear();
    }

    public int getCurrentPageListingCount() {
        return lastPageListingCount;
    }

    public boolean isCurrentlyInAuctionScreen() {
        return currentlyInAuctionScreen;
    }

    public String getCurrentScreenTitle() {
        return currentScreenTitle;
    }

    public double getTotalSessionProfitPotential() {
        double total = 0;
        for (FlipEvaluation eval : sessionDeals.values()) {
            if (eval.netProfit() > 0) total += eval.netProfit();
        }
        return total;
    }

    public FlipEvaluation getBestSessionDeal() {
        FlipEvaluation best = null;
        for (FlipEvaluation eval : sessionDeals.values()) {
            if (best == null || eval.netProfit() > best.netProfit()) {
                best = eval;
            }
        }
        return best;
    }
}
