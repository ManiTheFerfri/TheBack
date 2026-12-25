// Poolrooms 6-phase procedural sky, clouds, sun disc/halo, and stars.
// Ported from upstream PoolroomsDayCycle.java & include/sky.glsl with Iris sunPosition alignment.

uniform vec3 sunPosition;
uniform vec3 shadowLightPosition;
uniform sampler2D puddleNoiseTex;
uniform sampler2D clouds2Tex;
uniform sampler2D starsTex;

const vec3 POOL_SKY_COLOR  = vec3(0.42, 0.85, 1.1);
const vec3 POOL_SKY_COLOR2 = vec3(1.0, 0.8, 0.2);

float getSunsetTimer(int wt) {
    return fract(float(wt) / 24000.0 - 0.25);
}

vec3 getPoolroomsLightColor(float t) {
    const vec3 white  = vec3(1.0);
    const vec3 orange = vec3(0.9411, 0.8156, 0.5803);
    const vec3 dark   = vec3(0.3, 0.3, 0.5803);
    if (t <= 0.25) return mix(white, orange, t / 0.25);
    if (t <= 0.35) return mix(orange, dark, (t - 0.25) / 0.1);
    if (t <= 0.65) return dark;
    if (t <= 0.75) return mix(dark, orange, (t - 0.65) / 0.1);
    return mix(orange, white, (t - 0.75) / 0.25);
}

vec3 sunsetToNightColor(float timer, vec3 rd, float sunAz) {
    vec3 sunset = mix(POOL_SKY_COLOR2, vec3(0.9921, 0.3686, 0.3254) - 0.1, clamp(sunAz + rd.y * (3.0 * timer), 0.0, 1.0));
    return mix(vec3(0.0), sunset, timer);
}

vec3 noonToSunsetColor(float timer, vec3 rd, float sunAz) {
    vec3 sunset = mix(POOL_SKY_COLOR2, vec3(0.9921, 0.3686, 0.3254) - 0.1, clamp(sunAz + rd.y * (3.0 * timer), 0.0, 1.0));
    vec3 day = POOL_SKY_COLOR - rd.y * 0.4;
    return mix(day, sunset, timer);
}

vec3 getSky(vec3 rd, float t, float gt) {
    float timer = t;
    vec3 color = vec3(0.0);

    // Align sunset gradient axis with Iris sunPosition (east-west celestial path).
    // Do NOT negate sunAz at sunrise: sunDir.xz already points toward the rising sun.
    vec3 sunDir = safeNormalize((gbufferModelViewInverse * vec4(sunPosition, 0.0)).xyz);
    float sunXZLen2 = dot(sunDir.xz, sunDir.xz);
    vec2 sunHoriz = (sunXZLen2 > 1e-8) ? (sunDir.xz * inversesqrt(sunXZLen2)) : vec2(1.0, 0.0);
    float sunAz = dot(rd.xz, sunHoriz);

    float safeRdY = max(rd.y, 1e-4);
    vec2 uv  = (rd.xz * 0.5) / safeRdY + gt * 10.0 + cameraPosition.xz * 0.005;
    vec2 uv2 = (rd.xz * 0.7) / safeRdY - gt * 10.0 + cameraPosition.xz * 0.005;

    vec4 noise = textureLod(puddleNoiseTex, uv, 0.0);
    vec4 noise2 = textureLod(clouds2Tex, uv2, 0.0);
    vec4 clouds = (rd.y > 0.0) ? (noise * noise2) : vec4(0.0);
    float cloudFog = 1.0 + (1.0 / safeRdY);

    clouds.a = clouds.b;
    clouds.a = clamp((clouds.a - 0.3) * 5.0, 0.0, 2.0);
    clouds.rgb = vec3(1.0) * (1.0 - clamp((clouds.a - 0.5) * 0.1, 0.0, 0.25));

    if (timer <= 0.25) {
        timer *= 4.0;
        color = noonToSunsetColor(timer, rd, sunAz);
    } else if (timer <= 0.35) {
        timer = (0.35 - timer) / 0.1;
        color = sunsetToNightColor(timer, rd, sunAz);
        clouds.rgb *= mix(vec3(0.2, 0.2, 0.3), vec3(1.0), timer);
    } else if (timer <= 0.5) {
        color = vec3(0.0);
        clouds.rgb *= vec3(0.2, 0.2, 0.3);
    } else if (timer <= 0.65) {
        color = vec3(0.0);
        clouds.rgb *= vec3(0.2, 0.2, 0.3);
    } else if (timer <= 0.75) {
        timer = (timer - 0.65) / 0.1;
        color = sunsetToNightColor(timer, rd, sunAz);
        clouds.rgb *= mix(vec3(0.2, 0.2, 0.3), vec3(1.0), timer);
    } else if (timer <= 1.0) {
        timer = (1.0 - timer) * 4.0;
        color = noonToSunsetColor(timer, rd, sunAz);
    }

    color = mix(color.rgb, clouds.rgb, min(clouds.a, 1.0) / max(1.0, cloudFog * 0.5));
    return color;
}

vec3 addPoolroomsSunAndStars(vec3 color, vec3 rd, float t) {
    vec3 lightDir = safeNormalize((gbufferModelViewInverse * vec4(shadowLightPosition, 0.0)).xyz);
    float sunDot = dot(rd, lightDir);
    color += smoothstep(0.998, 1.0, sunDot);
    if (t < 0.35 || t > 0.65) {
        color += smoothstep(0.7, 1.0, sunDot) * 0.6;
    }
    color += texture(starsTex, rd.xz * 0.9).rgb * clamp(sin(t * 3.5), 0.0, 1.0);
    return color;
}
