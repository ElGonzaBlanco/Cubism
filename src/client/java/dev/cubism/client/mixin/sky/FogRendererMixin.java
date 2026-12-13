package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.cubism.client.render.CubeSky;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Disables void darkness fade (the cube has no void below it) and clears fog in orbit/space.
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
	private static final float FAR_FOG = 1.0E6F;

	@WrapOperation(method = "setupColor", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getMinBuildHeight()I"))
	private static int cubism$noVoidDarkness(ClientLevel level, Operation<Integer> original) {
		return SeamLayout.of(level) == null ? original.call(level) : Integer.MIN_VALUE / 2;
	}

	@WrapOperation(method = "setupColor", at = @At(value = "INVOKE", target = "Lorg/joml/Vector3f;dot(Lorg/joml/Vector3fc;)F"))
	private static float cubism$noSunriseTint(Vector3f forward, Vector3fc sun, Operation<Float> original) {
		return CubeSky.active() ? 0.0F : original.call(forward, sun);
	}

	@Inject(method = "setupColor", at = @At("RETURN"))
	private static void cubism$fadeNonNormalFogColor(Camera activeRenderInfo, float partialTicks, ClientLevel level, int renderDistanceChunks, float bossColorModifier, CallbackInfo ci) {
		if (!CubeSky.active() || level.effects().skyType() == net.minecraft.client.renderer.DimensionSpecialEffects.SkyType.NORMAL) {
			return;
		}
		float clear = Math.max(Math.min(2.0F * CubeSky.orbit(), 1.0F), CubeSky.fogClear());
		if (clear > 0.0F) {
			float keep = 1.0F - clear;
			float[] fog = RenderSystem.getShaderFogColor();
			RenderSystem.setShaderFogColor(fog[0] * keep, fog[1] * keep, fog[2] * keep, fog[3]);
			RenderSystem.clearColor(fog[0] * keep, fog[1] * keep, fog[2] * keep, 0.0F);
		}
	}

	@Inject(method = "setupFog", at = @At("RETURN"))
	private static void cubism$noFogInOrbit(Camera camera, FogRenderer.FogMode fogMode, float farPlaneDistance, boolean shouldCreateFog, float partialTick, CallbackInfo ci) {
		float clear = Math.max(Math.min(2.0F * CubeSky.orbit(), 1.0F), CubeSky.fogClear());
		if (clear > 0.0F && CubeSky.active()) {
			if (clear >= 1.0F) {
				RenderSystem.setShaderFogStart(FAR_FOG);
				RenderSystem.setShaderFogEnd(FAR_FOG * 2.0F);
				return;
			}
			float reach = 1.0F / Math.max(1.0F - clear, 1.0E-5F);
			float start = RenderSystem.getShaderFogStart();
			float end = RenderSystem.getShaderFogEnd();
			if (start <= 0.0F) {
				start = start * (1.0F - clear) + Math.max(end * 0.05F, 1.0F) * clear;
			}
			RenderSystem.setShaderFogStart(Math.min(start * reach, FAR_FOG));
			RenderSystem.setShaderFogEnd(Math.min(end * reach, FAR_FOG * 2.0F));
		}
	}
}
