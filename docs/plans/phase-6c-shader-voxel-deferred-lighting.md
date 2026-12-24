# Phase 6C — 3D Voxelization, SSBO Emitters, Deferred Point/Area Lights & Dual-Cone Flashlight

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver Ingredients #3 & #4 of Found Footage's look: real-time **`128×64×128` 3D voxel occupancy grid (`voxelImg`)** + **`bufferObject.0` SSBO harvesting up to 256 active emitters** (including voxelized `minecraft:light` blocks!), **exact Veil `point.fsh` & Half-Lambert `area.fsh` lighting** with exact per-level HDR colors, **fixed 3D DDA voxel shadows** (positive `rayLengths` + `<=` tie-break!), and the **dual-cone slerped flashlight** (`d=25`, wide + `14.32°` core) with screen-space contact shadows!

**Upstream References:** `point.fsh:35-97`, `area.fsh:35-137`, `FlashlightRenderer.java:36-76`, `ClientWrapper.java:390-698`, `CeilingLightBlockEntity.java:46-60`, `common.glsl:79-146` (Bug #4 fixed!), `project.md` §11.1, §11.4, §11.5 (B), §11.6 (Bugs #2–#5).

---

### Task 6C.1: `begin.csh`, `shadow.vsh` Voxelization + SSBO Emitter Harvesting, and `shadowcomp.csh`

**Files:**
- Create: `shaderpack/shaders/lib/voxel_lights.glsl` (shared SSBO 0 `std430` layout + `voxelImg` bit-packing helpers)
- Create: `shaderpack/shaders/begin.csh` (resets `emitterCount = 0u` every frame before `shadow` pass!)
- Create: `shaderpack/shaders/shadow.vsh` & `shaderpack/shaders/shadow.fsh` (GL 4.3 voxelization + emitter harvesting via `imageAtomicOr` dedup)
- Create: `shaderpack/shaders/shadowcomp.csh` (clamps `emitterCount <= 256u`, precomputes Emergency Light `400°/s` rotation vectors)

**Interfaces:**
- Consumes: `image.voxelImg` (`layout(r16ui) uniform uimage3D voxelImg;`), `bufferObject.0` (`layout(std430, binding = 0) buffer EmitterBuffer`), `mc_Entity`, `at_midBlock`, `voxelizeLightBlocks = true`, `shadow.culling = reversed`, `worldDay` (`levelId`).
- Produces: Populated `voxelImg` (`bit 0 = solid blocker`, `bit 15 = emitter already harvested`) and `EmitterBuffer` (up to `256` active emitters with exact world pos, effective HDR RGB, radius, type, facing!).

- [ ] **Step 1: Define exact `std430`-aligned `Emitter` struct (`48 bytes` = 3× `vec4`) in `voxel_lights.glsl`**

```glsl
struct Emitter {
    vec4 posAndRadius;    // xyz = worldPos (relative to floor(cameraPosition)), w = radius
    vec4 colorAndType;    // rgb = effective linear HDR color, w = type (0=Point, 1=AreaDown, 2=EmergencyRed)
    vec4 dirAndAngle;     // xyz = mount/cone direction, w = halfAngle rad (or randomPhase for emergency)
};

layout(std430, binding = 0) buffer EmitterBuffer {
    uint emitterCount;
    uint _pad0;
    uint _pad1;
    uint _pad2;
    Emitter emitters[256];
};
```
*(16 + 256 × 48 = 12,304 bytes — fits cleanly inside `bufferObject.0 = 16384`!)*

- [ ] **Step 2: Implement `begin.csh`, `shadow.vsh`, and `shadowcomp.csh`**

In `shadow.vsh` (guarded by `#ifdef GL43_CINEMA` and `if (gl_VertexID % 4 == 0)`):
1. Compute integer block coordinate:
   ```glsl
   vec3 feetPos = vaPosition + chunkOffset;
   vec3 worldPos = feetPos + cameraPosition;
   vec3 blockCenter = floor(worldPos + at_midBlock.xyz / 64.0) + 0.5;
   ivec3 vPos = ivec3(floor(blockCenter)) - ivec3(floor(cameraPosition)) + ivec3(64, 32, 64);
   ```
2. Bounds check `all(greaterThanEqual(vPos, ivec3(0))) && all(lessThan(vPos, ivec3(128, 64, 128)))`:
   - Solid opaque blocker (`id != 15 && id != 207 && id != 100 && id != 102 && id != 16 && id != 19 && id != 20`): `imageAtomicOr(voxelImg, vPos, 1u);`
   - Active emitter (`id == 100 || id == 102 || id == 16 || id == 19 || id == 20`):
     `uint prev = imageAtomicOr(voxelImg, vPos, 0x8000u);`
     `if ((prev & 0x8000u) == 0u) { uint idx = atomicAdd(emitterCount, 1u); if (idx < 256u) { ... } }`
3. Exact per-emitter parameters (normalized true floats, exact effective RGB from `project.md` §11.5 B & Bug #3!):
   - `id == 100` (`fluorescent_light` ON): pos `blockCenter + vec3(0, -1.0, 0)`, RGB `(1.0, 0.9412, 0.3922)`, radius `13.0`, type `0` (Point).
   - `id == 102` (leased `minecraft:light` for `thin`/`tiny_fluorescent_light` or other players' flashlights): pos `blockCenter`, radius `18.0`, type `0` (Point):
     - `levelId == 1 || levelId == 3` (L0/L2): **`(1.0, 1.0, 1.275)`**
     - `levelId == 4` (Poolrooms): `(0.6125, 0.6125, 0.8925)`
     - Else (L1/L324): `(0.612, 0.612, 0.612)`
   - `id == 16` (`ceiling_light`): pos `blockCenter + vec3(-0.5, -0.06, 0)`, RGB `(2.58, 2.58, 2.58)`, radius `15.0`, type `1` (AreaDown `dir=(0,-1,0)`, `angle=1.0542`).
   - `id == 20` (`emergency_light` white): pos `blockCenter + vec3(0, -0.15625, 0)`, RGB `(1.0, 1.0, 1.0)`, radius `15.0`, type `0` (Point).
   - `id == 19` (`emergency_light` red): pos `blockCenter`, RGB `(1.0, 0.0, 0.0)`, radius `15.0`, type `2` (2× rotating `50°` `0.8727 rad` Area + 1× Point `0.5` red, phase `hash12(blockCenter.xz) * 6.2831853 + frameTimeCounter * 6.981317` = `400°/s`!).

- [ ] **Step 3: Add non-blocking `discard;` in `shadow.fsh` & compile check**

In `shadow.fsh`, discard transparent/non-occluding blocks (`if (vBlockId == 15 || vBlockId == 207 || vBlockId == 102) discard;`) so `pool_sky` glass roofs, water, and `minecraft:light` voxels NEVER cast solid sun shadows!
Run: `pwsh -File tools/glsl-matrix-check.ps1`
Expected: PASS (0 errors, 0 warnings).

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `begin.csh`, `shadow.vsh`, `shadow.fsh`, and `shadowcomp.csh` all passing `glslangValidator`.

**Task Review Checklist:**
- [ ] `begin.csh` resets `emitterCount = 0u` before `shadow.vsh` runs.
- [ ] `Emitter` struct is strictly `48` bytes (`3 × vec4`, `std430`-aligned, zero `vec3` padding traps).
- [ ] `shadow.vsh` deduplicates emitters via `imageAtomicOr(voxelImg, vPos, 0x8000u)` on `gl_VertexID % 4 == 0`.
- [ ] `shadow.fsh` discards `pool_sky (15)`, `water (207)`, and `minecraft:light (102)`.

---

### Task 6C.2: Fixed 3D Voxel DDA (`dda_voxel.glsl`), Exact Veil Point/Area Math & Dual-Cone Flashlight (`deferred1.fsh`)

**Files:**
- Create: `shaderpack/shaders/lib/dda_voxel.glsl` (fixed positive `rayLengths` + `<=` tie-break 3D DDA through `voxelSampler`, 32 steps + tiny blue-noise penumbra jitter!)
- Create: `shaderpack/shaders/lib/flashlight.glsl` (exact dual-cone `d=25` Half-Lambert AreaLight: wide `0.7854 rad` + tight core `0.25 rad`, slerp inertia lag via `gbufferPreviousModelViewInverse`, LabPBR GGX specular, 16-step screen-space contact shadow!)
- Create: `shaderpack/shaders/deferred1.{vsh,fsh}`

**Interfaces:**
- Consumes: `colortex1` (view normal + smoothness), `colortex2` (albedo + matId), `colortex3` (LabPBR + lmcoord), `depthtex0`, `voxelSampler` (`usampler3D`), `EmitterBuffer`, `WorldDayState`.
- Produces: Fully lit HDR `colortex0` for enclosed levels (L0/L1/L2/L324) + base vanilla/ambient blend for sunlit levels (Poolrooms/InfField).

- [ ] **Step 1: Write exact fixed 3D DDA (`shaderpack/shaders/lib/dda_voxel.glsl`, fixes Bug #4 & #5!)**

```glsl
bool ddaVoxelOccluded(vec3 originRelFloorCam, vec3 targetRelFloorCam, vec3 worldNormal) {
    vec3 origin = originRelFloorCam + worldNormal * 0.05;
    vec3 delta = targetRelFloorCam - origin;
    float maxDist = length(delta);
    if (maxDist < 0.25) return false;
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
    for (int i = 0; i < 32; i++) {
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

Exact Veil formulas (from `point.fsh:35-44`, `area.fsh:36-76`):
```glsl
const float MINECRAFT_AMBIENT_LIGHT = 0.4;

float attenuateNoCusp(float dist, float radius) {
    float s = dist / radius;
    if (s >= 1.0) return 0.0;
    float s2 = s * s;
    return (1.0 - s2) * (1.0 - s2) / (1.0 + s2);
}

vec3 evalPointLight(vec3 albedo, vec3 normalVS, vec3 lightDirVS, float dist, float radius, vec3 lightColor) {
    float diffuse = clamp(dot(normalVS, lightDirVS), 0.0, 1.0);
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
    float angleFalloff = smoothstep(1.0, 0.0, clamp(angleToAxis, 0.0, maxAngle) / maxAngle);
    diffuse *= angleFalloff;
    vec3 dc = diffuse * lightColor;
    return albedo * dc * 0.9 + dc * 0.1;
}
```
- **Dual-cone slerped flashlight (`flashlight.glsl`):**
  - Active when `ws.flashlightOn && !ws.isCutscene && (levelId != 4 && levelId != 5)`.
  - Compute lagged forward dir by blending current camera forward `(0, 0, -1)` in world space with previous frame's camera forward (`gbufferPreviousModelViewInverse[2].xyz * -1.0`) by `alpha = clamp(0.7 * frameTime * 20.0, 0.0, 1.0)`.
  - Evaluate wide cone (`maxAngle = 0.7854`, `dist = 25.0`, `color = vec3(1.0)`) + tight core (`maxAngle = 0.25`, `dist = 25.0`, `color = vec3(1.0)`), multiplied by 16-step screen-space contact shadow so the beam never leaks through thin walls!
- **Emissive blocks (`colortex3.b > 0.0` or `matId == 100` or `matId == 19`):** Preserve bright emissive HDR output (`>= 1.5` so Phase 6G's `>= 1.0` bloom creates authentic fluorescent halation!).
- **Vanilla lighting rule:** Enable vanilla sky/block base ambient ONLY in Poolrooms (`levelId == 4`) and Infinite Field (`levelId == 5`); in L0/L1/L2/L324 (`hasVanillaLighting == false`), start from near-zero ambient (`0.015` subtle eye-adaptation floor during blackouts, `0.0` pure dark during `BLACKOUT`) so ALL light comes cleanly from deferred emitters + flashlight!

- [ ] **Step 3: Compile check & live Iris `1.21.11` test (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify in live Iris `1.21.11`:
- Level 0 glows warm yellow `(1.0, 0.9412, 0.3922)` with crisp 3D maze-wall shadows (zero light bleeding through walls!).
- Level 0 blackout drops cleanly into pitch darkness; pressing `F` lights up the dual-cone Half-Lambert flashlight with smooth lag!
- Level 2 thin tubes cast HDR cool blue `(1.0, 1.0, 1.275)` light!
- Level 0/1 `emergency_light` (lever ON) spins two opposed red `50°` searchlight cones at `400°/s`!

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/shaders/lib/voxel_lights.glsl shaderpack/shaders/lib/dda_voxel.glsl shaderpack/shaders/lib/flashlight.glsl shaderpack/shaders/begin.csh shaderpack/shaders/shadow.* shaderpack/shaders/shadowcomp.csh shaderpack/shaders/deferred1.*
git commit -m "feat(shaders): implement Phase 6C 3D voxelization, SSBO emitters, fixed DDA shadows, and dual-cone flashlight"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND real Iris `1.21.11` live `R` reload renders L0 warm yellow shadows, L2 blue tubes, red rotating emergency lights, and dual-cone flashlight.

**Task Review Checklist:**
- [ ] `ddaVoxelOccluded` seeds strictly POSITIVE `tMax` on all 3 axes and uses `<=` tie-breaking (fixes Bug #4!).
- [ ] PointLights use Lambertian + `10%` floor; AreaLights (flashlight, ceiling_light, emergency_light) use Half-Lambert `(dot(N,L)+1)*0.5`.
- [ ] Flashlight is disabled in Poolrooms (`levelId == 4`) and Infinite Field (`levelId == 5`), and stays crisp without bleeding through thin maze walls.

---

## Phase 6C Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `-Dshaders.debug.save=true`) → zero errors in `logs/latest.log`.

## Phase 6C Review Gate

- [ ] `begin.csh` resets `emitterCount = 0u` every frame (zero runaway emitter overflow after `R` reload or walking 500 blocks).
- [ ] Real Iris `1.21.11` screenshots confirm warm yellow L0 shadows, blue L2 tubes, rotating red emergency light, and dual-cone flashlight with zero wall bleed.
