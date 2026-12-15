#version 150

in vec2 texCoord0;
in vec4 vertexColor;

uniform float PlasmaTime;
uniform float PlasmaIntensity;
uniform vec3 AtmoTint;

out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float valueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

void main() {
    float u = texCoord0.x;
    float v = texCoord0.y;
    float t = PlasmaTime * 4.2;

    // Two-octave scrolling turbulence along the slipstream
    float broad = valueNoise(vec2(u * 4.0, v * 1.3 - t * 1.15));
    float fine = valueNoise(vec2(u * 8.5, v * 2.6 - t * 2.4));
    float turb = mix(broad, fine, 0.38);

    float cutoff = max(0.05, 0.96 * PlasmaIntensity + (turb - 0.5) * 0.28);
    float fade = smoothstep(1.0, 0.0, v / cutoff);
    if (fade <= 0.002) {
        discard;
    }

    float f = clamp(v / cutoff, 0.0, 1.0);

    // Classic 5-stop atmospheric plasma ramp, subtly tinted by planet atmosphere color in the mid/outer wake
    vec3 cShock = vec3(1.00, 0.97, 0.86);
    vec3 cPeach = vec3(1.00, 0.72, 0.44);
    vec3 cMagenta = mix(vec3(0.95, 0.36, 0.72), AtmoTint * 1.15, 0.22);
    vec3 cViolet = mix(vec3(0.60, 0.22, 0.88), AtmoTint * 0.95, 0.28);
    vec3 cWake = mix(vec3(0.20, 0.34, 0.95), AtmoTint * 0.85, 0.35);

    vec3 col;
    if (f < 0.20) {
        col = mix(cShock, cPeach, f / 0.20);
    } else if (f < 0.55) {
        col = mix(cPeach, cMagenta, (f - 0.20) / 0.35);
    } else if (f < 0.80) {
        col = mix(cMagenta, cViolet, (f - 0.55) / 0.25);
    } else {
        col = mix(cViolet, cWake, (f - 0.80) / 0.20);
    }

    col *= 0.85 + 0.30 * turb;

    // Leading-edge incandescent shock flare near the hull
    float flare = (1.0 - smoothstep(0.0, 0.16, v)) * 0.65 * PlasmaIntensity;
    vec3 finalRgb = mix(col, vec3(1.0, 0.98, 0.92), flare);
    float finalAlpha = clamp(pow(fade, 1.35) * 0.90 * PlasmaIntensity * vertexColor.a + flare * 0.38, 0.0, 1.0);

    fragColor = vec4(finalRgb * vertexColor.rgb, finalAlpha);
}
