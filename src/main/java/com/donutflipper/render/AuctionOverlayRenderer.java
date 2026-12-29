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
 * Renders in-AH profitable slot highlights and a floating side panel listing best flips on the current page.
 */
public final class AuctionOverlayRenderer {
    // Cached button bounds for the "Open ClickGUI" button inside the AH Side Panel
    private static int guiBtnX = -1, guiBtnY = -1, guiBtnW = 0, guiBtnH = 0;

    private AuctionOverlayRenderer() {
    }

    /**
     * Draws colored highlight fills, glowing borders, and compact badges on profitable AH slots.
     * Called right after AbstractContainerScreen.extractSlots so hover tooltips render cleanly on top.
     */
    public static void renderSlotHighlights(AbstractContainerScreen<?> screen, GuiGraphicsExtractor g, int leftPos, int topPos) {
        DonutFlipperMod mod = DonutFlipperMod.getInstance();
        if (mod == null) return;
        FlipperConfig cfg = mod.getConfig();
        if (!cfg.enabled || !cfg.highlightAhSlots) return;

        FlipAnalyzer analyzer = mod.getFlipAnalyzer();
        if (!analyzer.isCurrentlyInAuctionScreen()) return;

        // Subtle pulse for SNIPE deals
        float pulse = (float) (0.72 + 0.28 * Math.sin(System.currentTimeMillis() / 220.0));

        for (Slot slot : screen.getMenu().slots) {
            if (slot.container instanceof Inventory) continue;
            FlipAnalyzer.FlipEvaluation eval = analyzer.getSlotEvaluation(slot.index);
            if (eval == null || !eval.isBuyRecommended()) continue;

            int sx = leftPos + slot.x;
            int sy = topPos + slot.y;
            int color = eval.tier().color;
            boolean snipe = eval.tier() == FlipAnalyzer.DealTier.SNIPE;

            float fillAlpha = snipe ? (0.30f * pulse) : 0.22f;
            float borderAlpha = snipe ? (0.95f * pulse) : 0.85f;

            // Highlight background tint + 1px crisp frame
            g.fill(sx, sy, sx + 16, sy + 16, ColorUtil.withAlpha(color, fillAlpha));
            g.outline(sx - 1, sy - 1, 18, 18, ColorUtil.withAlpha(color, borderAlpha));

            // Corner indicator pip (gold star/dot for SNIPE, emerald dot for BUY)
            g.fill(sx, sy, sx + 5, sy + 5, ColorUtil.withAlpha(0x0B0E16, 0.85f));
            g.fill(sx + 1, sy + 1, sx + 4, sy + 4, ColorUtil.withAlpha(ColorUtil.brighten(color, 0.2f), 1.0f));
        }
    }

    /**
     * Draws a sleek side panel next to the Auction House GUI showing live profitable flips on this page.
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
        int screenW = g.guiWidth();
        int screenH = g.guiHeight();

        int panelW = 166;
        int maxRows = Math.min(5, flips.size());
        int panelH = 54 + (maxRows == 0 ? 34 : maxRows * 34) + 26;

        // Place panel to the right of the AH GUI if space permits, else left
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
        UiDraw.outlineRounded(g, px, py, panelW, panelH, 6, ColorUtil.withAlpha(theme.border, 0.90f));
        g.fill(px + 6, py, px + panelW - 6, py + 1, ColorUtil.withAlpha(accent, 0.85f));

        // Header
        g.text(font, "DONUT FLIPPER", px + 9, py + 8, ColorUtil.withAlpha(theme.textPrimary, 1.0f), false);
        String countBadge = flips.size() + " BUY";
        int badgeColor = flips.isEmpty() ? theme.textMuted : 0x10B981;
        int cbW = font.width(countBadge) + 8;
        UiDraw.fillRounded(g, px + panelW - cbW - 8, py + 6, cbW, 12, 3, ColorUtil.withAlpha(badgeColor, 0.22f));
        g.text(font, countBadge, px + panelW - cbW - 4, py + 8, ColorUtil.withAlpha(ColorUtil.brighten(badgeColor, 0.2f), 1.0f), false);

        String sub = "Scanned " + analyzer.getCurrentPageListingCount() + " listings • " + cfg.valuationMode.label;
        UiDraw.drawClippedText(g, font, sub, px + 9, py + 21, panelW - 18, ColorUtil.withAlpha(theme.textMuted, 0.9f));

        g.fill(px + 8, py + 34, px + panelW - 8, py + 35, ColorUtil.withAlpha(theme.border, 0.65f));

        int ry = py + 40;
        if (flips.isEmpty()) {
            g.text(font, "No profitable flips on", px + 10, ry + 4, ColorUtil.withAlpha(theme.textMuted, 0.9f), false);
            g.text(font, "this page yet.", px + 10, ry + 15, ColorUtil.withAlpha(theme.textMuted, 0.75f), false);
        } else {
            for (int i = 0; i < maxRows; i++) {
                FlipAnalyzer.FlipEvaluation eval = flips.get(i);
                AuctionParser.AuctionListing l = eval.listing();
                int tierColor = eval.tier().color;

                UiDraw.fillRounded(g, px + 7, ry, panelW - 14, 30, 4, ColorUtil.withAlpha(theme.bgCard, 0.88f));
                UiDraw.outlineRounded(g, px + 7, ry, panelW - 14, 30, 4, ColorUtil.withAlpha(tierColor, 0.55f));

                g.item(l.stack(), px + 11, ry + 7);

                String title = l.displayName() + (l.count() > 1 ? " x" + l.count() : "");
                UiDraw.drawClippedText(g, font, title, px + 31, ry + 4, panelW - 42, ColorUtil.withAlpha(theme.textPrimary, 1.0f));

                String priceRow = PriceFormat.format(l.totalPrice()) + " → " + PriceFormat.formatSigned(eval.netProfit());
                UiDraw.drawClippedText(g, font, priceRow, px + 31, ry + 16, panelW - 68, ColorUtil.withAlpha(0x34D399, 1.0f));

                String roi = String.format(Locale.US, "+%.0f%%", eval.roiPercent());
                int roiW = font.width(roi);
                g.text(font, roi, px + panelW - roiW - 11, ry + 16, ColorUtil.withAlpha(ColorUtil.brighten(tierColor, 0.25f), 1.0f), false);

                ry += 34;
            }
        }

        // Bottom button: Open ClickGUI
        int bx = px + 8;
        int by = py + panelH - 22;
        int bw = panelW - 16;
        int bh = 16;
        boolean hovered = UiDraw.isHovered(g.mouseX(), g.mouseY(), bx, by, bw, bh);

        UiDraw.fillRounded(g, bx, by, bw, bh, 4, ColorUtil.withAlpha(hovered ? accent : theme.bgCard, hovered ? 0.30f : 0.92f));
        UiDraw.outlineRounded(g, bx, by, bw, bh, 4, ColorUtil.withAlpha(hovered ? accent : theme.border, 0.85f));
        g.centeredText(font, "Open ClickGUI [" + mod.getOpenGuiKeyName() + "]", bx + bw / 2, by + 4,
                ColorUtil.withAlpha(hovered ? 0xFFFFFF : theme.textPrimary, 1.0f));

        guiBtnX = bx;
        guiBtnY = by;
        guiBtnW = bw;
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
