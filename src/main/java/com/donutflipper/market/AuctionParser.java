package com.donutflipper.market;

import com.donutflipper.config.FlipperConfig;
import com.donutflipper.util.PriceFormat;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Inspects DonutSMP Auction House container screens and extracts structured listing data from item lore/components.
 */
public final class AuctionParser {
    private static final Pattern SELLER_PATTERN = Pattern.compile("(?i)(?:seller|listed\\s*by|owner|player)\\s*[:\\-]?\\s*([a-zA-Z0-9_\\.]{2,20})");
    private static final Pattern TIME_PATTERN = Pattern.compile("(?i)(?:time\\s*left|expires?\\s*in|ending\\s*in|duration)\\s*[:\\-]?\\s*(.+)");

    private static final List<String> KNOWN_SPAWNER_MOBS = List.of(
            "iron golem", "wither skeleton", "zombified piglin", "piglin brute", "cave spider",
            "magma cube", "elder guardian", "snow golem", "skeleton", "creeper", "blaze",
            "piglin", "enderman", "zombie", "spider", "witch", "slime", "ghast", "guardian",
            "pig", "cow", "sheep", "chicken", "villager", "hoglin", "phantom", "pillager",
            "evoker", "vindicator", "warden", "breeze", "bogged"
    );

    private static final Set<String> KEY_ENCHANTS = Set.of(
            "mending", "protection", "sharpness", "efficiency", "fortune", "silk_touch",
            "unbreaking", "looting", "feather_falling", "wind_burst", "density", "breach",
            "swift_sneak", "soul_speed", "infinity", "power", "flame", "punch", "loyalty",
            "riptide", "channeling", "thorns", "depth_strider", "frost_walker", "respiration"
    );

    public record AuctionListing(
            int slotIndex,
            ItemStack stack,
            String itemId,
            String marketKey,
            String displayName,
            String searchableText,
            int count,
            double totalPrice,
            double unitPrice,
            double loreWorthTotal,
            String seller,
            String timeLeft,
            boolean filledShulker,
            List<ItemStack> shulkerContents,
            String signature
    ) {
    }

    private AuctionParser() {
    }

    /**
     * Checks whether the currently open screen is an Auction House / Market screen.
     */
    public static boolean isAuctionScreen(Screen screen, FlipperConfig config) {
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            return false;
        }
        if (config != null && config.scanAllChests) {
            return true;
        }
        String title = PriceFormat.stripFormatting(containerScreen.getTitle().getString()).toLowerCase(Locale.ROOT);
        if (title.isEmpty()) return false;

