uniform float frameTimeCounter;
uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferModelViewInverse;
uniform mat4 gbufferModelView;
uniform vec3 cameraPosition;

const float PI = 3.141592653589793;
const vec3 cameraBobOffset = vec3(0.0);

float getGameTime() {
    return mod(frameTimeCounter, 1200.0) / 1200.0;
}

vec3 rgb2yuv(vec3 rgb) {
    float y = 0.299 * rgb.r + 0.587 * rgb.g + 0.114 * rgb.b;
    return vec3(y, 0.493 * (rgb.b - y), 0.877 * (rgb.r - y));
}

vec3 yuv2rgb(vec3 yuv) {
    float y = yuv.x;
    float u = yuv.y;
    float v = yuv.z;
    return vec3(
        y + (1.0 / 0.877) * v,
        y - 0.39393 * u - 0.58081 * v,
        y + (1.0 / 0.493) * u
    );
}

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

vec2 hash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

vec3 hash(vec3 p) {
    p = vec3(
        dot(p, vec3(127.1, 311.7, -74.7)),
        dot(p, vec3(269.5, 183.3, 246.1)),
        dot(p, vec3(113.5, 271.9, 124.6))
    );
    return fract(sin(p) * 43758.5453123);
}

float octave(float x) {
    return mod(sin(x * 2.0) * sin(x * 4.0) * sin(x * 32.0), 1.0);
}

vec3 projectAndDivide(mat4 projMat, vec3 position) {
    vec4 homogeneousPos = projMat * vec4(position, 1.0);
    return homogeneousPos.xyz / homogeneousPos.w;
}

vec3 viewPosFromDepth(float depth, vec2 uv) {
    vec3 ndc = vec3(uv * 2.0 - 1.0, depth * 2.0 - 1.0);
    return projectAndDivide(gbufferProjectionInverse, ndc);
}

vec3 viewToPlayerSpace(vec3 viewPos) {
    return (gbufferModelViewInverse * vec4(viewPos, 1.0)).xyz;
}

vec3 viewToWorldSpace(vec3 viewPos) {
    return viewToPlayerSpace(viewPos) + cameraPosition;
}

vec3 safeNormalize(vec3 v) {
    float l2 = dot(v, v);
    return (l2 > 1e-8) ? (v * inversesqrt(l2)) : vec3(0.0, 0.0, 1.0);
}

vec3 slerpDir(vec3 a, vec3 b, float t) {
    vec3 na = safeNormalize(a);
    vec3 nb = safeNormalize(b);
    float d = clamp(dot(na, nb), -1.0, 1.0);
    if (d > 0.9995) {
        return safeNormalize(mix(na, nb, t));
    }
    if (d < -0.999) {
        return nb;
    }
    float theta = acos(d);
    float sinTheta = sin(theta);
    if (abs(sinTheta) < 1e-5) {
        return safeNormalize(mix(na, nb, t));
    }
    float w0 = sin((1.0 - t) * theta) / sinTheta;
    float w1 = sin(t * theta) / sinTheta;
    return safeNormalize(na * w0 + nb * w1);
}

vec3 viewToWorldSpaceDirection(vec3 dirVS) {
    return safeNormalize((gbufferModelViewInverse * vec4(dirVS, 0.0)).xyz);
}

vec3 worldToViewSpaceDirection(vec3 dirWS) {
    return safeNormalize((gbufferModelView * vec4(dirWS, 0.0)).xyz);
}

vec3 viewDirFromUvVS(vec2 uv) {
    vec3 ndc = vec3(uv * 2.0 - 1.0, 1.0);
    vec3 viewPos = projectAndDivide(gbufferProjectionInverse, ndc);
    return normalize(viewPos);
}

vec3 viewDirFromUv(vec2 uv) {
    vec3 viewDir = viewDirFromUvVS(uv);
    return normalize((gbufferModelViewInverse * vec4(viewDir, 0.0)).xyz);
}

float luminance(vec3 c) {
    return dot(c, vec3(0.2, 0.7, 0.1));
}

vec2 unpackLightmap(float a) {
    int v = clamp(int(round(a * 255.0)), 0, 255);
    return vec2(float(v / 16), float(v % 16));
}

bool isBlock(int m) {
    return (m <= 3 || m >= 18);
}

vec3 applyDistanceFog(vec3 color, float dist, float startDist, float endDist, vec3 fogCol) {
    float fogFactor = smoothstep(startDist, endDist, dist);
    return mix(color, fogCol, fogFactor);
}
