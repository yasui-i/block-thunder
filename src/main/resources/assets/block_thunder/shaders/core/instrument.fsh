#version 150
#moj_import <fog.glsl>

in vec2 atlas;
in vec4 tint;
in float distanceToEye;
uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
out vec4 fragColor;

void main() {
    // Negative U is a flat GUI stroke. Only labels use the font lightmap,
    // texture alpha threshold and fog. Both keep their submission order.
    if (atlas.x < 0.0) {
        if (tint.a == 0.0) discard;
        fragColor = tint * ColorModulator;
    } else {
        vec4 glyph = texture(Sampler0, atlas) * tint * ColorModulator;
        if (glyph.a < 0.1) discard;
        fragColor = linear_fog(glyph, distanceToEye, FogStart, FogEnd, FogColor);
    }
}
