# TheBack Implementation Plan — Master Index

> **For agentic workers:** Execute one phase file at a time (or one shader slice `6A–6H` at a time). Load **only** `docs/plans/PLAN.md`, `docs/phase-0-decisions.json` (once created in Phase 0), and the single active `docs/plans/phase-*.md` file so context stays focused and mistake-free. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rebuild SpacePotatoee's *SP-Backrooms Revamped / Minecraft Backrooms Found Footage* (`spb-revamped` v1.1.8, Fabric 1.20.1) 1:1 as **TheBack** — a zero-client-mod **Paper** server plugin (Java 25), a multi-version **resource pack** (74 blocks, 333 states, LabPBR 1.3, 65 sound events / 143 `.ogg`s, BetterModel rigs), and an optional live-reloading **Iris 1.21.11 Core-Profile shader pack** (`Cinema GL4.3` + `Compat GL4.1`).

**Architecture:** Clean, direct, idiomatic Java 25 (Paper plugin with zero DI frameworks or boilerplate abstractions), Node 24 build/validation scripts driven by a single `resourcepack/carrier-manifest.json` source of truth, a Caffeine-cached virtual `MacroCell` (`80×80`) worldgen engine, server-authoritative gameplay/IK/audio/entity systems, and a modular Core-Profile GLSL Iris shader pack driven by a 23-bit `worldDay` channel.

**Tech Stack:** Java 25.0.2 LTS, Gradle (Kotlin DSL), Paper (`26.3/26.4` or `1.21.11` — locked in Phase 0), Caffeine, JOML, JUnit 5, Node v24.22.1, BetterModel `3.7+`, ViaVersion `5.13.2+` / ViaBackwards `v5.x`, Iris + Sodium (`1.21.11` OpenGL 4.3 / 4.1), Khronos `glslangValidator` (`.tools/glslangValidator.exe`), optional Simple Voice Chat API.

**Spec:** [`project.md`](../../project.md) (v2.0, audited against `upstream/` @ `0c46c8301fc512c318ac93e23b669355b7d4b180` and Iris `1.21.11` source).

---

## Global Constraints (Apply to EVERY Task & Phase)

1. **Sole Upstream Truth:** Verify all formulas, NBT blockstates, VoxelShapes, entity AI, IK constants, audio clips, and GLSL math against `upstream/` (`SpacePotatoee/MinecraftFoundFootage` @ `0c46c83`). Zero code or assets from any prior rewrite (`LiteBedrock` / `LiteBackrooms`) may enter the repo.
2. **Local Environment (Windows):**
   - Workspace root: `c:\Users\Mani\Desktop\TheBack`
   - Installed: **Java 25.0.2 LTS**, **Node v24.22.1**
   - `glslangValidator`: installed to `.tools/glslangValidator.exe` in Phase 0 Task 0.1 (gitignored).
   - Live test client: Prism Launcher / Modrinth App running Fabric `1.21.11` + Sodium + Iris launched with `enableDebugOptions=true` in `config/iris.properties` (or Ctrl+D on the shader selection screen).
   - Proxy: if GitHub / Maven / download requests time out, pass `http://127.0.0.1:10808` (for `git`: `git -c http.proxy=http://127.0.0.1:10808 ...`; for PowerShell `Invoke-WebRequest`: `-Proxy http://127.0.0.1:10808`; for Gradle: `-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=10808`).
3. **Git Commit Hygiene (STRICT):**
   - Author & Committer MUST be strictly `Mani Keikhosravi <darkking7055@gmail.com>`.
   - **Zero** AI co-author trailers (`Co-authored-by:`), zero AI attribution lines in commit messages.
   - **Known workspace hazard:** a local `.git/hooks/commit-msg` in this repo silently appends `Co-authored-by: arena-ai-coding-agent[bot] <...>` to every commit. Create every commit with `git commit --no-verify -m "..."` (and repair any commit that already carries the trailer with `git commit --amend --no-verify -m "<same message>"` + `git push --force-with-lease`). Prove compliance in PowerShell with `git log origin/main..HEAD --format='%h %an <%ae>%n%B' | Select-String -Pattern 'co-authored-by' -CaseSensitive:$false` (or in Bash: `git log origin/main..HEAD --format='%h %an <%ae>%n%B' | grep -i co-authored-by`) returning **empty**.
   - Commit at the end of every completed task once its Task Test and Task Review Checklist pass.
4. **License & Attribution:** Comply with **`GPL-3.0`** (stricter of `upstream/LICENSE` `GPL-3.0` vs `fabric.mod.json` `LGPL-3.0-only`). Credit **SpacePotato** (*SpacePotatoee*), **Herr Chaos**, and **MetaOne** in `LICENSE`, `paper-plugin.yml`, `pack.mcmeta`, `shaders.properties`, and `README.md`.
5. **Code Simplicity:** Keep the codebase clean, direct, and NOT overengineered — no DI frameworks (no Guice/Spring), no unnecessary interface-for-one-impl layers, no speculative abstractions.
6. **Artifact Size Budgets (1:1 Fidelity First):**
   - Plugin jar (`theback-plugin`): **`< 5 MB`** (bundles ONLY `data/spb-revamped/structures/` `2.57 MiB` + `crate_loot_table.json` + `carrier-manifest.json` + `sound-durations.json` + datapack JSONs).
   - Each Core RP zip (`v1_21_9_plus`, `v1_21_4_to_8`, `Legacy`): **`<= 150 MB`** (vanilla cap `250 MB`; aggressive compression is strictly post-Phase 8).
   - Each Shader zip (`Cinema-GL43`, `Compat-GL41`): **`< 15 MB`**.
