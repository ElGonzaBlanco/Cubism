package dev.cubism.client.mixin.sky;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeSky;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Turns level diffuse lights with the camera up on the cube, matching {@link SeamClient#lightFrame}.
 */
@Mixin(Lighting.class)
public abstract class LightingMixin {
	@Shadow @Final private static Vector3f DIFFUSE_LIGHT_0;
	@Shadow @Final private static Vector3f DIFFUSE_LIGHT_1;

	@Inject(method = "setupLevel", at = @At("HEAD"), cancellable = true)
	private static void cubism$turnLevelLights(CallbackInfo ci) {
		if (SeamClient.layout != null) {
			RenderSystem.setupLevelDiffuseLighting(
				SeamClient.lightFrame.transform(DIFFUSE_LIGHT_0, new Vector3f()),
				SeamClient.lightFrame.transform(DIFFUSE_LIGHT_1, new Vector3f())
			);
			ci.cancel();
		} else if (CubeSky.interplanetary()) {
			Vector3f sun = new Vector3f(CubeSky.sun());
			if (sun.lengthSquared() > 1.0E-4F) {
				sun.normalize();
				Vector3f fill = new Vector3f(-sun.x, -sun.y * 0.45F - 0.35F, -sun.z).normalize();
				RenderSystem.setupLevelDiffuseLighting(sun, fill);
				ci.cancel();
			}
		}
	}
}
