# Phase 1 — Clean Scaffold, Datapack, Carrier Manifest v2 & 1:1 Resource Pack

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only. Follow every step in order; never invent block properties or texture paths — source everything from `upstream/`.

**Goal:** Build the clean workspace scaffold (`theback-plugin/`, `datapack/`, `resourcepack/`, `models/`, `tools/`), validated custom dimension/biome/damage-type datapack, single-source-of-truth `carrier-manifest.json` (74 blocks / 333 runtime states / zero Overworld hijacks), LabPBR 1.3 texture packer, 3 multi-version Core RP zips (`<= 150 MB` each), deduplicated audio + `sound-durations.json`, and BetterModel `.bbmodel` rigs.

**Architecture:** `resourcepack/carrier-manifest.json` is generated/validated first and acts as the single contract shared by the Java plugin (`CarrierRegistry`), Node resource pack builder (`generate.mjs`), Iris `block.properties` generator (Phase 6), and `docs/carrier-fidelity.md`.

**Tech Stack:** Gradle 8.x/9.x (Kotlin DSL, Java 25 toolchain), Paper API (version from `docs/phase-0-decisions.json`), Node v24.22.1 (`pngjs`, `archiver`), Blockbench `.bbmodel` JSON.

**Spec:** [`project.md`](../../project.md) §2, §3, §4, §5, §8, §10.4, §15.

---

### Task 1.1: GPL-3.0 License, Gradle Kotlin DSL & Slim `theback-plugin/` Scaffold

**Files:**
- Create: `LICENSE` (exact GPL-3.0 text from `upstream/LICENSE` + TheBack copyright & SpacePotato/Herr Chaos/MetaOne attribution header/notice)
- Create: `theback-plugin/settings.gradle.kts`
- Create: `theback-plugin/build.gradle.kts`
- Create: `theback-plugin/src/main/resources/paper-plugin.yml`
- Create: `theback-plugin/src/main/java/com/theback/TheBackBootstrap.java`
- Create: `theback-plugin/src/main/java/com/theback/TheBackPlugin.java`
- Create: `theback-plugin/src/test/java/com/theback/PluginBuildContractTest.java`

**Interfaces:**
- Consumes: `docs/phase-0-decisions.json` (`paperTarget`), `upstream/src/main/resources/data/spb-revamped/structures/**` (285 `.nbt` files, `2.57 MiB`), `upstream/src/main/resources/data/spb-revamped/loot_tables/crate_loot_table.json`.
- Produces: Compiling Paper plugin jar **`< 5 MB`** bundling ONLY structures + loot table + manifest/durations/datapack JSONs (zero raw textures or `.ogg` audio inside the jar!).

**Upstream References:** `upstream/LICENSE`, `upstream/src/main/resources/data/spb-revamped/structures/`, `upstream/src/main/resources/data/spb-revamped/loot_tables/crate_loot_table.json`.

- [ ] **Step 1: Create `LICENSE` and `theback-plugin/` Gradle Kotlin DSL build**

Configure `theback-plugin/build.gradle.kts`:
- Java 25 toolchain: `java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }`
- Repositories: `mavenCentral()`, `https://repo.papermc.io/repository/maven-public/`, `https://repo.viaversion.com`, `https://maven.maxhenkel.de/repository/public` (optional Simple Voice Chat API), BetterModel repo.
- Dependencies:
  - `compileOnly("io.papermc.paper:paper-api:<paperTarget>-R0.1-SNAPSHOT")` (exact version from `docs/phase-0-decisions.json`)
  - `implementation("com.github.ben-manes.caffeine:caffeine:3.2.0")`
  - `implementation("org.joml:joml:1.10.8")` (exact `org.joml.SimplexNoise` + `Quaterniond`/`Quaternionf` matching upstream!)
  - **Dependency packaging (ShadowJar + `minimize`):** Set `version = "0.1.0"` in `theback-plugin/build.gradle.kts` (kept identical to the descriptor's `version: 0.1.0` so Gradle never defaults to `"unspecified"`). Shading is mandatory for 100% offline deploys and `paper-plugin.yml`/`plugin.yml` parity, matching `verifyJarBudget` below. Configure ShadowJar (`com.gradleup.shadow`) with explicit case-preserving archive base names on BOTH tasks so case-sensitive Linux produces `TheBack-plugin-<ver>.jar` matching Phase 8 (`build.sh`/`build.ps1`): `tasks.shadowJar { archiveBaseName.set("TheBack-plugin"); archiveClassifier.set(""); relocate("com.github.benmanes.caffeine", "com.theback.libs.caffeine"); relocate("org.joml", "com.theback.libs.joml"); minimize { exclude(dependency("com.github.ben-manes.caffeine:caffeine:.*")) } }`, `tasks.jar { archiveBaseName.set("TheBack-plugin"); archiveClassifier.set("thin") }`, and `tasks.assemble { dependsOn(tasks.shadowJar) }`. Excluding Caffeine from `minimize` is required because Caffeine's `LocalCacheFactory`/`NodeFactory` load generated cache/node subclasses reflectively via `Class.forName` (bare `minimize()` strips them and causes runtime `ClassNotFoundException` in Phase 2 `MacroCellCache`), while keeping total jar size `~3.9 MB < 5 MB` and preserving relocation to `com.theback.libs.caffeine`!
  - `compileOnly("com.viaversion:viaversion-api:5.13.2")`
  - `compileOnly("de.maxhenkel.voicechat:voicechat-api:2.5.26")`
  - `compileOnly` BetterModel `3.7+` API
  - `testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")`
- `processResources`: copy ONLY:
  - `../upstream/src/main/resources/data/spb-revamped/structures/**` → `data/spb-revamped/structures/`
  - `../upstream/src/main/resources/data/spb-revamped/loot_tables/crate_loot_table.json` → `data/spb-revamped/loot_tables/crate_loot_table.json`
  - `../datapack/**` → `datapack/`
  - `../resourcepack/carrier-manifest.json` → `carrier-manifest.json` (guarded `if (file("../resourcepack/carrier-manifest.json").exists())` so Task 1.1 builds cleanly before Task 1.3!)
  - `../resourcepack/sound-durations.json` → `sound-durations.json` (guarded `if (file("../resourcepack/sound-durations.json").exists())` so Task 1.1 builds cleanly before Task 1.5!)
- Add a Gradle verification task `verifyJarBudget` that depends on `tasks.shadowJar` and inspects `tasks.shadowJar.get().archiveFile.get().asFile`, asserting `project.version.toString() != "unspecified"`, `jarFile.name == "TheBack-plugin-${project.version}.jar"`, `jarFile.length() < 5L * 1024L * 1024L`, zero `.png` or `.ogg` entries inside the jar, relocated `com/theback/libs/caffeine/` entries (including Caffeine's reflective cache/node subclasses preserved by `minimize { exclude(...) }`), and relocated `com/theback/libs/joml/` entries once JOML is referenced!
- Configure plugin descriptor matching Phase 0 Spike 1's locked `bukkitYmlWorldKeys.descriptor` decision (`paper-plugin.yml` vs `plugin.yml` — **`paper-plugin.yml` has NO top-level `load: STARTUP` key**; if Spike 1 proved `bukkit.yml` generator loading requires `plugin.yml` with `load: STARTUP`, emit `plugin.yml` with `softdepend: [BetterModel, ViaVersion, ViaBackwards, voicechat]`, otherwise emit `paper-plugin.yml`!): `name: TheBack`, `version: 0.1.0`, `description: "1:1 Paper port of SpacePotatoee's SP-Backrooms Revamped (GPL-3.0)"`, `main: com.theback.TheBackPlugin`, `api-version: '<paperTarget>'`, `authors: [Mani Keikhosravi, SpacePotato, Herr Chaos, MetaOne]`. When using `paper-plugin.yml`, declare `bootstrapper: com.theback.TheBackBootstrap` and configure `dependencies.server` as a **map keyed by plugin name** (Paper deserializes `dependencies.server` as `Map<String, DependencyConfiguration>` — a list fails to deserialize): soft-depend `BetterModel`, `ViaVersion`, `ViaBackwards`, `voicechat` — each entry MUST set `required: false` because `DependencyConfiguration` defaults to `required: true` (`DependencyConfiguration.java:16-20`), declaring `BetterModel: { required: false, load: BEFORE, join-classpath: true }`, `voicechat: { required: false, load: BEFORE, join-classpath: true }`, `ViaVersion: { required: false }`, and `ViaBackwards: { required: false }`!

- [ ] **Step 2: Write failing test `PluginBuildContractTest.java`**

```java
package com.theback;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PluginBuildContractTest {
    @Test
    void bundlesStructureTemplatesAndCrateLootTable() {
        assertNotNull(getClass().getResource("/data/spb-revamped/structures/level0/megaroom1.nbt"));
        assertNotNull(getClass().getResource("/data/spb-revamped/structures/level324/gas_station.nbt"));
        assertNotNull(getClass().getResource("/data/spb-revamped/loot_tables/crate_loot_table.json"));
    }

    @Test
    void excludesTexturesAndAudioFromJarResources() {
        assertNull(getClass().getResource("/assets/spb-revamped/sounds.json"));
    }
}
```

- [ ] **Step 3: Generate Gradle wrapper (or verify `.\gradlew.bat`), implement slim `TheBackBootstrap.java` & `TheBackPlugin.java`, run test & `verifyJarBudget`**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }`
Expected: `BUILD SUCCESSFUL`, jar size `~3.6–3.9 MB` (`< 5 MB`).

- [ ] **Step 4: Commit**

```powershell
git add LICENSE theback-plugin/
git commit --no-verify -m "chore: scaffold GPL-3.0 TheBack Paper plugin with Java 25 Gradle build and structure bundling"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] Plugin jar is `< 5 MB` and contains zero `.png` or `.ogg` files.
- [ ] `LICENSE` is full GPL-3.0 and credits SpacePotato, Herr Chaos, and MetaOne.
- [ ] `build.gradle.kts` uses `paperTarget` from `docs/phase-0-decisions.json`.

