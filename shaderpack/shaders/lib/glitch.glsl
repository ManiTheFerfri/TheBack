// Post-VHS glitch pass: unclamped glitchTime jitter, barrel warp, pixelation, and diagonal CA.
// Ported from upstream vhs/glitch.fsh (Bug #34: L324 green wool reaches g = 4.0).

vec2 glitchBarrel(vec2 uv) {
    vec2 pos = uv * 2.0 - 1.0;
    float len = length(pos) / 2.0;
    pos += pos * len * len;
    return 0.5 * (pos + 1.0);
}

vec4 applyGlitch(sampler2D colorTex, vec2 vUV, float g, float gt) {
    vec2 uv2 = vec2(vUV.x + octave(vUV.y + gt * 2000.0) * 0.01, vUV.y);
    vec2 off = uv2
        + hash12(uv2 * 260.23535 + gt * 70.0) * 0.005
        + hash12(vec2(gt * 4562.0)) * 0.01;

    off = glitchBarrel(off);
    off = mix(vUV, off, g);

    float pixelCount = mix(1000.0, 700.0, g);
    if (abs(pixelCount) < 1.0) {
        pixelCount = (pixelCount >= 0.0) ? 1.0 : -1.0;
    }
    vec2 ratio = vec2(pixelCount, pixelCount * (1080.0 / 1920.0));
    vec2 uv = floor(off * ratio) / ratio;

    float chromAbb = 0.005 * g;
    vec4 color;
    color.r = texture(colorTex, uv + vec2(chromAbb)).r;
    color.g = texture(colorTex, uv - vec2(chromAbb)).g;
    color.ba = texture(colorTex, uv).ba;
    return color;
}
