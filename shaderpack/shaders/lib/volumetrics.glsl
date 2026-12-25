// Volumetrics: Poolrooms 150-step sun shafts, L1 Y=21.75 ground mist,
// L324 9 gas-station light cones + ground haze, and linear distance fog.

#define VOLUMETRIC_LIGHT 1 // [0 1]
#define LEVEL1_FOG 1 // [0 1]

const mat4 ditherMap = mat4(
    0.0,  8.0,  2.0,  10.0,
    12.0, 4.0,  14.0, 6.0,
    3.0,  11.0, 1.0,  9.0,
    15.0, 7.0,  13.0, 5.0
);

float dither(vec2 uv, vec2 screenSize, float mult) {
    vec2 pos = uv * screenSize * mult;
    int ix = clamp(int(mod(pos.x, 4.0)), 0, 3);
    int iy = clamp(int(mod(pos.y, 4.0)), 0, 3);
    return ditherMap[ix][iy] / 16.0 - 0.5;
}

vec3 applyDistanceFog(vec3 color, float dist, float startDist, float endDist, vec3 fogCol) {
    float fogFactor = smoothstep(startDist, endDist, dist);
    return mix(color, fogCol, fogFactor);
}

#ifndef THEBACK_SHADOW_VSH
vec3 applyPoolroomsShafts(vec3 color, vec2 uv, vec3 playerPos, float sunsetTimer) {
#if VOLUMETRIC_LIGHT == 1
    if (sunsetTimer >= 0.35 && sunsetTimer <= 0.60) {
        return color;
    }

    vec3 c = pow(max(color, vec3(0.0)), vec3(2.2));
    float maxDist = length(playerPos);
    vec2 screenSize = vec2(viewWidth, viewHeight);
    vec3 rayDir = safeNormalize(playerPos + dither(uv, screenSize, 0.9) * 0.5);

    float dist = 0.0;
    float brightness = 0.0;
    for (int i = 0; i < 150; i++) {
        if (dist > maxDist) {
            break;
        }

        vec3 sUv = getShadowCoords(rayDir * dist, vec3(0.0, 1.0, 0.0), 0.0, false);
        float shadowSampler = texture(shadowtex0, sUv.xy).r;

        if (sUv.z < shadowSampler) {
            brightness += 0.0002;
            dist += 0.01;
        } else {
            dist += 0.2;
        }

        if (brightness >= 0.2) {
            brightness = 0.2;
            break;
        }
    }

    c += brightness * getPoolroomsLightColor(sunsetTimer);
    return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2));
#else
    return color;
#endif
}
#endif

float noise3DLevel1(vec3 p, float gt) {
    const vec2 OFFSET = vec2(0.1965249, 0.6546237);
    vec2 z1 = (floor(p.z) * OFFSET + p.xz) / 5.0;
    vec2 z2 = ((floor(p.z) + 1.0) * OFFSET + p.xz) / 5.0;
    float t = gt * 100.0;
    float n1 = texture(superNoiseTex, z1 + t).r;
    float n2 = texture(superNoiseTex, z2 + t).r;
    return mix(n1, n2, fract(p.z));
}

vec3 applyLevel1Mist(vec3 color, vec3 rayDirWorld, float worldDepth, float gt, bool preserveLens) {
    if (preserveLens) {
        return color;
    }
#if LEVEL1_FOG == 1
    vec3 ro = cameraPosition;
    float travDist = 0.0;
    bool inside = false;
    float fog = 0.0;
    vec3 p = ro;

    for (int i = 0; i < 100; i++) {
        if (!inside) {
            if (worldDepth > 500.0 || travDist > worldDepth || travDist > 500.0) {
                break;
            }
            p = ro + rayDirWorld * travDist;
            float d = max(p.y - 21.75, 0.0);
            travDist += d;
            if (d < 0.001) {
                inside = true;
            }
        } else {
            float n = noise3DLevel1(p, gt);
            fog += 0.001 * n;
            p = ro + rayDirWorld * travDist;
            travDist += 0.1;
            if (travDist > worldDepth || travDist > 50.0 || fog >= 1.0 || p.y < 20.5) {
                break;
            }
        }
    }

    return mix(color, vec3(0.8), clamp(fog, 0.0, 1.0));
#else
    return color;
#endif
}

// Called post-bloom in composite6.fsh so overlapping canopy cones never trigger blinding bloom.
vec3 applyLevel324Cones(vec3 color, vec2 uv, vec3 worldRayDir, float opaqueDepthDist) {
#if VOLUMETRIC_LIGHT == 1
    if (cameraPosition.y <= 40.0) {
        return color;
    }

    const vec3 CONES[9] = vec3[9](
        // Canopy (6)
        vec3(10.5, 71.5, 13.5),
        vec3(10.5, 71.5, 21.5),
        vec3(22.5, 71.5, 5.5),
        vec3(10.5, 71.5, 5.5),
        vec3(22.5, 71.5, 13.5),
        vec3(22.5, 71.5, 21.5),
        // Storefront (3)
        vec3(31.5, 70.5, 23.5),
        vec3(31.5, 70.5, 13.5),
        vec3(31.5, 70.5, 3.5)
    );

    vec2 screenSize = vec2(viewWidth, viewHeight);
    vec3 direction = worldRayDir;
    vec3 ditherDirection = worldRayDir + dither(uv, screenSize, 1.0) * 0.1;
    vec3 acc = vec3(0.0);

    for (int i = 0; i < 125; i++) {
        float travDist = 0.2 * float(i);
        vec3 ditherPos = cameraPosition + ditherDirection * travDist;
        vec3 rayPos = cameraPosition + direction * travDist;

        if (rayPos.y < 66.0 && length(rayPos.xz - vec2(13.0, 12.0)) < 20.0) {
            acc += vec3(0.005) * ((66.0 - rayPos.y) * 0.5);
        }

        for (int j = 0; j < 9; j++) {
            vec3 cone = CONES[j];
            if (cone.y > ditherPos.y) {
                float R = (cone.y - ditherPos.y) * 0.5;
                float r = length(cone.xz - ditherPos.xz);
                if (r < R) {
                    acc += vec3(0.015) * pow(0.1, r / max(R, 1e-5));
                }
            }
        }

        if (travDist > opaqueDepthDist || rayPos.y < 64.0) {
            break;
        }
    }

    return color + acc;
#else
    return color;
#endif
}
