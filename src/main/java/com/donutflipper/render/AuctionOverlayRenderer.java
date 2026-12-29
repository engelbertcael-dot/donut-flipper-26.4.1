package com.donutflipper.render;

import com.donutflipper.DonutFlipperMod;
import com.donutflipper.config.FlipperConfig;
import com.donutflipper.gui.ClickGuiScreen;
import com.donutflipper.gui.UiDraw;
import com.donutflipper.market.AuctionParser;
import com.donutflipper.market.FlipAnalyzer;
import com.donutflipper.util.ColorUtil;
import com.donutflipper.util.PriceFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

import java.util.List;
import java.util.Locale;

/**
 * Renders in-AH profitable slot highlights (gold/green), SCAM danger overlays (red),
 * and a floating side panel listing best flips and detected scams on the current page.
 */
public final class AuctionOverlayRenderer {
    private static int guiBtnX = -1, guiBtnY = -1, guiBtnW = 0, guiBtnH = 0;

    private AuctionOverlayRenderer() {
    }

    /**
     * Draws colored highlight fills and glowing borders on profitable AH slots (Gold/Green)
     * and pulsing crimson danger boxes on SCAM slots (Red).
     */
    public static void renderSlotHighlights(AbstractContainerScreen<?> screen, GuiGraphicsExtractor g, int leftPos, int topPos) {
        DonutFlipperMod mod = DonutFlipperMod.getInstance();
        if (mod == null) return;
        FlipperConfig cfg = mod.getConfig();
        if (!cfg.enabled) return;

        FlipAnalyzer analyzer = mod.getFlipAnalyzer();
        if (!analyzer.isCurrentlyInAuctionScreen()) return;

        float pulse = (float) (0.72 + 0.28 * Math.sin(System.currentTimeMillis() / 220.0));
        float fastPulse = (float) (0.65 + 0.35 * Math.sin(System.currentTimeMillis() / 160.0));

        for (Slot slot : screen.getMenu().slots) {
            if (slot.container instanceof Inventory) continue;
            FlipAnalyzer.FlipEvaluation eval = analyzer.getSlotEvaluation(slot.index);
            if (eval == null) continue;

            int sx = leftPos + slot.x;
            int sy = topPos + slot.y;

            if (eval.isScam() && cfg.detectScams && cfg.highlightScamSlots) {
                int red = FlipAnalyzer.DealTier.SCAM.color;
                // Pulsing red danger wash + thick crimson border
                g.fill(sx, sy, sx + 16, sy + 16, ColorUtil.withAlpha(red, 0.36f * fastPulse));
                g.outline(sx - 1, sy - 1, 18, 18, ColorUtil.withAlpha(red, 0.96f * fastPulse));

                // Corner danger exclamation pip ("!")
                g.fill(sx + 10, sy, sx + 16, sy + 7, ColorUtil.withAlpha(0x16070B, 0.92f));
                g.fill(sx + 12, sy + 1, sx + 14, sy + 4, ColorUtil.withAlpha(0xFF4D6D, 1.0f));
                g.fill(sx + 12, sy + 5, sx + 14, sy + 6, ColorUtil.withAlpha(0xFF4D6D, 1.0f));
            } else if (eval.isBuyRecommended() && cfg.highlightAhSlots) {
                int color = eval.tier().color;
                boolean brightPulse = eval.isSlashSellProfit() || eval.tier() == FlipAnalyzer.DealTier.SNIPE;
                float fillAlpha = brightPulse ? (0.30f * pulse) : 0.22f;
                float borderAlpha = brightPulse ? (0.95f * pulse) : 0.85f;

                g.fill(sx, sy, sx + 16, sy + 16, ColorUtil.withAlpha(color, fillAlpha));
                g.outline(sx - 1, sy - 1, 18, 18, ColorUtil.withAlpha(color, borderAlpha));

                g.fill(sx, sy, sx + 5, sy + 5, ColorUtil.withAlpha(0x0B0E16, 0.85f));
                g.fill(sx + 1, sy + 1, sx + 4, sy + 4, ColorUtil.withAlpha(ColorUtil.brighten(color, 0.2f), 1.0f));
            }
        }
    }

