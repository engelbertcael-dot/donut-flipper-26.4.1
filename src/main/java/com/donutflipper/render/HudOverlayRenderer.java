package com.donutflipper.render;

import com.donutflipper.DonutFlipperMod;
import com.donutflipper.config.FlipperConfig;
import com.donutflipper.gui.UiDraw;
import com.donutflipper.market.AuctionParser;
import com.donutflipper.market.FlipAlertManager;
import com.donutflipper.market.FlipAnalyzer;
import com.donutflipper.util.ColorUtil;
import com.donutflipper.util.PriceFormat;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Locale;

/**
 * Renders the compact top-left DonutFlipper status pill and animated top-right BUY alert toasts.
 */
public final class HudOverlayRenderer {
    private HudOverlayRenderer() {
    }

    public static void register() {
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(DonutFlipperMod.MOD_ID, "hud_overlay"),
                HudOverlayRenderer::renderHud
        );
    }

    private static void renderHud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        DonutFlipperMod mod = DonutFlipperMod.getInstance();
        if (mc.player == null || mod == null) return;

        FlipperConfig cfg = mod.getConfig();
        FlipperConfig.ThemePreset theme = cfg.theme;
        int accent = cfg.accentColor;
        float bgAlpha = cfg.backgroundOpacity / 100.0f;
        Font font = mc.font;

        // 1. Compact Top-Left Watermark Pill
        if (cfg.showHudPill) {
            String title = "DONUT FLIPPER";
            int dealCount = mod.getFlipAnalyzer().getSessionDeals().size();
            int scamCount = mod.getFlipAnalyzer().getSessionScams().size();
            String status;
            if (!cfg.enabled) {
                status = "PAUSED";
            } else if (dealCount > 0 && scamCount > 0) {
                status = dealCount + " Flips • " + scamCount + " Scam";
            } else if (dealCount > 0) {
                status = dealCount + " Flips";
            } else if (scamCount > 0) {
                status = scamCount + " Scams Flagged";
            } else {
                status = "Watching AH";
            }
            String keyHint = "[" + mod.getOpenGuiKeyName() + "]";

            int padX = 7;
            int w = padX * 2 + font.width(title) + 6 + font.width(status) + 6 + font.width(keyHint) + 4;
            int h = 18;
            int x = 8;
            int y = 8;

            UiDraw.fillRounded(g, x, y, w, h, 5, ColorUtil.withAlpha(theme.bgBase, bgAlpha));
            UiDraw.outlineRounded(g, x, y, w, h, 5, ColorUtil.withAlpha(theme.border, 0.85f));
            UiDraw.fillRounded(g, x + 2, y + 4, 2, h - 8, 1, ColorUtil.withAlpha(cfg.enabled ? accent : 0xEF4444, 1.0f));

            int tx = x + padX + 2;
            g.text(font, title, tx, y + 5, ColorUtil.withAlpha(theme.textPrimary, 1.0f), false);
            tx += font.width(title) + 6;
            int statusColor = !cfg.enabled ? 0xEF4444 : (dealCount > 0 ? 0x10B981 : (scamCount > 0 ? 0xFF4D6D : ColorUtil.brighten(accent, 0.25f)));
            g.text(font, status, tx, y + 5, ColorUtil.withAlpha(statusColor, 1.0f), false);
            tx += font.width(status) + 6;
            g.text(font, keyHint, tx, y + 5, ColorUtil.withAlpha(theme.textMuted, 0.85f), false);
        }

        // 2. Top-Right BUY Alert Toasts
        if (cfg.hudToasts) {
            List<FlipAlertManager.ToastAlert> toasts = mod.getAlertManager().getActiveToasts();
            if (!toasts.isEmpty()) {
                int screenW = g.guiWidth();
                int toastW = 212;
                int toastH = 42;
                int ty = 10;
                long now = System.currentTimeMillis();

                for (FlipAlertManager.ToastAlert toast : toasts) {
                    long age = now - toast.createdAtMs();
                    long rem = toast.expiresAtMs() - now;
                    float slideIn = Math.clamp(age / 180.0f, 0.0f, 1.0f);
                    float fadeOut = Math.clamp(rem / 350.0f, 0.0f, 1.0f);
                    float alpha = Math.min(slideIn, fadeOut);
                    int slideOffset = Math.round((1.0f - slideIn) * 24.0f);

                    int tx = screenW - toastW - 10 + slideOffset;
                    FlipAnalyzer.FlipEvaluation eval = toast.evaluation();
                    AuctionParser.AuctionListing listing = eval.listing();
                    int tierColor = eval.tier().color;

                    UiDraw.drawShadow(g, tx, ty, toastW, toastH, 6, 4);
                    UiDraw.fillRounded(g, tx, ty, toastW, toastH, 6, ColorUtil.withAlpha(theme.bgBase, bgAlpha * alpha));
                    UiDraw.outlineRounded(g, tx, ty, toastW, toastH, 6, ColorUtil.withAlpha(tierColor, 0.85f * alpha));
                    UiDraw.fillRounded(g, tx + 2, ty + 5, 3, toastH - 10, 1, ColorUtil.withAlpha(tierColor, alpha));

                    // Item icon
                    g.item(listing.stack(), tx + 10, ty + 13);

                    // Header line: tier badge + item name
                    String badge = eval.tier().badge;
                    int badgeW = font.width(badge) + 8;
                    UiDraw.fillRounded(g, tx + 32, ty + 6, badgeW, 12, 3, ColorUtil.withAlpha(tierColor, 0.25f * alpha));
                    g.text(font, badge, tx + 36, ty + 8, ColorUtil.withAlpha(ColorUtil.brighten(tierColor, 0.25f), alpha), false);

                    String itemLabel = listing.displayName() + (listing.count() > 1 ? " x" + listing.count() : "");
                    UiDraw.drawClippedText(g, font, itemLabel, tx + 36 + badgeW, ty + 8, toastW - 42 - badgeW,
                            ColorUtil.withAlpha(theme.textPrimary, alpha));

                    // Bottom detail line (Scam warning vs Profit summary)
                    if (eval.isScam()) {
                        String scamMsg = eval.scamReason() != null && !eval.scamReason().isEmpty()
                                ? eval.scamReason()
                                : ("DO NOT BUY — Listed " + PriceFormat.format(listing.totalPrice()));
                        UiDraw.drawClippedText(g, font, scamMsg, tx + 32, ty + 24, toastW - 40, ColorUtil.withAlpha(0xFF6B81, alpha));
                    } else if (eval.isSlashSellProfit()) {
                        String buyText = "Buy " + PriceFormat.format(listing.totalPrice()) + " → /sell";
                        String profitText = PriceFormat.formatSigned(eval.slashSellProfit());
                        g.text(font, buyText, tx + 32, ty + 24, ColorUtil.withAlpha(0x67E8F9, alpha), false);
                        int pw = font.width(profitText);
                        g.text(font, profitText, tx + toastW - pw - 8, ty + 24, ColorUtil.withAlpha(0x34D399, alpha), false);
                    } else {
                        String buyText = "Buy " + PriceFormat.format(listing.totalPrice());
                        String profitText = PriceFormat.formatSigned(eval.netProfit()) + String.format(Locale.US, " (+%.0f%%)", eval.roiPercent());
                        g.text(font, buyText, tx + 32, ty + 24, ColorUtil.withAlpha(theme.textMuted, alpha), false);
                        int pw = font.width(profitText);
                        g.text(font, profitText, tx + toastW - pw - 8, ty + 24, ColorUtil.withAlpha(0x34D399, alpha), false);
                    }

                    // Progress bar at bottom
                    float life = Math.clamp(rem / (float) (toast.expiresAtMs() - toast.createdAtMs()), 0.0f, 1.0f);
                    int barW = Math.round((toastW - 12) * life);
                    if (barW > 0) {
                        g.fill(tx + 6, ty + toastH - 3, tx + 6 + barW, ty + toastH - 2, ColorUtil.withAlpha(tierColor, 0.75f * alpha));
                    }

                    ty += toastH + 6;
                }
            }
        }
    }
}
