#version 150

// ColorModulator: x = visibility, y = hdrScale, z = spaceFlare [0..1] (0 on planet, 1 in orbit/space), w = flareIntensity.
uniform vec4 ColorModulator;

in vec2 quadUv;

out vec4 fragColor;

float dither(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return (fract((p3.x + p3.y) * p3.z) - 0.5) / 255.0;
}

void main() {
    float vis = ColorModulator.x;
    float hdr = ColorModulator.y;
    float spaceFlare = clamp(ColorModulator.z, 0.0, 1.0);
    float intensity = max(ColorModulator.w, 0.0);
    if (vis <= 0.001 || intensity <= 0.001) {
        discard;
    }

    // Quad is stretched wider horizontally (aspect 2.3:1) so the anamorphic streak and silky rays never clip.
    vec2 radialUv = vec2(quadUv.x * 2.3, quadUv.y);
    float r = length(radialUv);
    float radialWindow = 1.0 - smoothstep(0.45, 0.98, r);
    float xWindow = 1.0 - smoothstep(0.62, 1.0, abs(quadUv.x));
    float yWindow = 1.0 - smoothstep(0.58, 1.0, abs(quadUv.y));

    // Silky radial golden bloom aura feeding real HDR bloom
    float coreFalloff = 1.0 / (r * 5.0 + 1.0);
    coreFalloff *= coreFalloff;
    float midGlow = exp(-r * 3.2);
    float outerBloom = exp(-r * 1.75) * 0.26;
    float corona = (coreFalloff * 1.25 + midGlow * 0.54 + outerBloom) * radialWindow;

    // Organic, uneven multi-frequency golden sun rays (no uniform cartoon spokes)
    float angle = atan(radialUv.y, radialUv.x);
    float w1 = 0.5 + 0.5 * sin(angle * 7.0  + 0.35);
    float w2 = 0.5 + 0.5 * sin(angle * 13.0 - 1.15);
    float w3 = 0.5 + 0.5 * sin(angle * 23.0 + 2.40);
    float w4 = 0.5 + 0.5 * sin(angle * 37.0 - 0.70);
    float broadRays = pow(w1 * 0.55 + w2 * 0.45, 2.2);
    float fineRays  = pow(w2 * 0.38 + w3 * 0.34 + w4 * 0.28, 3.0);
    float rayMask = (broadRays * 0.55 + fineRays * 0.70) * smoothstep(0.04, 0.16, r) * radialWindow;
    float rays = rayMask * (exp(-r * 2.25) * 0.65 + exp(-r * 1.35) * 0.25);

    // Smooth screen-aligned horizontal anamorphic lens streak in space (off on planet surfaces)
    float anamorphicGate = smoothstep(0.22, 0.85, spaceFlare);
    float streakCore = exp(-abs(quadUv.y) * 34.0) * exp(-abs(quadUv.x) * 2.2);
    float streakHalo = exp(-abs(quadUv.y) * 11.0) * exp(-abs(quadUv.x) * 3.0) * 0.28;
    float streak = (streakCore + streakHalo) * xWindow * yWindow * anamorphicGate;

    float coronaScale = mix(0.25, 1.0, spaceFlare);
    float rayScale = mix(0.04, 0.82, spaceFlare);

    vec3 warmGold = vec3(1.0, 0.76, 0.32);
    vec3 hotCream = vec3(1.0, 0.97, 0.86);
    vec3 streakCol = mix(vec3(0.64, 0.68, 1.0), vec3(1.0, 0.88, 0.68), exp(-abs(quadUv.x) * 4.2));

    vec3 col = mix(warmGold, hotCream, clamp(coreFalloff * 1.35, 0.0, 1.0)) * (corona * coronaScale);
    col += mix(warmGold, hotCream, clamp(exp(-r * 4.0), 0.0, 1.0)) * (rays * rayScale);
    col += streakCol * (streak * 0.40);

    col *= vis * intensity * hdr;
    float peak = max(col.r, max(col.g, col.b));
    if (peak <= 0.002) {
        discard;
    }

    col = max(col + dither(gl_FragCoord.xy), vec3(0.0));
    fragColor = vec4(col, 1.0);
}
