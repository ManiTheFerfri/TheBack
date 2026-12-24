# Phase 6D — Poolrooms Sun Shadows, 6-Phase Procedural Sky & Water SSR/Caustics

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver the complete photorealistic **Poolrooms** look: `2048×2048` distorted (`0.95`) sun shadowmap + 7×7 rotated PCF (`SHADOW_STRENGTH = 0.5`), fixed 6-phase sunset sky (`PoolroomsDayCycle` with Bug #7 divisor `0.10f` fixed!) + scrolling dual-layer clouds + sun disc/halo + stars, and Poolrooms water (`water_ssr.glsl`: refraction `0.02`, 3-tap scrolling normals, 175-step SSR with Bug #10 fixed, cyan sunset glow, clamped sun specular, triplanar `caustics3.png`, `Mat 18` `pool_tiles` SSR, and L324 dark `* 0.2` water).

**Upstream References:** `PoolroomsDayCycle.java:11-115`, `include/sky.glsl:4-73`, `program/sky.fsh:15-30`, `include/shadows.glsl:4-116`, `program/vhs/water.fsh:6-243`, `project.md` §11.5, §11.6 (Bugs #7, #10, #12, #15).

---

### Task 6D.1: Poolrooms Distorted Shadowmap (`2048×2048`), 7×7 Rotated PCF & 6-Phase Procedural Sky

**Files:**
- Create: `shaderpack/shaders/lib/sky.glsl` (exact 6-phase `PoolroomsDayCycle` angle/lightColor/skyColor/cloudTint, scrolling dual-layer `puddle_noise` × `clouds2`, sun disc `smoothstep(0.998, 1.0)`, sun halo `smoothstep(0.7, 1.0) * 0.6`, `stars.png` `* clamp(sin(sunsetTimer * 3.5), 0, 1)`!)
- Create: `shaderpack/shaders/lib/shadows.glsl` (`distortShadowPos(0.95)`, `49`-tap 7×7 rotated PCF with `SHADOW_STRENGTH = 0.5`, N·L wrap `clamp(lightDir * 0.5 + 0.5, 0.2, 1.0)`)
- Modify: `shaderpack/shaders/shadow.vsh` (add `const int shadowMapResolution = 2048; const float shadowDistance = 160.0;` and apply `distortShadowPos(0.95)` when `levelId == 4`!)
- Modify: `shaderpack/shaders/gbuffers_skybasic.fsh` & `gbuffers_terrain.fsh` (`matId == 15` `pool_sky` writes `sky.glsl` color + `matId = 15`!)
- Modify: `shaderpack/shaders/deferred1.fsh` (apply Poolrooms 7×7 rotated PCF shadow + skylight tint `getPoolroomsLightColor(sunsetTimer)` + sun/stars on `matId == 15`!)

**Interfaces:**
- Consumes: `worldTime` (`float sunsetTimer = float(worldTime) / 24000.0;`), `shadowtex0`, `shadowModelView`, `shadowProjection`, `puddleNoiseTex`, `clouds2Tex`, `starsTex`.
- Produces: `vec3 getPoolroomsLightColor(float t)` and `float samplePoolroomsShadow(vec3 playerPos, vec3 worldNormal, vec2 uv)` reused by Task 6D.2 (water caustics/specular!) and Phase 6F (150-step sun shafts!).

- [ ] **Step 1: Write `shaderpack/shaders/lib/sky.glsl` (fixing Bug #7 continuous angle!)**

Exact 6-phase formulas (`t = float(worldTime) / 24000.0`):
- `white = vec3(1.0)`, `orange = vec3(0.9411, 0.8156, 0.5803)`, `dark = vec3(0.3, 0.3, 0.5803)`
- `SkyColor = vec3(0.42, 0.85, 1.1)`, `SkyColor2 = vec3(1.0, 0.8, 0.2)`
- `sunsetGrad(timer, rd) = mix(SkyColor2, vec3(0.8921, 0.2686, 0.2254), clamp(rd.z + rd.y * (3.0 * timer), 0.0, 1.0))`
- **FIXED Bug #7:** `0.25..0.35` uses divisor **`0.10`** (NOT `0.15`), reaching `220°` smoothly, and `0.35..0.50` interpolates cleanly from `-140°` (`≡ 220° mod 360°`) through `-40°` to `70°`!
- Clouds use `getGameTime()` (`frameTimeCounter / 1200.0`):
  `uv  = (rd.xz * 0.5) / max(rd.y, 0.02) + getGameTime() * 10.0 + cameraPosition.xz * 0.005;`
  `uv2 = (rd.xz * 0.7) / max(rd.y, 0.02) - getGameTime() * 10.0 + cameraPosition.xz * 0.005;`
- Sun disc + halo + stars render ONLY where `matId == 15` (`pool_sky` or open Poolrooms sky — NEVER on `ceiling_light` `16`, grass, or birds, fixing Bug #12!).

- [ ] **Step 2: Write `shaderpack/shaders/lib/shadows.glsl` and wire into `shadow.vsh` & `deferred1.fsh`**

Exact `distortShadowPos`:
```glsl
vec3 distortShadowPos(vec3 clipPos) {
    float distortFactor = length(clipPos.xy) * 0.95 + 0.05;
    return vec3(clipPos.xy / distortFactor, clipPos.z * 0.2);
}
```
7×7 rotated PCF (`x, y ∈ -3..3`, `49` taps): rotate tap offset by `hash12(uv * 20.0) * 6.2831853`, step `/ 2048.0 * 0.5`, apply in linear space (`pow(2.2)` → `pow(1/2.2)`) with `clamp(1.0 - shadowSum / 49.0, 0.5, 1.0)` when `(t <= 0.32 || t >= 0.37) && lightDir > -0.01`, else `0.5`, then `* clamp(lightDir * 0.5 + 0.5, 0.2, 1.0)`.

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `sky.glsl`, `shadows.glsl`, `gbuffers_skybasic.*`, `shadow.vsh`, and `deferred1.fsh` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] `0.25..0.35` sunset angle branch uses divisor `0.10` (reaches `220°`, fixing Bug #7!) and wraps continuously through `-140°`.
- [ ] Sun disc, halo, and stars render ONLY where `matId == 15` (never on `ceiling_light = 16`, fixing Bug #12!).
- [ ] Cloud scrolling uses `getGameTime() * 10.0` (not `frameTimeCounter * 10.0`).

---

### Task 6D.2: Poolrooms Water (`gbuffers_water` + `composite.fsh`: Refraction, 175-Step SSR, Cyan Glow, Specular, Caustics & `Mat 18` SSR)

**Files:**
- Create: `shaderpack/shaders/lib/water_ssr.glsl`
- Modify: `shaderpack/shaders/gbuffers_water.{vsh,fsh}` (record `colortex4.g = 1.0` water mask, `colortex4.a = gl_FragCoord.z` water depth, `colortex6 = water surface albedo/normal`)
- Create: `shaderpack/shaders/composite.{vsh,fsh}` (`composite0` running after `deferred1.fsh`!)

**Interfaces:**
- Consumes: `colortex0` (lit opaque + underwater scene), `colortex1` (opaque view normal), `colortex2` (`matId`), `colortex4` (`waterMask`, `waterDepth`), `depthtex0` (water+opaque depth), `depthtex1` (opaque-only underwater depth!), `waterNoiseTex`, `waterNormalTex`, `causticsTex`.
- Produces: Complete Poolrooms water + `pool_tiles (18)` SSR + L324 `* 0.2` dark water in `colortex0`.

- [ ] **Step 1: Implement `shaderpack/shaders/lib/water_ssr.glsl` (fixing ALL 3 sub-bugs of Bug #10!)**

Exact fixed equations:
1. **2-tap refraction (`0.02`):**
   ```glsl
   float gt = getGameTime();
   vec2 refOff = (texture(waterNoiseTex, worldPos.xz * 0.05 + vec2(gt * 50.0)).rg - 0.5)
               + (texture(waterNoiseTex, worldPos.xz * 0.05 - vec2(0.0, gt * 50.0)).rg - 0.5);
   vec2 refractedUV = clamp(uv + refOff * 0.02, 0.001, 0.999);
   ```
2. **3-tap scrolling water normals (FIXED Bug #10a — keep BOTH vectors strictly in world space, then transform once to view space!):**
   ```glsl
   vec3 nSum = (texture(waterNormalTex, worldPos.xz * 0.1 + vec2(gt * 50.0)).rgb
              + texture(waterNormalTex, worldPos.xz * 0.1 - vec2(0.0, gt * 50.0)).rgb
              + texture(waterNormalTex, worldPos.xz * 0.1 - vec2(-gt * 103.235456, gt * 50.0)).rgb) / 3.0;
   vec3 rippleWorldN = normalize(vec3(nSum.r * 2.0 - 1.0, nSum.b * 2.0 - 1.0, nSum.g * 2.0 - 1.0));
   vec3 waterWorldN  = normalize(mix(vec3(0.0, 1.0, 0.0), rippleWorldN, 0.2));
   vec3 waterViewN   = normalize(mat3(gbufferModelView) * waterWorldN);
   ```
3. **175-step SSR** (`rayStep = 0.04`, `dist += 0.04 + smoothstep(0.0, 1.0, float(i) / 175.0)`, reject `proj.z - sampleDepth > 0.001`, edge fade `smoothstep(0.4, 0.55, abs(0.5 - proj.xy))`, blend `REFLECTIVITY = 0.6` with **correct `clamp(reflMult, 0.0, 1.0)` argument order**!).
4. **Cyan sunset glow (FIXED Bug #10b — explicit additive glow preserving bright turquoise Poolrooms water without unintended `+=` base double-add!):**
   ```glsl
   float sunsetWave = abs(abs((abs(sunsetTimer - 0.5) * 2.0) - 0.5) - 0.5) * 2.0; // peaks at 0.25 & 0.75
   waterColor.rgb = waterColor.rgb * vec3(0.0, 1.2, 1.2) + mix(vec3(0.0), vec3(0.0, 0.35, 0.15), sunsetWave);
   ```
5. **Sun specular (FIXED Bug #10c — `max(dot, 0.0)` before `pow(..., 100.0)`!)** + **Triplanar `caustics3.png`** (`scale = 0.1`, Layer 1 `+ gt * 40.0`, Layer 2 `- vec2(gt * 40.0, -gt * 10.0)`, weighted by `abs(opaqueWorldNormal)`, masked by `shadow >= 0.99` and exact `sunsetTimer` windows `<= 0.27 || [0.46..0.67] || >= 0.70`, added `* 2.0`!).
6. **`Mat 18` (`pool_tiles`) SSR:** When `levelId == 4 && !isWater && matId == 18 && opaqueViewN.z < 0.6 && uv.x > 0.25 && uv.x < 0.75`, run 175-step SSR (`dither = 0.1`) blended cleanly by `0.3 * (1.0 - smoothstep(0.0, 0.52, abs(uv.x * 2.0 - 1.0)))`.
7. **Level 324 water (`levelId == 6`):** multiply water color by `0.2`.

- [ ] **Step 2: Compile check & live Iris `1.21.11` test (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify live in `/level poolrooms`:
- Run `/backroomsevent sunset` 4 times (`0.0 → 0.25 → 0.5 → 0.75 → 0.0`): watch smooth 8-second sky color + cloud tint + sun angle + moving 7×7 PCF shadows + stars at midnight!
- Look at Poolrooms water: refracted tiles, bright cyan glow, crisp 175-step reflections, shimmering sun specular (zero `NaN` black dots!), and shadow-masked underwater caustics!

- [ ] **Step 3: Commit**

```powershell
git add shaderpack/shaders/lib/sky.glsl shaderpack/shaders/lib/shadows.glsl shaderpack/shaders/lib/water_ssr.glsl shaderpack/shaders/gbuffers_skybasic.* shaderpack/shaders/gbuffers_water.* shaderpack/shaders/composite.* shaderpack/shaders/shadow.vsh shaderpack/shaders/deferred1.fsh
git commit -m "feat(shaders): implement Phase 6D Poolrooms sun shadows, 6-phase sky, and water refraction/SSR/caustics"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND live `/level poolrooms` + 4× `/backroomsevent sunset` confirms full sky/shadow/water cycle with zero `NaN` sparkles.

**Task Review Checklist:**
- [ ] Water normal mixing stays in world space before single transform to view space (Bug #10a fixed).
- [ ] Cyan glow does not double-add base color via `+=` (Bug #10b fixed).
- [ ] Sun specular clamps `max(dot(...), 0.0)` before `pow(..., 100.0)` (Bug #10c fixed).
- [ ] `clamp(reflMult, 0.0, 1.0)` uses correct `(x, min, max)` argument order.

---

## Phase 6D Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `-Dshaders.debug.save=true`) in `/level poolrooms` → zero log errors.

## Phase 6D Review Gate

- [ ] Poolrooms sunset angle hits full `220°` at `t = 0.35` and transitions continuously across midnight.
- [ ] Sun/stars draw ONLY on `matId == 15`, never on `ceiling_light` (`16`) or terrain.
- [ ] Poolrooms water shows refracted tiles, bright cyan sunset glow, 175-step reflections, clean sun specular, and shadow-masked caustics; L324 water multiplies by `0.2`.
