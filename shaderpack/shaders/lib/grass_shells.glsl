// Shell-raymarched 3D windswept grass for Infinite Field (levelId == 5) and Level 324 (levelId == 6).
// Zero geometry shaders; runs identically on GL 4.3 Cinema and GL 4.1 Compat.

#define GRASS_SHELLS 32 // [8 16 32]
#define L324_ALIGNED_ROAD 1 // [0 1]

vec3 evalShellGrass(vec3 color, vec3 rayDirWorld, float opaqueDist, int levelId, float gt, bool lightningActive, out float grassHitDist) {
    grassHitDist = opaqueDist;
    if (levelId != 5 && levelId != 6) {
        return color;
    }

    float groundY = (levelId == 5) ? 31.0 : 65.0;
    float grassH  = (levelId == 5) ? 1.0  : 1.5;
    float windStr = (levelId == 5) ? 1.0  : 1.5;

    float yMin = groundY;
    float yMax = groundY + grassH + 1.75;

    float tEnter;
    float tExit;
    if (abs(rayDirWorld.y) < 1e-4) {
        if (cameraPosition.y < yMin || cameraPosition.y > yMax) {
            return color;
        }
        tEnter = 0.0;
        tExit = opaqueDist;
    } else {
        float invDirY = 1.0 / rayDirWorld.y;
        float t0 = (yMin - cameraPosition.y) * invDirY;
        float t1 = (yMax - cameraPosition.y) * invDirY;
        tEnter = max(min(t0, t1), 0.0);
        tExit = min(max(t0, t1), opaqueDist);
    }

    tExit = min(tExit, 90.0 / max(length(rayDirWorld.xz), 1e-5));
    if (tEnter >= tExit) {
        return color;
    }

    // Single cameraPosition.xz subtraction for distance cutoff (fixes Bug #14b).
    vec2 enterXZ = cameraPosition.xz + rayDirWorld.xz * tEnter;
    if (length(enterXZ - cameraPosition.xz) >= 90.0) {
        return color;
    }

    const float bladeFreq = 7.0;

    for (int i = 0; i < GRASS_SHELLS; i++) {
        float f = (float(i) + 0.5) / float(GRASS_SHELLS);
        float tSlice = mix(tEnter, tExit, f);
        float y = cameraPosition.y + rayDirWorld.y * tSlice;
        if (tSlice < 0.0 || tSlice >= opaqueDist) {
            continue;
        }

        vec2 pXZ = cameraPosition.xz + rayDirWorld.xz * tSlice;
        if (length(pXZ - cameraPosition.xz) >= 90.0) {
            continue;
        }

        // L324 road & gas-station exclusion mask
        if (levelId == 6) {
#if L324_ALIGNED_ROAD == 1
            bool onRoad = (mod(pXZ.x, 1000.0) < 8.0);
#else
            float chunkX = floor(pXZ.x / 16.0);
            float iLocal = pXZ.x - chunkX * 16.0;
            bool onRoad = (mod(iLocal + abs(chunkX * 16.0), 1000.0) < 8.0);
#endif
            if (onRoad ||
                (pXZ.y > 0.0 && pXZ.y < 27.0 && pXZ.x > 8.0 && pXZ.x < 56.0)) {
                continue;
            }
        }

        vec2 cell = floor(pXZ * bladeFreq);
        float hMod = 2.5 * (clamp(texture(puddleNoiseTex, pXZ * 0.1).r * texture(puddleNoiseTex, pXZ * 0.01).r, 0.0, 1.0) - 0.5) + 0.5;
        float H_eff = max(0.15, grassH + hMod);
        float h = (y - groundY) / H_eff;
        if (h < 0.0 || h > 1.0) {
            continue;
        }

        float wind = texture(puddleNoiseTex, pXZ * 0.03 + gt * 100.0 + hash12(cell) * 0.1).r - 0.3;
        vec2 pAdv = pXZ + 2.0 * h * h * (wind * windStr) * H_eff;

        vec2 advCell = floor(pAdv * bladeFreq);
        vec2 cellUV = fract(pAdv * bladeFreq) - 0.5;
        vec2 jitter = (hash22(advCell) - 0.5) * 0.35;
        float bladeWidth = (1.0 - h) * 0.42;
        float dBlade = length(cellUV - jitter);
        float bladeHeight = 0.35 + 0.65 * hash12(advCell);

        if (bladeHeight >= h && dBlade < bladeWidth) {
            grassHitDist = tSlice;
            float shadeH = clamp((y - groundY) / grassH, 0.0, 1.0);
            float ao = clamp(shadeH, 0.2, 1.0);
            vec3 baseCol = (levelId == 5)
                ? mix(vec3(0.0, 0.3, 0.0), vec3(0.48, 0.56, 0.0), shadeH)
                : mix(vec3(0.3, 0.2, 0.1), vec3(0.32, 0.16, 0.0), shadeH);
            vec3 bladeCol = baseCol * ao;

            if (levelId == 5) {
                return mix(bladeCol, vec3(0.8), smoothstep(-10.0, 90.0, tSlice));
            }
            if (!lightningActive) {
                return mix(bladeCol, vec3(0.0), smoothstep(-10.0, 90.0, tSlice));
            }
            return bladeCol;
        }
    }

    return color;
}
