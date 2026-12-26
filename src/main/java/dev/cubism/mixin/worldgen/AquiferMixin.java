package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.SeamFluidPicker;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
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
@Mixin(value = Aquifer.NoiseBasedAquifer.class, priority = 1200)
public abstract class AquiferMixin {
	@Shadow @Final private Aquifer.FluidPicker globalFluidPicker;
	@Shadow @Final private NoiseChunk noiseChunk;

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
		if (!layout.nearEdge(x, z, layout.edgeRounding() + AQUIFER_CELL_WIDTH)) {
			return;
		}
		Aquifer.FluidStatus sea = this.globalFluidPicker.computeFluid(x, y, z);
		if (state == null) {
			if (Math.abs(y - sea.fluidLevel) <= SEA_BARRIER_RANGE) {
				cir.setReturnValue(sea.at(y));
			}
			return;
		}
		if (y >= seam.seaLevel()) {
			return;
		}
		boolean inBand = layout.inRoundedEdgeBand(x, z);
		int surface = this.noiseChunk.preliminarySurfaceLevel(x, z);
		boolean openSea = surface == Integer.MAX_VALUE || y >= surface - SEA_SURFACE_DEPTH;
		if ((inBand && y >= sea.fluidLevel - SEA_SURFACE_DEPTH)
			|| (state.isAir() && y < sea.fluidLevel && openSea)) {
			cir.setReturnValue(sea.at(y));
		}
	}
}
