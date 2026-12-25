#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/vhs.glsl"

in vec3 vaPosition;
in vec2 vaUV0;

uniform int worldDay;
uniform int worldTime;
uniform mat4 projectionMatrix;
uniform mat4 modelViewMatrix;

out vec2 vUV;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    vec4 clipPos = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
    if (ws.levelId == 0 && ws.overlayState == 0) {
        gl_Position = clipPos;
    } else {
        gl_Position = vec4(clipPos.xy / mix(1.0, 0.70, DISTORTION_STRENGTH), clipPos.zw);
    }
    vUV = vaUV0;
}
