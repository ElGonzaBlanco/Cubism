package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.cubism.client.render.CubeSky;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gas.GasFluids;
import dev.cubism.space.PlanetRegistry;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.neoforged.neoforge.fluids.FluidType;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Disables void darkness fade (the cube has no void below it), clears fog in orbit/space,
 * applies Nether-like brown/orange fog on Gas Giants, and applies cloudy brown fog inside {@code dense_gas}.
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
	private static final float FAR_FOG = 1.0E6F;

	@Shadow private static float fogRed;
	@Shadow private static float fogGreen;
	@Shadow private static float fogBlue;

	@Unique
	private static boolean cubism$inDenseGas(Camera camera) {
		if (camera.getEntity() == null) {
			return false;
		}
		FluidType type = camera.getEntity().level().getFluidState(camera.getBlockPosition()).getFluidType();
		return type == GasFluids.DENSE_GAS_TYPE.get() || type == GasFluids.CONDENSED_GAS_TYPE.get();
	}

	@Unique
	private static boolean cubism$isGasGiant(ClientLevel level) {
		PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), true);
		return planet != null && planet.gasGiant();
	}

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
		if (cubism$inDenseGas(activeRenderInfo)) {
			fogRed = 0.46F;
			fogGreen = 0.25F;
			fogBlue = 0.11F;
			RenderSystem.clearColor(fogRed, fogGreen, fogBlue, 0.0F);
			return;
		}
		boolean gasGiant = cubism$isGasGiant(level);
		if (!CubeSky.active() || (!gasGiant && level.effects().skyType() == net.minecraft.client.renderer.DimensionSpecialEffects.SkyType.NORMAL)) {
			return;
		}
		float clear = Math.max(Math.min(2.0F * CubeSky.orbit(), 1.0F), CubeSky.fogClear());
		if (clear > 0.0F) {
			float keep = 1.0F - clear;
			float[] fog = RenderSystem.getShaderFogColor();
			fogRed = fog[0] * keep;
			fogGreen = fog[1] * keep;
			fogBlue = fog[2] * keep;
			RenderSystem.setShaderFogColor(fogRed, fogGreen, fogBlue, fog[3]);
			RenderSystem.clearColor(fogRed, fogGreen, fogBlue, 0.0F);
		}
	}

	@Inject(method = "setupFog", at = @At("RETURN"))
	private static void cubism$noFogInOrbit(Camera camera, FogRenderer.FogMode fogMode, float farPlaneDistance, boolean shouldCreateFog, float partialTick, CallbackInfo ci) {
		if (cubism$inDenseGas(camera)) {
			RenderSystem.setShaderFogShape(FogShape.SPHERE);
			RenderSystem.setShaderFogStart(0.5F);
			RenderSystem.setShaderFogEnd(14.0F);
			return;
		}
		boolean gasGiant = camera.getEntity() != null && camera.getEntity().level() instanceof ClientLevel cl && cubism$isGasGiant(cl);
		float clear = Math.max(Math.min(2.0F * CubeSky.orbit(), 1.0F), CubeSky.fogClear());
		if (gasGiant && clear < 1.0F) {
			float start = Math.min(farPlaneDistance * 0.05F, 8.0F);
			float end = Math.min(farPlaneDistance * 0.55F, 96.0F);
			if (clear > 0.0F) {
				float reach = 1.0F / Math.max(1.0F - clear, 1.0E-5F);
				start = Math.min(Math.max(start, 1.0F) * reach, FAR_FOG);
				end = Math.min(end * reach, FAR_FOG * 2.0F);
			}
			RenderSystem.setShaderFogShape(FogShape.SPHERE);
			RenderSystem.setShaderFogStart(start);
			RenderSystem.setShaderFogEnd(end);
			return;
		}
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
