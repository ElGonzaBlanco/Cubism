package dev.cubism.compat.sable.mixin;

import dev.cubism.compat.sable.SableCommonLink;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents vanilla {@link PlayerChunkSender#dropChunk} from sending {@code ClientboundForgetLevelChunkPacket}
 * for Sable plot chunks, which Sable's client cache rejects with {@code UnsupportedOperationException}.
 */
@Mixin(PlayerChunkSender.class)
public abstract class PlayerChunkSenderMixin {
	private static final Logger CUBISM_LOGGER = LoggerFactory.getLogger("cubism");

	@Inject(method = "dropChunk", at = @At("HEAD"), cancellable = true)
	private void cubism$skipPlotChunkDrop(ServerPlayer player, ChunkPos chunkPos, CallbackInfo ci) {
		if (SableCommonLink.isPlotPos(player.level(), chunkPos.getWorldPosition())) {
			CUBISM_LOGGER.debug(
				"Prevented dropping Sable plot chunk {} for {} in {}",
				chunkPos, player.getScoreboardName(), player.level().dimension().location()
			);
			ci.cancel();
		}
	}
}
