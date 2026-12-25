#define THEBACK_COMPOSITE2_CSH
layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/voxel_lights.glsl"
#include "/lib/birds.glsl"

uniform int worldDay;
uniform int worldTime;
uniform int frameCounter;
uniform mat4 gbufferProjection;
uniform sampler2D depthtex0;

void main() {
    uint idx = gl_GlobalInvocationID.x;

    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);
    if (levelId != 5 || idx >= 4096u) {
        return;
    }

    uint readBuf = birdParity & 1u;
    uint writeBuf = readBuf ^ 1u;

    BirdData self = birds[readBuf][idx];
    if (frameCounter == 0 || !isValidBird(self)) {
        BirdData fresh = initBird(idx, frameTimeCounter);
        birds[writeBuf][idx] = fresh;
        return;
    }

    vec3 position = self.posAndFlock.xyz;
    vec3 oldRot = safeNormalize(self.rotAndSeed.xyz);
    vec3 newRot = oldRot;
    int flock = int(idx % 4u);
    vec3 currentCenter = getBirdFlockCenter(flock, frameTimeCounter);

    float distToCenter = length(currentCenter - position);
    if (distToCenter >= 0.0 && distToCenter <= 60.0) {
        vec3 totalPos = vec3(0.0);
        vec3 totalDiff = vec3(0.0);
        vec3 totalRot = vec3(0.0);
        int otherCount = 0;
        float smallestDist = 2.0;

        // Strided 64-peer neighbor sample strictly from readBuf (zero read/write race).
        uint start = idx & 63u;
        for (uint k = 0u; k < 64u; k++) {
            uint j = (start + k * 64u) & 4095u;
            if (j == idx) continue;

            BirdData other = birds[readBuf][j];
            if (!isValidBird(other)) continue;

            vec3 delta = other.posAndFlock.xyz - position;
            float dist2 = dot(delta, delta);
            if (!(dist2 < 4.0) || !(dist2 > 0.01)) continue;

            float d = sqrt(dist2);
            if (d < smallestDist) {
                smallestDist = d;
            }

            float weight = abs(smallestDist - 2.0);
            vec3 sepDir = (delta / d) * weight;
            totalDiff += getFixedDirection(sepDir, newRot);
            totalPos += other.posAndFlock.xyz;

            vec3 otherRot = other.rotAndSeed.xyz;
            float oLen = length(otherRot);
            if (oLen > 1e-5) {
                totalRot += getFixedDirection((otherRot / oLen) * weight, newRot);
            }
            otherCount++;
        }

        if (otherCount > 0) {
            float invCount = 1.0 / float(otherCount);
            float sepWeight = abs(smallestDist - 2.0);

            vec3 coh = (totalPos * invCount) - position;
            float cohLen = length(coh);
            if (cohLen > 1e-5) {
                newRot += (coh / cohLen) * 1.0;
            }

            vec3 avgDiff = totalDiff * invCount;
            float diffLen = length(avgDiff);
            if (diffLen > 1e-5) {
                newRot -= getFixedDirection((avgDiff / diffLen) * sepWeight * 0.7, newRot);
            }

            vec3 avgRot = totalRot * invCount;
            float rotLen = length(avgRot);
            if (rotLen > 1e-5) {
                newRot += getFixedDirection((avgRot / rotLen) * sepWeight * 1.0, newRot);
            }
        }

        vec3 toCenter = currentCenter - position;
        float tcLen = length(toCenter);
        if (tcLen > 1e-5) {
            newRot += (toCenter / tcLen) * (tcLen * 0.01);
        }

        float nrLen = length(newRot);
        vec3 nrNorm = (nrLen > 1e-5) ? (newRot / nrLen) : oldRot;
        newRot = mix(nrNorm, oldRot, 0.6);

        float finalLen = length(newRot);
        newRot = (finalLen > 1e-5) ? (newRot / finalLen) : oldRot;

        position += newRot * 0.01;
    } else {
        vec2 rh = hash22(vec2(float(idx) * 0.173, frameTimeCounter * 0.01));
        float rz = hash12(vec2(float(idx) * 0.173 + 0.13, frameTimeCounter * 0.01));
        position = currentCenter + vec3(rh.x, rh.y, rz) * 4.0;
    }

    BirdData nextSelf;
    nextSelf.posAndFlock = vec4(position, float(flock));
    nextSelf.rotAndSeed = vec4(newRot, self.rotAndSeed.w);
    birds[writeBuf][idx] = nextSelf;

    // Depth-tested scatter-splat into half-res birdMaskImg (r32ui, inverted distance via imageAtomicMax).
    vec3 relPos = nextSelf.posAndFlock.xyz - cameraPosition;
    vec4 clip = gbufferProjection * (gbufferModelView * vec4(relPos, 1.0));
    if (!(clip.w > 1e-5)) {
        return;
    }

    vec3 ndc = (clip.xyz / clip.w) * 0.5 + 0.5;
    if (!(all(greaterThanEqual(ndc, vec3(0.0))) && all(lessThanEqual(ndc, vec3(1.0))))) {
        return;
    }

    ivec2 maskSize = imageSize(birdMaskImg);
    ivec2 centerPx = ivec2(ndc.xy * vec2(maskSize));
    float dist = max(length(relPos), 1e-3);
    int halfW = clamp(int(round(60.0 / dist)), 1, 3);
    uint invDist = uint(clamp(round((1.0 - clamp(dist / 128.0, 0.0, 0.9999)) * 65535.0), 1.0, 65535.0));

    for (int dy = -halfW; dy <= halfW; dy++) {
        for (int dx = -halfW; dx <= halfW; dx++) {
            ivec2 px = centerPx + ivec2(dx, dy);
            if (px.x < 0 || px.x >= maskSize.x || px.y < 0 || px.y >= maskSize.y) {
                continue;
            }
            float sceneDepth = texture(depthtex0, (vec2(px) + 0.5) / vec2(maskSize)).r;
            if (ndc.z < sceneDepth) {
                imageAtomicMax(birdMaskImg, px, invDist);
            }
        }
    }
}
