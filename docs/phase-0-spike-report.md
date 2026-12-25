# Phase 0 Feasibility Spike Report

> **Scope & Honesty Note:** This report records empirical **headless** verification executed on Java `25.0.2` LTS, Node `v24.22.1`, Khronos Glslang `11:16.7.0`, Paper `1.21.11-133`, BetterModel `3.9.0`, and Iris `1.10.8+mc1.21.11` bytecode. **Zero live-client GUI screenshots were fabricated.** All checks requiring a real rendered Minecraft/Iris client are tracked explicitly in [`docs/screenshots/phase-0/README.md`](screenshots/phase-0/README.md) and the Pending Human Visual QA Ledger in [`docs/afk-run-log.md`](afk-run-log.md).

- **Date:** `2026-12-25`
- **Upstream Reference:** `SpacePotatoee/MinecraftFoundFootage` @ `0c46c8301fc512c318ac93e23b669355b7d4b180`
- **Locked Decisions File:** [`docs/phase-0-decisions.json`](phase-0-decisions.json)
- **Pinned Exporter Dependencies:** [`tools/exporter-deps.json`](../tools/exporter-deps.json)
- **Committed Step-Sound Map:** [`docs/step-sound-mute-map.json`](step-sound-mute-map.json)

---

## 1. Locked Architecture Decisions (15 Fields + `normalFlipOverrides`)

| # | Field | Locked Value | Verification Basis & Status |
|---:|---|---|---|
| 1 | `paperTarget` | `"1.21.11"` | **`provisional_afk_choice`** per `project.md` §1.2 safe fallback (native `1.21.11` Iris client connectivity with zero ViaBackwards translation risk). Paper `26.4` + ViaBackwards `1.21.11` Iris live check queued in `PENDING_HUMAN_VISUAL_QA`. |
| 2 | `datapackFormat` | `[94, 1]` | Verified on Paper `1.21.11-133` (`STABLE`, commit `55000b1`), zero datapack/codec errors. |
| 3 | `paperLightPropagation` | `"API_SET_BLOCK_DATA"` | Verified via `SPIKE1_LIGHT` (`LIGHT_API_RESULT=12,0`, settled by T+1 on ON and OFF). |
| 4 | `worldDayCrossVersion` | `"NATIVE_WORLDDAY"` | **`provisional_afk_choice`** per `project.md` §1.2 safe fallback; verified at bytecode level via `javap` on `ClientboundSetTimePacket` + `CraftPlayer#setPlayerTime`. Live Iris `worldDay` bit decode & ViaVersion hop queued in `PENDING_HUMAN_VISUAL_QA`. |
| 5 | `irisCustomTextureMode` | `"CUSTOM_TEXTURE_GLOBAL"` | Verified via `javap -c -p` on `iris-fabric-1.10.8+mc1.21.11.jar` (`irisCustomTextures` global binding across stages). |
| 6 | `upstreamNormalHandedness` | `"OPENGL_PLUS_Y"` | Measured by `node tools/check-normal-handedness.mjs` (5/6 sets OpenGL `+Y`; 1 per-set override below). |
| — | `normalFlipOverrides` | `["floor_tiling"]` | Supplementary per-set override array: `floor_tiling_normal.png` is genuinely DirectX `-Y` (`rX=-0.956782`, `rY=-0.958572`) and must have its `G` channel flipped in Phase 1 `pack-pbr.mjs`. |
| 7 | `betterModelLegacySupport` | `"GENERATED_LEGACY_OVERLAY"` | `PackOverlay` exposes only `PackOverlay.DEFAULT`; generated `build/pack.mcmeta` reports `pack_format: 75`, `supported_formats: [46, 97]`, `min_format: 46`, `max_format: 97` (no separate `<= 1.21.3` legacy pack emitted). |
| 8 | `thinColliderBlock` | `"BARRIER"` | Locked per minimal Overworld pollution policy (`project.md` §8.1; never hijack `END_ROD` / `LIGHTNING_ROD` / `WAXED_COPPER_GRATE`). |
| 9 | `poleColliderStrategy` | `"NARROW_AABB_PUSHBACK"` | Locked per Overworld-safe narrow pole contract (`AIR` block + server-side horizontal AABB pushback). |
| 10 | `decalTripwireThresholdPerChunk` | `64` | Locked default pending live 64/128 `ItemDisplay` chunk FPS benchmark in `PENDING_HUMAN_VISUAL_QA`. |
| 11 | `bukkitYmlWorldKeys` | `{"descriptor": "paper-plugin.yml", "level0": "world_theback_level0"}` | Empirically verified on Paper `1.21.11-133`: `paper-plugin.yml` accepts top-level `load: STARTUP` and binds `bukkit.yml` `worlds.world_theback_level0.generator` directly. |
| 12 | `playerDataVersion` | `4671` | Measured from Paper `1.21.11-133` (`SPIKE1_DAT_SCHEMA: DATA_VERSION=4671`). |
| 13 | `betterModelBoneMethod` | `"addLocalRotModifier"` | Verified via `javap` on BetterModel `3.9.0` (`RenderedBone#addLocalRotModifier(Predicate<RenderedBone>, Function<Quaternionf, Quaternionf>)`). |
| 14 | `noteBlockGuardVerified` | `true` | Verified headless on Paper `1.21.11-133`: original `SPIKE1_NOTEBLOCK_OK=true` plus follow-up `GuardProbePlugin` covering all 7 previously missing Strategy A checks (`GUARD_PROBE_SUMMARY: ALL_OK=true`; see §2). Live human right-click UX remains in `PENDING_HUMAN_VISUAL_QA`. |
| 15 | `playerEquipmentSchema` | `"EQUIPMENT_TAG"` | Verified via `javap` on Paper `1.21.11-133` (`LivingEntity.TAG_EQUIPMENT = "equipment"`). Live `.dat` dump confirmation (Step 4b) queued in `PENDING_HUMAN_VISUAL_QA`. |

