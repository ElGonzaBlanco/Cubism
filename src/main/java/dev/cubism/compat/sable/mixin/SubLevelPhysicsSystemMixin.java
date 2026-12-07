package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.compat.sable.SeamSubLevels;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces Rapier's uniform -Y world gravity with per-sublevel planetary gravity from {@code CubeGravity} and
 * crosses Sable sublevels between cube face regions after each physics step.
 */
@Mixin(value = SubLevelPhysicsSystem.class, remap = false)
public abstract class SubLevelPhysicsSystemMixin {
	@Shadow @Final private ServerLevel level;
	@Shadow @Final private PhysicsPipeline pipeline;
	@Shadow @Final private PhysicsChunkTicketManager ticketManager;
	@Unique private @Nullable Vector3d cubism$worldGravity;

	@WrapOperation(
		method = "initialize",
		at = @At(
			value = "INVOKE",
			target = "Ldev/ryanhcode/sable/physics/config/dimension_physics/DimensionPhysicsData;getGravity(Lnet/minecraft/world/level/Level;)Lorg/joml/Vector3d;"
		)
	)
	private Vector3d cubism$capturePipelineGravity(Level level, Operation<Vector3d> original) {
		Vector3d gravity = original.call(level);
		this.cubism$worldGravity = new Vector3d(gravity);
		return gravity;
	}

	@Inject(
		method = "tickPipelinePhysics",
		at = @At(value = "INVOKE", target = "Ldev/ryanhcode/sable/api/physics/PhysicsPipeline;physicsTick(D)V")
	)
	private void cubism$applyPlanetaryGravity(
		ServerSubLevelContainer container, CallbackInfo ci, @Local(ordinal = 0) double dt
	) {
		if (this.cubism$worldGravity != null) {
			SeamSubLevels.applyPlanetaryGravity(this.level, container, this.pipeline, this.cubism$worldGravity, dt);
		}
	}

	@Inject(method = "tickPipelinePhysics", at = @At("RETURN"))
	private void cubism$crossSubLevels(ServerSubLevelContainer container, CallbackInfo ci) {
		SeamSubLevels.crossFaces(this.level, container, (SubLevelPhysicsSystem) (Object) this, this.pipeline, this.ticketManager);
	}
}