7. **Minimal Overworld Impact (Vanilla Resource-Pack Constraint):** Never hijack common Overworld vanilla blocks (`barrel`, `diorite_stairs`, `iron_bars`, `sea_lantern`, `white_concrete`, `red_carpet`, `green_carpet`, etc.). Because vanilla `assets/minecraft/blockstates/note_block.json` applies globally across dimensions without client mods, allocate the **`28` full-opaque-cube `note_block` carriers** (`25` Cat A + `1` `wooden_crate` + `2` `fluorescent_light` ON/OFF — `emergency_light` [24 states] and `ceiling_light` [1 state] are `nonOpaque()` and use `ItemDisplay` + `minecraft:light[level=3..10]`) **ONLY** from `powered=true`, `note ∈ [1..24]` on the 5 rarest mob-head instruments common to `1.21.x` and `26.x` (`custom_head`, `wither_skeleton`, `dragon`, `piglin`, `creeper` = `120`-state pool, e.g. `custom_head:1..24` + `wither_skeleton:1..4`; **NEVER** use `harp`/`note=0`/`powered=false` or `26.1+` `trumpet*` instruments!). Mob-head instruments are obtained by placing a mob-head block **on top of (`y+1`)** a note block (NOT by right-clicking), and vanilla `note_block` has **no** raised powered model; Phase 2's `NoteBlockCarrierGuard` (config `overworld.note-block-carrier-guard`, default `true`) builds its guarded `(instrument, note)` set directly from `CarrierRegistry` (**ONLY the 28 manifest-allocated pairs** — NOT all 120 mob-head pairs; the other 92 unallocated mob-head pairs map to vanilla `minecraft:block/note_block` and stay untouched!) and uses **Strategy A** outside Backrooms worlds — evicting stale `wasPowered` entries before checking `isAllocatedCarrierPair` (and on `BlockBreakEvent`/`ChunkUnloadEvent`), running `PlayerInteractEvent` and `BlockPlaceEvent` at **`EventPriority.MONITOR, ignoreCancelled = true`** to clear `nb.setPowered(false)` (`applyPhysics=false`) on right-click tune into an allocated pair, schedule a 1-tick post-tune sync when tuning **away** from an allocated pair into an unallocated pair while continuously powered (re-setting `nb.setPowered(true)` with `applyPhysics=false` and evicting `wasPowered` on the next tick, never synchronously while still allocated), and clear `nb.setPowered(false)` on `y+1` skull placement above an already-powered allocated pair, plus belt-and-suspenders clearing in `BlockPhysicsEvent`, cancelling `BlockPhysicsEvent` on the 28 allocated pairs to keep `powered=false` AND manually triggering the vanilla mob-head note sound on rising redstone edge (`!wasPowered && block.isBlockIndirectlyPowered()`) so BOTH vanilla appearance AND vanilla redstone note sound are preserved (drop Strategy B — `getChangedBlockData()` is the triggering neighbor block, not a proposed target state; verify head-removal, powered-tune, tune-away-while-powered, and stale-latch behavior in Phase 0 Spike 1; `overworld.note-block-carrier-guard: false` disables the guard). The only other dimension-global Overworld residuals (none of which spawn naturally) are deliberate player placement of `minecraft:tinted_glass` (`pool_sky`), the 3 waxed copper carriers (`waxed_oxidized_cut_copper_slab`, `waxed_weathered_cut_copper_stairs`, `waxed_exposed_cut_copper_stairs`), and the opt-in `minecraft:tripwire` overflow carrier. Everything else stays 100% vanilla in every dimension.
8. **RNG Precision Rule:** Never conflate:
   - Minecraft `Random.nextBetween(min, max)` → **BOTH endpoints inclusive** (`min + rng.nextInt(max - min + 1)`).
   - Java `java.util.Random.nextInt(origin, bound)` → **origin inclusive, bound EXCLUSIVE** (`origin + rng.nextInt(bound - origin)`).
9. **Inverted Maze Compass Rule:** In all 3 maze generators (`Level0`, `Level1`, `Poolrooms`), **`North (bit 3, 0b1000) = +Z`**, **`West (bit 2, 0b0100) = +X`**, **`South (bit 1, 0b0010) = -Z`**, **`East (bit 0, 0b0001) = -X`**. Never "fix" this to standard Minecraft compass directions!
10. **LabPBR 1.3 Channel Rule:** Height/POM goes ONLY in **`_n.png` alpha** (`0..255`). Emissive goes ONLY in **`_s.png` alpha** (`0..254` emissive strength; **`255` = NO emission**).
11. **Iris Core-Profile GLSL Rule:**
    - Cinema pack: `#version 430 core` on EVERY `.vsh`/`.fsh`/`.csh`.
    - Compat pack: `#version 410 core` on EVERY `.vsh`/`.fsh` (ZERO `.csh`, ZERO SSBOs, ZERO `image3D`, ZERO `.gsh`).
    - ZERO legacy attributes/builtins (`gl_Vertex`, `gl_ModelViewMatrix`, `gl_MultiTexCoord0`, `ftransform()`, `gl_FragColor`).
    - ZERO invented effects: **NO** CRT scanlines, **NO** VHS tracking bars, **NO** dark vignette, **NO** idle pixelation (optional shader settings for those must default `OFF`).
    - Every shader pass must compile with **zero errors and zero warnings** in `.tools/glslangValidator.exe` AND load cleanly in real Iris `1.21.11` (`enableDebugOptions=true` in `config/iris.properties`).
12. **Fail Closed:** Reject unknown NBT blockstates, duplicate carriers, missing sound keys, missing parity reference snapshots, or shader compiler warnings at build/test time.

---

## Phase Dependency Graph & Plan File Map

```mermaid
flowchart TD
    P0["Phase 0: Feasibility Spikes & Decisions"] --> P1["Phase 1: Scaffold, Datapack, Manifest & RP"]
    P1 --> P2["Phase 2: Virtual MacroCell Worldgen & Parity"]
    P2 --> P3["Phase 3: Sessions, Cutscene, Flashlight & Flicker"]
    P3 --> P4["Phase 4: Mechanics, Audio, Events & Transitions"]
    P4 --> P5["Phase 5: Entities, FABRIK IK & Optional SVC"]
    P1 --> P6A["Phase 6A: Shader Skeleton & worldDay"]
    P3 --> P6C["Phase 6C: Voxelization, SSBO & Deferred Lights"]
    P6A --> P6B["Phase 6B: Multi-Block PBR & 75-Step POM"]
    P6B --> P6C
    P6C --> P6D["Phase 6D: Poolrooms Sky, Shadows & Water"]
    P6D --> P6E["Phase 6E: Puddles (20x HDR), Glossy SSR & SSAO"]
    P6E --> P6F["Phase 6F: Volumetrics, 3D Grass & Boid Birds"]
    P6F --> P6G["Phase 6G: Bloom, Motion Blur, VHS, Warp & Glitch"]
    P6G --> P6H["Phase 6H: Compat GL4.1 & Visual QA Matrix"]
    P5 --> P7["Phase 7: Cross-Version & Multi-Player Hardening"]
    P6H --> P7
    P7 --> P8["Phase 8: Release Packaging & Documentation"]
```

