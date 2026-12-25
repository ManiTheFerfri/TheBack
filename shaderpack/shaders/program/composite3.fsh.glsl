#include "/lib/bloom.glsl"

uniform sampler2D colortex0;

in vec2 vUV;

/* RENDERTARGETS: 5 */
layout(location = 0) out vec4 fragColortex5;

void main() {
    fragColortex5 = vec4(evalBloomExtract(colortex0, vUV), 1.0);
}
