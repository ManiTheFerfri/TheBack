#version 430 core
#define GL43_CINEMA

in vec3 vaPosition;
in vec2 vaUV0;

uniform mat4 projectionMatrix;
uniform mat4 modelViewMatrix;

out vec2 vUV;

void main() {
    vUV = vaUV0;
    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
}
