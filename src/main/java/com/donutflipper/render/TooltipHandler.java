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

            if (eval.isScam()) {
                lines.add(Component.literal("━━━ ⚠ SCAM WARNING ⚠ ━━━").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
                lines.add(Component.literal("✖ DO NOT BUY THIS LISTING!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
                if (eval.scamReason() != null && !eval.scamReason().isEmpty()) {
                    lines.add(Component.literal(eval.scamReason()).withStyle(ChatFormatting.YELLOW));
                }
                if (eval.estimatedTotalResale() > 0) {
                    lines.add(Component.literal("Normal Value: ").withStyle(ChatFormatting.GRAY)
                            .append(Component.literal(PriceFormat.format(eval.estimatedTotalResale())).withStyle(ChatFormatting.AQUA))
                            .append(Component.literal("  vs Listed: ").withStyle(ChatFormatting.GRAY))
                            .append(Component.literal(PriceFormat.format(listing.totalPrice())).withStyle(ChatFormatting.RED, ChatFormatting.BOLD)));
                }
                lines.add(Component.literal("Detected by: ").withStyle(ChatFormatting.DARK_GRAY)
                        .append(Component.literal(eval.sourceLabel()).withStyle(ChatFormatting.GRAY)));
                return;
            }

            if (eval.isSlashSellProfit()) {
                String roiStr = String.format(Locale.US, "+%.1f%% ROI", eval.roiPercent());
                lines.add(Component.literal("━━━ ⚡ INSTANT /SELL PROFIT ━━━").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
                lines.add(Component.literal("⚡ BUY & /SELL NOW! ")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
                        .append(Component.literal("(" + PriceFormat.formatSigned(eval.slashSellProfit()) + " | " + roiStr + ")")
                                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)));
                lines.add(Component.literal("/sell Payout: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(PriceFormat.format(eval.slashSellTotal())).withStyle(ChatFormatting.AQUA))
                        .append(Component.literal("  (0% tax, guaranteed instant cash!)").withStyle(ChatFormatting.DARK_GRAY)));
                lines.add(Component.literal("Source: ").withStyle(ChatFormatting.DARK_GRAY)
                        .append(Component.literal(eval.sourceLabel()).withStyle(ChatFormatting.GRAY)));
                return;
            }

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

            if (eval.slashSellTotal() > 0) {
                lines.add(Component.literal("/sell Payout: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal(PriceFormat.format(eval.slashSellTotal())).withStyle(ChatFormatting.AQUA))
                        .append(Component.literal(" (" + PriceFormat.formatSigned(eval.slashSellProfit()) + " vs AH)")
                                .withStyle(eval.slashSellProfit() >= 0 ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)));
            }

            lines.add(Component.literal("Source: ").withStyle(ChatFormatting.DARK_GRAY)
                    .append(Component.literal(eval.sourceLabel()).withStyle(ChatFormatting.GRAY)));
        });
    }
}
