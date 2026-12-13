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
    float camDist = length(TextureMat[3].xyz);
    float scale = 20.0 / max(150.0, camDist);
    gl_Position = ProjMat * ModelViewMat * vec4(direction * scale, 1.0);
    texCoord0 = UV0;
    vertexColor = Color;
    rockPosition = Position;
}
