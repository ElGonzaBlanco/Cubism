package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.SeamFluidPicker;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces aquifer barriers and dry pockets along rounded sea edges with water/fluid of the column's sea level.
 */
@Mixin(Aquifer.NoiseBasedAquifer.class)
public abstract class AquiferMixin {
	@Shadow @Final private Aquifer.FluidPicker globalFluidPicker;

	@Unique private static final int SEA_BARRIER_RANGE = 24;
	@Unique private static final int SEA_SURFACE_DEPTH = 8;
	@Unique private static final int AQUIFER_CELL_WIDTH = 16;

	@Inject(method = "computeSubstance", at = @At("RETURN"), cancellable = true)
	private void cubism$seaInsteadOfBarrier(DensityFunction.FunctionContext context, double substance, CallbackInfoReturnable<@Nullable BlockState> cir) {
		if (!(this.globalFluidPicker instanceof SeamFluidPicker seam)) {
			return;
		}
		SeamLayout layout = seam.layout();
		int x = context.blockX();
		int y = context.blockY();
		int z = context.blockZ();
		if (seam.inIterateColumn() && !layout.insideWedge(x, y, z)) {
			cir.setReturnValue(Blocks.AIR.defaultBlockState());
			return;
		}
		BlockState state = cir.getReturnValue();
		if (substance > 0.0 || (state != null && state.is(Blocks.LAVA))) {
			return;
		}
		if (state == null) {
			if (!layout.nearEdge(x, z, layout.edgeRounding() + AQUIFER_CELL_WIDTH)) {
				return;
			}
			Aquifer.FluidStatus sea = this.globalFluidPicker.computeFluid(x, y, z);
			if (Math.abs(y - sea.fluidLevel) <= SEA_BARRIER_RANGE) {
				cir.setReturnValue(sea.at(y));
			}
			return;
		}
		if (!layout.inRoundedEdgeBand(x, z)) {
			return;
		}
		Aquifer.FluidStatus sea = this.globalFluidPicker.computeFluid(x, y, z);
		if (y >= sea.fluidLevel - SEA_SURFACE_DEPTH && y < seam.seaLevel()) {
			cir.setReturnValue(sea.at(y));
		}
	}
}
