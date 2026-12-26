package dev.cubism.client.compat.sodium;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

/**
 * Patches Sodium's terrain shaders for:
 * 1) Cross-seam lightmap blending along cube edges ({@code block_layer_opaque.vsh}).
 * 2) Unified {@code cubism:space} sunlight + Overworld-cube shadow ({@code block_layer_opaque.vsh} / {@code .fsh}).
 */
public final class TerrainShaderPatch {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final String SAMPLER = "uniform sampler2D u_LightTex; // The light map texture sampler";
	private static final String LIGHT = "    v_Color = _vert_color * texture(u_LightTex, _vert_tex_light_coord);";
	private static final String FRAG_IN = "in vec4 v_Color; // The interpolated vertex color";
	private static final String FRAG_COLOR = "    color *= v_Color; // Apply per-vertex color modulator";

	private TerrainShaderPatch() {}

	public static String patch(ResourceLocation location, String source) {
		if (source == null || !location.getNamespace().equals("sodium")) {
			return source;
		}
		if (location.getPath().equals("shaders/blocks/block_layer_opaque.vsh")) {
			return patchVert(source);
		}
		if (location.getPath().equals("shaders/blocks/block_layer_opaque.fsh")) {
			return patchFrag(source);
		}
		return source;
	}

	private static String patchVert(String source) {
		String text = source.replace("\r\n", "\n");
		if (!text.contains(SAMPLER) || !text.contains(LIGHT)) {
			LOGGER.warn("Cubism could not patch the terrain vertex shader of Sodium: the light will step at the edges of the cube");
			return source;
		}
		text = text.replace(SAMPLER, SAMPLER + "\n"
			+ "uniform sampler2D u_LightTex1;\n"
			+ "uniform sampler2D u_LightTex2;\n"
			+ "uniform sampler2D u_LightTex3;\n"
			+ "uniform sampler2D u_LightTex4;\n"
			+ "uniform vec4 u_CubismBlendFrame;\n"
			+ "uniform vec4 u_CubismSpaceSun;\n"
			+ "uniform vec4 u_CubismSpaceCam;\n"
			+ "uniform mat4 u_CubismInvView;\n"
			+ "out vec3 v_CubismWorldPos;\n"
			+ "out vec3 v_CubismBlockLight;");
		return text.replace(LIGHT, String.join("\n",
			"    vec4 cubismLight = texture(u_LightTex, _vert_tex_light_coord);",
			"    if (u_CubismBlendFrame.w > 0.0) {",
			"        vec3 cubismLocal = u_CubismBlendFrame.xyz + position;",
			"        vec4 cubismWeights = 0.5 * (1.0 - clamp(vec4(",
			"            cubismLocal.y - cubismLocal.x, cubismLocal.y + cubismLocal.x,",
			"            cubismLocal.y - cubismLocal.z, cubismLocal.y + cubismLocal.z) / u_CubismBlendFrame.w, 0.0, 1.0));",
			"        float cubismTotal = cubismWeights.x + cubismWeights.y + cubismWeights.z + cubismWeights.w;",
			"        if (cubismTotal > 0.0) {",
			"            vec4 cubismOther = texture(u_LightTex1, _vert_tex_light_coord) * cubismWeights.x",
			"                + texture(u_LightTex2, _vert_tex_light_coord) * cubismWeights.y",
			"                + texture(u_LightTex3, _vert_tex_light_coord) * cubismWeights.z",
			"                + texture(u_LightTex4, _vert_tex_light_coord) * cubismWeights.w;",
			"            cubismLight = mix(cubismLight, cubismOther / cubismTotal, min(cubismTotal, 1.0));",
			"        }",
			"    }",
			"    if (u_CubismSpaceSun.w > 0.5) {",
			"        vec3 cubismViewPos = (u_ModelViewMatrix * vec4(position, 1.0)).xyz;",
			"        v_CubismWorldPos = u_CubismSpaceCam.xyz + (mat3(u_CubismInvView) * cubismViewPos);",
			"        v_CubismBlockLight = texture(u_LightTex, vec2(0.03125, _vert_tex_light_coord.y)).rgb;",
			"        v_Color = _vert_color;",
			"    } else {",
			"        v_CubismWorldPos = vec3(0.0);",
			"        v_CubismBlockLight = vec3(0.0);",
			"        v_Color = _vert_color * cubismLight;",
			"    }"));
	}

