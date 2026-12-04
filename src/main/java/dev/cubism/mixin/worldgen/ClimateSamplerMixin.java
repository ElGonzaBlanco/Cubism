package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.SeamClimateSampler;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Climate;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Clamps spawn search to the center of the configured spawn face so players don't spawn off-face or on edge cliffs.
 */
@Mixin(Climate.Sampler.class)
public abstract class ClimateSamplerMixin implements SeamClimateSampler {
	@Unique private @Nullable SeamLayout cubism$layout;
	@Unique private int cubism$spawnFaceIndex;

	@Override
	public void cubism$setSpawnFace(SeamLayout layout, int spawnFaceIndex) {
		this.cubism$layout = layout;
		this.cubism$spawnFaceIndex = spawnFaceIndex;
	}

	@Inject(method = "findSpawnPosition", at = @At("RETURN"), cancellable = true)
	private void cubism$clampToSpawnFace(CallbackInfoReturnable<BlockPos> cir) {
		if (this.cubism$layout == null) {
			return;
		}
		int limit = Math.min(this.cubism$layout.radius / 2, 1024);
		int offset = this.cubism$layout.offsetX(this.cubism$spawnFaceIndex);
		BlockPos pos = cir.getReturnValue();
		int x = Mth.clamp(pos.getX() - offset, -limit, limit) + offset;
		int z = Mth.clamp(pos.getZ(), -limit, limit);
		if (x != pos.getX() || z != pos.getZ()) {
			cir.setReturnValue(new BlockPos(x, pos.getY(), z));
		}
	}
}
