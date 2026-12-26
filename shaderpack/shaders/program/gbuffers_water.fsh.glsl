#include "/lib/worldday_decode.glsl"

uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform int worldDay;
uniform int worldTime;

in vec2 vUV0;
in vec2 vLmCoord;
in vec4 vColor;
flat in int vBlockId;

/* RENDERTARGETS: 6,7 */
layout(location = 0) out vec4 fragColortex6;
layout(location = 1) out vec4 fragColortex7;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);

    vec4 vanillaWater = texture(gtexture, vUV0) * vColor;
    if (vanillaWater.a < 0.001) {
        discard;
    }
    vec3 lmColor = max(texture(lightmap, vLmCoord).rgb, vec3(0.0));
    if (levelId == 4) {
        lmColor = lmColor * lmColor * lmColor;
    }
    vanillaWater.rgb *= lmColor;

    if (vBlockId == 207) {
        fragColortex6 = vanillaWater;
        fragColortex7 = vec4(0.0);
    } else {
        fragColortex6 = vec4(0.0);
        fragColortex7 = vanillaWater;
    }
}
