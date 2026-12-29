package com.donutflipper.render;

import com.donutflipper.DonutFlipperMod;
import com.donutflipper.config.FlipperConfig;
import com.donutflipper.market.AuctionParser;
import com.donutflipper.market.FlipAnalyzer;
import com.donutflipper.util.PriceFormat;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * Injects DonutFlipper price evaluation & profit breakdown directly into hovered Auction House item tooltips.
 */
public final class TooltipHandler {
    private TooltipHandler() {
    }

    public static void register() {
        ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> {
            DonutFlipperMod mod = DonutFlipperMod.getInstance();
            if (mod == null) return;
            FlipperConfig cfg = mod.getConfig();
            if (!cfg.enabled || !cfg.injectTooltips) return;

            Minecraft mc = Minecraft.getInstance();
            if (!AuctionParser.isAuctionScreen(mc.gui.screen(), cfg)) return;

            FlipAnalyzer.FlipEvaluation eval = mod.getFlipAnalyzer().evaluateStackForTooltip(stack);
            if (eval == null) return;

            AuctionParser.AuctionListing listing = eval.listing();
            lines.add(Component.empty());
            lines.add(Component.literal("━━━ DonutFlipper ━━━").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));

            if (eval.tier() == FlipAnalyzer.DealTier.UNKNOWN) {
                lines.add(Component.literal("Status: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(eval.sourceLabel()).withStyle(ChatFormatting.YELLOW)));
                if (listing.count() > 1) {
                    lines.add(Component.literal("Unit Price: ").withStyle(ChatFormatting.GRAY)
                            .append(Component.literal(PriceFormat.format(listing.unitPrice()) + " each").withStyle(ChatFormatting.WHITE)));
                }
                return;
            }

            // Verdict line
            String roiStr = String.format(Locale.US, "%+.1f%% ROI", eval.roiPercent());
            Component verdict = switch (eval.tier()) {
                case SNIPE -> Component.literal("★ SNIPE! BUY IMMEDIATELY ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("(" + PriceFormat.formatSigned(eval.netProfit()) + " | " + roiStr + ")")
                                .withStyle(ChatFormatting.GREEN));
                case BUY -> Component.literal("✔ BUY TO FLIP! ")
                        .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
                        .append(Component.literal("(" + PriceFormat.formatSigned(eval.netProfit()) + " | " + roiStr + ")")
                                .withStyle(ChatFormatting.GREEN));
                case FAIR -> Component.literal("• FAIR PRICE ")
                        .withStyle(ChatFormatting.AQUA)
                        .append(Component.literal("(" + PriceFormat.formatSigned(eval.netProfit()) + " | " + roiStr + ")")
                                .withStyle(ChatFormatting.GRAY));
                default -> Component.literal("✖ OVERPRICED ")
                        .withStyle(ChatFormatting.RED)
                        .append(Component.literal("(" + PriceFormat.formatSigned(eval.netProfit()) + " | " + roiStr + ")")
                                .withStyle(ChatFormatting.DARK_RED));
            };
            lines.add(verdict);

            lines.add(Component.literal("Est. Resale: ").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(PriceFormat.format(eval.estimatedTotalResale())).withStyle(ChatFormatting.AQUA))
                    .append(Component.literal("  (After " + String.format(Locale.US, "%.1f%%", cfg.ahTaxPercent) + " tax: ")
                            .withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.literal(PriceFormat.format(eval.netResaleAfterTax()) + ")").withStyle(ChatFormatting.GRAY)));

            if (listing.count() > 1) {
                lines.add(Component.literal("Per Unit: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(PriceFormat.format(listing.unitPrice())).withStyle(ChatFormatting.YELLOW))
                        .append(Component.literal(" vs Est. ").withStyle(ChatFormatting.GRAY))
                        .append(Component.literal(PriceFormat.format(eval.estimatedUnitValue())).withStyle(ChatFormatting.AQUA)));
            }

            lines.add(Component.literal("Source: ").withStyle(ChatFormatting.DARK_GRAY)
                    .append(Component.literal(eval.sourceLabel()).withStyle(ChatFormatting.GRAY)));
        });
    }
}
