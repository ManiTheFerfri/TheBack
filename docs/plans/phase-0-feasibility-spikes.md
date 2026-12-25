# Phase 0 — Feasibility Spikes & Architecture Lock

> **For agentic workers:** Load `docs/plans/PLAN.md` and THIS file only. Phase 0 builds throwaway proofs under `run/spike1..3/` (deleted or kept outside `theback-plugin/` after locking `docs/phase-0-decisions.json`) so Phases 1–8 hit **zero** surprises.

**Goal:** Install `.tools/glslangValidator.exe`, empirically resolve all **15 locked fields** in `docs/phase-0-decisions.json` (6 core architectural switches, 4 carrier/collider parameters, and 5 empirical probe records) on real Paper + BetterModel `3.7+` + Iris `1.21.11` (`enableDebugOptions=true` in `config/iris.properties`), and write `docs/phase-0-decisions.json` and `docs/phase-0-spike-report.md` backed by real screenshots.

**Architecture:** Three isolated spikes (Paper/Dimensions/`worldDay`, Iris Core-Profile GLSL, BetterModel `3.7+`/Carriers) plus toolchain verification.

**Tech Stack:** PowerShell (`pwsh`), Java 25.0.2 LTS, Node v24.22.1, Paper (`26.4`/`26.3` & `1.21.11`), ViaVersion `5.13.2+` / ViaBackwards `v5.x`, BetterModel `3.7+`, Fabric `1.21.11` + Sodium + Iris, Khronos `glslangValidator`.

**Spec:** [`project.md`](../../project.md) §1.2, §4, §5, §8.1, §8.3, §11.2, §11.3, §14 (Phase 0).

---

### Task 0.1: Local Toolchain Setup (`.tools/glslangValidator.exe` & Environment Check)

**Files:**
- Create: `.tools/glslangValidator.exe` (gitignored via `.gitignore` `/.tools/`)
- Create: `tools/check-env.ps1` and `tools/check-env.sh` (Linux/macOS parity for Phase 8 `build.sh`!)
- Test: `pwsh -File tools/check-env.ps1`

**Interfaces:**
- Consumes: Pre-installed Java 25.0.2 LTS and Node v24.22.1; local proxy `http://127.0.0.1:10808` if GitHub times out.
- Produces: `.tools/glslangValidator.exe` usable by `tools/glsl-matrix-check.sh` in Phase 6, and `tools/check-env.ps1` verifying Java 25, Node 24, `glslangValidator`, and `upstream/` commit `0c46c83`.

**Upstream References:** None (toolchain setup; `upstream/` must be at `0c46c8301fc512c318ac93e23b669355b7d4b180`).

- [ ] **Step 1: Write `tools/check-env.ps1` and `tools/check-env.sh` (failing test before `.tools/glslangValidator.exe` exists)**

`tools/check-env.ps1`:
```powershell
Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

$javaVer = (& java -version 2>&1 | Select-Object -First 1)
if ($LASTEXITCODE -ne 0 -or $javaVer -notmatch 'version "25\.') { throw "Expected Java 25 (exit=$LASTEXITCODE), got: $javaVer" }

$nodeVer = (& node -v)
if ($LASTEXITCODE -ne 0 -or $nodeVer -notmatch '^v24\.') { throw "Expected Node v24.x (exit=$LASTEXITCODE), got: $nodeVer" }

$glslang = Join-Path $PSScriptRoot "..\.tools\glslangValidator.exe"
if (-not (Test-Path $glslang)) { throw "Missing $glslang" }
$glslVer = (& $glslang --version 2>&1 | Select-Object -First 1)
if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($glslVer)) {
    throw "glslangValidator --version failed (exit=$LASTEXITCODE, output='$glslVer')"
}

$upstreamHead = (& git -C (Join-Path $PSScriptRoot "..\upstream") rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or $upstreamHead -ne "0c46c8301fc512c318ac93e23b669355b7d4b180") {
    throw "Unexpected upstream HEAD (exit=$LASTEXITCODE): $upstreamHead"
}

Write-Host "ENV_OK: $javaVer | Node $nodeVer | $glslVer | upstream=$upstreamHead"
```

Create matching POSIX `tools/check-env.sh` (`#!/usr/bin/env bash`, `set -euo pipefail`, verifying `java -version` `25.`, `node -v` `v24.`, `command -v glslangValidator` + non-empty `glslangValidator --version`, and `upstream` `HEAD == 0c46c8301fc512c318ac93e23b669355b7d4b180`). *(The executable git mode bit is set in Step 5 after `git add`!)*

- [ ] **Step 2: Run `tools/check-env.ps1` and verify it fails on missing `.tools/glslangValidator.exe`**

Run: `pwsh -File tools/check-env.ps1`
Expected: FAIL with `Missing ...\tools\..\.tools\glslangValidator.exe`

- [ ] **Step 3: Download Khronos `glslang` Windows binary into `.tools/`**

Run (PowerShell; automatically tries direct then `http://127.0.0.1:10808` proxy):
```powershell
New-Item -ItemType Directory -Force .tools | Out-Null
$url = "https://github.com/KhronosGroup/glslang/releases/download/main-tot/glslang-main-windows-x86_64-release.zip"
$zip = ".tools/glslang.zip"
try {
    Invoke-WebRequest -Uri $url -OutFile $zip -TimeoutSec 20
} catch {
    Invoke-WebRequest -Uri $url -OutFile $zip -Proxy "http://127.0.0.1:10808" -TimeoutSec 60
}
Expand-Archive -Path $zip -DestinationPath ".tools/glslang-extract" -Force
$exe = Get-ChildItem -Path ".tools/glslang-extract" -Filter "glslangValidator.exe" -Recurse | Select-Object -First 1
if (-not $exe) { throw "glslangValidator.exe not found inside archive" }
Copy-Item $exe.FullName ".tools/glslangValidator.exe" -Force
Remove-Item -Recurse -Force ".tools/glslang-extract", $zip
```

- [ ] **Step 4: Run `tools/check-env.ps1` and validate `tools/check-env.sh` syntax**

Run: `pwsh -File tools/check-env.ps1; if (Get-Command bash -ErrorAction SilentlyContinue) { bash -n tools/check-env.sh; if ($LASTEXITCODE -ne 0) { throw "check-env.sh syntax error" } }`
Expected: `ENV_OK: java version "25.0.2" ... | Node v24.22.1 | Glslang Version: ... | upstream=0c46c8301fc512c318ac93e23b669355b7d4b180` and zero syntax errors in `tools/check-env.sh`.

