#include "/lib/bloom.glsl"

uniform sampler2D colortex5;

/* RENDERTARGETS: 5 */
layout(location = 0) out vec4 fragColortex5;

void main() {
    vec3 blurred = evalBloomBlur1D(colortex5, ivec2(gl_FragCoord.xy), ivec2(0, 1));
    fragColortex5 = vec4(clamp(blurred * 25.0, 0.0, 1.0), 1.0);
}
