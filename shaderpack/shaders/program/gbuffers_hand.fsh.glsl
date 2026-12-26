#define SHOW_HANDS 1 // [0 1]

#include "/lib/common.glsl"

uniform sampler2D gtexture;
uniform sampler2D lightmap;

in vec2 vUV0;
in vec2 vLmCoord;
in vec2 vLightLevels;
in vec4 vColor;
in vec3 vNormalVS;

/* RENDERTARGETS: 0,1,2,3,4,5 */
layout(location = 0) out vec4 fragColortex0;
layout(location = 1) out vec4 fragColortex1;
layout(location = 2) out vec4 fragColortex2;
layout(location = 3) out vec4 fragColortex3;
layout(location = 4) out vec4 fragColortex4;
layout(location = 5) out vec4 fragColortex5;

void main() {
    #if SHOW_HANDS == 0
    discard;
    return;
    #endif

    vec4 tex = texture(gtexture, vUV0) * vColor;
    if (tex.a < 0.001) {
        discard;
    }

    vec3 lmColor = texture(lightmap, vLmCoord).rgb;
    float packedLm = (vLightLevels.x * 16.0 + vLightLevels.y) / 255.0;

    fragColortex0 = vec4(tex.rgb * lmColor, tex.a);
    fragColortex1 = vec4(safeNormalize(vNormalVS), 0.0);
    fragColortex2 = vec4(tex.rgb, 4.0 / 255.0);
    fragColortex3 = vec4(0.0, 0.0, 0.0, packedLm);
    fragColortex4 = vec4(0.0, 0.0, 1.0, 0.0);
    fragColortex5 = vec4(lmColor, 1.0);
}
