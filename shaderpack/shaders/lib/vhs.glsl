// Authentic clean VHS post-processing: barrel distortion, cutscene camera roll,
// normalized NDC-velocity motion blur (skipping hand), overlays 1..5, and YUV grain/specks/chroma.
// Ported from upstream vhs/vhs_post.fsh.

#define DISTORTION_STRENGTH 1.0
#define MOTION_BLUR_SAMPLES 51 // [0 16 25 51]
#define MOTION_BLUR_STRENGTH 0.5
#define OPTIONAL_SCANLINES 0 // [0 1]
#define OPTIONAL_VIGNETTE 0 // [0 1]

uniform mat4 gbufferPreviousProjection;
uniform mat4 gbufferPreviousModelView;
uniform vec3 previousCameraPosition;
uniform sampler2D vhsNoiseTex;
uniform sampler2D youCantEscapeTex;
uniform sampler2D creepyFace1Tex;
uniform sampler2D creepyFace2Tex;

vec2 barrelDistort(vec2 uv) {
    vec2 pos = uv * 2.0 - 1.0;
    float len = (length(pos) / 1.5) * DISTORTION_STRENGTH;
    pos += pos * len * len;
    return 0.5 * (pos + 1.0);
}

vec2 applyCutsceneRoll(vec2 uv, float rollRad, float aspect) {
    float c = cos(rollRad);
    float s = sin(rollRad);
    float zoom = 1.0 / max(abs(c) + abs(s) * aspect, abs(c) + abs(s) / aspect);
    vec2 p = (uv - 0.5) * vec2(aspect, 1.0) * zoom;
    vec2 r = vec2(p.x * c + p.y * s, -p.x * s + p.y * c);
    return clamp(r / vec2(aspect, 1.0) + 0.5, vec2(0.001), vec2(0.999));
}

vec3 applyMotionBlur(sampler2D colorTex, sampler2D depthTex, sampler2D maskTex, vec2 uv) {
    vec3 centerCol = texture(colorTex, uv).rgb;
#if MOTION_BLUR_SAMPLES > 0
    if (texture(maskTex, uv).b > 0.5) {
        return centerCol;
    }

    vec3 ndc = vec3(uv, texture(depthTex, uv).r) * 2.0 - 1.0;
    vec4 viewP = gbufferProjectionInverse * vec4(ndc, 1.0);
    viewP /= viewP.w;
    vec4 playerP = gbufferModelViewInverse * viewP;
    vec4 prevClip = gbufferPreviousProjection * (gbufferPreviousModelView * (playerP + vec4(cameraPosition - previousCameraPosition, 0.0)));
    if (!(prevClip.w > 1e-5)) {
        return centerCol;
    }
    vec2 prevNdc = prevClip.xy / prevClip.w;
    vec2 velocity = ndc.xy - prevNdc;

    vec3 accum = vec3(0.0);
    float invN = 1.0 / float(MOTION_BLUR_SAMPLES);
    float denom = (MOTION_BLUR_SAMPLES > 1) ? float(MOTION_BLUR_SAMPLES - 1) : 1.0;
    for (int i = 0; i < MOTION_BLUR_SAMPLES; i++) {
        float x = (MOTION_BLUR_SAMPLES > 1) ? (float(i) / denom * 2.0 - 1.0) : 0.0;
        vec2 sampleUv = uv - velocity * x * MOTION_BLUR_STRENGTH * 0.25;
        accum += texture(colorTex, sampleUv).rgb * invN;
    }
    return accum;
#else
    return centerCol;
#endif
}

vec3 applyVhsOverlaysAndGrain(vec3 color, vec2 distUv, vec2 rawUv, int overlayState, float gt) {
    vec3 outCol = color;

    if (overlayState == 3) {
        outCol = vec3(0.0);
    } else if (overlayState == 2) {
        vec2 uv2 = vec2(distUv.x + octave(distUv.y + gt * 2000.0) * 0.01, distUv.y);
        vec2 off = uv2
            + hash12(uv2 * 260.23535 + gt * 70.0) * 0.005
            + hash12(vec2(gt * 4562.0)) * 0.01;
        float r = texture(youCantEscapeTex, off + vec2(0.001)).r;
        float g = texture(youCantEscapeTex, off - vec2(0.001)).g;
        float b = texture(youCantEscapeTex, off).b;
        outCol = vec3(r, g, b);
    } else if (overlayState == 4) {
        outCol = texture(creepyFace1Tex, rawUv).rgb;
    } else if (overlayState == 5) {
        vec2 r = hash22(vec2(gt * 131.0, gt * 876.7));
        outCol = texture(creepyFace2Tex, rawUv + r * 0.01).rgb + r.x;
    }

    vec3 yuv = rgb2yuv(outCol);
    yuv += yuv * ((hash12(distUv * 260.23535 + gt * 70.0) + hash12(distUv * 737.36346 + gt * 100.0)) * 2.0 - 1.0) * 0.05;
    yuv.r += step(0.99994, hash12(distUv * 260.23535 + gt * 70.0)) * 10.0;
    vec2 vhsNoise = texture(vhsNoiseTex, vec2(distUv.x - gt * 3000.0, distUv.y + gt * 5000.0)).gb * 0.1;
    yuv.gb += vhsNoise * 0.18;

#if OPTIONAL_SCANLINES == 1
    float scan = 0.94 + 0.06 * sin(distUv.y * 1080.0 * PI);
    yuv.r *= scan;
#endif
#if OPTIONAL_VIGNETTE == 1
    vec2 vp = distUv * 2.0 - 1.0;
    float vig = clamp(1.0 - dot(vp, vp) * 0.25, 0.0, 1.0);
    yuv.r *= vig;
#endif

    return clamp(yuv2rgb(yuv), 0.0, 1.0);
}
