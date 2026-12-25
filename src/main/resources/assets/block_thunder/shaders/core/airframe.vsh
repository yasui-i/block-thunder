#version 150
#moj_import <light.glsl>
#moj_import <fog.glsl>

in vec3 Position;
in vec3 Normal;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;
uniform int FogShape;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

// Feed the standard entity cutout fragment shader, including fog and overlay.
out float vertexDistance;
out vec4 vertexColor;
out vec4 lightMapColor;
out vec4 overlayColor;
out vec2 texCoord0;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord0 = UV0;
    vertexDistance = fog_distance(Position, FogShape);
    overlayColor = texelFetch(Sampler1, UV1, 0);
    lightMapColor = texelFetch(Sampler2, UV2 / 16, 0);
    float diffuse = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, vec4(1.0)).r;
    // Compress the directional contrast before the time-of-day lightmap.
    // A vertical fin at 0.40 reaches 0.80, a lit wing at 0.80 reaches 0.99.
    if (Color.a < 0.998) diffuse = 0.60 + 0.49 * diffuse;
    vertexColor = vec4(Color.rgb * diffuse, 1.0);
}
