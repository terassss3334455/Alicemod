#version 150

uniform sampler2D DiffuseSampler;
uniform sampler2D BloomSampler;
uniform sampler2D NoiseSampler;
uniform float BloomStrength;
in vec2 texCoord;
out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + vec2(45.32));
    return fract(p.x * p.y);
}

void main() {
    vec2 uv = clamp(texCoord, vec2(0.001), vec2(0.999));
    vec3 scene = texture(DiffuseSampler, uv).rgb;
    vec2 noiseUV = fract(uv * vec2(1.7, 1.3) + vec2(0.013, 0.027));
    float noise = texture(NoiseSampler, noiseUV).r - 0.5;
    // Sub-pixel chroma-neutral distortion breaks the perfect Gaussian halo contour.
    vec2 warpedUV = clamp(uv + vec2(noise, -noise) * 0.00065, vec2(0.001), vec2(0.999));
    vec3 bloom = texture(BloomSampler, warpedUV).rgb;

    // HDR-like additive accumulation followed by a soft shoulder. This keeps
    // the core white-hot without flattening all saturated cyan/violet detail.
    vec3 hdr = scene + bloom * BloomStrength;
    vec3 mapped = hdr / (vec3(1.0) + max(hdr - vec3(1.0), vec3(0.0)) * 0.22);
    mapped = mix(mapped, 1.0 - exp(-hdr * 1.08), 0.22);

    float glint = step(0.9985, hash21(floor(uv * vec2(180.0, 100.0))));
    float vignette = 1.0 - 0.045 * smoothstep(0.38, 0.82, length((uv - 0.5) * vec2(1.0, 0.82)));
    vec3 subtleCoolGrade = mapped * vec3(1.012, 1.020, 1.035);
    vec3 result = subtleCoolGrade + vec3(0.35, 0.82, 1.0) * glint * 0.12;
    fragColor = vec4(result * vignette, 1.0);
}
