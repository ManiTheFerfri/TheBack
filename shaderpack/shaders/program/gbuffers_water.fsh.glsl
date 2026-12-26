uniform sampler2D gtexture;
uniform sampler2D lightmap;

in vec2 vUV0;
in vec2 vLmCoord;
in vec4 vColor;
flat in int vBlockId;

/* RENDERTARGETS: 6,7 */
layout(location = 0) out vec4 fragColortex6;
layout(location = 1) out vec4 fragColortex7;

void main() {
    vec4 vanillaWater = texture(gtexture, vUV0) * vColor;
    if (vanillaWater.a < 0.001) {
        discard;
    }
    vanillaWater.rgb *= texture(lightmap, vLmCoord).rgb;

    if (vBlockId == 207) {
        fragColortex6 = vanillaWater;
        fragColortex7 = vec4(0.0);
    } else {
        fragColortex6 = vec4(0.0);
        fragColortex7 = vanillaWater;
    }
}
