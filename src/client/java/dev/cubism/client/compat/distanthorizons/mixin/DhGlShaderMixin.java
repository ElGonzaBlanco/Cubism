package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.common.render.openGl.glObject.shader.GlShader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Injects 45-degree wedge and outer-box clipping into Distant Horizons' non-shader terrain fragment shader.
 */
@Mixin(value = GlShader.class, remap = false)
public abstract class DhGlShaderMixin {
	private static final String UNIFORMS = """
		uniform int uCubismActive;
		uniform vec3 uCubismFaceOrigin;
		uniform float uCubismCore;
		""";

	private static final String CLIP = """
		    fragColor = vertexColor;
		    if (uCubismActive != 0) {
		        vec3 cubismRel = vertexWorldPos - uCubismFaceOrigin;
		        if (max(abs(cubismRel.x), max(abs(cubismRel.y), abs(cubismRel.z))) > uCubismCore + 96.0
		            || cubismRel.y < max(abs(cubismRel.x), abs(cubismRel.z)) - 0.5) {
		            discard;
		        }
		    }
		""";

	@Inject(method = "loadFile", at = @At("RETURN"), cancellable = true)
	private static void cubism$patchDhTerrainFrag(String path, boolean absolutePath, CallbackInfoReturnable<String> cir) {
		if (path == null || !path.endsWith("assets/distanthorizons/shaders/terrain/gl/frag.frag")) {
			return;
		}
		String src = cir.getReturnValue();
		if (src == null || src.contains("uCubismActive")) {
			return;
		}
		String patched = src
			.replace("void main()", UNIFORMS + "\nvoid main()")
			.replace("    fragColor = vertexColor;\n", CLIP)
			.replace("    fragColor = vertexColor;\r\n", CLIP);
		cir.setReturnValue(patched);
	}
}
