#version 150

// TextureMat[0..2]: camera face -> planet cube frame; TextureMat[3].xyz: camera pos in planet cube frame.
// ColorModulator.x: core half-size; ColorModulator.y: edge rounding; ColorModulator.z: orbit fade [0..1]; ColorModulator.w: Iris HDR scale.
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
    // Soften the rim into a hazy planetary glow from far away so distant planets never look like hollow wireframes.
    float angSize = planetRadius / max(length(cam), 1.0);
    float nearFactor = smoothstep(0.035, 0.16, angSize);

    float innerExp = mix(2.8, 5.4, nearFactor);
    float innerLimb = exp(-u * innerExp) * (1.0 - u) * nearFactor;
    float outerHalo = exp(-u * 2.4) * (1.0 - u);

    vec3 ex = pMin - clamp(pMin, -inner, inner);
    vec3 normal = length(ex) > 0.0 ? normalize(ex) : normalize(pMin + vec3(0.0, 1e-4, 0.0));
    vec3 sunDir = normalize(ModelOffset);
    float sunDot = dot(normal, sunDir);
    float sunLit = smoothstep(-0.22, 0.45, sunDot);
    float sunForward = pow(max(dot(dir, sunDir), 0.0), 4.0) * smoothstep(-0.45, 0.25, sunDot);
    // Fade strongly on the night side so dark planets don't show a neon outline in deep space.
    float light = mix(0.04, 1.15, sunLit) + 0.35 * sunForward;

    // Pull blue-dominant atmospheres toward luminous cyan on the sunlit inner limb while keeping warm planets hue-faithful.
    float blueDom = smoothstep(0.0, 0.25, AtmosphereColor.b - AtmosphereColor.r);
    vec3 limbTint = mix(AtmosphereColor.rgb * 1.18 + vec3(0.14, 0.10, 0.04), vec3(0.42, 0.92, 1.0), blueDom * 0.82);
    float hdrScale = max(ColorModulator.w, 1.0);

    float outerA = outerHalo * AtmosphereColor.a * mix(0.35, 0.62, nearFactor);
    float innerA = innerLimb * clamp(AtmosphereColor.a * 1.15, 0.25, 0.85);
    float a = clamp((outerA + innerA) * smoothstep(0.02, 0.25, light), 0.0, 1.0) * orbitFade;
    if (a <= 0.002) {
        discard;
    }
    vec3 outerRgb = AtmosphereColor.rgb * light * outerA;
    vec3 innerRgb = limbTint * (light * mix(1.0, hdrScale, innerLimb * sunLit)) * innerA;
    fragColor = vec4((outerRgb + innerRgb) * orbitFade, a);
}
