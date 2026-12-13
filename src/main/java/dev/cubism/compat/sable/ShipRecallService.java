package dev.cubism.compat.sable;

import dev.cubism.CubismMod;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.HoldingSubLevel;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunkMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Recalls a linked Sable ship (loaded or unloaded, same-dimension or cross-dimension) to guaranteed open sky
 * above an Overworld Ship Recall Pad.
 */
public final class ShipRecallService {
	private record PendingRecall(
		ServerLevel overworld, BlockPos padPos, UUID subLevelId, UUID requesterId,
		ServerLevel srcLevel, ChunkPos ticketChunk, int ticksLeft
	) {}

	private record PendingTicketRelease(ServerLevel level, ChunkPos chunkPos, int ticksLeft) {}

	private static final List<PendingRecall> PENDING_RECALLS = new ArrayList<>();
	private static final List<PendingTicketRelease> PENDING_RELEASES = new ArrayList<>();
	private static final java.util.Map<UUID, Long> RECALL_COOLDOWN_UNTIL = new java.util.HashMap<>();
	private static final long RECALL_COOLDOWN_TICKS = 200L;

	private ShipRecallService() {}

	public static void clear() {
		PENDING_RECALLS.clear();
		PENDING_RELEASES.clear();
		RECALL_COOLDOWN_UNTIL.clear();
	}

	public static boolean tryRecallFromPad(ServerLevel overworld, BlockPos padPos, ServerPlayer requester) {
		MinecraftServer server = overworld.getServer();
		UUID subId = ShipLinkSavedData.get(server).getLinkedShipId(requester.getUUID());
		if (subId == null) {
			requester.displayClientMessage(Component.translatable("message.cubism.recall_no_ship"), true);
			return false;
		}
		long now = overworld.getGameTime();
		Long until = RECALL_COOLDOWN_UNTIL.get(subId);
		if (until != null && now < until) {
			int secs = (int) Math.ceil((until - now) / 20.0);
			requester.displayClientMessage(Component.translatable("message.cubism.recall_cooldown", secs), true);
			return false;
		}
		RECALL_COOLDOWN_UNTIL.put(subId, now + RECALL_COOLDOWN_TICKS);
		recallShip(server, overworld, padPos, subId, requester);
		return true;
	}

	public static void tick(ServerLevel level) {
		for (int i = PENDING_RELEASES.size() - 1; i >= 0; i--) {
			PendingTicketRelease rel = PENDING_RELEASES.get(i);
			if (rel.level() != level) {
				continue;
			}
			if (rel.ticksLeft() > 0) {
				PENDING_RELEASES.set(i, new PendingTicketRelease(rel.level(), rel.chunkPos(), rel.ticksLeft() - 1));
			} else {
				for (int dx = -2; dx <= 2; dx++) {
					for (int dz = -2; dz <= 2; dz++) {
						ChunkPos cp = new ChunkPos(rel.chunkPos().x + dx, rel.chunkPos().z + dz);
						level.getChunkSource().removeRegionTicket(CubismMod.SEAM_TICKET, cp, 2, cp);
					}
				}
				PENDING_RELEASES.remove(i);
			}
		}

		if (level != level.getServer().overworld() || PENDING_RECALLS.isEmpty()) {
			return;
		}
		for (int i = PENDING_RECALLS.size() - 1; i >= 0; i--) {
			PendingRecall pr = PENDING_RECALLS.get(i);
			ServerSubLevel sub = ensureSubLevelLoaded(pr.srcLevel(), pr.subLevelId(), pr.ticketChunk().x, pr.ticketChunk().z, false);
			ServerPlayer requester = level.getServer().getPlayerList().getPlayer(pr.requesterId());
			if (sub != null && pr.ticksLeft() <= 37 && areShipChunksEntityTicking(pr.srcLevel(), pr.ticketChunk())) {
				PENDING_RECALLS.remove(i);
				executeRecall(level.getServer(), pr.overworld(), pr.padPos(), pr.srcLevel(), sub, requester);
				PENDING_RELEASES.add(new PendingTicketRelease(pr.srcLevel(), pr.ticketChunk(), 1));
			} else if (sub != null && pr.ticksLeft() <= 0) {
				PENDING_RECALLS.remove(i);
				executeRecall(level.getServer(), pr.overworld(), pr.padPos(), pr.srcLevel(), sub, requester);
				PENDING_RELEASES.add(new PendingTicketRelease(pr.srcLevel(), pr.ticketChunk(), 1));
			} else if (pr.ticksLeft() <= 0) {
				PENDING_RECALLS.remove(i);
				PENDING_RELEASES.add(new PendingTicketRelease(pr.srcLevel(), pr.ticketChunk(), 1));
				if (requester != null) {
					requester.displayClientMessage(Component.translatable("message.cubism.recall_not_found"), true);
				}
			} else {
				PENDING_RECALLS.set(i, new PendingRecall(
					pr.overworld(), pr.padPos(), pr.subLevelId(), pr.requesterId(), pr.srcLevel(), pr.ticketChunk(), pr.ticksLeft() - 1
				));
			}
		}
	}

