package dev.cubism.compat.create.mixin;

import com.simibubi.create.content.kinetics.base.BlockBreakingKineticBlockEntity;
import dev.cubism.space.SpaceResources;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BlockBreakingKineticBlockEntity.class, remap = false)
public abstract class BlockBreakingKineticBlockEntityMixin {
	@Inject(method = "isBreakable", at = @At("HEAD"), cancellable = true)
	private static void cubism$blockVanillaDrillsOnPlanetaryCrust(
		BlockState state,
		float hardness,
		CallbackInfoReturnable<Boolean> cir
	) {
		if (state.is(SpaceResources.PLANETARY_CRUST_TAG)) {
			cir.setReturnValue(false);
		}
	}
}
