package dev.cubism.client.mixin.render;

import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.render.SeamRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A section of the vanilla view area that moves to another position gives its mesh to the seam renderer, and back. */
@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class RenderSectionMixin {
	@Inject(method = "setOrigin", at = @At("HEAD"))
	private void cubism$handMeshToSeam(int x, int y, int z, CallbackInfo ci) {
		LoadTraceClient.count("vanilla.sectionMoved");
		SeamRenderer.onVanillaSectionMoving((SectionRenderDispatcher.RenderSection) (Object) this, SectionPos.asLong(x >> 4, y >> 4, z >> 4));
	}

	@Inject(method = "setOrigin", at = @At("TAIL"))
	private void cubism$takeMeshFromSeam(int x, int y, int z, CallbackInfo ci) {
		SeamRenderer.onVanillaSectionMoved((SectionRenderDispatcher.RenderSection) (Object) this);
	}
}
