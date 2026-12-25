# Phase 6A — Core-Profile Shader Skeleton, `worldDay` Decoder & GLSL CI

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Build the clean Core-Profile Iris shader pack scaffold (`shaderpack/`), auto-generate `block.properties` from `carrier-manifest.json`, copy all **14** required upstream shader textures (+ 3 `.mcmeta` files), implement `common.glsl`, `worldday_decode.glsl`, `buffers.glsl` (included in `gbuffers_terrain.fsh` from day 1!), `dimension.properties` (`overworld/` passthrough + root Backrooms branching on `resolveLevelId(ws)`), Core-profile `gbuffers_*` + clean passthrough `final.fsh`, and create a working `tools/glsl-matrix-check.ps1` + `.sh` (expanding Iris `#include "/..."`, injecting `tools/glsl-iris-preamble.glsl` AFTER `#version`, and passing explicit `-S vert`/`-S frag`/`-S comp` to `glslangValidator`!).

**Upstream References:** `common.glsl:1-250`, `project.md` §11.2, §11.3, §11.4.

---

### Task 6A.1: `shaderpack/` Configs (`shaders.properties`, `dimension.properties`, Auto-Generated `block.properties`, `item.properties`) & Shader Textures

**Files:**
- Create: `shaderpack/build-shaders.mjs` (copies upstream shader textures + their 3 `.mcmeta` files, generates `block.properties` from `resourcepack/carrier-manifest.json` **plus fixed non-carrier lines** (`block.16 = minecraft:light:level=10`, `block.20 = minecraft:light:level=9`, `block.19 = minecraft:light:level=3`, `block.27 = minecraft:light:level=4`, `block.28 = minecraft:light:level=5`, `block.29 = minecraft:light:level=6`, `block.30 = minecraft:light:level=7`, `block.31 = minecraft:light:level=8`, `block.102 = minecraft:light:level=14 minecraft:light:level=12`, `block.103 = minecraft:light:level=13`, `block.104 = minecraft:light:level=15 minecraft:light:level=11 minecraft:tripwire`, `block.207 = minecraft:water`, and **`layer.solid = minecraft:tinted_glass`** — vanilla `tinted_glass` is a translucent-layer block and would otherwise render in `gbuffers_water`, never reaching the `gbuffers_terrain` `matId == 15` sky path!), generates `shaderpack/shaders/lib/config_generated.glsl` with `#define USE_WORLDTIME_FALLBACK 1|0` from `docs/phase-0-decisions.json`, stamps `#define GL43_CINEMA` into shipped Cinema entry stubs and `#version 410 core` + `#define GL41_COMPAT` into shipped Compat entry stubs, and builds `Cinema-GL43` and `Compat-GL41` folders/zips `< 15 MB`)
- Create: `shaderpack/shaders/shaders.properties`
- Create: `shaderpack/shaders/dimension.properties`
- Create: `shaderpack/shaders/item.properties`
- Create: `shaderpack/shaders/entity.properties`
- Create (generated): `shaderpack/shaders/block.properties`
- Create (copied from `upstream/src/main/resources/assets/spb-revamped/textures/shaders/`): `shaderpack/shaders/textures/{rnoisedir,rnoise,puddle_noise,puddle_noise2,water_normal,water_noise,caustics3,super_noise,clouds2,stars,vhs_noise,you_cant_escape,creepy_face1,creepy_face2}.png` + the 3 `.mcmeta` files `{puddle_noise,water_noise,water_normal}.png.mcmeta` (14 used textures; 4 unused upstream: `clouds1.png`, `contrast_noise.png`, `puddle_normal.png`, `pool_tiles/pool_tiles.png`; 2 dead bindings not copied: `dither.png` [bound in `vhs.json:83-85`, passed to `getShadow`, never sampled] and `utility_pole_color.png` [bound in `warp_solid.json:9`, declared at `warp_solid.fsh:57`, never sampled]). **The `.mcmeta` files are required** — Iris defaults custom textures to `NEAREST_REPEAT` unless `<path>.mcmeta` sets `"blur": true` (`ShaderPack.java:505-525`), so `puddle_noise`, `water_noise`, and `water_normal` would alias/shimmer without them!

**Interfaces:**
- Consumes: `resourcepack/carrier-manifest.json`, `docs/phase-0-decisions.json`, `upstream/.../textures/shaders/*.png`.
- Produces: Complete Iris properties files with zero material ID collisions (`PLAN.md` §Shared Contracts B) and strict Iris resource limit checks (`<= 16` `image.`, `<= 12` `bufferObject.` index).

