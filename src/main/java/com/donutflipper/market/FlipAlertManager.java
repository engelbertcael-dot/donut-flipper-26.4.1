package com.donutflipper.market;

import com.donutflipper.config.FlipperConfig;
import com.donutflipper.util.PriceFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Fires deduplicated sound alerts, chat messages, and temporary HUD toasts when profitable flips appear.
 */
public class FlipAlertManager {
    public record ToastAlert(FlipAnalyzer.FlipEvaluation evaluation, long createdAtMs, long expiresAtMs) {
    }

    private static final long TOAST_DURATION_MS = 6_500L;
    private static final int MAX_VISIBLE_TOASTS = 3;

    private final FlipperConfig config;
    private final List<ToastAlert> activeToasts = new ArrayList<>();
    private long lastSoundMs = 0L;

    public FlipAlertManager(FlipperConfig config) {
        this.config = config;
    }

    public void notifyDeal(FlipAnalyzer.FlipEvaluation eval) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();

        // 1. HUD Toast
        if (config.hudToasts) {
            activeToasts.addFirst(new ToastAlert(eval, now, now + TOAST_DURATION_MS));
            while (activeToasts.size() > MAX_VISIBLE_TOASTS) {
                activeToasts.removeLast();
            }
        }

        // 2. Sound Chime (rate-limited slightly so scanning a whole page doesn't stack 5 chimes at once)
        if (config.soundAlerts && now - lastSoundMs > 450L) {
            lastSoundMs = now;
            float pitch = eval.isSlashSellProfit() ? 1.65f
                    : (eval.tier() == FlipAnalyzer.DealTier.SNIPE ? 1.45f : 1.15f);
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BELL, pitch, 0.85f));
        }

        // 3. Chat Alert
        if (config.chatAlerts && mc.player != null) {
            AuctionParser.AuctionListing l = eval.listing();
            String qty = l.count() > 1 ? " x" + l.count() : "";
            String roiStr = String.format(Locale.US, "+%.0f%%", eval.roiPercent());
            String slotNote = l.slotIndex() >= 0 ? " [Slot #" + (l.slotIndex() + 1) + "]" : "";

            Component msg;
            if (eval.isSlashSellProfit()) {
                msg = Component.literal("[DonutFlipper] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("⚡ /SELL PROFIT! ").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                        .append(Component.literal(l.displayName() + qty).withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(" for ").withStyle(ChatFormatting.GRAY))
                        .append(Component.literal(PriceFormat.format(l.totalPrice())).withStyle(ChatFormatting.YELLOW))
                        .append(Component.literal(" → /sell pays ").withStyle(ChatFormatting.GRAY))
                        .append(Component.literal(PriceFormat.format(eval.slashSellTotal())).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD))
                        .append(Component.literal(" (" + PriceFormat.formatSigned(eval.slashSellProfit()) + " INSTANT / " + roiStr + ")").withStyle(ChatFormatting.GREEN))
                        .append(Component.literal(slotNote).withStyle(ChatFormatting.DARK_GRAY));
            } else {
                ChatFormatting tierColor = eval.tier() == FlipAnalyzer.DealTier.SNIPE
                        ? ChatFormatting.GOLD
                        : ChatFormatting.GREEN;
                msg = Component.literal("[DonutFlipper] ")
                        .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                        .append(Component.literal("★ " + eval.tier().badge + " ").withStyle(tierColor, ChatFormatting.BOLD))
                        .append(Component.literal(l.displayName() + qty).withStyle(ChatFormatting.WHITE))
                        .append(Component.literal(" for ").withStyle(ChatFormatting.GRAY))
                        .append(Component.literal(PriceFormat.format(l.totalPrice())).withStyle(ChatFormatting.YELLOW))
                        .append(Component.literal(" → Est. ").withStyle(ChatFormatting.GRAY))
                        .append(Component.literal(PriceFormat.format(eval.estimatedTotalResale())).withStyle(ChatFormatting.AQUA))
                        .append(Component.literal(" (" + PriceFormat.formatSigned(eval.netProfit()) + " / " + roiStr + ")").withStyle(ChatFormatting.GREEN))
                        .append(Component.literal(slotNote).withStyle(ChatFormatting.DARK_GRAY));
            }

            mc.player.sendSystemMessage(msg);
        }
    }

    public void notifyScam(FlipAnalyzer.FlipEvaluation eval) {
        if (!config.scamAlerts) return;
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();

        // 1. Red Scam HUD Toast
        if (config.hudToasts) {
            activeToasts.addFirst(new ToastAlert(eval, now, now + TOAST_DURATION_MS));
            while (activeToasts.size() > MAX_VISIBLE_TOASTS) {
                activeToasts.removeLast();
            }
        }

        // 2. Distinct low warning bass sound
        if (config.soundAlerts && now - lastSoundMs > 450L) {
            lastSoundMs = now;
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS, 0.65f, 0.9f));
        }

        // 3. Bold Red Chat Warning
        if (config.chatAlerts && mc.player != null) {
            AuctionParser.AuctionListing l = eval.listing();
            String qty = l.count() > 1 ? " x" + l.count() : "";
            String slotNote = l.slotIndex() >= 0 ? " [Slot #" + (l.slotIndex() + 1) + "]" : "";

            Component msg = Component.literal("[DonutFlipper] ")
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                    .append(Component.literal("⚠ SCAM DETECTED! ").withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .append(Component.literal(l.displayName() + qty).withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" listed for ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(PriceFormat.format(l.totalPrice())).withStyle(ChatFormatting.RED, ChatFormatting.BOLD))
                    .append(Component.literal(" — " + eval.scamReason()).withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(slotNote).withStyle(ChatFormatting.DARK_GRAY));

            mc.player.sendSystemMessage(msg);
        }
    }

    public List<ToastAlert> getActiveToasts() {
        long now = System.currentTimeMillis();
        Iterator<ToastAlert> it = activeToasts.iterator();
        while (it.hasNext()) {
            if (now >= it.next().expiresAtMs()) {
                it.remove();
            }
        }
        return activeToasts;
    }

    public void clearToasts() {
        activeToasts.clear();
    }
}
