#version 150

in vec4 Position;
uniform mat4 ProjMat;
uniform vec2 OutSize;

out vec2 texCoord;

void main() {
    // Minecraft 1.20.1 post-process quads are specified in pixel coordinates.
    // Project them through the same matrix as the vanilla blit shader instead
    // of treating pixel coordinates as clip-space coordinates.
    vec4 outPos = ProjMat * vec4(Position.xy, 0.0, 1.0);
    gl_Position = vec4(outPos.xy, 0.2, 1.0);

    // Use the output target dimensions for correct full-screen UV mapping.
    texCoord = Position.xy / max(OutSize, vec2(1.0));
}
