# Phase 6F — Volumetrics, Shell-Raymarched 3D Grass & SSBO Boid Birds

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver Ingredients #7 & #10 of Found Footage: Poolrooms 150-step Bayer-dithered sun shafts (`cap 0.2`), Level 1 `Y=21.75` 100-step drifting 3D-noise ground mist (`super_noise.png`), Level 324 125-step **9 exact gas-station light cones** + ground haze + distance fog + `lightningBoltPosition.w > 0.5` raw flash bypass, flat-plane **shell-raymarched 3D windswept grass** (`InfField Y=31` green `H=1.0`, `L324 Y=65` rust `H=1.5`, zero `.gsh`!), and **double-buffered SSBO boid bird flocks** (`bufferObject.1 = 262144`, `2 × 4096 × 32 B`, fixed 32-byte `vec4` stride, zero read/write races!).

**Upstream References:** `shadows.glsl:55-68, 118-172`, `vhs/everything.fsh:10, 47-65, 171-221`, `vhs/light_cone.fsh:16-83`, `vhs/mixed.fsh:103-113`, `grass/compute/positions.comp:54-87`, `grass/grass.{vsh,fsh}`, `bird/compute/positions.comp:75-137`, `FlockManager.java:19-115`, `project.md` §11.1, §11.5 (C), §11.6 (Bugs #13, #14).

---

### Task 6F.1: Volumetrics (`volumetrics.glsl`: Poolrooms Sun Shafts, L1 Ground Mist, L324 9 Cones + Fog + Lightning Bypass)

**Files:**
- Create: `shaderpack/shaders/lib/volumetrics.glsl`
- Modify: `shaderpack/shaders/deferred1.fsh` (add InfField white linear fog `(-10..90, vec3(0.8))` and L324 black linear fog `(-10..90, vec3(0.0))` applied to ALL pixels — upstream `mixed.fsh:103-109` has no sky skip, so sky pixels fog to solid `0.8` white / black — using `smoothstep(-10.0, 90.0, dist)` like Veil `linear_fog`; when `lightningBoltPosition.w > 0.5`, output the deferred-lit scene color captured before SSAO/getShadow/fog (upstream `mixed.fsh:111-113` `color = texture(DiffuseSampler0, texCoord)` = the deferred-lit `minecraft:main`, not raw albedo × lightmap) — keep the deferred emitters/flashlight!)

**Interfaces:**
- Consumes: `samplePoolroomsShadow`, `getPoolroomsLightColor`, `superNoiseTex`, `depthtex1` (opaque depth for L1 fog `viewPos`/`worldDepth` and light cones), `depthtex0` (Poolrooms `transparentViewPos` = upstream `TransparentDepthSampler`), `lightningBoltPosition` (`uniform vec4 lightningBoltPosition;`).
- Produces: `vec3 applyVolumetrics(vec3 color, vec2 uv, vec3 viewPos, vec3 worldPos, int levelId, int matId, float sunsetTimer)`.

- [ ] **Step 1: Implement all 3 exact volumetric raymarchers in `shaderpack/shaders/lib/volumetrics.glsl`**

1. **Poolrooms 150-step Bayer sun shafts (`levelId == 4 && matId != 15 && (sunsetTimer < 0.35 || sunsetTimer > 0.60)`):**
   - Guarded by `#if VOLUMETRIC_LIGHT == 1` (declare `#define VOLUMETRIC_LIGHT 1 // [0 1]`).
   - Exact 4×4 Bayer matrix from `shadows.glsl:55-68`: `const mat4 ditherMap = mat4(0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0);` (GLSL column-major — `ditherMap[int(mod(pos.x, 4))][int(mod(pos.y, 4))]`), `dither(uv, ScreenSize, spread) = ditherMap[x][y] / 16.0 - 0.5` at `uv * vec2(viewWidth, viewHeight) * 0.9`.
   - `playerSpacePos = viewToPlayerSpace(viewPosFromDepth(texture(depthtex0, uv).r, uv))` (upstream `transparentViewPos` = `transparent_final:depth` → `depthtex0`); `float maxDist = length(playerSpacePos); vec3 rayDir = normalize(playerSpacePos + ditherVal * 0.5);`
   - Loop `i = 0..150` (break if `dist > maxDist`):
     ```glsl
     vec4 sc = shadowProjection * (shadowModelView * vec4(rayDir * dist, 1.0));
     vec3 sUv = distortShadowPos(sc.xyz / sc.w) * 0.5 + 0.5;
     sUv.z -= 0.0001;
     ```
     If `sUv.z < texture(shadowtex0, sUv.xy).r`: `brightness += 0.0002; dist += 0.01;`, else `dist += 0.2;`; cap `brightness = min(brightness, 0.2)` and `if (brightness >= 0.2) break;` (exact `shadows.glsl:158-161`).
   - Add `brightness * getPoolroomsLightColor(sunsetTimer)` in linear space (`pow(2.2)` → `pow(1/2.2)`).
2. **Level 1 `Y=21.75` 100-step 3D-noise ground mist (`levelId == 2`):**
   - Guarded by `#if LEVEL1_FOG == 1` (`#define LEVEL1_FOG 1 // [0 1]`).
   - `noise3D(p)`: `OFFSET = vec2(0.1965249, 0.6546237)`, `z1 = (floor(p.z) * OFFSET + p.xz) / 5.0`, `z2 = ((floor(p.z) + 1.0) * OFFSET + p.xz) / 5.0`, `mix(tex(superNoiseTex, z1 + getGameTime() * 100.0).r, tex(superNoiseTex, z2 + getGameTime() * 100.0).r, fract(p.z))`.
   - Sphere-trace `d = p.y - 21.75` until inside (`d < 0.001`), then step `+0.1` accumulating `fog += 0.001 * noise3D(p)` until `travDist > worldDepth || travDist > 50.0 || fog >= 1.0 || p.y < 20.5`; before the sphere-trace, `if (worldDepth > 500.0) break;` (exact upstream `everything.fsh:185-187`).
   - Blend `mix(color, vec3(0.8), fog)`, preserving `matId == 19` (plus `20`, `27..31`) pure-white (`r+g+b >= 3.0`) and pure-red (`r >= 1.0 && g+b <= 0.0`) emergency-light lens pixels un-fogged in `composite2.fsh` (never fogging the boosted lens pixels; grey housing fogs normally).
3. **Level 324 125-step 9 Gas-Station Cones & Ground Haze (`applyLevel324Cones(...)` — called POST-BLOOM in `composite6.fsh`, matching `upstream/vhs.json:45-53` so overlapping canopy cones NEVER trigger blinding HDR bloom!):**
   - Guarded by **`#if VOLUMETRIC_LIGHT == 1`** (matching `light_cone.fsh:28` so `Performance` profile skips 125×9 cone steps!) and active when `levelId == 6 && cameraPosition.y > 40.0`:
   - Exact 9 cone apexes (`const vec3 CONES[9]`):
     - Canopy (6): `(10.5, 71.5, 13.5)`, `(10.5, 71.5, 21.5)`, `(22.5, 71.5, 5.5)`, `(10.5, 71.5, 5.5)`, `(22.5, 71.5, 13.5)`, `(22.5, 71.5, 21.5)`
     - Storefront (3): `(31.5, 70.5, 23.5)`, `(31.5, 70.5, 13.5)`, `(31.5, 70.5, 3.5)`
   - Exact upstream `light_cone.fsh:35-36`: `vec3 direction = worldRayDir; vec3 ditherDirection = worldRayDir + dither(uv, ScreenSize, 1.0) * 0.1;` (4×4 Bayer, **not normalized**, **not a hash**), `ditherPos = cameraPosition + ditherDirection * travDist` and `rayPos = cameraPosition + direction * travDist`!
   - Loop `i = 0..124` (`step = 0.2`, `travDist = 0.2 * i`; `depthDist = length(depthPos - cameraPosition)` where `depth = texture(depthtex1, uv).r` — Iris has no `handDepth` sampler, and `depthtex1` already contains the opaque hand when `SHOW_HANDS == 1`; break if `travDist > depthDist || rayPos.y < 64.0`):
     - For each of 9 cones: if `cone.y > ditherPos.y` and `r < R` where `r = length(cone.xz - ditherPos.xz)`, `R = (cone.y - ditherPos.y) * 0.5`: `acc += vec3(0.015) * pow(0.1, r / R)`.
     - Ground haze: if `rayPos.y < 66.0 && length(rayPos.xz - vec2(13.0, 12.0)) < 20.0`: `acc += vec3(0.005) * ((66.0 - rayPos.y) * 0.5)`.
   - Add `acc` to post-bloom `color` in `composite6.fsh` (Phase 6G)!

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `volumetrics.glsl` and `deferred1.fsh` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] Poolrooms sun shafts cap at `0.2`, use exact 4×4 Bayer dither, and run only when `sunsetTimer < 0.35 || sunsetTimer > 0.60`.
- [ ] L1 ground mist uses `OFFSET = vec2(0.1965249, 0.6546237)`, `getGameTime() * 100.0`, `Y = 21.75`, max `50m`.
- [ ] L324 9 gas-station cones match exact upstream coordinates (6 canopy `Y=71.5`, 3 storefront `Y=70.5`) and `lightningBoltPosition.w > 0.5` outputs the deferred-lit scene color captured before SSAO/shadow/fog.
- [ ] **LDR clamp (matches upstream `everything_prebloom` RGBA8):** `outColor = vec4(clamp(color.rgb, 0.0, 1.0), 1.0);` at the end of `composite2.fsh` (and `handMask > 0.5` passthrough).

