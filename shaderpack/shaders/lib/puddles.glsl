// Wet puddle SSR (20x HDR fluorescent boost), glossy block / LabPBR ItemDisplay SSR,
// and L1/L324 puddle plane masking. Reuses hash(vec3), luminance, cameraBobOffset,
// projectAndDivide, and safeNormalize from /lib/common.glsl.

uniform mat4 gbufferProjection;

const float PUDDLE_REFLECTIVITY = 0.6;
const float PUDDLE_RAY_STEP = 0.1;
const int PUDDLE_MAX_STEPS = 100;
const int PUDDLE_BIN_SEARCH_STEPS = 10;
const float PUDDLE_SCALE = 0.8;
const int MAX_PUDDLE_CENTERS = 16;

bool puddleSpaceConversion(inout vec4 projectedCoords, inout float posDepth, vec3 pos, sampler2D sceneDepthTex) {
    vec4 clip = gbufferProjection * vec4(pos, 1.0);
    if (!(clip.w > 1e-5)) {
        return false;
    }
    projectedCoords = vec4(clip.xyz / clip.w, 1.0);
    projectedCoords.xyz = projectedCoords.xyz * 0.5 + 0.5;
    posDepth = texture(sceneDepthTex, projectedCoords.xy).r;
    return true;
}

vec2 puddleRayMarch(vec3 dir, vec3 origin, sampler2D sceneDepthTex) {
    float posDepth = 0.0;
    float dDepth = 0.0;
    vec3 pos = origin;
    vec4 projectedCoords = vec4(0.0);
    vec2 lastValidUV = vec2(0.0);
    bool hasValidUV = false;

    dir = dir * PUDDLE_RAY_STEP;

    for (int i = 0; i < PUDDLE_MAX_STEPS; i++) {
        pos += dir;

        if (!puddleSpaceConversion(projectedCoords, posDepth, pos, sceneDepthTex)) {
            break;
        }
        if (!(projectedCoords.x >= 0.0 && projectedCoords.x <= 1.0 &&
              projectedCoords.y >= 0.0 && projectedCoords.y <= 1.0)) {
            break;
        }

        lastValidUV = projectedCoords.xy;
        hasValidUV = true;

        if (projectedCoords.z > posDepth) {
            if ((projectedCoords.z - posDepth) > 0.0008) {
                continue;
            }
            // Binary search refinement
            for (int j = 0; j < PUDDLE_BIN_SEARCH_STEPS; j++) {
                if (!puddleSpaceConversion(projectedCoords, posDepth, pos, sceneDepthTex)) {
                    break;
                }
                dDepth = projectedCoords.z - posDepth;
                dir *= 0.5;
                if (dDepth > 0.0) {
                    pos -= dir;
                } else {
                    pos += dir;
                }
            }

            if (puddleSpaceConversion(projectedCoords, posDepth, pos, sceneDepthTex)) {
                return clamp(projectedCoords.xy, 0.0, 1.0);
            }
            break;
        }
    }

    return hasValidUV ? lastValidUV : vec2(0.0);
}

vec4 getPuddleReflection(
    vec4 fragColor,
    vec4 normal,
    vec3 viewPos,
    vec3 bobOffset,
    float jitterMult,
    sampler2D sceneColorTex,
    sampler2D sceneDepthTex
) {
    vec3 reflected = safeNormalize(reflect(safeNormalize(viewPos + bobOffset), safeNormalize(normal.rgb)));
    vec3 worldSpace = viewToWorldSpace(viewPos);
    vec3 jitter = (hash(worldSpace) * 2.0 - 1.0) * jitterMult;
    vec2 projectedCoord = puddleRayMarch(jitter + reflected * max(PUDDLE_RAY_STEP, -viewPos.z), viewPos, sceneDepthTex);
    vec3 reflectedTexture = texture(sceneColorTex, projectedCoord).rgb;
    float lum = luminance(reflectedTexture);

    vec2 dCoords = smoothstep(0.4, 0.5, abs(vec2(0.5) - projectedCoord));
    float screenEdgeFactor = clamp(1.0 - (dCoords.x + dCoords.y), 0.0, 1.0);

    float rm = screenEdgeFactor * reflected.z;
    float reflMult = clamp(-rm, 0.0, 1.0);

    if (lum >= 1.0) {
        return mix(
            fragColor,
            mix(fragColor, vec4(reflectedTexture * 20.0, 1.0) * reflMult, -rm),
            PUDDLE_REFLECTIVITY
        );
    }

    return mix(
        fragColor,
        mix(fragColor, vec4(reflectedTexture, 1.0) * reflMult, -rm),
        PUDDLE_REFLECTIVITY
    );
}