	public static void recallShip(
		MinecraftServer server, ServerLevel overworld, BlockPos padPos, UUID subLevelId, ServerPlayer requester
	) {
		ShipLinkSavedData data = ShipLinkSavedData.get(server);
		ShipLinkSavedData.ShipRecord rec = data.getShip(subLevelId);
		if (rec == null) {
			requester.displayClientMessage(Component.translatable("message.cubism.recall_no_ship"), true);
			return;
		}
		ServerLevel srcLevel = server.getLevel(rec.dimension());
		if (srcLevel == null) {
			requester.displayClientMessage(Component.translatable("message.cubism.recall_not_found"), true);
			return;
		}
		ChunkPos cp = new ChunkPos(rec.chunkX(), rec.chunkZ());
		boolean wasLoaded = ServerSubLevelContainer.getContainer(srcLevel).getSubLevel(subLevelId) != null;
		boolean entitiesTicking = areShipChunksEntityTicking(srcLevel, cp);
		ServerSubLevel sub = ensureSubLevelLoaded(srcLevel, subLevelId, rec.chunkX(), rec.chunkZ(), !wasLoaded || !entitiesTicking);
		if (sub == null || !entitiesTicking) {
			PENDING_RECALLS.add(new PendingRecall(overworld, padPos.immutable(), subLevelId, requester.getUUID(), srcLevel, cp, 40));
			requester.displayClientMessage(Component.translatable("message.cubism.recall_loading"), true);
			return;
		}
		executeRecall(server, overworld, padPos, srcLevel, sub, requester);
	}

