package dev.cubism.client.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SableCommonLink;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.function.Supplier;

/**
 * Folds targeted Sable sublevel blocks into the local player's face during client-side breaking, placing, and
 * right-click prediction so placement orientation, obstruction checks, and reach match server handling.
 */
@Mixin(value = MultiPlayerGameMode.class, priority = 1500)
public abstract class SableMultiPlayerGameModeMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@WrapMethod(method = "useItemOn")
	private InteractionResult cubism$foldUseItemOn(
		LocalPlayer player, InteractionHand hand, BlockHitResult result, Operation<InteractionResult> original
	) {
		return this.cubism$withFolded(result.getBlockPos(), player, () -> original.call(player, hand, result));
	}

	@WrapMethod(method = "startDestroyBlock")
	private boolean cubism$foldStartDestroyBlock(BlockPos pos, Direction face, Operation<Boolean> original) {
		return this.cubism$withFolded(pos, this.minecraft.player, () -> original.call(pos, face));
	}

	@WrapMethod(method = "continueDestroyBlock")
	private boolean cubism$foldContinueDestroyBlock(BlockPos pos, Direction face, Operation<Boolean> original) {
		return this.cubism$withFolded(pos, this.minecraft.player, () -> original.call(pos, face));
	}

	@WrapMethod(method = "destroyBlock")
	private boolean cubism$foldDestroyBlock(BlockPos pos, Operation<Boolean> original) {
		return this.cubism$withFolded(pos, this.minecraft.player, () -> original.call(pos));
	}

	@Unique
	private <T> T cubism$withFolded(BlockPos pos, @Nullable Entity player, Supplier<T> action) {
		SableCommonLink.SavedSubLevelPose saved = player == null || this.minecraft.level == null
			? null
			: SableCommonLink.foldContainingIntoPlayerFace(this.minecraft.level, pos, player, true, true);
		try {
			return action.get();
		} finally {
			if (saved != null) {
				saved.restore();
			}
		}
	}
}
