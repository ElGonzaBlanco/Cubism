package dev.cubism.mixin.entity;

import dev.cubism.seam.SeamCrossing;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A cart on its way across an edge moves along the gap there in place of the minecart physics (SeamCrossing.guideAcross). */
@Mixin(AbstractMinecart.class)
public abstract class AbstractMinecartMixin {
	/** Less than this part of a tick left on arrival is not worth a run of the physics, which scales the speed by its inverse. */
	@Unique private static final double MIN_REST = 0.25;

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void cubism$guideAcross(CallbackInfo ci) {
		AbstractMinecart self = (AbstractMinecart) (Object) this;
		if (!self.level().isClientSide && SeamCrossing.guideAcross(self) >= 0.0) {
			ci.cancel();
		}
	}
}
