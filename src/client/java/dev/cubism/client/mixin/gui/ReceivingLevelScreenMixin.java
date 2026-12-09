package dev.cubism.client.mixin.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces the default dimension-transition loading background with a starry sky image. */
@Mixin(ReceivingLevelScreen.class)
public abstract class ReceivingLevelScreenMixin {
	@Unique
	private static final ResourceLocation CUBISM$STARRY_SKY = ResourceLocation.fromNamespaceAndPath("cubism", "textures/gui/starry_sky.png");
	@Unique
	private static final int CUBISM$TEX_SIZE = 512;

	@Shadow
	@Final
	private ReceivingLevelScreen.Reason reason;

	@Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
	private void cubism$renderStarrySkyBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (this.reason == ReceivingLevelScreen.Reason.OTHER) {
			graphics.blit(CUBISM$STARRY_SKY, 0, 0, 0.0F, 0.0F, graphics.guiWidth(), graphics.guiHeight(), CUBISM$TEX_SIZE, CUBISM$TEX_SIZE);
			ci.cancel();
		}
	}
}
