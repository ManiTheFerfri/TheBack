#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/sky.glsl"
#include "/lib/shadows.glsl"
#include "/lib/water_ssr.glsl"

uniform int worldDay;
uniform int worldTime;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D colortex4;
uniform sampler2D colortex6;
uniform sampler2D colortex7;
uniform sampler2D depthtex1;

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColortex0;

void main() {
    // 1. Read lit opaque + underwater scene
    vec3 sceneCol = texture(colortex0, vUV).rgb;

    // 2. Hand mask passthrough
    float handMask = texture(colortex4, vUV).b;
    if (handMask > 0.5) {
        fragColortex0 = vec4(sceneCol, 1.0);
        return;
    }

    // 3. Read water buffer (premultiplied Porter-Duff Over on cleared RGBA16F)
    vec4 waterBuf = texture(colortex6, vUV);
    bool isWater = waterBuf.a > 0.001;
    vec3 waterStraightRgb = waterBuf.rgb / max(waterBuf.a, 1e-4);
    vec4 waterOverlay = vec4(0.0);

    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);
    int matId = int(round(texture(colortex2, vUV).a * 255.0));
    vec3 opaqueNormalVS = safeNormalize(texture(colortex1, vUV).xyz);

    // 4. Mat 18 (pool_tiles) SSR FIRST (before non-water translucency blend)
    if (levelId == 4 && matId == 18 && !isWater) {
        float opaqueDepth = texture(depthtex1, vUV).r;
        vec3 viewPos = viewPosFromDepth(opaqueDepth, vUV);
        if (opaqueNormalVS.z < 0.6 && vUV.x > 0.25 && vUV.x < 0.75) {
            waterOverlay = mix(
                getWaterReflection(vec4(sceneCol, 1.0), opaqueNormalVS, opaqueDepth, vUV, viewPos, 0.1) * 0.3,
                vec4(0.0),
                smoothstep(0.0, 0.52, abs(vUV.x * 2.0 - 1.0))
            );
        }
    // 5. Poolrooms water (water viewPos from depthtex0, opaque underwater from depthtex1)
    } else if (levelId == 4 && isWater) {
        float waterDepth = texture(depthtex0, vUV).r;
        float opaqueDepth = texture(depthtex1, vUV).r;
        float sunsetTimer = getSunsetTimer(worldTime);
        vec3 finalWaterRgb = evalPoolroomsWater(vUV, waterDepth, opaqueDepth, opaqueNormalVS, sunsetTimer, getGameTime());
        waterOverlay = vec4(clamp(finalWaterRgb, 0.0, 1.0), 1.0);
    // 6. L324 dark water
    } else if (levelId == 6 && isWater) {
        waterOverlay = vec4(waterStraightRgb * 0.2, waterBuf.a * 0.2);
    } else if (isWater) {
        waterOverlay = vec4(waterStraightRgb, waterBuf.a);
    }

    // 7. Composite waterOverlay onto sceneCol
    sceneCol = mix(sceneCol, clamp(waterOverlay.rgb, 0.0, 1.0), clamp(waterOverlay.a, 0.0, 1.0));

    // 8. Non-water translucency + foreground weather (premultiplied Porter-Duff Over) AFTER waterOverlay
    vec4 transBuf = texture(colortex7, vUV);
    if (transBuf.a > 0.001) {
        sceneCol = sceneCol * (1.0 - clamp(transBuf.a, 0.0, 1.0)) + transBuf.rgb;
    }

    // 9. Final clamped output
    fragColortex0 = vec4(clamp(sceneCol, 0.0, 1.0), 1.0);
}
