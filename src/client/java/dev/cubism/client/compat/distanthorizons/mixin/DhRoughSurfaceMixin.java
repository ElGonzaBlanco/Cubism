package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.api.enums.worldGeneration.EDhApiDistantGeneratorMode;
import com.seibel.distanthorizons.api.objects.data.DhApiTerrainDataPoint;
import com.seibel.distanthorizons.api.objects.data.IDhApiFullDataSource;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.DhRoughSurfaceGenerator_neoforge;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IBiomeWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IServerLevelWrapper;
import dev.cubism.cube.SeamLayout;
import dev.cubism.space.PlanetRegistry;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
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
	@Shadow @Final private IServerLevelWrapper serverLevelWrapper;
	@Unique private static final ThreadLocal<SeamLayout> CUBISM$GEN_LAYOUT = new ThreadLocal<>();
	@Unique private static final ThreadLocal<Integer> CUBISM$GEN_MIN_Y = new ThreadLocal<>();

	@Inject(method = "generateSurface", at = @At("HEAD"), cancellable = true)
	private void cubism$beginGenerateSurface(
		int chunkX, int chunkZ, int minY, int maxY, byte detailLevel,
		IDhApiFullDataSource dataSource, EDhApiDistantGeneratorMode generatorMode,
		Consumer<IDhApiFullDataSource> dataSourceConsumer, CallbackInfo ci
	) {
		if (dev.cubism.worldgen.CubePregen.unsyncedWrites) {
			dataSourceConsumer.accept(dataSource);
			ci.cancel();
			return;
		}
		Object mcLevel = this.serverLevelWrapper != null ? this.serverLevelWrapper.getWrappedMcObject() : null;
		if (mcLevel instanceof Level level && (PlanetRegistry.isSpace(level) || cubism$isGasGiant(level))) {
			dataSourceConsumer.accept(dataSource);
			ci.cancel();
			return;
		}
		SeamLayout layout = cubism$layoutOf(this.serverLevelWrapper);
		if (layout != null && dataSource instanceof FullDataSourceV2 full && cubism$sectionOutsideBounds(layout, full.getPos())) {
			dataSourceConsumer.accept(dataSource);
			ci.cancel();
			return;
		}
		CUBISM$GEN_LAYOUT.set(layout);
		CUBISM$GEN_MIN_Y.set(this.serverLevelWrapper != null ? this.serverLevelWrapper.getMinHeight() : minY);
	}

	@Inject(method = "generateSurface", at = @At("RETURN"))
	private void cubism$endGenerateSurface(CallbackInfo ci) {
		CUBISM$GEN_LAYOUT.remove();
		CUBISM$GEN_MIN_Y.remove();
	}

	@Inject(method = "findYAboveSurface", at = @At("HEAD"), cancellable = true)
	private static void cubism$skipSurfaceHeightOutsideBounds(
		@Coerce Object genParams, int x, int z, CallbackInfoReturnable<Integer> cir
	) {
		SeamLayout layout = CUBISM$GEN_LAYOUT.get();
		if (layout != null && cubism$outsideBounds(layout, x, z)) {
			Integer minY = CUBISM$GEN_MIN_Y.get();
			cir.setReturnValue(minY != null ? minY : -2048);
		}
	}

	@Inject(method = "populateSurfaceWaterAir", at = @At("HEAD"), cancellable = true)
	private void cubism$skipOutsideFaceBounds(
		ArrayList<DhApiTerrainDataPoint> dataPoints, int waterHeight, int solidHeight,
		boolean snow, IBlockStateWrapper surfaceBlock, IBiomeWrapper biome, int relativeMaxHeight,
		CallbackInfo ci
	) {
		Object mcLevel = this.serverLevelWrapper != null ? this.serverLevelWrapper.getWrappedMcObject() : null;
		if ((mcLevel instanceof Level level && (PlanetRegistry.isSpace(level) || cubism$isGasGiant(level)))
			|| solidHeight <= 0) {
			dataPoints.clear();
			ci.cancel();
		}
	}

	@Unique
	private static boolean cubism$isGasGiant(Level level) {
		var planet = PlanetRegistry.byDimension(level.dimension(), level.isClientSide());
		return planet != null && (planet.gasGiant() || planet.sun());
	}

	@Unique
	private static SeamLayout cubism$layoutOf(ILevelWrapper levelWrapper) {
		Object mcLevel = levelWrapper != null ? levelWrapper.getWrappedMcObject() : null;
		return mcLevel instanceof Level level ? SeamLayout.of(level) : null;
	}

	@Unique
	private static boolean cubism$outsideBounds(SeamLayout layout, int x, int z) {
		int face = layout.regionAt(x, z);
		int limit = layout.radius + 32;
		return face < 0 || face >= SeamLayout.FACES.length
			|| Math.abs(x - layout.offsetX(face)) > limit
			|| Math.abs(z) > limit;
	}

	@Unique
	private static boolean cubism$sectionOutsideBounds(SeamLayout layout, long pos) {
		int sx = DhSectionPos.getMinCornerBlockX(pos);
		int sz = DhSectionPos.getMinCornerBlockZ(pos);
		int w = DhSectionPos.getBlockWidth(pos);
		int limit = layout.radius + 32;
		if (sz + w <= -limit || sz >= limit) {
			return true;
		}
		for (int f = 0; f < SeamLayout.FACES.length; f++) {
			int ox = layout.offsetX(f);
			if (sx + w > ox - limit && sx < ox + limit) {
				return false;
			}
		}
		return true;
	}
}
