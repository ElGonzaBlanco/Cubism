package dev.cubism.compat.lithium.mixin;

import com.google.common.collect.AbstractIterator;
import dev.cubism.compat.lithium.LithiumSeamHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lithium's {@code EntityMixin.lithium$CollideMovement} constructs {@code ChunkAwareBlockCollisionSweeper} directly,
 * bypassing {@code LithiumEntityCollisions.getBlockCollisions}. Fall back to vanilla {@link BlockCollisions} when
 * the sweep box reaches outside a face wedge so Cubism's {@code BlockCollisionsMixin} handles cross-seam floors.
 */
@Mixin(targets = "net.caffeinemc.mods.lithium.common.entity.movement.ChunkAwareBlockCollisionSweeper", remap = false)
public abstract class ChunkAwareBlockCollisionSweeperMixin extends AbstractIterator<VoxelShape> {
	@Unique
	private @Nullable BlockCollisions<VoxelShape> cubism$fallback;

	@Inject(
		method = "<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Z)V",
		at = @At("RETURN")
	)
	private void cubism$initFallback(Level world, @Nullable Entity entity, AABB box, boolean hideLastCollision, CallbackInfo ci) {
		if (LithiumSeamHelper.touchesOutOfWedge(world, box)) {
			this.cubism$fallback = new BlockCollisions<>(world, entity, box, false, (pos, shape) -> shape);
		}
	}

	@Inject(method = "computeNext()Lnet/minecraft/world/phys/shapes/VoxelShape;", at = @At("HEAD"), cancellable = true)
	private void cubism$computeNextFallback(CallbackInfoReturnable<VoxelShape> cir) {
		if (this.cubism$fallback != null) {
			cir.setReturnValue(this.cubism$fallback.hasNext() ? this.cubism$fallback.next() : this.endOfData());
		}
	}
}
