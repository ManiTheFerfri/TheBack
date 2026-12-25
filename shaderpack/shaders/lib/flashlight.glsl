// Exact Veil point/area lighting math and dual-cone Half-Lambert flashlight.
#define FLASHLIGHT_ENHANCEMENTS 0 // [0 1]

#ifndef GL43_CINEMA
uniform mat4 gbufferPreviousModelView;
uniform float frameTime;
#endif
#if FLASHLIGHT_ENHANCEMENTS == 1
uniform mat4 gbufferProjection;
#endif

const float MINECRAFT_AMBIENT_LIGHT = 0.4;

float attenuateNoCusp(float dist, float radius) {
    float s = dist / radius;
    if (s >= 1.0) return 0.0;
    float oneMinusS = 1.0 - s;
    return oneMinusS * oneMinusS * oneMinusS;
}

float sacos(float x) {
    float y = abs(clamp(x, -1.0, 1.0));
    float z = (-0.168577 * y + 1.56723) * sqrt(1.0 - y);
    return mix(0.5 * 3.1415927, z, sign(x));
}

void buildOrthonormalBasis(vec3 N, out vec3 T, out vec3 B) {
    vec3 up = abs(N.y) < 0.999 ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0);
    T = normalize(cross(up, N));
    B = cross(N, T);
}

// Standard orthonormal R * T(-emitterRelPos); NO Veil [3].xyz *= -1 hack.
mat4 buildAreaPlaneMatrix(vec3 T, vec3 B, vec3 N, vec3 emitterRelPos) {
    mat3 R = transpose(mat3(T, B, N));
    return mat4(
        vec4(R[0], 0.0),
        vec4(R[1], 0.0),
        vec4(R[2], 0.0),
        vec4(-(R * emitterRelPos), 1.0)
    );
}

mat4 buildAreaInvPlaneMatrix(vec3 T, vec3 B, vec3 N, vec3 emitterRelPos) {
    return mat4(
        vec4(T, 0.0),
        vec4(B, 0.0),
        vec4(N, 0.0),
        vec4(emitterRelPos, 1.0)
    );
}

struct AreaLightResult {
    vec3 position;
    float angle;
};

AreaLightResult closestPointOnPlaneAndAngle(vec3 point, mat4 planeMatrix, mat4 invPlaneMatrix, vec2 planeSize) {
    vec3 localSpacePoint = (planeMatrix * vec4(point, 1.0)).xyz;
    vec3 localSpacePointOnPlane = vec3(clamp(localSpacePoint.xy, -planeSize, planeSize), 0.0);
    vec3 diff = localSpacePoint - localSpacePointOnPlane;
    vec3 direction = safeNormalize(diff);
    float angle = sacos(dot(direction, vec3(0.0, 0.0, 1.0)));
    return AreaLightResult((invPlaneMatrix * vec4(localSpacePointOnPlane, 1.0)).xyz, angle);
}

vec3 evalPointLight(vec3 albedo, vec3 normalVS, vec3 lightDirVS, float dist, float radius, vec3 lightColor) {
    float diffuse = clamp(dot(normalVS, lightDirVS), 0.0, 1.0);
    diffuse = (diffuse + MINECRAFT_AMBIENT_LIGHT) / (1.0 + MINECRAFT_AMBIENT_LIGHT);
    diffuse *= attenuateNoCusp(dist, radius);
    vec3 dc = diffuse * lightColor;
    return albedo * dc * 0.9 + dc * 0.1;
}

vec3 evalAreaLight(vec3 albedo, vec3 normalVS, vec3 lightDirVS, float dist, float maxDist,
                   float angleToAxis, float maxAngle, vec3 lightColor) {
    float diffuse = (dot(normalVS, lightDirVS) + 1.0) * 0.5;
    diffuse = (diffuse + MINECRAFT_AMBIENT_LIGHT) / (1.0 + MINECRAFT_AMBIENT_LIGHT);
    diffuse *= attenuateNoCusp(dist, maxDist);
    float angleFalloff = 1.0 - smoothstep(0.0, 1.0, clamp(angleToAxis, 0.0, maxAngle) / maxAngle);
    diffuse *= angleFalloff;
    vec3 dc = diffuse * lightColor;
    return albedo * dc * 0.9 + dc * 0.1;
}

#if FLASHLIGHT_ENHANCEMENTS == 1
float flashlightContactShadow(vec3 viewPos, vec3 lightDirVS) {
    float stepLen = 0.04;
    vec3 rayPos = viewPos + lightDirVS * 0.05;
    for (int i = 0; i < 16; i++) {
        rayPos += lightDirVS * stepLen;
        if (rayPos.z >= -0.05) break;
        vec4 clip = gbufferProjection * vec4(rayPos, 1.0);
        if (clip.w <= 1e-4) break;
        vec3 ndc = clip.xyz / clip.w;
        vec2 uv = ndc.xy * 0.5 + 0.5;
        if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) break;
        float sampleDepth = texture(depthtex0, uv).r;
        vec3 sampleViewPos = projectAndDivide(gbufferProjectionInverse, vec3(ndc.xy, sampleDepth * 2.0 - 1.0));
        float dz = sampleViewPos.z - rayPos.z;
        if (dz > 0.015 && dz < 0.25) return 0.25;
        stepLen *= 1.08;
    }
    return 1.0;
}

