#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/sky.glsl"
#include "/lib/shadows.glsl"
#include "/lib/volumetrics.glsl"
#include "/lib/grass_shells.glsl"
#include "/lib/birds.glsl"

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColortex0;

void main() {
    vec4 mainColor = texture(colortex0, vUV);
    vec3 color = mainColor.rgb;

    float handMask = texture(colortex4, vUV).b;
    if (handMask > 0.5) {
        fragColortex0 = mainColor;
        return;
    }

    vec4 c2 = texture(colortex2, vUV);
    int matId = int(round(c2.a * 255.0));
    if (matId == 250) {
        fragColortex0 = mainColor;
        return;
    }

    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);
    float sunsetTimer = getSunsetTimer(worldTime);
    float gt = getGameTime();

    float depth = texture(depthtex0, vUV).r;
    float opaqueDepth = texture(depthtex1, vUV).r;
    vec3 worldRayDir = viewDirFromUv(vUV);
    float opaqueDist = (opaqueDepth >= 0.99999) ? 1000.0 : length(viewPosFromDepth(opaqueDepth, vUV));

    // 1. Poolrooms 150-step Bayer-dithered sun shafts
    if (levelId == 4 && matId != 15 && (sunsetTimer < 0.35 || sunsetTimer > 0.60)) {
        vec3 tViewPos = viewPosFromDepth(depth, vUV);
        vec3 playerPos = viewToPlayerSpace(tViewPos);
        color = applyPoolroomsShafts(color, vUV, playerPos, sunsetTimer);
    }

    // 2. Level 1 Y=21.75 drifting 3D-noise mist (preserving pure-white/pure-red emergency lenses)
    if (levelId == 2) {
        bool isEmergencyMat = (matId == 19 || matId == 20 || (matId >= 27 && matId <= 31));
        bool isPureWhiteLens = isEmergencyMat && (c2.r + c2.g + c2.b >= 3.0);
        bool isPureRedLens = isEmergencyMat && (c2.r >= 1.0 && (c2.g + c2.b) <= 0.0);
        bool preserveLens = (isPureWhiteLens || isPureRedLens);
        color = applyLevel1Mist(color, worldRayDir, opaqueDist, gt, preserveLens);
    }

    // 3. Shell-raymarched 3D windswept grass (InfField & L324)
    if (levelId == 5 || levelId == 6) {
        bool lightningActive = (lightningBoltPosition.w > 0.5);
        color = evalShellGrass(color, worldRayDir, opaqueDist, levelId, gt, lightningActive);
    }

    // 4. Infinite Field birds (O(1) birdMaskSampler tap on GL43; procedural silhouettes on GL41)
    if (levelId == 5 && depth >= 0.99999) {
        #ifdef GL43_CINEMA
        float birdDistNorm = texture(birdMaskSampler, vUV).r;
        if (birdDistNorm > 0.0) {
            float birdDist = birdDistNorm * 128.0;
            color = applyDistanceFog(vec3(0.0), birdDist, -10.0, 90.0, vec3(0.8));
        }
        #else
        color = evalProceduralBirds(color, worldRayDir, gt);
        #endif
    }

    // 5. Final LDR clamp (matches upstream everything_prebloom RGBA8)
    fragColortex0 = vec4(clamp(color.rgb, 0.0, 1.0), 1.0);
}
