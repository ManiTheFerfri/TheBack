#include "/lib/common.glsl"
#include "/lib/worldday_decode.glsl"
#define THEBACK_SHADOW_VSH
#include "/lib/shadows.glsl"
#include "/lib/voxel_lights.glsl"

in vec3 vaPosition;
in vec2 vaUV0;
in ivec2 mc_Entity;
#ifdef GL43_CINEMA
in vec4 at_midBlock;
uniform int renderStage;
#endif

uniform vec3 chunkOffset;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform int worldDay;
uniform int worldTime;

out vec3 vWorldPos;
flat out int vBlockId;
out vec2 vUV0;

void main() {
    vec3 feetPos = vaPosition + chunkOffset;
    vWorldPos = feetPos + cameraPosition;
    vBlockId = mc_Entity.x;
    vUV0 = vaUV0;

    #ifdef GL43_CINEMA
    if (gl_VertexID % 4 == 0 && renderStage == MC_RENDER_STAGE_TERRAIN_SOLID) {
        vec3 blockCenter = floor(vaPosition + chunkOffset + cameraPosition + at_midBlock.xyz / 64.0) + 0.5;
        vec3 relPos = blockCenter - floor(cameraPosition);
        ivec3 vPos = ivec3(floor(relPos)) + ivec3(64, 32, 64);

        if (all(greaterThanEqual(vPos, ivec3(0))) && all(lessThan(vPos, ivec3(128, 64, 128)))) {
            int id = vBlockId;
            bool isEmitter = (id == 100 || id == 102 || id == 103 || id == 16 || id == 19 || id == 20 || (id >= 27 && id <= 31));
            bool isNonSolid = (id == 104 || id == 15 || id == 207);

            // Ordinary unmapped solid blocks (id == 0) stay solid blockers.
            if (!isNonSolid && !isEmitter) {
                imageAtomicOr(voxelImg, vPos, 1u);
            }

            if (isEmitter) {
                uint prev = imageAtomicOr(voxelImg, vPos, 0x8000u);
                if ((prev & 0x8000u) == 0u) {
                    uint idx = atomicAdd(emitterCount, 1u);
                    if (idx < 256u) {
                        WorldDayState ws = decodeWorldDay(worldDay, worldTime);
                        int levelId = resolveLevelId(ws);
                        Emitter e;

                        if (id == 100) {
                            e.posAndRadius = vec4(relPos + vec3(0.0, -1.0, 0.0), 13.0);
                            e.colorAndType = vec4(1.0, 0.9412, 0.3922, 0.0);
                            e.dirAndAngle  = vec4(0.0);
                        } else if (id == 102) {
                            vec3 col = (levelId == 1 || levelId == 3)
                                ? vec3(1.0, 1.0, 1.275)
                                : (levelId == 4)
                                    ? vec3(0.6125, 0.6125, 0.8925)
                                    : vec3(0.612, 0.612, 0.612);
                            e.posAndRadius = vec4(relPos, 18.0);
                            e.colorAndType = vec4(col, 0.0);
                            e.dirAndAngle  = vec4(0.0);
                        } else if (id == 103) {
                            e.posAndRadius = vec4(relPos, 25.0);
                            e.colorAndType = vec4(1.0, 1.0, 1.0, 3.0);
                            e.dirAndAngle  = vec4(0.0);
                        } else if (id == 16) {
                            e.posAndRadius = vec4(relPos + vec3(-0.5, -0.06, 0.0), 15.0);
                            e.colorAndType = vec4(2.58, 2.58, 2.58, 1.0);
                            e.dirAndAngle  = vec4(0.0, -1.0, 0.0, 0.87966);
                        } else if (id == 20) {
                            e.posAndRadius = vec4(relPos + vec3(0.0, -0.15625, 0.0), 15.0);
                            e.colorAndType = vec4(1.0, 1.0, 1.0, 0.0);
                            e.dirAndAngle  = vec4(0.0);
                        } else {
                            // EmergencyRed (id == 19, 27..31)
                            vec3 offset = vec3(0.0);
                            if (id == 19)      offset = vec3(-0.28125, 0.0, 0.0);
                            else if (id == 27) offset = vec3( 0.28125, 0.0, 0.0);
                            else if (id == 28) offset = vec3(0.0, 0.0,  0.28125);
                            else if (id == 29) offset = vec3(0.0, 0.0, -0.28125);
                            else if (id == 30) offset = vec3(0.0, -0.28125, 0.0);
                            else               offset = vec3(0.0,  0.28125, 0.0);
                            float phase = hash12(blockCenter.xz) * PI;
                            e.posAndRadius = vec4(relPos + offset, 15.0);
                            e.colorAndType = vec4(1.0, 0.0, 0.0, 2.0);
                            e.dirAndAngle  = vec4(float(id), phase, 0.0, 0.72824);
                        }

                        emitters[idx] = e;
                    }
                }
            }
        }
    }
    #endif

    // Apply Poolrooms (and Compat-GL41 L0) shadowmap distortion (matching shadows.glsl lookup)
    gl_Position = projectionMatrix * modelViewMatrix * vec4(feetPos, 1.0);
    WorldDayState shadowWs = decodeWorldDay(worldDay, worldTime);
    int shadowLevelId = resolveLevelId(shadowWs);
    #ifdef GL43_CINEMA
    if (shadowLevelId == 4) {
        gl_Position.xyz = distortShadowPos(gl_Position.xyz);
    }
    #else
    if (shadowLevelId == 4 || (shadowLevelId == 1 && USE_WORLDTIME_FALLBACK == 0)) {
        gl_Position.xyz = distortShadowPos(gl_Position.xyz);
    }
    #endif
}
