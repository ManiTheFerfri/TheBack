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

uniform int worldDay;
uniform int worldTime;
uniform sampler2D specular;
uniform mat4 gbufferProjection;
uniform mat3 normalMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform mat4 textureMatrix;

out vec2 vUV0;
out vec2 vLmCoord;
out vec2 vLightLevels;
out vec4 vColor;
out vec3 vNormalVS;
out vec3 vTangentVS;
flat out float vHasTangent;
flat out float vTangentSign;
out float vVertexDistance;

void main() {
    vUV0 = (textureMatrix * vec4(vaUV0, 0.0, 1.0)).xy;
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

    vec3 localPos = vaPosition;
    vec2 midUV = (textureMatrix * vec4(mc_midTexCoord, 0.0, 1.0)).xy;
    vec2 specUV = (dot(mc_midTexCoord, mc_midTexCoord) > 1e-8) ? mix(vUV0, midUV, 0.01) : vUV0;
    float specB = textureLod(specular, specUV, 0.0).b;
    if (abs(specB - 254.0 / 255.0) < 0.001) {
        localPos += (fract(sin(vaPosition.x) * 100000.0) / 3.0) - 0.2;
    }

    vec4 viewPos = modelViewMatrix * vec4(localPos, 1.0);
    vVertexDistance = length(viewPos.xyz);

    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    if (shouldApplyLevel2Warp(ws)) {
        vec3 playerPos = (gbufferModelViewInverse * viewPos).xyz;
        playerPos = applyLevel2Warp(playerPos, ws.warpAngle);
        gl_Position = gbufferProjection * (gbufferModelView * vec4(playerPos, 1.0));
    } else {
        gl_Position = projectionMatrix * viewPos;
    }
}