---

### Task 1.2: Custom Dimensions, Biomes & Damage Types Datapack (`datapack/`)

**Files:**
- Create: `datapack/pack.mcmeta`
- Create: `datapack/data/theback/dimension_type/enclosed_type.json`
- Create: `datapack/data/theback/dimension_type/poolrooms_type.json`
- Create: `datapack/data/theback/dimension_type/infinite_field_type.json`
- Create: `datapack/data/theback/dimension_type/level324_type.json`
- Create: `datapack/data/theback/dimension/level0.json`
- Create: `datapack/data/theback/dimension/level1.json`
- Create: `datapack/data/theback/dimension/level2.json`
- Create: `datapack/data/theback/dimension/poolrooms.json`
- Create: `datapack/data/theback/dimension/infinite_field.json`
- Create: `datapack/data/theback/dimension/level324.json`
- Create: `datapack/data/theback/worldgen/biome/level0_biome.json`
- Create: `datapack/data/theback/worldgen/biome/level1_biome.json`
- Create: `datapack/data/theback/worldgen/biome/level2_biome.json`
- Create: `datapack/data/theback/worldgen/biome/poolrooms_biome.json`
- Create: `datapack/data/theback/worldgen/biome/infinite_field_biome.json`
- Create: `datapack/data/theback/worldgen/biome/level324_biome.json`
- Create: `datapack/data/theback/damage_type/acid_water.json`
- Create: `datapack/data/theback/damage_type/smiler.json`
- Create: `theback-plugin/src/main/java/com/theback/datapack/DatapackInstaller.java`
- Create: `theback-plugin/src/test/java/com/theback/datapack/DatapackSchemaTest.java`

**Interfaces:**
- Consumes: `docs/phase-0-decisions.json` (`datapackFormat`), verified schema from Phase 0 Spike 1.
- Produces: Complete `datapack/` directory + `DatapackInstaller.ensureInstalled(Path worldDatapacksDir)` that extracts/updates `theback-datapack/` idempotently via SHA-256 marker.

**Upstream References:**
- `upstream/src/main/resources/data/spb-revamped/dimension_type/*.json`
- `upstream/src/main/resources/data/spb-revamped/worldgen/biome/*.json`
- `upstream/src/main/resources/data/spb-revamped/damage_type/{acid_water,smiler}.json`
- `project.md` §5.1, §5.2, §5.3.

- [ ] **Step 1: Write `DatapackSchemaTest.java` (failing test)**

Assert all 4 `dimension_type` JSONs exist, parse as valid JSON, have **`has_fixed_time: false`** (never `true`!), exact `has_skylight` (`false, true, true, true`), exact `min_y` (`0, -64, 0, -16`), exact `height: 384`, exact `infiniburn`, and conform to the **`1.21.11` Environment Attributes (`attributes` map)** schema verified in Phase 0 Spike 1 (do NOT hardcode removed legacy top-level fields `bed_works`/`piglin_safe`/`has_raids`/`respawn_anchor_works`/`natural`!); assert all 6 `dimension` JSONs reference matching `theback:*` types and distinct `theback:*_biome` IDs; assert all 6 `biome` JSONs have empty spawners and exact fog/sky colors (`0`/`0`, `16777215`/`16777215`, `12638463`/`7907327`) + silent `mood_sound` under the exact **`1.21.11` Environment Attributes (`attributes` / `effects`)** keys verified in Phase 0 Spike 1; assert both `damage_type` JSONs match upstream verbatim (`acid_water`: `effects="burning", message_id="acid"`; `smiler`: `effects="hurt", message_id="smiler"`).

- [ ] **Step 2: Author all 19 datapack JSON files using the exact `1.21.11` Environment Attributes codec format verified in Phase 0 Spike 1**

Exact per-file target values (placing `1.21.11` gameplay rules and biome `fog_color`/`sky_color`/`mood_sound` under the exact `attributes` / `effects` paths extracted from the Paper jar in Phase 0 Spike 1 — never removed legacy top-level fields!):
| Dimension | `dimension_type` | `has_skylight` | `min_y` | `skybox` | `infiniburn` | Biome | `fog_color` (`attributes`) | `sky_color` (`attributes`) | `has_precipitation` | `downfall` |
|---|---|---|---:|---|---|---|---:|---:|---|---:|
| `theback:level0` | `theback:enclosed_type` | `false` | `0` | `"none"` | `#minecraft:infiniburn_end` | `theback:level0_biome` | `0` | `0` | `false` | `0.0` |
| `theback:level1` | `theback:enclosed_type` | `false` | `0` | `"none"` | `#minecraft:infiniburn_end` | `theback:level1_biome` | `0` | `0` | `false` | `0.0` |
| `theback:level2` | `theback:enclosed_type` | `false` | `0` | `"none"` | `#minecraft:infiniburn_end` | `theback:level2_biome` | `0` | `0` | `false` | `0.0` |
| `theback:poolrooms` | `theback:poolrooms_type` | `true` | `-64` | `"overworld"` | `#minecraft:infiniburn_end` | `theback:poolrooms_biome` | `16777215` | `16777215` | `false` | `0.4` |
| `theback:infinite_field` | `theback:infinite_field_type` | `true` | `0` | `"overworld"` | `#minecraft:infiniburn_overworld` | `theback:infinite_field_biome` | `12638463` | `7907327` | `false` | `0.4` |
| `theback:level324` | `theback:level324_type` | `true` | `-16` | `"overworld"` | `#minecraft:infiniburn_overworld` | `theback:level324_biome` | `12638463` | `7907327` | `true` | `1.0` |

Every `dimension/*.json` uses a flat void placeholder (`"type": "minecraft:flat"`, `"settings": {"biome": "theback:<id>_biome", "layers": []}`) because Phase 2 attaches our Java `ChunkGenerator` to each `theback:*` world.

