package dev.cubism.client.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SableCommonLink;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Folds a local player's tracked sublevel into the player's own face for {@link LocalPlayer#sendPosition()} so
 * Sable converts player positions into valid plot coordinates even when standing across a seam.
 */
@Mixin(value = LocalPlayer.class, priority = 1500)
public abstract class SableLocalPlayerMixin {
	@WrapMethod(method = "sendPosition")
	private void cubism$foldTrackingOnSendPosition(Operation<Void> original) {
		SableCommonLink.SavedSubLevelPose saved = SableCommonLink.foldTrackingIntoEntityFace((LocalPlayer) (Object) this, false, false);
		try {
			original.call();
		} finally {
			if (saved != null) {
				saved.restore();
			}
		}
	}
}
