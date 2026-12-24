# Phase 6E — Wet Puddles (`20×` HDR Boost), Glossy Reflections & Normalized SSAO

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver Ingredient #5 (reflective wet floors with **`20.0×` HDR fluorescent tube boost**) and normalized view-space SSAO: Level 1 (`Y=21`) puddles, Level 324 lower (`Y=1`, all 16 portal puddle centers) & upper (`Y=65`, gas-station exclusion) puddles, glossy block & LabPBR `ItemDisplay` reflections (`Mat 22/23/25/26` + `pillar`/`red_metal_casing`/`window`, fixing Bug #11!), emissive light preservation, and normalized 14-tap SSAO blur (fixing Bug #8!).

**Upstream References:** `SSAOSamples.java:13-43`, `vhs/ssao.fsh:16-84`, `common.glsl:65-77`, `vhs/mixed.fsh:79-80`, `include/puddles.glsl:5-228`, `vhs/everything.fsh:84-169, 230-239`, `project.md` §11.1, §11.6 (Bugs #8, #11).

---

### Task 6E.1: Normalized View-Space Hemisphere SSAO (`deferred.fsh` + `deferred1.fsh` Blur)

**Files:**
- Create: `shaderpack/shaders/deferred.{vsh,fsh}` (`deferred0` computing raw SSAO → `colortex4.r`)
- Modify: `shaderpack/shaders/deferred1.fsh` (apply **normalized** 14-tap cross blur to `colortex4.r` before lighting!)

**Interfaces:**
- Consumes: `colortex1` (view normal), `colortex2` (`matId`), `colortex4.g` (`isEntity`), `colortex4.b` (`handMask`), `depthtex0` (`depthSample` = `minecraft:main:depth` equivalent), `depthtex1` (opaque depth = `opaque_final:depth` equivalent for `depth`/`viewPos`/`sampleDepth`; note that in `deferred.fsh`, `depthtex0 == depthtex1` because `gbuffers_water` runs after `deferred*`), `rnoiseDirTex` (`rnoisedir.png`).
- Produces: Smooth occlusion factor `colortex4.r ∈ [0..1]` applied to diffuse lighting in `deferred1.fsh`.

- [ ] **Step 1: Implement `shaderpack/shaders/deferred.fsh` (fixing Bug #8 sample count!)**

- Expose `#define SSAO_SAMPLES 10 // [0 10 16 25]` (default `10` = exact upstream `QUALITY = 10` at `ssao.fsh:31`, matching `profile.CINEMA` and `profile.HIGH`; `16` / `25` are documented selectable quality upgrades; Performance `0`; pre-generate the matching 50-entry hemisphere kernel array in GLSL with exact upstream radius `0.5`, length `rand(0..0.5) * min((i/50)*3, 1) * 0.5` = `0..0.25` across 50 samples and `0..0.135` for the first 10 — exact `SSAOSamples.java:30-40` — looping `i = 0 .. SSAO_SAMPLES - 1` so zero uploaded samples are wasted!).
- Skip when `SSAO_SAMPLES == 0 || depth >= 0.9999 || (matId >= 12 && matId < 200) || matId == 1 || colortex4.g > 0.5 || handMask > 0.5` → output `1.0` (exact upstream `ssao.fsh:38`: `!(material >= 12) && material != 1 && !isEntity(material2)`, where `colortex4.g > 0.5` is the `isEntity` flag written by `gbuffers_entities.fsh` with `blend.gbuffers_entities.colortex4 = off` and preserved by `deferred.fsh` which only writes `colortex4.r`; PBR `200..207` are material `0` upstream so they still receive SSAO).
- Build random tangent basis from `texture(rnoiseDirTex, uv * 100.0).xyz * 2.0 - 1.0`.
- Per sample: skip when the sampled pixel's material is `15`, `1`, or `2` (exact upstream `SSAOMaterial == 15 || SSAOMaterial == 1 || SSAOMaterial == 2`; in the plan's matId space `1` = cutout terrain, `2` is unused [kept for exact parity], while entities are tracked orthogonally via `colortex4.g > 0.5` written by `gbuffers_entities.fsh`); `sampleDepth = texture(depthtex1, proj.xy).r + 0.0001` (`viewPos`/`depth` from `depthtex1`; the skip test `depthSample` from `depthtex0` — note `depthtex0 == depthtex1` during `deferred.fsh` since `gbuffers_water` runs after `deferred*`); if `proj.z > sampleDepth`, accumulate `1.5 * smoothstep(0.0, 1.0, 1.0 / max(length(viewPos - sampleViewPos), 1e-4))`.
- **CRITICAL (`colortex4.gba` preservation):** Explicitly read `vec4 prevC4 = texture(colortex4, uv);` and output `outColortex4 = vec4(clamp(1.0 - (occlusion / float(SSAO_SAMPLES)) * 1.5, 0.0, 1.0), prevC4.gba);` so `isEntity` (`colortex4.g`) and `handMask` (`colortex4.b`) are NEVER wiped!

- [ ] **Step 2: Apply exact unit-sum (`1.0`) 14-tap blur in `deferred1.fsh` (fixing Bug #8 `8/7` lift!)**

```glsl
// FIXED Bug #8: 14 taps (7 X + 7 Y) with coeff = 1.0 / 14.0 and ZERO "* 2" multipliers -> exact 1.0 sum!
float blurSsao(vec2 uv) {
    float acc = 0.0;
    const float coeff = 1.0 / 14.0;
    const float stepUv = 0.001;
    for (int x = -3; x <= 3; x++) {
        acc += coeff * texture(colortex4, uv + vec2(float(x) * stepUv, 0.0)).r;
        acc += coeff * texture(colortex4, uv + vec2(0.0, float(x) * stepUv)).r;
    }
    return clamp(acc, 0.0, 1.0);
}
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `deferred.{vsh,fsh}` and `deferred1.fsh` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] `blurSsao` uses `coeff = 1.0 / 14.0` with **zero** `* 2` multipliers (exact `1.0` sum, zero `+14%` white lift!).
- [ ] `deferred.fsh` skips sky (`depth >= 0.9999`), all materials `>= 12` (except PBR `200..207`), cutout (`1`), entities (`colortex4.g > 0.5`), held hand (`handMask > 0.5`), and per-sample `15/1/2` (exact upstream `ssao.fsh`).
- [ ] `SSAO_SAMPLES` matches loop count (`10`/`16`/`25`, never hard-coded `10` with wasted samples).

---

### Task 6E.2: Wet Puddles (`20×` HDR Boost) & Glossy Block / LabPBR Prop Reflections (`composite1.fsh`)

**Files:**
- Create: `shaderpack/shaders/lib/puddles.glsl` (exact `100`-step + `10`-step binary-search SSR, `20.0×` HDR reflection boost when `luminance(refl) >= 1.0`, L1 `Y=21` & L324 `Y=1` (16 centers) & `Y=65` puddle noise & thresholds!)
- Create: `shaderpack/shaders/composite1.{vsh,fsh}`

**Interfaces:**
- Consumes: `colortex0` (lit HDR scene), `colortex1` (view normal + LabPBR smoothness), `colortex2` (`matId`), `colortex3` (LabPBR `F0`, `emissive`), `colortex4.g` (`isEntity`), `colortex4.b` (`handMask`), `colortex6.a` (signed translucent alpha: `> 0.0` water, `< 0.0` non-water translucency, `0.0` cleared background), `depthtex0` (main depth for glossy reflections & puddle projection `viewPos`/`worldPos`, matching `everything.fsh:107,134,158`), `depthtex1` (opaque depth for the L324 `Y = 65.0` gas-station cutout exclusion, matching `everything.fsh:146`), `puddleNoiseTex`, `puddleNoise2Tex`.
- Produces: Reflective wet puddles + glossy block/prop reflections + preserved emissive fixtures in `colortex0`.

- [ ] **Step 1: Implement `shaderpack/shaders/lib/puddles.glsl` with exact upstream parameters**

- Guard the whole puddle pass behind `#define PUDDLES 1 // [0 1]` (declared in `composite1.fsh`; `PUDDLES == 0` skips puddle SSR entirely — referenced by Phase 6H's Iris profiles).

Exact puddle SSR + **`20.0×` HDR boost** + **`REFLECTIVITY = 0.6` & `-ReflectionMultiplier`** (`puddles.glsl:5-163`):
- Exact 3-axis projected hash (`upstream/include/puddles.glsl:12-18`, used for `jitter = (hash(worldSpace) * 2.0 - 1.0) * jitterMult`):
  ```glsl
  vec3 hash(vec3 p) {
      p = vec3(dot(p, vec3(127.1, 311.7, -74.7)),
               dot(p, vec3(269.5, 183.3, 246.1)),
               dot(p, vec3(113.5, 271.9, 124.6)));
      return fract(sin(p) * 43758.5453123);
  }
  ```
- Raymarch parameters: `rayStep = 0.1`, `maxSteps = 100`, `binSteps = 10`, thickness `> 0.0008 → continue` (skip this step, keep marching; out-of-screen → break and return the last `projectedCoords.xy`, no `-1` sentinel), ray origin/direction `rayMarch(jitter + reflected * max(rayStep, -viewPos.z), viewPos, DepthSampler)` with the 10-step binary search (`dir *= 0.5; if (dDepth > 0) Pos -= dir; else Pos += dir;`), `cameraBobOffset = vec3(0.0)` (defined in `common.glsl`), `dCoords = smoothstep(0.4, 0.5, abs(0.5 - proj.xy))`, `screenEdgeFactor = clamp(1.0 - (dCoords.x + dCoords.y), 0.0, 1.0)`, **`float rm = screenEdgeFactor * reflected.z; float reflMult = clamp(-rm, 0.0, 1.0);`** (preserving negative `-Z` view-space sign; the inner mix factor is the UNCLAMPED `-rm`!).
- When SSR hits:
  ```glsl
  vec3 refl = texture(colortex0, hitUV).rgb;
  if (dot(refl, vec3(0.2, 0.7, 0.1)) >= 1.0) { // exact Veil luminance() = dot(c, vec3(0.2, 0.7, 0.1))
      refl *= 20.0; // Signature Found Footage razor-bright fluorescent tube puddle reflection!
  }
  refl = mix(baseColor, mix(baseColor, refl * reflMult, -rm), 0.6); // REFLECTIVITY = 0.6! inner mix factor is unclamped -rm
  ```
- Noise formula (`SCALE = 0.8`, `vec4 noise` per-channel matching `noise.r` gates and per-channel mixes):
  ```glsl
  vec4 n1 = texture(puddleNoiseTex,  worldPos.xz * 0.02 * 0.8);
  vec4 n2 = texture(puddleNoise2Tex, worldPos.xz * 0.50 * 0.8);
  vec4 noise = clamp(smoothstep(0.1, 0.9, n2) * 0.2, 0.0, 1.0) + smoothstep(0.1, 0.9, n1);
  ```
- Exact 16 L324 lower puddle centers (`Y = 1.0`, `maxDist = 10.0`):
  `(±300, 0), (0, ±300), (±150, ±150), (±100, ±200), (±200, ±100)`.
  - For `Y = 1.0`: `d = min_i(min(length(worldPos.xz - center[i]), 10.0)); noise *= d / 10.0; if (d < 10.0 && noise.r < 0.4) color.rgb *= (noise.r * 3.0) * (d / 10.0);`
- Smoothstep final mask `noise = clamp(smoothstep(0.3, 0.7, noise), 0.0, 1.0);`
- Exact calls in `composite1.fsh` using `depthtex0` for puddle projection (`everything.fsh:107,134,158`) and `depthtex1` for the L324 gas-station cutout exclusion (`everything.fsh:146`), gated on **`abs(worldPos.y - targetY) <= 0.001 && (!(colortex4.g > 0.5) || matId == 22) && length(viewPos) <= 150.0 && !(texture(colortex6, uv).a > 0.0) && handMask < 0.5`** (`colortex6.a > 0.0` tests water cleanly even when preserved `vanillaWater.a < 0.5`!) so `matId == 22` (`plastic`/`pillar`) ONLY bypasses the entity guard (matching upstream `everything.fsh:105` `(!(compat.a > 0.0) && !(compat2.a > 0.0) && !isEntity(TransparentMat)) || OpaqueMat == 22`, where `colortex4.g > 0.5` is the `isEntity` flag written by `gbuffers_entities.fsh` with `blend.gbuffers_entities.colortex4 = off` and preserved by `deferred.fsh` which only writes `colortex4.r`) and NEVER bypasses the `puddles.glsl:130` `abs(worldPos.y - targetY) <= 0.001` Y height check:
  - **Level 1 (`levelId == 2`):** `Y = 21.0`, `full = 0.5, dithered = 0.8, wet = 0.85`, 0 centers.
  - **Level 324 lower (`levelId == 6`):** `Y = 1.0`, `full = 0.4, dithered = 0.7, wet = 0.75`, 16 centers.
  - **Level 324 upper (`levelId == 6`):** `Y = 65.0`, `full = 0.4, dithered = 0.9, wet = 0.95`, 0 centers, **excluded** inside gas station using `depthtex1`-projected `opaqueWorldPos`: `!(opaqueWorldPos.z > 0.0 && opaqueWorldPos.z < 27.0 && opaqueWorldPos.x > 33.0 && opaqueWorldPos.x < 56.0)` (`everything.fsh:146`).
- Reflection tiers:
  - `noise.r < full`: SSR (`jitter = 0.02`), `color = mix(refl, mainTexture, noise) - noise * 0.02; color -= (1.0 - noise) * 0.1;` with `mainTexture = texture(colortex0, uv)` sampled at entry to `composite1` (pre-puddle color) and `vec4 noise` (per-channel) for the mix, `noise.r` for gates.
  - `noise.r < dithered`: SSR (`jitter = 0.4`), same mix/darken.
  - `noise.r < wet`: `color -= 0.015`.

- [ ] **Step 2: Glossy blocks (`Mat 22/23/25/26`) & LabPBR glossy `ItemDisplay` props (fixing Bug #11!)** — **run BEFORE Step 1 puddles** in `composite1.fsh` (upstream `everything.fsh:86-102` glossy → `:104-171` puddles).

- Exact upstream `everything.fsh:84-101` + `puddles.glsl:90-102`: `gbuffers_entities.fsh` identifies `pillar (22)`, `red_metal_casing (23)`, `window (25)`, and `emergency_light (19)` via LabPBR `_s.b` porosity sentinels `250..253/255` (`250` → `22`, `251` → `23`, `252` → `25`, `253` → `19`) and writes those `matId`s to `colortex2.a` while still keeping `colortex4.g = 1.0`, so all four prop branches are live. For `Mat 22` (`plastic` full-cube `note_block` terrain block with `mc_Entity == 22`, and `pillar` `ItemDisplay` prop with `matId == 22`) → `getReflection7(color, uv, vec4(worldToViewSpaceDirection(vec3(0.0, 1.0, 0.0)), 1.0), cameraBobOffset, colortex0, depthtex0, 1)` where `getReflection7` recomputes `float depth = texture(depthtex0, uv).r; vec3 viewSpace = viewPosFromDepth(depth, uv);` (upstream `TransparentDepthSampler = veil:transparent_final:depth` = Iris `depthtex0`) and calls the 6-arg `getReflection(color, normal, viewSpace, cameraBobOffset, 0.02, colortex0, depthtex0) / strength`, followed by `mix(color, mainTexture, 0.9) - 0.018; color -= 0.03;` with `mainTexture = texture(colortex0, uv)` sampled before modification; `Mat 23` (`red_metal_casing`) → same `/ 10.0`; `Mat 26` (`floor_tiling`) → same `/ 20.0`; `Mat 25` (`window`, dead upstream in Bug #11, restored here!) and other glossy LabPBR `ItemDisplay` props (`colortex1.w >= 0.70`) → `getReflection7` weighted by LabPBR `_s` smoothness (`colortex1.w`) and Fresnel `F0 = colortex3.r`; then `color = mix(color, mainTexture, 0.9) - (0.9 * 0.02); color -= (1.0 - 0.7) * 0.1;` — note the fixed **up-facing view normal** `worldToViewSpaceDirection((0,1,0))` (not the surface normal) and the `/ strength` division.
- **Exact emergency-light lens boost (`everything.fsh:231-240`) — applied in `composite1.fsh` (and preserved un-fogged through `composite2.fsh` L1 mist!):** when `matId == 19 || matId == 20 || (matId >= 27 && matId <= 31)` (all 6 red mounts + white mount, including `emergency_light` `ItemDisplay` identified via `_s.b = 253/255` → `matId == 19`), sample `testColor = texture(colortex2, uv)` (raw albedo) and boost ONLY pure-white (`testColor.r + testColor.g + testColor.b >= 3.0` → `color = testColor`) or pure-red (`testColor.r >= 1.0 && testColor.g + testColor.b <= 0.0` → `color = vec4(1.0, 0.0, 0.0, 1.0)`) lens pixels (NEVER the grey metal housing!).
- Skip puddle darkening on emissive light pixels (`colortex3.b > 0.0 || matId == 100`, plus pure-white `r+g+b >= 3.0` or pure-red `r >= 1.0 && g+b <= 0.0` lens pixels of `matId == 19 || matId == 20 || (matId >= 27 && matId <= 31)`, NEVER the grey metal housing!) so they stay at `1.0` at the `[0, 1]` LDR clamp ceiling and cleanly trigger Phase 6G's `>= 1.0` bloom threshold.
- **LDR clamp (matches upstream `everything_prebloom` RGBA8):** `outColor = vec4(clamp(color.rgb, 0.0, 1.0), 1.0);` at the end of `composite1.fsh`.

- [ ] **Step 3: Compile check & live Iris `1.21.11` verification (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify live in `/level level1` and `/level level324`:
- Level 1 floor (`Y=21`) has razor-sharp glossy puddles reflecting overhead fluorescent tubes brightly (`20×` boost!), rough damp edges, and soft corner SSAO with zero white washout!
- Level 324 `Y=1` tunnel has 16 distinct portal puddles (`(300, 0)`, etc.); `Y=65` asphalt has wet reflections outside the gas station and stays DRY inside the gas station interior (`x∈(33,56), z∈(0,27)`)!

- [ ] **Step 4: Commit**

```powershell
git add shaderpack/shaders/deferred.* shaderpack/shaders/deferred1.fsh shaderpack/shaders/lib/puddles.glsl shaderpack/shaders/composite1.* shaderpack/shaders/program/
git commit --no-verify -m "feat(shaders): implement Phase 6E normalized SSAO, 20x HDR wet puddles, and glossy LabPBR SSR"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND real Iris `1.21.11` live `R` reload confirms L1 `Y=21` & L324 `Y=1`/`Y=65` wet reflections.

**Task Review Checklist:**
- [ ] Puddle reflections boost `luminance(refl) >= 1.0` by **`20.0×`**.
- [ ] Level 324 `Y=1` uses all 16 exact portal puddle centers; `Y=65` excludes gas station interior `z ∈ (0, 27) && x ∈ (33, 56)`.
- [ ] Glossy blocks & `ItemDisplay` props (`Mat 22/23/25/26`: `plastic`/`pillar`, `red_metal_casing`, `window`, `floor_tiling`) reflect via `getReflection7` with LabPBR `_s` smoothness (`colortex1.w`) and Fresnel `F0` (`colortex3.r`) weighting, and `emergency_light` (`matId == 19`) is identified via `_s.b = 253/255` with lens-only boost in `composite1.fsh`.

---

## Phase 6E Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `enableDebugOptions=true` in `config/iris.properties`) in `/level level1` & `/level level324` → zero log errors.

## Phase 6E Review Gate

- [ ] `blurSsao` uses `coeff = 1.0 / 14.0` with **zero** `* 2` multipliers (exact `1.0` sum!).
- [ ] Real Iris `1.21.11` screenshots confirm bright fluorescent reflections in Level 1 puddles, 16 puddles in L324 lower tunnel, and dry gas station interior in Level 324.