	private static boolean areShipChunksEntityTicking(ServerLevel level, ChunkPos center) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				ChunkPos cp = new ChunkPos(center.x + dx, center.z + dz);
				if (!level.isPositionEntityTicking(cp.getMiddleBlockPosition(0)) || !level.areEntitiesLoaded(cp.toLong())) {
					return false;
				}
			}
		}
		return true;
	}

	public static @Nullable ServerSubLevel ensureSubLevelLoaded(
		ServerLevel level, UUID subLevelId, int chunkX, int chunkZ, boolean addTempTicket
	) {
		ServerSubLevelContainer container = ServerSubLevelContainer.getContainer(level);
		if (container.getSubLevel(subLevelId) instanceof ServerSubLevel loaded && !loaded.isRemoved()) {
			if (addTempTicket) {
				for (int dx = -2; dx <= 2; dx++) {
					for (int dz = -2; dz <= 2; dz++) {
						ChunkPos cp = new ChunkPos(chunkX + dx, chunkZ + dz);
						level.getChunkSource().addRegionTicket(CubismMod.SEAM_TICKET, cp, 2, cp);
					}
				}
			}
			return loaded;
		}
		ChunkPos cp = new ChunkPos(chunkX, chunkZ);
		if (addTempTicket) {
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					ChunkPos ticketCp = new ChunkPos(chunkX + dx, chunkZ + dz);
					level.getChunkSource().addRegionTicket(CubismMod.SEAM_TICKET, ticketCp, 2, ticketCp);
				}
			}
		}
		SubLevelHoldingChunkMap holdingMap = container.getHoldingChunkMap();
		HoldingSubLevel holding = holdingMap.getHoldingSubLevel(subLevelId);
		if (holding != null && holding.pointer() != null) {
			holdingMap.updateChunkStatus(holding.pointer().chunkPos(), true);
			holdingMap.processChanges();
		} else {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					holdingMap.updateChunkStatus(new ChunkPos(chunkX + dx, chunkZ + dz), true);
				}
			}
			holdingMap.processChanges();
			holding = holdingMap.getHoldingSubLevel(subLevelId);
			if (holding != null && holding.pointer() != null && container.getSubLevel(subLevelId) == null) {
				holdingMap.updateChunkStatus(holding.pointer().chunkPos(), true);
				holdingMap.processChanges();
			}
		}
		if (container.getSubLevel(subLevelId) == null && holding != null) {
			holdingMap.loadHoldingSubLevel(holding);
		}
		return container.getSubLevel(subLevelId) instanceof ServerSubLevel loaded && !loaded.isRemoved() ? loaded : null;
	}

	private static void executeRecall(
		MinecraftServer server, ServerLevel overworld, BlockPos padPos,
		ServerLevel srcLevel, ServerSubLevel anchor, @Nullable ServerPlayer requester
	) {
		ServerSubLevelContainer srcContainer = ServerSubLevelContainer.getContainer(srcLevel);
		PhysicsPipeline srcPipeline = srcContainer.physicsSystem().getPipeline();
		List<ServerSubLevel> group = SeamSubLevels.connectedGroupOf(srcPipeline, srcContainer, anchor);

		double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
		double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
		for (ServerSubLevel s : group) {
			BoundingBox3dc bb = s.boundingBox();
			minX = Math.min(minX, bb.minX());
			minY = Math.min(minY, bb.minY());
			minZ = Math.min(minZ, bb.minZ());
			maxX = Math.max(maxX, bb.maxX());
			maxY = Math.max(maxY, bb.maxY());
			maxZ = Math.max(maxZ, bb.maxZ());
			srcPipeline.resetVelocity(s);
			s.latestLinearVelocity.zero();
			s.latestAngularVelocity.zero();
		}
		double totalHalfHeight = Math.max(1.0, (maxY - minY) * 0.5);
		int halfW = Mth.clamp((int) Math.ceil(Math.max(maxX - minX, maxZ - minZ) * 0.5), 2, 32);

		int highestTerrainY = padPos.getY();
		for (int dx = -halfW; dx <= halfW; dx += 2) {
			for (int dz = -halfW; dz <= halfW; dz += 2) {
				int y = overworld.getHeight(Heightmap.Types.MOTION_BLOCKING, padPos.getX() + dx, padPos.getZ() + dz);
				if (y > highestTerrainY) {
					highestTerrainY = y;
				}
			}
		}
		double targetY = Math.min(
			overworld.getMaxBuildHeight() - totalHalfHeight - 8.0,
			Math.max(padPos.getY(), highestTerrainY) + 10.0 + totalHalfHeight
		);
		Vec3 targetPos = new Vec3(padPos.getX() + 0.5, targetY, padPos.getZ() + 0.5);
		Vec3 groupAnchor = SeamSubLevels.groupAnchor(group);

		if (srcLevel == overworld) {
			SeamSubLevels.teleportGroupInDimension(overworld, srcContainer, srcPipeline, group, targetPos.subtract(groupAnchor));
		} else {
			SeamSubLevels.transferAssemblyToDimension(srcLevel, srcContainer, srcPipeline, overworld, group, groupAnchor, targetPos);
		}

		ShipLinkSavedData data = ShipLinkSavedData.get(server);
		ServerSubLevelContainer dstContainer = ServerSubLevelContainer.getContainer(overworld);
		for (ServerSubLevel s : group) {
			if (dstContainer.getSubLevel(s.getUniqueId()) instanceof ServerSubLevel dstSub) {
				Vector3d p = dstSub.logicalPose().position();
				data.updateShipPosition(dstSub.getUniqueId(), Level.OVERWORLD, p.x, p.y, p.z);
				data.syncLinkedPlayers(server, dstSub.getUniqueId());
			}
		}

		overworld.playSound(null, padPos, SoundEvents.ENDERMAN_TELEPORT, SoundSource.BLOCKS, 1.0F, 0.9F);
		if (requester != null) {
			requester.displayClientMessage(Component.translatable("message.cubism.recall_success"), true);
		}
	}
}
