package dev.cubism.client.render;

import dev.cubism.cube.SeamLayout;
import dev.cubism.time.CubeTime;
import dev.cubism.time.CubeTimeLevel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Per-face cloud tinting in orbit using each face's local time at its center.
 * shortcut: 26.3 Sodium/Iris per-face Lightmap textures are omitted until compat/ is ported.
 */
public final class FaceLightmaps {
	private FaceLightmaps() {}

	/** Returns the cloud color for {@code face}, blended from camera color to the face's local-time color as {@link CubeSky#orbit()} increases. */
	public static Vec3 cloudColor(ClientLevel level, SeamLayout layout, int face, Vec3 cameraColor, float partialTicks) {
		float orbit = CubeSky.orbit();
		if (orbit <= 0.0F || face < 0 || face >= SeamLayout.FACES.length) {
			return cameraColor;
		}
		CubeTime.State time = ((CubeTimeLevel) level).cubism$cubeTime();
		if (time == null) {
			return cameraColor;
		}
		int offset = CubeTime.offsetTicks(layout, layout.offsetX(face) + 0.5, layout.centerY + layout.radius, 0.5);
		long ticks = Math.floorMod(level.getDayTime() + offset, CubeTime.DAY_TICKS);
		Vec3 own = time.sampleAt(ticks, () -> level.getCloudColor(partialTicks));
		return cameraColor.lerp(own, orbit);
	}
}
