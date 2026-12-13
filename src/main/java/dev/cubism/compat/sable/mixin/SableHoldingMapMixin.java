package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.mixinterface.toast.SableToastableServer;
import dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Guards against a Sable 2.0.6 {@link NullPointerException} when {@code loadHoldingSubLevel} reports a failure
 * with a {@code null} {@link GlobalSavedSubLevelPointer}.
 */
@Mixin(value = SubLevelHoldingChunkMap.class, remap = false)
public abstract class SableHoldingMapMixin {
	@WrapOperation(
		method = "loadHoldingSubLevel",
		at = @At(
			value = "INVOKE",
			target = "Ldev/ryanhcode/sable/mixinterface/toast/SableToastableServer;sable$reportSubLevelLoadFailure(Ldev/ryanhcode/sable/sublevel/storage/holding/GlobalSavedSubLevelPointer;)V"
		)
	)
	private void cubism$guardNullPointerReport(
		SableToastableServer server, GlobalSavedSubLevelPointer pointer, Operation<Void> original
	) {
		if (pointer != null) {
			original.call(server, pointer);
		}
	}
}
