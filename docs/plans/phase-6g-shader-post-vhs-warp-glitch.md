# Phase 6G — HDR Bloom, Motion Blur, Authentic VHS, Level 2 Warp, Glitch, Overlays & Entity Static

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver Ingredients #6, #8 & #9 of Found Footage: 5-octave full-weight HDR bloom (`>= 1.0`) + diagonal CA (`0.003 * |uv.x - 0.5|`), `1.4286×` zoomed barrel distortion, normalized 51-tap velocity motion blur (skipping hand), clean YUV VHS grain/specks/chroma (**NO** scanlines/tracking bars/vignette by default!), overlays (`1..5`), Smiler/transition/L324 glitch pass, Level 2 Z-twist vertex warp, SkinWalker `distorted_entity` head jitter, and respawn player `StaticTimer` materialization!

**Upstream References:** `vhs/{highlights,highlight_blur,bloom,vhs_post,glitch}.{vsh,fsh}`, `warp_solid.vsh:56-75`, `warp_player.{vsh,fsh}`, `distorted_entity.{vsh,fsh}`, `project.md` §11.1, §11.4, §11.6 (Bugs #9, #17).

---

### Task 6G.1: 5-Octave Full-Weight HDR Bloom (True 2-Pass Separable Blur), Diagonal CA & Post-Bloom L324 Cones (`composite3..6.fsh`)

**Files:**
- Create: `shaderpack/shaders/lib/bloom.glsl` (`weight2[9]` exact Gaussian weights `{0.0002, 0.0060, 0.0606, 0.2417, 0.3829, 0.2417, 0.0606, 0.0060, 0.0002}`; declares `#define BLOOM_FALLOFF_TUNE 0.0 // [0.0 1.0]` — default `0.0` = explicit full weight `1.0` for all 5 octaves, per Bug #9; **exact upstream `texelBlur` gain: each 1D pass uses `weight2[i] / 9.0` so the 2D kernel sums to `1/81`, then `× 25.0` → effective `25/81 ≈ 0.3086×` a normalized Gaussian, Bug #20**)
- Create: `shaderpack/shaders/composite3.{vsh,fsh}` (exact upstream `highlights.fsh`: sum 5 octaves of `colortex0` at `uv = (texCoord - offset) * scale` with `scale = 2, 4, 8, 16, 32` and `offset = 0.0, 0.5, 0.75, 0.875, 0.9375` (out-of-range octave samples = `0`), threshold the **sum** `dot(sum, vec3(0.2126, 0.7152, 0.0722)) >= 1.0`, output `clamp(sum, 0, 1)` else `0` into `colortex5` — Bug #21!)
- Create: `shaderpack/shaders/composite4.{vsh,fsh}` (**Pass 1 of separable blur: 9-tap HORIZONTAL Gaussian blur ONLY** over `colortex5` → `colortex5`, weights `weight2[i] / 9.0`, sampled with `texelFetch(colortex5, clamp(ivec2(gl_FragCoord.xy) + ivec2(i - 4, 0), ivec2(0), textureSize(colortex5, 0) - ivec2(1)), 0)` — exact upstream `texelBlur` (`common.glsl:56-67`), NO octave-bound clamp so the kernel crosses octave boundaries exactly like upstream; the clamp only guards out-of-range edge taps, which are undefined in GLSL and never affect interior pixels!)
- Create: `shaderpack/shaders/composite5.{vsh,fsh}` (**Pass 2 of separable blur: 9-tap VERTICAL Gaussian blur ONLY** over `colortex5` → `colortex5`, weights `weight2[i] / 9.0`, `texelFetch(colortex5, clamp(ivec2(gl_FragCoord.xy) + ivec2(0, i - 4), ivec2(0), textureSize(colortex5, 0) - ivec2(1)), 0)` — together `composite4` + `composite5` form an exact 2D 81-tap Gaussian in 18 taps, NEVER a `+` cross!)
- Create: `shaderpack/shaders/composite6.{vsh,fsh}` (diagonal edge CA `chromAbb = 0.003 * abs(uv.x - 0.5)` on `colortex0` + sum all 5 octaves of `highlight_blur` at `(uv.x + offset * scale, uv.y) / scale` at explicit full weight `1.0` [Bug #9!], clamped to `[0, 1]` [LDR parity!] + call **`applyLevel324Cones(...)`** POST-BLOOM from `volumetrics.glsl`, matching `upstream/vhs.json:45-53`!)

**Interfaces:**
- Consumes: HDR `colortex0`, `colortex5`, `volumetrics.glsl`.
- Produces: Bloomed + edge-CA + post-bloom L324 cones in `colortex0`, ready for `composite7.{vsh,fsh}` (`vhs_post`)!

- [ ] **Step 1: Implement `bloom.glsl` and `composite3..6.{vsh,fsh}`**

Exact upstream chain (`highlights.fsh` → `highlight_blur.fsh` → `bloom.fsh`), with RGBA8 clamping points preserved:
```glsl
// composite3.fsh (highlights): 5-octave SUM of colortex0, threshold the sum, clamp to [0,1]
vec3 sum = vec3(0.0);
float scales[5]  = float[](2.0, 4.0, 8.0, 16.0, 32.0);
float offsets[5] = float[](0.0, 0.5, 0.75, 0.875, 0.9375);
for (int i = 0; i < 5; i++) {
    vec2 octUv = (uv - vec2(offsets[i], 0.0)) * scales[i];
    if (all(greaterThanEqual(octUv, vec2(0.0))) && all(lessThanEqual(octUv, vec2(1.0)))) sum += clamp(texture(colortex0, octUv).rgb, 0.0, 1.0); // upstream highlights samples clamped RGBA8 everything_prebloom
}
float bright = dot(sum, vec3(0.2126, 0.7152, 0.0722));
outColor = vec4(bright >= 1.0 ? clamp(sum, 0.0, 1.0) : vec3(0.0), 1.0);

// composite4.fsh (H) / composite5.fsh (V): 9-tap Gaussian via texelFetch (no octave clamp), weights weight2[i] / 9.0 per pass (total 1/81), then * 25.0, clamp [0,1]
// (composite5.fsh output) outColor = vec4(clamp(blurred * 25.0, 0.0, 1.0), 1.0);

// composite6.fsh (bloom): CA + sum 5 octaves of highlight_blur (weight 1.0), clamp [0,1], then L324 cones
float chromAbb = 0.003 * abs(uv.x - 0.5);
vec3 baseCol;
baseCol.r = texture(colortex0, uv + vec2(chromAbb, chromAbb)).r; // upstream bloom.fsh:30 texCoord + chromAbb adds to BOTH x and y (diagonal!)
baseCol.g = texture(colortex0, uv - vec2(chromAbb, chromAbb)).g;
baseCol.b = texture(colortex0, uv).b;
vec3 bloomSum = vec3(0.0);
for (int i = 0; i < 5; i++) {
    vec2 octUv = vec2(uv.x + offsets[i] * scales[i], uv.y) / scales[i];
    // Ordered GLSL smoothstep edges (edge0 < edge1) inverted to avoid GLSL UB!
    float w = mix(1.0, 1.0 - smoothstep(0.1, 0.5, float(i) / 5.0), BLOOM_FALLOFF_TUNE); // BLOOM_FALLOFF_TUNE = 0.0 default (1:1 full weight!)
    bloomSum += texture(colortex5, octUv).rgb * w;
}
vec3 combined = clamp(baseCol + bloomSum, 0.0, 1.0);
if (ws.overlayState == 1) combined = vec3(0.0); // upstream blackScreen in everything.fsh:249-251, before light_cone
if (levelId == 6) combined = clamp(applyLevel324Cones(combined, uv, viewPos, worldPos), 0.0, 1.0);
if (ws.overlayState == 3) combined = vec3(0.0); // jumpscareBlack AFTER applyLevel324Cones (matching upstream vhs_post.fsh:107-108 so L324 cones never draw over jumpscare black!)
outColor = vec4(combined, 1.0);
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `bloom.glsl` and `composite{3,4,5,6}.{vsh,fsh}` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] Highlight extraction thresholds the **5-octave sum** (`dot(sum, vec3(0.2126, 0.7152, 0.0722)) >= 1.0`) and outputs `clamp(sum, 0, 1)` else `0` (exact upstream `highlights.fsh`, Bug #21).
- [ ] Separable blur runs in **TWO** passes (`composite4` H → `composite5` V), weights `weight2[i] / 9.0` per pass (total `1/81`), `× 25.0` then clamp `[0,1]` (exact upstream `texelBlur * 25.0` gain `25/81`, Bug #20).
- [ ] All 5 octaves (`2, 4, 8, 16, 32`) contribute at explicit full weight (`BLOOM_FALLOFF_TUNE = 0.0` default), `base + bloomSum` is clamped to `[0,1]` (LDR parity), and L324 9 cones run POST-BLOOM in `composite6.fsh`.
- [ ] Diagonal edge CA uses exact `0.003 * abs(uv.x - 0.5)`.

---

### Task 6G.2: Separate `composite7.{vsh,fsh}` (`vhs_post`) & `final.{vsh,fsh}` (`glitch`, Matching `upstream/vhs.json:54-65`!)

**Files:**
- Create: `shaderpack/shaders/lib/vhs.glsl` (`barrelDistort`, normalized NDC-velocity `motionBlur`, `applyOverlay`, `applyVhsNoise`)
- Create: `shaderpack/shaders/lib/glitch.glsl` (`applyGlitch` sampling post-VHS `colortex0` neighbors!)
- Create: `shaderpack/shaders/composite7.{vsh,fsh}` (`vhs_post` → `colortex0`: barrel zoom, 51-tap NDC motion blur, overlays `1..5`, clean YUV VHS!)
- Modify: `shaderpack/shaders/final.{vsh,fsh}` (`glitch` pass ONLY — `#include "/lib/buffers.glsl"` stays in `gbuffers_terrain.fsh` for centralized clarity; note Iris `1.21.11` `ShaderPack.java:297-318` scans all `ProgramId.values()` after `JcppProcessor` — reads post-VHS `colortex0` neighbors so pixelation/CA/warp distort the VHS grain cleanly just like upstream `vhs_post → swap → glitch`!)

**Interfaces:**
- Consumes: `colortex0`, `colortex4.b` (`handMask`), `depthtex0`, `gbufferPreviousModelView`, `gbufferPreviousProjection`, `previousCameraPosition`, `vhsNoiseTex`, `youCantEscapeTex`, `creepyFace1Tex`, `creepyFace2Tex`, `WorldDayState`.
- Produces: Final cinema Found Footage screen image!

- [ ] **Step 1: Implement `vhs.glsl` (`composite7.{vsh,fsh}`) & `glitch.glsl` (`final.{vsh,fsh}`)**

1. **Cutscene Camera Roll + Barrel Distortion & `1.4286×` Zoom (`composite7.vsh` + `vhs.glsl`):**
   - `composite7.vsh`: `#define DISTORTION_STRENGTH 1.0` → map Iris `FullScreenQuadRenderer`'s `[0, 1]²` `vaPosition` via `vec4 clipPos = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);` (converting to NDC `[-1, 1]²`) BEFORE applying the `1.0 / mix(1.0, 0.70, DISTORTION_STRENGTH)` barrel zoom (`gl_Position = vec4(clipPos.xy / mix(1.0, 0.70, DISTORTION_STRENGTH), clipPos.zw);`, exact `1.4286×` zoom matching `vhs_post.vsh:13`!), and pass `vUV = vaUV0`. **CRITICAL:** `composite7.fsh` MUST use the interpolated vertex `vUV` (NEVER `gl_FragCoord.xy / vec2(viewWidth, viewHeight)`!), or barrel distortion reveals black corners!
   - **Cutscene UV Roll (`ws.isCutscene && abs(ws.cutsceneRollRad) > 0.001`):** before `barrelDistort`, rotate `vUV` around `(0.5, 0.5)` in aspect-corrected space with an inscribing zoom factor so both Phase 2 fall roll (`20° → -20° → 0°`) and Phase 3 sideways lying-on-carpet roll (`~83°`) fill the viewport cleanly with zero black corners:
     ```glsl
     vec2 applyCutsceneRoll(vec2 uv, float rollRad) {
         float aspect = viewWidth / max(viewHeight, 1.0);
         float c = cos(rollRad), s = sin(rollRad);
         // Inscribe rotated viewport inside [0,1]^2 so corners never sample black
         float zoom = 1.0 / max(abs(c) + abs(s) * aspect, abs(c) + abs(s) / aspect);
         vec2 p = (uv - 0.5) * vec2(aspect, 1.0) * zoom;
         vec2 r = vec2(p.x * c - p.y * s, p.x * s + p.y * c);
         return clamp(r / vec2(aspect, 1.0) + 0.5, vec2(0.001), vec2(0.999));
     }
     ```
   - `barrelDistort(uv)`: `vec2 pos = uv * 2.0 - 1.0; float len = (length(pos) / 1.5) * DISTORTION_STRENGTH; pos += pos * len * len; return 0.5 * (pos + 1.0);` (single pass ONLY!).
2. **Normalized Velocity Motion Blur (`#define MOTION_BLUR_SAMPLES 51 // [0 16 25 51]`, `#define MOTION_BLUR_STRENGTH 0.5`, FIXED Bug #17a & exact upstream NDC velocity scale!):**
   - Skip when `MOTION_BLUR_SAMPLES == 0 || texture(colortex4, uv).b > 0.5` (hand mask!).
   - Reproject using full Iris matrices in **NDC space `[-1, 1]`** (matching `vhs_post.fsh:73`, `2×` UV space — NEVER drop the factor of 2!):
     ```glsl
     vec3 ndc = vec3(uv, texture(depthtex0, uv).r) * 2.0 - 1.0;
     vec4 viewP = gbufferProjectionInverse * vec4(ndc, 1.0); viewP /= viewP.w;
     vec4 playerP = gbufferModelViewInverse * viewP;
     vec4 prevClip = gbufferPreviousProjection * (gbufferPreviousModelView * (playerP + vec4(cameraPosition - previousCameraPosition, 0.0)));
     vec2 prevNdc = prevClip.xy / prevClip.w;
     vec2 velocity = ndc.xy - prevNdc; // upstream vhs_post.fsh:73 has no clamp
     ```
   - Accumulate `N = MOTION_BLUR_SAMPLES` evenly spaced taps `x ∈ [-1.0, 1.0]` with exact weight **`1.0 / float(N)`** (exact `1.0` sum, zero `+2%` lift!), offset `- velocity * x * MOTION_BLUR_STRENGTH * 0.25`.
3. **Overlays (`ws.overlayState` in `composite7.fsh`):**
   - `1` (`blackScreen`): `color = vec3(0.0);` — apply in `composite6.fsh` BEFORE `applyLevel324Cones(...)` (upstream `blackScreen` is in `everything.fsh:249-251`, before `light_cone`, so L324 cones still draw over the black screen!).
   - `3` (`jumpscareBlack`): `color = vec3(0.0);` — apply **AFTER** `applyLevel324Cones(...)` (and in `composite7.fsh` after motion blur, matching `upstream/vhs_post.fsh:107-108` so L324 gas-station cones never draw over the jumpscare black screen!).
   - `2` (`youCantEscape`): `uv2 = vec2(uv.x + octave(uv.y + gt * 2000.0) * 0.01, uv.y); off = uv2 + hash12(uv2 * 260.23535 + gt * 70.0) * 0.005 + hash12(vec2(gt * 4562.0)) * 0.01;` RGB split `R(off+0.001), G(off-0.001), B(off)` from `youCantEscapeTex`!
   - `4` (`creepyFace1`): `texture(creepyFace1Tex, rawUv).rgb;`
   - `5` (`creepyFace2`): `vec2 r = hash22(vec2(gt * 131.0, gt * 876.7)); color = texture(creepyFace2Tex, rawUv + r * 0.01).rgb + r.x;` (upstream `vhs_post.fsh:115` `texture(CreepyFace2Image, texCoord + Rand * 0.01) + Rand.x` adds `Rand.x` to all four components; `Rand` is a per-frame Java `Random(13)`/`Random(8767)` pair in `SkinwalkerJumpscare.java:16-17,43` — the deterministic `hash22(gt)` is a documented approximation)
4. **Authentic Clean YUV VHS (`composite7.fsh`, `vhs_post.fsh:118-124` — NO scanlines, NO tracking bars, NO vignette!):**
   ```glsl
   vec3 yuv = rgb2yuv(color);
   yuv += yuv * ((hash12(uv * 260.23535 + gt * 70.0) + hash12(uv * 737.36346 + gt * 100.0)) * 2.0 - 1.0) * 0.05;
   yuv.r += step(0.99994, hash12(uv * 260.23535 + gt * 70.0)) * 10.0;
   vec2 vhsNoise = texture(vhsNoiseTex, vec2(uv.x - gt * 3000.0, uv.y + gt * 5000.0)).gb * 0.1;
   yuv.gb += vhsNoise * 0.18; // = 0.018 * vhsNoiseTex.gb
   color = clamp(yuv2rgb(yuv), 0.0, 1.0); // upstream swap is RGBA8 (clamps negatives to 0 and >1 to 1)
   ```
   *(Optional user toggles `#define OPTIONAL_SCANLINES 0 // [0 1]`, `#define OPTIONAL_VIGNETTE 0 // [0 1]` default strictly `0`!)*
5. **Glitch Pass (`final.fsh` + `glitch.glsl`, skipped completely when `ws.glitchTime <= 0.0` — upstream `glitch.fsh:30` `if (glitchTime > 0)`):**
   - Samples post-VHS `colortex0`! `float g = ws.glitchTime;` (unclamped — exact upstream `glitch.fsh:34-50`, Bug #34: L324 green wool can reach `4.0`, giving `pixelCount = mix(1000, 700, 4) = -200` → mirrored/pixelated output)
   - Octave + hash jitter (`uv2`, `off`), barrel warp `len = length(pos) / 2.0; pos += pos * len * len; off = mix(uv, 0.5*(pos+1), g);`, pixelation `pixelCount = mix(1000.0, 700.0, g)` (`ratio = vec2(pixelCount, pixelCount * (1080.0 / 1920.0))`), diagonal CA `chromAbb = 0.005 * g` applied as scalar `uv + chromAbb` / `uv - chromAbb` (adds to BOTH x and y — upstream `glitch.fsh:49-50`)!

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `vhs.glsl`, `glitch.glsl`, `composite7.{vsh,fsh}`, and `final.{vsh,fsh}` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] `composite7.fsh` runs `vhs_post` and `final.fsh` runs `glitch` in **two separate passes** (`composite7` → `colortex0` → `final`).
- [ ] `composite7.fsh` uses interpolated `vUV` (not `gl_FragCoord`), NDC-space velocity (`ndc.xy - prevNdc`), `1.0 / float(N)` motion blur weight, and skips `colortex4.b > 0.5`.
- [ ] `OPTIONAL_SCANLINES == 0` and `OPTIONAL_VIGNETTE == 0` by default; `ws.glitchTime <= 0.0001` applies ZERO distortion and ZERO pixelation.

---

### Task 6G.3: Level 2 Z-Twist Warp (Terrain + World-Space Entities), SkinWalker Head Jitter (`_s` Sentinel) & Local Respawn `StaticTimer`

**Files:**
- Create: `shaderpack/shaders/lib/warp.glsl` (exact Level 2 Z-twist around world `(0.5, 21.5, 0.0)`!)
- `gbuffers_entities.fsh` (`/* RENDERTARGETS: 0,1,2,3,4,5 */`, `blend.gbuffers_entities.colortex4 = off`, `blend.gbuffers_entities.colortex5 = off`): writes `colortex4 = vec4(0.0, 1.0, 0.0, 0.0)` (`isEntity = 1.0`) and `colortex5 = vec4(texture(lightmap, vLmCoord).rgb, 1.0)`, and decodes prop `matId` into `colortex2.a = matId / 255.0` via exact LabPBR `_s.b` porosity sentinels (`abs(specTex.b - 250.0/255.0) < 0.001` → `22` `pillar`, `abs(specTex.b - 251.0/255.0) < 0.001` → `23` `red_metal_casing`, `abs(specTex.b - 252.0/255.0) < 0.001` → `25` `window`, `abs(specTex.b - 253.0/255.0) < 0.001` → `19` `emergency_light`, else `4` for all other entities/props/player/Smiler/SkinWalker); cutout terrain writes `matId = 1`. Because `colortex4.g = 1.0` preserves entity identity orthogonally (preserved by `deferred.fsh` which only writes `colortex4.r`), `colortex2.a` carries prop `matId` cleanly for Phase 6E's glossy reflection (`Mat 22/23/25`) and emergency-light lens boost (`Mat 19`) branches while SSAO and puddle entity guards check `colortex4.g > 0.5` (`plastic` is a full-cube `note_block` terrain block with `mc_Entity == 22` and `colortex4.g == 0.0`).
- Modify: `shaderpack/shaders/gbuffers_terrain.vsh` & `gbuffers_entities.vsh` (apply `applyLevel2Warp` ONLY when **`levelId == 3 && !ws.isCutscene && ws.overlayState != 6 && ws.warpAngle > 0.00001`** so respawning during `Level2Warp` pauses vertex warp cleanly instead of twisting by `staticProgress`! — **CRITICAL:** in `gbuffers_entities.vsh`, convert entity-local `vaPosition` into feet/player space via `(gbufferModelViewInverse * (modelViewMatrix * vec4(vaPosition, 1.0))).xyz` FIRST, warp it, then re-project via `gbufferProjection * gbufferModelView`! — **AND add the exact upstream `distorted_entity.vsh:31` SkinWalker vertex jitter**: when `abs(textureLod(specular, vaUV0, 0.0).b - 254.0/255.0) < 0.001` (exact LabPBR `_s.b` `254/255` sentinel, matching `gbuffers_entities.fsh` so `253/255 = 0.992157` never matches), offset the entity-local position by `(fract(sin(vaPosition.x) * 100000.0) / 3.0) - 0.2` before projection!)
- Modify: `shaderpack/shaders/gbuffers_entities.fsh` (apply one-shot `StaticTimer` RGB hash static ONLY on `entityId == 1001` [`minecraft:current_player` in `entity.properties`!] when `ws.overlayState == 6` using **`ws.staticProgress`** decoded cleanly by `worldday_decode.glsl` — works identically in both `NATIVE_WORLDDAY` and `FALLBACK_WORLDTIME_NON_SUNLIT` on non-sunlit levels; on sunlit levels (Poolrooms/Infinite Field) it is native-`worldDay`-only because the sky is visible and `worldTime` must stay a valid solar time (the fallback deliberately does not carry `overlayState == 6` there) — NEVER affects other players, NEVER fullscreen, NEVER corrupts `warpAngle`! — and apply SkinWalker `distorted_entity` shimmer ONLY where LabPBR `_s.png` porosity sentinel `abs(specTex.b - 254.0/255.0) < 0.001` [`254/255`, so `253/255 = 0.992157` never matches] — NEVER tag `minecraft:item_display` in `entity.properties`!)

**Interfaces:**
- Consumes: `WorldDayState` (`warpAngle`, `overlayState`, `levelId`), `entityId` (`entity.properties` mapping `entity.1001 = minecraft:current_player`), LabPBR `specular.b` sentinel (`254/255`) on SkinWalker head texture.
- Produces: Exact Level 2 corridor + entity twisting, SkinWalker distorted head (zero collateral jitter on props/Smiler/Walker!), and exact one-shot `0→1` local player respawn static materialization!

- [ ] **Step 1: Write `shaderpack/shaders/lib/warp.glsl` (exact `warp_solid.vsh:56-75`)**

```glsl
vec3 applyLevel2Warp(vec3 playerPos, float warpAngle) {
    float dist = playerPos.z * 0.03 * sin(warpAngle * 200.0);
    vec3 worldPos = playerPos + cameraPosition;
    worldPos -= vec3(0.5, 21.5, 0.0);
    float c = cos(dist), s = sin(dist);
    worldPos = vec3(worldPos.x * c - worldPos.y * s,
                    worldPos.y * c + worldPos.x * s,
                    worldPos.z);
    worldPos += vec3(0.5, 21.5, 0.0);
    return worldPos - cameraPosition;
}
```

- [ ] **Step 2: Add local-player respawn `StaticTimer` (`entityId == 1001 && ws.overlayState == 6`) and `_s.b` SkinWalker head distortion in `gbuffers_entities.fsh`**

In `gbuffers_entities.fsh` (`vaUV0` and `vaColor` are vertex attributes — pass `vUV0 = vaUV0`, `vColor = vaColor` [already modulated by `ColorModulator` in Iris `VanillaCoreTransformer`], and `vVertexDistance` from `gbuffers_entities.vsh`, and declare genuine Iris `1.21.11` Core uniforms `uniform float fogStart; uniform float fogEnd; uniform vec3 fogColor; uniform vec4 entityColor;` — **`fogColor` is `vec3` in Iris (`glUniform3f`), NEVER `vec4`**, and NEVER non-existent vanilla `ColorModulator`, `FogStart`/`FogEnd`/`FogColor`, `linear_fog()`, or `overlayColor`!):
```glsl
// Sample raw diffuse texture first; apply distorted_entity shimmer BEFORE vColor multiplication (no double vColor multiply!)
vec4 albedo = texture(gtexture, vUV0);
bool isSkinWalkerHead = abs(specTex.b - 254.0 / 255.0) < 0.001; // exact 254/255 sentinel; 253/255 = 0.992157 must NOT match
if (isSkinWalkerHead) {
    // Exact upstream distorted_entity.fsh:20-27 (add shimmer to texture color before vColor multiply; vertex jitter lives in gbuffers_entities.vsh)
    albedo.rgb += fract(sin(vVertexDistance) * 10000.0) / 20.0;
}
albedo *= vColor;
if (albedo.a < 0.1) discard;
if (isSkinWalkerHead) {
    float fogFactor = clamp((vVertexDistance - fogStart) / max(fogEnd - fogStart, 1e-4), 0.0, 1.0);
    albedo.rgb = mix(albedo.rgb, fogColor, fogFactor);
}
// Iris hurt/flash overlay (correct non-inverted Iris alpha order: entityColor.a == 0.0 when unhurt!)
albedo.rgb = mix(albedo.rgb, entityColor.rgb, entityColor.a);
// Exact upstream warp_player.fsh:28-35 (local current_player ONLY, exact one-shot 0->1 fade via ws.staticProgress!)
if (entityId == 1001 && ws.overlayState == 6) {
    float gt = getGameTime();
    vec3 staticCol = vec3(
        hash12(vUV0 * 260.235 + gt * 70.0),
        hash12(vUV0 * 937.275 + gt * 70.0),
        hash12(vUV0 *  33.352 + gt * 70.0)
    );
    albedo.rgb = mix(staticCol, albedo.rgb, ws.staticProgress);
}
```

- [ ] **Step 3: Compile check & live Iris `1.21.11` verification (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify live:
- Fluorescent lights have smooth circular 5-octave HDR halation (zero `+` crosshair artifacts!) + subtle diagonal CA near screen edges!
- L324 9 gas-station cones glow cleanly post-bloom without blinding bloom washout!
- Turning camera rapidly shows smooth 51-tap motion blur while held flashlight renders cleanly (`#define SHOW_HANDS 1` default, matching `DontRenderHandMixin` which only hides the bare empty arm) and stays sharp (`handMask`)!
- VHS grain is crisp, filmic, and **100% free of scanlines, tracking bars, or crushed black vignette**!
- `/backroomsevent warp` in Level 2 smoothly twists BOTH corridor walls AND entities around `(0.5, 21.5, 0)`!
- Looking at a Smiler smoothly ramps pixelation (`1000→700`) + barrel warp + CA over post-VHS output, returning to ZERO distortion once gone!
- Dying & respawning shows `you_cant_escape.png` RGB split for 6s then clean one-shot `0→1` static materialization on the local player's body only!

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/shaders/lib/bloom.glsl shaderpack/shaders/lib/vhs.glsl shaderpack/shaders/lib/glitch.glsl shaderpack/shaders/lib/warp.glsl shaderpack/shaders/composite3.* shaderpack/shaders/composite4.* shaderpack/shaders/composite5.* shaderpack/shaders/composite6.* shaderpack/shaders/composite7.* shaderpack/shaders/final.* shaderpack/shaders/gbuffers_terrain.* shaderpack/shaders/gbuffers_entities.* shaderpack/shaders/program/
git commit --no-verify -m "feat(shaders): implement Phase 6G 2-pass HDR bloom, post-bloom cones, NDC motion blur, authentic VHS, glitch, and warp"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND live `/backroomsevent warp` + respawn `youCantEscape` + Smiler glitch verified on real Iris `1.21.11`.

**Task Review Checklist:**
- [ ] Level 2 warp converts `gbuffers_entities.vsh` `vaPosition` into feet/world space before twisting around `(0.5, 21.5, 0.0)`.
- [ ] Respawn `StaticTimer` targets `minecraft:current_player` (`entity.1001`) using `ws.staticProgress` (never clobbering `Level2Warp`'s `ws.warpAngle`), and `gbuffers_terrain`/`gbuffers_entities` gate L2 warp on `!ws.isCutscene && ws.overlayState != 6`; SkinWalker head targets LabPBR `_s.b == 254/255` (zero `minecraft:item_display` collateral jitter!).
- [ ] Cutscene camera roll (`ws.cutsceneRollRad`) rotates `composite7.fsh` UVs cleanly with aspect-corrected inscribing zoom (zero black corners).
- [ ] Overworld remains 100% clean (zero warp, zero VHS, zero barrel distortion).

---

## Phase 6G Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `enableDebugOptions=true` in `config/iris.properties`) → zero log errors.

## Phase 6G Review Gate

- [ ] `OPTIONAL_SCANLINES == 0` and `OPTIONAL_VIGNETTE == 0` by default; `glitchTime == 0` applies ZERO pixelation/distortion.
- [ ] Motion blur tap weights sum to exactly `1.0` (`1.0 / N`) and skip held hand (`colortex4.b > 0.5`).
- [ ] Real Iris `1.21.11` screenshots verified for Bloom, Motion Blur, VHS, L2 Warp, Smiler Glitch, `youCantEscape`, and Jumpscare (`CreepyFace1`/`CreepyFace2`).
