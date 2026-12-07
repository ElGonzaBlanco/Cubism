package dev.cubism.compat.sable.mixin;

import dev.cubism.compat.sable.SeamSubLevels;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Records active physics constraints between {@code ServerSubLevel}s so connected assemblies cross cube seams atomically.
 */
@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline", remap = false)
public abstract class RapierPhysicsPipelineMixin {
	@Inject(method = "addConstraint", at = @At("RETURN"))
	private <T extends PhysicsConstraintHandle> void cubism$recordConstraint(
		PhysicsPipelineBody a, PhysicsPipelineBody b, PhysicsConstraintConfiguration<T> config,
		CallbackInfoReturnable<T> cir
	) {
		SeamSubLevels.recordConstraint((PhysicsPipeline) this, a, b, config, cir.getReturnValue());
	}
}
