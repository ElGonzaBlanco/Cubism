package dev.cubism.compat.lithium.mixin;

import dev.cubism.compat.lithium.LithiumSeamHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Lithium replaces vanilla {@link BlockCollisions} with {@code ChunkAwareBlockCollisionSweeper}, which skips empty
 * air sections and reads chunks directly, bypassing Cubism's {@code BlockCollisionsMixin}. When a collision box
 * reaches outside a face wedge, fall back to vanilla {@link BlockCollisions} so cross-seam blocks still collide.
 */
@Mixin(targets = "net.caffeinemc.mods.lithium.common.entity.LithiumEntityCollisions", remap = false)
public abstract class LithiumEntityCollisionsMixin {
	@Inject(method = "getBlockCollisions", at = @At("HEAD"), cancellable = true)
	private static void cubism$fallbackGetBlockCollisions(
		Level world, Entity entity, AABB box, CallbackInfoReturnable<List<VoxelShape>> cir
	) {
		if (!LithiumSeamHelper.touchesOutOfWedge(world, box)) {
			return;
		}
		List<VoxelShape> shapes = new ArrayList<>();
		BlockCollisions<VoxelShape> it = new BlockCollisions<>(world, entity, box, false, (pos, shape) -> shape);
		while (it.hasNext()) {
			shapes.add(it.next());
		}
		cir.setReturnValue(shapes);
	}

	@Inject(method = "doesBoxCollideWithBlocks", at = @At("HEAD"), cancellable = true)
	private static void cubism$fallbackDoesBoxCollideWithBlocks(
		Level world, Entity entity, AABB box, CallbackInfoReturnable<Boolean> cir
	) {
		if (LithiumSeamHelper.touchesOutOfWedge(world, box)) {
			cir.setReturnValue(new BlockCollisions<>(world, entity, box, true, (pos, shape) -> shape).hasNext());
		}
	}

	@Inject(method = "getSupportingCollisionForEntity", at = @At("HEAD"), cancellable = true)
	private static void cubism$fallbackSupportingCollision(
		Level world, Entity entity, AABB box, CallbackInfoReturnable<VoxelShape> cir
	) {
		if (!LithiumSeamHelper.touchesOutOfWedge(world, box)) {
			return;
		}
		BlockCollisions<VoxelShape> it = new BlockCollisions<>(world, entity, box, true, (pos, shape) -> shape);
		cir.setReturnValue(it.hasNext() ? it.next() : Shapes.empty());
	}
}
