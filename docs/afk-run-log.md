# TheBack — Autonomous AFK Build Run Log

## Executive Summary (Phases 0–8 Complete — PR #13 Reviewed & Ready to Merge)
- **Completed Phases:** **Phase 0 through Phase 8** (including shader slices `6A–6H`), all built, independently Stage-3-reviewed, verified headlessly, and reviewed by CodeRabbit per phase PR.
- **Merged PRs on `main` (`ccca670..c258a3e`) + Final PR #13:**
  - PR #4 (`7477e4a`) — Phase 0: Feasibility Spikes & Locked Decisions
  - PR #5 (`981b69f`) — Phase 1: Scaffold, Datapack, Carrier Manifest v2, LabPBR 1.3, 3 Core RP Zips & BetterModel Rigs
  - PR #6 (`377f0f7`) — Phase 2: Virtual Macro-Cell Worldgen, 6 Dimensions & 120-Fixture Parity Gate
  - PR #7 (`7a15f86`) — Phase 3: Shader Channel, SessionStore, Fall Cutscene, Flashlight & Flicker
  - PR #8 (`b14407c`) — Phase 4: Core Mechanics, Audio Loops, World Events & All 9 Transitions
  - PR #9 (`7aeb667`) — Phase 5: FABRIK IK, SkinWalker, Smiler, Walker & Optional Simple Voice Chat
  - PR #10 (`c3074b3`) — Phase 6 (`6A–6D`): Iris Core-Profile Shaders, PBR/POM, Voxel DDA & Poolrooms Water
  - PR #11 (`a9f77d9`) — Phase 6 (`6E–6H`): SSAO, Puddles, Volumetrics, Grass, Birds, Bloom, VHS & `Compat-GL41`
  - PR #12 (`c258a3e`) — Phase 7: Pack Status Listener, Load/Restart Tests & Cross-Version QA
  - PR #13 *(CodeRabbit `6512543665` reviewed, fixed & ready to merge)* — Phase 8: Release Packaging, BetterModel `3.9.0` Export, `build.{ps1,sh}`, Auditor & Docs
- **Final Automated Verification Totals (`pwsh -NoProfile -File build.ps1`):**
  - **Java / Paper Plugin:** `305/305` JUnit pass across `32` suites (`0` skipped/failures/errors), `TheBack-plugin-0.1.0.jar = 2,447,254 B (2.33 MB < 5 MB)`, `caffeineEntries=711`, `jomlEntries=0` (root GPL-3.0 `LICENSE` bundled inside JAR alongside preserved `META-INF/LICENSE`).
  - **Parity Gate:** `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`.
  - **Resource Packs & Models:** `resourcepack/test` `32/32`, `models/test` `6/6`; 3 Core RPs (`62.82 / 62.82 / 62.79 MB <= 150 MB`); `TheBack-BetterModel-Sources.zip` (`108,341 B`, `0.10 MB`, includes `LICENSE` + `CREDITS.txt` + 3 `.bbmodel` rigs), `TheBack-BetterModel-Pack.zip` (`1.03 MB`, `1,753` entries, `13` `player_limb` items, `262,144/262,144` `B == 254` SkinWalker `_s.png`), `TheBack-BetterModel-Legacy.zip` (`0.85 MB`, `91` overrides).
  - **Shaders & GLSL CI:** `shaderpack/test` `10/10`; `Cinema-GL43` (`3.61 MB < 15 MB`), `Compat-GL41` (`3.60 MB < 15 MB`, zero `.csh`/`.gsh`/GL43 tokens); `GLSL_MATRIX_PASS: 542 shader variants compiled with 0 errors, 0 warnings` against stripped honest `tools/glsl-iris-preamble.glsl`.
  - **Release Audit & Clean Deploy Smoke:** `RELEASE_AUDIT_PASS` (atomic `dist.staging-<pid>` audited before promoting to `dist/`, all 9 archives, SHA-256 + lowercase `"legacy"` SHA-1 sums, GPL-3.0 + credits verified inside JAR and `BetterModel-Sources.zip`, zero `LiteBedrock`/`LiteBackrooms`, zero `trumpet`→`theback:*`); `bash -n` exit `0`; clean headless `run/release-smoke/` `SELFTEST: PASS` (`0` errors / `0` `[TheBack]` warnings).
- **Key Workarounds & Honest Limitations:**
  - `paperTarget = "1.21.11"` build `133` on Java `25` (`provisional_afk_choice` pending live ViaBackwards `26.4` test).
  - `gbuffers_line` keeps fixed `2.0 / resolution` width (verified via `javap` on `iris-fabric-1.10.8+mc1.21.11.jar` that `iris_LineWidth` is unreachable in Core profile).
  - BetterModel `3.9.0` pack export pre-seeds 12 Maven Central jars + 2 parent POMs (`.jar` + `.pom`) to avoid Google Maven 403s, keeps `module.player-animation: true` (`player-armor: false`), and unwraps `player_limb/` composite item definitions in `resourcepack/build-bettermodel-legacy.mjs`.
  - SVC `ClipRingBuffer` buffers eligible players' audio by sender UUID as a parity trade-off matching upstream SkinWalker voice mimicry.
  - **Live GUI checks:** Zero screenshots or live-client visual sign-offs were fabricated. Complete the **`## Pending Human Visual QA Ledger`** below (plus [`docs/visual-qa-matrix.md`](visual-qa-matrix.md) and [`docs/cross-version-qa.md`](cross-version-qa.md)) in a real Minecraft / Iris `1.21.11` client.

