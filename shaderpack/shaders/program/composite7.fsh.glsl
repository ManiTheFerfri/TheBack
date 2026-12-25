#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/vhs.glsl"

uniform int worldDay;
uniform int worldTime;
uniform float viewWidth;
uniform float viewHeight;
uniform sampler2D colortex0;
uniform sampler2D colortex4;
uniform sampler2D depthtex0;

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColortex0;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    if (ws.levelId == 0 && ws.overlayState == 0) {
        fragColortex0 = vec4(texture(colortex0, vUV).rgb, 1.0);
        return;
    }

    vec2 rawUv = vUV;
    vec2 baseUv = rawUv;
    if (ws.isCutscene && abs(ws.cutsceneRollRad) > 0.001) {
        float aspect = viewWidth / max(viewHeight, 1.0);
        baseUv = applyCutsceneRoll(baseUv, ws.cutsceneRollRad, aspect);
    }
    vec2 distUv = barrelDistort(baseUv);

    vec3 color = (ws.overlayState >= 2 && ws.overlayState <= 5)
        ? vec3(0.0)
        : applyMotionBlur(colortex0, depthtex0, colortex4, distUv);
    color = applyVhsOverlaysAndGrain(color, distUv, rawUv, ws.overlayState, getGameTime());

    fragColortex0 = vec4(color, 1.0);
}
