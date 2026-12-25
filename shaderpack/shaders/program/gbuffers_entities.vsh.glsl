#include "/lib/common.glsl"

out vec2 vUV0;
out vec2 vLmCoord;
out vec2 vLightLevels;
out vec4 vColor;
out vec3 vNormalVS;
out vec3 vTangentVS;
flat out float vHasTangent;
flat out float vTangentSign;

void main() {
    vUV0 = vaUV0;
    vLightLevels = clamp(floor(vec2(vaUV2) / 16.0), 0.0, 15.0);
    vLmCoord = (vLightLevels + 0.5) / 16.0;
    vColor = vaColor;

    vec3 N = safeNormalize(normalMatrix * vaNormal);
    vec3 rawT = normalMatrix * at_tangent.xyz;
    vec3 orthoT = rawT - N * dot(N, rawT);
    float orthoLen2 = dot(orthoT, orthoT);
    vec3 T;
    if (orthoLen2 > 1e-8) {
        T = orthoT * inversesqrt(orthoLen2);
        vHasTangent = 1.0;
    } else {
        vec3 up = (abs(N.y) < 0.999) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        T = safeNormalize(cross(up, N));
        vHasTangent = 0.0;
    }
    vTangentSign = (at_tangent.w < 0.0) ? -1.0 : 1.0;

    vNormalVS = N;
    vTangentVS = T;

    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
}
