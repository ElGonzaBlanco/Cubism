package dev.cubism.client.mixin.gui;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.gui.CubeLoadingView;
import dev.cubism.debug.LoadTrace;
import dev.cubism.worldgen.CubePregen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.progress.StoringChunkProgressListener;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While a new cube world of this game pre-generates, the loading screen draws the cube in place of the square map
 * around the spawn.
 */
@Mixin(LevelLoadingScreen.class)
public abstract class LevelLoadingScreenMixin {
	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$traceOpen(CallbackInfo ci) {
		LoadTrace.event("client: loading screen opened");
	}

	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/LevelLoadingScreen;renderChunks(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/server/level/progress/StoringChunkProgressListener;IIII)V"))
	private static void cubism$drawCube(
		GuiGraphics graphics, StoringChunkProgressListener listener, int xCenter, int yCenter, int size, int margin, Operation<Void> original
	) {
		CubePregen.Progress progress = cubism$pregen();
		if (progress == null) {
			original.call(graphics, listener, xCenter, yCenter, size, margin);
			cubism$traceView("vanilla map", null, listener);
			return;
		}
		cubism$traceView("cube", progress, null);
		CubeLoadingView.draw(graphics, progress, xCenter, yCenter, graphics.guiHeight() / 2 - 45);
	}

	@Unique
	private static void cubism$traceView(String view, CubePregen.@Nullable Progress progress, @Nullable StoringChunkProgressListener status) {
		if (!view.equals(LoadTraceClient.view)) {
			LoadTrace.event("client: visualizer shows " + view);
		}
		LoadTraceClient.view = view;
		LoadTraceClient.viewProgress = progress;
		LoadTraceClient.viewStatus = status;
	}

	@Unique
	private static CubePregen.@Nullable Progress cubism$pregen() {
		CubePregen.Progress progress = CubePregen.progress();
		return progress != null && progress.pregenTotal > 0 ? progress : null;
	}

	@Inject(method = "getFormattedProgress", at = @At("HEAD"), cancellable = true)
	private void cubism$pregenProgress(CallbackInfoReturnable<Component> cir) {
		CubePregen.Progress progress = cubism$pregen();
		if (progress != null && !progress.pregenFinished) {
			int pct = Mth.clamp(progress.pregenDone * 100 / progress.pregenTotal, 0, 100);
			cir.setReturnValue(Component.translatable("loading.progress", pct));
		}
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void cubism$poll(CallbackInfo ci) {
		CubePregen.Progress progress = CubePregen.progress();
		if (progress != null) {
			progress.poll();
		}
	}

	@Inject(method = "removed", at = @At("HEAD"))
	private void cubism$traceClose(CallbackInfo ci) {
		LoadTraceClient.loadingScreenClosed();
	}
}
