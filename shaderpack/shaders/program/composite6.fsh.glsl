#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/bloom.glsl"
#include "/lib/sky.glsl"
#include "/lib/shadows.glsl"

uniform int worldDay;
uniform int worldTime;
uniform float viewWidth;
uniform float viewHeight;
uniform sampler2D colortex0;
uniform sampler2D colortex5;
uniform sampler2D depthtex1;
uniform sampler2D superNoiseTex;

#include "/lib/volumetrics.glsl"

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColortex0;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    if (ws.levelId == 0 && ws.overlayState == 0) {
        fragColortex0 = vec4(texture(colortex0, vUV).rgb, 1.0);
        return;
    }

    vec3 combined = evalBloomCombine(colortex0, colortex5, vUV);

    if (ws.overlayState == 1) {
        combined = vec3(0.0);
    }

    if (ws.levelId == 6) {
        float opaqueDepth = texture(depthtex1, vUV).r;
        vec3 worldRayDir = viewDirFromUv(vUV);
        float opaqueDepthDist = (opaqueDepth >= 0.99999) ? 1000.0 : length(viewPosFromDepth(opaqueDepth, vUV));
        combined = clamp(applyLevel324Cones(combined, vUV, worldRayDir, opaqueDepthDist), 0.0, 1.0);
    }

    if (ws.overlayState == 3) {
        combined = vec3(0.0);
    }

    fragColortex0 = vec4(clamp(combined, 0.0, 1.0), 1.0);
}
