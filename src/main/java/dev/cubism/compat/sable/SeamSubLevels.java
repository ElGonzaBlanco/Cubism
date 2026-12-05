package dev.cubism.compat.sable;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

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
}
