#version 150
#moj_import <fog.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;
uniform sampler2D Sampler2;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;
out vec2 atlas;
out vec4 tint;
out float distanceToEye;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    atlas = UV0;
    tint = Color;
    distanceToEye = 0.0;
    if (UV0.x >= 0.0) {
        tint *= texelFetch(Sampler2, UV2 / 16, 0);
        distanceToEye = fog_distance(Position, FogShape);
    }
}