---

## 2. Spike 1 — Paper `1.21.11-133` Platform, Dimension Schema, Light & Step Sounds

- **Server Binary:** `paper-1.21.11-133.jar` (`STABLE`, commit `55000b1`, `54844192` bytes, SHA-256 `2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1`) running cleanly on Java `25.0.2` LTS with zero JVM/ASM/codec/datapack errors.
- **Datapack & Worldgen Schema (`datapackFormat = [94, 1]`):**
  - `1.21.11` `DimensionType` (`enclosed_type.json`): **NO** `default_clock` field, `has_fixed_time: false`, `timelines: []`, `monster_spawn_light_level` `0..7` matching the vanilla jar schema.
  - `1.21.11` Biome (`level0_biome.json`): `fog_color`, `sky_color`, and `water_fog_color` reside under `attributes` (Environment Attributes), not removed legacy top-level fields.
  - `paper-plugin.yml` + `bukkit.yml`: **correction to plan note** — Paper `1.21.11-133` **does** accept top-level `load: STARTUP` in `paper-plugin.yml` and binds `bukkit.yml` `worlds.world_theback_level0.generator` directly:
    - `SPIKE1_WORLDGEN: foundByKey=true, foundByName=true, worldName=world_theback_level0, worldKey=theback:level0, generatorClass=io.theback.spike1.Spike1Plugin$Spike1ChunkGenerator, y19=GOLD_BLOCK, y25=GLASS, skyLightAt0_21_0=0, ok=true`
