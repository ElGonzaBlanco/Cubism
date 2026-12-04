package dev.cubism.client.compat.iris;

import net.irisshaders.iris.shadows.ShadowRenderingState;

/**
 * Queries Iris shadow rendering state. Only load this class when Iris is present.
 */
public final class IrisLink {
	private IrisLink() {}

	public static boolean shadowsActive() {
		return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
	}
}
