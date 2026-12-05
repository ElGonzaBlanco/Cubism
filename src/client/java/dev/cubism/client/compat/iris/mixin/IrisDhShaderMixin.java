package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import net.irisshaders.iris.compat.dh.IrisLodRenderProgram;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gives a folded face the frame of its own face in Iris's Distant Horizons terrain shader program, see {@link IrisFaceUniforms}. */
@Mixin(value = IrisLodRenderProgram.class, remap = false)
public abstract class IrisDhShaderMixin {
	@Shadow @Final private int id;

	@ModifyVariable(method = "fillUniformData", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private Matrix4fc cubism$foldModelView(Matrix4fc modelView) {
		int[] m = SeamClient.IRIS ? IrisFaceUniforms.activeMotion() : null;
		if (m == null) {
			return modelView;
		}
		Matrix4f turn = new Matrix4f(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, 0, 0, 0, 1);
		return new Matrix4f(modelView).mul(turn);
	}

	@Inject(method = "fillUniformData", at = @At("RETURN"))
	private void cubism$faceFrame(CallbackInfo ci) {
		if (SeamClient.IRIS) {
			IrisFaceUniforms.onSetup(this.id);
		}
	}
}
