package dev.cubism.client.compat.distanthorizons.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiTerrainRenderer;
import com.seibel.distanthorizons.core.render.RenderBufferHandler;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.render.renderer.LodRenderer;
import dev.cubism.client.compat.distanthorizons.DhFaces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Renders Distant Horizons LODs for all visible secondary cube faces right after the primary face in each pass.
 */
@Mixin(value = LodRenderer.class, remap = false)
public abstract class DhLodRendererMixin {
	@WrapOperation(
		method = "renderTerrain(Lcom/seibel/distanthorizons/core/render/RenderParam;Lcom/seibel/distanthorizons/core/wrapperInterfaces/minecraft/IProfilerWrapper;Z)V",
		at = @At(
			value = "INVOKE",
			target = "Lcom/seibel/distanthorizons/core/render/renderer/LodRenderer;renderTerrain(Lcom/seibel/distanthorizons/api/interfaces/render/renderDef/IDhApiTerrainRenderer;Lcom/seibel/distanthorizons/core/render/RenderBufferHandler;Lcom/seibel/distanthorizons/core/render/RenderParam;Lcom/seibel/distanthorizons/api/enums/rendering/EDhApiTerrainRenderPass;)V"
		)
	)
	private void cubism$renderAllFaces(
		LodRenderer instance, IDhApiTerrainRenderer terrainRenderer, RenderBufferHandler bufferHandler, RenderParam param,
		EDhApiTerrainRenderPass pass, Operation<Void> original
	) {
		original.call(instance, terrainRenderer, bufferHandler, param, pass);
		DhFaces.renderSecondary(instance, terrainRenderer, param, pass, original);
	}
}
