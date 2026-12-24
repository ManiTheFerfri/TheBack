# Phase 6H — Compat GL 4.1 Pack, Full GLSL CI Matrix & Signed-Off Visual QA Matrix

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only. Do NOT sign off Phase 6 until EVERY cell of `docs/visual-qa-matrix.md` has a real Iris `1.21.11` screenshot verified!

**Goal:** Build and verify **`TheBack-Shaders-Compat-GL41.zip`** (`#version 410 core` — zero `.csh`, zero SSBO, zero `image3D`, zero `.gsh`, works on macOS OpenGL 4.1 Core, low-end GPUs, and Vulkan-sensitive drivers!), ship both zips (`Cinema-GL43` with `Cinema`/`High` profiles + `Compat-GL41` with `Medium`/`Performance` profiles, each `< 15 MB`), run full `tools/glsl-matrix-check.ps1` across every program × dimension × profile, and complete the real-client `docs/visual-qa-matrix.md` sign-off ledger!

**Upstream References:** `shadowmap/block.vsh:21,35-40` (Bug #6 fixed!), `project.md` §11.3, §11.7, §13 (item 6), §14 (Phase 6H).

---

### Task 6H.1: GL 4.1 Compat Lighting Fallback, Fixed 2D L0 Shadowmap & Dual-Zip Builder

**Files:**
- Modify: `shaderpack/shaders/shadow.fsh` (in Compat GL 4.1 Level 0 mode: top-down `90°` shadowmap with **FIXED Bug #6 world-space ceiling clip**: `if (vWorldPos.y >= 25.0) discard;` — NEVER raw chunk-local `Position.y > 9.0`!)
- Modify: `shaderpack/shaders/deferred1.fsh` (add `#else // GL41_COMPAT` lighting branch: Iris lightmap tinted per-level — L0 warm yellow `(1.0, 0.9412, 0.3922)`, L2 cool blue `(1.0, 1.0, 1.275)`, L1 industrial `(0.612, 0.612, 0.612)`, Poolrooms `(0.6125, 0.6125, 0.8925)` — + local LabPBR specular highlight + **1-tap 2D top-down L0 ceiling/wall shadowmap occlusion** [NO SSBO `emitters[]` DDA — `bufferObject.0` is stripped in GL 4.1!] + **full dual-cone flashlight** using `transpose(mat3(gbufferPreviousModelView))`!)
- Modify: `shaderpack/shaders/composite2.fsh` (add `#else // GL41_COMPAT` procedural animated sky-flock bird silhouettes so Infinite Field still has swooping birds with ZERO SSBO or `birdMaskImg`!)
- Modify: `shaderpack/shaders/shaders.properties` (add Iris `profile.CINEMA`, `profile.HIGH` in Cinema pack and `profile.MEDIUM`, `profile.PERFORMANCE` in Compat pack; strip `CUSTOM_IMAGES`/`SSBO`/`COMPUTE_SHADERS`/`REVERSED_CULLING`, `voxelizeLightBlocks`, `shadow.culling = reversed`, `image.*`, `bufferObject.*`, and all `.csh` files automatically when emitting `Compat-GL41`!)
- Modify: `shaderpack/build-shaders.mjs` (outputs `shaderpack/build/TheBack-Shaders-Cinema-GL43.zip` and `shaderpack/build/TheBack-Shaders-Compat-GL41.zip`, asserts each `< 15 MB`, asserts `Compat-GL41` contains ZERO `.csh`, ZERO `.gsh`, ZERO `bufferObject`, ZERO `image.`, ZERO `voxelizeLightBlocks`, ZERO `shadow.culling = reversed`, ZERO `#version 430`!)
- Create: `shaderpack/test/shader-zips.test.mjs`

**Interfaces:**
- Consumes: Complete `shaderpack/shaders/` from Slices 6A–6G.
- Produces: Both release-ready shader pack zips (`< 15 MB` each) + automated contract tests.

- [ ] **Step 1: Write failing test `shaderpack/test/shader-zips.test.mjs`**

Assert:
1. `TheBack-Shaders-Cinema-GL43.zip` and `TheBack-Shaders-Compat-GL41.zip` both exist and each is **`< 15 * 1024 * 1024` bytes**.
2. `Compat-GL41.zip` contains:
   - **ZERO** `.csh` files and **ZERO** `.gsh` files.
   - **ZERO** occurrences of `bufferObject.`, `image.`, `CUSTOM_IMAGES`, `SSBO`, `COMPUTE_SHADERS`, `REVERSED_CULLING`, `voxelizeLightBlocks`, `shadow.culling = reversed`, `#version 430`, `imageStore`, `atomicAdd`, `imageAtomicOr`.
   - Every `.vsh`/`.fsh` begins with `#version 410 core`.
   - GPL-3.0 & SpacePotato/Herr Chaos/MetaOne credit header in `shaders.properties`.
3. `Cinema-GL43.zip` contains `begin.csh`, `shadowcomp.csh`, `composite2.csh`, `image.voxelImg` (`r32ui`) & `image.birdMaskImg` (`r8`, 2 `<= 16`), `bufferObject.0` and `bufferObject.1` (indices `<= 12`), and every shader begins with `#version 430 core`.
4. **ZERO** legacy `gl_Vertex`, `gl_ModelViewMatrix`, `gl_MultiTexCoord0`, `ftransform`, `gl_FragColor` in EITHER zip!

- [ ] **Step 2: Implement the GL 4.1 fallback branches, Iris profile presets (with `// [values]` GLSL option annotations!), and dual-zip packaging in `shaderpack/build-shaders.mjs`**

Exact profile presets (**CRITICAL Iris syntax:** every integer option MUST declare `// [allowed values]` on its `#define` line in GLSL so Iris recognizes it as a configurable option, and boolean flags checked with `#if FLAG == 1` use `0`/`1` values rather than `#ifdef`!):
- **Cinema GL43:**
  - `profile.CINEMA`: `POM_STEPS=75`, `SSAO_SAMPLES=25`, `GRASS_SHELLS=32`, `MOTION_BLUR_SAMPLES=51`, `SSR_STEPS=175`, `VOLUMETRIC_LIGHT=1`, `PUDDLES=1`, `LEVEL1_FOG=1`
  - `profile.HIGH`: `POM_STEPS=32`, `SSAO_SAMPLES=16`, `GRASS_SHELLS=16`, `MOTION_BLUR_SAMPLES=25`, `SSR_STEPS=100`, `VOLUMETRIC_LIGHT=1`, `PUDDLES=1`, `LEVEL1_FOG=1`
- **Compat GL41:**
  - `profile.MEDIUM`: `POM_STEPS=0`, `SSAO_SAMPLES=10`, `GRASS_SHELLS=16`, `MOTION_BLUR_SAMPLES=16`, `SSR_STEPS=90`, `VOLUMETRIC_LIGHT=1`, `PUDDLES=1`, `LEVEL1_FOG=1`
  - `profile.PERFORMANCE`: `POM_STEPS=0`, `SSAO_SAMPLES=0`, `GRASS_SHELLS=8`, `MOTION_BLUR_SAMPLES=0`, `SSR_STEPS=48`, `VOLUMETRIC_LIGHT=0`, `PUDDLES=1`, `LEVEL1_FOG=1`

- [ ] **Step 3: Run builder, zip contract test, and full GLSL matrix CI**

Run:
```powershell
node shaderpack/build-shaders.mjs && node --test shaderpack/test/*.test.mjs && pwsh -File tools/glsl-matrix-check.ps1
```
Expected: ALL tests PASS, 0 GLSL errors, 0 GLSL warnings across ALL 4 profiles × ALL 8 dimensions!

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/ tools/glsl-matrix-check.*
git commit -m "feat(shaders): build Compat GL4.1 pack, Iris presets, and full dual-profile GLSL validation"
```

**Task Test:** `node shaderpack/build-shaders.mjs && node --test shaderpack/test/*.test.mjs && pwsh -File tools/glsl-matrix-check.ps1` exits `0`.

**Task Review Checklist:**
- [ ] `Compat-GL41.zip` contains ZERO `.csh`, ZERO `.gsh`, ZERO `bufferObject.`, ZERO `image.`, ZERO `#version 430`.
- [ ] 2D L0 shadow fallback clips on world-space `vWorldPos.y >= 25.0` (fixing Bug #6!).
- [ ] Both `Cinema-GL43.zip` and `Compat-GL41.zip` are `< 15 MB` and include GPL-3.0 + SpacePotato attribution.

---

### Task 6H.2: Mandatory Real-Client Iris `1.21.11` Visual QA Matrix (`docs/visual-qa-matrix.md`)

**Files:**
- Create: `docs/visual-qa-matrix.md`
- Create: `docs/screenshots/phase-6/` (real Iris `1.21.11` screenshots from BOTH `Cinema-GL43` and `Compat-GL41`, launched with `-Dshaders.debug.save=true`!)

- [ ] **Step 1: Capture and verify ALL 16 mandatory real-client scenes in `Cinema-GL43` AND key scenes in `Compat-GL41`**

Every row in `docs/visual-qa-matrix.md` must link a real screenshot in `docs/screenshots/phase-6/` and confirm `0` Iris errors in `logs/latest.log`:
1. `01-overworld-clean.png` — Overworld untouched (no VHS, no corrupted blocks)
2. `02-level0-fluorescent-shadows.png` — Warm yellow `(1.0, 0.9412, 0.3922)` glow + crisp 3D maze-wall shadows + seamless carpet/bricks + clean VHS
3. `03-level0-blackout-flashlight.png` — Blackout pitch dark + dual-cone slerped flashlight + zero wall bleed
4. `04-level0-emergency-light.png` — Lever ON rotating red `50°` searchlights + pure red bloom
5. `05-level0-cutscene-title.png` — Fall Cutscene Phase 3 (decomposed horizontal corridor gaze + sideways roll, clean exposure)
6. `06-level1-concrete-puddles-mist.png` — 8×8 seamless concrete + `20×` HDR puddles + `Y=21.75` drifting mist
7. `07-level1-blackout-smiler-glitch.png` — Blackout + glowing Smiler + glitch distortion/pixelation
8. `08-level2-blue-tubes-warp.png` — HDR cool blue thin tubes + `/backroomsevent warp` Z-twist corridor
9. `09-poolrooms-noon-water-shafts.png` — Noon sky + 7×7 PCF shadows + water refraction/SSR/caustics + 150-step sun shafts
10. `10-poolrooms-sunset-midnight.png` — Sunset orange/cyan water glow & midnight stars
11. `11-inffield-grass-birds-fog.png` — Shell-raymarched green 3D grass + white fog + boid birds
12. `12-level324-cones-puddles-grass.png` — 9 gas-station cones + ground haze + rust 3D grass excluding road & gas station + dry interior
13. `13-level324-lightning-flash.png` — Lightning bolt bypassing black distance fog (`lightningBoltPosition.w > 0.5`)
14. `14-respawn-youcantescape-static.png` — `you_cant_escape.png` RGB split + entity `StaticTimer` on player model
15. `15-skinwalker-jumpscare.png` — `CreepyFace1` / `CreepyFace2` + flash
16. `16-compat-gl41-level0-poolrooms.png` — `TheBack-Shaders-Compat-GL41.zip` loaded cleanly with `R` live-reload (0 errors!)

- [ ] **Step 2: Commit Visual QA Matrix & Screenshots**

```powershell
git add docs/visual-qa-matrix.md docs/screenshots/phase-6/
git commit -m "docs: record verified Phase 6 Iris 1.21.11 Cinema GL4.3 and Compat GL4.1 Visual QA matrix"
```

**Task Test:** `Test-Path docs/visual-qa-matrix.md` AND `(Get-ChildItem docs/screenshots/phase-6/*.png).Count -ge 16`.

**Task Review Checklist:**
- [ ] All 16 required screenshots are captured from real Iris `1.21.11` (zero fabricated or unverified claims!).
- [ ] Every scene verified with zero `Iris` errors in `logs/latest.log` (`-Dshaders.debug.save=true`).
- [ ] `R` live-reload works cleanly on both `Cinema-GL43` and `Compat-GL41`.

---

## Phase 6H Test Gate

1. `node shaderpack/build-shaders.mjs && node --test shaderpack/test/*.test.mjs && pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Both `TheBack-Shaders-Cinema-GL43.zip` and `TheBack-Shaders-Compat-GL41.zip` are `< 15 MB`.
3. `(Get-ChildItem docs/screenshots/phase-6/*.png).Count -ge 16`.

## Phase 6H Review Gate

- [ ] All 16 rows in `docs/visual-qa-matrix.md` are verified with real Iris `1.21.11` screenshots (`-Dshaders.debug.save=true` clean, live `R` reload clean!).
- [ ] Zero invented CRT scanlines, tracking bars, or dark vignette active by default.
- [ ] All 17 upstream shader bugs in `project.md` §11.6 match their exact documented ruling.
