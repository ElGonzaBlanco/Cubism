package dev.cubism.client.compat.entityculling.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import dev.tr7zw.entityculling.CullTask;
import dev.tr7zw.entityculling.access.Cullable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Entity Culling traces from the camera to each entity and block entity through the stored blocks. One of another face
 * region is stored far from where it shows, so the trace says nothing about whether it is hidden. Such one is not culled.
 */
@Mixin(value = CullTask.class, remap = false)
public abstract class CullTaskMixin {
	@WrapOperation(method = {"cullEntities", "cullBlockEntities"}, at = @At(value = "INVOKE", target = "Ldev/tr7zw/entityculling/access/Cullable;setCulled(Z)V"))
	private void cubism$keepOtherFaces(Cullable cullable, boolean culled, Operation<Void> original, @Local(argsOnly = true) Vec3 camera) {
		boolean otherFace = culled && cubism$isOtherFace(cullable, camera);
		original.call(cullable, culled && !otherFace);
	}

	@WrapOperation(method = {"cullEntities", "cullBlockEntities"}, at = @At(value = "INVOKE", target = "Ldev/tr7zw/entityculling/access/Cullable;setOutOfCamera(Z)V"), require = 0)
	private void cubism$keepOtherFacesInCamera(Cullable cullable, boolean outOfCamera, Operation<Void> original, @Local(argsOnly = true) Vec3 camera) {
		boolean otherFace = outOfCamera && cubism$isOtherFace(cullable, camera);
		original.call(cullable, outOfCamera && !otherFace);
	}

	private static boolean cubism$isOtherFace(Cullable cullable, Vec3 camera) {
		return SeamClient.layout != null && switch (cullable) {
			case Entity entity -> cubism$inOtherRegion(entity.getX(), entity.getZ(), camera.x, camera.z);
			case BlockEntity blockEntity -> cubism$inOtherRegion(blockEntity.getBlockPos().getX() + 0.5, blockEntity.getBlockPos().getZ() + 0.5, camera.x, camera.z);
			default -> false;
		};
	}

	private static boolean cubism$inOtherRegion(double x, double z, double cameraX, double cameraZ) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return false;
		}
		int cameraFace = SeamInteraction.regionFace(layout, cameraX, cameraZ);
		int face = SeamInteraction.regionFace(layout, x, z);
		return cameraFace >= 0 && face >= 0 && face != cameraFace;
	}
}