| Phase | Plan File | Primary Deliverable |
|---|---|---|
| **0** | [`phase-0-feasibility-spikes.md`](phase-0-feasibility-spikes.md) | `.tools/glslangValidator.exe`, live spikes, locked `docs/phase-0-decisions.json` + proof screenshots |
| **1** | [`phase-1-scaffold-datapack-resourcepack.md`](phase-1-scaffold-datapack-resourcepack.md) | Gradle scaffold, `datapack/`, `carrier-manifest.json` (74 blocks / 333 states), LabPBR 1.3, 3 RP zips, `.bbmodel` rigs, `sounds.json` + `sound-durations.json` |
| **2** | [`phase-2-worldgen-dimensions-parity.md`](phase-2-worldgen-dimensions-parity.md) | `TheBackConfig`, `CarrierRegistry`, NBT translator, Caffeine `MacroCell` engine, all 6 generators, `LightLeaseRegistry`, headless `SelfTest`, 120-fixture parity gate |
| **3** | [`phase-3-sessions-cutscene-flashlight-flicker.md`](phase-3-sessions-cutscene-flashlight-flicker.md) | Binary `SessionStore`, 4-phase Fall Cutscene (matrix-decomposed yaw/pitch + Iris UV roll), NaN-free DDA `FlashlightManager`, chunk-section `FlickerEngine` |
| **4** | [`phase-4-mechanics-audio-events-transitions.md`](phase-4-mechanics-audio-events-transitions.md) | Stamina + `ContinuedSprintFix`, no-jump, footsteps, virtual `wooden_crate`, `AmbienceScheduler`, all 12 events, all 9 transitions + L324 wool + death/`youCantEscape` |
| **5** | [`phase-5-entities-ik-svc.md`](phase-5-entities-ik-svc.md) | Server-side FABRIK (`TargetReaching`/`BendReaching`), SkinWalker (NPC + BetterModel + 6 goals + jumpscare/taunts), Smiler (`Billboard.VERTICAL` + 30t/20t frames), Walker (26-ray + 6-leg 9-ray IK), optional SVC (`0.8×` PCM pitch-down) |
| **6 Index** | [`phase-6-shaders-index.md`](phase-6-shaders-index.md) | Shared GLSL/framebuffer/uniform contract across slices 6A–6H |
| **6A** | [`phase-6a-shader-skeleton.md`](phase-6a-shader-skeleton.md) | Core-profile skeleton, `dimension.properties`, `worldDay` decoder, `gbuffers_*`, clean `final.fsh` |
| **6B** | [`phase-6b-shader-pbr-pom.md`](phase-6b-shader-pbr-pom.md) | Multi-block world-space PBR (`mod(worldPos, Zoom)/Zoom` + `mc_midTexCoord` + `textureGrad`), 75-step POM, LabPBR 1.3 |
| **6C** | [`phase-6c-shader-voxel-deferred-lighting.md`](phase-6c-shader-voxel-deferred-lighting.md) | `shadow.vsh` `128×64×128` 3D voxelization, `bufferObject.0` SSBO emitters, `shadowcomp.csh`, `deferred1.fsh` Point/Area + 3D DDA + dual-cone flashlight |
| **6D** | [`phase-6d-shader-poolrooms-sky-water.md`](phase-6d-shader-poolrooms-sky-water.md) | Poolrooms `2048×2048` distorted shadowmap + 7×7 rotated PCF, 6-phase sky + clouds/sun/stars, water refraction/175-step SSR/caustics |
| **6E** | [`phase-6e-shader-puddles-reflections-ssao.md`](phase-6e-shader-puddles-reflections-ssao.md) | L1 `Y=21` & L324 `Y=1`/`Y=65` wet puddles (`20×` HDR boost), glossy block/prop SSR, normalized bilateral SSAO |
| **6F** | [`phase-6f-shader-volumetrics-grass-birds.md`](phase-6f-shader-volumetrics-grass-birds.md) | Poolrooms 150-step sun shafts, L1 `Y=21.75` mist, L324 9 gas-station cones + haze + lightning bypass, shell-raymarched 3D grass, SSBO boid birds |
| **6G** | [`phase-6g-shader-post-vhs-warp-glitch.md`](phase-6g-shader-post-vhs-warp-glitch.md) | 5-octave full-weight HDR bloom + diagonal CA, `1.4286×` barrel, 51-tap motion blur, YUV VHS grain/specks/chroma, L2 Z-twist warp, Smiler glitch, overlays, entity `StaticTimer` |
| **6H** | [`phase-6h-shader-compat-gl41.md`](phase-6h-shader-compat-gl41.md) | Compat GL 4.1 pack (`#version 410 core`, zero compute/SSBO/image3D), `tools/glsl-matrix-check.ps1` / `.sh`, dual-zip build, signed-off Visual QA Matrix |
| **7** | [`phase-7-cross-version-hardening.md`](phase-7-cross-version-hardening.md) | ViaVersion/ViaBackwards verification (`1.21.1`, `1.21.4`, `1.21.11`, `26.x`), 20-player stress/load tests, pack-reject & restart hardening |
| **8** | [`phase-8-release-packaging.md`](phase-8-release-packaging.md) | Reproducible `build.ps1` / `build.sh`, GPL-3.0 compliance audit, `README.md`, player & operator guides, clean-deploy gate |

---

## Phase 0 Decision Switches (`docs/phase-0-decisions.json`)

Phase 0 empirically resolves **15 locked fields** (6 core architectural switches, 4 carrier/collider parameters, and 5 empirical probe records) and writes them to `docs/phase-0-decisions.json`. Every downstream phase checks this file instead of guessing:

```json
{
  "paperTarget": "26.4 | 26.3 | 1.21.11",
  "datapackFormat": [129, 0],
  "paperLightPropagation": "API_SET_BLOCK_DATA | PAPER_NMS_ENGINE",
  "worldDayCrossVersion": "NATIVE_WORLDDAY | FALLBACK_WORLDTIME_NON_SUNLIT",
  "irisCustomTextureMode": "CUSTOM_TEXTURE_GLOBAL",
  "upstreamNormalHandedness": "OPENGL_PLUS_Y | DIRECTX_MINUS_Y",
  "betterModelLegacySupport": "NATIVE_BETTERMODEL | GENERATED_LEGACY_OVERLAY",
  "thinColliderBlock": "BARRIER",
  "poleColliderStrategy": "NARROW_AABB_PUSHBACK",
  "decalTripwireThresholdPerChunk": 64,
  "bukkitYmlWorldKeys": {
    "descriptor": "paper-plugin.yml | plugin.yml",
    "level0": "world_theback_level0"
  },
  "playerDataVersion": 4671,
  "betterModelBoneMethod": "<RenderedBone transform-mutation method verified via javap>",
  "noteBlockGuardVerified": true,
  "playerEquipmentSchema": "EQUIPMENT_TAG | INVENTORY_SLOTS"
}
```

### Switch Semantics
1. **`paperTarget` (`26.3`/`26.4` vs `1.21.11`, BOTH on Java 25):**
   - Pick **`26.4`** (or `26.3`) ONLY IF Phase 0 Spike 1 proves a real **`1.21.11` Iris client connecting via ViaBackwards `v5.x`** preserves: (a) Iris `dimension.properties` OR clean `worldDay` `levelId` fallback, (b) exact 23-bit `worldDay` values with `worldTime = 6000` locked, and (c) BetterModel `3.7+` entity displays.
   - Otherwise pick **`1.21.11`** (Paper `1.21.11` running on Java 25) so primary `1.21.11` Iris clients connect 100% natively with zero protocol translation, while `26.x` clients connect via ViaVersion `5.13.2+`.
2. **`irisCustomTextureMode` (`CUSTOM_TEXTURE_GLOBAL`):**
   - Always use Iris Enhanced Custom Textures `customTexture.<samplerName> = textures/<file>.png` (no `<stage>` token, global custom sampler across `gbuffers`/`shadow`/`deferred`/`composite`/`final`, zero `colortex` slot usage; Iris `ShaderProperties.java:489-512` → `IrisSamplers.addCustomTextures`). Do **NOT** fall back to `texture.<stage>.<customName>` (`ProgramSamplers.java:234-345` only intercepts built-in sampler names like `colortexN`/`noisetex`, NEVER arbitrary custom uniform names!). Spike 2 verifies `customTexture.<samplerName>` binds cleanly in `1.21.11` and locks `"CUSTOM_TEXTURE_GLOBAL"`.
