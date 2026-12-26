package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.render.PlanetView;
import dev.cubism.client.render.SkyReflectionAtlas;
import java.nio.file.Path;
import net.irisshaders.iris.shaderpack.ShaderPack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Binds the columns of the planet ({@code cubism_planetTex}) and the offscreen 6-face sky reflection atlas
 * ({@code cubism_skyReflTex}) in every program of a pack.
 */
@Mixin(value = ShaderPack.class, remap = false)
public abstract class IrisShaderPackMixin {
	@Inject(method = "readProperties", at = @At("RETURN"), cancellable = true)
	private static void cubism$planetTexture(Path root, String name, CallbackInfoReturnable<String> cir) {
		String properties = cir.getReturnValue();
		if (properties != null && name.equals("shaders.properties")) {
			cir.setReturnValue(properties
				+ "\ncustomTexture.cubism_planetTex=" + PlanetView.TEXTURE
				+ "\ncustomTexture.cubism_skyReflTex=" + SkyReflectionAtlas.TEXTURE + "\n");
		}
	}
}
