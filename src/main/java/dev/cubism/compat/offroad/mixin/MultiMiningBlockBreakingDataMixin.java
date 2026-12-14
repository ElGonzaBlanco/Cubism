package dev.cubism.compat.offroad.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.compat.offroad.PlanetaryBoreheadAccess;
import dev.cubism.space.SpaceResources;
import dev.ryanhcode.offroad.content.blocks.borehead_bearing.BoreheadBearingBlockEntity;
import dev.ryanhcode.offroad.content.entities.BoreheadContraptionEntity;
import dev.ryanhcode.offroad.handlers.server.MultiMiningServerManager;
import dev.ryanhcode.offroad.handlers.server.MultiMiningSupplier;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(value = MultiMiningServerManager.BlockBreakingData.class, remap = false)
public abstract class MultiMiningBlockBreakingDataMixin {
	@Shadow
	@Final
	private List<MultiMiningSupplier> suppliers;

	@WrapOperation(
		method = "tick",
		at = @At(
			value = "INVOKE",
			target = "Lcom/simibubi/create/content/kinetics/base/BlockBreakingKineticBlockEntity;isBreakable(Lnet/minecraft/world/level/block/state/BlockState;F)Z"
		)
	)
	private boolean cubism$allowPlanetaryCrustWithPlanetaryWheel(
		BlockState state,
		float hardness,
		Operation<Boolean> original
	) {
		if (state.is(SpaceResources.PLANETARY_CRUST_TAG)) {
			for (MultiMiningSupplier supplier : this.suppliers) {
				if (supplier instanceof BoreheadBearingBlockEntity bearing) {
					BoreheadContraptionEntity moved = bearing.getMovedContraption();
					if (moved != null
						&& moved.getContraption() instanceof PlanetaryBoreheadAccess access
						&& access.cubism$getPlanetaryWheelAmount() > 0) {
						return true;
					}
				}
			}
			return false;
		}
		return original.call(state, hardness);
	}
}
