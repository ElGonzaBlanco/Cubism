package dev.cubism.space;

import dev.cubism.CubismMod;
import dev.cubism.compat.sable.SableCommonLink;
import dev.cubism.cube.SeamLayout;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles orbital border hysteresis transitions between each Planet's local {@link SeamLayout#SPACE}
 * and {@code cubism:space} for standalone players and contraption assemblies, accounting for each
 * planet's live orbital position and axial spin so entry/exit always matches the visual face.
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

	/** Checks standalone (unmounted / non-contraption) players for orbital border crossings and solar corona repulsion. */
	public static void tick(ServerLevel level) {
		long now = level.getGameTime();
		double worldTicks = SolarSystem.worldTicks(level);
		if (PlanetRegistry.isSpace(level)) {
			List<ServerPlayer> players = new ArrayList<>(level.players());
			for (ServerPlayer player : players) {
				if (player.isPassenger() || isOnCooldown(player.getUUID(), now)) {
					continue;
				}
				if (CubismMod.SABLE && SableCommonLink.isAboardSubLevel(player)) {
					continue;
				}
				// Gentle solar-wind repulsion so standalone players cannot clip inside the central Sun mesh.
				Vec3 fromSun = player.position().subtract(SolarSystem.SUN_CENTER);
				double sunDist = fromSun.length();
				if (sunDist < SolarSystem.SUN_PUSH_RADIUS && !player.isSpectator()) {
					Vec3 outward = sunDist > 1.0E-3 ? fromSun.scale(1.0 / sunDist) : new Vec3(1.0, 0.0, 0.0);
					double push = 0.28 + 0.9 * Mth.clamp((SolarSystem.SUN_PUSH_RADIUS - sunDist) / 120.0, 0.0, 1.0);
					player.setDeltaMovement(player.getDeltaMovement().add(outward.scale(push)));
					player.hurtMarked = true;
				}

				PlanetRegistry.PlanetEntry closest = PlanetRegistry.closest(player.getX(), player.getY(), player.getZ(), worldTicks, false);
				if (closest == null) {
					continue;
				}
				Vec3 planetPos = closest.positionAt(worldTicks);
				Vec3 spaceOffset = player.position().subtract(planetPos);
				if (spaceOffset.length() <= closest.entryRadius()) {
					ServerLevel dst = level.getServer().getLevel(closest.dimension());
					SeamLayout dstLayout = dst == null ? null : SeamLayout.of(dst);
					if (dst != null && dstLayout != null) {
						Quaterniond qToPlanet = closest.quaternionAt(worldTicks).conjugate();
						Vec3 localOffset = SolarSystem.rotate(qToPlanet, spaceOffset);
						Vec3 targetPos = localSpaceOrigin(dstLayout).add(localOffset);
						Vec3 relVel = player.getDeltaMovement().subtract(closest.orbitalVelocityPerTick(worldTicks));
						Vec3 targetVel = SolarSystem.rotate(qToPlanet, relVel);
						float[] look = SolarSystem.rotateLook(qToPlanet, player.getYRot(), player.getXRot());
						net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new dev.cubism.network.CubeNetworking.SeamlessTransitionPayload(true));
						teleportEntity(player, dst, targetPos, targetVel, look[0], look[1], now);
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
			if (CubismMod.SABLE && SableCommonLink.isAboardSubLevel(player)) {
				continue;
			}
			if (!layout.inSpace(Mth.floor(player.getX()), Mth.floor(player.getZ()))) {
				continue;
			}
			Vec3 localOffset = layout.cubeOffset(SeamLayout.SPACE, player.getX(), player.getY(), player.getZ());
			if (localOffset.length() >= planet.exitRadius()) {
				Vec3 planetPos = planet.positionAt(worldTicks);
				Quaterniond qToSpace = planet.quaternionAt(worldTicks);
				Vec3 targetPos = planetPos.add(SolarSystem.rotate(qToSpace, localOffset));
				Vec3 targetVel = SolarSystem.rotate(qToSpace, player.getDeltaMovement()).add(planet.orbitalVelocityPerTick(worldTicks));
				float[] look = SolarSystem.rotateLook(qToSpace, player.getYRot(), player.getXRot());
				net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new dev.cubism.network.CubeNetworking.SeamlessTransitionPayload(true));
				teleportEntity(player, spaceLevel, targetPos, targetVel, look[0], look[1], now);
			}
		}
	}

	/** Transfers an entity across dimensions preserving its velocity and orientation. */
	public static Entity teleportEntity(Entity entity, ServerLevel dst, Vec3 dstPos, Vec3 velocity, long gameTime) {
		return teleportEntity(entity, dst, dstPos, velocity, entity.getYRot(), entity.getXRot(), gameTime);
	}

	/** Transfers an entity across dimensions with an explicit target velocity and look orientation. */
	public static Entity teleportEntity(
		Entity entity, ServerLevel dst, Vec3 dstPos, Vec3 velocity, float yRot, float xRot, long gameTime
	) {
		markCooldown(entity.getUUID(), gameTime);
		DimensionTransition transition = new DimensionTransition(
			dst, dstPos, velocity, yRot, xRot, DimensionTransition.DO_NOTHING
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
