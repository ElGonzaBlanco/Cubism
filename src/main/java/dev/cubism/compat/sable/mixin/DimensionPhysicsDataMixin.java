package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SeamSubLevels;
import dev.cubism.cube.SeamLayout;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Exposes Cubism's continuous beveled-cube gravity direction and equipotential air pressure through Sable's
 * {@link DimensionPhysicsData}, so aerostatic/buoyancy controllers (e.g. Aeronautics balloons) align lift with
 * {@code localUp = -gravityDir} around edges and corners.
 */
@Mixin(value = DimensionPhysicsData.class, remap = false)
public abstract class DimensionPhysicsDataMixin {
	@WrapMethod(method = "getGravity(Lnet/minecraft/world/level/Level;)Lorg/joml/Vector3d;")
	private static Vector3d cubism$spaceZeroGravity(Level level, Operation<Vector3d> original) {
		Vector3d base = original.call(level);
		return dev.cubism.space.PlanetRegistry.isSpace(level) ? base.set(0.0, 0.0, 0.0) : base;
	}

	@WrapMethod(method = "getGravity(Lnet/minecraft/world/level/Level;Lorg/joml/Vector3dc;Lorg/joml/Vector3d;)Lorg/joml/Vector3d;")
	private static Vector3d cubism$planetaryGravity(
		Level level, Vector3dc pos, Vector3d dest, Operation<Vector3d> original
	) {
		Vector3d base = original.call(level, pos, dest);
		if (dev.cubism.space.PlanetRegistry.isSpace(level)) {
			return base.set(0.0, 0.0, 0.0);
		}
		SeamLayout layout = level instanceof ServerLevel sl && sl.getChunkSource() == null ? null : SeamLayout.of(level);
		double mag = base.length();
		if (layout == null || mag <= 0.0) {
			return base;
		}
		Vec3 dir = SeamSubLevels.planetaryGravityDirection(layout, pos.x(), pos.y(), pos.z());
		if (dir == null) {
			return base.set(0.0, 0.0, 0.0);
		}
		dev.cubism.space.PlanetRegistry.PlanetEntry entry = dev.cubism.space.PlanetRegistry.byDimension(level.dimension(), level.isClientSide());
		double gMult = entry != null ? entry.gravityMultiplier() : 1.0;
		return base.set(dir.x * mag * gMult, dir.y * mag * gMult, dir.z * mag * gMult);
	}

	@WrapMethod(method = "getAirPressure(Lnet/minecraft/world/level/Level;Lorg/joml/Vector3dc;)D")
	private static double cubism$planetaryAirPressure(
		Level level, Vector3dc pos, Operation<Double> original
	) {
		if (dev.cubism.space.PlanetRegistry.isSpace(level)) {
			return 0.0;
		}
		SeamLayout layout = level instanceof ServerLevel sl && sl.getChunkSource() == null ? null : SeamLayout.of(level);
		if (layout == null) {
			return original.call(level, pos);
		}
		double h = layout.gravity.levelHeight(pos.x(), pos.y(), pos.z());
		double pressure = original.call(level, new Vector3d(pos.x(), h, pos.z()));
		dev.cubism.space.PlanetRegistry.PlanetEntry entry = dev.cubism.space.PlanetRegistry.byDimension(level.dimension(), level.isClientSide());
		double airMult = entry != null ? entry.airDensityMultiplier() : 1.0;
		return pressure * airMult;
	}

	@WrapMethod(method = "getUniversalDrag(Lnet/minecraft/server/level/ServerLevel;)D")
	private static double cubism$spaceUniversalDrag(ServerLevel level, Operation<Double> original) {
		if (dev.cubism.space.PlanetRegistry.isSpace(level)) {
			return 0.22;
		}
		return original.call(level);
	}
}
