#version 150

// ColorModulator.x: core half-size; ColorModulator.y: edge rounding; ColorModulator.z: orbit fade; ColorModulator.w: drift time.
// ModelOffset: sun direction in this planet's cube frame. AtmosphereColor: rgb + strength.
// LayerMode: <10 = rocky planet (1 or 2 cloud decks); >=10 = gas giant (zonal storm bands + high cirrus).
uniform mat4 TextureMat;
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform vec4 AtmosphereColor;
uniform float CloudHdr;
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

float hash3(vec3 p) {
    p = fract(p * 0.3183099 + vec3(0.1, 0.2, 0.3));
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

float fbm(vec3 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * noise3(p);
        p = p * 2.05 + vec3(13.7, 7.3, 19.1);
        a *= 0.5;
    }
    return v;
}

// Sphere-traces from tStart up to tMax to find the outer entry of the rounded-cube shell at altitude shellAlt.
float traceShell(vec3 cam, vec3 dir, float tStart, float tMax, float inner, float edge, float shellAlt) {
    float t = tStart;
    for (int i = 0; i < 18; i++) {
        float d = planetSdf(cam + dir * t, inner, edge) - shellAlt;
        if (d < 0.35) {
            return t;
        }
        t += d;
        if (t > tMax) {
            return -1.0;
        }
    }
    return -1.0;
}

vec4 shadeCloudPoint(
    vec3 pCloud, vec3 sunDir, float inner, float planetRadius, float drift,
    float blueDom, float orbitFade, bool upperLayer, bool gasGiant
) {
    vec3 normal = cubeNormal(pCloud, inner);
    float scaleBase = upperLayer ? 4.4 : 3.4;
    float scale = scaleBase / max(32.0, planetRadius);
    float n;
    float cloud;
    vec3 samplePos;
    vec3 driftOffset;

    if (gasGiant) {
        // Swirling zonal jet streams along cube diagonal latitude + turbulent oval storms.
        vec3 axis = vec3(0.57735027);
        float lat = dot(normal, axis);
        float bandSpeed = upperLayer ? drift * 1.75 : drift * 1.15;
        float phaseOff = upperLayer ? 2.1 : 0.0;
        float stormMix = upperLayer ? 0.62 : 0.46;
        vec3 swirl = pCloud * scale;
        float warp = fbm(swirl * 1.4 + vec3(bandSpeed * 0.6, 0.0, -bandSpeed * 0.4));
        float zonal = 0.5 + 0.5 * sin(lat * 16.0 + warp * 2.8 + phaseOff);
        float storm = fbm(swirl * vec3(1.1, 2.2, 1.1) + vec3(bandSpeed, bandSpeed * 0.25, -bandSpeed * 0.5));
        n = mix(zonal, storm, stormMix);
        if (upperLayer) {
            cloud = smoothstep(0.50, 0.76, n);
        } else {
            cloud = smoothstep(0.34, 0.66, n);
        }
        samplePos = pCloud;
        driftOffset = vec3(bandSpeed, 0.0, -bandSpeed * 0.5);
    } else if (upperLayer) {
        // High-altitude wispy cirrus streaks drifting faster on a cross-wind.
        vec3 stretched = vec3(pCloud.x * 0.68, pCloud.y * 1.15, pCloud.z * 0.85);
        driftOffset = vec3(drift * 1.65 + 21.4, drift * 0.18, -drift * 0.55 + 9.7);
        samplePos = stretched;
        float warp = fbm(samplePos * (scale * 0.75) + driftOffset * 0.5);
        n = fbm(samplePos * scale + driftOffset + vec3(warp * 1.1, 0.0, warp * 0.7));
        cloud = smoothstep(0.51, 0.74, n);
    } else {
        // Lower crisp Minecraft-inspired cumulus deck.
        vec3 blockyCloud = floor(pCloud * 0.26 + 0.5) / 0.26;
        samplePos = mix(pCloud, blockyCloud, 0.34);
        driftOffset = vec3(drift, 0.0, drift * 0.35);
        n = fbm(samplePos * scale + driftOffset);
        cloud = smoothstep(0.45, 0.66, n);
    }

    if (cloud <= 0.005) {
        return vec4(0.0);
    }

    float sunDot = dot(normal, sunDir);
    float sunLit = smoothstep(-0.20, 0.38, sunDot);
    float terminator = exp(-pow((sunDot + 0.02) * 4.5, 2.0));
    float light = mix(0.07, 1.24, sunLit);

    float nSun = fbm((samplePos + sunDir * 4.5) * scale + driftOffset);
    float cloudRelief = clamp(0.86 + 0.60 * (n - nSun), 0.68, 1.28);

    vec3 cloudTint;
    float baseOpacity;
    if (gasGiant) {
        float gasTintMix = upperLayer ? 0.58 : 0.28;
        cloudTint = mix(AtmosphereColor.rgb * 1.12, vec3(1.0, 0.91, 0.74), gasTintMix);
        baseOpacity = upperLayer ? 0.52 : 0.72;
    } else {
        float blueTintMix = upperLayer ? 0.10 : 0.15;
        cloudTint = mix(vec3(1.0), AtmosphereColor.rgb, mix(0.55, blueTintMix, blueDom));
        baseOpacity = upperLayer ? 0.50 : 0.84;
    }
    float sunsetMix = upperLayer ? 0.55 : 0.25;
    vec3 sunsetTint = mix(vec3(1.0, 0.56, 0.28), vec3(1.0, 0.70, 0.42), sunsetMix);

    float hdr = mix(1.0, max(CloudHdr, 1.0), sunLit);
    vec3 litBase = mix(vec3(0.66, 0.76, 0.98), vec3(1.12, 1.08, 1.00), sunLit);
    litBase = mix(litBase, sunsetTint * 1.18, clamp(terminator * 0.68, 0.0, 0.72));
    vec3 cloudRgb = cloudTint * litBase * (light * cloudRelief * hdr);

    float alpha = cloud * baseOpacity * orbitFade * clamp(AtmosphereColor.a * 1.40, 0.45, 1.0);
    return vec4(cloudRgb * alpha, alpha);
}