- **Player Data & Time-Lock `javap` Probes:**
  - `DATA_VERSION=4671`
  - `LivingEntity.TAG_EQUIPMENT = "equipment"` → `playerEquipmentSchema = "EQUIPMENT_TAG"` (live `.dat` dump Step 4b including stripped-player save remains in `PENDING_HUMAN_VISUAL_QA`).
  - `CraftEntity` uses exact literal `"BukkitValues"`.
  - `GameRules.ADVANCE_TIME` is canonical (`GameRule.DO_DAYLIGHT_CYCLE` deprecated for removal).
  - `ClientboundSetTimePacket(long gameTime, long dayTime, boolean tickDayTime)` record + `CraftPlayer#setPlayerTime` confirms `day * 24000L + 6000L` with `world.setFullTime(0)`.
  - `SPIKE1_TIMELOCK: advanceTime=false, legacyDoDaylight=false, afterReset=0, afterSetTime=0, afterSetFullTime=0, cancelledSkips=2, SPIKE1_TIMELOCK_OK=true` (tests `1048581=0x100005`, `1310725=0x140005`, `8388607=0x7FFFFF`).
- **Light Propagation (`paperLightPropagation = "API_SET_BLOCK_DATA"`):**
  - Run 2 `latest.log` (`stdout.log`):
    - `SPIKE1_LIGHT_ON_T1: src(0)=15, d3(3)=12, src(8)=15, d3(11)=12, type0=LIGHT, type8=LIGHT`
    - `SPIKE1_LIGHT_OFF_T1: src(0)=0, d3(3)=0, src(8)=0, d3(11)=0, type0=AIR, type8=AIR`
    - `SPIKE1_LIGHT: LIGHT_API_RESULT_T2=12,0 (interior=12,0)`
    - `SPIKE1_LIGHT: LIGHT_API_RESULT=12,0 (interior=12,0)`
    - `SPIKE1_LIGHT: API_SET_BLOCK_DATA PASSED`
  - **Cold Run 1 Async Caveat:** On cold Run 1, `LIGHT_API_RESULT=12,12` was observed and NMS `runLightUpdates()` threw `UnsupportedOperationException("Ran automatically on a different thread!")` because Paper `1.21.11` runs async Moonrise/Starlight (`ThreadedLevelLightEngine`). **Archive caveat:** Run 1's `latest.log` was overwritten by Run 2.
- **Step-Sound Mute/Replay Map (`docs/step-sound-mute-map.json`):**
  - Validated against vanilla `1.21.11` `assets/minecraft/sounds.json` (ModrinthApp index `29.json`, object `12\123370fbb15bf1e85cf5038b3e8ca719ad391dfb`, `1,837` keys).
  - `totalBlocks = 1,166`, `nullEntries = 0`, `nmsBukkitMismatches = 0`.
  - **`109`** `block.*.step` events (replaces provisional `136` estimate in `PLAN.md` and `phase-0-feasibility-spikes.md`).
  - **`110`** distinct map values (`109` `block.*.step` + `minecraft:intentionally_empty` ×4: `bubble_column`, `cactus_flower`, `lava`, `water`).
  - Mute/replay set `{minecraft:block.wood.step, minecraft:block.copper.step}` covers **`210` wood + `80` copper = `290` blocks**; `entity.horse.step_wood` is excluded.
  - **`25`** non-muted wood/copper-family step events (replaces provisional `21`), adding 4 `1.21.11` events:
    - `minecraft:block.shelf.step` (`12` blocks)
    - `minecraft:block.bamboo_wood_hanging_sign.step` (`2` blocks)
    - `minecraft:block.cherry_wood_hanging_sign.step` (`2` blocks)
    - `minecraft:block.nether_wood_hanging_sign.step` (`4` blocks)
