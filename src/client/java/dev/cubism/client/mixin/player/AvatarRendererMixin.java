package dev.cubism.client.mixin.player;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The camera of the local player shows the air frame of {@link CubeFlight} near an edge, in flight and on the ground.
 * The model now stands in the air frame as well.
 */
@Mixin(PlayerRenderer.class)
public abstract class AvatarRendererMixin {
	@Inject(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFFF)V", at = @At("HEAD"))
	private void cubism$turnIntoAirFrame(AbstractClientPlayer entity, PoseStack poseStack, float bob, float yBodyRot, float partialTicks, float scale, CallbackInfo ci) {
		if (!(entity instanceof LocalPlayer player)) {
			return;
		}
		Quaternionf air = CubeFlight.viewFrame(player, partialTicks);
		if (Math.abs(air.x) < 1.0E-6F && Math.abs(air.y) < 1.0E-6F && Math.abs(air.z) < 1.0E-6F) {
			return;
		}
		SeamLayout layout = SeamLayout.of(player.level());
		boolean floating = layout != null && SeamInteraction.regionFace(layout, player.getX(), player.getZ()) == SeamLayout.SPACE;
		float flight = floating ? 1.0F : CubeFlight.flightWeight(partialTicks);
		float center = entity.getBbHeight() / 2.0F / scale;
		poseStack.rotateAround(air, 0.0F, center * flight, 0.0F);
	}
}
