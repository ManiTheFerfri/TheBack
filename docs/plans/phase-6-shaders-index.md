# Phase 6 — Iris Cinema Shader Pack Index (`6A–6H`)

> **For agentic workers:** Phase 6 is half the project. **NEVER** try to implement multiple shader slices in one shot! Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, THIS index file, and **ONE** slice file (`phase-6a` through `phase-6h`) at a time. After EVERY slice, run `.tools/glslangValidator.exe` AND live-reload in Iris `1.21.11` (`R` key with `enableDebugOptions=true` in `config/iris.properties`) before advancing!

**Goal:** Port SpacePotatoee's complete Veil deferred cinema pipeline (all 10 photorealistic ingredients + all 46 audited shader bug rulings from `project.md` §11.6) to an optional, live-reloading **Iris `1.21.11` Core-Profile** shader pack shipping two builds from one shared `/shaders/lib/` codebase:
1. **`TheBack-Shaders-Cinema-GL43.zip`** (`#version 430 core`, Windows/Linux OpenGL 4.3+)
2. **`TheBack-Shaders-Compat-GL41.zip`** (`#version 410 core`, macOS / low-end / zero compute, zero SSBO, zero `image3D`, zero `.gsh`)

**Spec:** [`project.md`](../../project.md) §11 (complete §11.1–§11.7).

---

## Mandatory Shared Shader Contracts (All Slices `6A–6H`)

### 1. Core Profile & Iris Compatibility Rules
- **Cinema GL 4.3:** Every `.vsh`, `.fsh`, `.csh` starts with `#version 430 core`.
- **Compat GL 4.1:** Every `.vsh`, `.fsh` starts with `#version 410 core` (generated cleanly via `shaderpack/build-shaders.mjs` stripping GL 4.3 compute/SSBO/image3D blocks behind `#ifdef GL43_CINEMA`!).
- **FORBIDDEN everywhere:** `gl_Vertex`, `gl_Color`, `gl_Normal`, `gl_MultiTexCoord0`, `gl_ModelViewMatrix`, `gl_ProjectionMatrix`, `gl_TextureMatrix`, `ftransform()`, `gl_FragColor`, `gl_FragData[]`, `texture2D()`, `varying`, `attribute`.
- **REQUIRED Core inputs:** `vaPosition`, `vaColor`, `vaUV0`, `vaUV2`, `vaNormal`, `at_tangent`, `at_midBlock`, `mc_Entity`, `mc_midTexCoord`, `chunkOffset`, `modelViewMatrix`, `projectionMatrix`, `normalMatrix`, explicit `layout(location = N) out vec4 ...;` paired with `/* RENDERTARGETS: ... */`.
- **NO hallucinated effects:** CRT scanlines, VHS tracking bars, dark vignette, and idle pixelation are **NOT** in upstream `vhs_post.fsh` and MUST remain **OFF** by default!

### 2. Time Scaling Contract (CRITICAL — Prevent 1200× Speed Bugs!)
Minecraft's core `GameTime` wraps `[0, 1)` every `24,000` ticks = **`1,200.0` seconds**. Iris's `frameTimeCounter` counts **seconds** and wraps at `3600 s` (`SystemTimeUniforms.java:89-90`), so wrap it to the 1200 s `GameTime` period:
Always compute `gameTime` via `shaders/lib/common.glsl`:
```glsl
float getGameTime() {
    return mod(frameTimeCounter, 1200.0) / 1200.0;
}
```
Use `getGameTime()` everywhere upstream used `GameTime` (`* 10.0`, `* 40.0`, `* 50.0`, `* 70.0`, `* 100.0`, `* 2000.0`, `* 3000.0`, `* 5000.0`) so clouds, water, caustics, mist, grass wind, and VHS grain animate at exact 1:1 upstream speed!

