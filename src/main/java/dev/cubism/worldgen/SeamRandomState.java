package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;

/** Added to {@link net.minecraft.world.level.levelgen.RandomState} so that its samplers work in seam storage. */
public interface SeamRandomState {
	default void cubism$enableSeams(SeamLayout layout) {
		this.cubism$enableSeams(layout, 0, 0, 0);
	}

	default void cubism$enableSeams(SeamLayout layout, int spawnFaceIndex) {
		this.cubism$enableSeams(layout, spawnFaceIndex, 0, 0);
	}

	void cubism$enableSeams(SeamLayout layout, int spawnFaceIndex, int temperature, int humidity);
}
