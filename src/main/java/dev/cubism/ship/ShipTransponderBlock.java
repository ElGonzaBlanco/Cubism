package dev.cubism.ship;

import dev.cubism.CubismMod;
import dev.cubism.compat.sable.ShipLinkSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Placed on a Sable ship. Right-clicking links the player (and co-op crewmates) to that ship's {@code subLevelId}.
 */
public class ShipTransponderBlock extends Block {
	public ShipTransponderBlock(Properties properties) {
		super(properties);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
		if (level.isClientSide()) {
			return InteractionResult.SUCCESS;
		}
		if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
			return InteractionResult.PASS;
		}
		if (!CubismMod.SABLE) {
			serverPlayer.displayClientMessage(Component.translatable("message.cubism.sable_required"), true);
			return InteractionResult.FAIL;
		}
		return ShipLinkSavedData.tryLinkAt(serverLevel, pos, serverPlayer)
			? InteractionResult.CONSUME
			: InteractionResult.FAIL;
	}
}
