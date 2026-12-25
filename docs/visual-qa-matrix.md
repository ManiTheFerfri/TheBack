# Phase 6 Visual QA Matrix (`1.21.11`)

> **Status:** `PENDING_HUMAN_VISUAL_QA` — All automated build, GLSL compilation, and packaging checks are verified separately; live client captures and human visual verification have **not** been executed in this session. Zero fabricated screenshots or sign-off claims are recorded here.

## Default-Off Parity Statement

By default in both shipped shader packs (`TheBack-Shaders-Cinema-GL43.zip` and `TheBack-Shaders-Compat-GL41.zip`), optional post-process effects not present in upstream default look are strictly **disabled**:
- `OPTIONAL_SCANLINES = 0` (zero invented CRT scanlines active by default)
- `OPTIONAL_VIGNETTE = 0` (zero invented dark vignette active by default)
- Zero invented tracking bars active by default

## Live-Reload & Verification Checklist

To clear any row from `PENDING_HUMAN_VISUAL_QA` to verified:
- Launch Minecraft `1.21.11` with `enableDebugOptions=true` in `config/iris.properties`.
- Capture all **17 scenes × 3 columns = 51 screenshots** under `docs/screenshots/phase-6/{vanilla,cinema,compat}/<file>`.
- Confirm `0` Iris errors in `logs/latest.log` for both `Cinema-GL43` and `Compat-GL41`.
- Confirm pressing `R` live-reloads both packs cleanly with zero crashes or shader link errors.
- On the **`Vanilla 1.21.11`** column (shader pack disabled), additionally verify the `project.md` §13 item 6 vanilla checklist: stacked multi-pack push, Overworld 100% clean, all 6 levels, Fall cutscene, `wooden_crate` loot, no doubled footsteps, flashlight, entity rigs, death `youCantEscape`, and `/spb leave`.

## Scene Matrix (17 Rows × 3 Columns = 51 Cells)

| # | Scene & Expected Behavior | `Vanilla 1.21.11` (`docs/screenshots/phase-6/vanilla/<file>`) | `Cinema-GL43` (`docs/screenshots/phase-6/cinema/<file>`) | `Compat-GL41` (`docs/screenshots/phase-6/compat/<file>`) |
| --- | --- | --- | --- | --- |
| 1 | `01-overworld-clean.png` — Overworld untouched (no VHS, no corrupted blocks) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/01-overworld-clean.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/01-overworld-clean.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/01-overworld-clean.png`) |
| 2 | `02-level0-fluorescent-shadows.png` — Warm yellow `(1.0, 0.9412, 0.3922)` glow + 3D voxel shadows (`Cinema`) / 2D `vWorldPos.y >= 25.0` shadow fallback (`Compat`) + seamless carpet/bricks + clean VHS | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/02-level0-fluorescent-shadows.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/02-level0-fluorescent-shadows.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/02-level0-fluorescent-shadows.png`) |
| 3 | `03-level0-blackout-flashlight.png` — Blackout pitch dark + dual-cone slerped flashlight + zero wall bleed | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/03-level0-blackout-flashlight.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/03-level0-blackout-flashlight.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/03-level0-blackout-flashlight.png`) |
| 4 | `04-level0-emergency-light.png` — Lever ON rotating red `50°` searchlights (`Cinema`) / red emissive emergency glow (`Compat`) + pure red bloom | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/04-level0-emergency-light.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/04-level0-emergency-light.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/04-level0-emergency-light.png`) |
| 5 | `05-level0-cutscene-title.png` — Fall Cutscene Phase 3 (decomposed horizontal corridor gaze + Iris `cutsceneRollRad` sideways tilt, clean exposure) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/05-level0-cutscene-title.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/05-level0-cutscene-title.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/05-level0-cutscene-title.png`) |
| 6 | `06-level1-concrete-puddles-mist.png` — 8×8 seamless concrete + `20×` HDR puddles + `Y=21.75` drifting mist | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/06-level1-concrete-puddles-mist.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/06-level1-concrete-puddles-mist.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/06-level1-concrete-puddles-mist.png`) |
| 7 | `07-level1-blackout-smiler-glitch.png` — Blackout + glowing Smiler + glitch distortion/pixelation | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/07-level1-blackout-smiler-glitch.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/07-level1-blackout-smiler-glitch.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/07-level1-blackout-smiler-glitch.png`) |
| 8 | `08-level2-blue-tubes-warp.png` — HDR cool blue thin tubes + `/backroomsevent warp` Z-twist corridor | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/08-level2-blue-tubes-warp.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/08-level2-blue-tubes-warp.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/08-level2-blue-tubes-warp.png`) |
| 9 | `09-poolrooms-noon-water-shafts.png` — Noon sky + 7×7 PCF shadows + water refraction/SSR/caustics + 150-step sun shafts | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/09-poolrooms-noon-water-shafts.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/09-poolrooms-noon-water-shafts.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/09-poolrooms-noon-water-shafts.png`) |
| 10 | `10a-poolrooms-sunset.png` — Poolrooms sunset orange sky + cyan water glow (`timeOfDay = 0.25`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/10a-poolrooms-sunset.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/10a-poolrooms-sunset.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/10a-poolrooms-sunset.png`) |
| 11 | `10b-poolrooms-midnight.png` — Poolrooms midnight dark sky + `stars.png` (`timeOfDay = 0.50`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/10b-poolrooms-midnight.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/10b-poolrooms-midnight.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/10b-poolrooms-midnight.png`) |
| 12 | `11-inffield-grass-birds-fog.png` — Shell-raymarched green 3D grass + white fog + SSBO boid birds (`Cinema`) / procedural sky-flock birds (`Compat`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/11-inffield-grass-birds-fog.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/11-inffield-grass-birds-fog.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/11-inffield-grass-birds-fog.png`) |
| 13 | `12-level324-cones-puddles-grass.png` — 9 gas-station cones + ground haze + rust 3D grass excluding road & gas station + dry interior | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/12-level324-cones-puddles-grass.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/12-level324-cones-puddles-grass.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/12-level324-cones-puddles-grass.png`) |
| 14 | `13-level324-lightning-flash.png` — Lightning bolt bypassing black distance fog (`lightningBoltPosition.w > 0.5`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/13-level324-lightning-flash.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/13-level324-lightning-flash.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/13-level324-lightning-flash.png`) |
| 15 | `14a-respawn-youcantescape.png` — Respawn `you_cant_escape.png` RGB split overlay (`overlayState == 2`, `t ∈ [0..6000ms]`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/14a-respawn-youcantescape.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/14a-respawn-youcantescape.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/14a-respawn-youcantescape.png`) |
| 16 | `14b-respawn-entity-static.png` — Local player model `StaticTimer` materialization after overlay clears (`overlayState == 6`, `t ∈ [6000..8000ms]`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/14b-respawn-entity-static.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/14b-respawn-entity-static.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/14b-respawn-entity-static.png`) |
| 17 | `15-skinwalker-jumpscare.png` — `CreepyFace1` / `CreepyFace2` + flash | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/vanilla/15-skinwalker-jumpscare.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/cinema/15-skinwalker-jumpscare.png`) | `PENDING_HUMAN_VISUAL_QA` (`docs/screenshots/phase-6/compat/15-skinwalker-jumpscare.png`) |

## Summary Count

- Total rows: **17**
- Columns per row: **3** (`Vanilla 1.21.11`, `Cinema-GL43`, `Compat-GL41`)
- Total cells: **51**
- Verified live captures: **0 / 51**
- Pending human visual QA: **51 / 51**