3. **`betterModelLegacySupport` (`NATIVE_BETTERMODEL` vs `GENERATED_LEGACY_OVERLAY`):**
   - If BetterModel `3.7+` emits a working `1.21.0–1.21.3` legacy resource pack natively, serve it directly for legacy clients; otherwise Task 1.6's `resourcepack/build-bettermodel-legacy.mjs` converts BetterModel's `1.21.4+` `assets/theback_models/items/*.json` into a `pack_format: 34` `BetterModel-Legacy.zip`.
4. **`upstreamNormalHandedness` (`OPENGL_PLUS_Y` vs `DIRECTX_MINUS_Y`):**
   - Verified in Phase 0 by inspecting `bricks_normal.png` & `crate_normal.png` channel gradients. If DirectX (`-Y`), Task 1.4 (`pack-pbr.mjs`) inverts the `G` channel (`255 - g`) during LabPBR `_n.png` packing so OpenGL Iris receives exact `+Y` normals.
5. **`paperLightPropagation` (`API_SET_BLOCK_DATA` vs `PAPER_NMS_ENGINE`):**
   - Verified by measuring real `block.getLightFromBlocks()` after placing/removing `minecraft:light[level=15]` via `setBlockData(data, true)`. Use plain Paper API if light propagates cleanly; use direct Moonrise/NMS light engine check only if API leaves stale light.
6. **`worldDayCrossVersion` (`NATIVE_WORLDDAY` vs `FALLBACK_WORLDTIME_NON_SUNLIT`):**
   - Verified empirically across ViaVersion `5.13.2+` and ViaBackwards `v5.x`. If any hop strips `dayTime / 24000`, `shaderpack/build-shaders.mjs` injects `#define USE_WORLDTIME_FALLBACK 1` into `shaders/lib/config_generated.glsl`, and `WorldDayShaderChannel` + `worldday_decode.glsl` run the **symmetric fallback** below across ALL 6 Backrooms levels (`(worldTime & 7) ∈ {1..6}` uniquely identifies every Backrooms level!; the only exception is the player-model-only respawn static `overlayState == 6` on sunlit levels, which stays native-`worldDay`-only so the visible sun is never disturbed):
     - **Sunlit levels (`levelId == 4` Poolrooms, `levelId == 5` Infinite Field):** `worldTime` is simultaneously the level id **and** the sky's sun input (Phase 6D computes `sunsetTimer = fract(worldTime/24000 - 0.25)` straight from it), so payload bits may only live where they can never show a wrong sun. Let `x = worldTime >> 3 ∈ [0..2999]`; **`x & 2` is the mode marker**:
       - **`x & 2 == 0` → NORMAL (no overlay):** `x = (k << 2) | flashlightOn` with `k = floorMod(round((solar - 8·flashlightOn - levelId) / 32.0), 750)` (no clamp — `32 × 750 = 24000`, so the slot wraps circularly across the day boundary) and `solar = (Poolrooms ? round(poolroomsTimeOfDay * 24000) + 6000 : 6000) mod 24000`. Then `worldTime = 32k + 8·flashlightOn + levelId` is always a **valid solar time** whose circular delta from `solar` is `|32·(round(u) - u)| <= 16` ticks (`0.24°` — imperceptible, including at `solar = 23999` where the nearest slot wraps to `k = 0`), carrying `levelId` in the low 3 bits **and** `flashlightOn` in `x` bit 0.
       - **`x & 2 == 2` → PAYLOAD (a full-screen overlay hides the sky):** `x = (oIdx << 2) | 2` with `oIdx ∈ [0..5]` → `overlayState ∈ {1,2,3,4,5,7}`. Solar time is irrelevant while the overlay covers the screen, and the encoder returns to NORMAL the instant `overlayState` clears. **`overlayState == 6` (player-model-only respawn static) is deliberately NOT carried on sunlit levels in fallback mode** — the sky is visible, so `worldTime` must remain a valid solar time; the respawn static stays a native-`worldDay`-only effect on Poolrooms/Infinite Field (full-screen overlays `1,2,3,4,5,7` still round-trip).
       - **Budget proof:** max `x = (749 << 2) | 1 = 2997` → max `worldTime = 2997·8 + levelId = 23976 + levelId < 24000`; NORMAL mode covers the whole solar day at 32-tick steps (750 slots × 2 `flashlightOn` values) with circular slot selection keeping the error `<= 16` ticks at every solar value including the `23999 → 0` wrap, PAYLOAD mode uses 6 disjoint slots, and the two modes can never collide because `x & 2` differs — so **no time of day is ever lost**, and `flashlightOn` + full-screen `overlayState` round-trip (Phase 3 test `roundTripsSymmetricFallbackWorldTimeAcrossAllSixLevelsIncludingL2Overlap`).
     - **Level 2 (`levelId == 3`, dedicated 3,000-state layout preserving independent `warpAngle` + `glitchTimer` simultaneously!):** Level 2 never runs cutscenes, blackouts/flickers, or SkinWalker jumpscares, so pack `worldTime = (payload << 3) | 3` (`payload ∈ [0..2999]`): bit `0` = `flashlightOn`, bits `1..2` = `l2Overlay` (`0=none, 1=blackScreen, 2=youCantEscape, 3=respawnStatic[6]`), and `v = payload >> 3` (`0..374`):
       - When `l2Overlay == 3` (`overlayState == 6`): `v ∈ [0..255]` encodes full 8-bit `staticProgress` (`round(staticProgress * 255)`).
       - Else: `v = glitchQ * 32 + warpQ5` where `warpQ5 ∈ [0..31]` (`round((warpAngle / 0.03141592) * 31)`) and `glitchQ ∈ [0..10]` (`round(clamp(glitchTimer, 0, 1) * 10)`) — max `v = 351 <= 374` (`l2Overlay <= 2`, so max `payload = 351 * 8 + 5 = 2,813`), max `worldTime = 22,507 < 24,000`, carrying BOTH `warpAngle` AND `glitchTimer` independently during exit-glitch + `Level2Warp` overlap!
     - **Non-sunlit levels (`levelId ∈ {1, 2, 6}`: L0, L1, L324):** pack `packed10 = (levelId & 7) | ((lightState & 3) << 3) | ((flashlightOn ? 1 : 0) << 5) | ((isCutscene ? 1 : 0) << 6) | ((overlayState & 7) << 7)` (`0..1023`) + `aux ∈ [0..22]` (`worldTime = (aux << 10) | packed10`, max `23,551 < 24,000`!). **Note on Level 0 (`levelId == 1`) under `FALLBACK_WORLDTIME_NON_SUNLIT`:** because `worldTime` drives `shadowModelView`, Level 0 **disables the L0 top-down 2D shadowmap** in fallback mode (`Cinema GL 4.3` uses 3D voxel DDA shadows; `Compat GL 4.1` uses `colortex5.rgb` lightmap without the 2D shadowmap).
       - When `isCutscene == true` (L0 only): `aux ∈ [0..22]` encodes `cutsceneRollDeg ∈ [-180°, +180°]` (`round(((rollDeg + 180) / 360) * 22)`).
       - Else when `overlayState == 6`: `aux ∈ [0..22]` encodes `staticProgress ∈ [0..1]` (`round(staticProgress * 22)`).
       - Else: `aux ∈ [0..15]` encodes `glitchTimer ∈ [0..1]` (`round(glitchTimer * 15)`), `aux ∈ [16..22]` encodes `glitchTimer ∈ (1..4]` (`15 + Math.clamp(round(((glitchTimer - 1) / 3) * 7), 1, 7)`).
     - **Overworld Day-0 isolation:** `USE_WORLDTIME_FALLBACK` is compiled **ONLY into Backrooms programs** (NEVER into `overworld/` passthrough where `dimension.properties` isolates `minecraft:overworld`, `minecraft:the_nether`, and `minecraft:the_end`). Document clearly that `USE_WORLDTIME_FALLBACK` relies on `dimension.properties` Overworld routing; if a fallback root program ever executes under broken `dimension.properties`, Day-0 Overworld is guarded via `OVERWORLD_VHS == 0` / a dedicated config-opt-in flag so `(worldTime & 7) ∈ {1..6}` never false-triggers Overworld on Day 0!
     - `worldday_decode.glsl` decodes full 23-bit `worldDay` whenever `wd != 0`, and symmetrically decodes `worldTime` across all 6 levels `(wt & 7) ∈ {1..6}` whenever `USE_WORLDTIME_FALLBACK == 1 && wd == 0`!
