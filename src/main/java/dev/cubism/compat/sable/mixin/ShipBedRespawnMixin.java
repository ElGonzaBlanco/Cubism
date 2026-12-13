package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SeamSubLevels;
import dev.cubism.compat.sable.ShipLinkSavedData;
import dev.cubism.compat.sable.ShipRecallService;
import dev.ryanhcode.sable.Sable;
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
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tracks ship bed respawns in {@link ShipLinkSavedData} so cross-dimension ship moves and broken beds
 * resolve reliably without stranding or crashing the respawning player.
 */
@Mixin(value = ServerPlayer.class, priority = 1100)
public abstract class ShipBedRespawnMixin {
	@Inject(method = "setRespawnPosition", at = @At("TAIL"))
	private void cubism$trackShipBedRespawn(
		ResourceKey<Level> dimension, @Nullable BlockPos pos, float angle, boolean forced, boolean sendMessage, CallbackInfo ci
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
	}

	@WrapMethod(method = "findRespawnPositionAndUseSpawnBlock")
	private DimensionTransition cubism$resolveCrossDimShipRespawn(
		boolean keepInventory, DimensionTransition.PostDimensionTransition post, Operation<DimensionTransition> original
	) {
		ServerPlayer self = (ServerPlayer) (Object) this;
		ShipLinkSavedData data = ShipLinkSavedData.get(self.server);
		ShipLinkSavedData.ShipBedRecord bed = data.getPlayerBed(self.getUUID());
		if (bed == null) {
			DimensionTransition dt = original.call(keepInventory, post);
			if (self.getRespawnPosition() == null && dt.newLevel().dimension().equals(dev.cubism.CubismMod.SPACE_DIMENSION)) {
				ServerLevel overworld = self.server.overworld();
				return new DimensionTransition(
					overworld, overworld.getSharedSpawnPos().getBottomCenter(), Vec3.ZERO,
					overworld.getSharedSpawnAngle(), 0.0F, true, post
				);
			}
			return dt;
		}

		ShipLinkSavedData.ShipRecord ship = data.getShip(bed.subLevelId());
		ServerLevel dstLevel = ship == null ? null : self.server.getLevel(ship.dimension());
		ServerSubLevel sub = dstLevel == null
			? null
			: ShipRecallService.ensureSubLevelLoaded(dstLevel, bed.subLevelId(), ship.chunkX(), ship.chunkZ(), true);

		if (dstLevel == null || sub == null || !(dstLevel.getBlockState(bed.plotBedPos()).getBlock() instanceof BedBlock)) {
			data.clearPlayerBed(self.getUUID());
			self.setRespawnPosition(Level.OVERWORLD, null, 0.0F, false, false);
			self.sendSystemMessage(Component.translatable("message.cubism.ship_bed_missing"));
			return original.call(keepInventory, post);
		}

		Vec3 localBed = Vec3.atBottomCenterOf(bed.plotBedPos()).add(0.0, 0.6, 0.0);
		Vector3d worldPos = sub.logicalPose().transformPosition(new Vector3d(localBed.x, localBed.y, localBed.z));
		Vec3 worldSpawnPos = new Vec3(worldPos.x, worldPos.y, worldPos.z);
		SeamSubLevels.queueStandingSync(dstLevel, self.getUUID(), sub.getUniqueId(), new Vector3d(localBed.x, localBed.y, localBed.z), 4);
		return new DimensionTransition(dstLevel, worldSpawnPos, Vec3.ZERO, self.getYRot(), self.getXRot(), post);
	}
}
