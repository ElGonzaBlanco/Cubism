package dev.cubism.client.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.compat.sable.SableClientRender;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Folds a targeted {@code ClientSubLevel}'s {@code renderPose} into the camera's face before Sable wraps
 * {@code ClientHooks.onDrawHighlight}, so block selection outlines render in place across seams.
 */
@Mixin(value = LevelRenderer.class, priority = 1500)
public abstract class SableLevelRendererMixin {
	@Shadow
	private @Nullable ClientLevel level;

	@WrapOperation(
		method = "renderLevel",
		at = @At(
			value = "INVOKE",
			target = "Lnet/neoforged/neoforge/client/ClientHooks;onDrawHighlight(Lnet/minecraft/client/renderer/LevelRenderer;Lnet/minecraft/client/Camera;Lnet/minecraft/world/phys/HitResult;Lnet/minecraft/client/DeltaTracker;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)Z"
		)
	)
	private boolean cubism$foldSubLevelOutline(
		LevelRenderer renderer, Camera camera, HitResult target, DeltaTracker deltaTracker, PoseStack poseStack,
		MultiBufferSource bufferSource, Operation<Boolean> original
	) {
		Runnable restore = this.level != null && target instanceof BlockHitResult hit && hit.getType() != HitResult.Type.MISS
			? SableClientRender.foldRenderPoseIntoCameraFace(this.level, hit.getBlockPos(), camera.getPosition())
			: null;
		try {
			return original.call(renderer, camera, target, deltaTracker, poseStack, bufferSource);
		} finally {
			if (restore != null) {
				restore.run();
			}
		}
	}
}