vec4 getReflection7(
    vec4 fragColor,
    vec2 texCoord,
    vec4 mainTexture,
    vec3 bobOffset,
    sampler2D sceneColorTex,
    sampler2D sceneDepthTex,
    int strength
) {
    float depth = texture(sceneDepthTex, texCoord).r;
    vec3 viewSpace = viewPosFromDepth(depth, texCoord);
    vec4 upNormal = vec4(worldToViewSpaceDirection(vec3(0.0, 1.0, 0.0)), 1.0);

    vec4 color = getPuddleReflection(fragColor, upNormal, viewSpace, bobOffset, 0.02, sceneColorTex, sceneDepthTex) / float(strength);
    color = mix(color, mainTexture, 0.9) - 0.018;
    color -= 0.03;

    return color;
}

vec4 applyPuddlePlane(
    vec4 fragColor,
    vec4 mainTexture,
    vec3 viewPos,
    vec3 worldPos,
    vec3 bobOffset,
    sampler2D sceneColorTex,
    sampler2D sceneDepthTex,
    sampler2D noiseTex,
    sampler2D noiseTex2,
    float targetY,
    float fullReflectionGate,
    float ditheredReflectionGate,
    float wetGate,
    vec2 puddleCenters[MAX_PUDDLE_CENTERS],
    int puddleCentersCount
) {
    vec4 color = fragColor;

    if (abs(worldPos.y - targetY) <= 0.001 && length(viewPos) <= 150.0) {
        vec4 n1 = texture(noiseTex, (worldPos.xz * 0.02) * PUDDLE_SCALE);
        vec4 n2 = texture(noiseTex2, (worldPos.xz * 0.50) * PUDDLE_SCALE);
        vec4 noise = clamp(smoothstep(0.1, 0.9, n2) * 0.2, 0.0, 1.0) + smoothstep(0.1, 0.9, n1);

        if (puddleCentersCount > 0) {
            float maxDistance = 10.0;
            float minDist = maxDistance;
            for (int i = 0; i < puddleCentersCount; i++) {
                float dist = min(length(worldPos.xz - puddleCenters[i]), maxDistance);
                if (i == 0 || dist < minDist) {
                    minDist = dist;
                }
            }

            noise *= minDist / maxDistance;
            if (minDist < maxDistance && noise.r < fullReflectionGate) {
                color.rgb *= (noise.r * 3.0) * (minDist / maxDistance);
            }
        }

        noise = clamp(smoothstep(0.3, 0.7, noise), 0.0, 1.0);
        vec4 upNormal = vec4(worldToViewSpaceDirection(vec3(0.0, 1.0, 0.0)), 1.0);

        if (noise.r < fullReflectionGate) {
            color = getPuddleReflection(color, upNormal, viewPos, bobOffset, 0.02, sceneColorTex, sceneDepthTex);
            color = mix(color, mainTexture, noise) - (noise * 0.02);
            color -= (1.0 - noise) * 0.1;
        } else if (noise.r < ditheredReflectionGate) {
            color = getPuddleReflection(color, upNormal, viewPos, bobOffset, 0.4, sceneColorTex, sceneDepthTex);
            color = mix(color, mainTexture, noise) - (noise * 0.02);
            color -= (1.0 - noise) * 0.1;
        } else if (noise.r < wetGate) {
            color -= 0.015;
        }
    }

    return color;
}
