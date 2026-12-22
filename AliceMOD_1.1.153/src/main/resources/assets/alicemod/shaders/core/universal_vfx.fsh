#version 150

in vec4 vertexColor;
in vec3 viewPosition;
in float vfxPhase;

uniform float GameTime;
uniform int VfxModule;
uniform float VfxNoise;
uniform float VfxFlow;
uniform float VfxIntensity;
uniform vec4 ColorModulator;

out vec4 fragColor;

float aliceHash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

float aliceNoise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = aliceHash31(i + vec3(0,0,0));
    float b = aliceHash31(i + vec3(1,0,0));
    float c = aliceHash31(i + vec3(0,1,0));
    float d = aliceHash31(i + vec3(1,1,0));
    float e = aliceHash31(i + vec3(0,0,1));
    float g = aliceHash31(i + vec3(1,0,1));
    float h = aliceHash31(i + vec3(0,1,1));
    float j = aliceHash31(i + vec3(1,1,1));
    return mix(mix(mix(a,b,f.x),mix(c,d,f.x),f.y),
               mix(mix(e,g,f.x),mix(h,j,f.x),f.y),f.z);
}

void main() {
    vec3 rgb = vertexColor.rgb * ColorModulator.rgb;
    float alpha = vertexColor.a * ColorModulator.a;
    float time = GameTime * VfxFlow;
    float n = aliceNoise3(viewPosition * (1.8 + VfxNoise * 5.0) + vec3(time * 0.7));
    float flow = 0.78 + 0.22 * sin((viewPosition.x + viewPosition.y * 0.7 + viewPosition.z) * 5.0 - time * 5.0);
    float pulse = 0.91 + 0.09 * sin(time * 4.0 + length(viewPosition) * 0.08);
    float glow = pow(max(max(rgb.r, rgb.g), rgb.b), 2.0);

    if (VfxModule == 1 || VfxModule == 12) {
        rgb *= (1.0 + VfxIntensity * 0.55);
        rgb += rgb * glow * 0.55;
    } else if (VfxModule == 2 || VfxModule == 11) {
        float bands = 0.65 + 0.35 * sin((viewPosition.y + viewPosition.x * 0.45) * 11.0 - time * 7.0);
        rgb *= bands * flow;
    } else if (VfxModule == 3) {
        rgb *= mix(1.0 - VfxNoise * 0.45, 1.0 + VfxNoise * 0.45, n);
        alpha *= smoothstep(0.05, 0.95, n);
    } else if (VfxModule == 4 || VfxModule == 5) {
        float ripple = sin(length(viewPosition.xz) * 8.0 - time * 9.0 + n * 2.0);
        rgb += vec3(0.12, 0.28, 0.5) * abs(ripple) * VfxNoise;
        alpha *= 0.88 + 0.12 * abs(ripple);
    } else if (VfxModule == 6 || VfxModule == 9) {
        float threshold = fract(time * 0.23 + n * 0.16);
        alpha *= smoothstep(threshold - 0.16, threshold + 0.12, n + 0.25);
    } else if (VfxModule == 7) {
        float rim = pow(clamp(1.0 - abs(normalize(viewPosition).y), 0.0, 1.0), 1.7);
        rgb = mix(rgb, vec3(0.82, 0.96, 1.0), rim * 0.52);
        rgb *= 1.0 + rim * 0.8;
    } else if (VfxModule == 8) {
        vec3 spectral = mix(vec3(0.12, 0.58, 1.0), vec3(0.72, 0.24, 1.0), 0.5 + 0.5 * sin(time + viewPosition.y * 1.7));
        rgb = mix(rgb, spectral, 0.28);
    } else if (VfxModule == 10) {
        float scan = 0.72 + 0.28 * smoothstep(0.25, 0.95, sin(viewPosition.y * 28.0 - time * 10.0) * 0.5 + 0.5);
        rgb *= scan;
    } else if (VfxModule == 13) {
        float wave = 0.72 + 0.28 * sin(length(viewPosition.xz) * 12.0 - time * 12.0);
        rgb *= wave;
    } else {
        rgb *= pulse * flow;
    }

    // HDR-like values are intentionally allowed above 1.0; additive blending and the optional
    // post-process bloom preserve the hot core while keeping alpha independent from intensity.
    rgb *= (1.0 + VfxIntensity * 0.12);
    fragColor = vec4(max(rgb, vec3(0.0)), clamp(alpha, 0.0, 1.0));
}
