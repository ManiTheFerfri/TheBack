#version 430 core
#define GL43_CINEMA

out vec2 vUV;

void main() {
    vUV = vaUV0;
    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
}
