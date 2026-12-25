layout(local_size_x = 1, local_size_y = 1, local_size_z = 1) in;

#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#include "/lib/voxel_lights.glsl"

void main() {
    emitterCount = 0u;
    shadowPassRan = 0u;

    // 400 deg/s in radians (monotonic, wrapped cleanly mod 2*PI to preserve precision)
    emergencyAngle = mod(emergencyAngle + frameTime * 6.981317, 6.2831853);

    WorldDayState ws = decodeWorldDay(worldDay, worldTime);
    int levelId = resolveLevelId(ws);
    if (levelId == 5) {
        birdParity ^= 1u;
    }

    vec3 camFwd = safeNormalize((gbufferModelViewInverse * vec4(0.0, 0.0, -1.0, 0.0)).xyz);
    if (laggedFlashlightDir.w < 0.5) {
        laggedFlashlightDir = vec4(camFwd, 1.0);
    } else {
        vec3 prevDir = safeNormalize(laggedFlashlightDir.xyz);
        if (dot(prevDir, camFwd) < -0.999) {
            laggedFlashlightDir.xyz = camFwd;
        } else {
            float alpha = clamp(0.7 * max(frameTime, 0.0001) * 20.0, 0.0, 1.0);
            laggedFlashlightDir.xyz = safeNormalize(mix(prevDir, camFwd, alpha));
        }
    }
}
