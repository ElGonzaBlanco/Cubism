package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.compat.sable.SeamColliders;
import dev.cubism.cube.SeamLayout;
import dev.cubism.space.PlanetRegistry;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicket;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/**
 * Feeds Rapier terrain sections folded across cube seams so sublevels collide seamlessly with neighbor faces,
 * and skips terrain chunk loading/collider baking in empty {@link SeamLayout#SPACE} void regions.
 */
@Mixin(value = PhysicsChunkTicketManager.class, remap = false)
public abstract class PhysicsChunkTicketManagerMixin {
	@Unique
	private static boolean cubism$inSpace(Level level, int chunkX, int chunkZ) {
		if (PlanetRegistry.isSpace(level)) {
			return true;
		}
		SeamLayout layout = SeamLayout.of(level);
		return layout != null && layout.inSpace((chunkX << 4) + 8, (chunkZ << 4) + 8);
	}

	@Inject(method = "isChunkLoadedEnough", at = @At("HEAD"), cancellable = true)
	private static void cubism$spaceAlwaysLoaded(ServerLevel level, int chunkX, int chunkZ, CallbackInfoReturnable<Boolean> cir) {
		if (cubism$inSpace(level, chunkX, chunkZ)) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "inhabitChunk", at = @At("HEAD"), cancellable = true)
	private void cubism$skipInhabitInSpace(
		ServerLevel level, DistanceManager distanceManager, UUID subLevelId, long gameTime, long chunkLong, int chunkX, int chunkZ, CallbackInfo ci
	) {
		if (cubism$inSpace(level, chunkX, chunkZ)) {
			ci.cancel();
		}
	}

	@Inject(method = "addTicket", at = @At("HEAD"), cancellable = true)
	private void cubism$skipAddTicketInSpace(
		Level level, PhysicsPipeline pipeline, SectionPos pos, int chunkX, int sectionY, int chunkZ, int sectionIdx, long gameTime,
		CallbackInfoReturnable<PhysicsChunkTicket> cir
	) {
		if (cubism$inSpace(level, chunkX, chunkZ)) {
			cir.setReturnValue(null);
		}
	}

	@Inject(method = "addSectionIfNotTracked", at = @At("HEAD"), cancellable = true)
	private void cubism$skipTrackedSectionInSpace(
		ServerLevel level, LevelChunkSection section, SectionPos pos, PhysicsPipeline pipeline, CallbackInfo ci
	) {
		if (cubism$inSpace(level, pos.x(), pos.z())) {
			ci.cancel();
		}
	}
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
