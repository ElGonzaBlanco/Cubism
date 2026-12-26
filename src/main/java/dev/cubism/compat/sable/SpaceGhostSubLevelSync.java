package dev.cubism.compat.sable;

import dev.cubism.cube.SeamLayout;
import dev.cubism.network.CubeNetworking;
import dev.cubism.space.PlanetRegistry;
import dev.cubism.space.SolarSystem;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3dc;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Live-syncs the closest planet's local {@link SeamLayout#SPACE} contraptions to players in {@code cubism:space}
 * so ships parked near the orbital border remain visible across dimensions.
 */
public final class SpaceGhostSubLevelSync {
	private static final Map<UUID, Set<UUID>> SYNCED_PER_PLAYER = new HashMap<>();

	private SpaceGhostSubLevelSync() {}

	public static void clear() {
		SYNCED_PER_PLAYER.clear();
	}

	public static void tick(ServerLevel spaceLevel) {
		if (!PlanetRegistry.isSpace(spaceLevel)) {
			return;
		}
		long now = spaceLevel.getGameTime();
		double worldTicks = SolarSystem.worldTicks(spaceLevel);
		Set<UUID> activePlayers = new HashSet<>();
		for (ServerPlayer player : spaceLevel.players()) {
			activePlayers.add(player.getUUID());
			PlanetRegistry.PlanetEntry closest = PlanetRegistry.closest(player.getX(), player.getY(), player.getZ(), worldTicks, false);
			if (closest == null) {
				continue;
			}
			ServerLevel planetLevel = spaceLevel.getServer().getLevel(closest.dimension());
			SeamLayout planetLayout = planetLevel == null ? null : SeamLayout.of(planetLevel);
			if (planetLevel == null || planetLayout == null || !planetLayout.hasSpace()) {
				continue;
			}
			Vec3 planetPos = closest.positionAt(worldTicks);
			Quaterniond planetQuat = closest.quaternionAt(worldTicks);

			Set<UUID> synced = SYNCED_PER_PLAYER.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>());
			Set<UUID> current = new HashSet<>();
			ServerSubLevelContainer container = ServerSubLevelContainer.getContainer(planetLevel);
			for (ServerSubLevel sub : container.getAllSubLevels()) {
				if (sub.isRemoved()) {
					continue;
				}
				Pose3d pose = sub.logicalPose();
				Vector3dc p = pose.position();
				if (!planetLayout.inSpace(Mth.floor(p.x()), Mth.floor(p.z()))) {
					continue;
				}
				UUID id = sub.getUniqueId();
				current.add(id);
				Vec3 localOffset = planetLayout.cubeOffset(SeamLayout.SPACE, p.x(), p.y(), p.z());
				Vec3 spacePos = planetPos.add(SolarSystem.rotate(planetQuat, localOffset));
				Quaterniond q = new Quaterniond(planetQuat).mul(pose.orientation()).normalize();
				if (!synced.contains(id)) {
					int[] packed = packBlocks(planetLevel, sub);
					PacketDistributor.sendToPlayer(player, new CubeNetworking.SpaceGhostSyncPayload(
						id, spacePos.x, spacePos.y, spacePos.z,
						(float) q.x(), (float) q.y(), (float) q.z(), (float) q.w(),
						packed
					));
					synced.add(id);
				} else if ((now & 1L) == 0L) {
					PacketDistributor.sendToPlayer(player, new CubeNetworking.SpaceGhostPosePayload(
						id, spacePos.x, spacePos.y, spacePos.z,
						(float) q.x(), (float) q.y(), (float) q.z(), (float) q.w()
					));
				}
			}

			synced.removeIf(oldId -> {
				if (!current.contains(oldId)) {
					PacketDistributor.sendToPlayer(player, new CubeNetworking.SpaceGhostRemovePayload(oldId));
					return true;
				}
				return false;
			});
		}
		SYNCED_PER_PLAYER.keySet().retainAll(activePlayers);
	}

	private static int[] packBlocks(ServerLevel level, ServerSubLevel sub) {
		ServerLevelPlot plot = sub.getPlot();
		BoundingBox3ic bb = plot.getBoundingBox();
		BlockPos center = plot.getCenterBlock();
		IntArrayList out = new IntArrayList();
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		for (int x = bb.minX(); x <= bb.maxX(); x++) {
			for (int y = bb.minY(); y <= bb.maxY(); y++) {
				for (int z = bb.minZ(); z <= bb.maxZ(); z++) {
					cursor.set(x, y, z);
					BlockState state = level.getBlockState(cursor);
					if (!state.isAir()) {
						out.add(x - center.getX());
						out.add(y - center.getY());
						out.add(z - center.getZ());
						out.add(Block.getId(state));
					}
				}
			}
		}
		return out.toIntArray();
	}
}
