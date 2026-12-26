package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.core.level.AbstractDhServerLevel;
import com.seibel.distanthorizons.core.level.DhClientLevel;
import com.seibel.distanthorizons.core.level.IDhLevel;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import dev.cubism.client.compat.distanthorizons.DhFaces;
import net.minecraft.world.level.Level;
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
		ILevelWrapper wrapper = ((IDhLevel) (Object) this).getLevelWrapper();
		Object mcLevel = wrapper != null ? wrapper.getWrappedMcObject() : null;
		if (!(mcLevel instanceof Level level)) {
			return;
		}
		DhBlockPos2D target = DhFaces.nextGenerationTarget(level);
		if (target != null) {
			cir.setReturnValue(target);
		}
	}
}
