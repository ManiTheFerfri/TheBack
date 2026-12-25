#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/warp.glsl"

in vec3 vaPosition;
in vec4 vaColor;
in vec2 vaUV0;
in ivec2 vaUV2;
in vec3 vaNormal;
in vec4 at_tangent;
in vec2 mc_midTexCoord;
in ivec2 mc_Entity;

uniform int worldDay;
uniform int worldTime;
uniform vec3 chunkOffset;
uniform mat3 normalMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;

out vec2 vUV0;
out vec2 vLmCoord;
out vec2 vLightLevels;
out vec4 vColor;
out vec3 vPlayerPos;
out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec3 vNormalVS;
out vec3 vTangentVS;
flat out float vHasTangent;
flat out float vTangentSign;
flat out vec2 vSpriteMin;
flat out vec2 vSpriteSize;
flat out int vBlockId;

void main() {
    vUV0 = vaUV0;
    vLightLevels = clamp(floor(vec2(vaUV2) / 16.0), 0.0, 15.0);
    vLmCoord = (vLightLevels + 0.5) / 16.0;
    vColor = vaColor;

    vec2 halfSize = abs(vaUV0 - mc_midTexCoord);
    vSpriteMin = mc_midTexCoord - halfSize;
    vSpriteSize = max(halfSize * 2.0, vec2(1e-6));

    vec3 playerPos = vaPosition + chunkOffset;
    vPlayerPos = playerPos;
    vWorldPos = playerPos + cameraPosition;
    vWorldNormal = safeNormalize(vaNormal);

    vec3 projPlayerPos = playerPos;
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    if (shouldApplyLevel2Warp(ws)) {
        projPlayerPos = applyLevel2Warp(playerPos, ws.warpAngle);
    }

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
    vBlockId = mc_Entity.x;

    gl_Position = projectionMatrix * modelViewMatrix * vec4(projPlayerPos, 1.0);
}
