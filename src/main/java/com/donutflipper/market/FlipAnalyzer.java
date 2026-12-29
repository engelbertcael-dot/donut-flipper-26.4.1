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
 * Evaluates Auction House listings against the Watchlist, auto-learned Market Database,
 * and same-page peer prices to detect both profitable flips AND scams (overpriced / K-to-M suffix bait / fake renames).
 */
public class FlipAnalyzer {
    public enum DealTier {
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
            return this == SNIPE || this == BUY;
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
            double priceMultiplier,
            String scamReason,
            String sourceLabel,
            boolean watchlistTriggered,
            long evaluatedAtMs
    ) {
        public boolean isBuyRecommended() {
            return tier.isProfitable();
        }

        public boolean isScam() {
            return tier.isScam();
        }
    }

    private final FlipperConfig config;
    private final MarketDatabase database;
    private final FlipAlertManager alertManager;

    // Active screen's evaluated slots (slotIndex -> FlipEvaluation)
    private final Map<Integer, FlipEvaluation> currentPageEvals = new HashMap<>();
    // Same-page unit prices grouped by marketKey (used for instant peer scam detection even on first scan!)
    private final Map<String, List<Double>> currentPagePricesByKey = new HashMap<>();
    // Deduplicated session history of profitable flips (signature -> FlipEvaluation)
    private final Map<String, FlipEvaluation> sessionDeals = new LinkedHashMap<>();
    // Deduplicated session history of detected scams (signature -> FlipEvaluation)
    private final Map<String, FlipEvaluation> sessionScams = new LinkedHashMap<>();

    private int lastPageListingCount = 0;
    private boolean currentlyInAuctionScreen = false;
    private String currentScreenTitle = "";

    public FlipAnalyzer(FlipperConfig config, MarketDatabase database, FlipAlertManager alertManager) {
        this.config = config;
        this.database = database;
        this.alertManager = alertManager;
    }