- [ ] **Step 1: Write failing validator test `shaderpack/test/properties.test.mjs`**

Assert:
1. `shaders.properties` declares `iris.features.required = CUSTOM_IMAGES SSBO COMPUTE_SHADERS REVERSED_CULLING BLOCK_EMISSION_ATTRIBUTE PER_BUFFER_BLENDING` (for Cinema GL43 — Iris `ShaderProperties.java:317-319` checks `PER_BUFFER_BLENDING` for `blend.<prog>.<buf> = off`), `image.voxelImg = voxelSampler RED_INTEGER r32ui unsigned_int true false 128 64 128`, `image.birdMaskImg = birdMaskSampler RED r8 unsigned_byte true true 0.5 0.5` (`image.*` count `2 <= 16`), `bufferObject.0 = 16384`, `bufferObject.1 = 262144` (double-buffered ping-pong boids `2 × 4096 × 32 B`, `0 <= N <= 12`), `blend.gbuffers_entities.colortex{1,2,3,4,5} = off` (`colortex4 = off` and `colortex5 = off` alongside `colortex1,2,3`), `blend.gbuffers_water.colortex6 = off`, `shadow.culling = reversed`, `voxelizeLightBlocks = true`, `oldHandLight = false`, `oldLighting = false`, `separateAo = true`, and **ZERO** `texture.<stage>.*` or `customTexture.final.*` lines!
2. `dimension.properties` maps `dimension.overworld = minecraft:overworld minecraft:the_nether minecraft:the_end` (zero-overhead vanilla passthrough — unmapped Nether/End would otherwise fall back to the root Backrooms programs with `levelId = 0`!) and lets all 6 `theback:*` dimensions + ViaBackwards fallbacks share the root `shaders/` programs (branching cleanly on `resolveLevelId(ws)` from `worldDay`!).
3. `block.properties` maps every `note_block` / `tinted_glass` carrier from `carrier-manifest.json` to its exact `mc_Entity` ID (`15, 18, 22, 26, 100, 101, 200..206`), emits the fixed `minecraft:light` emitter lines (`block.16 = minecraft:light:level=10` for `ceiling_light`, `block.20 = minecraft:light:level=9` for white `emergency_light`, and the 6 red `emergency_light` mounts `block.19 = minecraft:light:level=3` [WALL EAST], `block.27 = minecraft:light:level=4` [WALL WEST], `block.28 = minecraft:light:level=5` [WALL NORTH], `block.29 = minecraft:light:level=6` [WALL SOUTH], `block.30 = minecraft:light:level=7` [FLOOR], `block.31 = minecraft:light:level=8` [CEILING] — NOT `note_block`!), plus `block.102 = minecraft:light:level=14 minecraft:light:level=12`, `block.103 = minecraft:light:level=13`, **`block.104 = minecraft:light:level=15 minecraft:light:level=11 minecraft:tripwire`** (ignored by `shadow.vsh`/`shadow.fsh` so non-occluding `tripwire` decal/rug carriers NEVER voxelize as 1m³ solid blockers in `shadow.vsh` or cast shadows in `shadow.fsh` — NEVER use `id == 0`, which is every ordinary unmapped solid block!), `block.207 = minecraft:water`, and **`layer.solid = minecraft:tinted_glass`** (so `pool_sky` renders in `gbuffers_terrain`, not `gbuffers_water`), and leaves only the waxed-copper model-only carriers unmapped (no `mc_Entity` ID), with ZERO `trumpet*` instruments and ZERO collisions!
4. `item.properties` maps `item.10001 = minecraft:carrot_on_a_stick theback:flashlight_off` and `item.10002 = minecraft:warped_fungus_on_a_stick theback:flashlight_on` (Iris 1.21.4+ resolves `heldItemId` from `DataComponents.ITEM_MODEL` first — `IdMapUniforms.java:89-93` — so the `theback:flashlight_*` IDs are required on 1.21.4+; the base IDs cover 1.21.0–1.21.3 and any stack without `ITEM_MODEL`); `entity.properties` maps **`entity.1001 = minecraft:current_player`** (NEVER maps `minecraft:item_display` to `1002`!).
5. All 14 upstream shader PNGs + the 3 `.mcmeta` files (`puddle_noise.png.mcmeta`, `water_noise.png.mcmeta`, `water_normal.png.mcmeta`, each containing `"blur": true`) exist in `shaderpack/shaders/textures/`.

- [ ] **Step 2: Author `shaders.properties`, `dimension.properties`, `item.properties`, `entity.properties`, and `shaderpack/build-shaders.mjs`**

