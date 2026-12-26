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
    vec2 uv;
    if (a.x >= a.y && a.x >= a.z) {
        uv = localPos.yz;
    } else if (a.y >= a.z) {
        uv = localPos.xz;
    } else {
        uv = localPos.xy;
    }

    // Purely self-luminous animated convective solar granulation (never darkened by face axis or view angle).
    float t = SunTime;
    vec3 warp = vec3(
        solarFbm(localPos * 2.4 + vec3(t * 0.16, -t * 0.11, t * 0.09)),
        solarFbm(localPos * 2.4 + vec3(-t * 0.12, t * 0.15, -t * 0.10) + 19.3),
        solarFbm(localPos * 2.4 + vec3(t * 0.08, t * 0.13, -t * 0.14) + 37.1)
    );
    float gran = solarFbm(localPos * 4.2 + warp * 1.35 + vec3(0.0, t * 0.22, 0.0));
    float fine = noise3(floor(localPos * 12.0 + 0.5) * 0.65 + vec3(0.0, floor(t * 1.5) * 0.08, 0.0));
    float plasma = clamp(gran * 0.78 + fine * 0.22, 0.0, 1.0);
    float hotspot = smoothstep(0.45, 0.84, plasma);

    vec3 moltenAmber = vec3(1.0, 0.60, 0.14);
    vec3 solarGold   = vec3(1.0, 0.87, 0.36);
    vec3 whiteHot    = vec3(1.0, 0.99, 0.90);

    vec3 col = mix(moltenAmber, solarGold, smoothstep(0.14, 0.62, plasma));
    col = mix(col, whiteHot, clamp(hotspot * 0.78 + 0.14, 0.0, 0.96));

    // Bright incandescent rim along cube edges so all six faces stay radiant from every viewing angle.
    float edge = smoothstep(0.76, 1.0, max(abs(uv.x), abs(uv.y)));
    col = mix(col, whiteHot, edge * 0.36);

    float intensity = mix(1.04, 1.24, hotspot) * ColorModulator.y;
    fragColor = vec4(col * intensity, visibility);
}