### 3. Shared Render Target Contract (`colortex0..6`)
Declared via format comments in `shaders/lib/buffers.glsl`, **MANDATORILY `#include "/lib/buffers.glsl"` inside `gbuffers_terrain.fsh` (and/or `deferred*.fsh` / `composite*.fsh` / `shadow.fsh`) from Phase 6A onward** (so `colortex0..6` NEVER silently default to clamped `RGBA8` in Slices 6A–6C; Iris `ShaderPack.java:297-318` runs `JcppProcessor` before directive parsing and scans all `ProgramId.values()`, and keeping `buffers.glsl` included in `gbuffers_terrain.fsh` keeps buffer formats explicit alongside the G-buffers):
```glsl
/*
const int colortex0Format = RGBA16F; // Main HDR scene color
const int colortex1Format = RGBA16F; // View-space normal (xyz) + LabPBR smoothness (w)
const int colortex2Format = RGBA8;   // Raw albedo (rgb) + matId / 255.0 (a)
const int colortex3Format = RGBA16F; // LabPBR (R=F0, G=porosity/SSS, B=emissive, A=(blockLight*16+skyLight)/255 lightmap pack)
const int colortex4Format = RGBA16F; // R=SSAO (deferred.fsh), G=isEntity (1.0 from gbuffers_entities), B=handMask (written before deferred!), A=reserved
const int colortex5Format = RGBA16F; // G-buffer sampled vanilla lightmap rgb carried into deferred1.fsh; overwritten by HDR bloom highlight & 2-pass blur in composite3..5
const int colortex6Format = RGBA16F; // Translucent color (rgb) + signed alpha (a>0: water vBlockId==207, a<0: non-water translucency; alpha<0.001 discarded), written AFTER deferred1!
const bool colortex4Clear = true;
const bool colortex5Clear = true;
const bool colortex6Clear = true;
*/
```

