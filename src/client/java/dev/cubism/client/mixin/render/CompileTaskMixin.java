package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.render.SeamRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Records the section origin that a mesh was compiled for. See {@link SeamRenderer#COMPILED_FOR}. */
@Mixin(targets = "net.minecraft.client.renderer.chunk.SectionRenderDispatcher$RenderSection$RebuildTask")
public abstract class CompileTaskMixin {
	@Shadow
	private SectionRenderDispatcher.RenderSection field_20839;

	@ModifyExpressionValue(method = "doTask", at = @At(value = "NEW", target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$CompiledSection;"))
	private SectionRenderDispatcher.CompiledSection cubism$recordNode(SectionRenderDispatcher.CompiledSection mesh) {
		SeamRenderer.COMPILED_FOR.put(mesh, net.minecraft.core.SectionPos.asLong(this.field_20839.getOrigin()));
		LoadTraceClient.COMPILED.incrementAndGet();
		return mesh;
	}
}
