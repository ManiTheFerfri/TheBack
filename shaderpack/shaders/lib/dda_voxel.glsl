// 48-step 3D voxel DDA raymarch (GL 4.3 Cinema only).
// Fixes Bug #4: strictly positive tMax on all 3 axes + <= tie-breaking.
#ifdef GL43_CINEMA

bool ddaVoxelOccluded(vec3 originRelFloorCam, vec3 targetRelFloorCam, vec3 worldNormal) {
    vec3 origin = originRelFloorCam + worldNormal * 0.009;
    vec3 delta = targetRelFloorCam - origin;
    float maxDist = length(delta);
    if (maxDist <= 0.15) return false;
    vec3 rayDir = delta / maxDist;

    ivec3 stepDir = ivec3(greaterThanEqual(rayDir, vec3(0.0))) * 2 - 1;
    vec3 invDir = 1.0 / max(abs(rayDir), vec3(1e-6));
    vec3 f = fract(origin);
    vec3 tMax = vec3(
        (rayDir.x >= 0.0 ? (1.0 - f.x) : f.x) * invDir.x,
        (rayDir.y >= 0.0 ? (1.0 - f.y) : f.y) * invDir.y,
        (rayDir.z >= 0.0 ? (1.0 - f.z) : f.z) * invDir.z
    );

    ivec3 cell = ivec3(floor(origin));
    ivec3 targetCell = ivec3(floor(targetRelFloorCam));
    float traveled = 0.0;

    for (int i = 0; i < 48; i++) {
        if (tMax.x <= tMax.y && tMax.x <= tMax.z) {
            traveled = tMax.x;
            tMax.x += invDir.x;
            cell.x += stepDir.x;
        } else if (tMax.y <= tMax.z) {
            traveled = tMax.y;
            tMax.y += invDir.y;
            cell.y += stepDir.y;
        } else {
            traveled = tMax.z;
            tMax.z += invDir.z;
            cell.z += stepDir.z;
        }

        if (traveled >= maxDist - 0.15 || cell == targetCell) return false;
        ivec3 vPos = cell + ivec3(64, 32, 64);
        if (any(lessThan(vPos, ivec3(0))) || any(greaterThanEqual(vPos, ivec3(128, 64, 128)))) return false;
        if ((texelFetch(voxelSampler, vPos, 0).r & 1u) != 0u) return true;
    }

    return false;
}

#endif
