#version 150

uniform sampler2D DiffuseSampler;
uniform vec2 InSize;
uniform vec2 OutSize;
in vec2 texCoord;
out vec4 fragColor;

float luminance(vec3 color) {
    return dot(color, vec3(0.2126, 0.7152, 0.0722));
}

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + vec2(45.32));
    return fract(p.x * p.y);
}

vec3 brightSample(vec2 uv) {
    vec3 color = texture(DiffuseSampler, clamp(uv, vec2(0.001), vec2(0.999))).rgb;
    float mask = smoothstep(0.48, 1.02, luminance(color));
    return color * mask;
}

void main() {
    vec2 uv = clamp(texCoord, vec2(0.001), vec2(0.999));
    vec2 pixel = 1.0 / max(InSize, vec2(1.0));
    vec3 scene = texture(DiffuseSampler, uv).rgb;

    // Multi-radius bright-pass bloom. The short cross and diagonal taps produce
    // a soft, layered halo around bright Alice particles without blurring the world.
    vec3 bloom = brightSample(uv) * 0.22;
    bloom += brightSample(uv + vec2( 1.0, 0.0) * pixel * 2.0) * 0.10;
    bloom += brightSample(uv + vec2(-1.0, 0.0) * pixel * 2.0) * 0.10;
    bloom += brightSample(uv + vec2(0.0,  1.0) * pixel * 2.0) * 0.10;
    bloom += brightSample(uv + vec2(0.0, -1.0) * pixel * 2.0) * 0.10;
    bloom += brightSample(uv + vec2( 1.0,  1.0) * pixel * 4.0) * 0.07;
    bloom += brightSample(uv + vec2(-1.0,  1.0) * pixel * 4.0) * 0.07;
    bloom += brightSample(uv + vec2( 1.0, -1.0) * pixel * 4.0) * 0.07;
    bloom += brightSample(uv + vec2(-1.0, -1.0) * pixel * 4.0) * 0.07;
    bloom += brightSample(uv + vec2( 2.0, 0.0) * pixel * 7.0) * 0.05;
    bloom += brightSample(uv + vec2(-2.0, 0.0) * pixel * 7.0) * 0.05;
    bloom += brightSample(uv + vec2(0.0,  2.0) * pixel * 7.0) * 0.05;
    bloom += brightSample(uv + vec2(0.0, -2.0) * pixel * 7.0) * 0.05;

    // Fine aurora curtains are concentrated toward the upper portion of the view;
    // they add atmosphere but leave the crosshair, hotbar and scene readable.
    float waveA = 0.145 + 0.040 * sin(uv.x * 7.1 + sin(uv.x * 2.2) * 1.8);
    float waveB = 0.255 + 0.058 * sin(uv.x * 4.7 + 1.4 + sin(uv.x * 1.9) * 1.2);
    float waveC = 0.365 + 0.032 * sin(uv.x * 9.0 + 2.6);
    float curtainA = exp(-pow((uv.y - waveA) / 0.030, 2.0));
    float curtainB = exp(-pow((uv.y - waveB) / 0.046, 2.0));
    float curtainC = exp(-pow((uv.y - waveC) / 0.025, 2.0));
    float upperFade = 1.0 - smoothstep(0.40, 0.66, uv.y);
    float auroraMask = (curtainA * 0.42 + curtainB * 0.30 + curtainC * 0.18) * upperFade;

    vec3 cyan = vec3(0.10, 0.82, 1.00);
    vec3 blue = vec3(0.16, 0.38, 1.00);
    vec3 violet = vec3(0.70, 0.24, 1.00);
    float colorFlow = clamp(0.5 + 0.5 * sin(uv.x * 4.2 + uv.y * 3.0), 0.0, 1.0);
    vec3 auroraColor = mix(mix(cyan, blue, colorFlow), violet, smoothstep(0.48, 0.96, uv.x));
    float fineShimmer = 0.82 + 0.18 * sin(uv.x * 48.0 + uv.y * 13.0);
    vec3 aurora = auroraColor * auroraMask * fineShimmer * 0.12;

    // Sparse pinprick glints along the curtains emulate distant energy motes.
    vec2 starGrid = uv * vec2(112.0, 64.0);
    vec2 starCell = floor(starGrid);
    vec2 starLocal = fract(starGrid) - 0.5;
    float starRandom = hash21(starCell);
    float starShape = 1.0 - smoothstep(0.015, 0.075, length(starLocal));
    float stars = step(0.996, starRandom) * starShape * upperFade;

    // Restrained cool-blue grade and edge falloff keep the shader cinematic rather
    // than washing every block with a flat purple overlay.
    float vignette = 1.0 - 0.10 * smoothstep(0.34, 0.78, length((uv - 0.5) * vec2(1.0, 0.82)));
    vec3 graded = scene * vec3(1.025, 1.018, 1.055);
    vec3 result = graded + bloom * 0.34 + aurora + vec3(0.54, 0.82, 1.0) * stars * 0.26;
    result *= vignette;

    fragColor = vec4(result, 1.0);
}
