package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Skips unuploaded section buffers in vanilla rendering; disabled when Sodium overwrites {@code renderSectionLayer}. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererVanillaMixin {
	@WrapOperation(
		method = "renderSectionLayer",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;draw()V")
	)
	private void cubism$skipUnuploadedBuffer(VertexBuffer buffer, Operation<Void> original) {
		if (buffer.getFormat() != null) {
			original.call(buffer);
		}
	}
}
