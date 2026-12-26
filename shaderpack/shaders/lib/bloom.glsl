// 5-octave full-weight HDR bloom extraction, 2-pass separable 9-tap Gaussian blur,
// and diagonal edge chromatic aberration combine.
// Ported from upstream vhs/{highlights,highlight_blur,bloom}.fsh.

#define BLOOM_FALLOFF_TUNE 0.0 // [0.0 1.0]

const float BLOOM_WEIGHT2[9] = float[](
    0.0002, 0.0060, 0.0606, 0.2417, 0.3829, 0.2417, 0.0606, 0.0060, 0.0002
);
const float BLOOM_SCALES[5]  = float[](2.0, 4.0, 8.0, 16.0, 32.0);
const float BLOOM_OFFSETS[5] = float[](0.0, 0.5, 0.75, 0.875, 0.9375);

vec3 evalBloomExtract(sampler2D colorTex, vec2 uv) {
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 5; i++) {
        vec2 octUv = (uv - vec2(BLOOM_OFFSETS[i], 0.0)) * BLOOM_SCALES[i];
        if (all(greaterThanEqual(octUv, vec2(0.0))) && all(lessThanEqual(octUv, vec2(1.0)))) {
            sum += clamp(texture(colorTex, octUv).rgb, 0.0, 1.0);
        }
    }
    float bright = dot(sum, vec3(0.2126, 0.7152, 0.0722));
    return (bright >= 1.0) ? clamp(sum, 0.0, 1.0) : vec3(0.0);
}

vec3 evalBloomBlur1D(sampler2D tex, ivec2 px, ivec2 dir) {
    ivec2 maxPx = textureSize(tex, 0) - ivec2(1);
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 9; i++) {
        ivec2 sp = clamp(px + dir * (i - 4), ivec2(0), maxPx);
        sum += texelFetch(tex, sp, 0).rgb * (BLOOM_WEIGHT2[i] / 9.0);
    }
    return sum;
}

vec3 evalBloomCombine(sampler2D sceneTex, sampler2D bloomTex, vec2 uv) {
    float chromAbb = 0.003 * abs(uv.x - 0.5);
    vec3 baseCol;
    baseCol.r = texture(sceneTex, uv + vec2(chromAbb, chromAbb)).r;
    baseCol.g = texture(sceneTex, uv - vec2(chromAbb, chromAbb)).g;
    baseCol.b = texture(sceneTex, uv).b;

    vec3 bloomSum = vec3(0.0);
    for (int i = 0; i < 5; i++) {
        vec2 octUv = vec2(uv.x + BLOOM_OFFSETS[i] * BLOOM_SCALES[i], uv.y) / BLOOM_SCALES[i];
        float w = mix(1.0, 1.0 - smoothstep(0.1, 0.5, float(i) / 5.0), BLOOM_FALLOFF_TUNE);
        bloomSum += texture(bloomTex, octUv).rgb * w;
    }
    return clamp(baseCol + bloomSum, 0.0, 1.0);
}
