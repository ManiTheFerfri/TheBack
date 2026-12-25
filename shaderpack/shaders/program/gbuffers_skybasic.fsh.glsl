#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/sky.glsl"

uniform int worldDay;
uniform int worldTime;
uniform float viewWidth;
uniform float viewHeight;

in vec4 vColor;

/* RENDERTARGETS: 0,2,5 */
layout(location = 0) out vec4 fragColortex0;
layout(location = 1) out vec4 fragColortex2;
layout(location = 2) out vec4 fragColortex5;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);

    if (levelId == 4) {
        vec2 screenUV = gl_FragCoord.xy / vec2(viewWidth, viewHeight);
        vec3 rd = viewDirFromUv(screenUV);
        vec3 skyCol = getSky(rd, getSunsetTimer(worldTime), getGameTime());
        fragColortex0 = vec4(skyCol, 1.0);
        fragColortex2 = vec4(skyCol, 15.0 / 255.0);
        fragColortex5 = vec4(1.0);
        return;
    }

    fragColortex0 = vec4(vColor.rgb, 1.0);
    fragColortex2 = vec4(vColor.rgb, 0.0);
    fragColortex5 = vec4(1.0);
}