7. **Overworld-Safe Colliders (`thinColliderBlock = "BARRIER"`, `poleColliderStrategy = "NARROW_AABB_PUSHBACK"`):**
   - NEVER override vanilla `END_ROD` (emits light 14 + particles), `LIGHTNING_ROD` (attracts actual lightning in L324 + emits redstone), or `WAXED_COPPER_GRATE` with empty transparent models — that breaks Overworld builds! Complex colliding `ItemDisplay` props use `BARRIER`; narrow poles (`power_pole`/`power_pole_top` `6×16×6` px, `pole` `4×16×4` px) keep `AIR` in the world and use server-side narrow AABB horizontal pushback (`NarrowPoleCollisionListener`) so players never snag on invisible 16px blocks!

---

## Shared Cross-Phase Contracts

### A. `worldDay` 23-Bit Per-Player Shader Channel (Exact Bit Layout)
Driven by `player.setPlayerTime(encodedDay * 24000L + timeOfDay, false)` on worlds with `has_fixed_time: false` and `advance_time = false` (`GameRules.ADVANCE_TIME`; `world.setFullTime(0)` right after disabling it — with `relative=false` Paper adds `floor(dayTime/24000)*24000` to the offset, so a non-zero base corrupts all 23 bits):
- `worldTime` (`0..23999`): pinned to `6000` on L0, L1, L2, InfField, L324; on Poolrooms encodes **`Math.floorMod(Math.round(poolroomsTimeOfDay * 24000f) + 6000, 24000)`** so `0.0` (Noon) → `6000` (overhead sun!), `0.25` (Sunset) → `12000`, `0.50` (Midnight) → `18000`, `0.75` (Sunrise) → `0`! GLSL decodes `float sunsetTimer = fract(float(worldTime) / 24000.0 - 0.25);`.
- `worldDay` (`0 .. 8,388,607`, 23 bits):

| Bits | Mask / Shift | Range | Field | Encoding |
|---|---|---|---|---|
| `0..7` | `(worldDay) & 255` | `0..255` | `cutsceneRollDeg` / `staticProgress` / `warpAngle` | Stored as **3 separate fields** on `PlayerShaderState` (never clobbering one another!) with strict priority arbitration: (1) if `isCutscene`: `round(((cutsceneRollDeg + 180) / 360) * 255)` for Iris UV roll; (2) else if `overlayState == 6`: `round(staticProgress * 255)` (`0..1` one-shot respawn `StaticTimer` over `6000..8000ms`, pausing L2 warp cleanly without clearing `PlayerShaderState.warpAngle`!); (3) else: `round((warpAngle / 0.03141592) * 255)` for Level 2 warp! |
| `8..12` | `(worldDay >> 8) & 31` | `0..31` | `glitchTimer` | Piecewise 5-bit: `0..24` = `0.0..1.0`, `25..31` = `1.0..4.0` (exact decode in `worldday_decode.glsl`!) |
| `13..15` | `(worldDay >> 13) & 7` | `0..7` | `overlayState` | `0=none`, `1=blackScreen`, `2=youCantEscape`, `3=jumpscareBlack`, `4=creepyFace1`, `5=creepyFace2`, `6=respawnEntityStatic`, `7=reserved` |
| `16..17` | `(worldDay >> 16) & 3` | `0..3` | `lightState` | `0=ON`, `1=FLICKER`, `2=OFF`, `3=BLACKOUT` |
| `18` | `(worldDay >> 18) & 1` | `0..1` | `flashlightOn` | `1` when player's flashlight is ON |
| `19` | `(worldDay >> 19) & 1` | `0..1` | `isCutscene` | `1` during Level 0 Fall Cutscene (also enables Phase 3 sideways camera roll in Iris!) |
| `20..22` | `(worldDay >> 20) & 7` | `0..7` | `levelId` | `0=Overworld`, `1=L0`, `2=L1`, `3=L2`, `4=Poolrooms`, `5=InfField`, `6=L324`, `7=reserved` |

- **Exact `glitchTimer` 5-bit encoding (preserves fine `0..1` Smiler/L2 precision AND L324 green-wool `0..4` ramp):**
  - Encode: if `glitch <= 1.0`: `q = round(clamp(glitch, 0, 1) * 24.0)` (`0..24`, step `0.0417`); else `q = 24 + Math.clamp(round(((glitch - 1.0) / 3.0) * 7.0), 1, 7)` (`25..31`, covering `(1.0..4.0]`).
  - Decode (GLSL): `float glitchTime = (q <= 24) ? (float(q) / 24.0) : (1.0 + float(q - 24) * (3.0 / 7.0));`
- **`/time set` Guard:** Intercept and cancel `/time` commands targeting any `theback:*` world, cancel `TimeSkipEvent` for `theback:*` worlds (canonical event for `/time set`/`/time add`/`setTime`/`setFullTime`), + re-assert `setPlayerTime` on every state transition, world change, and a 20-tick heartbeat!

### B. `block.properties` / `mc_Entity` Material ID Allocation (Zero Collisions!)
Resolves upstream Bug #12 (where `ceiling_light`, grass, birds, and sky all shared ID `15`) and cleanly encodes PBR zoom/depth + emitter types:

