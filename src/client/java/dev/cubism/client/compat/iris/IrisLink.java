package dev.cubism.client.compat.iris;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.gl.blending.DepthColorStorage;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.shadows.ShadowRenderingState;

/**
 * Queries and coordinates with Iris rendering state. Only load this class when Iris is present.
 */
public final class IrisLink {
	private IrisLink() {}

	public static boolean shadowsActive() {
		return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
	}

	public static boolean shaderPackActive() {
		return IrisApi.getInstance().isShaderPackInUse();
	}

	/**
	 * Iris's {@code MixinShaderInstance} disables color/depth writes on unknown {@code ShaderInstance}s when
	 * {@code allowUnknownShaders=false}. Unlock them and bind the pipeline's default framebuffer so the planet mesh draws.
	 */
	public static void allowCustomSkyShader() {
		WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
		if (pipeline instanceof IrisRenderingPipeline irp && !ShadowRenderingState.areShadowsCurrentlyBeingRendered()) {
			DepthColorStorage.unlockDepthColor();
			if (!dev.cubism.client.render.SkyReflectionAtlas.isCapturing()) {
				irp.bindDefault();
			}
		}
	}
}
