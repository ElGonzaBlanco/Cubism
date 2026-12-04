package dev.cubism.client.render;

import dev.cubism.cube.SeamLayout;
import net.minecraft.world.phys.Vec3;

/**
 * Rain and snow helpers for rendering neighbor face weather clipped to each face's wedge.
 * shortcut: 26.3 leaning rain columns are omitted in 1.21.1; neighbor faces render straight columns clipped to their wedge.
 */
public final class CubeWeather {
	private static final double CENTER = 0.5;

	private CubeWeather() {}

	/** True when a neighbor face can have columns within the weather radius of the camera. */
	public static boolean reaches(SeamLayout layout, int face, Vec3 cameraInFace, int radius) {
		double x = cameraInFace.x - layout.offsetX(face) - CENTER;
		double y = cameraInFace.y - layout.centerY - CENTER;
		double z = cameraInFace.z - CENTER;
		return Math.max(Math.abs(x), Math.abs(z)) - y < 1.5 * radius + 2.0;
	}

	/** True when column (x, z) at height y is inside the wedge of {@code face}. */
	public static boolean inWedge(SeamLayout layout, int face, int x, double y, int z) {
		double localX = x + 0.5 - layout.offsetX(face) - CENTER;
		double localZ = z + 0.5 - CENTER;
		return Math.max(Math.abs(localX), Math.abs(localZ)) <= y - layout.centerY;
	}
}
