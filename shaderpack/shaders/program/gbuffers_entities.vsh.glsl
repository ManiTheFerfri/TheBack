#include "/lib/common.glsl"

out vec2 vUV0;
out vec2 vLmCoord;
out vec2 vLightLevels;
out vec4 vColor;
out vec3 vNormalVS;

void main() {
    vUV0 = vaUV0;
    vLightLevels = clamp(floor(vec2(vaUV2) / 16.0), 0.0, 15.0);
    vLmCoord = (vLightLevels + 0.5) / 16.0;
    vColor = vaColor;
    vNormalVS = safeNormalize(normalMatrix * vaNormal);

    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
}
