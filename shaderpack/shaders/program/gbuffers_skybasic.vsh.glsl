out vec4 vColor;

void main() {
    vColor = vaColor;
    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
}
