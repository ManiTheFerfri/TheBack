// Multi-block world-space PBR tiling, 75-step POM, and LabPBR 1.3 helpers.
// Included by gbuffers_terrain.fsh.glsl (no #version directive allowed here).

#define POM_STEPS 75 // [0 32 75]
#define CRATE_FALLBACK 0 // [0 1]

uniform sampler2D gtexture;
uniform sampler2D normals;
uniform sampler2D specular;

struct PbrSpec {
    bool  valid;
    bool  enableHeight;
    float depthMult;
    float zoom;
};

struct PbrSampleResult {
    vec4  albedo;
    vec4  normalSample;
    vec4  specSample;
    float dist;
};

PbrSpec getPbrSpec(int blockId) {
    // Exact SPBRevampedClient.java:181-192 + block.properties IDs.
    // chain_fence and ghost_ceiling_tile are ItemDisplay entities (handled in gbuffers_entities.fsh).
    if (blockId == 200) return PbrSpec(true, false, 0.00, 1.25); // carpet_block (normal-only)
    if (blockId == 201) return PbrSpec(true, false, 0.00, 1.00); // ceiling_tile (normal-only)
    if (blockId == 202) return PbrSpec(true, true,  0.40, 8.00); // concrete11 (8x8)
    if (blockId == 203) return PbrSpec(true, true,  0.45, 5.00); // bricks (5x5)
    if (blockId == 204) return PbrSpec(true, true,  0.90, 1.00); // wooden_crate
    if (blockId == 205) return PbrSpec(true, true,  0.37, 8.00); // road (8x8)
    if (blockId == 206) return PbrSpec(true, true,  0.37, 8.00); // pavement (8x8)
    if (blockId == 26)  return PbrSpec(true, true,  0.37, 8.00); // floor_tiling (8x8 + glossy)
    return PbrSpec(false, false, 0.00, 1.00);
}

// Exact upstream accurateuv.glsl:3-12 face projection.
vec2 getAccurateUV(vec3 worldPos, vec3 worldNormal) {
    return (fract(vec2(worldPos.x, -worldPos.z))  * clamp(worldNormal.y,  0.0, 1.0)) + // +Y (UP)
           (fract(vec2(-worldPos.z, worldPos.y))  * clamp(worldNormal.x,  0.0, 1.0)) + // +X (EAST)
           (fract(worldPos.xy)                    * clamp(worldNormal.z,  0.0, 1.0)) + // +Z (SOUTH)
           (-fract(worldPos.xz)                   * clamp(worldNormal.y, -1.0, 0.0)) + // -Y (DOWN)
           (-fract(worldPos.zy)                   * clamp(worldNormal.x, -1.0, 0.0)) + // -X (WEST)
           (-fract(vec2(-worldPos.x, worldPos.y)) * clamp(worldNormal.z, -1.0, 0.0));  // -Z (NORTH)
}

// Continuous (non-fract) face-plane UV matching getAccurateUV signs on all 6 faces for textureGrad.
vec2 getContinuousFaceUV(vec3 p, vec3 n) {
    vec3 an = abs(n);
    if (an.y >= an.x && an.y >= an.z) return (n.y >= 0.0) ? vec2(p.x, -p.z) : vec2(p.x, p.z);
    if (an.x >= an.y && an.x >= an.z) return (n.x >= 0.0) ? vec2(-p.z, p.y) : vec2(p.z, p.y);
    return (n.z >= 0.0) ? vec2(p.x, p.y) : vec2(-p.x, p.y);
}

vec2 toAtlasUV(vec2 faceUV, vec2 spriteMin, vec2 spriteSize) {
    return spriteMin + clamp(faceUV, 0.001, 0.999) * spriteSize;
}

// LabPBR 1.3 _n.png: R=nx, G=ny (already OpenGL +Y after pack-pbr.mjs), B=AO (NOT Z!), A=max(1, height).
vec3 decodeLabPbrNormal(vec4 nSample, mat3 tbn) {
    vec2 nxy = nSample.xy * 2.0 - 1.0;
    vec3 tangentN = safeNormalize(vec3(nxy, sqrt(max(1e-4, 1.0 - dot(nxy, nxy)))));
    return safeNormalize(tbn * tangentN);
}

// LabPBR 1.3 _s.png: A=255 (1.0) means ZERO emission; A<=254 (<0.999) is emissive.
float decodeLabPbrEmissive(vec4 specTex) {
    return (specTex.a < 0.999) ? specTex.a : 0.0;
}

// Precomputed dUVdx/dUVdy must be evaluated outside any branch for uniform control flow.
PbrSampleResult samplePbrSurface(
    PbrSpec spec,
    vec3 playerPos,
    vec3 worldPos,
    vec3 worldNormal,
    vec2 spriteMin,
    vec2 spriteSize,
    vec2 dUVdx,
    vec2 dUVdy,
    vec4 vertexColor
) {
    PbrSampleResult res;
    res.albedo = vec4(0.0);
    res.normalSample = vec4(0.5, 0.5, 1.0, 1.0);
    res.specSample = vec4(0.0, 0.0, 0.0, 1.0);
    res.dist = 0.0;

    vec3 repWorldPos = mod(worldPos, spec.zoom) / spec.zoom;

    #if POM_STEPS > 0
    if (spec.enableHeight) {
        vec3 viewRayWorld = safeNormalize(playerPos);
        float dist = 0.0;
        bool hit = false;
        vec2 lastAtlasUV = toAtlasUV(getAccurateUV(repWorldPos, worldNormal), spriteMin, spriteSize);

        for (int i = 0; i < POM_STEPS; i++) {
            vec3 pos = repWorldPos + viewRayWorld * dist;
            vec2 faceUV = getAccurateUV(pos, worldNormal);
            vec2 atlasUV = toAtlasUV(faceUV, spriteMin, spriteSize);
            lastAtlasUV = atlasUV;

            // Height lives strictly in normals.a (LabPBR 1.3), NEVER specular.a!
            vec4 nTap = textureGrad(normals, atlasUV, dUVdx, dUVdy);
            float heightSample = nTap.a;
            float heightMapDepth = ((1.0 - heightSample) * spec.depthMult) - 0.2;

            if (dist >= heightMapDepth) {
                res.albedo = textureGrad(gtexture, atlasUV, dUVdx, dUVdy) * vertexColor;
                res.normalSample = nTap;
                res.specSample = textureGrad(specular, atlasUV, dUVdx, dUVdy);
                res.dist = dist;
                hit = true;
                break;
            }

            dist += 0.001;
        }

        if (!hit) {
            res.dist = float(POM_STEPS) * 0.001;
            #if CRATE_FALLBACK == 1
            res.albedo = textureGrad(gtexture, lastAtlasUV, dUVdx, dUVdy) * vertexColor;
            res.normalSample = textureGrad(normals, lastAtlasUV, dUVdx, dUVdy);
            res.specSample = textureGrad(specular, lastAtlasUV, dUVdx, dUVdy);
            #else
            // Upstream pbr.fsh:80-82 discards on color.a < 0.1 when max-step misses.
            res.albedo = vec4(0.0);
            #endif
        }
        return res;
    }
    #endif

    vec2 baseAtlasUV = toAtlasUV(getAccurateUV(repWorldPos, worldNormal), spriteMin, spriteSize);
    res.albedo = textureGrad(gtexture, baseAtlasUV, dUVdx, dUVdy) * vertexColor;
    res.normalSample = textureGrad(normals, baseAtlasUV, dUVdx, dUVdy);
    res.specSample = textureGrad(specular, baseAtlasUV, dUVdx, dUVdy);
    return res;
}
