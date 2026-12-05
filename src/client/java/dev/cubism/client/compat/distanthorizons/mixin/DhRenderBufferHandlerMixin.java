package dev.cubism.client.compat.distanthorizons.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.core.render.QuadTree.LodQuadTree;
import com.seibel.distanthorizons.core.render.QuadTree.LodRenderSection;
import com.seibel.distanthorizons.core.render.RenderBufferHandler;
import dev.cubism.client.compat.distanthorizons.DhFaces;
import java.util.ArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Restricts each face's {@link RenderBufferHandler} to LOD sections inside its own cube face region.
 */
@Mixin(value = RenderBufferHandler.class, remap = false)
public abstract class DhRenderBufferHandlerMixin {
	@WrapOperation(
		method = "buildRenderList",
		at = @At(
			value = "INVOKE",
			target = "Lcom/seibel/distanthorizons/core/render/QuadTree/LodQuadTree;populateListWithEnabledRenderSections(Ljava/util/ArrayList;)V"
		)
	)
	private void cubism$filterSectionsToFace(
		LodQuadTree quadTree, ArrayList<LodRenderSection> sections, Operation<Void> original
	) {
		original.call(quadTree, sections);
		DhFaces.filterSections((RenderBufferHandler) (Object) this, sections);
	}
}
