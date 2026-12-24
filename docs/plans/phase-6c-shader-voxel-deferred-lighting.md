# Phase 6C — 3D Voxelization, SSBO Emitters, Deferred Point/Area Lights & Dual-Cone Flashlight

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver Ingredients #3 & #4 of Found Footage's look: real-time **`128×64×128` 3D voxel occupancy grid (`voxelImg`)** + **`bufferObject.0` SSBO harvesting up to 256 active emitters** (including voxelized `minecraft:light` blocks!), **exact Veil `point.fsh` & Half-Lambert `area.fsh` lighting** with exact per-level HDR colors, **fixed 3D DDA voxel shadows** (positive `rayLengths` + `<=` tie-break + 48-step loop cap!), and the **dual-cone slerped flashlight** (`d=25`, wide + `14.32°` core) with optional GGX + screen-space contact shadows (`FLASHLIGHT_ENHANCEMENTS 0` default)!

**Upstream References:** `point.fsh:35-97`, `area.fsh:35-137`, `FlashlightRenderer.java:36-76`, `ClientWrapper.java:390-698`, `CeilingLightBlockEntity.java:46-60`, `common.glsl:79-146` (Bug #4 fixed!), `project.md` §11.1, §11.4, §11.5 (B), §11.6 (Bugs #2–#5).

---

### Task 6C.1: `begin.csh`, `shadow.vsh` Voxelization + SSBO Emitter Harvesting, and `shadowcomp.csh`

**Files:**
- Create: `shaderpack/shaders/lib/voxel_lights.glsl` (shared SSBO 0 `std430` layout + `voxelImg` bit-packing helpers)
- Create: `shaderpack/shaders/begin.csh` (resets `emitterCount = 0u` and `shadowPassRan = 0u` every frame before `shadow` pass!)
- Create: `shaderpack/shaders/shadow.vsh` & `shaderpack/shaders/shadow.fsh` (GL 4.3 voxelization + emitter harvesting via `imageAtomicOr` dedup + L0 `vWorldPos.y >= 25.0` ceiling clip)
- Create: `shaderpack/shaders/shadowcomp.csh` (sets `shadowPassRan = 1u` unconditionally, clamps `emitterCount <= 256u`, precomputes Emergency Light `400°/s` rotation vectors)

**Interfaces:**
- Consumes: `image.voxelImg` (**`layout(r32ui) uniform uimage3D voxelImg;`** — STRICT GLSL 4.30 §8.12 rule: `imageAtomicOr` ONLY accepts 32-bit `r32ui`/`r32i`, NEVER `r16ui`!), `bufferObject.0` (`layout(std430, binding = 0) buffer EmitterBuffer`), `mc_Entity`, `at_midBlock`, `renderStage`, `voxelizeLightBlocks = true`, `shadow.culling = reversed`, `worldDay` (`levelId`).
- Produces: Populated `voxelImg` (`bit 0 = solid blocker`, `bit 15 = emitter already harvested`) and `EmitterBuffer` (up to `256` active emitters with exact **floor-relative** pos, effective HDR RGB, radius, type, facing, plus persistent `laggedFlashlightDir`!).

- [ ] **Step 1: Define exact `std430`-aligned `Emitter` struct (`48 bytes` = 3× `vec4`) + persistent `laggedFlashlightDir` in `voxel_lights.glsl`**

```glsl
struct Emitter {
    vec4 posAndRadius;    // xyz = worldPos RELATIVE TO floor(cameraPosition)!, w = radius
    vec4 colorAndType;    // rgb = effective linear HDR color, w = type (0=Point, 1=AreaDown, 2=EmergencyRed, 3=RemoteFlashlight)
    vec4 dirAndAngle;     // xyz = mount/cone direction (red emergency: shadow.vsh writes (float(id), phase, 0.0, 0.72824); shadowcomp.csh overwrites .xyz with rotated world-space cone axis), w = halfAngle rad
};

layout(std430, binding = 0) buffer EmitterBuffer {
    uint emitterCount;
    uint birdParity;          // Persistent ping-pong parity toggled in begin.csh ONLY on Level 5 (Infinite Field)!
    float emergencyAngle;     // monotonic 400 deg/s accumulator (begin.csh: += frameTime * 6.981317)
    uint shadowPassRan;       // Reset to 0u in begin.csh; set to 1u unconditionally in shadowcomp.csh (and/or shadow.vsh)
    vec4 laggedFlashlightDir; // xyz = persistent exponential-slerped flashlight world dir, w = initialized flag (1.0)
    Emitter emitters[256];
};
```
*(32 + 256 × 48 = 12,320 bytes — fits cleanly inside `bufferObject.0 = 16384`!)*

- [ ] **Step 2: Implement `begin.csh`, `shadow.vsh`, and `shadowcomp.csh`**

1. **`begin.csh` (`layout(local_size_x = 1) in;` + MANDATORY `const ivec3 workGroups = ivec3(1, 1, 1);`!):**
   - Resets `emitterCount = 0u;` and `shadowPassRan = 0u;` every frame before `shadow.vsh` runs and accumulates `emergencyAngle += frameTime * 6.981317;` (400°/s in radians, monotonic — never wraps like `frameTimeCounter`).
   - Toggles `birdParity` **ONLY when `levelId == 5`**: `if (levelId == 5) { birdParity ^= 1u; }` — upstream renders/ticks birds ONLY in Infinite Field (`SPBRevampedClient.java:232-254,566-570`; L324 bird colors/speed are dead code), and this guarantees Phase 6F's double-buffered `composite2.csh` ALWAYS reads the last-written bird buffer even after returning from an even/odd number of frames in another dimension!
   - Updates persistent `laggedFlashlightDir` cleanly using `vec3 camFwd = normalize((gbufferModelViewInverse * vec4(0.0, 0.0, -1.0, 0.0)).xyz);`:
     ```glsl
     if (laggedFlashlightDir.w < 0.5) {
         laggedFlashlightDir = vec4(camFwd, 1.0);
     } else {
         float alpha = clamp(0.7 * max(frameTime, 0.0001) * 20.0, 0.0, 1.0); // upstream FlashlightRenderer: 0.7f * getLastFrameDuration() (ticks); spectator snap (alpha = 1.0) is unreachable in Backrooms (spectator only during cutscenes, excluded by !ws.isCutscene)
         laggedFlashlightDir.xyz = normalize(mix(laggedFlashlightDir.xyz, camFwd, alpha));
     }
     ```
   - **Hard dependency:** Iris only runs the shadow pass when `shadowDistance > 0` and `shadowTerrain = true` (`ShadowRenderer.java:381-383,503`). Because voxelization + emitter harvesting live in `shadow.vsh`, disabling shadows disables all deferred emitters. Guard: (a) document "Shadows must stay enabled (distance ≥ 1, shadowTerrain = true)" in the pack README/settings; (b) in `deferred1.fsh`, fall back to `colortex5.rgb` (Compat GL 4.1 lightmap path) ONLY when **`shadowPassRan == 0u`** — NEVER when `emitterCount == 0u` (which would erroneously illuminate Level 0/1 Blackouts and L324 outdoors where `emitterCount` is legitimately `0u`!).
2. **`shadow.vsh`** (includes `/lib/consts.glsl`; **`shadow.fsh`** declares **`const float voxelDistance = 64.0;`** paired with `shadow.culling = reversed`, guarded by `#ifdef GL43_CINEMA`, **`if (gl_VertexID % 4 == 0 && (renderStage == MC_RENDER_STAGE_TERRAIN_SOLID — Iris sets only TERRAIN_SOLID for terrain in the shadow pass, ShadowRenderer.java:504))`** so entities/props NEVER voxelize solid blockers onto the player's own head!):
   - Compute exact **player-floor-relative** block coordinate:
     ```glsl
     vec3 feetPos     = vaPosition + chunkOffset;
     vec3 worldPos    = feetPos + cameraPosition;
     vec3 blockCenter = floor(worldPos + at_midBlock.xyz / 64.0) + 0.5; // use only .xyz: at_midBlock.w is emission 0..15 on Sodium, -1 on vanilla
     vec3 relPos      = blockCenter - floor(cameraPosition); // MATCHES ddaVoxelOccluded space!
     ivec3 vPos       = ivec3(floor(relPos)) + ivec3(64, 32, 64);
     ```
   - Bounds check `all(greaterThanEqual(vPos, ivec3(0))) && all(lessThan(vPos, ivec3(128, 64, 128)))`:
     - Solid opaque blocker (`id != 104 && id != 15 && id != 207 && id != 100 && id != 102 && id != 103 && id != 16 && id != 19 && id != 20 && !(id >= 27 && id <= 31)` — `id == 104` covers both the ignored `minecraft:light[level=15|11]` leases AND non-occluding `tripwire` decal/rug carriers; `id == 0` is every ordinary unmapped solid block [walls, floors, concrete, dirt, waxed-copper stairs/slabs] and MUST stay a solid blocker!): `imageAtomicOr(voxelImg, vPos, 1u);`
     - Active emitter (`id == 100 || id == 102 || id == 103 || id == 16 || id == 19 || id == 20 || (id >= 27 && id <= 31)`):
       `uint prev = imageAtomicOr(voxelImg, vPos, 0x8000u);`
       `if ((prev & 0x8000u) == 0u) { uint idx = atomicAdd(emitterCount, 1u); if (idx < 256u) { ... } }`
   - Exact per-emitter parameters (**ALL positions stored as `relPos + offset`, NEVER absolute `blockCenter`!**):
     - `id == 100` (`fluorescent_light` ON — note `minecraft:light[level=15]` beneath it is mapped to ignored `id == 104`, preventing L0 double-lighting!): pos `relPos + vec3(0, -1.0, 0)`, RGB `(1.0, 0.9412, 0.3922)`, radius `13.0`, type `0` (Point).
     - `id == 102` (leased `minecraft:light[level=14|12]` for `thin`/`tiny_fluorescent_light` ONLY): pos `relPos` (block center — matches upstream runtime: the no-break `switch` in `ClientWrapper.java:525-544` always falls through to `CEILING/default`, which resets the position to center; the intended wall offsets are unreachable upstream), radius `18.0`, type `0` (Point):
       - `levelId == 1 || levelId == 3` (L0/L2): **`(1.0, 1.0, 1.275)`**
       - `levelId == 4` (Poolrooms): `(0.6125, 0.6125, 0.8925)`
       - Else (L1/L324): `(0.612, 0.612, 0.612)`
     - `id == 103` (leased `minecraft:light[level=13]` for OTHER players' flashlights): pos `relPos`, RGB `(1.0, 1.0, 1.0)`, radius `25.0` (upstream `FlashlightRenderer.java:43-57` gives every player two AreaLights at distance `25`; the lease carries no direction, so the plan approximates a teammate's beam with a `25 m` point light — documented in §11.7), type `3` (RemoteFlashlight — Phase 3's `FlashlightManager` performs owner-aware per-player filtering by sending client-only `LIGHT[level=11]` when ONLY the local player owns `impactPos` and `level=13` whenever a teammate also shares that block, so EVERY harvested `type == 3` emitter is guaranteed to belong to another player and is rendered unconditionally in `deferred1.fsh`!).
     - `id == 16` (`ceiling_light`, harvested from `minecraft:light[level=10]`): pos `relPos + vec3(-0.5, -0.06, 0)`, RGB `(2.58, 2.58, 2.58)`, radius `15.0`, type `1` (AreaDown `dir=(0,-1,0)`, `angle=0.87966` — effective upstream value: configured `toRadians(60.4)` × `0.83443`).
     - `id == 20` (`emergency_light` white, harvested from `minecraft:light[level=9]`): pos `relPos + vec3(0, -0.15625, 0)`, RGB `(1.0, 1.0, 1.0)`, radius `15.0`, type `0` (Point).
     - `id == 19 / 27 / 28 / 29 / 30 / 31` (`emergency_light` red, harvested from `minecraft:light[level=3..8]` — one ID per mount so the shader reproduces upstream `ClientWrapper.java:372-488` exactly): `19` (`level=3`) WALL EAST → offset `(-0.28125, 0, 0)` + mount quat `rotateZ(90°)`; `27` (`level=4`) WALL WEST → `(+0.28125, 0, 0)` + `rotateZ(90°)`; `28` (`level=5`) WALL NORTH → `(0, 0, +0.28125)` + `rotateX(90°)`; `29` (`level=6`) WALL SOUTH → `(0, 0, -0.28125)` + `rotateX(90°)`; `30` (`level=7`) FLOOR → `(0, -0.28125, 0)` + identity; `31` (`level=8`) CEILING → `(0, +0.28125, 0)` + identity. `shadow.vsh` writes `posAndRadius = vec4(relPos + offset, 15.0)`, `colorAndType = vec4(1.0, 0.0, 0.0, 2.0)`, and **`dirAndAngle = vec4(float(id), hash12(blockCenter.xz) * 3.14159265, 0.0, 0.72824)`** (per-block phase `hash12(blockCenter.xz) * π` deterministically approximating `EmergencyLightBlockEntity.java:28` `Random.create().nextFloat() * 180°`, and effective cone half-angle `50°` × `0.83443` = `0.72824 rad`).
3. **`shadowcomp.csh` (`layout(local_size_x = 1) in;` + MANDATORY `const ivec3 workGroups = ivec3(1, 1, 1);`!):**
   - Sets **`shadowPassRan = 1u;`** unconditionally (and `shadow.vsh` may also set `shadowPassRan = 1u;`), clamps `emitterCount = min(emitterCount, 256u);`, and for every `type == 2` red emergency emitter reads `int mountId = int(round(e.dirAndAngle.x))` and `float phase = e.dirAndAngle.y`, computes the rotated world-space cone axis from `mountId` (mount quat `rotateZ(90°)` / `rotateX(90°)` / identity) + `rotateLocalY(emergencyAngle + phase)` (using monotonic persistent `emergencyAngle += frameTime * 6.981317` = `400°/s` from `begin.csh`), and overwrites **`e.dirAndAngle.xyz = rotatedAxis`** (preserving `e.dirAndAngle.w = 0.72824`). `deferred1.fsh` then evaluates the 2 opposed `0.72824 rad` AreaLight cones along **`+e.dirAndAngle.xyz`** and **`-e.dirAndAngle.xyz`** at `e.posAndRadius.xyz` (which already includes the `±0.28125` mount-axis offset), plus the `(0.5, 0.0, 0.0)` PointLight at `e.posAndRadius.xyz`!

- [ ] **Step 3: Add L0 ceiling clip & non-blocking `discard;` in `shadow.fsh` & compile check**

In `shadow.fsh`, add the L0 ceiling clip **`if (levelId == 1 && vWorldPos.y >= 25.0) discard;`** (so L0's ceiling never blocks the overhead shadowmap in Cinema OR Compat, while Poolrooms casters above `Y=25` are never clipped!) and discard transparent/non-occluding blocks (`if (vBlockId == 104 || vBlockId == 15 || vBlockId == 207 || vBlockId == 102 || vBlockId == 103 || vBlockId == 16 || vBlockId == 19 || vBlockId == 20 || (vBlockId >= 27 && vBlockId <= 31)) discard;` — `vBlockId == 104` covers both the ignored `minecraft:light[level=15|11]` leases AND non-occluding `tripwire` decal/rug carriers; the `minecraft:light` emitter IDs `16, 19, 20, 27..31` are tested individually so opaque terrain blocks in that numeric range [`22` plastic and `26` floor_tiling — note `23` red_metal_casing and `25` window are `ItemDisplay`s, and `24` is unused] still cast shadows; `vBlockId == 0` is ordinary unmapped terrain and must NOT be discarded) so `pool_sky` glass roofs, water, non-occluding `tripwire` decals/rugs, and `minecraft:light` voxels NEVER cast solid sun shadows!
Run: `pwsh -File tools/glsl-matrix-check.ps1`
Expected: PASS (0 errors, 0 warnings).

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `begin.csh`, `shadow.vsh`, `shadow.fsh`, and `shadowcomp.csh` all passing `glslangValidator`.

**Task Review Checklist:**
- [ ] `voxelImg` is strictly **`r32ui`** (`RED_INTEGER r32ui unsigned_int`, `layout(r32ui)` — NEVER `r16ui`!).
- [ ] Both `begin.csh` and `shadowcomp.csh` declare **`const ivec3 workGroups = ivec3(1, 1, 1);`**, `begin.csh` resets `shadowPassRan = 0u`, and `shadowcomp.csh` sets `shadowPassRan = 1u` unconditionally.
- [ ] `shadow.fsh` declares `const float voxelDistance = 64.0;` and includes `if (levelId == 1 && vWorldPos.y >= 25.0) discard;`; `shadow.vsh` gates on terrain `renderStage`, stores **floor-relative `relPos`**, and deduplicates emitters via `imageAtomicOr(voxelImg, vPos, 0x8000u)`.
- [ ] `shadow.fsh` discards `pool_sky (15)`, `water (207)`, `104` (ignored lights + non-occluding `tripwire`), `102`, `103`, `16`, `19`, `20`, and `27..31`.

---

### Task 6C.2: Fixed 3D Voxel DDA (`dda_voxel.glsl`), Exact Veil Point/Area Math & Dual-Cone Flashlight (`deferred1.fsh`)

**Files:**
- Create: `shaderpack/shaders/lib/dda_voxel.glsl` (fixed positive `rayLengths` + `<=` tie-break 3D DDA through `voxelSampler`, 48-step loop cap with `targetCell`/`maxDist` early exit so `18m` thin/tiny tubes and `25m` remote flashlights do not leak through walls beyond `11.5–14m`, + tiny blue-noise penumbra jitter!)
- Create: `shaderpack/shaders/lib/flashlight.glsl` (exact dual-cone `d=25` Half-Lambert AreaLight: wide `0.65536 rad` + tight core `0.20861 rad` (effective upstream values = configured `0.7854`/`0.25` × `0.83443`), persistent exponential-slerped inertia from SSBO 0 `laggedFlashlightDir.xyz` on GL 4.3 [or `transpose(mat3(gbufferPreviousModelView)) * vec3(0,0,-1)` fallback on GL 4.1 — **NEVER** declare nonexistent `gbufferPreviousModelViewInverse`!], plus optional LabPBR GGX specular & 16-step screen-space contact shadow gated behind `#if FLASHLIGHT_ENHANCEMENTS == 1` [`#define FLASHLIGHT_ENHANCEMENTS 0 // [0 1]`, default OFF matching `project.md:665,794` strict upstream diffuse parity]!)
- Create: `shaderpack/shaders/deferred1.{vsh,fsh}`

**Interfaces:**
- Consumes: `colortex1` (view normal + smoothness), `colortex2` (albedo + matId), `colortex3` (LabPBR + lmcoord), `depthtex0`, `voxelSampler` (`usampler3D`), `EmitterBuffer`, `WorldDayState`.
- Produces: Fully lit HDR `colortex0` for enclosed levels (L0/L1/L2/L324) + base vanilla/ambient blend for sunlit levels (Poolrooms/InfField).

- [ ] **Step 1: Write exact fixed 3D DDA (`shaderpack/shaders/lib/dda_voxel.glsl`, fixes Bug #4 & #5!)**

```glsl
// Upstream gating: point DDA only L0 & !cutscene (LightRendererMixin.java:30-37, point.fsh:64);
// area DDA only pos.y in [20.5, 40.6] (area.fsh:111). The plan applies 3D DDA on all levels
// (documented upgrade, Bug #5 ruling) — keep the same 0.009/0.01 normal bias and raise the loop
// cap from upstream's 20 steps to 48 steps (with targetCell/maxDist early exit so 18m thin/tiny
// tubes and 25m remote flashlights do not leak through walls beyond 11.5-14m).
// Upstream hit semantics: color = vec4(0,0,0,1) (zeroes the pixel); the plan scales the light
// contribution to 0 (visually equivalent for one light pass, preserves the 10% albedo floor).
bool ddaVoxelOccluded(vec3 originRelFloorCam, vec3 targetRelFloorCam, vec3 worldNormal) {
    vec3 origin = originRelFloorCam + worldNormal * 0.009; // upstream point.fsh:73 uses 0.009 (area.fsh:110 uses 0.01 for area lights; add the upstream tangent-space hash jitter (hash22(uv * 453.346) * 2.0 - 1.0) * 0.01 for point lights)
    vec3 delta = targetRelFloorCam - origin;
    float maxDist = length(delta);
    vec3 rayDir = delta / maxDist;

    ivec3 stepDir = ivec3(greaterThanEqual(rayDir, vec3(0.0))) * 2 - 1;
    vec3 invDir = 1.0 / max(abs(rayDir), vec3(1e-6));
    vec3 f = fract(origin);
    // FIXED Bug #4: strictly POSITIVE distance to next voxel boundary on all 3 axes!
    vec3 tMax = vec3(
        (rayDir.x >= 0.0 ? (1.0 - f.x) : f.x) * invDir.x,
        (rayDir.y >= 0.0 ? (1.0 - f.y) : f.y) * invDir.y,
        (rayDir.z >= 0.0 ? (1.0 - f.z) : f.z) * invDir.z
    );

    ivec3 cell = ivec3(floor(origin));
    ivec3 targetCell = ivec3(floor(targetRelFloorCam));
    float traveled = 0.0;
    for (int i = 0; i < 48; i++) { // raised from upstream 20 steps; early-exits at traveled >= maxDist - 0.15 || cell == targetCell so 18m tubes & 25m remote flashlights do not leak through walls beyond 11.5-14m
        // FIXED Bug #4: <= tie-breaking so equal axes never stall!
        if (tMax.x <= tMax.y && tMax.x <= tMax.z) {
            traveled = tMax.x; tMax.x += invDir.x; cell.x += stepDir.x;
        } else if (tMax.y <= tMax.z) {
            traveled = tMax.y; tMax.y += invDir.y; cell.y += stepDir.y;
        } else {
            traveled = tMax.z; tMax.z += invDir.z; cell.z += stepDir.z;
        }
        if (traveled >= maxDist - 0.15 || cell == targetCell) return false;
        ivec3 vPos = cell + ivec3(64, 32, 64);
        if (any(lessThan(vPos, ivec3(0))) || any(greaterThanEqual(vPos, ivec3(128, 64, 128)))) return false;
        if ((texelFetch(voxelSampler, vPos, 0).r & 1u) != 0u) return true;
    }
    return false;
}
```

- [ ] **Step 2: Write exact Veil `attenuate_no_cusp`, `evalPointLight`, `evalAreaLight` & `evalFlashlight` in `deferred1.fsh` / `flashlight.glsl`**

Exact Veil formulas (verified against Veil `light.glsl` + upstream `point.fsh:35-44`, `area.fsh:36-76`):
```glsl
const float MINECRAFT_AMBIENT_LIGHT = 0.4;

// Exact Veil light.glsl attenuate_no_cusp: (1 - s)^3, NOT (1-s^2)^2/(1+s^2)!
float attenuateNoCusp(float dist, float radius) {
    float s = dist / radius;
    if (s >= 1.0) return 0.0;
    float oneMinusS = 1.0 - s;
    return oneMinusS * oneMinusS * oneMinusS;
}

// Exact upstream area.fsh acos approximation (faster, no flicker)
float sacos(float x) {
    float y = abs(clamp(x, -1.0, 1.0));
    float z = (-0.168577 * y + 1.56723) * sqrt(1.0 - y);
    return mix(0.5 * 3.1415927, z, sign(x));
}

// Standard orthonormal world->local planeMatrix = R * T(-emitterRelPos) (rows T, B, N; col 3 = -(R * emitterRelPos))
// and local->world invPlaneMatrix = T(+emitterRelPos) * transpose(R) (columns T, B, N; col 3 = +emitterRelPos),
// built from the emitter's orthonormal basis (T, B, N = emitterDir) and floor-relative emitterRelPos.
// NOTE: Do NOT apply Veil area.fsh's `planeMatrix[3].xyz *= -1.0` / `invPlaneMatrix[3].xyz *= -1.0`!
// Veil's CPU-side AreaLight.java used an inverted R * T(+pos) matrix layout that required negating
// column 3 in the shader; with standard R * T(-emitterRelPos), negating column 3 would evaluate
// ceiling_light, emergency_light, and flashlight at -emitterRelPos instead of +emitterRelPos!
mat4 buildAreaPlaneMatrix(vec3 T, vec3 B, vec3 N, vec3 emitterRelPos) {
    mat3 R = transpose(mat3(T, B, N)); // rows T, B, N (world -> local rotation)
    return mat4(
        vec4(R[0], 0.0),
        vec4(R[1], 0.0),
        vec4(R[2], 0.0),
        vec4(-(R * emitterRelPos), 1.0)
    );
}
mat4 buildAreaInvPlaneMatrix(vec3 T, vec3 B, vec3 N, vec3 emitterRelPos) {
    return mat4(
        vec4(T, 0.0),
        vec4(B, 0.0),
        vec4(N, 0.0),
        vec4(emitterRelPos, 1.0)
    );
}

// Clamp the point to +/-planeSize on the light plane (exact upstream area.fsh without Veil's inverted-translation *= -1)
struct AreaLightResult { vec3 position; float angle; };
AreaLightResult closestPointOnPlaneAndAngle(vec3 point, mat4 planeMatrix, mat4 invPlaneMatrix, vec2 planeSize) {
    vec3 localSpacePoint = (planeMatrix * vec4(point, 1.0)).xyz;
    vec3 localSpacePointOnPlane = vec3(clamp(localSpacePoint.xy, -planeSize, planeSize), 0.0);
    vec3 direction = normalize(localSpacePoint - localSpacePointOnPlane);
    float angle = sacos(dot(direction, vec3(0.0, 0.0, 1.0)));
    return AreaLightResult((invPlaneMatrix * vec4(localSpacePointOnPlane, 1.0)).xyz, angle);
}

vec3 evalPointLight(vec3 albedo, vec3 normalVS, vec3 lightDirVS, float dist, float radius, vec3 lightColor) {
    float diffuse = clamp(dot(normalVS, lightDirVS), 0.0, 1.0); // upstream specialClamp(0, 1, dot)
    diffuse = (diffuse + MINECRAFT_AMBIENT_LIGHT) / (1.0 + MINECRAFT_AMBIENT_LIGHT);
    diffuse *= attenuateNoCusp(dist, radius);
    vec3 dc = diffuse * lightColor;
    return albedo * dc * 0.9 + dc * 0.1;
}

vec3 evalAreaLight(vec3 albedo, vec3 normalVS, vec3 lightDirVS, float dist, float maxDist,
                   float angleToAxis, float maxAngle, vec3 lightColor) {
    float diffuse = (dot(normalVS, lightDirVS) + 1.0) * 0.5; // Half-Lambert!
    diffuse = (diffuse + MINECRAFT_AMBIENT_LIGHT) / (1.0 + MINECRAFT_AMBIENT_LIGHT);
    diffuse *= attenuateNoCusp(dist, maxDist);
    // Ordered GLSL smoothstep edges (edge0 < edge1) inverted to avoid GLSL UB!
    float angleFalloff = 1.0 - smoothstep(0.0, 1.0, clamp(angleToAxis, 0.0, maxAngle) / maxAngle);
    diffuse *= angleFalloff;
    vec3 dc = diffuse * lightColor;
    return albedo * dc * 0.9 + dc * 0.1;
}
```
- **Effective AreaLight cone angles (upstream `AreaLightMixin.java:42` + `area.vsh:19`):** upstream writes `angle * 65535/(2π)` as a float and `area.vsh:19` multiplies by `0.00008`, so every upstream AreaLight cone is `angle × 0.83443`: `ceiling_light` `1.0542 → 0.87966`, `emergency_light` red `0.8727 → 0.72824`, flashlight wide `0.7854 → 0.65536`, tight `0.25 → 0.20861`. Use the effective values above.
- **Area-light geometry (exact upstream `area.fsh:36-76`):** for each area emitter (`ceiling_light`, `emergency_light`, `flashlight`), construct standard orthonormal world→local `planeMatrix = buildAreaPlaneMatrix(T, B, N, emitterRelPos)` (`R * T(-emitterRelPos)`) and local→world `invPlaneMatrix = buildAreaInvPlaneMatrix(T, B, N, emitterRelPos)` (`T(+emitterRelPos) * transpose(R)`) from its orthonormal basis `(T, B, N)` and floor-relative `emitterRelPos`, with `size` derived per type in `deferred1.fsh` (`type == 1` → `vec2(0.9, 0.0)`, else `vec2(0.0)` — the `Emitter` struct has no size field); reconstruct the shaded point in absolute world space, then convert it to the emitter space: `vec3 relShadedPos = worldPos - floor(cameraPosition);` (all `Emitter.posAndRadius.xyz` values and plane matrices are stored relative to `floor(cameraPosition)` — see Task 6C.1). Evaluate `closestPointOnPlaneAndAngle(relShadedPos, planeMatrix, invPlaneMatrix, size)` to get the clamped light position and `angleToAxis` (via `sacos`), then `offset = lightPos - relShadedPos`, `dist = length(offset)`, `lightDirVS = normalize((gbufferModelView * vec4(offset, 0.0)).xyz)`; point lights likewise use `offset = emitter.posAndRadius.xyz - relShadedPos` (never mix absolute `worldPos` with floor-relative emitter positions).
- **Dual-cone slerped flashlight (`flashlight.glsl`):**
  - Active when `ws.flashlightOn && !ws.isCutscene && (levelId != 4 && levelId != 5)`.
  - On Cinema GL 4.3: read persistent `laggedFlashlightDir.xyz` directly from SSBO 0 (updated once/frame in `begin.csh` — authentic multi-frame inertia!). On Compat GL 4.1: blend current camera forward with `normalize(transpose(mat3(gbufferPreviousModelView)) * vec3(0.0, 0.0, -1.0))` (NEVER use nonexistent `gbufferPreviousModelViewInverse`!).
  - Evaluate wide cone (`maxAngle = 0.65536` — effective upstream value of Veil default `45°` = `0.7854 × 0.83443`, `dist = 25.0`, `color = vec3(1.0)`) + tight core (`maxAngle = 0.20861` — effective `0.25 × 0.83443`, `dist = 25.0`, `color = vec3(1.0)`). Gate LabPBR GGX specular and 16-step screen-space contact shadow behind `#if FLASHLIGHT_ENHANCEMENTS == 1` (`#define FLASHLIGHT_ENHANCEMENTS 0 // [0 1]`, default OFF matching `project.md:665,794` strict upstream diffuse parity; enable `1` for optional GGX specular + thin-wall contact shadows)! Slerp alpha is `clamp(0.7 * frameTime * 20.0, 0.0, 1.0)` (upstream `0.7f * getLastFrameDuration()` ticks).
  - For `type == 3` (`id == 103` RemoteFlashlight) emitters: render ALL harvested `type == 3` emitters unconditionally (NO proximity skip heuristic!) — Phase 3's owner-aware `FlashlightManager` packet filter ensures your own unshared beam impact is sent to you as `level=11` (ignored by `block.properties`) while nearby or overlapping teammate leases ALWAYS arrive as `level=13` (`id == 103`)!
- **Compat fallback & `getShadow` (`shadowtex0`) gates in `deferred1.fsh`:**
  - Fall back to `colortex5.rgb` (Compat GL 4.1 lightmap path) **ONLY when `shadowPassRan == 0u`** — **NEVER** when `emitterCount == 0u` (which would erroneously illuminate Level 0/1 Blackouts and L324 outdoors where `emitterCount` is legitimately `0u`!).
  - Sample `shadowtex0` (`getShadow`) **ONLY** when `levelId == 4` (Poolrooms) or `(levelId == 1 && USE_WORLDTIME_FALLBACK == 0)` (L0 top-down 2D shadow) — **NEVER** on L1 (`2`), L2 (`3`), InfField (`5`), or L324 (`6`)!
- **LDR clamp (matches upstream `mixed` RGBA8):** `outColor = vec4(clamp(color.rgb, 0.0, 1.0), 1.0);` at the end of `deferred1.fsh` (and `if (handMask > 0.5) { outColor = vec4(texture(colortex0, uv).rgb, 1.0); return; }` passthrough for hand pixels).
- **Emissive blocks:** Only `matId == 100` (L0 `fluorescent_light` ON) outputs fullbright `vec4(1.0)` (matching upstream `fluorescent_light.fsh:14` `fragColor = vec4(1,1,1,1)` / `everything.fsh` emissive bulb; RGBA8 clamps to `1.0` and Phase 6G's 5-octave sum threshold `>= 1.0` still blooms — no `>= 1.5` HDR needed!). Other emissive pixels (`colortex3.b > 0.0`, i.e., LabPBR emissive lens/tube pixels on thin/tiny lights, `emergency_light` lenses, and emissive entity eyes) preserve fullbright `albedo` directly (`outColor = vec4(albedo, 1.0);`) — do **NOT** blanket-match `matId == 19 || (matId >= 27 && matId <= 31)` so non-emissive `emergency_light` metal casing pixels receive normal deferred lighting while only the LabPBR-emissive red lens pixels stay fullbright red `(1,0,0,1)` (matching upstream `everything.fsh:230-239`).
- **Vanilla lighting rule:** Enable vanilla sky/block base ambient ONLY in Poolrooms (`levelId == 4`) and Infinite Field (`levelId == 5`); in L0/L1/L2/L324 (`hasVanillaLighting == false`), start from `0.0` ambient (upstream `lightRenderer.disableVanillaLight()` leaves no ambient; `BLACKOUT` is pure dark) so ALL light comes cleanly from deferred emitters + flashlight!

- [ ] **Step 3: Compile check & live Iris `1.21.11` test (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify in live Iris `1.21.11`:
- Level 0 glows warm yellow `(1.0, 0.9412, 0.3922)` with crisp 3D maze-wall shadows (zero light bleeding through walls!).
- Level 0 blackout drops cleanly into pitch darkness; pressing `F` lights up the dual-cone Half-Lambert flashlight with smooth lag!
- Level 2 thin tubes cast HDR cool blue `(1.0, 1.0, 1.275)` light!
- Level 0/1 `emergency_light` (lever ON) spins two opposed red `50°` searchlight cones at `400°/s`!

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/shaders/lib/voxel_lights.glsl shaderpack/shaders/lib/dda_voxel.glsl shaderpack/shaders/lib/flashlight.glsl shaderpack/shaders/begin.csh shaderpack/shaders/shadow.* shaderpack/shaders/shadowcomp.csh shaderpack/shaders/deferred1.* shaderpack/shaders/program/
git commit --no-verify -m "feat(shaders): implement Phase 6C 3D voxelization, SSBO emitters, fixed DDA shadows, and dual-cone flashlight"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND real Iris `1.21.11` live `R` reload renders L0 warm yellow shadows, L2 blue tubes, red rotating emergency lights, and dual-cone flashlight.

**Task Review Checklist:**
- [ ] `ddaVoxelOccluded` seeds strictly POSITIVE `tMax` on all 3 axes and uses `<=` tie-breaking (fixes Bug #4!).
- [ ] PointLights use Lambertian + `10%` floor; AreaLights (flashlight, ceiling_light, emergency_light) use Half-Lambert `(dot(N,L)+1)*0.5` with `closestPointOnPlaneAndAngle` + `sacos`; `attenuateNoCusp` is exact Veil `(1 - s)^3`.
- [ ] Flashlight is disabled in Poolrooms (`levelId == 4`) and Infinite Field (`levelId == 5`), with `FLASHLIGHT_ENHANCEMENTS 0` default (strict upstream diffuse parity; optional GGX specular + 16-step contact shadow behind `#if FLASHLIGHT_ENHANCEMENTS == 1`).

---

## Phase 6C Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `enableDebugOptions=true` in `config/iris.properties`) → zero errors in `logs/latest.log`.

## Phase 6C Review Gate

- [ ] `begin.csh` resets `emitterCount = 0u` every frame (zero runaway emitter overflow after `R` reload or walking 500 blocks).
- [ ] Real Iris `1.21.11` screenshots confirm warm yellow L0 shadows, blue L2 tubes, rotating red emergency light, and dual-cone flashlight with zero wall bleed.