- [ ] **Step 5: Commit `tools/check-env.ps1` and `tools/check-env.sh` (NEVER commit `.tools/`)**

```powershell
git status --short
git add tools/check-env.ps1 tools/check-env.sh
git update-index --chmod=+x tools/check-env.sh
git commit --no-verify -m "chore: add PowerShell and Bash environment verification scripts for Java 25, Node 24, and glslangValidator"
```

**Task Test:** `pwsh -File tools/check-env.ps1` exits `0` and prints `ENV_OK:`, and `bash -n tools/check-env.sh` (when Bash is available) exits `0`.

**Task Review Checklist:**
- [ ] `.tools/glslangValidator.exe` is NOT tracked by git (`git status --ignored` confirms `.tools/` ignored).
- [ ] `glslangValidator.exe --version` succeeds on Windows without missing DLLs.
- [ ] Commit author/committer is strictly `Mani Keikhosravi <darkking7055@gmail.com>` with zero co-author trailers.

---

### Task 0.2: Spike 1 — Paper Platform (`26.3/26.4` vs `1.21.11`), Custom Dimension Codec, Light Propagation & `worldDay` Cross-Version Proof

**Files:**
- Create (throwaway under gitignored `run/spike1/`):
  - `run/spike1/datapack/pack.mcmeta`
  - `run/spike1/datapack/data/theback/dimension_type/enclosed_type.json`
  - `run/spike1/datapack/data/theback/worldgen/biome/level0_biome.json`
  - `run/spike1/datapack/data/theback/dimension/level0.json`
  - `run/spike1/spike-plugin/` (minimal single-file `Spike1Plugin.java` + `build.gradle.kts`)
- Output evidence: `docs/phase-0-spike-report.md` (Spike 1 section)
- Create: `docs/step-sound-mute-map.json` (committed artifact — the exhaustive `Material → vanilla step sound event` table for the locked `paperTarget`, consumed by Phase 1's resource-pack mute set and Phase 4's `FootstepManager` replay set!)

**Interfaces:**
- Consumes: Paper `26.4` (or latest `26.3`/`26.4`) AND Paper `1.21.11` server jars, ViaVersion `5.13.2+`, ViaBackwards `v5.x`, real `1.21.11` Iris client + `26.x` client, and Task 0.3 Steps 1–2's minimal `worldDay` debug shader pack (build Task 0.3 Steps 1–2 before executing Step 3.5 below).
- Produces: Verified answers for `paperTarget`, `datapackFormat`, `paperLightPropagation`, and `worldDayCrossVersion`, plus `docs/step-sound-mute-map.json` (the `Material → vanilla step sound event` table used to keep the muted step-sound set and the server-side replay set EXACTLY equal).

**Upstream References:**
- `upstream/src/main/resources/data/spb-revamped/dimension_type/level0_type.json:1-26`
- `upstream/src/main/resources/data/spb-revamped/worldgen/biome/base_backrooms_biome.json:1-42`
- `project.md` §5.1, §5.2, §11.2, §14 (Phase 0 Spike 1).

- [ ] **Step 1: Prepare the `1.21.11` (DP `94.1`) AND `26.x` (DP `121.0`/`129.0`) candidate `dimension_type` + `biome` JSONs**

Inspect the exact `minecraft` default `overworld` `dimension_type` and `plains` `biome` codec inside the downloaded Paper jar (`javap` / extracting `data/minecraft/dimension_type/overworld.json` from the server jar via `jar tf` + `unzip`) so you NEVER guess field names!
Write `enclosed_type.json` with:
- `has_skylight: false`, `min_y: 0`, `height: 384`, `logical_height: 384`, `ambient_light: 0.0`, `coordinate_scale: 1.0`, `has_ceiling: false`, `infiniburn: "#minecraft:infiniburn_end"`, `monster_spawn_block_light_limit: 0`, `monster_spawn_light_level: {"type":"minecraft:uniform","value":{"min_inclusive":0,"max_inclusive":0}}`
- **`1.21.11` Environment Attributes (`attributes` map):** note that `1.21.11` replaced the removed top-level `dimension_type` fields (`bed_works`, `piglin_safe`, `has_raids`, `respawn_anchor_works`, `natural`, `water_evaporates`) with entries inside the `attributes` map — author those gameplay rules inside `attributes` matching the exact schema extracted from the Paper jar's `data/minecraft/dimension_type/overworld.json`!
- **`has_fixed_time: false`** (CRITICAL — never set `true` or `worldTime` locks to `0` in Iris!)
- `skybox: "none"`, `cardinal_light: "default"` (plus `timelines` / `default_clock` matching the exact schema extracted from the Paper jar).
Write `level0_biome.json` with `has_precipitation: false`, `downfall: 0.0`, `temperature: 0.8`, `water_color: 4159204`, `water_fog_color: 329011`, and place `fog_color: 0`, `sky_color: 0`, and silent `mood_sound` (`theback:silence` or empty ambient sounds) under the exact **`1.21.11` Environment Attributes (`attributes` / `effects`)** keys extracted from the Paper jar's `plains` biome codec (do NOT hardcode removed legacy top-level biome `effects` fields!).

- [ ] **Step 2: Write minimal `Spike1Plugin.java` testing 5 runtime behaviors**

