#version 150

// ColorModulator.x is the core half-size, y is the edge rounding, z is how far the camera is into orbit, w is Iris HDR scale. ModelOffset is the direction toward the sun.
// TextureMat column 3 is the camera position in the cube frame.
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
    // The day and night of the planet follow the smooth normal. The normal of the face under the pixel, from the
    // slope of the position on the screen, shades the walls and tops of the columns against the sun. Culling leaves
    // only faces toward the camera, so the normal is turned toward it.
    vec3 view = normalize(cubePosition - TextureMat[3].xyz);
    vec3 sunDir = normalize(ModelOffset);
    float ndotl = dot(normal, sunDir);
    float day = smoothstep(-0.20, 0.35, ndotl);

    // Geometric facet normal from screen-space derivatives shades mountain ridges and column walls crisply.
    vec3 geoCross = cross(dFdx(cubePosition), dFdy(cubePosition));
    vec3 geoNormal = dot(geoCross, geoCross) > 1e-8 ? normalize(geoCross) : normal;
    if (dot(geoNormal, -view) < 0.0) {
        geoNormal = -geoNormal;
    }
    float geoSun = max(dot(geoNormal, sunDir), 0.0);
    float relief = mix(0.66, 1.24, clamp(geoSun * 0.85 + 0.20 * max(ndotl, 0.0), 0.0, 1.0));

    // Subtle voxel-scale micro-detail on land and specular sun shimmer on oceans.
    float isOcean = smoothstep(0.08, 0.22, vertexColor.b - max(vertexColor.g, vertexColor.r));
    float grain = (hash3(floor(cubePosition * 0.45)) - 0.5) * 0.16 * (1.0 - isOcean);
    vec3 albedo = clamp(vertexColor.rgb * (1.0 + grain), 0.0, 1.0);

    // Crisp sunlit continents with facet relief vs. ~98% dark readable starlight night side (never 100% void black).
    vec3 nightBase = albedo * vec3(0.11, 0.14, 0.22) + vec3(0.016, 0.022, 0.036);
    vec3 dayBase = albedo * vec3(1.32, 1.26, 1.15) * relief;
    vec3 color = mix(nightBase, dayBase, day);

    float planetRadius = inner + max(1.0, ColorModulator.y);
    float nearFactor = smoothstep(0.035, 0.15, planetRadius / max(length(TextureMat[3].xyz), 1.0));
    float grazing = 1.0 - clamp(dot(normal, -view), 0.0, 1.0);
    float blueDom = smoothstep(0.0, 0.25, AtmosphereColor.b - AtmosphereColor.r);
    vec3 limbTint = mix(AtmosphereColor.rgb * 1.18 + vec3(0.14, 0.10, 0.04), vec3(0.42, 0.92, 1.0), blueDom * 0.82);
    float hdrScale = max(ColorModulator.w, 1.0);

    // Sunlit ocean specular glint.
    vec3 halfVec = normalize(sunDir - view);
    float oceanSpec = pow(max(dot(normal, halfVec), 0.0), 28.0) * day * isOcean * nearFactor;
    color += vec3(1.15, 1.18, 1.08) * (oceanSpec * 0.52 * mix(1.0, hdrScale, 0.5));

    // Smooth atmospheric scattering across the sunlit limb (no hard wireframe edge on the night side or from afar).
    float haze = pow(grazing, 2.6) * 0.42 * day * AtmosphereColor.a;
    color = mix(color, AtmosphereColor.rgb * 1.15, clamp(haze, 0.0, 0.72));

    float limb = pow(grazing, 2.8) * clamp(AtmosphereColor.a * 1.10, 0.20, 0.85) * nearFactor;
    float limbLight = mix(0.04, 1.0, day);
    color += limbTint * (limb * limbLight * mix(1.0, hdrScale, limb * day));

    // Warm golden rim grazing the sunlit silhouette edge.
    float sunRim = pow(grazing, 2.6) * smoothstep(-0.15, 0.55, ndotl);
    color += vec3(1.15, 0.88, 0.44) * (sunRim * 0.42 * nearFactor);

    fragColor = vec4(color, smoothstep(0.0, 0.25, ColorModulator.z));
}
