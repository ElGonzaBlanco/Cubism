package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamContact;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The block under an entity past the wedge of its region is the block across the seam (see {@link SeamContact}). */
@Mixin(Entity.class)
public abstract class EntityContactMixin {
	@Shadow public abstract BlockPos getOnPosLegacy();

	@WrapOperation(
		method = {
			"getOnPos(F)Lnet/minecraft/core/BlockPos;", "move", "checkInsideBlocks",
			"getBlockStateOnLegacy", "getBlockStateOn", "spawnSprintParticle"
		},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$touchedAcrossSeam(Level level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.touched(level, pos, original.call(level, pos));
	}

	@WrapOperation(
		method = "checkFallDamage",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/gameevent/GameEvent$Context;of(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/level/gameevent/GameEvent$Context;")
	)
	private GameEvent.Context cubism$hitGroundAcrossSeam(Entity entity, BlockState state, Operation<GameEvent.Context> original) {
		if (state.isAir() && entity.mainSupportingBlockPos.isPresent()) {
			state = SeamContact.touched(entity.level(), entity.mainSupportingBlockPos.get(), state);
		}
		return original.call(entity, state);
	}

	@WrapOperation(
		method = {"getBlockJumpFactor", "getBlockSpeedFactor"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$actingAcrossSeam(Level level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.acting(level, pos, original.call(level, pos));
	}

	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;updateEntityAfterFallOn(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;)V"))
	private void cubism$bounceAcrossSeam(Block block, BlockGetter level, Entity entity, Operation<Void> original) {
		if (level instanceof Level world) {
			BlockPos onPos = this.getOnPosLegacy();
			BlockState acting = SeamContact.acting(world, onPos, world.getBlockState(onPos));
			original.call(acting.getBlock(), level, entity);
		} else {
			original.call(block, level, entity);
		}
	}
	@WrapOperation(method = "checkFallDamage", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;fallOn(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/Entity;F)V"))
	private void cubism$fallOnAcrossSeam(Block block, Level level, BlockState state, BlockPos pos, Entity entity, float fallDistance, Operation<Void> original) {
		BlockState acting = SeamContact.acting(level, pos, state);
		original.call(acting.getBlock(), level, acting, SeamContact.real(level, pos), entity, fallDistance);
	}

	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;stepOn(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/entity/Entity;)V"))
	private void cubism$stepOnAcrossSeam(Block block, Level level, BlockPos pos, BlockState state, Entity entity, Operation<Void> original) {
		BlockState acting = SeamContact.acting(level, pos, state);
		original.call(acting.getBlock(), level, SeamContact.real(level, pos), acting, entity);
	}
}