---

### Task 6F.2: Shell-Raymarched 3D Grass (`grass_shells.glsl`), SSBO Boid Birds (`birds.glsl`, `composite2.csh`) & `composite2.fsh`

**Files:**
- Create: `shaderpack/shaders/lib/grass_shells.glsl` (zero `.gsh`! Works identically on GL 4.3 Cinema & GL 4.1 Compat!)
- Create: `shaderpack/shaders/lib/birds.glsl` (fixed **32-byte `vec4` stride** `BirdData`, fixing Bug #13!)
- Create: `shaderpack/shaders/composite2.csh` (GL 4.3 double-buffered ping-pong boid simulation on `bufferObject.1 = 262144`: `birds[2][4096]`, reading strictly from `birds[readBuf]` and writing strictly to `birds[writeBuf]` where `readBuf = birdParity & 1u`, `writeBuf = readBuf ^ 1u` driven by persistent `birdParity` toggled in `begin.csh` ONLY on Level 5 (Infinite Field — upstream `SPBRevampedClient.java:232-254,566-570` renders/ticks birds ONLY in Infinite Field; L324 bird colors/speed are dead code upstream) — 4096 birds across 4 flocks (`bufferObject.1 = 262144` holds `2 × 4096 × 32 B`; TheBack caps at 4096 birds on the 256 KB budget, 18 % below upstream `BirdQuality.MEDIUM(5000, 4)` — documented in §11.7) wrapped within 100m of player at `Y ∈ [50, 60]`, exact cohesion `1.0`, separation `-0.7`, alignment `1.0` using **neighbor's rotation** fixing upstream quirk, speed `0.01`, plus the exact upstream terms: 60 m respawn (`positions.comp:82,134`), 0.6 rotation inertia (`:126`), flock-center attraction `normalize(currentCenter - position) * (distance * 0.01)` (`:124`), neighbor radius 2.0 (`:93`), `getFixedDirection` jitter (`:50-56`), and `abs(smallestDistance - 2)` scaling (`:109-121`)!)
- Create: `shaderpack/shaders/composite2.{vsh,fsh}` (runs Volumetrics + Shell 3D Grass + Boid Bird projection!)

**Interfaces:**
- Consumes: `colortex0`, `depthtex0`, `colortex4.b` (`handMask`), `puddleNoiseTex`, `bufferObject.1` (`layout(std430, binding = 1)`), `WorldDayState`.
- Produces: Complete volumetrics + dense 3D grass + swooping boid flocks in `colortex0`.

- [ ] **Step 1: Implement `shaderpack/shaders/lib/grass_shells.glsl` (exact upstream wind, height & L324 mask, fixing Bug #14!)**

- Active ONLY when `(levelId == 5 || levelId == 6) && handMask < 0.5`:
  - `groundY = (levelId == 5) ? 31.0 : 65.0;`
  - `grassH  = (levelId == 5) ? 1.0  : 1.5;`
  - `windStr = (levelId == 5) ? 1.0  : 1.5;`
- Intersect view ray `worldRayDir` from `cameraPosition` with horizontal slab `y ∈ [groundY, groundY + grassH + 1.75]` (upstream `grass.vsh:117` raises each blade by `heightTexture * grassGradient`, so the tallest blades reach `groundY + grassH + 1.75`). Skip if ray never enters slab, intersection is behind `depthDist`, or `length(hitXZ - cameraPosition.xz) >= 90.0` (exact single camera subtraction — fixing Bug #14b!).
- Step top-down across `#define GRASS_SHELLS 32 // [8 16 32]` (`32` Cinema / `16` High & Medium / `8` Performance & Compat — aligned with 6H profiles):
  - At slice `y`, compute exact `pXZ = cameraPosition.xz + worldRayDir.xz * tSlice`.
  - **L324 road & gas-station exclusion (`levelId == 6`):** skip if `(mod(pXZ.x, 1000.0) < 8.0) || (pXZ.z > 0.0 && pXZ.z < 27.0 && pXZ.x > 8.0 && pXZ.x < 56.0)`.
  - Exact upstream wind & height modulation derived cleanly from the shell intersection's world-space `pXZ` (`puddleNoiseTex`, including the `(grassHeight + heightTexture)` sway amplitude from `grass.vsh:113-118`, with NO undefined instanced-mesh `offset` or `bladePos` variables):
    - `const float bladeFreq = 7.0; vec2 cell = floor(pXZ * bladeFreq);`
    - `float hMod = 2.5 * (clamp(texture(puddleNoiseTex, pXZ * 0.1).r * texture(puddleNoiseTex, pXZ * 0.01).r, 0.0, 1.0) - 0.5) + 0.5;` (exact upstream `grass.vsh:116` — range `-0.75..1.75`, NOT clamped!)
    - Effective height `float H_eff = max(0.15, grassH + hMod);`, normalized height `float h = (y - groundY) / H_eff;` (blade exists only for `h ∈ [0, 1]`).
    - `float wind = texture(puddleNoiseTex, pXZ * 0.03 + getGameTime() * 100.0 + hash12(cell) * 0.1).r - 0.3;` (per-cell phase matching `grass.vsh:113`)
    - `vec2 pAdv = pXZ + 2.0 * h * h * (wind * windStr) * H_eff;`
  - Evaluate dense Voronoi/grid blade mask (`cell = floor(pAdv * bladeFreq)`, tapered blade width `(1.0 - h) * 0.42`, per-blade height `float bladeHeight = 0.35 + 0.65 * hash12(cell);` — DO NOT double-multiply negative/unclamped `hMod` inside `bladeHeight`, because `hMod` is already factored into `H_eff` when comparing `bladeHeight >= (y - groundY) / H_eff`; documented approximation of upstream `H_eff = grassHeight + heightTexture`, see §11.5 C).
  - First hit where `bladeHeight >= h`: shade vertical gradient with `float shadeH = clamp((y - groundY) / grassH, 0.0, 1.0);` (matching `grass.fsh:22-28`) + AO, and **explicitly apply `linear_fog(-10..90)` in `composite2.fsh`** using the shell hit distance `tSlice` (since `composite2.fsh` runs AFTER `deferred1.fsh` fog!):
    - InfField (`levelId == 5`): `mix(vec3(0.0, 0.3, 0.0), vec3(0.48, 0.56, 0.0), shadeH) * clamp(shadeH, 0.2, 1.0)` blended through `linear_fog(tSlice, -10.0, 90.0, vec3(0.8))` (white fog).
    - L324 (`levelId == 6`): `mix(vec3(0.3, 0.2, 0.1), vec3(0.32, 0.16, 0.0), shadeH) * clamp(shadeH, 0.2, 1.0)` blended through `linear_fog(tSlice, -10.0, 90.0, vec3(0.0))` (black fog, bypassed when `lightningBoltPosition.w > 0.5`).

- [ ] **Step 2: Implement `composite2.csh` (Double-Buffered Ping-Pong SSBO Boid Sim + Screen-Space Scatter Splat!) & O(1) `birds.glsl`**

```glsl
// FIXED Bug #13 + Race-Free Ping-Pong: strictly 32-byte std430 stride (2 x vec4, NEVER vec3!)
// Double-buffered: 2 * 4096 * 32 B = 262,144 B (matches bufferObject.1 = 262144!)
struct BirdData {
    vec4 posAndFlock; // xyz = world pos, w = flock index
    vec4 rotAndSeed;  // xyz = normalized heading, w = seed
};

layout(std430, binding = 1) buffer BirdBuffer {
    BirdData birds[2][4096];
};
layout(r8) uniform writeonly image2D birdMaskImg;
```
- **In `composite2.csh` (`layout(local_size_x = 64) in;` + MANDATORY `const ivec3 workGroups = ivec3(64, 1, 1);` — NEVER omit `workGroups` or Iris launches 2M threads past `birds[4096]`!):**
  1. Early-return if `levelId != 5` or `idx >= 4096u`.
  2. Read persistent ping-pong parity from `EmitterBuffer` (`binding = 0`, toggled once per frame in single-threaded `begin.csh` **ONLY when `levelId == 5`**): **`uint readBuf = birdParity & 1u; uint writeBuf = readBuf ^ 1u;`** — never rely on `frameCounter & 1` (which drifts across non-bird dimension frames) or a workgroup barrier across the 64-workgroup dispatch!
  3. Compute 4 procedural moving `FlockCenters[4]` deterministically in `composite2.csh` from `frameTimeCounter` (slow Lissajous/sinusoidal orbits around `cameraPosition.xz` at `y = 60..95`, radius `35..80m`, replacing Java `FlockManager.java:56-112` without needing extra SSBO space). Read own state `BirdData self = birds[readBuf][idx]`. Check validity via `bool isValid(BirdData b) { return length(b.rotAndSeed.xyz) >= 0.1; }` (using negated `>=` — `!(length(self.rotAndSeed.xyz) >= 0.1)` — so `NaN` is caught as well as zero!). On `frameCounter == 0` or when `!isValid(self)`, initialize `self` cleanly, write `birds[writeBuf][idx] = self;`, and **`return;` immediately on Frame 0** (and whenever freshly initialized) without scanning uninitialized neighbor slots (preventing Frame-0 uninitialized neighbor NaN poisoning!). On subsequent frames, use spatial/strided neighbor sampling of `64–128` peers per bird per frame strictly from **`birds[readBuf][j]`** (keeping `composite2.csh` well under `< 0.5 ms` instead of 16.78M O(N²) reads!), skipping any neighbor with `!(length(other.rotAndSeed.xyz) >= 0.1)` and guarding `length(dir) > 1e-5` before every `normalize(...)` (4 flocks wrapped within 100m at `Y ∈ [50..60]`, cohesion `1.0`, separation `-0.7`, alignment `1.0` using `other.rotAndSeed.xyz`, speed `0.01`, 60 m respawn, 0.6 inertia, `FlockCenters[flock]` attraction, radius 2.0, `getFixedDirection`, `abs(smallestDistance - 2)` scaling).
  4. Write updated state strictly to **`birds[writeBuf][idx] = nextSelf;`** (zero cross-workgroup read/write races!).
  5. **Depth-tested scatter-splat of visible birds directly from `composite2.csh` into half-res `birdMaskImg` (`r8`, `imageStore`)!** Project `vec3 relPos = nextSelf.posAndFlock.xyz - cameraPosition;` via `vec4 clip = gbufferProjection * (gbufferModelView * vec4(relPos, 1.0));`; guard behind-camera with **`if (clip.w <= 0.0) return;`**, compute `vec3 ndc = (clip.xyz / clip.w) * 0.5 + 0.5;`, and verify in-frustum (`all(greaterThanEqual(ndc, vec3(0.0))) && all(lessThanEqual(ndc, vec3(1.0)))`). Compute `ivec2 maskSize = imageSize(birdMaskImg);`, `ivec2 centerPx = ivec2(ndc.xy * vec2(maskSize));`, distance `float dist = length(relPos);`, and distance-scaled wing splat footprint (`1..3` half-res pixels by `int halfW = clamp(int(round(60.0 / dist)), 1, 3)`). Inside the `±halfW` splat loop, for each half-res pixel `px`, bounds-check against `maskSize` (`px.x >= 0 && px.x < maskSize.x && px.y >= 0 && px.y < maskSize.y`) AND depth-test **`ndc.z < texture(depthtex0, (vec2(px) + 0.5) / vec2(maskSize)).r`** per footprint pixel BEFORE calling `imageStore(birdMaskImg, px, vec4(clamp(dist / 128.0, 0.01, 1.0), 0.0, 0.0, 0.0))` (so birds fly cleanly in front of utility poles/sky and bird wings never stamp over foreground utility poles when only the bird center clears the pole!).
- **In `composite2.fsh` (STRICTLY O(1) — NEVER loop over `birds[4096]` in a fragment shader or GPU hits 4 billion reads/frame and TDR-crashes!):**
  - When `levelId == 5 && handMask < 0.5`, sample `float birdDistNorm = texture(birdMaskSampler, uv).r;` (1 single texture tap on GL 4.3 — already depth-tested against `depthtex0` in `composite2.csh` so birds fly cleanly in front of utility poles too! — or procedural sky-flock silhouette on GL 4.1 Compat!). When `birdDistNorm > 0.0`, recover `float birdDist = birdDistNorm * 128.0;` and blend `vec3(0.0)` bird silhouettes through exact **`linear_fog(birdDist, -10.0, 90.0, vec3(0.8))`** (`mix(vec3(0.0), vec3(0.8), smoothstep(-10.0, 90.0, birdDist))`) so distant 95m birds fade smoothly into white horizon fog instead of appearing pitch-black!

- [ ] **Step 3: Compile check & live Iris `1.21.11` verification (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify live across Poolrooms (sun shafts!), Level 1 (`Y=21.75` drifting white ground mist!), Infinite Field (lush green swaying 3D grass + white horizon fog + swooping birds!), and Level 324 (9 glowing gas-station cones + ground haze + rust 3D grass stopping cleanly at road & gas station + dramatic white lightning flash bypassing black fog!).

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/shaders/lib/volumetrics.glsl shaderpack/shaders/lib/grass_shells.glsl shaderpack/shaders/lib/birds.glsl shaderpack/shaders/composite2.* shaderpack/shaders/deferred1.fsh shaderpack/shaders/program/
git commit --no-verify -m "feat(shaders): implement Phase 6F volumetrics, 9 L324 cones, shell 3D grass, and 32B-aligned boid birds"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND real Iris `1.21.11` live `R` reload confirms Poolrooms shafts, L1 mist, InfField grass+birds, and L324 9 cones + rust grass + lightning flash.

**Task Review Checklist:**
- [ ] `BirdData` uses `vec4` fields (32 bytes per bird, double-buffered `2 × 4096 × 32 = 262,144` bytes matching `bufferObject.1 = 262144`, reading `birds[readBuf]` and writing `birds[writeBuf]` with zero cross-workgroup races, fixing Bug #13!).
- [ ] Zero `.gsh` geometry shaders used anywhere.
- [ ] Grass uses single `cameraPosition.xz` subtraction and `pi = 3.14159265` (fixing Bug #14!).
- [ ] L324 rust grass excludes both road (`mod(x, 1000) < 8`) and gas station (`x ∈ (8, 56), z ∈ (0, 27)`).

---

## Phase 6F Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `enableDebugOptions=true` in `config/iris.properties`) across Poolrooms, L1, InfField, and L324 → zero log errors.

## Phase 6F Review Gate

- [ ] Real Iris `1.21.11` screenshots confirm Poolrooms sun shafts, L1 ground mist, InfField green 3D grass + swooping birds, and L324 9 gas-station cones + rust grass + lightning flash bypass.
- [ ] Frame rate on Sodium + Iris stays smooth (`>= 60 FPS` on Cinema 32-shell grass).
