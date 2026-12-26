#version 150

uniform sampler2D Sampler0;
// ColorModulator: x = planetRadius, y = rInner, z = rOuter, w = alpha
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform mat4 TextureMat;

in vec3 ringPosition;

out vec4 fragColor;

const float COS_TILT = 0.93969262; // cos(20 deg)
const float SIN_TILT = 0.34202014; // sin(20 deg)
const float RING_HALF_H = 26.0;

// Rotate from Overworld-cube space into ring-local space (-20 deg around X)
vec3 toRingLocal(vec3 p) {
    return vec3(p.x, p.y * COS_TILT + p.z * SIN_TILT, -p.y * SIN_TILT + p.z * COS_TILT);
}

// Rotate from ring-local space back to Overworld-cube space (+20 deg around X)
vec3 toCubeSpace(vec3 p) {
    return vec3(p.x, p.y * COS_TILT - p.z * SIN_TILT, p.y * SIN_TILT + p.z * COS_TILT);
}

// Soft ray-box shadow against the Overworld cube of half-size planetRadius
float planetShadow(vec3 pos, vec3 sunDir, float planetRadius) {
    vec3 invDir = 1.0 / (sunDir + vec3(1e-6));
    vec3 t0 = (-planetRadius - pos) * invDir;
    vec3 t1 = (planetRadius - pos) * invDir;
    vec3 tMin = min(t0, t1);
    vec3 tMax = max(t0, t1);
    float enterT = max(max(tMin.x, tMin.y), tMin.z);
    float exitT = min(min(tMax.x, tMax.y), tMax.z);
    if (exitT <= 0.0 || enterT > exitT) {
        return 1.0;
    }
    float penumbra = 1.0 - smoothstep(0.0, 28.0, exitT - enterT);
    return mix(0.10, 1.0, penumbra);
}