`datapack/pack.mcmeta`'s `description` carries the full `GPL-3.0` + `SpacePotato` (`SpacePotatoee`) / `Herr Chaos` / `MetaOne` attribution (required by `project.md` §15 and Phase 8's `audit-release.mjs`).

- [ ] **Step 3: Implement `DatapackInstaller.java` and run `DatapackSchemaTest`**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.datapack.DatapackSchemaTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add datapack/ theback-plugin/src/main/java/com/theback/datapack/ theback-plugin/src/test/java/com/theback/datapack/
git commit --no-verify -m "feat: add 1.21.11/26.x custom dimensions, biomes, and damage types datapack"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.datapack.DatapackSchemaTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] ZERO `dimension_type` files contain `"fixed_time"` or `"has_fixed_time": true`.
- [ ] All 6 biomes are distinct (`level0_biome`..`level324_biome`) and silence vanilla cave `mood_sound`.
- [ ] Both `acid_water.json` and `smiler.json` match `upstream/` verbatim.

---

### Task 1.3: Single-Source-of-Truth `carrier-manifest.json` (All 74 Blocks, 333 Runtime States)

**Files:**
- Create: `resourcepack/package.json` (`pngjs`, `archiver`, `"type": "module"`)
- Create: `resourcepack/build-manifest.mjs`
- Create (generated & committed): `resourcepack/carrier-manifest.json`
- Create (generated & committed): `docs/carrier-fidelity.md`
- Create: `resourcepack/test/manifest.test.mjs`

**Interfaces:**
- Consumes: `upstream/src/main/resources/assets/spb-revamped/blockstates/*.json` (59 registered, explicitly ignoring orphans `poolrooms_window.json` & `wallpaper_bottom_block.json`), `upstream/src/main/generated/assets/spb-revamped/blockstates/*.json` (15 generated!), `docs/phase-0-decisions.json`.
- Produces: `resourcepack/carrier-manifest.json` (schema v2) and `docs/carrier-fidelity.md`.

**Upstream References:** `upstream/src/main/java/com/sp/init/ModBlocks.java:21-270`, `SPBRevampedClient.java:132-192`, `project.md` §8.1, §8.2.

- [ ] **Step 1: Initialize `resourcepack/package.json` and install dependencies**

Run:
```powershell
New-Item -ItemType Directory -Force resourcepack/test | Out-Null
Set-Content resourcepack/package.json '{"name":"theback-resourcepack","private":true,"type":"module","dependencies":{"archiver":"^7.0.1","pngjs":"^7.0.0"}}'
Push-Location resourcepack; try { npm install } finally { Pop-Location }
```
*(If npm times out, run `npm install --proxy http://127.0.0.1:10808`.)*

- [ ] **Step 2: Write failing contract test `resourcepack/test/manifest.test.mjs`**