    /**
     * Draws a sleek side panel next to the Auction House GUI showing live flips and SCAM warnings on this page.
     */
    public static void renderSidePanel(AbstractContainerScreen<?> screen, GuiGraphicsExtractor g, int leftPos, int topPos, int imageWidth, int imageHeight) {
        guiBtnX = -1;
        DonutFlipperMod mod = DonutFlipperMod.getInstance();
        if (mod == null) return;
        FlipperConfig cfg = mod.getConfig();
        if (!cfg.enabled || !cfg.showAhSidePanel) return;

        FlipAnalyzer analyzer = mod.getFlipAnalyzer();
        if (!analyzer.isCurrentlyInAuctionScreen()) return;

        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        FlipperConfig.ThemePreset theme = cfg.theme;
        int accent = cfg.accentColor;
        float bgAlpha = cfg.backgroundOpacity / 100.0f;

        List<FlipAnalyzer.FlipEvaluation> flips = analyzer.getCurrentPageFlips();
        List<FlipAnalyzer.FlipEvaluation> scams = analyzer.getCurrentPageScams();

        int screenW = g.guiWidth();
        int screenH = g.guiHeight();

        int panelW = 172;
        int maxFlipRows = Math.min(4, flips.size());
        int maxScamRows = Math.min(3, scams.size());
        int flipsBlockH = maxFlipRows == 0 ? 28 : maxFlipRows * 34;
        int scamsBlockH = maxScamRows == 0 ? 0 : (16 + maxScamRows * 30);
        int panelH = 44 + flipsBlockH + scamsBlockH + 26;

        int px = leftPos + imageWidth + 8;
        if (px + panelW > screenW - 6) {
            px = leftPos - panelW - 8;
        }
        if (px < 6) {
            px = Math.max(6, screenW - panelW - 6);
        }
        int py = Math.clamp(topPos, 8, Math.max(8, screenH - panelH - 8));

        UiDraw.drawShadow(g, px, py, panelW, panelH, 6, 5);
        UiDraw.fillRounded(g, px, py, panelW, panelH, 6, ColorUtil.withAlpha(theme.bgBase, bgAlpha));
        UiDraw.outlineRounded(g, px, py, panelW, panelH, 6, ColorUtil.withAlpha(!scams.isEmpty() ? 0xFF2E4C : theme.border, 0.90f));
        g.fill(px + 6, py, px + panelW - 6, py + 1, ColorUtil.withAlpha(!scams.isEmpty() ? 0xFF2E4C : accent, 0.85f));

        // Header + BUY / SCAM badges
        g.text(font, "DONUT FLIPPER", px + 9, py + 8, ColorUtil.withAlpha(theme.textPrimary, 1.0f), false);

        int badgeRight = px + panelW - 8;
        if (!scams.isEmpty()) {
            String scamTag = scams.size() + " SCAM";
            int sw = font.width(scamTag) + 6;
            UiDraw.fillRounded(g, badgeRight - sw, py + 6, sw, 12, 3, ColorUtil.withAlpha(0xFF2E4C, 0.28f));
            g.text(font, scamTag, badgeRight - sw + 3, py + 8, ColorUtil.withAlpha(0xFF6B81, 1.0f), false);
            badgeRight -= sw + 4;
        }

        String buyTag = flips.size() + " BUY";
        int buyColor = flips.isEmpty() ? theme.textMuted : 0x10B981;
        int bw = font.width(buyTag) + 6;
        UiDraw.fillRounded(g, badgeRight - bw, py + 6, bw, 12, 3, ColorUtil.withAlpha(buyColor, 0.22f));
        g.text(font, buyTag, badgeRight - bw + 3, py + 8, ColorUtil.withAlpha(ColorUtil.brighten(buyColor, 0.2f), 1.0f), false);

        String sub = "Scanned " + analyzer.getCurrentPageListingCount() + " items • " + cfg.valuationMode.label;
        UiDraw.drawClippedText(g, font, sub, px + 9, py + 21, panelW - 18, ColorUtil.withAlpha(theme.textMuted, 0.9f));

        g.fill(px + 8, py + 33, px + panelW - 8, py + 34, ColorUtil.withAlpha(theme.border, 0.65f));

        int ry = py + 39;
        if (flips.isEmpty()) {
            g.text(font, "No profitable flips on", px + 10, ry + 2, ColorUtil.withAlpha(theme.textMuted, 0.9f), false);
            g.text(font, "this page yet.", px + 10, ry + 13, ColorUtil.withAlpha(theme.textMuted, 0.72f), false);
            ry += 28;
        } else {
            for (int i = 0; i < maxFlipRows; i++) {
                FlipAnalyzer.FlipEvaluation eval = flips.get(i);
                AuctionParser.AuctionListing l = eval.listing();
                int tierColor = eval.tier().color;

                UiDraw.fillRounded(g, px + 7, ry, panelW - 14, 30, 4, ColorUtil.withAlpha(theme.bgCard, 0.88f));
                UiDraw.outlineRounded(g, px + 7, ry, panelW - 14, 30, 4, ColorUtil.withAlpha(tierColor, 0.55f));

                g.item(l.stack(), px + 11, ry + 7);

                String title = (eval.isSlashSellProfit() ? "[/SELL] " : "") + l.displayName() + (l.count() > 1 ? " x" + l.count() : "");
                UiDraw.drawClippedText(g, font, title, px + 31, ry + 4, panelW - 42,
                        ColorUtil.withAlpha(eval.isSlashSellProfit() ? 0x67E8F9 : theme.textPrimary, 1.0f));

                String priceRow = PriceFormat.format(l.totalPrice()) + " → " + PriceFormat.formatSigned(eval.netProfit());
                UiDraw.drawClippedText(g, font, priceRow, px + 31, ry + 16, panelW - 68, ColorUtil.withAlpha(0x34D399, 1.0f));

                String roi = String.format(Locale.US, "+%.0f%%", eval.roiPercent());
                int roiW = font.width(roi);
                g.text(font, roi, px + panelW - roiW - 11, ry + 16, ColorUtil.withAlpha(ColorUtil.brighten(tierColor, 0.25f), 1.0f), false);

                ry += 34;
            }
        }

        // Scams warning section on this page
        if (maxScamRows > 0) {
            g.text(font, "⚠ SCAMS ON THIS PAGE", px + 9, ry + 3, ColorUtil.withAlpha(0xFF4D6D, 1.0f), false);
            ry += 14;
            for (int i = 0; i < maxScamRows; i++) {
                FlipAnalyzer.FlipEvaluation scam = scams.get(i);
                AuctionParser.AuctionListing l = scam.listing();

                UiDraw.fillRounded(g, px + 7, ry, panelW - 14, 26, 4, ColorUtil.withAlpha(0x2B0E16, 0.90f));
                UiDraw.outlineRounded(g, px + 7, ry, panelW - 14, 26, 4, ColorUtil.withAlpha(0xFF2E4C, 0.78f));

                g.item(l.stack(), px + 10, ry + 5);

                String title = l.displayName();
                UiDraw.drawClippedText(g, font, title, px + 30, ry + 3, panelW - 42, ColorUtil.withAlpha(0xFFD6DE, 1.0f));

                String multInfo = scam.priceMultiplier() >= 1.5
                        ? (PriceFormat.format(l.totalPrice()) + " (" + String.format(Locale.US, "%,.0fx", scam.priceMultiplier()) + "!)")
                        : "Fake / Bait Item!";
                UiDraw.drawClippedText(g, font, multInfo, px + 30, ry + 14, panelW - 42, ColorUtil.withAlpha(0xFF6B81, 1.0f));

                ry += 30;
            }
        }

        // Bottom button: Open ClickGUI
        int bx = px + 8;
        int by = py + panelH - 22;
        int btnW = panelW - 16;
        int bh = 16;
        boolean hovered = UiDraw.isHovered(g.mouseX(), g.mouseY(), bx, by, btnW, bh);

        UiDraw.fillRounded(g, bx, by, btnW, bh, 4, ColorUtil.withAlpha(hovered ? accent : theme.bgCard, hovered ? 0.30f : 0.92f));
        UiDraw.outlineRounded(g, bx, by, btnW, bh, 4, ColorUtil.withAlpha(hovered ? accent : theme.border, 0.85f));
        g.centeredText(font, "Open ClickGUI [" + mod.getOpenGuiKeyName() + "]", bx + btnW / 2, by + 4,
                ColorUtil.withAlpha(hovered ? 0xFFFFFF : theme.textPrimary, 1.0f));

        guiBtnX = bx;
        guiBtnY = by;
        guiBtnW = btnW;
        guiBtnH = bh;
    }

    public static boolean handleSidePanelClick(double mouseX, double mouseY) {
        if (guiBtnX >= 0 && UiDraw.isHovered(mouseX, mouseY, guiBtnX, guiBtnY, guiBtnW, guiBtnH)) {
            Minecraft.getInstance().gui.setScreen(new ClickGuiScreen());
            return true;
        }
        return false;
    }
}
