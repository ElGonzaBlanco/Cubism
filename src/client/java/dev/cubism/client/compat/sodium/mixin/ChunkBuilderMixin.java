package dev.cubism.client.compat.sodium.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.sodium.SeamFaces;
import dev.cubism.cube.SeamLayout;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caps per-face Sodium ChunkBuilder thread pools so 7 face managers do not spawn ~70 worker threads
 * and starve the integrated server or real-chunk loading.
 */
@Mixin(value = ChunkBuilder.class, remap = false)
public abstract class ChunkBuilderMixin {
	@Inject(method = "getThreadCount", at = @At("RETURN"), cancellable = true)
	private static void cubism$capFaceBuilderThreads(CallbackInfoReturnable<Integer> cir) {
		int face = SeamFaces.creatingFace();
		int base = cir.getReturnValueI();
		if (face < 0) {
			IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
			boolean isCube = SeamClient.layout != null || (server != null && SeamLayout.of(server.overworld()) != null);
			if (isCube) {
				cir.setReturnValue(Math.min(base, Math.clamp(base / 3, 2, 3)));
			}
			return;
		}
		int cap = face == SeamLayout.SPACE ? 1 : Math.clamp(base / 3, 2, 3);
		cir.setReturnValue(Math.min(base, cap));
	}
}