Exact `dimension.properties` (zero 8-folder duplication, zero `#version` clash!):
```properties
dimension.overworld = minecraft:overworld minecraft:the_nether minecraft:the_end
```
*(All Backrooms dimensions `theback:level0..level324` and any ViaBackwards-remapped worlds automatically execute the root `shaders/` programs and resolve exact `levelId ∈ 1..6` from `worldDay` bits `20..22`, while `minecraft:overworld`, `minecraft:the_nether`, and `minecraft:the_end` run the lightweight passthrough in `shaders/overworld/`!)*

Start `shaders.properties` with a `#` comment header stating `GPL-3.0` and crediting `SpacePotato` (`SpacePotatoee`), `Herr Chaos`, and `MetaOne` (required by `project.md` §15 and Phase 8's `audit-release.mjs`). Always bind all 14 static textures in `shaders.properties` using Iris's global `customTexture.<samplerName> = textures/<file>.png` syntax (`ShaderProperties.java:489-512` → `IrisSamplers.addCustomTextures`, bound globally across all stages including `deferred`, `composite`, and `final` with zero `colortex` usage — NEVER use `texture.<stage>.<customName>`, because `ProgramSamplers.java:234-345` only intercepts built-in sampler names like `colortexN`/`noisetex`, never arbitrary custom uniform names!):
```properties
customTexture.rnoiseDirTex     = textures/rnoisedir.png
customTexture.rnoiseTex        = textures/rnoise.png
customTexture.puddleNoiseTex   = textures/puddle_noise.png
customTexture.puddleNoise2Tex  = textures/puddle_noise2.png
customTexture.waterNormalTex   = textures/water_normal.png
customTexture.waterNoiseTex    = textures/water_noise.png
customTexture.causticsTex      = textures/caustics3.png
customTexture.superNoiseTex    = textures/super_noise.png
customTexture.clouds2Tex       = textures/clouds2.png
customTexture.starsTex         = textures/stars.png
customTexture.vhsNoiseTex      = textures/vhs_noise.png
customTexture.youCantEscapeTex = textures/you_cant_escape.png
customTexture.creepyFace1Tex   = textures/creepy_face1.png
customTexture.creepyFace2Tex   = textures/creepy_face2.png
```

- [ ] **Step 3: Run build + test and commit**

Run: `node shaderpack/build-shaders.mjs && node --test shaderpack/test/properties.test.mjs`
Expected: PASS.
Commit: `git add shaderpack/ && git commit --no-verify -m "feat(shaders): add Iris properties, dimension routing, and manifest-driven block.properties"`

**Task Test:** `node shaderpack/build-shaders.mjs && node --test shaderpack/test/properties.test.mjs` exits `0`.

**Task Review Checklist:**
- [ ] Zero `trumpet*` instruments in generated `block.properties`.
- [ ] `pool_sky = 15` and `ceiling_light = 16` are distinct IDs.
- [ ] `iris.features.required` includes `CUSTOM_IMAGES`, `SSBO`, and `PER_BUFFER_BLENDING` (mandatory in Iris `1.21.11` for custom images, SSBOs, and per-buffer `blend.<prog>.<buf> = off`!).

---

### Task 6A.2: `common.glsl`, `worldday_decode.glsl`, Core-Profile G-Buffers & `tools/glsl-matrix-check.sh`

**Files:**
- Create: `shaderpack/shaders/lib/buffers.glsl`
- Create (generated by `build-shaders.mjs`): `shaderpack/shaders/lib/config_generated.glsl` (`#define USE_WORLDTIME_FALLBACK 0` for `NATIVE_WORLDDAY`, `1` for `FALLBACK_WORLDTIME_NON_SUNLIT`)
- Create: `shaderpack/shaders/lib/common.glsl` (`getGameTime() = mod(frameTimeCounter, 1200.0) / 1200.0`, `rgb2yuv`, `yuv2rgb`, `hash12`, `hash22`, 3-projection `hash(vec3 p)` from `upstream/include/puddles.glsl:12-18` [shown below], `octave`, `projectAndDivide`, `viewDirFromUv(uv)` (player/world-space ray from `gbufferModelViewInverse` + `gbufferProjectionInverse`), `viewDirFromUvVS(uv)` (view-space ray from `gbufferProjectionInverse`), `luminance(c) = dot(c, vec3(0.2, 0.7, 0.1))` (Veil `color_utilities.glsl:57-59`), `vec2 unpackLightmap(float a)` (inverse of the `colortex3.a` pack: `int v = int(round(a * 255.0)); return vec2(float(v / 16), float(v % 16));` → `(blockLight, skyLight)`), `const vec3 cameraBobOffset = vec3(0.0);` (Iris `gbufferModelView` already includes view bobbing), `isBlock(m) = (m <= 3 || m >= 18)`, view/player/world space transforms using Iris `gbufferModelView`/`gbufferModelViewInverse`/`gbufferProjection`/`gbufferProjectionInverse`/`cameraPosition`!)
- Create: `shaderpack/shaders/lib/worldday_decode.glsl` (includes `/lib/config_generated.glsl`; decodes all fields of 23-bit `worldDay` — including bits `0..7` arbitration for `cutsceneRollRad`, `staticProgress`, and `warpAngle` — PLUS the exact symmetric `worldTime` fallback decoder when `USE_WORLDTIME_FALLBACK == 1 && worldDay == 0`, and `resolveLevelId(ws)` returning `ws.levelId ∈ 1..6` across all root Backrooms dimensions and ViaBackwards clients!)
- Create: `shaderpack/shaders/program/{gbuffers_terrain,gbuffers_water,gbuffers_entities,gbuffers_skybasic,gbuffers_hand,final}.{vsh,fsh}.glsl` (program bodies with **NO `#version` line**!) + **non-core vanilla G-buffer stubs** `gbuffers_{basic,textured,textured_lit,particles,clouds,weather,skytextured,item,beaconbeam,armor_glint,spidereyes,line}.{vsh,fsh}.glsl` (passthrough: write `colortex0,1,2,3,5` with sentinel `matId = 250` (`VANILLA_PASSTHROUGH`), packed light levels in `colortex3.a`, and sampled lightmap `rgb` in `colortex5`; without these Iris falls back to `createFallbackShader` which writes ONLY `colortex0`, so `deferred1` would read cleared `colortex1/2/3` and blacken particles, clouds, rain/snow, sun/moon/stars, items, beacon beams, armor glint, spider eyes and lines!)
- Create: `shaderpack/shaders/{gbuffers_terrain,gbuffers_water,gbuffers_entities,gbuffers_skybasic,gbuffers_hand,final,gbuffers_basic,gbuffers_textured,gbuffers_textured_lit,gbuffers_particles,gbuffers_clouds,gbuffers_weather,gbuffers_skytextured,gbuffers_item,gbuffers_beaconbeam,gbuffers_armor_glint,gbuffers_spidereyes,gbuffers_line}.{vsh,fsh}` (`#version 430 core` + `#define GL43_CINEMA` + `#include "/program/..."`; **`gbuffers_terrain.fsh` MUST `#include "/lib/buffers.glsl"` from Phase 6A onward** so `colortex0..6` are `RGBA16F` from day 1 — Iris `ShaderPack.java:297-318` runs `JcppProcessor` before directive parsing and scans all `ProgramId.values()`, and keeping `buffers.glsl` included in `gbuffers_terrain.fsh` keeps buffer formats explicit!)
- Create: `shaderpack/shaders/overworld/final.{vsh,fsh}` (untouched vanilla passthrough for `minecraft:overworld`!)
- Create: `shaderpack/shaders/lib/consts.glsl` (`const float voxelDistance = 64.0; const float shadowDistance = 160.0; const int shadowMapResolution = 2048;` — Iris `ShaderPack.java:297-318` runs `JcppProcessor` before directive parsing and scans all `ProgramId.values()`; keeping shadow consts in `shadow.fsh` alongside `/lib/consts.glsl` keeps shadow directives explicit and clear)
- Create: `tools/glsl-iris-preamble.glsl`, `tools/glsl-matrix-check.mjs`, `tools/glsl-matrix-check.ps1`, `tools/glsl-matrix-check.sh` (cross-platform Node preprocessor + runner invoked by BOTH `tools/glsl-matrix-check.ps1` and `tools/glsl-matrix-check.sh`! Recursively expands Iris root-relative `#include "/..."`, injects `tools/glsl-iris-preamble.glsl` AFTER `#version` and the shader's own `#define GL43_CINEMA` / `#define GL41_COMPAT`, validates both source matrix AND the extracted packaged zips without adding external pack defines, and runs `.tools/glslangValidator.exe` [or `glslangValidator` on Linux/macOS] with explicit `-S vert` / `-S frag` / `-S comp` stage flags!)

**Interfaces:**
- Consumes: `shaders/lib/config_generated.glsl`, Iris `worldDay`, `worldTime`, `frameTimeCounter`, `heldItemId`, `heldItemId2`.
- Produces:
  - `WorldDayState decodeWorldDay(int wd, int wt)` in `worldday_decode.glsl`:
    ```glsl
    struct WorldDayState {
        float warpAngle;        // [0 .. 0.03141592] (0.0 when isCutscene || overlayState == 6)
        float staticProgress;   // [0.0 .. 1.0] (nonzero ONLY when !isCutscene && overlayState == 6)
        float cutsceneRollRad;  // [-PI .. +PI] (nonzero ONLY when isCutscene)
        float glitchTime;       // [0 .. 1.0] or [1.0 .. 4.0]
        int   overlayState;     // 0..7
        int   lightState;       // 0=ON, 1=FLICKER, 2=OFF, 3=BLACKOUT
        bool  flashlightOn;
        bool  isCutscene;
        int   levelId;          // 0=OW, 1=L0, 2=L1, 3=L2, 4=Pool, 5=InfField, 6=L324
    };
    ```
  - `int resolveLevelId(WorldDayState ws)`: returns `ws.levelId` (`1..6` across Backrooms root shaders; `0` in Overworld).
  - Automated `glsl-matrix-check.ps1` CI gate failing on ANY error or warning!

- [ ] **Step 1: Write `worldday_decode.glsl` & `common.glsl` (exact verified math from `upstream/common.glsl` + `upstream/include/puddles.glsl` + `PLAN.md`)**

Exact `hash(vec3 p)` in `common.glsl` (all 3 dot-product projections from `upstream/include/puddles.glsl:12-18`):
```glsl
vec3 hash(vec3 p) {
    p = vec3(dot(p, vec3(127.1, 311.7, -74.7)),
             dot(p, vec3(269.5, 183.3, 246.1)),
             dot(p, vec3(113.5, 271.9, 124.6)));
    return fract(sin(p) * 43758.5453123);
}
```

Exact `decodeWorldDay` GLSL (handles BOTH native 23-bit `worldDay` AND symmetric `FALLBACK_WORLDTIME_NON_SUNLIT` `worldTime` when `USE_WORLDTIME_FALLBACK == 1 && wd == 0`!):
```glsl
#include "/lib/config_generated.glsl"

WorldDayState decodeWorldDay(int wd, int wt) {
    WorldDayState s;
    s.warpAngle = 0.0;
    s.staticProgress = 0.0;
    s.cutsceneRollRad = 0.0;
    s.glitchTime = 0.0;
    s.overlayState = 0;
    s.lightState = 0;
    s.flashlightOn = (heldItemId == 10002) || (heldItemId2 == 10002);
    s.isCutscene = false;
    s.levelId = 0;

    #if USE_WORLDTIME_FALLBACK == 1
    int fbLevel = wt & 7;
    if (wd == 0 && fbLevel >= 1 && fbLevel <= 6) {
        s.levelId = fbLevel;
        if (fbLevel == 4 || fbLevel == 5) {
            // Sunlit Poolrooms (4) & Infinite Field (5): `x & 2` selects the mode.
            int x = wt >> 3;
            if ((x & 2) == 0) {
                // NORMAL: worldTime itself is already a valid solar time (circular delta <= 16
                // ticks / 0.24 deg, including the 23999->0 wrap), and x bit 0 carries flashlightOn
                // -> overlayState/staticProgress stay 0.
                // overlayState == 6 (player-model-only respawn static) is intentionally NOT carried
                // on sunlit levels in fallback mode: the sky is visible, so the sun must stay valid.
                s.flashlightOn = ((x & 1) != 0) || s.flashlightOn;
                s.overlayState = 0;
                s.staticProgress = 0.0;
                return s;
            }
            // PAYLOAD: a full-screen overlay (1,2,3,4,5,7) hides the sky, so solar time is absent.
            int oIdx = min(x >> 2, 5);
            s.overlayState = (oIdx == 0) ? 1 : (oIdx == 1) ? 2 : (oIdx == 2) ? 3
                         : (oIdx == 3) ? 4 : (oIdx == 4) ? 5 : 7;
            s.staticProgress = 0.0;
            return s;
        }
        if (fbLevel == 3) {
            // Level 2 dedicated layout: carries independent warpAngle (0..31) & glitchTimer (0..10)!
            int payload = wt >> 3;
            s.flashlightOn = ((payload & 1) != 0) || s.flashlightOn;
            int l2ov = (payload >> 1) & 3;
            s.overlayState = (l2ov == 3) ? 6 : l2ov;
            int v = payload >> 3;
            if (s.overlayState == 6) {
                s.staticProgress = float(min(v, 255)) / 255.0;
            } else {
                int warpQ5  = v & 31;
                int glitchQ = min(v >> 5, 10);
                s.warpAngle  = (float(warpQ5) / 31.0) * 0.03141592;
                s.glitchTime = float(glitchQ) / 10.0;
            }
            return s;
        }
        // Non-sunlit L0 (1), L1 (2), L324 (6): 10-bit base + aux in [0..22]
        int aux = (wt >> 10) & 31;
        s.lightState   = (wt >> 3) & 3;
        s.flashlightOn = (((wt >> 5) & 1) != 0) || s.flashlightOn;
        s.isCutscene   = ((wt >> 6) & 1) != 0;
        s.overlayState = (wt >> 7) & 7;
        if (s.isCutscene) {
            s.cutsceneRollRad = radians((float(min(aux, 22)) / 22.0) * 360.0 - 180.0);
        } else if (s.overlayState == 6) {
            s.staticProgress = float(min(aux, 22)) / 22.0;
        } else if (aux <= 15) {
            s.glitchTime = float(aux) / 15.0;
        } else {
            s.glitchTime = 1.0 + float(min(aux, 22) - 15) * (3.0 / 7.0);
        }
        return s;
    }
    #endif

    int b07     = wd & 255;
    int glitchQ = (wd >> 8) & 31;
    s.glitchTime   = (glitchQ <= 24)
        ? (float(glitchQ) / 24.0)
        : (1.0 + float(glitchQ - 24) * (3.0 / 7.0));
    s.overlayState = (wd >> 13) & 7;
    s.lightState   = (wd >> 16) & 3;
    s.flashlightOn = (((wd >> 18) & 1) != 0) || s.flashlightOn;
    s.isCutscene   = ((wd >> 19) & 1) != 0;
    s.levelId      = (wd >> 20) & 7;

    if (s.isCutscene) {
        s.cutsceneRollRad = radians((float(b07) / 255.0) * 360.0 - 180.0);
    } else if (s.overlayState == 6) {
        s.staticProgress = float(b07) / 255.0;
    } else {
        s.warpAngle = (float(b07) / 255.0) * 0.03141592;
    }
    return s;
}
```

- [ ] **Step 2: Write clean Core-profile `gbuffers_*` and `final.{vsh,fsh}`**

Every fragment shader MUST declare explicit `/* RENDERTARGETS: ... */` matching its `layout(location = ...)` outputs, and all vertex attribute reads (`vaUV2`, `vaColor`, `vaUV0`) MUST happen in `.vsh` (never in `.fsh`!), passing varyings to `.fsh`: `vLightLevels = floor(vec2(vaUV2) / 16.0)`, `vLmCoord = (vLightLevels + 0.5) / 16.0` (exact 16×16 lightmap texel center on BOTH Vanilla `0..240` and Sodium `[8,248]`!), `vColor = vaColor`, and `vUV0 = vaUV0`:
- `gbuffers_terrain.{vsh,fsh}`: `/* RENDERTARGETS: 0,1,2,3,5 */` (`.vsh` passes `vLightLevels`, `vLmCoord`, `vColor`, `vUV0`; `.fsh` writes `colortex0` = lit preview albedo, `colortex1` = view-space normal + smoothness, `colortex2` = raw albedo + `matId/255.0`, `colortex3` = LabPBR F0/porosity/emissive + **`A = (vLightLevels.x * 16.0 + vLightLevels.y) / 255.0`** — packing the `0..15` block/sky light levels so composite/deferred stages can unpack them via `unpackLightmap` without the `lightmap` sampler, which Iris binds only in gbuffers/shadow programs — and `colortex5` = `vec4(texture(lightmap, vLmCoord).rgb, 1.0)` — the sampled vanilla lightmap **color** carried to `deferred1.fsh` for the Compat GL 4.1 fallback; `composite3` overwrites `colortex5` later; `colortex4` remains cleared at `(0, 0, 0, 0)` for terrain).
- `gbuffers_entities.{vsh,fsh}`: `/* RENDERTARGETS: 0,1,2,3,4,5 */` (with `blend.gbuffers_entities.colortex{1,2,3,4,5} = off` in `shaders.properties`; `.vsh` passes `vLightLevels`, `vLmCoord`, `vColor`, `vUV0`; `.fsh` writes `colortex0` = lit preview albedo, `colortex1` = view-space normal + LabPBR smoothness, `colortex2` = raw albedo + `matId/255.0` [identifying `ItemDisplay` props & head distortion via LabPBR `_s.b` porosity sentinels: `250/255`=`pillar 22`, `251/255`=`red_metal_casing 23`, `252/255`=`window 25`, `253/255`=`emergency_light 19`, `254/255`=`SkinWalker head`; other entities = `4`], `colortex3` = LabPBR F0/porosity/emissive + `(vLightLevels.x * 16.0 + vLightLevels.y) / 255.0`, **`colortex4 = vec4(0.0, 1.0, 0.0, 0.0)`** (`isEntity = 1.0` in `.g`, leaving `colortex4.r` for `deferred.fsh` SSAO), and **`colortex5 = vec4(texture(lightmap, vLmCoord).rgb, 1.0)`**).
- `gbuffers_skybasic.{vsh,fsh}`: `/* RENDERTARGETS: 0,2,5 */` (writes `colortex0` = sky color, `colortex2` = sky albedo + `matId` [`15/255.0` in Poolrooms `levelId == 4`, `0.0` otherwise], and **`colortex5 = vec4(1.0)`**).
- `gbuffers_hand.{vsh,fsh}`: `/* RENDERTARGETS: 0,1,2,3,4,5 */` (`.vsh` passes `vLightLevels`, `vLmCoord`, `vColor`, `vUV0`; `.fsh` writes `colortex5 = vec4(texture(lightmap, vLmCoord).rgb, 1.0)` for the Compat GL 4.1 lightmap color carry) — **keep held items visible by default** (`#define SHOW_HANDS 1 // [0 1]`; upstream `DontRenderHandMixin.java:18-24` only hides the bare empty arm `renderArmHoldingItem`, NOT held items like flashlight, `backshroom`, or `canned_food`; setting `0` remains an opt-in clean-camera toggle that executes `discard;`); when `1`, output the unlit hand texture color (`texture(gtexture, vUV0) * vColor`) and write `colortex4 = vec4(0.0, 0.0, 1.0, 0.0)` (`handMask = 1.0` in `.b`) so `deferred1`/`composite*` skip lighting/water/puddles/volumetrics/bloom for `handMask > 0.5` (upstream `everything.fsh:244-246` replaces hand pixels with the unlit `veil:first_person` color at the very end).
- `gbuffers_water.{vsh,fsh}`: **`/* RENDERTARGETS: 6 */` ONLY** (runs AFTER `deferred1` with `blend.gbuffers_water.colortex6 = off`! `.vsh` passes `vUV0 = vaUV0`, `vColor = vaColor`, and `flat out int vBlockId = int(mc_Entity.x + 0.5);`; `.fsh` computes `vec4 vanillaWater = texture(gtexture, vUV0) * vColor;`, executes `if (vanillaWater.a < 0.001) discard;` BEFORE writing `colortex6` (so fully transparent texels never become false water or write `depthtex0`!), and writes exact signed alpha: `colortex6 = vec4(vanillaWater.rgb, vBlockId == 207 ? vanillaWater.a : -vanillaWater.a);` — so `colortex6.a > 0.0` identifies true water blocks while preserving exact alpha for L324 and allowing non-water translucency `colortex6.a < 0.0` to alpha-blend cleanly in `composite.fsh`, while `colortex0` lit underwater scene and `colortex4` `handMask` are NEVER clobbered!).
- Non-core G-buffer stubs (`gbuffers_basic`/`textured`/`textured_lit`/`particles`/`clouds`/`weather`/`skytextured`/`item`/`beaconbeam`/`armor_glint`/`spidereyes`/`line`): `/* RENDERTARGETS: 0,1,2,3,5 */` (`.vsh` passes `vLightLevels`, `vLmCoord`, `vColor`, `vUV0`; `.fsh` packs `float packedLm = (vLightLevels.x * 16.0 + vLightLevels.y) / 255.0;`, writing `colortex0` = vanilla-lit color, `colortex1` = view normal, `colortex2` = albedo + `matId = 250/255.0`, **`colortex3 = vec4(0.0, 0.0, 0.0, packedLm)`**, and **`colortex5 = vec4(texture(lightmap, vLmCoord).rgb, 1.0)`** for the Compat GL 4.1 lightmap color carry; `deferred1.fsh` passes `colortex0` through unchanged for `matId == 250`, plus the InfField/L324 fog).
- `gbuffers_terrain.fsh`: MUST `#include "/lib/buffers.glsl"` at top so Iris allocates `RGBA16F` buffers in Slices 6A–6C before `deferred`/`composite` exist (keeping buffer format declarations explicit alongside the G-buffers, matching Iris's `JcppProcessor`-expanded directive scan across all `ProgramId.values()`).
- `overworld/final.fsh`: simple vanilla passthrough (`color = texture(colortex0, uv)`), touching NOTHING unless the user flips an explicit opt-in Iris setting `OVERWORLD_VHS` (default `false`!).

- [ ] **Step 3: Write `tools/glsl-matrix-check.mjs` + `.ps1`/`.sh` wrappers (exact working pattern!)**

`tools/glsl-matrix-check.mjs` MUST:
1. Map `.vsh` → `-S vert`, `.fsh` → `-S frag`, `.csh` → `-S comp` (skipping `.csh` under `GL41_COMPAT`!).
2. Recursively expand `#include "/..."` against `shaderpack/shaders/`.
3. Emit a temp preprocessed file with exact order: (1) `#version 430 core` (or `410 core` for Compat), (2) `#define GL43_CINEMA` (or `GL41_COMPAT`) + the profile's option values applied by rewriting the matching `#define` lines in the preprocessed source (never `-D`, which would redefine the in-source `#define` and emit a warning), (3) `tools/glsl-iris-preamble.glsl` (Iris uniforms & stage-specific `in` attributes — ONLY AFTER `#version`!), (4) expanded shader body with its original `#version` stripped!
4. Run `glslangValidator -S <stage> <tempFile>` (do **NOT** pass `--target-env opengl`: in Khronos `glslangValidator`, `--target-env opengl` implicitly enables SPIR-V mode (`-G`), which rejects Iris's binding-less opaque uniforms such as `uniform sampler2D colortex0;`) and fail with exit `1` on ANY error or warning!

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Expected: `GLSL_MATRIX_PASS: <N> shader variants compiled with 0 errors, 0 warnings`.

- [ ] **Step 4: Live Iris `1.21.11` test (`enableDebugOptions=true` in `config/iris.properties`, press `R`)**

Load `shaderpack/` in Iris `1.21.11` on your server:
- Verify zero `Iris` errors/warnings in `logs/latest.log`.
- Verify Overworld looks 100% crisp vanilla.
- Verify all 6 Backrooms dimensions render cleanly with zero black/pink missing buffers.

- [ ] **Step 5: Commit**

```powershell
git add shaderpack/ tools/glsl-iris-preamble.glsl tools/glsl-matrix-check.mjs tools/glsl-matrix-check.ps1 tools/glsl-matrix-check.sh
git commit --no-verify -m "feat(shaders): implement Phase 6A Core-profile skeleton, worldDay+fallback decoder, and GLSL CI matrix"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `0 errors, 0 warnings` AND Iris `1.21.11` loads with zero log errors.

**Task Review Checklist:**
- [ ] `getGameTime()` returns `mod(frameTimeCounter, 1200.0) / 1200.0` (never raw `frameTimeCounter`!).
- [ ] Every fragment shader declares explicit `/* RENDERTARGETS: ... */` matching `layout(location = N)`.
- [ ] Root `shaders/` decodes `worldDay` (and symmetric `worldTime` fallback when `USE_WORLDTIME_FALLBACK == 1`) across all 6 Backrooms dimensions + ViaBackwards, while `overworld/` passes through untouched.

---

## Phase 6A Test Gate

1. `node shaderpack/build-shaders.mjs && node --test shaderpack/test/properties.test.mjs && pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings` across all profiles and packaged entry stubs).
2. `(Get-ChildItem -Path shaderpack/shaders -Recurse -File | Select-String -Pattern "\b(gl_Vertex|gl_ModelViewMatrix|gl_MultiTexCoord\d*|ftransform|gl_FragColor)\b").Count` → equals `0` (word boundaries `\b` reject legacy `gl_Vertex` while allowing Core `gl_VertexID`!).
3. Live Iris `1.21.11` (`enableDebugOptions=true` in `config/iris.properties`) loads cleanly and survives 3× `R` live-reload with zero errors in `logs/latest.log`.

## Phase 6A Review Gate

- [ ] Real Iris `1.21.11` confirms Overworld renders 100% vanilla with zero unintended tint or warp.
- [ ] All 6 Backrooms dimensions render cleanly with zero black/pink missing render targets.
- [ ] `shaders.properties` binds all 14 static textures via `customTexture.<samplerName> = textures/<file>.png` (never `texture.<stage>.<customName>` or `texture.final.*`) and includes `PER_BUFFER_BLENDING` in `iris.features.required`.
