package com.donutflipper.market;

import com.donutflipper.DonutFlipperMod;
import com.donutflipper.config.FlipperConfig;
import com.donutflipper.util.PriceFormat;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Stores base DonutSMP /sell menu prices per item ID and automatically learns live server rates
 * whenever the player opens /sell, views item "Value:/Worth:" lore, or runs /worth in chat.
 */
public class SellPriceDatabase {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum SellCategory {
        FARM("Farm & Crops", 0x10B981),
        ORES("Ores & Gems", 0x38BDF8),
        MOBS("Mob Drops", 0xC06CFF),
        BLOCKS("Blocks & Misc", 0xF5A623),
        CUSTOM("Custom", 0x00E5FF);

        public final String label;
        public final int color;

        SellCategory(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    public static class SellPriceEntry {
        public String itemId;
        public String displayName;
        public double baseUnitPrice; // Base /sell price per 1 item (at 1.0x multiplier)
        public SellCategory category;
        public String source;        // "Preset", "Auto (/sell)", "Auto (/worth)", "Auto (Lore)", "Manual"
        public boolean enabled;
        public long updatedAtMs;

        public SellPriceEntry() {
        }

        public SellPriceEntry(String itemId, String displayName, double baseUnitPrice, SellCategory category, String source) {
            this.itemId = itemId;
            this.displayName = displayName;
            this.baseUnitPrice = baseUnitPrice;
            this.category = category == null ? SellCategory.CUSTOM : category;
            this.source = source == null ? "Preset" : source;
            this.enabled = true;
            this.updatedAtMs = System.currentTimeMillis();
        }
    }

    private final Map<String, SellPriceEntry> entries = new LinkedHashMap<>();
    private boolean dirty = false;
    private long lastSaveMs = 0L;

    private static Path filePath() {
        return FabricLoader.getInstance().getConfigDir().resolve("donutflipper").resolve("sell_prices.json");
    }

    public void load() {
        entries.clear();
        Path file = filePath();
        if (Files.exists(file)) {
            try {
                String json = Files.readString(file);
                Type mapType = new TypeToken<LinkedHashMap<String, SellPriceEntry>>() {}.getType();
                Map<String, SellPriceEntry> loaded = GSON.fromJson(json, mapType);
                if (loaded != null && !loaded.isEmpty()) {
                    for (SellPriceEntry e : loaded.values()) {
                        if (e.category == null) e.category = SellCategory.CUSTOM;
                        if (e.source == null) e.source = "Preset";
                        entries.put(e.itemId.toLowerCase(Locale.ROOT), e);
                    }
                    return;
                }
            } catch (Exception e) {
                DonutFlipperMod.LOGGER.warn("Failed to load sell_prices.json, resetting defaults", e);
            }
        }
        populateDefaults();
        save();
    }

    public void resetDefaults() {
        entries.clear();
        populateDefaults();
        save();
    }

    private void populateDefaults() {
        // Farm & Crops (high-volume DonutSMP /sell items; auto-updated live when you open /sell or run /worth!)
        addPreset("minecraft:dried_kelp_block", "Dried Kelp Block", 900, SellCategory.FARM);
        addPreset("minecraft:dried_kelp", "Dried Kelp", 100, SellCategory.FARM);
        addPreset("minecraft:kelp", "Kelp", 40, SellCategory.FARM);
        addPreset("minecraft:bone_block", "Bone Block", 12_000, SellCategory.FARM);
        addPreset("minecraft:bone_meal", "Bone Meal", 1_300, SellCategory.FARM);
        addPreset("minecraft:bone", "Bone", 4_000, SellCategory.FARM);
        addPreset("minecraft:sugar_cane", "Sugar Cane", 75, SellCategory.FARM);
        addPreset("minecraft:bamboo", "Bamboo", 35, SellCategory.FARM);
        addPreset("minecraft:cactus", "Cactus", 85, SellCategory.FARM);
        addPreset("minecraft:pumpkin", "Pumpkin", 120, SellCategory.FARM);
        addPreset("minecraft:melon", "Melon Block", 130, SellCategory.FARM);
        addPreset("minecraft:melon_slice", "Melon Slice", 15, SellCategory.FARM);
        addPreset("minecraft:nether_wart", "Nether Wart", 180, SellCategory.FARM);
        addPreset("minecraft:chorus_fruit", "Chorus Fruit", 250, SellCategory.FARM);
        addPreset("minecraft:sweet_berries", "Sweet Berries", 60, SellCategory.FARM);

        // Ores & Gems
        addPreset("minecraft:iron_block", "Iron Block", 14_000, SellCategory.ORES);
        addPreset("minecraft:iron_ingot", "Iron Ingot", 1_550, SellCategory.ORES);
        addPreset("minecraft:gold_block", "Gold Block", 18_000, SellCategory.ORES);
        addPreset("minecraft:gold_ingot", "Gold Ingot", 2_000, SellCategory.ORES);
        addPreset("minecraft:diamond_block", "Diamond Block", 140_000, SellCategory.ORES);
        addPreset("minecraft:diamond", "Diamond", 15_500, SellCategory.ORES);
        addPreset("minecraft:emerald_block", "Emerald Block", 45_000, SellCategory.ORES);
        addPreset("minecraft:emerald", "Emerald", 5_000, SellCategory.ORES);
        addPreset("minecraft:netherite_block", "Netherite Block", 9_000_000, SellCategory.ORES);
        addPreset("minecraft:netherite_ingot", "Netherite Ingot", 1_000_000, SellCategory.ORES);
        addPreset("minecraft:netherite_scrap", "Netherite Scrap", 220_000, SellCategory.ORES);
        addPreset("minecraft:ancient_debris", "Ancient Debris", 220_000, SellCategory.ORES);
        addPreset("minecraft:quartz_block", "Quartz Block", 600, SellCategory.ORES);
        addPreset("minecraft:quartz", "Nether Quartz", 150, SellCategory.ORES);
        addPreset("minecraft:glowstone", "Glowstone", 500, SellCategory.ORES);
        addPreset("minecraft:glowstone_dust", "Glowstone Dust", 125, SellCategory.ORES);
        addPreset("minecraft:redstone_block", "Redstone Block", 900, SellCategory.ORES);
        addPreset("minecraft:lapis_block", "Lapis Block", 1_100, SellCategory.ORES);
        addPreset("minecraft:coal_block", "Coal Block", 700, SellCategory.ORES);

        // Mob Drops
        addPreset("minecraft:gunpowder", "Gunpowder", 350, SellCategory.MOBS);
        addPreset("minecraft:blaze_rod", "Blaze Rod", 1_200, SellCategory.MOBS);
        addPreset("minecraft:ender_pearl", "Ender Pearl", 450, SellCategory.MOBS);
        addPreset("minecraft:slime_ball", "Slime Ball", 400, SellCategory.MOBS);
        addPreset("minecraft:magma_cream", "Magma Cream", 600, SellCategory.MOBS);
        addPreset("minecraft:string", "String", 110, SellCategory.MOBS);
        addPreset("minecraft:rotten_flesh", "Rotten Flesh", 65, SellCategory.MOBS);
        addPreset("minecraft:spider_eye", "Spider Eye", 120, SellCategory.MOBS);
        addPreset("minecraft:phantom_membrane", "Phantom Membrane", 900, SellCategory.MOBS);
        addPreset("minecraft:ghast_tear", "Ghast Tear", 2_500, SellCategory.MOBS);
        addPreset("minecraft:prismarine_shard", "Prismarine Shard", 300, SellCategory.MOBS);
        addPreset("minecraft:prismarine_crystals", "Prismarine Crystals", 400, SellCategory.MOBS);
        addPreset("minecraft:shulker_shell", "Shulker Shell", 120_000, SellCategory.MOBS);
        addPreset("minecraft:totem_of_undying", "Totem of Undying", 15_000, SellCategory.MOBS);
        addPreset("minecraft:wither_skeleton_skull", "Wither Skeleton Skull", 650_000, SellCategory.MOBS);
        addPreset("minecraft:nether_star", "Nether Star", 3_500_000, SellCategory.MOBS);

        // Blocks & Misc
        addPreset("minecraft:obsidian", "Obsidian", 450, SellCategory.BLOCKS);
        addPreset("minecraft:crying_obsidian", "Crying Obsidian", 1_200, SellCategory.BLOCKS);
        addPreset("minecraft:amethyst_shard", "Amethyst Shard", 150, SellCategory.BLOCKS);
        addPreset("minecraft:honey_bottle", "Honey Bottle", 350, SellCategory.BLOCKS);
        addPreset("minecraft:honeycomb", "Honeycomb", 250, SellCategory.BLOCKS);
    }

    private void addPreset(String itemId, String name, double price, SellCategory cat) {
        entries.put(itemId.toLowerCase(Locale.ROOT), new SellPriceEntry(itemId, name, price, cat, "Preset"));
    }

    public void save() {
        dirty = false;
        lastSaveMs = System.currentTimeMillis();
        try {
            Path file = filePath();
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(entries));
        } catch (IOException e) {
            DonutFlipperMod.LOGGER.warn("Failed to save sell_prices.json", e);
        }
    }

