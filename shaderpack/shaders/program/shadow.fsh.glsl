#include "/lib/consts.glsl"
#include "/lib/worldday_decode.glsl"

uniform int worldDay;
uniform int worldTime;
uniform sampler2D gtexture;

in vec3 vWorldPos;
flat in int vBlockId;
in vec2 vUV0;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);

    // L0 ceiling clip so the ceiling never blocks the overhead shadowmap
    if (levelId == 1 && vWorldPos.y >= 25.0) {
        discard;
    }

    // Discard non-occluding blocks individually (do NOT discard ordinary id == 0 terrain)
    if (vBlockId == 104 || vBlockId == 15 || vBlockId == 207 ||
        vBlockId == 102 || vBlockId == 103 || vBlockId == 16 ||
        vBlockId == 19 || vBlockId == 20 || (vBlockId >= 27 && vBlockId <= 31)) {
        discard;
    }

    if (texture(gtexture, vUV0).a < 0.1) {
        discard;
    }
}
