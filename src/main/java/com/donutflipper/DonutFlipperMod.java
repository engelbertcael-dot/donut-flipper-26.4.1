package com.donutflipper;

import com.donutflipper.config.FlipperConfig;
import com.donutflipper.gui.ClickGuiScreen;
import com.donutflipper.market.AuctionParser;
import com.donutflipper.market.FlipAlertManager;
import com.donutflipper.market.FlipAnalyzer;
import com.donutflipper.market.MarketDatabase;
import com.donutflipper.render.HudOverlayRenderer;
import com.donutflipper.render.TooltipHandler;
import com.donutflipper.util.PriceFormat;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingContext;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;

public class DonutFlipperMod implements ClientModInitializer {
    public static final String MOD_ID = "donutflipper";
    public static final Logger LOGGER = LoggerFactory.getLogger("DonutFlipper");

    private static DonutFlipperMod instance;

    private FlipperConfig config;
    private MarketDatabase marketDatabase;
    private FlipAlertManager alertManager;
    private FlipAnalyzer flipAnalyzer;

    private KeyMapping openGuiKey;
    private KeyMapping toggleScannerKey;

    private boolean wasGuiKeyDown = false;
    private boolean pendingOpenGui = false;
    private int scanTickCounter = 0;

    public static DonutFlipperMod getInstance() {
        return instance;
    }

