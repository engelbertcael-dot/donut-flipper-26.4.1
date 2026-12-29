package com.donutflipper.gui;

import com.donutflipper.DonutFlipperMod;
import com.donutflipper.config.FlipperConfig;
import com.donutflipper.market.AuctionParser;
import com.donutflipper.market.FlipAnalyzer;
import com.donutflipper.market.MarketDatabase;
import com.donutflipper.market.SellPriceDatabase;
import com.donutflipper.market.WatchlistItem;
import com.donutflipper.util.ColorUtil;
import com.donutflipper.util.PriceFormat;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleConsumer;

/**
 * Clean, easily navigable 4-tab ClickGUI for DonutFlipper:
 * Live Deals | Watchlist | Market Data | Settings
 */
public class ClickGuiScreen extends Screen {
    private static final int TITLE_BAR_H = 34;
    private static final int SIDEBAR_W = 132;
    private static final int WINDOW_RADIUS = 8;

    private static final int[] ACCENT_SWATCHES = {
            0xF5A623, // Donut Gold
            0x10B981, // Profit Emerald
            0x38BDF8, // Sky Blue
            0xC06CFF, // Amethyst
            0xFB7185, // Coral Rose
            0xFB923C, // Sunset Amber
            0x6366F1, // Indigo
            0xF8FAFC  // Pearl
    };

    public enum Tab {
        DEALS("Live Deals", "Active buy recommendations"),
        SELL_PRICES("/Sell Prices", "DonutSMP /sell menu rates"),
        WATCHLIST("Watchlist", "Valuable DonutSMP items"),
        MARKET("Market Data", "Auto-learned AH prices"),
        SETTINGS("Settings", "Thresholds, alerts & theme");

        public final String label;
        public final String subtitle;

        Tab(String label, String subtitle) {
            this.label = label;
            this.subtitle = subtitle;
        }
    }

    private enum DealFilter {
        ALL("All"),
        SELL_ARB("/Sell"),
        SNIPES("Snipes"),
        BUY("Buy"),
        SCAMS("Scams");

        final String label;

        DealFilter(String label) {
            this.label = label;
        }
    }

    private enum TextFieldId {
        NONE,
        SEARCH,
        INLINE_BUY,
        INLINE_SELL,
        INLINE_SLASH_SELL,
        MIN_PROFIT_DOLLARS,
        MIN_SLASH_SELL_PROFIT,
        ADD_NAME,
        ADD_ITEM_ID,
        ADD_KEYWORD,
        ADD_MAX_BUY,
        ADD_EST_SELL,
        ADD_SELL_ITEM_ID,
        ADD_SELL_PRICE
    }

    private record HitRect(int x, int y, int w, int h, Runnable onLeftClick, Runnable onRightClick) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record SliderZone(int x, int y, int w, int h, double min, double max, DoubleConsumer setter) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private int winX = -1;
    private int winY = -1;
    private int winW = 656;
    private int winH = 408;

    private boolean draggingWindow = false;
    private int dragOffsetX = 0;
    private int dragOffsetY = 0;

    private Tab activeTab = Tab.DEALS;
    private DealFilter dealFilter = DealFilter.ALL;
    private WatchlistItem.Category watchlistCategory = null; // null = All
    private SellPriceDatabase.SellCategory sellCategory = null; // null = All

    private double scrollOffset = 0.0;
    private double maxScrollOffset = 0.0;
    private int bodyX, bodyY, bodyW, bodyH;

    // Text editing state
    private TextFieldId focusedField = TextFieldId.NONE;
    private String searchQuery = "";
    private WatchlistItem editingWatchItem = null;
    private SellPriceDatabase.SellPriceEntry editingSellEntry = null;
    private String inlineEditBuffer = "";
    private String minProfitBuffer = "";
    private String minSlashSellBuffer = "";

    // Add Custom Watchlist Item form state
    private boolean showAddForm = false;
    private String addName = "";
    private String addItemId = "minecraft:netherite_ingot";
    private String addKeyword = "";
    private String addMaxBuy = "1.5m";
    private String addEstSell = "2.2m";

    // Add Custom /Sell Item form state
    private boolean showAddSellForm = false;
    private String addSellItemId = "minecraft:bone_block";
    private String addSellPrice = "12k";

    // Sliders & toggle animations
    private SliderZone activeSlider = null;
    private final Map<String, Float> toggleAnims = new HashMap<>();

    private long openedAtMs = System.currentTimeMillis();
    private long lastFrameMs = System.currentTimeMillis();
    private String statusBanner = "";
    private long statusBannerUntilMs = 0L;

    private final List<HitRect> hitRects = new ArrayList<>();
    private final List<SliderZone> sliderZones = new ArrayList<>();

    public ClickGuiScreen() {
        super(Component.literal("DonutFlipper"));
    }

    @Override
    protected void init() {
        super.init();
        openedAtMs = System.currentTimeMillis();
        lastFrameMs = openedAtMs;

        winW = Math.min(668, Math.max(500, this.width - 28));
        winH = Math.min(416, Math.max(290, this.height - 28));

        FlipperConfig cfg = DonutFlipperMod.getInstance().getConfig();
        minProfitBuffer = PriceFormat.formatEditable(cfg.minProfitDollars);
        minSlashSellBuffer = PriceFormat.formatEditable(cfg.minSlashSellProfit);

        if (winX < 0 || winY < 0) {
            if (cfg.guiX >= 0 && cfg.guiY >= 0) {
                winX = cfg.guiX;
                winY = cfg.guiY;
            } else {
                winX = (this.width - winW) / 2;
                winY = (this.height - winH) / 2;
            }
        }
        clampWindowPosition();
    }

    private void clampWindowPosition() {
        winX = Math.clamp(winX, 6, Math.max(6, this.width - winW - 6));
        winY = Math.clamp(winY, 6, Math.max(6, this.height - winH - 6));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        FlipperConfig cfg = DonutFlipperMod.getInstance().getConfig();
        if (cfg.dimWorldInGui) {
            graphics.fill(0, 0, this.width, this.height, ColorUtil.withAlpha(0x06080E, 0.44f * openProgress()));
        }
    }

    private float openProgress() {
        float t = Math.clamp((System.currentTimeMillis() - openedAtMs) / 140.0f, 0.0f, 1.0f);
        float inv = 1.0f - t;
        return 1.0f - inv * inv * inv;
    }

    private float stepAnim(String key, boolean on, float dt) {
        float target = on ? 1.0f : 0.0f;
        float cur = toggleAnims.getOrDefault(key, target);
        float next = cur + (target - cur) * Math.min(1.0f, dt * 15.0f);
        if (Math.abs(target - next) < 0.005f) next = target;
        toggleAnims.put(key, next);
        return next;
    }

    private void flashStatus(String text) {
        statusBanner = text;
        statusBannerUntilMs = System.currentTimeMillis() + 2500L;
    }

    private void switchTab(Tab next) {
        commitInlineEdit();
        activeTab = next;
        scrollOffset = 0.0;
        focusedField = TextFieldId.NONE;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        long now = System.currentTimeMillis();
        float dt = Math.clamp((now - lastFrameMs) / 1000.0f, 0.001f, 0.05f);
        lastFrameMs = now;

        hitRects.clear();
        sliderZones.clear();

        DonutFlipperMod mod = DonutFlipperMod.getInstance();
        FlipperConfig cfg = mod.getConfig();
        FlipperConfig.ThemePreset theme = cfg.theme;
        int accent = cfg.accentColor;
        float open = openProgress();
        float baseAlpha = (cfg.backgroundOpacity / 100.0f) * open;
        int mx = g.mouseX();
        int my = g.mouseY();

        int wx = winX;
        int wy = winY + Math.round((1.0f - open) * 9.0f);

        // Main window shell
        UiDraw.drawShadow(g, wx, wy, winW, winH, WINDOW_RADIUS, 7);
        UiDraw.fillRounded(g, wx, wy, winW, winH, WINDOW_RADIUS, ColorUtil.withAlpha(theme.bgBase, baseAlpha));
        UiDraw.outlineRounded(g, wx, wy, winW, winH, WINDOW_RADIUS, ColorUtil.withAlpha(theme.border, 0.92f * open));
        g.fill(wx + WINDOW_RADIUS, wy, wx + winW - WINDOW_RADIUS, wy + 1, ColorUtil.withAlpha(accent, 0.80f * open));

        // 1. Title Bar
        renderTitleBar(g, wx, wy, cfg, theme, accent, open, mx, my);

        int contentY = wy + TITLE_BAR_H;
        int contentH = winH - TITLE_BAR_H;
        g.fill(wx + 1, contentY, wx + winW - 1, contentY + 1, ColorUtil.withAlpha(theme.border, 0.75f * open));

        // 2. Left Navigation Sidebar
        int sbX = wx + 1;
        int sbY = contentY + 1;
        int sbH = contentH - 2;
        g.fill(sbX, sbY, sbX + SIDEBAR_W, sbY + sbH, ColorUtil.withAlpha(theme.bgSidebar, Math.min(1.0f, baseAlpha * 0.98f)));
        g.fill(sbX + SIDEBAR_W, sbY, sbX + SIDEBAR_W + 1, sbY + sbH, ColorUtil.withAlpha(theme.border, 0.65f * open));
        renderSidebar(g, sbX, sbY, SIDEBAR_W, sbH, cfg, theme, accent, open, dt, mx, my);

        // 3. Main Content Panel
        bodyX = sbX + SIDEBAR_W + 1;
        bodyY = sbY;
        bodyW = winW - SIDEBAR_W - 3;
        bodyH = sbH;

        switch (activeTab) {
            case DEALS -> renderDealsTab(g, bodyX, bodyY, bodyW, bodyH, cfg, theme, accent, open, mx, my);
            case SELL_PRICES -> renderSellPricesTab(g, bodyX, bodyY, bodyW, bodyH, cfg, theme, accent, open, dt, mx, my);
            case WATCHLIST -> renderWatchlistTab(g, bodyX, bodyY, bodyW, bodyH, cfg, theme, accent, open, dt, mx, my);
            case MARKET -> renderMarketTab(g, bodyX, bodyY, bodyW, bodyH, cfg, theme, accent, open, mx, my);
            case SETTINGS -> renderSettingsTab(g, bodyX, bodyY, bodyW, bodyH, cfg, theme, accent, open, dt, mx, my);
        }
    }

    private void renderTitleBar(GuiGraphicsExtractor g, int wx, int wy, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my) {
        // Brand dot + title
        UiDraw.fillRounded(g, wx + 12, wy + 11, 10, 10, 5, ColorUtil.withAlpha(accent, open));
        g.text(font, "DONUT FLIPPER", wx + 28, wy + 13, ColorUtil.withAlpha(theme.textPrimary, open), false);

        String subtitle = "DonutSMP AH Flipper • " + activeTab.label;
        g.text(font, subtitle, wx + 124, wy + 13, ColorUtil.withAlpha(theme.textMuted, 0.9f * open), false);

        // Status banner flash if active
        int rightCursor = wx + winW - 10;

        // Close button
        int closeW = 20;
        int closeX = rightCursor - closeW;
        int closeY = wy + 7;
        boolean closeHover = UiDraw.isHovered(mx, my, closeX, closeY, closeW, 20);
        UiDraw.fillRounded(g, closeX, closeY, closeW, 20, 4, ColorUtil.withAlpha(closeHover ? 0xEF4444 : theme.bgCard, (closeHover ? 0.85f : 0.7f) * open));
        g.centeredText(font, "×", closeX + closeW / 2, closeY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(closeX, closeY, closeW, 20, this::onClose, null));
        rightCursor = closeX - 6;

        // Save button
        String saveLabel = (System.currentTimeMillis() < statusBannerUntilMs && !statusBanner.isEmpty()) ? statusBanner : "Save";
        int saveW = Math.max(42, font.width(saveLabel) + 14);
        int saveX = rightCursor - saveW;
        int saveY = wy + 7;
        boolean saveHover = UiDraw.isHovered(mx, my, saveX, saveY, saveW, 20);
        boolean flashing = System.currentTimeMillis() < statusBannerUntilMs;
        UiDraw.fillRounded(g, saveX, saveY, saveW, 20, 4, ColorUtil.withAlpha(flashing ? 0x10B981 : (saveHover ? accent : theme.bgCard), (flashing || saveHover ? 0.30f : 0.75f) * open));
        UiDraw.outlineRounded(g, saveX, saveY, saveW, 20, 4, ColorUtil.withAlpha(flashing ? 0x10B981 : (saveHover ? accent : theme.border), 0.75f * open));
        g.centeredText(font, saveLabel, saveX + saveW / 2, saveY + 6, ColorUtil.withAlpha(flashing ? 0x6EE7B7 : theme.textPrimary, open));
        hitRects.add(new HitRect(saveX, saveY, saveW, 20, () -> {
            commitInlineEdit();
            DonutFlipperMod.getInstance().getConfig().save();
            DonutFlipperMod.getInstance().getMarketDatabase().saveWatchlist();
            DonutFlipperMod.getInstance().getMarketDatabase().saveMarket();
            DonutFlipperMod.getInstance().getSellPriceDatabase().save();
            flashStatus("Saved!");
        }, null));
    }

