package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.CubeDensityFunctions;
import dev.cubism.worldgen.SeamClimateSampler;
import dev.cubism.worldgen.SeamDensity;
import dev.cubism.worldgen.SeamRandomState;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Rewrites {@link RandomState#router} and {@link RandomState#sampler} with {@link SeamDensity} when seams are enabled.
 */
@Mixin(RandomState.class)
public abstract class RandomStateMixin implements SeamRandomState {
	@Mutable @Shadow @Final private NoiseRouter router;
	@Mutable @Shadow @Final private Climate.Sampler sampler;

	@Override
	public void cubism$enableSeams(SeamLayout layout, int spawnFaceIndex, int temperature, int humidity) {
		SeamDensity seams = new SeamDensity(layout);
		NoiseRouter rewritten = seams.rewriteRouter(this.router);
		if (temperature != 0 || humidity != 0) {
			rewritten = CubeDensityFunctions.withClimateShift(rewritten, temperature, humidity);
		}
		this.router = rewritten;
		Climate.Sampler oldSampler = this.sampler;
		this.sampler = new Climate.Sampler(
			this.router.temperature(),
			this.router.vegetation(),
			this.router.continents(),
			this.router.erosion(),
			this.router.depth(),
			this.router.ridges(),
			oldSampler.spawnTarget()
		);
		((SeamClimateSampler) (Object) this.sampler).cubism$setSpawnFace(layout, spawnFaceIndex);
		try {
			Long seed = (Long) Climate.Sampler.class.getMethod("fabric_getSeed").invoke(oldSampler);
			if (seed != null) {
				Climate.Sampler.class.getMethod("fabric_setSeed", long.class).invoke(this.sampler, seed);
			}
		} catch (ReflectiveOperationException ignored) {
		}
	}
}
