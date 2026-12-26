package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.common.render.openGl.glObject.shader.GlShader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Injects 45-degree wedge/outer-box clipping and {@code cubism:space} sunlight + planet-shadow shading
 * into Distant Horizons' non-shader terrain vertex and fragment shaders.
 */
@Mixin(value = GlShader.class, remap = false)
public abstract class DhGlShaderMixin {
	private static final String FRAG_UNIFORMS = """
		in vec3 vCubismBlockLight;
		uniform int uCubismActive;
		uniform vec3 uCubismFaceOrigin;
		uniform float uCubismCore;
		uniform int uCubismSpace;
		uniform vec3 uCubismSpaceSun;
		uniform vec3 uCubismCamPos;
		uniform vec3 uCubismPlanetCenter;
		uniform float uCubismPlanetRadius;

		vec3 cubismSpaceNormal(uint idx) {
		    if (idx == 0u) return vec3(0.0, -1.0, 0.0);
		    if (idx == 1u) return vec3(0.0,  1.0, 0.0);
		    if (idx == 2u) return vec3(0.0,  0.0, -1.0);
		    if (idx == 3u) return vec3(0.0,  0.0,  1.0);
		    if (idx == 4u) return vec3(-1.0, 0.0, 0.0);
		    return vec3(1.0, 0.0, 0.0);
		}

		float cubismSpacePlanetShadow(vec3 worldPos, vec3 sunDir, float distToSun) {
		    vec3 oc = worldPos - uCubismPlanetCenter;
		    float r = max(uCubismPlanetRadius * 1.12, 1.0);
		    float b = dot(oc, sunDir);
		    if (b >= 0.0) return 1.0;
		    float c = dot(oc, oc) - r * r;
		    float disc = b * b - c;
		    if (disc <= 0.0) return 1.0;
		    float sq = sqrt(disc);
		    float enterT = -b - sq;
		    float exitT = -b + sq;
		    if (exitT <= 0.0 || enterT > distToSun) return 1.0;
		    float penumbra = 1.0 - smoothstep(0.0, 32.0, exitT - max(enterT, 0.0));
		    return mix(0.08, 1.0, penumbra);
		}
		""";

	private static final String CLIP = """
		    fragColor = vertexColor;
		    if (uCubismActive != 0) {
		        vec3 cubismRel = vertexWorldPos - uCubismFaceOrigin;
		        if (max(abs(cubismRel.x), max(abs(cubismRel.y), abs(cubismRel.z))) > uCubismCore
		            || cubismRel.y < max(abs(cubismRel.x), abs(cubismRel.z))) {
		            discard;
		        }
		    }
		""";

	private static final String SPACE_FRAG_END = """
		        applyNoise(fragColor, viewDist);
		    }
		    if (uCubismSpace != 0) {
		        vec3 worldPos = vertexWorldPos + uCubismCamPos;
		        float sunDist = length(worldPos);
		        vec3 sunDir = sunDist > 1.0 ? -worldPos / sunDist : normalize(uCubismSpaceSun);
		        vec3 viewDir = normalize(-vertexWorldPos);
		        vec3 n = cubismSpaceNormal(vNormalIndex);
		        float ndotl = dot(n, sunDir);
		        float direct = max(ndotl, 0.0);
		        float wrap = clamp(ndotl * 0.5 + 0.5, 0.0, 1.0);
		        float shadow = cubismSpacePlanetShadow(worldPos, sunDir, sunDist);
		        float fresnel = pow(1.0 - clamp(dot(n, viewDir), 0.0, 1.0), 2.8);
		        float sunRimGate = 0.65 * smoothstep(-0.35, 0.45, ndotl) + 0.35 * pow(max(dot(-viewDir, sunDir), 0.0), 2.5);
		        vec3 spaceLight = vec3(0.11, 0.14, 0.22) * (0.90 + 0.30 * wrap)
		            + vec3(1.42, 1.28, 1.04) * (1.02 * direct * shadow)
		            + vec3(1.10, 0.86, 0.48) * (fresnel * sunRimGate * shadow * 0.36);
		        vec3 spaceLit = fragColor.rgb * spaceLight;
		        fragColor.rgb = max(spaceLit, fragColor.rgb * vCubismBlockLight);
		    }
		}""";

	@Inject(method = "loadFile", at = @At("RETURN"), cancellable = true)
	private static void cubism$patchDhTerrain(String path, boolean absolutePath, CallbackInfoReturnable<String> cir) {
		if (path == null) {
			return;
		}
		String src = cir.getReturnValue();
		if (src == null) {
			return;
		}
		if (path.endsWith("assets/distanthorizons/shaders/terrain/gl/vert.vert")) {
			if (src.contains("uCubismSpace")) {
				return;
			}
			String normalized = src.replace("\r\n", "\n");
			String patched = normalized
				.replace("out vec4 vertexColor;\n", "out vec4 vertexColor;\nout vec3 vCubismBlockLight;\n")
				.replace("uniform bool uIsWhiteWorld;\n", "uniform bool uIsWhiteWorld;\nuniform int uCubismSpace;\n")
				.replace(
					"    vertexColor = vec4(texture(uLightMap, vec2(skyLight, blockLight)).xyz, 1.0);",
					"    vCubismBlockLight = texture(uLightMap, vec2(0.03125, blockLight)).xyz;\n"
					+ "    vertexColor = uCubismSpace != 0 ? vec4(1.0) : vec4(texture(uLightMap, vec2(skyLight, blockLight)).xyz, 1.0);"
				);
			cir.setReturnValue(patched);
			return;
		}
		if (!path.endsWith("assets/distanthorizons/shaders/terrain/gl/frag.frag") || src.contains("uCubismActive")) {
			return;
		}
		String normalized = src.replace("\r\n", "\n");
		String patched = normalized
			.replace("void main()", FRAG_UNIFORMS + "\nvoid main()")
			.replace("    fragColor = vertexColor;\n", CLIP)
			.replace("        applyNoise(fragColor, viewDist);\n    }\n}", SPACE_FRAG_END);
		cir.setReturnValue(patched);
	}
}