    /**
     * Two-pass scan of the open container screen:
     * Pass 1 collects all listings & same-page peer prices.
     * Pass 2 evaluates every listing for both profitable flips and scams (instant K->M suffix bait detection even with 0 prior history).
     */
    public void scanContainerScreen(AbstractContainerScreen<?> screen) {
        if (!config.enabled) {
            currentlyInAuctionScreen = false;
            currentPageEvals.clear();
            currentPagePricesByKey.clear();
            lastPageListingCount = 0;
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

            pageListings.add(listing);
            if (!listing.filledShulker()) {
                currentPagePricesByKey
                        .computeIfAbsent(listing.marketKey(), k -> new ArrayList<>())
                        .add(listing.unitPrice());
            }
        }

        // Pass 2: Evaluate each listing with peer prices + market history + watchlist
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

    /**
     * Computes the median unit price of OTHER listings of the same item on the current AH page.
     * Excludes one instance of this listing's price so a single $20M scam cannot pull up a small page's median.
     */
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
        // Use lower-trimmed median so multiple scammers on one page still can't mask the real floor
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
     * Evaluates a single parsed AuctionListing for scams AND flip profit.
     */
    public FlipEvaluation evaluateListing(AuctionParser.AuctionListing listing, double pagePeerMedian) {
        long now = System.currentTimeMillis();
        double buyTotal = listing.totalPrice();
        int count = listing.count();

        WatchlistItem watch = database.findMatchingWatchlist(listing.itemId(), listing.searchableText());
        MarketDatabase.MarketRecord market = database.getMarketRecord(listing.marketKey());
        boolean hasMarket = market != null && market.sampleCount() >= config.minMarketSamples;
        boolean hasPeer = pagePeerMedian > 0;

        // 1. Fake Renamed Item / Empty Shulker Bait Scam Check (instant, independent of price history)
        if (config.detectScams && config.detectFakeRenames) {
            String fakeReason = detectFakeRenamedScam(listing);
            if (fakeReason != null) {
                return new FlipEvaluation(
                        listing, DealTier.SCAM, -1, -1, -1, -buyTotal, -100.0,
                        0.0, fakeReason, "Fake Item Detector", false, now
                );
            }
        }

        // 2. Estimate fair unit value
        double estUnitValue = -1;
        String sourceLabel = "No market data yet";
        boolean watchlistTriggered = false;

        // Special case: Filled Shulker Box valuation by summing valuable contents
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
                        // If live AH market diverges strongly from default watchlist, trust live AH market heavily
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

        // 3. Dedicated Scam Price Reference (prioritizes same-page peers & live AH median so $20K -> $20M is caught immediately!)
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
                        netProfit, roi, multiplier, reason, scamRefSource, false, now
                );
            }
        }

        if (estUnitValue <= 0) {
            int seen = market != null ? market.sampleCount() : 0;
            String waiting = seen > 0
                    ? ("Learning (" + seen + "/" + config.minMarketSamples + " scans)")
                    : "New item (learning)";
            return new FlipEvaluation(listing, DealTier.UNKNOWN, -1, -1, -1, 0, 0, 1.0, "", waiting, false, now);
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

        // Classic DonutSMP K->M or M->B suffix bait (e.g. $20K item listed for $20M = 1,000x)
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

    /**
     * Detects renamed junk items pretending to be high-value DonutSMP items (e.g. Paper renamed "Skeleton Spawner",
     * Golden Apple renamed "Enchanted Golden Apple", or an empty Shulker Box renamed "MAX NETHERITE KIT").
     */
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

    /**
     * Evaluates an arbitrary hovered ItemStack for tooltip injection.
     */
    public FlipEvaluation evaluateStackForTooltip(ItemStack stack) {
        if (!config.enabled) return null;
        AuctionParser.AuctionListing listing = AuctionParser.parseSlot(-1, stack);
        if (listing == null) return null;
        double peerMedian = computePeerMedian(listing.marketKey(), listing.unitPrice());
        return evaluateListing(listing, peerMedian);
    }

    /**
     * Injects sample demo flips AND a $20M Totem scam so the user can immediately preview both via /df test.
     */
    public void injectDemoDeals() {
        long now = System.currentTimeMillis();
        addDemoDeal(new ItemStack(Items.ELYTRA), "minecraft:elytra", "Elytra", 1, 390_000_000, 560_000_000, "DonutTrader", 11, true, now);
        addDemoDeal(new ItemStack(Items.SPAWNER), "minecraft:spawner", "Skeleton Spawner", 4, 4_800_000, 8_000_000, "FarmKing99", 14, true, now - 15_000);
        addDemoDeal(new ItemStack(Items.NETHERITE_BLOCK), "minecraft:netherite_block", "Netherite Block", 2, 26_000_000, 37_000_000, "NetherMiner", 22, true, now - 40_000);

        // Demo SCAM: Totem of Undying listed at $20M when normal market price is $20K (1,000x K->M suffix bait!)
        String scamSig = "demo_scam|totem|20000000|" + System.nanoTime();
        AuctionParser.AuctionListing scamListing = new AuctionParser.AuctionListing(
                18, new ItemStack(Items.TOTEM_OF_UNDYING), "minecraft:totem_of_undying", "minecraft:totem_of_undying",
                "Totem of Undying", "Totem of Undying", 1, 20_000_000, 20_000_000,
                "SketchySeller", "23h 58m", false, List.of(), scamSig
        );
        String reason = formatPriceScamReason(1000.0, 20_000_000, 20_000);
        FlipEvaluation scamEval = new FlipEvaluation(
                scamListing, DealTier.SCAM, 20_000, 20_000, 19_600,
                -19_980_400, -99.9, 1000.0, reason, "Demo Same-Page AH Median", false, now + 1
        );
        sessionScams.put(scamSig, scamEval);
        alertManager.notifyScam(scamEval);
    }

    private void addDemoDeal(ItemStack stack, String itemId, String name, int count, double buyTotal, double estResale, String seller, int slot, boolean watchHit, long ts) {
        String sig = "demo|" + itemId + "|" + Math.round(buyTotal) + "|" + System.nanoTime();
        AuctionParser.AuctionListing listing = new AuctionParser.AuctionListing(
                slot, stack, itemId, itemId, name, name, count, buyTotal, buyTotal / count,
                seller, "23h 59m", false, List.of(), sig
        );
        double netResale = estResale * (1.0 - config.ahTaxPercent / 100.0);
        double profit = netResale - buyTotal;
        double roi = (profit / buyTotal) * 100.0;
        DealTier tier = roi >= config.snipeProfitPercent ? DealTier.SNIPE : DealTier.BUY;
        FlipEvaluation eval = new FlipEvaluation(listing, tier, estResale / count, estResale, netResale, profit, roi, buyTotal / estResale, "", "Demo Watchlist", watchHit, ts);
        sessionDeals.put(sig, eval);
        if (slot == 11) {
            alertManager.notifyDeal(eval);
        }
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
        flips.sort(Comparator.comparingDouble(FlipEvaluation::netProfit).reversed());
        return flips;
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
