#version 150

// ColorModulator.x is the core half-size, y is the edge rounding, z is how far the camera is into orbit, w is Iris HDR scale.
// ModelOffset is the direction toward the sun in this planet's cube frame.
// TextureMat column 3 is the camera position in this planet's cube frame.
uniform mat4 TextureMat;
uniform vec4 ColorModulator;
uniform vec3 ModelOffset;
uniform vec4 AtmosphereColor;

in vec4 vertexColor;
in vec3 cubePosition;

out vec4 fragColor;

float hash3(vec3 p) {
    p = fract(p * 0.3183099 + vec3(0.1, 0.2, 0.3));
    p *= 17.0;
    return fract(p.x * p.y * p.z * (p.x + p.y + p.z));
}

void main() {
    float inner = max(0.0, ColorModulator.x);
    vec3 excess = cubePosition - clamp(cubePosition, -inner, inner);
    float excessLen = length(excess);
    vec3 a = abs(cubePosition);
    vec3 faceAxis = a.x >= a.y && a.x >= a.z
        ? vec3(sign(cubePosition.x), 0.0, 0.0)
        : (a.y >= a.z ? vec3(0.0, sign(cubePosition.y), 0.0) : vec3(0.0, 0.0, sign(cubePosition.z)));
    vec3 normal = excessLen > 1e-4 ? excess / excessLen : faceAxis;

    vec3 view = normalize(cubePosition - TextureMat[3].xyz);
    float hdrScale = max(ColorModulator.w, 1.0);
    float grazing = 1.0 - clamp(dot(normal, -view), 0.0, 1.0);

    // Negative AtmosphereColor.a marks a self-luminous star (the visitable Sun): always bright with zero night side.
    if (AtmosphereColor.a < 0.0) {
        float shimmer = 0.94 + 0.12 * hash3(floor(cubePosition * 0.35));
        vec3 baseLava = mix(vec3(1.0, 0.62, 0.14), vec3(1.0, 0.96, 0.78), clamp(vertexColor.g * shimmer, 0.0, 1.0));
        vec3 rim = vec3(1.0, 0.94, 0.68) * (pow(grazing, 2.0) * 0.45);
        vec3 sunCol = (baseLava * 1.15 + rim) * mix(1.0, hdrScale * 1.5, 0.75);
        fragColor = vec4(sunCol, smoothstep(0.0, 0.25, ColorModulator.z));
        return;
    }

    vec3 sunDir = normalize(ModelOffset);
    float ndotl = dot(normal, sunDir);
    float day = smoothstep(-0.22, 0.34, ndotl);

    // Geometric facet normal from screen-space derivatives shades mountain ridges and column walls crisply.
    vec3 geoCross = cross(dFdx(cubePosition), dFdy(cubePosition));
    vec3 geoNormal = dot(geoCross, geoCross) > 1e-8 ? normalize(geoCross) : normal;
    if (dot(geoNormal, -view) < 0.0) {
        geoNormal = -geoNormal;
    }
    float geoSun = max(dot(geoNormal, sunDir), 0.0);
    float relief = mix(0.64, 1.26, clamp(geoSun * 0.85 + 0.20 * max(ndotl, 0.0), 0.0, 1.0));

    // Subtle voxel-scale micro-detail on land and specular sun shimmer on oceans.
    float isOcean = smoothstep(0.08, 0.22, vertexColor.b - max(vertexColor.g, vertexColor.r));
    float grain = (hash3(floor(cubePosition * 0.45)) - 0.5) * 0.16 * (1.0 - isOcean);
    vec3 albedo = clamp(vertexColor.rgb * (1.0 + grain), 0.0, 1.0);

    // Crisp sunlit continents with facet relief vs. readable starlight night side.
    vec3 nightBase = albedo * vec3(0.10, 0.13, 0.21) + vec3(0.014, 0.020, 0.034);
    vec3 dayBase = albedo * vec3(1.30, 1.25, 1.15) * relief;
    vec3 color = mix(nightBase, dayBase, day);

    float planetRadius = inner + max(1.0, ColorModulator.y);
    float nearFactor = smoothstep(0.028, 0.15, planetRadius / max(length(TextureMat[3].xyz), 1.0));
    float blueDom = smoothstep(0.0, 0.25, AtmosphereColor.b - AtmosphereColor.r);
    vec3 limbTint = mix(AtmosphereColor.rgb * 1.18 + vec3(0.14, 0.10, 0.04), vec3(0.46, 0.90, 1.0), blueDom * 0.80);

    // Warm Rayleigh sunset scattering band along the day-night terminator for atmospheric worlds.
    float terminator = exp(-pow((ndotl + 0.02) * 4.2, 2.0)) * clamp(AtmosphereColor.a, 0.0, 1.0);
    vec3 sunsetTint = mix(AtmosphereColor.rgb * 1.25 + vec3(0.28, 0.10, 0.02), vec3(1.0, 0.46, 0.18), blueDom * 0.72);
    color += sunsetTint * (terminator * (0.14 + 0.26 * pow(grazing, 1.8)));

    // Sunlit ocean specular glint.
    vec3 halfVec = normalize(sunDir - view);
    float oceanSpec = pow(max(dot(normal, halfVec), 0.0), 30.0) * day * isOcean * nearFactor;
    color += vec3(1.18, 1.16, 1.04) * (oceanSpec * 0.56 * mix(1.0, hdrScale, 0.5));

    // Smooth atmospheric aerial perspective across the sunlit limb.
    float haze = pow(grazing, 2.3) * 0.48 * day * AtmosphereColor.a;
    color = mix(color, AtmosphereColor.rgb * 1.18, clamp(haze, 0.0, 0.76));

    float limb = pow(grazing, 2.9) * clamp(AtmosphereColor.a * 1.15, 0.20, 0.90) * mix(0.45, 1.0, nearFactor);
    float limbLight = mix(0.03, 1.0, day);
    color += limbTint * (limb * limbLight * mix(1.0, hdrScale, limb * day));

    // Warm golden rim grazing the sunlit silhouette edge.
    float sunRim = pow(grazing, 2.6) * smoothstep(-0.18, 0.52, ndotl);
    color += vec3(1.15, 0.86, 0.42) * (sunRim * 0.40 * nearFactor);

    fragColor = vec4(color, smoothstep(0.0, 0.25, ColorModulator.z));
}
