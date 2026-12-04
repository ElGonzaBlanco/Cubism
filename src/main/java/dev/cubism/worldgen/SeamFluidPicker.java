package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;
import net.minecraft.world.level.levelgen.Aquifer;

/**
 * Marker interface for the cube-aware {@link Aquifer.FluidPicker} so {@code AquiferMixin} can access layout and sea level.
 */
public interface SeamFluidPicker extends Aquifer.FluidPicker {
	SeamLayout layout();

	int seaLevel();

	boolean inIterateColumn();
}
