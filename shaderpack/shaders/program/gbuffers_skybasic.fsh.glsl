#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"

in vec4 vColor;

/* RENDERTARGETS: 0,2,5 */
layout(location = 0) out vec4 fragColortex0;
layout(location = 1) out vec4 fragColortex2;
layout(location = 2) out vec4 fragColortex5;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    float matId = (resolveLevelId(ws) == 4) ? (15.0 / 255.0) : 0.0;

    fragColortex0 = vec4(vColor.rgb, 1.0);
    fragColortex2 = vec4(vColor.rgb, matId);
    fragColortex5 = vec4(1.0);
}
