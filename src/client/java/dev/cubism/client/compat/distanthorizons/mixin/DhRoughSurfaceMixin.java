package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.DhRoughSurfaceGenerator_neoforge;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IBiomeWrapper;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import java.util.ArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevents Distant Horizons' rough surface generator from generating terrain or ocean water outside a face's cube bounds.
 */
@Mixin(value = DhRoughSurfaceGenerator_neoforge.class, remap = false)
public abstract class DhRoughSurfaceMixin {
	@Inject(method = "isNoiseSolidAtBlockPos", at = @At("HEAD"), cancellable = true)
	private static void cubism$skipOutsideWedge(
		@Coerce Object genParams, int x, int y, int z, CallbackInfoReturnable<Boolean> cir
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout != null && !layout.insideWedge(x, y, z)) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "populateApiDataPoints", at = @At("HEAD"), cancellable = true)
	private void cubism$skipOutsideFaceBounds(
		IDhApiFullDataSource dataSource, ArrayList<DhApiTerrainDataPoint> dataPoints, int waterHeight, int solidHeight,
		boolean snow, IBlockStateWrapper surfaceBlock, IBiomeWrapper biome, int relativeMaxHeight, int relX, int relZ,
		CallbackInfo ci
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || !(dataSource instanceof FullDataSourceV2 full)) {
			return;
		}
		long pos = full.getPos();
		int step = 1 << full.getDataDetailLevel();
		int blockX = DhSectionPos.getMinCornerBlockX(pos) + relX * step;
		int blockZ = DhSectionPos.getMinCornerBlockZ(pos) + relZ * step;
		int face = layout.regionAt(blockX, blockZ);
		int limit = layout.radius + 32;
		if (face < 0 || face >= SeamLayout.FACES.length
			|| Math.abs(blockX - layout.offsetX(face)) > limit
			|| Math.abs(blockZ) > limit) {
			dataPoints.clear();
			ci.cancel();
		}
	}
}
