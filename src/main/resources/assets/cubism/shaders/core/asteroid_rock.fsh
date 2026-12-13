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
    float ndotl = dot(normal, sunDir);
    float direct = max(ndotl, 0.0);
    float wrap = clamp(ndotl * 0.5 + 0.5, 0.0, 1.0);
    float shadow = planetShadow(rockPosition, sunDir);
    // Match unified space lighting used by DH and Sodium (0.14+0.14*wrap ambient + 0.95*direct*shadow sun)
    float light = (0.14 + 0.14 * wrap) + (0.95 * direct) * shadow;

    vec3 lit = texCol * stoneTint * vec3(0.94, 0.96, 1.00) * light;
    fragColor = vec4(lit, clamp(ColorModulator.a * nearFade, 0.0, 1.0));
}
