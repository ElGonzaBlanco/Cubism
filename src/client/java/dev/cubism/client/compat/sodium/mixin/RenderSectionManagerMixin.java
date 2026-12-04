package dev.cubism.client.compat.sodium.mixin;

import dev.cubism.client.compat.sodium.SeamFaces;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Non-primary faces are viewed from a folded camera position that can lie underground or behind the face's bevel,
 * where BFS occlusion culling cannot reach the surface through in-frustum sections. Traverse the section tree instead.
 */
@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class RenderSectionManagerMixin {
	@Inject(method = "isOutOfGraph", at = @At("HEAD"), cancellable = true)
	private void cubism$traverseTreeForSecondaryFaces(SectionPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (SeamFaces.isSecondary()) {
			cir.setReturnValue(true);
		}
	}
}
