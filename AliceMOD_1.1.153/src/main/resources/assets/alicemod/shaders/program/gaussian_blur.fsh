#version 150

uniform sampler2D DiffuseSampler;
uniform vec2 InSize;
uniform vec2 Direction;
in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 stepUV = Direction / max(InSize, vec2(1.0));
    vec3 result = texture(DiffuseSampler, texCoord).rgb * 0.227027;
    result += texture(DiffuseSampler, texCoord + stepUV * 1.384615).rgb * 0.1945946;
    result += texture(DiffuseSampler, texCoord - stepUV * 1.384615).rgb * 0.1945946;
    result += texture(DiffuseSampler, texCoord + stepUV * 3.230769).rgb * 0.1216216;
    result += texture(DiffuseSampler, texCoord - stepUV * 3.230769).rgb * 0.1216216;
    result += texture(DiffuseSampler, texCoord + stepUV * 5.076923).rgb * 0.0702703;
    result += texture(DiffuseSampler, texCoord - stepUV * 5.076923).rgb * 0.0702703;
    fragColor = vec4(result, 1.0);
}
