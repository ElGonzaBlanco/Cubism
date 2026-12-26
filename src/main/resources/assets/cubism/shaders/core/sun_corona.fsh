#version 150

// ColorModulator: x = visibility, y = hdrScale, z = spaceFactor [0..1] (0 on planet, 1 in orbit/space), w = flareIntensity.
uniform vec4 ColorModulator;
uniform float SunTime;

in vec2 quadUv;

out vec4 fragColor;

float hash2(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash2(i);
    float b = hash2(i + vec2(1.0, 0.0));
    float c = hash2(i + vec2(0.0, 1.0));
    float d = hash2(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float coronaFbm(vec2 p) {
    float v = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 4; i++) {
        v += amp * noise2(p);
        p = p * 2.05 + vec2(13.7, 7.3);
        amp *= 0.5;
    }
    return v;
}

float dither(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return (fract((p3.x + p3.y) * p3.z) - 0.5) / 255.0;
}

void main() {
    float vis = ColorModulator.x;
    float hdr = ColorModulator.y;
    float spaceFactor = clamp(ColorModulator.z, 0.0, 1.0);
    float intensity = max(ColorModulator.w, 0.0);
    if (vis <= 0.001 || intensity <= 0.001) {
        discard;
    }

    float r = length(quadUv);
    if (r >= 0.99) {
        discard;
    }

    // Smooth radial window guarantees zero hard quad edges.
    float radialWindow = 1.0 - smoothstep(0.38, 0.97, r);
    radialWindow *= radialWindow;

    // Smooth organic solar corona plasma wisps (slowly animated, no camera lens-flare streaks or artificial spikes).
    vec2 dir = r > 1e-4 ? quadUv / r : vec2(1.0, 0.0);
    float t = SunTime * 0.35;
    float wispA = coronaFbm(dir * 3.1 + vec2(t * 0.25, -t * 0.18) + r * 1.4);
    float wispB = coronaFbm(dir * 5.8 - vec2(t * 0.16, t * 0.22) + r * 2.2);
    float wisps = smoothstep(0.28, 0.82, wispA * 0.62 + wispB * 0.38);

    // Layered thermal emission: intense white-gold chromosphere -> warm golden corona -> soft amber outer veil.
    float chromosphere = exp(-r * 6.8);
    float innerCorona  = exp(-r * 3.2) * (0.68 + 0.52 * wisps);
    float outerVeil    = exp(-r * 1.75) * (0.20 + 0.26 * wisps);

    float haloScale = mix(0.45, 1.0, spaceFactor);
    float wispScale = mix(0.22, 0.88, spaceFactor);

    vec3 deepAmber = vec3(1.0, 0.48, 0.10);
    vec3 warmGold  = vec3(1.0, 0.80, 0.34);
    vec3 hotWhite  = vec3(1.0, 0.98, 0.88);

    vec3 col = hotWhite * (chromosphere * 1.05 * haloScale);
    col += mix(warmGold, hotWhite, clamp(chromosphere * 1.1, 0.0, 1.0)) * (innerCorona * 0.62 * haloScale);
    col += mix(deepAmber, warmGold, clamp(wisps, 0.0, 1.0)) * (outerVeil * 0.58 * wispScale);

    col *= radialWindow * vis * intensity * hdr;
    float peak = max(col.r, max(col.g, col.b));
    if (peak <= 0.002) {
        discard;
    }

    col = max(col + dither(gl_FragCoord.xy), vec3(0.0));
    fragColor = vec4(col, 1.0);
}
