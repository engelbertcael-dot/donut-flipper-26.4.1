package com.donutflipper.mixin;

import com.donutflipper.render.AuctionOverlayRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin {
    @Shadow
    protected int leftPos;

    @Shadow
    protected int topPos;

    @Shadow
    @Final
    protected int imageWidth;

    @Shadow
    @Final
    protected int imageHeight;

    @Inject(method = "extractSlots", at = @At("TAIL"))
    private void donutflipper$highlightProfitableSlots(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        AuctionOverlayRenderer.renderSlotHighlights((AbstractContainerScreen<?>) (Object) this, graphics, leftPos, topPos);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void donutflipper$renderSidePanel(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        AuctionOverlayRenderer.renderSidePanel((AbstractContainerScreen<?>) (Object) this, graphics, leftPos, topPos, imageWidth, imageHeight);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void donutflipper$handleSidePanelClick(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (event.isLeftMouse() && AuctionOverlayRenderer.handleSidePanelClick(event.x(), event.y())) {
            cir.setReturnValue(true);
        }
    }
}
