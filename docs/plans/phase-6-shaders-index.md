# Phase 6 — Iris Cinema Shader Pack Index (`6A–6H`)

> **For agentic workers:** Phase 6 is half the project. **NEVER** try to implement multiple shader slices in one shot! Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, THIS index file, and **ONE** slice file (`phase-6a` through `phase-6h`) at a time. After EVERY slice, run `.tools/glslangValidator.exe` AND live-reload in Iris `1.21.11` (`R` key with `-Dshaders.debug.save=true`) before advancing!

**Goal:** Port SpacePotatoee's complete Veil deferred cinema pipeline (all 10 photorealistic ingredients + all 17 audited shader bug rulings from `project.md` §11.6) to an optional, live-reloading **Iris `1.21.11` Core-Profile** shader pack shipping two builds from one shared `/shaders/lib/` codebase:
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
Minecraft's core `GameTime` wraps `[0, 1)` every `24,000` ticks = **`1,200.0` seconds**. Iris's `frameTimeCounter` counts **seconds**.
Always compute `gameTime` via `shaders/lib/common.glsl`:
```glsl
float getGameTime() {
    return frameTimeCounter / 1200.0;
}
```
Use `getGameTime()` everywhere upstream used `GameTime` (`* 10.0`, `* 40.0`, `* 50.0`, `* 70.0`, `* 100.0`, `* 2000.0`, `* 3000.0`, `* 5000.0`) so clouds, water, caustics, mist, grass wind, and VHS grain animate at exact 1:1 upstream speed!

### 3. Shared Render Target Contract (`colortex0..6`)
Declared via format comments in `shaders/lib/buffers.glsl` (included in `composite.fsh` / `deferred.fsh`):
```glsl
/*
const int colortex0Format = RGBA16F; // Main HDR scene color
const int colortex1Format = RGBA16F; // View-space normal (xyz) + LabPBR smoothness (w)
const int colortex2Format = RGBA8;   // Raw albedo (rgb) + matId / 255.0 (a)
const int colortex3Format = RGBA16F; // LabPBR (R=F0, G=porosity/SSS, B=emissive, A=packed lmcoord)
const int colortex4Format = RGBA16F; // R=SSAO, G=waterMask, B=handMask, A=auxWaterDepth
const int colortex5Format = RGBA16F; // HDR bloom highlight & 5-octave pyramid
const int colortex6Format = RGBA16F; // Underwater refracted buffer / water normals
const bool colortex4Clear = true;
const bool colortex5Clear = true;
const bool colortex6Clear = true;
*/
```

### 4. Exact Stage Execution Map
| Stage | File(s) | Writes | Slice |
|---|---|---|---|
| Frame init (GL43) | `begin.csh` | Resets `bufferObject.0` `emitterCount = 0u` | 6C |
| Shadow + Voxel | `shadow.{vsh,fsh}` | `shadowtex0/1` (`2048×2048`) + `voxelImg` (`128×64×128`) + SSBO 0 emitters | 6C / 6D |
| Shadow compute (GL43) | `shadowcomp.csh` | Clamps `emitterCount <= 256u`, sorts nearest, precomputes emergency rotations | 6C |
| Terrain G-buffer | `gbuffers_terrain.{vsh,fsh}` | `colortex0,1,2,3,4` (multi-block PBR + 75-step POM + L2 warp) | 6A / 6B / 6G |
| Water G-buffer | `gbuffers_water.{vsh,fsh}` | `colortex0,4,6` (water normal/mask + refracted underwater) | 6A / 6D |
| Entity G-buffer | `gbuffers_entities.{vsh,fsh}` | `colortex0,1,2,3` (LabPBR `ItemDisplay`s, Smiler, SkinWalker head jitter, L2 warp, player `StaticTimer`) | 6A / 6G |
| Sky & Hand | `gbuffers_skybasic.{vsh,fsh}`, `gbuffers_hand.{vsh,fsh}` | `colortex0,2` (Poolrooms sky `mat=15`), `colortex4.b = 1.0` (hand mask) | 6A / 6D |
| SSAO | `deferred.fsh` (`deferred0`) | `colortex4.r` (view-space hemisphere SSAO) | 6E |
| Deferred Lighting | `deferred1.fsh` | `colortex0` (normalized SSAO blur, Poolrooms 7×7 PCF, SSBO Point/Area + 3D DDA, dual-cone flashlight, distance fog + lightning bypass) | 6C / 6D / 6E |
| Water & Pool Tiles | `composite.fsh` (`composite0`) | `colortex0` (Poolrooms water refraction, 175-step SSR, cyan glow, specular, caustics, `Mat 18` SSR, L324 dark water) | 6D |
| Puddles & Gloss | `composite1.fsh` | `colortex0` (L1 `Y=21` & L324 `Y=1`/`65` puddles + `20×` HDR boost, `Mat 22/23/25/26` + LabPBR glossy `ItemDisplay` SSR, emissive overrides) | 6E |
| Volumetrics, Grass & Birds | `composite2.csh` (GL43) + `composite2.fsh` | `colortex0` (Poolrooms 150-step shafts, L1 `Y=21.75` mist, L324 9 cones + haze, shell 3D grass, boid birds) | 6F |
| Bloom & CA | `composite3.fsh`, `composite4.fsh`, `composite5.fsh` | `colortex5` (extract `>= 1.0` → 5-octave H/V blur) → `colortex0` (combine + diagonal CA `0.003 * |uv.x-0.5|`) | 6G |
| Final VHS & Glitch | `final.{vsh,fsh}` | Screen (`1.4286×` barrel, 51-tap motion blur, overlays `1..5`, YUV grain/specks/chroma, Smiler/L324 glitch) | 6A / 6G |

