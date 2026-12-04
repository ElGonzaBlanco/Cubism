#version 150

in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 ModelOffset;

out float vertexDistance;
out vec4 vertexColor;
out vec3 cubePos;

void main() {
    vec4 pos = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * pos;
    vertexDistance = length(pos.xyz);
    vertexColor = Color;
    cubePos = Position + ModelOffset;
}
