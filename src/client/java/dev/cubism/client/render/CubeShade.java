package dev.cubism.client.render;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Shades block faces over a rounded edge by their direction to the surface there, not to the face,
 * so top and side faces of neighbor cube faces meet at the same shade along diagonals.
 */
public final class CubeShade {
	private CubeShade() {}

	/** Returns the smooth cube-surface shade for {@code direction} at {@code pos}, or {@code vanilla} if not on a rounded edge. */
	public static float at(BlockAndTintGetter level, BlockPos pos, Direction direction, boolean shade, float vanilla) {
		if (!shade) {
			return vanilla;
		}
		SeamLayout layout = SeamClient.layout;
		Vec3 gravity = layout == null ? null : layout.gravity.airGravity(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, layout.edgeRounding());
		if (gravity == null) {
			return vanilla;
		}
		Vector3f up = new Vector3f((float) -gravity.x, (float) -gravity.y, (float) -gravity.z);
		Quaternionf toSurface = new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, up.x, up.y, up.z).conjugate();
		float tilt = Mth.clamp((float) Math.acos(Mth.clamp(up.y, -1.0F, 1.0F)) / Mth.HALF_PI * 2.0F, 0.0F, 1.0F);
		float east = level.getShade(Direction.EAST, true);
		float north = level.getShade(Direction.NORTH, true);
		float side = (east + north) * 0.5F;
		float sideX = Mth.lerp(tilt, east, side);
		float sideZ = Mth.lerp(tilt, north, side);
		Vector3f normal = toSurface.transform(new Vector3f(direction.getStepX(), direction.getStepY(), direction.getStepZ()));
		float above = Math.max(normal.y, 0.0F);
		float below = Math.max(-normal.y, 0.0F);
		return above * above * level.getShade(Direction.UP, true)
			+ below * below * level.getShade(Direction.DOWN, true)
			+ normal.x * normal.x * sideX
			+ normal.z * normal.z * sideZ;
	}
}