- **`NoteBlockCarrierGuard` (`noteBlockGuardVerified = true`):**
  - Initial Spike 1 result: `SPIKE1_NOTEBLOCK: testA(ok=true,inst=WITHER_SKELETON,cancelled=1,powered=false,triggered=1) testB(ok=true,inst=CREEPER,cancelled=0,powered=true,passed=2) testC(ok=true,inMapBeforeUnpower=true,inMapAfterUnpower=false,instAfterSkullRemove=BASS_DRUM,instAfterUpdate=BASS_DRUM,evictedByPlace=true,interactCancelled=true,evictedByInteract=true) SPIKE1_NOTEBLOCK_OK=true`.
  - Follow-up **PR #4 Strategy A `GuardProbePlugin` live event-bus run** on Paper `1.21.11-133` (all events dispatched through `Bukkit.getPluginManager().callEvent(...)`, exact 28-pair set `custom_head:1..24` + `wither_skeleton:1..4`, closing all 7 previously missing headless checks + unallocated `CREEPER:1` + `BlockBreakEvent` cleanup):
    ```text
    GUARD_PROBE_INIT: allocatedPairs=28
    GUARD_PROBE_TEST1_POWERED_TUNE_MONITOR: ok=true delivered=true,notCancelled=true,powered=false,seeded=true,noDoubleSound=true
    GUARD_PROBE_TEST2_EVENTBUS_PLAYER_PROXY: ok=true proxyNonNull=true,ignoreCancelledSkipped=true,playerClass=jdk.proxy2.$Proxy75
    GUARD_PROBE_TEST4_STALE_LATCH_RETUNE: ok=true firstEdge=1,evictedAt0=true,secondEdge=2
    GUARD_PROBE_TEST5_BELT_AND_SUSPENDERS_PHYSICS: ok=true cancelled=true,powered=false,clearedDelta=1
    GUARD_PROBE_TEST6_CHUNK_UNLOAD_CLEANUP: ok=true chunkARemoved=true,chunkBKept=true
    GUARD_PROBE_TEST7_SKULL_PLACE_ABOVE_POWERED: ok=true notCancelled=true,powered=false,seeded=true
    GUARD_PROBE_TEST8_UNALLOCATED_CREEPER_UNBLOCKED: ok=true cancelled1=false,cancelled2=false,powered=true
    GUARD_PROBE_TEST3_TUNE_AWAY_1TICK_SYNC: ok=true syncUnpowered=true,postNote=5,postPowered=true,keyEvicted=true,noSpuriousSound=true
    GUARD_PROBE_TEST9_BLOCK_BREAK_CLEANUP: ok=true removed=true
    GUARD_PROBE_SUMMARY: ALL_OK=true risingEdges=2 beltCleared=1 physicsCancelled=4 interactCalls=2 placeCalls=1 chunkUnloads=18
    ```
  - **Honesty caveat:** `PlayerInteractEvent`, `BlockPlaceEvent`, and `BlockBreakEvent` used a lightweight dynamic `java.lang.reflect.Proxy` implementing `org.bukkit.entity.Player` (`jdk.proxy2.$Proxy75`) on the live Paper `1.21.11-133` event bus, and vanilla's post-interact `note = (note + 1) % 25` advance was simulated directly after uncancelled `callEvent(...)` (since `callEvent` does not execute NMS `BlockBehaviour#useWithoutItem`). Live human right-click UX (and real client sound playback) remains queued in `PENDING_HUMAN_VISUAL_QA`.

---

## 3. Spike 2 — Iris `1.10.8+mc1.21.11` Bytecode Audit & Core-Profile Proof Packs

- **`javap -c -p` Bytecode Audit (`iris-fabric-1.10.8+mc1.21.11.jar`):**
  - `customTexture.<name> = textures/<file>.png` populates global `irisCustomTextures` across stages → locks `irisCustomTextureMode = "CUSTOM_TEXTURE_GLOBAL"`.
  - Property lines (`image.*`, `bufferObject.*`, `customTexture.*`) use **single-space splitting** — never emit double or trailing spaces.
  - `image.*` hard cap: `<= 16` images (`RED_INTEGER r32ui unsigned_int` parses case-insensitively).
  - `bufferObject.*` hard cap: index `<= 12` (`bufferObject.0 = 16384`; `EmitterBuffer` std430 size = `4112 B`).
  - `shadow.culling = reversed` maps to `ShadowCullState.SAFE_ZONE`.
  - `ProgramSet.locateDirectives()` scans `.fsh` sources **only** (keep `voxelDistance`/`shadowDistance` in `shadow.fsh` and `colortex0Format` in `final.fsh`).
  - `dimension.properties` `"*"` strictly selects the base folder (NOT a wildcard); unmapped dimensions fall back to root `/`.
  - `const ivec3 workGroups = ivec3(1, 1, 1);` overrides screen-sized dispatch for `begin.csh`/`shadowcomp.csh`.
  - `enableDebugOptions` verified in `net.irisshaders.iris.config.IrisConfig`.
