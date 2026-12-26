#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/accurateuv_pbr.glsl"
#include "/lib/sky.glsl"

uniform int worldDay;
uniform int worldTime;
uniform float viewWidth;
uniform float viewHeight;
uniform sampler2D lightmap;

in vec2 vUV0;
in vec2 vLmCoord;
in vec2 vLightLevels;
in vec4 vColor;
in vec3 vPlayerPos;
in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec3 vNormalVS;
in vec3 vTangentVS;
flat in float vHasTangent;
flat in float vTangentSign;
flat in vec2 vSpriteMin;
flat in vec2 vSpriteSize;
flat in int vBlockId;

/* RENDERTARGETS: 0,1,2,3,5 */
layout(location = 0) out vec4 fragColortex0;
layout(location = 1) out vec4 fragColortex1;
layout(location = 2) out vec4 fragColortex2;
layout(location = 3) out vec4 fragColortex3;
layout(location = 4) out vec4 fragColortex5;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);

    // Evaluate derivatives and lightmap outside all branches for uniform control flow.
    PbrSpec spec = getPbrSpec(vBlockId);
    float pbrZoom = spec.valid ? spec.zoom : 1.0;
    vec3 worldN = safeNormalize(vWorldNormal);
    vec2 contUV = getContinuousFaceUV(vWorldPos / pbrZoom, worldN);
    vec2 dUVdx = dFdx(contUV) * vSpriteSize;
    vec2 dUVdy = dFdy(contUV) * vSpriteSize;

    vec3 lmColor = max(texture(lightmap, vLmCoord).rgb, vec3(0.0));
    if (levelId == 4) {
        lmColor = lmColor * lmColor * lmColor;
    }
    float packedLm = (vLightLevels.x * 16.0 + vLightLevels.y) / 255.0;
    float matId = float(clamp(vBlockId, 0, 255)) / 255.0;

    // fluorescent_light ON: clean fullbright emissive (upstream fluorescent_light.fsh:14).
    if (vBlockId == 100) {
        fragColortex0 = vec4(1.0);
        fragColortex1 = vec4(safeNormalize(vNormalVS), 0.0);
        fragColortex2 = vec4(1.0, 1.0, 1.0, matId);
        fragColortex3 = vec4(0.0, 0.0, 1.0, packedLm);
        fragColortex5 = vec4(1.0);
        return;
    }

    // pool_sky (tinted_glass in Poolrooms): render procedural sky for Phase 6D deferred sun/stars.
    if (vBlockId == 15 && levelId == 4) {
        vec4 tex = texture(gtexture, vUV0) * vColor;
        if (tex.a < 0.001) {
            discard;
        }
        vec2 screenUV = gl_FragCoord.xy / vec2(viewWidth, viewHeight);
        vec3 rd = viewDirFromUv(screenUV);
        vec3 skyCol = getSky(rd, getSunsetTimer(worldTime), getGameTime());
        fragColortex0 = vec4(skyCol, 1.0);
        fragColortex1 = vec4(safeNormalize(vNormalVS), 0.0);
        fragColortex2 = vec4(skyCol, 15.0 / 255.0);
        fragColortex3 = vec4(0.0, 0.0, 0.0, packedLm);
        fragColortex5 = vec4(1.0);
        return;
    }

    if (spec.valid) {
        PbrSampleResult pbr = samplePbrSurface(
            spec,
            vPlayerPos,
            vWorldPos,
            worldN,
            vSpriteMin,
            vSpriteSize,
            dUVdx,
            dUVdy,
            vColor
        );

        if (pbr.albedo.a < 0.1) {
            discard;
        }

        vec3 albedoRgb = pbr.albedo.rgb * max(0.0, 1.0 - pbr.dist * 5.0);
        vec3 N = safeNormalize(vNormalVS);
        vec3 normalVS = N;
        if (vHasTangent >= 0.5) {
            vec3 T = safeNormalize(vTangentVS - N * dot(N, vTangentVS));
            vec3 B = safeNormalize(cross(N, T) * vTangentSign);
            normalVS = decodeLabPbrNormal(pbr.normalSample, mat3(T, B, N));
        }

        float smoothness = pbr.specSample.r;
        float f0 = pbr.specSample.g;
        float porosity = pbr.specSample.b;
        float emissive = decodeLabPbrEmissive(pbr.specSample);

        fragColortex0 = vec4(albedoRgb * lmColor, pbr.albedo.a);
        fragColortex1 = vec4(normalVS, smoothness);
        fragColortex2 = vec4(albedoRgb, matId);
        fragColortex3 = vec4(f0, porosity, emissive, packedLm);
        fragColortex5 = vec4(lmColor, 1.0);
        return;
    }

    vec4 tex = texture(gtexture, vUV0) * vColor;
    if (tex.a < 0.4) {
        discard;
    }

    fragColortex0 = vec4(tex.rgb * lmColor, tex.a);
    fragColortex1 = vec4(safeNormalize(vNormalVS), 0.0);
    fragColortex2 = vec4(tex.rgb, matId);
    fragColortex3 = vec4(0.0, 0.0, 0.0, packedLm);
    fragColortex5 = vec4(lmColor, 1.0);
}
