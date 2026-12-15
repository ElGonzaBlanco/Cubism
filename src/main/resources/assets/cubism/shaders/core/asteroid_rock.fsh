#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform mat4 TextureMat;

in vec2 texCoord0;
in vec4 vertexColor;
in vec3 rockPosition;

out vec4 fragColor;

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
    return mix(0.08, 1.0, penumbra);
}

void main() {
    vec3 cam = TextureMat[3].xyz;
    float fragDist = length(cam - rockPosition);
    float nearFade = smoothstep(380.0, 680.0, fragDist);
    if (nearFade < 0.02) {
        discard;
    }

    vec3 texCol = texture(Sampler0, texCoord0).rgb;
    // Normal is packed in vertexColor.rgb, per-block stone shade in vertexColor.a
    vec3 normal = normalize(vertexColor.rgb * 2.0 - 1.0);
    float stoneTint = vertexColor.a;

    vec3 sunDir = normalize(ModelOffset);
    vec3 viewDir = normalize(cam - rockPosition);
    float ndotl = dot(normal, sunDir);
    float direct = max(ndotl, 0.0);
    float wrap = clamp(ndotl * 0.5 + 0.5, 0.0, 1.0);
    float shadow = planetShadow(rockPosition, sunDir);
    float fresnel = pow(1.0 - clamp(dot(normal, viewDir), 0.0, 1.0), 2.8);
    float sunRimGate = 0.65 * smoothstep(-0.35, 0.45, ndotl) + 0.35 * pow(max(dot(-viewDir, sunDir), 0.0), 2.5);

    // Crisp dark volcanic rock albedo with readable shadow, warm sun key, subtle golden rim, and tight facet glint
    vec3 rockAlbedo = texCol * stoneTint;
    vec3 halfVec = normalize(sunDir + viewDir);
    float spec = pow(max(dot(normal, halfVec), 0.0), 32.0) * direct * shadow;

    vec3 ambCol = vec3(0.10, 0.13, 0.21) * (0.90 + 0.30 * wrap);
    vec3 sunCol = vec3(1.55, 1.34, 1.02) * (1.05 * direct * shadow);
    vec3 rimCol = vec3(1.15, 0.88, 0.46) * (fresnel * sunRimGate * shadow * 0.42 * ColorModulator.r);
    vec3 specCol = vec3(1.20, 1.05, 0.80) * (spec * 0.22);

    vec3 lit = rockAlbedo * (ambCol + sunCol + rimCol) + specCol;
    fragColor = vec4(lit, clamp(ColorModulator.a * nearFade, 0.0, 1.0));
}