    public void tickSave() {
        if (dirty && System.currentTimeMillis() - lastSaveMs > 8_000L) {
            save();
        }
    }

    /**
     * Returns the effective /sell unit price (baseUnitPrice * sellMultiplier), or -1 if unknown/disabled.
     */
    public double getEffectiveUnitPrice(String itemId, double multiplier) {
        if (itemId == null || itemId.isEmpty()) return -1;
        SellPriceEntry entry = entries.get(itemId.toLowerCase(Locale.ROOT));
        if (entry == null || !entry.enabled || entry.baseUnitPrice <= 0) return -1;
        return entry.baseUnitPrice * Math.max(1.0, multiplier);
    }

    public SellPriceEntry getEntry(String itemId) {
        if (itemId == null) return null;
        return entries.get(itemId.toLowerCase(Locale.ROOT));
    }

    /**
     * Sets a manual /sell base unit price (from ClickGUI or /df setsell).
     */
    public void setManualPrice(String itemId, String displayName, double baseUnitPrice, SellCategory category) {
        if (itemId == null || itemId.isEmpty() || baseUnitPrice <= 0) return;
        String key = itemId.toLowerCase(Locale.ROOT);
        SellPriceEntry existing = entries.get(key);
        if (existing != null) {
            existing.baseUnitPrice = baseUnitPrice;
            existing.source = "Manual";
            existing.enabled = true;
            existing.updatedAtMs = System.currentTimeMillis();
        } else {
            entries.put(key, new SellPriceEntry(
                    key,
                    (displayName == null || displayName.isEmpty()) ? AuctionParser.prettifyItemId(key) : displayName,
                    baseUnitPrice,
                    category != null ? category : SellCategory.CUSTOM,
                    "Manual"
            ));
        }
        save();
    }

