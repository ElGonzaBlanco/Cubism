#version 150

in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 TextureMat;

out vec3 ringPosition;

void main() {
    vec3 direction = transpose(mat3(TextureMat)) * (Position - TextureMat[3].xyz);
    // Project direction with w=0 so ProjMat's view-bobbing translation cannot shift the distant belt.
    vec4 clip = ProjMat * vec4(mat3(ModelViewMat) * direction, 0.0);
    clip.z = (50010.0 / 49990.0) * clip.w - (1000000.0 / 49990.0);
    gl_Position = clip;
    ringPosition = Position;
}
