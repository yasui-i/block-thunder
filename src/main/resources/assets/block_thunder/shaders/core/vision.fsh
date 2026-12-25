#version 150
in vec2 uv;
in vec4 tint;
out vec4 fragColor;

void main() {
    // A smooth elliptical field evaluated at screen resolution. Even at
    // maximum exposure the view through the centre stays open.
    vec2 d = (uv * 2.0 - 1.0) * vec2(0.84, 1.15);
    float edge = smoothstep(0.0, 1.25, dot(d, d));
    float opacity = mix(0.60, 0.90, edge) * tint.a;
    fragColor = vec4(tint.rgb, opacity);
}
