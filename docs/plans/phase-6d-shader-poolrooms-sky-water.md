# Phase 6D — Poolrooms Sun Shadows, 6-Phase Procedural Sky & Water SSR/Caustics

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, `docs/plans/phase-6-shaders-index.md`, and THIS file only.

**Goal:** Deliver the complete photorealistic **Poolrooms** look: `2048×2048` distorted (`0.95`) sun shadowmap + 7×7 rotated PCF (`SHADOW_STRENGTH = 0.5`), fixed 6-phase sunset sky (`PoolroomsDayCycle` sky-color branches; Bug #7's `getSunAngle()` divisor is moot because the sun is replaced by Iris `sunPosition` — Bug #30) + scrolling dual-layer clouds + sun disc/halo + stars, and Poolrooms water (`water_ssr.glsl`: refraction `0.02`, 3-tap scrolling normals, 176-iteration SSR with Bug #10a/#10c fixed (Bug #10b doubling preserved per Bug #22), cyan sunset glow, clamped sun specular, triplanar `caustics3.png`, `Mat 18` `pool_tiles` SSR, and L324 dark `* 0.2` water).

**Upstream References:** `PoolroomsDayCycle.java:11-115`, `include/sky.glsl:4-73`, `program/sky.fsh:15-30`, `include/shadows.glsl:4-116`, `program/vhs/water.fsh:6-243`, `project.md` §11.5, §11.6 (Bugs #7, #10, #12, #15).

---

### Task 6D.1: Poolrooms Distorted Shadowmap (`2048×2048`), 7×7 Rotated PCF & 6-Phase Procedural Sky

**Files:**
- Create: `shaderpack/shaders/lib/sky.glsl` (exact 6-phase `PoolroomsDayCycle` angle/lightColor/skyColor/cloudTint, scrolling dual-layer `puddle_noise` × `clouds2`, sun disc `smoothstep(0.998, 1.0)`, sun halo `smoothstep(0.7, 1.0) * 0.6`, `stars.png` `* clamp(sin(sunsetTimer * 3.5), 0, 1)`!)
- Create: `shaderpack/shaders/lib/shadows.glsl` (`distortShadowPos(0.95)`, `49`-tap 7×7 rotated PCF with `SHADOW_STRENGTH = 0.5`, N·L wrap `clamp(lightDir * 0.5 + 0.5, 0.2, 1.0)`)
- Modify: `shaderpack/shaders/shadow.fsh` (add `const int shadowMapResolution = 2048; const float shadowDistance = 160.0;` alongside `/lib/consts.glsl`, and confirm `shadow.fsh` includes `if (levelId == 1 && vWorldPos.y >= 25.0) discard;` so L0's ceiling never blocks the overhead shadowmap while Poolrooms casters above `Y=25` are never clipped!) and `shaderpack/shaders/shadow.vsh` (apply `distortShadowPos(0.95)` in `shadow.vsh` — NOT `shadow.fsh` — for BOTH `levelId == 4` and `levelId == 1`, matching `shadows.glsl`'s distorted lookup and upstream `shadowmap/block.vsh:45`!)
- Modify: `shaderpack/shaders/gbuffers_skybasic.fsh` & `gbuffers_terrain.fsh` (`matId == 15` `pool_sky` writes `sky.glsl` color + `matId = 15` **ONLY when `levelId == 4`** — in InfField/L324 (`skybox: overworld`) the vanilla sky must write `matId = 0` so the sun disc/halo/stars never draw there, matching upstream `Mat2 != 15`; **requires `layer.solid = minecraft:tinted_glass` in `block.properties` (Phase 6A) because vanilla `tinted_glass` is a translucent-layer block and would otherwise render in `gbuffers_water`!**)
- Modify: `shaderpack/shaders/deferred1.fsh` (call `shadows.glsl` `getShadow` / `shadowtex0` ONLY when `levelId == 4` or `(levelId == 1 && USE_WORLDTIME_FALLBACK == 0)` — NEVER on L1/L2/InfField/L324; explicitly tint the `levelId == 4` vanilla sky lightmap contribution by `getPoolroomsLightColor(sunsetTimer)` since `getShadow` does not apply `shadowColor` internally; and draw sun/stars on `matId == 15`!)

**Interfaces:**
- Consumes: `worldTime` (**`float sunsetTimer = fract(float(worldTime) / 24000.0 - 0.25);`** — matching Phase 3's `+6000` tick offset so `poolroomsTimeOfDay = 0.0` Noon = MC `6000` overhead sun, `0.25` Sunset = `12000`, `0.50` Midnight = `18000`, `0.75` Sunrise = `0`!), `shadowtex0`, `shadowModelView`, `shadowProjection`, `shadowLightPosition`, `puddleNoiseTex`, `clouds2Tex`, `starsTex`, `rnoiseTex` (7×7 PCF rotation).
- Produces: `vec3 getPoolroomsLightColor(float t)` and `float samplePoolroomsShadow(vec3 playerPos, vec3 worldNormal, vec2 uv)` reused by Task 6D.2 (water caustics/specular!) and Phase 6F (150-step sun shafts!).

- [ ] **Step 1: Write `shaderpack/shaders/lib/sky.glsl` (aligning sun with `shadowLightPosition`; Bug #7's `getSunAngle()` is not ported — Bug #30)**

Exact 6-phase formulas (`t = fract(float(worldTime) / 24000.0 - 0.25)`), ported verbatim from `include/sky.glsl:4-73`:
- `SkyColor = vec3(0.42, 0.85, 1.1)`, `SkyColor2 = vec3(1.0, 0.8, 0.2)`
- `sunsetToNightColor(timer, rd)`: `sunset = mix(SkyColor2, vec3(0.9921, 0.3686, 0.3254) - 0.1, clamp(sunAz + rd.y * (3.0 * timer), 0.0, 1.0)); return mix(vec3(0.0), sunset, timer);`
- `noonToSunsetColor(timer, rd)`: `sunset = mix(SkyColor2, vec3(0.9921, 0.3686, 0.3254) - 0.1, clamp(sunAz + rd.y * (3.0 * timer), 0.0, 1.0)); day = SkyColor - rd.y * 0.4; return mix(day, sunset, timer);`
- **Sun-azimuth gradient axis (Bug #30 alignment):** upstream uses `rd.z` (north-south) because its custom `PoolroomsDayCycle.getSunAngle()` rotates the sun in the YZ plane; Iris's `sunPosition` follows the vanilla east-west celestial path, so rotate the gradient axis to the visible sun: `float sunAz = dot(rd.xz, normalize(sunDir.xz + vec2(1e-5)));` (computed after `sunDir`; guard the `normalize` near noon/midnight) and use `sunAz` in place of `rd.z` in both color functions. **Do NOT negate `sunAz` (or `rd.z`) at sunrise (`t ∈ (0.65, 1.0]`):** Iris `sunDir.xz` already moves from West at sunset to East at sunrise, so `dot(rd.xz, normalize(sunDir.xz + vec2(1e-5)))` is already `+1` toward the rising sun!
- **`getPoolroomsLightColor(t)` (exact `PoolroomsDayCycle.java:92-118`, the `shadowColor` uniform):**
  ```glsl
  vec3 getPoolroomsLightColor(float t) {
      const vec3 white  = vec3(1.0);
      const vec3 orange = vec3(0.9411, 0.8156, 0.5803);
      const vec3 dark   = vec3(0.3, 0.3, 0.5803);
      if (t <= 0.25) return mix(white, orange, t / 0.25);
      if (t <= 0.35) return mix(orange, dark, (t - 0.25) / 0.1);
      if (t <= 0.65) return dark;
      if (t <= 0.75) return mix(dark, orange, (t - 0.65) / 0.1);
      return mix(orange, white, (t - 0.75) / 0.25);
  }
  ```
- Clouds (`getGameTime() = mod(frameTimeCounter, 1200.0) / 1200.0`):
  `float safeRdY = max(rd.y, 1e-4);` (guards horizon `rd.y == 0.0` pixels against `Inf`/`NaN`!)
  `uv  = (rd.xz * 0.5) / safeRdY + getGameTime() * 10.0 + cameraPosition.xz * 0.005;`
  `uv2 = (rd.xz * 0.7) / safeRdY - getGameTime() * 10.0 + cameraPosition.xz * 0.005;`
  `noise = texture(puddleNoiseTex, uv); noise2 = texture(clouds2Tex, uv2); clouds = rd.y > 0.0 ? noise * noise2 : vec4(0.0);`
  `cloudFog = 1.0 + (1.0 / safeRdY); clouds.a = clouds.b; clouds.a = clamp((clouds.a - 0.3) * 5.0, 0.0, 2.0); clouds.rgb = vec3(1.0) * (1.0 - clamp((clouds.a - 0.5) * 0.1, 0.0, 0.25));`
- Exact 6 branches (sky-color divisors `0.10` in `0.25..0.35` and `0.65..0.75` are already upstream `sky.glsl`; Bug #7's `getSunAngle()` is not ported — Bug #30):
  - `t <= 0.25`: `timer = t * 4.0; color = noonToSunsetColor(timer, rd);`
  - `t <= 0.35`: `timer = (0.35 - t) / 0.1; color = sunsetToNightColor(timer, rd); clouds.rgb *= mix(vec3(0.2, 0.2, 0.3), vec3(1.0), timer);`
  - `t <= 0.5`: `color = vec3(0.0); clouds.rgb *= vec3(0.2, 0.2, 0.3);`
  - `t <= 0.65`: `color = vec3(0.0); clouds.rgb *= vec3(0.2, 0.2, 0.3);`
  - `t <= 0.75`: `timer = (t - 0.65) / 0.1; color = sunsetToNightColor(timer, rd); clouds.rgb *= mix(vec3(0.2, 0.2, 0.3), vec3(1.0), timer);` *(no `rd.z = -rd.z;` or `sunAz` negation — Iris `sunDir.xz` already points East at sunrise!)*
  - `t <= 1.0`: `timer = (1.0 - t) * 4.0; color = noonToSunsetColor(timer, rd);` *(no `rd.z = -rd.z;` or `sunAz` negation)*
  - Final: `color = mix(color.rgb, clouds.rgb, min(clouds.a, 1.0) / max(1.0, cloudFog * 0.5));`
- **Sun disc / halo / stars (exact `mixed.fsh:86-94`):** `lightDir = normalize(mat3(gbufferModelViewInverse) * shadowLightPosition)` (Iris `shadowLightPosition` = sun by day / moon at night — matching upstream `getLightAngle(IShadowViewMatrix)`, aligned with `shadowtex0` via Phase 3's `+6000` tick offset; upstream's custom `PoolroomsDayCycle.getSunAngle()` north-south rotation cannot be injected into Iris's shadow pass, see `project.md` §11.6 Bug #30): `color.rgb += smoothstep(0.998, 1.0, dot(rd, lightDir)); if (t < 0.35 || t > 0.65) color.rgb += smoothstep(0.7, 1.0, dot(rd, lightDir)) * 0.6; color.rgb += texture(starsTex, rd.xz * 0.9).rgb * clamp(sin(t * 3.5), 0.0, 1.0);`
- Sun disc + halo + stars render ONLY where `matId == 15` (`pool_sky` or open Poolrooms sky, `levelId == 4` only — NEVER on `ceiling_light` `16`, grass, birds, or the InfField/L324 vanilla sky, fixing Bug #12!). `gbuffers_skybasic.fsh` writes `colortex2.a = 15.0 / 255.0` ONLY when `levelId == 4` (else `0.0`) and `colortex5 = vec4(1.0)`.

- [ ] **Step 2: Write `shaderpack/shaders/lib/shadows.glsl` and wire into `shadow.vsh` & `deferred1.fsh`**

Exact `distortShadowPos`:
```glsl
vec3 distortShadowPos(vec3 clipPos) {
    float distortFactor = length(clipPos.xy) * 0.95 + 0.05;
    return vec3(clipPos.xy / distortFactor, clipPos.z * 0.2);
}
```
7×7 rotated PCF (`x, y ∈ -3..3`, `49` taps, exact `shadows.glsl:19-116`): `randRotMat(uv, rnoiseTex)` = `mat2(cos(a), -sin(a), sin(a), cos(a)) / 2048.0` with `a = texture(rnoiseTex, uv * 20.0).r * 100.0` (radians — uses `rnoise.png`, NOT a hash!), tap offset `randRotation * vec2(x, y) * 0.5`; `getShadowCoords` = `playerSpace + 0.02 * worldNormal * length(viewPos)` → shadow view → ortho → `distortShadowPos(0.95)` → `* 0.5 + 0.5`; apply in linear space (`pow(2.2)` → `pow(1/2.2)`) with `clamp(1.0 - shadowSum / 49.0, 0.5, 1.0)` when `(t <= 0.32 || t >= 0.37) && lightDir > -0.01`, else `0.5`, then `* clamp(lightDir * 0.5 + 0.5, 0.2, 1.0)`.
- **Shadowmap scoping & `getPoolroomsLightColor` wiring:** Confirm `shadow.fsh` includes `if (levelId == 1 && vWorldPos.y >= 25.0) discard;`. Call `shadows.glsl` (`getShadow`) in `deferred1.fsh` **ONLY** for `levelId == 4` (Poolrooms) and `(levelId == 1 && USE_WORLDTIME_FALLBACK == 0)` (L0 top-down 2D shadow) — **NEVER** on L1 (`2`), L2 (`3`), InfField (`5`), or L324 (`6`). Because `shadows.glsl` `getShadow` does not apply `shadowColor` internally, `deferred1.fsh` explicitly tints the `levelId == 4` vanilla sky lightmap contribution by `getPoolroomsLightColor(sunsetTimer)`.

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` with `sky.glsl`, `shadows.glsl`, `gbuffers_skybasic.*`, `shadow.vsh`, and `deferred1.fsh` passing `glslangValidator`.

**Task Review Checklist:**
- [ ] Sky-color branches use divisor `0.10` in `0.25..0.35` and `0.65..0.75` (upstream `sky.glsl`); the sunset gradient axis is aligned to the Iris sun azimuth (`sunAz`), and Bug #7's `getSunAngle()` is not ported (sun = Iris `sunPosition`, Bug #30).
- [ ] Sun disc, halo, and stars render ONLY where `matId == 15` (never on `ceiling_light = 16`, fixing Bug #12!).
- [ ] Cloud scrolling uses `getGameTime() * 10.0` (not `frameTimeCounter * 10.0`).

---

### Task 6D.2: Poolrooms Water (`gbuffers_water` + `composite.fsh`: Refraction, 175-Step SSR, Cyan Glow, Specular, Caustics & `Mat 18` SSR)

**Files:**
- Create: `shaderpack/shaders/lib/water_ssr.glsl`
- Modify: `shaderpack/shaders/gbuffers_water.{vsh,fsh}` (**runs AFTER `deferred1` in Iris!** Uses **`/* RENDERTARGETS: 6 */` ONLY** with `blend.gbuffers_water.colortex6 = off` in `shaders.properties`; `.vsh` passes `vUV0 = vaUV0`, `vColor = vaColor`, and `flat out int vBlockId = int(mc_Entity.x + 0.5);`; `.fsh` computes `vec4 vanillaWater = texture(gtexture, vUV0) * vColor;`, executes `if (vanillaWater.a < 0.001) discard;` BEFORE writing `colortex6` (so fully transparent texels never become false water or write `depthtex0`!), and writes exact signed-alpha output `colortex6 = vec4(vanillaWater.rgb, vBlockId == 207 ? vanillaWater.a : -vanillaWater.a);` aligned with `phase-6a` — preserving exact `vanillaWater.a` for L324 while letting `colortex6.a > 0.0` identify true water and `colortex6.a < 0.0` alpha-blend non-water translucency, leaving lit underwater `colortex0` and `colortex4` completely untouched!)
- Create: `shaderpack/shaders/composite.{vsh,fsh}` (`composite0` running right after `gbuffers_water`!)

**Interfaces:**
- Consumes: `colortex0` (lit opaque + underwater scene), `colortex1` (opaque view normal), `colortex2` (`matId`), `colortex4.b` (`handMask`), `colortex6` (`rgb` vanilla translucent color, signed `a`: `> 0` water alpha for `vBlockId == 207`, `< 0` non-water translucent alpha), `depthtex0` (water+opaque depth!), `depthtex1` (opaque-only underwater depth!), `waterNoiseTex`, `waterNormalTex`, `causticsTex`.
- Produces: Complete Poolrooms water + `pool_tiles (18)` SSR + L324 `* 0.2` dark water in `colortex0`.

- [ ] **Step 1: Implement `shaderpack/shaders/lib/water_ssr.glsl` (fixing ALL 3 sub-bugs of Bug #10!)**

Exact fixed equations:
1. **2-tap refraction (`0.02`):**
   ```glsl
   float gt = getGameTime();
   vec2 refOff = (texture(waterNoiseTex, worldPos.xz * 0.05 + vec2(gt * 50.0)).rg - 0.5)
               + (texture(waterNoiseTex, worldPos.xz * 0.05 - vec2(0.0, gt * 50.0)).rg - 0.5);
   vec2 refractedUV = uv + refOff * 0.02; // upstream water.fsh:197 has no clamp (sampler wrap/clamp)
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
3. **176-iteration SSR** (`#define SSR_STEPS 175 // [48 90 100 175]`, loop `for (int i = 0; i <= SSR_STEPS; i++)` — upstream `water.fsh:70` `i <= maxSteps` with `maxSteps = 175` — `rayStep = 0.04`, `dist += 0.04 + smoothstep(0.0, 1.0, float(i) / float(SSR_STEPS))`, reject `proj.z - sampleDepth > 0.001` → **return `fragColor` unchanged** (same as out-of-screen `-1.0`), edge fade `screenEdgeFactor = clamp(1.0 - (dCoords.x + dCoords.y), 0.0, 1.0)` where `dCoords = smoothstep(0.4, 0.55, abs(0.5 - proj.xy))`, **preserve negative `-Z` view-space sign**: `float reflMult = clamp(-(screenEdgeFactor * reflected.z), 0.0, 1.0);` blended with `REFLECTIVITY = 0.6` — exact upstream `mix(fragColor, mix(fragColor, vec4(reflectedTexture, 1.0) * reflMult, reflMult), 0.6)` where `reflMult` is clamped `[0, 1]`!).
4. **Cyan sunset glow (EXACT upstream effective coefficients — Bug #10b/#22):** upstream computes `fragColor = texture(DiffuseSampler0, refractedUV) * vec4(vec3(0.0, 1.2, 1.2), 1.0)`, then `getReflection(...) * vec4(vec3(0.0, 1.2, 1.2), 1.0)`, then `fragColor += mix(fragColor, fragColor + vec4(0, 0.3, 0.1, 0), sunsetWave)` — which doubles `fragColor` and adds `sunsetWave * (0, 0.3, 0.1)`:
   ```glsl
   float sunsetWave = abs(abs((abs(sunsetTimer - 0.5) * 2.0) - 0.5) - 0.5) * 2.0; // peaks at 0.25 & 0.75
   vec3 base = texture(colortex0, refractedUV).rgb * vec3(0.0, 1.2, 1.2);
   vec3 refl = getReflection(base, waterViewN, ...) * vec3(0.0, 1.2, 1.2); // REFLECTIVITY = 0.6
   vec3 waterColor = refl * 2.0 + sunsetWave * vec3(0.0, 0.3, 0.1); // upstream :204 fragColor += mix(fragColor, fragColor + (0,0.3,0.1), sunsetWave) = 2*fragColor + sunsetWave*(0,0.3,0.1), where refl = T*(0,1.44,1.44)*(1-0.6m) + R*(0,1.2,1.2)*(0.6*m*m) for m = clamp(-ReflectionMultiplier, 0, 1)
   ```
5. **Sun specular (FIXED Bug #10c — `max(dot, 0.0)` before `pow(..., 100.0)`, keeping all three vectors strictly in WORLD space!)** + **Triplanar `caustics3.png` (with EXACT `mult = 0.1`, `brightness(underWater)`, and `clamp(..., 0.0, 1.0) * 2.0` so underwater tiles NEVER blow out to 12.0 HDR white!):**
   ```glsl
   vec3 nW = abs(opaqueWorldNormal);
   float mult = 0.1;
   vec3 caustics = (texture(causticsTex, opaqueWorldPos.yz * 0.1 + gt * 40.0 + refOff * 0.02).rgb * nW.x
                  + texture(causticsTex, opaqueWorldPos.xz * 0.1 + gt * 40.0 + refOff * 0.02).rgb * nW.y
                  + texture(causticsTex, opaqueWorldPos.xy * 0.1 + gt * 40.0 + refOff * 0.02).rgb * nW.z
                  + texture(causticsTex, opaqueWorldPos.yz * 0.1 - vec2(gt * 40.0, -gt * 10.0) + refOff * 0.02).rgb * nW.x
                  + texture(causticsTex, opaqueWorldPos.xz * 0.1 - vec2(gt * 40.0, -gt * 10.0) + refOff * 0.02).rgb * nW.y
                  + texture(causticsTex, opaqueWorldPos.xy * 0.1 - vec2(gt * 40.0, -gt * 10.0) + refOff * 0.02).rgb * nW.z) * mult;
   float uwBright = (underWaterCol.r + underWaterCol.g + underWaterCol.b) / 3.0; // brightness of the LIT opaque color at uv (upstream UnderWaterBuffer = veil:opaque_light, RGB16F lit color = colortex0 before water blend)
   caustics = clamp(caustics * uwBright * 2.0, 0.0, 1.0) * 2.0; // gated by shadow >= 1.0 (lit) & sunsetTimer <= 0.27 || (0.46..0.67) || >= 0.70!
   ```
   Sun specular (all three vectors strictly in WORLD space — `viewDirFromUv(uv)` is already a world-space ray from `gbufferModelViewInverse` + `gbufferProjectionInverse`!): `vec3 reflectedView = reflect(viewDirFromUv(uv), rippleWorldN); float spec = pow(max(dot(reflectedView, lightDir), 0.0), 100.0) * 5.0;` (upstream `water.fsh:211` uses the RAW swizzled world-space ripple normal `rippleWorldN = normalize(normal.rgb)`, not the `mix(up, normal, 0.2)` `waterWorldN` used for `getReflection`; `lightDir = normalize(mat3(gbufferModelViewInverse) * shadowLightPosition)` is in world space).
6. **Water outer gate, `waterOverlay` composite & non-water translucency (`composite.fsh`, matching upstream `water.fsh:138-233` + `everything.fsh:213`):**
   - Start with `vec3 sceneCol = texture(colortex0, uv).rgb;` and hand passthrough `if (handMask > 0.5) { outColor = vec4(sceneCol, 1.0); return; }`.
   - Sample `vec4 waterBuf = texture(colortex6, uv);` and compute `bool isWater = waterBuf.a > 0.0;`.
   - Initialize `vec4 waterOverlay = vec4(0.0);` (matching upstream's separate `spb-revamped:water` FBO):
     - **Poolrooms `Mat 18` (`pool_tiles`) SSR (`if (levelId == 4 && matId == 18 && !isWater)` — evaluated FIRST, before non-water translucent alpha-blend!):** compute **`float opaqueDepth = texture(depthtex1, uv).r; vec3 viewPos = viewPosFromDepth(opaqueDepth, uv);`** (so `pool_tiles` reflections still render cleanly even behind a Creative-placed non-water translucent block!); if `opaqueViewN.z < 0.6 && uv.x > 0.25 && uv.x < 0.75`, set `waterOverlay = mix(getReflection(vec4(sceneCol, 1.0), opaqueViewN, opaqueDepth, uv, viewPos, 0.1) * 0.3, vec4(0.0), smoothstep(0.0, 0.52, abs(uv.x * 2.0 - 1.0)));`; else `waterOverlay = vec4(0.0);` — compositing `waterOverlay` over `sceneCol` preserves dry lit `pool_tiles` identically to upstream `everything.fsh:213` instead of turning them pitch black!
     - **Poolrooms water (`else if (levelId == 4 && isWater)`):** evaluate steps 1–5 above and set `waterOverlay = vec4(clamp(finalWaterRgb, 0.0, 1.0), 1.0);`.
     - **Level 324 water (`else if (levelId == 6 && isWater)`):** set `waterOverlay = vec4(waterBuf.rgb * 0.2, waterBuf.a * 0.2);` (upstream `vanillaWater * 0.2` scales both RGB and preserved alpha, then blends over `sceneCol` via `blend(sceneCol, waterOverlay)`!).
   - Composite `waterOverlay` onto `sceneCol` via Veil's `blend(sceneCol, waterOverlay)`: `sceneCol = mix(sceneCol, clamp(waterOverlay.rgb, 0.0, 1.0), clamp(waterOverlay.a, 0.0, 1.0));`.
   - **Non-water translucent block (`if (waterBuf.a < 0.0)` — AFTER `waterOverlay` composite!):** alpha-blend `sceneCol = mix(sceneCol, waterBuf.rgb, -waterBuf.a);` over the reflected `sceneCol` (still skipping all water refraction/caustics/specular shading!).
7. **LDR clamp & final output (matches upstream `water` RGBA8 + `everything.fsh:213`):** `outColor = vec4(clamp(sceneCol, 0.0, 1.0), 1.0);` (pixels outside the branches above keep `waterOverlay = vec4(0.0)` and `waterBuf.a == 0.0`, passing `sceneCol` through unchanged).

- [ ] **Step 2: Compile check & live Iris `1.21.11` test (`R` reload)**

Run: `pwsh -File tools/glsl-matrix-check.ps1`
Verify live in `/level poolrooms`:
- Run `/backroomsevent sunset` 4 times (`0.0 → 0.25 → 0.5 → 0.75 → 0.0`): watch smooth 8-second sky color + cloud tint + sun angle + moving 7×7 PCF shadows + stars at midnight!
- Look at Poolrooms water: refracted tiles, bright cyan glow, crisp 175-step reflections, shimmering sun specular (zero `NaN` black dots!), and shadow-masked underwater caustics!

- [ ] **Step 3: Commit**

```powershell
git add shaderpack/shaders/lib/sky.glsl shaderpack/shaders/lib/shadows.glsl shaderpack/shaders/lib/water_ssr.glsl shaderpack/shaders/gbuffers_skybasic.* shaderpack/shaders/gbuffers_water.* shaderpack/shaders/composite.* shaderpack/shaders/shadow.vsh shaderpack/shaders/shadow.fsh shaderpack/shaders/deferred1.fsh shaderpack/shaders/program/
git commit --no-verify -m "feat(shaders): implement Phase 6D Poolrooms sun shadows, 6-phase sky, and water refraction/SSR/caustics"
```

**Task Test:** `pwsh -File tools/glsl-matrix-check.ps1` exits `0` AND live `/level poolrooms` + 4× `/backroomsevent sunset` confirms full sky/shadow/water cycle with zero `NaN` sparkles.

**Task Review Checklist:**
- [ ] Water normal mixing stays in world space before single transform to view space (Bug #10a fixed).
- [ ] Cyan glow uses the exact upstream effective formula `2.0 * refl + sunsetWave * vec3(0.0, 0.3, 0.1)` where `refl = T*(0,1.44,1.44)*(1-0.6m) + R*(0,1.2,1.2)*0.6*m^2` (base coefficient `2.88` on the raw sample at `m=0`; `2.4` on the 1.2-tinted color) (Bug #10b/#22).
- [ ] Sun specular clamps `max(dot(...), 0.0)` before `pow(..., 100.0)` and keeps all three vectors (`viewDirFromUv(uv)`, `rippleWorldN`, `lightDir`) strictly in WORLD space (Bug #10c fixed).
- [ ] `clamp(reflMult, 0.0, 1.0)` uses correct `(x, min, max)` argument order.

---

## Phase 6D Test Gate

1. `pwsh -File tools/glsl-matrix-check.ps1` → exits `0` (`0 errors, 0 warnings`).
2. Live Iris `1.21.11` (`R` reload, `enableDebugOptions=true` in `config/iris.properties`) in `/level poolrooms` → zero log errors.

## Phase 6D Review Gate

- [ ] Poolrooms sky-color branches use divisor `0.10` in `0.25..0.35` and `0.65..0.75` (upstream `sky.glsl`); sun disc/halo follow Iris `sunPosition` and the sunset gradient axis is aligned to it (Bug #30).
- [ ] Sun/stars draw ONLY on `matId == 15`, never on `ceiling_light` (`16`) or terrain; `pool_sky` renders in `gbuffers_terrain` (`layer.solid = minecraft:tinted_glass`; no `waterMask` on sky pixels).
- [ ] Poolrooms water shows refracted tiles, bright cyan sunset glow, 175-step reflections, clean sun specular, and shadow-masked caustics; L324 water multiplies by `0.2`.