	private static String patchFrag(String source) {
		String text = source.replace("\r\n", "\n");
		if (!text.contains(FRAG_IN) || !text.contains(FRAG_COLOR)) {
			LOGGER.warn("Cubism could not patch the terrain fragment shader of Sodium for space lighting");
			return source;
		}
		text = text.replace(FRAG_IN, String.join("\n",
			FRAG_IN,
			"in vec3 v_CubismWorldPos;",
			"in vec3 v_CubismBlockLight;",
			"uniform vec4 u_CubismSpaceSun;",
			"uniform vec4 u_CubismSpaceCam;",
			"uniform vec3 u_CubismPlanetCenter;",
			"",
			"float cubismSpacePlanetShadow(vec3 worldPos, vec3 sunDir, float distToSun) {",
			"    vec3 oc = worldPos - u_CubismPlanetCenter;",
			"    float r = max(u_CubismSpaceCam.w * 1.12, 1.0);",
			"    float b = dot(oc, sunDir);",
			"    if (b >= 0.0) return 1.0;",
			"    float c = dot(oc, oc) - r * r;",
			"    float disc = b * b - c;",
			"    if (disc <= 0.0) return 1.0;",
			"    float sq = sqrt(disc);",
			"    float enterT = -b - sq;",
			"    float exitT = -b + sq;",
			"    if (exitT <= 0.0 || enterT > distToSun) return 1.0;",
			"    float penumbra = 1.0 - smoothstep(0.0, 32.0, exitT - max(enterT, 0.0));",
			"    return mix(0.08, 1.0, penumbra);",
			"}"));
		return text.replace(FRAG_COLOR, String.join("\n",
			FRAG_COLOR,
			"    if (u_CubismSpaceSun.w > 0.5) {",
			"        float sunDist = length(v_CubismWorldPos);",
			"        vec3 sunDir = sunDist > 1.0 ? -v_CubismWorldPos / sunDist : normalize(u_CubismSpaceSun.xyz);",
			"        vec3 crossN = cross(dFdx(v_CubismWorldPos), dFdy(v_CubismWorldPos));",
			"        vec3 worldNormal = dot(crossN, crossN) > 1e-10 ? normalize(crossN) : vec3(0.0, 1.0, 0.0);",
			"        vec3 viewDir = normalize(u_CubismSpaceCam.xyz - v_CubismWorldPos);",
			"        if (dot(worldNormal, viewDir) < 0.0) {",
			"            worldNormal = -worldNormal;",
			"        }",
			"        float ndotl = dot(worldNormal, sunDir);",
			"        float direct = max(ndotl, 0.0);",
			"        float wrap = clamp(ndotl * 0.5 + 0.5, 0.0, 1.0);",
			"        float shadow = cubismSpacePlanetShadow(v_CubismWorldPos, sunDir, sunDist);",
			"        float fresnel = pow(1.0 - clamp(dot(worldNormal, viewDir), 0.0, 1.0), 2.8);",
			"        float sunRimGate = 0.65 * smoothstep(-0.35, 0.45, ndotl) + 0.35 * pow(max(dot(-viewDir, sunDir), 0.0), 2.5);",
			"        vec3 spaceLight = vec3(0.11, 0.14, 0.22) * (0.90 + 0.30 * wrap)",
			"            + vec3(1.42, 1.28, 1.04) * (1.02 * direct * shadow)",
			"            + vec3(1.10, 0.86, 0.48) * (fresnel * sunRimGate * shadow * 0.36);",
			"        vec3 spaceLit = color.rgb * spaceLight;",
			"        color.rgb = max(spaceLit, color.rgb * v_CubismBlockLight);",
			"    }"));
	}
}
