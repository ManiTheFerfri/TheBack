#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/sky.glsl"
#include "/lib/shadows.glsl"
#include "/lib/voxel_lights.glsl"
#include "/lib/dda_voxel.glsl"

uniform sampler2D depthtex0;

#include "/lib/flashlight.glsl"

uniform int worldDay;
uniform int worldTime;
uniform vec4 lightningBoltPosition;
uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D colortex3;
uniform sampler2D colortex4;
uniform sampler2D colortex5;

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColortex0;

// FIXED Bug #8: 14 taps (7 X + 7 Y) with coeff = 1.0 / 14.0 and ZERO "* 2" multipliers -> exact 1.0 sum.
float blurSsao(vec2 uv) {
    float acc = 0.0;
    const float coeff = 1.0 / 14.0;
    const float stepUv = 0.001;
    for (int x = -3; x <= 3; x++) {
        acc += coeff * texture(colortex4, uv + vec2(float(x) * stepUv, 0.0)).r;
        acc += coeff * texture(colortex4, uv + vec2(0.0, float(x) * stepUv)).r;
    }
    return clamp(acc, 0.0, 1.0);
}

void main() {
    vec4 existing = texture(colortex0, vUV);

    // Hand mask passthrough
    float handMask = texture(colortex4, vUV).b;
    if (handMask > 0.5) {
        fragColortex0 = existing;
        return;
    }

    vec4 c2 = texture(colortex2, vUV);
    int matId = int(round(c2.a * 255.0));

    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);
    float sunsetTimer = getSunsetTimer(worldTime);
    bool lightningBypass = (levelId == 6 && lightningBoltPosition.w > 0.5);

    // Vanilla passthrough sentinel (still receive InfField/L324 distance fog)
    if (matId == 250) {
        vec3 passOut = existing.rgb;
        float passDepth = texture(depthtex0, vUV).r;
        float passDist = (passDepth >= 0.99999) ? 1000.0 : length(viewPosFromDepth(passDepth, vUV));
        if (levelId == 5) {
            passOut = applyDistanceFog(passOut, passDist, -10.0, 90.0, vec3(0.8));
        } else if (levelId == 6 && !lightningBypass) {
            passOut = applyDistanceFog(passOut, passDist, -10.0, 90.0, vec3(0.0));
        }
        fragColortex0 = vec4(passOut, 1.0);
        return;
    }

    // Poolrooms sky (both open skybox and pool_sky tinted_glass blocks, matId == 15)
    if (levelId == 4 && matId == 15) {
        vec3 rd = viewDirFromUv(vUV);
        vec3 skyCol = addPoolroomsSunAndStars(existing.rgb, rd, sunsetTimer);
        fragColortex0 = vec4(skyCol, 1.0);
        return;
    }

    // Sky passthrough (with InfField white & L324 black distance fog; lightning bypasses L324 fog)
    float depth = texture(depthtex0, vUV).r;
    if (depth >= 0.99999) {
        vec3 skyOut = existing.rgb;
        if (levelId == 5) {
            skyOut = applyDistanceFog(skyOut, 1000.0, -10.0, 90.0, vec3(0.8));
        } else if (levelId == 6 && !lightningBypass) {
            skyOut = applyDistanceFog(skyOut, 1000.0, -10.0, 90.0, vec3(0.0));
        }
        fragColortex0 = vec4(skyOut, 1.0);
        return;
    }

    vec3 albedo = c2.rgb;
    vec4 c1 = texture(colortex1, vUV);
    vec3 normalVS = safeNormalize(c1.xyz);
    float smoothness = c1.w;
    vec3 worldNormal = safeNormalize((gbufferModelViewInverse * vec4(normalVS, 0.0)).xyz);

    vec4 c3 = texture(colortex3, vUV);
    float f0 = c3.r;
    float emissive = c3.b;
    vec2 lmLevels = unpackLightmap(c3.a);

    vec3 viewPos = viewPosFromDepth(depth, vUV);
    float viewDist = length(viewPos);

    // Emissive handling: only matId 100 is fullbright white; other emissive pixels preserve albedo.
    // Do NOT blanket-match matId == 19 || (matId >= 27 && matId <= 31).
    if (matId == 100) {
        vec3 emOut = vec3(1.0);
        if (levelId == 5) {
            emOut = applyDistanceFog(emOut, viewDist, -10.0, 90.0, vec3(0.8));
        } else if (levelId == 6 && !lightningBypass) {
            emOut = applyDistanceFog(emOut, viewDist, -10.0, 90.0, vec3(0.0));
        }
        fragColortex0 = vec4(emOut, 1.0);
        return;
    }
    if (emissive > 0.0) {
        vec3 emOut = albedo;
        if (levelId == 5) {
            emOut = applyDistanceFog(emOut, viewDist, -10.0, 90.0, vec3(0.8));
        } else if (levelId == 6 && !lightningBypass) {
            emOut = applyDistanceFog(emOut, viewDist, -10.0, 90.0, vec3(0.0));
        }
        fragColortex0 = vec4(emOut, 1.0);
        return;
    }

    vec3 feetPos = viewToPlayerSpace(viewPos);
    vec3 relShadedPos = feetPos + fract(cameraPosition);

    // Base ambient / fallback:
    // - L0/L1/L2/L324 start at 0.0
    // - Poolrooms (4) & InfField (5) use colortex5 * albedo (Poolrooms tinted by getPoolroomsLightColor)
    // - Compat GL41 or Cinema when shadowPassRan == 0u (NEVER emitterCount == 0u) falls back to colortex5 * albedo
    vec3 lmColor = texture(colortex5, vUV).rgb;
    bool useVanillaBase = (levelId == 4 || levelId == 5);
    #ifdef GL43_CINEMA
    bool useFallback = (shadowPassRan == 0u);
    vec3 baseColor = (levelId == 4)
        ? (lmColor * getPoolroomsLightColor(sunsetTimer) * albedo)
        : (lmColor * albedo);
    #else
    bool useFallback = true;
    vec3 baseColor;
    if (levelId == 1) {
        baseColor = lmColor * vec3(1.0, 0.9412, 0.3922) * albedo;
    } else if (levelId == 2) {
        baseColor = lmColor * vec3(0.612, 0.612, 0.612) * albedo;
    } else if (levelId == 3) {
        baseColor = lmColor * vec3(1.0, 1.0, 1.275) * albedo;
    } else if (levelId == 4) {
        vec3 skyContrib = getPoolroomsLightColor(sunsetTimer) * (lmLevels.y / 15.0);
        vec3 blockContrib = vec3(0.6125, 0.6125, 0.8925) * (lmLevels.x / 15.0);
        vec3 poolTint = clamp(max(skyContrib, blockContrib), 0.0, 1.0);
        baseColor = max(poolTint, lmColor * 0.5) * albedo;
    } else if (levelId == 5) {
        baseColor = lmColor * vec3(1.0) * albedo;
    } else if (levelId == 6) {
        baseColor = lmColor * vec3(0.85, 0.85, 0.90) * albedo;
    } else {
        baseColor = lmColor * albedo;
    }
    #endif
    vec3 lit = (useVanillaBase || useFallback) ? baseColor : vec3(0.0);

    #ifdef GL43_CINEMA
    if (shadowPassRan != 0u) {
        uint count = min(emitterCount, 256u);
        for (uint i = 0u; i < count; i++) {
            Emitter e = emitters[i];
            vec3 ePos = e.posAndRadius.xyz;
            float eRadius = e.posAndRadius.w;
            vec3 eColor = e.colorAndType.rgb;
            int eType = int(round(e.colorAndType.w));

            if (eType == 0 || eType == 3) {
                vec3 offset = ePos - relShadedPos;
                float dist = length(offset);
                if (dist >= eRadius || dist < 1e-5) continue;

                vec3 origin = relShadedPos;
                if (eType == 0) {
                    vec3 T, B;
                    buildOrthonormalBasis(worldNormal, T, B);
                    vec2 jitter = (hash22(vUV * 453.346) * 2.0 - 1.0) * 0.01;
                    origin += T * jitter.x + B * jitter.y;
                }
                if (ddaVoxelOccluded(origin, ePos, worldNormal)) continue;

                vec3 lightDirVS = safeNormalize((gbufferModelView * vec4(offset, 0.0)).xyz);
                lit += evalPointLight(albedo, normalVS, lightDirVS, dist, eRadius, eColor);
            } else if (eType == 1) {
                if (length(ePos - relShadedPos) >= eRadius + 1.5) continue;

                vec3 N = safeNormalize(e.dirAndAngle.xyz);
                vec3 T, B;
                buildOrthonormalBasis(N, T, B);
                mat4 planeMat = buildAreaPlaneMatrix(T, B, N, ePos);
                mat4 invPlaneMat = buildAreaInvPlaneMatrix(T, B, N, ePos);
                AreaLightResult ar = closestPointOnPlaneAndAngle(relShadedPos, planeMat, invPlaneMat, vec2(0.9, 0.0));

                vec3 offset = ar.position - relShadedPos;
                float dist = length(offset);
                if (dist >= eRadius || dist < 1e-5) continue;
                if (ddaVoxelOccluded(relShadedPos, ar.position, worldNormal)) continue;

                vec3 lightDirVS = safeNormalize((gbufferModelView * vec4(offset, 0.0)).xyz);
                lit += evalAreaLight(albedo, normalVS, lightDirVS, dist, eRadius, ar.angle, e.dirAndAngle.w, eColor);
            } else if (eType == 2) {
                vec3 offset = ePos - relShadedPos;
                float dist = length(offset);
                if (dist >= eRadius || dist < 1e-5) continue;
                if (ddaVoxelOccluded(relShadedPos, ePos, worldNormal)) continue;

                vec3 lightDirVS = safeNormalize((gbufferModelView * vec4(offset, 0.0)).xyz);
                lit += evalPointLight(albedo, normalVS, lightDirVS, dist, eRadius, vec3(0.5, 0.0, 0.0));

                vec3 axis1 = safeNormalize(e.dirAndAngle.xyz);
                float maxAngle = e.dirAndAngle.w;
                vec3 T1, B1;
                buildOrthonormalBasis(axis1, T1, B1);
                mat4 pm1 = buildAreaPlaneMatrix(T1, B1, axis1, ePos);
                mat4 ipm1 = buildAreaInvPlaneMatrix(T1, B1, axis1, ePos);
                AreaLightResult ar1 = closestPointOnPlaneAndAngle(relShadedPos, pm1, ipm1, vec2(0.0));
                lit += evalAreaLight(albedo, normalVS, lightDirVS, dist, eRadius, ar1.angle, maxAngle, eColor);

                vec3 axis2 = -axis1;
                vec3 T2, B2;
                buildOrthonormalBasis(axis2, T2, B2);
                mat4 pm2 = buildAreaPlaneMatrix(T2, B2, axis2, ePos);
                mat4 ipm2 = buildAreaInvPlaneMatrix(T2, B2, axis2, ePos);
                AreaLightResult ar2 = closestPointOnPlaneAndAngle(relShadedPos, pm2, ipm2, vec2(0.0));
                lit += evalAreaLight(albedo, normalVS, lightDirVS, dist, eRadius, ar2.angle, maxAngle, eColor);
            }
        }
    }
    #endif

    #ifdef GL43_CINEMA
    // In Cinema GL43, Level 0 already uses per-fixture 3D voxel DDA shadows; only Poolrooms uses sun getShadow().
    if (!lightningBypass && levelId == 4) {
        vec3 shadowLightDirWS = safeNormalize((gbufferModelViewInverse * vec4(shadowLightPosition, 0.0)).xyz);
        float lightDir = dot(shadowLightDirWS, worldNormal);
        lit = getShadow(lit, feetPos, worldNormal, viewDist, vUV, sunsetTimer, lightDir);
    }
    #else
    if (!lightningBypass && (levelId == 4 || (levelId == 1 && USE_WORLDTIME_FALLBACK == 0))) {
        if (levelId == 4) {
            vec3 shadowLightDirWS = safeNormalize((gbufferModelViewInverse * vec4(shadowLightPosition, 0.0)).xyz);
            float lightDir = dot(shadowLightDirWS, worldNormal);
            lit = getShadow(lit, feetPos, worldNormal, viewDist, vUV, sunsetTimer, lightDir);
        } else {
            lit = getShadow1Tap(lit, feetPos, worldNormal, viewDist);
        }
    }
    #endif

    lit += evalFlashlight(albedo, normalVS, viewPos, relShadedPos, smoothness, f0, ws, levelId);
    vec3 preEffectLit = lit;

    if (matId != 15) {
        lit *= blurSsao(vUV);
    }

    if (levelId == 5) {
        lit = applyDistanceFog(lit, viewDist, -10.0, 90.0, vec3(0.8));
    } else if (levelId == 6) {
        if (lightningBypass) {
            lit = preEffectLit;
        } else {
            lit = applyDistanceFog(lit, viewDist, -10.0, 90.0, vec3(0.0));
        }
    }

    fragColortex0 = vec4(clamp(lit, 0.0, 1.0), 1.0);
}
