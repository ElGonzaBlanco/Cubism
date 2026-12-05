package dev.cubism.compat.sable;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Crosses Sable sublevels across cube face seams with the same rigid motion as Cubism's entity crossing.
 */
public final class SeamSubLevels {
	private SeamSubLevels() {}

	public static void crossFaces(ServerLevel level, ServerSubLevelContainer container, PhysicsPipeline pipeline) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return;
		}
		for (ServerSubLevel subLevel : container.getAllSubLevels()) {
			if (subLevel.isRemoved()) {
				continue;
			}
			Pose3d pose = subLevel.logicalPose();
			Vec3 pos = new Vec3(pose.position().x(), pose.position().y(), pose.position().z());
			int region = SeamInteraction.regionFace(layout, pos.x, pos.z);
			if (region < 0 || region == SeamLayout.SPACE) {
				continue;
			}
			int target = layout.crossingFace(pos.x, pos.y, pos.z, SeamCrossing.MARGIN);
			if (target < 0) {
				continue;
			}
			target = layout.crossingTarget(region, target, pos.x, pos.y, pos.z);
			if (target < 0 || target == region || target == SeamLayout.SPACE) {
				continue;
			}
			BoundingBox3dc bb = subLevel.boundingBox();
			AABB preBox = new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ()).inflate(2.0);
			List<Entity> riders = new ArrayList<>();
			List<ServerPlayer> seatedPlayers = new ArrayList<>();
			for (Entity entity : level.getAllEntities()) {
				if (entity.isRemoved()) {
					continue;
				}
				if (entity.isPassenger()) {
					if (entity instanceof ServerPlayer sp
						&& SeamInteraction.regionFace(layout, sp.getX(), sp.getZ()) == region
						&& SableCommonLink.isInSubLevelPlot(level, sp.getRootVehicle().blockPosition(), subLevel)) {
						seatedPlayers.add(sp);
					}
					continue;
				}
				if (SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()) != region) {
					continue;
				}
				boolean sticking = entity instanceof EntityMovementExtension ext && ext.sable$getTrackingSubLevel() == subLevel;
				if (sticking || preBox.intersects(entity.getBoundingBox())) {
					riders.add(entity);
				}
			}

			int[] m = layout.motion(region, target);
			Vec3 movedPos = SeamInteraction.move(m, pos);
			Quaterniond rot = new Matrix3d(
				m[0], m[3], m[6],
				m[1], m[4], m[7],
				m[2], m[5], m[8]
			).getNormalizedRotation(new Quaterniond());
			Quaterniond newOrient = new Quaterniond(rot).mul(pose.orientation()).normalize();
			Vector3d linVel = pipeline.getLinearVelocity(subLevel, new Vector3d());
			Vector3d angVel = pipeline.getAngularVelocity(subLevel, new Vector3d());
			rot.transform(linVel);
			rot.transform(angVel);

			Vector3d newPos = new Vector3d(movedPos.x, movedPos.y, movedPos.z);
			pipeline.teleport(subLevel, newPos, newOrient);
			pipeline.resetVelocity(subLevel);
			pipeline.addLinearAndAngularVelocity(subLevel, linVel, angVel);
			pose.position().set(newPos);
			pose.orientation().set(newOrient);
			if (subLevel instanceof CubismSubLevelGravity g && g.cubism$hasPrevLocalUp()) {
				rot.transform(g.cubism$prevLocalUp());
			}
			subLevel.updateLastPose();
			subLevel.updateBoundingBox();
			subLevel.forceUpdateGlobalBounds();

			// Carry entities standing on, riding, or inside the sublevel across the seam atomically.
			for (Entity rider : riders) {
				SeamCrossing.crossEntity(level, layout, rider, target);
				SableCommonLink.rotateInheritedVelocity(rider, m);
			}
			for (ServerPlayer sp : seatedPlayers) {
				SeamCrossing.Turned turned = SeamCrossing.turned(layout, sp, target);
				sp.connection.teleport(turned.position().x, turned.position().y, turned.position().z, turned.yRot(), turned.xRot(), Set.of());
			}
		}
	}

	/**
	 * Adjusts Rapier's built-in -Y world gravity inside {@link dev.cubism.cube.CubeGravity}'s beveled edge zone
	 * (and weightless space) by applying {@code (dir - (0, -1, 0)) * g * dt}, and parallel-transports tangential
	 * velocity along {@code prevUp -> currUp} with centripetal chord compensation so vehicles wrap smoothly
	 * around beveled edges and 3-face corners at constant altitude.
	 */
	public static void applyPlanetaryGravity(
		ServerLevel level, ServerSubLevelContainer container, PhysicsPipeline pipeline, Vector3dc worldGravity, double dt
	) {
		SeamLayout layout = SeamLayout.of(level);
		double mag = worldGravity.length();
		if (layout == null || mag <= 0.0 || dt <= 0.0) {
			return;
		}
		double bevelRadius = Math.max(1.0, layout.gravity.turnRadius());
		Vector3d zero = new Vector3d();
		Vector3d deltaV = new Vector3d();
		Vector3d vel = new Vector3d();
		Vector3d currUp = new Vector3d();
		Vector3d transported = new Vector3d();
		Quaterniond transportRot = new Quaterniond();
		for (ServerSubLevel subLevel : container.getAllSubLevels()) {
			if (subLevel.isRemoved()) {
				continue;
			}
			MassData massData = subLevel.getMassTracker();
			if (massData == null || massData.isInvalid() || massData.getMass() <= 0.0) {
				continue;
			}
			Vector3d pos = subLevel.logicalPose().position();
			Vec3 dir = planetaryGravityDirection(layout, pos.x, pos.y, pos.z);
			if (dir == null) {
				// Weightless space past the exosphere: cancel Rapier's -Y gravity and clear prevUp.
				deltaV.set(0.0, mag * dt, 0.0);
				pipeline.addLinearAndAngularVelocity(subLevel, deltaV, zero);
				if (subLevel instanceof CubismSubLevelGravity g) {
					g.cubism$clearPrevLocalUp();
				}
				continue;
			}
			double scale = mag * dt;
			deltaV.set(dir.x * scale, (dir.y + 1.0) * scale, dir.z * scale);
			double len = dir.length();
			if (len > 1.0E-6) {
				currUp.set(-dir.x / len, -dir.y / len, -dir.z / len);
				if (subLevel instanceof CubismSubLevelGravity g) {
					if (g.cubism$hasPrevLocalUp()) {
						Vector3d prevUp = g.cubism$prevLocalUp();
						if (prevUp.dot(currUp) < 1.0 - 1.0E-10) {
							pipeline.getLinearVelocity(subLevel, vel);
							if (vel.lengthSquared() > 1.0E-6) {
								transportRot.rotationTo(prevUp, currUp);
								transportRot.transform(vel, transported);
								deltaV.add(transported.x - vel.x, transported.y - vel.y, transported.z - vel.z);
								// Midpoint chord compensation (-v_tan^2 / R * 0.5 * dt along currUp) prevents outward bevel drift.
								double vDotUp = transported.dot(currUp);
								double vTanSq = Math.max(0.0, transported.lengthSquared() - vDotUp * vDotUp);
								double cent = 0.5 * vTanSq / bevelRadius * dt;
								deltaV.add(-currUp.x * cent, -currUp.y * cent, -currUp.z * cent);
							}
						}
					}
					g.cubism$setPrevLocalUp(currUp.x, currUp.y, currUp.z);
				}
			}
			if (deltaV.lengthSquared() > 1.0E-12) {
				pipeline.addLinearAndAngularVelocity(subLevel, deltaV, zero);
			}
		}
	}

	/** Unit-scale planetary gravity vector at {@code (x, y, z)} in its region frame, or null when weightless. */
	public static @Nullable Vec3 planetaryGravityDirection(SeamLayout layout, double x, double y, double z) {
		if (layout.inSpace(Mth.floor(x), Mth.floor(z))) {
			Vec3 p = layout.cubeOffset(SeamLayout.SPACE, x, y, z);
			return layout.gravity.spacePull(p.x, p.y, p.z);
		}
		Vec3 pull = layout.gravity.airGravity(x, y, z);
		return pull != null ? pull : new Vec3(0.0, -1.0, 0.0);
	}
}