Assert against `resourcepack/carrier-manifest.json`:
1. Exactly **`74`** blocks registered (matching exact list of 74 upstream IDs; zero orphans `poolrooms_window` / `wallpaper_bottom_block`).
2. `drawing_marker` has `carrierType === "WORLDGEN_MARKER"` and `runtimeStateCount === 0`.
3. Total runtime visual states across the other 73 blocks === **`333`** (or exact deduplicated count with explicit `dedupOf` aliases for `thin_fluorescent_light` and `one_sided_shelf` `stuff=5` excluded because `ModBlocks.ONE_SIDED_SHELF` uses `DoubleSidedShelfBlock` `0..4`).
4. **Zero duplicate carrier states** across all `note_block` and waxed copper allocations.
5. **FORBIDDEN INSTRUMENT & MINIMAL OVERWORLD-IMPACT NOTE_BLOCK CHECK:** Every `note_block` carrier MUST use ONLY the 5 rarest mob-head instruments common to `1.21.x` and `26.x` (`["custom_head","wither_skeleton","dragon","piglin","creeper"]`), strictly `powered === "true"`, and strictly `note ∈ [1..24]` (NEVER `note === "0"`, NEVER `powered === "false"`, NEVER melodic instruments `harp`..`pling`, and **ZERO** `trumpet*` instruments!). Because vanilla `assets/minecraft/blockstates/note_block.json` applies globally across dimensions without client mods, this leaves 100% of natural Overworld terrain, freshly placed/unpowered note blocks, the 92 unallocated mob-head pairs, and all 16 melodic instruments vanilla (the only residual — a manually placed, redstone-powered Overworld note block on one of the 28 manifest-allocated pairs — is eliminated at runtime by Phase 2's `NoteBlockCarrierGuard`, which suppresses `powered=true` on ONLY those 28 allocated pairs outside Backrooms worlds; see `project.md` §8.1 row A).
6. **OVERWORLD CARRIER-POLLUTION CHECK (zero at runtime):** (a) No carrier block is any of `barrel`, `diorite_stairs`, `iron_bars`, `sea_lantern`, `white_concrete`, `red_carpet`, `green_carpet`, `oak_planks`, `stone`, `dirt`, `glass`; (b) the dimension-global carriers are exactly `minecraft:note_block` plus the documented `project.md` §8.1 deliberate-placement residuals — `minecraft:tinted_glass` (`pool_sky`), `waxed_exposed_cut_copper_stairs` (`new_stairs`), `waxed_oxidized_cut_copper_slab` (`concrete9slab`), `waxed_weathered_cut_copper_stairs` (`slope`), and the opt-in `minecraft:tripwire` overflow carrier when `decalTripwireThresholdPerChunk` is enabled — and every `note_block` allocated state is `powered=true` + `note ∈ [1..24]` + one of the 5 mob-head instruments, so 100% of `powered=false`, 100% of `note=0`, 100% of the 92 unallocated mob-head pairs, and 100% of the 16 melodic instruments stay vanilla in every dimension, while the four non-note_block residuals show a Backrooms model ONLY when the player deliberately places that exact vanilla block (none of which spawn naturally) or when the operator enables the tripwire overflow; (c) `carrier-manifest.json` records the exact 28 manifest-allocated `(instrument, note)` pairs so Phase 2's `NoteBlockCarrierGuard` builds its guarded set directly from `CarrierRegistry` and suppresses `powered=true` on ONLY those 28 allocated pairs in non-Backrooms worlds (runtime zero Overworld note-block pollution — see `project.md` §8.1 row A).
7. Every one of the 10 PBR blocks has exact `(enableHeight, depthMultiplier, zoom, resolution)` matching `SPBRevampedClient.java:181-192`.
8. Every `mc_Entity` ID matches the master table in `docs/plans/PLAN.md` §Shared Contracts (B) with zero collisions (`pool_sky = 15`, `pool_tiles = 18`, `plastic = 22`, `floor_tiling = 26`, `fluorescent_light(on) = 100`, `fluorescent_light(off/blackout) = 101`, `carpet = 200`, `ceiling_tile = 201`, `concrete11 = 202`, `bricks = 203`, `wooden_crate = 204`, `road = 205`, `pavement = 206`; non-opaque `ceiling_light` [`16`] and `emergency_light` [`19, 27..31` red / `20` white] are emitted via `minecraft:light[level=3..10]`, NOT `note_block`!).

- [ ] **Step 3: Implement `resourcepack/build-manifest.mjs`**

Deterministic allocation rules inside `build-manifest.mjs`:
- **Category A (23 full cubes, 25 states)** + **Category B (`wooden_crate`, 1 state)** + **Category D full-opaque-cube light (`fluorescent_light` [2 states])** = **`28` `note_block` states** total, allocated sequentially strictly from **`powered="true"`, `note ∈ [1..24]` on the 5 rarest mob-head instruments (`custom_head`, `wither_skeleton`, `dragon`, `piglin`, `creeper` = `120` states; `28` used out of `120`)** — leaving ALL `powered=false`, ALL `note=0` (even on mob-head blocks!), and ALL 16 melodic Overworld instruments (`harp`..`pling`) 100% vanilla!
  - Notice `fluorescent_light` has 3 boolean properties (`on, copy, blackout`) → 8 NBT combinations, mapped cleanly onto **2** runtime visual states: `lit` (`on=true && blackout=false`, `mc_Entity=100`, emissive `_s` alpha `< 255`) and `unlit` (`on=false || blackout=true`, `mc_Entity=101`, non-emissive `_s` alpha `255`). Record the exact NBT-property-to-visual-state map right inside `carrier-manifest.json` so `PaletteTranslator` (Phase 2) is 100% data-driven!
- **Category C (`pool_sky`, 1 state):** `minecraft:tinted_glass` (`mc_Entity=15`).
- **Category D non-opaque lights (`emergency_light` [24 vis], `ceiling_light` [1 vis], `thin_fluorescent_light` [24 vis], `tiny_fluorescent_light` [2 vis]):**
  - `emergency_light` (`nonOpaque()`, `Blocks.GLASS`, `6×5×6` px touching solid walls/ceilings — an opaque `note_block` would cull adjacent wall/ceiling faces into void X-ray holes!) & `ceiling_light` (`nonOpaque()`, `Blocks.GLASS`): **`DISPLAY_NONCOLLIDING` + `LightLeaseRegistry` (`minecraft:light[level=3..10]`)** (`level=10` → `block.16` `ceiling_light`, `level=9` → `block.20` white `emergency_light`, `level=3..8` → `block.19, 27..31` the 6 red `emergency_light` mount orientations).
  - `thin_fluorescent_light` & `tiny_fluorescent_light`: **`DISPLAY_NONCOLLIDING` + `LightLeaseRegistry` (`minecraft:light[level=14|12]` → `block.102`)** — noting honestly that upstream had thin 2px collidable VoxelShapes (tiny documented trade-off so `minecraft:light` occupies the fixture block cleanly without `BARRIER` blocking it; models rotated per `facing`/`face` with lit vs unlit emissive `_s`!).
- **Category E (slabs & waterlogged slopes):**
  - `concrete9slab` → `minecraft:waxed_oxidized_cut_copper_slab` (preserves `type=top|bottom|double` + `waterlogged`).
  - `slope` → `minecraft:waxed_weathered_cut_copper_stairs` (preserves `half`, `waterlogged`; applies the exact **N↔S & E↔W `facing` swap** matching `PoolTileSlopeBlock.java:29-73,104` just like `new_stairs`, and `generate.mjs` preserves upstream `y`/`x` rotations under the swapped vanilla `facing` key for **BOTH** `slope` and `new_stairs`, pointing all vanilla `shape` variants to the rotated Blockbench `slope.json` model!).
- **Category F (17 colliding non-full blocks):**
  - `new_stairs` → `minecraft:waxed_exposed_cut_copper_stairs` (maps `facing` with the **exact N/S & E/W opposite swap** from `NewStairs.java:56-65` so stairs physically climb in the exact upstream direction, with `generate.mjs` preserving upstream `y`/`x` rotations under the swapped vanilla `facing` key!).
  - `power_pole`, `power_pole_top`, `pole` → `DISPLAY_WITH_COLLIDER` with **`collider = "NARROW_AABB"`** (`narrowHalfWidth = 0.1875` [`6×16×6` px] for `power_pole`/`power_pole_top`, `0.125` [`4×16×4` px] for `pole`; honors `poleColliderStrategy = "NARROW_AABB_PUSHBACK"` from `docs/phase-0-decisions.json` — world block remains `AIR` and Phase 2's `NarrowPoleCollisionListener` enforces exact narrow horizontal collision without full-block `BARRIER` snagging; `power_pole` uses a smooth 32-sided cylinder model replacing `warp_solid.fsh` raymarched cylinder SDF!).
  - Remaining 13 (`chain_fence`, `pipe`, `pipe_middle`, `big_pipe`, `big_pipe_middle`, `pipe_corner`, `pool_tile_wall`, `red_metal_casing`, `pillar`, `lamp`, `window`, `double_sided_shelf`, `one_sided_shelf`) → `DISPLAY_WITH_COLLIDER` (`BARRIER` for full/14px shelves/pillars/pipes/lamps; `thinColliderBlock` for `chain_fence`, `window`, `red_metal_casing`). Store exact `VoxelShape` pixel bounds, sound group, and LabPBR glossy reflection strength (`pillar=1`, `red_metal_casing=10`, `window=1`).
- **Category G (24 non-colliding blocks, 135 states):** `DISPLAY_NONCOLLIDING` (with optional `tripwire` carrier pool pre-reserved for chunks exceeding `decalTripwireThresholdPerChunk`).
- **Category H (`drawing_marker`):** `WORLDGEN_MARKER` (0 runtime states).
- Also emit the frozen `"items"` section from `PLAN.md` §Shared Contracts (B2) inside `carrier-manifest.json` (`theback:flashlight_off` CMD `1001`, `theback:flashlight_on` CMD `1002`, `theback:backshroom` CMD `1003`, `theback:canned_food` CMD `1004`, `theback:smiler_{1..3}_a{01..10}` CMD `1101..1130`, and every `DISPLAY_*` prop model `theback:prop/<id>` CMD `1200..1999` on `PAPER`) so Phases 1–5 share ONE exact frozen JSON schema!
- Also emit `docs/carrier-fidelity.md` as a clean auto-generated Markdown table of all 74 blocks.

- [ ] **Step 4: Run generator and test**

Run: `node resourcepack/build-manifest.mjs && node --test resourcepack/test/manifest.test.mjs`
Expected: All tests PASS; `74 blocks, 333 runtime states, 28 note_block states (0 forbidden instruments)`.

- [ ] **Step 5: Commit**

```powershell
git add resourcepack/package.json resourcepack/package-lock.json resourcepack/build-manifest.mjs resourcepack/carrier-manifest.json resourcepack/test/manifest.test.mjs docs/carrier-fidelity.md
git commit --no-verify -m "feat: generate and validate 74-block carrier-manifest.json with zero Overworld carrier pollution"
```

**Task Test:** `node --test resourcepack/test/manifest.test.mjs` exits `0`.

**Task Review Checklist:**
- [ ] Both `upstream/src/main/resources/.../blockstates` AND `upstream/src/main/generated/.../blockstates` were scanned (`59 + 15 = 74`).
- [ ] `poolrooms_window.json` and `wallpaper_bottom_block.json` are excluded.
- [ ] Zero `trumpet*` instruments in `carrier-manifest.json`.
- [ ] Both `new_stairs` (`NewStairs.java:56-65`) and `slope` (`PoolTileSlopeBlock.java:29-73,104`) record the exact upstream N/S & E/W `facing` swap.

---

### Task 1.4: LabPBR 1.3 Texture Packer (`resourcepack/pack-pbr.mjs`)

**Files:**
- Create: `resourcepack/pack-pbr.mjs`
- Create: `resourcepack/test/pbr.test.mjs`

**Interfaces:**
- Consumes: `upstream/src/main/resources/assets/spb-revamped/textures/**`, `resourcepack/carrier-manifest.json`, `docs/phase-0-decisions.json` (`upstreamNormalHandedness`, `normalFlipOverrides`).
- Produces: Packed texture output dir `resourcepack/build/textures/` containing base `<name>.png`, LabPBR `<name>_n.png` (height in **alpha**!), and LabPBR `<name>_s.png` (emissive in **alpha**, `255` = non-emissive!) for all 10 PBR sets + emissive light fixtures + glossy `ItemDisplay` props + all standard textures (stripping unused `*_color`/`*_normal`/`*_height` duplicates!).

**Upstream References:** `upstream/src/main/resources/assets/spb-revamped/textures/block/pbr/**` (10 sets, 30 files), `SPBRevampedClient.java:181-192`, `project.md` §8.3.

- [ ] **Step 1: Write failing test `resourcepack/test/pbr.test.mjs`**

Using `pngjs`, load generated textures from `resourcepack/build/textures/theback/block/`:
1. For all 10 PBR sets (`bricks`, `carpet`, `ceiling_tile`, `ceiling_tile_glitched`, `chain_fence`, `concrete`, `crate`, `floor_tiling`, `pavement`, `road`):
   - Assert `<set>.png`, `<set>_n.png`, `<set>_s.png` ALL exist with identical `(width, height)` AND **8-bit PNG output (`bitDepth === 8`)** even for 16-bit upstream inputs (`bricks_normal.png`, `pavement`, `road`)!
   - Assert `<set>_n.png` alpha channel has variance (`min < max`) for height-enabled sets (`bricks`, `chain_fence`, `concrete`, `crate`, `floor_tiling`, `pavement`, `road`) — proving height was packed into `_n.png` alpha!
   - Assert per-set `normalFlipOverrides` green-channel polarity: with `upstreamNormalHandedness: "OPENGL_PLUS_Y"` and `normalFlipOverrides: ["floor_tiling"]`, assert `floor_tiling_n.png` green channel is flipped (`255 - ny`) relative to upstream `floor_tiling_normal.png` AND a non-overridden set (e.g., `bricks_n.png` / `concrete_n.png`) keeps its green channel unchanged (`ny`)!
   - Assert `<set>_s.png` alpha channel is **`255` everywhere** on non-emissive blocks (proving ZERO accidental glow!).
2. For emissive textures (`fluorescent_light_on_s.png`, `thin_fluorescent_light_on_s.png`, `tiny_fluorescent_light_on_s.png`, `emergency_light_red_s.png`, `emergency_light_white_s.png`, AND `smiler*_s.png`):
   - Assert matching cloned base diffuse PNGs exist (`pillar.png`, `fluorescent_light_on.png`, `thin_fluorescent_light_on.png`, `tiny_fluorescent_light_on.png`, `emergency_light_red.png`, `emergency_light_white.png`) so Iris actually binds their `_s.png` companions!
   - Assert `_s.png` alpha contains values in **`[1..254]`** (`250` on lit lens pixels, `255` on frame/grey housing pixels; **`254` on `smiler*_s.png`** for `SmilerModel` `RenderLayer::getEyes` fullbright emissive parity!).
3. For glossy `ItemDisplay` props (`pillar_s.png`, `red_metal_casing_s.png`, `window_s.png`), `emergency_light` (`emergency_light_red_s.png`, `emergency_light_white_s.png`), and SkinWalker's distorted head (`resourcepack/build/textures/theback/entity/skinwalker/final_form_head_texture_s.png`), assert `_s.png` stamps the exact LabPBR `_s.b` porosity sentinels consumed by `gbuffers_entities.fsh` (keeping smoothness/F0 in `_s.rg` and `A=255` non-emissive except lit `emergency_light` lenses):
   - `pillar_s.png`: `R=230, G=120, B=250` (`250/255` = `Mat 22` — note `plastic` is a full-cube `note_block` terrain block, NOT an `ItemDisplay`!), `A=255`.
   - `red_metal_casing_s.png`: `R=190, G=235` (metal), `B=251` (`251/255` = `Mat 23`), `A=255`.
   - `window_s.png`: `R=245, G=100, B=252` (`252/255` = `Mat 25`), `A=255`.
   - `emergency_light_red_s.png` & `emergency_light_white_s.png`: `B=253` (`253/255` = `Mat 19` emergency-light lens boost), `A=250` on pure-red/pure-white lens pixels and `A=255` on grey metal housing pixels!
   - `resourcepack/build/textures/theback/entity/skinwalker/final_form_head_texture_s.png`: `B=254` (`254/255` = SkinWalker `distorted_entity` sentinel), `A=255`.
   - Assert all non-sentinel `_s.png` textures keep `B < 250` so `gbuffers_entities.fsh` never hits false positives.
4. Assert `theback/block/dirt.png` exists (rewritten from `textures/block/dirt_color.png`!) and ZERO raw `*_color.png`, `*_normal.png`, `*_height.png` files exist in `resourcepack/build/textures/`.

- [ ] **Step 2: Implement `resourcepack/pack-pbr.mjs`**

Exact LabPBR 1.3 pixel loop for each of the 10 PBR sets:
```javascript
// Compute flipGreen per texture set (with upstreamNormalHandedness="OPENGL_PLUS_Y" and
// normalFlipOverrides=["floor_tiling"], floor_tiling flips G while bricks/concrete/road/pavement/crate follow global OpenGL +Y):
const overrides = new Set(decisions.normalFlipOverrides ?? []);
const globalFlip = decisions.upstreamNormalHandedness === "DIRECTX_MINUS_Y";
const flipGreen = overrides.has(setName) ? !globalFlip : globalFlip;

// Exact LabPBR 1.3 packing:
// _n.png: R = nx, G = (flipGreen ? 255 - ny : ny), B = 255 (baked AO), A = height (0..255, clamped >= 1 so height 0 is distinguishable from missing height / avoids degenerate zero-thickness POM)
// _s.png: R = perceptualSmoothness, G = f0, B = porosity, A = 255 (NO emission)
for (let i = 0; i < w * h * 4; i += 4) {
    const nx = normalPng.data[i];
    const ny = flipGreen ? (255 - normalPng.data[i + 1]) : normalPng.data[i + 1];
    const heightVal = Math.max(1, heightPng.data[i]); // red channel of *_height.png
    outN.data[i] = nx;
    outN.data[i + 1] = ny;
    outN.data[i + 2] = 255;
    outN.data[i + 3] = heightVal;

    outS.data[i] = preset.smoothness; // e.g. floor_tiling=210, road=90, carpet=20, concrete=45, bricks=35, crate=50, chain_fence=180
    outS.data[i + 1] = preset.f0;     // dielectric 10..40; chain_fence metal=235
    outS.data[i + 2] = preset.porosity;
    outS.data[i + 3] = 255;           // STRICT LabPBR 1.3: 255 = NO emission!
}
```
Also clone base diffuse textures so Iris actually binds their `_s.png` companions (`plastic.png` → `pillar.png`, `fluorescent_light.png` → `fluorescent_light_on.png`, `thin_fluorescent_light_texture.png` → `thin_fluorescent_light_on.png` & `tiny_fluorescent_light_on.png`, `emergency_light.png` → `emergency_light_red.png` & `emergency_light_white.png`), emit 8-bit PNGs (`bitDepth: 8`) even when upstream sources are 16-bit (`bricks_normal.png`, `pavement`, `road`), generate `smiler*_s.png` with `_s.a = 254` emissive for `RenderLayer::getEyes` fullbright parity, and stamp the exact LabPBR `_s.b` porosity sentinels so `gbuffers_entities.fsh` can reliably identify glossy `ItemDisplay` props, `emergency_light` lenses, and SkinWalker's distorted head without `entity.properties` tagging `minecraft:item_display` (keeping existing smoothness/F0 in `_s.rg` and emissive in `_s.a`, and keeping all non-sentinel `_s.b` porosity values strictly `< 250`):
- `250/255` (`B = 250`) = `pillar` (`Mat 22` — note `plastic` is a full-cube `note_block` terrain block, NOT an `ItemDisplay`!)
- `251/255` (`B = 251`) = `red_metal_casing` (`Mat 23`)
- `252/255` (`B = 252`) = `window` (`Mat 25`)
- `253/255` (`B = 253`) = `emergency_light_{red,white}` (`Mat 19` lens boost, with `_s.a = 250` on pure-white/pure-red lens pixels and `_s.a = 255` on grey housing pixels)
- `254/255` (`B = 254`) = SkinWalker `resourcepack/build/textures/theback/entity/skinwalker/final_form_head_texture_s.png` (`distorted_entity`)

Also copy all non-PBR block/item/entity/overlay textures from `upstream/src/main/resources/assets/spb-revamped/textures/` into `resourcepack/build/textures/theback/`, **rewriting `textures/block/dirt_color.png` → `theback/block/dirt.png`** (so Infinite Field `y=30` ground has its texture and ZERO `*_color.png` files remain!), and remapping `ceiling_tile` up/down faces to `ceiling_tile` and N/S/E/W faces to `ceiling_tile_glitched` (matching upstream `models/block/ceiling_tile.json`!).

- [ ] **Step 3: Run packer and test**

Run: `node resourcepack/pack-pbr.mjs && node --test resourcepack/test/pbr.test.mjs`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add resourcepack/pack-pbr.mjs resourcepack/test/pbr.test.mjs
git commit --no-verify -m "feat: add LabPBR 1.3 texture packer with verified normal handedness and emissive channel rules"
```

**Task Test:** `node --test resourcepack/test/pbr.test.mjs` exits `0`.

**Task Review Checklist:**
- [ ] Height is in **`_n.png` alpha** (NEVER `_s.png` alpha!).
- [ ] Non-emissive `_s.png` alpha is **`255`** everywhere (NEVER `0`!).
- [ ] `flipGreen` computes per-set polarity from `upstreamNormalHandedness` and `normalFlipOverrides` in `docs/phase-0-decisions.json` (verifying `floor_tiling` is flipped and non-overridden sets like `bricks`/`concrete` are unchanged).
- [ ] `ceiling_tile` preserves `ceiling_tile_glitched` on its 4 side faces.
- [ ] LabPBR `_s.b` porosity sentinels are stamped cleanly (`250/255` = `pillar`, `251/255` = `red_metal_casing`, `252/255` = `window`, `253/255` = `emergency_light_{red,white}`, `254/255` = SkinWalker `final_form_head_texture`), with all non-sentinel textures keeping `_s.b < 250`, and `smiler*_s.png` uses `_s.a = 254` emissive.

---

### Task 1.5: Multi-Version Resource Pack Builder, Font Overlays & Deduplicated Audio (`resourcepack/generate.mjs`)

**Files:**
- Create: `resourcepack/ogg-duration.mjs` (pure-Node Ogg Vorbis duration reader — reads `vorbis` identification header sample rate + last Ogg page `granule_position`, zero external binaries!)
- Create: `resourcepack/generate.mjs`
- Create: `resourcepack/test/resourcepack.test.mjs`
- Output artifacts (gitignored `.zip`s + committed metadata):
  - `resourcepack/build/TheBack-RP-v1_21_9_plus.zip`
  - `resourcepack/build/TheBack-RP-v1_21_4_to_8.zip`
  - `resourcepack/build/TheBack-RP-Legacy.zip`
  - `resourcepack/build/checksums.json`
  - `resourcepack/sound-durations.json` (committed, bundled in plugin jar!)

**Interfaces:**
- Consumes: `resourcepack/carrier-manifest.json`, `resourcepack/build/textures/`, `upstream/src/main/resources/assets/spb-revamped/{models,blockstates,sounds,sounds.json,lang/en_us.json}`, `upstream/src/main/generated/assets/spb-revamped/{models,blockstates}`, and the committed `docs/step-sound-mute-map.json` (Phase 0 Spike 1 Step 5 — the `Material → vanilla step sound event` table proving the muted step-sound set and the Phase 4 replay set are exactly equal).
- Produces: 3 protocol-targeted RP zips (`<= 150 MB` each), `checksums.json` (lowercase SHA-1 + fixed per-variant UUIDs), and `resourcepack/sound-durations.json` covering all 65 keys / 139 referenced `.ogg` files (explicitly logging the 4 upstream-unreferenced `.ogg` files out of 143 total: `level324/tunnel_abience`, `level324/walker-start-screech`, `walker/footstep/walker-step1`, `walker/footstep/walker-step2`).

**Upstream References:** `upstream/src/main/resources/assets/spb-revamped/sounds.json`, `lang/en_us.json`, `models/block/*.json`, `project.md` §4.1, §4.2, §8.4, §10.2, §10.4.

- [ ] **Step 1: Write failing test `resourcepack/test/resourcepack.test.mjs`**

Assert:
1. All 3 zips exist and each is **`<= 150 * 1024 * 1024` bytes** (`150 MB`).
2. `pack.mcmeta` formats match `project.md` §4.1 verbatim, and ALL THREE descriptions carry the full `GPL-3.0` + `SpacePotato` (`SpacePotatoee`) / `Herr Chaos` / `MetaOne` attribution (required by `project.md` §15 and Phase 8's `audit-release.mjs`):
   - `v1_21_9_plus`: `min_format: [69, 0]`, `max_format: [120, 0]` (headroom past `26.4.1`'s `104.0`!).
   - `v1_21_4_to_8`: `pack_format: 64`, `supported_formats: [46, 64]`.
   - `Legacy`: `pack_format: 34`, `supported_formats: [34, 42]`.
3. `assets/theback/sounds.json` has all **65** upstream keys PLUS two unmuted non-Backrooms replay events — **`theback:vanilla_wood_step`** (referencing vanilla `minecraft:step/wood1..6`, the exact files vanilla `block.wood.step` resolves to) and **`theback:vanilla_copper_step`** (referencing vanilla `minecraft:block/copper/step1..6`, the exact files vanilla `block.copper.step` resolves to) — `light_blink` has **8 unique entries** (deduplicating the 3× `light_blink8` entries cleanly with `{"name": "theback:light_blink8", "weight": 3}` to preserve exact upstream 30% probability while eliminating duplicate entries!), and `assets/minecraft/sounds.json` silences **EXACTLY AND ONLY** the two events `block.wood.step` and `block.copper.step` (with `"replace": true, "sounds": [{"name": "theback:silence", "volume": 0.0}]`) so Backrooms floors never double-play while Phase 4's `FootstepManager` broadcasts the audible `theback:vanilla_wood_step` / `theback:vanilla_copper_step` events for players and nearby living entities across ALL non-Backrooms worlds! **The mute set and the replay set MUST be exactly equal:** vanilla `1.21.11` defines **109** `block.*.step` footstep events (`110` distinct values incl. `minecraft:intentionally_empty` ×4 across `1,166` blocks, measured from the locked jar in Phase 0 Spike 1 Step 5), and **25** further wood/copper-family step events are NOT muted (`block.nether_wood.step`, `block.bamboo_wood.step`, `block.cherry_wood.step`, `block.bamboo.step`, `block.azalea.step`, `block.azalea_leaves.step`, `block.flowering_azalea.step`, `block.cherry_leaves.step`, `block.cherry_sapling.step`, `block.mangrove_roots.step`, `block.muddy_mangrove_roots.step`, `block.nether_sprouts.step`, `block.hanging_roots.step`, `block.roots.step`, `block.moss.step`, `block.moss_carpet.step`, `block.chiseled_bookshelf.step`, `block.hanging_sign.step`, `block.copper_bulb.step`, `block.copper_grate.step`, `block.copper_golem_statue.step`, `block.shelf.step`, `block.bamboo_wood_hanging_sign.step`, `block.cherry_wood_hanging_sign.step`, `block.nether_wood_hanging_sign.step`), so the test ALSO asserts that `docs/step-sound-mute-map.json` (Phase 0 Spike 1) maps **no** material from those 25 events into the replay set, and that every material mapped to `block.wood.step` / `block.copper.step` IS in the replay set (zero double-play, zero silence)!
4. `resourcepack/sound-durations.json` has positive `durationMs > 0` for all 15 looping ambience tracks (`ambience`, `water_pipe`, `gas_pipe`, `level2_warp_creaking_loop`, `poolrooms_ambience_noon`, `poolrooms_ambience_sunset`, `smiler_laugh`, `smiler_glitch`, `infinite_grass_ambience`, `wind_tunnel_ambience`, `fluorescent_light`, `fluorescent_light2`, `emergency_light_alarm`, `skinwalker_chase`, `falling`).
5. `v1_21_9_plus` & `v1_21_4_to_8` contain standalone **`assets/theback/items/*.json`** referenced via `DataComponentTypes.ITEM_MODEL` (`theback:flashlight_off`, `theback:flashlight_on`, `theback:backshroom`, `theback:canned_food`, all 30 `theback:smiler_{1..3}_a{01..10}`, plus all `theback:prop/*` `ItemDisplay` models) — ZERO collision with `assets/minecraft/items/*`!
6. `Legacy` contains `assets/minecraft/models/item/{carrot_on_a_stick,warped_fungus_on_a_stick,paper,mushroom_stew,cooked_beef}.json` with matching `custom_model_data` `overrides` (sorted ascending by `custom_model_data` from `carrier-manifest.json`'s `"items"` table, strictly `< 50000`!).
7. `assets/theback/font/overlays.json` defines exact private-use Unicode glyphs (`\uE000` black screen, `\uE001` `you_cant_escape`, `\uE002` `creepy_face1`, `\uE003` `creepy_face2`, `\uE010..\uE020` 17-step stamina gauge frames).
8. `assets/minecraft/blockstates/note_block.json` maps ONLY the **`28` allocated `powered=true, note∈[1..24]` mob-head states** (`custom_head`, `wither_skeleton`, `dragon`, `piglin`, `creeper`) to their `theback:block/*` models AND maps **every other `(instrument, note, powered)` state** (including 100% of `powered=false`, `note=0`, all 16 melodic instruments, and `26.1+` `trumpet*` instruments in `v1_21_9_plus`) cleanly to **`minecraft:block/note_block`** — preserving vanilla Overworld note-block visuals and preventing missing-texture cubes!
9. `assets/minecraft/optifine/texture.properties` exists in **ALL 3 zips** (`v1_21_9_plus`, `v1_21_4_to_8`, AND `Legacy` for `1.21.1` Iris!) and contains exactly `format=lab-pbr/1.3` (Iris `TextureFormatLoader.java:17,36-68` only enables LabPBR mipmap/sampler semantics and `MC_TEXTURE_FORMAT_LAB_PBR_1_3` when this file is present — without it `_s` channels blend linearly across mip levels and the specular sampler is linear!).

- [ ] **Step 2: Implement `resourcepack/ogg-duration.mjs`**

Pure Node Ogg Vorbis parser (~45 lines):
1. Read bytes `[0..128]` for `"OggS"` and `"\x01vorbis"` identification header → `sampleRate = buf.readUInt32LE(vorbisIdx + 12)`.
2. Scan backward from EOF for the last `"OggS"` page capture pattern → `granulePos = Number(buf.readBigInt64LE(lastOggIdx + 6))`.
3. `durationMs = Math.round((granulePos / sampleRate) * 1000)`. Throw if `sampleRate <= 0 || granulePos <= 0`.

- [ ] **Step 3: Implement `resourcepack/generate.mjs`**

1. Run `pack-pbr.mjs` if textures not built.
2. Rewrite all upstream block/item models: **first rewrite PBR texture paths `spb-revamped:block/pbr/<dir>/<file>_color` → `theback:block/<file>` for the 10 sets (`bricks`, `carpet`, `ceiling_tile`, `ceiling_tile_glitched`, `chain_fence`, `concrete`, `crate`, `floor_tiling`, `pavement`, `road`) AND rewrite `spb-revamped:block/dirt_color` → `theback:block/dirt`**, point `pillar`, `fluorescent_light_on`, `thin_fluorescent_light_on`, `tiny_fluorescent_light_on`, `emergency_light_red`, and `emergency_light_white` models to their cloned base diffuse textures so Iris binds their `_s.png` companions, then rewrite remaining `spb-revamped:` → `theback:` (assert no model JSON in any built zip contains `block/pbr/` or `_color` in a `textures` value, and every referenced `theback:block/<set>` exists as `<set>.png`), generate smooth 32-sided cylinder model for `power_pole`, generate 30 Smiler alpha-prebaked billboard models (`smiler_{1,2,3}_a{01..10}.json` using 10 pre-baked alpha-multiplied PNGs from `smiler1.png`, `smiler2.png`, `smiler.png` + matching `_s.png` emissive maps!).
3. Generate `assets/minecraft/blockstates/{note_block,tinted_glass,waxed_oxidized_cut_copper_slab,waxed_weathered_cut_copper_stairs,waxed_exposed_cut_copper_stairs}.json` directly from `carrier-manifest.json` (preserving upstream `y`/`x` rotations under the swapped vanilla `facing` key for BOTH `slope` and `new_stairs`!).
4. Emit `assets/minecraft/optifine/texture.properties` with `format=lab-pbr/1.3` into **ALL 3 zips** (`v1_21_9_plus`, `v1_21_4_to_8`, AND `Legacy` for `1.21.1` Iris! Required for Iris LabPBR 1.3 mipmap/sampler semantics + `MC_TEXTURE_FORMAT_LAB_PBR_1_3`).
5. Generate custom item definitions:
   - `1.21.4+` (`v1_21_9_plus` & `v1_21_4_to_8`): standalone `assets/theback/items/*.json` referenced directly via `DataComponentTypes.ITEM_MODEL` (`theback:flashlight_off`, `theback:flashlight_on`, `theback:backshroom`, `theback:canned_food`, `theback:prop/<id>`, `theback:smiler_<v>_a<f>`) — ZERO collision with vanilla items or BetterModel!
   - `Legacy` (`1.21.0–1.21.3`): `assets/minecraft/models/item/{carrot_on_a_stick,warped_fungus_on_a_stick,paper,mushroom_stew,cooked_beef}.json` with sorted `custom_model_data` overrides matching the deterministic CMD IDs stored in `carrier-manifest.json` (`1000..1999`, leaving `>= 50000` exclusively for BetterModel!).
6. Copy all **139 referenced** `.ogg` files into `assets/theback/sounds/` (explicitly logging the 4 upstream-unreferenced `.ogg` files out of 143 total: `level324/tunnel_abience`, `level324/walker-start-screech`, `walker/footstep/walker-step1`, `walker/footstep/walker-step2`), rewrite `assets/theback/sounds.json` deduplicating `light_blink8`'s 3× entries with `{"name": "theback:light_blink8", "weight": 3}` (explicit bugfix preserving exact upstream 30% weight cleanly!) PLUS the two unmuted Overworld replay events (`vanilla_wood_step` → `minecraft:step/wood1..6`, `vanilla_copper_step` → `minecraft:block/copper/step1..6`), compute `resourcepack/sound-durations.json`, copy `lang/en_us.json` remapped to `theback` + exact death messages (`death.attack.acid`, `death.attack.smiler`, `death.attack.skin_walker`).
7. Build all 3 zips (`zlib: { level: 6 }`) and write `checksums.json` with SHA-1 hashes.

- [ ] **Step 4: Run generator and test**

Run: `node resourcepack/generate.mjs && node --test resourcepack/test/resourcepack.test.mjs`
Expected: PASS; prints exact sizes of all 3 zips (`~90–115 MB`, well under `150 MB`) and SHA-1 hashes.

- [ ] **Step 5: Commit**

```powershell
git add resourcepack/ogg-duration.mjs resourcepack/generate.mjs resourcepack/test/resourcepack.test.mjs resourcepack/sound-durations.json
git commit --no-verify -m "feat: build multi-version 1:1 resource pack pipeline with font overlays and Ogg duration index"
```

**Task Test:** `node --test resourcepack/test/resourcepack.test.mjs` exits `0` AND `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }` still passes with `carrier-manifest.json` + `sound-durations.json` bundled (`< 5 MB`).

**Task Review Checklist:**
- [ ] All 3 zips are `<= 150 MB` and have exact `pack.mcmeta` ranges (`[69,0]..[120,0]`, `[46,64]`, `[34,42]`).
- [ ] `light_blink8` appears ONCE in `assets/theback/sounds.json` (with `"weight": 3` preserving exact upstream 30% probability cleanly).
- [ ] `v1_21_9_plus` uses `assets/theback/items/*.json` (`item_model`), zero vanilla item overrides clobbered.
- [ ] `Legacy` `custom_model_data` overrides are strictly ascending and `< 50000` (BetterModel uses `>= 50000`).

---

### Task 1.6: BetterModel `.bbmodel` Rigs & Legacy Pack Converter (`models/`)

**Files:**
- Create: `models/build-bbmodels.mjs` (converts `upstream/src/main/resources/assets/spb-revamped/geo/entity/{skin_walker_final_default,walker}.geo.json` + `animations/entity/skinwalker.animation.json` + textures deterministically into valid Blockbench `.bbmodel` v4.10 files, adds a LabPBR `_s.png` porosity sentinel `B = 254` on `final_form_head_texture` so Phase 6G's `distorted_entity` shader targets ONLY SkinWalker's head without affecting other `ItemDisplay`s, exports the human disguise `transition` animation `.bbmodel` for BetterModel `PlayerLimb`, and zips `models/build/TheBack-BetterModel-Sources.zip` for Phase 8!)
- Create: `models/skin_walker_final.bbmodel`
- Create: `models/skin_walker_disguise.bbmodel` (BetterModel `PlayerLimb` human disguise rig with the baked `11.0s` = `220`-tick `transition` reveal animation played during `t=0..220` BEFORE swapping to `skin_walker_final`!)
- Create: `models/walker.bbmodel`
- Create: `resourcepack/build-bettermodel-legacy.mjs` (used if `docs/phase-0-decisions.json` `betterModelLegacySupport === "GENERATED_LEGACY_OVERLAY"`)
- Create: `models/test/bbmodel.test.mjs`

**Interfaces:**
- Consumes: `upstream/.../geo/entity/{skin_walker_final_default,walker}.geo.json`, `upstream/.../animations/entity/skinwalker.animation.json`, `upstream/.../textures/entity/skinwalker/{skinwalker_legs_texture,final_form_head_texture,skinwalker_eyes}.png`, `upstream/.../textures/entity/walker/walker.png`.
- Produces: Three deterministic `.bbmodel` files ready for `plugins/BetterModel/models/` with exact bone names matching Phase 5's IK driver (`base_leg1..4`, `seg1..4_leg1..4`, `head`, `headwear`, `body`; `root`, `body`, `head`, `eyes`, `abdomin`, `bone`, `base_leg1..6`, `segment1..5_leg1..2`, `segment1..6_leg3..6`).

**Upstream References:** `upstream/src/main/resources/assets/spb-revamped/geo/entity/skin_walker_final_default.geo.json`, `walker.geo.json`, `animations/entity/skinwalker.animation.json`, `SkinWalkerRenderer.java:46-66,226-253`, `WalkerRenderer.java:128-145`.

- [ ] **Step 1: Write failing test `models/test/bbmodel.test.mjs`**

Parse `models/skin_walker_final.bbmodel`, `models/skin_walker_disguise.bbmodel`, and `models/walker.bbmodel` and assert:
1. `skin_walker_final.bbmodel`:
   - Contains 4 distinct texture entries (`player_placeholder` `64×64`, `skinwalker_legs_texture` `64×64`, `final_form_head_texture` `512×512`, `skinwalker_eyes` `512×512`) with per-element UV coordinates clamped cleanly inside each texture's exact `(uv_width, uv_height)` (NO 512-space UV referencing a 64×64 sheet!).
   - Contains all 37 bones including `body`, `head`, `headwear`, `base_leg1..4`, and all 16 `seg{1..4}_leg{1..4}`.
   - Contains baked `transition` animation (`11.0s` = `220` ticks, zero Molang `variable.random` or unsupported `step` easing — expanded to explicit linear keyframes!).
2. `skin_walker_disguise.bbmodel`:
   - Valid Blockbench v4.10 JSON with the `PlayerLimb` human disguise rig and the baked `11.0s` (`220`-tick) `transition` reveal animation (zero Molang expressions).
3. `walker.bbmodel`:
   - Contains all 52 bones including `root`, `body`, `head`, `eyes`, `abdomin`, `bone`, `base_leg1..6`, `segment{1..5}_leg{1..2}`, `segment{1..6}_leg{3..6}`.
   - Preserves exact `±90°` local cube rotations on leg segments so `+Z` faces along each IK segment.
   - `eyes` bone references `walker.png` UVs (NOT `walker_eyes.png`!) and is tagged for fullbright `Brightness(15, 15)` rendering in BetterModel.

- [ ] **Step 2: Implement `models/build-bbmodels.mjs` and run generator + test**

Run: `node models/build-bbmodels.mjs && node --test models/test/bbmodel.test.mjs`
Expected: PASS.

- [ ] **Step 3: Implement `resourcepack/build-bettermodel-legacy.mjs` (if `GENERATED_LEGACY_OVERLAY`)**

Reads BetterModel's generated `1.21.4+` output zip (`models/build/TheBack-BetterModel-Pack.zip`, produced reproducibly by Phase 8's `models/export-bettermodel-pack.{ps1,sh}`, containing `assets/theback_models/items/*.json`) and emits `resourcepack/build/BetterModel-Legacy.zip` (`pack_format: 34`, `supported_formats: [34, 42]`, mapping `theback_models` models into `leather_horse_armor.json` CMD `>= 50000` overrides; its `pack.mcmeta` description carries the full `GPL-3.0` + `SpacePotato` (`SpacePotatoee`) / `Herr Chaos` / `MetaOne` attribution required by Phase 8's `audit-release.mjs`).

- [ ] **Step 4: Commit**

```powershell
git add models/ resourcepack/build-bettermodel-legacy.mjs
git commit --no-verify -m "feat: add deterministic BetterModel .bbmodel builder for SkinWalker and Walker rigs"
```

**Task Test:** `node --test models/test/bbmodel.test.mjs` exits `0`.

**Task Review Checklist:**
- [ ] `skin_walker_final.bbmodel` splits the `512×512` head/eyes textures cleanly from the `64×64` skin/legs sheets.
- [ ] `walker.bbmodel` `eyes` bone uses `walker.png` UVs (matching `WalkerRenderer.java:128-145`).
- [ ] Zero Molang expressions remain in baked keyframes.

---

## Phase 1 Test Gate

Run all checks in one chain:
```powershell
node resourcepack/build-manifest.mjs && node resourcepack/pack-pbr.mjs && node resourcepack/generate.mjs && node models/build-bbmodels.mjs && node --test resourcepack/test/*.test.mjs models/test/*.test.mjs && & { Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location } }
```
Expected: ALL unit tests PASS, plugin jar `< 5 MB`, all 3 Core RP zips `<= 150 MB`, zero warnings/errors.

## Phase 1 Review Gate

- [ ] `carrier-manifest.json` covers all 74 blocks / 333 states with zero duplicate carriers and zero `trumpet*` `note_block` instruments.
- [ ] LabPBR 1.3 tests pass (`_n.png` alpha = height, `_s.png` alpha = `255` on non-emissive blocks, `< 255` on lit lenses).
- [ ] `datapack/` has `has_fixed_time: false` on all 4 dimension types and silent `mood_sound` on all 6 biomes.
- [ ] Plugin jar `< 5 MB` with zero `.png`/`.ogg` inside; RP zips `<= 150 MB` each.
- [ ] Load `TheBack-RP-v1_21_9_plus.zip` + BetterModel rigs on real `1.21.11` client in an Overworld world: verify Overworld barrels, diorite stairs, iron bars, sea lanterns, grass, stone, and wood look 100% vanilla!
