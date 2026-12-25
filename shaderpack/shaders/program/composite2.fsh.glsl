#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/sky.glsl"
#include "/lib/shadows.glsl"

uniform int worldDay;
uniform int worldTime;
uniform vec4 lightningBoltPosition;
uniform float viewWidth;
uniform float viewHeight;
uniform sampler2D colortex0;
uniform sampler2D colortex2;
uniform sampler2D colortex4;
uniform sampler2D colortex7;
uniform sampler2D depthtex0;
uniform sampler2D depthtex1;
uniform sampler2D superNoiseTex;
#ifdef GL43_CINEMA
uniform usampler2D birdMaskSampler;
#endif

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
    float grassHitDist = opaqueDist;
    if (levelId == 5 || levelId == 6) {
        bool lightningActive = (lightningBoltPosition.w > 0.5);
        color = evalShellGrass(color, worldRayDir, opaqueDist, levelId, gt, lightningActive, grassHitDist);
    }

    // 4. Infinite Field birds (O(1) nearest birdMaskSampler tap on GL43; sky-only procedural silhouettes on GL41)
    if (levelId == 5) {
        #ifdef GL43_CINEMA
        ivec2 maskSize = textureSize(birdMaskSampler, 0);
        ivec2 maskPx = clamp(ivec2(vUV * vec2(maskSize)), ivec2(0), maskSize - ivec2(1));
        uint invDist = texelFetch(birdMaskSampler, maskPx, 0).r;
        if (invDist > 0u) {
            float birdDist = (1.0 - float(invDist) / 65535.0) * 128.0;
            if (birdDist < grassHitDist) {
                color = applyDistanceFog(vec3(0.0), birdDist, -10.0, 90.0, vec3(0.8));
            }
        }
        #else
        if (depth >= 0.99999) {
            color = evalProceduralBirds(color, worldRayDir, gt, grassHitDist);
        }
        #endif
    }

    // 5. Preserve foreground weather/translucency (colortex7) when shell grass occludes background
    if (grassHitDist < opaqueDist - 1e-4) {
        vec4 fgTrans = texture(colortex7, vUV);
        if (fgTrans.a > 0.001) {
            color = color * (1.0 - clamp(fgTrans.a, 0.0, 1.0)) + fgTrans.rgb;
        }
    }

    // 6. Final LDR clamp (matches upstream everything_prebloom RGBA8)
    fragColortex0 = vec4(clamp(color.rgb, 0.0, 1.0), 1.0);
}