        return title.contains("auction")
                || title.contains("/ah")
                || title.startsWith("ah ")
                || title.contains(" ah ")
                || title.endsWith(" ah")
                || title.contains("market")
                || title.contains("bazaar")
                || title.contains("orders")
                || title.contains("donut");
    }

    /**
     * Checks whether the currently open screen is DonutSMP's /sell menu GUI (e.g. "Sell Menu", "Sell Items", "Sell").
     */
    public static boolean isSellMenuScreen(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            return false;
        }
        String title = PriceFormat.stripFormatting(containerScreen.getTitle().getString()).toLowerCase(Locale.ROOT);
        if (title.isEmpty()) return false;
        if (title.contains("auction") || title.contains("/ah")) return false;
        return title.equals("sell")
                || title.contains("sell menu")
                || title.contains("sell items")
                || title.contains("sell gui")
                || title.contains("/sell")
                || title.contains("worth");
    }

    /**
     * Attempts to parse an Auction House listing from an ItemStack in a given slot.
     * Returns null if the item has no price in its lore (e.g. navigation buttons, glass panes, player inventory).
     */
    public static AuctionListing parseSlot(int slotIndex, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;

        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        // Skip common GUI filler items unless they somehow have a valid labeled price
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) {
            return null;
        }

        double labeledPrice = -1;
        double fallbackDollarPrice = -1;
        double loreWorthTotal = -1;
        String seller = "";
        String timeLeft = "";
        StringBuilder loreText = new StringBuilder();

        for (Component lineComp : lore.lines()) {
            String clean = PriceFormat.stripFormatting(lineComp.getString());
            if (clean.isEmpty()) continue;
            loreText.append(' ').append(clean);

            if (loreWorthTotal <= 0) {
                double w = PriceFormat.extractWorthPrice(clean);
                if (w > 0) loreWorthTotal = w;
            }
            if (labeledPrice <= 0) {
                double p = PriceFormat.extractLabeledPrice(clean);
                if (p > 0) labeledPrice = p;
            }
            if (fallbackDollarPrice <= 0) {
                double p = PriceFormat.extractDollarPrice(clean);
                if (p > 0) fallbackDollarPrice = p;
            }
            if (seller.isEmpty()) {
                Matcher sm = SELLER_PATTERN.matcher(clean);
                if (sm.find()) {
                    seller = sm.group(1);
                }
            }
            if (timeLeft.isEmpty()) {
                Matcher tm = TIME_PATTERN.matcher(clean);
                if (tm.find()) {
                    timeLeft = tm.group(1).trim();
                }
            }
        }

        double totalPrice = labeledPrice > 0 ? labeledPrice : fallbackDollarPrice;
        if (totalPrice <= 0) {
            return null;
        }

        String hoverName = PriceFormat.stripFormatting(stack.getHoverName().getString());
        String searchable = (hoverName + " " + loreText).trim();
        int count = Math.max(1, stack.getCount());
        double unitPrice = totalPrice / count;

        // Inspect shulker box contents if present
        List<ItemStack> shulkerContents = new ArrayList<>();
        boolean filledShulker = false;
        if (itemId.contains("shulker_box")) {
            ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
            if (contents != null) {
                contents.nonEmptyItemCopyStream().forEach(shulkerContents::add);
                filledShulker = !shulkerContents.isEmpty();
            }
        }

        String marketKey = buildMarketKey(itemId, stack, searchable, filledShulker);
        String displayName = buildCleanDisplayName(itemId, hoverName, searchable, filledShulker, shulkerContents.size());

        // Stable listing signature to avoid double-counting on repeated ticks/refreshes
        String sig = marketKey + "|" + count + "|" + Math.round(totalPrice) + "|" + seller.toLowerCase(Locale.ROOT);

        return new AuctionListing(
                slotIndex,
                stack.copy(),
                itemId,
                marketKey,
                displayName,
                searchable,
                count,
                totalPrice,
                unitPrice,
                loreWorthTotal,
                seller.isEmpty() ? "Unknown" : seller,
                timeLeft,
                filledShulker,
                shulkerContents,
                sig
        );
    }

    private static String buildMarketKey(String itemId, ItemStack stack, String searchable, boolean filledShulker) {
        // 1. Spawners: differentiate by mob type
        if (itemId.equals("minecraft:spawner")) {
            String lower = searchable.toLowerCase(Locale.ROOT);
            for (String mob : KNOWN_SPAWNER_MOBS) {
                if (lower.contains(mob)) {
                    return "minecraft:spawner:" + mob.replace(' ', '_');
                }
            }
            return "minecraft:spawner:generic";
        }

        // 2. Filled Shulkers get their own key so they never skew empty shulker prices
        if (filledShulker) {
            return itemId + ":filled";
        }

        // 3. Normalize colored shulker boxes together for market baseline
        if (itemId.endsWith("_shulker_box")) {
            return "minecraft:shulker_box";
        }

        // 4. Enchanted books & notable enchanted gear
        TreeSet<String> enchantTags = new TreeSet<>();
        collectEnchantTags(stack.get(DataComponents.STORED_ENCHANTMENTS), enchantTags);
        collectEnchantTags(stack.get(DataComponents.ENCHANTMENTS), enchantTags);

        if (!enchantTags.isEmpty()) {
            if (itemId.equals("minecraft:enchanted_book")) {
                return itemId + ":" + String.join("+", enchantTags);
            }
            return itemId + ":ench:" + String.join("+", enchantTags);
        }

        return itemId;
    }

    private static void collectEnchantTags(ItemEnchantments enchants, Set<String> out) {
        if (enchants == null || enchants.isEmpty()) return;
        for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchants.entrySet()) {
            String reg = entry.getKey().getRegisteredName();
            int colon = reg.indexOf(':');
            String path = colon >= 0 ? reg.substring(colon + 1) : reg;
            if (KEY_ENCHANTS.contains(path) || out.size() < 2) {
                out.add(path + "_" + entry.getIntValue());
            }
        }
    }

    private static String buildCleanDisplayName(String itemId, String hoverName, String searchable, boolean filledShulker, int shulkerSlotCount) {
        if (itemId.equals("minecraft:spawner")) {
            String lower = searchable.toLowerCase(Locale.ROOT);
            for (String mob : KNOWN_SPAWNER_MOBS) {
                if (lower.contains(mob)) {
                    return capitalizeWords(mob) + " Spawner";
                }
            }
        }
        String base = hoverName.isEmpty() ? prettifyItemId(itemId) : hoverName;
        if (filledShulker) {
            return base + " (" + shulkerSlotCount + " stacks)";
        }
        return base;
    }

    public static String prettifyItemId(String itemId) {
        if (itemId == null || itemId.isEmpty()) return "Unknown Item";
        int colon = itemId.indexOf(':');
        String path = colon >= 0 ? itemId.substring(colon + 1) : itemId;
        return capitalizeWords(path.replace('_', ' '));
    }

    private static String capitalizeWords(String input) {
        String[] parts = input.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) sb.append(p.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }
}
