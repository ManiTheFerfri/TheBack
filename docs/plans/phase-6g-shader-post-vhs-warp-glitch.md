# Phase 6G — HDR Bloom, Motion Blur, Authentic VHS, Level 2 Warp, Glitch, Overlays & Entity Static

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver Ingredients #6, #8 & #9 of Found Footage: 5-octave full-weight HDR bloom (`>= 1.0`) + diagonal CA (`0.003 * |uv.x - 0.5|`), `1.4286×` zoomed barrel distortion, normalized 51-tap velocity motion blur (skipping hand), clean YUV VHS grain/specks/chroma (**NO** scanlines/tracking bars/vignette by default!), overlays (`1..5`), Smiler/transition/L324 glitch pass, Level 2 Z-twist vertex warp, SkinWalker `distorted_entity` head jitter, and respawn player `StaticTimer` materialization!

**Upstream References:** `vhs/{highlights,highlight_blur,bloom,vhs_post,glitch}.{vsh,fsh}`, `warp_solid.vsh:56-75`, `warp_player.{vsh,fsh}`, `distorted_entity.{vsh,fsh}`, `project.md` §11.1, §11.4, §11.6 (Bugs #9, #17).

---

### Task 6G.1: 5-Octave Full-Weight HDR Bloom & Diagonal CA (`composite3..5.fsh`)

**Files:**
- Create: `shaderpack/shaders/lib/bloom.glsl` (`weight2[9]` exact Gaussian weights `{0.0002, 0.0060, 0.0606, 0.2417, 0.3829, 0.2417, 0.0606, 0.0060, 0.0002}`)
- Create: `shaderpack/shaders/composite3.{vsh,fsh}` (extract `luminance(colortex0) >= 1.0` into horizontal 5-octave strip in `colortex5`: `scale = 2, 4, 8, 16, 32` at `offset = 0.0, 0.5, 0.75, 0.875, 0.9375`!)
- Create: `shaderpack/shaders/composite4.{vsh,fsh}` (separable 9-tap horizontal + vertical Gaussian blur over `colortex5` using exact `weight2[9]` — 18 taps instead of 81 taps, exact mathematical equivalent!)
- Create: `shaderpack/shaders/composite5.{vsh,fsh}` (diagonal edge CA `chromAbb = 0.003 * abs(uv.x - 0.5)` on `colortex0` + sum all 5 octaves at explicit full weight `1.0` preserving upstream wide halation look — Bug #9!)

**Interfaces:**
- Consumes: HDR `colortex0`, `colortex5`.
- Produces: Bloomed + edge-CA `colortex0` ready for `final.{vsh,fsh}`.

- [ ] **Step 1: Implement `bloom.glsl` and `composite3..5.{vsh,fsh}`**

Exact combine in `composite5.fsh`:
```glsl
float chromAbb = 0.003 * abs(uv.x - 0.5);
vec3 baseCol;
baseCol.r = texture(colortex0, uv + vec2(chromAbb)).r;
baseCol.g = texture(colortex0, uv - vec2(chromAbb)).g;
baseCol.b = texture(colortex0, uv).b;

// 5 octaves at explicit full weight (preserving upstream wide halation, Bug #9 documented)
vec3 bloomSum = vec3(0.0);
float scales[5]  = float[](2.0, 4.0, 8.0, 16.0, 32.0);
float offsets[5] = float[](0.0, 0.5, 0.75, 0.875, 0.9375);
for (int i = 0; i < 5; i++) {
    vec2 octUv = vec2(offsets[i] + uv.x / scales[i], uv.y / scales[i]);
    float w = mix(1.0, smoothstep(0.5, 0.1, float(i) / 5.0), BLOOM_FALLOFF_TUNE); // BLOOM_FALLOFF_TUNE = 0.0 default (1:1 full weight!)
    bloomSum += texture(colortex5, octUv).rgb * w;
}
outColor = vec4(baseCol + bloomSum * 0.35, 1.0);
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `bloom.glsl` and `composite{3,4,5}.{vsh,fsh}` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] Highlight extraction uses luminance threshold `>= 1.0` (`dot(rgb, vec3(0.2126, 0.7152, 0.0722)) >= 1.0`).
- [ ] All 5 octaves (`2, 4, 8, 16, 32`) contribute at explicit full weight (`BLOOM_FALLOFF_TUNE = 0.0` default, using `float(i) / 5.0` rather than integer `i / 5`).
- [ ] Diagonal edge CA uses exact `0.003 * abs(uv.x - 0.5)`.

---

### Task 6G.2: `final.{vsh,fsh}` (Barrel Zoom, 51-Tap Motion Blur, Overlays, Clean YUV VHS & Glitch)

**Files:**
- Create: `shaderpack/shaders/lib/vhs.glsl` (`barrelDistort`, normalized `motionBlur`, `applyOverlay`, `applyVhsNoise`)
- Create: `shaderpack/shaders/lib/glitch.glsl` (`applyGlitch`)
- Modify: `shaderpack/shaders/final.{vsh,fsh}`

**Interfaces:**
- Consumes: `colortex0`, `colortex4.b` (`handMask`), `depthtex0`, `gbufferPreviousModelView`, `gbufferPreviousProjection`, `previousCameraPosition`, `vhsNoiseTex`, `youCantEscapeTex`, `creepyFace1Tex`, `creepyFace2Tex`, `WorldDayState`.
- Produces: Final cinema Found Footage screen image!

- [ ] **Step 1: Implement `vhs.glsl` & `glitch.glsl` with exact upstream equations (zero hallucinated scanlines/vignette!)**

1. **Barrel Distortion & `1.4286×` Zoom (`final.vsh` + `vhs.glsl`):**
   - `final.vsh`: `#define DISTORTION_STRENGTH 1.0` → scale clip `xy` by `1.0 / mix(1.0, 0.70, DISTORTION_STRENGTH)` (exact `1.4286×` zoom matching `vhs_post.vsh:13`!).
   - `barrelDistort(uv)`: `vec2 pos = uv * 2.0 - 1.0; float len = (length(pos) / 1.5) * DISTORTION_STRENGTH; pos += pos * len * len; return 0.5 * (pos + 1.0);` (single pass ONLY!).
2. **Normalized Velocity Motion Blur (`#define MOTION_BLUR_SAMPLES 51`, configurable `8/16/32/51`, `#define MOTION_BLUR_STRENGTH 0.5`, FIXED Bug #17a!):**
   - Skip when `texture(colortex4, uv).b > 0.5` (hand mask!).
   - Reproject using full Iris matrices including `cameraPosition - previousCameraPosition`:
     ```glsl
     vec3 ndc = vec3(uv, texture(depthtex0, uv).r) * 2.0 - 1.0;
     vec4 viewP = gbufferProjectionInverse * vec4(ndc, 1.0); viewP /= viewP.w;
     vec4 playerP = gbufferModelViewInverse * viewP;
     vec4 prevClip = gbufferPreviousProjection * (gbufferPreviousModelView * (playerP + vec4(cameraPosition - previousCameraPosition, 0.0)));
     vec2 velocity = clamp(uv - (prevClip.xy / prevClip.w * 0.5 + 0.5), vec2(-0.15), vec2(0.15));
     ```
   - Accumulate `N = MOTION_BLUR_SAMPLES` evenly spaced taps `x ∈ [-1.0, 1.0]` with exact weight **`1.0 / float(N)`** (exact `1.0` sum, zero `+2%` lift!), offset `- velocity * x * MOTION_BLUR_STRENGTH * 0.25`.
3. **Overlays (`ws.overlayState`):**
   - `1` (`blackScreen`) or `3` (`jumpscareBlack`): `color = vec3(0.0);`
   - `2` (`youCantEscape`): `uv2 = vec2(uv.x + octave(uv.y + gt * 2000.0) * 0.01, uv.y); off = uv2 + hash12(uv2 * 260.23535 + gt * 70.0) * 0.005 + hash12(vec2(gt * 4562.0)) * 0.01;` RGB split `R(off+0.001), G(off-0.001), B(off)` from `youCantEscapeTex`!
   - `4` (`creepyFace1`): `texture(creepyFace1Tex, rawUv).rgb;`
   - `5` (`creepyFace2`): `vec2 r = hash22(vec2(gt * 131.0, gt * 876.7)); color = texture(creepyFace2Tex, rawUv + r * 0.01).rgb + vec3(r.x);`
4. **Authentic Clean YUV VHS (`vhs_post.fsh:118-124` — NO scanlines, NO tracking bars, NO vignette!):**
   ```glsl
   vec3 yuv = rgb2yuv(color);
   yuv += yuv * ((hash12(uv * 260.23535 + gt * 70.0) + hash12(uv * 737.36346 + gt * 100.0)) * 2.0 - 1.0) * 0.05;
   yuv.r += step(0.99994, hash12(uv * 260.23535 + gt * 70.0)) * 10.0;
   vec2 vhsNoise = texture(vhsNoiseTex, vec2(uv.x - gt * 3000.0, uv.y + gt * 5000.0)).gb * 0.1;
   yuv.gb += vhsNoise * 0.18; // = 0.018 * vhsNoiseTex.gb
   color = max(yuv2rgb(yuv), vec3(0.0));
   ```
   *(Optional user toggles `#define OPTIONAL_SCANLINES 0`, `#define OPTIONAL_VIGNETTE 0` default strictly `0`!)*
5. **Glitch Pass (`glitch.glsl`, skipped completely when `ws.glitchTime <= 0.0001`!):**
   - Octave + hash jitter (`uv2`, `off`), barrel warp `len = length(pos) / 2.0; pos += pos * len * len; off = mix(uv, 0.5*(pos+1), g);`, pixelation `pixelCount = mix(1000.0, 700.0, clamp(g, 0.0, 1.0))` (`ratio = vec2(pixelCount, pixelCount * (1080.0 / 1920.0))`), diagonal CA `chromAbb = 0.005 * g`!

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `vhs.glsl`, `glitch.glsl`, and `final.{vsh,fsh}` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] `OPTIONAL_SCANLINES == 0` and `OPTIONAL_VIGNETTE == 0` by default (ZERO invented scanlines, tracking bars, or dark vignette!).
- [ ] `ws.glitchTime <= 0.0001` applies ZERO distortion and ZERO pixelation.
- [ ] Motion blur tap weight is strictly `1.0 / float(N)` (no `+2%` lift, Bug #17a fixed) and skips `colortex4.b > 0.5` (hand mask).
- [ ] `vhsNoiseTex` scroll uses `getGameTime() * 3000.0` / `5000.0` (`× 0.018` final chroma strength).

---

### Task 6G.3: Level 2 Z-Twist Warp, SkinWalker Head Jitter & Respawn Player `StaticTimer`

**Files:**
- Create: `shaderpack/shaders/lib/warp.glsl` (exact Level 2 Z-twist around world `(0.5, 21.5, 0.0)`!)
- Modify: `shaderpack/shaders/gbuffers_terrain.vsh` & `gbuffers_entities.vsh` (apply `applyLevel2Warp` when `levelId == 3 && ws.warpAngle > 0.00001`!)
- Modify: `shaderpack/shaders/gbuffers_entities.fsh` (apply `StaticTimer` RGB hash static on player entity when `ws.overlayState == 6` — NOT fullscreen! — and SkinWalker `distorted_entity` shimmer on SkinWalker head model!)

**Interfaces:**
- Consumes: `WorldDayState` (`warpAngle`, `overlayState`, `levelId`), `entityId` (`entity.properties` mapping `minecraft:player` → `entity.1001`).
- Produces: Exact Level 2 corridor twisting, SkinWalker distorted head, and player respawn static materialization!

- [ ] **Step 1: Write `shaderpack/shaders/lib/warp.glsl` (exact `warp_solid.vsh:56-75`)**

```glsl
vec3 applyLevel2Warp(vec3 feetPlayerPos, float warpAngle) {
    float dist = feetPlayerPos.z * 0.03 * sin(warpAngle * 200.0);
    vec3 worldPos = feetPlayerPos + cameraPosition;
    worldPos -= vec3(0.5, 21.5, 0.0);
    float c = cos(dist), s = sin(dist);
    worldPos = vec3(worldPos.x * c - worldPos.y * s,
                    worldPos.y * c + worldPos.x * s,
                    worldPos.z);
    worldPos += vec3(0.5, 21.5, 0.0);
    return worldPos - cameraPosition;
}
```

- [ ] **Step 2: Add respawn `StaticTimer` (`entityId == 1001 && ws.overlayState == 6`) and SkinWalker `distorted_entity` head jitter in `gbuffers_entities.{vsh,fsh}`**

In `gbuffers_entities.vsh` (for SkinWalker true-form head `ItemDisplay`, tagged via dedicated model/entity ID `1002` in `entity.properties` or specular tag):
```glsl
// Exact upstream distorted_entity.vsh:32
if (entityId == 1002) {
    pos += (fract(sin(pos.x) * 100000.0) / 3.0) - 0.2;
}
```
In `gbuffers_entities.fsh`:
```glsl
// Exact upstream distorted_entity.fsh:27
if (entityId == 1002) {
    albedo.rgb += fract(sin(length(vViewPos)) * 10000.0) / 20.0;
}
// Exact upstream warp_player.fsh:31-35 (entity-only StaticTimer, NOT fullscreen!)
if (entityId == 1001 && ws.overlayState == 6) {
    float gt = getGameTime();
    vec3 staticCol = vec3(
        hash12(vUV * 260.235 + gt * 70.0),
        hash12(vUV * 937.275 + gt * 70.0),
        hash12(vUV *  33.352 + gt * 70.0)
    );
    float t = fract(frameTimeCounter * 0.5);
    albedo.rgb = mix(staticCol, albedo.rgb, t);
}
```

- [ ] **Step 3: Compile check & live Iris `1.21.11` verification (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify live:
- Fluorescent lights have wide atmospheric 5-octave HDR halation + subtle diagonal CA near screen edges!
- Turning camera rapidly shows smooth 51-tap motion blur while held flashlight stays sharp (`handMask`)!
- VHS grain is crisp, filmic, and **100% free of scanlines, tracking bars, or crushed black vignette**!
- `/backroomsevent warp` in Level 2 smoothly twists the corridor around `(0.5, 21.5, 0)`!
- Looking at a Smiler smoothly ramps pixelation (`1000→700`) + barrel warp + CA, returning to ZERO distortion once gone!
- Dying & respawning shows `you_cant_escape.png` RGB split for 6s then static materialization on the player body!

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/shaders/lib/{bloom,vhs,glitch,warp}.glsl shaderpack/shaders/composite{3,4,5}.* shaderpack/shaders/final.* shaderpack/shaders/gbuffers_{terrain,entities}.*
git commit -m "feat(shaders): implement Phase 6G HDR bloom, 51-tap motion blur, authentic VHS, L2 warp, glitch, and overlays"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND live `/backroomsevent warp` + respawn `youCantEscape` + Smiler glitch verified on real Iris `1.21.11`.

**Task Review Checklist:**
- [ ] Level 2 warp pivots around world `(0.5, 21.5, 0.0)` with `dist = feetPlayerPos.z * 0.03 * sin(warpAngle * 200.0)`.
- [ ] Respawn `StaticTimer` renders ONLY on player entity geometry (`entityId == 1001 && ws.overlayState == 6`), NEVER fullscreen.
- [ ] Overworld remains 100% clean (zero warp, zero VHS, zero barrel distortion).

---

## Phase 6G Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `-Dshaders.debug.save=true`) → zero log errors.

## Phase 6G Review Gate

- [ ] `OPTIONAL_SCANLINES == 0` and `OPTIONAL_VIGNETTE == 0` by default; `glitchTime == 0` applies ZERO pixelation/distortion.
- [ ] Motion blur tap weights sum to exactly `1.0` (`1.0 / N`) and skip held hand (`colortex4.b > 0.5`).
- [ ] Real Iris `1.21.11` screenshots verified for Bloom, Motion Blur, VHS, L2 Warp, Smiler Glitch, `youCantEscape`, and Jumpscare (`CreepyFace1`/`CreepyFace2`).
