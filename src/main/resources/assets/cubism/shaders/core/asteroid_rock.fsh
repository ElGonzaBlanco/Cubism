#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform mat4 TextureMat;

in vec2 texCoord0;
in vec4 vertexColor;
in vec3 rockPosition;

out vec4 fragColor;

void main() {
    vec3 cam = TextureMat[3].xyz;
    float fragDist = length(cam - rockPosition);
    float nearFade = smoothstep(420.0, 740.0, fragDist);
    if (nearFade < 0.02) {
        discard;
    }

    vec3 texCol = texture(Sampler0, texCoord0).rgb;
    // Normal is packed in vertexColor.rgb, per-block stone shade in vertexColor.a
    vec3 normal = normalize(vertexColor.rgb * 2.0 - 1.0);
    float stoneTint = vertexColor.a;

    // Radial sunlight directly from the central Sun at (0, 0, 0).
    vec3 sunDir = normalize(-rockPosition);
    vec3 viewDir = normalize(cam - rockPosition);
    float ndotl = dot(normal, sunDir);
    float direct = max(ndotl, 0.0);
    float wrap = clamp(ndotl * 0.5 + 0.5, 0.0, 1.0);
    float fresnel = pow(1.0 - clamp(dot(normal, viewDir), 0.0, 1.0), 2.8);
    float sunRimGate = 0.65 * smoothstep(-0.35, 0.45, ndotl) + 0.35 * pow(max(dot(-viewDir, sunDir), 0.0), 2.5);

    vec3 rockAlbedo = texCol * stoneTint;
    vec3 halfVec = normalize(sunDir + viewDir);
    float spec = pow(max(dot(normal, halfVec), 0.0), 32.0) * direct;

    vec3 ambCol = vec3(0.10, 0.13, 0.21) * (0.90 + 0.30 * wrap);
    vec3 sunCol = vec3(1.55, 1.34, 1.02) * (1.05 * direct);
    vec3 rimCol = vec3(1.15, 0.88, 0.46) * (fresnel * sunRimGate * 0.42 * ColorModulator.r);
    vec3 specCol = vec3(1.20, 1.05, 0.80) * (spec * 0.22);

    vec3 lit = rockAlbedo * (ambCol + sunCol + rimCol) + specCol;
    fragColor = vec4(lit, clamp(ColorModulator.a * nearFade, 0.0, 1.0));
}
