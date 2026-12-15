#version 150

// ColorModulator: x = rainFade, y = hdrScale (1.0 vanilla, >1.0 Iris HDR), z = horizonFade, w = overall alpha.
uniform mat4 ModelViewMat;
uniform vec4 ColorModulator;

in vec3 localPos;
in vec3 viewPos;

out vec4 fragColor;

void main() {
    vec3 a = abs(localPos);
    vec3 n;
    vec2 uv;
    float axisShade;
    if (a.x >= a.y && a.x >= a.z) {
        n = vec3(sign(localPos.x), 0.0, 0.0);
        uv = localPos.yz;
        axisShade = 0.62;
    } else if (a.y >= a.z) {
        n = vec3(0.0, sign(localPos.y), 0.0);
        uv = localPos.xz;
        axisShade = 1.0;
    } else {
        n = vec3(0.0, 0.0, sign(localPos.z));
        uv = localPos.xy;
        axisShade = 0.25;
    }

    vec3 viewNormal = normalize(mat3(ModelViewMat) * n);
    float facing = clamp(dot(viewNormal, -normalize(viewPos)), 0.0, 1.0);
    float shade = clamp(0.55 * axisShade + 0.45 * facing, 0.0, 1.0);

    vec3 warm = vec3(1.0, 0.74, 0.28);
    vec3 hot  = vec3(1.0, 0.99, 0.90);
    vec3 col = mix(warm, hot, pow(shade, 0.85));

    float edge = smoothstep(0.80, 1.0, max(abs(uv.x), abs(uv.y)));
    col = mix(col, vec3(1.0, 0.90, 0.56), edge * 0.45);

    float visibility = ColorModulator.x * ColorModulator.z * ColorModulator.w;
    if (visibility <= 0.001) {
        discard;
    }
    float intensity = mix(0.72, 1.08, shade) * ColorModulator.y;
    fragColor = vec4(col * intensity, visibility);
}
