package dev.cubism.space;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

/**
 * Outer planetary crust (e.g. Shell-Locked Nether roof) immune to player mining, explosions, and regular drills.
 * Can only be breached by {@code cubism:planetary_cutting_wheel} mounted on an Offroad Borehead Bearing.
 */
public class PlanetaryCrustBlock extends Block {
	public PlanetaryCrustBlock() {
		super(
			BlockBehaviour.Properties.of()
				.mapColor(MapColor.COLOR_BLACK)
				.strength(80.0F, 3_600_000.0F)
				.sound(SoundType.NETHERITE_BLOCK)
				.requiresCorrectToolForDrops()
		);
	}

	@Override
	public float getDestroyProgress(BlockState state, Player player, BlockGetter level, BlockPos pos) {
		return 0.0F;
	}

	@Override
	protected void attack(BlockState state, Level level, BlockPos pos, Player player) {
		if (!level.isClientSide) {
			level.playSound(null, pos, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.25F, 1.8F);
			player.displayClientMessage(Component.translatable("message.cubism.crust_too_dense"), true);
		} else {
			level.addParticle(
				ParticleTypes.CRIT,
				pos.getX() + 0.5,
				pos.getY() + 1.05,
				pos.getZ() + 0.5,
				(level.random.nextDouble() - 0.5) * 0.2,
				0.15,
				(level.random.nextDouble() - 0.5) * 0.2
			);
		}
		super.attack(state, level, pos, player);
	}
}
