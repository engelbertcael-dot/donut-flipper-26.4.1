package com.donutflipper.market;

import com.donutflipper.DonutFlipperMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages both the user's editable Watchlist and the auto-learned Auction House Market Database.
 */
public class MarketDatabase {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_SAMPLES_PER_ITEM = 64;

    public static class MarketRecord {
        public String marketKey;
        public String displayName;
        public String itemId;
        public List<Double> unitPrices = new ArrayList<>();
        public long lastSeenMs;

        public MarketRecord() {
        }

        public MarketRecord(String marketKey, String displayName, String itemId) {
            this.marketKey = marketKey;
            this.displayName = displayName;
            this.itemId = itemId;
            this.lastSeenMs = System.currentTimeMillis();
        }

        public void addSample(double unitPrice) {
            if (!Double.isFinite(unitPrice) || unitPrice <= 0) return;
            unitPrices.add(unitPrice);
            while (unitPrices.size() > MAX_SAMPLES_PER_ITEM) {
                unitPrices.removeFirst();
            }
            lastSeenMs = System.currentTimeMillis();
        }

        public int sampleCount() {
            return unitPrices.size();
        }

        /**
         * Trimmed median (drops extreme top/bottom 10% outliers when >= 5 samples)
         * so $999B troll listings and $1 bait listings cannot skew fair value.
         */
        public double getMarketMedian() {
            if (unitPrices.isEmpty()) return -1;
            List<Double> sorted = new ArrayList<>(unitPrices);
            Collections.sort(sorted);
            int n = sorted.size();
            int trim = n >= 5 ? Math.max(1, n / 10) : 0;
            int from = trim;
            int to = n - trim;
            if (from >= to) {
                from = 0;
                to = n;
            }
            int len = to - from;
            int mid = from + len / 2;
            if (len % 2 == 1) {
                return sorted.get(mid);
            }
            return (sorted.get(mid - 1) + sorted.get(mid)) * 0.5;
        }

        public double getLowest() {
            if (unitPrices.isEmpty()) return -1;
            double min = Double.MAX_VALUE;
            for (double p : unitPrices) {
                if (p < min) min = p;
            }
            return min;
        }

        public double getHighest() {
            if (unitPrices.isEmpty()) return -1;
            double max = 0;
            for (double p : unitPrices) {
                if (p > max) max = p;
            }
            return max;
        }
    }

    private final List<WatchlistItem> watchlist = new ArrayList<>();
    private final Map<String, MarketRecord> marketRecords = new LinkedHashMap<>();
    private final Set<String> seenListingSignatures = ConcurrentHashMap.newKeySet();
    private boolean marketDirty = false;
    private long lastMarketSaveMs = 0L;

