package dev.cubism.compat.lithium;

import dev.cubism.cube.SeamLayout;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** Shared out-of-wedge check for Lithium collision mixins. */
public final class LithiumSeamHelper {
	private LithiumSeamHelper() {}

	public static boolean touchesOutOfWedge(Level world, AABB box) {
		SeamLayout layout = SeamLayout.of(world);
		if (layout == null) {
			return false;
		}
		int x0 = Mth.floor(box.minX - 1.0E-7) - 1;
		int y0 = Mth.floor(box.minY - 1.0E-7) - 1;
		int z0 = Mth.floor(box.minZ - 1.0E-7) - 1;
		int x1 = Mth.floor(box.maxX + 1.0E-7) + 1;
		int y1 = Mth.floor(box.maxY + 1.0E-7) + 1;
		int z1 = Mth.floor(box.maxZ + 1.0E-7) + 1;
		if (!layout.inRegion(x0, z0) && !layout.inRegion(x1, z1)) {
			return false;
		}
		return !layout.insideWedge(x0, y0, z0) || !layout.insideWedge(x1, y0, z0)
			|| !layout.insideWedge(x0, y1, z0) || !layout.insideWedge(x1, y1, z0)
			|| !layout.insideWedge(x0, y0, z1) || !layout.insideWedge(x1, y0, z1)
			|| !layout.insideWedge(x0, y1, z1) || !layout.insideWedge(x1, y1, z1);
	}
}
