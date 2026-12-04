package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A cart on its way across an edge moves along the gap there, and rail slopes pull along turned gravity over rounded edges. */
@Mixin(AbstractMinecart.class)
public abstract class AbstractMinecartMixin {
	/** Less than this part of a tick left on arrival is not worth a run of the physics, which scales the speed by its inverse. */
	@Unique private static final double MIN_REST = 0.25;
	@Unique private static final double SLIDE_SPEED = 0.0078125;

	@WrapMethod(method = "tick")
	private void cubism$guideAcross(Operation<Void> original) {
		AbstractMinecart self = (AbstractMinecart) (Object) this;
		double rest = self.level().isClientSide ? -1.0 : SeamCrossing.guideAcross(self);
		if (rest < 0.0) {
			original.call();
		} else if (rest >= MIN_REST) {
			self.setDeltaMovement(self.getDeltaMovement().scale(rest));
			original.call();
			self.setDeltaMovement(self.getDeltaMovement().scale(1.0 / rest));
		}
	}

	@WrapOperation(
		method = "moveAlongTrack",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/AbstractMinecart;getSlopeAdjustment()D")
	)
	private double cubism$noStraightSlide(AbstractMinecart instance, Operation<Double> original) {
		return this.cubism$turned() ? 0.0 : original.call(instance);
	}

	@ModifyConstant(method = "moveAlongTrack", require = 1, constant = @Constant(doubleValue = 0.05))
	private double cubism$noStraightDrop(double rate) {
		return this.cubism$turned() ? 0.0 : rate;
	}

	@Unique
	private boolean cubism$turned() {
		AbstractMinecart self = (AbstractMinecart) (Object) this;
		SeamLayout layout = SeamLayout.of(self.level());
		if (layout == null) {
			return false;
		}
		Vec3 center = self.getBoundingBox().getCenter();
		return layout.gravity.airGravity(center.x, center.y, center.z) != null;
	}

	@Inject(method = "moveAlongTrack", at = @At("HEAD"))
	private void cubism$turnedSlide(BlockPos pos, BlockState state, CallbackInfo ci) {
		AbstractMinecart self = (AbstractMinecart) (Object) this;
		if (!(state.getBlock() instanceof BaseRailBlock rail)) {
			return;
		}
		Vec3 pull = SeamCrossing.slopePull(self, state.getValue(rail.getShapeProperty()), self.isInWater() ? SLIDE_SPEED * 0.2 : SLIDE_SPEED);
		if (pull != null) {
			self.setDeltaMovement(self.getDeltaMovement().add(pull));
		}
	}
}
