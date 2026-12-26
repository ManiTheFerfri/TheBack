#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/warp.glsl"

in vec3 vaPosition;
in vec4 vaColor;
in vec2 vaUV0;
in ivec2 vaUV2;
in ivec2 mc_Entity;

uniform int worldDay;
uniform int worldTime;
uniform vec3 chunkOffset;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;

out vec2 vUV0;
out vec2 vLmCoord;
out vec4 vColor;
flat out int vBlockId;

void main() {
    vUV0 = vaUV0;
    vec2 lightLevels = clamp(floor(vec2(vaUV2) / 16.0), 0.0, 15.0);
    vLmCoord = (lightLevels + 0.5) / 16.0;
    vColor = vaColor;
    vBlockId = mc_Entity.x;

    vec3 playerPos = vaPosition + chunkOffset;
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    if (shouldApplyLevel2Warp(ws)) {
        playerPos = applyLevel2Warp(playerPos, ws.warpAngle);
    }
    gl_Position = projectionMatrix * modelViewMatrix * vec4(playerPos, 1.0);
}