void main() {
    vec3 camCube = TextureMat[3].xyz;
    vec3 toFrag = ringPosition - camCube;
    float maxDist = length(toFrag);
    if (maxDist < 1e-3) {
        discard;
    }
    vec3 rdCube = toFrag / maxDist;

    vec3 ro = toRingLocal(camCube);
    vec3 rd = toRingLocal(rdCube);

    // Intersect ray with horizontal slab |y| <= RING_HALF_H
    float tSlabMin, tSlabMax;
    if (abs(rd.y) < 1e-5) {
        if (abs(ro.y) > RING_HALF_H) {
            discard;
        }
        tSlabMin = 0.0;
        tSlabMax = maxDist;
    } else {
        float ty0 = (-RING_HALF_H - ro.y) / rd.y;
        float ty1 = ( RING_HALF_H - ro.y) / rd.y;
        tSlabMin = min(ty0, ty1);
        tSlabMax = max(ty0, ty1);
    }

    float tStart = max(0.0, tSlabMin);
    float tEnd = min(maxDist, tSlabMax);

    float rInner = ColorModulator.y;
    float rOuter = ColorModulator.z;

    // Clip [tStart, tEnd] to the outer cylinder r <= rOuter
    float aCyl = dot(rd.xz, rd.xz);
    if (aCyl > 1e-6) {
        float bCyl = dot(ro.xz, rd.xz);
        float cCyl = dot(ro.xz, ro.xz) - rOuter * rOuter;
        float disc = bCyl * bCyl - aCyl * cCyl;
        if (disc <= 0.0) {
            discard;
        }
        float sq = sqrt(disc);
        tStart = max(tStart, (-bCyl - sq) / aCyl);
        tEnd = min(tEnd, (-bCyl + sq) / aCyl);
    }

    // Analytic occlusion against the Overworld cube so the back half hides behind the planet while the front half draws over it
    float planetRadius = max(16.0, ColorModulator.x);
    vec3 invRd = 1.0 / (rdCube + vec3(1e-6));
    vec3 p0 = (-planetRadius - camCube) * invRd;
    vec3 p1 = ( planetRadius - camCube) * invRd;
    vec3 pMin = min(p0, p1);
    vec3 pMax = max(p0, p1);
    float pEnter = max(max(pMin.x, pMin.y), pMin.z);
    float pExit = min(min(pMax.x, pMax.y), pMax.z);
    if (pExit > 0.0 && pEnter > 0.0 && pEnter < pExit) {
        tEnd = min(tEnd, pEnter);
    }

    if (tEnd <= tStart + 0.05) {
        discard;
    }

    float invSpan = 1.0 / max(1.0, rOuter - rInner);
    vec3 sunDir = normalize(ModelOffset);
    float forward = pow(max(dot(rdCube, sunDir), 0.0), 3.0);
    vec3 sunTint = mix(vec3(1.10, 1.00, 0.85), vec3(1.32, 1.08, 0.70), forward);
    vec3 shadowTint = vec3(0.10, 0.14, 0.22);

    // 32-step jitter-free Beer-Lambert volumetric raymarch with per-step radial pre-filtering (zero grain, zero banding)
    const int STEPS = 32;
    float segLen = tEnd - tStart;
    float dt = segLen / float(STEPS);

    vec3 accumCol = vec3(0.0);
    float transmittance = 1.0;

    for (int i = 0; i < STEPS; i++) {
        float t = tStart + (float(i) + 0.5) * dt;
        // Fade out around the camera so the player never clips through the volume; 3D cubes fill 0..95 blocks
        float nearFade = smoothstep(38.0, 105.0, t);
        if (nearFade < 0.005) {
            continue;
        }
        vec3 p = ro + rd * t;
        float r = length(p.xz);
        float u = (r - rInner) * invSpan;
        if (u <= 0.0 || u >= 1.0) {
            continue;
        }

        // Soft zero-slope radial & vertical feathering so no hard cylinder/box boundary is ever visible
        float rFeather = smoothstep(0.0, 0.08, u) * (1.0 - smoothstep(0.92, 1.0, u));
        float vy = abs(p.y) / RING_HALF_H;
        float vSoft = 1.0 - smoothstep(0.0, 1.0, vy);
        float vProfile = vSoft * vSoft;
        if (vProfile * rFeather < 0.004) {
            continue;
        }

        // 2-tap radial pre-filter across the step's radial span prevents ringlet aliasing without any noisy jitter
        float dr = abs(dot(p.xz / max(r, 1e-4), rd.xz)) * dt * invSpan;
        float du = clamp(dr * 0.35, 0.0, 0.025);
        vec4 s0 = texture(Sampler0, vec2(clamp(u - du, 0.0, 1.0), 0.5));
        vec4 s1 = texture(Sampler0, vec2(clamp(u + du, 0.0, 1.0), 0.5));
        vec4 lut = 0.5 * (s0 + s1);
        float sigma = lut.a * vProfile * rFeather * nearFade * 0.026;
        float stepAlpha = 1.0 - exp(-sigma * dt);
        if (stepAlpha < 0.002) {
            continue;
        }

        vec3 pCube = toCubeSpace(p);
        float shadow = planetShadow(pCube, sunDir, planetRadius);
        float vertShade = 0.88 + 0.12 * (1.0 - vy);
        vec3 lit = lut.rgb * vertShade * mix(shadowTint, sunTint * (0.96 + 0.42 * forward), shadow);

        accumCol += lit * (stepAlpha * transmittance);
        transmittance *= (1.0 - stepAlpha);
        if (transmittance < 0.03) {
            break;
        }
    }

    float accumAlpha = 1.0 - transmittance;
    float finalAlpha = clamp(accumAlpha * ColorModulator.w, 0.0, 1.0);
    if (finalAlpha < 0.01) {
        discard;
    }
    vec3 outCol = accumCol / max(accumAlpha, 1e-4);
    fragColor = vec4(outCol, finalAlpha);
}