### 5. Slice Progression & Dependencies
- **6A** [`phase-6a-shader-skeleton.md`](phase-6a-shader-skeleton.md): `shaders.properties`, `dimension.properties`, `block.properties` (auto-generated from `carrier-manifest.json`), `item.properties`, `worldday_decode.glsl`, `common.glsl`, clean Core-profile G-buffers + passthrough `final.fsh`, and `tools/glsl-matrix-check.sh`.
- **6B** [`phase-6b-shader-pbr-pom.md`](phase-6b-shader-pbr-pom.md): `accurateuv_pbr.glsl`, `mc_midTexCoord` sprite rect + `textureGrad`, all 10 PBR sets, 75-step POM + `1 - dist * 5` self-shadowing, LabPBR 1.3 decode.
- **6C** [`phase-6c-shader-voxel-deferred-lighting.md`](phase-6c-shader-voxel-deferred-lighting.md): `begin.csh`, `shadow.vsh` `128×64×128` voxelization + SSBO 0 emitter harvesting + `voxelizeLightBlocks`, `shadowcomp.csh`, `dda_voxel.glsl` (fixed positive `rayLengths` + `<=`), `deferred1.fsh` exact Veil Point/Area lighting + dual-cone slerped flashlight.
- **6D** [`phase-6d-shader-poolrooms-sky-water.md`](phase-6d-shader-poolrooms-sky-water.md): Poolrooms `2048×2048` distorted `0.95` shadowmap + 7×7 rotated PCF, fixed 6-phase `PoolroomsDayCycle` sky + clouds/sun/stars, water refraction + 3-tap scrolling normals + 175-step SSR + cyan glow + clamped sun specular + triplanar `caustics3.png` + `Mat 18` SSR.
- **6E** [`phase-6e-shader-puddles-reflections-ssao.md`](phase-6e-shader-puddles-reflections-ssao.md): Normalized SSAO (`coeff = 1/14`, configurable `10/25/50` samples), L1 `Y=21` & L324 `Y=1` (16 centers) & `Y=65` wet puddles with **`20×` HDR reflection boost**, glossy `Mat 22/23/25/26` + LabPBR `ItemDisplay` SSR.
- **6F** [`phase-6f-shader-volumetrics-grass-birds.md`](phase-6f-shader-volumetrics-grass-birds.md): Poolrooms 150-step Bayer sun shafts (`cap 0.2`), L1 `Y=21.75` 100-step `super_noise` mist, L324 125-step **9 gas-station cones** + ground haze + `lightningBoltPosition.w > 0.5` bypass, shell-raymarched 3D grass (`InfField` green `1.0` & `L324` rust `1.5`), SSBO boid birds (`32B vec4` stride, fixing Bug #13!).
- **6G** [`phase-6g-shader-post-vhs-warp-glitch.md`](phase-6g-shader-post-vhs-warp-glitch.md): 5-octave full-weight HDR bloom + diagonal CA, `1.4286×` barrel distortion, normalized 51-tap motion blur (skipping hand), YUV grain/specks/chroma, overlays (`1..5`), Level 2 Z-twist vertex warp, Smiler/L324 glitch, SkinWalker `distorted_entity` head jitter, respawn player `StaticTimer`.
- **6H** [`phase-6h-shader-compat-gl41.md`](phase-6h-shader-compat-gl41.md): `TheBack-Shaders-Compat-GL41.zip` (`#version 410 core`, zero compute/SSBO/image3D, 2D L0 shadow fallback with fixed `worldPos.y >= 25.0` clip, procedural sky birds), full `glsl-matrix-check.sh` matrix, and signed-off `docs/visual-qa-matrix.md`.
