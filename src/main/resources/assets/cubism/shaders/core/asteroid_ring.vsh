#version 150

in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 TextureMat;

out vec3 ringPosition;

void main() {
    vec3 direction = transpose(mat3(TextureMat)) * (Position - TextureMat[3].xyz);
    // Constant per-frame similarity scale (no per-vertex clamp) so lines and circles never warp up close.
    float camDist = length(TextureMat[3].xyz);
    float scale = 20.0 / max(150.0, camDist);
    gl_Position = ProjMat * ModelViewMat * vec4(direction * scale, 1.0);
    ringPosition = Position;
}
