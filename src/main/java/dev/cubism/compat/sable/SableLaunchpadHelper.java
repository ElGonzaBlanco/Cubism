package dev.cubism.compat.sable;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.List;

/**
 * Sable-isolated helper for {@link dev.cubism.worldgen.StarterLaunchpadPlacer} so standalone runs without Sable
 * never load Sable classes.
 */
public final class SableLaunchpadHelper {
	private SableLaunchpadHelper() {}

	public static boolean isLaunchpadPlaced(MinecraftServer server) {
		return ShipLinkSavedData.get(server).isLaunchpadPlaced();
	}

	public static void markLaunchpadPlaced(MinecraftServer server) {
		ShipLinkSavedData.get(server).setLaunchpadPlaced(true);
	}

	public static void assembleAndRegisterShip(
		ServerLevel overworld,
		BlockPos anchorPos,
		List<BlockPos> shipBlocks,
		int minX, int minY, int minZ,
		int maxX, int maxY, int maxZ
	) {
		if (shipBlocks.isEmpty()) {
			return;
		}
		BoundingBox3i bounds = new BoundingBox3i(minX, minY, minZ, maxX, maxY, maxZ);
		ServerSubLevel ship = SubLevelAssemblyHelper.assembleBlocks(overworld, anchorPos, shipBlocks, bounds);
		if (ship != null) {
			ShipLinkSavedData.get(overworld.getServer()).ensureShip(ship, overworld);
		}
	}
}
