#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"

uniform sampler2D gtexture;
uniform sampler2D normals;
uniform sampler2D specular;
uniform sampler2D lightmap;
uniform int worldDay;
uniform int worldTime;
uniform int entityId;
uniform float fogStart;
uniform float fogEnd;
uniform vec3 fogColor;
uniform vec4 entityColor;

in vec2 vUV0;
in vec2 vLmCoord;
in vec2 vLightLevels;
in vec4 vColor;
in vec3 vNormalVS;
in vec3 vTangentVS;
flat in float vHasTangent;
flat in float vTangentSign;
in float vVertexDistance;

/* RENDERTARGETS: 0,1,2,3,4,5 */
layout(location = 0) out vec4 fragColortex0;
layout(location = 1) out vec4 fragColortex1;
layout(location = 2) out vec4 fragColortex2;
layout(location = 3) out vec4 fragColortex3;
layout(location = 4) out vec4 fragColortex4;
layout(location = 5) out vec4 fragColortex5;

void main() {
    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);

    vec4 albedo = texture(gtexture, vUV0);
    vec4 nSample = texture(normals, vUV0);
    vec4 specTex = texture(specular, vUV0);
    vec3 lmColor = texture(lightmap, vLmCoord).rgb;
    #ifdef GL43_CINEMA
    lmColor = pow(max(lmColor, vec3(0.0)), vec3(3.0));
    #else
    if (levelId == 4) {
        lmColor = pow(max(lmColor, vec3(0.0)), vec3(3.0));
    }
    #endif

    bool isSkinWalkerHead = abs(specTex.b - 254.0 / 255.0) < 0.001;
    if (isSkinWalkerHead) {
        albedo.rgb += fract(sin(vVertexDistance) * 10000.0) / 20.0;
    }
    albedo *= vColor;
    if (albedo.a < 0.001) {
        discard;
    }
    // Skip vanilla fog tinting on InfField (5) and L324 (6), where deferred1 applies distance fog / lightning bypass.
    if (isSkinWalkerHead && levelId != 5 && levelId != 6) {
        float fogFactor = clamp((vVertexDistance - fogStart) / max(fogEnd - fogStart, 1e-4), 0.0, 1.0);
        albedo.rgb = mix(albedo.rgb, fogColor, fogFactor);
    }

    vec3 N = safeNormalize(vNormalVS);
    vec3 normalVS = N;
    if (vHasTangent >= 0.5) {
        vec3 T = safeNormalize(vTangentVS - N * dot(N, vTangentVS));
        vec3 B = safeNormalize(cross(N, T) * vTangentSign);
        vec2 nxy = nSample.xy * 2.0 - 1.0;
        vec3 tangentN = safeNormalize(vec3(nxy, sqrt(max(1e-4, 1.0 - dot(nxy, nxy)))));
        normalVS = safeNormalize(mat3(T, B, N) * tangentN);
    }

    float smoothness = specTex.r;
    float f0 = specTex.g;
    float porosity = specTex.b;
    float emissive = (specTex.a < 0.999) ? specTex.a : 0.0;

    // Map LabPBR _s.b porosity sentinels to exact prop matIds (SkinWalker 254 stays entity matId 4;
    // Phase 6G detects _s.b == 254/255 directly for head shimmer/jitter without colliding with SIGNPOLE 24).
    int pByte = clamp(int(round(specTex.b * 255.0)), 0, 255);
    int matIdInt = 4;
    if (pByte == 250) {
        matIdInt = 22; // pillar
    } else if (pByte == 251) {
        matIdInt = 23; // red_metal_casing
    } else if (pByte == 252) {
        matIdInt = 25; // window
    } else if (pByte == 253) {
        matIdInt = 19; // emergency_light
    }
    float matId = float(matIdInt) / 255.0;

    float packedLm = (vLightLevels.x * 16.0 + vLightLevels.y) / 255.0;
    albedo.rgb = mix(albedo.rgb, entityColor.rgb, entityColor.a);

    if (entityId == 1001 && ws.overlayState == 6) {
        float gt = getGameTime();
        vec3 staticCol = vec3(
            hash12(vUV0 * 260.235 + gt * 70.0),
            hash12(vUV0 * 937.275 + gt * 70.0),
            hash12(vUV0 * 33.352 + gt * 70.0)
        );
        albedo.rgb = mix(staticCol, albedo.rgb, ws.staticProgress);
    }

    fragColortex0 = vec4(albedo.rgb * lmColor, albedo.a);
    fragColortex1 = vec4(normalVS, smoothness);
    fragColortex2 = vec4(albedo.rgb, matId);
    fragColortex3 = vec4(f0, porosity, emissive, packedLm);
    fragColortex4 = vec4(0.0, 1.0, 0.0, 0.0);
    fragColortex5 = vec4(lmColor, 1.0);
}
