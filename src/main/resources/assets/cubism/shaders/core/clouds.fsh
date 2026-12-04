#version 150

uniform vec4 ColorModulator;
uniform float FogEnd;

in float vertexDistance;
in vec4 vertexColor;
in vec3 cubePos;

out vec4 fragColor;

void main() {
    if (max(abs(cubePos.x), abs(cubePos.z)) > cubePos.y) {
        discard;
    }
    vec4 color = vertexColor * ColorModulator;
    float fade = clamp(1.0 - vertexDistance / max(FogEnd, 1.0), 0.0, 1.0);
    color.a *= fade;
    if (color.a < 0.01) {
        discard;
    }
    fragColor = color;
}
