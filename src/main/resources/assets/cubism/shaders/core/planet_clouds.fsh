#version 150

// ColorModulator.x: core half-size; ColorModulator.y: edge rounding; ColorModulator.z: orbit fade; ColorModulator.w: drift time.
// ModelOffset: sun direction in cube frame. AtmosphereColor: rgb + strength.
uniform mat4 TextureMat;
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform vec4 AtmosphereColor;
uniform float CloudHdr;

in vec3 faceDirection;

out vec4 fragColor;

float planetSdf(vec3 p, float inner, float edge) {
    vec3 q = abs(p) - vec3(inner);
    return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0) - edge;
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

void main() {
    float inner = max(0.0, ColorModulator.x);
    float edge = max(1.0, ColorModulator.y);
    float planetRadius = inner + edge;
    float orbitFade = smoothstep(0.0, 0.25, ColorModulator.z);
    if (orbitFade <= 0.001) {
        discard;
    }

    float cloudAlt = max(8.0, planetRadius * 0.07);
    float boundR = (planetRadius + cloudAlt) * 1.73205;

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

    // Golden-section search for closest approach to the planet.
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
    if (planetSdf(cam + dir * tClosest, inner, edge) > cloudAlt) {
        discard;
    }

    // Sphere-trace from entry to the cloud shell surface.
    float t = lo;
    bool hit = false;
    for (int i = 0; i < 16; i++) {
        float d = planetSdf(cam + dir * t, inner, edge) - cloudAlt;
        if (d < 0.35) {
            hit = true;
            break;
        }
        t += d;
        if (t > tClosest) {
            break;
        }
    }
    if (!hit) {
        discard;
    }

    vec3 pCloud = cam + dir * t;
    float drift = ColorModulator.w;
    float scale = 3.6 / max(32.0, planetRadius);
    // Blend lightly quantized coordinates for crisp Minecraft-style cloud silhouettes.
    vec3 blockyCloud = floor(pCloud * 0.26 + 0.5) / 0.26;
    vec3 samplePos = mix(pCloud, blockyCloud, 0.35);
    vec3 driftOffset = vec3(drift, 0.0, drift * 0.35);
    float n = fbm(samplePos * scale + driftOffset);
    float cloud = smoothstep(0.44, 0.65, n);
    if (cloud <= 0.005) {
        discard;
    }

    vec3 ex = pCloud - clamp(pCloud, -inner, inner);
    vec3 normal = length(ex) > 0.0 ? normalize(ex) : normalize(pCloud + vec3(0.0, 1e-4, 0.0));
    vec3 sunDir = normalize(ModelOffset);
    float sunLit = smoothstep(-0.18, 0.38, dot(normal, sunDir));
    float light = mix(0.08, 1.25, sunLit);

    // Subtle sunlit ridge relief on clouds so tops read crisp white.
    float nSun = fbm((samplePos + sunDir * 4.5) * scale + driftOffset);
    float cloudRelief = clamp(0.85 + 0.65 * (n - nSun), 0.65, 1.30);

    // Keep Earth-like clouds crisp white while preserving heavy atmospheric tint on gas giants and warm worlds.
    float blueDom = smoothstep(0.0, 0.25, AtmosphereColor.b - AtmosphereColor.r);
    vec3 cloudTint = mix(vec3(1.0), AtmosphereColor.rgb, mix(0.65, 0.14, blueDom));
    float hdr = mix(1.0, max(CloudHdr, 1.0), sunLit);
    vec3 cloudRgb = cloudTint * mix(vec3(0.72, 0.82, 1.0), vec3(1.12, 1.07, 0.98), sunLit) * (light * cloudRelief * hdr);
    float alpha = cloud * 0.86 * orbitFade * clamp(AtmosphereColor.a * 1.45, 0.45, 1.0);
    fragColor = vec4(cloudRgb * alpha, alpha);
}
