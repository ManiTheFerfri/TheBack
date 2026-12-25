#include "/lib/common.glsl"

out vec2 vUV0;
out vec2 vLmCoord;
out vec2 vLightLevels;
out vec4 vColor;
out vec3 vNormalVS;
flat out int vBlockId;

void main() {
    vUV0 = vaUV0;
    vLightLevels = clamp(floor(vec2(vaUV2) / 16.0), 0.0, 15.0);
    vLmCoord = (vLightLevels + 0.5) / 16.0;
    vColor = vaColor;
    vNormalVS = safeNormalize(normalMatrix * vaNormal);
    vBlockId = int(mc_Entity.x + 0.5);

    vec4 pos = vec4(vaPosition + chunkOffset, 1.0);
    gl_Position = projectionMatrix * modelViewMatrix * pos;
}
