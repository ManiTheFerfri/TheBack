// Poolrooms water refraction, 175-step SSR, cyan sunset glow, sun specular, and triplanar caustics.
// Fixes Bug #10a (world-space normal mixing) and Bug #10c (clamped world-space specular);
// preserves Bug #10b/#22 upstream cyan glow doubling.

#define SSR_STEPS 175 // [48 90 100 175]

uniform mat4 gbufferProjection;
uniform sampler2D depthtex0;
uniform sampler2D colortex0;
uniform sampler2D waterNoiseTex;
uniform sampler2D waterNormalTex;
uniform sampler2D causticsTex;

const float WATER_RAY_STEP = 0.04;
const float WATER_REFLECTIVITY = 0.6;
const float WATER_REFRACTION_MULT = 0.02;

vec2 waterRayMarch(vec3 dir, vec3 origin) {
    float posDepth = 0.0;
    vec3 pos = origin;
    float dist = 0.0;
    vec4 projectedCoords = vec4(0.0);

    for (int i = 0; i <= SSR_STEPS; i++) {
        dist += WATER_RAY_STEP + smoothstep(0.0, 1.0, float(i) / float(SSR_STEPS));
        pos = origin + dir * dist;

        projectedCoords = gbufferProjection * vec4(pos, 1.0);
        if (projectedCoords.w <= 1e-5) { return vec2(-1.0); }
        projectedCoords.xyz /= projectedCoords.w;
        projectedCoords.xyz = projectedCoords.xyz * 0.5 + 0.5;

        if (!(projectedCoords.x >= 0.0 && projectedCoords.x <= 1.0 &&
              projectedCoords.y >= 0.0 && projectedCoords.y <= 1.0)) {
            return vec2(-1.0);
        }

        posDepth = texture(depthtex0, projectedCoords.xy).r;

        if (projectedCoords.z > posDepth) {
            if ((projectedCoords.z - posDepth) > 0.001) {
                return vec2(-1.0);
            }
            return projectedCoords.xy;
        }
    }

    return vec2(-1.0);
}

vec4 getWaterReflection(vec4 fragColor, vec3 normalVS, float depth, vec2 uv, vec3 viewPos, float jitterMult) {
    vec3 reflected = safeNormalize(reflect(safeNormalize(viewPos + cameraBobOffset), safeNormalize(normalVS)));
    vec3 worldSpace = viewToWorldSpace(viewPos);
    vec3 jitter = (hash(worldSpace) * 2.0 - 1.0) * jitterMult;
    vec2 proj = waterRayMarch(jitter + reflected * max(WATER_RAY_STEP, -viewPos.z), viewPos);

    if (!(proj.x >= 0.0)) {
        return fragColor;
    }

    vec3 reflectedTexture = texture(colortex0, proj).rgb;
    vec2 dCoords = smoothstep(0.4, 0.55, abs(vec2(0.5) - proj));
    float screenEdgeFactor = clamp(1.0 - (dCoords.x + dCoords.y), 0.0, 1.0);

    // Fix reversed clamp argument order and preserve negative -Z view-space sign.
    float reflMult = clamp(-(screenEdgeFactor * reflected.z), 0.0, 1.0);
    return mix(fragColor, mix(fragColor, vec4(reflectedTexture, 1.0) * reflMult, reflMult), WATER_REFLECTIVITY);
}