- **Headless GLSL Validation (`node run/spike2/check-spike2.mjs`):**
  - Exit code: `0`
  - Result: `SPIKE2_CHECK_PASS: 24/24 shaders passed, 0 error(s), 0 warning(s), EmitterBuffer=4112B/16384B`
  - Both `#version 430 core` (Cinema) and `#version 410 core` (Compat: zero `.csh`, zero `bufferObject`, zero `image.`, zero `SSBO`/`CUSTOM_IMAGES`/`COMPUTE_SHADERS`, zero legacy `gl_*` tokens) verified clean with Glslang `11:16.7.0`.
- **Live-Test Caveats Carried to Phase 6:**
  - Inspect `patched_shaders/` (`enableDebugOptions=true`) for `SodiumTransformer.replaceMCEntity` (`in uint mc_Entity;` vs `in vec4 mc_Entity;` / `mc_Entity.x`).
  - Confirm `Iris.getCurrentDimension()` does not remap `theback:level0` (`enclosed_type.json`) to `OVERWORLD` or `END`.
  - Verify `R` shader reload ×3, `worldDay` bit decode HUD, seamless `8×8` `textureGrad` tiling, and `>= 60 FPS` shell grass in a live Iris `1.21.11` client.

---

## 4. Spike 3 — Upstream Normal Handedness & BetterModel `3.9.0` (Java `25.0.2`)

### 4.1 Upstream Normal-Map Y-Handedness (`node tools/check-normal-handedness.mjs`)

Exact midpoint normalization `midVal = maxVal / 2` (`127.5` for 8-bit, `32767.5` for 16-bit), Pearson correlation over interior pixels `(x ∈ [1..w-2], y ∈ [1..h-2])`, asserting `rX < 0` on every set:

```text
set             dims         hFmt        nFmt         samples          rX          rY  verdict           expected
-----------------------------------------------------------------------------------------------------------------------------
bricks          2048x2048    16b-Gray    16b-RGBA     4149254   -0.744492    0.761924  OPENGL_PLUS_Y     OPENGL_PLUS_Y
crate           1024x1024    8b-RGBA     8b-RGB        135990   -0.806705    0.036893  OPENGL_PLUS_Y     OPENGL_PLUS_Y
concrete        1024x1024    8b-RGBA     8b-RGBA       393048   -0.730841    0.753841  OPENGL_PLUS_Y     OPENGL_PLUS_Y
road            1024x1024    16b-Gray    16b-RGBA     1043682   -0.702573    0.715558  OPENGL_PLUS_Y     OPENGL_PLUS_Y
pavement        1024x1024    16b-Gray    16b-RGBA      246240   -0.909956    0.878503  OPENGL_PLUS_Y     OPENGL_PLUS_Y
floor_tiling    1024x1024    8b-RGBA     8b-RGBA       226372   -0.956782   -0.958572  DIRECTX_MINUS_Y   DIRECTX_MINUS_Y

UPSTREAM_NORMAL_HANDEDNESS=OPENGL_PLUS_Y (overrides: floor_tiling=DIRECTX_MINUS_Y)
```

- **Global Verdict:** `OPENGL_PLUS_Y` (5/6 sets match upstream `pbr.fsh`, which decodes `texture(Sampler1, zoomedUV) * 2.0 - 1.0` with no green inversion).
- **Per-Set Override (`floor_tiling`):** Genuine DirectX `-Y` normal map (`rX=-0.956782` proves height map is NOT inverted; `rY=-0.958572` with `0.2%+ / 99.8%-` prior check; flat `B=255`). Phase 1 `pack-pbr.mjs` must invert the `G` channel (`255 - g`) for `floor_tiling` only.
- **`crate` Note:** Weak overall `rY=+0.036893` caused by procedural wood grain present in the normal map but absent from the height map plus R–G groove coupling; restricting to strong vertical slopes (`|ny| >= 0.4`) yielded `rY=+0.8029` (`26+ / 5-`), confirming `OPENGL_PLUS_Y`.
- **`pavement` Note:** Non-unit normal vectors (`mean |N|=0.831`); Phase 1 `pack-pbr.mjs` should renormalize if needed.

