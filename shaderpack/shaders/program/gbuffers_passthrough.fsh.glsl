#include "/lib/common.glsl"

#ifndef PASSTHROUGH_USE_TEXTURE
#define PASSTHROUGH_USE_TEXTURE 1
#endif
#ifndef PASSTHROUGH_USE_LIGHTMAP
#define PASSTHROUGH_USE_LIGHTMAP 0
#endif

#if PASSTHROUGH_USE_TEXTURE == 1
uniform sampler2D gtexture;
#endif
#if PASSTHROUGH_USE_LIGHTMAP == 1
uniform sampler2D lightmap;
#endif

in vec2 vUV0;
in vec2 vLmCoord;
in vec2 vLightLevels;
in vec4 vColor;
in vec3 vNormalVS;

#ifdef PASSTHROUGH_WEATHER_ONLY
/* RENDERTARGETS: 7 */
layout(location = 0) out vec4 fragColortex7;
#elif defined(PASSTHROUGH_COLOR_ONLY)
/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColortex0;
#else
/* RENDERTARGETS: 0,1,2,3,5 */
layout(location = 0) out vec4 fragColortex0;
layout(location = 1) out vec4 fragColortex1;
layout(location = 2) out vec4 fragColortex2;
layout(location = 3) out vec4 fragColortex3;
layout(location = 4) out vec4 fragColortex5;
#endif

void main() {
    #if PASSTHROUGH_USE_TEXTURE == 1
    vec4 col = texture(gtexture, vUV0) * vColor;
    if (col.a < 0.001) {
        discard;
    }
    #else
    vec4 col = vColor;
    #endif

    #if PASSTHROUGH_USE_LIGHTMAP == 1
    vec3 lmColor = texture(lightmap, vLmCoord).rgb;
    #else
    vec3 lmColor = vec3(1.0);
    #endif

    #ifdef PASSTHROUGH_WEATHER_ONLY
    fragColortex7 = vec4(col.rgb * lmColor, col.a);
    #elif defined(PASSTHROUGH_COLOR_ONLY)
    fragColortex0 = vec4(col.rgb * lmColor, col.a);
    #else
    float packedLm = (vLightLevels.x * 16.0 + vLightLevels.y) / 255.0;

    fragColortex0 = vec4(col.rgb * lmColor, col.a);
    fragColortex1 = vec4(safeNormalize(vNormalVS), 0.0);
    fragColortex2 = vec4(col.rgb, 250.0 / 255.0);
    fragColortex3 = vec4(0.0, 0.0, 0.0, packedLm);
    fragColortex5 = vec4(lmColor, 1.0);
    #endif
}