vec3 evalFlashlightGGX(vec3 normalVS, vec3 viewDirVS, vec3 lightDirVS, float smoothness, float f0, float atten) {
    float roughness = max((1.0 - smoothness) * (1.0 - smoothness), 0.045);
    float a2 = roughness * roughness;
    vec3 H = safeNormalize(viewDirVS + lightDirVS);
    float NdotH = max(dot(normalVS, H), 0.0);
    float NdotV = max(dot(normalVS, viewDirVS), 0.001);
    float NdotL = max(dot(normalVS, lightDirVS), 0.0);
    float denom = NdotH * NdotH * (a2 - 1.0) + 1.0;
    float D = a2 / max(PI * denom * denom, 1e-6);
    float k = (roughness + 1.0);
    k = (k * k) * 0.125;
    float Gv = NdotV / (NdotV * (1.0 - k) + k);
    float Gl = NdotL / (NdotL * (1.0 - k) + k);
    float fresnelX = clamp(1.0 - max(dot(H, viewDirVS), 0.0), 0.0, 1.0);
    float fresnelX2 = fresnelX * fresnelX;
    float F = f0 + (1.0 - f0) * (fresnelX2 * fresnelX2 * fresnelX);
    return vec3(D * Gv * Gl * F * NdotL / max(4.0 * NdotV * NdotL, 0.001)) * atten;
}
#endif

vec3 evalFlashlight(vec3 albedo, vec3 normalVS, vec3 viewPos, vec3 relShadedPos,
                    float smoothness, float f0, WorldDayState ws, int levelId) {
    if (!ws.flashlightOn || ws.isCutscene || levelId == 4 || levelId == 5) {
        return vec3(0.0);
    }

    vec3 camFwd = safeNormalize((gbufferModelViewInverse * vec4(0.0, 0.0, -1.0, 0.0)).xyz);
    #ifdef GL43_CINEMA
    vec3 flashDir = (laggedFlashlightDir.w > 0.5) ? safeNormalize(laggedFlashlightDir.xyz) : camFwd;
    #else
    vec3 prevFwd = safeNormalize(transpose(mat3(gbufferPreviousModelView)) * vec3(0.0, 0.0, -1.0));
    float alpha = clamp(0.7 * max(frameTime, 0.0001) * 20.0, 0.0, 1.0);
    vec3 flashDir = slerpDir(prevFwd, camFwd, alpha);
    #endif

    vec3 flashRelPos = fract(cameraPosition);
    vec3 offset = flashRelPos - relShadedPos;
    float dist = length(offset);
    const float maxDist = 25.0;
    if (dist >= maxDist || dist < 1e-5) {
        return vec3(0.0);
    }

    vec3 T, B;
    buildOrthonormalBasis(flashDir, T, B);
    mat4 planeMat = buildAreaPlaneMatrix(T, B, flashDir, flashRelPos);
    mat4 invPlaneMat = buildAreaInvPlaneMatrix(T, B, flashDir, flashRelPos);
    AreaLightResult ar = closestPointOnPlaneAndAngle(relShadedPos, planeMat, invPlaneMat, vec2(0.0));
    vec3 lightDirVS = safeNormalize((gbufferModelView * vec4(offset, 0.0)).xyz);

    // Effective upstream cone angles: wide 0.7854 * 0.83443, core 0.25 * 0.83443
    vec3 wide = evalAreaLight(albedo, normalVS, lightDirVS, dist, maxDist, ar.angle, 0.65536, vec3(1.0));
    vec3 core = evalAreaLight(albedo, normalVS, lightDirVS, dist, maxDist, ar.angle, 0.20861, vec3(1.0));
    vec3 total = wide + core;

    #if FLASHLIGHT_ENHANCEMENTS == 1
    float shadow = flashlightContactShadow(viewPos, lightDirVS);
    float atten = attenuateNoCusp(dist, maxDist);
    float wideFalloff = 1.0 - smoothstep(0.0, 1.0, clamp(ar.angle, 0.0, 0.65536) / 0.65536);
    float coreFalloff = 1.0 - smoothstep(0.0, 1.0, clamp(ar.angle, 0.0, 0.20861) / 0.20861);
    vec3 viewDirVS = safeNormalize(-viewPos);
    vec3 spec = evalFlashlightGGX(normalVS, viewDirVS, lightDirVS, smoothness, f0, atten * (wideFalloff + coreFalloff));
    total = (total + spec * 0.25) * shadow;
    #endif

    return total;
}
