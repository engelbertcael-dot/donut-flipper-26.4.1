package com.donutflipper.market;

import com.donutflipper.config.FlipperConfig;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Evaluates Auction House listings against the Watchlist + auto-learned Market Database
 * and produces ranked Buy/Snipe recommendations.
 */
public class FlipAnalyzer {
    public enum DealTier {
        SNIPE("SNIPE", 0xF5A623),
        BUY("BUY", 0x10B981),
        FAIR("FAIR", 0x38BDF8),
        OVERPRICED("HIGH", 0xEF4444),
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
    }

    public record FlipEvaluation(
            AuctionParser.AuctionListing listing,
            DealTier tier,
            double estimatedUnitValue,
            double estimatedTotalResale,
            double netResaleAfterTax,
            double netProfit,
            double roiPercent,
            String sourceLabel,
            boolean watchlistTriggered,
            long evaluatedAtMs
    ) {
        public boolean isBuyRecommended() {
            return tier.isProfitable();
        }
    }

    private final FlipperConfig config;
    private final MarketDatabase database;
    private final FlipAlertManager alertManager;

    // Active screen's evaluated slots (slotIndex -> FlipEvaluation)
    private final Map<Integer, FlipEvaluation> currentPageEvals = new HashMap<>();
    // Deduplicated session history of profitable flips (signature -> FlipEvaluation)
    private final Map<String, FlipEvaluation> sessionDeals = new LinkedHashMap<>();

    private int lastPageListingCount = 0;
    private boolean currentlyInAuctionScreen = false;
    private String currentScreenTitle = "";

    public FlipAnalyzer(FlipperConfig config, MarketDatabase database, FlipAlertManager alertManager) {
        this.config = config;
        this.database = database;
        this.alertManager = alertManager;
    }

