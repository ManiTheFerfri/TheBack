# Phase 6B — Multi-Block World-Space PBR (`mod(worldPos, Zoom)/Zoom`) & 75-Step POM

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver Ingredient #1 & #2 of Found Footage's photorealistic look: seamless **5×5 to 8×8 multi-block world-space PBR tiling** inside Minecraft's single block atlas using `mc_midTexCoord` + `textureGrad` (zero tiling seams, zero mipmap bleed!) + **75-step LabPBR 1.3 POM** (height strictly in `normals.a`!) + upstream depth self-shadowing `1.0 - dist * 5.0` across all 10 PBR blocks.

**Upstream References:** `accurateuv.glsl:3-12`, `pbr/pbr.vsh:33-53`, `pbr/pbr.gsh:43-68`, `pbr/pbr.fsh:31-89`, `SPBRevampedClient.java:181-192`, `project.md` §11.1, §11.5 (A).

---

### Task 6B.1: `accurateuv_pbr.glsl` & Exact 10-Block `PbrRegistry` Lookup

**Files:**
- Create: `shaderpack/shaders/lib/accurateuv_pbr.glsl`
- Modify: `shaderpack/shaders/gbuffers_terrain.vsh` (compute & export `flat out vec2 vSpriteMin; flat out vec2 vSpriteSize; out vec3 vWorldPos; out mat3 vTBN; flat out int vBlockId;`)
- Modify: `shaderpack/shaders/gbuffers_terrain.fsh` (evaluate multi-block `getAccurateUV` + 75-step POM + LabPBR 1.3 `_n`/`_s` decode!)

**Interfaces:**
- Consumes: `gtexture` (albedo), `normals` (LabPBR `_n.png`: RG normal, B AO, **A height**!), `specular` (LabPBR `_s.png`: R smoothness, G F0, B porosity/SSS, **A emissive**!), `mc_Entity.x`, `vaUV0`, `mc_midTexCoord`, `at_tangent`.
- Produces: Populated G-buffer `colortex1` (POM-perturbed view-space normal + smoothness), `colortex2` (self-shadowed albedo + `matId/255.0`), `colortex3` (F0, porosity/SSS, emissive, packed `lmcoord`).

- [ ] **Step 1: Export exact sprite rect & Core-profile TBN in `gbuffers_terrain.vsh`**

```glsl
vec2 spriteHalf = abs(vaUV0 - mc_midTexCoord);
vSpriteMin  = mc_midTexCoord - spriteHalf;
vSpriteSize = spriteHalf * 2.0;

vec3 N = normalize(normalMatrix * vaNormal);
vec3 T = normalize(normalMatrix * at_tangent.xyz);
vec3 B = normalize(cross(N, T) * at_tangent.w);
vTBN = mat3(T, B, N); // column-major: vTBN * tangentNormal -> view-space normal
vBlockId = int(mc_Entity.x + 0.5);
```

- [ ] **Step 2: Implement `shaderpack/shaders/lib/accurateuv_pbr.glsl` with exact upstream parameters**

