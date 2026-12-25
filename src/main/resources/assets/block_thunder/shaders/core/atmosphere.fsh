#version 150
uniform sampler2D Sampler0;
in vec2 uv;
in vec4 tint;
out vec4 fragColor;
void main() {
    fragColor = texture(Sampler0, uv) * tint;
}