    private void renderSidebar(GuiGraphicsExtractor g, int x, int y, int w, int h, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, float dt, int mx, int my) {
        DonutFlipperMod mod = DonutFlipperMod.getInstance();
        int pad = 8;
        int ry = y + 10;

        g.text(font, "NAVIGATION", x + pad + 2, ry, ColorUtil.withAlpha(theme.textMuted, 0.75f * open), false);
        ry += 14;

        for (Tab tab : Tab.values()) {
            boolean selected = activeTab == tab;
            int bh = 28;
            boolean hover = UiDraw.isHovered(mx, my, x + pad, ry, w - pad * 2, bh);

            int bg = selected ? ColorUtil.withAlpha(accent, 0.18f * open)
                    : (hover ? ColorUtil.withAlpha(theme.bgCard, 0.85f * open) : ColorUtil.withAlpha(theme.bgSidebar, 0.0f));
            if (selected || hover) {
                UiDraw.fillRounded(g, x + pad, ry, w - pad * 2, bh, 5, bg);
            }
            if (selected) {
                UiDraw.outlineRounded(g, x + pad, ry, w - pad * 2, bh, 5, ColorUtil.withAlpha(accent, 0.55f * open));
                UiDraw.fillRounded(g, x + pad + 2, ry + 6, 2, bh - 12, 1, ColorUtil.withAlpha(accent, open));
            }

            g.text(font, tab.label, x + pad + 9, ry + 10,
                    ColorUtil.withAlpha(selected ? theme.textPrimary : theme.textMuted, open), false);

            // Live count badge on right of sidebar tab
            String badge = switch (tab) {
                case DEALS -> String.valueOf(mod.getFlipAnalyzer().getSessionDeals().size());
                case SELL_PRICES -> String.format(Locale.US, "%.1fx", cfg.sellMultiplier);
                case WATCHLIST -> String.valueOf(mod.getMarketDatabase().getWatchlist().stream().filter(i -> i.enabled).count());
                case MARKET -> String.valueOf(mod.getMarketDatabase().getTrackedMarketCount());
                case SETTINGS -> "";
            };
            if (!badge.isEmpty()) {
                int bw = font.width(badge) + 8;
                int bx = x + w - pad - bw - 4;
                int by = ry + 8;
                int badgeColor = (tab == Tab.DEALS && !badge.equals("0")) ? 0x10B981
                        : (tab == Tab.SELL_PRICES ? 0x00E5FF : (selected ? accent : theme.border));
                UiDraw.fillRounded(g, bx, by, bw, 12, 3, ColorUtil.withAlpha(badgeColor, 0.25f * open));
                g.centeredText(font, badge, bx + bw / 2, by + 2,
                        ColorUtil.withAlpha(tab == Tab.DEALS && !badge.equals("0") ? 0x6EE7B7
                                : (tab == Tab.SELL_PRICES ? 0x67E8F9 : theme.textPrimary), open));
            }

            Tab targetTab = tab;
            hitRects.add(new HitRect(x + pad, ry, w - pad * 2, bh, () -> switchTab(targetTab), null));
            ry += bh + 5;
        }

        // Bottom controls pinned at sidebar footer
        int footerY = y + h - 82;
        g.fill(x + pad, footerY - 6, x + w - pad, footerY - 5, ColorUtil.withAlpha(theme.border, 0.6f * open));

        // Master AH Scanner ON/OFF card
        int cardW = w - pad * 2;
        UiDraw.fillRounded(g, x + pad, footerY, cardW, 34, 5, ColorUtil.withAlpha(theme.bgCard, 0.85f * open));
        UiDraw.outlineRounded(g, x + pad, footerY, cardW, 34, 5, ColorUtil.withAlpha(cfg.enabled ? 0x10B981 : 0xEF4444, 0.55f * open));
        g.text(font, "AH Scanner", x + pad + 7, footerY + 6, ColorUtil.withAlpha(theme.textPrimary, open), false);
        g.text(font, cfg.enabled ? "ACTIVE" : "PAUSED", x + pad + 7, footerY + 18,
                ColorUtil.withAlpha(cfg.enabled ? 0x34D399 : 0xF87171, open), false);

        float anim = stepAnim("master_enabled", cfg.enabled, dt);
        UiDraw.drawToggleSwitch(g, x + w - pad - 32, footerY + 10, 26, 14, anim, 0x10B981, ColorUtil.withAlpha(theme.border, 0.9f * open));
        hitRects.add(new HitRect(x + pad, footerY, cardW, 34, () -> {
            cfg.enabled = !cfg.enabled;
            cfg.save();
        }, null));

        // Test Demo Alert button
        int testY = footerY + 40;
        boolean testHover = UiDraw.isHovered(mx, my, x + pad, testY, cardW, 20);
        UiDraw.fillRounded(g, x + pad, testY, cardW, 20, 4, ColorUtil.withAlpha(testHover ? accent : theme.bgCard, (testHover ? 0.25f : 0.85f) * open));
        UiDraw.outlineRounded(g, x + pad, testY, cardW, 20, 4, ColorUtil.withAlpha(testHover ? accent : theme.border, 0.8f * open));
        g.centeredText(font, "Test Flip Alert", x + pad + cardW / 2, testY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(x + pad, testY, cardW, 20, () -> {
            mod.getFlipAnalyzer().injectDemoDeals();
            switchTab(Tab.DEALS);
            flashStatus("Demo Deal Added!");
        }, null));

        // Keybind tip
        g.centeredText(font, "Key: " + mod.getOpenGuiKeyName() + " • /df", x + w / 2, testY + 25,
                ColorUtil.withAlpha(theme.textMuted, 0.75f * open));
    }

