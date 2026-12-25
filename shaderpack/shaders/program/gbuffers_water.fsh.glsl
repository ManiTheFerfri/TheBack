in vec2 vUV0;
in vec4 vColor;
flat in int vBlockId;

/* RENDERTARGETS: 6 */
layout(location = 0) out vec4 fragColortex6;

void main() {
    vec4 vanillaWater = texture(gtexture, vUV0) * vColor;
    if (vanillaWater.a < 0.001) {
        discard;
    }

    fragColortex6 = vec4(vanillaWater.rgb, vBlockId == 207 ? vanillaWater.a : -vanillaWater.a);
}