    private static Path configDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("donutflipper");
    }

    public void load() {
        loadWatchlist();
        loadMarket();
    }

    private void loadWatchlist() {
        watchlist.clear();
        Path file = configDir().resolve("watchlist.json");
        if (Files.exists(file)) {
            try {
                String json = Files.readString(file);
                Type listType = new TypeToken<List<WatchlistItem>>() {}.getType();
                List<WatchlistItem> loaded = GSON.fromJson(json, listType);
                if (loaded != null && !loaded.isEmpty()) {
                    for (WatchlistItem item : loaded) {
                        if (item.category == null) item.category = WatchlistItem.Category.CUSTOM;
                        if (item.keyword == null) item.keyword = "";
                        watchlist.add(item);
                    }
                    return;
                }
            } catch (Exception e) {
                DonutFlipperMod.LOGGER.warn("Failed to load watchlist.json, resetting defaults", e);
            }
        }
        watchlist.addAll(WatchlistItem.createDefaults());
        saveWatchlist();
    }

    private void loadMarket() {
        marketRecords.clear();
        Path file = configDir().resolve("market.json");
        if (Files.exists(file)) {
            try {
                String json = Files.readString(file);
                Type mapType = new TypeToken<LinkedHashMap<String, MarketRecord>>() {}.getType();
                Map<String, MarketRecord> loaded = GSON.fromJson(json, mapType);
                if (loaded != null) {
                    marketRecords.putAll(loaded);
                }
            } catch (Exception e) {
                DonutFlipperMod.LOGGER.warn("Failed to load market.json", e);
            }
        }
    }

    public void saveWatchlist() {
        try {
            Files.createDirectories(configDir());
            Files.writeString(configDir().resolve("watchlist.json"), GSON.toJson(watchlist));
        } catch (IOException e) {
            DonutFlipperMod.LOGGER.warn("Failed to save watchlist.json", e);
        }
    }

    public void saveMarket() {
        marketDirty = false;
        lastMarketSaveMs = System.currentTimeMillis();
        try {
            Files.createDirectories(configDir());
            Files.writeString(configDir().resolve("market.json"), GSON.toJson(marketRecords));
        } catch (IOException e) {
            DonutFlipperMod.LOGGER.warn("Failed to save market.json", e);
        }
    }

    public void tickSave() {
        if (marketDirty && System.currentTimeMillis() - lastMarketSaveMs > 10_000L) {
            saveMarket();
        }
    }

    public List<WatchlistItem> getWatchlist() {
        return watchlist;
    }

    public void addWatchlistItem(WatchlistItem item) {
        watchlist.addFirst(item);
        saveWatchlist();
    }

    public void removeWatchlistItem(WatchlistItem item) {
        watchlist.remove(item);
        saveWatchlist();
    }

    public void resetWatchlistDefaults() {
        watchlist.clear();
        watchlist.addAll(WatchlistItem.createDefaults());
        saveWatchlist();
    }

    /**
     * Finds the best (most specific) enabled Watchlist entry matching the listing.
     */
    public WatchlistItem findMatchingWatchlist(String itemId, String searchableText) {
        WatchlistItem best = null;
        int bestScore = -1;
        for (WatchlistItem w : watchlist) {
            if (w.matches(itemId, searchableText)) {
                int score = w.specificityScore();
                if (score > bestScore) {
                    bestScore = score;
                    best = w;
                }
            }
        }
        return best;
    }

    /**
     * Records a scanned auction listing if this exact listing signature has not already been seen this session.
     * Refuses to record obvious scam/outlier prices so scammers cannot poison learned market medians.
     */
    public void recordObservation(AuctionParser.AuctionListing listing, boolean flaggedAsScam) {
        if (listing == null || listing.unitPrice() <= 0) return;
        if (flaggedAsScam) return;
        // Skip filled shulkers from polluting base empty shulker market prices
        if (listing.filledShulker()) return;

        // Guard against extreme scam spikes poisoning existing market baselines
        MarketRecord existing = marketRecords.get(listing.marketKey());
        if (existing != null && existing.sampleCount() >= 2) {
            double med = existing.getMarketMedian();
            if (med > 0 && listing.unitPrice() >= med * 5.0) {
                return;
            }
        }

        if (!seenListingSignatures.add(listing.signature())) {
            return;
        }
        // Prevent unbounded memory growth on very long sessions
        if (seenListingSignatures.size() > 15_000) {
            seenListingSignatures.clear();
            seenListingSignatures.add(listing.signature());
        }

        MarketRecord rec = marketRecords.computeIfAbsent(
                listing.marketKey(),
                k -> new MarketRecord(k, listing.displayName(), listing.itemId())
        );
        if (rec.displayName == null || rec.displayName.isEmpty()) {
            rec.displayName = listing.displayName();
        }
        rec.addSample(listing.unitPrice());
        marketDirty = true;
    }

    public MarketRecord getMarketRecord(String marketKey) {
        return marketRecords.get(marketKey);
    }

    /**
     * Finds estimated unit price for a raw Minecraft item ID (used for evaluating contents inside filled Shulkers).
     */
    public double estimateUnitValueForItemId(String itemId, int minSamples) {
        // 1. Check auto-learned market data for base key
        MarketRecord rec = marketRecords.get(itemId);
        if (rec != null && rec.sampleCount() >= minSamples) {
            return rec.getMarketMedian();
        }
        // 2. Fallback to watchlist estimated sell price if exact item match with no keyword
        for (WatchlistItem w : watchlist) {
            if (w.itemId != null && w.itemId.equalsIgnoreCase(itemId) && (w.keyword == null || w.keyword.isBlank())) {
                return w.estSellPrice;
            }
        }
        return -1;
    }

    public List<MarketRecord> getSortedMarketRecords() {
        List<MarketRecord> list = new ArrayList<>(marketRecords.values());
        list.sort(Comparator.comparingInt(MarketRecord::sampleCount).reversed()
                .thenComparingDouble(MarketRecord::getMarketMedian).reversed());
        return list;
    }

    public void removeMarketRecord(String marketKey) {
        if (marketRecords.remove(marketKey) != null) {
            saveMarket();
        }
    }

    public void clearMarketData() {
        marketRecords.clear();
        seenListingSignatures.clear();
        saveMarket();
    }

    public int getTrackedMarketCount() {
        return marketRecords.size();
    }
}
