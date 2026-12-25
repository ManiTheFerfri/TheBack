#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/glitch.glsl"

uniform int worldDay;
uniform int worldTime;
uniform sampler2D colortex0;

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColor;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    if (ws.glitchTime <= 0.0) {
        fragColor = texture(colortex0, vUV);
    } else {
        fragColor = applyGlitch(colortex0, vUV, ws.glitchTime, getGameTime());
    }
}
