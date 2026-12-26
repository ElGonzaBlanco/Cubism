package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.common.wrappers.world.DimensionTypeWrapper_neoforge;
import dev.cubism.CubismMod;
import net.minecraft.world.level.dimension.DimensionType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Treats {@code cubism:space} as an End-like void dimension in Distant Horizons so DH's cave culler
 * does not extrude floating asteroids into vertical pillars below {@code caveCullingHeight}.
 */
@Mixin(value = DimensionTypeWrapper_neoforge.class, remap = false)
public abstract class DhDimensionTypeMixin {
	@Shadow @Final private DimensionType dimensionType;

	@Inject(method = "isTheEnd", at = @At("RETURN"), cancellable = true)
	private void cubism$disableCaveCullingInSpace(CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ()
			&& this.dimensionType != null
			&& CubismMod.SPACE_EFFECTS.equals(this.dimensionType.effectsLocation())) {
			cir.setReturnValue(true);
		}
	}
}
