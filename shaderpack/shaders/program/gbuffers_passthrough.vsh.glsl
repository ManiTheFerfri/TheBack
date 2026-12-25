#include "/lib/common.glsl"

#ifndef PASSTHROUGH_USE_TEXTURE
#define PASSTHROUGH_USE_TEXTURE 1
#endif
#ifndef PASSTHROUGH_USE_TEXTURE_MATRIX
#define PASSTHROUGH_USE_TEXTURE_MATRIX 0
#endif
#ifndef PASSTHROUGH_USE_LIGHTMAP
#define PASSTHROUGH_USE_LIGHTMAP 0
#endif
#ifndef PASSTHROUGH_IS_LINE
#define PASSTHROUGH_IS_LINE 0
#endif

in vec3 vaPosition;
in vec4 vaColor;
in vec3 vaNormal;
#if PASSTHROUGH_USE_TEXTURE == 1
in vec2 vaUV0;
#endif
#if PASSTHROUGH_USE_TEXTURE_MATRIX == 1
uniform mat4 textureMatrix;
#endif
#if PASSTHROUGH_USE_LIGHTMAP == 1
in ivec2 vaUV2;
#endif
#if PASSTHROUGH_IS_LINE == 1
uniform float viewWidth;
uniform float viewHeight;
#else
uniform mat3 normalMatrix;
#endif
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;

out vec2 vUV0;
out vec2 vLmCoord;
out vec2 vLightLevels;
out vec4 vColor;
out vec3 vNormalVS;

void main() {
    #if PASSTHROUGH_USE_TEXTURE == 1
    #if PASSTHROUGH_USE_TEXTURE_MATRIX == 1
    vUV0 = (textureMatrix * vec4(vaUV0, 0.0, 1.0)).xy;
    #else
    vUV0 = vaUV0;
    #endif
    #else
    vUV0 = vec2(0.0);
    #endif
    vColor = vaColor;

    #if PASSTHROUGH_USE_LIGHTMAP == 1
    vLightLevels = clamp(floor(vec2(vaUV2) / 16.0), 0.0, 15.0);
    vLmCoord = (vLightLevels + 0.5) / 16.0;
    #else
    vLightLevels = vec2(15.0, 15.0);
    vLmCoord = vec2(15.5 / 16.0);
    #endif

    #if PASSTHROUGH_IS_LINE == 1
    vNormalVS = vec3(0.0, 0.0, 1.0);
    const float VIEW_SHRINK = 1.0 - (1.0 / 256.0);
    const mat4 VIEW_SCALE = mat4(
        VIEW_SHRINK, 0.0, 0.0, 0.0,
        0.0, VIEW_SHRINK, 0.0, 0.0,
        0.0, 0.0, VIEW_SHRINK, 0.0,
        0.0, 0.0, 0.0, 1.0
    );
    vec2 resolution = max(vec2(viewWidth, viewHeight), vec2(1.0));
    vec4 linePosStart = projectionMatrix * VIEW_SCALE * modelViewMatrix * vec4(vaPosition, 1.0);
    vec4 linePosEnd = projectionMatrix * VIEW_SCALE * modelViewMatrix * vec4(vaPosition + vaNormal, 1.0);
    float w1 = (abs(linePosStart.w) > 1e-6) ? linePosStart.w : (linePosStart.w >= 0.0 ? 1e-6 : -1e-6);
    float w2 = (abs(linePosEnd.w) > 1e-6) ? linePosEnd.w : (linePosEnd.w >= 0.0 ? 1e-6 : -1e-6);
    vec3 ndc1 = linePosStart.xyz / w1;
    vec3 ndc2 = linePosEnd.xyz / w2;
    vec2 lineDelta = (ndc2.xy - ndc1.xy) * resolution;
    vec2 lineScreenDir = (dot(lineDelta, lineDelta) > 1e-12) ? normalize(lineDelta) : vec2(1.0, 0.0);
    // Keep fixed 2px half-width: verified against iris-fabric-1.10.8+mc1.21.11.jar,
    // MixinVertexFormat binds LineWidth as iris_LineWidth, TransformPatcher rejects
    // iris_ prefixes, VanillaCoreTransformer omits vaLineWidth, and no lineWidth uniform exists.
    vec2 lineOffset = vec2(-lineScreenDir.y, lineScreenDir.x) * (2.0 / resolution);
    if (lineOffset.x < 0.0) {
        lineOffset *= -1.0;
    }
    if ((gl_VertexID & 1) == 0) {
        gl_Position = vec4((ndc1 + vec3(lineOffset, 0.0)) * linePosStart.w, linePosStart.w);
    } else {
        gl_Position = vec4((ndc1 - vec3(lineOffset, 0.0)) * linePosStart.w, linePosStart.w);
    }
    #else
    vNormalVS = safeNormalize(normalMatrix * vaNormal);
    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
    #endif
}