void main() {
    float inner = max(0.0, ColorModulator.x);
    float edge = max(1.0, ColorModulator.y);
    float planetRadius = inner + edge;
    float orbitFade = smoothstep(0.0, 0.25, ColorModulator.z);
    if (orbitFade <= 0.001) {
        discard;
    }

    bool gasGiant = LayerMode >= 9.5;
    int layers = int(floor(mod(LayerMode, 10.0) + 0.5));
    float altLowFrac = gasGiant ? 0.050 : 0.058;
    float altHighFrac = gasGiant ? 0.118 : 0.125;
    float altLow = max(7.0, planetRadius * altLowFrac);
    float altHigh = max(14.5, planetRadius * altHighFrac);
    float maxAlt = layers >= 2 ? altHigh : altLow;
    float boundR = (planetRadius + maxAlt) * 1.73205;

    vec3 cam = TextureMat[3].xyz;
    vec3 dir = normalize(mat3(TextureMat) * faceDirection);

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

    // Closest approach to the rounded cube along the ray.
    float gLo = lo;
    float gHi = hi;
    for (int i = 0; i < 12; i++) {
        float m1 = gLo + (gHi - gLo) * 0.381966;
        float m2 = gLo + (gHi - gLo) * 0.618034;
        if (planetSdf(cam + dir * m1, inner, edge) < planetSdf(cam + dir * m2, inner, edge)) {
            gHi = m2;
        } else {
            gLo = m1;
        }
    }
    float tClosest = 0.5 * (gLo + gHi);
    float dClosest = planetSdf(cam + dir * tClosest, inner, edge);
    if (dClosest > maxAlt) {
        discard;
    }

    vec3 sunDir = normalize(ModelOffset);
    float drift = ColorModulator.w;
    float blueDom = smoothstep(0.0, 0.25, AtmosphereColor.b - AtmosphereColor.r);

    // Layer 2 (upper cirrus / high jet stream deck) — nearer to camera on entry.
    vec4 topCol = vec4(0.0);
    float tHigh = -1.0;
    if (layers >= 2 && dClosest <= altHigh) {
        tHigh = traceShell(cam, dir, lo, tClosest, inner, edge, altHigh);
        if (tHigh >= 0.0) {
            topCol = shadeCloudPoint(cam + dir * tHigh, sunDir, inner, planetRadius, drift, blueDom, orbitFade, true, gasGiant);
        }
    }

    // Layer 1 (lower cumulus / main storm deck) — sits underneath Layer 2 for genuine 3D orbital parallax.
    vec4 lowCol = vec4(0.0);
    if (dClosest <= altLow) {
        float tLowStart = tHigh >= 0.0 ? tHigh : lo;
        float tLow = traceShell(cam, dir, tLowStart, tClosest, inner, edge, altLow);
        if (tLow >= 0.0) {
            lowCol = shadeCloudPoint(cam + dir * tLow, sunDir, inner, planetRadius, drift, blueDom, orbitFade, false, gasGiant);
        }
    }

    // Premultiplied front-to-back composite: upper cirrus over lower cumulus.
    vec3 outRgb = topCol.rgb + (1.0 - topCol.a) * lowCol.rgb;
    float outA = topCol.a + (1.0 - topCol.a) * lowCol.a;
    if (outA <= 0.004) {
        discard;
    }
    fragColor = vec4(outRgb, outA);
}
