#version 150

// TextureMat[0..2]: camera frame -> planet cube frame; TextureMat[3].xyz: camera pos in planet cube frame.
// ColorModulator.x: core half-size; ColorModulator.y: edge rounding; ColorModulator.z: orbit fade [0..1]; ColorModulator.w: Iris HDR scale.
// ModelOffset: sun direction in this planet's cube frame. AtmosphereColor: rgb + strength.
// LayerMode: 0.0 = volumetric outer atmosphere halo (behind planet); 1.0 = front atmospheric veil (over planet & clouds).
uniform mat4 TextureMat;
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform vec4 AtmosphereColor;
uniform float LayerMode;

in vec3 faceDirection;

out vec4 fragColor;

float planetSdf(vec3 p, float inner, float edge) {
    vec3 q = abs(p) - vec3(inner);
    return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0) - edge;
}

vec3 cubeNormal(vec3 p, float inner) {
    vec3 ex = p - clamp(p, -inner, inner);
    float len = length(ex);
    return len > 1e-4 ? ex / len : normalize(p + vec3(0.0, 1e-4, 0.0));
}

void main() {
    if (AtmosphereColor.a <= 0.001) {
        discard;
    }
    float inner = max(0.0, ColorModulator.x);
    float edge = max(1.0, ColorModulator.y);
    float planetRadius = inner + edge;
    float orbitFade = smoothstep(0.0, 0.25, ColorModulator.z);
    if (orbitFade <= 0.001) {
        discard;
    }

    float atmoThickness = max(34.0, planetRadius * 0.34 + 10.0);
    float boundR = (planetRadius + atmoThickness) * 1.73205;

    vec3 cam = TextureMat[3].xyz;
    vec3 dir = normalize(mat3(TextureMat) * faceDirection);
    vec3 sunDir = normalize(ModelOffset);

    float b = dot(cam, dir);
    float c = dot(cam, cam) - boundR * boundR;
    float disc = b * b - c;
    if (disc <= 0.0) {
        discard;
    }
    float sq = sqrt(disc);
    float lo = max(0.0, -b - sq);
    float hi = -b + sq;
    if (hi <= lo) {
        discard;
    }

    float angSize = planetRadius / max(length(cam), 1.0);
    float nearFactor = smoothstep(0.025, 0.16, angSize);
    float blueDom = smoothstep(0.0, 0.25, AtmosphereColor.b - AtmosphereColor.r);
    vec3 limbTint = mix(AtmosphereColor.rgb * 1.18 + vec3(0.14, 0.10, 0.04), vec3(0.42, 0.90, 1.0), blueDom * 0.80);
    vec3 sunsetTint = mix(AtmosphereColor.rgb * 1.28 + vec3(0.32, 0.10, 0.02), vec3(1.0, 0.45, 0.16), blueDom * 0.78);
    float hdrScale = max(ColorModulator.w, 1.0);

    // Front atmospheric veil pass: softly wraps sunlit limb & sunset terminator over terrain and clouds.
    if (LayerMode >= 0.5) {
        float t = lo;
        bool hit = false;
        for (int i = 0; i < 20; i++) {
            float d = planetSdf(cam + dir * t, inner, edge);
            if (d < 0.65) {
                hit = true;
                break;
            }
            t += max(d, 0.75);
            if (t > hi) {
                break;
            }
        }
        if (!hit) {
            discard;
        }
        vec3 pHit = cam + dir * t;
        vec3 normal = cubeNormal(pHit, inner);
        float sunDot = dot(normal, sunDir);
        float day = smoothstep(-0.22, 0.42, sunDot);
        float grazing = 1.0 - clamp(dot(normal, -dir), 0.0, 1.0);
        float terminator = exp(-pow((sunDot + 0.02) * 4.4, 2.0));

        float rim = pow(grazing, 2.6) * (0.28 + 0.72 * nearFactor);
        float diskHaze = (0.04 + 0.22 * pow(grazing, 1.6)) * day;
        float veilA = clamp((rim * 0.48 * day + diskHaze + terminator * (0.08 + 0.22 * pow(grazing, 1.8))) * AtmosphereColor.a, 0.0, 0.68) * orbitFade;
        if (veilA <= 0.002) {
            discard;
        }
        vec3 baseCol = mix(AtmosphereColor.rgb * 1.12, limbTint, pow(grazing, 1.9));
        vec3 col = mix(baseCol, sunsetTint * 1.15, clamp(terminator * 0.75, 0.0, 0.85));
        float light = mix(0.05, 1.12, day) + terminator * 0.35;
        float boost = mix(1.0, hdrScale, rim * day);
        fragColor = vec4(col * (light * boost * veilA), veilA);
        return;
    }

    // Outer volumetric Rayleigh/Mie scattering pass (drawn behind the solid planet silhouette).
    // Golden-section search locates the ray's closest approach to the rounded-cube planet surface.
    float gLo = lo;
    float gHi = hi;
    for (int i = 0; i < 16; i++) {
        float m1 = gLo + (gHi - gLo) * 0.381966;
        float m2 = gLo + (gHi - gLo) * 0.618034;
        if (planetSdf(cam + dir * m1, inner, edge) < planetSdf(cam + dir * m2, inner, edge)) {
            gHi = m2;
        } else {
            gLo = m1;
        }
    }

    float tClosest = 0.5 * (gLo + gHi);
    vec3 pMin = cam + dir * tClosest;
    float dMin = planetSdf(pMin, inner, edge);
    if (dMin >= atmoThickness) {
        discard;
    }

    // 10-step volumetric integration along the atmospheric chord centered on closest approach for rich optical depth.
    float halfChord = min(max(atmoThickness * 2.4, planetRadius * 0.65), 0.5 * (hi - lo));
    float s0 = max(lo, tClosest - halfChord);
    float s1 = min(hi, tClosest + halfChord);
    float stepLen = max((s1 - s0) / 10.0, 0.001);
    float scaleH = atmoThickness * 0.24;

    vec3 accumRgb = vec3(0.0);
    float accumOpt = 0.0;
    float miePhase = pow(max(dot(dir, sunDir), 0.0), 5.0);

    for (int i = 0; i < 10; i++) {
        float tSample = s0 + (float(i) + 0.5) * stepLen;
        vec3 p = cam + dir * tSample;
        float h = planetSdf(p, inner, edge);
        if (h < 0.0 || h >= atmoThickness) {
            continue;
        }
        float u = h / atmoThickness;
        float dens = exp(-h / scaleH) * (1.0 - u);
        vec3 n = cubeNormal(p, inner);
        float sDot = dot(n, sunDir);
        float sLit = smoothstep(-0.28, 0.42, sDot);
        float term = exp(-pow((sDot + 0.04) * 3.8, 2.0));
        float fwd = miePhase * smoothstep(-0.55, 0.25, sDot);

        vec3 sampleCol = mix(AtmosphereColor.rgb, limbTint, exp(-u * 3.5) * 0.72);
        sampleCol = mix(sampleCol, sunsetTint, clamp(term * 0.72 + fwd * 0.35, 0.0, 0.85));
        float sampleLight = mix(0.03, 1.18, sLit) + term * 0.28 + fwd * 0.65;

        float w = dens * (stepLen / atmoThickness);
        accumRgb += sampleCol * sampleLight * w;
        accumOpt += w;
    }

    float uMin = clamp(max(dMin, 0.0) / atmoThickness, 0.0, 1.0);
    vec3 normalMin = cubeNormal(pMin, inner);
    float sunDotMin = dot(normalMin, sunDir);
    float sunLitMin = smoothstep(-0.26, 0.44, sunDotMin);
    float innerLimb = exp(-uMin * mix(3.2, 5.8, nearFactor)) * (1.0 - uMin) * mix(0.45, 1.0, nearFactor);
    float outerHalo = exp(-uMin * 2.15) * (1.0 - uMin);

    float opticalAlpha = 1.0 - exp(-accumOpt * AtmosphereColor.a * 2.35);
    float limbAlpha = innerLimb * clamp(AtmosphereColor.a * 1.25, 0.25, 0.90);
    float haloAlpha = outerHalo * AtmosphereColor.a * mix(0.28, 0.52, nearFactor);
    float lightGate = smoothstep(0.02, 0.24, mix(0.03, 1.15, sunLitMin) + miePhase * 0.55);

    float a = clamp(max(opticalAlpha, haloAlpha + limbAlpha * 0.75) * lightGate, 0.0, 1.0) * orbitFade;
    if (a <= 0.002) {
        discard;
    }

    vec3 volRgb = accumOpt > 1e-4 ? (accumRgb / accumOpt) * opticalAlpha : vec3(0.0);
    vec3 rimRgb = limbTint * (mix(0.04, 1.20, sunLitMin) * mix(1.0, hdrScale, innerLimb * sunLitMin)) * limbAlpha;
    vec3 outRgb = (volRgb * 0.85 + rimRgb * 0.75 + AtmosphereColor.rgb * (haloAlpha * 0.35 * mix(0.04, 1.0, sunLitMin))) * orbitFade;
    fragColor = vec4(outRgb, a);
}
