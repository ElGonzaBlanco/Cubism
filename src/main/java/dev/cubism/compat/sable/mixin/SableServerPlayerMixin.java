package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SableCommonLink;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Folds a server player's tracked sublevel into the player's own face for {@link ServerPlayer#tick()} so Sable's
 * carried-displacement delta computes in the same coordinate frame across seams.
 */
@Mixin(value = ServerPlayer.class, priority = 1500)
public abstract class SableServerPlayerMixin {
	@WrapMethod(method = "tick")
	private void cubism$foldTrackingDuringTick(Operation<Void> original) {
		SableCommonLink.SavedSubLevelPose saved = SableCommonLink.foldTrackingIntoEntityFace((ServerPlayer) (Object) this, true, false);
		try {
			original.call();
		} finally {
			if (saved != null) {
				saved.restore();
			}
		}
	}
}