### 4. Exact Stage Execution Map (True Iris Pipeline Order!)
| Stage | File(s) | Writes | Slice |
|---|---|---|---|
| Frame init (GL43) | `begin.csh` (`workGroups = ivec3(1,1,1)`) | Resets `bufferObject.0` `emitterCount = 0u` & `shadowPassRan = 0u`, accumulates `emergencyAngle`, & updates persistent `laggedFlashlightDir` | 6C |
| Shadow + Voxel | `shadow.{vsh,fsh}` (`voxelDistance = 64.0`) | `shadowtex0/1` (`2048×2048`, L0 `vWorldPos.y >= 25.0` ceiling clip) + `voxelImg` (`128×64×128` `r32ui`) + SSBO 0 emitters (terrain `renderStage` only; `emergency_light` `19, 20, 27..31` & `ceiling_light` `16` harvested from `minecraft:light[level=3..10]`, NOT opaque `note_block`) | 6C / 6D |
| Shadow compute (GL43) | `shadowcomp.csh` (`workGroups = ivec3(1,1,1)`) | Sets `shadowPassRan = 1u`, clamps `emitterCount <= 256u`, precomputes emergency rotations | 6C |
| Terrain G-buffer | `gbuffers_terrain.{vsh,fsh}` | `colortex0,1,2,3,5` (multi-block PBR + 75-step POM + L2 warp + lightmap carry) | 6A / 6B / 6G |
| Entity G-buffer | `gbuffers_entities.{vsh,fsh}` (`blend.colortex{1,2,3,4,5}=off`) | `colortex0,1,2,3,4,5` (`colortex4.g = 1.0` `isEntity` flag, `colortex5` lightmap carry; LabPBR `ItemDisplay`s incl. `emergency_light` via `_s.b = 253/255` → `matId = 19`, Smiler, SkinWalker head `_s` sentinel jitter, L2 world-space warp, `current_player` `StaticTimer`) | 6A / 6B / 6G |
| Sky & Hand (opaque) | `gbuffers_skybasic.{vsh,fsh}`, `gbuffers_hand.{vsh,fsh}` | `gbuffers_skybasic`: `colortex0,2,5` (Poolrooms sky `mat=15`, `colortex5=vec4(1.0)`); `gbuffers_hand`: `colortex0,1,2,3,4,5` (`SHOW_HANDS 1` default — `DontRenderHandMixin` only hides bare empty arm, NOT held items; `colortex4.b = 1.0` hand mask, BEFORE `deferred`!) | 6A / 6D |
| SSAO | `deferred.fsh` (`deferred0`) | `colortex4.r` (view-space hemisphere SSAO, preserving `colortex4.gba`!) | 6E |
| Deferred Lighting | `deferred1.fsh` | `colortex0` (14-tap unit SSAO blur, `getShadow`/`shadowtex0` gated strictly to `levelId == 4` and `(levelId == 1 && USE_WORLDTIME_FALLBACK == 0)`, SSBO Point/Area + 48-step 3D DDA, `colortex5.rgb` fallback ONLY when `shadowPassRan == 0u`, persistent-lagged dual-cone flashlight, distance fog + lightning bypass) | 6C / 6D / 6E |
| Water G-buffer (translucent, AFTER `deferred1`!) | `gbuffers_water.{vsh,fsh}` (`blend.colortex6=off`) | **`colortex6` ONLY** (`if (vanillaWater.a < 0.001) discard;`, then `rgb` vanilla translucent color + exact signed `a`: `vBlockId == 207 ? vanillaWater.a : -vanillaWater.a` so `a > 0` for water and `a < 0` for non-water translucency; uses native `depthtex0` vs `depthtex1` so `colortex0`/`4` are untouched!) | 6A / 6D |
| Water & Pool Tiles | `composite.fsh` (`composite0`) | `colortex0` (Poolrooms water refraction, 175-step SSR, cyan glow, specular, caustics `mult=0.1*brightness`, `Mat 18` SSR, L324 dark water) | 6D |
| Puddles & Gloss | `composite1.fsh` | `colortex0` (L1 `Y=21` & L324 `Y=1`/`65` puddles + `20×` HDR boost + `REFLECTIVITY=0.6`, `Mat 22/23/25/26` + LabPBR glossy `ItemDisplay` SSR, emissive overrides) | 6E |
| Volumetrics, Grass & Birds | `composite2.csh` (`workGroups = ivec3(64,1,1)`) + `composite2.fsh` | `birdMaskImg` (splatted boids) → `colortex0` (Poolrooms 150-step shafts, L1 `Y=21.75` mist, shell 3D grass, O(1) bird mask) | 6F |
| Bloom Extract | `composite3.fsh` | `colortex5` (sum 5 octaves of `colortex0`, threshold the **sum** `dot(sum, vec3(0.2126, 0.7152, 0.0722)) >= 1.0`, output `clamp(sum, 0, 1)` else `0`) | 6G |
| Bloom Blur H & V | `composite4.fsh` (H) → `composite5.fsh` (V) | `colortex5` (genuine 2-pass separable 9-tap Gaussian blur!) | 6G |
| Bloom Combine + L324 Cones | `composite6.fsh` | `colortex0` (5-octave full-weight bloom + diagonal CA `0.003 * \|uv.x-0.5\|` + **POST-BLOOM L324 9 gas-station cones & haze**!) | 6F / 6G |
| VHS Post | `composite7.{vsh,fsh}` | `colortex0` (`1.4286×` barrel zoom via `vUV`, 51-tap NDC motion blur skipping hand, overlays `1..5`, clean YUV grain/specks/chroma) | 6G |
| Final Glitch | `final.{vsh,fsh}` (glitch pass; `buffers.glsl` lives in `gbuffers_terrain.fsh`) | Screen (Smiler/transition/L324 glitch sampling post-VHS `colortex0` neighbors; passthrough when `glitchTime == 0`) | 6A / 6G |
| Non-core vanilla G-buffers | `gbuffers_basic`, `gbuffers_textured`, `gbuffers_textured_lit`, `gbuffers_particles`, `gbuffers_clouds`, `gbuffers_weather`, `gbuffers_skytextured`, `gbuffers_item`, `gbuffers_beaconbeam`, `gbuffers_armor_glint`, `gbuffers_spidereyes`, `gbuffers_line` | `colortex0,1,2,3,5` with sentinel `matId = 250` (`VANILLA_PASSTHROUGH`), packed light levels in `colortex3.a`, and sampled lightmap `rgb` in `colortex5`; `deferred1.fsh` passes `colortex0` through unchanged for `matId == 250` (so particles, clouds, rain/snow, sun/moon/stars, items, beacon beams, armor glint, spider eyes and lines are never blackened by the fallback shader that writes only `colortex0`!) | 6A |

