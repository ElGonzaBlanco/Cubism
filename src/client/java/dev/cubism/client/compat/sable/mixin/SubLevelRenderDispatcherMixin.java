package dev.cubism.client.compat.sable.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.sable.SableClientRender;
import dev.cubism.client.compat.sodium.SeamFaces;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.FancySubLevelRenderDispatcher;
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher;
import dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher;
import foundry.veil.api.client.render.CullFrustum;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Folds Sable's sublevel culling and rendering passes across visible cube faces.
 */
@Mixin(value = {VanillaSubLevelRenderDispatcher.class, FancySubLevelRenderDispatcher.class}, remap = false)
public abstract class SubLevelRenderDispatcherMixin {
	@Inject(method = "updateCulling", at = @At("HEAD"), cancellable = true)
	private void cubism$foldCulling(
		Iterable<ClientSubLevel> subLevels, double camX, double camY, double camZ, CullFrustum frustum, boolean isSpectator, CallbackInfo ci
	) {
		if (SableClientRender.folding || SeamClient.layout == null || !SeamClient.SODIUM || !SeamFaces.active()) {
			return;
		}
		SableClientRender.folding = true;
		try {
			SableClientRender.updateCulling((SubLevelRenderDispatcher) this, subLevels, camX, camY, camZ, frustum, isSpectator);
		} finally {
			SableClientRender.folding = false;
		}
		ci.cancel();
	}

	@Inject(method = "renderSectionLayer", at = @At("HEAD"), cancellable = true)
	private void cubism$foldSectionLayer(
		Iterable<ClientSubLevel> subLevels, RenderType layer, ShaderInstance shader,
		double camX, double camY, double camZ, Matrix4f modelView, Matrix4f projection, float partialTicks, CallbackInfo ci
	) {
		if (SableClientRender.folding || SeamClient.layout == null || !SeamClient.SODIUM || !SeamFaces.active()) {
			return;
		}
		SableClientRender.folding = true;
		try {
			SableClientRender.renderSectionLayer((SubLevelRenderDispatcher) this, subLevels, layer, shader, camX, camY, camZ, modelView, projection, partialTicks);
		} finally {
			SableClientRender.folding = false;
		}
		ci.cancel();
	}

	@Inject(method = "renderAfterSections", at = @At("HEAD"), cancellable = true)
	private void cubism$foldAfterSections(
		Iterable<ClientSubLevel> subLevels, double camX, double camY, double camZ, Matrix4f modelView, Matrix4f projection, float partialTicks, CallbackInfo ci
	) {
		if (SableClientRender.folding || SeamClient.layout == null || !SeamClient.SODIUM || !SeamFaces.active()) {
			return;
		}
		SableClientRender.folding = true;
		try {
			SableClientRender.renderAfterSections((SubLevelRenderDispatcher) this, subLevels, camX, camY, camZ, modelView, projection, partialTicks);
		} finally {
			SableClientRender.folding = false;
		}
		ci.cancel();
	}
}
