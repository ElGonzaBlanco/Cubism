package dev.cubism.compat.sable;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.mixinterface.entity.entities_stick_sublevels.EntityStickExtension;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension;
import net.minecraft.core.BlockPos;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Crosses Sable sublevels across cube face seams with the same rigid motion as Cubism's entity crossing.
 */
public final class SeamSubLevels {
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism-sable");
	private static final double PREWARM_LEAD = 48.0;
	private static final Map<java.util.UUID, Integer> POST_CROSS_LOG_STEPS = Collections.synchronizedMap(new HashMap<>());
	private record ConstraintEdge(ServerSubLevel a, ServerSubLevel b, PhysicsConstraintHandle handle) {}
	private static final Map<PhysicsPipeline, List<ConstraintEdge>> CONSTRAINTS = Collections.synchronizedMap(new WeakHashMap<>());

	public static void recordConstraint(
		PhysicsPipeline pipeline, PhysicsPipelineBody a, PhysicsPipelineBody b, @Nullable PhysicsConstraintHandle handle
	) {
		if (handle != null && a instanceof ServerSubLevel sa && b instanceof ServerSubLevel sb && sa != sb) {
			synchronized (CONSTRAINTS) {
				CONSTRAINTS.computeIfAbsent(pipeline, ignored -> new ArrayList<>()).add(new ConstraintEdge(sa, sb, handle));
			}
		}
	}

	private static List<List<ServerSubLevel>> connectedComponents(PhysicsPipeline pipeline, List<ServerSubLevel> all) {
		List<ServerSubLevel> active = new ArrayList<>(all.size());
		for (ServerSubLevel sub : all) {
			if (!sub.isRemoved()) {
				active.add(sub);
			}
		}
		if (active.isEmpty()) {
			return List.of();
		}
		Map<ServerSubLevel, List<ServerSubLevel>> adj = new IdentityHashMap<>();
		synchronized (CONSTRAINTS) {
			List<ConstraintEdge> edges = CONSTRAINTS.get(pipeline);
			if (edges != null && !edges.isEmpty()) {
				edges.removeIf(e -> !e.handle.isValid() || e.a.isRemoved() || e.b.isRemoved());
				for (ConstraintEdge e : edges) {
					adj.computeIfAbsent(e.a, ignored -> new ArrayList<>()).add(e.b);
					adj.computeIfAbsent(e.b, ignored -> new ArrayList<>()).add(e.a);
				}
			}
		}
		Set<ServerSubLevel> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		List<List<ServerSubLevel>> groups = new ArrayList<>();
		Queue<ServerSubLevel> queue = new ArrayDeque<>();
		for (ServerSubLevel start : active) {
			if (!visited.add(start)) {
				continue;
			}
			List<ServerSubLevel> group = new ArrayList<>();
			queue.add(start);
			while (!queue.isEmpty()) {
				ServerSubLevel cur = queue.poll();
				group.add(cur);
				List<ServerSubLevel> neighbors = adj.get(cur);
				if (neighbors != null) {
					for (ServerSubLevel next : neighbors) {
						if (!next.isRemoved() && visited.add(next)) {
							queue.add(next);
						}
					}
				}
			}
			groups.add(group);
		}
		return groups;
	}

	private SeamSubLevels() {}

