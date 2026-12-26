package dev.cubism.compat.sable;

import dev.cubism.CubismMod;
import dev.cubism.cube.CubeGravity;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.space.PlanetRegistry;
import dev.cubism.space.SolarSystem;
import dev.cubism.space.SpaceTransition;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.mixinterface.entity.entities_stick_sublevels.EntityStickExtension;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension;
import net.minecraft.core.BlockPos;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.ryanhcode.sable.util.SableNBTUtils;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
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
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Crosses Sable sublevels across cube face seams with the same rigid motion as Cubism's entity crossing.
 */
public final class SeamSubLevels {
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism");
	private static final double PREWARM_LEAD = 48.0;
	private record ConstraintEdge(
		ServerSubLevel a, ServerSubLevel b, PhysicsConstraintConfiguration<?> config, PhysicsConstraintHandle handle
	) {}
	private static final Map<PhysicsPipeline, List<ConstraintEdge>> CONSTRAINTS = Collections.synchronizedMap(new WeakHashMap<>());

	public static void recordConstraint(
		PhysicsPipeline pipeline, PhysicsPipelineBody a, PhysicsPipelineBody b,
		PhysicsConstraintConfiguration<?> config, @Nullable PhysicsConstraintHandle handle
	) {
		if (handle != null && a instanceof ServerSubLevel sa && b instanceof ServerSubLevel sb && sa != sb) {
			synchronized (CONSTRAINTS) {
				CONSTRAINTS.computeIfAbsent(pipeline, ignored -> new ArrayList<>()).add(new ConstraintEdge(sa, sb, config, handle));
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
		for (ServerSubLevel sub : active) {
			for (dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor actor : sub.getPlot().getBlockEntityActors()) {
				Iterable<dev.ryanhcode.sable.sublevel.SubLevel> deps = actor.sable$getConnectionDependencies();
				if (deps == null) {
					continue;
				}
				for (dev.ryanhcode.sable.sublevel.SubLevel dep : deps) {
					if (dep instanceof ServerSubLevel depSub && !depSub.isRemoved() && depSub != sub) {
						adj.computeIfAbsent(sub, ignored -> new ArrayList<>()).add(depSub);
						adj.computeIfAbsent(depSub, ignored -> new ArrayList<>()).add(sub);
					}
				}
			}
		}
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

	public static List<ServerSubLevel> connectedGroupOf(
		PhysicsPipeline pipeline, ServerSubLevelContainer container, ServerSubLevel anchor
	) {
		for (List<ServerSubLevel> group : connectedComponents(pipeline, container.getAllSubLevels())) {
			if (group.contains(anchor)) {
				return group;
			}
		}
		return List.of(anchor);
	}

	private SeamSubLevels() {}

	private static void prewarmBoxChunks(ServerLevel targetLevel, Vec3 center, double pad) {
		int minCx = Mth.floor(center.x - pad) >> 4;
		int maxCx = Mth.floor(center.x + pad) >> 4;
		int minCz = Mth.floor(center.z - pad) >> 4;
		int maxCz = Mth.floor(center.z + pad) >> 4;
		for (int cx = minCx; cx <= maxCx; cx++) {
			for (int cz = minCz; cz <= maxCz; cz++) {
				ChunkPos cp = new ChunkPos(cx, cz);
				targetLevel.getChunkSource().addRegionTicket(CubismMod.SEAM_TICKET, cp, 0, cp);
			}
		}
	}

	private static void prewarmTargetFace(ServerLevel level, SeamLayout layout, ServerSubLevel subLevel, int region, Vec3 pos) {
		if (level.getGameTime() % 10L != 0L) {
			return;
		}
		if (layout.hasSpace()) {
			Vec3 p = layout.cubeOffset(region, pos.x, pos.y, pos.z);
			double levelDist = Math.max(Math.abs(p.x), Math.max(Math.abs(p.y), Math.abs(p.z)));
			if (region < SeamLayout.FACES.length) {
				if (levelDist > layout.stratosphereTop() - 24.0 || Math.max(Math.abs(p.x), Math.abs(p.z)) > layout.sideSpaceLevel() - 48.0) {
					Vec3 dst = SeamInteraction.move(layout.motion(region, SeamLayout.SPACE), pos);
					prewarmBoxChunks(level, dst, 24.0);
				}
			} else if (region == SeamLayout.SPACE) {
				if (levelDist < layout.stratosphereTop() + 56.0) {
					int target = layout.ownerFace(Mth.floor(p.x), Mth.floor(p.y) + layout.centerY, Mth.floor(p.z));
					Vec3 dst = SeamInteraction.move(layout.motion(SeamLayout.SPACE, target), pos);
					prewarmBoxChunks(level, dst, 24.0);
				}
				return;
			}
		}
		if (region >= SeamLayout.FACES.length || layout.pastWedge(region, pos.x, pos.y, pos.z) <= -PREWARM_LEAD) {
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
		if (PlanetRegistry.isSpace(level)) {
			long now = level.getGameTime();
			double worldTicks = SolarSystem.worldTicks(level);
			for (List<ServerSubLevel> group : connectedComponents(pipeline, container.getAllSubLevels())) {
				if (isGroupOnCooldown(group, now)) {
					continue;
				}
				Vec3 anchorPos = groupAnchor(group);
				PlanetRegistry.PlanetEntry closest = PlanetRegistry.closest(anchorPos.x, anchorPos.y, anchorPos.z, worldTicks, false);
				if (closest != null) {
					Vec3 planetPos = closest.positionAt(worldTicks);
					double dist = anchorPos.distanceTo(planetPos);
					if (dist <= closest.entryRadius()) {
						ServerLevel dst = level.getServer().getLevel(closest.dimension());
						SeamLayout dstLayout = dst == null ? null : SeamLayout.of(dst);
						if (dst != null && dstLayout != null) {
							Quaterniond qToPlanet = closest.quaternionAt(worldTicks).conjugate();
							Vec3 velOffset = SolarSystem.rotate(qToPlanet, closest.orbitalVelocityPerTick(worldTicks).scale(-1.0));
							transferAssemblyToDimension(
								level, container, pipeline, dst, group,
								planetPos, SpaceTransition.localSpaceOrigin(dstLayout), qToPlanet, velOffset
							);
						}
					} else if (now % 10L == 0L && dist <= closest.entryRadius() + 96.0) {
						ServerLevel dst = level.getServer().getLevel(closest.dimension());
						SeamLayout dstLayout = dst == null ? null : SeamLayout.of(dst);
						if (dst != null && dstLayout != null) {
							Quaterniond qToPlanet = closest.quaternionAt(worldTicks).conjugate();
							prewarmBoxChunks(dst, SpaceTransition.localSpaceOrigin(dstLayout).add(SolarSystem.rotate(qToPlanet, anchorPos.subtract(planetPos))), 24.0);
						}
					}
				}
			}
			return;
		}
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return;
		}
		long now = level.getGameTime();
		double worldTicks = SolarSystem.worldTicks(level);
		for (List<ServerSubLevel> group : connectedComponents(pipeline, container.getAllSubLevels())) {
			Vec3 anchorPos = groupAnchor(group);
			int region = SeamInteraction.regionFace(layout, anchorPos.x, anchorPos.z);
			if (region < 0) {
				continue;
			}
			if (region == SeamLayout.SPACE && !isGroupOnCooldown(group, now)) {
				PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), false);
				ServerLevel spaceLevel = level.getServer().getLevel(CubismMod.SPACE_DIMENSION);
				if (planet != null && spaceLevel != null) {
					Vec3 offset = layout.cubeOffset(SeamLayout.SPACE, anchorPos.x, anchorPos.y, anchorPos.z);
					double dist = offset.length();
					Vec3 planetPos = planet.positionAt(worldTicks);
					Quaterniond qToSpace = planet.quaternionAt(worldTicks);
					if (dist >= planet.exitRadius()) {
						Vec3 velOffset = planet.orbitalVelocityPerTick(worldTicks);
						transferAssemblyToDimension(
							level, container, pipeline, spaceLevel, group,
							SpaceTransition.localSpaceOrigin(layout), planetPos, qToSpace, velOffset
						);
						continue;
					}
					if (now % 10L == 0L && dist >= planet.exitRadius() - 96.0) {
						prewarmBoxChunks(spaceLevel, planetPos.add(SolarSystem.rotate(qToSpace, offset)), 24.0);
					}
				}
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
			}

			// Carry entities standing on, riding, or inside the sublevel across the seam atomically.
			for (Entity rider : riders) {
				SeamCrossing.crossEntity(level, layout, rider, target);
				SableCommonLink.rotateInheritedVelocity(rider, m);
			}
			for (ServerPlayer sp : seatedPlayers) {
				int spFace = SeamInteraction.regionFace(layout, sp.getX(), sp.getZ());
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
		}
	}

	public static Vec3 groupAnchor(List<ServerSubLevel> group) {
		double sumX = 0.0, sumY = 0.0, sumZ = 0.0;
		for (ServerSubLevel sub : group) {
			Vector3dc p = sub.logicalPose().position();
			sumX += p.x();
			sumY += p.y();
			sumZ += p.z();
		}
		return new Vec3(sumX / group.size(), sumY / group.size(), sumZ / group.size());
	}

	private static boolean isGroupOnCooldown(List<ServerSubLevel> group, long gameTime) {
		for (ServerSubLevel sub : group) {
			if (SpaceTransition.isOnCooldown(sub.getUniqueId(), gameTime)) {
				return true;
			}
		}
		return false;
	}

	private static void remapPlotSections(net.minecraft.nbt.CompoundTag plotTag, ServerLevel srcLevel, ServerLevel dstLevel) {
		int shift = srcLevel.getMinSection() - dstLevel.getMinSection();
		int dstSecCount = dstLevel.getSectionsCount();
		if (shift == 0 && srcLevel.getSectionsCount() == dstSecCount) {
			return;
		}
		net.minecraft.nbt.CompoundTag chunksTag = plotTag.getCompound("chunks");
		for (String chunkKey : chunksTag.getAllKeys()) {
			net.minecraft.nbt.CompoundTag chunkTag = chunksTag.getCompound(chunkKey);
			if (!chunkTag.contains("sections")) {
				continue;
			}
			net.minecraft.nbt.CompoundTag oldSections = chunkTag.getCompound("sections");
			net.minecraft.nbt.CompoundTag newSections = new net.minecraft.nbt.CompoundTag();
			for (String secKey : oldSections.getAllKeys()) {
				int newIdx = Integer.parseInt(secKey) + shift;
				if (newIdx >= 0 && newIdx < dstSecCount) {
					newSections.put(String.valueOf(newIdx), oldSections.getCompound(secKey).copy());
				}
			}
			chunkTag.put("sections", newSections);
		}
	}

	private record SubLevelSnapshot(
		ServerSubLevel oldSub, SubLevelData data, Pose3d pose, Vector3d linVel, Vector3d angVel
	) {}

	private record ConstraintSnapshot(ServerSubLevel a, ServerSubLevel b, PhysicsConstraintConfiguration<?> config) {}

	private record SeatedCrew(
		ServerPlayer player, Entity rootVehicle, Vec3 playerOffset, Vec3 vehicleDstPos, Vec3 velocity,
		ServerSubLevel anchorSub, Vector3d localPos
	) {}

	private record StandingCrew(Entity entity, Vec3 dstPos, Vec3 velocity, @Nullable ServerSubLevel anchorSub, @Nullable Vector3d localPos) {}

	private record PendingMount(
		ServerLevel level, UUID playerId, UUID rootId, @Nullable UUID subId, @Nullable Vector3d localPos,
		net.minecraft.world.entity.@Nullable EntityType<?> rootType, @Nullable Vec3 seatPos, @Nullable Vec3 rootPlotPos, int ticksLeft
	) {}

	private record PendingStandingSync(ServerLevel level, UUID playerId, UUID subId, Vector3d localPos, int ticksLeft) {}

	private static final List<PendingMount> PENDING_MOUNTS = new ArrayList<>();
	private static final List<PendingStandingSync> PENDING_STANDING = new ArrayList<>();

	public static void clearPendingMounts() {
		PENDING_MOUNTS.clear();
		PENDING_STANDING.clear();
	}

	public static void queueStandingSync(ServerLevel level, UUID playerId, UUID subId, Vector3d localPos, int ticksLeft) {
		PENDING_STANDING.add(new PendingStandingSync(level, playerId, subId, new Vector3d(localPos), ticksLeft));
	}

	private static void tickPendingStanding(ServerLevel level) {
		if (PENDING_STANDING.isEmpty()) {
			return;
		}
		ServerSubLevelContainer container = ServerSubLevelContainer.getContainer(level);
		PhysicsPipeline pipeline = container.physicsSystem().getPipeline();
		for (int i = PENDING_STANDING.size() - 1; i >= 0; i--) {
			PendingStandingSync ps = PENDING_STANDING.get(i);
			if (ps.level != level) {
				continue;
			}
			ServerPlayer sp = level.getServer().getPlayerList().getPlayer(ps.playerId);
			if (sp == null || sp.isRemoved() || sp.serverLevel() != level || sp.isPassenger()
				|| !(container.getSubLevel(ps.subId) instanceof ServerSubLevel sub) || sub.isRemoved()) {
				PENDING_STANDING.remove(i);
				continue;
			}
			Vector3d worldPos = sub.logicalPose().transformPosition(new Vector3d(ps.localPos));
			Vector3d lin = pipeline.getLinearVelocity(sub, new Vector3d());
			sp.fallDistance = 0.0F;
			if (sp instanceof EntityMovementExtension ext) {
				ext.sable$setTrackingSubLevel(sub);
				ext.sable$setLastTrackingSubLevelID(sub.getUniqueId());
			}
			// Phase 1 (first 20 ticks): firmly pin player inside ship while client reloads Iris & receives ship chunks.
			// Phase 2 (remaining 40 ticks): allow walking freely inside ship bounds, but immediately rescue if they clip out.
			boolean pinPhase = ps.ticksLeft > 40;
			BoundingBox3dc bb = sub.boundingBox();
			Vec3 spWorld = dev.ryanhcode.sable.Sable.HELPER.projectOutOfSubLevel(level, sp.position());
			boolean insideShip = spWorld.x >= bb.minX() - 1.5 && spWorld.x <= bb.maxX() + 1.5
				&& spWorld.y >= bb.minY() - 1.5 && spWorld.y <= bb.maxY() + 2.5
				&& spWorld.z >= bb.minZ() - 1.5 && spWorld.z <= bb.maxZ() + 1.5;

			Vector3d nextLocal = ps.localPos;
			if (pinPhase || !insideShip) {
				sp.setDeltaMovement(lin.x / 20.0, lin.y / 20.0, lin.z / 20.0);
				sp.connection.teleport(worldPos.x, worldPos.y, worldPos.z, 0.0F, 0.0F, java.util.EnumSet.of(RelativeMovement.X_ROT, RelativeMovement.Y_ROT));
			} else {
				nextLocal = sub.logicalPose().transformPositionInverse(new Vector3d(spWorld.x, spWorld.y, spWorld.z));
			}

			if (ps.ticksLeft > 0) {
				PENDING_STANDING.set(i, new PendingStandingSync(level, ps.playerId, ps.subId, nextLocal, ps.ticksLeft - 1));
			} else {
				PENDING_STANDING.remove(i);
			}
		}
	}

	/** Completes deferred player-to-seat mounts once ChunkMap has synced the destination sublevel and seat entity. */
	public static void tickPendingMounts(ServerLevel level) {
		tickPendingStanding(level);
		if (PENDING_MOUNTS.isEmpty()) {
			return;
		}
		for (int i = PENDING_MOUNTS.size() - 1; i >= 0; i--) {
			PendingMount pm = PENDING_MOUNTS.get(i);
			if (pm.level != level) {
				continue;
			}
			ServerPlayer sp = level.getServer().getPlayerList().getPlayer(pm.playerId);
			Entity root = level.getEntity(pm.rootId);
			if (sp == null || sp.isRemoved() || sp.serverLevel() != level) {
				PENDING_MOUNTS.remove(i);
				continue;
			}
			if (root == null || root.isRemoved()) {
				Entity recreated = null;
				if (pm.rootType != null && pm.seatPos != null) {
					ChunkPos seatChunk = new ChunkPos(BlockPos.containing(pm.seatPos));
					level.getChunkSource().addRegionTicket(CubismMod.SEAM_TICKET, seatChunk, 0, seatChunk);
					level.getChunk(seatChunk.x, seatChunk.z);
					recreated = pm.rootType.create(level);
					if (recreated != null) {
						recreated.moveTo(pm.seatPos.x, pm.seatPos.y, pm.seatPos.z, sp.getYRot(), 0.0F);
						if (pm.rootPlotPos != null && recreated instanceof EntityStickExtension stick) {
							stick.sable$setPlotPosition(pm.rootPlotPos);
						}
						if (level.addFreshEntity(recreated)) {
							LOGGER.warn("PendingMount: root {} missing/removed in {}, recreated seat {} for {}", pm.rootId, level.dimension().location(), recreated.getUUID(), sp.getScoreboardName());
							root = recreated;
							pm = new PendingMount(level, pm.playerId, recreated.getUUID(), pm.subId, pm.localPos, pm.rootType, pm.seatPos, pm.rootPlotPos, Math.max(pm.ticksLeft, 20));
							PENDING_MOUNTS.set(i, pm);
						} else {
							recreated = null;
						}
					}
				}
				if (recreated == null) {
					LOGGER.warn("PendingMount: root {} missing/removed in {}, falling back to standing sync for {}", pm.rootId, level.dimension().location(), sp.getScoreboardName());
					if (pm.subId != null && pm.localPos != null) {
						PENDING_STANDING.add(new PendingStandingSync(level, pm.playerId, pm.subId, pm.localPos, 60));
					}
					PENDING_MOUNTS.remove(i);
					continue;
				}
			}
			sp.fallDistance = 0.0F;
			if (pm.ticksLeft > 0) {
				if (sp.getVehicle() != root) {
					if (pm.subId != null && pm.localPos != null
						&& ServerSubLevelContainer.getContainer(level).getSubLevel(pm.subId) instanceof ServerSubLevel sub
						&& !sub.isRemoved()) {
						Vector3d wp = sub.logicalPose().transformPosition(new Vector3d(pm.localPos));
						sp.setDeltaMovement(Vec3.ZERO);
						sp.connection.teleport(wp.x, wp.y, wp.z, 0.0F, 0.0F, java.util.EnumSet.of(RelativeMovement.X_ROT, RelativeMovement.Y_ROT));
					}
					sp.startRiding(root, true);
				}
				sp.connection.send(new ClientboundSetPassengersPacket(root));
				PENDING_MOUNTS.set(i, new PendingMount(level, pm.playerId, pm.rootId, pm.subId, pm.localPos, pm.rootType, pm.seatPos, pm.rootPlotPos, pm.ticksLeft - 1));
				continue;
			}
			if (sp.getVehicle() != root) {
				sp.startRiding(root, true);
			}
			sp.connection.send(new ClientboundSetPassengersPacket(root));
			PENDING_MOUNTS.remove(i);
		}
	}

	/**
	 * Atomically transfers a constraint-connected {@link ServerSubLevel} assembly and all seated/standing crew
	 * between a Planet's local {@code SPACE} and {@code cubism:space}.
	 */
	public static void transferAssemblyToDimension(
		ServerLevel srcLevel, ServerSubLevelContainer srcContainer, PhysicsPipeline srcPipeline,
		ServerLevel dstLevel, List<ServerSubLevel> group, Vec3 srcOrigin, Vec3 dstOrigin
	) {
		transferAssemblyToDimension(srcLevel, srcContainer, srcPipeline, dstLevel, group, srcOrigin, dstOrigin, new Quaterniond(), Vec3.ZERO);
	}

	/**
	 * Atomically transfers a constraint-connected {@link ServerSubLevel} assembly and all seated/standing crew
	 * between a Planet's local {@code SPACE} and {@code cubism:space}, rotating positions, orientations, velocities,
	 * and player look angles by {@code rot} so ships enter and leave every spinning planet face seamlessly.
	 */
	public static void transferAssemblyToDimension(
		ServerLevel srcLevel, ServerSubLevelContainer srcContainer, PhysicsPipeline srcPipeline,
		ServerLevel dstLevel, List<ServerSubLevel> group, Vec3 srcOrigin, Vec3 dstOrigin,
		Quaterniond rot, Vec3 velOffsetPerTick
	) {
		boolean hasRot = Math.abs(rot.w) < 0.9999999;
		long now = srcLevel.getGameTime();
		long dstNow = dstLevel.getGameTime();
		Set<ServerSubLevel> groupSet = Collections.newSetFromMap(new IdentityHashMap<>());
		groupSet.addAll(group);

		List<AABB> preBoxes = new ArrayList<>(group.size());
		List<AABB> playerBoxes = new ArrayList<>(group.size());
		Set<UUID> groupIds = new java.util.HashSet<>(group.size());
		for (ServerSubLevel sub : group) {
			groupIds.add(sub.getUniqueId());
			BoundingBox3dc bb = sub.boundingBox();
			AABB rawBox = new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ());
			preBoxes.add(rawBox.inflate(3.0));
			playerBoxes.add(rawBox.inflate(10.0));
		}

		List<StandingCrew> standing = new ArrayList<>();
		List<SeatedCrew> seated = new ArrayList<>();
		Set<Entity> captured = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Entity entity : srcLevel.getAllEntities()) {
			if (entity.isRemoved() || captured.contains(entity)) {
				continue;
			}
			if (entity.isPassenger()) {
				if (entity instanceof ServerPlayer sp) {
					Entity root = sp.getRootVehicle();
					boolean onSub = false;
					for (int idx = 0; idx < group.size(); idx++) {
						ServerSubLevel sub = group.get(idx);
						if (SableCommonLink.isInSubLevelPlot(srcLevel, root.blockPosition(), sub)
							|| (root instanceof EntityMovementExtension ext && ext.sable$getTrackingSubLevel() == sub)
							|| (root instanceof EntityStickExtension stick && stick.sable$getPlotPosition() != null
								&& SableCommonLink.isInSubLevelPlot(srcLevel, BlockPos.containing(stick.sable$getPlotPosition()), sub))
							|| preBoxes.get(idx).intersects(root.getBoundingBox())) {
							onSub = true;
							break;
						}
					}
					if (onSub) {
						captured.add(sp);
						// Plot entities (e.g. SeatEntity) live in Sable's ~20M plot grid, which is identical in dstLevel.
						Vec3 rootOffset = root.position().subtract(srcOrigin);
						Vec3 vehicleDstPos = SableCommonLink.isPlotPos(srcLevel, root.blockPosition())
							? root.position()
							: dstOrigin.add(hasRot ? SolarSystem.rotate(rot, rootOffset) : rootOffset);
						ServerSubLevel anchorSub = group.getFirst();
						for (ServerSubLevel sub : group) {
							if (SableCommonLink.isInSubLevelPlot(srcLevel, root.blockPosition(), sub)) {
								anchorSub = sub;
								break;
							}
						}
						Vec3 spWorld = dev.ryanhcode.sable.Sable.HELPER.projectOutOfSubLevel(srcLevel, sp.position());
						Vector3d localPos = anchorSub.logicalPose().transformPositionInverse(new Vector3d(spWorld.x, spWorld.y, spWorld.z));
						Vec3 spRel = spWorld.subtract(srcOrigin);
						Vec3 spRotOffset = hasRot ? SolarSystem.rotate(rot, spRel) : spRel;
						Vec3 spVel = (hasRot ? SolarSystem.rotate(rot, sp.getDeltaMovement()) : sp.getDeltaMovement()).add(velOffsetPerTick);
						seated.add(new SeatedCrew(
							sp, root,
							spRotOffset,
							vehicleDstPos,
							spVel,
							anchorSub,
							localPos
						));
					}
				}
				continue;
			}
			boolean sticking = entity instanceof EntityMovementExtension ext && groupSet.contains(ext.sable$getTrackingSubLevel());
			if (!sticking && entity instanceof ServerPlayer && entity instanceof EntityMovementExtension ext
				&& ext.sable$getLastTrackingSubLevelID() != null && groupIds.contains(ext.sable$getLastTrackingSubLevelID())) {
				Vec3 pWorld = dev.ryanhcode.sable.Sable.HELPER.projectOutOfSubLevel(srcLevel, entity.position());
				for (AABB box : playerBoxes) {
					if (box.inflate(4.0).contains(pWorld)) {
						sticking = true;
						break;
					}
				}
			}
			if (!sticking && entity instanceof EntityStickExtension stick && stick.sable$getPlotPosition() != null) {
				BlockPos stickPos = BlockPos.containing(stick.sable$getPlotPosition());
				for (ServerSubLevel sub : group) {
					if (SableCommonLink.isInSubLevelPlot(srcLevel, stickPos, sub)) {
						sticking = true;
						break;
					}
				}
			}
			boolean insideBox = false;
			if (!sticking) {
				if (entity instanceof ServerPlayer) {
					Vec3 pWorld = dev.ryanhcode.sable.Sable.HELPER.projectOutOfSubLevel(srcLevel, entity.position());
					for (AABB box : playerBoxes) {
						if (box.contains(pWorld)) {
							insideBox = true;
							break;
						}
					}
				} else {
					AABB ebb = entity.getBoundingBox();
					for (AABB box : preBoxes) {
						if (box.intersects(ebb)) {
							insideBox = true;
							break;
						}
					}
				}
			}
			if (sticking || insideBox) {
				captured.add(entity);
				ServerSubLevel anchor = entity instanceof EntityMovementExtension ext && ext.sable$getTrackingSubLevel() instanceof ServerSubLevel s && groupSet.contains(s)
					? s
					: group.getFirst();
				if (entity instanceof ServerPlayer) {
					Vec3 pWorld = dev.ryanhcode.sable.Sable.HELPER.projectOutOfSubLevel(srcLevel, entity.position());
					Vec3 pRel = pWorld.subtract(srcOrigin);
					Vec3 dstPos = dstOrigin.add(hasRot ? SolarSystem.rotate(rot, pRel) : pRel);
					Vector3d lin = srcPipeline.getLinearVelocity(anchor, new Vector3d());
					if (hasRot) {
						rot.transform(lin);
					}
					Vec3 shipVel = new Vec3(lin.x / 20.0, lin.y / 20.0, lin.z / 20.0).add(velOffsetPerTick);
					Vector3d localPos = anchor.logicalPose().transformPositionInverse(new Vector3d(pWorld.x, pWorld.y, pWorld.z));
					standing.add(new StandingCrew(entity, dstPos, shipVel, anchor, localPos));
				} else {
					Vec3 eRel = entity.position().subtract(srcOrigin);
					Vec3 dstPos = SableCommonLink.isPlotPos(srcLevel, entity.blockPosition())
						? entity.position()
						: dstOrigin.add(hasRot ? SolarSystem.rotate(rot, eRel) : eRel);
					Vec3 eVel = (hasRot ? SolarSystem.rotate(rot, entity.getDeltaMovement()) : entity.getDeltaMovement()).add(velOffsetPerTick);
					standing.add(new StandingCrew(entity, dstPos, eVel, anchor, null));
				}
			}
		}

		List<SubLevelSnapshot> snapshots = new ArrayList<>(group.size());
		for (ServerSubLevel sub : group) {
			Pose3d oldPose = sub.logicalPose();
			Vec3 oldPos = new Vec3(oldPose.position().x(), oldPose.position().y(), oldPose.position().z());
			Vec3 relPos = oldPos.subtract(srcOrigin);
			Vec3 newPos = dstOrigin.add(hasRot ? SolarSystem.rotate(rot, relPos) : relPos);
			Pose3d newPose = new Pose3d(oldPose);
			newPose.position().set(newPos.x, newPos.y, newPos.z);
			if (hasRot) {
				newPose.orientation().set(new Quaterniond(rot).mul(oldPose.orientation()).normalize());
			}
			Vector3d linVel = srcPipeline.getLinearVelocity(sub, new Vector3d());
			Vector3d angVel = srcPipeline.getAngularVelocity(sub, new Vector3d());
			if (hasRot) {
				rot.transform(linVel);
				rot.transform(angVel);
			}
			linVel.add(velOffsetPerTick.x * 20.0, velOffsetPerTick.y * 20.0, velOffsetPerTick.z * 20.0);
			SubLevelData raw = SubLevelSerializer.toData(sub, List.of());
			net.minecraft.nbt.CompoundTag fullTag = raw.fullTag().copy();
			remapPlotSections(fullTag.getCompound("plot"), srcLevel, dstLevel);
			fullTag.put("pose", SableNBTUtils.writePose3d(newPose));
			fullTag.put("linear_velocity", SableNBTUtils.writeVector3d(linVel));
			fullTag.put("angular_velocity", SableNBTUtils.writeVector3d(angVel));
			SubLevelData movedData = new SubLevelData(raw.uuid(), raw.bounds(), newPose, raw.dependencies(), fullTag);
			snapshots.add(new SubLevelSnapshot(sub, movedData, newPose, linVel, angVel));
		}

		List<ConstraintSnapshot> internalConstraints = new ArrayList<>();
		synchronized (CONSTRAINTS) {
			List<ConstraintEdge> edges = CONSTRAINTS.get(srcPipeline);
			if (edges != null) {
				for (ConstraintEdge e : edges) {
					if (e.handle.isValid() && groupSet.contains(e.a) && groupSet.contains(e.b)) {
						internalConstraints.add(new ConstraintSnapshot(e.a, e.b, e.config));
					}
				}
			}
		}

		ServerSubLevelContainer dstContainer = ServerSubLevelContainer.getContainer(dstLevel);
		PhysicsPipeline dstPipeline = dstContainer.physicsSystem().getPipeline();
		LOGGER.info(
			"Transferring {} sublevel(s) from {} to {} (srcOrigin={}, dstOrigin={})",
			group.size(), srcLevel.dimension().location(), dstLevel.dimension().location(), srcOrigin, dstOrigin
		);

		// Clear any stale duplicate UUID in destination and verify target plot slots & source volumes before moving anyone.
		for (SubLevelSnapshot snap : snapshots) {
			if (snap.oldSub.getPlot().getBoundingBox().volume() <= 0) {
				LOGGER.error("Source sublevel {} has empty bounds; aborting transfer", snap.data.uuid());
				SpaceTransition.markCooldown(snap.oldSub.getUniqueId(), now);
				return;
			}
			dev.ryanhcode.sable.sublevel.SubLevel existing = dstContainer.getSubLevel(snap.data.uuid());
			if (existing != null) {
				dstContainer.removeSubLevel(existing, SubLevelRemovalReason.REMOVED);
			}
			net.minecraft.nbt.CompoundTag plotTag = snap.data.fullTag().getCompound("plot");
			int plotX = plotTag.getInt("plot_x");
			int plotZ = plotTag.getInt("plot_z");
			dev.ryanhcode.sable.sublevel.SubLevel occupant = dstContainer.getSubLevel(plotX, plotZ);
			if (occupant != null) {
				LOGGER.error(
					"Destination {} plot ({}, {}) is already occupied by {} while transferring {}; aborting transfer to preserve contraption",
					dstLevel.dimension().location(), plotX, plotZ, occupant.getUniqueId(), snap.data.uuid()
				);
				SpaceTransition.markCooldown(snap.oldSub.getUniqueId(), now);
				return;
			}
		}

		// 1. Signal seamless transition & teleport transferring players into dstLevel FIRST (Create-Cosmonautics order)
		//    so they are already in dstLevel before new sublevels & seats spawn and before old sublevels are removed.
		Map<StandingCrew, ServerPlayer> movedStandingPlayers = new IdentityHashMap<>();
		for (StandingCrew crew : standing) {
			if (crew.entity instanceof ServerPlayer sp && !sp.isRemoved()) {
				net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp, new CubeNetworking.SeamlessTransitionPayload(true));
				float[] look = hasRot ? SolarSystem.rotateLook(rot, sp.getYRot(), sp.getXRot()) : new float[] {sp.getYRot(), sp.getXRot()};
				Entity moved = SpaceTransition.teleportEntity(sp, dstLevel, crew.dstPos, crew.velocity, look[0], look[1], dstNow);
				if (moved instanceof ServerPlayer movedSp) {
					movedStandingPlayers.put(crew, movedSp);
				}
			}
		}
		Map<SeatedCrew, ServerPlayer> movedSeatedPlayers = new IdentityHashMap<>();
		for (SeatedCrew crew : seated) {
			ServerPlayer sp = crew.player;
			if (!sp.isRemoved()) {
				net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp, new CubeNetworking.SeamlessTransitionPayload(true));
				float[] look = hasRot ? SolarSystem.rotateLook(rot, sp.getYRot(), sp.getXRot()) : new float[] {sp.getYRot(), sp.getXRot()};
				sp.stopRiding();
				Entity moved = SpaceTransition.teleportEntity(sp, dstLevel, dstOrigin.add(crew.playerOffset), crew.velocity, look[0], look[1], dstNow);
				if (moved instanceof ServerPlayer movedSp) {
					movedSeatedPlayers.put(crew, movedSp);
				}
			}
		}

		// 2. Load destination sublevels and constraints now that transferring players are already in dstLevel.
		Map<ServerSubLevel, ServerSubLevel> remapped = new IdentityHashMap<>();
		List<ServerSubLevel> created = new ArrayList<>(snapshots.size());
		for (SubLevelSnapshot snap : snapshots) {
			ServerSubLevel newSub = SubLevelSerializer.fullyLoad(dstLevel, snap.data);
			if (newSub != null) {
				newSub.buildMassTracker();
				newSub.updateMergedMassData(0.05F);
			}
			if (newSub == null || newSub.getSelfMassTracker() == null || newSub.getSelfMassTracker().isInvalid()
				|| newSub.getPlot().getBoundingBox().volume() <= 0) {
				LOGGER.error(
					"Failed to load/validate sublevel {} in {} (newSub={}, massInvalid={}, volume={}); rolling back",
					snap.data.uuid(), dstLevel.dimension().location(), newSub != null,
					newSub != null && newSub.getSelfMassTracker() != null && newSub.getSelfMassTracker().isInvalid(),
					newSub != null ? newSub.getPlot().getBoundingBox().volume() : -1
				);
				if (newSub != null) {
					dstContainer.removeSubLevel(newSub, SubLevelRemovalReason.REMOVED);
				}
				for (ServerSubLevel rollback : created) {
					dstContainer.removeSubLevel(rollback, SubLevelRemovalReason.REMOVED);
				}
				SpaceTransition.markCooldown(snap.oldSub.getUniqueId(), now);
				return;
			}
			created.add(newSub);
			newSub.logicalPose().position().set(snap.pose.position());
			newSub.logicalPose().orientation().set(snap.pose.orientation());
			dstPipeline.teleport(newSub, snap.pose.position(), snap.pose.orientation());
			dstPipeline.resetVelocity(newSub);
			dstPipeline.addLinearAndAngularVelocity(newSub, snap.linVel, snap.angVel);
			newSub.latestLinearVelocity.set(snap.linVel);
			newSub.latestAngularVelocity.set(snap.angVel);
			newSub.updateLastPose();
			newSub.updateBoundingBox();
			newSub.forceUpdateGlobalBounds();
			SpaceTransition.markCooldown(newSub.getUniqueId(), dstNow);
			SpaceTransition.markCooldown(newSub.getUniqueId(), now);
			remapped.put(snap.oldSub, newSub);
		}

		for (ConstraintSnapshot cs : internalConstraints) {
			ServerSubLevel na = remapped.get(cs.a);
			ServerSubLevel nb = remapped.get(cs.b);
			if (na != null && nb != null) {
				dstPipeline.addConstraint(na, nb, cs.config);
			}
		}

		// 3. Teleport non-player standing entities and seated root vehicles (e.g. SeatEntity) into dstLevel.
		for (StandingCrew crew : standing) {
			if (!(crew.entity instanceof ServerPlayer) && !crew.entity.isRemoved()) {
				Vec3 savedPlotPos = crew.entity instanceof EntityStickExtension stick ? stick.sable$getPlotPosition() : null;
				boolean hasCubismPlot = crew.entity.getPersistentData().contains("CubismShipPlotPos");
				net.minecraft.nbt.CompoundTag savedCubismPlot = hasCubismPlot ? crew.entity.getPersistentData().getCompound("CubismShipPlotPos").copy() : null;
				Entity moved = SpaceTransition.teleportEntity(crew.entity, dstLevel, crew.dstPos, crew.velocity, dstNow);
				if (savedPlotPos != null && moved instanceof EntityStickExtension movedStick) {
					movedStick.sable$setPlotPosition(savedPlotPos);
				}
				if (savedCubismPlot != null) {
					moved.getPersistentData().put("CubismShipPlotPos", savedCubismPlot);
				}
			}
		}

		Map<Entity, Entity> movedVehicles = new IdentityHashMap<>();
		Map<Entity, Vec3> vehiclePlotPositions = new IdentityHashMap<>();
		for (SeatedCrew crew : seated) {
			Entity root = crew.rootVehicle;
			if (!movedVehicles.containsKey(root) && !root.isRemoved()) {
				Vec3 savedRootPlot = root instanceof EntityStickExtension stick ? stick.sable$getPlotPosition() : null;
				ChunkPos seatChunk = new ChunkPos(BlockPos.containing(crew.vehicleDstPos));
				dstLevel.getChunkSource().addRegionTicket(CubismMod.SEAM_TICKET, seatChunk, 0, seatChunk);
				dstLevel.getChunk(seatChunk.x, seatChunk.z);
				root.unRide();
				Entity movedRoot = SpaceTransition.teleportEntity(root, dstLevel, crew.vehicleDstPos, crew.velocity, dstNow);
				if (savedRootPlot != null && movedRoot instanceof EntityStickExtension movedStick) {
					movedStick.sable$setPlotPosition(savedRootPlot);
				}
				movedVehicles.put(root, movedRoot);
				if (savedRootPlot != null) {
					vehiclePlotPositions.put(root, savedRootPlot);
				}
			}
		}

		// 4. Strip transferred players from oldSub tracking BEFORE removing oldSub, because Sable's serverWidePlayerSink
		//    sends ClientboundStopTrackingSubLevelPacket globally by UUID without checking player dimension; otherwise
		//    StopTracking(plot) from srcLevel arrives after StartTracking(plot) in dstLevel and deletes the new ClientSubLevel.
		Set<UUID> transferredPlayerIds = new java.util.HashSet<>();
		for (ServerPlayer sp : movedStandingPlayers.values()) {
			transferredPlayerIds.add(sp.getUUID());
		}
		for (ServerPlayer sp : movedSeatedPlayers.values()) {
			transferredPlayerIds.add(sp.getUUID());
		}
		for (ServerSubLevel sub : group) {
			sub.getTrackingPlayers().removeAll(transferredPlayerIds);
			srcContainer.getHoldingChunkMap().queueDeletion(sub);
			srcContainer.removeSubLevel(sub, SubLevelRemovalReason.REMOVED);
		}
		srcContainer.getHoldingChunkMap().processChanges();

		// 5. NOW sync new sublevels to the players in dstLevel, after oldSub removal is completely done.
		dstContainer.trackingSystem().tick(dstContainer);

		// 6. Immediately mount seated players onto their warped seats & queue standing/mount sync safety nets.
		for (StandingCrew crew : standing) {
			ServerPlayer movedPlayer = movedStandingPlayers.get(crew);
			if (movedPlayer != null && !movedPlayer.isRemoved()) {
				ServerSubLevel dstSub = crew.anchorSub != null ? remapped.get(crew.anchorSub) : null;
				if (dstSub != null) {
					Vector3d lin = dstPipeline.getLinearVelocity(dstSub, new Vector3d());
					movedPlayer.setDeltaMovement(lin.x / 20.0, lin.y / 20.0, lin.z / 20.0);
					movedPlayer.fallDistance = 0.0F;
					if (movedPlayer instanceof EntityMovementExtension ext) {
						ext.sable$setTrackingSubLevel(dstSub);
						ext.sable$setLastTrackingSubLevelID(dstSub.getUniqueId());
					}
					if (crew.localPos != null) {
						Vector3d wp = dstSub.logicalPose().transformPosition(new Vector3d(crew.localPos));
						movedPlayer.connection.teleport(wp.x, wp.y, wp.z, 0.0F, 0.0F, java.util.EnumSet.of(RelativeMovement.X_ROT, RelativeMovement.Y_ROT));
						PENDING_STANDING.add(new PendingStandingSync(dstLevel, movedPlayer.getUUID(), dstSub.getUniqueId(), crew.localPos, 60));
					}
				}
			}
		}
		for (SeatedCrew crew : seated) {
			Entity movedRoot = movedVehicles.get(crew.rootVehicle);
			ServerPlayer movedPlayer = movedSeatedPlayers.get(crew);
			if (movedPlayer != null && !movedPlayer.isRemoved() && movedRoot != null && !movedRoot.isRemoved() && movedPlayer != movedRoot) {
				ServerSubLevel dstSub = remapped.get(crew.anchorSub);
				UUID dstSubId = dstSub != null ? dstSub.getUniqueId() : null;
				if (!movedRoot.getPassengers().isEmpty()) {
					movedRoot.ejectPassengers();
				}
				movedPlayer.startRiding(movedRoot, true);
				movedPlayer.connection.send(new ClientboundSetPassengersPacket(movedRoot));
				PENDING_MOUNTS.add(new PendingMount(
					dstLevel, movedPlayer.getUUID(), movedRoot.getUUID(), dstSubId, crew.localPos,
					movedRoot.getType(), crew.vehicleDstPos, vehiclePlotPositions.get(crew.rootVehicle), 60
				));
			}
		}

		ShipLinkSavedData linkData = ShipLinkSavedData.get(dstLevel.getServer());
		for (ServerSubLevel newSub : created) {
			if (linkData.getShip(newSub.getUniqueId()) != null) {
				Vector3d p = newSub.logicalPose().position();
				linkData.updateShipPosition(newSub.getUniqueId(), dstLevel.dimension(), p.x, p.y, p.z);
				linkData.syncLinkedPlayers(dstLevel.getServer(), newSub.getUniqueId());
			}
		}
		dstLevel.getServer().execute(() -> dstContainer.trackingSystem().tick(dstContainer));
		LOGGER.info(
			"Transferred {} sublevel(s) and {} standing / {} seated crew to {}",
			created.size(), standing.size(), seated.size(), dstLevel.dimension().location()
		);
	}

	/** Teleports a constraint-connected ship group, its crew, and stuck entities by {@code delta} within the same level. */
	public static void teleportGroupInDimension(
		ServerLevel level, ServerSubLevelContainer container, PhysicsPipeline pipeline, List<ServerSubLevel> group, Vec3 delta
	) {
		Set<ServerSubLevel> groupSet = Collections.newSetFromMap(new IdentityHashMap<>());
		groupSet.addAll(group);
		List<AABB> preBoxes = new ArrayList<>(group.size());
		List<AABB> playerBoxes = new ArrayList<>(group.size());
		Set<UUID> groupIds = new java.util.HashSet<>(group.size());
		for (ServerSubLevel sub : group) {
			groupIds.add(sub.getUniqueId());
			BoundingBox3dc bb = sub.boundingBox();
			AABB rawBox = new AABB(bb.minX(), bb.minY(), bb.minZ(), bb.maxX(), bb.maxY(), bb.maxZ());
			preBoxes.add(rawBox.inflate(3.0));
			playerBoxes.add(rawBox.inflate(10.0));
		}
		List<Entity> toMove = new ArrayList<>();
		for (Entity entity : level.getAllEntities()) {
			if (entity.isRemoved() || SableCommonLink.isPlotPos(level, entity.blockPosition())) {
				continue;
			}
			boolean onShip = entity instanceof EntityMovementExtension ext && groupSet.contains(ext.sable$getTrackingSubLevel());
			if (!onShip && entity.isPassenger()) {
				Entity root = entity.getRootVehicle();
				onShip = SableCommonLink.isPlotPos(level, root.blockPosition())
					|| (root instanceof EntityMovementExtension ext && groupSet.contains(ext.sable$getTrackingSubLevel()));
			}
			if (!onShip && entity instanceof EntityStickExtension stick && stick.sable$getPlotPosition() != null) {
				BlockPos stickPos = BlockPos.containing(stick.sable$getPlotPosition());
				for (ServerSubLevel sub : group) {
					if (SableCommonLink.isInSubLevelPlot(level, stickPos, sub)) {
						onShip = true;
						break;
					}
				}
			}
			if (!onShip) {
				AABB ebb = entity.getBoundingBox();
				for (AABB box : preBoxes) {
					if (box.intersects(ebb)) {
						onShip = true;
						break;
					}
				}
			}
			if (onShip) {
				toMove.add(entity);
			}
		}

		for (ServerSubLevel sub : group) {
			Pose3d pose = sub.logicalPose();
			pose.position().add(delta.x, delta.y, delta.z);
			pipeline.teleport(sub, pose.position(), pose.orientation());
			pipeline.resetVelocity(sub);
			sub.latestLinearVelocity.zero();
			sub.latestAngularVelocity.zero();
			sub.updateLastPose();
			sub.updateBoundingBox();
			sub.forceUpdateGlobalBounds();
		}
		for (Entity entity : toMove) {
			if (entity.isRemoved()) {
				continue;
			}
			entity.setDeltaMovement(Vec3.ZERO);
			entity.fallDistance = 0.0F;
			if (entity instanceof ServerPlayer sp) {
				sp.connection.teleport(
					sp.getX() + delta.x, sp.getY() + delta.y, sp.getZ() + delta.z,
					0.0F, 0.0F, java.util.EnumSet.of(RelativeMovement.X_ROT, RelativeMovement.Y_ROT)
				);
			} else if (!(entity instanceof EntityStickExtension stick && stick.sable$getPlotPosition() != null)) {
				entity.teleportTo(entity.getX() + delta.x, entity.getY() + delta.y, entity.getZ() + delta.z);
			}
		}
		container.trackingSystem().tick(container);
	}

	public static double SPACE_LINEAR_DAMPING = 0.45;
	public static double SPACE_ANGULAR_DAMPING = 1.60;
	private static final double SPACE_DEADZONE_SQ = 0.03 * 0.03;

	/**
	 * Adjusts Rapier's built-in -Y world gravity inside {@link dev.cubism.cube.CubeGravity}'s beveled edge zone
	 * (and weightless space) by applying {@code (dir - (0, -1, 0)) * g * dt}, and parallel-transports tangential
	 * velocity along {@code prevUp -> currUp} with centripetal chord compensation so vehicles wrap smoothly
	 * around beveled edges and 3-face corners at constant altitude.
	 */
	public static void applyPlanetaryGravity(
		ServerLevel level, ServerSubLevelContainer container, PhysicsPipeline pipeline, Vector3dc worldGravity, double dt
	) {
		double mag = worldGravity.length();
		if (mag <= 0.0 || dt <= 0.0) {
			return;
		}
		if (dev.cubism.space.PlanetRegistry.isSpace(level)) {
			double linFactor = 1.0 - Math.exp(-SPACE_LINEAR_DAMPING * dt);
			double angFactor = 1.0 - Math.exp(-SPACE_ANGULAR_DAMPING * dt);
			Vector3d lin = new Vector3d();
			Vector3d ang = new Vector3d();
			Vector3d dampLin = new Vector3d();
			Vector3d dampAng = new Vector3d();
			for (ServerSubLevel subLevel : container.getAllSubLevels()) {
				if (subLevel.isRemoved()) {
					continue;
				}
				MassData massData = subLevel.getMassTracker();
				if (massData != null && !massData.isInvalid() && massData.getMass() > 0.0) {
					pipeline.getLinearVelocity(subLevel, lin);
					pipeline.getAngularVelocity(subLevel, ang);
					if (lin.lengthSquared() < SPACE_DEADZONE_SQ) {
						dampLin.set(-lin.x, -lin.y + mag * dt, -lin.z);
					} else {
						dampLin.set(-lin.x * linFactor, -lin.y * linFactor + mag * dt, -lin.z * linFactor);
					}
					if (ang.lengthSquared() < SPACE_DEADZONE_SQ) {
						dampAng.set(-ang.x, -ang.y, -ang.z);
					} else {
						dampAng.set(-ang.x * angFactor, -ang.y * angFactor, -ang.z * angFactor);
					}
					// Gentle solar-wind repulsion if a ship drifts inside the Sun's inner corona.
					Vector3d shipPos = subLevel.logicalPose().position();
					double sx = shipPos.x - SolarSystem.SUN_CENTER.x;
					double sy = shipPos.y - SolarSystem.SUN_CENTER.y;
					double sz = shipPos.z - SolarSystem.SUN_CENTER.z;
					double sunDist = Math.sqrt(sx * sx + sy * sy + sz * sz);
					if (sunDist < SolarSystem.SUN_PUSH_RADIUS) {
						double invD = sunDist > 1.0E-3 ? 1.0 / sunDist : 0.0;
						double push = (14.0 + 48.0 * Mth.clamp((SolarSystem.SUN_PUSH_RADIUS - sunDist) / 120.0, 0.0, 1.0)) * dt;
						dampLin.add(
							invD > 0.0 ? sx * invD * push : push,
							invD > 0.0 ? sy * invD * push : 0.0,
							invD > 0.0 ? sz * invD * push : 0.0
						);
					}
					pipeline.addLinearAndAngularVelocity(subLevel, dampLin, dampAng);
				}
			}
			return;
		}
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return;
		}
		dev.cubism.space.PlanetRegistry.PlanetEntry planetEntry = dev.cubism.space.PlanetRegistry.byDimension(level.dimension(), false);
		double gMult = planetEntry != null ? planetEntry.gravityMultiplier() : 1.0;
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
			deltaV.set(dir.x * scale * gMult, (dir.y * gMult + 1.0) * scale, dir.z * scale * gMult);
			if (deltaV.lengthSquared() > 1.0E-12) {
				pipeline.addLinearAndAngularVelocity(subLevel, deltaV, deltaOmega.zero());
			}
		}
	}

	/** Tight edge/corner turn radius for contraptions so faces stay straight -Y almost all the way to the seam. */
	private static final double CONTRAPTION_TURN_RADIUS = 6.0;

	/** Planetary gravity vector (full strength up to build limit, fading smoothly to 0 at exosphere), or null when weightless. */
	public static @Nullable Vec3 planetaryGravityDirection(SeamLayout layout, double x, double y, double z) {
		int bx = Mth.floor(x);
		int bz = Mth.floor(z);
		if (layout.inSpace(bx, bz)) {
			return contraptionSpacePull(layout, layout.cubeOffset(SeamLayout.SPACE, x, y, z));
		}
		int region = layout.hasSpace() ? layout.regionAt(bx, bz) : -1;
		if (region >= 0) {
			Vec3 p = layout.cubeOffset(region, x, y, z);
			if (Math.max(Math.abs(p.x), Math.max(Math.abs(p.y), Math.abs(p.z))) > layout.stratosphereTop()) {
				Vec3 pull = contraptionSpacePull(layout, p);
				if (pull == null) {
					return null;
				}
				int[] m = layout.rotation(region);
				return new Vec3(
					m[0] * pull.x + m[3] * pull.y + m[6] * pull.z,
					m[1] * pull.x + m[4] * pull.y + m[7] * pull.z,
					m[2] * pull.x + m[5] * pull.y + m[8] * pull.z
				);
			}
		}
		Vec3 pull = layout.gravity.airGravity(x, y, z, CONTRAPTION_TURN_RADIUS);
		return pull != null ? pull : new Vec3(0.0, -1.0, 0.0);
	}

	private static @Nullable Vec3 contraptionSpacePull(SeamLayout layout, Vec3 p) {
		Vec3 pull = layout.gravity.spacePull(p.x, p.y, p.z, CONTRAPTION_TURN_RADIUS);
		if (pull == null) {
			return null;
		}
		double top = layout.stratosphereTop();
		double level = Math.max(Math.abs(p.x), Math.max(Math.abs(p.y), Math.abs(p.z)));
		if (level <= top) {
			return pull;
		}
		double end = layout.gravity.exosphereRadius() + CubeGravity.EXOSPHERE_FADE;
		if (end <= top) {
			return pull;
		}
		double t = Mth.clamp((level - top) / (end - top), 0.0, 1.0);
		double fade = 1.0 - t * t * (3.0 - 2.0 * t);
		if (fade <= 0.0) {
			return null;
		}
		double len = pull.length();
		return len < 1.0E-12 ? null : pull.scale(fade / len);
	}

	/** Linear speed (blocks/sec) of the Sable sub-level containing {@code pos}, or 0 if not on a sub-level. */
	public static double getContainingSubLevelSpeed(net.minecraft.world.level.Level level, BlockPos pos) {
		if (dev.ryanhcode.sable.Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel sub) {
			return sub.latestLinearVelocity.length();
		}
		return 0.0;
	}
}
