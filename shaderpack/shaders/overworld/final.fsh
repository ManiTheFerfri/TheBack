#version 430 core
#define GL43_CINEMA

uniform sampler2D colortex0;

in vec2 vUV;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 fragColor;

void main() {
    fragColor = texture(colortex0, vUV);
}