    public void removeEntry(String itemId) {
        if (itemId != null && entries.remove(itemId.toLowerCase(Locale.ROOT)) != null) {
            save();
        }
    }

    /**
     * Records an auto-learned /sell price from /sell GUI, item lore, or /worth chat.
     * Respects manually pinned user prices unless updated from the /sell GUI directly.
     */
    public boolean learnUnitPrice(String itemId, String displayName, double observedUnitPrice, String source, FlipperConfig cfg) {
        if (itemId == null || itemId.isEmpty() || !Double.isFinite(observedUnitPrice) || observedUnitPrice <= 0) {
            return false;
        }
        double baseUnit = (cfg != null && cfg.serverShowsMultipliedWorth && cfg.sellMultiplier > 1.0)
                ? (observedUnitPrice / cfg.sellMultiplier)
                : observedUnitPrice;

        String key = itemId.toLowerCase(Locale.ROOT);
        SellPriceEntry existing = entries.get(key);
        if (existing != null) {
            // Don't overwrite manual overrides from passive lore scans, only update Preset or previous Auto entries
            if ("Manual".equals(existing.source) && "Auto (Lore)".equals(source)) {
                return false;
            }
            if (Math.abs(existing.baseUnitPrice - baseUnit) / Math.max(1.0, baseUnit) < 0.005 && source.equals(existing.source)) {
                return false;
            }
            existing.baseUnitPrice = baseUnit;
            existing.source = source;
            existing.updatedAtMs = System.currentTimeMillis();
        } else {
            entries.put(key, new SellPriceEntry(
                    key,
                    (displayName == null || displayName.isEmpty()) ? AuctionParser.prettifyItemId(key) : displayName,
                    baseUnit,
                    SellCategory.CUSTOM,
                    source
            ));
        }
        dirty = true;
        return true;
    }

