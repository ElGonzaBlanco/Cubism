package dev.cubism.client.mixin.render;

import dev.cubism.client.render.FaceLightmaps;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Updates the 6 per-face lightmaps right after the camera lightmap uploads. */
@Mixin(LightTexture.class)
public abstract class LightTextureMixin {
	@Shadow private float blockLightRedFlicker;
	@Shadow @Final private GameRenderer renderer;
	@Shadow @Final private Minecraft minecraft;

	@Inject(
		method = "updateLightTexture",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/texture/DynamicTexture;upload()V", shift = At.Shift.AFTER)
	)
	private void cubism$updateFaceLightmaps(float partialTicks, CallbackInfo ci) {
		FaceLightmaps.update(this.minecraft, this.renderer, this.minecraft.level, partialTicks, this.blockLightRedFlicker);
	}
}
