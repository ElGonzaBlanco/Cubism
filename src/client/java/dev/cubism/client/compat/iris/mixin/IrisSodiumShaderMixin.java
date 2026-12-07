package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import net.caffeinemc.mods.sodium.client.gl.shader.GlProgram;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gives a folded face the frame of its own face in Iris's Sodium terrain shader program, see {@link IrisFaceUniforms}. */
@Mixin(value = ShaderChunkRenderer.class, remap = false)
public abstract class IrisSodiumShaderMixin {
	@Shadow protected GlProgram<ChunkShaderInterface> activeProgram;

	@Inject(method = "begin", at = @At("RETURN"))
	private void cubism$faceFrame(TerrainRenderPass pass, CallbackInfo ci) {
		if (SeamClient.IRIS && dev.cubism.client.compat.iris.CubeShaderPatch.packInUse() && this.activeProgram != null) {
			IrisFaceUniforms.onSetup(this.activeProgram.handle());
		}
	}
}
