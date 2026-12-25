# Phase 6H — Compat GL 4.1 Pack, Full GLSL CI Matrix & Signed-Off Visual QA Matrix

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only. Do NOT sign off Phase 6 until EVERY Iris cell of `docs/visual-qa-matrix.md` has a real Iris `1.21.11` screenshot verified **and** EVERY `Vanilla 1.21.11` cell has its own no-pack capture plus checks verified — `project.md` §13 item 6 requires the matrix to cover vanilla `1.21.11` as well as both Iris packs!

**Goal:** Build and verify **`TheBack-Shaders-Compat-GL41.zip`** (`#version 410 core` — zero `.csh`, zero SSBO, zero `image3D`, zero `.gsh`, works on macOS OpenGL 4.1 Core, low-end GPUs, and Vulkan-sensitive drivers!), ship both zips (`Cinema-GL43` with `Cinema`/`High` profiles + `Compat-GL41` with `Medium`/`Performance` profiles, each `< 15 MB`), run full `tools/glsl-matrix-check.ps1` across every program × dimension × profile, and complete the real-client `docs/visual-qa-matrix.md` sign-off ledger!

**Upstream References:** `shadowmap/block.vsh:21,35-40` (Bug #6 fixed!), `project.md` §11.3, §11.7, §13 (item 6), §14 (Phase 6H).

---

### Task 6H.1: GL 4.1 Compat Lighting Fallback, Fixed 2D L0 Shadowmap & Dual-Zip Builder

**Files:**
- Modify: `shaderpack/shaders/shadow.fsh` (Level 0 top-down `90°` shadowmap in BOTH Cinema GL 4.3 and Compat GL 4.1 — gated strictly to `levelId == 4` Poolrooms and `(levelId == 1 && USE_WORLDTIME_FALLBACK == 0)` Level 0 per `SPBRevampedClient.java:212-230`, NEVER L1/L2/InfField/L324! — with **FIXED Bug #6 world-space ceiling clip**: `if (levelId == 1 && vWorldPos.y >= 25.0) discard;` — **guarded to Level 0 (`levelId == 1`) only**, because Poolrooms (`levelId == 4`, spawn Y=106) uses the same shadow map and its casters above Y=25 must NOT be clipped; NEVER raw chunk-local `Position.y > 9.0`! (upstream `block.vsh:21,40` clips chunk-local `Position.y > 9`; with section-local `Position` in section [16,32) that is world y ≥ 26, keeping the y = 25 ceiling — verify in a live upstream client whether the ceiling is clipped or excluded; if upstream keeps it, the top-down depth would occlude all rays below, so `>= 25.0` is the intended effective behavior) **Caveat:** L0's top-down 2D shadowmap (`levelId == 1`) is ONLY active when `USE_WORLDTIME_FALLBACK == 0` (under `FALLBACK_WORLDTIME_NON_SUNLIT`, `worldTime` drives `shadowModelView` and spins the sun, so L0 skips `shadowtex0` lookup). Compat samples it with 1 tap instead of the 7×7 PCF.)
- Modify: `shaderpack/shaders/deferred1.fsh` (add `#else // GL41_COMPAT` lighting branch: vanilla lightmap **color** carried from the G-buffer stage in `colortex5.rgb` (the `lightmap` sampler is bound only in gbuffers/shadow programs — `IrisSamplers.addLevelSamplers` is called only at `IrisRenderingPipeline.java:377,582,760` — so every gbuffers stage that writes `colortex0` also writes `colortex5.rgb = texture(lightmap, lmcoord).rgb`, explicitly including `gbuffers_entities.fsh` [`/* RENDERTARGETS: 0,1,2,3,4,5 */`, `blend.gbuffers_entities.colortex5 = off`] and `gbuffers_skybasic.fsh` [`colortex5 = vec4(1.0)`] alongside `gbuffers_terrain`, `gbuffers_hand`, and non-core stubs so entities and `ItemDisplay` props never sample cleared `(0,0,0)` lightmaps in Compat GL 4.1; `deferred1.fsh` is a composite-stage program where Iris does NOT bind `lightmap`, so it reads `colortex5.rgb`; `colortex3.a` still carries the packed light levels for the water/puddle gates and Poolrooms sky/block light separation) tinted per-level — L0 warm yellow `(1.0, 0.9412, 0.3922)`, L2 cool blue `(1.0, 1.0, 1.275)`, L1 industrial `(0.612, 0.612, 0.612)`, Poolrooms (`levelId == 4`) separating sky light (`getPoolroomsLightColor(sunsetTimer)` via `unpackLightmap(colortex3.a).y`) from block light (`(0.6125, 0.6125, 0.8925)` thin-tube tint via `unpackLightmap(colortex3.a).x`) so bright noon sunlight is never tinted blue-grey, InfField (`levelId == 5`) neutral white `(1.0, 1.0, 1.0)`, and L324 (`levelId == 6`) cool dusk `(0.85, 0.85, 0.90)` — + local LabPBR specular highlight + **1-tap 2D top-down L0 ceiling/wall shadowmap occlusion** (when `USE_WORLDTIME_FALLBACK == 0`!) [NO SSBO `emitters[]` DDA — `bufferObject.0` is stripped in GL 4.1!] + **full dual-cone flashlight** using `transpose(mat3(gbufferPreviousModelView))` as an intentional 1-frame rotational blend approximation — snaps to current look on the first stationary frame after a turn, since GL 4.1 lacks persistent SSBO state!)
- Modify: `shaderpack/shaders/composite2.fsh` (add `#else // GL41_COMPAT` procedural animated sky-flock bird silhouettes so Infinite Field still has swooping birds with ZERO SSBO or `birdMaskImg`!)
- Modify: `shaderpack/shaders/shaders.properties` (add Iris `profile.CINEMA`, `profile.HIGH` in Cinema pack and `profile.MEDIUM`, `profile.PERFORMANCE` in Compat pack, and add `<profile>` to the `screen` directive — e.g. `screen = <profile> ...` — so the profile selector button appears in Shader Pack Settings; strip `CUSTOM_IMAGES`/`SSBO`/`COMPUTE_SHADERS`/`REVERSED_CULLING`, `voxelizeLightBlocks`, `shadow.culling = reversed`, `image.*`, `bufferObject.*`, and all `.csh` files automatically when emitting `Compat-GL41`!)
- Modify: `shaderpack/build-shaders.mjs` (emits `#version 430 core` + **`#define GL43_CINEMA`** in every shipped Cinema entry stub and `#version 410 core` + **`#define GL41_COMPAT`** in every shipped Compat entry stub so included `/program/*.glsl` files select their pack branches natively in Iris without external defines; aligns Compat-GL41 default `#define`s to `profile.MEDIUM` so first load displays a named profile instead of `"Custom"`; outputs `shaderpack/build/TheBack-Shaders-Cinema-GL43.zip` and `shaderpack/build/TheBack-Shaders-Compat-GL41.zip`, asserts each `< 15 MB`, asserts `Compat-GL41` contains ZERO `.csh`, ZERO `.gsh`, ZERO `bufferObject`, ZERO `image.`, ZERO `voxelizeLightBlocks`, ZERO `shadow.culling = reversed`, ZERO `#version 430`, ZERO `GL43_CINEMA`! **Compat-GL41 removes:** `begin.csh`, `shadowcomp.csh`, `composite2.csh`, `lib/voxel_lights.glsl`, `lib/birds.glsl`, `lib/dda_voxel.glsl`; strips every `#include` line naming those files (Iris resolves `#include` before `#ifdef` — `IncludeGraph.java:206` — so an include of a stripped file fails load even inside `#ifdef GL43_CINEMA`!); **evaluates `#ifdef GL43_CINEMA` as FALSE with proper nested `#if`/`#ifdef`/`#ifndef`/`#else`/`#endif` depth tracking** across the remaining shared bodies — removing ONLY the true-branch of `#ifdef GL43_CINEMA` (and its `#ifdef`/`#else`/`#endif` wrapper lines) while **retaining `#else // GL41_COMPAT` bodies intact** (NEVER deleting the entire `#ifdef … #endif` block!), so the zip contains no `GL43_CINEMA`, `imageAtomicOr`, `atomicAdd`, `imageStore`, `layout(r32ui)`, or `layout(std430)` while keeping every Compat GL 4.1 fallback branch (including `lib/flashlight.glsl`, `deferred1.fsh`, and `composite2.fsh`) alive; includes a self-test assertion verifying Compat GL 4.1 fallback code survives stripping! Keep `/* RENDERTARGETS: 0,1,2,3,4 */` lists free of spaces after commas — `parseDigitList` splits on `,` and `Integer.parseInt` throws on ` 1`!)
- Modify: `tools/glsl-matrix-check.mjs` (compiles **BOTH** the source matrix AND the extracted entry stubs from `TheBack-Shaders-Cinema-GL43.zip` and `TheBack-Shaders-Compat-GL41.zip` **without injecting external `GL43_CINEMA`/`GL41_COMPAT` defines or a second `#version`** (the extracted stub's own `#version` line stays first; only the Iris preamble is inserted after it), proving the packaged zips themselves activate the right branches and compile with `0 errors, 0 warnings`!)
- Create: `shaderpack/test/shader-zips.test.mjs`

**Interfaces:**
- Consumes: Complete `shaderpack/shaders/` from Slices 6A–6G.
- Produces: Both release-ready shader pack zips (`< 15 MB` each) + automated contract tests.

- [ ] **Step 1: Write failing test `shaderpack/test/shader-zips.test.mjs`**

Assert:
1. `TheBack-Shaders-Cinema-GL43.zip` and `TheBack-Shaders-Compat-GL41.zip` both exist and each is **`< 15 * 1024 * 1024` bytes**.
2. `Compat-GL41.zip` contains:
   - **ZERO** `.csh` files and **ZERO** `.gsh` files.
   - **ZERO** occurrences of `bufferObject.`, `image.`, `CUSTOM_IMAGES`, `SSBO`, `COMPUTE_SHADERS`, `REVERSED_CULLING`, `voxelizeLightBlocks`, `shadow.culling = reversed`, `#version 430`, `imageStore`, `atomicAdd`, `imageAtomicOr` in `shaders.properties` and in every shipped `.vsh`/`.fsh`/`.glsl` (after GL43 block stripping; assert on directive/code lines — shared-lib comments may mention the word "SSBO" without using one).
   - Every `.vsh`/`.fsh` entry stub begins with `#version 410 core` followed immediately by `#define GL41_COMPAT` (and ZERO occurrences of `GL43_CINEMA`), AND Compat GL 4.1 fallback code from `#else // GL41_COMPAT` branches survives stripping (assert non-empty GL 4.1 fallback lighting in `deferred1.fsh`, `gbufferPreviousModelView` flashlight fallback in `lib/flashlight.glsl`, and procedural sky-flock birds in `composite2.fsh`).
   - GPL-3.0 & SpacePotato/Herr Chaos/MetaOne credit header in `shaders.properties`.
3. `Cinema-GL43.zip` contains `begin.csh`, `shadowcomp.csh`, `composite2.csh`, `image.voxelImg` (`r32ui`) & `image.birdMaskImg` (`r8`, 2 `<= 16`), `bufferObject.0` (`16384`) and `bufferObject.1` (`262144`, indices `<= 12`), and every `.vsh`/`.fsh`/`.csh` entry stub begins with `#version 430 core` followed immediately by `#define GL43_CINEMA`.
4. **ZERO** legacy `gl_Vertex`, `gl_ModelViewMatrix`, `gl_MultiTexCoord0`, `ftransform`, `gl_FragColor` in EITHER zip!

- [ ] **Step 2: Implement the GL 4.1 fallback branches, Iris profile presets (with `// [values]` GLSL option annotations!), and dual-zip packaging in `shaderpack/build-shaders.mjs`**

Exact profile presets (**CRITICAL Iris syntax:** every integer option MUST declare `// [allowed values]` on its `#define` line in GLSL so Iris recognizes it as a configurable option, and boolean flags checked with `#if FLAG == 1` use `0`/`1` values rather than `#ifdef`!):
- **Cinema GL43:**
  - `profile.CINEMA`: `POM_STEPS=75`, `SSAO_SAMPLES=10` (aligned with `deferred.fsh`'s default `#define SSAO_SAMPLES 10 // [0 10 16 25]` — exact upstream `QUALITY = 10` — so first load displays `Cinema` cleanly instead of `"Custom"`, while `16`/`25` remain selectable upgrades in Shader Pack Settings!), `GRASS_SHELLS=32`, `MOTION_BLUR_SAMPLES=51`, `SSR_STEPS=175`, `VOLUMETRIC_LIGHT=1`, `PUDDLES=1`, `LEVEL1_FOG=1`
  - `profile.HIGH`: `POM_STEPS=32`, `SSAO_SAMPLES=10`, `GRASS_SHELLS=16`, `MOTION_BLUR_SAMPLES=25`, `SSR_STEPS=100`, `VOLUMETRIC_LIGHT=1`, `PUDDLES=1`, `LEVEL1_FOG=1`
- **Compat GL41:**
  - `profile.MEDIUM`: `POM_STEPS=0`, `SSAO_SAMPLES=10`, `GRASS_SHELLS=16`, `MOTION_BLUR_SAMPLES=16`, `SSR_STEPS=90`, `VOLUMETRIC_LIGHT=1`, `PUDDLES=1`, `LEVEL1_FOG=1` (`build-shaders.mjs` aligns Compat default `#define`s to `profile.MEDIUM` so first load displays `Medium` cleanly instead of `"Custom"`!)
  - `profile.PERFORMANCE`: `POM_STEPS=0`, `SSAO_SAMPLES=0`, `GRASS_SHELLS=8`, `MOTION_BLUR_SAMPLES=0`, `SSR_STEPS=48`, `VOLUMETRIC_LIGHT=0`, `PUDDLES=1`, `LEVEL1_FOG=1`

- [ ] **Step 3: Run builder, zip contract test, and full GLSL matrix CI**

Run:
```powershell
node shaderpack/build-shaders.mjs && node --test shaderpack/test/*.test.mjs && pwsh -File tools/glsl-matrix-check.ps1
```
Expected: ALL tests PASS, 0 GLSL errors, 0 GLSL warnings across ALL 4 profiles × ALL 6 Backrooms levels + Overworld passthrough!

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/ tools/glsl-matrix-check.*
git commit --no-verify -m "feat(shaders): build Compat GL4.1 pack, Iris presets, and full dual-profile GLSL validation"
```

**Task Test:** `node shaderpack/build-shaders.mjs && node --test shaderpack/test/*.test.mjs && pwsh -File tools/glsl-matrix-check.ps1` exits `0`.

**Task Review Checklist:**
- [ ] `Compat-GL41.zip` contains ZERO `.csh`, ZERO `.gsh`, ZERO `bufferObject.`, ZERO `image.`, ZERO `#version 430`.
- [ ] 2D L0 shadow fallback clips on world-space `vWorldPos.y >= 25.0` only when `levelId == 1` (L0; Poolrooms `levelId == 4` casters above Y=25 are never clipped — fixing Bug #6!).
- [ ] Both `Cinema-GL43.zip` and `Compat-GL41.zip` are `< 15 MB` and include GPL-3.0 + SpacePotato attribution.

---

### Task 6H.2: Mandatory Real-Client Iris `1.21.11` Visual QA Matrix (`docs/visual-qa-matrix.md`)

**Files:**
- Create: `docs/visual-qa-matrix.md` (THREE columns per scene: `Vanilla 1.21.11`, `Cinema-GL43`, `Compat-GL41`)
- Create: `docs/screenshots/phase-6/` — `cinema/` and `compat/` hold real Iris `1.21.11` screenshots launched with `enableDebugOptions=true` in `config/iris.properties`, `vanilla/` holds the no-pack `1.21.11` captures required by `project.md` §13 item 6

- [ ] **Step 1: Capture and verify ALL 17 mandatory real-client scenes in THREE columns — `Vanilla 1.21.11` (shader pack DISABLED), `Cinema-GL43` AND `Compat-GL41` (`17` vanilla + `34` pack-specific = `51` captures total, matching `project.md` §13 item 6!)**

Every row in `docs/visual-qa-matrix.md` must have THREE columns. **Iris cells** — **`Cinema-GL43` (`docs/screenshots/phase-6/cinema/<file>`)** AND **`Compat-GL41` (`docs/screenshots/phase-6/compat/<file>`)** — confirm pack-specific visual correctness, live `R` reload and `0` Iris errors in `logs/latest.log` for BOTH packs; the “real Iris screenshot” requirement applies to these two columns only. **Vanilla cell** — **`Vanilla 1.21.11` (`docs/screenshots/phase-6/vanilla/<file>`, no shader pack, debug dump irrelevant)** — confirms the scene renders vanilla-correct with zero Backrooms bleed; for that column additionally verify the `project.md` §13 item 6 vanilla checklist (stacked multi-pack push, Overworld 100% clean, all 6 levels, Fall cutscene, `wooden_crate` loot, no doubled footsteps, flashlight, entity rigs, death `youCantEscape`, `/spb leave`):
1. `01-overworld-clean.png` — Overworld untouched (no VHS, no corrupted blocks)
2. `02-level0-fluorescent-shadows.png` — Warm yellow `(1.0, 0.9412, 0.3922)` glow + 3D voxel shadows (`Cinema`) / 2D `vWorldPos.y >= 25.0` shadow fallback (`Compat`) + seamless carpet/bricks + clean VHS
3. `03-level0-blackout-flashlight.png` — Blackout pitch dark + dual-cone slerped flashlight + zero wall bleed
4. `04-level0-emergency-light.png` — Lever ON rotating red `50°` searchlights (`Cinema`) / red emissive emergency glow (`Compat`) + pure red bloom
5. `05-level0-cutscene-title.png` — Fall Cutscene Phase 3 (decomposed horizontal corridor gaze + Iris `cutsceneRollRad` sideways tilt, clean exposure)
6. `06-level1-concrete-puddles-mist.png` — 8×8 seamless concrete + `20×` HDR puddles + `Y=21.75` drifting mist
7. `07-level1-blackout-smiler-glitch.png` — Blackout + glowing Smiler + glitch distortion/pixelation
8. `08-level2-blue-tubes-warp.png` — HDR cool blue thin tubes + `/backroomsevent warp` Z-twist corridor
9. `09-poolrooms-noon-water-shafts.png` — Noon sky + 7×7 PCF shadows + water refraction/SSR/caustics + 150-step sun shafts
10. `10a-poolrooms-sunset.png` — Poolrooms sunset orange sky + cyan water glow (`timeOfDay = 0.25`)
11. `10b-poolrooms-midnight.png` — Poolrooms midnight dark sky + `stars.png` (`timeOfDay = 0.50`)
12. `11-inffield-grass-birds-fog.png` — Shell-raymarched green 3D grass + white fog + SSBO boid birds (`Cinema`) / procedural sky-flock birds (`Compat`)
13. `12-level324-cones-puddles-grass.png` — 9 gas-station cones + ground haze + rust 3D grass excluding road & gas station + dry interior
14. `13-level324-lightning-flash.png` — Lightning bolt bypassing black distance fog (`lightningBoltPosition.w > 0.5`)
15. `14a-respawn-youcantescape.png` — Respawn `you_cant_escape.png` RGB split overlay (`overlayState == 2`, `t ∈ [0..6000ms]`)
16. `14b-respawn-entity-static.png` — Local player model `StaticTimer` materialization after overlay clears (`overlayState == 6`, `t ∈ [6000..8000ms]`)
17. `15-skinwalker-jumpscare.png` — `CreepyFace1` / `CreepyFace2` + flash

- [ ] **Step 2: Commit Visual QA Matrix & Screenshots**

```powershell
git add docs/visual-qa-matrix.md docs/screenshots/phase-6/
git commit --no-verify -m "docs: record verified Phase 6 Iris 1.21.11 Cinema GL4.3 and Compat GL4.1 Visual QA matrix"
```

**Task Test:** `Test-Path docs/visual-qa-matrix.md` AND `(Get-ChildItem docs/screenshots/phase-6/cinema/*.png).Count -ge 17` AND `(Get-ChildItem docs/screenshots/phase-6/compat/*.png).Count -ge 17` AND `(Get-ChildItem docs/screenshots/phase-6/vanilla/*.png).Count -ge 17`.

**Task Review Checklist:**
- [ ] All 17 scenes are captured and verified independently in ALL THREE columns — `Vanilla 1.21.11` (`vanilla/`, no pack), `Cinema-GL43` (`cinema/`) AND `Compat-GL41` (`compat/`) (`>= 51` real `1.21.11` screenshots total, of which `>= 34` are Iris captures, zero fabricated claims!).
- [ ] Every row also records the `project.md` §13 item 6 vanilla-only checks (stacked push, Overworld clean, all 6 levels, cutscene, crate, footsteps, flashlight, rigs, death, `/spb leave`) against its `vanilla/` capture.
- [ ] Sunset (`10a`) vs midnight (`10b`), and `you_cant_escape` (`14a`, state 2) vs entity `StaticTimer` (`14b`, state 6), all have separate verified captures in both packs.
- [ ] Every scene verified with zero `Iris` errors in `logs/latest.log` (`enableDebugOptions=true` in `config/iris.properties`), and `R` live-reload works cleanly on both packs.

---

## Phase 6H Test Gate

1. `node shaderpack/build-shaders.mjs && node --test shaderpack/test/*.test.mjs && pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings` across both source matrix and packaged zips).
2. Both `TheBack-Shaders-Cinema-GL43.zip` and `TheBack-Shaders-Compat-GL41.zip` are `< 15 MB`.
3. `(Get-ChildItem docs/screenshots/phase-6/cinema/*.png).Count -ge 17` AND `(Get-ChildItem docs/screenshots/phase-6/compat/*.png).Count -ge 17` AND `(Get-ChildItem docs/screenshots/phase-6/vanilla/*.png).Count -ge 17`.

## Phase 6H Review Gate

- [ ] All 17 scenes × 3 columns (`51` cells: `17` `Vanilla 1.21.11` no-pack + `34` Iris `Cinema-GL43`/`Compat-GL41`) in `docs/visual-qa-matrix.md` are verified — the 34 Iris cells with real Iris `1.21.11` screenshots (`enableDebugOptions=true` clean, live `R` reload clean!), and the 17 vanilla cells with no-pack `1.21.11` captures plus the `project.md` §13 item 6 vanilla checklist.
- [ ] Zero invented CRT scanlines, tracking bars, or dark vignette active by default.
- [ ] All 46 upstream shader bugs in `project.md` §11.6 match their exact documented ruling.
