package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SeamSubLevels;
import dev.cubism.compat.sable.ShipLinkSavedData;
import dev.cubism.compat.sable.ShipRecallService;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.mixinterface.respawn_point.ServerPlayerRespawnExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Tracks ship bed respawns in {@link ShipLinkSavedData} so cross-dimension ship moves and broken beds
 * resolve reliably without stranding or crashing the respawning player.
 */
@Mixin(value = ServerPlayer.class, priority = 1100)
public abstract class ShipBedRespawnMixin {
	private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("cubism");

	@WrapMethod(method = "setRespawnPosition")
	private void cubism$trackShipBedRespawn(
		ResourceKey<Level> dimension, @Nullable BlockPos pos, float angle, boolean forced, boolean sendMessage,
		Operation<Void> original
	) {
		ServerPlayer self = (ServerPlayer) (Object) this;
		ServerLevel targetLevel = self.server.getLevel(dimension);
		ShipLinkSavedData data = ShipLinkSavedData.get(self.server);
		if (pos != null && targetLevel != null && Sable.HELPER.getContaining(targetLevel, pos) instanceof ServerSubLevel sub) {
			data.setPlayerBed(self.getUUID(), sub.getUniqueId(), pos);
			data.ensureShip(sub, targetLevel);
		} else {
			data.clearPlayerBed(self.getUUID());
		}
		original.call(dimension, pos, angle, forced, sendMessage);
	}

	@WrapMethod(method = "findRespawnPositionAndUseSpawnBlock")
	private DimensionTransition cubism$resolveCrossDimShipRespawn(
		boolean keepInventory, DimensionTransition.PostDimensionTransition post, Operation<DimensionTransition> original
	) {
		ServerPlayer self = (ServerPlayer) (Object) this;
		ShipLinkSavedData data = ShipLinkSavedData.get(self.server);
		ShipLinkSavedData.ShipBedRecord bed = data.getPlayerBed(self.getUUID());
		java.util.UUID sablePoint = self instanceof ServerPlayerRespawnExtension ext ? ext.sable$getRespawnPoint() : null;
		if (bed == null) {
			BlockPos vanillaPos = self.getRespawnPosition();
			ServerLevel respawnLevel = self.server.getLevel(self.getRespawnDimension());
			if (vanillaPos != null && respawnLevel != null
				&& Sable.HELPER.getContaining(respawnLevel, vanillaPos) instanceof ServerSubLevel vanillaSub
				&& !isBedOnSubLevel(vanillaSub, vanillaPos)) {
				self.setRespawnPosition(Level.OVERWORLD, null, 0.0F, false, false);
				self.sendSystemMessage(Component.translatable("message.cubism.ship_bed_missing"));
				return overworldFallback(self, post);
			}
			if (sablePoint != null) {
				LOGGER.warn("ship_bed_missing: bed=null but sablePoint={}", sablePoint);
				self.setRespawnPosition(Level.OVERWORLD, null, 0.0F, false, false);
				self.sendSystemMessage(Component.translatable("message.cubism.ship_bed_missing"));
				return overworldFallback(self, post);
			}
			DimensionTransition dt = original.call(keepInventory, post);
			if (dt.newLevel().dimension().equals(dev.cubism.CubismMod.SPACE_DIMENSION)
				&& (self.getRespawnPosition() == null || dt.missingRespawnBlock())) {
				return overworldFallback(self, post);
			}
			return dt;
		}

		ShipLinkSavedData.ShipRecord ship = data.getShip(bed.subLevelId());
		ServerLevel dstLevel = ship == null ? null : self.server.getLevel(ship.dimension());
		ServerSubLevel sub = dstLevel == null
			? null
			: ShipRecallService.ensureSubLevelLoaded(dstLevel, bed.subLevelId(), ship.chunkX(), ship.chunkZ(), true);

		boolean bedPresent = dstLevel != null && sub != null && isBedOnSubLevel(sub, bed.plotBedPos());
		if (!bedPresent) {
			LOGGER.warn("ship_bed_missing: bed={}, dstLevel={}, sub={}, bedPresent={}",
				bed, dstLevel != null ? dstLevel.dimension().location() : null, sub != null, bedPresent);
			data.clearPlayerBed(self.getUUID());
			self.setRespawnPosition(Level.OVERWORLD, null, 0.0F, false, false);
			self.sendSystemMessage(Component.translatable("message.cubism.ship_bed_missing"));
			return overworldFallback(self, post);
		}

		Vec3 localBed = Vec3.atBottomCenterOf(bed.plotBedPos()).add(0.0, 0.6, 0.0);
		Vector3d worldPos = sub.logicalPose().transformPosition(new Vector3d(localBed.x, localBed.y, localBed.z));
		Vec3 worldSpawnPos = new Vec3(worldPos.x, worldPos.y, worldPos.z);
		SeamSubLevels.queueStandingSync(dstLevel, self.getUUID(), sub.getUniqueId(), new Vector3d(localBed.x, localBed.y, localBed.z), 4);
		return new DimensionTransition(dstLevel, worldSpawnPos, Vec3.ZERO, self.getYRot(), self.getXRot(), post);
	}

	private static boolean isBedOnSubLevel(ServerSubLevel sub, BlockPos plotPos) {
		net.minecraft.world.level.ChunkPos targetCp = new net.minecraft.world.level.ChunkPos(plotPos);
		for (dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder holder : sub.getPlot().getLoadedChunks()) {
			net.minecraft.world.level.chunk.LevelChunk chunk = holder.getChunk();
			if (chunk != null && chunk.getPos().equals(targetCp)) {
				return chunk.getBlockState(plotPos).getBlock() instanceof BedBlock;
			}
		}
		return false;
	}

	private static DimensionTransition overworldFallback(
		ServerPlayer self, DimensionTransition.PostDimensionTransition post
	) {
		ServerLevel overworld = self.server.overworld();
		return new DimensionTransition(
			overworld, overworld.getSharedSpawnPos().getBottomCenter(), Vec3.ZERO,
			overworld.getSharedSpawnAngle(), 0.0F, true, post
		);
	}
}