    // =========================================================================
    // TAB 1: LIVE DEALS
    // =========================================================================
    private void renderDealsTab(GuiGraphicsExtractor g, int x, int y, int w, int h, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my) {
        DonutFlipperMod mod = DonutFlipperMod.getInstance();
        FlipAnalyzer analyzer = mod.getFlipAnalyzer();
        List<FlipAnalyzer.FlipEvaluation> allDeals = analyzer.getSessionDeals();
        List<FlipAnalyzer.FlipEvaluation> allScams = analyzer.getSessionScams();

        int pad = 12;
        int curY = y + 10;

        // 1. Top KPI Summary Cards (4 columns)
        int gap = 6;
        int kpiW = (w - pad * 2 - gap * 3) / 4;
        int kpiH = 40;
        FlipAnalyzer.FlipEvaluation best = analyzer.getBestSessionDeal();

        drawKpiCard(g, x + pad, curY, kpiW, kpiH, "Flips Found", String.valueOf(allDeals.size()), 0x10B981, theme, open);
        drawKpiCard(g, x + pad + (kpiW + gap), curY, kpiW, kpiH, "Best Profit",
                best != null ? PriceFormat.formatSigned(best.netProfit()) : "$0", 0xF5A623, theme, open);
        drawKpiCard(g, x + pad + (kpiW + gap) * 2, curY, kpiW, kpiH, "Scams Caught",
                String.valueOf(allScams.size()), 0xFF2E4C, theme, open);
        drawKpiCard(g, x + pad + (kpiW + gap) * 3, curY, kpiW, kpiH, "AH Learned",
                mod.getMarketDatabase().getTrackedMarketCount() + " items", 0x38BDF8, theme, open);

        curY += kpiH + 10;

        // 2. Filter Bar (Search + Tier Pills + Clear)
        int searchW = 126;
        drawTextInput(g, x + pad, curY, searchW, 20, TextFieldId.SEARCH, searchQuery, "Search...", theme, accent, open, mx, my);

        int px = x + pad + searchW + 5;
        for (DealFilter f : DealFilter.values()) {
            String pillLabel = f == DealFilter.SCAMS && !allScams.isEmpty() ? ("Scams (" + allScams.size() + ")") : f.label;
            int pw = font.width(pillLabel) + 10;
            boolean sel = dealFilter == f;
            boolean hov = UiDraw.isHovered(mx, my, px, curY, pw, 20);
            int pillAccent = f == DealFilter.SCAMS ? 0xFF2E4C : (f == DealFilter.SELL_ARB ? 0x00E5FF : accent);
            UiDraw.fillRounded(g, px, curY, pw, 20, 4, ColorUtil.withAlpha(sel ? pillAccent : theme.bgCard, (sel ? 0.25f : (hov ? 0.9f : 0.72f)) * open));
            UiDraw.outlineRounded(g, px, curY, pw, 20, 4, ColorUtil.withAlpha(sel ? pillAccent : (f == DealFilter.SCAMS && !allScams.isEmpty() ? 0xFF2E4C : theme.border), 0.75f * open));
            g.centeredText(font, pillLabel, px + pw / 2, curY + 6, ColorUtil.withAlpha(sel ? theme.textPrimary : (f == DealFilter.SCAMS && !allScams.isEmpty() ? 0xFF6B81 : theme.textMuted), open));
            DealFilter target = f;
            hitRects.add(new HitRect(px, curY, pw, 20, () -> {
                dealFilter = target;
                scrollOffset = 0;
            }, null));
            px += pw + 4;
        }

        int clearW = 42;
        int clearX = x + w - pad - clearW;
        boolean clearHov = UiDraw.isHovered(mx, my, clearX, curY, clearW, 20);
        UiDraw.fillRounded(g, clearX, curY, clearW, 20, 4, ColorUtil.withAlpha(clearHov ? 0xEF4444 : theme.bgCard, (clearHov ? 0.28f : 0.75f) * open));
        UiDraw.outlineRounded(g, clearX, curY, clearW, 20, 4, ColorUtil.withAlpha(clearHov ? 0xEF4444 : theme.border, 0.75f * open));
        g.centeredText(font, "Clear", clearX + clearW / 2, curY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(clearX, curY, clearW, 20, () -> {
            analyzer.clearSessionDeals();
            flashStatus("Cleared!");
        }, null));

        curY += 28;

        // 3. Scrollable Deal & Scam List
        int listY = curY;
        int listH = (y + h) - listY - 8;

        List<FlipAnalyzer.FlipEvaluation> sourceList;
        if (dealFilter == DealFilter.SCAMS) {
            sourceList = allScams;
        } else if (dealFilter == DealFilter.ALL) {
            sourceList = new ArrayList<>(allDeals.size() + allScams.size());
            sourceList.addAll(allDeals);
            sourceList.addAll(allScams);
            sourceList.sort((a, b) -> Long.compare(b.evaluatedAtMs(), a.evaluatedAtMs()));
        } else {
            sourceList = allDeals;
        }

        List<FlipAnalyzer.FlipEvaluation> filtered = new ArrayList<>();
        String q = searchQuery.toLowerCase(Locale.ROOT).trim();
        for (FlipAnalyzer.FlipEvaluation eval : sourceList) {
            if (dealFilter == DealFilter.SELL_ARB && !eval.isSlashSellProfit()) continue;
            if (dealFilter == DealFilter.SNIPES && eval.tier() != FlipAnalyzer.DealTier.SNIPE) continue;
            if (dealFilter == DealFilter.BUY && eval.tier() != FlipAnalyzer.DealTier.BUY) continue;
            if (!q.isEmpty() && !eval.listing().displayName().toLowerCase(Locale.ROOT).contains(q)
                    && !eval.listing().seller().toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            filtered.add(eval);
        }

        int rowH = 48;
        int rowGap = 6;
        int totalContentH = filtered.isEmpty() ? 90 : filtered.size() * (rowH + rowGap);
        maxScrollOffset = Math.max(0.0, totalContentH - listH);
        scrollOffset = Math.clamp(scrollOffset, 0.0, maxScrollOffset);

        g.enableScissor(x, listY, x + w, listY + listH);

        if (filtered.isEmpty()) {
            int ey = listY + 18;
            UiDraw.fillRounded(g, x + pad, ey, w - pad * 2, 64, 6, ColorUtil.withAlpha(theme.bgCard, 0.65f * open));
            UiDraw.outlineRounded(g, x + pad, ey, w - pad * 2, 64, 6, ColorUtil.withAlpha(theme.border, 0.6f * open));
            g.centeredText(font, "No profitable flips detected yet", x + w / 2, ey + 15, ColorUtil.withAlpha(theme.textPrimary, open));
            g.centeredText(font, "Open /ah on DonutSMP to scan live items, or click 'Test Flip Alert' on the left.",
                    x + w / 2, ey + 31, ColorUtil.withAlpha(theme.textMuted, 0.9f * open));
            g.centeredText(font, "Items below Watchlist targets or AH Market Median will appear here & chime!",
                    x + w / 2, ey + 44, ColorUtil.withAlpha(theme.textMuted, 0.75f * open));
        } else {
            int ry = listY - (int) Math.round(scrollOffset);
            long now = System.currentTimeMillis();

            for (FlipAnalyzer.FlipEvaluation eval : filtered) {
                if (ry + rowH >= listY && ry <= listY + listH) {
                    AuctionParser.AuctionListing l = eval.listing();
                    int tierColor = eval.tier().color;
                    int cardX = x + pad;
                    int cardW = w - pad * 2 - 4;

                    UiDraw.fillRounded(g, cardX, ry, cardW, rowH, 5, ColorUtil.withAlpha(theme.bgCard, 0.86f * open));
                    UiDraw.outlineRounded(g, cardX, ry, cardW, rowH, 5, ColorUtil.withAlpha(tierColor, 0.55f * open));
                    UiDraw.fillRounded(g, cardX + 2, ry + 6, 3, rowH - 12, 1, ColorUtil.withAlpha(tierColor, open));

                    // Minecraft Item Icon
                    g.item(l.stack(), cardX + 12, ry + 16);

                    // Top row: Tier badge + Name + Qty + Age
                    String badge = eval.tier().badge;
                    int bw = font.width(badge) + 8;
                    UiDraw.fillRounded(g, cardX + 35, ry + 7, bw, 12, 3, ColorUtil.withAlpha(tierColor, 0.24f * open));
                    g.text(font, badge, cardX + 39, ry + 9, ColorUtil.withAlpha(ColorUtil.brighten(tierColor, 0.25f), open), false);

                    String name = l.displayName() + (l.count() > 1 ? " x" + l.count() : "");
                    UiDraw.drawClippedText(g, font, name, cardX + 40 + bw, ry + 9, cardW - 185 - bw, ColorUtil.withAlpha(theme.textPrimary, open));

                    // Right-hand status: Profit highlight OR Scam warning
                    if (eval.isScam()) {
                        String warnStr = "DO NOT BUY";
                        String multStr = eval.priceMultiplier() >= 1.5
                                ? String.format(Locale.US, "%,.0fx NORMAL", eval.priceMultiplier())
                                : "FAKE ITEM";
                        int ww = font.width(warnStr);
                        g.text(font, warnStr, cardX + cardW - ww - 28, ry + 8, ColorUtil.withAlpha(0xFF4D6D, open), false);
                        int mw = font.width(multStr);
                        g.text(font, multStr, cardX + cardW - mw - 28, ry + 20, ColorUtil.withAlpha(0xF5A623, open), false);

                        String age = formatAge(now - eval.evaluatedAtMs());
                        String reasonLine = (eval.scamReason() != null && !eval.scamReason().isEmpty())
                                ? eval.scamReason()
                                : ("Listed " + PriceFormat.format(l.totalPrice()));
                        UiDraw.drawClippedText(g, font, reasonLine, cardX + 35, ry + 24, cardW - 145, ColorUtil.withAlpha(0xFF8FA3, 0.98f * open));

                        String src = "Seller: " + l.seller() + "  •  " + age + (l.slotIndex() >= 0 ? "  •  AH Slot #" + (l.slotIndex() + 1) : "");
                        UiDraw.drawClippedText(g, font, src, cardX + 35, ry + 36, cardW - 145, ColorUtil.withAlpha(theme.textMuted, 0.72f * open));
                    } else {
                        String profitStr = PriceFormat.formatSigned(eval.netProfit());
                        String roiStr = String.format(Locale.US, "+%.1f%% ROI", eval.roiPercent());
                        int pw = font.width(profitStr);
                        g.text(font, profitStr, cardX + cardW - pw - 28, ry + 8, ColorUtil.withAlpha(0x34D399, open), false);
                        int rw = font.width(roiStr);
                        g.text(font, roiStr, cardX + cardW - rw - 28, ry + 20, ColorUtil.withAlpha(ColorUtil.brighten(tierColor, 0.25f), open), false);

                        String age = formatAge(now - eval.evaluatedAtMs());
                        String targetLabel = eval.isSlashSellProfit()
                                ? ("/sell " + PriceFormat.format(eval.slashSellTotal()) + " (0% tax)")
                                : ("Est " + PriceFormat.format(eval.estimatedTotalResale()));
                        String meta = "Buy " + PriceFormat.format(l.totalPrice())
                                + "  →  " + targetLabel
                                + "   •   Seller: " + l.seller()
                                + "   •   " + age;
                        UiDraw.drawClippedText(g, font, meta, cardX + 35, ry + 24, cardW - 155, ColorUtil.withAlpha(theme.textMuted, 0.95f * open));

                        String src = eval.sourceLabel() + (l.slotIndex() >= 0 ? "  •  AH Slot #" + (l.slotIndex() + 1) : "");
                        UiDraw.drawClippedText(g, font, src, cardX + 35, ry + 36, cardW - 155, ColorUtil.withAlpha(theme.textMuted, 0.68f * open));
                    }

                    // Dismiss button
                    int dx = cardX + cardW - 20;
                    int dy = ry + 15;
                    boolean dHov = UiDraw.isHovered(mx, my, dx, dy, 14, 16);
                    UiDraw.fillRounded(g, dx, dy, 14, 16, 3, ColorUtil.withAlpha(dHov ? 0xEF4444 : theme.bgBase, 0.8f * open));
                    g.centeredText(font, "×", dx + 7, dy + 4, ColorUtil.withAlpha(theme.textMuted, open));
                    boolean inBody = my >= listY && my <= listY + listH;
                    if (inBody) {
                        String sig = l.signature();
                        hitRects.add(new HitRect(dx, dy, 14, 16, () -> analyzer.removeSessionDeal(sig), null));
                    }
                }
                ry += rowH + rowGap;
            }
        }

        g.disableScissor();
        drawScrollbar(g, x + w - 6, listY, listH, theme, open);
    }

    // =========================================================================
    // TAB 2: /SELL PRICES (DONUTSMP /SELL ARBITRAGE)
    // =========================================================================
    private void renderSellPricesTab(GuiGraphicsExtractor g, int x, int y, int w, int h, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, float dt, int mx, int my) {
        SellPriceDatabase sellDb = DonutFlipperMod.getInstance().getSellPriceDatabase();
        int pad = 12;
        int curY = y + 10;

        // 1. Sell Multiplier Quick-Picker Banner
        int multCardH = 30;
        UiDraw.fillRounded(g, x + pad, curY, w - pad * 2, multCardH, 5, ColorUtil.withAlpha(theme.bgCard, 0.88f * open));
        UiDraw.outlineRounded(g, x + pad, curY, w - pad * 2, multCardH, 5, ColorUtil.withAlpha(0x00E5FF, 0.50f * open));
        g.text(font, "Your /sell Multiplier:", x + pad + 9, curY + 11, ColorUtil.withAlpha(theme.textPrimary, open), false);
        String multStr = String.format(Locale.US, "%.1fx", cfg.sellMultiplier);
        g.text(font, multStr, x + pad + 114, curY + 11, ColorUtil.withAlpha(0x00E5FF, open), false);

        double[] presets = {1.0, 1.5, 2.0, 2.4, 3.0};
        int px = x + w - pad - 8;
        for (int i = presets.length - 1; i >= 0; i--) {
            double val = presets[i];
            String lbl = String.format(Locale.US, "%.1fx", val);
            int pw = font.width(lbl) + 10;
            px -= pw;
            boolean sel = Math.abs(cfg.sellMultiplier - val) < 0.05;
            boolean hov = UiDraw.isHovered(mx, my, px, curY + 6, pw, 18);
            UiDraw.fillRounded(g, px, curY + 6, pw, 18, 3, ColorUtil.withAlpha(sel ? 0x00E5FF : theme.bgBase, (sel ? 0.28f : (hov ? 0.95f : 0.78f)) * open));
            UiDraw.outlineRounded(g, px, curY + 6, pw, 18, 3, ColorUtil.withAlpha(sel ? 0x00E5FF : theme.border, 0.78f * open));
            g.centeredText(font, lbl, px + pw / 2, curY + 11, ColorUtil.withAlpha(sel ? 0x67E8F9 : theme.textMuted, open));
            hitRects.add(new HitRect(px, curY + 6, pw, 18, () -> {
                cfg.sellMultiplier = val;
                cfg.save();
                flashStatus("Mult " + lbl + "!");
            }, null));
            px -= 4;
        }
        curY += multCardH + 8;

        // 2. Search + Add + Defaults
        int searchW = 160;
        drawTextInput(g, x + pad, curY, searchW, 20, TextFieldId.SEARCH, searchQuery, "Search /sell items...", theme, accent, open, mx, my);

        int addW = 86;
        int resetW = 54;
        int resetX = x + w - pad - resetW;
        int addX = resetX - addW - 5;

        boolean addHov = UiDraw.isHovered(mx, my, addX, curY, addW, 20);
        UiDraw.fillRounded(g, addX, curY, addW, 20, 4, ColorUtil.withAlpha(showAddSellForm ? 0x10B981 : 0x00E5FF, (showAddSellForm || addHov ? 0.30f : 0.18f) * open));
        UiDraw.outlineRounded(g, addX, curY, addW, 20, 4, ColorUtil.withAlpha(showAddSellForm ? 0x10B981 : 0x00E5FF, 0.8f * open));
        g.centeredText(font, showAddSellForm ? "Close Form" : "+ Add Item", addX + addW / 2, curY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(addX, curY, addW, 20, () -> showAddSellForm = !showAddSellForm, null));

        boolean rstHov = UiDraw.isHovered(mx, my, resetX, curY, resetW, 20);
        UiDraw.fillRounded(g, resetX, curY, resetW, 20, 4, ColorUtil.withAlpha(rstHov ? 0xEF4444 : theme.bgCard, (rstHov ? 0.25f : 0.78f) * open));
        UiDraw.outlineRounded(g, resetX, curY, resetW, 20, 4, ColorUtil.withAlpha(rstHov ? 0xEF4444 : theme.border, 0.75f * open));
        g.centeredText(font, "Defaults", resetX + resetW / 2, curY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(resetX, curY, resetW, 20, () -> {
            sellDb.resetDefaults();
            flashStatus("/sell Reset!");
        }, null));

        curY += 26;

        // 3. Category Pills
        int cx = x + pad;
        cx = drawSellCategoryPill(g, cx, curY, "All", null, theme, 0x00E5FF, open, mx, my);
        for (SellPriceDatabase.SellCategory cat : SellPriceDatabase.SellCategory.values()) {
            cx = drawSellCategoryPill(g, cx, curY, cat.label, cat, theme, 0x00E5FF, open, mx, my);
        }
        curY += 24;

        // Optional inline Add /Sell Price form
        if (showAddSellForm) {
            int formH = 42;
            UiDraw.fillRounded(g, x + pad, curY, w - pad * 2, formH, 5, ColorUtil.withAlpha(theme.bgCard, 0.94f * open));
            UiDraw.outlineRounded(g, x + pad, curY, w - pad * 2, formH, 5, ColorUtil.withAlpha(0x00E5FF, 0.65f * open));

            int fx = x + pad + 8;
            int fy = curY + 7;
            g.text(font, "Item ID", fx, fy, ColorUtil.withAlpha(theme.textMuted, open), false);
            drawTextInput(g, fx, fy + 10, 180, 18, TextFieldId.ADD_SELL_ITEM_ID, addSellItemId, "minecraft:bone_block", theme, 0x00E5FF, open, mx, my);

            g.text(font, "Base /sell Price (1x)", fx + 188, fy, ColorUtil.withAlpha(theme.textMuted, open), false);
            drawTextInput(g, fx + 188, fy + 10, 110, 18, TextFieldId.ADD_SELL_PRICE, addSellPrice, "e.g. 12k", theme, 0x00E5FF, open, mx, my);

            int btnX = x + w - pad - 82;
            boolean okHov = UiDraw.isHovered(mx, my, btnX, fy + 10, 74, 18);
            UiDraw.fillRounded(g, btnX, fy + 10, 74, 18, 4, ColorUtil.withAlpha(0x00E5FF, (okHov ? 0.38f : 0.22f) * open));
            UiDraw.outlineRounded(g, btnX, fy + 10, 74, 18, 4, ColorUtil.withAlpha(0x00E5FF, 0.85f * open));
            g.centeredText(font, "Save /Sell", btnX + 37, fy + 15, ColorUtil.withAlpha(0xFFFFFF, open));
            hitRects.add(new HitRect(btnX, fy + 10, 74, 18, this::submitAddSellItem, null));

            curY += formH + 8;
        }

        // Column headers
        int hdrX = x + pad;
        int hdrW = w - pad * 2 - 4;
        g.text(font, "ITEM (Open /sell or run /worth to auto-learn exact rates!)", hdrX + 4, curY, ColorUtil.withAlpha(theme.textMuted, 0.80f * open), false);
        g.text(font, "BASE 1x", hdrX + hdrW - 186, curY, ColorUtil.withAlpha(0x00E5FF, 0.90f * open), false);
        g.text(font, "YOUR " + multStr, hdrX + hdrW - 102, curY, ColorUtil.withAlpha(0x34D399, 0.90f * open), false);
        curY += 13;

        int listY = curY;
        int listH = (y + h) - listY - 8;

        List<SellPriceDatabase.SellPriceEntry> entries = new ArrayList<>();
        String q = searchQuery.toLowerCase(Locale.ROOT).trim();
        for (SellPriceDatabase.SellPriceEntry e : sellDb.getSortedEntries()) {
            if (sellCategory != null && e.category != sellCategory) continue;
            if (!q.isEmpty() && !e.displayName.toLowerCase(Locale.ROOT).contains(q)
                    && !e.itemId.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            entries.add(e);
        }

        int rowH = 32;
        int rowGap = 4;
        maxScrollOffset = Math.max(0.0, entries.size() * (rowH + rowGap) - listH);
        scrollOffset = Math.clamp(scrollOffset, 0.0, maxScrollOffset);

        g.enableScissor(x, listY, x + w, listY + listH);
        int ry = listY - (int) Math.round(scrollOffset);
        boolean inBody = my >= listY && my <= listY + listH;

        for (SellPriceDatabase.SellPriceEntry e : entries) {
            if (ry + rowH >= listY && ry <= listY + listH) {
                int cardX = x + pad;
                int cardW = w - pad * 2 - 4;
                UiDraw.fillRounded(g, cardX, ry, cardW, rowH, 5, ColorUtil.withAlpha(theme.bgCard, (e.enabled ? 0.84f : 0.45f) * open));
                UiDraw.outlineRounded(g, cardX, ry, cardW, rowH, 5, ColorUtil.withAlpha(e.enabled ? theme.border : ColorUtil.darken(theme.border, 0.3f), 0.68f * open));

                float anim = stepAnim("sell_" + e.itemId, e.enabled, dt);
                int swX = cardX + 7;
                int swY = ry + 10;
                UiDraw.drawToggleSwitch(g, swX, swY, 24, 12, anim, 0x00E5FF, ColorUtil.withAlpha(theme.border, 0.85f * open));
                if (inBody) {
                    hitRects.add(new HitRect(swX - 2, swY - 2, 28, 16, () -> {
                        e.enabled = !e.enabled;
                        sellDb.save();
                    }, null));
                }

                g.item(UiDraw.resolveIcon(e.itemId), cardX + 36, ry + 8);
                int textMaxW = cardW - 252;
                UiDraw.drawClippedText(g, font, e.displayName, cardX + 56, ry + 5, textMaxW,
                        ColorUtil.withAlpha(e.enabled ? theme.textPrimary : theme.textMuted, open));
                UiDraw.drawClippedText(g, font, e.category.label + " • " + e.source, cardX + 56, ry + 18, textMaxW,
                        ColorUtil.withAlpha(theme.textMuted, 0.80f * open));

                // Clickable Base 1x price box
                int baseBoxX = cardX + cardW - 188;
                int boxW = 74;
                int boxY = ry + 7;
                boolean editing = focusedField == TextFieldId.INLINE_SLASH_SELL && editingSellEntry == e;
                String baseDisplay = editing ? inlineEditBuffer : PriceFormat.format(e.baseUnitPrice);
                drawInlinePriceBox(g, baseBoxX, boxY, boxW, 18, baseDisplay, editing, 0x00E5FF, theme, open, mx, my);
                if (inBody) {
                    hitRects.add(new HitRect(baseBoxX, boxY, boxW, 18, () -> {
                        commitInlineEdit();
                        editingSellEntry = e;
                        focusedField = TextFieldId.INLINE_SLASH_SELL;
                        inlineEditBuffer = PriceFormat.formatEditable(e.baseUnitPrice);
                    }, null));
                }

                // Effective payout at user's multiplier
                double effective = e.baseUnitPrice * Math.max(1.0, cfg.sellMultiplier);
                g.text(font, PriceFormat.format(effective), cardX + cardW - 102, ry + 12, ColorUtil.withAlpha(0x34D399, open), false);

                // Delete button
                int delX = cardX + cardW - 22;
                int delY = ry + 8;
                boolean delHov = UiDraw.isHovered(mx, my, delX, delY, 15, 16);
                UiDraw.fillRounded(g, delX, delY, 15, 16, 3, ColorUtil.withAlpha(delHov ? 0xEF4444 : theme.bgBase, 0.78f * open));
                g.centeredText(font, "×", delX + 8, delY + 4, ColorUtil.withAlpha(delHov ? 0xFFFFFF : theme.textMuted, open));
                if (inBody) {
                    String idToRemove = e.itemId;
                    hitRects.add(new HitRect(delX, delY, 15, 16, () -> {
                        if (editingSellEntry == e) {
                            editingSellEntry = null;
                            focusedField = TextFieldId.NONE;
                        }
                        sellDb.removeEntry(idToRemove);
                    }, null));
                }
            }
            ry += rowH + rowGap;
        }
        g.disableScissor();
        drawScrollbar(g, x + w - 6, listY, listH, theme, open);
    }

    // =========================================================================
    // TAB 3: WATCHLIST (VALUABLE ITEMS)
    // =========================================================================
    private void renderWatchlistTab(GuiGraphicsExtractor g, int x, int y, int w, int h, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, float dt, int mx, int my) {
        MarketDatabase db = DonutFlipperMod.getInstance().getMarketDatabase();
        int pad = 12;
        int curY = y + 10;

        // Top toolbar: Search + Add Item + Reset
        int searchW = 160;
        drawTextInput(g, x + pad, curY, searchW, 20, TextFieldId.SEARCH, searchQuery, "Search watchlist...", theme, accent, open, mx, my);

        int addW = 86;
        int resetW = 54;
        int resetX = x + w - pad - resetW;
        int addX = resetX - addW - 5;

        boolean addHov = UiDraw.isHovered(mx, my, addX, curY, addW, 20);
        UiDraw.fillRounded(g, addX, curY, addW, 20, 4, ColorUtil.withAlpha(showAddForm ? 0x10B981 : accent, (showAddForm || addHov ? 0.30f : 0.18f) * open));
        UiDraw.outlineRounded(g, addX, curY, addW, 20, 4, ColorUtil.withAlpha(showAddForm ? 0x10B981 : accent, 0.8f * open));
        g.centeredText(font, showAddForm ? "Close Form" : "+ Add Item", addX + addW / 2, curY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(addX, curY, addW, 20, () -> showAddForm = !showAddForm, null));

        boolean rstHov = UiDraw.isHovered(mx, my, resetX, curY, resetW, 20);
        UiDraw.fillRounded(g, resetX, curY, resetW, 20, 4, ColorUtil.withAlpha(rstHov ? 0xEF4444 : theme.bgCard, (rstHov ? 0.25f : 0.78f) * open));
        UiDraw.outlineRounded(g, resetX, curY, resetW, 20, 4, ColorUtil.withAlpha(rstHov ? 0xEF4444 : theme.border, 0.75f * open));
        g.centeredText(font, "Defaults", resetX + resetW / 2, curY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(resetX, curY, resetW, 20, () -> {
            db.resetWatchlistDefaults();
            flashStatus("Watchlist Reset!");
        }, null));

        curY += 26;

        // Category pills
        int cx = x + pad;
        cx = drawCategoryPill(g, cx, curY, "All", null, theme, accent, open, mx, my);
        for (WatchlistItem.Category cat : WatchlistItem.Category.values()) {
            cx = drawCategoryPill(g, cx, curY, cat.label, cat, theme, accent, open, mx, my);
        }
        curY += 24;

        // Optional inline Add Custom Item form
        if (showAddForm) {
            int formH = 66;
            UiDraw.fillRounded(g, x + pad, curY, w - pad * 2, formH, 5, ColorUtil.withAlpha(theme.bgCard, 0.94f * open));
            UiDraw.outlineRounded(g, x + pad, curY, w - pad * 2, formH, 5, ColorUtil.withAlpha(accent, 0.65f * open));

            int fx = x + pad + 8;
            int fy = curY + 7;
            int halfW = (w - pad * 2 - 24) / 3;

            g.text(font, "Label", fx, fy, ColorUtil.withAlpha(theme.textMuted, open), false);
            drawTextInput(g, fx, fy + 10, halfW, 18, TextFieldId.ADD_NAME, addName, "e.g. Blaze Spawner", theme, accent, open, mx, my);

            g.text(font, "Minecraft Item ID", fx + halfW + 4, fy, ColorUtil.withAlpha(theme.textMuted, open), false);
            drawTextInput(g, fx + halfW + 4, fy + 10, halfW, 18, TextFieldId.ADD_ITEM_ID, addItemId, "minecraft:spawner", theme, accent, open, mx, my);

            g.text(font, "Keyword (optional)", fx + (halfW + 4) * 2, fy, ColorUtil.withAlpha(theme.textMuted, open), false);
            drawTextInput(g, fx + (halfW + 4) * 2, fy + 10, halfW, 18, TextFieldId.ADD_KEYWORD, addKeyword, "e.g. blaze", theme, accent, open, mx, my);

            int row2Y = fy + 33;
            int pW = 92;
            g.text(font, "Max Buy:", fx, row2Y + 5, ColorUtil.withAlpha(theme.textMuted, open), false);
            drawTextInput(g, fx + 48, row2Y, pW, 18, TextFieldId.ADD_MAX_BUY, addMaxBuy, "e.g. 1.5m", theme, accent, open, mx, my);

            g.text(font, "Est Sell:", fx + 150, row2Y + 5, ColorUtil.withAlpha(theme.textMuted, open), false);
            drawTextInput(g, fx + 195, row2Y, pW, 18, TextFieldId.ADD_EST_SELL, addEstSell, "e.g. 2.2m", theme, accent, open, mx, my);

            int btnX = x + w - pad - 82;
            boolean okHov = UiDraw.isHovered(mx, my, btnX, row2Y, 74, 18);
            UiDraw.fillRounded(g, btnX, row2Y, 74, 18, 4, ColorUtil.withAlpha(0x10B981, (okHov ? 0.40f : 0.25f) * open));
            UiDraw.outlineRounded(g, btnX, row2Y, 74, 18, 4, ColorUtil.withAlpha(0x10B981, 0.85f * open));
            g.centeredText(font, "Add Target", btnX + 37, row2Y + 5, ColorUtil.withAlpha(0xFFFFFF, open));
            hitRects.add(new HitRect(btnX, row2Y, 74, 18, this::submitAddWatchlistItem, null));

            curY += formH + 8;
        }

        // Column headers
        int hdrX = x + pad;
        int hdrW = w - pad * 2 - 4;
        g.text(font, "ITEM  (Click Max Buy / Est Sell to edit e.g. 450m, 2.5k)", hdrX + 4, curY, ColorUtil.withAlpha(theme.textMuted, 0.80f * open), false);
        g.text(font, "MAX BUY", hdrX + hdrW - 188, curY, ColorUtil.withAlpha(0xF5A623, 0.90f * open), false);
        g.text(font, "EST SELL", hdrX + hdrW - 108, curY, ColorUtil.withAlpha(0x34D399, 0.90f * open), false);
        curY += 13;

        int listY = curY;
        int listH = (y + h) - listY - 8;

        List<WatchlistItem> items = new ArrayList<>();
        String q = searchQuery.toLowerCase(Locale.ROOT).trim();
        for (WatchlistItem item : db.getWatchlist()) {
            if (watchlistCategory != null && item.category != watchlistCategory) continue;
            if (!q.isEmpty() && !item.displayName.toLowerCase(Locale.ROOT).contains(q)
                    && !item.itemId.toLowerCase(Locale.ROOT).contains(q)
                    && !item.keyword.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            items.add(item);
        }

        int rowH = 34;
        int rowGap = 4;
        maxScrollOffset = Math.max(0.0, items.size() * (rowH + rowGap) - listH);
        scrollOffset = Math.clamp(scrollOffset, 0.0, maxScrollOffset);

        g.enableScissor(x, listY, x + w, listY + listH);
        int ry = listY - (int) Math.round(scrollOffset);
        boolean inBody = my >= listY && my <= listY + listH;

        for (WatchlistItem item : items) {
            if (ry + rowH >= listY && ry <= listY + listH) {
                int cardX = x + pad;
                int cardW = w - pad * 2 - 4;
                UiDraw.fillRounded(g, cardX, ry, cardW, rowH, 5, ColorUtil.withAlpha(theme.bgCard, (item.enabled ? 0.86f : 0.45f) * open));
                UiDraw.outlineRounded(g, cardX, ry, cardW, rowH, 5, ColorUtil.withAlpha(item.enabled ? theme.border : ColorUtil.darken(theme.border, 0.3f), 0.70f * open));

                // Toggle switch
                float anim = stepAnim("watch_" + item.id, item.enabled, dt);
                int swX = cardX + 7;
                int swY = ry + 11;
                UiDraw.drawToggleSwitch(g, swX, swY, 24, 12, anim, accent, ColorUtil.withAlpha(theme.border, 0.85f * open));
                if (inBody) {
                    hitRects.add(new HitRect(swX - 2, swY - 2, 28, 16, () -> {
                        item.enabled = !item.enabled;
                        db.saveWatchlist();
                    }, null));
                }

                // Item icon
                g.item(UiDraw.resolveIcon(item.itemId), cardX + 36, ry + 9);

                // Name + Category & Market Median hint
                int textMaxW = cardW - 252;
                UiDraw.drawClippedText(g, font, item.displayName, cardX + 56, ry + 6, textMaxW,
                        ColorUtil.withAlpha(item.enabled ? theme.textPrimary : theme.textMuted, open));

                MarketDatabase.MarketRecord rec = db.getMarketRecord(item.itemId);
                String sub = item.category.label
                        + (item.keyword != null && !item.keyword.isBlank() ? " • \"" + item.keyword + "\"" : "")
                        + (rec != null && rec.sampleCount() > 0 ? " • AH Med: " + PriceFormat.format(rec.getMarketMedian()) : "");
                UiDraw.drawClippedText(g, font, sub, cardX + 56, ry + 19, textMaxW, ColorUtil.withAlpha(theme.textMuted, 0.82f * open));

                // Editable Max Buy box
                int buyBoxX = cardX + cardW - 190;
                int sellBoxX = cardX + cardW - 110;
                int boxW = 74;
                int boxY = ry + 8;

                boolean editBuy = focusedField == TextFieldId.INLINE_BUY && editingWatchItem == item;
                String buyVal = editBuy ? inlineEditBuffer : PriceFormat.format(item.maxBuyPrice);
                drawInlinePriceBox(g, buyBoxX, boxY, boxW, 18, buyVal, editBuy, 0xF5A623, theme, open, mx, my);
                if (inBody) {
                    hitRects.add(new HitRect(buyBoxX, boxY, boxW, 18, () -> {
                        commitInlineEdit();
                        editingWatchItem = item;
                        focusedField = TextFieldId.INLINE_BUY;
                        inlineEditBuffer = PriceFormat.formatEditable(item.maxBuyPrice);
                    }, null));
                }

                // Editable Est Sell box
                boolean editSell = focusedField == TextFieldId.INLINE_SELL && editingWatchItem == item;
                String sellVal = editSell ? inlineEditBuffer : PriceFormat.format(item.estSellPrice);
                drawInlinePriceBox(g, sellBoxX, boxY, boxW, 18, sellVal, editSell, 0x10B981, theme, open, mx, my);
                if (inBody) {
                    hitRects.add(new HitRect(sellBoxX, boxY, boxW, 18, () -> {
                        commitInlineEdit();
                        editingWatchItem = item;
                        focusedField = TextFieldId.INLINE_SELL;
                        inlineEditBuffer = PriceFormat.formatEditable(item.estSellPrice);
                    }, null));
                }

                // Delete button
                int delX = cardX + cardW - 24;
                int delY = ry + 9;
                boolean delHov = UiDraw.isHovered(mx, my, delX, delY, 16, 16);
                UiDraw.fillRounded(g, delX, delY, 16, 16, 3, ColorUtil.withAlpha(delHov ? 0xEF4444 : theme.bgBase, 0.78f * open));
                g.centeredText(font, "×", delX + 8, delY + 4, ColorUtil.withAlpha(delHov ? 0xFFFFFF : theme.textMuted, open));
                if (inBody) {
                    hitRects.add(new HitRect(delX, delY, 16, 16, () -> {
                        if (editingWatchItem == item) {
                            editingWatchItem = null;
                            focusedField = TextFieldId.NONE;
                        }
                        db.removeWatchlistItem(item);
                    }, null));
                }
            }
            ry += rowH + rowGap;
        }
        g.disableScissor();
        drawScrollbar(g, x + w - 6, listY, listH, theme, open);
    }

    // =========================================================================
    // TAB 3: MARKET DATA (AUTO-LEARNED AH PRICES)
    // =========================================================================
    private void renderMarketTab(GuiGraphicsExtractor g, int x, int y, int w, int h, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my) {
        MarketDatabase db = DonutFlipperMod.getInstance().getMarketDatabase();
        int pad = 12;
        int curY = y + 10;

        int searchW = 200;
        drawTextInput(g, x + pad, curY, searchW, 20, TextFieldId.SEARCH, searchQuery, "Search scanned AH items...", theme, accent, open, mx, my);

        int clearW = 86;
        int clearX = x + w - pad - clearW;
        boolean clrHov = UiDraw.isHovered(mx, my, clearX, curY, clearW, 20);
        UiDraw.fillRounded(g, clearX, curY, clearW, 20, 4, ColorUtil.withAlpha(clrHov ? 0xEF4444 : theme.bgCard, (clrHov ? 0.28f : 0.78f) * open));
        UiDraw.outlineRounded(g, clearX, curY, clearW, 20, 4, ColorUtil.withAlpha(clrHov ? 0xEF4444 : theme.border, 0.75f * open));
        g.centeredText(font, "Reset Market", clearX + clearW / 2, curY + 6, ColorUtil.withAlpha(theme.textPrimary, open));
        hitRects.add(new HitRect(clearX, curY, clearW, 20, () -> {
            db.clearMarketData();
            flashStatus("Market Cleared!");
        }, null));

        curY += 28;

        int hdrX = x + pad;
        int hdrW = w - pad * 2 - 4;
        g.text(font, "SCANNED ITEM", hdrX + 6, curY, ColorUtil.withAlpha(theme.textMuted, 0.85f * open), false);
        g.text(font, "LOWEST", hdrX + hdrW - 224, curY, ColorUtil.withAlpha(0x34D399, 0.9f * open), false);
        g.text(font, "MEDIAN", hdrX + hdrW - 156, curY, ColorUtil.withAlpha(0x38BDF8, 0.9f * open), false);
        g.text(font, "SCANS", hdrX + hdrW - 96, curY, ColorUtil.withAlpha(theme.textMuted, 0.85f * open), false);
        curY += 13;

        int listY = curY;
        int listH = (y + h) - listY - 8;

        List<MarketDatabase.MarketRecord> records = new ArrayList<>();
        String q = searchQuery.toLowerCase(Locale.ROOT).trim();
        for (MarketDatabase.MarketRecord rec : db.getSortedMarketRecords()) {
            if (!q.isEmpty() && !rec.displayName.toLowerCase(Locale.ROOT).contains(q)
                    && !rec.marketKey.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            records.add(rec);
        }

        int rowH = 30;
        int rowGap = 4;
        maxScrollOffset = Math.max(0.0, records.size() * (rowH + rowGap) - listH);
        scrollOffset = Math.clamp(scrollOffset, 0.0, maxScrollOffset);

        g.enableScissor(x, listY, x + w, listY + listH);
        boolean inBody = my >= listY && my <= listY + listH;

        if (records.isEmpty()) {
            int ey = listY + 18;
            UiDraw.fillRounded(g, x + pad, ey, w - pad * 2, 54, 6, ColorUtil.withAlpha(theme.bgCard, 0.65f * open));
            UiDraw.outlineRounded(g, x + pad, ey, w - pad * 2, 54, 6, ColorUtil.withAlpha(theme.border, 0.6f * open));
            g.centeredText(font, "No Auction House prices learned yet", x + w / 2, ey + 14, ColorUtil.withAlpha(theme.textPrimary, open));
            g.centeredText(font, "Browse pages in /ah on DonutSMP — DonutFlipper automatically tracks real market medians!",
                    x + w / 2, ey + 30, ColorUtil.withAlpha(theme.textMuted, 0.88f * open));
        } else {
            int ry = listY - (int) Math.round(scrollOffset);
            for (MarketDatabase.MarketRecord rec : records) {
                if (ry + rowH >= listY && ry <= listY + listH) {
                    int cardX = x + pad;
                    int cardW = w - pad * 2 - 4;
                    UiDraw.fillRounded(g, cardX, ry, cardW, rowH, 4, ColorUtil.withAlpha(theme.bgCard, 0.82f * open));
                    UiDraw.outlineRounded(g, cardX, ry, cardW, rowH, 4, ColorUtil.withAlpha(theme.border, 0.6f * open));

                    g.item(UiDraw.resolveIcon(rec.itemId), cardX + 8, ry + 7);
                    UiDraw.drawClippedText(g, font, rec.displayName, cardX + 29, ry + 11, cardW - 260, ColorUtil.withAlpha(theme.textPrimary, open));

                    g.text(font, PriceFormat.format(rec.getLowest()), cardX + cardW - 224, ry + 11, ColorUtil.withAlpha(0x34D399, open), false);
                    g.text(font, PriceFormat.format(rec.getMarketMedian()), cardX + cardW - 156, ry + 11, ColorUtil.withAlpha(0x38BDF8, open), false);
                    g.text(font, String.valueOf(rec.sampleCount()), cardX + cardW - 92, ry + 11, ColorUtil.withAlpha(theme.textMuted, open), false);

                    // 1-click "+ Watch" button
                    int wbX = cardX + cardW - 64;
                    int wbY = ry + 6;
                    boolean wbHov = UiDraw.isHovered(mx, my, wbX, wbY, 44, 18);
                    UiDraw.fillRounded(g, wbX, wbY, 44, 18, 3, ColorUtil.withAlpha(accent, (wbHov ? 0.34f : 0.18f) * open));
                    UiDraw.outlineRounded(g, wbX, wbY, 44, 18, 3, ColorUtil.withAlpha(accent, 0.7f * open));
                    g.centeredText(font, "+Watch", wbX + 22, wbY + 5, ColorUtil.withAlpha(theme.textPrimary, open));
                    if (inBody) {
                        hitRects.add(new HitRect(wbX, wbY, 44, 18, () -> {
                            double median = rec.getMarketMedian();
                            WatchlistItem wItem = new WatchlistItem(
                                    "mkt_" + System.currentTimeMillis(),
                                    rec.displayName,
                                    rec.itemId,
                                    "",
                                    WatchlistItem.Category.CUSTOM,
                                    Math.round(median * 0.80),
                                    Math.round(median)
                            );
                            db.addWatchlistItem(wItem);
                            flashStatus("Added to Watchlist!");
                        }, null));
                    }

                    // Delete button
                    int delX = cardX + cardW - 17;
                    int delY = ry + 7;
                    boolean delHov = UiDraw.isHovered(mx, my, delX, delY, 14, 16);
                    UiDraw.fillRounded(g, delX, delY, 14, 16, 3, ColorUtil.withAlpha(delHov ? 0xEF4444 : theme.bgBase, 0.78f * open));
                    g.centeredText(font, "×", delX + 7, delY + 4, ColorUtil.withAlpha(theme.textMuted, open));
                    if (inBody) {
                        String key = rec.marketKey;
                        hitRects.add(new HitRect(delX, delY, 14, 16, () -> db.removeMarketRecord(key), null));
                    }
                }
                ry += rowH + rowGap;
            }
        }
        g.disableScissor();
        drawScrollbar(g, x + w - 6, listY, listH, theme, open);
    }

    // =========================================================================
    // TAB 4: SETTINGS
    // =========================================================================
    private void renderSettingsTab(GuiGraphicsExtractor g, int x, int y, int w, int h, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, float dt, int mx, int my) {
        int pad = 12;
        int listY = y + 8;
        int listH = h - 16;

        g.enableScissor(x, listY, x + w, listY + listH);
        int curY = listY - (int) Math.round(scrollOffset);
        int startY = curY;
        int cw = w - pad * 2 - 6;
        int cx = x + pad;
        boolean inBody = my >= listY && my <= listY + listH;

        // SECTION 1: Flip Detection
        curY = drawSectionHeader(g, cx, curY, "FLIP DETECTION & PROFIT MATH", accent, open);

        // Valuation Mode Selector
        curY = drawModeRow(g, cx, curY, cw, "Price Valuation Mode", cfg.valuationMode.description,
                cfg.valuationMode.label, theme, accent, open, mx, my, inBody, () -> {
                    cfg.valuationMode = cfg.valuationMode.next();
                    cfg.save();
                });

        // Min Profit % Slider
        curY = drawSliderRow(g, cx, curY, cw, "Minimum Profit ROI (%)", "Minimum return after AH tax to flag a BUY deal",
                cfg.minProfitPercent, 1.0, 100.0, String.format(Locale.US, "%.0f%%", cfg.minProfitPercent),
                theme, accent, open, inBody, v -> {
                    cfg.minProfitPercent = Math.round(v);
                    if (cfg.snipeProfitPercent < cfg.minProfitPercent + 5) {
                        cfg.snipeProfitPercent = cfg.minProfitPercent + 5;
                    }
                    cfg.save();
                });

        // Snipe ROI % Slider
        curY = drawSliderRow(g, cx, curY, cw, "Snipe Deal Threshold (%)", "ROI % that upgrades a deal to a gold SNIPE alert",
                cfg.snipeProfitPercent, 10.0, 150.0, String.format(Locale.US, "%.0f%%", cfg.snipeProfitPercent),
                theme, 0xF5A623, open, inBody, v -> {
                    cfg.snipeProfitPercent = Math.max(cfg.minProfitPercent + 5, Math.round(v));
                    cfg.save();
                });

        // Min Profit Dollars (Editable Box)
        curY = drawMinProfitDollarsRow(g, cx, curY, cw, cfg, theme, accent, open, mx, my, inBody);

        // AH Tax % Slider
        curY = drawSliderRow(g, cx, curY, cw, "Auction House Tax (%)", "Deducted from resale price (DonutSMP default: 2.0%)",
                cfg.ahTaxPercent, 0.0, 15.0, String.format(Locale.US, "%.1f%%", cfg.ahTaxPercent),
                theme, accent, open, inBody, v -> {
                    cfg.ahTaxPercent = Math.round(v * 2.0) / 2.0;
                    cfg.save();
                });

        // Min Market Samples Slider
        curY = drawSliderRow(g, cx, curY, cw, "Min Market Scans", "Unique AH sightings required before trusting auto-learned median",
                cfg.minMarketSamples, 1.0, 15.0, cfg.minMarketSamples + " scans",
                theme, accent, open, inBody, v -> {
                    cfg.minMarketSamples = (int) Math.round(v);
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "shulker_scan", "Evaluate Filled Shulker Contents",
                "Sums estimated value of valuable items packed inside Shulker Boxes",
                cfg.scanShulkerContents, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.scanShulkerContents = !cfg.scanShulkerContents;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "scan_all", "Scan All Chest GUIs",
                "Also scan non-AH chests (useful for testing or custom market menus)",
                cfg.scanAllChests, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.scanAllChests = !cfg.scanAllChests;
                    cfg.save();
                });

        curY += 8;
        // SECTION 2: /sell Menu Arbitrage
        curY = drawSectionHeader(g, cx, curY, "/SELL MENU ARBITRAGE (INSTANT 0% TAX PROFIT)", 0x00E5FF, open);

        curY = drawToggleRow(g, cx, curY, cw, "slash_sell_scan", "Enable /ah → /sell Profit Scanner",
                "Highlights AH items & filled Shulkers that sell for instant profit on /sell",
                cfg.enableSlashSellScan, theme, 0x00E5FF, open, dt, mx, my, inBody, () -> {
                    cfg.enableSlashSellScan = !cfg.enableSlashSellScan;
                    cfg.save();
                });

        curY = drawSliderRow(g, cx, curY, cw, "Your /sell Multiplier", "Multiplies base /sell prices (e.g. 1.0x, 2.4x — or run /df mult 2.4)",
                cfg.sellMultiplier, 1.0, 5.0, String.format(Locale.US, "%.1fx", cfg.sellMultiplier),
                theme, 0x00E5FF, open, inBody, v -> {
                    cfg.sellMultiplier = Math.round(v * 10.0) / 10.0;
                    cfg.save();
                });

        curY = drawMinSlashSellProfitRow(g, cx, curY, cw, cfg, theme, 0x00E5FF, open, mx, my, inBody);

        curY = drawToggleRow(g, cx, curY, cw, "auto_learn_sell", "Auto-Learn /sell & /worth Prices",
                "Automatically updates exact server /sell prices from /sell GUI & /worth chat",
                cfg.autoLearnSellPrices, theme, 0x00E5FF, open, dt, mx, my, inBody, () -> {
                    cfg.autoLearnSellPrices = !cfg.autoLearnSellPrices;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "srv_mult_worth", "Server /sell Shows Multiplied Worth",
                "Enable if DonutSMP already applies your multiplier inside /sell tooltips",
                cfg.serverShowsMultipliedWorth, theme, 0x00E5FF, open, dt, mx, my, inBody, () -> {
                    cfg.serverShowsMultipliedWorth = !cfg.serverShowsMultipliedWorth;
                    cfg.save();
                });

        curY += 8;
        // SECTION 3: Scam Protection
        curY = drawSectionHeader(g, cx, curY, "SCAM PROTECTION (K/M BAIT & FAKE ITEMS)", 0xFF2E4C, open);

        curY = drawToggleRow(g, cx, curY, cw, "detect_scams", "Enable Scam Detector",
                "Flags overpriced & K/M/B suffix-bait listings (e.g. $20M totem vs $20K)",
                cfg.detectScams, theme, 0xFF2E4C, open, dt, mx, my, inBody, () -> {
                    cfg.detectScams = !cfg.detectScams;
                    cfg.save();
                });

        curY = drawSliderRow(g, cx, curY, cw, "Scam Price Multiplier", "Flag item as SCAM when listed >= X times normal market value",
                cfg.scamMultiplier, 1.5, 25.0, String.format(Locale.US, "%.1fx", cfg.scamMultiplier),
                theme, 0xFF2E4C, open, inBody, v -> {
                    cfg.scamMultiplier = Math.round(v * 2.0) / 2.0;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "fake_renames", "Detect Fake Renamed Items",
                "Flags renamed junk pretending to be Spawners, Elytras, or filled Shulkers",
                cfg.detectFakeRenames, theme, 0xFF2E4C, open, dt, mx, my, inBody, () -> {
                    cfg.detectFakeRenames = !cfg.detectFakeRenames;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "hl_scams", "Highlight Scam Slots in /ah",
                "Draws pulsing crimson danger borders over SCAM listings inside /ah",
                cfg.highlightScamSlots, theme, 0xFF2E4C, open, dt, mx, my, inBody, () -> {
                    cfg.highlightScamSlots = !cfg.highlightScamSlots;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "scam_alerts", "Scam Chat, Sound & Toast Warnings",
                "Plays a low warning tone & alerts you whenever a scam appears on /ah",
                cfg.scamAlerts, theme, 0xFF2E4C, open, dt, mx, my, inBody, () -> {
                    cfg.scamAlerts = !cfg.scamAlerts;
                    cfg.save();
                });

        curY += 8;
        // SECTION 2: Alerts & Overlays
        curY = drawSectionHeader(g, cx, curY, "ALERTS & IN-GAME OVERLAYS", accent, open);

        curY = drawToggleRow(g, cx, curY, cw, "hl_slots", "Highlight Profitable AH Slots",
                "Draws glowing gold/green borders on BUY & SNIPE items inside /ah",
                cfg.highlightAhSlots, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.highlightAhSlots = !cfg.highlightAhSlots;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "side_panel", "Show AH Flipper Side Panel",
                "Displays ranked flips on the current /ah page beside the chest GUI",
                cfg.showAhSidePanel, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.showAhSidePanel = !cfg.showAhSidePanel;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "tooltips", "Inject Flip Profit Tooltips",
                "Shows Net Profit, ROI %, and Buy Verdict when hovering AH items",
                cfg.injectTooltips, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.injectTooltips = !cfg.injectTooltips;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "sound", "Sound Chime Alerts",
                "Plays a crisp bell chime whenever a new profitable flip is spotted",
                cfg.soundAlerts, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.soundAlerts = !cfg.soundAlerts;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "chat", "Chat Flip Notifications",
                "Posts item name, buy price, estimated resale & slot # in chat",
                cfg.chatAlerts, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.chatAlerts = !cfg.chatAlerts;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "toasts", "HUD Alert Toasts",
                "Shows animated top-right BUY alert popups for new deals",
                cfg.hudToasts, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.hudToasts = !cfg.hudToasts;
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "hud_pill", "Top-Left Status Pill",
                "Shows compact DONUT FLIPPER status pill with ClickGUI keybind",
                cfg.showHudPill, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.showHudPill = !cfg.showHudPill;
                    cfg.save();
                });

        curY += 8;
        // SECTION 3: Appearance
        curY = drawSectionHeader(g, cx, curY, "CLICKGUI APPEARANCE", accent, open);

        // Theme presets card
        int themeCardH = 46;
        UiDraw.fillRounded(g, cx, curY, cw, themeCardH, 5, ColorUtil.withAlpha(theme.bgCard, 0.80f * open));
        UiDraw.outlineRounded(g, cx, curY, cw, themeCardH, 5, ColorUtil.withAlpha(theme.border, 0.55f * open));
        g.text(font, "Theme Preset", cx + 10, curY + 7, ColorUtil.withAlpha(theme.textPrimary, open), false);

        FlipperConfig.ThemePreset[] presets = FlipperConfig.ThemePreset.values();
        int tpGap = 5;
        int tpW = (cw - 20 - tpGap * (presets.length - 1)) / presets.length;
        for (int i = 0; i < presets.length; i++) {
            FlipperConfig.ThemePreset p = presets[i];
            int px = cx + 10 + i * (tpW + tpGap);
            int py = curY + 21;
            boolean sel = cfg.theme == p;
            UiDraw.fillRounded(g, px, py, tpW, 18, 4, ColorUtil.withAlpha(sel ? p.defaultAccent : p.bgBase, (sel ? 0.30f : 0.92f) * open));
            UiDraw.outlineRounded(g, px, py, tpW, 18, 4, ColorUtil.withAlpha(sel ? p.defaultAccent : theme.border, 0.85f * open));
            UiDraw.drawClippedText(g, font, p.label, px + 6, py + 5, tpW - 10, ColorUtil.withAlpha(theme.textPrimary, open));
            if (inBody) {
                hitRects.add(new HitRect(px, py, tpW, 18, () -> {
                    cfg.theme = p;
                    cfg.accentColor = p.defaultAccent;
                    cfg.save();
                }, null));
            }
        }
        curY += themeCardH + 6;

        // Accent Swatches card
        int swCardH = 42;
        UiDraw.fillRounded(g, cx, curY, cw, swCardH, 5, ColorUtil.withAlpha(theme.bgCard, 0.80f * open));
        UiDraw.outlineRounded(g, cx, curY, cw, swCardH, 5, ColorUtil.withAlpha(theme.border, 0.55f * open));
        g.text(font, "Accent Color", cx + 10, curY + 7, ColorUtil.withAlpha(theme.textPrimary, open), false);

        int swGap = 6;
        int swW = (cw - 20 - swGap * (ACCENT_SWATCHES.length - 1)) / ACCENT_SWATCHES.length;
        for (int i = 0; i < ACCENT_SWATCHES.length; i++) {
            int rgb = ACCENT_SWATCHES[i];
            int sx = cx + 10 + i * (swW + swGap);
            int sy = curY + 21;
            UiDraw.fillRounded(g, sx, sy, swW, 14, 3, ColorUtil.withAlpha(rgb, open));
            if (cfg.accentColor == rgb) {
                UiDraw.outlineRounded(g, sx, sy, swW, 14, 3, ColorUtil.withAlpha(0xFFFFFF, open));
            }
            if (inBody) {
                hitRects.add(new HitRect(sx, sy, swW, 14, () -> {
                    cfg.accentColor = rgb;
                    cfg.save();
                }, null));
            }
        }
        curY += swCardH + 6;

        curY = drawSliderRow(g, cx, curY, cw, "Panel Opacity", "Background opacity for ClickGUI, AH Side Panel & HUD",
                cfg.backgroundOpacity, 60.0, 100.0, cfg.backgroundOpacity + "%",
                theme, accent, open, inBody, v -> {
                    cfg.backgroundOpacity = (int) Math.round(v);
                    cfg.save();
                });

        curY = drawToggleRow(g, cx, curY, cw, "dim_world", "Dim World Behind ClickGUI",
                "Adds subtle dark backdrop while ClickGUI is open",
                cfg.dimWorldInGui, theme, accent, open, dt, mx, my, inBody, () -> {
                    cfg.dimWorldInGui = !cfg.dimWorldInGui;
                    cfg.save();
                });

        int totalH = curY - startY + 10;
        maxScrollOffset = Math.max(0.0, totalH - listH);
        scrollOffset = Math.clamp(scrollOffset, 0.0, maxScrollOffset);

        g.disableScissor();
        drawScrollbar(g, x + w - 6, listY, listH, theme, open);
    }

    // =========================================================================
    // UI COMPONENT HELPERS
    // =========================================================================
    private void drawKpiCard(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, String value, int color, FlipperConfig.ThemePreset theme, float open) {
        UiDraw.fillRounded(g, x, y, w, h, 5, ColorUtil.withAlpha(theme.bgCard, 0.84f * open));
        UiDraw.outlineRounded(g, x, y, w, h, 5, ColorUtil.withAlpha(theme.border, 0.65f * open));
        UiDraw.fillRounded(g, x + 2, y + 7, 2, h - 14, 1, ColorUtil.withAlpha(color, open));
        UiDraw.drawClippedText(g, font, label, x + 9, y + 7, w - 14, ColorUtil.withAlpha(theme.textMuted, 0.9f * open));
        UiDraw.drawClippedText(g, font, value, x + 9, y + 21, w - 14, ColorUtil.withAlpha(ColorUtil.brighten(color, 0.2f), open));
    }

    private int drawCategoryPill(GuiGraphicsExtractor g, int x, int y, String label, WatchlistItem.Category cat, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my) {
        int pw = font.width(label) + 12;
        boolean sel = watchlistCategory == cat;
        boolean hov = UiDraw.isHovered(mx, my, x, y, pw, 18);
        int pillAccent = cat != null ? cat.color : accent;
        UiDraw.fillRounded(g, x, y, pw, 18, 4, ColorUtil.withAlpha(sel ? pillAccent : theme.bgCard, (sel ? 0.25f : (hov ? 0.9f : 0.72f)) * open));
        UiDraw.outlineRounded(g, x, y, pw, 18, 4, ColorUtil.withAlpha(sel ? pillAccent : theme.border, 0.75f * open));
        g.centeredText(font, label, x + pw / 2, y + 5, ColorUtil.withAlpha(sel ? theme.textPrimary : theme.textMuted, open));
        hitRects.add(new HitRect(x, y, pw, 18, () -> {
            watchlistCategory = cat;
            scrollOffset = 0;
        }, null));
        return x + pw + 4;
    }

    private int drawSellCategoryPill(GuiGraphicsExtractor g, int x, int y, String label, SellPriceDatabase.SellCategory cat, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my) {
        int pw = font.width(label) + 12;
        boolean sel = sellCategory == cat;
        boolean hov = UiDraw.isHovered(mx, my, x, y, pw, 18);
        int pillAccent = cat != null ? cat.color : accent;
        UiDraw.fillRounded(g, x, y, pw, 18, 4, ColorUtil.withAlpha(sel ? pillAccent : theme.bgCard, (sel ? 0.25f : (hov ? 0.9f : 0.72f)) * open));
        UiDraw.outlineRounded(g, x, y, pw, 18, 4, ColorUtil.withAlpha(sel ? pillAccent : theme.border, 0.75f * open));
        g.centeredText(font, label, x + pw / 2, y + 5, ColorUtil.withAlpha(sel ? theme.textPrimary : theme.textMuted, open));
        hitRects.add(new HitRect(x, y, pw, 18, () -> {
            sellCategory = cat;
            scrollOffset = 0;
        }, null));
        return x + pw + 4;
    }

    private void drawTextInput(GuiGraphicsExtractor g, int x, int y, int w, int h, TextFieldId id, String value, String placeholder, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my) {
        boolean focused = focusedField == id;
        boolean hover = UiDraw.isHovered(mx, my, x, y, w, h);
        UiDraw.fillRounded(g, x, y, w, h, 4, ColorUtil.withAlpha(theme.bgBase, 0.92f * open));
        UiDraw.outlineRounded(g, x, y, w, h, 4, ColorUtil.withAlpha(focused ? accent : (hover ? ColorUtil.brighten(theme.border, 0.15f) : theme.border), 0.85f * open));

        boolean empty = value == null || value.isEmpty();
        String cursor = (focused && (System.currentTimeMillis() / 450L) % 2 == 0) ? "_" : "";
        String display = empty && !focused ? placeholder : ((value == null ? "" : value) + cursor);
        int textColor = empty && !focused ? ColorUtil.withAlpha(theme.textMuted, 0.65f * open) : ColorUtil.withAlpha(theme.textPrimary, open);
        UiDraw.drawClippedText(g, font, display, x + 6, y + (h - 8) / 2, w - 12, textColor);

        hitRects.add(new HitRect(x, y, w, h, () -> {
            if (focusedField != id) {
                commitInlineEdit();
                focusedField = id;
            }
        }, () -> {
            // Right click clears the field
            if (id == TextFieldId.SEARCH) searchQuery = "";
            else if (id == TextFieldId.ADD_NAME) addName = "";
            else if (id == TextFieldId.ADD_ITEM_ID) addItemId = "";
            else if (id == TextFieldId.ADD_KEYWORD) addKeyword = "";
            else if (id == TextFieldId.ADD_MAX_BUY) addMaxBuy = "";
            else if (id == TextFieldId.ADD_EST_SELL) addEstSell = "";
            else if (id == TextFieldId.ADD_SELL_ITEM_ID) addSellItemId = "";
            else if (id == TextFieldId.ADD_SELL_PRICE) addSellPrice = "";
        }));
    }

    private void drawInlinePriceBox(GuiGraphicsExtractor g, int x, int y, int w, int h, String text, boolean editing, int accentColor, FlipperConfig.ThemePreset theme, float open, int mx, int my) {
        boolean hov = UiDraw.isHovered(mx, my, x, y, w, h);
        UiDraw.fillRounded(g, x, y, w, h, 4, ColorUtil.withAlpha(theme.bgBase, 0.92f * open));
        UiDraw.outlineRounded(g, x, y, w, h, 4, ColorUtil.withAlpha(editing ? accentColor : (hov ? ColorUtil.brighten(theme.border, 0.2f) : theme.border), (editing ? 0.95f : 0.72f) * open));
        String cursor = (editing && (System.currentTimeMillis() / 450L) % 2 == 0) ? "_" : "";
        UiDraw.drawClippedText(g, font, text + cursor, x + 6, y + 5, w - 10,
                ColorUtil.withAlpha(editing ? 0xFFFFFF : ColorUtil.brighten(accentColor, 0.25f), open));
    }

    private int drawSectionHeader(GuiGraphicsExtractor g, int x, int y, String title, int accent, float open) {
        g.text(font, title, x + 2, y + 2, ColorUtil.withAlpha(ColorUtil.brighten(accent, 0.2f), 0.95f * open), false);
        return y + 16;
    }

    private int drawModeRow(GuiGraphicsExtractor g, int x, int y, int w, String name, String desc, String valueLabel, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my, boolean inBody, Runnable onClick) {
        int rh = 34;
        boolean hov = inBody && UiDraw.isHovered(mx, my, x, y, w, rh);
        UiDraw.fillRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(hov ? ColorUtil.brighten(theme.bgCard, 0.04f) : theme.bgCard, 0.80f * open));
        UiDraw.outlineRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.border, 0.55f * open));

        int pillW = Math.max(76, font.width(valueLabel) + 18);
        int pillX = x + w - pillW - 10;
        UiDraw.drawClippedText(g, font, name, x + 10, y + 6, pillX - x - 16, ColorUtil.withAlpha(theme.textPrimary, open));
        UiDraw.drawClippedText(g, font, desc, x + 10, y + 19, pillX - x - 16, ColorUtil.withAlpha(theme.textMuted, 0.82f * open));

        UiDraw.fillRounded(g, pillX, y + 8, pillW, 18, 4, ColorUtil.withAlpha(accent, 0.22f * open));
        UiDraw.outlineRounded(g, pillX, y + 8, pillW, 18, 4, ColorUtil.withAlpha(accent, 0.72f * open));
        g.centeredText(font, valueLabel, pillX + pillW / 2, y + 13, ColorUtil.withAlpha(theme.textPrimary, open));

        if (inBody) {
            hitRects.add(new HitRect(x, y, w, rh, onClick, onClick));
        }
        return y + rh + 5;
    }

    private int drawToggleRow(GuiGraphicsExtractor g, int x, int y, int w, String animKey, String name, String desc, boolean enabled, FlipperConfig.ThemePreset theme, int accent, float open, float dt, int mx, int my, boolean inBody, Runnable onToggle) {
        int rh = 32;
        boolean hov = inBody && UiDraw.isHovered(mx, my, x, y, w, rh);
        UiDraw.fillRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(hov ? ColorUtil.brighten(theme.bgCard, 0.04f) : theme.bgCard, 0.80f * open));
        UiDraw.outlineRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.border, 0.55f * open));

        UiDraw.drawClippedText(g, font, name, x + 10, y + 5, w - 58, ColorUtil.withAlpha(theme.textPrimary, open));
        UiDraw.drawClippedText(g, font, desc, x + 10, y + 18, w - 58, ColorUtil.withAlpha(theme.textMuted, 0.80f * open));

        float anim = stepAnim("set_" + animKey, enabled, dt);
        UiDraw.drawToggleSwitch(g, x + w - 38, y + 9, 28, 14, anim, accent, ColorUtil.withAlpha(theme.border, 0.9f * open));

        if (inBody) {
            hitRects.add(new HitRect(x, y, w, rh, onToggle, null));
        }
        return y + rh + 5;
    }

    private int drawSliderRow(GuiGraphicsExtractor g, int x, int y, int w, String name, String desc, double value, double min, double max, String valueLabel, FlipperConfig.ThemePreset theme, int accent, float open, boolean inBody, DoubleConsumer setter) {
        int rh = 42;
        UiDraw.fillRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.bgCard, 0.80f * open));
        UiDraw.outlineRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.border, 0.55f * open));

        int valW = font.width(valueLabel);
        g.text(font, valueLabel, x + w - valW - 10, y + 6, ColorUtil.withAlpha(ColorUtil.brighten(accent, 0.25f), open), false);
        UiDraw.drawClippedText(g, font, name, x + 10, y + 6, w - valW - 26, ColorUtil.withAlpha(theme.textPrimary, open));
        UiDraw.drawClippedText(g, font, desc, x + 10, y + 17, w - 20, ColorUtil.withAlpha(theme.textMuted, 0.78f * open));

        int trackX = x + 10;
        int trackY = y + 31;
        int trackW = w - 20;
        int trackH = 4;
        double ratio = Math.clamp((value - min) / Math.max(0.0001, max - min), 0.0, 1.0);
        int fillW = Math.max(2, (int) Math.round(trackW * ratio));

        UiDraw.fillRounded(g, trackX, trackY, trackW, trackH, 2, ColorUtil.withAlpha(theme.bgBase, 0.95f * open));
        UiDraw.fillRounded(g, trackX, trackY, fillW, trackH, 2, ColorUtil.withAlpha(accent, open));
        int knobX = trackX + fillW - 4;
        UiDraw.fillRounded(g, knobX, trackY - 3, 8, 10, 4, ColorUtil.withAlpha(0xFFFFFF, open));

        if (inBody) {
            sliderZones.add(new SliderZone(trackX - 4, trackY - 6, trackW + 8, 16, min, max, setter));
        }
        return y + rh + 5;
    }

    private int drawMinProfitDollarsRow(GuiGraphicsExtractor g, int x, int y, int w, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my, boolean inBody) {
        int rh = 34;
        UiDraw.fillRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.bgCard, 0.80f * open));
        UiDraw.outlineRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.border, 0.55f * open));

        int boxW = 92;
        int boxX = x + w - boxW - 10;
        UiDraw.drawClippedText(g, font, "Minimum Net Profit ($)", x + 10, y + 6, boxX - x - 16, ColorUtil.withAlpha(theme.textPrimary, open));
        UiDraw.drawClippedText(g, font, "Click box & type shorthand (e.g. 250k, 1.5m)", x + 10, y + 19, boxX - x - 16, ColorUtil.withAlpha(theme.textMuted, 0.80f * open));

        boolean editing = focusedField == TextFieldId.MIN_PROFIT_DOLLARS;
        String display = editing ? minProfitBuffer : PriceFormat.format(cfg.minProfitDollars);
        drawInlinePriceBox(g, boxX, y + 8, boxW, 18, display, editing, 0x10B981, theme, open, mx, my);

        if (inBody) {
            hitRects.add(new HitRect(boxX, y + 8, boxW, 18, () -> {
                commitInlineEdit();
                focusedField = TextFieldId.MIN_PROFIT_DOLLARS;
                minProfitBuffer = PriceFormat.formatEditable(cfg.minProfitDollars);
            }, null));
        }
        return y + rh + 5;
    }

    private int drawMinSlashSellProfitRow(GuiGraphicsExtractor g, int x, int y, int w, FlipperConfig cfg, FlipperConfig.ThemePreset theme, int accent, float open, int mx, int my, boolean inBody) {
        int rh = 34;
        UiDraw.fillRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.bgCard, 0.80f * open));
        UiDraw.outlineRounded(g, x, y, w, rh, 5, ColorUtil.withAlpha(theme.border, 0.55f * open));

        int boxW = 92;
        int boxX = x + w - boxW - 10;
        UiDraw.drawClippedText(g, font, "Min /sell Instant Profit ($)", x + 10, y + 6, boxX - x - 16, ColorUtil.withAlpha(theme.textPrimary, open));
        UiDraw.drawClippedText(g, font, "Minimum guaranteed cash profit via /sell (e.g. 10k, 100k)", x + 10, y + 19, boxX - x - 16, ColorUtil.withAlpha(theme.textMuted, 0.80f * open));

        boolean editing = focusedField == TextFieldId.MIN_SLASH_SELL_PROFIT;
        String display = editing ? minSlashSellBuffer : PriceFormat.format(cfg.minSlashSellProfit);
        drawInlinePriceBox(g, boxX, y + 8, boxW, 18, display, editing, 0x00E5FF, theme, open, mx, my);

        if (inBody) {
            hitRects.add(new HitRect(boxX, y + 8, boxW, 18, () -> {
                commitInlineEdit();
                focusedField = TextFieldId.MIN_SLASH_SELL_PROFIT;
                minSlashSellBuffer = PriceFormat.formatEditable(cfg.minSlashSellProfit);
            }, null));
        }
        return y + rh + 5;
    }

    private void drawScrollbar(GuiGraphicsExtractor g, int x, int y, int h, FlipperConfig.ThemePreset theme, float open) {
        if (maxScrollOffset <= 1.0) return;
        g.fill(x, y + 2, x + 3, y + h - 2, ColorUtil.withAlpha(theme.border, 0.35f * open));
        double viewRatio = h / (h + maxScrollOffset);
        int thumbH = Math.max(20, (int) Math.round((h - 4) * viewRatio));
        int travel = Math.max(1, (h - 4) - thumbH);
        int thumbY = y + 2 + (int) Math.round((scrollOffset / maxScrollOffset) * travel);
        UiDraw.fillRounded(g, x, thumbY, 3, thumbH, 1, ColorUtil.withAlpha(theme.textMuted, 0.7f * open));
    }

    // =========================================================================
    // FORM & INLINE EDIT LOGIC
    // =========================================================================
    private void commitInlineEdit() {
        FlipperConfig cfg = DonutFlipperMod.getInstance().getConfig();
        MarketDatabase db = DonutFlipperMod.getInstance().getMarketDatabase();

        if (focusedField == TextFieldId.INLINE_BUY && editingWatchItem != null) {
            double parsed = PriceFormat.parseInput(inlineEditBuffer);
            if (parsed > 0) {
                editingWatchItem.maxBuyPrice = parsed;
                db.saveWatchlist();
                flashStatus("Buy target updated!");
            }
            editingWatchItem = null;
        } else if (focusedField == TextFieldId.INLINE_SELL && editingWatchItem != null) {
            double parsed = PriceFormat.parseInput(inlineEditBuffer);
            if (parsed > 0) {
                editingWatchItem.estSellPrice = parsed;
                db.saveWatchlist();
                flashStatus("Sell value updated!");
            }
            editingWatchItem = null;
        } else if (focusedField == TextFieldId.INLINE_SLASH_SELL && editingSellEntry != null) {
            double parsed = PriceFormat.parseInput(inlineEditBuffer);
            if (parsed > 0) {
                editingSellEntry.baseUnitPrice = parsed;
                editingSellEntry.source = "Manual";
                DonutFlipperMod.getInstance().getSellPriceDatabase().save();
                flashStatus("/sell price saved!");
            }
            editingSellEntry = null;
        } else if (focusedField == TextFieldId.MIN_PROFIT_DOLLARS) {
            double parsed = PriceFormat.parseInput(minProfitBuffer);
            if (parsed >= 0) {
                cfg.minProfitDollars = parsed;
                cfg.save();
                flashStatus("Min profit updated!");
            }
            minProfitBuffer = PriceFormat.formatEditable(cfg.minProfitDollars);
        } else if (focusedField == TextFieldId.MIN_SLASH_SELL_PROFIT) {
            double parsed = PriceFormat.parseInput(minSlashSellBuffer);
            if (parsed >= 1) {
                cfg.minSlashSellProfit = parsed;
                cfg.save();
                flashStatus("/sell min updated!");
            }
            minSlashSellBuffer = PriceFormat.formatEditable(cfg.minSlashSellProfit);
        }
    }

    private void submitAddSellItem() {
        double price = PriceFormat.parseInput(addSellPrice);
        String itemId = addSellItemId.trim();
        if (!itemId.isEmpty() && !itemId.contains(":")) {
            itemId = "minecraft:" + itemId.toLowerCase(Locale.ROOT).replace(' ', '_');
        }
        if (itemId.isEmpty() || price <= 0) {
            flashStatus("Enter valid ID & price!");
            return;
        }
        String label = AuctionParser.prettifyItemId(itemId);
        DonutFlipperMod.getInstance().getSellPriceDatabase().setManualPrice(itemId, label, price, SellPriceDatabase.SellCategory.CUSTOM);
        showAddSellForm = false;
        focusedField = TextFieldId.NONE;
        flashStatus("Saved " + label + "!");
    }

    private void submitAddWatchlistItem() {
        double maxBuy = PriceFormat.parseInput(addMaxBuy);
        double estSell = PriceFormat.parseInput(addEstSell);
        String itemId = addItemId.trim();
        if (!itemId.isEmpty() && !itemId.contains(":")) {
            itemId = "minecraft:" + itemId.toLowerCase(Locale.ROOT).replace(' ', '_');
        }
        String label = addName.trim();
        if (label.isEmpty()) {
            label = AuctionParser.prettifyItemId(itemId);
        }
        if (itemId.isEmpty() || maxBuy <= 0 || estSell <= 0) {
            flashStatus("Enter valid ID & prices!");
            return;
        }
        WatchlistItem item = new WatchlistItem(
                "custom_" + System.currentTimeMillis(),
                label,
                itemId,
                addKeyword.trim(),
                WatchlistItem.Category.CUSTOM,
                maxBuy,
                estSell
        );
        DonutFlipperMod.getInstance().getMarketDatabase().addWatchlistItem(item);
        addName = "";
        addKeyword = "";
        showAddForm = false;
        focusedField = TextFieldId.NONE;
        flashStatus("Added " + label + "!");
    }

    // =========================================================================
    // INPUT EVENTS
    // =========================================================================
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();

        // 1. Sliders
        if (event.isLeftMouse()) {
            for (SliderZone zone : sliderZones) {
                if (zone.contains(mx, my)) {
                    commitInlineEdit();
                    focusedField = TextFieldId.NONE;
                    activeSlider = zone;
                    updateSlider(zone, mx);
                    return true;
                }
            }
        }

        // 2. Clickable HitRects
        for (HitRect rect : hitRects) {
            if (rect.contains(mx, my)) {
                if (event.isLeftMouse() && rect.onLeftClick() != null) {
                    rect.onLeftClick().run();
                    return true;
                }
                if (event.isRightMouse() && rect.onRightClick() != null) {
                    rect.onRightClick().run();
                    return true;
                }
            }
        }

        // Clicked empty space -> commit and blur text box
        commitInlineEdit();
        focusedField = TextFieldId.NONE;

        // 3. Window Title Bar Drag
        if (event.isLeftMouse() && UiDraw.isHovered(mx, my, winX, winY, winW, TITLE_BAR_H)) {
            draggingWindow = true;
            dragOffsetX = (int) Math.round(mx) - winX;
            dragOffsetY = (int) Math.round(my) - winY;
            return true;
        }

        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (activeSlider != null) {
            updateSlider(activeSlider, event.x());
            return true;
        }
        if (draggingWindow) {
            winX = (int) Math.round(event.x()) - dragOffsetX;
            winY = (int) Math.round(event.y()) - dragOffsetY;
            clampWindowPosition();
            FlipperConfig cfg = DonutFlipperMod.getInstance().getConfig();
            cfg.guiX = winX;
            cfg.guiY = winY;
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingWindow = false;
        activeSlider = null;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (UiDraw.isHovered(mouseX, mouseY, bodyX, bodyY, bodyW, bodyH)) {
            scrollOffset = Math.clamp(scrollOffset - scrollY * 24.0, 0.0, maxScrollOffset);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();

        if (focusedField != TextFieldId.NONE) {
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                if (focusedField == TextFieldId.ADD_EST_SELL) {
                    submitAddWatchlistItem();
                } else if (focusedField == TextFieldId.ADD_SELL_PRICE) {
                    submitAddSellItem();
                } else {
                    commitInlineEdit();
                    focusedField = TextFieldId.NONE;
                }
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE) {
                editingWatchItem = null;
                editingSellEntry = null;
                focusedField = TextFieldId.NONE;
                return true;
            }
            if (key == InputConstants.KEY_BACKSPACE) {
                backspaceActiveField();
                return true;
            }
            return true;
        }

        if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_RSHIFT || DonutFlipperMod.getInstance().matchesOpenGuiKey(event)) {
            DonutFlipperMod.getInstance().markGuiClosedFromKey();
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (focusedField != TextFieldId.NONE && event.isAllowedChatCharacter()) {
            appendToActiveField(event.codepointAsString());
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public void removed() {
        super.removed();
        commitInlineEdit();
        FlipperConfig cfg = DonutFlipperMod.getInstance().getConfig();
        cfg.guiX = winX;
        cfg.guiY = winY;
        cfg.save();
    }

    private void updateSlider(SliderZone zone, double mx) {
        double trackStart = zone.x() + 4;
        double trackLen = Math.max(1.0, zone.w() - 8);
        double ratio = Math.clamp((mx - trackStart) / trackLen, 0.0, 1.0);
        zone.setter().accept(zone.min() + ratio * (zone.max() - zone.min()));
    }

    private void appendToActiveField(String ch) {
        switch (focusedField) {
            case SEARCH -> { if (searchQuery.length() < 28) searchQuery += ch; }
            case INLINE_BUY, INLINE_SELL, INLINE_SLASH_SELL -> { if (inlineEditBuffer.length() < 16) inlineEditBuffer += ch; }
            case MIN_PROFIT_DOLLARS -> { if (minProfitBuffer.length() < 16) minProfitBuffer += ch; }
            case MIN_SLASH_SELL_PROFIT -> { if (minSlashSellBuffer.length() < 16) minSlashSellBuffer += ch; }
            case ADD_NAME -> { if (addName.length() < 28) addName += ch; }
            case ADD_ITEM_ID -> { if (addItemId.length() < 42) addItemId += ch; }
            case ADD_KEYWORD -> { if (addKeyword.length() < 24) addKeyword += ch; }
            case ADD_MAX_BUY -> { if (addMaxBuy.length() < 16) addMaxBuy += ch; }
            case ADD_EST_SELL -> { if (addEstSell.length() < 16) addEstSell += ch; }
            case ADD_SELL_ITEM_ID -> { if (addSellItemId.length() < 42) addSellItemId += ch; }
            case ADD_SELL_PRICE -> { if (addSellPrice.length() < 16) addSellPrice += ch; }
            default -> {}
        }
    }

    private void backspaceActiveField() {
        switch (focusedField) {
            case SEARCH -> searchQuery = dropLast(searchQuery);
            case INLINE_BUY, INLINE_SELL, INLINE_SLASH_SELL -> inlineEditBuffer = dropLast(inlineEditBuffer);
            case MIN_PROFIT_DOLLARS -> minProfitBuffer = dropLast(minProfitBuffer);
            case MIN_SLASH_SELL_PROFIT -> minSlashSellBuffer = dropLast(minSlashSellBuffer);
            case ADD_NAME -> addName = dropLast(addName);
            case ADD_ITEM_ID -> addItemId = dropLast(addItemId);
            case ADD_KEYWORD -> addKeyword = dropLast(addKeyword);
            case ADD_MAX_BUY -> addMaxBuy = dropLast(addMaxBuy);
            case ADD_EST_SELL -> addEstSell = dropLast(addEstSell);
            case ADD_SELL_ITEM_ID -> addSellItemId = dropLast(addSellItemId);
            case ADD_SELL_PRICE -> addSellPrice = dropLast(addSellPrice);
            default -> {}
        }
    }

    private static String dropLast(String s) {
        return (s == null || s.isEmpty()) ? "" : s.substring(0, s.length() - 1);
    }

    private static String formatAge(long ms) {
        long sec = Math.max(0, ms / 1000L);
        if (sec < 60) return sec + "s ago";
        long min = sec / 60;
        if (min < 60) return min + "m ago";
        return (min / 60) + "h ago";
    }
}
