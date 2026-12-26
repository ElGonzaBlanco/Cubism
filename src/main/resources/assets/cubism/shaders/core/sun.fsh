#version 150

// ColorModulator: x = rainFade, y = hdrScale (1.0 vanilla, >1.0 Iris HDR), z = horizonFade, w = overall alpha.
uniform mat4 ModelViewMat;
uniform vec4 ColorModulator;
uniform float SunTime;

in vec3 localPos;
in vec3 viewPos;

out vec4 fragColor;

float hash3(vec3 p) {
    p = fract(p * 0.3183099 + vec3(0.11, 0.23, 0.37));
    p *= 17.0;
    return fract(p.x * p.y * p.z * (p.x + p.y + p.z));
}

float noise3(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(mix(hash3(i + vec3(0, 0, 0)), hash3(i + vec3(1, 0, 0)), f.x),
            mix(hash3(i + vec3(0, 1, 0)), hash3(i + vec3(1, 1, 0)), f.x), f.y),
        mix(mix(hash3(i + vec3(0, 0, 1)), hash3(i + vec3(1, 0, 1)), f.x),
            mix(hash3(i + vec3(0, 1, 1)), hash3(i + vec3(1, 1, 1)), f.x), f.y),
        f.z
    );
}

float solarFbm(vec3 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * noise3(p);
        p = p * 2.08 + vec3(7.1, 13.4, 5.7);
        a *= 0.5;
    }
    return v;
}

void main() {
    float visibility = ColorModulator.x * ColorModulator.z * ColorModulator.w;
    if (visibility <= 0.001) {
        discard;
    }

    vec3 a = abs(localPos);
    vec3 n;
    vec2 uv;
    float axisShade;
    if (a.x >= a.y && a.x >= a.z) {
        n = vec3(sign(localPos.x), 0.0, 0.0);
        uv = localPos.yz;
        axisShade = 0.74;
    } else if (a.y >= a.z) {
        n = vec3(0.0, sign(localPos.y), 0.0);
        uv = localPos.xz;
        axisShade = 1.0;
    } else {
        n = vec3(0.0, 0.0, sign(localPos.z));
        uv = localPos.xy;
        axisShade = 0.52;
    }

    vec3 viewNormal = normalize(mat3(ModelViewMat) * n);
    float facing = clamp(dot(viewNormal, -normalize(viewPos)), 0.0, 1.0);
    float shade = clamp(0.45 * axisShade + 0.55 * facing, 0.0, 1.0);

    // Animated convective solar granulation + incandescent plasma ridges (Minecraft-friendly subtle voxel feel).
    float t = SunTime;
    vec3 warp = vec3(
        solarFbm(localPos * 2.4 + vec3(t * 0.16, -t * 0.11, t * 0.09)),
        solarFbm(localPos * 2.4 + vec3(-t * 0.12, t * 0.15, -t * 0.10) + 19.3),
        solarFbm(localPos * 2.4 + vec3(t * 0.08, t * 0.13, -t * 0.14) + 37.1)
    );
    float gran = solarFbm(localPos * 4.2 + warp * 1.35 + vec3(0.0, t * 0.22, 0.0));
    float fine = noise3(floor(localPos * 12.0 + 0.5) * 0.65 + vec3(0.0, floor(t * 1.5) * 0.08, 0.0));
    float plasma = clamp(gran * 0.78 + fine * 0.22, 0.0, 1.0);
    float hotspot = smoothstep(0.56, 0.86, plasma);
    float sunspot = smoothstep(0.26, 0.14, gran);

    vec3 deepOrange = vec3(1.0, 0.36, 0.04);
    vec3 solarGold  = vec3(1.0, 0.74, 0.20);
    vec3 whiteHot   = vec3(1.0, 0.98, 0.85);

    vec3 col = mix(deepOrange, solarGold, smoothstep(0.20, 0.64, plasma));
    col = mix(col, whiteHot, clamp(hotspot * 0.68 + pow(shade, 1.35) * 0.26, 0.0, 0.92));
    col = mix(col, vec3(0.76, 0.22, 0.03), sunspot * 0.52);

    // Limb brightening along cube edges for dramatic fiery silhouette.
    float edge = smoothstep(0.76, 1.0, max(abs(uv.x), abs(uv.y)));
    float fresnel = pow(1.0 - facing, 2.2);
    col = mix(col, vec3(1.0, 0.92, 0.62), clamp(edge * 0.30 + fresnel * 0.28, 0.0, 0.58));

    float intensity = mix(0.76, 1.18, clamp(shade * 0.58 + hotspot * 0.52, 0.0, 1.0)) * ColorModulator.y;
    fragColor = vec4(col * intensity, visibility);
}
