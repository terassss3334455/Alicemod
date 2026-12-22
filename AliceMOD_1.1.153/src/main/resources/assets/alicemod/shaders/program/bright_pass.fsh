#version 150

uniform sampler2D DiffuseSampler;
in vec2 texCoord;
out vec4 fragColor;

float luminance(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

void main() {
    vec3 color = texture(DiffuseSampler, texCoord).rgb;
    float luma = luminance(color);
    // Soft-knee extraction preserves the hot center of emissive meshes while
    // keeping ordinary stone/sky colors out of the bloom buffer.
    float knee = smoothstep(0.68, 1.32, luma);
    float soft = clamp((luma - 0.42) / 0.78, 0.0, 1.0);
    float contribution = max(knee, soft * soft * 0.34);
    fragColor = vec4(color * contribution, 1.0);
}