	private static void prewarmTargetFace(ServerLevel level, SeamLayout layout, ServerSubLevel subLevel, int region, Vec3 pos) {
		if (region >= SeamLayout.FACES.length || level.getGameTime() % 10L != 0L
			|| layout.pastWedge(region, pos.x, pos.y, pos.z) <= -PREWARM_LEAD) {
			return;
		}
		double lx = pos.x - layout.offsetX(region) - 0.5;
		double lz = pos.z - 0.5;
		double px = Math.abs(lx) >= Math.abs(lz) ? pos.x + Math.copySign(PREWARM_LEAD, lx) : pos.x;
		double pz = Math.abs(lx) >= Math.abs(lz) ? pos.z : pos.z + Math.copySign(PREWARM_LEAD, lz);
		int approaching = layout.crossingFace(px, pos.y, pz, 0.0);
		if (approaching < 0) {
			return;
		}
		int target = layout.crossingTarget(region, approaching, px, pos.y, pz);
		if (target < 0 || target == region || target >= SeamLayout.FACES.length) {
			return;
		}
		int[] m = layout.motion(region, target);
		BoundingBox3dc bb = subLevel.boundingBox();
		Vec3 a = SeamInteraction.move(m, new Vec3(bb.minX(), bb.minY(), bb.minZ()));
		Vec3 b = SeamInteraction.move(m, new Vec3(bb.maxX(), bb.maxY(), bb.maxZ()));
		int minCx = Mth.floor(Math.min(a.x, b.x) - 16.0) >> 4;
		int maxCx = Mth.floor(Math.max(a.x, b.x) + 16.0) >> 4;
		int minCz = Mth.floor(Math.min(a.z, b.z) - 16.0) >> 4;
		int maxCz = Mth.floor(Math.max(a.z, b.z) + 16.0) >> 4;
		for (int cx = minCx; cx <= maxCx; cx++) {
			for (int cz = minCz; cz <= maxCz; cz++) {
				ChunkPos cp = new ChunkPos(cx, cz);
				level.getChunkSource().addRegionTicket(CubismMod.SEAM_TICKET, cp, 0, cp);
			}
		}
	}

