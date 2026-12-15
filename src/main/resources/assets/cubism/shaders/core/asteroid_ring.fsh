#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform mat4 TextureMat;

in vec3 ringPosition;

out vec4 fragColor;

// Soft ray-box shadow against the Overworld cube (half-size ~192)
float planetShadow(vec3 pos, vec3 sunDir) {
    vec3 invDir = 1.0 / (sunDir + vec3(1e-6));
    vec3 t0 = (-192.0 - pos) * invDir;
    vec3 t1 = (192.0 - pos) * invDir;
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
    vec3 cam = TextureMat[3].xyz;
    // Per-fragment distance so nearby parts fade out for DH/voxel chunks while the far side of the ring stays visible
    float fragDist = length(cam - ringPosition);
    float nearFade = smoothstep(220.0, 560.0, fragDist);
    if (nearFade < 0.01) {
        discard;
    }

    float r = length(ringPosition.xz);
    float ringPos = (r - 820.0) / 460.0;
    if (ringPos < 0.0 || ringPos > 1.0) {
        discard;
    }

    // 4-tap supersampling along radial footprint (CosmicHorizons flat.fsh technique)
    float footprint = fwidth(ringPos);
    float texelFootprint = footprint * float(textureSize(Sampler0, 0).x);
    int tapCount = int(clamp(ceil(texelFootprint), 1.0, 4.0));
    float mipLevel = log2(max(texelFootprint / float(tapCount), 1.0));

    vec4 tapSoup = vec4(0.0);
    for (int i = 0; i < tapCount; i++) {
        float offset = ((float(i) + 0.5) / float(tapCount) - 0.5) * footprint;
        vec4 s = textureLod(Sampler0, vec2(clamp(ringPos + offset, 0.0, 1.0), 0.5), mipLevel);
        tapSoup.rgb += s.rgb * s.a;
        tapSoup.a += s.a;
    }
    float avgAlpha = tapSoup.a / float(tapCount);
    if (avgAlpha < 0.02) {
        discard;
    }
    vec3 baseCol = tapSoup.rgb / max(tapSoup.a, 1e-5);

    vec3 sunDir = normalize(ModelOffset);
    vec3 viewDir = normalize(cam - ringPosition);
    float forward = pow(max(dot(-viewDir, sunDir), 0.0), 3.0);
    float shadow = planetShadow(ringPosition, sunDir);

    vec3 sunTint = mix(vec3(1.10, 1.00, 0.85), vec3(1.32, 1.08, 0.70), forward);
    vec3 shadowTint = vec3(0.10, 0.14, 0.22);
    vec3 litCol = baseCol * mix(shadowTint, sunTint * (0.96 + 0.42 * forward), shadow);
    float alpha = clamp(avgAlpha * ColorModulator.a * nearFade, 0.0, 1.0);
    fragColor = vec4(litCol, alpha);
}
