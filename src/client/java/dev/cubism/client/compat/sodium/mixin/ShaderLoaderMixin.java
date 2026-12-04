package dev.cubism.client.compat.sodium.mixin;

import dev.cubism.client.compat.sodium.TerrainShaderPatch;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderLoader;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShaderLoader.class, remap = false)
public abstract class ShaderLoaderMixin {
	@Inject(method = "getShaderSource", at = @At("RETURN"), cancellable = true)
	private static void cubism$patchTerrain(ResourceLocation name, CallbackInfoReturnable<String> cir) {
		cir.setReturnValue(TerrainShaderPatch.patch(name, cir.getReturnValue()));
	}
}