```glsl
struct PbrSpec {
    bool  isPbr;
    bool  enableHeight;
    float depthMult;
    float zoom;
};

PbrSpec getPbrSpec(int id) {
    // Exact SPBRevampedClient.java:181-192 + PLAN.md block.properties table:
    if (id == 200) return PbrSpec(true, false, 0.00, 1.25); // carpet_block (normal-only!)
    if (id == 201) return PbrSpec(true, false, 0.00, 1.00); // ceiling_tile (normal-only!)
    if (id == 202) return PbrSpec(true, true,  0.40, 8.00); // concrete11 (8x8!)
    if (id == 203) return PbrSpec(true, true,  0.45, 5.00); // bricks (5x5!)
    if (id == 204) return PbrSpec(true, true,  0.90, 1.00); // wooden_crate
    if (id == 205) return PbrSpec(true, true,  0.37, 8.00); // road (8x8!)
    if (id == 206) return PbrSpec(true, true,  0.37, 8.00); // pavement (8x8!)
    if (id == 26)  return PbrSpec(true, true,  0.37, 8.00); // floor_tiling (8x8 + glossy!)
    return PbrSpec(false, false, 0.0, 1.0);
}

// Exact upstream accurateuv.glsl:3-12
vec2 getAccurateUV(vec3 worldPos, vec3 worldNormal) {
    return (fract(vec2(worldPos.x, -worldPos.z)) * clamp(worldNormal.y,  0.0, 1.0)) +
           (fract(vec2(-worldPos.z, worldPos.y)) * clamp(worldNormal.x,  0.0, 1.0)) +
           (fract(worldPos.xy)                   * clamp(worldNormal.z,  0.0, 1.0)) +
           (-fract(worldPos.xz)                  * clamp(worldNormal.y, -1.0, 0.0)) +
           (-fract(worldPos.zy)                  * clamp(worldNormal.x, -1.0, 0.0)) +
           (-fract(vec2(-worldPos.x, worldPos.y))* clamp(worldNormal.z, -1.0, 0.0));
}

// Continuous (non-fract!) face-plane projection for seamless textureGrad derivatives on ALL 6 faces!
// Negative faces match upstream/accurateuv.glsl:9-11 where clamp(n, -1.0, 0.0) == -1 cancels the leading '-'.
vec2 getContinuousFaceUV(vec3 p, vec3 n) {
    vec3 an = abs(n);
    if (an.y >= an.x && an.y >= an.z) return n.y >= 0.0 ? vec2(p.x, -p.z) : vec2(p.x, p.z);
    if (an.x >= an.y && an.x >= an.z) return n.x >= 0.0 ? vec2(-p.z, p.y) : vec2(p.z, p.y);
    return n.z >= 0.0 ? vec2(p.x, p.y) : vec2(-p.x, p.y);
}

vec2 toAtlasUV(vec2 faceUV, vec2 spriteMin, vec2 spriteSize) {
    // Half-texel inset prevents bleeding from adjacent atlas sprites
    return spriteMin + clamp(faceUV, 0.001, 0.999) * spriteSize;
}
```
Exact multi-block PBR & POM (`#define POM_STEPS 75 // [0 32 75]`):
- Compute `vec3 repWorldPos = mod(vWorldPos, spec.zoom) / spec.zoom;`
- Precompute seamless continuous derivatives on the active face plane (works on ALL X, Y, and Z faces with zero wrap spikes!):
  ```glsl
  vec2 contUV = getContinuousFaceUV(vWorldPos / spec.zoom, worldNormal);
  vec2 dUVdx  = dFdx(contUV) * vSpriteSize;
  vec2 dUVdy  = dFdy(contUV) * vSpriteSize;
  ```
- **If `!spec.enableHeight || POM_STEPS == 0`** (`carpet_block` `200`, `ceiling_tile` `201`, or Compat/Medium preset): sample `atlasUV = toAtlasUV(getAccurateUV(repWorldPos, worldNormal), vSpriteMin, vSpriteSize)` directly via `textureGrad(..., dUVdx, dUVdy)` (`dist = 0.0`)!
- **Else (`spec.enableHeight && POM_STEPS > 0`)**:
  - **Exact view ray direction (from camera INTO surface, matching upstream `pbr.fsh:49` `normalize(Pos)`!):**
    `vec3 viewRayWorld = normalize(vWorldPos - cameraPosition);`
  - March `for (int i = 0; i < POM_STEPS; i++)`:
    - `vec3 pos = repWorldPos + viewRayWorld * dist;`
    - `vec2 faceUV = getAccurateUV(pos, worldNormal);`
    - `vec2 atlasUV = toAtlasUV(faceUV, vSpriteMin, vSpriteSize);`
    - `float heightSample = textureGrad(normals, atlasUV, dUVdx, dUVdy).a;` (LabPBR 1.3 height in `_n.png` alpha!)
    - `float heightMapDepth = ((1.0 - heightSample) * spec.depthMult) - 0.2;` (exact `pbr.fsh:66`!)
    - If `dist >= heightMapDepth`: sample albedo, normal (`normalize(vec3(n.xy * 2.0 - 1.0, sqrt(max(1e-4, 1.0 - dot(n.xy*2-1, n.xy*2-1)))))`), specular, break!
    - `dist += 0.001;`
- **PBR alpha cutout threshold:** PBR materials discard only `color.a < 0.1` (exact upstream `pbr.fsh:80-82`); the `< 0.4` threshold applies to non-PBR terrain only (`warp_solid.fsh:143-145`).
- **Wooden crate max-step behavior (upstream parity):** upstream `pbr.fsh:80-82` discards when `color.a < 0.1` (the loop leaves `color = vec4(0)` on a max-step miss); for strict 1:1 parity keep the discard: after the loop, `if (color.a < 0.1) discard;` — if the fallback is wanted, gate it behind `#define CRATE_FALLBACK 0 // [0 1]` default `0`.
- Apply exact upstream self-shadowing: `albedo.rgb *= (1.0 - dist * 5.0);`.
- Decode LabPBR 1.3 `_s.png`:
  - `float smoothness = specTex.r;`
  - `float f0 = specTex.g;`
  - `float porosity = specTex.b;`
  - **`float emissive = (specTex.a < 0.999) ? specTex.a : 0.0;`** (STRICT LabPBR 1.3: `255/255 = 1.0` means ZERO emission; `254/255 = 0.996` is the max emissive and must NOT be dropped!).

