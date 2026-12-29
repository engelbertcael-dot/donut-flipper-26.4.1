package com.donutflipper.config;

import com.donutflipper.DonutFlipperMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class FlipperConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum ValuationMode {
        HYBRID("Hybrid", "Uses Watchlist targets + auto-learned AH market median"),
        WATCHLIST_ONLY("Watchlist Only", "Only alerts on items in your Watchlist below target buy price"),
        MARKET_ONLY("Market Only", "Compares every AH listing against auto-learned market averages");

        public final String label;
        public final String description;

        ValuationMode(String label, String description) {
            this.label = label;
            this.description = description;
        }

        public ValuationMode next() {
            ValuationMode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public enum ThemePreset {
        MIDNIGHT_GOLD("Midnight Gold", 0x10131C, 0x0B0E16, 0x171C29, 0x262E42, 0xF1F5F9, 0x94A3B8, 0xF5A623),
        OBSIDIAN_EMERALD("Obsidian Emerald", 0x0E1414, 0x090E0E, 0x15201F, 0x223634, 0xECFDF5, 0x8BA8A1, 0x10B981),
        COBALT_SLATE("Cobalt Slate", 0x0F1522, 0x0A0F1A, 0x172033, 0x283652, 0xF1F5F9, 0x94A3B8, 0x38BDF8),
        CRIMSON_DARK("Crimson Dark", 0x161015, 0x0F0B0E, 0x21171F, 0x382634, 0xFDF2F8, 0xB392A6, 0xFB7185);

        public final String label;
        public final int bgBase;
        public final int bgSidebar;
        public final int bgCard;
        public final int border;
        public final int textPrimary;
        public final int textMuted;
        public final int defaultAccent;

        ThemePreset(String label, int bgBase, int bgSidebar, int bgCard, int border, int textPrimary, int textMuted, int defaultAccent) {
            this.label = label;
            this.bgBase = bgBase;
            this.bgSidebar = bgSidebar;
            this.bgCard = bgCard;
            this.border = border;
            this.textPrimary = textPrimary;
            this.textMuted = textMuted;
            this.defaultAccent = defaultAccent;
        }
    }

    // Core scanner settings
    public boolean enabled = true;
    public ValuationMode valuationMode = ValuationMode.HYBRID;
    public double minProfitPercent = 15.0;       // Minimum ROI % to recommend buying
    public double snipeProfitPercent = 30.0;     // ROI % for gold SNIPE tier
    public double minProfitDollars = 250_000.0;  // Minimum net profit ($) after tax
    public double ahTaxPercent = 2.0;            // DonutSMP AH tax (typically 2%)
    public int minMarketSamples = 3;             // Minimum unique AH scans before trusting auto-learned price
    public boolean scanShulkerContents = true;   // Estimate value of items packed inside Shulker Boxes
    public boolean scanAllChests = false;        // Also scan non-AH chest GUIs (handy for testing)

    // Scam protection settings
    public boolean detectScams = true;           // Flag overpriced & suffix-bait scams (e.g. $20M totem when normal is $20K)
    public double scamMultiplier = 3.0;          // Listing >= this multiple of fair value is flagged as SCAM
    public boolean detectFakeRenames = true;     // Flag renamed junk items pretending to be spawners/elytras/filled shulkers
    public boolean highlightScamSlots = true;    // Draw crimson red warning overlay on SCAM slots inside /ah
    public boolean scamAlerts = true;            // Warn via chat, low chime & HUD toast when a scam appears on /ah

    // /sell menu arbitrage settings
    public boolean enableSlashSellScan = true;        // Check every /ah listing (and filled shulkers) for instant /sell profit
    public double sellMultiplier = 1.0;               // Your DonutSMP personal /sell multiplier (e.g. 1.0x, 1.5x, 2.4x)
    public double minSlashSellProfit = 10_000.0;      // Minimum guaranteed net profit ($) via /sell to trigger /SELL alert
    public boolean autoLearnSellPrices = true;        // Automatically learn exact server /sell prices from /sell GUI & /worth
    public boolean serverShowsMultipliedWorth = false;// If DonutSMP displays already-multiplied Value in /sell, divide before saving base price

    // Alerts & overlays
    public boolean highlightAhSlots = true;
    public boolean showAhSidePanel = true;
    public boolean injectTooltips = true;
    public boolean soundAlerts = true;
    public boolean chatAlerts = true;
    public boolean hudToasts = true;
    public boolean showHudPill = true;

    // Appearance
    public ThemePreset theme = ThemePreset.MIDNIGHT_GOLD;
    public int accentColor = 0xF5A623;
    public int backgroundOpacity = 94; // 60 - 100
    public boolean dimWorldInGui = true;
    public int guiX = -1;
    public int guiY = -1;

    private static Path configDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("donutflipper");
    }

    private static Path configFile() {
        return configDir().resolve("config.json");
    }

    public static FlipperConfig load() {
        Path file = configFile();
        if (Files.exists(file)) {
            try {
                String json = Files.readString(file);
                FlipperConfig loaded = GSON.fromJson(json, FlipperConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            } catch (Exception e) {
                DonutFlipperMod.LOGGER.warn("Failed to load DonutFlipper config, using defaults", e);
            }
        }
        FlipperConfig cfg = new FlipperConfig();
        cfg.save();
        return cfg;
    }

    public void sanitize() {
        if (valuationMode == null) valuationMode = ValuationMode.HYBRID;
        if (theme == null) theme = ThemePreset.MIDNIGHT_GOLD;
        minProfitPercent = Math.clamp(minProfitPercent, 1.0, 200.0);
        snipeProfitPercent = Math.clamp(snipeProfitPercent, minProfitPercent + 5.0, 300.0);
        minProfitDollars = Math.max(0.0, minProfitDollars);
        ahTaxPercent = Math.clamp(ahTaxPercent, 0.0, 25.0);
        minMarketSamples = Math.clamp(minMarketSamples, 1, 20);
        scamMultiplier = Math.clamp(scamMultiplier, 1.5, 25.0);
        sellMultiplier = Math.clamp(sellMultiplier, 1.0, 5.0);
        minSlashSellProfit = Math.max(1.0, minSlashSellProfit);
        backgroundOpacity = Math.clamp(backgroundOpacity, 55, 100);
    }

    public void save() {
        try {
            Files.createDirectories(configDir());
            Files.writeString(configFile(), GSON.toJson(this));
        } catch (IOException e) {
            DonutFlipperMod.LOGGER.warn("Failed to save DonutFlipper config", e);
        }
    }
}
