#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform mat4 TextureMat;

in vec3 ringPosition;

out vec4 fragColor;

void main() {
    vec3 cam = TextureMat[3].xyz;
    // Per-fragment distance so nearby parts fade out for DH/voxel chunks while the far side of the belt stays visible.
    float fragDist = length(cam - ringPosition);
    float nearFade = smoothstep(260.0, 620.0, fragDist);
    if (nearFade < 0.01) {
        discard;
    }

    // Rotate tilted ecliptic ring position back into flat belt coordinates (8 deg tilt around X).
    float beltZ = -ringPosition.y * 0.1391731 + ringPosition.z * 0.9902681;
    float r = length(vec2(ringPosition.x, beltZ));
    float ringPos = (r - 5600.0) / 1200.0;
    if (ringPos < 0.0 || ringPos > 1.0) {
        discard;
    }

    // 4-tap supersampling along radial footprint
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

    // Light radiates directly outward from the central Sun at (0, 0, 0).
    vec3 sunDir = normalize(-ringPosition);
    vec3 viewDir = normalize(cam - ringPosition);
    float forward = pow(max(dot(-viewDir, sunDir), 0.0), 3.0);

    vec3 sunTint = mix(vec3(1.10, 1.00, 0.85), vec3(1.36, 1.10, 0.72), forward);
    vec3 litCol = baseCol * sunTint * (0.94 + 0.45 * forward);
    float alpha = clamp(avgAlpha * ColorModulator.a * nearFade, 0.0, 1.0);
    fragColor = vec4(litCol, alpha);
}