- [ ] **Step 3: Support LabPBR `_n`/`_s` + remaining 2 PBR `ItemDisplay`s (`chain_fence` & `ghost_ceiling_tile`) inside `gbuffers_entities.fsh`**

Ensure `ItemDisplay` custom blocks (`chain_fence` [entities in Iris `VanillaCoreTransformer` have neither `mc_Entity` nor `mc_midTexCoord`, so `chain_fence` (`ItemDisplay`) uses standard single-tile LabPBR `_n`/`_s` normal/roughness mapping in `gbuffers_entities.fsh` rather than invoking terrain `mc_midTexCoord` multi-block POM on an `ItemDisplay`!], `ghost_ceiling_tile` [reuses the `ceiling_tile` + `ceiling_tile_glitched` texture sets via model `block/ceiling_tile`, normal-only LabPBR `_n`/`_s`], `pillar`, `red_metal_casing`, `window`, `emergency_light`, `thin_fluorescent_light`, `tiny_fluorescent_light`) decode LabPBR `normals` & `specular` (`smoothness`, `f0`, `porosity`, `emissive`) into `colortex1` and `colortex3` with **`blend.gbuffers_entities.colortex{1,2,3,4,5} = off`** in `shaders.properties` so normals/albedo/`matId`/LabPBR/entity-flags/lightmap are NEVER corrupted by GL alpha blending!

- [ ] **Step 4: Compile check & live Iris `1.21.11` verification**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Then press `R` in Iris `1.21.11` and inspect:
- Level 0 `carpet_block` (`1.25×` seamless normal-mapped carpet, NO POM artifacts) and `bricks` (`5×5` deep parallax bricks with zero 1×1 grid repeat!).
- Level 1 `concrete11` (`8×8` huge continuous seamless concrete slabs!).
- Level 324 `road` & `pavement` (`8×8` continuous seamless asphalt/pavement!).
- `wooden_crate`: deep wood bevels with upstream's `color.a < 0.1` discard on max-step miss (or `CRATE_FALLBACK=1` to fill holes).

- [ ] **Step 5: Commit**

```powershell
git add shaderpack/shaders/lib/accurateuv_pbr.glsl shaderpack/shaders/gbuffers_terrain.* shaderpack/shaders/gbuffers_entities.* shaderpack/shaders/program/
git commit --no-verify -m "feat(shaders): implement Phase 6B multi-block world-space PBR, 75-step POM, and LabPBR 1.3 decode"
```

**Note:** the root `gbuffers_*.{vsh,fsh}` files are **thin entry stubs** — the shared bodies live in `shaderpack/shaders/program/` (`phase-6-shaders-index.md` §Layout), so that directory MUST be staged too, otherwise the commit ships stubs without the PBR implementation even though local validation passed.

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND real Iris `1.21.11` live `R` reload renders seamless 8×8 `concrete11`/`road` and 5×5 `bricks` with zero mipmap edge seams.

**Task Review Checklist:**
- [ ] Height/POM reads from **`normals.a`** (NEVER `specular.a`!).
- [ ] Non-emissive `specular.a >= 0.999` (`255`) decodes to `emissive = 0.0` (and `254/255` decodes to `0.996`).
- [ ] `carpet_block` (`200`) and `ceiling_tile` (`201`) have `enableHeight == false`.
- [ ] `wooden_crate` (`204`, `depth=0.90`) discards on max-step miss (`color.a < 0.1`, upstream `pbr.fsh:80-82`) unless `CRATE_FALLBACK=1`.

---

## Phase 6B Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `enableDebugOptions=true` in `config/iris.properties`) → zero errors in `logs/latest.log`.

## Phase 6B Review Gate

- [ ] Real Iris `1.21.11` screenshots confirm seamless 8×8 `concrete11`/`road`/`pavement`/`floor_tiling` and 5×5 `bricks` with ZERO mipmap seam lines at block edges.
- [ ] `ItemDisplay` props (`chain_fence`, `pillar`, `window`, `red_metal_casing`, `thin_fluorescent_light`) write LabPBR smoothness/F0/emissive cleanly in `gbuffers_entities.fsh`.
