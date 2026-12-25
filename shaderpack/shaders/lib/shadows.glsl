// Poolrooms 2048x2048 distorted (0.95) shadowmap & 7x7 rotated PCF.
// Ported from upstream include/shadows.glsl.

vec3 distortShadowPos(vec3 clipPos) {
    float distortFactor = length(clipPos.xy) * 0.95 + 0.05;
    return vec3(clipPos.xy / distortFactor, clipPos.z * 0.2);
}

#ifndef THEBACK_SHADOW_VSH
uniform sampler2D rnoiseTex;
uniform sampler2D shadowtex0;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;

const int POOLROOMS_SHADOW_SAMPLES = 3;
const float POOLROOMS_SHADOW_STRENGTH = 0.5;

mat2 randRotMat(vec2 uv) {
    float a = texture(rnoiseTex, uv * 20.0).r * 100.0;
    float c = cos(a);
    float s = sin(a);
    return mat2(c, -s, s, c) / 2048.0;
}

vec3 getShadowCoords(vec3 playerPos, vec3 worldNormal, float viewDist, bool useNormalBias) {
    vec3 adjusted = useNormalBias ? (playerPos + 0.02 * worldNormal * viewDist) : playerPos;
    vec3 shadowViewPos = (shadowModelView * vec4(adjusted, 1.0)).xyz;
    vec4 homogenousPos = shadowProjection * vec4(shadowViewPos, 1.0);
    vec3 shadowNdcPos = homogenousPos.xyz / homogenousPos.w;
    vec3 distortedNdc = distortShadowPos(shadowNdcPos);
    vec3 shadowScreenSpace = distortedNdc * 0.5 + 0.5;
    if (!useNormalBias) {
        shadowScreenSpace.z -= 0.0001;
    }
    return shadowScreenSpace;
}

bool inShadowFrustum(vec3 shadowScreenSpace) {
    return shadowScreenSpace.x >= 0.0 && shadowScreenSpace.x <= 1.0 &&
           shadowScreenSpace.y >= 0.0 && shadowScreenSpace.y <= 1.0 &&
           shadowScreenSpace.z >= 0.0 && shadowScreenSpace.z <= 1.0;
}

float samplePoolroomsShadow(vec3 playerPos) {
    vec3 shadowScreenSpace = getShadowCoords(playerPos, vec3(0.0, 1.0, 0.0), 0.0, false);
    if (!inShadowFrustum(shadowScreenSpace)) return 1.0;
    float shadowSampler = texture(shadowtex0, shadowScreenSpace.xy).r;
    return step(shadowScreenSpace.z, shadowSampler);
}

vec3 getShadow1Tap(vec3 color, vec3 playerPos, vec3 worldNormal, float viewDist) {
    vec3 shadowScreenSpace = getShadowCoords(playerPos, worldNormal, viewDist, true);
    if (!inShadowFrustum(shadowScreenSpace)) return color;
    vec3 c = pow(max(color, vec3(0.0)), vec3(2.2));
    float shadowSampler = texture(shadowtex0, shadowScreenSpace.xy).r;
    float lit = step(shadowScreenSpace.z, shadowSampler);
    c *= clamp(mix(1.0 - POOLROOMS_SHADOW_STRENGTH, 1.0, lit), 1.0 - POOLROOMS_SHADOW_STRENGTH, 1.0);
    return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2));
}

vec3 getShadow(vec3 color, vec3 playerPos, vec3 worldNormal, float viewDist, vec2 uv, float sunsetTimer, float lightDir) {
    vec3 c = pow(max(color, vec3(0.0)), vec3(2.2));

    if (sunsetTimer <= 0.32 || sunsetTimer >= 0.37) {
        if (lightDir > -0.01) {
            vec3 shadowScreenSpace = getShadowCoords(playerPos, worldNormal, viewDist, true);
            float shadowSum = 0.0;
            if (inShadowFrustum(shadowScreenSpace)) {
                float shadowDepth = shadowScreenSpace.z;
                mat2 randRotation = randRotMat(uv);
                for (int x = -POOLROOMS_SHADOW_SAMPLES; x <= POOLROOMS_SHADOW_SAMPLES; x++) {
                    for (int y = -POOLROOMS_SHADOW_SAMPLES; y <= POOLROOMS_SHADOW_SAMPLES; y++) {
                        vec2 offset = randRotation * vec2(float(x), float(y)) * 0.5;
                        float shadowSampler = texture(shadowtex0, shadowScreenSpace.xy + offset).r;
                        if (shadowDepth > shadowSampler) {
                            shadowSum += 1.0;
                        }
                    }
                }
            }

            c *= clamp(1.0 - shadowSum / 49.0, 1.0 - POOLROOMS_SHADOW_STRENGTH, 1.0);
        } else {
            c *= POOLROOMS_SHADOW_STRENGTH;
        }
    } else {
        c *= POOLROOMS_SHADOW_STRENGTH;
    }

    c *= clamp(lightDir * 0.5 + 0.5, 0.2, 1.0);
    return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2));
}
#endif
