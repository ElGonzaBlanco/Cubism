#version 150

// The position is in the cube frame, from the center of the cube. TextureMat is packed by CubeSky as for the air:
// columns 0-2 turn the camera face frame into the cube frame, and column 3 is the camera position in the cube frame.
in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 TextureMat;

out vec4 vertexColor;
out vec3 cubePosition;

void main() {
    vec3 direction = transpose(mat3(TextureMat)) * (Position - TextureMat[3].xyz);
    float dist = max(1e-3, length(direction));
    float camDist = max(1.0, length(TextureMat[3].xyz));
    float depth = 20.0 * clamp(dist / camDist, 0.5, 1.5);
    gl_Position = ProjMat * ModelViewMat * vec4((direction / dist) * depth, 1.0);
    vertexColor = Color;
    cubePosition = Position;
}