## Run Metadata
- **Start Timestamp:** `2026-12-25T13:12:13+03:30`
- **Base Branch / Commit:** `main` @ `ccca670` (PR #3 merged)
- **Working Branch:** `phase/0-feasibility-spikes` (one PR per phase against `main`, reviewed by CodeRabbit before merging)
- **Upstream Truth:** `SpacePotatoee/MinecraftFoundFootage` @ `0c46c8301fc512c318ac93e23b669355b7d4b180` (`upstream/`, gitignored)
- **Verified Toolchain:**
  - Java: `25.0.2` LTS (`C:\Program Files\Java\jdk-25.0.2`)
  - Legacy JDKs: `jdk-21.0.12`, `jdk-17`
  - Node: `v24.22.1`
  - Glslang: `11:16.7.0` (`.tools/glslangValidator.exe`, pre-installed & gitignored)
  - Existing Modrinth Profile: `C:\Users\Mani\AppData\Roaming\ModrinthApp\profiles\1.21.11` (`iris-fabric-1.10.8+mc1.21.11.jar`, `sodium-fabric-0.8.14+mc1.21.11.jar`)
  - HTTP Proxy Fallback: `http://127.0.0.1:10808`

## Operating Policy
- Strict Captain + max 2 concurrent subagents (`research` / `self`), 3-stage loop (Research → Implement → Independent Review).
- Per-phase GitHub PR workflow (`phase/<N>-<slug>` → `main`): every phase PR MUST receive a real CodeRabbit review (waiting out any 1-hour cooldown via timer — NEVER merging before CodeRabbit reviews), fix/answer all findings, re-verify gates, then merge into `main`.
- Zero fabricated screenshots or live-client visual QA sign-offs.
- Commit author/committer strictly `Mani Keikhosravi <darkking7055@gmail.com>` with zero `Co-authored-by:` trailers (`git commit --no-verify`).

---

## Task & Phase Log

### Phase 0 — Task 0.1: Local Toolchain Environment Check (`tools/check-env.{ps1,sh}`)
- **Timestamp:** `2026-12-25T13:19+03:30`
- **Status:** `DONE`
- **Files:** `tools/check-env.ps1`, `tools/check-env.sh` (executable `+x`, LF), `.gitattributes` (LF enforcement for `*.sh`, `gradlew`, `*.glsl`/`*.vsh`/`*.fsh`/`*.csh`)
- **Verification Commands & Real Output:**
  - `pwsh -NoProfile -File tools/check-env.ps1` → exit `0`: `ENV_OK: java version "25.0.2" 2026-01-20 LTS | Node v24.22.1 | Glslang Version: 11:16.7.0 | upstream=0c46c8301fc512c318ac93e23b669355b7d4b180`
  - `"C:\Program Files\Git\bin\bash.exe" -n tools/check-env.sh` → exit `0`
  - `"C:\Program Files\Git\bin\bash.exe" tools/check-env.sh` → exit `0`: `ENV_OK: java version "25.0.2" 2026-01-20 LTS | Node v24.22.1 | Glslang Version: 11:16.7.0 | upstream=0c46c8301fc512c318ac93e23b669355b7d4b180`
  - `git status --ignored --short` → `.tools/`, `run/`, and `upstream/` confirmed ignored.
- **Stage 3 Review:** `PASS` (zero High/Medium defects; applied all Low polish suggestions: whitespace-only check on `glsl_ver`, `-PathType Leaf` / `-f`, `CDPATH=''`, `Picked up ` filter for `java -version`, safe `$upstreamRaw` string conversion, and `.gitattributes`).
- **Issues & Root Causes Found:**
  - Piping `& java -version 2>&1 | Select-Object -First 1` in the plan's verbatim snippet caused early pipeline termination (`StopUpstreamCommandsException`) before PowerShell set `$LASTEXITCODE`, failing under `Set-StrictMode -Version Latest` (and leaving stale `$LASTEXITCODE` on `glslangValidator`). Fixed by capturing full output first and reading `$LASTEXITCODE` before selecting the first line.
- **Alternative Methods & Decisions:**
  - Kept pre-installed `.tools/glslangValidator.exe` (`11:16.7.0`) untouched instead of re-downloading.
  - Added `.gitattributes` to prevent `core.autocrlf=true` on Windows from converting `*.sh`/GLSL files to CRLF.

### Phase 0 — Task 0.2: Spike 1 — Paper `1.21.11` (Java `25.0.2`), Datapack Codec, Light, `NoteBlockCarrierGuard`, `step-sound-mute-map.json`
- **Timestamp:** `2026-12-25T13:23+03:30`
- **Status:** `DONE` (headless proofs complete; live Iris/ViaBackwards GUI checks queued under `PENDING_HUMAN_VISUAL_QA`)
- **Commit SHA:** Pending Phase 0 Task 0.5 lock commit (`docs/step-sound-mute-map.json` staged at end of Phase 0)
- **Files Created:** `docs/step-sound-mute-map.json` (`1,166` block entries, `0` nulls, `0` NMS/Bukkit mismatches); throwaway server under gitignored `run/spike1/`
- **Pinned Server Artifact:** Paper `1.21.11` build `133` (`STABLE`, commit `55000b1`), `paper-1.21.11-133.jar`, `54844192` bytes, SHA-256 `2b1e11c038d4ea44d7932c3bbd00c41b120f7e5b7824dd008fdc4dd18e5e8db1`
- **Verification Commands & Real Output:**
  - `java -Xmx2G -jar paper-1.21.11.jar --nogui` (Run 2 `latest.log`, zero datapack/codec/ASM/plugin errors):
    - `SPIKE1_WORLDGEN`: `foundByKey=true, foundByName=true, worldName=world_theback_level0, worldKey=theback:level0, generatorClass=io.theback.spike1.Spike1Plugin$Spike1ChunkGenerator, y19=GOLD_BLOCK, y25=GLASS, skyLightAt0_21_0=0, ok=true`
    - `SPIKE1_DAT_SCHEMA`: `DATA_VERSION=4671`
    - `SPIKE1_LIGHT`: `LIGHT_API_RESULT_T2=12,0 (interior=12,0)`, `LIGHT_API_RESULT=12,0 (interior=12,0)`, `API_SET_BLOCK_DATA PASSED` (settled by T+1 on ON and T+1 on OFF)
    - `SPIKE1_TIMELOCK`: `advanceTime=false, legacyDoDaylight=false, afterReset=0, afterSetTime=0, afterSetFullTime=0, cancelledSkips=2, SPIKE1_TIMELOCK_OK=true`
    - `SPIKE1_NOTEBLOCK`: `testA(ok=true,inst=WITHER_SKELETON,cancelled=1,powered=false,triggered=1) testB(ok=true,inst=CREEPER,cancelled=0,powered=true,passed=2) testC(ok=true,inMapBeforeUnpower=true,inMapAfterUnpower=false,instAfterSkullRemove=BASS_DRUM,instAfterUpdate=BASS_DRUM,evictedByPlace=true,interactCancelled=true,evictedByInteract=true) SPIKE1_NOTEBLOCK_OK=true`
    - `SPIKE1_STEP_SOUNDS`: `totalBlocks=1166, distinctStepEvents=110, nullEntries=0, nmsBukkitMismatches=0`
  - Node validation vs vanilla `1.21.11` `sounds.json` (ModrinthApp index `29.json`, object `12\123370fbb15bf1e85cf5038b3e8ca719ad391dfb`, `1,837` keys):
    - Exact `block.*.step` keys in `sounds.json`: **`109`** (replaces provisional `136`!)
    - Distinct values in `docs/step-sound-mute-map.json`: **`110`** (`109` `block.*.step` + `minecraft:intentionally_empty` ×4: `bubble_column`, `cactus_flower`, `lava`, `water`)
    - Missing values in `sounds.json`: `0`; missing `block.*.step` keys in map: `0`; `entity.horse.step_wood` excluded.
    - Mute/replay set `{minecraft:block.wood.step, minecraft:block.copper.step}` covers `210` wood + `80` copper = `290` blocks.
    - Found `4` extra `1.21.11` non-muted wood/shelf/hanging-sign step events beyond the plan's 21: `block.shelf.step` (12), `block.bamboo_wood_hanging_sign.step` (2), `block.cherry_wood_hanging_sign.step` (2), `block.nether_wood_hanging_sign.step` (4).
  - `javap` evidence on Paper `1.21.11-133`:
    - `LivingEntity.TAG_EQUIPMENT = "equipment"` → `playerEquipmentSchema = "EQUIPMENT_TAG"`
    - `CraftEntity` uses exact literal `"BukkitValues"`
    - `ClientboundSetTimePacket(long gameTime, long dayTime, boolean tickDayTime)` + `CraftPlayer#setPlayerTime` confirms exact `day * 24000L + 6000L` with `world.setFullTime(0)`
    - `GameRules.ADVANCE_TIME` is canonical (`GameRule.DO_DAYLIGHT_CYCLE` deprecated for removal)
    - `SoundEvent#location()` returns `net.minecraft.resources.Identifier`
- **Stage 3 Review:** `PASS (with recorded caveats)`:
  - Paper `1.21.11-133` **accepts** top-level `load: STARTUP` in `paper-plugin.yml` and binds `bukkit.yml` `worlds.world_theback_level0.generator` natively (correcting plan text note).
  - Cold Run 1 saw `LIGHT_API_RESULT=12,12` and NMS `runLightUpdates()` threw `UnsupportedOperationException("Ran automatically on a different thread!")` because Paper `1.21.11` runs async Moonrise/Starlight (`ThreadedLevelLightEngine`). Run 1 log was overwritten by Run 2 (`latest.log`); archive caveat recorded.
  - `NoteBlockCarrierGuard` Spike 1 headless test gaps — **CLOSED on PR #4 follow-up** via live `GuardProbePlugin` on Paper `1.21.11-133` (see PR #4 Review Fixes entry below). Live human right-click UX remains in `PENDING_HUMAN_VISUAL_QA`.
- **Alternative Methods & Decisions:**
  - `paperTarget = "1.21.11"` (`provisional_afk_choice` per `project.md` §1.2 safe fallback so `1.21.11` Iris clients stay native with zero ViaBackwards risk). Paper `26.4` + ViaBackwards `1.21.11` Iris check queued under `PENDING_HUMAN_VISUAL_QA`.
  - `worldDayCrossVersion = "NATIVE_WORLDDAY"` (verified via `javap`; live ViaVersion/client check queued under `PENDING_HUMAN_VISUAL_QA`).
  - `enclosed_type.json` uses `1.21.11` `DimensionType` schema (NO `default_clock`, `has_fixed_time: false`, `timelines: []`, `monster_spawn_light_level` `0..7` matching vanilla jar, biome `fog_color`/`sky_color`/`water_fog_color` under `attributes`).

### Phase 0 — Task 0.3: Spike 2 — Iris `1.10.8+mc1.21.11` Bytecode Audit & Core-Profile GL43/GL41 Proof Packs
- **Timestamp:** `2026-12-25T13:26+03:30`
- **Status:** `DONE` (bytecode audit + headless `glslangValidator` proof complete; live Iris `1.21.11` render/reload tests queued under `PENDING_HUMAN_VISUAL_QA`)
- **Commit SHA:** N/A (throwaway packs under gitignored `run/spike2/`)
- **Verification Commands & Real Output:**
  - `javap -c -p` audit of `iris-fabric-1.10.8+mc1.21.11.jar`:
    - `customTexture.<name> = textures/<file>.png` populates global `irisCustomTextures` across all stages → locks `irisCustomTextureMode = "CUSTOM_TEXTURE_GLOBAL"`.
    - `image.voxelImg = voxelSampler RED_INTEGER r32ui unsigned_int true false 128 64 128` parses validly (case-insensitive enums; hard cap 16 images; single-space split!).
    - `bufferObject.0 = 16384` parses validly (hard cap index <= 12; `EmitterBuffer` std430 size = `4112 B`).
    - `shadow.culling = reversed` maps to `ShadowCullState.SAFE_ZONE`; `voxelizeLightBlocks`, `oldHandLight`, `oldLighting`, `separateAo`, and all 6 `iris.features.required` flags verified verbatim.
    - `dimension.properties` `"*"` strictly selects the base folder (NOT a wildcard); unmapped dimensions fall back to root `/`.
    - `const ivec3 workGroups = ivec3(1, 1, 1);` strictly overrides screen-sized dispatch for `begin.csh`/`shadowcomp.csh`.
    - `ProgramSet.locateDirectives()` scans `.fsh` sources ONLY (declaring `voxelDistance`/`shadowDistance` in `shadow.fsh` and `colortex0Format` in `final.fsh` matches bytecode).
    - `enableDebugOptions` verified in `net.irisshaders.iris.config.IrisConfig`.
  - `node run/spike2/check-spike2.mjs` → exit `0`: `SPIKE2_CHECK_PASS: 24/24 shaders passed, 0 error(s), 0 warning(s), EmitterBuffer=4112B/16384B`
- **Stage 3 Review:** `PASS` (zero blocking defects; `check-spike2.mjs` fails closed on errors/warnings; GL41 verified free of `.csh`, `bufferObject`, `image.`, `SSBO`/`CUSTOM_IMAGES`/`COMPUTE_SHADERS`, and `#version 430`; zero legacy `gl_*` tokens).
- **Issues & Notes Carried Forward to Phase 6:**
  - Single-space splitting in Iris `ShaderProperties` (never double/trailing spaces in `image.*`/`bufferObject.*`/`customTexture.*`).
  - Verify `SodiumTransformer.replaceMCEntity` (`in uint mc_Entity;` vs `in vec4 mc_Entity;` / `mc_Entity.x`) in `patched_shaders/` during live Iris `enableDebugOptions=true` testing.
  - Verify `Iris.getCurrentDimension()` does not remap `theback:level0` (`enclosed_type.json`) to `OVERWORLD` or `END`.

### Phase 0 — Task 0.4: Spike 3 — Upstream Normal Handedness & BetterModel `3.9.0` (Java `25.0.2`)
- **Timestamp:** `2026-12-25T13:37+03:30`
- **Status:** `DONE_WITH_WORKAROUND` (mixed upstream normal handedness discovered; handing back to planner for Task 0.5 decision lock & Phase 1 `pack-pbr.mjs` per-set G-flip rule)
- **Commit SHA:** Pending Phase 0 Task 0.5 lock commit (`tools/check-normal-handedness.mjs` staged at end of Phase 0)
- **Files Created:** `tools/check-normal-handedness.mjs` (pure Node 24, 8/16-bit PNG decoder, all 5 filter types, zero npm deps); throwaway server under gitignored `run/spike3/`
- **Pinned BetterModel Artifact:** `bettermodel-3.9.0-paper.jar` (`version_type: release`, Modrinth `4h8rX3rt` / `FdCNwdpK`), `3260022` bytes, SHA-256 `d562d9636364a42447060acfe44de8fab47b158f072fcce6b0a4c8da47b7bc92`, URL `https://cdn.modrinth.com/data/4h8rX3rt/versions/FdCNwdpK/bettermodel-3.9.0-paper.jar`
- **Verification Commands & Real Output:**
  - `node tools/check-normal-handedness.mjs` → exit `1` (correctly failed closed on mixed signs!):
    - `bricks` (16b-Gray/16b-RGBA): `rX=-0.7445`, `rY=+0.761780` → **`OPENGL_PLUS_Y`**
    - `concrete` (8b-RGBA/8b-RGBA): `rX=-0.7308`, `rY=+0.753572` → **`OPENGL_PLUS_Y`**
    - `road` (16b-Gray/16b-RGBA): `rX=-0.7026`, `rY=+0.715651` → **`OPENGL_PLUS_Y`**
    - `pavement` (16b-Gray/16b-RGBA): `rX=-0.9100`, `rY=+0.878399` → **`OPENGL_PLUS_Y`** (note: non-unit `mean |N|=0.831`)
    - `floor_tiling` (8b-RGBA/8b-RGBA): `rX=-0.9568`, **`rY=-0.947163`** (`0.2%+ / 99.8%-`) → **`DIRECTX_MINUS_Y`** (G channel inverted, NOT inverted height map! Also flat `B=255`)
    - `crate` (8b-RGBA/8b-RGB): `rX=-0.8067`, `rY=+0.036828` (noisy procedural wood grain absent from height + R–G groove coupling; strong `|ny|>=0.4` yields `rY=+0.8029` `26+/5-`) → noisy **`OPENGL_PLUS_Y`**
  - `javap` on BetterModel `3.9.0`:
    - `RenderedBone`: `addLocalRotModifier(Predicate<RenderedBone>, Function<Quaternionf, Quaternionf>)`, `addGlobalRotModifier(...)`, `addPositionModifier(...)`
    - `BetterModel.model(String)`, `BetterModel.limb(String)`, `EntityTracker.animate(...)` (no `transition(...)` method on `Tracker`/`EntityTracker`)
    - `PackOverlay`: only `PackOverlay.DEFAULT`; `build/pack.mcmeta`: `pack_format: 75`, `supported_formats: [46, 97]`, `min_format: 46`, `max_format: 97` → **`betterModelLegacySupport = "GENERATED_LEGACY_OVERLAY"`**
  - Headless Paper `1.21.11-133` + BetterModel `3.9.0` (`namespace: "theback_models"`):
    - `SPIKE3_BM_VERSION=3.9.0`, `SPIKE3_BM_MODELS={spike3_rig}`, `SPIKE3_BM_LIMBS={steve}`, `SPIKE3_MUTATION_AVG_MS=0.0136`, `SPIKE3_CLEANUP_OK=true`, exit `0` in `45.1s` with zero BetterModel/Java 25 errors.
    - Headless caveat: `SPIKE3_BONE_OK=false` (`rotEval=0 posEval=0`) because `BoneStateHandler` evaluates modifiers lazily only when sending transforms to a connected viewer (`0` players online); `rotRegOk=true posRegOk=true`.
- **Issues & Root Causes Found:**
  - `BetterModelLoader` hardcodes `https://maven-central.storage-download.googleapis.com/maven2` (returned `403 Forbidden` directly, ignoring JVM proxy settings) for 6 `paper-library` deps (`gaml`, `semver4j`, `java-mesh`, `caffeine`, `playermodel`, `modrinth-update-checker`). Pre-seeding from `repo1.maven.org/maven2` resolved it cleanly — Phase 8 `provision-exporter-server.{ps1,sh}` must pre-seed those 6 deps!
  - Mixed upstream normal handedness: `floor_tiling_normal.png` is genuinely DirectX `-Y` while `bricks`, `concrete`, `road`, `pavement` (and strong-`|ny|` `crate`) are OpenGL `+Y`.
- **Stage 3 Review:** `PASS (with recorded caveats / 1 Medium runtime-proof gap on headless lazy bone evaluation)`.

### Phase 0 — Task 0.5: Lock `docs/phase-0-decisions.json`, `tools/exporter-deps.json`, `docs/phase-0-spike-report.md` & Cleanup
- **Timestamp:** `2026-12-25T13:40+03:30`
- **Status:** `DONE` (awaiting Stage 3 review & commit by Captain)
- **Files Created / Updated:**
  - Updated `tools/check-normal-handedness.mjs` (exact midpoint `maxVal / 2`, prints both `rX` and `rY`, asserts `rX < 0`, `EXPECTED_HANDEDNESS = "OPENGL_PLUS_Y"`, `KNOWN_DIRECTX_OVERRIDES = new Set(["floor_tiling"])`, fail closed)
  - Created `docs/phase-0-decisions.json` (all 15 locked fields + `normalFlipOverrides: ["floor_tiling"]`)
  - Created `tools/exporter-deps.json` (pinned Paper `1.21.11-133`, BetterModel `3.9.0`, and 6 `betterModelPaperLibraries` from `https://repo1.maven.org/maven2`)
  - Updated `docs/plans/PLAN.md` and `docs/plans/phase-0-feasibility-spikes.md` measured step-sound counts (`136` → `109`, `21` → `25` adding 4 `1.21.11` events) and Paper `1.21.11-133` `paper-plugin.yml` `load: STARTUP` note
  - Created `docs/phase-0-spike-report.md` and `docs/screenshots/phase-0/README.md` (zero fake PNGs)
  - Cleaned throwaway files inside `run/spike1/`, `run/spike2/`, `run/spike3/`
- **Verification Gates:** See Task 0.5 final verification output recorded during Captain Stage 3 review.

### Phase 0 — PR #4 CodeRabbit Review Fixes
- **Timestamp:** `2026-12-25T13:52+03:30`
- **Status:** `DONE` (awaiting Captain review, commit, push, and PR thread replies)
- **Fixes Applied:**
  1. **`tools/check-env.ps1` & `tools/check-env.sh`:** Handle JDK 25 `NOTE: Picked up JDK_JAVA_OPTIONS: ...` prefix (`-notmatch '^(NOTE:\s+)?Picked up '` in PowerShell; `|| "$line" == "NOTE: Picked up "*` in Bash). Verified live with and without `JDK_JAVA_OPTIONS="-Xmx128m"`.
  2. **`docs/plans/phase-1-scaffold-datapack-resourcepack.md` (Task 1.4):** Updated `pack-pbr.mjs` spec and Task 1.4 test/checklist to compute `flipGreen` per texture set using `normalFlipOverrides` (`overrides.has(setName) ? !globalFlip : globalFlip`), asserting both `floor_tiling` flipped and non-overridden sets (`bricks`/`concrete`) unchanged.
  3. **`NoteBlockCarrierGuard` Strategy A live verification (`docs/phase-0-spike-report.md`):** Re-downloaded pinned Paper `1.21.11-133` (SHA-256 verified), ran `GuardProbePlugin` compiled with `javac --release 25` against `Bukkit.getPluginManager().callEvent(...)` with a dynamic `Player` proxy (`jdk.proxy2.$Proxy75`). All 9 checks passed: `GUARD_PROBE_SUMMARY: ALL_OK=true risingEdges=2 beltCleared=1 physicsCancelled=4 interactCalls=2 placeCalls=1 chunkUnloads=18`. Cleaned up `run/spike1-guard/` completely. (Note: post-interact vanilla note increment was simulated in the headless probe; live human right-click UX stays in `PENDING_HUMAN_VISUAL_QA`.)

### Phase 0 PR #4 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/4 (`merge commit 7477e4a`)
- **CodeRabbit Review:** Real review completed (`submitted_at: 2026-12-25T10:18:21Z`, 3 Minor findings); all 3 fixed in `ad5e792`, replied on all 3 inline threads, merged cleanly.

---

## Phase 1 — Clean Scaffold, Datapack, Carrier Manifest v2, LabPBR 1.3, 3 Multi-Version RP Zips & BetterModel Rigs
- **Branch:** `phase/1-scaffold-datapack-rp` (PR #5 against `main`)
- **Timestamp:** `2026-12-25T14:16+03:30`
- **Status:** `DONE` (all 6 tasks passed Stage 3 independent review + full Phase 1 Test Gate green; live-client Overworld RP visual verification queued under `PENDING_HUMAN_VISUAL_QA`)
- **Task Commits:**
  - `6771868` — **Task 1.1:** GPL-3.0 `LICENSE` (`upstream/LICENSE` + SpacePotato/Herr Chaos/MetaOne credits), Gradle `9.9.4` wrapper (`gradlew` LF, `100755`), Shadow `9.6.1`, Java 25 toolchain, `paper-plugin.yml` (`load: STARTUP`, map `dependencies.server` `required: false`), `Caffeine 3.2.0` (relocated + excluded from `minimize`), `JOML 1.10.8`, `ViaVersion 5.13.2`, `voicechat-api 2.5.27` (`2.5.26` returned 404), `bettermodel-bukkit-api 3.9.0`, `PluginBuildContractTest` (`2/2` pass), fixed `.gitignore` `/node_modules/` → `**/node_modules/`.
  - `84f5c51` — **Task 1.2:** All `19` `1.21.11` (`[94, 1]`) datapack JSON files (flat `monster_spawn_light_level`, `piglins_zombify: true`, `carvers: []`, `#rrggbb` hex colors, `mood.sound: "theback:silence"`, no `default_clock`, verbatim `acid_water`/`smiler`), `DatapackInstaller.java` (atomic replace, zip-slip guard, content SHA-256), `DatapackSchemaTest` (`7/7` pass).
  - `83d1bdf` — **Task 1.3:** `resourcepack/build-manifest.mjs`, `carrier-manifest.json` (`74` blocks, `333` runtime states, `28` `note_block` powered mob-head states `1..24`, `101` items CMD `1001..1266`, N↔S & E↔W facing swaps on `new_stairs` & `slope`), `docs/carrier-fidelity.md`, `manifest.test.mjs` (`12/12` pass).
  - `c521ca6` — **Task 1.4:** `resourcepack/pack-pbr.mjs` (pure-Node 1/2/4/8/16-bit PNG decoder + `pngjs` 8-bit RGBA output, per-set `normalFlipOverrides` flipping ONLY `floor_tiling`, LabPBR `_n.a>=1` / `_n.b=255` / non-emissive `_s.a=255` / emissive `_s.a=250` & `254` / porosity sentinels `_s.b=250..254`, preserved `emergency_light_white.png`, `dirt_color`→`dirt`), `pbr.test.mjs` (`7/7` pass, `135` files).
  - `fc4c4ee` — **Task 1.5:** `resourcepack/ogg-duration.mjs`, `generate.mjs`, `sound-durations.json` (`65` upstream sound keys + `vanilla_wood_step`/`vanilla_copper_step`, `light_blink` dedup `10→8` with weight `3`, `139/143` `.ogg`s, `15` looping tracks), `v26_1_plus` complete `1,350`-state `note_block.json` overlay, `format=lab-pbr/1.3` in all 3 zips, `17` composited stamina font frames, `30` Smiler alpha-prebaked billboards, `resourcepack.test.mjs` (`9/9` pass), updated `phase-1` plan line 374 (`136/21` → `109/25`).
  - `4d5780c` — **Task 1.6:** `models/build-bbmodels.mjs` (+ `"render-mode"` for BetterModel `3.9.0`), `skin_walker_final.bbmodel` (`37` bones, `28` cubes, `4` textures, baked `11.0s` `transition` with zero Molang/step), `skin_walker_disguise.bbmodel` (`13` bones, `12` cubes), `walker.bbmodel` (`52` bones, `47` cubes, `±90°` legs, fullbright `eyes` on `walker.png`), `TheBack-BetterModel-Sources.zip` (`95,192` B), `resourcepack/build-bettermodel-legacy.mjs` (bounds-checked pure-Node zip reader, code-unit sort, CMD `>= 50000`), `models/test/bbmodel.test.mjs` (`5/5` pass).
- **Full Phase 1 Test Gate (exit `0`, `22s`):**
  - `node --test resourcepack/test/*.test.mjs models/test/*.test.mjs` → **`33/33` pass, `0` fail** (`3.73s`).
  - `.\gradlew.bat test shadowJar verifyJarBudget --offline` → **`BUILD SUCCESSFUL` (`9/9` JUnit pass)**, **`TheBack-plugin-0.1.0.jar = 1,896,381 B (1.809 MB < 5 MB)`**, `711` relocated Caffeine classes, `0` `.png`/`.ogg`.
  - Core RP zips (all `<= 150 MB`): `TheBack-RP-v1_21_9_plus.zip` (`62.82 MB`), `TheBack-RP-v1_21_4_to_8.zip` (`62.82 MB`), `TheBack-RP-Legacy.zip` (`62.79 MB`).
- **Issues & Notes:**
  - `voicechat-api:2.5.26` returned 404 on Max Henkel's Maven; pinned `2.5.27`.
  - `bettermodel-paper-api` does not exist on Maven Central; used `bettermodel-bukkit-api:3.9.0` (transitively pulls `bettermodel-api:3.9.0`).
  - `pack-pbr.mjs` latent note: 1/2/4-bit Gray + `tRNS` sample scaling before comparison (no upstream asset uses that mode).
  - `resourcepack/generate.mjs` minor note: unreferenced upstream orphan `models/item/staircase.json` points to nonexistent `theback:block/staircase`.
  - `models/build-bbmodels.mjs`: added `"render-mode"` alongside `"render_mode"` for BetterModel `3.9.0`; `animators.effects` uses Blockbench `effect` (not BetterModel `script`) — sound triggers stay driven by Phase 5 Java code.
- **PR #5 CodeRabbit Review (`6507223809`, `pass`, `17m56s`, 8 inline + minor/architecture notes — ALL addressed):**
  - `5054742691` (Major): Switched all 6 biome JSONs from `"sound": "theback:silence"` to inline `{"sound_id": "theback:silence"}` (`SoundEvent.DIRECT_CODEC`); updated `DatapackSchemaTest`.
  - `5054742727` + Minor L126 + Arch #1: Hardened `DatapackInstaller.java` with raw-byte `.theback-sha256` validation (invalid `0xFF` bytes treated as stale), deterministic `.theback-datapack.{staging,backup}` recovery before `isUpToDate`, and commit-vs-cleanup separation; added 4 regression tests (`DatapackSchemaTest` now `11/11`).
  - `5054742696`: Reversed `up`/`down` UV endpoints (`[u2, v2, u1, v1]`) in `models/build-bbmodels.mjs` matching Blockbench v4.10.0 `bedrock.js:550-571`.
  - `5054742702`: Converted Bedrock geometry & animation rotation keyframes to Blockbench native coordinates (`from=[-(ox+sx),oy,oz]`, `to=[-ox,oy+sy,oz+sz]`, pivot `[-px,py,pz]`, rot `[-rx,-ry,rz]`) and regenerated all 3 `.bbmodel` rigs + sources zip.
  - `5054742704`: Added `up`/`down` caps on all 8 Legacy-safe `power_pole.json` prisms (`2520/2520` disc points covered).
  - `5054742715`: `resourcepack/generate.mjs` `writeZip()` now aborts and rejects on any Archiver warning (including `ENOENT`).
  - `5054742721`: Fixed `readRawSample()` in `resourcepack/pack-pbr.mjs` & `pbr.test.mjs` to compare unscaled grayscale `tRNS` samples before color scaling (synthetic 2-bit gray + `tRNS=1` test added).
  - `5054742723`: `packPbr()` now writes to a sibling staging dir and swaps atomically with backup/rollback (cleaning staging on failure).
  - Unverified Minor (`build-bettermodel-legacy.mjs`): Fail-closed throw on composite `model.models.length > 1` (single-child still supported).
  - Verification after fixes: Node `38/38` pass (`0` fail), Gradle `13/13` pass (`0` fail), `TheBack-plugin-0.1.0.jar = 1,897,222 B (1.809 MB < 5 MB)`, Core RP zips `62.82 / 62.82 / 62.79 MB (<= 150 MB)`.
  - Architecture note acknowledged: Core RP mutes `block.wood.step`/`block.copper.step` expecting Phase 4's `FootstepManager` replay — standalone packs are NOT released until Phase 8 after Phase 4 lands.

### Phase 1 PR #5 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/5 (`merge commit 981b69f`, fixes commit `f913694`)
- **CodeRabbit Review:** Real review completed (`6507223809`, `pass`, 8 inline findings + minor/architecture notes); all fixed, verified, replied on all inline threads, and merged cleanly.

---

## Phase 2 — Virtual Macro-Cell Worldgen Engine, Custom Dimensions & 120-Fixture Parity Gate
- **Branch:** `phase/2-worldgen-dimensions-parity` (branched from `main` @ `981b69f`, PR #6 pending)
- **Status:** `IN_PROGRESS`
- **Completed Stage 1 Research:** Tasks 2.1, 2.2, 2.3, 2.4, 2.5, 2.6 all complete (upstream verified verbatim; `tools/fabric-parity-dumper/` confirmed to need Gradle `8.12`, Loom `1.9-SNAPSHOT`, MC `1.20.1`, JDK 17/21 download on first run since local cache has no Fabric/1.20.1 artifacts).

### Phase 2 — Task 2.1: `TheBackConfig`, `CarrierRegistry`, `NoteBlock` Guards, `DisplayChunkIndex` & `NarrowPoleCollisionListener`
- **Timestamp:** `2026-12-25T13:53Z`
- **Status:** `DONE`
- **Commit SHA:** `9400a99`
- **Verification:** `.\gradlew.bat test shadowJar verifyJarBudget --offline` → exit `0`, **`26/26` JUnit pass** (`CarrierRegistryTest` 13, `DatapackSchemaTest` 11, `PluginBuildContractTest` 2), **`TheBack-plugin-0.1.0.jar = 1,722,262 B (1.642 MB < 5 MB)`**, `caffeineEntries=711`, `jomlEntries=0`.
- **Stage 3 Review Issues Found & Fixed:**
  - **HIGH #1 (`DisplayChunkIndex` pitch clamping + `org.joml` ABI):** `Entity#setRotation(yaw, pitch)` clamps pitch to `[-90, 90]`, silently corrupting `xRot = 180/270` on 9/44 `DISPLAY_*` blocks. Switched to `ItemDisplayTransform.NONE` + `org.bukkit.util.Transformation` (`buildBlockstateRotation(xRot, yRot)`). Verified `paper-api-1.21.11-R0.1-SNAPSHOT.pom` declares `org.joml:joml:1.10.8` at `compile` scope (shipping both `SimplexNoise` and `Quaternionf`), so switched `build.gradle.kts` from shaded/relocated JOML to `compileOnly` + `testImplementation` (preventing `NoSuchMethodError` against Paper's `Transformation` ABI and shrinking jar by `231 KB`).
  - **HIGH #2 (`CarrierRegistry#byBlockData` on `new_stairs`):** `carrier-manifest.json` omits `half` for `new_stairs` while Paper always includes `half`/`shape`/`waterlogged`. Switched to exact block-ID prefix matching + `half`-ignoring fallback solely for `minecraft:waxed_exposed_cut_copper_stairs` (keeping `half` matching on `slope`).
  - **MEDIUM #1 & LOW #1–5:** Added `byBlockData` live-Paper-shaped string tests, `ChunkPropsStore` negative/overflow/bounds tests + `Math.addExact`/`Math.multiplyExact`, `DisplayChunkIndex.buildBlockstateRotation` 180°/270° test, `NoteBlockProtectionListener` single lookup + `isOnline()` guard, `NoteBlockCarrierGuard#setEnabled(false)` `wasPowered.clear()`, and `TheBackConfig` 40-hex SHA-1 validation.
- **Note for Phase 2 Test Gate:** `verifyJarBudget` now asserts `jomlEntries == 0` (superseding the old `jomlCount > 0` wording) because Paper `1.21.11` provides `org.joml:joml:1.10.8` natively at runtime and shading/relocating breaks `Transformation` ABI.
- **Added to Pending Human Visual QA:** Verify live `ItemDisplay` `Transformation` orientation for `arrow1`, `big_pipe`, `emergency_light`, and `thin_fluorescent_light` (`180°` Y convention of `ItemDisplayTransform.NONE`).

### Phase 2 — Task 2.2: Gzip NBT Loader, `BlockRotation` & 285-NBT Validator
- **Timestamp:** `2026-12-25T13:58Z`
- **Status:** `DONE`
- **Commit SHA:** `f1bd530`
- **Verification:** `.\gradlew.bat test --offline` → exit `0`, **`33/33` JUnit pass** (`All285StructuresValidationTest` 7, `CarrierRegistryTest` 13, `DatapackSchemaTest` 11, `PluginBuildContractTest` 2). All 285 `.nbt` files parsed & rotated across all 4 rotations with `0` errors; exact `54` `wooden_crate` BEs across `14` NBTs; exact `28` `drawing_marker` blocks across `22` Level 0 NBTs; `poolrooms/dark/megaroom_16x16_1` and `16x24_3` return `Optional.empty()`.
- **Stage 3 Review:** `PASS` (`0 HIGH`, `0 MEDIUM`, `7 LOW` minor nits).
- **Cross-Task Note for Task 2.4:** 32 `level1/*` NBTs have `thin_fluorescent_light` palette entries omitting `on`/`copy`/`blackout` (`CarrierRegistry` defaults `on=false`); confirm expected lit/unlit behavior during Level 1 parity check.

### Phase 2 — Task 2.3: `VirtualStructureWorld`, `MacroCellCache`, `RngSource`, `MazeCell`, `PerlinNoise` & `CarrierRegistry` Light Defaults
- **Timestamp:** `2026-12-25T14:06Z`
- **Status:** `DONE`
- **Commit SHA:** `0c2b601`
- **Verification:** `.\gradlew.bat test --offline` → exit `0`, **`42/42` JUnit pass** (`MazeAndRngContractTest` 9, `All285StructuresValidationTest` 7, `CarrierRegistryTest` 13, `DatapackSchemaTest` 11, `PluginBuildContractTest` 2).
- **Stage 3 Review:** `PASS` on all 8 Task 2.3 files (`0 HIGH`, `0 MEDIUM`, `5 LOW` minor nits). Verified MC 1.20.1 `LocalRandom`/`CheckedRandom`/`PerlinNoiseSampler` bytecode verbatim via `javap`.
- **Pre-Task 2.4 `CarrierRegistry` Fix Included:** Verified upstream `FluorescentLightBlock`, `ThinFluorescentLightBlock`, and `TinyFluorescentLightBlock` all default `on=true, copy=false, blackout=false` (fixed `CarrierRegistry` from `"false"` to `"true"`), and `EmergencyLightBlock` defaults `red_light=false` (added fallback keeping `face`/`facing` required). Regression assertions added in `CarrierRegistryTest`.

### Phase 2 — Fabric `1.20.1` Reference Dumper (`tools/fabric-parity-dumper/`) & `tools/snapshot-diff.mjs`
- **Timestamp:** `2026-12-25T14:11Z`
- **Status:** `DONE` (uncommitted pending Task 2.6 commit with `ParitySnapshotTest` + `tools/parity-golden/`)
- **Highlights:** Standalone Gradle `8.12` + Loom `1.9.2` project under JDK 17 reading `../../upstream/src/main` read-only (`upstream/` untouched). Captured all **120** Fabric `1.20.1` fixtures + hardened `visit-order.json` (`initDraws = ["InfGrassChunkGenerator","Level1ChunkGenerator","Level2ChunkGenerator","Level324ChunkGenerator","PoolroomsChunkGenerator"]`, `213` strictly ascending `markerInitDraws`, `threadId`, `seq`, `0` overlaps across `1,907` visits, `0` remaining `drawing_marker`, `100%` `on=true` across all 18 Level 1 `thin_fluorescent_light` states). Hardened `tools/snapshot-diff.mjs` (duplicate-coord rejection, extra-file rejection, `minY`/`maxY` check, clean `FAIL_CLOSED` formatting).
- **Upstream server-boot note:** `spb-revamped.mixins.json` puts 4 client-only mixins in common `"mixins"`; `processUpstreamResources` relocates them to `"client"` solely inside `tools/fabric-parity-dumper/build/`.

### Phase 2 — Task 2.4: Exact Level 0 & Level 1 Generators
- **Timestamp:** `2026-12-25T14:15Z`
- **Status:** `DONE`
- **Commit SHA:** `57f209b`
- **Verification:** `.\gradlew.bat test --tests com.theback.worldgen.Level0And1WorldgenTest --offline --no-daemon` → exit `0`, **`12/12` pass** (`54/54` total suite). Verified `28/28` exact `markerInitDraws` match & `37/37` draws on `level0 (0,0)`, `75/75` draws on `level0 (5,0)`, and `191/191` draws on `level1 (0,0)` against `tools/parity-refs/visit-order.json`.
- **Stage 3 Review:** `0 HIGH`, `1 MEDIUM` (strengthened `LIME_WOOL` `y=4` North/West-only test via `wallsAt`), `5 LOW` (fixed javadocs + added Level 1 `YELLOW_WOOL` East-only & 191-draw replay tests).

### Phase 2 — Task 2.5: Exact Level 2, Poolrooms, Infinite Field & Level 324 Generators
- **Timestamp:** `2026-12-25T14:21Z`
- **Status:** `DONE`
- **Commit SHA:** `3d33abf`
- **Verification:** `.\gradlew.bat test --tests com.theback.worldgen.Levels2To324WorldgenTest --offline --no-daemon` → exit `0`, **`14/14` pass** (`68/68` total suite prior to Task 2.6).
- **Stage 3 Review:** `0 HIGH`, `3 MEDIUM` (strengthened Level 2 noise-sign template assertions, Poolrooms exit/noise/replay draw-order tests, and InfGrass exit/negative-Z-spill/replay tests), `4 LOW` (fixed `distSq >= radSq` boundary in `PoolroomsSynthesizer` & `InfGrassChunkGenerator`, `CCW_90` `generateMegaRooms` check, full `80×120×80` macro-cell hash, cleaned unused `onState`).
- **Key Upstream Quirk Preserved:** `Level324ChunkGenerator.java:122` uses `(i + Math.abs(x * 16)) % 1000 < 8` where `x = chunkStartX` (effectively `cx * 256`), mirrored verbatim under `fix-road-alignment: false` for exact Fabric parity.

### Phase 2 — Task 2.6 Part A: `BackroomsLevelId`, `LevelManager`, `LightLeaseRegistry`, `/spb`, `/level` & `PaperSelfTest`
- **Timestamp:** `2026-12-25T14:21Z`
- **Status:** `DONE`
- **Commit SHA:** `3eaaf8f`
- **Verification:** `.\gradlew.bat test --tests com.theback.light.LightLeaseRegistryTest --offline --no-daemon` → exit `0`, **`9/9` pass**.
- **Stage 3 Review:** `0 HIGH`, `2 MEDIUM` (added `releaseChunk` + `ChunkUnloadEvent(LOWEST)` + `isLoaded` guard in `LightLeaseRegistry` against chunk-unload ghost leases, and `Material.LIGHT` check in `restoreBlock`), `6 LOW` (`PaperSelfTest` center-first offset order + `try/catch` + baseline lease count; `LevelManager` `NORMAL` priority + `lastConfigStuck` reload guard; added `releaseChunk`/`clearAll`/`VOID_AIR`/existing-`LIGHT` tests).

### Phase 2 — Task 2.6 Part B: Plugin Wiring, Dual 120-Fixture Parity Gate & Live Headless Paper `SelfTest`
- **Timestamp:** `2026-12-25T14:29Z`
- **Status:** `DONE` (PR #6 pending CodeRabbit review)
- **Highlights:**
  - Wired `TheBackPlugin.java` (`saveDefaultConfig`, `TheBackConfig.load`, `DatapackInstaller.ensureInstalled`, `CarrierRegistry`, `StructureRepository`, shared `MacroCellCache`, all 6 `ChunkGenerator`s via `getDefaultWorldGenerator`, `LevelManager`, `LightLeaseRegistry` w/ `ChunkUnloadEvent(LOWEST)`, `NoteBlockProtectionListener`, `NoteBlockCarrierGuard`, `DisplayChunkIndex`, `NarrowPoleCollisionListener`, `/spb` + `/level`, `ServerLoadEvent` `selfTestOnStartup`, `onDisable` cleanup).
  - Fixed root cause of initial 16-fixture (58-block) Level 1 diff in `StructureTemplate.resolvePaletteEntry`: populate MC default `{blackout=false, copy=false, on=true}` when absent on `fluorescent_light` / `tiny_fluorescent_light` / `thin_fluorescent_light`.
  - Added `VirtualStructureWorld.createPagedSparse(minY, maxY)` + `isPaged()`, `Level0Synthesizer.resolvePostSynthesisReplayInBounds(...)`, `ParitySnapshotTest` (Gate A `source-replay` vs `tools/parity-refs/` + Gate B `parallel-deterministic` vs `tools/parity-golden/`), and generated 120 canonical `tools/parity-golden/` snapshots.
  - Stage 3 Review: `0 HIGH`, `2 MEDIUM` (fixed `TheBackPlugin#readServerProperty` to read `Path.of("server.properties")` instead of `getWorldContainer()`; added `world.isPaged()` guard in `Level0Synthesizer#resolvePostSynthesisReplay`), `4 LOW` informational notes.
- **Full Phase 2 Test Gate Results:**
  - `.\gradlew.bat test shadowJar verifyJarBudget --offline --no-daemon`: exit `0`, **`79/79` JUnit pass** (`PluginBuildContractTest` 2, `CarrierRegistryTest` 13, `DatapackSchemaTest` 11, `LightLeaseRegistryTest` 9, `All285StructuresValidationTest` 7, `Level0And1WorldgenTest` 12, `Levels2To324WorldgenTest` 14, `MazeAndRngContractTest` 9, `ParitySnapshotTest` 2), **`TheBack-plugin-0.1.0.jar = 1,898,133 B (1.810 MB < 5 MB)`**, `caffeineEntries=711`, `jomlEntries=0`.
  - `node tools/snapshot-diff.mjs`: exit `0` — **`PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`** (`9,032/9,032` RNG draws exact).
  - Live headless Paper `1.21.11-133` `SelfTest` (SHA-256 `2b1e11c0...`, Boot 1 installed `world/datapacks/theback-datapack`, Boot 2 ran `PaperSelfTest`, `run/selftest/` cleaned):
    - `SELFTEST: PASS (all 6 Backrooms dimensions verified, light 0->12->0 confirmed)`
    - All 6 dimensions loaded with exact `minY` (`0, 0, 0, -64, 0, -16`), `hasSkylight` (`false, false, false, true, true, true`), `fullTime=0`, inline `{"sound_id":"theback:silence"}` codec silent, `0` errors / `0` exceptions.
- **Added to Pending Human Visual QA:** `/level` teleport & visual terrain/sky/storm walk-through on live `1.21.11` client across all 6 dimensions; Level 324 `gas_station` 8-chunk slice & zero protruding pillars; Level 2 west wall; `ItemDisplay` `Transformation` orientation.
- **PR #6 CodeRabbit Review (`PRR_kwDOWf6SNM8AAAABg--r8w`, `0 Major/Critical`, `9 Minor` inline + `4 Minor` arch + `1` nitpick):**
  - Added `.coderabbit.yaml` (`e566f9f`) excluding `!tools/parity-refs/**` and `!tools/parity-golden/**` so PR #6 fit inside CodeRabbit's 100-file free-tier cap (keeping exact 120-file fixture layouts intact).
  - Fixed Inline #1 (`NoteBlockProtectionListener` fresh `loc.getBlock().getBlockData()` + same-world check), Inline #2 (`SpbCommand#handleReset` actual `world.getWorldFolder().getName()`), Inline #3 + Arch #1 (`SpbCommand#handleLeave` honors `stuck_in_the_backrooms` + checks `player.teleport` return), Inline #4 + Arch #2 (`PaperSelfTest` `AtomicBoolean running` serialization + `verifyGenerator` class check on all 6 dimensions), Inline #5 (`LevelManager` persists `stuck_in_the_backrooms_config` PDC baseline so downtime YAML edits win while preserving overrides), Inline #7 (`Level0Synthesizer` gates type 1/2 mega-rooms on `hasActiveMega12`, falling back to maze), Inline #8 (`TheBackPlugin#validateRuntimeRngMode` rejects `source-replay` on live servers + updated `config.yml`), Inline #9 (`tools/fabric-parity-dumper/gradlew` mode `100755`), and Nitpick #1 (`CarrierRegistryTest` detached-clone `FakeWorld`).
  - Pushback (Inline #6 `InfGrassChunkGenerator.java:190`): kept `10.0f` verbatim because `upstream/InfGrassChunkGenerator.java:74,84-85` uses `float sampler = SimplexNoise.noise(x, 0);` and `z + finalJ + sampler * 10`, which promotes to 32-bit `float` before widening to `double`.
  - Deferred Arch notes acknowledged: Arch #3 (`DisplayChunkIndex` chunk provenance tag) and Arch #4 (crash-persistent `LightLeaseRegistry` original-block snapshot) are tracked as hardening candidates for Phase 3/7.
  - Verification after fixes: **`90/90` JUnit pass**, jar **`1,901,315 B (1.813 MB < 5 MB)`**, `caffeineEntries=711`, `jomlEntries=0`, `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`.

### Phase 2 PR #6 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/6 (`merge commit 377f0f7`, fixes commit `2052058`, `.coderabbit.yaml` `e566f9f`)
- **CodeRabbit Review:** Real review completed (`PRR_kwDOWf6SNM8AAAABg--r8w`, `0 Major/Critical`, `9 Minor` inline + `4 Minor` arch + `1` nitpick); 8 valid inline + Arch #1/#2 + Nitpick #1 fixed, Inline #6 pushed back citing `upstream/InfGrassChunkGenerator.java:74,84-85`, all 9 threads replied + summary posted, merged cleanly.

---

## Phase 3 — Shader Channel, Durable Session Store, Fall Cutscene, Flashlight & Indexed Flicker
- **Branch:** `phase/3-sessions-cutscene-flashlight-flicker` (branched from `main` @ `377f0f7`, PR #7 pending CodeRabbit review)
- **Status:** `DONE` (all 5 tasks + plugin wiring implemented, independently reviewed, review-fixed, and passing full automated + headless Paper gates; live GUI client checks queued under `PENDING_HUMAN_VISUAL_QA`)
- **Completed Stage 1 Research:** Tasks 3.1–3.5 verified verbatim against `upstream/`, Paper `1.21.11-R0.1-SNAPSHOT`, Adventure `4.26.1`, and ViaVersion `5.13.2`.
- **Stage 3 Independent Reviews & Fixes Applied:**
  - **Tasks 3.1–3.2:** `HIGH #1` (`SessionLifecycleManager#mergeAndStorePendingOverflow` returns `boolean` aborting restore before stamping/saving/deleting `.bin` on corrupt PDC or encode `IOException`), `MEDIUM #2` (deterministic indexed `leftover.get(i)` loop in `addOverflowItems`), `LOW #4` (clear Backrooms cursor/menu on escape restore), `LOW #5` (`PlayerShaderState` `Float.isFinite` guards), plus corrupt-PDC regression test in `SessionStoreTest`.
  - **Tasks 3.3–3.5:** `HIGH #1` (`DisplayChunkIndex#onChunkLoad` moved to `EventPriority.HIGH` ahead of `FlickerEngine` `MONITOR`), `MEDIUM #2` (`CutsceneManager` restores pre-cutscene `/casttothebackrooms` `noGravity`/`SURVIVAL` state on quit/disable), `MEDIUM #3` (`CutsceneManager#handleJoin` checks `teleportToLevel0` return before wiping inventory), `MEDIUM #4` (`FlashlightManager#onPlayerDropItem` moved to `HIGH, ignoreCancelled=true`), `MEDIUM #5` (`FixtureIndex`/`FlickerEngine` persist Level 0 `theback:latched_lights_v1` in chunk PDC across unload/reload), `LOW #1/#6/#7/#8`, plus `teleportToLevel0` false regression test in `CutsceneTimelineTest`.
  - **Plugin Wiring (`TheBackPlugin.java`, `SpbCommand.java`, `GimmeMyInventoryBackCommand.java`, `CutsceneManager.java`, `FlickerEngine.java`):** `HIGH #1` (blocked `/spb leave` during active cutscene/`ENTERING_FALL` and added `CutsceneManager#cancelForAdminRestore` invoked before admin restore so tick 348 can never wipe restored Overworld items), `MEDIUM #2` (accurate `/spb leave` pending-restore message when already in Overworld), `MEDIUM #3` (`CutsceneManager#onWorldSave` filtered to `LEVEL0`), `LOW #4/#5/#6` (`lockedHoldRefreshCounters` cleanup, `FlickerEngine#onChunkUnload` moved to `HIGH`, removed redundant `stopTask()`).
- **Full Phase 3 Test Gate Results (exit `0`):**
  - `.\gradlew.bat test shadowJar verifyJarBudget --offline --no-daemon`: **`130/130` JUnit pass** across 19 suites (`WorldDayCodecTest` 7, `SessionStoreTest` 15, `CutsceneTimelineTest` 6, `FlashlightDdaTest` 7, `FlickerEngineTest` 5 incl. 2,000-fixture `<5ms` blackout benchmark, plus all 90 Phase 1–2 tests), **`TheBack-plugin-0.1.0.jar = 2,054,646 B (1.959 MB < 5 MB)`**, `caffeineEntries=711`, `jomlEntries=0`.
  - `node tools/snapshot-diff.mjs`: **`PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`**.
  - Live headless Paper `1.21.11-133` `SelfTest` (SHA-256 `2b1e11c0...`, Boot 1 installed `world/datapacks/theback-datapack`, Boot 2 ran full Phase 3 plugin, `run/selftest/` cleaned):
    - `TheBack v0.1.0 enabled (seed=5972006, rngMode=parallel-deterministic, carriers=333)`
    - All 6 Backrooms dimensions verified (`minY` `0,0,0,-64,0,-16`, `hasSkylight` `F,F,F,T,T,T`, `fullTime=0`)
    - `SELFTEST: PASS (all 6 Backrooms dimensions verified, light 0->12->0 confirmed)`
    - `0` `ERROR`, `0` `Exception`, `0` `[TheBack]` warnings.
- **Note for Phase 4:** `docs/step-sound-mute-map.json` is not yet in `processResources`; `vanilla_wood_step`/`vanilla_copper_step` are one-shots not in `sound-durations.json`; `SessionLifecycleManager.escapeToOverworld` takes 2 args `(Player, boolean stuckInTheBackrooms)`; `WorldEventState` must hold its own unwrapped `poolroomsTimeOfDay` (`0.75 -> 1.0`).
- **PR #7 CodeRabbit Review (`PRR_kwDOWf6SNM8AAAABg_V3dQ`, `4 Major`, `15 Minor` inline + `4` arch notes — ALL fixed):**
  - Wave A (`CutsceneManager`, `GimmeMyInventoryBackCommand`, `SessionLifecycleManager`, `SessionStore`, `WorldDayShaderChannel`): Inline #1 (`SURVIVAL` restore on active fall cancel + Arch #2 `onRestoreSucceeded` callback only after `restoreForAdmin` succeeds), Inline #2 (clear suffocation overlay/title on eligibility exit), Inline #3 + Arch #3 (reset `flashlightGranted` on failed `markState` + save after granting on `ACTIVE` transition), Inline #4 (capture/restore actual `previousGameMode` on pending cast), Inline #15 (non-admin overflow close-inventory hint), Inline #16 (**Major** block entry while `pendingOverflowDrainVerify` active), Inline #17 (**Major** reconcile stale `pendingOverflowDrainVerify` against reloaded PDC on join), Inline #18 (**Major** + Arch #1 `unresolvedBackups` set preventing overwrite of unreadable `.bin` backups), Inline #19 (`execute ... at <target>` dimension resolution), Arch #4 (`OverflowDrainResult` enum + accurate `GimmeMyInventoryBackCommand` counts via `withDrainResult(...)`).
  - Wave B (`FlashlightDda`, `FlashlightManager`, `FlickerEngine`): Inline #5 (ray-entry `currentDist >= maxDist` instead of min-corner `distSq`), Inline #6 (convert ON flashlights in `PlayerDeathEvent.getDrops()`), Inline #7 (normalize ON flashlights on quit), Inline #8 (convert all ON flashlights when toggling OFF), Inline #9 (`FlickerEngine#onPlayerChangedWorld` light-state sync), Inline #10 (advance cross-chunk copy leader outside active radius once per tick), Inline #11 (include copy-follower blackout transitions in `latchDirty`), Inline #12 (preserve permanent L0 latch when copy chains change), Inline #13 (cache `lastAppliedLeaseLevel` only when `acquire` returns `true`), Inline #14 (reconcile `EMERGENCY_LIGHT` power after chunk hydration).
  - Verification after fixes: **`145/145` JUnit pass** across 19 suites, jar **`2,061,366 B (1.966 MB < 5 MB)`**, `caffeineEntries=711`, `jomlEntries=0`, `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`.

### Phase 3 PR #7 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/7 (`merge commit 7a15f86`, fixes commit `ace940b`)
- **CodeRabbit Review:** Real review completed (`PRR_kwDOWf6SNM8AAAABg_V3dQ`, `4 Major`, `15 Minor` inline + `4` arch notes); ALL 19 inline + 4 arch notes fixed, verified (`145/145` JUnit, `PARITY_GATE_PASS`), replied on all 19 inline threads + summary posted, merged cleanly.

---

## Phase 4 — Core Mechanics, Audio, World Events & Transitions
- **Branch:** `phase/4-mechanics-audio-events-transitions` (branched from `main` @ `7a15f86`, PR #8 pending)
- **Timestamp:** `2026-12-25T16:20Z`
- **Status:** `DONE` (all 5 tasks + wiring passed Stage 3 independent reviews + full Gradle, parity, and live headless Paper `1.21.11-133` `SelfTest` gates; live-client walkthrough queued under `PENDING_HUMAN_VISUAL_QA`)
- **Completed Stage 1 Research:** Tasks 4.1–4.5 verified verbatim against `upstream/`, `resourcepack/sound-durations.json`, `docs/step-sound-mute-map.json`, `crate_loot_table.json`, and `datapack/data/theback/damage_type/acid_water.json`.
- **Task Commits:**
  - `4f51b19` — **Task 4.1:** `PlayerMechanicsState`, `StaminaController` (`0..300` + `ContinuedSprintFix`, `tired` clear at `201`, `+0.05f/t` exhaustion clamped to `40.0f`, slow `-0.2 MULTIPLY_SCALAR_1`, `\uE010..\uE020` ActionBar fade), `MovementAndHazardListener` (transient `-1.0 MULTIPLY_SCALAR_1` on `JUMP_STRENGTH` + `PlayerJumpEvent`, carpet fall cancelled silently in Backrooms, `isPoolroomsNoon()` at `0.0`/`0.5`, `theback:acid_water`, `theback_hidden` team saving/restoring prior team), `VisibilityTracker` (`15->0`, `-1`/`-2`, `20t` cooldown, `21t` `talkingTooLoud`), `MechanicsContractTest` (`10/10` pass).
  - `77f88e9` — **Task 4.2:** `build.gradle.kts` bundles & verifies `sound-durations.json` + `step-sound-mute-map.json`; `FootstepManager` (strict `/step-sound-mute-map.json` lookup, `AbstractHorse` wood exclusion, `DisplayChunkIndex` `BARRIER` resolver for `double_sided_shelf`, `oak_planks`/`wall`/`ceiling_tile` → `REPLAY_WOOD_STEP`, delta-based Backrooms swim `+0.1f` + `stopSound`, `!isInsideVehicle()`, `HappyGhast` replacing deprecated `Flying`), `BackroomsItems` (`backshroom` `MAX_STACK_SIZE=64` + unset `USE_REMAINDER` + `10%` Nausea III, `canned_food` `5%` Poison III, `HIGH` bowl guard / `MONITOR` effect), `CrateLootTable` (vanilla `luck * bonus_rolls`, `1..3` backshrooms), `CrateStore` (chunk PDC `theback:crates_v1`, `openNonSpectatorViewers` set, `onChunkUnload` close-before-flush, `WorldSaveEvent` snapshot, corrupt PDC quarantine), `CrateLootAndFootstepTest` (`8/8` pass).
  - `8e79d21` — **Task 4.3:** `SoundCatalog` (fail-closed 65-key loader with duplicate normalized key guard), `AmbienceScheduler` (all 14 loops, re-trigger `2t` early, immediate `stopSound` on false condition/dimension change/cutscene/overlay `{1,3,4,5}`/`BLACKOUT`, level-gated fixture lookups, `level2_warp_creaking_loop` `-0.01f/t` fade during unwind, uncapped `smiler_glitch`), `SoundCatalogTest` (`11/11` pass).
  - `c6c487e` — **Task 4.4:** `BackroomsEvent`, `EventSounds` (`AMBIENT`, `100.0f`/`1000.0f`, negative-range guard), `WorldEventState` (unwrapped `poolroomsTimeOfDay`), `AllEvents` (all 12 active events, `Level2Warp` `tick=1250` unwind, `PoolroomsSunset` `160t` `easeInOutQuad` wrapping `1.0->0.0` only in `finish()`, `ScreechSoundEvent` `y>60` gate), `WorldEventScheduler` (`Predicate<World>` Smiler retry + null-World guard, `getPoolroomsVisualTimeOfDay()`), `BackroomsEventCommand` (L2 `ambience` → `Level2Ambience`, L324 `ambience` → `ScreechSoundEvent`, non-Backrooms location rejection), `WorldEventSchedulerTest` (`14/14` pass).
  - `70c0a64` — **Task 4.5:** `TransitionRoute` (all 9 routes + 16 exact L324 puddles), `TransitionService` (claim lock + cooldown, `Poolrooms->InfGrass` total light `max(sky,block)==0`, `InfGrass->Overworld` `stuck_in_the_backrooms` check before `SessionStore`, no-session fallback teleport, fixed `party-mode`, `L1->L324` `yaw-=90`, L324 wool teleporters + green-wool ramp, temporary `GameMode.SPECTATOR` noclip restored on exit/abort/world-change/quit/`cleanupAll()`), `DeathAndVoidListener` (void rescue + zero downward velocity, `keepInventory`, `80t` auto-respawn clamping `y<0` to spawn, `youCantEscape` preserving `prevInvulnerable`/`prevInvisible`/viewer set + `staticProgress` without touching `warpAngle`), `TransitionServiceTest` (`20/20` pass).
  - `e0edf99` — **Phase 4 Wiring & Review Fixes:** `DisplayChunkIndex.getUpstreamBlockId`, `FlashlightManager.isWetMessageActive`, `WorldDayShaderChannel` single-lock join/world-entry mid-cycle Poolrooms sync + stale `warpAngle`/`glitchTimer` clear, `TransitionService` green-wool `glitchTimer` reset on escape/L324 exit, `events.initial-delay-ticks` wired into `WorldEventScheduler` + `reloadActiveConfig()`, `SpbCommand` `leaveBlocked` incl. `isInNoEscapeSequence`, `CrateStore.flushAll()` closing open viewers, `TheBackPlugin` registering all 21 listeners, 5 commands, 8 Phase 4 tasks, and clean `onDisable()` order.
- **Verification Gate Results:**
  - `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget --offline --no-daemon } finally { Pop-Location }` → `BUILD SUCCESSFUL in 20s`
  - **JUnit:** `SUITES=24 TESTS=209 SKIPPED=0 FAILURES=0 ERRORS=0`
  - **Jar Budget:** `TheBack-plugin-0.1.0.jar = 2256179 bytes (2.152 MB < 5 MB)`, `caffeineEntries=711`, `jomlEntries=0` (with `sound-durations.json` + `step-sound-mute-map.json` verified)
  - **Parity Gate:** `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`
  - **Live Headless Paper `1.21.11-133` `SelfTest`:** SHA-256 `2B1E11C0...`, Boot 1 installed `world/datapacks/theback-datapack` (`EXIT=0`, `0` errors), Boot 2 verified all 6 dimensions (`world_theback_level0`, `level1`, `level2`, `poolrooms`, `infinite_field`, `level324`), **`SELFTEST: PASS (all 6 Backrooms dimensions verified, light 0->12->0 confirmed)`**, `/backroomsevent` help confirmed, `0` `ERROR`/`Exception`/`[TheBack]` `WARN`; `run/selftest/` deleted.
- **Design Decisions & Stage 3 Notes:**
  - `MovementAndHazardListener` uses transient `-1.0 MULTIPLY_SCALAR_1` on `Attribute.JUMP_STRENGTH` (crash-safe, non-persistent) plus `PlayerJumpEvent` cancel (blocks Jump Boost impulse).
  - `CrateStore` uses chunk PDC (`theback:crates_v1`) instead of `crates.bin` (atomic with chunk saves, survives region unload/reload).
  - `FootstepManager` resolves `BARRIER`-backed `double_sided_shelf` via `DisplayChunkIndex.getUpstreamBlockId`; `AmbienceScheduler` long-loop volume modulation (`level2_warp_creaking_loop` unwind fade, `smiler_glitch` spike) applies on start & re-trigger (`remainingTicks <= 2`) due to vanilla Paper lacking moving sound packets.
  - `TransitionService` `evaluateWoolTeleporter` omits `redWoolThreeBelow` on `GREEN_WOOL` ramp to match Phase 4 Task 4.5 spec.
  - Minor note: `StaminaController.actionBarBlocked` with `stamina-backrooms-only: false` can be extended in Phase 7 to also check restore quarantine; `WorldEventState` is in-memory only.
- **PR #8 CodeRabbit Review (`6509190913`, `2 Major`, `10 Minor` inline + `1 Minor` additional + `3` arch notes — ALL addressed):**
  - Inline #1 (`docs/afk-run-log.md:345`): Noted all Level 324 players must be at `y <= 60` before testing `/backroomsevent ambience`.
  - Inline #2 (`AmbienceScheduler.java:527`): Added `creakingFadeCompleted` state so a completed `level2_warp_creaking_loop` fade does not restart during the same unwind.
  - Inline #3 (`AmbienceScheduler.java:690`): Emit `STOP` + `PLAY` when the selected nearest fixture changes for `fluorescent_light`, `fluorescent_light2`, and `emergency_light_alarm`.
  - Inline #4 (`AllEvents.java:142`, `WorldEventScheduler.java`): Wired `events.level0-permanent-blackout-latch` (`true`: `20t` latch, no `lights_on`; `false`: `600t` timed + `lights_on`).
  - Inline #5 (`AllEvents.java:194`): Overrode `Level0IntercomBasic.finish` to restore `LightState.ON` if replaced early after friend intercom altered lighting (`460..655`).
  - Inline #6 (`BackroomsEvent.java:98`, `WorldEventScheduler.java`): Connected `World` overloads to the live scheduler-owned persistent `EventHost` with cached standalone fallback.
  - Inline #7 (`CrateStore.java:367`): Isolated malformed `ItemStack.deserializeBytes` slots during hydration, quarantining original raw bytes while keeping healthy siblings intact.
  - Inline #8 (**Major**, `CrateStore.java:498`): Rejected `crateCount > buf.remaining() / 5` and `slotCount * 5 > buf.remaining()` before map allocation to prevent OOM on corrupt PDC headers.
  - Inline #9 (`FootstepManager.java:508`): Excluded `AbstractHorse` on `MUTED_COPPER_STEP` and excluded 9 mob classes empirically verified via MC `1.21.11` `javap -c` (`Pig`, `AbstractCow`, `Chicken`, `Sheep`, `Wolf`, `Spider`, `IronGolem`, `Zombie`, `AbstractSkeleton`).
  - Inline #10 (`StaminaController.java:438`) + Additional #1: Added `staminaGlyph(stamina, fadeAlpha)` luminance fade over `1000ms` and seeded `wantsSprint` when entering Backrooms while sprinting & not tired.
  - Inline #11 (**Major**, `DeathAndVoidListener.java:472`): Preserved `lastDeathPositions` across disconnects while `player.isDead()` and resumed auto-respawn + `youCantEscape` on reconnect.
  - Inline #12 (`DeathAndVoidListener.java:551`): Gated `hidePlayer` on `viewer.canSee(player)` instead of `hiddenFromViewers.add(...)` and pruned quitting viewers from active sequences.
  - Additional #4 (`TheBackPlugin.java:482`): Moved `staminaController.cleanupAll()` before `visibilityTracker.cleanupAll()` on shutdown.
  - Arch #3 (`TransitionService.java`): Distinguished arrival in Overworld under pending restore/quarantine from staying in Infinite Field when logging `escapeToOverworld(false)`.
  - Post-fix verification: **`219/219` JUnit pass** across `24` suites, jar **`2,263,429 B (2.159 MB < 5 MB)`**, `caffeineEntries=711`, `jomlEntries=0`, `PARITY_GATE_PASS: 120/120 + 120/120`, live headless Paper `1.21.11-133` **`SELFTEST: PASS`** (`0` `ERROR`/`Exception`/`[TheBack]` `WARN`).

### Phase 4 PR #8 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/8 (`merge commit b14407c`, fixes commit `765ebcd`)
- **CodeRabbit Review:** Real review completed (`6509190913`, `2 Major`, `10 Minor` inline + `1 Minor` additional + `3` arch notes); ALL findings addressed, verified (`219/219` JUnit, `PARITY_GATE_PASS`, live Paper `SELFTEST: PASS`), replied on all 12 inline threads + summary posted, merged cleanly.

---

## Phase 5 — Entities (SkinWalker, Smiler, Walker), Server-Side FABRIK IK & Optional SVC
- **Branch:** `phase/5-entities-ik-svc` (branched from `main` @ `b14407c`, PR #9 pending)
- **Timestamp:** `2026-12-25T18:36Z`
- **Status:** `DONE` (all 5 tasks + wiring passed Stage 3 independent reviews + full Gradle, parity, and live headless Paper `1.21.11-133` `SelfTest` boot **without** Simple Voice Chat or BetterModel installed; live-client entity/voice QA queued under `PENDING_HUMAN_VISUAL_QA`)
- **Task Commits:**
  - `07fc199` — **Task 5.1:** `IKSegment`, `IKChain` (`MAX_ITERATIONS=10`, `TOLERANCE=0.01`, stale-base fix, validation), `TargetReachingIKChain`, `BendReachingIKChain`, `ServerLimb` (`STEP_INCREMENT=0.3`, `a=2.0`, `adjacentIndices` bounds guard, micro-jitter guard, `5×` teleport snap), `BoneTransformMath` (`-180 + bodyYaw`, `180°` antiparallel guard), `SvcBridge` (`NOOP` singleton, `DelegatingSvcBridge`, `clearDelegate()`, self-delegation guard), `FabrikIkTest` (`8/8` pass).
  - `019683f` — **Task 5.3:** `SmilerInstance` (`Display.Billboard.VERTICAL` `2.75m`, `y+1.375` center, `y+1.7` eye, zero-padded `theback:smiler_<1..3>_a<01..10>` / CMD `1101..1130`, `30t`/`20t` fade, `isInKeepAliveRange` sphere decoupling jump height from stare AABB), `SmilerManager` (`GlitchOwnershipTracker` preventing `TransitionService` clobber, server-authoritative `0<->80` `1.0f` `theback:smiler` damage at `>= 0.25f` without inverted `0.75f` latch, L1 blackout discard, L324 `80t` retry spawner, death/respawn reset, Creative/Spectator filter, unloaded-chunk guard), `SmilerLogicTest` (`8/8` pass).
  - `b97da6b` — **Task 5.4:** `WalkerPhysics` (26 distinct unit rays, `3.0m` repulsion, `5.0m` `nlerp(0.6)` tilt, 9-ray ground fan, velocity `< 4.0`, clamped `roll` acos, exact 6 offsets & segment lengths), `WalkerRig`, isolated `WalkerBetterModelRig` (`BetterModel.model("walker")`, modifiers registered ONCE via `AtomicReference`, fullbright `eyes`), `WalkerController` (non-`Mob` marker `ArmorStand`, Creative+Survival `BONE` follow within `100m`, unloaded-chunk ray/teleport guards, `theback:walker_footstep` `HOSTILE 10.0f`), `WalkerPhysicsTest` (pass).
  - `bf85afe` — **Task 5.5:** `VoiceDsp` (self-contained `highestAudioLevelDb` / `dbToPerc`, `applyStutter(500,1000)`, `reverse`, `bitCrush8`, iterative `demonizeVoice` depth cap `16`, `resamplePitch(0.8f)` `1.25×` length, `ClipRingBuffer` `40<frames<200` max `20` fixing outer-map-size overwrite), `SimpleVoiceChatPlugin` (UDP-thread-safe cached flags, `shuttingDown` TOCTOU guard, 4-arg `playClipAt(entityId, ...)` keying, `OpusEncoder` start/stop lock, late-packet `OpusDecoder` guard, mute discards partial clip, `api.fromServerLevel(world)`), `SvcBootstrap`, `VoiceDspTest` (pass).
  - `06b6fc2` — **Task 5.2:** `SkinWalkerState` (exact `en_us.json` strings, capture preconditions + SVC `isSpeaking` reject & lowest `speakingTime`, `maxSuspicion`, `60->0` look delay, reveal `0/9/39/99/110/195/220`, release `1/80/105` resetting `releaseTick=0`, jumpscare `3/4/5/0`, `beingReleased` guards), `SkinWalkerRig`, isolated `SkinWalkerBetterModelRig` (`skin_walker_disguise` + `PlayerLimb` mappers / `limb("steve")` fallback, composed bone modifiers preserving `transition` keyframes, `skin_walker_final` torso/limb mappers excluding `head`/`headwear`, fullbright `headwear`), `SkinWalkerAi` (`removeAllGoals` without `setAI(false)`, clamped `MAX_HEALTH`, 2 target + 6 behavior goals, 4-leg IK, 4-arg `playClipAt`), `SkinWalkerManager` (captured-player death release, atomic `AsyncChatEvent` lock, `\uE000`/`\uE002`/`\uE003` Unicode Title frames), `SkinwalkerCommand` (`/skinwalker` + `/release`), `SkinWalkerStateMachineTest` (pass).
  - **Phase 5 Wiring (`TheBackPlugin.java`, `SpbCommand.java`, `SimpleVoiceChatPlugin.java`):** `SvcBridge.DelegatingSvcBridge` + `PluginEnableEvent`/`PluginDisableEvent` (`attachSvcBridge()` catching `LinkageError | RuntimeException`), `SmilerManager` + `Level1Blackout` hook, `SkinWalkerManager` + `AmbienceScheduler`/actionBar/flashlight/transition/leave blocks, `WalkerController`, `/skinwalker`, `/release`, `/spb summon <walker|smiler>`, clean `onDisable()` teardown order. JDK 25 `javap -p -v` verified zero `kr.toxicity.model.api.*` / `de.maxhenkel.voicechat.*` references outside the 4 isolated adapter classes.
- **Verification Gate Results:**
  - `.\gradlew.bat test shadowJar verifyJarBudget --offline --no-daemon`: **PASS** (`BUILD SUCCESSFUL in 22s`)
  - **JUnit:** `SUITES=29 TESTS=262 SKIPPED=0 FAILURES=0 ERRORS=0`
  - **Jar Budget:** `TheBack-plugin-0.1.0.jar = 2419879 bytes (2.308 MB < 5 MB)`, `caffeineEntries=711`, `jomlEntries=0`
  - **Parity Gate:** `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`
  - **Live Headless Paper `1.21.11-133` `SelfTest` (NO BetterModel, NO Simple Voice Chat):** `NoClassDefFoundError=0`, `ClassNotFoundException=0`, `ERROR/SEVERE=0`, `Exception=0`, `[TheBack] WARN=0`, **`SELFTEST: PASS (all 6 Backrooms dimensions verified, light 0->12->0 confirmed)`**, `/skinwalker`, `/release`, `/spb` help confirmed; `run/selftest/` deleted.
- **Design Notes:**
  - `models/skin_walker_disguise.bbmodel` has the baked `11s` `transition` animation without BetterModel `BoneTags`, so `SkinWalkerBetterModelRig` binds `PlayerLimb` mappers onto the 6 base bones with fallback to `BetterModel.limb("steve")`; outer-layer live rendering needs live-client verification.
  - `WalkerPhysics` preserves upstream `WalkerEntity.getFacingTarget` repulsion weighting and `world +Z` `stepInFront` offset for parity.

### Phase 5 PR #9 CodeRabbit Review Fixes
- **Review:** `6509771595` (`2026-12-25T18:54:14Z`) — `3 Major` + `12 Minor` inline + `2 Minor` additional + `2` architecture notes (`1` Major fixed, `1` Minor SVC voice-collection scope noted as known trade-off).
- **Fixes Applied (all 15 inline + 2 additional + Arch #1):**
  - Inline #1 (`docs/afk-run-log.md:384`): Updated Smiler QA expectation to match decaying `glitchTimer < 0.25f`.
  - Inline #2 (`SimpleVoiceChatPlugin.java:167`) + Additional #1: Preserved capture-owned `mutedFlags` across voice disconnect (`closeAll(boolean clearMutes)`), and restarted `flagRefreshTask` on in-place `onServerStart`.
  - Inline #3–#4 (`IKChain.java:76,80`): Called `extendFully(target, base)` on unreachable targets, added collinear off-axis perturbation, and added collinear regression tests in `FabrikIkTest`.
  - Inline #5 (**Major**, `SkinWalkerAi.java:608`): Gated melee attack on `carrier.hasLineOfSight(p)`.
  - Inline #6 (`SkinWalkerAi.java:717`): Added same-world guard before `distanceSquared` across target goals.
  - Inline #7 (`SkinWalkerBetterModelRig.java:217`, `WalkerBetterModelRig.java:69`): Subtracted `bakedRestPos` (BetterModel `3.9.0` `invertXZ() / 16` telescoping offsets) in position modifiers.
  - Inline #8 (**Major**, `SkinWalkerManager.java:435`): Aborted capture and removed spawned Husk when `createRig` returns `SkinWalkerRig.NOOP`.
  - Inline #9 (`SkinWalkerManager.java:837`): Added `restoringCamera` guard so manager-owned `setSpectatorTarget(null)` is allowed on `forceRelease` / `cleanupAll`.
  - Arch #1 (**Major**, `SkinWalkerManager.java`): Persisted `theback:skinwalker_prev_gamemode` PDC before entering Spectator and restored on `PlayerJoinEvent` if server restarted mid-capture.
  - Inline #10 (`SmilerInstance.java:168`): Switched `isInActiveRange` to box bounds (`expand(15, 1, 15)`), keeping spherical `isInKeepAliveRange`.
  - Inline #11 (`SmilerManager.java:257`) + Additional #2: Set `SPAWN_DISTANCE = 14.0` so block-centered diagonal stays inside the `15.0m` keep-alive sphere; rejected cancelled `ItemDisplay` spawns if `!isValid() || isDead()`.
  - Inline #12 (**Major**, `datapack/data/minecraft/tags/damage_type/bypasses_cooldown.json`): Added `{"values": ["theback:smiler"]}` so glitch damage applies every tick; updated `DatapackSchemaTest` (`19 -> 20`).
  - Inline #13 (`WalkerController.java:263`, `WalkerPhysics.java`): Transformed `base_leg1..6` `LEG_HIP_OFFSETS` from `models/walker.bbmodel` for chain bases (keeping `restOffset` for foot targets/ground probing).
  - Inline #14 (`WalkerPhysics.java:71`): Initialized `pitchDeg = -90.0` matching identity facing rotation.
  - Inline #15 (`SvcBridge.java`, `TheBackPlugin.java:693`): Retained `desiredMutes` in `DelegatingSvcBridge` and replayed them on `setDelegate` (cleared in `onDisable()`).
  - Arch #2 (**Minor**, noted): SVC `ClipRingBuffer` buffers eligible players' audio by sender UUID without restricting collection to the encounter world or retaining the original audience — documented as a known trade-off for Phase 5 parity with upstream SkinWalker voice mimicry.
- **Post-fix Verification Gate:**
  - `.\gradlew.bat test shadowJar verifyJarBudget --offline --no-daemon`: **PASS** (`BUILD SUCCESSFUL in 24s`)
  - **JUnit:** `265/265` pass across `29` suites (`0` skipped, `0` failures, `0` errors)
  - **Jar Budget:** `TheBack-plugin-0.1.0.jar = 2424536 bytes (2.312 MB < 5 MB)`, `caffeineEntries=711`, `jomlEntries=0`
  - **Parity Gate:** `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`
  - **Live Headless Paper `1.21.11-133` `SelfTest` (NO BetterModel, NO SVC):** `SELFTEST: PASS (all 6 Backrooms dimensions verified, light 0->12->0 confirmed)`, `NoClassDefFoundError=0`, `ClassNotFoundException=0`, `ERROR/SEVERE=0`, `[TheBack] WARN=0`, `bypasses_cooldown.json` auto-installed cleanly (`{"values": ["theback:smiler"]}`), `THEBACK_CLASSES=295 NON_ISOLATED=287 LEAK_HITS=0`, `run/selftest/` removed.

### Phase 5 PR #9 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/9 (`merge commit 7aeb667`, fixes commit `2fd07a7`)
- **CodeRabbit Review:** Real review completed (`6509771595`, `3 Major` + `12 Minor` inline + `2 Minor` additional + `2` arch notes); ALL findings addressed (Arch #2 SVC voice-collection scope noted as parity trade-off), verified (`265/265` JUnit, `PARITY_GATE_PASS`, live Paper `SELFTEST: PASS` w/o BetterModel/SVC), replied on all 15 inline threads + summary posted, merged cleanly.

---

## Phase 6 — Iris Cinema Shader Pack (`6A–6D` → PR #10)
- **Branch:** `phase/6a-6d-shaders-core-lighting` (branched from `main` @ `7aeb667`, PR #10 pending)

### Slice 6A — Core-Profile Shader Skeleton, `worldDay` Decoder & GLSL CI Matrix
- **Status:** `DONE` (Stage 3 independent review findings fixed, live Iris `1.21.11` check queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `shaderpack/build-shaders.mjs` (pure-Node builder & deterministic ZIP writer; stages `Cinema-GL43` / `Compat-GL41` under gitignored `shaderpack/build/`), `shaderpack/test/properties.test.mjs`, `shaders.properties` (GPL-3.0 + credits, `PER_BUFFER_BLENDING`, global `customTexture.*` bindings), `dimension.properties` (`overworld` covering vanilla OW/Nether/End), `item.properties`, `entity.properties`, manifest-generated `block.properties`, 14 upstream PNGs + 3 `.mcmeta` (`"blur": true`), `lib/{buffers,consts,common,worldday_decode,config_generated}.glsl`, core `program/*.glsl` + single shared `gbuffers_passthrough.{vsh,fsh}.glsl` parameterized by `#define` flags (staying under CodeRabbit's 100-file free-tier cap), `overworld/final.{vsh,fsh}`, and `tools/{glsl-iris-preamble.glsl,glsl-matrix-check.{mjs,ps1,sh}}`.
- **Stage 3 Review Fixes (`0 BLOCKER, 2 MAJOR, 5 MINOR`):** Near-zero `w` guard in `gbuffers_line`; `safeNormalize` helper preventing `NaN` normals in `colortex1.rgb`; `spawnSync` capturing `stderr` on exit `0` + `#version` placement/uniqueness check in `glsl-matrix-check.mjs`; sunlit fallback `oIdx` parity in `worldday_decode.glsl`; `vaUV2`/`unpackLightmap` clamps; Compat line-1 comment + `return;` after `discard;` in `gbuffers_hand.fsh.glsl`.
- **Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3730388 B`, `Compat-GL41=3730225 B`), `node --test shaderpack/test/properties.test.mjs` (`6/6` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 164 shader variants compiled with 0 errors, 0 warnings`), `LEGACY_TOKEN_COUNT=0`.

### Slice 6B — LabPBR 1.3 Surface, Multi-Block World-Space PBR & 75-Step POM
- **Status:** `DONE` (Stage 3 independent review findings fixed, live Iris `1.21.11` check queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `shaderpack/shaders/lib/accurateuv_pbr.glsl` (`POM_STEPS ∈ {0,32,75}`, `CRATE_FALLBACK ∈ {0,1}`, all 8 terrain PBR specs `200..206, 26`, OpenGL `+Y` without double-flipping `floor_tiling`, tangent Z reconstruction ignoring `_n.b` AO, height read from `_n.a`, `1.0 - dist * 5.0` self-shadowing), updated `gbuffers_terrain.{vsh,fsh}.glsl` (uniform-flow `dFdx`/`dFdy` + `textureGrad`, `< 0.1` PBR vs `< 0.4` non-PBR discard, fullbright `matId == 100`), updated `gbuffers_entities.{vsh,fsh}.glsl` (single-tile LabPBR decode, `_s.b` porosity sentinels `250->22, 251->23, 252->25, 253->19, else 4`, SkinWalker `254` stays `4`), and `POM_STEPS` / `CRATE_FALLBACK` variants in `tools/glsl-matrix-check.mjs`.
- **Stage 3 Review Fixes (`0 BLOCKER, 1 MAJOR, 5 MINOR`):** Added `vHasTangent` + orthonormal fallback basis preventing rank-1 degenerate TBN when `at_tangent` is missing/zero/collinear; moved implicit-derivative `texture()` fetches above `discard` in `gbuffers_entities.fsh.glsl`; re-orthogonalized `B = safeNormalize(cross(N, T) * vTangentSign)`; passed `vPlayerPos` for cancellation-free `viewRayWorld`; cached `nTap` in POM loop avoiding duplicate `normals` fetch. (`POM_STEPS == 32` miss-hole parity noted for Medium preset live QA.)
- **Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3734318 B`, `Compat-GL41=3734155 B`), `node --test shaderpack/test/properties.test.mjs` (`6/6` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 204 shader variants compiled with 0 errors, 0 warnings`), `LEGACY_TOKEN_COUNT=0`.

### Slice 6C — Voxelization, SSBO 0 Emitters, 48-Step 3D DDA & Deferred Lighting
- **Status:** `DONE` (Stage 3 independent review findings fixed, live Iris `1.21.11` check queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `lib/voxel_lights.glsl` (`std430` `Emitter` 48 B, `EmitterBuffer` 12,320 B <= 16,384 B, `r32ui` `voxelImg`), `lib/dda_voxel.glsl` (48-step Bug #4 fix: positive `tMax`, `<=` tie-breaking, `0.009` bias, `texelFetch`), `lib/flashlight.glsl` (`FLASHLIGHT_ENHANCEMENTS ∈ {0,1}`, Veil Point/Area helpers, dual-cone Half-Lambert flashlight with GL43 SSBO lag & GL41 `gbufferPreviousModelView` fallback), `begin.csh` + `program/begin.csh.glsl`, `shadow.{vsh,fsh}` + `program/shadow.{vsh,fsh}.glsl` (`at_midBlock.xyz`, `104/15/207` + emitter exclusion keeping `id == 0` solid, `imageAtomicOr(..., 0x8000u)` dedup, L0 `y >= 25.0` clip), `shadowcomp.csh` + `program/shadowcomp.csh.glsl` (`shadowPassRan = 1u`, `<= 256u`, emergency beacon rotation), `deferred1.{vsh,fsh}` + `program/deferred1.{vsh,fsh}.glsl` (`colortex5` fallback gated strictly on `shadowPassRan == 0u`, floor-relative coords, `matId == 100` vs `emissive > 0.0`, LDR clamp), plus `tools/glsl-iris-preamble.glsl` & `tools/glsl-matrix-check.mjs` updates.
- **Stage 3 Review Fixes (`1 BLOCKER, 2 MAJOR, 4 MINOR`):** Added missing `chunkOffset` (`feetPos`) in `shadow.vsh.glsl` `gl_Position`; added camera-plane/`clip.w` guard in `flashlightContactShadow` & UB-safe Fresnel polynomial replacing `pow(..., 5.0)`; added antiparallel `mix` snap-to-`camFwd` in `begin.csh.glsl` / `flashlight.glsl`; picked `up = (0,0,1)` for vertical normals so `ceiling_light` `0.9m` strip aligns along world X; aligned `ddaVoxelOccluded(origin, target, normal)` parameter order.
- **Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3744684 B`, `Compat-GL41=3744069 B`), `node --test shaderpack/test/properties.test.mjs` (`6/6` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 246 shader variants compiled with 0 errors, 0 warnings`), `Legacy GLSL token count: 0`, zero `.csh` in `Compat-GL41` zip.

### Slice 6D — Poolrooms Shadowmap & Sky, Water Refraction, 175-Step SSR, Caustics & L324 Dark Water
- **Status:** `DONE` (Stage 3 independent review findings fixed, live Iris `1.21.11` check queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `lib/sky.glsl` (6-phase `PoolroomsDayCycle`, `sunPosition` azimuth without sunrise negation, `safeRdY`, dual clouds at `gt * 10.0`, `shadowLightPosition` disc/halo + `starsTex`), `lib/shadows.glsl` (`0.95` distortion, `7×7` rotated PCF using `rnoiseTex`, `max(color, 0.0)` before `pow`, unbiased `samplePoolroomsShadow`), `lib/water_ssr.glsl` (`SSR_STEPS ∈ {48,90,100,175}`, Bug #10a/#10b/#10c/#22 rulings, 2-tap refraction `0.02`, 3-tap scrolling world-space normal, cyan sunset glow doubling, shadow-gated world-space specular, triplanar `caustics3.png`), `composite.{vsh,fsh}` + `program/composite.{vsh,fsh}.glsl` (exact 9-step order: `handMask`, `Mat 18` SSR via `depthtex1`, Poolrooms water via `depthtex0`/`1`, L324 `0.2×` dark water, `waterBuf.a < 0.0` non-water translucency after `waterOverlay`), plus hooks in `lib/common.glsl`, `shadow.vsh.glsl`, `gbuffers_skybasic.fsh.glsl`, `gbuffers_terrain.fsh.glsl`, `deferred1.fsh.glsl`, and `tools/glsl-matrix-check.mjs`.
- **Stage 3 Review Fixes (`0 BLOCKER, 1 MAJOR, 4 MINOR`):** Added `projectedCoords.w <= 1e-5` and NaN-safe OOB/caller guards in `waterRayMarch`/`getWaterReflection`; switched `lib/sky.glsl` cloud fetches to `textureLod(..., 0.0)`; added `else if (isWater) { waterOverlay = waterBuf; }` fallback for non-Poolrooms/non-L324 water; aligned `shadow.vsh.glsl` `distortShadowPos` guard with `deferred1.fsh.glsl` (`USE_WORLDTIME_FALLBACK == 0`). Verified `THEBACK_STAGE_` grep == `0` matches in `shaderpack/shaders/`.
- **Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3751543 B`, `Compat-GL41=3750928 B`), `node --test shaderpack/test/properties.test.mjs` (`6/6` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 282 shader variants compiled with 0 errors, 0 warnings`), `LEGACY_COUNT=0`.

### PR #10 CodeRabbit Review Fixes (`6510167514`)
- **Review:** `2 Major`, `6 Minor` inline + `8 Minor` additional + `1 Minor` architecture note (verified empirically against `iris-fabric-1.10.8+mc1.21.11.jar` via `javap`).
- **Fixes Applied:**
  - **MAJOR #1 (`5056972780`) & #2 (`5056972783`):** Stripped ALL `uniform`, `in`, and `const int MC_RENDER_STAGE_*` declarations from `tools/glsl-iris-preamble.glsl` (keeping only genuine Iris `StandardMacros` `#define`s, fixing `MC_RENDER_STAGE_TERRAIN_SOLID = 8`), and added explicit Core-profile `uniform`/`sampler`/`in` declarations across all shipped GLSL sources (`in ivec2 vaUV2`, `in ivec2 mc_Entity`, `in vec4 at_midBlock`, `SodiumCoreTransformer` matrices, fullscreen `vaPosition`/`vaUV0`).
  - **Inline #4 (`5056972763`), #8 (`5056972777`) & Additional #1/#2/#3/#5/#6:** Added `colortex7` (`RGBA16F`, `Clear=true`) separating water (`colortex6`) from non-water translucency & foreground weather (`colortex7`) with `SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA` blending (unpremultiplying water RGB in `composite.fsh` and compositing `colortex7` after `waterOverlay`); added `PASSTHROUGH_COLOR_ONLY` (`gbuffers_armor_glint.fsh`, `gbuffers_clouds.fsh`), `PASSTHROUGH_WEATHER_ONLY` (`gbuffers_weather.fsh`), UV-less `gbuffers_clouds` (`PASSTHROUGH_USE_TEXTURE 0`), and `off` blends for `gbuffers_beaconbeam.colortex{1,2,3,5}` and `gbuffers_hand.colortex{1,2,3,4,5}`.
  - **Inline #7 (`5056972775`) & Additional #4:** Applied `textureMatrix` to `vaUV0` for `gbuffers_armor_glint` (`PASSTHROUGH_USE_TEXTURE_MATRIX 1`) and `gbuffers_entities`.
  - **Inline #3 (`5056972757`, empirical pushback):** Kept fixed `2.0 / resolution` line width in `gbuffers_line` and documented why (Iris 1.10.8 binds `LineWidth` as `iris_LineWidth`, `TransformPatcher` rejects `iris_` prefixes, `VanillaCoreTransformer` does not expose `vaLineWidth`, no `lineWidth` uniform exists).
  - **Inline #5 (`5056972765`):** Added slab AABB ray clipping against `[-64,-32,-64]..[64,32,64]` in `lib/dda_voxel.glsl` before DDA traversal.
  - **Inline #6 (`5056972769`):** Changed post-loop return in `waterRayMarch` (`lib/water_ssr.glsl`) to `vec2(-1.0)`.
  - **Additional #7:** Added `slerpDir` to `lib/common.glsl` and wired into `program/begin.csh.glsl` and `lib/flashlight.glsl`.
  - **Additional #8:** Replaced `process.exit(1)` with `process.exitCode = 1; return;` in `tools/glsl-matrix-check.mjs` so `finally` cleans up `tempRoot`.
  - **Arch #1 (`worldDayCrossVersion`):** Added hot-reloadable `shader.world-day-cross-version` to `config.yml`, `TheBackConfig`, and `TheBackPlugin` (`onEnable()` + `reloadActiveConfig()` calling `setCrossVersionMode`), with unit tests in `CarrierRegistryTest`.
- **Post-fix Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3753593 B`, `Compat-GL41=3752986 B`), `node --test shaderpack/test/properties.test.mjs` (`6/6` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 282 shader variants compiled with 0 errors, 0 warnings`), `LEGACY_COUNT=0`, `THEBACK_STAGE_COUNT=0`, `PREAMBLE_UNIFORM_COUNT=0`, `PREAMBLE_IN_COUNT=0`, `INCLUDED_VERSION_COUNT=0`, Gradle `test shadowJar verifyJarBudget` (`BUILD SUCCESSFUL in 31s`, jar `2.314 MB < 5 MB`).

### Phase 6 (6A–6D) PR #10 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/10 (`merge commit c3074b3`, fixes commit `61d3dae`)
- **CodeRabbit Review:** Real review completed (`6510167514`, `2 Major` + `6 Minor` inline + `8` additional + `1` arch note); ALL findings addressed (with empirical pushback on `gbuffers_line` `iris_LineWidth` citing `iris-fabric-1.10.8+mc1.21.11.jar`), verified (`6/6` tests, `282` GLSL variants with stripped honest preamble, Gradle `BUILD SUCCESSFUL`), replied on all 8 inline threads + summary posted, merged cleanly.

---

## Phase 6 — Iris Cinema Shader Pack (`6E–6H` → PR #11)
- **Branch:** `phase/6e-6h-shaders-effects-compat` (rebased cleanly onto `main` @ `c3074b3`)

### Slice 6E — SSAO, 14-Tap Blur, Wet Puddles (`20×` HDR Boost) & Glossy/Entity SSR
- **Status:** `DONE` (Stage 3 independent review `PASS` with `0 BLOCKER, 0 MAJOR, 5 MINOR`; 3 hardening fixes + explicit Core-profile declarations applied; live Iris check queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `deferred.{vsh,fsh}` + `program/deferred.{vsh,fsh}.glsl` (`SSAO_SAMPLES ∈ {0,10,16,25}`, 50-entry hemisphere kernel, `prevC4.gba` preservation, degenerate-safe TBN, `matId == 250` skip, NaN-safe checks), `lib/puddles.glsl` (`REFLECTIVITY=0.6`, `20.0×` HDR boost, exact 16 L324 `Y=1` centers, NaN-safe `!(clip.w > 1e-5)` / OOB checks), `composite1.{vsh,fsh}` + `program/composite1.{vsh,fsh}.glsl` (`PUDDLES ∈ {0,1}`, glossy `22/23/25/26` + LabPBR `ItemDisplay` SSR before puddles, L1 `Y=21` / L324 `Y=1` / L324 `Y=65` `depthtex1` gas-station exclusion, lens-only emergency boost), and normalized 14-tap `blurSsao` (`coeff = 1/14`) in `deferred1.fsh.glsl`.

### Slice 6F — Volumetrics, Shell 3D Grass & SSBO Boid Birds
- **Status:** `DONE` (Stage 3 independent review findings `MAJOR #2–#6`, `MINOR #7–#10` + explicit Core-profile declarations all fixed; live Iris check queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `lib/volumetrics.glsl` (`VOLUMETRIC_LIGHT`, `LEVEL1_FOG`, 4×4 Bayer `dither`, 151-tap Poolrooms sun shafts, 100-step L1 `Y=21.75` `super_noise` mist preserving emergency lenses, post-bloom helper `applyLevel324Cones` with all 9 exact apexes), `lib/grass_shells.glsl` (`GRASS_SHELLS ∈ {8,16,32}`, horizon-safe & 90m `tExit`-clamped march, `out float grassHitDist`, Bug #14a/b fixes, zero `.gsh`), `lib/birds.glsl` (`BirdBuffer` `2×4096×32 B` guarded under `THEBACK_COMPOSITE2_CSH`, finite `isValidBird`, GL41 `evalProceduralBirds` with ordered `1.0 - smoothstep`), `composite2.{csh,vsh,fsh}` + `program/composite2.{csh,vsh,fsh}.glsl` (non-sky GL43 birds with nearest `texelFetch` on `birdMaskSampler` gated on `birdDist < grassHitDist`, NaN-safe `!(clip.w > 1e-5)`, finite respawn hash), `applyDistanceFog` moved to `lib/common.glsl` (InfField white `-10..90` & L324 black `-10..90` + lightning bypass in `deferred1.fsh.glsl`), and default-combo inclusion in `tools/glsl-matrix-check.mjs`.
- **Verification Gate (`6E + 6F`):** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3770532 B`, `Compat-GL41=3769675 B`), `node --test shaderpack/test/properties.test.mjs` (`6/6` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 426 shader variants compiled with 0 errors, 0 warnings`), `LEGACY_COUNT=0`, `THEBACK_STAGE_COUNT=0`, `PREAMBLE_UNIFORM_COUNT=0`, `PREAMBLE_IN_COUNT=0`, `INCLUDED_VERSION_COUNT=0`.

### Slice 6G — 5-Octave HDR Bloom, Diagonal CA, VHS Post, Warp, Glitch & Entity Effects
- **Status:** `DONE` (Stage 3 independent review findings `3 MAJOR, 1 MINOR` fixed; live Iris check queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `lib/{bloom,vhs,glitch,warp}.glsl`, `composite{3..6}.vsh` (reusing `/program/final.vsh.glsl`), `composite{3..7}.fsh`, `composite7.vsh` + `program/composite{3..7}.fsh.glsl` & `program/composite7.vsh.glsl` (5-octave sum-thresholded bloom, 9-tap separable H/V blur with `25×` gain, diagonal CA `0.003 * |uv.x-0.5|`, pre-cone `overlayState == 1` & post-cone `overlayState == 3`, POST-BLOOM L324 9 gas-station cones in `composite6.fsh`, `1.4286×` barrel zoom via `vUV`, normalized 51-tap NDC motion blur skipping `handMask`, overlays `1..5`, clean YUV VHS with `OPTIONAL_SCANLINES`/`OPTIONAL_VIGNETTE` defaulting to `0`), unclamped glitch with div-by-zero guard in `final.fsh.glsl`, L2 Z-twist in `gbuffers_{terrain,water,entities}.vsh.glsl`, SkinWalker `_s.b == 254/255` vertex jitter/shimmer/fog & respawn `entityId == 1001 && overlayState == 6` `StaticTimer` in `gbuffers_entities.{vsh,fsh}.glsl`, and `BLOOM_FALLOFF_TUNE`/`MOTION_BLUR_SAMPLES`/`OPTIONAL_SCANLINES`/`OPTIONAL_VIGNETTE` in `tools/glsl-matrix-check.mjs`.
- **Stage 3 Review Fixes (`0 BLOCKER, 3 MAJOR, 5 MINOR`):** Bypassed zoom/barrel/motion-blur/VHS/bloom/CA when `ws.levelId == 0 && ws.overlayState == 0` in `composite{6,7}`; changed `lib/vhs.glsl` clear from `overlayState == 1 || 3` to `== 3` so L324 post-bloom cones survive `blackScreen`; made `prevClip.w` check NaN-safe (`!(prevClip.w > 1e-5)`); skipped 51-tap motion blur for overlays `2..5`.
- **Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3780012 B`, `Compat-GL41=3779155 B`), `node --test shaderpack/test/properties.test.mjs` (`6/6` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 474 shader variants compiled with 0 errors, 0 warnings`, `baseline+single-override`).

### Slice 6H — `Compat-GL41` Hardening, Iris Profiles, Full Matrix & Visual QA Matrix
- **Status:** `DONE` (Stage 3 independent review findings `3 MAJOR, 2 MINOR` fixed; all 51 live-client matrix cells honestly marked `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `shaders.properties` (`profile.{CINEMA,HIGH,MEDIUM,PERFORMANCE}` + `screen = <profile> ...` matching shipped defaults so `Cinema-GL43` loads as `CINEMA`), `lib/shadows.glsl` (`getShadow1Tap` + NaN-safe `inShadowFrustum` guard on `samplePoolroomsShadow`/`getShadow1Tap`/`getShadow`), `program/deferred1.fsh.glsl` (Compat per-level tints with Poolrooms `max(skyContrib, blockContrib)` & `lmColor * 0.5` ambient floor + 1-tap L0 shadow), `shaderpack/build-shaders.mjs` (depth-tracked `stripGl43CinemaBlocks()` handling nested conditionals and block comments, `applyCompatMediumDefaults()`, `transformCompatProperties()` stripping `REVERSED_CULLING`/`voxelizeLightBlocks`/`shadow.culling = reversed`, `assertCompatClean()` with tightened `\bimage2D\b`/`\bstd430\b`/`\br32ui\b` checks), `tools/glsl-matrix-check.mjs` (validating all 4 profiles + edge toggles + Compat zip forbidden-token scan), `shaderpack/test/shader-zips.test.mjs`, and `docs/visual-qa-matrix.md` (`17 × 3 = 51` cells, all `PENDING_HUMAN_VISUAL_QA`).
- **Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3780610 B`, `Compat-GL41=3771967 B`), `node --test shaderpack/test/properties.test.mjs shaderpack/test/shader-zips.test.mjs` (`10/10` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 526 shader variants compiled with 0 errors, 0 warnings`), `LEGACY_COUNT=0`, `THEBACK_STAGE_COUNT=0`, `PREAMBLE_UNIFORM_COUNT=0`, `PREAMBLE_IN_COUNT=0`, `INCLUDED_VERSION_COUNT=0`.

### PR #11 CodeRabbit Review Fixes (`6510400511`)
- **Review:** `0 BLOCKER, 0 MAJOR, 10 Minor` inline + `1 Trivial` arch note.
- **Fixes Applied (all 10 inline + arch note):**
  - `5057174556`: Added `L324_ALIGNED_ROAD` toggle (`[0 1]`, default `1`) matching `Level324ChunkGenerator` road modes in `lib/grass_shells.glsl`, `shaders.properties`, and `glsl-matrix-check.mjs`.
  - `5057174560`: Skipped only PCF sampling outside shadow frustum in `getShadow(...)` while preserving shared directional attenuation and gamma conversion.
  - `5057174563`: Moved `travDist > opaqueDepthDist || rayPos.y < 64.0` check ahead of cone/haze accumulation in `applyLevel324Cones`.
  - `5057174567`: Changed puddle guard in `composite1.fsh.glsl` to `(!isEntity || matId == 22) && !(waterAlpha > 0.0) && !isEmissiveOrLens`.
  - `5057174574`: Switched `birdMaskImg` to `r32ui` + inverted-distance `imageAtomicMax` in `composite2.csh.glsl` (`usampler2D birdMaskSampler` in `composite2.fsh.glsl`) for deterministic nearest-bird arbitration.
  - `5057174577`: Composited `colortex7` foreground translucency/weather over grass hits (`grassHitDist < opaqueDist - 1e-4`) in `composite2.fsh.glsl`.
  - `5057174581`: Passed `grassHitDist` into `evalProceduralBirds` (`Compat-GL41`) and gated `minBirdDist < grassHitDist`.
  - `5057174584`: Applied InfField white / L324 black distance fog (at `1000.0`, skipping L324 on lightning) to `matId == 250` passthrough pixels in `deferred1.fsh.glsl`.
  - `5057174587`: Kept `vPlayerPos`/`vWorldPos` unwarped in `gbuffers_terrain.vsh.glsl` and applied `applyLevel2Warp` only to `projPlayerPos` for `gl_Position`.
  - `5057174591`: Set `VOLUMETRIC_LIGHT=0` in `profile.PERFORMANCE`.
  - Arch note: Added `EXTRA_COMBOS` (`POM_STEPS=32, CRATE_FALLBACK=1`) in `tools/glsl-matrix-check.mjs`.
- **Post-fix Verification Gate:** `node shaderpack/build-shaders.mjs` (`Cinema-GL43=3780965 B`, `Compat-GL41=3772262 B`), `node --test shaderpack/test/properties.test.mjs shaderpack/test/shader-zips.test.mjs` (`10/10` pass), `pwsh -File tools/glsl-matrix-check.ps1` (`GLSL_MATRIX_PASS: 542 shader variants compiled with 0 errors, 0 warnings`), `LEGACY_COUNT=0`, `THEBACK_STAGE_COUNT=0`, `PREAMBLE_UNIFORM_COUNT=0`, `PREAMBLE_IN_COUNT=0`, `INCLUDED_VERSION_COUNT=0`.

### Phase 6 (6E–6H) PR #11 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/11 (`merge commit a9f77d9`, fixes commit `893d869`)
- **CodeRabbit Review:** Real review completed (`6510400511`, `0 BLOCKER, 0 MAJOR, 10 Minor` inline + `1 Trivial` arch note) in `7m49s`; ALL findings addressed, verified (`10/10` Node tests, `542` GLSL variants clean), replied on all 10 inline threads + summary posted, merged cleanly.

---

## Phase 7 — Cross-Version Hardening, Performance & Failure-Mode Testing
- **Branch:** `phase/7-cross-version-hardening` (rebased onto `main` @ `a9f77d9`)
- **Status:** `DONE` (Stage 3 independent review `PASS` with `0 BLOCKER, 0 MAJOR, 5 MINOR`; 2 polish fixes applied; live cross-version checks queued under `PENDING_HUMAN_VISUAL_QA` in `docs/cross-version-qa.md`)
- **Deliverables:**
  - `ResourcePackStatusListener.java` (tracks all 5 pack UUID slots, ignores unrelated UUIDs & disabled config, handles all 5 failure statuses, `EventPriority.NORMAL`, `kickedPlayers` duplicate-kick guard, `PlayerQuitEvent` cleanup, wired into `TheBackPlugin`).
  - `MacroCellCache.java`: exposed `cleanUp()` for deterministic Caffeine eviction tests.
  - `ProtocolPackSelectorTest.java`: protocol routing (`767/768`, `769/772`, `773..776`), BetterModel-Legacy fallback, SHA-1 fail-closed validation, 5×5 failure status matrix + duplicate-kick guard.
  - `MultiPlayerLoadTest.java`: 20 concurrent moving flashlights × 100 ticks (`< 2.0 ms`, `0` leaked leases), 2,000 L0 + 2,000 L1 simultaneous flicker/blackout (`< 5.0 ms` with intermediate tick 1/2 assertions), 8-thread 1,000-chunk exploration bound `<= 32` + canonical block equality after eviction reload, and 10-player `party-mode` single-claim.
  - `ConfigReloadAndRestartTest.java`: mid-session restart (`5 ACTIVE`, `2 ENTERING_FALL`, and `1 ACTIVE` player that escapes post-restart, restoring once) and hot-reloadable vs boot-only `/spb reload` warnings.
  - `docs/cross-version-qa.md`: honest `PENDING_HUMAN_VISUAL_QA` ledger covering `1.21.1`, `1.21.4`, `1.21.11`, `26.x`, pack-decline/bad-hash UX, and Overworld cleanliness `(a)/(b)/(c)`.
- **Verification Gate:** `.\gradlew.bat test shadowJar verifyJarBudget --offline --no-daemon` (`303/303` JUnit across `32` suites, `0` skipped/failures/errors, jar `2,433,429 B (2.321 MB < 5 MB)`, `caffeineEntries=711`, `jomlEntries=0`), `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`.

### PR #12 CodeRabbit Review Fixes (`6512276058`)
- **Review:** `0 BLOCKER, 0 MAJOR, 2 Minor` inline + `2 Minor` additional + `1 Trivial` arch note (`7m41s`).
- **Fixes Applied:**
  - `5058730265` + Additional #1 (`ResourcePackStatusListener.java`): Added `StatusOutcome.KICK_CANCELLED` and `Predicate<String>` kick callback clearing `kickedPlayers` in `finally` if cancelled/thrown; guarded `onResourcePackStatus` with `if (!player.isOnline()) return;`; added `PlayerJoinEvent` (`EventPriority.LOWEST`) calling `clearPlayer(...)`.
  - Arch Note (`ResourcePackStatusListener.java`, `MultiPackDeliveryListener.java`, `TheBackPlugin.java`): Added `offeredRequirePack` + `recordOfferPolicy(playerId, required)` wired via `MultiPackDeliveryListener.setOfferPolicyListener(...)` so status handling enforces the policy of the offer actually sent even across `/spb reload`.
  - `5058730271` (`MultiPlayerLoadTest.java:410-411`): Replaced `assertNotNull(macro.getBlock(...))` with `assertTrue(macro.isInBounds(...))`.
  - Additional #2 (`docs/afk-run-log.md`): Clarified that the 8th player in `ConfigReloadAndRestartTest` is `ACTIVE` before restart and escapes post-restart.
  - Regression tests added in `ProtocolPackSelectorTest.java` (`cancelledOrThrowingKickRemovesMarkerAndAllowsRetry`, `recordedOfferPolicyOverridesReloadedConfigUntilCleared`).
- **Post-fix Verification Gate:** `.\gradlew.bat test shadowJar verifyJarBudget --offline --no-daemon` (`305/305` JUnit across `32` suites, `0` skipped/failures/errors, jar `2,434,650 B (2.322 MB < 5 MB)`), `PARITY_GATE_PASS: 120/120 + 120/120`.

### Phase 7 PR #12 Merged
- **PR:** https://github.com/ManiTheFerfri/TheBack/pull/12 (`merge commit c258a3e`, fixes commit `825ee3e`)
- **CodeRabbit Review:** Real review completed (`6512276058`, `0 BLOCKER, 0 MAJOR, 2 Minor` inline + `2 Minor` additional + `1 Trivial` arch note); ALL findings addressed, verified (`305/305` JUnit, `PARITY_GATE_PASS`), replied on both inline threads + summary posted, merged cleanly.

---

## Phase 8 — Release Packaging, Auditing, Docs & Final Verification
- **Branch:** `phase/8-release-packaging` (rebased cleanly onto `main` @ `c258a3e`)
- **Status:** `DONE` (Stage 3 independent review `1 BLOCKER, 4 MINOR` all fixed; full 12-step `build.ps1` passed `RELEASE_AUDIT_PASS`; clean headless `run/release-smoke/` `SELFTEST: PASS`; live release walkthrough queued under `PENDING_HUMAN_VISUAL_QA`)
- **Deliverables:** `README.md`, `docs/player-guide.md`, `docs/operator-guide.md`, `/dist/` in `.gitignore`, `tools/provision-exporter-server.{ps1,sh}`, `models/export-bettermodel-pack.{ps1,sh}`, `build.{ps1,sh}` (`100755` executable bits), `tools/audit-release.mjs`, and `resourcepack/build-bettermodel-legacy.mjs` `player_limb/` composite unwrapping.
- **Stage 3 Review Fixes (`1 BLOCKER, 4 MINOR`):** Verified via `javap` on `BetterModel.jar` `3.9.0` that `module.player-animation: false` nulls `SkinManagerImpl.adapter` and empties every `PlayerLimb` mapper & `BetterModel.limb("steve")` → re-enabled `module.player-animation: true` (keeping `player-armor: false`), unwrapped `player_limb/` composite item definitions in `build-bettermodel-legacy.mjs` (preserving strict rejection on non-`player_limb` composites), added `assets/theback_models/items/player_limb/` check in `audit-release.mjs`, replaced Bash 4+ syntax (`${3,,}`, `mapfile`) for macOS Bash 3.2 parity, clarified `bukkit.yml` vs `paper-plugin.yml` wording, fixed `build.ps1` single-element `@(...)` test array unrolling, and updated `export-bettermodel-pack.ps1` timeout log wording + `README.md` link.
- **Verification Gate (`pwsh -NoProfile -File build.ps1` + `bash -n`):**
  - `BUILD_EXIT=0 BASH_N_EXIT=0 RELEASE_AUDIT_PASS` (`2m1s`)
  - `TheBack-plugin-0.1.0.jar`: `2,434,529 B (2.32 MB < 5 MB)`, `caffeineEntries=711`, `jomlEntries=0`, `305/305` JUnit (`32` suites)
  - `TheBack-RP-v1_21_9_plus.zip`: `65,872,373 B (62.82 MB <= 150 MB)`
  - `TheBack-RP-v1_21_4_to_8.zip`: `65,867,423 B (62.82 MB <= 150 MB)`
  - `TheBack-RP-Legacy.zip`: `65,844,081 B (62.79 MB <= 150 MB)`
  - `TheBack-BetterModel-Sources.zip`: `95,260 B (0.09 MB)`
  - `TheBack-BetterModel-Pack.zip`: `1,079,135 B (1.03 MB)`, `1,753` entries, `13` `player_limb` items, `262,144/262,144` `B == 254` `_s.png`
  - `TheBack-BetterModel-Legacy.zip`: `892,601 B (0.85 MB)`, `91` overrides (`missing_models=0`)
  - `TheBack-Shaders-Cinema-GL43.zip`: `3,780,965 B (3.61 MB < 15 MB)`
  - `TheBack-Shaders-Compat-GL41.zip`: `3,772,262 B (3.60 MB < 15 MB)`
  - `GLSL_MATRIX_PASS: 542 shader variants compiled with 0 errors, 0 warnings`
  - `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`
- **Task 8.3 Clean Headless Deploy Smoke (`run/release-smoke/`, deleted afterward):** Boot 1 auto-installed `theback-datapack` (incl. `bypasses_cooldown.json`); Boot 2 `SELFTEST: PASS (all 6 Backrooms dimensions verified, light 0->12->0 confirmed)`, `NoClassDefFoundError=0`, `ClassNotFoundException=0`, `ERROR/SEVERE=0`, `[TheBack] WARN=0`, all 9 `dist/SHA256SUMS.txt` entries matched (`0` mismatches).
- **PR #13 CodeRabbit Review (`6512543665`, `2026-12-26T05:15:04Z`, `2 Major` + `5 Minor` inline + `3 Minor` / `1 Trivial` Architecture — ALL fixed):**
  - `5058958521` (Major, `docs/operator-guide.md`): Added complete 6-world `bukkit.yml` generator block before Section 2 first-restart instructions, flat-generator consequence, `level-name=world` default assumption, and smoke-test qualification.
  - `5058958529` (Minor, `docs/operator-guide.md`): Documented that `/spb reload` updates pack listener config only — connected players keep prior offer/policy and must rejoin.
  - `5058958533` (Minor, `docs/operator-guide.md`): Documented that `events.initial-delay-ticks` hot reload only shortens untouched levels (`1800 -> 3600` requires restart).
  - `5058958535` (Minor, `docs/player-guide.md`): Added standing-on-ground requirement (`Y > 57.5` and on ground) for Infinite Field exit.
  - `5058958537` (Minor, `README.md`): Added `### Prerequisites & Setup` before build commands (`JDK 25`, Node `24.x`, `glslangValidator`, pinned `upstream/`, `npm ci --prefix resourcepack`, clarifies `check-env` does not install).
  - `5058958540` (Minor, `models/build-bbmodels.mjs`, `models/test/bbmodel.test.mjs`, `tools/audit-release.mjs`): Bundled verbatim GPL-3.0 `LICENSE` + `CREDITS.txt` into `TheBack-BetterModel-Sources.zip` (verified via `javap` on `BetterModel.jar` that `ModelManagerImpl.importModels()` filters strictly to `.bbmodel`/`.ajmodel`) and enforced checks in both test and release auditor.
  - `5058958543` (Major, `tools/provision-exporter-server.sh`, `models/export-bettermodel-pack.sh`): Changed `node -` heredoc `process.argv.slice(1)` → `process.argv.slice(2)` (keeping `slice(1)` in PowerShell `node -e`); empirically verified both Bash and PS1 provisioners.
  - **Arch #1 (Maven cache SHA-256 pinning):** Pinned all 26 `.tools/server/libraries/` files (`12` JARs + `14` POMs) in `tools/exporter-deps.json` (`lockedFiles`), replaced dynamic POM traversal with strict verified provisioning + untracked-file/symlink pruning + ancestor-symlink guard, and added `stageVerifiedRuntime()` in `export-bettermodel-pack.{ps1,sh}`. *(Honest note: BetterModel's own runtime loader still fetches its internal relocated deps directly from Maven Central / `repo.redlance.org` into `export-run` at runtime, outside the persistent `.tools/server/libraries/` cache.)*
  - **Arch #2 (Loopback bind & process cleanup):** Set `server-ip=127.0.0.1`, `enable-query=false`, `enable-rcon=false` in all 4 `server.properties` writers; added `SIGINT`/`SIGTERM`/`SIGHUP`/`uncaughtException`/`exit` handlers, `STOP_GRACE_MS=15000`, `child.stdin.on("error", () => {})`, Bash trap exit-code preservation, and PS1 retry/warn cleanup.
  - **Arch #3 (Atomic `dist/` staging):** Added `/dist.staging*/` and `/dist.prev*/` to `.gitignore`, `--dist <dir>` CLI flag to `tools/audit-release.mjs`, and staging + audit-before-promote + rollback-in-trap/finally in `build.{ps1,sh}`.
  - **Arch #4 (JAR internal attribution):** Bundled root GPL-3.0 `LICENSE` into JAR root via `theback-plugin/build.gradle.kts` (`file("../LICENSE")`, preserving third-party `META-INF/LICENSE`) and audited `LICENSE`, `paper-plugin.yml`, and `datapack/pack.mcmeta` directly inside the shipped JAR.
  - **Verification:** `Stage 3 review` PASS (`0 BLOCKER, 0 MAJOR`; 4 minor defense-in-depth edge cases fixed), `bash -n` exit `0`, Git Bash + `pwsh` provisioners `26/26` cached, final `pwsh -NoProfile -File build.ps1` `2m9s` exit `0` (`RELEASE_AUDIT_PASS` on `dist.staging-2900`, promoted cleanly to `dist/`, `TheBack-plugin-0.1.0.jar = 2,447,254 B`, `TheBack-BetterModel-Sources.zip = 108,341 B`, `305/305` JUnit, `32/32` RP, `6/6` models, `10/10` shaders, `542` GLSL variants, `120/120 + 120/120` parity).

---

---

## Pending Human Visual QA Ledger

*(Consolidated checklist of every verification step requiring a live GUI Minecraft / Iris client.)*

### Phase 8 — Clean Release Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Clean `dist/` GUI walkthrough (vanilla `1.21.11` + Iris `1.21.11` `Cinema-GL43` / `Compat-GL41`):** Deploy only `dist/` artifacts + BetterModel `3.9.0` + ViaVersion/ViaBackwards; verify Overworld clean → suffocate → Fall Cutscene → Level 0 (warm yellow, shadows, crate, flashlight) → `/level poolrooms` (sky, water, shafts) → `/level level324` (9 cones, rust grass) → `/spb leave` (100% Overworld main + armor + offhand restore).
- [ ] **SkinWalker `_s.b == 254` live distortion & `player_limb` rendering:** Verify exported `TheBack-BetterModel-Pack.zip` (and `TheBack-BetterModel-Legacy.zip` on `1.21.1–1.21.3` if tested) renders SkinWalker player-skin limbs and head distortion cleanly in Iris `1.21.11`.

### Phase 7 — Live Cross-Version Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] See [`docs/cross-version-qa.md`](cross-version-qa.md): live client checks for `1.21.1` (ViaBackwards + Legacy + BetterModel-Legacy), `1.21.4` (`v1_21_4_to_8`), `1.21.11` (Vanilla + `Cinema-GL43` + `Compat-GL41`), `26.x` (ViaVersion `5.13.2+`, zero `trumpet*`), pack-decline/bad-hash GUI prompts, and Overworld cleanliness `(a)/(b)/(c)`.

### Phase 6G — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Bloom, VHS, warp, glitch, SkinWalker head & respawn static:** Verify Overworld stays 100% clean (zero bloom/CA/barrel/grain), 5-octave bloom on L0/L2/emergency lights, post-bloom L324 9 gas-station cones (incl. over `overlayState == 1` black screen), `1.4286×` barrel zoom + 51-tap motion blur skipping hand, overlays `1..5` (`you_cant_escape`, `creepy_face1/2`), L2 Z-twist warp, L324 green-wool glitch (`4.0`), SkinWalker `_s.b == 254/255` head distortion/shimmer, and respawn `overlayState == 6` player `StaticTimer`.

### Phase 6E & 6F — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **SSAO, puddles, glossy SSR, volumetrics, shell grass & birds:** Verify L1 `Y=21` & L324 `Y=1`/`65` wet puddles (`20×` HDR reflections, dry gas-station interior `x∈(33,56), z∈(0,27)`), glossy `Mat 22/23/25/26` & LabPBR `ItemDisplay` SSR, Poolrooms 151-step sun shafts, L1 `Y=21.75` mist (un-fogged emergency lenses), InfField green & L324 rust 3D shell grass (no horizon seam), GL43 SSBO boid birds in front of distant terrain/poles without dark halos, GL41 procedural sky birds, and L324 lightning fog bypass.

### Phase 6D — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Poolrooms shadowmap, 6-phase sky & `composite0` water:** Verify `/level poolrooms` + 4× `/backroomsevent sunset` (`0.0 → 0.25 → 0.5 → 0.75 → 0.0`), checking smooth sky/clouds/sun/stars, L0 ceiling clip not clipping Poolrooms `Y >= 25`, cyan sunset water glow, 175-step SSR, zero `NaN` sparkles, shadow-masked triplanar caustics, `Mat 18` dry-pixel SSR, non-water translucency blending after `waterOverlay`, L324 `0.2×` dark water, and that vanilla `gbuffers_skytextured` sun/moon/stars quads do not bleed over the procedural Poolrooms sky.

### Phase 6C — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Voxel DDA, SSBO emitters & dual-cone flashlight:** Verify L0 warm yellow `(1.0, 0.9412, 0.3922)` + maze wall shadows with zero light leak, L0 blackout + `F` flashlight lag & dual-cone falloff, L2 blue tubes `(1.0, 1.0, 1.275)`, `ceiling_light` strip oriented along world X, red rotating `400°/s` emergency beacon (`type == 2`), `Compat-GL41` `colortex5` fallback, and zero runaway `emitterCount`.

### Phase 6B — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Multi-block PBR, `floor_tiling` handedness & 75-step POM:** Verify L0 `carpet_block` (`1.25×` normal-only) & `bricks` (`5×5` POM, no block-edge seam), L1 `concrete11` (`8×8` POM), L324 `road`/`pavement`/`floor_tiling` (confirm no double-flip on `floor_tiling` lighting orientation), `wooden_crate` (`depthMult=0.90` miss discard at `CRATE_FALLBACK=0` & Medium `POM_STEPS=32`), and `ItemDisplay` LabPBR props (`chain_fence`, `pillar`, `window`, `red_metal_casing`, `emergency_light`, `thin/tiny_fluorescent_light`) with unblended `colortex1..5`.

### Phase 6A — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Iris `1.21.11` skeleton load & 3× `R` reload:** Load `TheBack-Shaders-Cinema-GL43.zip` (and `Compat-GL41`) with `enableDebugOptions=true` in `config/iris.properties`; verify zero Iris errors/warnings in `logs/latest.log`, crisp untouched Overworld/Nether/End via `overworld/`, and all 6 Backrooms dimensions rendering cleanly with zero black/pink missing buffers.

### Phase 5 — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Smiler (`Billboard.VERTICAL` `2.75m`):** Run `/backroomsevent blackout` in Level 1 or `/spb summon smiler`; verify cylindrical vertical billboarding, `30t` fade-in, `Brightness(15, 15)` emissive glow, LOS glitch audio + `theback:smiler` damage starting at `20t` (`>= 0.25f`) and stopping when the decaying `glitchTimer` falls below `0.25f` (not immediately when LOS breaks), and `20t` stare dispel with flashlight ON.
- [ ] **Walker (BetterModel `3.9.0` 52-bone rig + 6-leg IK):** With BetterModel `3.9.0` + generated pack installed, run `/spb summon walker`, hold a `BONE` in main hand, and verify 6-leg parabolic gait, wall/ceiling climbing via 26-ray tilt, fullbright `eyes`, `walker_footstep` sounds, and `< 2 ms` MSPT overhead.
- [ ] **SkinWalker (2 clients, with & without Simple Voice Chat):** Run `/skinwalker <p1>` (and test organic L0 capture after 2 intercoms); verify `<p1>` gets the full 14s jumpscare (`overlayState 3/4/5` + `\uE000`/`\uE002`/`\uE003`), spectator camera lock, chat/command locks, and `t=100/135/300` taunts; verify `<p2>` sees live Mojang skin on `skin_walker_disguise` (note outer layers!) -> `220t` `transition` reveal (bone cracks, flicker, blackout, `skin_walker_final` 4-leg spider IK + chase audio) -> `1200t` release restoring `<p1>` cleanly, plus a 2nd `/skinwalker` capture and null-safe `/release`.
- [ ] **Optional Simple Voice Chat `0.8×` demonize voice:** With SVC installed, record `<p1>` speaking, verify normal playback while disguised and demonized + `0.8×` pitch-down in true form, and confirm loud voice (`dbToPerc >= 0.8`) triggers `FinalFormIdleGoal` notice.

### Phase 4 — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Full Vanilla `1.21.11` Walkthrough (L0 → L1 → L2 → Poolrooms → InfGrass → Overworld):** Enter with armor + offhand + hotbar items, suffocate, complete Fall Cutscene, open a `wooden_crate` (`1..3` backshrooms / `1` canned food + barrel open/close sounds, no empty bowl on eating backshroom), sprint to stamina `0` (`tired` + exhaustion + auto-resume at `201`), confirm `JUMP_STRENGTH=0` & silent carpet fall, descend L0→L1→L2→`300m`→Poolrooms, verify acid water (`"burned in Acid!"`) hurts ONLY at `0.25`/`0.75`, enter dark exit (`totalLight==0`)→InfGrass→climb exit→verify full Overworld inventory restored.
- [ ] **Overworld vs Backrooms footsteps & swimming:** Confirm Overworld wood/copper steps still play (once), unmuted woods (crimson/warped/bamboo/cherry) and copper grates/bulbs do NOT double-play, horses on wood do NOT double-play, Backrooms carpet/concrete/grass walk (`0.15f`) vs sprint (`1.0f`) play cleanly, and Backrooms swim audio plays with `+0.1f` boost.
- [ ] **Level 324 transitions & wool teleporters:** Run `/level level324`, test `YELLOW_WOOL` (`+64`), `RED_WOOL` (`-64`), optional `GREEN_WOOL` ramp (`level324-green-wool-ramp: true`), puddle teleport at `(300, 0)`→Poolrooms, and `red_dirt` exit (`>= 100m`)→InfGrass.
- [ ] **Death / `80t` auto-respawn / `youCantEscape`:** Die in Backrooms (and void death below `y=0`), confirm `keepInventory`, `80t` auto-respawn clamping `y<0` to spawn, `6000ms` `\uE001` Title + `theback:noescape`, and `6000..8000ms` static materialization without clobbering active `Level2Warp`.
- [ ] **`/backroomsevent` live audio & visual check:** Trigger `flicker`, `blackout`, `intercom`, `music`, `ambience` (incl. L2 `Level2Ambience` & L324 `ScreechSoundEvent` — **ensure all Level 324 players are at `y <= 60` before triggering `/backroomsevent ambience`**, since spawn is at `y = 65` and any player above `y = 60` suppresses the screech), `warp`, and `sunset` in-game; verify `L1 -> L324` `yaw -= 90` rotation reliability with `enable-level1-to-level324: true`.

### Phase 3 — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Overworld suffocation → 4-phase Level 0 Fall Cutscene:** Suffocate in sand in Overworld on a live `1.21.11` client; verify immediate `theback:glitch` + black screen, stash & clear at `40t`, smooth Fall camera rail (`60t` black screen lift, `theback:falling`), Phase 3 horizontal gaze across the carpet (`composeUpstreamCamera(83, 5, 100)`) with `"The Backrooms"` / `"A Mod By SpacePotato"`, and wakeup at `(1.5, 22, 1.5)` holding `flashlight_off`.
- [ ] **Flashlight beam, `F`/Right-Click toggle & wet check:** Toggle `flashlight_off ↔ flashlight_on` with click sound and moving light lease in Level 0; confirm wet ActionBar (`"Your flashlight got wet. It no longer works"`) + click sound in Poolrooms / Infinite Field.
- [ ] **Quit/restart/escape inventory durability:** Quit mid-Backrooms, restart server, rejoin (still in Backrooms with Backrooms inventory), then run `/spb leave` → confirm Overworld `main + armor + offhand` restored with zero duplication.
- [ ] **Level 0 blackout latch & copy chains:** Trigger `BLACKOUT` → `ON` in Level 0 and verify `fluorescent_light` stays permanently latched while `thin_fluorescent_light` recovers and `tiny_fluorescent_light` stays on.

### Phase 2 — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **`/level` teleport & terrain check across all 6 dimensions:** On a live `1.21.11` client, run `/level level0`, `level1`, `level2`, `poolrooms`, `inf_grass`, and `level324` and confirm solid spawn terrain, sky/no-sky, permanent L324 storm/thunder, and non-colliding `(0,25,0)` `ghost_ceiling_tile` in Level 0.
- [ ] **Visual structure spot-checks:** Confirm Level 2 west wall at `x=-1` is intact, Level 324 `gas_station` renders intact across all 8 chunks with zero protruding corner pillars, and `ItemDisplay` `Transformation` orientation looks accurate for `arrow1`, `big_pipe`, `emergency_light`, and `thin_fluorescent_light` (`180°` Y convention of `ItemDisplayTransform.NONE`).
- [ ] **NoteBlockCarrierGuard live right-click UX:** In Overworld, power/retune allocated `(wither_skeleton, 1..4)` / `(custom_head, 1..24)` pairs and confirm vanilla model + rising-edge mob-head sound (complementing Phase 0 `GuardProbePlugin` and Phase 2 unit tests).

### Phase 1 — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Overworld vanilla integrity check:** Load `TheBack-RP-v1_21_9_plus.zip` (+ BetterModel generated pack once exported) on a live `1.21.11` client in an Overworld world and verify barrels, diorite stairs, iron bars, sea lanterns, grass, stone, wood, and unpowered/melodic note blocks look 100% vanilla.
- [ ] **Smiler & Stamina overlay visual check:** Spot-check `smiler_{1,2,3}_a{01..10}` alpha ramp, `stamina_00..16` lightning-bolt composite frames, and `power_pole` 16-face cylinder rendering in-game.

### Phase 0 — Live GUI Checks (`PENDING_HUMAN_VISUAL_QA`)
- [ ] **Paper `26.4` + ViaBackwards `1.21.11` Iris test (Spike 1 Step 3):** Test whether a real `1.21.11` Fabric + Sodium + Iris client connecting via ViaBackwards `v5.x` to Paper `26.4` preserves `dimension.properties` / fallback, exact 23-bit `worldDay` with `worldTime=6000`, light propagation, and BetterModel `3.9.0` entity rigs. (`paperTarget = "1.21.11"` is locked as `provisional_afk_choice` until tested.)
- [ ] **Live Iris `1.21.11` `worldDay` bit decode + `/time` guard (Spike 1 Step 3.5 / Step 4):** Decode all 23 bits for `1048581` (`0x100005`), `1310725` (`0x140005`), and `8388607` (`0x7FFFFF`) with `worldTime == 6000`; verify `/time set 0` cancellation and `TimeSkipEvent` bypass cancellation.
- [ ] **Live `.dat` schema dump (Spike 1 Step 4b):** Join Paper `1.21.11-133`, equip helmet + offhand, write PDC string, run `player.saveData()`, inspect `.dat` for `BukkitValues."theback:restored_session_id"` (`StringTag`), `Dimension = minecraft:overworld`, and `equipment` compound (`EQUIPMENT_TAG`); repeat stripped-player save (empty armor/offhand).
- [ ] **Live Iris `1.21.11` GL 4.3 & GL 4.1 shader checks (Spike 2 Step 4):**
  - `R` shader reload ×3 without crash, stale SSBO count, or leak.
  - Inspect `patched_shaders/` (`enableDebugOptions=true`) for `SodiumTransformer.replaceMCEntity` (`in uint mc_Entity;` vs `in vec4 mc_Entity;` / `mc_Entity.x`).
  - Confirm `Iris.getCurrentDimension()` does not remap `theback:level0` (`enclosed_type.json`) to `OVERWORLD` or `END`.
  - Confirm seamless `8×8` `textureGrad` tiling, `voxelImg` + SSBO `emitterCount > 0`, and `>= 60 FPS` shell grass on Sodium + Iris.
  - Load GL 4.1 Compat pack, press `R`, confirm zero Iris `ERROR`/`WARN` lines.
- [ ] **Live BetterModel `3.9.0` + Core multi-pack stacking & viewer-driven bone evaluation (Spike 3 Step 2):** Push `[Core, BetterModel]` (`replace = false`, namespace `theback_models`) to a real `1.21.11` client; verify simultaneous custom `note_block` textures and animated bone transforms (closing headless `rotEval=0 posEval=0` lazy-eval caveat).
- [ ] **Live `ItemDisplay` chunk density FPS benchmark (Spike 3 Step 3):** Place 64 and 128 `ItemDisplay` decals in one `16×16` chunk; record FPS in vanilla `1.21.11` and Sodium + Iris `1.21.11` to confirm `decalTripwireThresholdPerChunk = 64`.
- [ ] **Live `NoteBlockCarrierGuard` human right-click UX:** With a real client connected on Paper `1.21.11-133`, verify right-click tuning into/away from allocated pairs while powered, skull placement above an already-powered `note_block[note=1]`, and audible vanilla mob-head rising-edge sounds (complementing headless `GuardProbePlugin` event-bus proof using a dynamic `Player` proxy).
- [ ] **Capture the 4 Phase 0 proof screenshots** (instructions in [`docs/screenshots/phase-0/README.md`](screenshots/phase-0/README.md)):
  - [ ] `docs/screenshots/phase-0/spike1-worldday-iris.png`
  - [ ] `docs/screenshots/phase-0/spike2-voxel-ssbo-pbr.png`
  - [ ] `docs/screenshots/phase-0/spike2-overworld-clean.png`
  - [ ] `docs/screenshots/phase-0/spike3-bettermodel-multipack.png`
