// Shared SSBO 0 emitter buffer and 3D voxel occupancy image (GL 4.3 Cinema only).
#ifdef GL43_CINEMA

struct Emitter {
    vec4 posAndRadius;    // xyz = worldPos relative to floor(cameraPosition), w = radius
    vec4 colorAndType;    // rgb = effective linear HDR color, w = type (0=Point, 1=AreaDown, 2=EmergencyRed, 3=RemoteFlashlight)
    vec4 dirAndAngle;     // xyz = mount/cone direction (type 2: shadow.vsh writes (id, phase, 0, 0.72824); shadowcomp overwrites xyz), w = halfAngle rad
};

// 32 + 256 * 48 = 12,320 B <= 16,384 B (bufferObject.0)
layout(std430, binding = 0) buffer EmitterBuffer {
    uint emitterCount;
    uint birdParity;
    float emergencyAngle;
    uint shadowPassRan;
    vec4 laggedFlashlightDir;
    Emitter emitters[256];
};

// Strictly r32ui for imageAtomicOr compatibility (GLSL 4.30 §8.12)
layout(r32ui) uniform uimage3D voxelImg;

#endif