    @Override
    public void onInitializeClient() {
        instance = this;
        LOGGER.info("Initializing DonutFlipper 1.1.0 for Minecraft 26.4.1 (DonutSMP AH Flipper + Scam Detector)");

        config = FlipperConfig.load();
        marketDatabase = new MarketDatabase();
        marketDatabase.load();
        alertManager = new FlipAlertManager(config);
        flipAnalyzer = new FlipAnalyzer(config, marketDatabase, alertManager);

        KeyMapping.Category keyCategory = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath(MOD_ID, "main")
        );
        openGuiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.donutflipper.open_gui",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_RSHIFT,
                keyCategory
        ), KeyMappingContext.IN_GAME);

        toggleScannerKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.donutflipper.toggle_scanner",
                InputConstants.Type.KEYBOARD,
                InputConstants.UNKNOWN.getValue(),
                keyCategory
        ), KeyMappingContext.IN_GAME);

        TooltipHandler.register();
        HudOverlayRenderer.register();
        registerCommands();

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> {
            var root = buildRootCommand("df");
            var alias = buildRootCommand("donutflipper");
            dispatcher.register(root);
            dispatcher.register(alias);
        });
    }

    private com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> buildRootCommand(String literal) {
        return ClientCommands.literal(literal)
                .executes(ctx -> {
                    pendingOpenGui = true;
                    return 1;
                })
                .then(ClientCommands.literal("gui").executes(ctx -> {
                    pendingOpenGui = true;
                    return 1;
                }))
                .then(ClientCommands.literal("toggle").executes(ctx -> {
                    config.enabled = !config.enabled;
                    config.save();
                    ctx.getSource().sendFeedback(Component.literal("[DonutFlipper] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal("AH Flip Scanner is now ").withStyle(ChatFormatting.WHITE))
                            .append(Component.literal(config.enabled ? "ON" : "OFF")
                                    .withStyle(config.enabled ? ChatFormatting.GREEN : ChatFormatting.RED)));
                    return 1;
                }))
                .then(ClientCommands.literal("deals").executes(ctx -> {
                    sendDealsSummary(ctx.getSource());
                    return 1;
                }))
                .then(ClientCommands.literal("scams").executes(ctx -> {
                    sendScamsSummary(ctx.getSource());
                    return 1;
                }))
                .then(ClientCommands.literal("clear").executes(ctx -> {
                    flipAnalyzer.clearSessionDeals();
                    alertManager.clearToasts();
                    ctx.getSource().sendFeedback(Component.literal("[DonutFlipper] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal("Cleared session flip deals.").withStyle(ChatFormatting.WHITE)));
                    return 1;
                }))
                .then(ClientCommands.literal("resetmarket").executes(ctx -> {
                    marketDatabase.clearMarketData();
                    ctx.getSource().sendFeedback(Component.literal("[DonutFlipper] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal("Reset auto-learned AH market history.").withStyle(ChatFormatting.WHITE)));
                    return 1;
                }))
                .then(ClientCommands.literal("test").executes(ctx -> {
                    flipAnalyzer.injectDemoDeals();
                    ctx.getSource().sendFeedback(Component.literal("[DonutFlipper] ")
                            .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                            .append(Component.literal("Injected 3 demo flips + 1 $20M Totem SCAM — press " + getOpenGuiKeyName() + " to view in ClickGUI!")
                                    .withStyle(ChatFormatting.GREEN)));
                    return 1;
                }));
    }

    private void sendDealsSummary(FabricClientCommandSource source) {
        List<FlipAnalyzer.FlipEvaluation> deals = flipAnalyzer.getSessionDeals();
        if (deals.isEmpty()) {
            source.sendFeedback(Component.literal("[DonutFlipper] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("No flips found yet. Open /ah on DonutSMP to scan!").withStyle(ChatFormatting.GRAY)));
            return;
        }
        source.sendFeedback(Component.literal("[DonutFlipper] Top Session Flips (" + deals.size() + " total):")
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        int limit = Math.min(5, deals.size());
        for (int i = 0; i < limit; i++) {
            FlipAnalyzer.FlipEvaluation eval = deals.get(i);
            AuctionParser.AuctionListing l = eval.listing();
            source.sendFeedback(Component.literal(" • [" + eval.tier().badge + "] ")
                    .withStyle(eval.tier() == FlipAnalyzer.DealTier.SNIPE ? ChatFormatting.GOLD : ChatFormatting.GREEN)
                    .append(Component.literal(l.displayName() + (l.count() > 1 ? " x" + l.count() : "")).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" @ " + PriceFormat.format(l.totalPrice())).withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(" → " + PriceFormat.formatSigned(eval.netProfit())
                            + String.format(Locale.US, " (+%.0f%%)", eval.roiPercent())).withStyle(ChatFormatting.GREEN)));
        }
    }

    private void sendScamsSummary(FabricClientCommandSource source) {
        List<FlipAnalyzer.FlipEvaluation> scams = flipAnalyzer.getSessionScams();
        if (scams.isEmpty()) {
            source.sendFeedback(Component.literal("[DonutFlipper] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("No scams flagged yet this session.").withStyle(ChatFormatting.GRAY)));
            return;
        }
        source.sendFeedback(Component.literal("[DonutFlipper] ⚠ Flagged Scams (" + scams.size() + " total):")
                .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
        int limit = Math.min(5, scams.size());
        for (int i = 0; i < limit; i++) {
            FlipAnalyzer.FlipEvaluation scam = scams.get(i);
            AuctionParser.AuctionListing l = scam.listing();
            source.sendFeedback(Component.literal(" • [SCAM] ")
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                    .append(Component.literal(l.displayName()).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" @ " + PriceFormat.format(l.totalPrice())).withStyle(ChatFormatting.RED))
                    .append(Component.literal(" — " + scam.scamReason()).withStyle(ChatFormatting.YELLOW)));
        }
    }

    private void onClientTick(Minecraft mc) {
        marketDatabase.tickSave();

        if (pendingOpenGui) {
            pendingOpenGui = false;
            mc.gui.setScreen(new ClickGuiScreen());
            return;
        }

        if (mc.player == null || mc.level == null) {
            flipAnalyzer.clearCurrentPage();
            wasGuiKeyDown = false;
            return;
        }

        // Toggle scanner hotkey
        while (toggleScannerKey.consumeClick()) {
            config.enabled = !config.enabled;
            config.save();
            mc.player.sendSystemMessage(Component.literal("[DonutFlipper] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("Scanner " + (config.enabled ? "ON" : "OFF"))
                            .withStyle(config.enabled ? ChatFormatting.GREEN : ChatFormatting.RED)));
        }

        // Open ClickGUI keybind + direct keyboard fallback (works even from inside /ah!)
        boolean openTriggered = false;
        while (openGuiKey.consumeClick()) {
            openTriggered = true;
        }

        InputConstants.Key boundKey = KeyMappingHelper.getBoundKeyOf(openGuiKey);
        boolean keyDownNow = false;
        if (boundKey != null && boundKey.getType() == InputConstants.Type.KEYBOARD && boundKey.getValue() > 0) {
            keyDownNow = InputConstants.isKeyDown(boundKey.getValue());
        }
        Screen currentScreen = mc.gui.screen();
        if (keyDownNow && !wasGuiKeyDown && (currentScreen == null || currentScreen instanceof AbstractContainerScreen<?>)) {
            openTriggered = true;
        }
        wasGuiKeyDown = keyDownNow;

        if (openTriggered) {
            if (currentScreen instanceof ClickGuiScreen) {
                mc.gui.setScreen(null);
            } else {
                mc.gui.setScreen(new ClickGuiScreen());
            }
            return;
        }

        // Scan open Auction House container screens every 4 ticks (5 times/sec)
        if (currentScreen instanceof AbstractContainerScreen<?> containerScreen) {
            scanTickCounter++;
            if (scanTickCounter >= 4) {
                scanTickCounter = 0;
                flipAnalyzer.scanContainerScreen(containerScreen);
            }
        } else {
            scanTickCounter = 4; // Scan immediately on first tick when AH opens
            if (flipAnalyzer.isCurrentlyInAuctionScreen()) {
                flipAnalyzer.clearCurrentPage();
            }
        }
    }

    public void markGuiClosedFromKey() {
        wasGuiKeyDown = true;
    }

    public boolean matchesOpenGuiKey(KeyEvent event) {
        return openGuiKey != null && openGuiKey.matches(event);
    }

    public String getOpenGuiKeyName() {
        if (openGuiKey == null) return "RShift";
        try {
            String raw = openGuiKey.getTranslatedKeyMessage().getString();
            if (raw.equalsIgnoreCase("Right Shift")) return "RShift";
            if (raw.equalsIgnoreCase("Left Shift")) return "LShift";
            return raw.length() > 10 ? raw.substring(0, 10) : raw;
        } catch (Exception e) {
            return "RShift";
        }
    }

    public FlipperConfig getConfig() {
        return config;
    }

    public MarketDatabase getMarketDatabase() {
        return marketDatabase;
    }

    public FlipAlertManager getAlertManager() {
        return alertManager;
    }

    public FlipAnalyzer getFlipAnalyzer() {
        return flipAnalyzer;
    }
}
