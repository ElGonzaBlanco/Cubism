package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.core.level.AbstractDhServerLevel;
import com.seibel.distanthorizons.core.level.DhClientLevel;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import dev.cubism.client.compat.distanthorizons.DhFaces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Cycles DH's distant generation target across all 6 cube faces so unvisited sides load LODs too.
 */
@Mixin(value = {DhClientLevel.class, AbstractDhServerLevel.class}, remap = false)
public abstract class DhClientLevelMixin {
	@Inject(method = "getTargetPosForGeneration", at = @At("RETURN"), cancellable = true)
	private void cubism$cycleFaceGenerationTarget(CallbackInfoReturnable<DhBlockPos2D> cir) {
		DhBlockPos2D target = DhFaces.nextGenerationTarget();
		if (target != null) {
			cir.setReturnValue(target);
		}
	}
}