    /**
     * Scans the open container screen (called on client tick while screen is open).
     */
    public void scanContainerScreen(AbstractContainerScreen<?> screen) {
        if (!config.enabled) {
            currentlyInAuctionScreen = false;
            currentPageEvals.clear();
            lastPageListingCount = 0;
            return;
        }

        if (!AuctionParser.isAuctionScreen(screen, config)) {
            currentlyInAuctionScreen = false;
            currentPageEvals.clear();
            lastPageListingCount = 0;
            return;
        }

        currentlyInAuctionScreen = true;
        currentScreenTitle = screen.getTitle().getString();
        currentPageEvals.clear();

        int listingsFound = 0;
        for (Slot slot : screen.getMenu().slots) {
            // Skip player's own inventory slots at the bottom of the chest GUI
            if (slot.container instanceof Inventory) continue;
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) continue;

            AuctionParser.AuctionListing listing = AuctionParser.parseSlot(slot.index, stack);
            if (listing == null) continue;

            listingsFound++;
            // Evaluate BEFORE adding sample so a wildly cheap snipe doesn't pull down its own median on small sample counts
            FlipEvaluation eval = evaluateListing(listing);
            database.recordObservation(listing);

            currentPageEvals.put(slot.index, eval);

            if (eval.isBuyRecommended()) {
                boolean isNewDeal = !sessionDeals.containsKey(listing.signature());
                sessionDeals.put(listing.signature(), eval);
                trimSessionDeals();
                if (isNewDeal) {
                    alertManager.notifyDeal(eval);
                }
            }
        }
        lastPageListingCount = listingsFound;
    }

    public void clearCurrentPage() {
        currentlyInAuctionScreen = false;
        currentPageEvals.clear();
        lastPageListingCount = 0;
    }

    /**
     * Evaluates a single parsed AuctionListing using Watchlist, Auto-Learned Market Data, and Shulker contents.
     */
    public FlipEvaluation evaluateListing(AuctionParser.AuctionListing listing) {
        long now = System.currentTimeMillis();
        double buyTotal = listing.totalPrice();
        int count = listing.count();

        WatchlistItem watch = database.findMatchingWatchlist(listing.itemId(), listing.searchableText());
        MarketDatabase.MarketRecord market = database.getMarketRecord(listing.marketKey());
        boolean hasMarket = market != null && market.sampleCount() >= config.minMarketSamples;

        double estUnitValue = -1;
        String sourceLabel = "No market data yet";
        boolean watchlistTriggered = false;

        // Special case: Filled Shulker Box valuation by summing its valuable contents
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
            // Add base empty shulker box value
            double boxBase = database.estimateUnitValueForItemId("minecraft:shulker_box", config.minMarketSamples);
            if (boxBase > 0) contentsValue += boxBase;
            if (valuedStacks > 0 && contentsValue > 0) {
                estUnitValue = contentsValue;
                sourceLabel = "Shulker Contents (" + valuedStacks + " valued stacks)";
            }
        }

        // Standard Hybrid / Watchlist / Market valuation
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
                    }
                }
                case HYBRID -> {
                    if (watch != null && hasMarket) {
                        // Blend auto-learned live market median (65%) with Watchlist estSellPrice (35%)
                        // unless watchlist target buy price is explicitly met
                        estUnitValue = market.getMarketMedian() * 0.65 + watch.estSellPrice * 0.35;
                        sourceLabel = "Watchlist + " + market.sampleCount() + " AH scans";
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
                    }
                }
            }
        }

        if (estUnitValue <= 0) {
            int seen = market != null ? market.sampleCount() : 0;
            String waiting = seen > 0
                    ? ("Learning (" + seen + "/" + config.minMarketSamples + " scans)")
                    : "New item (learning)";
            return new FlipEvaluation(listing, DealTier.UNKNOWN, -1, -1, -1, 0, 0, waiting, false, now);
        }

        double estTotalResale = estUnitValue * count;
        double taxMultiplier = 1.0 - (config.ahTaxPercent / 100.0);
        double netResale = estTotalResale * taxMultiplier;
        double netProfit = netResale - buyTotal;
        double roiPercent = buyTotal > 0 ? (netProfit / buyTotal) * 100.0 : 0.0;

        DealTier tier;
        boolean meetsProfitThresholds = netProfit >= config.minProfitDollars && roiPercent >= config.minProfitPercent;

        if ((roiPercent >= config.snipeProfitPercent && netProfit >= config.minProfitDollars)
                || (watchlistTriggered && roiPercent >= config.snipeProfitPercent * 0.8 && netProfit > 0)) {
            tier = DealTier.SNIPE;
        } else if (meetsProfitThresholds || (watchlistTriggered && netProfit > 0)) {
            tier = DealTier.BUY;
        } else if (roiPercent >= -10.0) {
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
                sourceLabel,
                watchlistTriggered,
                now
        );
    }

    /**
     * Evaluates an arbitrary hovered ItemStack for tooltip injection even if we haven't ticked yet.
     */
    public FlipEvaluation evaluateStackForTooltip(ItemStack stack) {
        if (!config.enabled) return null;
        AuctionParser.AuctionListing listing = AuctionParser.parseSlot(-1, stack);
        if (listing == null) return null;
        return evaluateListing(listing);
    }

    /**
     * Injects sample demo flips so the user can test the ClickGUI, HUD toast, chat alert, and sound immediately via /df test.
     */
    public void injectDemoDeals() {
        long now = System.currentTimeMillis();
        addDemo(new ItemStack(Items.ELYTRA), "minecraft:elytra", "Elytra", 1, 390_000_000, 560_000_000, "DonutTrader", 11, true, now);
        addDemo(new ItemStack(Items.SPAWNER), "minecraft:spawner", "Skeleton Spawner", 4, 4_800_000, 8_000_000, "FarmKing99", 14, true, now - 15_000);
        addDemo(new ItemStack(Items.NETHERITE_BLOCK), "minecraft:netherite_block", "Netherite Block", 2, 26_000_000, 37_000_000, "NetherMiner", 22, true, now - 40_000);
    }

    private void addDemo(ItemStack stack, String itemId, String name, int count, double buyTotal, double estResale, String seller, int slot, boolean watchHit, long ts) {
        String sig = "demo|" + itemId + "|" + Math.round(buyTotal) + "|" + System.nanoTime();
        AuctionParser.AuctionListing listing = new AuctionParser.AuctionListing(
                slot, stack, itemId, itemId, name, name, count, buyTotal, buyTotal / count,
                seller, "23h 59m", false, List.of(), sig
        );
        double netResale = estResale * (1.0 - config.ahTaxPercent / 100.0);
        double profit = netResale - buyTotal;
        double roi = (profit / buyTotal) * 100.0;
        DealTier tier = roi >= config.snipeProfitPercent ? DealTier.SNIPE : DealTier.BUY;
        FlipEvaluation eval = new FlipEvaluation(listing, tier, estResale / count, estResale, netResale, profit, roi, "Demo Watchlist", watchHit, ts);
        sessionDeals.put(sig, eval);
        if (slot == 11) {
            alertManager.notifyDeal(eval);
        }
    }

    private void trimSessionDeals() {
        while (sessionDeals.size() > 80) {
            String firstKey = sessionDeals.keySet().iterator().next();
            sessionDeals.remove(firstKey);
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

    public List<FlipEvaluation> getSessionDeals() {
        List<FlipEvaluation> list = new ArrayList<>(sessionDeals.values());
        list.sort(Comparator.comparingLong(FlipEvaluation::evaluatedAtMs).reversed());
        return list;
    }

    public void removeSessionDeal(String signature) {
        sessionDeals.remove(signature);
    }

    public void clearSessionDeals() {
        sessionDeals.clear();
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
