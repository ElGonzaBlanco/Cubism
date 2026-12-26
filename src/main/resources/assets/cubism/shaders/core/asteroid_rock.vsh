#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 TextureMat;

out vec2 texCoord0;
out vec4 vertexColor;
out vec3 rockPosition;

void main() {
    vec3 direction = transpose(mat3(TextureMat)) * (Position - TextureMat[3].xyz);
    // Project direction with w=0 so ProjMat's view-bobbing translation cannot shift the distant belt.
    vec4 clip = ProjMat * vec4(mat3(ModelViewMat) * direction, 0.0);
    clip.z = (50010.0 / 49990.0) * clip.w - (1000000.0 / 49990.0);
    gl_Position = clip;
    texCoord0 = UV0;
    vertexColor = Color;
    rockPosition = Position;
}