| `mc_Entity` ID | Blocks / Carriers | Shader Behavior |
|---:|---|---|
| `15` | `pool_sky` (`tinted_glass`) | Poolrooms procedural sky (`sky.fsh`), excluded from SSAO & voxel blockers. **Requires `layer.solid = minecraft:tinted_glass` in `block.properties`** — vanilla `tinted_glass` is a translucent-layer block and would otherwise render in `gbuffers_water` (never reaching the `gbuffers_terrain` `matId == 15` sky path)! |
| `16` | `minecraft:light:level=10` (`ceiling_light` ON) | Dedicated non-opaque `ceiling_light` AreaLight emitter (`ItemDisplay` + `LightLeaseRegistry`, does NOT collide with sky!) |
| `18` | `pool_tiles` | Poolrooms block SSR (`Mat 18`) |
| `19`, `27..31` | `minecraft:light:level=3..8` (`emergency_light` `red_light=true`) — one light level & ID per mount: `level=3` → `19` WALL EAST, `level=4` → `27` WALL WEST, `level=5` → `28` WALL NORTH, `level=6` → `29` WALL SOUTH, `level=7` → `30` FLOOR, `level=8` → `31` CEILING | Non-opaque `ItemDisplay` + `LightLeaseRegistry` red rotating 2×Area + 1×Point emitter (`400°/s`) with exact mount offset + orientation (`emergency_light` mesh itself gets `matId = 19` in `gbuffers_entities.fsh` via LabPBR `_s.b = 253/255`) |
| `20` | `minecraft:light:level=9` (`emergency_light` `red_light=false`) | Non-opaque `ItemDisplay` + `LightLeaseRegistry` white static PointLight emitter (`r=15`) |
| `22` | `plastic` | Glossy reflection (`strength=1`, `Mat 22`) |
| `26` | `floor_tiling` | Multi-block PBR (`zoom=8.0, depth=0.37, height=true`) + glossy SSR |
| `100` | `fluorescent_light` (`on=true, blackout=false`) | Fullbright emissive white + L0 warm yellow PointLight emitter (`r=13`) |
| `101` | `fluorescent_light` (`on=false` or `blackout=true`) | Non-emitting opaque ceiling fixture |
| `102` | `minecraft:light:level=14 minecraft:light:level=12` | Leased `thin_fluorescent_light` (`14`) & `tiny_fluorescent_light` (`12`) PointLight emitters (`r=18`, per-level HDR color; ignores `level=15` L0 vanilla fill so L0 NEVER double-lights!) |
| `103` | `minecraft:light:level=13` | Leased player flashlight impact point (rendered as a white `r=25` point light for OTHER players (approximates upstream's two 25 m AreaLights; documented in §11.7); `FlashlightManager` sends owner-aware client-only `LIGHT[level=11]` to the local player whenever ONLY that player leases `impactPos`, while sending `level=13` whenever a teammate also shares the block — zero proximity false-skips!) |
| `104` | `minecraft:light:level=15 minecraft:light:level=11 minecraft:tripwire` | Ignored by `shadow.vsh`/`shadow.fsh` (L0 vanilla light fill, owner-filtered self-flashlight, and non-occluding `tripwire` decals/rugs — never harvested as emitters and never written as voxel blockers!) |
| `200` | `carpet_block` | PBR `enableHeight=false, zoom=1.25` |
| `201` | `ceiling_tile` | PBR `enableHeight=false, zoom=1.0` |
| `202` | `concrete11` | PBR `enableHeight=true, depth=0.40, zoom=8.0` |
| `203` | `bricks` | PBR `enableHeight=true, depth=0.45, zoom=5.0` |
| `204` | `wooden_crate` | PBR `enableHeight=true, depth=0.90, zoom=1.0` |
| `205` | `road` | PBR `enableHeight=true, depth=0.37, zoom=8.0` |
| `206` | `pavement` | PBR `enableHeight=true, depth=0.37, zoom=8.0` |
| `207` | `water` (`minecraft:water`) | Poolrooms water refraction/SSR/caustics (`gbuffers_water`) |

**Fixed non-carrier lines emitted by `build-shaders.mjs` alongside the manifest-derived `note_block`/`tinted_glass` carriers:** `block.16 = minecraft:light:level=10`, `block.19 = minecraft:light:level=3`, `block.20 = minecraft:light:level=9`, `block.27 = minecraft:light:level=4`, `block.28 = minecraft:light:level=5`, `block.29 = minecraft:light:level=6`, `block.30 = minecraft:light:level=7`, `block.31 = minecraft:light:level=8`, `block.102 = minecraft:light:level=14 minecraft:light:level=12`, `block.103 = minecraft:light:level=13`, `block.104 = minecraft:light:level=15 minecraft:light:level=11 minecraft:tripwire` (ignored by `shadow.vsh`/`shadow.fsh`), `block.207 = minecraft:water`, and `layer.solid = minecraft:tinted_glass` (waxed-copper model-only carriers stay unmapped — no `mc_Entity` ID).

*(Complex non-full props rendered as `ItemDisplay` — `pillar`, `red_metal_casing`, `window`, `emergency_light`, `ceiling_light`, `chain_fence`, `power_pole`, `thin_fluorescent_light`, `tiny_fluorescent_light`, `ghost_ceiling_tile` — carry their glossy roughness/F0/emissive directly in LabPBR `_s.png` read by `gbuffers_entities.fsh`, which stamps `matId = 22` (`pillar`, `_s.b = 250/255`), **`matId = 23` (`red_metal_casing`, `_s.b = 251/255`)**, **`matId = 25` (`window`, `_s.b = 252/255`)**, and **`matId = 19` (`emergency_light` lens boost via `_s.b = 253/255`)** alongside SkinWalker's `final_form_head_texture` (`_s.b = 254/255`). Note **`chain_fence` (`ItemDisplay`) uses standard LabPBR `_n`/`_s`** (no terrain `mc_midTexCoord` multi-block POM), and non-opaque light fixtures emit via leased `minecraft:light[level=3..10, 12, 14]` blocks!)*

### B2. Frozen `resourcepack/carrier-manifest.json` Schema (Single Source of Truth)
Generated by Phase 1 Task 1.3 and consumed identically by `pack-pbr.mjs`, `generate.mjs`, `build-shaders.mjs`, and Java `CarrierRegistry` (all keys are **exact** — never invent alternate field names):
```json
{
  "schemaVersion": 1,
  "blocks": {
    "spb-revamped:wall_block": {
      "category": "A_FULL_CUBE",
      "carrierType": "NOTE_BLOCK | TINTED_GLASS | WAXED_COPPER | DISPLAY_WITH_COLLIDER | DISPLAY_NONCOLLIDING | TRIPWIRE | WORLDGEN_MARKER",
      "collider": "SOLID | BARRIER | NARROW_AABB | NONE",
      "narrowHalfWidth": null,
      "soundGroup": "silent | wall | ceiling_tile | concrete | carpet | grass2 | metal | glass | wood | iron_block | shroomlight | oak_planks | stone",
      "pbr": { "enabled": false, "enableHeight": false, "depthMult": 0.0, "zoom": 1.0, "resolution": 16 },
      "states": [
        {
          "stateId": 1,
          "when": { "bottom_wall": "false" },
          "carrierBlock": "minecraft:note_block",
          "carrierProps": { "instrument": "custom_head", "note": "1", "powered": "true" },
          "model": "theback:block/wall_block",
          "itemModel": null,
          "legacyCmd": null,
          "mcEntity": 0,
          "yRot": 0,
          "xRot": 0
        }
      ]
    }
  },
  "items": {
    "theback:flashlight_off":  { "baseMaterial": "CARROT_ON_A_STICK",        "legacyCmd": 1001, "model": "theback:item/flashlight_off" },
    "theback:flashlight_on":   { "baseMaterial": "WARPED_FUNGUS_ON_A_STICK", "legacyCmd": 1002, "model": "theback:item/flashlight_on" },
    "theback:backshroom":      { "baseMaterial": "MUSHROOM_STEW",            "legacyCmd": 1003, "model": "theback:item/backshroom" },
    "theback:canned_food":     { "baseMaterial": "COOKED_BEEF",              "legacyCmd": 1004, "model": "theback:item/canned_food" },
    "theback:smiler_1_a01":    { "baseMaterial": "PAPER",                    "legacyCmd": 1101, "model": "theback:item/smiler_1_a01" }
  }
}
```
*(All `DISPLAY_*` prop models also get deterministic entries in `"items"` with `"baseMaterial": "PAPER"`, `"legacyCmd": 1200..1999`, and `"model": "theback:prop/<id>"` so both `1.21.4+` `DataComponentTypes.ITEM_MODEL` and `1.21.0–1.21.3` Legacy CMD `1000..1999` share one registry — leaving CMD `>= 50000` exclusively to BetterModel!)*

### D. Overworld Note-Block Carrier Isolation (Dimension-Global `note_block` Contract)
`assets/minecraft/blockstates/note_block.json` is **dimension-global**, and every mob-head instrument is obtainable in survival by placing a mob-head block **on top of (`y+1`)** a note block (NOT by right-clicking). The **`28` full-opaque-cube `note_block` carriers** (`25` Cat A + `1` `wooden_crate` + `2` `fluorescent_light` ON/OFF) are therefore allocated ONLY from `powered=true` + `note ∈ [1..24]` on those 5 mob-head instruments (120-state pool, e.g. `custom_head:1..24` + `wither_skeleton:1..4`; the other 92 unallocated mob-head pairs map to vanilla `minecraft:block/note_block`), and TWO complementary guards keep the Overworld clean:
- **Phase 2 `NoteBlockProtectionListener`** — protects the **Backrooms** carriers: inside `theback:*` worlds it cancels `NotePlayEvent`, `BlockPhysicsEvent` (so `instrument`/`powered` never change) and `PlayerInteractEvent` (except the `wooden_crate` right-click handled by Phase 4's `CrateStore`), and it FIRST checks `LevelManager.isBackroomsWorld(...)` so Overworld note blocks are NEVER touched.
- **Phase 2 `NoteBlockCarrierGuard`** — protects the **Overworld**: vanilla `note_block` has **no** raised powered model — the sole hazard on `powered=true` is our own custom blockstate entry. Outside Backrooms worlds the guard builds its guarded `(instrument, note)` set directly from `CarrierRegistry` (**ONLY the 28 manifest-allocated pairs** — NOT all 120 mob-head pairs; the other 92 unallocated mob-head pairs stay untouched!) and uses **Strategy A ONLY** (drop Strategy B — `BlockPhysicsEvent#getChangedBlockData()` is the triggering neighbor block, NOT a proposed target state!): (a) in `BlockPhysicsEvent`, BEFORE checking `isAllocatedCarrierPair`, evict stale `wasPowered` entries (`block.getType() != Material.NOTE_BLOCK || !block.isBlockIndirectlyPowered()`) and also clean up on `BlockBreakEvent` / `ChunkUnloadEvent`; then for any of the 28 allocated pairs, belt-and-suspenders clear `nb.setPowered(false)` (`applyPhysics=false`) if `nb.isPowered()` is observed, cancel `BlockPhysicsEvent` (keeping `powered=false` and the vanilla `minecraft:block/note_block` model) AND manually trigger the vanilla mob-head note sound on rising redstone edge (`!wasPowered && block.isBlockIndirectlyPowered()`) so BOTH vanilla appearance AND vanilla redstone note sound are preserved; (b) on `PlayerInteractEvent` at **`EventPriority.MONITOR, ignoreCancelled = true`** (`RIGHT_CLICK_BLOCK` on a `note_block` when `!player.isSneaking()` or hands empty): if `nb.isPowered()` and `(instrument, (note + 1) % 25)` is in the 28 allocated pairs, clear `nb.setPowered(false)` (`applyPhysics=false`) right before vanilla cycles `note` (seeding `wasPowered` if indirectly powered) without cancelling tuning; AND when right-click tuning **away** from an allocated pair into an unallocated pair (`isAllocatedCarrierPair(instrument, note) && !isAllocatedCarrierPair(instrument, (note + 1) % 25)`) while `block.isBlockIndirectlyPowered()`, schedule a **1-tick post-tune sync** (NEVER set `nb.setPowered(true)` synchronously while `note` is still allocated — that would flicker or leak the Backrooms model if a protection plugin cancels the interact!): on the next tick, verify the block is now an unallocated `note_block`, `!nb.isPowered()`, and `block.isBlockIndirectlyPowered()`, then set `nb.setPowered(true)` (`applyPhysics=false`) and remove `key` from `wasPowered` (preventing a spurious rising-edge sound on the next unrelated neighbor update); (c) on `BlockPlaceEvent` at **`EventPriority.MONITOR, ignoreCancelled = true`** placing a mob head/skull at `y+1` above an already-powered `note_block` whose resulting `(headInstrument, note)` is in the 28 allocated pairs, clear `nb.setPowered(false)` (`applyPhysics=false`) and seed `wasPowered` if indirectly powered. Verify head-removal (`y+1`), powered right-click tune, tune-away-while-powered, and stale-latch cleanup in Phase 0 Spike 1; `overworld.note-block-carrier-guard: false` disables the guard and accepts the visual leak instead.
- **Result: zero Overworld note-block pollution at runtime**, with 100% of natural terrain, 100% of `powered=false` / `note=0` note blocks, 100% of the 92 unallocated mob-head pairs, and 100% of the 16 melodic instruments vanilla in every dimension. The only other Overworld global residuals are deliberate player placement of `minecraft:tinted_glass`, the 3 waxed copper carriers (`waxed_oxidized_cut_copper_slab`, `waxed_weathered_cut_copper_stairs`, `waxed_exposed_cut_copper_stairs`), and the opt-in `minecraft:tripwire` overflow carrier. See `project.md` §8.1 row A.

### E. Muted Step-Sound / Replay Parity (Exact Set Equality)
Phase 1's resource pack mutes **EXACTLY** two vanilla footstep events in `assets/minecraft/sounds.json` — `block.wood.step` (the `wood` sound type; the Backrooms `note_block` carriers) and `block.copper.step` (the `copper` sound type; the waxed-copper stair/slab carriers) — with `"replace": true, "sounds": [{"name": "theback:silence", "volume": 0.0}]`. Phase 4's `FootstepManager` replays them in EVERY non-Backrooms world via `theback:vanilla_wood_step` (`minecraft:step/wood1..6`, the exact files `block.wood.step` resolves to) and `theback:vanilla_copper_step` (`minecraft:block/copper/step1..6`, the exact files `block.copper.step` resolves to).
- **The mute set and the replay set MUST be exactly equal.** Vanilla `1.21.11` defines **`109`** `block.*.step` footstep events (`110` distinct values in `docs/step-sound-mute-map.json` incl. `minecraft:intentionally_empty` ×4 across `1,166` block materials); **`25`** further wood/copper-family events are NOT muted (`block.nether_wood.step`, `block.bamboo_wood.step`, `block.cherry_wood.step`, `block.bamboo.step`, `block.azalea.step`, `block.azalea_leaves.step`, `block.flowering_azalea.step`, `block.cherry_leaves.step`, `block.cherry_sapling.step`, `block.mangrove_roots.step`, `block.muddy_mangrove_roots.step`, `block.nether_sprouts.step`, `block.hanging_roots.step`, `block.roots.step`, `block.moss.step`, `block.moss_carpet.step`, `block.chiseled_bookshelf.step`, `block.hanging_sign.step`, `block.copper_bulb.step`, `block.copper_grate.step`, `block.copper_golem_statue.step`, `block.shelf.step`, `block.bamboo_wood_hanging_sign.step`, `block.cherry_wood_hanging_sign.step`, `block.nether_wood_hanging_sign.step`) — plus the entity-only `entity.horse.step_wood`. **Measured in Phase 0 Spike 1 Step 5 against Paper `1.21.11-133` and vanilla `1.21.11` `sounds.json` (replaces provisional `136`/`21` estimates).**
- **Phase 0 Spike 1 Step 5** emits the committed `docs/step-sound-mute-map.json` (`Material → vanilla step sound event` for every block material on the locked `paperTarget`). Phase 1's RP test and Phase 4's `FootstepManager` both derive their sets from it — **material-family heuristics are FORBIDDEN**, because replaying an un-muted family (crimson/warped/bamboo/cherry woods, copper grates & bulbs, azalea/moss/leaves, signs, chiseled bookshelves) would **double-play** the vanilla step in the Overworld, and skipping a muted material would **silence** it.
- Replay radius = the server's `16`-block `world.playSound` radius = vanilla's own footstep attenuation distance (`16`), so nothing audible is lost. Players AND moving non-player living entities **that actually emit vanilla block step sounds (excluding horses on wood, which use `entity.horse.step_wood`)** are covered across the Overworld, the Nether, the End, and any custom world. **Honest Backrooms collision trade-off:** standing directly on top of a colliding `BARRIER` prop (`block.stone.step`) or `pool_sky` (`tinted_glass`, `block.glass.step`) still emits its vanilla stone/glass step because we intentionally do NOT mute `block.stone.step` or `block.glass.step` globally in the Overworld.

### C. Canonical `theback-plugin` `config.yml` Keys
All keys validated at startup in `TheBackConfig.java` (immutable record; `/spb reload` applies hot-reloadable keys only and logs a restart notice for boot-only keys):

```yaml
# Boot-only (requires server restart)
world:
  exit-spawn-radius: 300               # Default 300 (upstream server.properties backrooms-exit-spawn-radius)
  rng-mode: parallel-deterministic     # parallel-deterministic | source-replay
  macro-cache-max-size: 256
  macro-cache-expire-minutes: 10
  level324:
    fix-road-alignment: true           # true = floorMod(x,1000)<8 on roads AND poles; false = upstream bug
    enable-level1-entrance: false      # true restores commented-out stairwell324_1 in Level 1

# Hot-reloadable via /spb reload (and /spb gamerule stuck_in_the_backrooms <true|false>)
gameplay:
  stuck-in-the-backrooms: false        # replaces upstream custom GameRule (Paper cannot register custom vanilla GameRules)

resource-pack:
  enabled: true
  require-pack: true
  core-v1-21-9-plus-url: ""
  core-v1-21-9-plus-sha1: ""
  core-v1-21-4-to-8-url: ""
  core-v1-21-4-to-8-sha1: ""
  core-legacy-url: ""
  core-legacy-sha1: ""
  bettermodel-url: ""
  bettermodel-sha1: ""
  bettermodel-legacy-url: ""
  bettermodel-legacy-sha1: ""

transitions:
  party-mode: false                    # false = solo default; true = fixed multi-player party transfer
  enable-level1-to-level324: false     # upstream route is commented out; opt-in here
  level324-green-wool-ramp: false      # false = instant y-64 (upstream server); true = glitch-ramp y-65

events:
  initial-delay-ticks: 1800
  level0-permanent-blackout-latch: true  # true = 1:1 upstream permanent L0 fluorescent latch; false = 600t timed + lights_on

overworld:
  note-block-carrier-guard: true        # true = Phase 2 NoteBlockCarrierGuard keeps Overworld note blocks on the vanilla model (zero carrier pollution); false = accept the visual leak

mechanics:
  stamina-backrooms-only: true         # false = upstream global stamina
  flashlight-swap-offhand-toggle: true # F key toggles flashlight when held in either hand
  death-auto-respawn-ticks: 80         # 4.0s matching upstream DeathScreenMixin
  flicker-active-radius-chunks: 6      # chunk radius around online players ticked by FlickerEngine

entities:
  skinwalker:
    capture-without-svc: true          # random fallback when Simple Voice Chat is not installed
    require-min-players: 2             # upstream: players.size() > 1

diagnostics:
  self-test-on-startup: false          # set true in CI headless Paper self-test runs
```

---

## Execution Protocol for Smaller Models (DeepSeek / Similar)

Small models run out of context fast, so the per-task reading set is deliberately small — but “small” must never mean “incomplete”. Load exactly this set, in this order:

1. **Load for every task:** `docs/plans/PLAN.md` (global constraints, canonical `config.yml`, `worldDay` bit tables, mute/replay parity), the **active phase file**, and — from Phase 1 on — `docs/phase-0-decisions.json`. Do **NOT** load the other phase files (`PLAN.md` + 17 phase files = 18 documents total; never all at once).
2. **Load on demand only:** the `project.md` **sections** named by the active phase's `**Spec:**` line and by the active task's `**Upstream References:**` line (grep the section heading — never read all of `project.md`), and the exact `upstream/` **files** named in `**Upstream References:**` (open the file, read only the cited line range). **Precedence is strict:** **`upstream/` outranks `project.md`, which outranks plan files (`upstream/ > project.md > docs/plans/*.md`)** — stop and report any contradiction instead of guessing.
3. **Clone upstream first:** if `upstream/` is missing, run `git clone https://github.com/SpacePotatoee/MinecraftFoundFootage upstream && git -C upstream checkout 0c46c83` (`mod_version = 1.1.8`). Every `**Upstream References:**` line is unresolvable until this exists; `upstream/` is gitignored and must never be committed.
4. **Follow TDD strictly:** write the task's exact test FIRST, run it to verify it fails, write the minimal clean implementation, run the test to verify it passes, run every item on the **Task Review Checklist**, then commit as `Mani Keikhosravi <darkking7055@gmail.com>` with `git commit --no-verify -m "<type>: <summary>"` and **zero** `Co-authored-by:` trailers (Global Constraint 3 — `--no-verify` is mandatory because of the local hook described there).
5. **Never skip Phase Gates:** a phase is NOT complete until every command in its `## Phase <N> Test Gate` exits `0` and every box in its `## Phase <N> Review Gate` is verified with concrete command output or real client screenshots.
6. **Report contradictions, do not paper over them:** if a command fails, a referenced path does not exist, or a number disagrees with `project.md`/`upstream/`, stop that task, record the discrepancy, and ask — never invent a workaround silently.
