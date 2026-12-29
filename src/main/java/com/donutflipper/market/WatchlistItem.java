package com.donutflipper.market;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A tracked valuable DonutSMP item with editable target buy price and expected resale value.
 */
public class WatchlistItem {
    public enum Category {
        LUXURY("Luxury", 0xF5A623),
        SPAWNERS("Spawners", 0xC06CFF),
        COMMODITIES("Commodities", 0x38BDF8),
        GEAR("Gear & Books", 0x10B981),
        CUSTOM("Custom", 0xFB7185);

        public final String label;
        public final int color;

        Category(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    public String id;
    public String displayName;
    public String itemId;        // e.g. "minecraft:elytra"
    public String keyword;       // optional case-insensitive match on name/lore (e.g. "skeleton")
    public Category category;
    public boolean enabled;
    public double maxBuyPrice;   // per unit: alert if listed <= this
    public double estSellPrice;  // per unit: expected resale value

    public WatchlistItem() {
    }

    public WatchlistItem(String id, String displayName, String itemId, String keyword, Category category, double maxBuyPrice, double estSellPrice) {
        this.id = id;
        this.displayName = displayName;
        this.itemId = itemId;
        this.keyword = keyword == null ? "" : keyword;
        this.category = category == null ? Category.CUSTOM : category;
        this.enabled = true;
        this.maxBuyPrice = maxBuyPrice;
        this.estSellPrice = estSellPrice;
    }

    /**
     * Checks whether a scanned listing matches this watchlist entry.
     */
    public boolean matches(String listingItemId, String searchableText) {
        if (!enabled) return false;
        if (itemId != null && !itemId.isEmpty() && !itemId.equalsIgnoreCase(listingItemId)) {
            return false;
        }
        if (keyword != null && !keyword.isBlank()) {
            String hay = searchableText == null ? "" : searchableText.toLowerCase(Locale.ROOT);
            for (String token : keyword.toLowerCase(Locale.ROOT).split("\\s+")) {
                if (!token.isEmpty() && !hay.contains(token)) {
                    return false;
                }
            }
        }
        return true;
    }

    public int specificityScore() {
        int score = 0;
        if (itemId != null && !itemId.isEmpty()) score += 2;
        if (keyword != null && !keyword.isBlank()) score += 5 + keyword.length();
        return score;
    }

    /**
     * Curated default valuable DonutSMP items. Players can adjust every price inline in the ClickGUI
     * as the DonutSMP economy shifts, and auto-learned AH averages refine them automatically.
     */
    public static List<WatchlistItem> createDefaults() {
        List<WatchlistItem> list = new ArrayList<>();
        // Luxury / Rare
        list.add(new WatchlistItem("elytra", "Elytra", "minecraft:elytra", "", Category.LUXURY, 450_000_000, 560_000_000));
        list.add(new WatchlistItem("heavy_core", "Heavy Core", "minecraft:heavy_core", "", Category.LUXURY, 35_000_000, 48_000_000));
        list.add(new WatchlistItem("mace", "Mace", "minecraft:mace", "", Category.LUXURY, 40_000_000, 55_000_000));
        list.add(new WatchlistItem("dragon_egg", "Dragon Egg", "minecraft:dragon_egg", "", Category.LUXURY, 250_000_000, 340_000_000));
        list.add(new WatchlistItem("dragon_head", "Dragon Head", "minecraft:dragon_head", "", Category.LUXURY, 12_000_000, 17_000_000));
        list.add(new WatchlistItem("beacon", "Beacon", "minecraft:beacon", "", Category.LUXURY, 6_000_000, 8_500_000));
        list.add(new WatchlistItem("nether_star", "Nether Star", "minecraft:nether_star", "", Category.LUXURY, 5_500_000, 7_800_000));
        list.add(new WatchlistItem("conduit", "Conduit", "minecraft:conduit", "", Category.LUXURY, 4_000_000, 5_800_000));
        list.add(new WatchlistItem("enchanted_golden_apple", "Enchanted Golden Apple", "minecraft:enchanted_golden_apple", "", Category.LUXURY, 1_500_000, 2_200_000));
        list.add(new WatchlistItem("wither_skull", "Wither Skeleton Skull", "minecraft:wither_skeleton_skull", "", Category.LUXURY, 1_200_000, 1_800_000));

        // Spawners (high-volume DonutSMP flips)
        list.add(new WatchlistItem("spawner_skeleton", "Skeleton Spawner", "minecraft:spawner", "skeleton", Category.SPAWNERS, 1_400_000, 2_000_000));
        list.add(new WatchlistItem("spawner_iron_golem", "Iron Golem Spawner", "minecraft:spawner", "iron golem", Category.SPAWNERS, 3_500_000, 4_800_000));
        list.add(new WatchlistItem("spawner_blaze", "Blaze Spawner", "minecraft:spawner", "blaze", Category.SPAWNERS, 1_800_000, 2_500_000));
        list.add(new WatchlistItem("spawner_creeper", "Creeper Spawner", "minecraft:spawner", "creeper", Category.SPAWNERS, 2_200_000, 3_000_000));
        list.add(new WatchlistItem("spawner_piglin", "Piglin Spawner", "minecraft:spawner", "piglin", Category.SPAWNERS, 2_000_000, 2_800_000));
        list.add(new WatchlistItem("spawner_enderman", "Enderman Spawner", "minecraft:spawner", "enderman", Category.SPAWNERS, 2_400_000, 3_300_000));
        list.add(new WatchlistItem("spawner_any", "Mob Spawner (Any)", "minecraft:spawner", "", Category.SPAWNERS, 900_000, 1_400_000));

        // Commodities & Storage
        list.add(new WatchlistItem("netherite_block", "Netherite Block", "minecraft:netherite_block", "", Category.COMMODITIES, 14_000_000, 18_500_000));
        list.add(new WatchlistItem("netherite_ingot", "Netherite Ingot", "minecraft:netherite_ingot", "", Category.COMMODITIES, 1_500_000, 2_100_000));
        list.add(new WatchlistItem("ancient_debris", "Ancient Debris", "minecraft:ancient_debris", "", Category.COMMODITIES, 350_000, 500_000));
        list.add(new WatchlistItem("netherite_upgrade", "Netherite Upgrade Template", "minecraft:netherite_upgrade_smithing_template", "", Category.COMMODITIES, 800_000, 1_250_000));
        list.add(new WatchlistItem("shulker_box", "Shulker Box", "minecraft:shulker_box", "", Category.COMMODITIES, 400_000, 650_000));
        list.add(new WatchlistItem("shulker_shell", "Shulker Shell", "minecraft:shulker_shell", "", Category.COMMODITIES, 180_000, 300_000));
        list.add(new WatchlistItem("diamond_block", "Diamond Block", "minecraft:diamond_block", "", Category.COMMODITIES, 180_000, 260_000));

        // Gear & Books
        list.add(new WatchlistItem("trident", "Trident", "minecraft:trident", "", Category.GEAR, 1_800_000, 2_600_000));
        list.add(new WatchlistItem("totem", "Totem of Undying", "minecraft:totem_of_undying", "", Category.GEAR, 350_000, 550_000));
        list.add(new WatchlistItem("mending_book", "Mending Book", "minecraft:enchanted_book", "mending", Category.GEAR, 450_000, 750_000));
        list.add(new WatchlistItem("wind_burst_book", "Wind Burst Book", "minecraft:enchanted_book", "wind burst", Category.GEAR, 6_000_000, 8_800_000));

        return list;
    }
}
