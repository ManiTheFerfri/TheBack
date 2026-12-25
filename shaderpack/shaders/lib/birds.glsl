// Double-buffered SSBO boid birds (GL 4.3 Cinema) & procedural sky-flock silhouettes (GL 4.1 Compat).

#ifdef GL43_CINEMA
#ifdef THEBACK_COMPOSITE2_CSH

// Strictly 32-byte std430 stride (2 x vec4, fixes Bug #13).
// Double-buffered: 2 * 4096 * 32 B = 262,144 B (matches bufferObject.1 = 262144).
struct BirdData {
    vec4 posAndFlock; // xyz = world position, w = flock index
    vec4 rotAndSeed;  // xyz = normalized heading, w = random seed
};

layout(std430, binding = 1) buffer BirdBuffer {
    BirdData birds[2][4096];
};

layout(r32ui) uniform uimage2D birdMaskImg;

bool isValidBird(BirdData b) {
    return (dot(b.posAndFlock.xyz, b.posAndFlock.xyz) < 1e16)
        && (length(b.rotAndSeed.xyz) >= 0.1)
        && (length(b.rotAndSeed.xyz) < 1e6);
}

vec3 getBirdFlockCenter(int flockIdx, float t) {
    float phase = float(flockIdx) * 1.5707963;
    float r = 45.0 + 25.0 * sin(t * 0.08 + phase);
    float x = cameraPosition.x + cos(t * 0.11 + phase) * r;
    float z = cameraPosition.z + sin(t * 0.09 + phase * 1.3) * r;
    float y = 70.0 + 15.0 * sin(t * 0.17 + phase * 0.7);
    return vec3(x, y, z);
}

vec3 getFixedDirection(vec3 direction, vec3 currentRotation) {
    float dLen = length(direction);
    float rLen = length(currentRotation);
    if (dLen > 1e-5 && rLen > 1e-5 && abs(dot(currentRotation / rLen, direction / dLen)) < 0.2) {
        vec3 jitter = vec3(
            hash12(direction.xy),
            hash12(direction.yz),
            hash12(direction.zx)
        );
        float jLen = length(jitter);
        if (jLen > 1e-5) {
            return direction + (jitter / jLen) * 0.1;
        }
    }
    return direction;
}

BirdData initBird(uint idx, float t) {
    int flock = int(idx % 4u);
    vec3 center = getBirdFlockCenter(flock, t);
    float fi = float(idx);
    vec2 h0 = hash22(vec2(fi * 0.1731, fi * 0.3141 + 1.7));
    vec2 h1 = hash22(vec2(fi * 0.5213 + 3.1, fi * 0.7193));
    vec3 offset = (vec3(h0.x, h0.y, h1.x) - 0.5) * 20.0;
    vec3 heading = vec3(h0.x - 0.5, (h1.y - 0.5) * 0.2, h1.x - 0.5);
    float hLen = length(heading);
    heading = (hLen > 1e-5) ? (heading / hLen) : vec3(1.0, 0.0, 0.0);

    BirdData b;
    b.posAndFlock = vec4(center + offset, float(flock));
    b.rotAndSeed = vec4(heading, h1.y);
    return b;
}

#endif
#else

// GL 4.1 Compat fallback: crisp dark silhouetted sky-flock birds in Infinite Field.
vec3 evalProceduralBirds(vec3 color, vec3 rayDirWorld, float gt, float grassHitDist) {
    if (rayDirWorld.y <= 0.02) {
        return color;
    }

    float t = gt * 1200.0;
    float birdMask = 0.0;
    float minBirdDist = 128.0;

    for (int f = 0; f < 4; f++) {
        float phase = float(f) * 1.5707963;
        float r = 45.0 + 20.0 * sin(t * 0.08 + phase);
        vec3 flockRel = vec3(
            cos(t * 0.11 + phase) * r,
            40.0 + 12.0 * sin(t * 0.17 + phase * 0.7),
            sin(t * 0.09 + phase * 1.3) * r
        );
        float flockDist = length(flockRel);
        vec3 flockDir = flockRel / max(flockDist, 1e-4);
        if (dot(rayDirWorld, flockDir) < 0.88) {
            continue;
        }

        vec3 upRef = vec3(0.0, 1.0, 0.0);
        vec3 tangent = safeNormalize(cross(upRef, flockDir));
        vec3 bitangent = cross(flockDir, tangent);
        vec2 localUV = vec2(dot(rayDirWorld, tangent), dot(rayDirWorld, bitangent));

        for (int b = 0; b < 14; b++) {
            float seed = float(f * 32 + b);
            vec2 h = hash22(vec2(seed * 0.37, seed * 0.73));
            vec2 drift = vec2(
                sin(t * (0.6 + h.x * 0.5) + seed) * 0.035,
                cos(t * (0.5 + h.y * 0.4) + seed * 1.7) * 0.02
            );
            vec2 birdPos = (h - 0.5) * vec2(0.32, 0.16) + drift;
            vec2 d = localUV - birdPos;

            float size = 0.0045 + h.x * 0.002;
            float wingFlap = sin(t * (7.0 + h.y * 3.0) + seed) * size * 0.45;
            float wingY = abs(d.x) * (0.35 + 0.25 * wingFlap / max(size, 1e-4));
            float wingSpan = 1.0 - smoothstep(size * 0.2, size * 1.4, abs(d.x));
            float wingDist = abs(d.y - wingY);

            if (abs(d.x) < size * 1.5 && wingDist < size * 0.28 * wingSpan + size * 0.08) {
                birdMask = 1.0;
                minBirdDist = min(minBirdDist, flockDist + (h.y - 0.5) * 16.0);
            }
        }
    }

    if (birdMask > 0.5 && minBirdDist < grassHitDist) {
        vec3 foggedBird = mix(vec3(0.0), vec3(0.8), smoothstep(-10.0, 90.0, minBirdDist));
        return foggedBird;
    }
    return color;
}

#endif