    /**
     * Scans a DonutSMP /sell GUI screen (including worth lore on player inventory items while /sell is open)
     * and auto-learns exact server /sell prices per item.
     */
    public int learnFromSellScreen(AbstractContainerScreen<?> screen, FlipperConfig cfg) {
        if (cfg == null || !cfg.autoLearnSellPrices) return 0;
        int learned = 0;
        for (Slot slot : screen.getMenu().slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) continue;
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore == null || lore.lines().isEmpty()) continue;

            double worth = -1;
            for (Component lineComp : lore.lines()) {
                double w = PriceFormat.extractWorthPrice(lineComp.getString());
                if (w > 0) {
                    worth = w;
                    break;
                }
            }
            if (worth <= 0) continue;

            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            // Skip GUI glass panes / barriers / buttons
            if (itemId.contains("stained_glass") || itemId.equals("minecraft:barrier")) continue;

            double unitWorth = worth / Math.max(1, stack.getCount());
            String name = PriceFormat.stripFormatting(stack.getHoverName().getString());
            if (learnUnitPrice(itemId, name, unitWorth, "Auto (/sell)", cfg)) {
                learned++;
            }
        }
        return learned;
    }

    /**
     * Listens to server chat messages (e.g. from running /worth while holding an item)
     * and learns the held item's exact /sell unit price automatically.
     */
    public String learnFromWorthChat(String rawMessage, ItemStack heldStack, FlipperConfig cfg) {
        if (cfg == null || !cfg.autoLearnSellPrices || heldStack == null || heldStack.isEmpty()) return null;
        String clean = PriceFormat.stripFormatting(rawMessage);
        String lower = clean.toLowerCase(Locale.ROOT);
        // Ignore our own DonutFlipper chat messages
        if (lower.startsWith("[donutflipper]")) return null;
        if (!lower.contains("worth") && !lower.contains("sell value") && !lower.contains("sell price")) return null;

        double val = PriceFormat.extractWorthPrice(clean);
        if (val <= 0) return null;

        String itemId = BuiltInRegistries.ITEM.getKey(heldStack.getItem()).toString();
        String name = PriceFormat.stripFormatting(heldStack.getHoverName().getString());

        // If message says "each" or "per item", it's already unit price; otherwise divide by held stack size if > 1 and message says "stack"/"total"/"x<count>"
        double unitPrice = val;
        if (heldStack.getCount() > 1 && !lower.contains("each") && !lower.contains("per ")) {
            if (lower.contains("total") || lower.contains("stack") || lower.contains(heldStack.getCount() + "x") || lower.contains("x" + heldStack.getCount())) {
                unitPrice = val / heldStack.getCount();
            }
        }

        if (learnUnitPrice(itemId, name, unitPrice, "Auto (/worth)", cfg)) {
            save();
            return name + " (" + PriceFormat.format(unitPrice) + " ea)";
        }
        return null;
    }

    public List<SellPriceEntry> getSortedEntries() {
        List<SellPriceEntry> list = new ArrayList<>(entries.values());
        list.sort(Comparator.comparing((SellPriceEntry e) -> !"Manual".equals(e.source) && !e.source.startsWith("Auto"))
                .thenComparing(e -> e.category.ordinal())
                .thenComparingDouble((SellPriceEntry e) -> e.baseUnitPrice).reversed());
        return list;
    }

    public int getTrackedCount() {
        return entries.size();
    }
}
