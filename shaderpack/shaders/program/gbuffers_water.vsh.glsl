in vec3 vaPosition;
in vec4 vaColor;
in vec2 vaUV0;
in ivec2 mc_Entity;

uniform vec3 chunkOffset;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;

out vec2 vUV0;
out vec4 vColor;
flat out int vBlockId;

void main() {
    vUV0 = vaUV0;
    vColor = vaColor;
    vBlockId = mc_Entity.x;

    vec4 pos = vec4(vaPosition + chunkOffset, 1.0);
    gl_Position = projectionMatrix * modelViewMatrix * pos;
}
