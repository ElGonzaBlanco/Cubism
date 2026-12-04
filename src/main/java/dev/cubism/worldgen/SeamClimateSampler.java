package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;

/** Added to {@link net.minecraft.world.level.biome.Climate.Sampler} to clamp spawn search onto the spawn face. */
public interface SeamClimateSampler {
	void cubism$setSpawnFace(SeamLayout layout, int spawnFaceIndex);
}
