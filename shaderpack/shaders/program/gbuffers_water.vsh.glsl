out vec2 vUV0;
out vec4 vColor;
flat out int vBlockId;

void main() {
    vUV0 = vaUV0;
    vColor = vaColor;
    vBlockId = int(mc_Entity.x + 0.5);

    vec4 pos = vec4(vaPosition + chunkOffset, 1.0);
    gl_Position = projectionMatrix * modelViewMatrix * pos;
}
