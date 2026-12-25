#include "/lib/common.glsl"

#define SSAO_SAMPLES 10 // [0 10 16 25]

uniform mat4 gbufferProjection;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D colortex4;
uniform sampler2D depthtex0;
uniform sampler2D depthtex1;
uniform sampler2D rnoiseDirTex;

in vec2 vUV;

/* RENDERTARGETS: 4 */
layout(location = 0) out vec4 fragColortex4;

// Deterministic 50-entry hemisphere kernel matching upstream SSAOSamples.java:30-40
// (radius = 0.5, scale = min((float(i) / 50.0) * 3.0, 1.0), mix(0.0, 0.5, scale)).
const vec3 SSAO_KERNEL[50] = vec3[50](
    vec3(0.000000, 0.000000, 0.000000),
    vec3(-0.005076, 0.006218, 0.005798),
    vec3(0.002169, -0.005346, 0.005245),
    vec3(0.001244, -0.000080, 0.000064),
    vec3(-0.031405, 0.011129, 0.021565),
    vec3(-0.016144, -0.006750, 0.000503),
    vec3(-0.048356, -0.027184, 0.060505),
    vec3(-0.020011, -0.026477, 0.037085),
    vec3(-0.004553, -0.012123, 0.006597),
    vec3(-0.017439, 0.027746, 0.037633),
    vec3(0.002338, -0.002722, 0.001353),
    vec3(-0.038337, 0.072514, 0.020822),
    vec3(0.007884, -0.008402, 0.005085),
    vec3(0.049158, 0.099484, 0.021559),
    vec3(-0.005401, 0.008095, 0.003350),
    vec3(-0.000697, -0.000343, 0.000114),
    vec3(0.047442, 0.027934, 0.050976),
    vec3(0.003774, -0.047885, 0.022023),
    vec3(0.118400, -0.050923, 0.034370),
    vec3(0.077376, -0.023469, 0.068148),
    vec3(0.002395, -0.005168, 0.007433),
    vec3(-0.001711, 0.001736, 0.001687),
    vec3(0.148166, 0.021292, 0.088426),
    vec3(0.034576, 0.068766, 0.074763),
    vec3(0.038327, 0.037788, 0.078015),
    vec3(0.027011, -0.093566, 0.142467),
    vec3(0.008600, -0.241542, 0.037476),
    vec3(0.031073, 0.061888, 0.079984),
    vec3(0.185432, -0.089650, 0.133165),
    vec3(0.070814, 0.066548, 0.070488),
    vec3(0.090254, -0.069196, 0.103865),
    vec3(0.021137, -0.012111, 0.013602),
    vec3(-0.080599, 0.108914, 0.033213),
    vec3(-0.132892, -0.059039, 0.098274),
    vec3(0.003883, 0.041037, 0.026012),
    vec3(-0.009247, 0.009427, 0.011215),
    vec3(0.085726, 0.018463, 0.073824),
    vec3(-0.048973, 0.028176, 0.058623),
    vec3(-0.017805, -0.018877, 0.047460),
    vec3(0.037694, 0.048130, 0.044210),
    vec3(0.020677, -0.040468, 0.034146),
    vec3(-0.068597, -0.077654, 0.083736),
    vec3(-0.083817, 0.016579, 0.140911),
    vec3(0.135641, 0.137427, 0.059080),
    vec3(-0.012974, 0.026986, 0.029520),
    vec3(-0.000465, -0.004048, 0.069842),
    vec3(0.082978, -0.077339, 0.074259),
    vec3(-0.015504, 0.031265, 0.005705),
    vec3(-0.134407, -0.109277, 0.145876),
    vec3(0.088936, 0.189586, 0.048352)
);

void main() {
    // Always preserve colortex4.gba (isEntity, handMask, reserved).
    vec4 prevC4 = texture(colortex4, vUV);

#if SSAO_SAMPLES == 0
    fragColortex4 = vec4(1.0, prevC4.gba);
    return;
#else
    float depthSample = texture(depthtex0, vUV).r;
    float depth = texture(depthtex1, vUV).r;
    int matId = int(round(texture(colortex2, vUV).a * 255.0));

    if (depthSample >= 0.9999 || (matId >= 12 && matId < 200) || matId == 1 || matId == 250 || prevC4.g > 0.5 || prevC4.b > 0.5) {
        fragColortex4 = vec4(1.0, prevC4.gba);
        return;
    }

    vec3 viewPos = viewPosFromDepth(depth, vUV);
    vec3 normal = safeNormalize(texture(colortex1, vUV).xyz);

    vec3 randDir = safeNormalize(texture(rnoiseDirTex, vUV * 100.0).rgb * 2.0 - 1.0);
    vec3 c = cross(normal, randDir);
    float cLen2 = dot(c, c);
    vec3 tangent = (cLen2 > 1e-8)
        ? (c * inversesqrt(cLen2))
        : safeNormalize(cross(normal, (abs(normal.z) < 0.99) ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0)));
    vec3 bitangent = safeNormalize(cross(normal, tangent));

    mat3 TBN = mat3(tangent, bitangent, normal);

    float occlusion = 0.0;
    for (int i = 0; i < SSAO_SAMPLES; i++) {
        // Equivalent to SSAO_KERNEL[i] * transpose(TBN) from upstream ssao.fsh:55.
        vec3 samplePos = TBN * SSAO_KERNEL[i];
        vec3 viewSamplePos = samplePos + viewPos;

        vec4 proj = gbufferProjection * vec4(viewSamplePos, 1.0);
        if (!(proj.w > 1e-5)) {
            continue;
        }
        vec3 screenSamplePos = (proj.xyz / proj.w) * 0.5 + 0.5;
        if (!(screenSamplePos.x >= 0.0 && screenSamplePos.x <= 1.0 &&
              screenSamplePos.y >= 0.0 && screenSamplePos.y <= 1.0)) {
            continue;
        }

        int sampleMat = int(round(texture(colortex2, screenSamplePos.xy).a * 255.0));
        if (sampleMat == 15 || sampleMat == 1 || sampleMat == 2) {
            continue;
        }

        float sampleDepth = texture(depthtex1, screenSamplePos.xy).r + 0.0001;
        vec3 viewPos2 = viewPosFromDepth(sampleDepth, screenSamplePos.xy);

        if (screenSamplePos.z > sampleDepth) {
            float dist = smoothstep(0.0, 1.0, 1.0 / max(length(viewPos - viewPos2), 1e-4));
            occlusion += 1.5 * dist;
        }
    }

    float ao = clamp(1.0 - (occlusion / float(SSAO_SAMPLES)) * 1.5, 0.0, 1.0);
    fragColortex4 = vec4(ao, prevC4.gba);
#endif
}