	public static void crossFaces(
		ServerLevel level, ServerSubLevelContainer container, SubLevelPhysicsSystem physicsSystem,
		PhysicsPipeline pipeline, PhysicsChunkTicketManager ticketManager
	) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return;
		}
		boolean crossedIntoFace = false;
		for (List<ServerSubLevel> group : connectedComponents(pipeline, container.getAllSubLevels())) {
			double sumX = 0.0, sumY = 0.0, sumZ = 0.0;
			for (ServerSubLevel sub : group) {
				Vector3dc p = sub.logicalPose().position();
				sumX += p.x();
				sumY += p.y();
				sumZ += p.z();
			}
			Vec3 anchorPos = new Vec3(sumX / group.size(), sumY / group.size(), sumZ / group.size());
			int region = SeamInteraction.regionFace(layout, anchorPos.x, anchorPos.z);
			if (region < 0) {
				continue;
			}
			prewarmTargetFace(level, layout, group.getFirst(), region, anchorPos);
			int target = layout.spaceHandoff(region, anchorPos.x, anchorPos.y, anchorPos.z, -1, 0.0);
			if (target < 0 && region != SeamLayout.SPACE) {
				int face = layout.crossingFace(anchorPos.x, anchorPos.y, anchorPos.z, SeamCrossing.FORCED_MARGIN);
				if (face >= 0) {
					target = layout.crossingTarget(region, face, anchorPos.x, anchorPos.y, anchorPos.z);
				}
			}
			if (target < 0 || target == region) {
				continue;
			}
			List<AABB> preBoxes = new ArrayList<>(group.size());
			for (ServerSubLevel sub : group) {
				BoundingBox3dc bb = sub.boundingBox();
				preBoxes.add(new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ()).inflate(2.0));
			}
			Set<Entity> riders = new LinkedHashSet<>();
			Set<ServerPlayer> seatedPlayers = new LinkedHashSet<>();
			for (Entity entity : level.getAllEntities()) {
				if (entity.isRemoved()) {
					continue;
				}
				if (entity.isPassenger()) {
					if (entity instanceof ServerPlayer sp) {
						Entity root = sp.getRootVehicle();
						boolean onSub = false;
						for (int idx = 0; idx < group.size(); idx++) {
							ServerSubLevel sub = group.get(idx);
							if (SableCommonLink.isInSubLevelPlot(level, root.blockPosition(), sub)
								|| (root instanceof EntityMovementExtension ext && ext.sable$getTrackingSubLevel() == sub)
								|| (root instanceof EntityStickExtension stick && stick.sable$getPlotPosition() != null
									&& SableCommonLink.isInSubLevelPlot(level, BlockPos.containing(stick.sable$getPlotPosition()), sub))
								|| preBoxes.get(idx).intersects(root.getBoundingBox())) {
								onSub = true;
								break;
							}
						}
						if (onSub) {
							seatedPlayers.add(sp);
						}
					}
					continue;
				}
				boolean sticking = entity instanceof EntityMovementExtension ext && group.contains(ext.sable$getTrackingSubLevel());
				if (!sticking && SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()) != region) {
					continue;
				}
				if (sticking) {
					riders.add(entity);
				} else {
					AABB entityBox = entity.getBoundingBox();
					for (AABB box : preBoxes) {
						if (box.intersects(entityBox)) {
							riders.add(entity);
							break;
						}
					}
				}
			}

			long startNs = System.nanoTime();
			int[] m = layout.motion(region, target);
			Quaterniond rot = new Matrix3d(
				m[0], m[3], m[6],
				m[1], m[4], m[7],
				m[2], m[5], m[8]
			).getNormalizedRotation(new Quaterniond());
			Vec3 firstNewPos = SeamInteraction.move(m, anchorPos);
			for (ServerSubLevel subLevel : group) {
				Pose3d pose = subLevel.logicalPose();
				Vec3 pos = new Vec3(pose.position().x(), pose.position().y(), pose.position().z());
				Vec3 movedPos = SeamInteraction.move(m, pos);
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
				if (subLevel instanceof CubismSubLevelGravity g) {
					if (g.cubism$hasPrevLocalUp()) {
						rot.transform(g.cubism$prevLocalUp());
					}
					rot.transform(g.cubism$prevTransportOmega());
				}
				rot.transform(subLevel.latestLinearVelocity);
				subLevel.updateLastPose();
				subLevel.updateBoundingBox();
				subLevel.forceUpdateGlobalBounds();
				if (subLevel == group.getFirst()) {
					POST_CROSS_LOG_STEPS.put(subLevel.getUniqueId(), 15);
					LOGGER.info("  crossOrient angVel=({},{},{}) newOrient=({},{},{},{})",
						String.format("%.3f", angVel.x), String.format("%.3f", angVel.y), String.format("%.3f", angVel.z),
						String.format("%.3f", newOrient.x), String.format("%.3f", newOrient.y), String.format("%.3f", newOrient.z), String.format("%.3f", newOrient.w));
				}
			}

			// Carry entities standing on, riding, or inside the sublevel across the seam atomically.
			for (Entity rider : riders) {
				SeamCrossing.crossEntity(level, layout, rider, target);
				SableCommonLink.rotateInheritedVelocity(rider, m);
			}
			for (ServerPlayer sp : seatedPlayers) {
				int spFace = SeamInteraction.regionFace(layout, sp.getX(), sp.getZ());
				double spX0 = sp.getX(), spY0 = sp.getY(), spZ0 = sp.getZ();
				if (spFace == target) {
					for (ServerSubLevel subLevel : group) {
						PacketDistributor.sendToPlayer(sp, new CubeNetworking.SubLevelCrossPayload(subLevel.getUniqueId(), region, target, false));
					}
					continue;
				}
				int fromFace = spFace >= 0 ? spFace : region;
				if (target == SeamLayout.SPACE) {
					((GravityEntityAccess) sp).cubism$setSpaceFace(fromFace);
				}
				if (spFace >= 0) {
					SeamCrossing.Turned turned = SeamCrossing.turned(layout, sp, spFace, target);
					sp.absMoveTo(turned.position().x, turned.position().y, turned.position().z, sp.getYRot(), sp.getXRot());
					sp.setDeltaMovement(turned.velocity());
				} else {
					sp.absMoveTo(firstNewPos.x, firstNewPos.y, firstNewPos.z, sp.getYRot(), sp.getXRot());
				}
				sp.connection.resetPosition();
				LOGGER.info("  seatedPlayer spFace={} ({},{},{}) -> ({},{},{})",
					spFace, String.format("%.1f", spX0), String.format("%.1f", spY0), String.format("%.1f", spZ0),
					String.format("%.1f", sp.getX()), String.format("%.1f", sp.getY()), String.format("%.1f", sp.getZ()));
				for (int idx = 0; idx < group.size(); idx++) {
					PacketDistributor.sendToPlayer(sp, new CubeNetworking.SubLevelCrossPayload(group.get(idx).getUniqueId(), region, target, idx == 0));
				}
			}
			for (ServerPlayer sp : level.players()) {
				if (!seatedPlayers.contains(sp)) {
					for (ServerSubLevel subLevel : group) {
						PacketDistributor.sendToPlayer(sp, new CubeNetworking.SubLevelCrossPayload(subLevel.getUniqueId(), region, target, false));
					}
				}
			}
			long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
			if (seatedPlayers.isEmpty() && riders.isEmpty()) {
				for (ServerPlayer sp : level.players()) {
					Entity root = sp.getRootVehicle();
					LOGGER.info("  unmatchedPlayer name={} pass={} root={} rootPos=({},{},{}) spPos=({},{},{})",
						sp.getScoreboardName(), sp.isPassenger(), root.getType().toShortString(),
						String.format("%.1f", root.getX()), String.format("%.1f", root.getY()), String.format("%.1f", root.getZ()),
						String.format("%.1f", sp.getX()), String.format("%.1f", sp.getY()), String.format("%.1f", sp.getZ()));
				}
			}
			LOGGER.info(
				"crossFaces: group={} anchor={} {}->{} ({}, {}, {}) -> ({}, {}, {}) riders={} seated={} elapsedMs={}",
				group.size(), group.getFirst().getUniqueId(), region, target,
				String.format("%.1f", anchorPos.x), String.format("%.1f", anchorPos.y), String.format("%.1f", anchorPos.z),
				String.format("%.1f", firstNewPos.x), String.format("%.1f", firstNewPos.y), String.format("%.1f", firstNewPos.z),
				riders.size(), seatedPlayers.size(), elapsedMs
			);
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
		Vector3d deltaV = new Vector3d();
		Vector3d deltaOmega = new Vector3d();
		Vector3d vel = new Vector3d();
		Vector3d angVel = new Vector3d();
		Vector3d baseAngVel = new Vector3d();
		Vector3d currTransportOmega = new Vector3d();
		Vector3d transportAxis = new Vector3d();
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
				// Weightless space past the exosphere: cancel Rapier's -Y gravity.
				deltaV.set(0.0, mag * dt, 0.0);
				pipeline.addLinearAndAngularVelocity(subLevel, deltaV, deltaOmega.zero());
				continue;
			}
			double scale = mag * dt;
			deltaV.set(dir.x * scale, (dir.y + 1.0) * scale, dir.z * scale);
			if (deltaV.lengthSquared() > 1.0E-12) {
				pipeline.addLinearAndAngularVelocity(subLevel, deltaV, deltaOmega.zero());
			}
			Integer remSteps = POST_CROSS_LOG_STEPS.get(subLevel.getUniqueId());
			if (remSteps != null && remSteps > 0) {
				if (remSteps == 1) {
					POST_CROSS_LOG_STEPS.remove(subLevel.getUniqueId());
				} else {
					POST_CROSS_LOG_STEPS.put(subLevel.getUniqueId(), remSteps - 1);
				}
				Pose3d lp = subLevel.logicalPose();
				Vector3d curVel = pipeline.getLinearVelocity(subLevel, new Vector3d());
				Vector3d curAng = pipeline.getAngularVelocity(subLevel, new Vector3d());
				LOGGER.info("  postGrav rem={} pos=({},{},{}) orient=({},{},{},{}) vel=({},{},{}) angVel=({},{},{}) dOmega=({},{},{})",
					remSteps,
					String.format("%.1f", lp.position().x()), String.format("%.1f", lp.position().y()), String.format("%.1f", lp.position().z()),
					String.format("%.3f", lp.orientation().x()), String.format("%.3f", lp.orientation().y()), String.format("%.3f", lp.orientation().z()), String.format("%.3f", lp.orientation().w()),
					String.format("%.2f", curVel.x), String.format("%.2f", curVel.y), String.format("%.2f", curVel.z),
					String.format("%.3f", curAng.x), String.format("%.3f", curAng.y), String.format("%.3f", curAng.z),
					String.format("%.4f", deltaOmega.x), String.format("%.4f", deltaOmega.y), String.format("%.4f", deltaOmega.z));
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
