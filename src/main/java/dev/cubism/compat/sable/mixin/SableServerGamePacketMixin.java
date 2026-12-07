package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SableCommonLink;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Folds cross-seam player movement packets and block interaction packets ({@code handleUseItemOn},
 * {@code handlePlayerAction}) between a Sable sublevel's face and the {@link ServerPlayer}'s face.
 */
@Mixin(value = ServerGamePacketListenerImpl.class, priority = 1500)
public abstract class SableServerGamePacketMixin {
	@Shadow
	public ServerPlayer player;

	@Inject(
		method = "handleMovePlayer",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
			shift = At.Shift.AFTER
		)
	)
	private void cubism$foldMovePlayerPacket(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
		if (!packet.hasPosition()) {
			return;
		}
		SeamLayout layout = SeamLayout.of(this.player.level());
		int playerFace = layout == null ? -1 : SeamInteraction.regionFace(layout, this.player.getX(), this.player.getZ());
		int[] m = SableCommonLink.trackingSubLevelMotion(this.player, playerFace);
		if (m == null) {
			return;
		}
		Vec3 moved = SeamInteraction.move(m, new Vec3(packet.getX(this.player.getX()), packet.getY(this.player.getY()), packet.getZ(this.player.getZ())));
		ServerboundMovePlayerPacketAccessor access = (ServerboundMovePlayerPacketAccessor) packet;
		access.cubism$setX(moved.x);
		access.cubism$setY(moved.y);
		access.cubism$setZ(moved.z);
	}

	@WrapMethod(method = "handleUseItemOn")
	private void cubism$foldUseItemOnAcrossSeams(ServerboundUseItemOnPacket packet, Operation<Void> original) {
		this.cubism$withFoldedBlock(packet.getHitResult().getBlockPos(), () -> original.call(packet));
	}

	@WrapMethod(method = "handlePlayerAction")
	private void cubism$foldPlayerActionAcrossSeams(ServerboundPlayerActionPacket packet, Operation<Void> original) {
		this.cubism$withFoldedBlock(packet.getPos(), () -> original.call(packet));
	}

	@Unique
	private void cubism$withFoldedBlock(BlockPos pos, Runnable call) {
		if (this.player.getServer() == null || !this.player.getServer().isSameThread()) {
			call.run();
			return;
		}
		SableCommonLink.SavedSubLevelPose saved = SableCommonLink.foldContainingIntoPlayerFace(
			this.player.level(), pos, this.player, true, true
		);
		if (saved == null && dev.cubism.space.PlanetRegistry.isSpace(this.player.level())
			&& (!this.player.canInteractWithBlock(pos, 1.0) || !this.player.level().mayInteract(this.player, pos))) {
			org.slf4j.LoggerFactory.getLogger("cubism").warn(
				"Space block interaction rejected: pos={}, eye={}, vehicle={}, canInteract={}, mayInteract={}",
				pos, this.player.getEyePosition(), this.player.getVehicle(),
				this.player.canInteractWithBlock(pos, 1.0), this.player.level().mayInteract(this.player, pos)
			);
		}
		try {
			call.run();
		} finally {
			if (saved != null) {
				saved.restore();
			}
		}
	}
}
