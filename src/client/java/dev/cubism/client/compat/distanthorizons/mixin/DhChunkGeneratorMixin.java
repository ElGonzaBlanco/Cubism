package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiWorldGenerationStep;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.DhChunkGenerator_neoforge;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.params.GlobalWorldGenParams_neoforge;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import dev.cubism.cube.SeamLayout;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Skips Distant Horizons' chunk-level world generation for regions outside every cube face's bounds.
 */
@Mixin(value = DhChunkGenerator_neoforge.class, remap = false)
public abstract class DhChunkGeneratorMixin {
	@Shadow @Final public GlobalWorldGenParams_neoforge globalParams;

	@Inject(method = "queueGenEvent", at = @At("HEAD"), cancellable = true)
	private void cubism$skipOutsideFaceBounds(
		int minX, int minZ, int chunkDataSize, EDhApiDistantGeneratorMode generatorMode,
		EDhApiWorldGenerationStep targetStep, ExecutorService worldGeneratorThreadPool,
		Consumer<IChunkWrapper> resultConsumer, CallbackInfoReturnable<CompletableFuture<Void>> cir
	) {
		SeamLayout layout = this.globalParams != null && this.globalParams.mcServerLevel != null
			? SeamLayout.of(this.globalParams.mcServerLevel) : null;
		if (layout == null) {
			return;
		}
		int limit = layout.radius + layout.openHeight;
		int bMinZ = minZ << 4;
		int bMaxZ = ((minZ + chunkDataSize) << 4) - 1;
		if (bMaxZ < -limit || bMinZ > limit) {
			cir.setReturnValue(CompletableFuture.completedFuture(null));
			return;
		}
		int bMinX = minX << 4;
		int bMaxX = ((minX + chunkDataSize) << 4) - 1;
		for (int f = 0; f < SeamLayout.FACES.length; f++) {
			int ox = layout.offsetX(f);
			if (bMaxX >= ox - limit && bMinX <= ox + limit) {
				return;
			}
		}
		cir.setReturnValue(CompletableFuture.completedFuture(null));
	}
}
