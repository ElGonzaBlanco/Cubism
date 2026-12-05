package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.compat.sable.SeamColliders;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Feeds Rapier terrain sections folded across cube seams so sublevels collide seamlessly with neighbor faces.
 */
@Mixin(value = PhysicsChunkTicketManager.class, remap = false)
public abstract class PhysicsChunkTicketManagerMixin {
	@WrapOperation(
		method = "addTicket",
		at = @At(
			value = "INVOKE",
			target = "Ldev/ryanhcode/sable/api/physics/PhysicsPipeline;handleChunkSectionAddition(Lnet/minecraft/world/level/chunk/LevelChunkSection;IIIZ)V"
		)
	)
	private void cubism$foldTicketSection(
		PhysicsPipeline pipeline, LevelChunkSection section, int sectionX, int sectionY, int sectionZ, boolean isSubLevel,
		Operation<Void> original, @Local(argsOnly = true) Level level
	) {
		LevelChunkSection folded = isSubLevel ? section : SeamColliders.foldSection(level, section, sectionX, sectionY, sectionZ);
		original.call(pipeline, folded, sectionX, sectionY, sectionZ, isSubLevel);
	}

	@WrapOperation(
		method = "addSectionIfNotTracked",
		at = @At(
			value = "INVOKE",
			target = "Ldev/ryanhcode/sable/api/physics/PhysicsPipeline;handleChunkSectionAddition(Lnet/minecraft/world/level/chunk/LevelChunkSection;IIIZ)V"
		)
	)
	private void cubism$foldTrackedSection(
		PhysicsPipeline pipeline, LevelChunkSection section, int sectionX, int sectionY, int sectionZ, boolean isSubLevel,
		Operation<Void> original, @Local(argsOnly = true) ServerLevel level
	) {
		LevelChunkSection folded = isSubLevel ? section : SeamColliders.foldSection(level, section, sectionX, sectionY, sectionZ);
		original.call(pipeline, folded, sectionX, sectionY, sectionZ, isSubLevel);
	}
}
