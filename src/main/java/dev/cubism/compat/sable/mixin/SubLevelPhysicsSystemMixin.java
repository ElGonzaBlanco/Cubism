package dev.cubism.compat.sable.mixin;

import dev.cubism.compat.sable.SeamSubLevels;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Crosses Sable sublevels between cube face regions after each physics step.
 */
@Mixin(value = SubLevelPhysicsSystem.class, remap = false)
public abstract class SubLevelPhysicsSystemMixin {
	@Shadow @Final private ServerLevel level;
	@Shadow @Final private PhysicsPipeline pipeline;

	@Inject(method = "tickPipelinePhysics", at = @At("RETURN"))
	private void cubism$crossSubLevels(ServerSubLevelContainer container, CallbackInfo ci) {
		SeamSubLevels.crossFaces(this.level, container, this.pipeline);
	}
}