In `run/spike1/spike-plugin/src/main/java/com/theback/spike/Spike1Plugin.java`:
1. **`bukkit.yml` generator binding (`paper-plugin.yml` vs `plugin.yml`):** **`paper-plugin.yml` has NO top-level `load: STARTUP` key** (top-level `load: STARTUP` is a Bukkit `plugin.yml` key only). *(Phase 0 correction: empirically, Paper `1.21.11-133` **does** accept top-level `load: STARTUP` in `paper-plugin.yml` and binds `bukkit.yml` `worlds.world_theback_level0.generator` directly.)* Probe whether `bukkit.yml` `worlds.world_theback_level0.generator: TheBack:spike1` resolves `JavaPlugin#getDefaultWorldGenerator` via `paper-plugin.yml` or requires `plugin.yml` with `load: STARTUP` (Paper loads datapack `LevelStem`s in `PaperWorldLoader#loadInitialWorlds` before `POSTWORLD`, naming worlds `<level-name>_<namespace>_<path>`; `CraftServer#createWorld`/`WorldCreator.ofKey` cannot attach a Java generator to a datapack stem with a custom `dimension_type` and refuses on STARTUP). Defer `Bukkit.getWorld(NamespacedKey.fromString("theback:level0"))` access via **`WorldLoadEvent`** when running at `STARTUP` (worlds are not yet loaded during `onEnable()`), confirm `world.getGenerator()` is our stub (`GOLD_BLOCK` floor at `y=19`, `GLASS` ceiling at `y=25`), and record the exact descriptor (`paper-plugin.yml` vs `plugin.yml`) and world key in `docs/phase-0-decisions.json` (`bukkitYmlWorldKeys`).
2. **`NoteBlockCarrierGuard` Strategy A + rising-edge vanilla note probe:** In `minecraft:overworld`, register the guard for **ONLY the 28 manifest-allocated `(instrument, note)` pairs** (e.g. `custom_head:1..24` + `wither_skeleton:1..4` — NOT all 120 mob-head pairs; the other 92 unallocated mob-head pairs stay untouched!): in `BlockPhysicsEvent`, evict stale `wasPowered` entries BEFORE checking `isAllocatedCarrierPair` (plus `BlockBreakEvent`/`ChunkUnloadEvent` cleanup), belt-and-suspenders clear `nb.setPowered(false)` (`applyPhysics=false`) if `nb.isPowered()` is observed on an allocated pair, cancel physics on the 28 allocated pairs outside Backrooms, and manually trigger the vanilla mob-head note sound on rising redstone edge (`!wasPowered && block.isBlockIndirectlyPowered()`); also clear `nb.setPowered(false)` (`applyPhysics=false`, seeding `wasPowered` if indirectly powered) on Overworld `PlayerInteractEvent` right-click tune (`!player.isSneaking()` or hands empty) into an allocated pair and on `BlockPlaceEvent` placing a mob head/skull at `y+1` above an already-powered allocated pair. Verify ALL of the following on an actually allocated pair (e.g. `wither_skeleton` skull at `y+1`, `note=1` or `custom_head, 1`): (a) power at `note=1` → `powered` stays `false`, rendered model stays vanilla `minecraft:block/note_block`, and vanilla mob-head note sound plays on the rising edge; (b) power at `note=0` → right-click tune to allocated `note=1` → confirm `powered == false`, vanilla model, and vanilla tune sound; (c) place skull at `y+1` above an already-powered `note_block[note=1]` → confirm `powered == false` and vanilla model; (d) power at `note=1` → retune to `note=0` → unpower → retune back to `note=1` → repower plays the rising-edge sound again (proving `wasPowered` was evicted while unpowered at `note=0`!); (e) an unallocated mob-head pair (`creeper, 1` or `wither_skeleton, 24`) is NOT cancelled and powers normally; (f) remove the head at `y+1` and record instrument-update behavior. Record `noteBlockGuardVerified: true` in `docs/phase-0-decisions.json`.
3. On `/spike1 light`: place `minecraft:light[level=15]` at `(0, 21, 0)` with `block.setBlockData(lightData, true)`, read `world.getBlockAt(3, 21, 0).getLightFromBlocks()` on next tick (expect `12`!). Then restore `AIR`, read on next tick (expect `0`!). Log `LIGHT_API_RESULT=<onLight>,<offLight>`.
4. On `/spike1 worldday <value>`: `world.setGameRule(GameRules.ADVANCE_TIME, false); world.setFullTime(0);` (with `relative=false` Paper sends `dayTime - dayTime % 24000 + timeOffset`, so zeroing base day keeps offsets clean!), then compute `long day = Integer.parseInt(args[1]); player.setPlayerTime(day * 24000L + 6000L, false);` and schedule a 20-tick repeating task re-asserting `setPlayerTime`. Also register a `PlayerCommandPreprocessEvent` listener cancelling `/time` in `theback:level0` AND a `TimeSkipEvent` listener cancelling time skips for `theback:*` worlds. Paper's `CraftWorld#setFullTime` fires a `TimeSkipEvent` (`SkipReason.CUSTOM`) for every call and returns before changing time when cancelled, so exempt the spike's own reset: set a `static volatile boolean spikeResetInProgress = true;` around the `world.setFullTime(0)` call in a `try/finally` and have the `TimeSkipEvent` listener `return` early while that flag is set (filtering by `SkipReason` cannot separate the spike's reset from other plugin calls).
5. Test ALL THREE `/spike1 worldday` inputs and verify each decoded bit pattern:
   - `1048581` (`0x100005`): `levelId=1` (bits `20..22 = 1`), **`flashlightOn=0` (bit `18` clear)**, `lightState=0`, `overlayState=0`, `glitchTimer=0`, `warpAngle=5` (bits `0..7 = 5`).
   - `1310725` (`0x140005`): `levelId=1` (bits `20..22 = 1`), **`flashlightOn=1` (bit `18` set)**, `lightState=0`, `overlayState=0`, `glitchTimer=0`, `warpAngle=5`.
   - `8388607` (`0x7FFFFF`): all 23 bits `0..22` set (`1`).

- [ ] **Step 3: Boot Paper `26.4` (or `26.3`) with Java 25 + ViaBackwards `v5.x` + BetterModel `3.7+` + Spike 1**

1. Verify zero datapack codec errors in `logs/latest.log`.
2. Verify `theback:level0` generates our stub `ChunkGenerator` blocks (`GOLD_BLOCK` at `y=19`) AND has `has_skylight = false` (`skyLight == 0` under open air).
3. Run `/spike1 light`: verify `LIGHT_API_RESULT=12,0`. If `API_SET_BLOCK_DATA` leaves stale light (`!= 12,0`), immediately test the candidate Moonrise/NMS light-engine call in `/spike1 light-nms` and record `LIGHT_NMS_RESULT=12,0` (`paperLightPropagation = "PAPER_NMS_ENGINE"`).
4. Install BetterModel `3.7+` (`namespace: theback_models`) with one minimal test `.bbmodel` rig (e.g. a 2-bone cube or `walker.geo.json` smoke model) and verify spawning/rendering a BetterModel `EntityTracker` on a `Husk` carrier through the `1.21.11` ViaBackwards client BEFORE locking `paperTarget` (confirming zero packet/entity-metadata errors like BetterModel `2.x` `#445`).
5. Connect a real **`1.21.11` Fabric + Sodium + Iris** client (build Task 0.3 Steps 1–2's minimal `worldDay` debug shader pack first and activate it on the client before running this check) through ViaBackwards `v5.x` to the `26.x` server:
   - Teleport to `theback:level0`.
   - Verify that `dimension.properties` routes `minecraft:overworld` to `overworld/` while unmapped `theback:level0` cleanly falls back to root `shaders/` and decodes `levelId == 1` (Spike 2 intentionally leaves `theback:level0` unmapped to test root `shaders/` fallback cleanly).
   - Run `/spike1 worldday 1048581` (`0x100005`, bit 18 clear), `/spike1 worldday 1310725` (`0x140005`, bit 18 set), and `/spike1 worldday 8388607` (`0x7FFFFF`) — verify visually on the Iris debug bar that `worldDay` matches **every single bit** for all three inputs and `worldTime == 6000` (does NOT drift or reset to 0).
   - Run `/time set 0` as op with the command listener enabled — verify cancellation + heartbeat preserves `worldDay` (the command never executes, so it cannot also exercise `TimeSkipEvent`). Then bypass the command listener (temporarily unregister it, or call `World#setTime`/`setFullTime` directly) and verify `TimeSkipEvent` fires and is cancelled for `/time set`, `/time add`, and `World#setTime`/`setFullTime` on `theback:level0`.

- [ ] **Step 4: Repeat Steps 3.1–3.5 on Paper `1.21.11` running on Java 25 + ViaVersion `5.13.2+` + BetterModel `3.7+`**

1. Confirm Paper `1.21.11` boots cleanly on Java 25.0.2 LTS (no JVM crash/ASM failure).
2. Connect native `1.21.11` Iris client directly AND connect a `26.x` client via ViaVersion `5.13.2+` (verifying BetterModel `3.7+` rig rendering on both!).
3. Compare results against Step 3 and decide `paperTarget`:
   - If Paper `26.x` + ViaBackwards passed 100% of checks (zero dimension, `worldDay`, light, or BetterModel `3.7+` rig breakage for `1.21.11` Iris clients), choose `26.4` (or `26.3`).
   - If ViaBackwards broke ANY of `worldDay`, `dimension.properties` + fallback, or BetterModel `3.7+` rig rendering for `1.21.11` Iris clients, choose `1.21.11` (Java 25).

- [ ] **Step 4b: Real-server `.dat` schema probe (locks C1/m3 in Phase 3):** join the locked `paperTarget` Paper server, equip identifiable items in armor (e.g. helmet) and offhand slots, set a PDC string via `player.getPersistentDataContainer().set(key, PersistentDataType.STRING, uuid)`, call `player.saveData()`, and dump the `.dat` NBT tree. Confirm `BukkitValues."theback:restored_session_id"` is a `StringTag` (NOT `PublicBukkitValues`), `Dimension` is present and equals `minecraft:overworld`, and cleanly distinguish whether the equipped armor/offhand items appear under the `equipment` compound (`head`/`chest`/`legs`/`feet`/`offhand` → `"EQUIPMENT_TAG"`) or `Inventory` slots `100..103`/`-106` (`"INVENTORY_SLOTS"`). Then perform a second stripped-player save (clear armor + offhand and call `player.saveData()` again) and dump `.dat` to verify empty-equipment behavior relied on by Phase 3, stop, and record both `playerDataVersion` (`DataVersion`) and `playerEquipmentSchema` in `docs/phase-0-decisions.json`.

- [ ] **Step 5: Emit `docs/step-sound-mute-map.json` (the exact `Material → vanilla step sound event` table for the locked `paperTarget`)**

**WHY:** Phase 1's resource pack mutes exactly TWO vanilla footstep events (`block.wood.step` and `block.copper.step`) so the Backrooms `note_block` / waxed-copper carriers never double-play, and Phase 4's `FootstepManager` replays them in every non-Backrooms world. Vanilla `1.21.11` defines **`109`** `block.*.step` footstep events (`110` distinct values in `docs/step-sound-mute-map.json` incl. `minecraft:intentionally_empty` ×4 across `1,166` block materials; measured in Phase 0 Spike 1 Step 5, replacing provisional `136`), and **`25`** further wood/copper-family step events are NOT muted (`block.nether_wood.step`, `block.bamboo_wood.step`, `block.cherry_wood.step`, `block.bamboo.step`, `block.azalea.step`, `block.azalea_leaves.step`, `block.flowering_azalea.step`, `block.cherry_leaves.step`, `block.cherry_sapling.step`, `block.mangrove_roots.step`, `block.muddy_mangrove_roots.step`, `block.nether_sprouts.step`, `block.hanging_roots.step`, `block.roots.step`, `block.moss.step`, `block.moss_carpet.step`, `block.chiseled_bookshelf.step`, `block.hanging_sign.step`, `block.copper_bulb.step`, `block.copper_grate.step`, `block.copper_golem_statue.step`, `block.shelf.step`, `block.bamboo_wood_hanging_sign.step`, `block.cherry_wood_hanging_sign.step`, `block.nether_wood_hanging_sign.step`) — plus the entity-only `entity.horse.step_wood`. A material-family heuristic would therefore **double-play** the vanilla step for crimson/warped/bamboo/cherry woods, copper grates & bulbs, azalea/moss/leaves, signs, shelves and chiseled bookshelves. The mute set and the replay set MUST be derived from the real per-block step event.

**HOW:** enumerate EVERY `org.bukkit.Material` that is a block and resolve the vanilla step sound event of its default block state:
- Preferred (NMS available on the locked target): `net.minecraft.world.level.block.Blocks.<X>.defaultBlockState().getSoundType().getStepSound()` → `Holder<SoundEvent>` → `value().location()` (returns `net.minecraft.resources.Identifier` in 1.21.11, not `ResourceLocation`) → e.g. `minecraft:block.wood.step`. (The `paperLightPropagation` decision already establishes whether the NMS surface is usable.)
- Fallback (no NMS): the spike's own explicit `SoundType → step event` table for the `wood`, `copper`, `nether_wood`, `bamboo_wood`, `cherry_wood`, `chiseled_bookshelf`, `copper_grate`, `copper_bulb`, `copper_golem_statue`, `moss`, `moss_carpet`, `azalea`, `azalea_leaves`, `flowering_azalea`, `cherry_leaves`, `cherry_sapling`, `mangrove_roots`, `muddy_mangrove_roots`, `nether_sprouts`, `hanging_roots`, `roots` and `hanging_sign` families — every other family keeps its vanilla sound and is therefore never muted and never replayed.

Write `docs/step-sound-mute-map.json` as a flat `{ "minecraft:oak_planks": "minecraft:block.wood.step", ... }` object covering EVERY block material (materials with no step sound map to `null`), then **validate**:
1. Every value in the map exists in the locked target jar's `assets/minecraft/sounds.json`, AND the number of DISTINCT step events in the map equals the footstep-event count **measured from that same jar** (`1.21.11` → measured **`109`** `block.*.step` events; `110` distinct values in `docs/step-sound-mute-map.json` incl. `minecraft:intentionally_empty` ×4 across `1,166` block materials; `26.x` → recount). Print both numbers in the task log; if the measurement disagrees with this plan, the **measured** number wins and this document is corrected in the same commit.
2. `block.wood.step` and `block.copper.step` are both present.
3. **Replay set == mute set == exactly `{minecraft:block.wood.step, minecraft:block.copper.step}`.** The replay set is what Phase 4 is allowed to broadcast: NONE of the non-muted wood/copper-family events listed above may enter it (they stay vanilla — muted nowhere, replayed nowhere). The **map itself must still record those events faithfully** — validation 4 depends on it — so “absent from the replay set” must never be written as “absent from the map”. Verify the list against the jar too: if the jar defines further wood/copper-family step events, add them to the list above and re-run this validation.
4. The map's `block.wood.step` / `block.copper.step` material sets are non-empty and contain the expected representatives (`minecraft:oak_planks` → `block.wood.step`, `minecraft:note_block` → `block.wood.step`, `minecraft:copper_block` → `block.copper.step`), AND the non-muted representatives are present in the **map** while excluded from the **replay set** (`minecraft:copper_grate` → `block.copper_grate.step`, `minecraft:crimson_planks` → `block.nether_wood.step`).

**Task Test:** Server log shows zero datapack errors; light propagation passes either `LIGHT_API_RESULT=12,0` (when `paperLightPropagation == "API_SET_BLOCK_DATA"`) OR `LIGHT_NMS_RESULT=12,0` via the chosen NMS light-engine method (when `paperLightPropagation == "PAPER_NMS_ENGINE"`); BetterModel `3.7+` test rig renders cleanly on the `1.21.11` client; and real `1.21.11` Iris client screenshots show exact decoded `worldDay` bits for `1048581` (`0x100005`, bit 18 clear), `1310725` (`0x140005`, bit 18 set), and `8388607` (`0x7FFFFF`) + `worldTime == 6000`.

**Task Review Checklist:**
- [ ] `has_fixed_time` is `false` (NEVER `true`).
- [ ] `theback:level0` has `skyLight == 0` and plays ZERO vanilla cave-ambience sounds.
- [ ] `ChunkGenerator` actually runs for `theback:level0` (not overwritten by flat placeholder).
- [ ] Light propagation was measured via `getLightFromBlocks()` on a neighbor block (`12 → 0`), not assumed.

---

### Task 0.3: Spike 2 — Iris `1.21.11` Core-Profile (`#version 430 core` & `#version 410 core`) Proof Pack

**Files:**
- Create (throwaway under `run/spike2/TheBack-Spike2-GL43/` and `run/spike2/TheBack-Spike2-GL41/`):
  - `shaders/shaders.properties`
  - `shaders/dimension.properties`
  - `shaders/block.properties`
  - `shaders/lib/consts.glsl`
  - `shaders/begin.csh`
  - `shaders/shadow.vsh`, `shaders/shadow.fsh`, `shaders/shadowcomp.csh`
  - `shaders/gbuffers_terrain.vsh`, `shaders/gbuffers_terrain.fsh`
  - `shaders/deferred.vsh`, `shaders/deferred.fsh`
  - `shaders/composite.vsh`, `shaders/composite.fsh`
  - `shaders/final.vsh`, `shaders/final.fsh`
  - `shaders/overworld/final.vsh`, `shaders/overworld/final.fsh`
- Output evidence: Real Iris `1.21.11` screenshots + clean `patched_shaders/` dump check (Iris `enableDebugOptions=true`).

**Interfaces:**
- Consumes: `.tools/glslangValidator.exe`, Prism/Modrinth Fabric `1.21.11` + Sodium + Iris (`enableDebugOptions=true` in `config/iris.properties`), Spike 1 server.
- Produces: Verified `irisCustomTextureMode` (`CUSTOM_TEXTURE_GLOBAL`), confirmed working `image.voxelImg` (`r32ui`) + `bufferObject.0` + `at_midBlock` + `mc_midTexCoord` + `textureGrad` + `lightningBoltPosition.w` + shell-raymarched grass FPS + GL 4.1 load.

**Upstream References:** `project.md` §11.2, §11.3, §11.4, §11.5 (A & C).

- [ ] **Step 1: Create the minimal GL 4.3 `shaders.properties` testing all required Iris features**

```properties
iris.features.required = CUSTOM_IMAGES SSBO COMPUTE_SHADERS REVERSED_CULLING BLOCK_EMISSION_ATTRIBUTE PER_BUFFER_BLENDING
shadow.culling = reversed
voxelizeLightBlocks = true
oldHandLight = false
oldLighting = false
separateAo = true

# GLSL 4.30 §8.12: imageAtomicOr strictly requires 32-bit r32ui (NEVER r16ui!)
image.voxelImg = voxelSampler RED_INTEGER r32ui unsigned_int true false 128 64 128
bufferObject.0 = 16384

# Iris Enhanced Custom Texture syntax (no <stage> token; Iris ProgramSamplers only intercepts
# built-in sampler names under texture.<stage>.*, never arbitrary custom uniform names!)
customTexture.vhsNoiseTex = textures/vhs_noise.png
```
And write `shaders/block.properties` so Spike 2 harvests `minecraft:light` emitters (`emitterCount > 0` in the Task Test) and tags the `8×8` atlas-tiling test block:
```properties
block.102 = minecraft:light
block.202 = minecraft:gold_block
```
Copy `upstream/src/main/resources/assets/spb-revamped/textures/shaders/vhs_noise.png` into `shaders/textures/vhs_noise.png`.

- [ ] **Step 2: Write minimal `#version 430 core` shaders proving all 7 Iris primitives**

1. **`begin.csh`** (`layout(local_size_x = 1) in;` + **`const ivec3 workGroups = ivec3(1, 1, 1);`** — MANDATORY so Iris does NOT dispatch screen-sized `workGroupsRender`!): resets `emitterCount = 0u;` every frame before `shadow.vsh` runs.
2. **`shadow.fsh`** declares `const float voxelDistance = 64.0; const float shadowDistance = 160.0;` (kept in `shadow.fsh` for centralized clarity; Iris `1.21.11` scans all `ProgramId.values()` after `JcppProcessor`); **`shadow.vsh`** (include `/lib/consts.glsl` in both) contains `layout(r32ui) uniform uimage3D voxelImg;` and the voxelization code, gated strictly to terrain `renderStage` (`MC_RENDER_STAGE_TERRAIN_SOLID` / `CUTOUT` / `CUTOUT_MIPPED`) and `gl_VertexID % 4 == 0`; compute `vec3 blockCenter = floor(vaPosition + chunkOffset + cameraPosition + at_midBlock.xyz / 64.0) + 0.5; vec3 relPos = blockCenter - floor(cameraPosition); ivec3 vPos = ivec3(floor(relPos)) + ivec3(64, 32, 64);`; call `imageAtomicOr(voxelImg, vPos, 1u)` for solid blocks, and when `int(mc_Entity.x + 0.5) == 100 || int(mc_Entity.x + 0.5) == 102`, call `uint prev = imageAtomicOr(voxelImg, vPos, 0x8000u); if ((prev & 0x8000u) == 0u) { uint idx = atomicAdd(emitterCount, 1u); if (idx < 256u) emitters[idx].pos = vec4(relPos, mc_Entity.x); }`.
3. **`shadowcomp.csh`** (`layout(local_size_x = 1) in;` + **`const ivec3 workGroups = ivec3(1, 1, 1);`**): clamp `emitterCount = min(emitterCount, 256u);`.
4. **`gbuffers_terrain.{vsh,fsh}`**: compute `vSpriteMin` / `vSpriteSize` from `vaUV0` and `mc_midTexCoord`; on a test block (`gold_block` mapped to `202` in `block.properties`), sample `mod(worldPos, 8.0) / 8.0` via `textureGrad(gtexture, vSpriteMin + clamp(faceUV, 0.001, 0.999) * vSpriteSize, dFdx(continuousFaceUV) * vSpriteSize, dFdy(continuousFaceUV) * vSpriteSize)` (where `continuousFaceUV` is the **non-`fract`** face-plane projection of `worldPos / 8.0` so mipmap derivatives NEVER spike at `fract()` wrap boundaries!) — verify visually zero tiling seams and zero mipmap fringe lines!
5. **`deferred.fsh`**: read `voxelSampler` (`usampler3D`) and `emitters[]` from SSBO 0; draw a subtle debug tint on blocks near harvested emitters + a small top-left HUD bar rendering the 23 bits of `worldDay` (`green` = 1, `red` = 0) + `worldTime == 6000` check + `lightningBoltPosition.w > 0.5` flash check.
6. **`composite.fsh`**: run a 32-shell flat-plane grass raymarch test over `y ∈ [20.0, 21.0]` within 90m and record FPS on Sodium + Iris.
7. **`final.fsh`** (including `const int colortex0Format = RGBA16F;` format declarations so buffers never default to `RGBA8`!): sample `vhsNoiseTex` (verifying `customTexture.vhsNoiseTex`) and pass through cleanly.
8. **`dimension.properties`**: map only `dimension.overworld = minecraft:overworld` and add `shaders/overworld/final.{vsh,fsh}` so the override folder exists (Iris logs an error and falls back to base if a mapped folder has no program source). Leave `theback:level0` **unmapped** so it uses the root `shaders/` programs (same as Phase 6A; mapping it without a `shaders/level0/` program folder would log an error and break the zero-error gate). Do **not** write `dimension.world_fallback = *` unless `shaders/world_fallback/` exists with at least one program source — a `*` entry names the **base** folder (`ShaderPack.java:322`), it is not a wildcard; unmapped dimensions already use the base `/` folder. Verify Overworld shows ZERO debug tint while `theback:level0` shows the full spike output.

- [ ] **Step 3: Create the minimal `#version 410 core` Compat pack (`TheBack-Spike2-GL41/`)**

Zero `.csh`, zero `bufferObject.*`, zero `image.*`, zero `CUSTOM_IMAGES`/`SSBO`/`COMPUTE_SHADERS` flags. Verify it compiles with `.tools/glslangValidator.exe` and loads in Iris `1.21.11` with live `R` reload and zero log errors.

- [ ] **Step 4: Run live Iris `1.21.11` test (`enableDebugOptions=true` in `config/iris.properties`) & inspect logs**

1. Load `TheBack-Spike2-GL43` in Iris on the Spike 1 server.
2. Check `logs/latest.log` for zero `ERROR` / `WARN` lines from `Iris`.
3. Press `R` (Iris Reload Shaders) 3 times in a row — verify zero crash, zero stale SSBO count, zero resource leak.
4. Capture proof screenshots in Overworld and `theback:level0`.
5. Switch to `TheBack-Spike2-GL41`, press `R`, verify zero log errors.

**Task Test:** Zero `Iris` errors in `logs/latest.log` for both GL 4.3 and GL 4.1 packs; screenshots prove `voxelImg` writes, SSBO `emitterCount > 0` for `minecraft:light`, `worldDay` 23-bit decode, seamless `8×8` atlas tiling with `textureGrad`, and `>= 60 FPS` shell grass.

**Task Review Checklist:**
- [ ] Zero legacy `gl_*` attributes anywhere in Spike 2 shaders.
- [ ] `begin.csh` resets `emitterCount = 0u` cleanly every frame (no runaway accumulation!).
- [ ] Both `customTexture` and `colortex` tested if `customTexture` had any issue; result recorded verbatim.
- [ ] `enableDebugOptions=true` output inspected in `patched_shaders/`.

---

### Task 0.4: Spike 3 — BetterModel `3.7+` (Java 25), Multi-Pack Stacking, Normal Handedness & Carrier Benchmark

**Files:**
- Create (throwaway under `run/spike3/`):
  - `tools/check-normal-handedness.mjs` (Node script inspecting upstream `bricks_normal.png` & `crate_normal.png` mortar/bevel G-channel gradients)
  - Minimal `Spike3Plugin.java` pushing 2 stacked packs (`Core` + `BetterModel`, `replace = false`) via Adventure `ResourcePackRequest`
  - Test `.bbmodel` exports for SkinWalker true-form (4 textures) & Walker (52 bones)

**Interfaces:**
- Consumes: BetterModel `3.7+` jar (Java 25), `upstream/src/main/resources/assets/spb-revamped/textures/block/pbr/{bricks,crate}/*_normal.png`, `upstream/src/main/resources/assets/spb-revamped/geo/entity/{skin_walker_final_default,walker}.geo.json`.
- Produces: Verified answers for `upstreamNormalHandedness`, `betterModelLegacySupport`, `thinColliderBlock`, `poleColliderStrategy`, and `decalTripwireThresholdPerChunk`.

**Upstream References:** `project.md` §4.2, §8.1, §8.3, §9.1, §9.3, §14 (Phase 0 Spike 3).

- [ ] **Step 1: Verify upstream normal-map Y-handedness (`tools/check-normal-handedness.mjs`)**

Write a small Node script (using `pngjs` installed in `resourcepack/` or `tools/` via `npm install pngjs`) that compares `bricks_height.png` vertical finite difference `dh/dy = h(x, y+1) - h(x, y-1)` against `bricks_normal.png`'s green channel `(G - 128)` across all interior pixels (`corr = sum(dh_dy * (G - 128))`):
- Note image coordinates increase **downward** (`+y` is down).
- On a downward-facing slope (`height` drops as `y` increases, `dh/dy < 0`, normal points downward = `-Y_world`):
  - **OpenGL `+Y` up**: downward normal has `G < 128`, so `corr(dh/dy, G - 128) > 0` (positive correlation).
  - **DirectX `-Y` up**: downward normal has `G > 128`, so `corr(dh/dy, G - 128) < 0` (negative correlation).
Run against `bricks`, `crate`, `concrete`, `road`, `pavement`, `floor_tiling`. Record `OPENGL_PLUS_Y` or `DIRECTX_MINUS_Y` in `docs/phase-0-decisions.json`!

- [ ] **Step 2: Verify BetterModel `3.7+` on Java 25 + Adventure Multi-Pack Stacking**

1. Drop BetterModel `3.7+` into the locked `paperTarget` server (`plugins/`). Configure its namespace to `theback_models`.
2. Import `skin_walker_final_default.geo.json` (split cleanly across its 4 texture sheets so 512×512 head UVs are valid!) and `walker.geo.json` (52 bones) into `.bbmodel`, place in `plugins/BetterModel/models/`, run `/bm reload`.
3. Verify BetterModel generates its pack with zero errors AND check whether BetterModel `3.7+` generates a legacy (`<= 1.21.3`) pack option or ONLY `1.21.4+` `items/*.json`. Record `betterModelLegacySupport`.
4. Send `[CoreTestPack, BetterModelPack]` with `ResourcePackRequest.resourcePackRequest().packs(coreInfo, bmInfo).replace(false).required(true).build()` on `PlayerJoinEvent`. Verify on real `1.21.11` client that BOTH custom `note_block` textures AND BetterModel entity rigs render simultaneously with zero override conflict!
5. Verify BetterModel `3.7+` Java API (`kr.toxicity.model.api.BetterModel`, `EntityTracker`, `RenderedBone`, `BetterModel.limb("steve")` live-skin player-limb model + `transition` animation!) on an invisible Paper `Husk` `Mob` carrier: drive 16 bones (SkinWalker) and 34 bones (Walker) at 20 TPS for 60 seconds; record the exact `RenderedBone` transform-mutation method name from the installed BetterModel `3.7+` jar (`javap`) in `docs/phase-0-decisions.json` (`betterModelBoneMethod`), plus server MSPT (`< 2ms` delta) and client FPS.

- [ ] **Step 3: Benchmark `note_block` client prediction, `BARRIER` / narrow-AABB colliders & `ItemDisplay` chunk density**

1. Place a `note_block[instrument=custom_head,note=1,powered=true]` (our reserved mob-head carrier pool, valid in `1.21.x` AND `26.x`). Cancel `NotePlayEvent`, `BlockPhysicsEvent`, and right-click `PlayerInteractEvent` inside Backrooms worlds + call `player.sendBlockChange(loc, data)`. Verify right-clicking or placing adjacent blocks produces ZERO sound, ZERO note particle, and ZERO visual revert, while Overworld `note_block`s remain 100% playable and vanilla!
2. Place 64 and 128 `ItemDisplay` decals in a single `16×16` chunk; measure FPS in vanilla `1.21.11` and Sodium + Iris `1.21.11`. Set `decalTripwireThresholdPerChunk` (e.g. `64`) for when `generate.mjs` / `CarrierRegistry` prefers `minecraft:tripwire` over `ItemDisplay`.
3. Verify `BARRIER` + `ItemDisplay` renders cleanly with zero Overworld pollution (`thinColliderBlock = "BARRIER"`) AND validate narrow `4×16×4` / `6×16×6` px server-side AABB horizontal pushback (`poleColliderStrategy = "NARROW_AABB_PUSHBACK"`, `AIR` world block — zero invisible 16px `BARRIER` snagging beside poles and NEVER override vanilla `END_ROD`, `LIGHTNING_ROD`, or `WAXED_COPPER_GRATE`!).

**Task Test:** `node tools/check-normal-handedness.mjs` prints unambiguous correlation sign across all 6 height-enabled PBR sets; BetterModel `3.7+` renders both test rigs alongside stacked Core pack on `1.21.11` client with zero console errors.

**Task Review Checklist:**
- [ ] BetterModel namespace is `theback_models` (never `minecraft` or `theback`).
- [ ] Tested ONLY `note_block` instruments common to `1.21.x` and `26.x` (zero `trumpet*`).
- [ ] Normal-map handedness verified mathematically, not eyeballed.

---

### Task 0.5: Lock `docs/phase-0-decisions.json` & `docs/phase-0-spike-report.md`

**Files:**
- Create: `docs/phase-0-decisions.json`
- Create: `tools/exporter-deps.json` (pinned Paper download URL + SHA-256 for the locked `paperTarget`, and pinned BetterModel `3.7+` jar URL + SHA-256 — consumed by Phase 8's `tools/provision-exporter-server.{ps1,sh}` so clean builds reproducibly provision `.tools/server/`!)
- Create: `docs/phase-0-spike-report.md`
- Create: `docs/step-sound-mute-map.json` (committed — the `Material → vanilla step sound event` table emitted by Task 0.2 Step 5 and consumed by Phase 1's mute set and Phase 4's replay set!)
- Create: `docs/screenshots/phase-0/` (proof screenshots from Spikes 1–3)
- Delete: throwaway `run/spike1/`, `run/spike2/`, `run/spike3/` (already gitignored, clean up disk)

**Interfaces:**
- Consumes: Empirical outputs from Tasks 0.1–0.4.
- Produces: Locked `docs/phase-0-decisions.json` consumed by Phases 1–8.

- [ ] **Step 1: Write `docs/phase-0-decisions.json` (all 15 keys populated matching `PLAN.md`, zero `"TBD"`) AND `tools/exporter-deps.json` (exact Paper + BetterModel `3.7+` URLs and SHA-256 checksums tested in Spikes 1 & 3)**
- [ ] **Step 2: Write `docs/phase-0-spike-report.md` summarizing measured numbers (MSPT, FPS, light readings, `worldDay` bit verification, normal correlation, BetterModel version, exact Paper build number) and embedding proof screenshots from `docs/screenshots/phase-0/`**
- [ ] **Step 3: Validate `docs/phase-0-decisions.json` schema with Node (strict allowlist + type check across all 15 keys — rejects `null`, `"TBD"`, and `"|"`)**

Run:
```powershell
node -e "const d=JSON.parse(require('fs').readFileSync('docs/phase-0-decisions.json','utf8')); const enums={paperTarget:['26.4','26.3','1.21.11'],paperLightPropagation:['API_SET_BLOCK_DATA','PAPER_NMS_ENGINE'],worldDayCrossVersion:['NATIVE_WORLDDAY','FALLBACK_WORLDTIME_NON_SUNLIT'],irisCustomTextureMode:['CUSTOM_TEXTURE_GLOBAL'],upstreamNormalHandedness:['OPENGL_PLUS_Y','DIRECTX_MINUS_Y'],betterModelLegacySupport:['NATIVE_BETTERMODEL','GENERATED_LEGACY_OVERLAY'],thinColliderBlock:['BARRIER'],poleColliderStrategy:['NARROW_AABB_PUSHBACK'],playerEquipmentSchema:['EQUIPMENT_TAG','INVENTORY_SLOTS']}; for(const [k,allowed] of Object.entries(enums)){ const v=d[k]; if(typeof v!=='string'||v==='TBD'||v.includes('|')||!allowed.includes(v)) throw new Error('Invalid decision '+k+'='+JSON.stringify(v)); } if(!Array.isArray(d.datapackFormat)||d.datapackFormat.length!==2||!d.datapackFormat.every(n=>Number.isInteger(n)&&n>=0)) throw new Error('Invalid datapackFormat: '+JSON.stringify(d.datapackFormat)); if(!Number.isInteger(d.decalTripwireThresholdPerChunk)||d.decalTripwireThresholdPerChunk<=0) throw new Error('Invalid decalTripwireThresholdPerChunk: '+JSON.stringify(d.decalTripwireThresholdPerChunk)); if(!d.bukkitYmlWorldKeys||typeof d.bukkitYmlWorldKeys!=='object'||!['paper-plugin.yml','plugin.yml'].includes(d.bukkitYmlWorldKeys.descriptor)||typeof d.bukkitYmlWorldKeys.level0!=='string'||!d.bukkitYmlWorldKeys.level0) throw new Error('Invalid bukkitYmlWorldKeys: '+JSON.stringify(d.bukkitYmlWorldKeys)); if(!Number.isInteger(d.playerDataVersion)||d.playerDataVersion<=0) throw new Error('Invalid playerDataVersion: '+JSON.stringify(d.playerDataVersion)); if(typeof d.betterModelBoneMethod!=='string'||!d.betterModelBoneMethod||d.betterModelBoneMethod==='TBD'||d.betterModelBoneMethod.includes('<')) throw new Error('Invalid betterModelBoneMethod: '+JSON.stringify(d.betterModelBoneMethod)); if(d.noteBlockGuardVerified!==true) throw new Error('Invalid noteBlockGuardVerified: '+JSON.stringify(d.noteBlockGuardVerified)); console.log('DECISIONS_LOCKED_OK', d);"
```
Expected: `DECISIONS_LOCKED_OK { ... }`

- [ ] **Step 4: Commit Phase 0 outputs**

```powershell
git add tools/check-normal-handedness.mjs tools/exporter-deps.json docs/phase-0-decisions.json docs/phase-0-spike-report.md docs/step-sound-mute-map.json docs/screenshots/phase-0/
git commit --no-verify -m "docs: lock Phase 0 feasibility spike decisions and proof screenshots"
```

**Task Test:** Schema check command in Step 3 exits `0` and prints `DECISIONS_LOCKED_OK`; `git status --short` is clean and zero `run/spike*` files are staged.

**Task Review Checklist:**
- [ ] All 15 keys in `docs/phase-0-decisions.json` hold concrete resolved values (no `|` alternatives, no `TBD`).
- [ ] `docs/step-sound-mute-map.json` is committed, covers every block material, records the full `Material → step event` table faithfully (including the 25 non-muted wood/copper-family events), and the **replay set** contains NONE of those 25 non-muted events (replay set == mute set == exactly the two muted events).
- [ ] `docs/phase-0-spike-report.md` embeds measured light readings, MSPT/FPS numbers, normal correlation values, and proof screenshot links.
- [ ] Throwaway `run/spike*` folders are deleted or excluded from git.

---

## Phase 0 Test Gate

1. `pwsh -File tools/check-env.ps1` → exits `0`, prints `ENV_OK:`.
2. `node -e "..."` (Step 3 schema check above) → exits `0`, prints `DECISIONS_LOCKED_OK`.
3. `docs/screenshots/phase-0/` contains at least:
   - `spike1-worldday-iris.png` (showing 23-bit `worldDay` decode + `worldTime == 6000` in `theback:level0`)
   - `spike2-voxel-ssbo-pbr.png` (showing `voxelImg` + SSBO emitter + seamless `8×8` atlas tiling)
   - `spike2-overworld-clean.png` (showing Overworld 100% untouched)
   - `spike3-bettermodel-multipack.png` (showing stacked Core + BetterModel rigs simultaneously)

## Phase 0 Review Gate

- [ ] Every single one of the 15 keys in `docs/phase-0-decisions.json` is an exact resolved value (zero `|`, zero `TBD`).
- [ ] `paperTarget` was selected by empirically testing `1.21.11` Iris client connectivity (not guessed).
- [ ] `upstreamNormalHandedness` was verified quantitatively by `tools/check-normal-handedness.mjs`.
- [ ] Zero throwaway spike source files were accidentally committed to `theback-plugin/` or `shaderpack/`.
- [ ] All commits have strictly `Mani Keikhosravi <darkking7055@gmail.com>` with zero AI trailers.