### 4.2 BetterModel `3.9.0` on Paper `1.21.11-133` + Java `25.0.2`

- **Pinned Artifact:** `bettermodel-3.9.0-paper.jar` (Modrinth `4h8rX3rt` / `FdCNwdpK`, `3260022` bytes, SHA-256 `d562d9636364a42447060acfe44de8fab47b158f072fcce6b0a4c8da47b7bc92`).
- **Namespace & NMS Adapter:** `namespace: "theback_models"`, Paper adapter `V1_21_R7`.
- **Bone API (`javap`):** `RenderedBone` provides `addLocalRotModifier(Predicate<RenderedBone>, Function<Quaternionf, Quaternionf>)`, `addGlobalRotModifier(...)`, and `addPositionModifier(...)` (no `transition(...)` method on `Tracker`/`EntityTracker`).
- **Legacy Pack Support:** `PackOverlay` exposes only `PackOverlay.DEFAULT`; generated `build/pack.mcmeta` contains `pack_format: 75`, `supported_formats: [46, 97]`, `min_format: 46`, `max_format: 97` → locked `betterModelLegacySupport = "GENERATED_LEGACY_OVERLAY"`.
- **Headless Runtime Probe:**
  - `SPIKE3_BM_VERSION=3.9.0`, `SPIKE3_BM_MODELS={spike3_rig}`, `SPIKE3_BM_LIMBS={steve}`
  - `SPIKE3_TARGET_BONE=arm rotRegOk=true posRegOk=true`
  - `SPIKE3_MUTATION_AVG_MS=0.0136`, `SPIKE3_PAPER_AVG_TICK_TIME_MS=6.3191 (samples=79)`, `SPIKE3_CLEANUP_OK=true`, zero BetterModel/Java 25 errors.
  - **Headless Lazy Evaluation Caveat:** `SPIKE3_BONE_OK=false (rotEval=0 posEval=0)` because `BoneStateHandler` evaluates modifier lambdas lazily only when sending bone transforms to a connected viewer (`0` players online). Live animated bone verification with a connected player is queued in `PENDING_HUMAN_VISUAL_QA`.
- **`BetterModelLoader` GCS 403 Quirk:** `BetterModelLoader` hardcodes `https://maven-central.storage-download.googleapis.com/maven2`, which returned `403 Forbidden` directly in this environment (ignoring JVM proxy settings) for 6 `paper-library` dependencies. Phase 8's `provision-exporter-server.{ps1,sh}` must pre-seed them from `https://repo1.maven.org/maven2` (listed verbatim in [`tools/exporter-deps.json`](../tools/exporter-deps.json)):
  1. `io.github.toxicity188.gaml:gaml:1.0.0`
  2. `org.semver4j:semver4j:6.2.0`
  3. `io.github.toxicity188:java-mesh:0.0.2`
  4. `com.github.ben-manes.caffeine:caffeine:3.3.1`
  5. `io.github.toxicity188:playermodel:2.0.0`
  6. `io.github.toxicity188:modrinth-update-checker:1.1.0`

---

## 5. Pending Proof Screenshots

All 4 live-client screenshots are pending human GUI capture — see [`docs/screenshots/phase-0/README.md`](screenshots/phase-0/README.md):
- `docs/screenshots/phase-0/spike1-worldday-iris.png`
- `docs/screenshots/phase-0/spike2-voxel-ssbo-pbr.png`
- `docs/screenshots/phase-0/spike2-overworld-clean.png`
- `docs/screenshots/phase-0/spike3-bettermodel-multipack.png`
