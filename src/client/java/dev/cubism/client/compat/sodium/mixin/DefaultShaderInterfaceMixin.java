package dev.cubism.client.compat.sodium.mixin;

import dev.cubism.client.compat.sodium.FaceLightBlend;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformFloat4v;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformInt;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderTextureSlot;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.DefaultShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ShaderBindingContext;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

@Mixin(value = DefaultShaderInterface.class, remap = false)
public abstract class DefaultShaderInterfaceMixin {
	@Shadow @Final private Map<ChunkShaderTextureSlot, GlUniformInt> uniformTextures;

	@Unique private @Nullable GlUniformInt[] cubism$neighborLights;
	@Unique private @Nullable GlUniformFloat4v cubism$blendFrame;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$bindBlendUniforms(ShaderBindingContext context, ChunkShaderOptions options, CallbackInfo ci) {
		this.cubism$neighborLights = new GlUniformInt[4];
		for (int i = 0; i < 4; i++) {
			this.cubism$neighborLights[i] = context.bindUniformOptional("u_LightTex" + (i + 1), GlUniformInt::new);
		}
		this.cubism$blendFrame = context.bindUniformOptional("u_CubismBlendFrame", GlUniformFloat4v::new);
	}

	@Inject(method = "setupState", at = @At("TAIL"))
	private void cubism$setupFaceLight(CallbackInfo ci) {
		FaceLightBlend.bind(this.cubism$neighborLights, this.cubism$blendFrame, this.uniformTextures.get(ChunkShaderTextureSlot.LIGHT));
	}
}