### 4b. Upstream Program → Iris Stage Mapping (incl. Dead / Legacy Programs)
| Upstream program | Iris equivalent | Notes |
|---|---|---|
| `spbrevamped:point` / `spbrevamped:area` (`VeilShadersMixin.java:12,15`) | `deferred1.fsh` (SSBO emitters + 3D voxel DDA) | Deliberate upgrade: upstream `point.fsh:64` gates DDA on `ShouldRender == 1` (L0 only) + `heightChecks = pos.y > 30.6 \|\| pos.y < -19.5 \|\| lightPos.y < 20.5`, `area.fsh:111` bypasses `pos.y > 40.6 \|\| pos.y < 20.5`, offsets `0.009`/`0.01`, 20-step `ddaRayMarch` (`common.glsl:118`); the plan applies 3D DDA on all levels with the same `0.009`/`0.01` offset and a 48-step loop cap (early-exiting at `targetCell`/`maxDist` so 18m tubes and 25m remote flashlights do not leak through walls; documented upgrade, Bug #5 ruling). |
| `light/fluorescent_light` (`RenderLayers.java:20,45-55`, `fluorescent_light.fsh:14` = `vec4(1,1,1,1)`) | `gbuffers_terrain.fsh` (`matId 100/101` fullbright emissive `vec4(1)`) | Block-entity program replaced by the note_block carrier; thin/tiny bulbs bind `warAngle` upstream (`Thin/TinyFluorescentLightBlockEntityRenderer.java:47`) so they DO warp in L2 — only the full-cube renderer never sets it (Bug #19). |
| `spbrevamped:warp_solid` / `spbrevamped:warp_player` (live legacy namespace) | `gbuffers_terrain` / `gbuffers_entities` | `spb-revamped:warp_solid.json` (with `POOLROOMS`) and `spb-revamped:warp_player.json` are dead; live `spbrevamped:warp_player` defines `DISABLE_VANILLA_ENTITY_LIGHT` → `pow(lightmap, 3)` WITHOUT `minecraft_mix_light` (`warp_player.vsh:52-57`). |
| `shader_modifiers/.../material.glsl.txt` | `isBlock(m)` in `common.glsl` | HEAD **extension** of Veil `isBlock` (`if (material >= 18) return true;` prepended) → `isBlock(m) = (m <= 3 \|\| m >= 18)` (NOT a redefinition; `isBlock(3)` stays true). |
| `post/glitch.json` | — (dead upstream) | References non-existent `spb-revamped:glitch`; the live glitch pass is the last stage of `vhs.json` (`spb-revamped:vhs/glitch`, `SPBRevampedClient.java:96,416-419`). Do NOT port `post/glitch.json`. |
| `vhs.json` reading `minecraft:main` | `colortex0` | In Veil 1.20 `core/composite` writes the deferred composite to `veil:post` (`core/screen.json`), so the plan reads `colortex0` as the intended `veil:post` equivalent. |
| `mixed` → `water` → `everything` order | `deferred1` → `composite0` (water) → `composite1` (puddles) → `composite2` (volumetrics) | Documented order divergence: upstream runs glossy → puddles → L1 fog → water blend → volumetrics → emergency → hand; the plan runs water before puddles/mist (puddle SSR samples post-water color; L1 mist after water — L1 has no water, so the visible difference is limited to L324). |

### 5. Zero-Duplicate-`#version` Directory Layout
Put ALL shared program bodies in `shaderpack/shaders/program/<stage>.{vsh,fsh,csh}.glsl` (**NO `#version` line inside `program/*.glsl`**!). Put thin entry stubs in `shaderpack/shaders/<stage>.{vsh,fsh,csh}` containing `#version 430 core`, **`#define GL43_CINEMA`**, and `#include "/program/..."` (branching on `resolveLevelId(ws)` from `worldDay`!). When `shaderpack/build-shaders.mjs` packages **`Compat-GL41`**, it rewrites each entry stub to `#version 410 core` + **`#define GL41_COMPAT`** (and strips `.csh` files) — so EVERY shipped shader entry point selects its pack macro natively without relying on an external compiler `-D` flag! Override ONLY `shaderpack/shaders/overworld/` for zero-overhead vanilla Overworld passthrough (`dimension.overworld = minecraft:overworld` — Iris automatically routes all unmapped Backrooms dimensions and ViaBackwards fallbacks to root `shaders/`!). This eliminates all 8-folder duplication AND `#version` collision errors!

### 6. Slice Progression & Dependencies
- **6A** [`phase-6a-shader-skeleton.md`](phase-6a-shader-skeleton.md): `shaders.properties`, `dimension.properties`, `block.properties` (generated from `carrier-manifest.json` + fixed lines `16/19/20/27..31` from `minecraft:light[level=3..10]`, `102/103/104` incl. non-occluding `tripwire`, `207`, + `layer.solid = minecraft:tinted_glass`), `item.properties`, `worldday_decode.glsl`, `common.glsl`, clean Core-profile G-buffers + passthrough `final.fsh`, and `tools/glsl-matrix-check.sh`.
- **6B** [`phase-6b-shader-pbr-pom.md`](phase-6b-shader-pbr-pom.md): `accurateuv_pbr.glsl`, `mc_midTexCoord` sprite rect + `textureGrad`, all 10 PBR sets, 75-step POM + `1 - dist * 5` self-shadowing, LabPBR 1.3 decode.
- **6C** [`phase-6c-shader-voxel-deferred-lighting.md`](phase-6c-shader-voxel-deferred-lighting.md): `begin.csh`, `shadow.vsh` `128×64×128` voxelization + SSBO 0 emitter harvesting (`shadowPassRan` flag) + `voxelizeLightBlocks`, `shadowcomp.csh`, 48-step `dda_voxel.glsl` (fixed positive `rayLengths` + `<=`), `deferred1.fsh` exact Veil Point/Area lighting + dual-cone slerped flashlight.
- **6D** [`phase-6d-shader-poolrooms-sky-water.md`](phase-6d-shader-poolrooms-sky-water.md): Poolrooms `2048×2048` distorted `0.95` shadowmap + 7×7 rotated PCF, fixed 6-phase `PoolroomsDayCycle` sky + clouds/sun/stars, water refraction + 3-tap scrolling normals + 175-step SSR + cyan glow + clamped sun specular + triplanar `caustics3.png` + `Mat 18` SSR.
- **6E** [`phase-6e-shader-puddles-reflections-ssao.md`](phase-6e-shader-puddles-reflections-ssao.md): Normalized SSAO (`coeff = 1/14`, configurable `0/10/16/25` samples), L1 `Y=21` & L324 `Y=1` (16 centers) & `Y=65` wet puddles with **`20×` HDR reflection boost**, glossy `Mat 22/23/25/26` + LabPBR `ItemDisplay` SSR.
- **6F** [`phase-6f-shader-volumetrics-grass-birds.md`](phase-6f-shader-volumetrics-grass-birds.md): Poolrooms 150-step Bayer sun shafts (`cap 0.2`), L1 `Y=21.75` 100-step `super_noise` mist, L324 125-step **9 gas-station cones** + ground haze + `lightningBoltPosition.w > 0.5` bypass, shell-raymarched 3D grass (`InfField` green `1.0` & `L324` rust `1.5`), SSBO boid birds (`32B vec4` stride, fixing Bug #13!).
- **6G** [`phase-6g-shader-post-vhs-warp-glitch.md`](phase-6g-shader-post-vhs-warp-glitch.md): 5-octave full-weight HDR bloom + diagonal CA, `1.4286×` barrel distortion, normalized 51-tap motion blur (skipping hand), YUV grain/specks/chroma, overlays (`1..5`), Level 2 Z-twist vertex warp, Smiler/L324 glitch, SkinWalker `distorted_entity` head jitter, respawn player `StaticTimer`.
- **6H** [`phase-6h-shader-compat-gl41.md`](phase-6h-shader-compat-gl41.md): `TheBack-Shaders-Compat-GL41.zip` (`#version 410 core`, zero compute/SSBO/image3D, 2D L0 shadow fallback with fixed `worldPos.y >= 25.0` clip, procedural sky birds), full `glsl-matrix-check.sh` matrix, and signed-off `docs/visual-qa-matrix.md`.