vec3 evalPoolroomsWater(vec2 uv, float waterDepth, float opaqueDepth, vec3 opaqueNormalVS, float sunsetTimer, float gt) {
    vec3 viewPos = viewPosFromDepth(waterDepth, uv);
    vec3 worldPos = viewToWorldSpace(viewPos);

    vec3 opaqueViewPos = viewPosFromDepth(opaqueDepth, uv);
    vec3 opaquePlayerPos = viewToPlayerSpace(opaqueViewPos);
    vec3 opaqueWorldPos = opaquePlayerPos + cameraPosition;
    float shadow = samplePoolroomsShadow(opaquePlayerPos);

    // 2-tap refraction offset
    vec2 refOff = (texture(waterNoiseTex, worldPos.xz * 0.05 + vec2(gt * 50.0)).rg - 0.5)
                + (texture(waterNoiseTex, worldPos.xz * 0.05 - vec2(0.0, gt * 50.0)).rg - 0.5);
    vec2 refractedUV = uv + refOff * WATER_REFRACTION_MULT;

    // 3-tap scrolling water normals (Bug #10a fixed: mix strictly in world space, transform once to view space)
    vec3 nSum = (texture(waterNormalTex, worldPos.xz * 0.1 + vec2(gt * 50.0)).rgb
               + texture(waterNormalTex, worldPos.xz * 0.1 - vec2(0.0, gt * 50.0)).rgb
               + texture(waterNormalTex, worldPos.xz * 0.1 - vec2(-gt * 103.235456, gt * 50.0)).rgb) / 3.0;
    vec3 rippleWorldN = safeNormalize(vec3(nSum.r * 2.0 - 1.0, nSum.b * 2.0 - 1.0, nSum.g * 2.0 - 1.0));
    vec3 waterWorldN  = safeNormalize(mix(vec3(0.0, 1.0, 0.0), rippleWorldN, 0.2));
    vec3 waterViewN   = worldToViewSpaceDirection(waterWorldN);

    vec4 base = vec4(texture(colortex0, refractedUV).rgb * vec3(0.0, 1.2, 1.2), 1.0);
    vec4 refl = getWaterReflection(base, waterViewN, waterDepth, uv, viewPos, 0.0) * vec4(vec3(0.0, 1.2, 1.2), 1.0);

    // Exact upstream cyan sunset glow doubling (Bug #10b/#22 preserved)
    float sunsetWave = abs(abs((abs(sunsetTimer - 0.5) * 2.0) - 0.5) - 0.5) * 2.0;
    vec3 waterColor = refl.rgb * 2.0 + sunsetWave * vec3(0.0, 0.3, 0.1);

    if (shadow >= 1.0 && (sunsetTimer <= 0.27 || (sunsetTimer >= 0.46 && sunsetTimer <= 0.67) || sunsetTimer >= 0.70)) {
        // World-space sun specular using raw rippleWorldN (Bug #10c fixed: max(dot, 0.0) before pow)
        vec3 lightDir = safeNormalize((gbufferModelViewInverse * vec4(shadowLightPosition, 0.0)).xyz);
        vec3 reflectedView = reflect(viewDirFromUv(uv), rippleWorldN);
        float spec = pow(max(dot(reflectedView, lightDir), 0.0), 100.0) * 5.0;
        waterColor += spec;

        // Triplanar caustics3.png (exact mult = 0.1, scale = 0.1, uwBright scaling)
        vec3 underWaterCol = texture(colortex0, uv).rgb;
        float uwBright = (underWaterCol.r + underWaterCol.g + underWaterCol.b) / 3.0;
        vec3 nW = abs(viewToWorldSpaceDirection(opaqueNormalVS));
        float scale = 0.1;
        float mult = 0.1;
        vec3 caustics = (texture(causticsTex, opaqueWorldPos.yz * scale + gt * 40.0 + refOff * WATER_REFRACTION_MULT).rgb * nW.x
                       + texture(causticsTex, opaqueWorldPos.xz * scale + gt * 40.0 + refOff * WATER_REFRACTION_MULT).rgb * nW.y
                       + texture(causticsTex, opaqueWorldPos.xy * scale + gt * 40.0 + refOff * WATER_REFRACTION_MULT).rgb * nW.z
                       + texture(causticsTex, opaqueWorldPos.yz * scale - vec2(gt * 40.0, -gt * 10.0) + refOff * WATER_REFRACTION_MULT).rgb * nW.x
                       + texture(causticsTex, opaqueWorldPos.xz * scale - vec2(gt * 40.0, -gt * 10.0) + refOff * WATER_REFRACTION_MULT).rgb * nW.y
                       + texture(causticsTex, opaqueWorldPos.xy * scale - vec2(gt * 40.0, -gt * 10.0) + refOff * WATER_REFRACTION_MULT).rgb * nW.z) * mult;
        waterColor += clamp(caustics * uwBright * 2.0, 0.0, 1.0) * 2.0;
    }

    return clamp(waterColor, 0.0, 1.0);
}
