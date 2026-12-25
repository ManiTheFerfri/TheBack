layout(local_size_x = 1, local_size_y = 1, local_size_z = 1) in;

#include "/lib/voxel_lights.glsl"

void main() {
    shadowPassRan = 1u;

    uint count = min(emitterCount, 256u);
    emitterCount = count;

    for (uint i = 0u; i < count; i++) {
        if (int(round(emitters[i].colorAndType.w)) != 2) continue;

        int mountId = int(round(emitters[i].dirAndAngle.x));
        float phase = emitters[i].dirAndAngle.y;
        float angle = emergencyAngle + phase;

        // Rotate local cone axis +Z around local Y
        vec3 localAxis = vec3(sin(angle), 0.0, cos(angle));
        vec3 rotatedAxis;
        if (mountId == 19 || mountId == 27) {
            // rotateZ(90 deg)
            rotatedAxis = vec3(-localAxis.y, localAxis.x, localAxis.z);
        } else if (mountId == 28 || mountId == 29) {
            // rotateX(90 deg)
            rotatedAxis = vec3(localAxis.x, -localAxis.z, localAxis.y);
        } else {
            // 30 (floor) / 31 (ceiling): identity
            rotatedAxis = localAxis;
        }

        emitters[i].dirAndAngle.xyz = rotatedAxis;
    }
}
