#version 150

in vec3 Position;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float GameTime;
uniform int VfxModule;
uniform float VfxNoise;
uniform float VfxFlow;

out vec4 vertexColor;
out vec3 viewPosition;
out float vfxPhase;

void main() {
    vec4 viewPos = ModelViewMat * vec4(Position, 1.0);
    float phase = GameTime * VfxFlow;
    float wave = sin(Position.y * 3.2 + phase * 2.1) * cos(Position.x * 2.7 - phase);
    float warp = (VfxModule == 4 || VfxModule == 5) ? wave * VfxNoise * 0.018 : 0.0;
    viewPos.xyz += normalize(viewPos.xyz + vec3(0.0001)) * warp;
    gl_Position = ProjMat * viewPos;
    vertexColor = Color;
    viewPosition = viewPos.xyz;
    vfxPhase = phase;
}
