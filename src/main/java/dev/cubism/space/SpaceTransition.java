package dev.cubism.space;

import dev.cubism.CubismMod;
import dev.cubism.compat.sable.SableCommonLink;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles orbital border hysteresis transitions between each Planet's local {@link SeamLayout#SPACE}
 * and {@code cubism:space} for standalone players and contraption assemblies.
 */
public final class SpaceTransition {
	private static final long COOLDOWN_TICKS = 20L;
	public static final double WARNING_BAND = 50.0;
	private static final Map<UUID, Long> COOLDOWN_UNTIL = new ConcurrentHashMap<>();

	private SpaceTransition() {}

	public static boolean isOnCooldown(UUID id, long gameTime) {
		Long until = COOLDOWN_UNTIL.get(id);
		return until != null && gameTime < until;
	}

	public static void markCooldown(UUID id, long gameTime) {
		COOLDOWN_UNTIL.put(id, gameTime + COOLDOWN_TICKS);
	}

	public static void clear() {
		COOLDOWN_UNTIL.clear();
	}

	/** Storage origin of a planet's cube center in its local {@link SeamLayout#SPACE} region. */
	public static Vec3 localSpaceOrigin(SeamLayout layout) {
		return new Vec3(SeamLayout.SPACE_X + 0.5, layout.centerY + 0.5, 0.5);
	}

	/** Checks standalone (unmounted / non-contraption) players for orbital border crossings. */
	public static void tick(ServerLevel level) {
		long now = level.getGameTime();
		if (PlanetRegistry.isSpace(level)) {
			List<ServerPlayer> players = new ArrayList<>(level.players());
			for (ServerPlayer player : players) {
				if (player.isPassenger() || isOnCooldown(player.getUUID(), now)) {
					continue;
				}
				if (CubismMod.SABLE && SableCommonLink.isTrackingSubLevel(player)) {
					continue;
				}
				PlanetRegistry.PlanetEntry closest = PlanetRegistry.closest(player.getX(), player.getY(), player.getZ(), false);
				if (closest == null) {
					continue;
				}
				Vec3 offset = player.position().subtract(closest.center());
				if (offset.length() <= closest.entryRadius()) {
					ServerLevel dst = level.getServer().getLevel(closest.dimension());
					SeamLayout dstLayout = dst == null ? null : SeamLayout.of(dst);
					if (dst != null && dstLayout != null) {
						Vec3 targetPos = localSpaceOrigin(dstLayout).add(offset);
						net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new dev.cubism.network.CubeNetworking.SeamlessTransitionPayload(true));
						teleportEntity(player, dst, targetPos, player.getDeltaMovement(), now);
					}
				}
			}
			return;
		}

		SeamLayout layout = SeamLayout.of(level);
		if (layout == null || !layout.hasSpace()) {
			return;
		}
		PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), false);
		if (planet == null) {
			return;
		}
		ServerLevel spaceLevel = level.getServer().getLevel(CubismMod.SPACE_DIMENSION);
		if (spaceLevel == null) {
			return;
		}
		List<ServerPlayer> players = new ArrayList<>(level.players());
		for (ServerPlayer player : players) {
			if (player.isPassenger() || isOnCooldown(player.getUUID(), now)) {
				continue;
			}
			if (CubismMod.SABLE && SableCommonLink.isTrackingSubLevel(player)) {
				continue;
			}
			if (!layout.inSpace(Mth.floor(player.getX()), Mth.floor(player.getZ()))) {
				continue;
			}
			Vec3 offset = layout.cubeOffset(SeamLayout.SPACE, player.getX(), player.getY(), player.getZ());
			if (offset.length() >= planet.exitRadius()) {
				Vec3 targetPos = planet.center().add(offset);
				net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new dev.cubism.network.CubeNetworking.SeamlessTransitionPayload(true));
				teleportEntity(player, spaceLevel, targetPos, player.getDeltaMovement(), now);
			}
		}
	}

	/** Transfers an entity across dimensions preserving its velocity and orientation. */
	public static Entity teleportEntity(Entity entity, ServerLevel dst, Vec3 dstPos, Vec3 velocity, long gameTime) {
		markCooldown(entity.getUUID(), gameTime);
		DimensionTransition transition = new DimensionTransition(
			dst, dstPos, velocity, entity.getYRot(), entity.getXRot(), DimensionTransition.DO_NOTHING
		);
		Entity moved = entity.changeDimension(transition);
		if (moved != null) {
			moved.setDeltaMovement(velocity);
			moved.fallDistance = 0.0F;
			markCooldown(moved.getUUID(), gameTime);
		}
		return moved != null ? moved : entity;
	}
}
