#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/puddles.glsl"

#define PUDDLES 1 // [0 1]

uniform int worldDay;
uniform int worldTime;
uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D colortex3;
uniform sampler2D colortex4;
uniform sampler2D colortex6;
uniform sampler2D depthtex0;
uniform sampler2D depthtex1;
uniform sampler2D puddleNoiseTex;
uniform sampler2D puddleNoise2Tex;

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColortex0;

void main() {
    vec4 mainTexture = texture(colortex0, vUV);
    vec4 color = mainTexture;

    vec4 c4 = texture(colortex4, vUV);
    bool isEntity = c4.g > 0.5;
    float handMask = c4.b;
    if (handMask > 0.5) {
        fragColortex0 = mainTexture;
        return;
    }

    vec4 c2 = texture(colortex2, vUV);
    int matId = int(round(c2.a * 255.0));
    if (matId == 250) {
        fragColortex0 = mainTexture;
        return;
    }

    float depth = texture(depthtex0, vUV).r;
    if (depth >= 0.99999) {
        fragColortex0 = mainTexture;
        return;
    }

    vec4 c1 = texture(colortex1, vUV);
    vec3 normalVS = safeNormalize(c1.xyz);
    float smoothness = c1.w;

    vec4 c3 = texture(colortex3, vUV);
    float f0 = c3.r;
    float emissive = c3.b;

    vec3 viewPos = viewPosFromDepth(depth, vUV);
    vec3 worldPos = viewToWorldSpace(viewPos);

    bool isEmergencyMat = (matId == 19 || matId == 20 || (matId >= 27 && matId <= 31));
    bool isEmergencyLens = isEmergencyMat && (emissive > 0.5);
    bool isPureRedLens = isEmergencyLens && (c2.g + c2.b < 0.05);
    bool isPureWhiteLens = isEmergencyLens && !isPureRedLens;
    bool isEmissiveOrLens = (emissive > 0.0 || matId == 100 || isEmergencyLens);

    // 1. Glossy blocks & LabPBR ItemDisplay props FIRST (before puddles)
    if (matId == 22) {
        color = getReflection7(color, vUV, mainTexture, cameraBobOffset, colortex0, depthtex0, 1);
    } else if (matId == 23) {
        color = getReflection7(color, vUV, mainTexture, cameraBobOffset, colortex0, depthtex0, 10);
    } else if (matId == 26) {
        color = getReflection7(color, vUV, mainTexture, cameraBobOffset, colortex0, depthtex0, 20);
    } else if (matId == 25 || (isEntity && smoothness >= 0.70 && !isEmergencyMat)) {
        vec4 glossy = getReflection7(color, vUV, mainTexture, cameraBobOffset, colortex0, depthtex0, 1);
        float effSmooth = (matId == 25) ? max(smoothness, 0.75) : smoothness;
        float f0Val = clamp((f0 > 0.0) ? f0 : 0.04, 0.0, 1.0);
        float ndotv = clamp(dot(normalVS, safeNormalize(-viewPos)), 0.0, 1.0);
        float fresnel = f0Val + (1.0 - f0Val) * pow(1.0 - ndotv, 5.0);
        float specWeight = clamp(effSmooth * mix(0.25, 1.0, fresnel), 0.0, 1.0);
        color = mix(color, glossy, specWeight);
    }

    // 2. Wet puddles (L1 Y=21, L324 Y=1 with 16 portal centers & Y=65 gas-station exclusion)
#if PUDDLES == 1
    float waterAlpha = texture(colortex6, vUV).a;
    if ((!isEntity || matId == 22) && !(waterAlpha > 0.0) && !isEmissiveOrLens) {
        WorldDayState ws = decodeWorldDay(worldDay, worldTime);
        int levelId = resolveLevelId(ws);

        if (levelId == 2) {
            vec2 emptyCenters[MAX_PUDDLE_CENTERS];
            color = applyPuddlePlane(
                color, mainTexture, viewPos, worldPos, cameraBobOffset,
                colortex0, depthtex0, puddleNoiseTex, puddleNoise2Tex,
                21.0, 0.5, 0.8, 0.85, emptyCenters, 0
            );
        } else if (levelId == 6) {
            vec2 l324Centers[MAX_PUDDLE_CENTERS] = vec2[MAX_PUDDLE_CENTERS](
                vec2(300.0,   0.0),
                vec2(-300.0,  0.0),
                vec2(0.0,   300.0),
                vec2(0.0,  -300.0),
                vec2(150.0, 150.0),
                vec2(150.0,-150.0),
                vec2(-150.0,150.0),
                vec2(-150.0,-150.0),
                vec2(100.0, 200.0),
                vec2(100.0,-200.0),
                vec2(-100.0,200.0),
                vec2(-100.0,-200.0),
                vec2(200.0, 100.0),
                vec2(-200.0,100.0),
                vec2(200.0,-100.0),
                vec2(-200.0,-100.0)
            );
            color = applyPuddlePlane(
                color, mainTexture, viewPos, worldPos, cameraBobOffset,
                colortex0, depthtex0, puddleNoiseTex, puddleNoise2Tex,
                1.0, 0.4, 0.7, 0.75, l324Centers, MAX_PUDDLE_CENTERS
            );

            float opaqueDepth = texture(depthtex1, vUV).r;
            vec3 opaqueWorldPos = viewToWorldSpace(viewPosFromDepth(opaqueDepth, vUV));
            bool insideGasStation = (opaqueWorldPos.x > 33.0 && opaqueWorldPos.x < 56.0 &&
                                     opaqueWorldPos.z > 0.0  && opaqueWorldPos.z < 27.0);
            if (!insideGasStation) {
                vec2 emptyCenters[MAX_PUDDLE_CENTERS];
                color = applyPuddlePlane(
                    color, mainTexture, viewPos, worldPos, cameraBobOffset,
                    colortex0, depthtex0, puddleNoiseTex, puddleNoise2Tex,
                    65.0, 0.4, 0.9, 0.95, emptyCenters, 0
                );
            }
        }
    }
#endif

    // 3. Emergency-light lens-only boost (never boost grey metal housing)
    if (isPureWhiteLens) {
        color = vec4(1.0);
    } else if (isPureRedLens) {
        color = vec4(1.0, 0.0, 0.0, 1.0);
    }

    // 4. Preserve HDR values into composite2 so Level 1 mist does not crush 20x puddle bloom below 1.0
    fragColortex0 = vec4(max(color.rgb, 0.0), 1.0);
}
