#version 150

// TextureMat[0..2]: camera face -> planet cube frame; TextureMat[3].xyz: camera pos in planet cube frame.
// ColorModulator.x: core half-size; ColorModulator.y: edge rounding; ColorModulator.z: orbit fade [0..1].
// ModelOffset: sun direction in cube frame. AtmosphereColor: rgb + strength.
uniform mat4 TextureMat;
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform vec4 AtmosphereColor;

in vec3 faceDirection;

out vec4 fragColor;

float planetSdf(vec3 p, float inner, float edge) {
    vec3 q = abs(p) - vec3(inner);
    return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0) - edge;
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

    float atmoThickness = max(28.0, planetRadius * 0.26 + 8.0);
    float boundR = (planetRadius + atmoThickness) * 1.73205;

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

    // Golden-section search for the minimum rounded-cube SDF along the ray (convex function).
    for (int i = 0; i < 16; i++) {
        float m1 = lo + (hi - lo) * 0.381966;
        float m2 = lo + (hi - lo) * 0.618034;
        if (planetSdf(cam + dir * m1, inner, edge) < planetSdf(cam + dir * m2, inner, edge)) {
            hi = m2;
        } else {
            lo = m1;
        }
    }

    vec3 pMin = cam + dir * (0.5 * (lo + hi));
    float dMin = planetSdf(pMin, inner, edge);
    if (dMin >= atmoThickness) {
        discard;
    }

    float u = clamp(dMin / atmoThickness, 0.0, 1.0);
    float glow = exp(-u * 3.2) * (1.0 - u);

    vec3 ex = pMin - clamp(pMin, -inner, inner);
    vec3 normal = length(ex) > 0.0 ? normalize(ex) : normalize(pMin + vec3(0.0, 1e-4, 0.0));
    float sunLit = smoothstep(-0.35, 0.45, dot(normal, ModelOffset));
    float light = mix(0.22, 1.0, sunLit);

    float a = clamp(glow * AtmosphereColor.a * 0.85, 0.0, 1.0) * orbitFade;
    if (a <= 0.002) {
        discard;
    }
    fragColor = vec4(AtmosphereColor.rgb * light * a, a);
}
