# TheBack — Complete 1:1 Specification & Technical Architecture

> **Purpose:** This document is the single, exhaustive, source-verified blueprint for rebuilding **SpacePotatoee's _SP-Backrooms Revamped / Minecraft Backrooms Found Footage_ (`spb-revamped`, v1.1.8, Fabric 1.20.1)** from scratch as **TheBack** — a faithful **1:1 Paper 1.21.11 server** experience with **zero required client mods**, a **lean multi-version resource pack**, and an **optional live-reloading Iris shader pack** targeting the original Veil pipeline's photorealistic/surreal look.
>
> **Sole source of truth:** The unmodified official repository [`SpacePotatoee/MinecraftFoundFootage`](https://github.com/SpacePotatoee/MinecraftFoundFootage), cloned locally at [`upstream/`](upstream/) (HEAD `0c46c83`, `2026-07-21`). Do **not** draw assets, models, shaders, or design decisions from any third-party fork or prior rewrite.

---

## 1. Vision, Goals & Non-Negotiable Constraints

### 1.1 Player Experience
1. Players join a **Paper 1.21.11** server on a **vanilla client** (zero mods required).
2. On join, the server auto-pushes a **lean custom resource pack** (`< 25 MB`, target `< 15 MB`) containing all 74 block visuals, custom item models, 65 sound events / 143 `.ogg` files, custom font overlays, and LabPBR 1.3 maps.
3. Players who want the **full Found Footage cinema visuals** drop in the optional **Iris shader pack** (toggleable/live-reloadable via Iris without relaunching Minecraft — Iris reloads with the `Reload Shaders` keybind, default `R`, or the shader menu).
4. **Cross-version support:** Server runs Paper `1.21.11`; **ViaVersion + ViaBackwards (`v5.x`)** allow clients from **`1.21.x` through the latest `26.x` releases** (`26.1`–`26.4+`), paired with version-aware resource pack overlays / per-protocol pack selection.

### 1.2 Locked Product Decisions
| Decision | Locked Choice | Rationale |
|---|---|---|
| **Server platform** | Paper `1.21.11` (Java 21) + ViaVersion/ViaBackwards `v5.x` | Stable baseline with modern components, `Display` entities, `item_model`, `Attribute.JUMP_STRENGTH`, and Moonrise light engine. |
| **Core fidelity target** | **1:1 port of everything in the mod** | Blocks, exact worldgen, exact portal mechanics, items, all 3 entities (SkinWalker, Smiler, Walker), sounds, events, cutscene, stamina, no-jump, crates, and shader visual effects. |
| **Transitions (0→1, 1→2)** | **Individual players by default** (`transitions.party-mode: false` toggle) | Prepares for public multiplayer, lobbies, and solo/party campaigns post-1:1 without breaking the source mechanic option. |
| **Dimensions** | **Custom datapack dimension types & dimensions** (`theback:*`) | Clean Iris `dimension.properties` isolation (zero Overworld VHS pollution), exact `has_skylight`, `min_y`, `ambient_light`, and biome fog/sky colors. |
| **Entity rendering** | **Best vanilla-client option:** BetterModel (`ItemDisplay` packet bone-rigging + IK) + fake-player SkinWalker disguise + billboard `ItemDisplay` Smiler | Delivers true 3D animated entities on vanilla clients with zero client mods. |
| **Resource pack hosting** | HTTPS host (dev HTTP / GitHub Releases / CDN) + SHA-1 pushed on join | Reliable auto-push with protocol-aware fallback for `1.21.0–1.21.3`. |
| **Post-1:1 server features** | **Deferred until after 1:1 parity** | Lobby, party queues, single-player campaign instances, leaderboards, cosmetics, and optional extras come strictly after Phase 8. |
| **Source of truth** | `upstream/` (`SpacePotatoee/MinecraftFoundFootage`) | Clean, unmodified upstream clone only; zero prior fork code or assets. |

### 1.3 Anti-Slop Quality Bar
- **Never claim a shader "works" or "looks amazing" without real Iris client screenshots** across Overworld + all 6 levels + cutscene + flashlight + blackout + Poolrooms sunset + Level 2 warp + Smiler glitch.
- **Never fake effects the original mod didn't have** (e.g., CRT scanlines, tracking bars, crushed black vignette, or idle pixelation—**none of those exist in `SpacePotatoee/MinecraftFoundFootage`!**).
- **Never invent unrequested mechanics before 1:1 parity** (no Sanity, Battery, Almond Water, or Liquid Pain until post-1:1 opt-in modules).
- **Fail closed** on unknown NBT block states, duplicate carriers, missing sound keys, missing Fabric reference snapshots, or shader compilation errors.

---

## 2. Upstream Source Mod Inventory (`SpacePotatoee/MinecraftFoundFootage`)

Verified directly from unmodified [`upstream/src/main/`](upstream/src/main/) (HEAD `0c46c83`, `2026-07-21`):
- **Name / ID / Version:** *SP-Backrooms Revamped* (`spb-revamped`), **`mod_version=1.1.8`**, **MC `1.20.1`**, Yarn `1.20.1+build.10`, Fabric Loader `0.16.5`, Java `>=17`
- **License (note discrepancy!):** `upstream/LICENSE` is **`GPL-3.0`** (*GNU General Public License v3, 29 June 2007*), while `fabric.mod.json` declares `"license": "LGPL-3.0-only"`. **Treat the repo under the stricter `GPL-3.0` terms until SpacePotatoee clarifies.** Authors: **SpacePotato**, **Herr Chaos**, **MetaOne**.
- **Original dependencies (`gradle.properties`):** Fabric API `0.92.2+1.20.1`, Veil `1.0.0.228`, Cardinal Components `5.2.2` (`player`, `events`, `skw`, `smi`), GeckoLib `4.4.9`, MidnightLib `1.4.1-fabric`, ModMenu `7.2.2`, Simple Voice Chat `1.20.1-2.4.32`
- **Original incompatibilities:** Sodium, Iris, OptiFine, Lithium, Phosphor, Indium, Create, Modern Industrialization (because it used a custom **Veil/Pinwheel** deferred GPU pipeline)
- **Dual namespace quirk:** Assets span **two namespaces**: `spb-revamped:` (77 Pinwheel files + all textures/sounds/structures) and **`spbrevamped:`** (NO hyphen! 13 Pinwheel files including `area`, `point`, `mix`, `warp_player`, `warp_solid`, `minecraft_core/rendertype_solid`). **Unify everything cleanly under `theback:` (plugin/datapack/pack) while mapping upstream assets cleanly.**
- **Upstream `slope.json`:** Use the original Blockbench geometry from `upstream/src/main/resources/assets/spb-revamped/models/block/slope.json` verbatim.
- **Upstream networking note:** Upstream C2S `SyncServerComponent` accepts `"beingCaptured"`, `"cutscene"`, `"flashlight"`, `"glitch"`, `"teleporting"` directly, and `SeeActiveSkinwalkerSync` trusts the client boolean; **on our public Paper server, make every state change server-authoritative** instead of trusting raw client flags.

Exact verified counts:
| Category | Count | Details |
|---|---:|---|
| Custom dimensions | **6** | `level0`, `level1`, `level2`, `poolrooms`, `infinite_field`, `level324` (+ `overworld` wrapper; `nether`/`end` exist unregistered) |
| Dimension types | **4** | `level0_type`, `poolrooms_type`, `infinite_field`, `level324` |
| Biomes | **4** | `base_backrooms_biome`, `poolrooms_biome`, `infinite_field`, `level324` |
| Structure `.nbt` files | **285** | `2.58 MB` total (`level0`: 50, `level1`: 102, `level2`: 37, `poolrooms`: 85, `inf_grass`: 5, `level324`: 3, root unused: `blue`/`floor`/`red`: 3) |
| Custom blocks | **74** | **All 74 have `hardness(-1f)`, `noBlockBreakParticles()`, and `luminance = 0`!** (Zero vanilla block light in original mod; all light came from Veil deferred lights.) |
| Active items | **2** | `backshroom`, `canned_food` (`GasPumpItem` exists unregistered) |
| Loot tables | **1** | `crate_loot_table.json` (embedded in 14 NBTs) |
| Custom entities | **3** | `skin_walker`, `smiler`, `walker` (no natural biome spawns) |
| World event files | **15** | 2 base/helper (`AbstractEvent`, `EventSounds`) + `EmptyEvent` + 12 real events |
| `sounds.json` keys | **65** | **144** sound entries (`light_blink8` appears 3 times — 2 duplicates), **143** `.ogg` files, **63** active `ModSounds` (`zoomin`/`zoomout` unused; `entering_the_backrooms_alarm` commented) |
| Pinwheel shader files | **90** | 77 (`spb-revamped`) + 13 (`spbrevamped`): 2 `.comp`, 24 `.fsh`, 6 `.glsl`, 1 `.gsh`, 39 `.json`, 4 `.txt`, 14 `.vsh` |
| Shader textures | **23** | 20 PNGs + 3 `.mcmeta` (`blur:true` on `puddle_noise`, `water_noise`, `water_normal`); `clouds1.png` unused |
| Block & PBR textures | **103** | **30** files in `textures/block/pbr/` (10 sets × `_color`/`_normal`/`_height`) + `dirt_color.png` + 72 other block PNGs |
| Networking packets | **3 C2S / 5 S2C** | `targ_ent`, `see_skin`, `comp_sync` / `scr_shake`, `blk_screen`, `rl_lights`, `snd`, `ltos` |
| Gamerules | **1** | `stuck_in_the_backrooms` (default `false`) |

---

## 3. Target Workspace Layout (`TheBack/`)

```text
TheBack/
├── project.md                         # This master specification
├── LICENSE                            # GPL-3.0 (matching upstream/LICENSE; upstream attribution preserved)
├── build.ps1 / build.sh               # Builds plugin jar, datapack, resource pack (+ SHA-1), shader pack, validates shaders
├── upstream/                          # Gitignored or submodule read-only clone of SpacePotatoee/MinecraftFoundFootage
├── theback-plugin/                    # Paper 1.21.11 plugin (Gradle Kotlin DSL, Java 21)
│   ├── build.gradle.kts               # Bundles ONLY data/spb-revamped/structures/ (2.58 MB) + loot table — NEVER client textures/OGGs!
│   └── src/main/java/com/theback/
│       ├── TheBackPlugin.java         # Slim lifecycle wiring
│       ├── config/TheBackConfig.java  # Immutable validated config + hot-reload classification
│       ├── datapack/                  # Installs/verifies embedded custom dimension/biome datapack
│       ├── carrier/                   # CarrierManifest v2, O(1) EnumSet CarrierRegistry, protection listener
│       ├── nbt/                       # Gzip NBT reader, palette translator, template diagnostics CLI
│       ├── level/                     # 6 LevelDefinitions + world metadata versioning + /spb reset
│       ├── worldgen/                  # Exact 1:1 generators + bounded Caffeine LRU caches + deterministic RNG/Perlin/Simplex
│       ├── light/                     # Isolated Moonrise checkBlock hook + unified LightLeaseRegistry
│       ├── flashlight/                # NaN-free 3D DDA raycaster + held-item ON/OFF swap + lease client
│       ├── flicker/                   # Chunk-section-indexed FixtureIndex + scoped Flicker/Blackout controller
│       ├── session/                   # Durable SessionStore (ItemStack.serializeAsBytes() + resume-safe state machine)
│       ├── cutscene/                  # Overworld suffocation -> spectator camera rail fall -> title -> flashlight
│       ├── entity/                    # SkinWalker, Smiler, Walker AI + BetterModel rigging + fake-player disguise + glitch dmg
│       ├── events/                    # WorldEventScheduler + all 12 upstream events (exact delays/probabilities/sounds)
│       ├── mechanics/                 # Stamina (0..300 exact), Attribute.JUMP_STRENGTH=0, Footsteps, Carpets, Crates, Visibility
│       ├── transitions/               # All 9 transitions + L324 wool teleporters + solo/party toggle + stuck_in_the_backrooms
│       ├── audio/                     # SoundCatalog (startup-verified vs sounds.json) + looping per-level ambience
│       ├── shader/                    # Server->Iris signal encoder (playerTime, darkness, blindness, lightning, heldItemId)
│       ├── compat/                    # ViaVersion protocol lookup (per-version pack selection) + optional SVC soft-dep mimicry
│       ├── command/                   # /spb + /level + /backroomsevent + /skinwalker + /release + /gimmmiemyinventoryback
│       └── diagnostics/               # SelfTest (real measured light!) + fixed-seed Fabric<->Paper snapshot gate
├── datapack/                          # Custom dimension_types, dimensions, biomes (embedded/installed automatically)
├── resourcepack/                      # Multi-version Node build pipeline driven by shared carrier-manifest.json
│   ├── generate.mjs                   # Validates 74 carriers, packs LabPBR 1.3 correctly, builds item_model + legacy overlays + font glyphs
│   └── overlays/                      # v1_21_0_to_3/, v1_21_9_plus/, v26_x/
├── shaderpack/                        # Optional live-reloading Iris shader pack
│   ├── shaders.properties             # Profiles (Cinema GL4.3 / High / Medium / macOS GL4.1 / Performance), LabPBR, customUniforms
│   ├── dimension.properties           # Explicit mapping for all 6 custom theback:* dimensions + minecraft:overworld
│   ├── block.properties               # Complete BlockIdMap + emitter/ON-OFF state tags + material tags
│   ├── item.properties                # flashlight_on vs flashlight_off heldItemId
│   ├── entity.properties              # Display/monster IDs where useful
│   └── shaders/
│       ├── lib/                       # Shared includes: common, accurateuv, shadows, sky, puddles, ssr, ssao, fog, vhs, glitch, warp, flashlight
│       ├── gbuffers_*.{vsh,gsh,fsh}   # Terrain (POM/PBR + warp), water, entities (Smiler/SkinWalker), skybasic, hand
│       ├── shadow.{vsh,fsh}           # 2048x2048 distorted shadowmap + Level 0 ceiling clip y>9
│       ├── shadowcomp*.csh            # GL 4.3 emitter voxelization into SSBO / 3D light grid (guarded #ifdef GL43)
│       ├── deferred*.{vsh,fsh,csh}    # Deferred fluorescent/area/point lights + DDA shadows + local spotlight flashlight + SSAO
│       ├── composite*.{vsh,fsh}       # Poolrooms water SSR/caustics, puddles, L1 mist, sun shafts, L324 9 cones, bloom mip chain
│       ├── final.{vsh,fsh}            # Velocity motion blur, perspective-zoomed barrel, YUV grain + VHS chroma noise, glitch, overlays
│       └── <dim_folder>/              # level0/, level1/, level2/, poolrooms/, infinite_field/, level324/, overworld/
├── tools/
│   ├── glsl-matrix-check.sh           # Runs glslangValidator across every shader × every profile/dimension macro combo
│   └── snapshot-diff.mjs / parity     # Fixed-seed Fabric reference vs Paper candidate diff harness
└── docs/
    ├── carrier-fidelity.md            # Auto-generated from carrier-manifest.json + Paper Material API
    └── visual-qa-matrix.md            # Required Iris + vanilla screenshot acceptance matrix
```

---

## 4. Multi-Version Compatibility (`1.21.x` → `26.x`) & ViaVersion Strategy

### 4.1 Verified `pack_format` Table
| Minecraft Java | Resource Pack Format | Data Pack Format | Item Model System |
|---|---:|---:|---|
| `1.21 / 1.21.1` | `34` | `48` | Legacy `models/item/*.json` `overrides` |
| `1.21.2 / 1.21.3` | `42` | `57` | Legacy `models/item/*.json` `overrides` |
| `1.21.4` | `46` | `61` | **New `assets/*/items/*.json` (`item_model` component)** |
| `1.21.5` | `55` | `71` | New `items/*.json` |
| `1.21.6` | `63` | `80` | New `items/*.json` |
| `1.21.7 / 1.21.8` | `64` | `81` | New `items/*.json` |
| `1.21.9 / 1.21.10` | `69.0` | `88.0` | New `items/*.json` + `min_format`/`max_format` |
| **`1.21.11` (Server)** | **`75.0`** | **`94.1`** | New `items/*.json` + `skybox`/`cardinal_light` dim fields |
| `26.1 / 26.1.2` | `84.0` | `101.1` | New `items/*.json` |
| `26.2` | `88.0` | `107.1` | New `items/*.json` (Vulkan prep begins in client) |
| `26.3 / 26.4` | `97.1+` | newer | New `items/*.json` |

### 4.2 Delivery Strategy
1. **Server runtime:** Paper `1.21.11` + **ViaVersion `v5.x`** (newer `26.x` clients → `1.21.11`) + **ViaBackwards `v5.x`** (`1.21.0–1.21.10` clients → `1.21.11`).
2. **Resource pack builds (generated by one `generate.mjs` pass — 3 clean protocol-targeted zips so zero `pack.mcmeta` parser warnings occur!):**
   - **`TheBack-RP-v1_21_9_plus.zip`** (`1.21.9` → `26.x`): uses **`min_format: [69, 0]` / `max_format: [99, 0]`** (in both `pack` and `overlays.entries[]` — required syntax since `1.21.9`!) + `assets/minecraft/items/*.json` (`item_model`).
   - **`TheBack-RP-v1_21_4_to_8.zip`** (`1.21.4` → `1.21.8`): uses `pack_format: 64`, **`supported_formats: [46, 64]`**, `overlays.entries[].formats`, + `assets/minecraft/items/*.json`.
   - **`TheBack-RP-Legacy.zip`** (`1.21.0` → `1.21.3`): uses `pack_format: 34`, `supported_formats: [34, 42]`, and legacy `models/item/*.json` `overrides` for `custom_model_data`.
   - On `PlayerJoinEvent`, query `Via.getAPI().getPlayerVersion(uuid)` (soft-depend on ViaVersion; fallback to `v1_21_9_plus`) and push the exact matching zip + SHA-1!
3. **Important ViaBackwards caveat for Iris + custom dimensions:**
   - ViaBackwards translating custom `theback:*` dimension registry keys down to older clients can strip/desync dimension names inside Iris's `dimension.properties`, causing Iris to fall back to Overworld shaders.
   - **Mitigation:** Document that **full custom-dimension Iris accuracy is guaranteed on native `1.21.11` (and tested `26.x` via ViaVersion)**; also keep a **fallback biome/time/skylight discriminator** in the shader pack wildcard folder (`*`) so older ViaBackwards clients still degrade gracefully rather than showing bright Overworld fog in Level 0!
4. **Live Reload UX Conflict (`R` key):**
   - Iris's default `Reload Shaders` keybind is **`R`** — the same default key the original mod used for Flashlight!
   - **Solution:** On a vanilla Paper server, plugins cannot read raw `R` keystrokes. Trigger Flashlight via **Right-Click** (while holding flashlight) **OR Swap-Offhand (`F`)** (optional config, cancelling item swap when holding flashlight — instant muscle-memory key!). Note in player onboarding/README that Iris users keep `R` for live shader reload!

---

## 5. Custom Dimensions & Biomes (`datapack/`)

### 5.1 Dimension Types (exact upstream values, updated for 1.21.11 schema)
> **Critical 1.21.11 schema change (Datapack Format `94.1`):** Mojang removed legacy `effects` and replaced it with **`skybox`** (`"overworld" | "end" | "none"`) and **`cardinal_light`** (`"default" | "nether"`), plus moved gameplay rules (`minecraft:gameplay/water_evaporates`, `minecraft:gameplay/bed_rule`, etc.) under **`attributes`** (+ `timelines`). Do **not** blindly copy `1.20.1` `dimension_type` JSON fields (`effects`, `bed_works`, `ultrawarm`, etc.) — validate the exact accepted JSON against the live Paper `1.21.11` server / data generator during Phase 0. Note also that this shift broke Iris's automatic Nether/Overworld guessing, making explicit `dimension.properties` **mandatory**.

Shared base behavior across all 4 types (from `data/spb-revamped/dimension_type/*.json`, mapped to `1.21.11` schema + `attributes` in Phase 0):
- `ambient_light: 0.0`, `bed_works: false` (→ `attributes.minecraft:gameplay/bed_rule` w/ `can_sleep: "never"`, `can_set_spawn: "never"`), `coordinate_scale: 1.0`, `has_ceiling: false`, `has_raids: false`, `height: 384`, `logical_height: 384`, `monster_spawn_block_light_limit: 0`, `monster_spawn_light_level: {"type":"minecraft:uniform","value":{"min_inclusive":0,"max_inclusive":0}}` (exact upstream `{0,0}`), `natural: false`, `piglin_safe: false`, `respawn_anchor_works: false`, `ultrawarm: false` (→ `attributes.minecraft:gameplay/water_evaporates: false`).
- **Recommended `skybox` / `cardinal_light` mapping:** `enclosed_type` → `skybox: "none"`, `cardinal_light: "default"` (or `"nether"` — test shading feel in Phase 0); `poolrooms_type`, `infinite_field_type`, `level324_type` → `skybox: "overworld"`, `cardinal_light: "default"`.
- **`fixed_time` strategy:** Upstream sets `fixed_time: 6000` on all 4 types. **Recommendation:** **Omit `fixed_time`** on `enclosed_type` (`has_skylight: false` — vanilla skylight is already 0!) and freeze `doDaylightCycle = false` on the world so **`player.setPlayerTime(encoded, false)` works as our private per-player shader signaling channel** (Section 11.2)! Empirically verify in Phase 0 spike that Iris's `worldTime` reflects `player.setPlayerTime()`.

| Datapack ID | `has_skylight` | `min_y` | `infiniburn` | Used by Dimensions |
|---|---|---:|---|---|
| `theback:enclosed_type` (`level0_type`) | `false` | `0` | `#minecraft:infiniburn_end` | `theback:level0`, `theback:level1`, `theback:level2` |
| `theback:poolrooms_type` | `true` | `-64` | `#minecraft:infiniburn_end` | `theback:poolrooms` |
| `theback:infinite_field_type` | `true` | `0` | `#minecraft:infiniburn_overworld` | `theback:infinite_field` |
| `theback:level324_type` | `true` | `-16` | `#minecraft:infiniburn_overworld` | `theback:level324` |

*(Check Paper `1.21.11` world creation: Paper allows loading datapack dimensions directly via `world/datapacks/`, OR attaching custom `ChunkGenerator`s per custom dimension via `bukkit.yml` / plugin `getDefaultWorldGenerator` / Paper API / minimal NMS `LevelStem` hook — validate exact hook in Phase 0 spike!)*

### 5.2 Biomes (exact upstream JSON values)
All 4 have empty `carvers`, `features`, `spawn_costs`, `spawners`, `temperature: 0.8`, `water_color: 4159204` (`#3F76E4`), `water_fog_color: 329011` (`#050533`).
*(Note: Keep unique biome IDs per level too—even splitting `level0`, `level1`, `level2` into 3 biomes with identical properties if helpful—so custom biome checks/tint/Iris fallbacks can distinguish all 6 levels cleanly!)*

| Biome | `downfall` | `has_precipitation` | `fog_color` | `sky_color` |
|---|---:|---|---:|---:|
| `base_backrooms_biome` (L0/L1/L2) | `0.0` | `false` | `0` (`#000000`) | `0` (`#000000`) |
| `poolrooms_biome` | `0.4` | `false` | `16777215` (`#FFFFFF`) | `16777215` (`#FFFFFF`) |
| `infinite_field` | `0.4` | `false` | `12638463` (`#C0D8FF`) | `7907327` (`#78A7FF`) |
| `level324` | `1.0` | `true` | `12638463` (`#C0D8FF`) | `7907327` (`#78A7FF`) |

---

## 6. Exact 1:1 World Generation & Maze Specification

Global constants:
- `FINAL_MAZE_SIZE = 5` (macro grid spacing = `5` chunks = **`80 × 80` blocks**).
- `exitSpawnRadius`: default **`300`** (`200..1000` in config).
- Chunk base: `seaLevel = 0`, `minY = 0` (except Poolrooms `-64`, L324 `-16`), `height = 384`, no vanilla noise/caves/ores/biomes/mobs.
- **Deterministic RNG:** Upstream uses unseeded `Random.create()` inside chunk calls! Replace with **coordinate-derived seeded streams** (`seed ^ hash(cx, cz, salt)`) so chunk generation is **100% order-independent** under Paper/Moonrise parallel chunk generation, while retaining a separate `source-replay` stream mode for the fixed-seed Fabric ↔ Paper parity snapshot gate!
- **Thread-safe bounded caching:** Replace unbounded/`clear()`-storm maps with **Caffeine** caches (e.g., `maximumSize = 512`, `expireAfterAccess = 10m`) in ALL 6 generators!
- **NBT packaging:** `theback-plugin/build.gradle.kts` includes **only** `data/spb-revamped/structures/**/*.nbt` (`2.58 MB`) and `loot_tables/crate_loot_table.json`. Target jar size: **`< 5 MB`**.
- **Moonrise Light Engine Rule:** On Paper `1.21.11`, Bukkit light *decreases* propagate automatically; light *increases* stay at `0` unless you call `ThreadedLevelLightEngine#checkBlock(BlockPos)` (resolved via reflection: `CraftWorld → ServerLevel → ServerChunkCache → ThreadedLevelLightEngine`). **Never call `runLightUpdates()`** (throws `UnsupportedOperationException` on Moonrise). Affected chunks must stay loaded while the async relight runs.

### Level-by-Level Exact Rules

1. **Level 0 (`theback:level0`)** — Spawn `(0, 21, 0)` (noclip lands at `(1.5, 22, 1.5)`), `RoomCount(8)`, 50 NBTs (`aroom..eroom_1..8`, `megaroom1..6`, `roof1..2`, `floor`, `stairwell_0`).
   - Start chunk `(0,0)`: fill `y=25, x=0..15, z=0..15` with `ceiling_tile` except **`(0, 25, 0) = ghost_ceiling_tile`**; place `megaroom1` ×4 at `(-32,18,-32), (0,18,-32), (-32,18,0), (0,18,0)`.
   - Macro (`chunkX%5==0 && chunkZ%5==0`): `megaRooms = rand[1..2]`. If `dist((x,20,z), (0,20,0)) > exitSpawnRadius && megaRooms != 1`: place `stairwell_0` at `(x+15, 4, z+15)`. If `megaRooms == 1 && !nearRedWool(y=19, i,j ∈ {-80,0,80})`: pick `1..6`; for `1..2` place 2×2 at `(x-32/x, 18, z-32/z)` (no maze); for `3..6` place at `(x-16, 18, z-16)` + maze. Else maze only.
   - `Level0MazeGenerator`: origin `(x-32, z-32)`, `size=16, rows=5, cols=5`, eligible if `y=19` air; recursive backtracker; checks `LIME_WOOL` at `y=19` (and `y=4` for N/W stairwell openings); opens macro borders South `(0,2,4)`, West `(0,2,4)`, North `(4,2,0)`, East `(4,2,0)`; draws at `y=20`.
   - **Roof pass (every chunk!):** 2×2 of 8×8 roofs (`i,j ∈ {0,1}`); if `(x+8i,18,z+8j) != CYAN_WOOL && (x+8i,25,z+8j) == AIR`, place `roof2` (1/5) or `roof1` (4/5), rot `NONE` (1/2) or `CLOCKWISE_90` (+7 X, 1/2).
   - Crate loot NBTs (6): `aroom_5, aroom_8, broom_3, eroom_1, eroom_3, eroom_8`.
   - **`drawing_marker` resolution:** Original BE immediately removes itself in Level 0 and places `arrow1..4` (`!type`, 1/10) or `wall_small_1/2` (`type`, 1/10) or `AIR` (9/10). Execute **during generation** directly—zero wasted marker blocks left in the world!

2. **Level 1 (`theback:level1`)** — Spawn `(6, 22, 3)`, `RoomCount(6,24,24,12,24)`, 102 NBTs (`aroom_1..6`, `broom_1..24`, `croom_1..24`, `droom_1..12`, `eroom_1..24`, `light1..6`, `megaroom1`, `pillars`, `storage`, `stairwell_1`, `stairwell2_1`, `stairwell324_1`).
   - Start chunk `(0,0)`: `stairwell_1` at `(-1, 19, -1)` + `Level1MazeGenerator(8, 10, 10, spawnRandomRooms=false)`.
   - Macro (`%5==0`): `noise1 = perlin(x*0.002, 0, z*0.002)`. If outside `exitSpawnRadius && noise1 <= 0 && randBool()`: place `stairwell2_1` at `(x+16, 11, z+16)` *(optional config flag `enable-level324-stairwell: false` to match upstream or `true` to restore the commented-out `stairwell324_1` at `(x+16, 20, z+16)`!)*. If `noise1 > 0`: `megaroom1` at `(x-32,19,z-32)` and `(x,19,z-32)` + same random `light<1..6>` overlay on both. Else if `(x,19,z) != RED_WOOL`: maze (`spawnRandomRooms=true`: 1/9 `storage`, else `pillars` at random `[1..6]*8`, checks 3×3 `y=20` air & `y=26 != YELLOW_WOOL`, places `y=19`).
   - `Level1MazeGenerator`: origin `(x-32, z-32)`, `size=8, rows=10, cols=10`, eligible if `y=20` and `y=26` air; `LIME_WOOL` at `y=19` + `YELLOW_WOOL` at `y=26` (East); opens South `(0,2,4,6,8)`, West `(1,3,5,7,9)`, North `(8,6,4,2,0)`, East `(9,7,5,3,1)`; draws `y=20`.
   - Crate loot NBTs (8): `croom_6, croom_12, croom_23, droom_9, eroom_3, eroom_13, eroom_20, storage`.

3. **Level 2 (`theback:level2`)** — Spawn `(0.5, 20, 8)`, 37 NBTs (`room1..18`, `dark_room1..18`, `stairwell2_2`).
   - Linear tunnel along Z at **`chunkX == 0` only** (`placementRadius = 1`).
   - `(0,0)`: `stairwell2_2` at `(x-1, 19, z)`.
   - Other `chunkX==0`: `perlin(x*0.02, 0, z*0.02) > 0` → `room<1..18>`, else `dark_room<1..18>` at `(x-1, 19, z)`. *(Upstream quirk: `x` is always `0` here, so noise varies strictly along Z—preserve for 1:1 parity!)*

4. **Poolrooms (`theback:poolrooms`)** — Spawn `(16, 106, 16)`, `RoomCount(1)`, 85 NBTs (`entrance`, `poolrooms_exit`, `poolrooms_exit2`, `dark/` 40, `sky/` 42).
   - **Important upstream gap:** `poolrooms/dark/` is **missing `megaroom_16x16_1.nbt` and `megaroom_16x24_3.nbt`** (present only in `sky/`). Handle deterministically with fallback/skip matching upstream's exact behavior (verified by snapshot test).
   - `(0,0)`: `entrance` at `(0,18,0)` + `PoolroomsMazeGenerator(8,10,10, "poolrooms/sky", sky=true, mega=false, random=false)`.
   - Macro (`%5==0`): outside `exitSpawnRadius && rand[0..4]==0`: `poolrooms_exit` at `(x-24, 18, z-24)` + `poolrooms_exit2` at `(x-32, 39, z+17)`.
   - `noise = perlin(x*0.002, 0, z*0.002)`, `sky = noise > 0`, dir = `poolrooms/(sky|dark)`. `generateMegaRooms` at `(x-32, z-32)` (initial random size from `{16x16, 16x24, 16x32, 24x24, 24x32, 32x32}` variant `1..3` if not `PURPLE_WOOL` at `y=18`, then shuffled packing from 9 sizes rotating `CCW_90` when `yy < xx` avoiding `PURPLE_WOOL` with 1-block border).
   - `PoolroomsMazeGenerator`: origin `(x-32, z-32)`, eligible `y=18` air; doubles neighbor weight matching `lastRoomDir`; door prob X-axis `1/5`, Z-axis `1/3`; markers at `y=19` (N=`YELLOW`/`PINK`, S=`RED`/`PINK`, W=`ORANGE`/`PINK`, E=`LIME`/`PINK`); draws `drawWallsWithDoors` at `y=20`.

5. **Infinite Grass / Infinite Field (`theback:infinite_field`)** — Spawn `(0, 31, 0)`, 5 NBTs (`exit`, `feature1..3`, `utility_pole`).
   - Flat `dirt` layer at `y=30`.
   - JOML `SimplexNoise.noise(x, 0)` (note: seed-independent upstream!).
   - If `sampler >= 0.6`: for `j in 0..15` where `(z+j)%21==0`, place `utility_pole` at `(x, 31, z + j + sampler*10)`.
   - Else if `randFloat() < 0.01f`: `rand = rand[1..3]`; if outside `exitSpawnRadius && rand==1` place `exit`, else `feature<rand>` at `(x, 31, z)`.

6. **Level 324 (`theback:level324`)** — Spawn `(52, 65, 21)`, 3 NBTs (`gas_station`, `hanging_lamp_off`, `hanging_lamp_on`) + uses `inf_grass/utility_pole`.
   - Cutout rectangle: `(z+j in 0..26) && (x+i in 8..54)` (skipped during noise fill; `55` in generate).
   - `y=0` and `y=63`: `concrete11`. `y=64`: `road` if `(i + Math.abs(x * 16)) % 1000 < 8` *(preserve quirk toggle vs fix for parity!)*, else `red_dirt`. 2×2 corner pillars of `concrete11` at `y=1..62` at all 4 chunk corners.
   - Outside cutout: `(i==8, j==7)` → `hanging_lamp_on` (1/6) or `_off` (5/6) at `(x+i, 4, z+j)`. Where `(x+i)%1000==9 && (z+j)%21==0` → `utility_pole` at `(x+i, 65, z+j)`. At world `(8, *, 0)` → `gas_station` at `(8, -2, 0)`.
   - **Reachability note:** Upstream commented out Level 1 → Level 324 (`stairwell324_1` & `BLUE_WOOL` trigger). Ship reachable via `/level level324`, with config toggle `world.level324.enable-level1-entrance: false` (strict 1:1) or `true`.

---

## 7. Exact Portal & Level Transition Mechanisms

Every transition runs through a single idempotent `TransitionService` (per-UUID claim lock + cooldown). `gamerule stuck_in_the_backrooms` (default `false`, mirrored in config) intercepts **any** transition targeting Overworld and redirects to Level 0 `(0, 21, 0)`.
**Default mode:** `individual` (only triggering player transfers), with `transitions.party-mode: true` optional toggle to match upstream co-op transfers on `0→1` and `1→2`.

| Transition | Exact Trigger Predicate | Delay (t) | Destination & Math | Audio / Visual Sequence |
|---|---|---:|---|---|
| **Overworld → L0** | `player` head inside solid block (`SUFFOCATION` / wall), in Overworld, `!inCutscene` | `40` | Fixed `(1.5, 22, 1.5)`, yaw/pitch kept, vel `0` | Tick 1: `spb:glitch`; leaving wall stops sound & resets. Tick 40: durable inventory stash, clear inv, teleport, start Fall Cutscene (Section 10.1). |
| **L0 → L1** | `y <= 11 && isOnGround()` | `30` | `(px - chunkStartX, py + 15, pz - chunkStartZ)` (solo by default; party optional) | `LIGHTS_OUT` (80t black screen → `LIGHTS_ON` at 4000ms). |
| **L1 → L2** | `y <= 12 && isOnGround()` | `30` | `(px - chunkStartX - 1, py + 8, pz - chunkStartZ)` | Same `LIGHTS_OUT(80)`. |
| **L1 → L324** *(off by default per upstream)* | `y >= 26 && isOnGround() && block(0,-2,0) == BLUE_WOOL` | `30` | Fixed `(53, 65, 21)`, yaw `-= 90` | Same `LIGHTS_OUT(80)`. |
| **L2 → Poolrooms** | `abs(z) >= exitSpawnRadius` (300) | `110` | Poolrooms spawn `(16, 106, 16)` | Glitch ramp `0→120t` + `smiler_glitch` audio; `t=14` black screen (20t); `t=1` clear. |
| **Poolrooms → Inf Grass** | `blockLight == 0 && 52 < y < 60` | `1` | `(0, 31, 0)` | Black screen (60t, pause audio), reset `fallDistance=0` on origin exit! *(Fixes upstream `to.transitionOut` bug.)* |
| **Inf Grass → Overworld** | `y > 57.5 && isOnGround()` | `1` | Respawn bed/anchor else Overworld spawn `(0,64,0)` *(or L0 if `stuck_in_the_backrooms`)* | Restore durable inventory, reset `fallDistance=0`. |
| **L324 → Inf Grass** | Supporting block == `red_dirt` && `distSq((x,y,z),(0,65,0)) >= (exitRadius/3)^2` (100m) | `40` | `(0, 31, 0)` | Glitch ramp `0→120t`; `t=14` black screen (20t). |
| **L324 → Poolrooms** | `y < 20 && distSq((x,z), puddle) < 4` for 16 puddles: `(±300,0), (0,±300), (±150,±150), (±100,±200), (±200,±100)` | `10` | `(16, 106, 16)` | `t=4` black screen (20t). |
| **L324 wool teleporters** | `block(0,-3,0) == RED_WOOL` → `y - 64`; `YELLOW_WOOL` → `y + 64`; `block(0,-2,0) == GREEN_WOOL` ramps glitch `tick += 4` (max 120, `timer = tick/30`), at `>= 3` if `RED_WOOL` 3 down → `y - 65` | Instant | Same X, Z | Glitch sound & shader distortion. |
| **Death / Void Protection** | Death inside Backrooms: auto-respawn after `80t` at `lastDeathPos` (origin if `y<0`) in same dim; Void fallback `(0,100,0)` (fix upstream empty-Optional bug!) | `80` | Same dim, `lastDeathPos` | `BLACK_SCREEN(120, youCantEscape=true)`, invuln + hidden `6000ms`, play `noescape` (vol 100), then `StaticTimer` `0→1` over `2000ms`. |

---

## 8. Complete 74 Custom Blocks, Carrier Mapping Strategy & Items

### 8.1 Carrier Strategy Principles (Best Vanilla-Client Option)
- **Single source of truth:** `carrier-manifest.json` consumed by NBT translator, `CarrierRegistry` (`EnumSet<Material>`, O(1) lookups!), `resourcepack/generate.mjs`, `shaderpack/block.properties`, and auto-generated `docs/carrier-fidelity.md`.
- **Full-cube solid blocks** → unique opaque vanilla cubes (zero collision loss, native LabPBR 1.3!).
- **Walk-through decals (`arrow1..4`, `wall_small_1..2`, `wall_drawing_door`, `wall_drawing_window`, `wall_text_1..8, 99`, `bottom_trim`, `rug1..2`)** → **Upgrade non-colliding decals to chunk-managed `ItemDisplay` entities** (exact 1px offset, zero hitbox, zero trapdoor collision, zero sign-BE overhead!) **OR** keep non-colliding wall signs with 1×1 transparent `textures/entity/signs/` *only* where static chunk baking matters. **Compare in Phase 1 spike** (`ItemDisplay` count per chunk in Level 1 decals vs wall-sign carriers) — pick `ItemDisplay` for `arrow*`/`wall_text_*`/`wall_drawing_*` (sparse!) and keep `red_carpet`/`green_carpet` for `rug1..2`, `crimson_wall_sign`/`warped_wall_sign` for `bottom_trim` if dense!
- **Colliding transparent/thin blocks (`window`, `red_metal_casing`, `chain_fence`, `pillar`, `pole`, `power_pole*`, `pipe*`, `double_sided_shelf`, `one_sided_shelf`)** → **MUST use colliding carriers!** (`window` = `GLASS_PANE`/`TINTED_GLASS`, NOT walk-through birch sign; `red_metal_casing` = colliding block/display+barrier, NOT walk-through jungle sign.)
- **`wooden_crate`** → **Real 27-slot persistent loot container** (e.g., `BARREL` or `CHEST` carrier backed by `PersistentDataContainer` / plugin crate store populating `crate_loot_table.json` once on first open).
- **`carpet_block`** → Cancel fall damage (`0.0F` multiplier) when landing on it (matching `CarpetBlock.onLandedUpon`)!
- **`drawing_marker`** → Resolved during worldgen into `arrow1..4` / `wall_small_1..2` / `AIR` (never left in world).
- **LabPBR 1.3 Spec (critical!):**
  - Never pack height into `_s.png` alpha — in LabPBR 1.3, `_s.png` alpha is **emissive** (`255` = non-emissive)!
  - **Correct LabPBR 1.3 layout:**
    - **`_n.png`:** `R` = normal X, `G` = normal Y, `B` = AO (optional, `255`), **`A` = height/POM map (`0..255`)**!
    - **`_s.png`:** `R` = perceptual smoothness (`1 - roughness`), `G` = F0/reflectance (dielectric `0..229`, metal `230..255`), `B` = porosity (`0..64`) or SSS (`65..255`), **`A` = emissive (`0..254`, `255` = NO emission!)**.
  - **Size budget:** Never ship duplicate `*_normal.png`, `*_height.png`, or `*_color.png` alongside `*_n.png`/`*_s.png`/base `.png`! Optimize/downsize oversized maps (e.g., raw multi-MB `bricks_normal.png` → crisp 512–1024px quantized LabPBR `< 1 MB`). Target total zipped resource pack **`< 25 MB`**.

### 8.2 Complete 74-Block Upstream Table
*(All 74 upstream blocks are unbreakable in survival, `luminance=0`, and auto-register a `BlockItem`. Exact sound groups: `SILENT`, `CARPET`, `CONCRETE`, `GRASS2`, `WALL`, `CEILING_TILE`.)*

| Group | Blocks (IDs) & Key Properties / Special Behavior / Recommended Carrier Class |
|---|---|
| **Void & Walls (6)** | `void_block` (solid), `wall_block` (`bottom_wall:bool`, L0 wallpaper — 2 cube carriers), `wall_block_2` (`bottom_wall:bool`, L1 Manilla — 2 cube carriers), `bricks` (PBR), `ceiling_tile` (PBR), `ghost_ceiling_tile` (**non-collidable** walk-through ceiling hole at `(0,25,0)` — `ItemDisplay` or pass-through glass w/ collision bypass; PBR) |
| **Floors & Ground (6)** | `carpet_block` (`CARPET`, **0 fall dmg**, PBR), `dirt` (`GRASS2`, Inf Field), `road` (`CONCRETE`, PBR), `red_dirt` (`GRASS2`, L324 exit trigger), `floor_tiling` (`CONCRETE`, Id `26`, PBR, glossy SSR), `pavement` (`CONCRETE`, PBR) |
| **Concretes & Slab (10)** | `concrete1`, `concrete2`, `concrete5`, `concrete6` (`CONCRETE`), `concrete7`, `concrete9`, `concrete9slab` (`type, waterlogged`), `concrete10`, `concrete11` (PBR), `concrete12` |
| **Lights (5)** | `fluorescent_light` (`on, copy, blackout`; L0 warm `(255,240,100)` PointLight r=13; `ceiling_tile` swap if non-air below; **fix upstream bug: clear `blackout` on `ON`!**), `thin_fluorescent_light` (`facing[6], face, on, copy, blackout`; L0/L2 `(200,200,255)`, Poolrooms `(175,175,255)` r=18; twin button/display carrier + `LightLeaseRegistry`!), `tiny_fluorescent_light` (`on, copy, blackout`; 4×2×4 ceiling stub), `ceiling_light` (`stopped`; Poolrooms Id `15`, downward `AreaLight` 60.4°), `emergency_light` (`red_light, face, facing`; redstone 4t delay, spinning red 50° dual `AreaLight`s + alarm vol 10 dist 80) |
| **Decals & Drawings (17)** | `arrow1..4`, `wall_small_1..2`, `wall_drawing_door`, `wall_drawing_window`, `wall_text_1..8`, `wall_text_99` — ALL `facing`, `nonOpaque`, **`collidable(false)`**, `SILENT` → **use `ItemDisplay` or transparent-entity wall signs** (never colliding trapdoors!) |
| **Markers, Trim, Rugs (4)** | `drawing_marker` (`facing, type`; **resolved during gen**), `bottom_trim` (`facing, sides[1..4]`, non-colliding `SILENT` → wall sign variants), `rug1`, `rug2` (`nonOpaque, collidable(false)` → red/green carpet) |
| **Pipes (8)** | `thin_pipe` (`facing[6], face`, non-colliding), `thin_pipe_corner` (`facing, type[0..1]`, non-colliding), `small_pipe_set` (`facing, type[0..6]`, non-colliding), `pipe`, `pipe_middle`, `big_pipe`, `big_pipe_middle` (`facing[6]`, **colliding** 12×12), `pipe_corner` (`facing, type[0..2]`, **colliding** `[1..15]`) |
| **Poolrooms Blocks (4)** | `pool_sky` (glass → custom sky pass), `pool_tiles` (`CONCRETE`, Id `18`, SSR), `pool_tile_wall` (`facing, type[0..1]`, vertical slab/L-corner), `slope` (`facing, half, waterlogged`, 4-step diagonal ramp `CONCRETE` — `diorite_stairs` custom model) |
| **Architecture & Props (14)** | `chain_fence` (`facing`, 1px pane, PBR → `iron_bars`/pane), `new_stairs` (`facing`, 3-step `CONCRETE` — note N/S swapped upstream!), `wooden_crate` (**27-slot loot container**, PBR, `barrel`/crate!), `power_pole` (Id `20`, 6×16×6), `power_pole_top` (6×16×6), `pole` (Id `24`, 4×16×4), `plastic` (Id `22`, SSR), `none_reflective_plastic`, `red_metal_casing` (Id `23`, **colliding!**), `pillar` (Id `22`, 12×16×14), `lamp` (`facing`, flat exterior fixture, no light BE), `window` (Id `25`, **colliding** glass pane, SSR!), `double_sided_shelf` (`facing, stuff[0..4]`, `CONCRETE`), `one_sided_shelf` (`facing, stuff[0..4]`, `WOOD` — uses `DoubleSidedShelfBlock` upstream; lock interaction!) |

*(Verify exact sum: `6+6+10+5+17+4+8+4+14 = 74`.)*

### 8.3 Custom Items & Loot Table
- **`flashlight_off` / `flashlight_on`:** Dedicated pair of base items (e.g., `carrot_on_a_stick` / `warped_fungus_on_a_stick`) or distinct `item.properties` IDs with `item_model` textures (`1.21.4+`) + legacy `custom_model_data` overlay (`1.21.0–1.21.3`). Distinct base item IDs guarantee **Iris `heldItemId` instantly detects ON vs OFF** with zero client mods!
- **`backshroom`:** `hunger = 3`, `saturation = 0.4f`, `NAUSEA (200t, amp 2, prob 0.1f)`, custom `item_model` + lore tooltip.
- **`canned_food`:** `hunger = 5`, `saturation = 0.8f`, `POISON (200t, amp 2, prob 0.05f)`, custom `item_model` + lore tooltip.
- **`crate_loot_table.json`:** 1 pool, `rolls: 1..2`, `bonus_rolls: 1`; `backshroom` (weight `10`, count `0..2`), `canned_food` (weight `5`). Populates the 14 crate-bearing NBTs on first open.
- *(Note: `GasPumpItem` is unregistered upstream — do not include in MVP.)*

---

## 9. Complete Entity Specification (1:1 Vanilla-Client Implementations)

All 3 monsters have **no natural biome spawns**.

### 9.1 SkinWalker (`theback:skin_walker`)
- **Hitbox & Stats:** `0.6 × 2.0`, `MAX_HEALTH = 10000`, `FOLLOW_RANGE = 1000`, `MOVEMENT_SPEED = 0.32`, `ATTACK_DAMAGE = 12.0`. Invulnerable in `trueForm`.
- **Spawn (Capture Mechanic):** In Level 0 only, when `!done`, `activeSkinWalker == null`, `intercomCount >= 2`, and `players.size() > 1`. Picks alive player with lowest speaking time (or random if SVC absent), not currently speaking, with no other alive non-creative/spectator player within `50` blocks having LOS. Spawns at target's pos/vel/rot, sets target `SPECTATOR` camera-locked on entity, `beingCaptured = true`, `hasBeenCaptured = true`, `muted = true`, `done = true`.
- **Visuals (Paper + BetterModel):**
  - **Disguised:** Packet fake-player/NPC wearing captured player's exact `GameProfile` skin (slim vs default arm model!).
  - **True form:** **BetterModel** (`toxicity188/BetterModel`, supports Paper `1.21.11`, `ItemDisplay` packets) rig built by **importing upstream GeckoLib `skin_walker_final_default.geo.json` + `skinwalker.animation.json` into Blockbench and exporting as `.bbmodel`** (verify pivots/Molang in Phase 0!) + `skinwalker_legs_texture.png` + glowing `skinwalker_eyes.png` + distorted `final_form_head_texture.png` + **4-leg IK gait** (segments `0.65, 0.9, 1.1, 0.9`, reach `3.55`, offsets `(±1.5, 0, ±2)`, `maxDist=1.5`, plays `skinwalker_footstep` vol `10.0`).
- **Suspicion & Reveal:** `maxSuspicion = 1800 + 900 * (players - 1)`. Players within `15×15×15` looking at it decrement `lookDelay` (`60→0`), then `+1/t`; player damage adds `+100`. Triggers `beginReveal` at `age >= 2400 || suspicion > maxSuspicion`.
  - **220t Reveal timeline:** `t=9` `skinwalker_bone_crack`, `t=39` `skinwalker_bone_crack_long`, `t=99` `skinwalker_reveal`, `t=110` L0 lights `FLICKER`, `t=195` lights `OFF` + flashlights OFF, `t=220` lights `ON` + `trueForm=true`.
  - **Release:** After `trueFormTime >= 1200t` (60s) or player kill → `t=1` `FLICKER`, `t=80` `OFF` + black screen + `skinwalker_release` + restore `prevGameMode`/camera + flashlights OFF + discard, `t=105` lights `ON`. *(Fix upstream bug: reset `tick = 0` properly!)*
- **AI:** Disguised (`FollowClosestPlayer` 5–15m range 200, sprints >15; `ActNaturalGoal` sneak/strafe/look/punch). True form (`FinalFormActiveTarget` range 100, **targets farthest visible player first!**; `FinalFormAttack` speed `1.15`; `FinalFormIdle` notices visible/loud players → `skinwalker_notice` + 4.3s → `skinwalker_chase`, else `ambience`/`sniff`; `FinalFormWander`).
- **Jumpscare & Locks:** `0–2s` black screen + `jumpscare` audio, `2–12s` `creepy_face1`, `12–14s` `creepy_face2` + jitter — rendered via **Unicode font glyph `Title` overlay (works on vanilla!) + Iris `worldTime`-encoded shader overlay (enhanced!)**. Block chat/commands (except `/release`), block inventory, timed red/gold taunt messages at `100/135/300t`. *(Honest limit: vanilla ESC Disconnect button text cannot be changed server-side.)*
- **Optional SVC Soft-Dep Module:** When Simple Voice Chat plugin is present, track speaking time, `db >= 0.8` loud-speech visibility trigger, clip recording (`40 < ticks < 200`, max 20/player), and `SpeakGoal` demonized replay (`25%` stutter, `25%` reverse, `50%` 8-bit bitcrush, `50%` recurse). Zero hard dependency when SVC isn't installed.

### 9.2 Smiler (`theback:smiler`)
- **Hitbox & Stats:** `0.6 × 2.0`, `MAX_HEALTH = 1000`, immobile (`speed=0, knockbackRes=1000`).
- **Visuals:** Camera-facing **billboard `ItemDisplay`** with 3 random emissive textures (`smiler1.png`, `smiler2.png`, `smiler.png`). **Alpha fade caveat:** Vanilla `ItemDisplay` has **no native opacity/alpha field** — implement the `30t` fade-in and `30t` fade-out by swapping **8–10 discrete alpha-baked texture/model frames** (`item_model` / `custom_model_data`) over 30 ticks!
- **Spawn:** Level 1 during `Level1Blackout` (every `80t`, `1/10` per player, radius `15`, non-blocking spot; despawns immediately when lights return `ON`). Level 324 (every `80t` when `distSq((x,y,z),(0,64,0)) > 10000` && `y > 60`).
- **Despawn:** `liveTime = 100t` (5s) + `20t` fade; or no player within `15m`; or any player within `expand(15,1,15)` with `flashlightOn && canSee && dot > 1.0 - 0.35 / dist` (Enderman stare cone!).
- **Glitch & Damage (fixed!):** **Server-authoritative** LOS check within `expand(15,1,15)`: ramps per-player `glitchTick` (`0→80`, `glitchTimer = tick/80f`), plays `smiler_glitch`, sends Iris glitch signal, and deals `1.0f` damage/tick while `glitchTimer >= 0.25f` *(fixing upstream hysteresis typo and making it server-authoritative instead of trusting a raw C2S `"glitch"` packet)*.

### 9.3 Walker (`theback:walker`)
- **Hitbox & Stats:** `2.0 × 2.0`, non-living/invulnerable summon-only entity (follows closest player within `100m` holding `Items.BONE` in main hand).
- **Visuals & IK:** BetterModel `ItemDisplay` rig (import `walker.geo.json` via Blockbench → `.bbmodel`, verify in Phase 0; glowing `eyes` bone, **6-leg IK gait**: front `[0.7, 0.93, 1.98, 1.92, 2.0]` reach `7.53`; mid/rear `[0.7, 1.3, 2.1, 2.1, 1.98, 2.3]` reach `10.48`; offsets `(±2.984,0,1.219)`, `(±5.188,0,-1.25)`, `(±3.875,0,-3.875)`; plays `walker_footstep` vol `10.0`).
- **Movement:** 26-ray obstacle avoidance (`3.0m`) + 26-ray surface tilting (`5.0m`), velocity capped at `speedSq < 16`.

---

## 10. World Events, Core Mechanics, Sessions & Complete Audio Spec

### 10.1 Level 0 Cutscene (Exact Timeline)
1. Suffocation tick 1–39 (Overworld): `spb:glitch` loop; exiting wall cancels.
2. Tick 40: durable inventory stash → clear inv → teleport to Level 0 → **spectator-locked invisible `ItemDisplay`/`ArmorStand` camera rail**:
   - **Phase 1 (`pause`, `2900ms`):** `60t` black screen (`blindness` + glyph overlay), sounds paused.
   - **Phase 2 (`Fall`, `7000ms`):** `spb:falling`, camera interpolates `(0.5, 220, 0.5) → (0.5, 27, 0.5)` (`easeInSine`), pitch `80→60→110`, yaw `0→120` *(note: vanilla packets cannot apply camera Z-roll)*.
   - **Phase 3 (`BackroomsBySP`, `5000ms` after `2500ms` offset):** `50t` black screen, camera fixed `(3, 21, 1.5)`, yaw `5`, pitch `83`, title `"The Backrooms"` / `"A Mod By SpacePotato"`.
   - **Phase 4 (`reset`):** `40t` black screen → detach spectator, `SURVIVAL`, place player at `(1.5, 22, 1.5)` inside Level 0, give `flashlight_off`.

### 10.2 Exact Player Mechanics
- **Stamina:** Range **`0..300`** (`15s` sprint at 20tps). Creative/spectator pinned `300`. Sprinting `-1/tick`; else `+1/tick` up to `300`. At `0`: `tired=true`, forces sprinting off, `addExhaustion(0.05f)/tick`, clears **only** when `stamina > 200`. **Speed modifier:** `MULTIPLY_TOTAL -0.2` (`0.8×` speed) whenever `(!sneaking && !sprinting) || tired` (removed when actively sprinting or sneaking while not tired!). Feedback: custom Unicode font stamina bar (0.2 scale feel, fades out after `1000ms` at `300`) via ActionBar.
- **No-jump:** Set **`Attribute.JUMP_STRENGTH = 0`** inside Backrooms worlds unless `inWater || creative || spectator` (zero `PlayerMoveEvent` rubberbanding!). Restore original base value on exit/quit/disable.
- **Visibility-to-entities:** Timer `15t` (moving unsneaked `-1/t`, sprinting `-2/t`; standing still resets to `15t`). At `<=0`: `visibleToEntity=true` for `20t`. Loud SVC voice (`>=0.8`) also flags `20t`.
- **Carpet fall immunity:** Landing on `carpet_block` cancels fall damage (`0.0F`).
- **Flashlight:** Right-click or `F` swap-offhand toggles `flashlight_off ↔ flashlight_on`. Blocked in Poolrooms & Infinite Grass with red message `"Your flashlight got wet. It no longer works"`, and during cutscene/blackscreen/capture. Plays `spb:flashlight_click` (vol `0.5`).
- **Durable Session State Machine (crash & exploit safe):**
  - Uses Paper `ItemStack.serializeAsBytes()` (full 1.21+ data components: main + armor + offhand) + atomic temp-file move.
  - States: `ENTERING_FALL` → `ACTIVE` → `ESCAPED`.
  - **Normal quit inside Backrooms:** **KEEP** Backrooms position & stashed Overworld backup (`ACTIVE`). Rejoining resumes cleanly inside Backrooms with zero item duplication!
  - **Server shutdown/restart:** Do **NOT** restore Overworld items to players standing inside Backrooms! Persist `sessions.yml` cleanly.
  - **Escape (`Inf Grass → Overworld`, `/spb leave`, or `/spb reset` evacuation):** Teleport to exit world **FIRST**, *then* restore full main+armor+offhand backup and remove session record!

### 10.3 All 12 Active World Events (Initial delay `1800t` = 90s)
Per-level `nextEventDelay()`: L0 `[1000,1500)`, L1 `[1000,1600)`, L2 `[500,800)`, Poolrooms `[800,1000)`, Inf Grass `[1000,1200)`, L324 `[1000,1200)`.
- **L0 (`blackout` cap `<=2`):** `LightLevelBlackout` (`20t`, `lights_out`), `LightLevelFlicker` (`200t`), `Level0IntercomBasic` (`200t`/`800t` friend sequence: flicker `460`, off+`lights_out` `528`, on `656`, increments `intercomCount`), `Level0Music` (`980t` if `intercomCount>2` else intercom fallback).
- **L1:** `Level1Blackout` (`600t` / 30s, `lights_out` → spawns Smilers every `80t` @ 1/10 → `lights_on` discards Smilers), `LightLevelFlicker` (`200t`), `Level1Ambience` (`1200t`, `level1_ambience1..4` distant `±300`).
- **L2:** `Level2Warp` (`1200t`, sets `isWarping=true` → vertex Z-twist + `level2_warp_creaking_loop`), `Level2Ambience` (`200t`/`720t`, `Z ± 200` `creaking1/2` or `level2_ambience`).
- **Poolrooms:** `PoolroomsSunset` (`200t`, `timeOfDay += 0.25`, 8s `easeInOutQuad` lerp; at `0.25`/`0.75` **water deals `1.0f` acid damage/tick**; plays `sunset_transition`/`midnight_transition`/`sunset_transition_end`), `PoolroomsAmbience` (`200t`, distant `splash1..2`/`drip1..2`).
- **Inf Grass:** `InfiniteGrassAmbience` (`200t`, 50/50 far/near).
- **L324:** `LightLevelFlicker` (`200t`), `ScreechSoundEvent` (`200t`, only when **0** players have `y > 60`, plays `walker_screech` distant).

### 10.4 Complete 65-Event `sounds.json` Inventory (`143 .ogg` files)
- **Utility (5):** `silence`, `flashlight_click`, `zoomin` *(unused)*, `zoomout` *(unused)*, `emergency_light_alarm`
- **Cutscene/Death (3):** `falling`, `glitch`, `noescape`
- **Lights (5):** `fluorescent_light` (hum1), `fluorescent_light2` (hum2), `lights_out`, `lights_on`, `light_blink` (fix duplicate `light_blink8`!)
- **L1/General (5):** `ambience`, `level1_ambience1..4`
- **L0 Events (7):** `intercom_basic1`, `intercom_basic2`, `intercom_reversed`, `intercom_friend`, `creepy_music1`, `creepy_music2`, `far_crowd`
- **L2 (6):** `water_pipe`, `gas_pipe`, `creaking1`, `creaking2`, `level2_ambience`, `level2_warp_creaking_loop`
- **Poolrooms (10):** `swim`, `poolrooms_ambience_noon`, `poolrooms_ambience_sunset`, `poolrooms_splash1..2`, `poolrooms_drip1..2`, `sunset_transition`, `midnight_transition`, `sunset_transition_end`
- **Inf Grass & L324 (4):** `infinite_grass_ambience`, `wind_tunnel_ambience`, `infinite_grass_soundevent`, `infinite_grass_soundevent_far`
- **SkinWalker (10):** `skinwalker_ambience`, `skinwalker_sniff`, `skinwalker_footstep`, `skinwalker_chase`, `skinwalker_notice`, `skinwalker_bone_crack`, `skinwalker_bone_crack_long`, `skinwalker_reveal`, `jumpscare`, `skinwalker_release`
- **Smiler & Walker (4):** `smiler_laugh`, `smiler_glitch`, `walker_footstep`, `walker_screech`
- **Footsteps (6):** `carpet_walk`, `carpet_run`, `concrete_walk`, `concrete_run`, `grass_walk`, `grass_run` *(Note: suppress vanilla block step sounds via carrier `silence` or resource-pack sound overrides only inside Backrooms worlds — never break Overworld wool/stone/grass footsteps globally!)*

---

## 11. Deep Dive: Porting Veil's Custom Shader Pipeline to Iris 1.21.11

> **This is the hardest and most important section of the entire project.** Every formula below comes verbatim from `spb-revamped`'s 90 Pinwheel files and 21 Java render classes.

### 11.1 What Actually Created the Original Mod's "Cinema" Look
**Critical fact:** *SP-Backrooms Revamped* does **NOT** use CRT scanlines, tracking bars, heavy black vignette, or idle pixelation. What ACTUALLY gave it its surreal photorealism:
1. **75-step Parallax Occlusion Mapping (POM) + normal mapping** on 10 block sets (`carpet`, `ceiling_tile`, `concrete11`, `bricks`, `chain_fence`, `wooden_crate`, `road`, `floor_tiling`, `pavement`).
2. **Real deferred Point/Area lights** (warm yellow `(255,240,100)` L0 fluorescent tubes r=13, cool blue-white thin tubes r=18, downward `60.4°` Poolrooms ceiling spots, spinning red `50°` emergency lights) **plus zero vanilla block light clutter**.
3. **Single `2048×2048` distorted shadow map** (`bias0 = 0.95`, Level 0 ceiling clip `y > 9`, Poolrooms dynamic sun angle) with 7×7 rotated PCF & DDA raymarched light shadows!
4. **Screen-Space Reflections (SSR)** everywhere it matters: Poolrooms water (refraction + 3-tap scrolling normals + 175-step SSR + sun specular + triplanar caustics), **Level 1 & Level 324 wet floor puddles** (two-scale noise mask, sharp + rough SSR), and glossy blocks (`plastic`, `red_metal_casing`, `window`, `floor_tiling`, `pool_tiles`).
5. **Real Volumetrics:** Poolrooms 150-step sun shafts, Level 1 `y=21.75` drifting 3D-noise floor mist, and Level 324's **9 exact hardcoded gas-station light cones** (`atan(0.5) ≈ 26.57°`).
6. **High-threshold 5-octave bloom (`>= 1.0`)**, subtle horizontal CA (`0.003 * |uv.x - 0.5|`), **velocity motion blur** (`prevViewMat/prevProjMat`), **perspective-zoomed barrel distortion** (`1 / mix(1.0, 0.70, DistortionStrength)`), and **subtle YUV grain (`±0.05`) + rare white specks (`0.006%`) + scrolling `vhs_noise.png` chroma noise (`0.018`)**.
7. **Level 2 Z-twist vertex warp** (`dist * 0.03 * sin(warpAngle * 200.0)` around `(0.5, 21.5, 0)`) and **dual-cone slerped Flashlight** (`14.32°` tight core + wide spill, distance `25`).
8. **Procedural Poolrooms sky** (`SkyColor=(0.42,0.85,1.1)`, `SkyColor2=(1.0,0.8,0.2)`, dual clouds, sun disc/halo, stars, sunset cycle).
9. **3D windswept grass** (`Infinite Grass` h=`1.0`, `L324` h=`1.5` excluding roads/gas station) and **boid bird flocks** (`Infinite Grass`).

### 11.2 Zero-Mod Server → Iris Signaling Protocol (How Paper Controls Iris!)
Without ANY client mod, Iris exposes these exact native channels:

| Signal Channel | Type / Range | Used For | Scope / Caveat |
|---|---|---|---|
| **`dimension.properties`** + `theback:*` custom dimensions | Exact ID match | Switches shader folder per level (`level0/`, `level1/`, `level2/`, `poolrooms/`, `infinite_field/`, `level324/`, `overworld/`). **Zero Overworld pollution!** | Verify `ViaBackwards` fallback via wildcard + biome/time check. |
| **`player.setPlayerTime(v, false)` → `worldTime`** | `0..23999` (~14.5 bits!) | **In `has_skylight: false` levels (L0, L1, L2):** private per-player packed state! Pack: `warpAngle` (8 bits), `glitchTimer` (4 bits), `overlayState` (3 bits: `0=none, 1=black, 2=youCantEscape, 3=jumpscareBlack, 4=creepyFace1, 5=creepyFace2, 6=staticFade`). **In Poolrooms:** actual `sunsetTimer` (`0..23999` mapped smoothly!). | Must verify in Phase 0 that omitting `fixed_time` lets `setPlayerTime` update `worldTime` cleanly with zero vanilla lighting artifacts on L0/L1/L2! |
| **`item.properties` → `heldItemId` / `heldItemId2`** | `int` | Maps **base item registry IDs** (`carrot_on_a_stick` = `flashlight_off`, `warped_fungus_on_a_stick` = `flashlight_on`) — *not* `custom_model_data` floats! Verify `Old Hand Lighting` offhand fallback behavior in Phase 0. | Works on ALL GPUs including macOS! |
| **`block.properties` → `mc_Entity`** | `int` per blockstate | Restores complete `BlockIdMap` (`15, 18, 19, 20, 22, 23, 24, 25, 26`) + emitter IDs (`100..110`) + ON/OFF state (`sea_lantern` vs `white_concrete`, button twins) + PBR block flags! | Essential for emitter voxelization & SSR/puddle/fog guards. |
| **`voxelizeLightBlocks = true`** + **`shadow.culling = reversed`** | Built-in Iris (`ShaderDoc`) | Renders each invisible `minecraft:light` block as a **single centered degenerate quad** with its block ID, UV=`0`, and **`lmcoord.xy` = light emission level**! | Used in `shadow`/`shadowcomp` to track **other players' flashlights** & thin tubes. |
| **`lightningBoltPosition`** | **`vec4`** (`.w == 1.0` active, `vec4(0.0)` inactive!) | Iris-exclusive built-in player-space position of active lightning bolt (random bolt if multiple). Drives `isLightning` flash / cutscene static impulse! **Never declare as `vec3`!** | Packet-spawned visual bolt near player (`y > 20`). |
| **`darknessFactor`** / **`blindness`** | `float 0..1` | Smooth blackout fade (`blackScreen`) and glitch/panic darkening for both vanilla AND Iris clients! | Iris overrides harsh vanilla Warden pulse with clean cinematic blackout. |
| **`rainStrength`** | `float 0..1` | Level 324 permanent storm & rain slant (`RAIN_TILT = 2.0`). | Client-side storm weather packet in L324. |
| **`gbufferPreviousModelView` / `Projection` / `previousCameraPosition`** | Iris built-ins | Exact velocity-based motion blur + flashlight camera-inertia lag! | Replaces `PreviousUniforms.java` completely! |

### 11.3 Complete Veil → Iris Stage Mapping & Effect Recipes

#### Pipeline Framebuffers (Upgrade `RGBA8` → **`RGBA16F` HDR**!)
| Iris Buffer | Format | Holds | Replaces Veil FBO |
|---|---|---|---|
| `colortex0` | `RGBA16F` | Scene HDR color (ping-pong through `deferred` → `composite` → `final`) | `minecraft:main`, `mixed`, `everything_*` |
| `colortex1` | `RGBA16F` | G-buffer world/view normal + encoded specular/roughness/porosity | `veil:opaque` sampler 2 |
| `colortex2` | `RGBA8` | G-buffer raw albedo (pre-lighting) + `matId` packed in alpha (`BlockIdMap` / 255!) | `veil:opaque` sampler 1 + 3 |
| `colortex3` | `RGBA16F` | Lightmap / emissive / volumetric light accumulation | `veil:opaque_light`, `light_cones` |
| `colortex4` | `R8` / `RG16F` | SSAO + water mask | `ssao`, `water` |
| `colortex5` | `RGBA16F` | Bloom mip pyramid / highlights | `highlights`, `highlight_blur` |
| `shadowtex0` / `shadowtex1` | `2048×2048` depth | Single distorted shadow map (`bias0 = 0.95`) + translucent-free depth | `spb-revamped:shadowmap` |
| `SSBO` / `image3D` *(GL 4.3 only)* | Compute buffer | Voxelized emitter positions (fluorescent/thin/tiny/ceiling/emergency lights) + shadow volume | Veil `LightRenderer` instance buffers |

#### Effect-by-Effect Exact Recipes
1. **LabPBR 1.3 + 75-Step POM (`gbuffers_terrain.fsh`):**
   - Decode `_n.png` (XY normal, **A = height**) and `_s.png` (R smoothness, G F0, B porosity/SSS, A emissive).
   - **High/Cinema:** Exact parallax occlusion raymarch along view tangent dir (up to `75` steps, per-block `depthMultiplier` from `PbrRegistry`: `concrete11=0.4`, `bricks=0.45`, `chain_fence=0.21`, `wooden_crate=0.9`, `road/floor_tiling/pavement=0.37`), **fixing** old Veil UV zoom scale bugs cleanly using block-atlas tile UVs!
   - **Medium/macOS/Perf:** Flat normal-mapping (1 tap, zero raymarch).
   - Write `matId` (`BlockIdMap`) cleanly to `colortex2.a`.
2. **Deferred Fluorescent / Area / Emergency Lights (`shadowcomp` + `deferred.fsh`):**
   - **GL 4.3 (`Cinema` / `High`):** In `shadowcomp` (with `shadow.culling = reversed`, `voxelDistance = 48–64`), collect every emitter block tagged by `block.properties` (`fluorescent_light`, `thin_fluorescent_light`, `tiny_fluorescent_light`, `ceiling_light`, `emergency_light`) into a fixed-cap **SSBO emitter list** (e.g., 256 nearest lights sorted/bucketed per frame!) OR stamp directly into a **`64×32×64` 3D radiance/occlusion voxel grid**! Then `deferred.fsh` evaluates exact Veil colors/radii/angles:
     - `fluorescent_light`: PointLight `(1.0, 0.941, 0.392)`, `radius = 13`, `y - 1`
     - `thin`/`tiny_fluorescent_light`: PointLight `(0.784, 0.784, 1.0)` (L0/L2) or `(0.686, 0.686, 1.0)` (Poolrooms), `radius = 18` *(fixing upstream's 0–255 unnormalized bug & switch fallthrough!)*
     - `ceiling_light` (Poolrooms): downward `AreaLight` `60.4°`, `distance = 15`, `brightness = 2.58`
     - `emergency_light` (`red_light=true`): 2 rotating red `50°` `AreaLight`s (`worldTime`/`frameTimeCounter` × `20°/t`, `+180°`) + red `PointLight` `r=15`!
     - Shadows: **FIXED `ddaRayMarch`** (`stepSizes` unsigned positive!) tracing the voxel occlusion grid (`20–32` steps) — zero `NaN`, soft blue-noise jittered penumbra!
   - **GL 4.1 Fallback (`macOS` / `Medium` / `Perf`):** Use Iris lightmap + **emissive screen-space bounce / bloom** + per-level lightmap tinting (warm yellow L0, cold industrial L1/L2, teal-white Poolrooms) + local LabPBR specular highlight estimation. Compiles cleanly on OpenGL 4.1 Core with **zero SSBOs/compute**!
3. **Dual-Cone Flashlight (`deferred.fsh`, ALL GPUs including macOS!):**
   - Active when `heldItemId == ID_FLASHLIGHT_ON || heldItemId2 == ID_FLASHLIGHT_ON`.
   - Exact upstream feel: **wide spill cone** + **tight core cone (`angle = 0.25 rad ≈ 14.32°`)**, `distance = 25`, smooth quadratic/no-cusp attenuation, **LabPBR GGX specular reflection** off carpet/wet concrete/tiles/pipes!
   - Camera lag/sway: smooth direction offset using frame delta between `gbufferModelViewInverse` and `gbufferPreviousModelViewInverse`!
   - Screen-space contact shadow march (`16` depth steps) so flashlight doesn't shine cleanly through foreground walls!
   - **Other players' flashlights:** Illuminated via server-side leased `minecraft:light` blocks (`voxelizeLightBlocks = true`) + vanilla lightmap.
4. **Shadow Map (`shadow.{vsh,fsh}`):**
   - `shadowMapResolution = 2048`, single ortho map (`halfPlane = 160`, `near = 0.05`, `far = 256`), `distort()` (`bias0 = 0.95`, `bias1 = 0.05`, Z × `0.2`).
   - Level 0 ceiling clip: `if (worldPos.y > 9.0) discard;` / `gl_ClipDistance[0]`, sun angle fixed `90°`.
   - Poolrooms dynamic sun angle matching `PoolroomsDayCycle` (`85°→160°→200°→70°→220°→20°→85°`) and `shadowColor` (`white → (0.941,0.816,0.580) → (0.3,0.3,0.580)`).
   - 7×7 rotated PCF (`SHADOW_SAMPLES = 3`, `SHADOW_STRENGTH = 0.5`, NdotL wrap `0.2..1.0`, gamma `2.2`/`1/2.2`).
5. **SSAO (`deferred1.fsh` → `colortex4.r` + bilateral blur):**
   - Execute in **UNDISTORTED view space** (so halos never misalign with barrel distortion).
   - Radius `0.5`, 10 hemisphere samples (`SSAOSamples` distribution) rotated by `rnoisedir.png`, skip sky (`depth >= 0.9999`), hands, entities, and `pool_sky` (`matId == 15`).
   - Bilateral depth-aware blur (never bleeds dark halos across doorway edges!).
6. **Procedural Poolrooms Sky (`gbuffers_skybasic` + `sky.glsl`):**
   - Exact `SkyColor = vec3(0.42, 0.85, 1.1)`, `SkyColor2 = vec3(1.0, 0.8, 0.2)`, sunset red `vec3(0.9921, 0.3686, 0.3254) - 0.1`.
   - Dual-layer clouds (`clouds1.png` **or** `puddle_noise.png` + `clouds2.png`), sun disc (`smoothstep(0.998, 1.0)`), halo (`0.7..1.0 × 0.6`), stars (`stars.png`), exact piecewise `sunsetTimer` curve!
7. **Poolrooms Water (`gbuffers_water` + `composite0.fsh`):**
   - Refraction distortion (`0.02`), 3-tap scrolling `water_normal.png`, teal tint `vec3(0.0, 1.2, 1.2)`, **175-step SSR** (progressive step + edge fade `smoothstep(0.4, 0.55)`), sunset/sunrise tint shift, sun specular `pow(dot, 100.0) * 5.0`, **triplanar caustics** (`caustics3.png`, 2 scrolling layers, masked by `shadow >= 1.0`).
   - Note: For `LEVEL324`, dim water `× 0.2`.
8. **Wet Puddles & Glossy Block Reflections (`composite0.fsh`, `puddles.glsl`):**
   - Exact Level 1 (`y = 21`, gates `0.5 / 0.8 / 0.85`) and Level 324 (`y = 1` w/ **16 exact puddle centers**, gates `0.4 / 0.7 / 0.75`; `y = 65` excluding gas station interior `z ∈ (0,27), x ∈ (33,56)`, gates `0.4 / 0.9 / 0.95`).
   - Two-scale puddle noise (`puddle_noise.png` `0.02×0.8` + `puddle_noise2.png` `0.5×0.8`), sharp SSR (`jitter = 0.02`) + rough SSR (`jitter = 0.4`) + wet darkening (`-0.015`).
   - Glossy blocks (upward normals, sky/entity excluded): `pool_tiles (18)`, `plastic/pillar (22)`, `red_metal_casing (23)`, `window (25)`, `floor_tiling (26)` — fix upstream's `mix()/strength` darkening bug!
9. **Volumetrics (`composite1.fsh`):**
   - **Poolrooms sun shafts:** 150-step Bayer-dithered march (`0.01` lit / `0.2` unlit), cap `brightness <= 0.2`, tinted by `shadowColor`. *(Reduce steps to 48 on Medium/Perf!)*
   - **Level 1 volumetric floor mist:** SDF plane `y - 21.75`, march `<= 100` steps + `0.1` inside mist using 3D-interpolated `super_noise.png`, color `vec3(0.8)`, max `50m`.
   - **Level 324 gas-station light cones:** Only when `camY > 40`. Exact **9 positions**: `(10.5,71.5,13.5)`, `(10.5,71.5,21.5)`, `(22.5,71.5,5.5)`, `(10.5,71.5,5.5)`, `(22.5,71.5,13.5)`, `(22.5,71.5,21.5)`, `(31.5,70.5,23.5)`, `(31.5,70.5,13.5)`, `(31.5,70.5,3.5)`. Cone half-angle `atan(0.5) ≈ 26.57°`, plus ground haze near `(13, 12)` below `y=66`.
   - **Linear level fog (sky-safe! skip `depth >= 0.9999`!):** `infinite_field`: `linear_fog(-10, 90, vec3(0.8))`; `level324`: `linear_fog(-10, 90, vec3(0.0))` *(and **warm subtle gloom** on L0, dark haze on L1/L2, cool haze on Poolrooms matching upstream's actual lightfall — NOT pitch-black `vec3(0)` on Level 0!)*.
   - **Lightning bypass:** When `lightningBoltPosition.w > 0.5`, flash unshadowed/unfogged albedo (matching upstream `isLightning == 1`)!
10. **HDR Highlights & True 5-Octave Bloom (`composite2..4.fsh`):**
    - Threshold `dot(rgb, (0.2126, 0.7152, 0.0722)) >= 1.0`.
    - **Proper separable Gaussian/Kawase 5-level downsample→upsample bloom** (fixes upstream's `texelBlur` `/81×25` + `i/5 == 0` bugs!).
    - Horizontal chromatic aberration: `0.003 * |uv.x - 0.5|`.
11. **Authentic VHS Post & Velocity Motion Blur (`final.fsh`):**
    - **Perspective-zoomed aspect-corrected barrel distortion** (`zoom = 1.0 / mix(1.0, 0.70, DistortionStrength)`, single pass ONLY!).
    - **Velocity motion blur:** Iris `gbufferPreviousModelView`, `gbufferPreviousProjection`, `previousCameraPosition` (skip hand depth; configurable taps `8/16/32`, slider `MotionBlurStrength = 0.5`).
    - **Authentic VHS noise (NO forced scanlines/tracking bars/black vignette!):**
      - Multiplicative YUV hash grain `±0.05`
      - Rare white impulse specks `+10.0` (clamped to HDR/tonemap) at `0.006%` probability (`step(0.99994, hash12(...))`)
      - Scrolling chroma U/V noise from `vhs_noise.png` (`× 0.018`)
    - Optional `shaders.properties` toggles (default **OFF** for 1:1 fidelity): `SCANLINES`, `TRACKING_BARS`, `VIGNETTE`.
12. **Glitch Pass & Level 2 Z-Twist Warp:**
    - `glitchTime == 0` → **zero distortion, zero pixelation**! When `> 0`: `octave` horizontal jitter, barrel warp, pixelation `1000→700`, CA `0.005 * glitchTime`.
    - `gbuffers_terrain.vsh` & `gbuffers_entities.vsh` (L2 only): `pos.z * 0.03 * sin(warpAngle * 200.0)` rotated around `(0.5, 21.5, 0.0)`.
13. **3D Grass & Boid Birds (Honest Iris Adaptation!):**
    - Iris does **NOT** expose Veil's arbitrary `VertexBuffer#glDrawElementsIndirect` draw call into the G-buffer.
    - **3D Grass (`Cinema`/`High` Windows/Linux — NOT default on `macOS`!):** Iris officially supports `.gsh` in `gbuffers_terrain.gsh` (`ShaderDoc`), so emit tapered double-sided windswept grass blades per `grass_block`/`dirt` top face in `infinite_field` (h=`1.0`, green gradient `(0,0.3,0) → (0.6,0.7,0)*0.8`) and `red_dirt` in `level324` (h=`1.5`, dry rust gradient `(0.3,0.2,0.1) → (0.4,0.2,0)*0.8`, excluding roads & gas station interior!), distance-culled at `90m`, wind via `puddle_noise.png`! **macOS warning:** Apple's frozen OpenGL 4.1 drivers are fragile with terrain geometry shaders + Sodium, so **`gbuffers_terrain.gsh` MUST be omitted/disabled in the `macOS`/`Performance` pack/profile!**
    - **Boid Birds (`infinite_field`):** Procedural animated sky-pass silhouette flock in `gbuffers_skybasic.fsh` (zero entity overhead, works on ALL GPUs including macOS!), with optional sparse packet `ItemDisplay` birds for vanilla players.
14. **SkinWalker Jumpscare / `youCantEscape` / Distorted Head / `StaticTimer`:**
    - Encoded via Level 0 `worldTime` channel → `final.fsh` renders `you_cant_escape.png` + `octave` RGB split, `creepy_face1.png`, `creepy_face2.png` + `Rand` jitter, and `StaticTimer` noise.
    - Vanilla clients simultaneously receive the same visuals via **resource-pack Unicode font glyph `Title` overlays**!

### 11.4 Hardware Profiles & `shaders.properties` Contract
| Profile | OpenGL Req | Key Features Enabled |
|---|---|---|
| **`Cinema` (Default Win/Linux)** | **4.3+** | 75-step POM, SSBO/3D-grid deferred fluorescent/area/emergency lights + DDA shadows, 2048px shadows, full SSR water/puddles/blocks, 150-step sun shafts, L1 mist, 9 cones, 5-octave HDR bloom, 32-tap motion blur, 3D grass, VHS grain/chroma |
| **`High`** | 4.3+ | 32-step POM, 16-sample deferred lights, 1024px shadows, SSR water/puddles, 64-step shafts, 16-tap motion blur |
| **`Medium` / `macOS`** | **4.1 Core** | **Zero `.csh` / Zero SSBO / Zero `gbuffers_terrain.gsh`!** Normal maps (no POM), lightmap + bloom emissive glow, local dual-cone flashlight, 1024px shadows, SSR water/puddles, bilateral SSAO, VHS grain/chroma |
| **`Performance`** | 4.1 Core | Flat PBR normals, no `.gsh`/SSR/volumetrics/motion blur, clean lightmap + bloom + flashlight + VHS grain |

*(Every `#version 430` / compute shader / `shadowcomp` / `.gsh` stage is selected statically by Iris at pack load, not dynamically toggled by GL version — so plan **two clean shader pack zips**: `TheBack-Shaders-Cinema-GL43.zip` [Windows/Linux] and `TheBack-Shaders-Compat-GL41.zip` [macOS/low-end, zero `.csh`/SSBO/`.gsh`], sharing the exact same `/lib/` GLSL source at build time!)*

### 11.5 Shader Engineering Guardrails (Avoid Common Iris Port Pitfalls)
- ❌ Never put Level 0 & Level 324 in the same `worldTime >= 15000` fog branch.
- ❌ Never duplicate logic across `composite.fsh`, `world0/`, `world-1/` — use `#include "/lib/..."`.
- ❌ Never compute SSAO on undistorted UVs and multiply onto barrel-distorted color.
- ❌ Never apply barrel distortion twice (`composite` + `final`), or skip aspect ratio correction.
- ❌ Never apply constant pixelation (`glitchTime > 0.001`) when idle.
- ❌ Never crush vignette corners to pure black or fog sky pixels (`depth >= 0.9999`).
- ❌ Never declare `lightningBoltPosition` as `vec3` (it's **`vec4`**, check `.w`).
- ❌ Never pollute vanilla Overworld with Backrooms fog or VHS (unless user enables option).
- ❌ Never ship `#version 120` legacy spaghetti without `shaders.properties` profiles & `glslangValidator` CI across every macro combination.
- ❌ Never pack LabPBR height into `_s.png` alpha (it belongs in **`_n.png` alpha**!).

### 11.6 Honest 1:1 Fidelity Scorecard
| System | With Paper + RP Only (Vanilla) | With Paper + RP + Iris | Gap Remaining (Mod-Only) |
|---|---|---|---|
| Worldgen & 6 levels | **~99–100%** | **~99–100%** | Exact quirks configurable |
| Portals, transitions, L324 | **~98%** | **~98%** | — |
| 74 blocks, audio, crates | **~90–95%** | **~95–98%** | Minor carrier hitbox limits |
| SkinWalker / Smiler / Walker | **~85–90%** (BetterModel) | **~90–95%** | SVC mimicry needs optional SVC plugin; ESC Disconnect text can't change |
| PBR / POM / Reflections / Water | **~25%** (flat textures) | **~92–98%** | — |
| Fluorescent / Area / Spot Lights | **~55%** (vanilla block light) | **~85–95%** (GL 4.3) / **~70%** (macOS) | Distant light count capped by budget |
| Flashlight | **~60%** (leased light blocks) | **~95%** (local cone + other players' blocks) | Other players' directional cones approx. |
| Volumetrics, Sky, Mist, 9 Cones | **~15%** | **~95–100%** | — |
| VHS, Bloom, Motion Blur, Glitch, Warp | **~10%** (glyph overlays) | **~95–100%** | — |
| Grass & Boid Birds | **~10%** | **~80–90%** | Geometry-shader grass + sky flock vs compute indirect |
| Camera Z-Roll / Disable F3 / Hide HUD | **~30%** | **~40%** | True camera roll & blocking F3 require client mod |

---

## 12. Automated Verification & Real-Client Release Gates

Every phase must pass objective gates before advancing:
1. **Artifact size budgets:** Plugin jar **`< 5 MB`**; each of the 3 resource pack zips (`v1_21_9_plus`, `v1_21_4_to_8`, `Legacy`) **`< 25 MB`** (target `< 15 MB`); each shader pack zip `< 5 MB`.
2. **Contract tests (JUnit 5, JDK 21):**
   - `CarrierManifest` uniqueness, collision flags, O(1) registry, NBT palette fail-closed validation across all 285 templates.
   - `SoundCatalog` matches `sounds.json` 100% (zero missing keys, zero duplicates).
   - `FlashlightDDA` zero-axis, integer-eye-coord, pass-through block, unloaded-chunk safety, and concurrent `LightLeaseRegistry` tests.
   - `FixtureIndex` + overlapping blackout scopes + clean unload/shutdown restore.
   - `SessionStore` binary round-trip + quit-inside-Backrooms + server-restart + escape-teleport-before-restore tests.
   - Exact stamina `0..300`, `0.8×` speed, `Attribute.JUMP_STRENGTH = 0`, carpet `0` fall dmg, all 9 transitions + `stuck_in_the_backrooms`.
   - SkinWalker suspicion/reveal/release timeline, Smiler stare cone & glitch dmg, Walker bone-follow & ray tests.
3. **Worldgen parity gate:** Fixed-seed Fabric reference vs Paper candidate snapshot diff (**120+ fixtures**, fail-closed if references missing, zero order dependence under parallel chunk gen).
4. **Shader CI (`tools/glsl-matrix-check.sh`):** Run `glslangValidator` across **every** `.vsh`/`.gsh`/`.fsh`/`.csh` × every level macro × every profile (`Cinema`, `High`, `Medium/macOS`, `Performance`) — **zero errors**!
5. **Live headless Paper self-test:** Boot clean Paper `1.21.11` server, assert **actual measured light levels** (`15` → falloff), Moonrise relight ON/OFF/restore, chunk generation across all 6 levels, zero tick spikes `> 5ms` during blackout.
6. **Mandatory Real-Client Visual QA Matrix (`docs/visual-qa-matrix.md`):**
   - Vanilla `1.21.11` client: pack prompt/accept/reject, all 6 levels, decals, `window`/`red_metal_casing` collision, `wooden_crate` loot, footsteps (no double sounds!), cutscene, flashlight, Smiler/SkinWalker/Walker, `/spb leave`.
   - Iris `1.21.11` client (tested live, reloaded with `R`!): Overworld clean (no VHS leak!), L0 warm yellow glow + POM + shadows + dustless VHS, L1 puddles + mist + blackout + Smiler, L2 warp + pipes + cool lights, Poolrooms sky + sunset + water SSR + caustics + sun shafts, Inf Grass 3D grass + birds + fog, L324 rain + 9 gas-station cones + puddles, cutscene static, `youCantEscape` + jumpscare.
   - Cross-version smoke: `1.21.1` (ViaBackwards + legacy pack), `1.21.4`, `1.21.11`, and latest `26.x` (ViaVersion + modern pack).

---

## 13. Phased Execution Roadmap

### Phase 0 — Feasibility Spikes (Throwaway Proofs, 1–2 Days)
**Why:** De-risk the 3 hardest unknowns *before* writing the real codebase!
1. **Paper `1.21.11` custom dimension spike:** Load `theback:level0` (`has_skylight: false`, verified 1.21.11 `skybox` / `cardinal_light` / `attributes` schema) with custom `ChunkGenerator`; **empirically test `player.setPlayerTime()` updates Iris `worldTime`** cleanly; test ViaBackwards down-translation to `1.21.1` / `1.21.4`.
2. **Iris `1.21.11` shader spike:** Minimal pack proving `dimension.properties` switches cleanly between `minecraft:overworld` and `theback:level0`, `item.properties` (`heldItemId`) distinguishes `flashlight_on`/`off` (including main vs offhand "Old Hand Lighting" behavior), `voxelizeLightBlocks = true` (`lmcoord.xy` output), `shadow.culling = reversed`, `vec4 lightningBoltPosition.w`, `shadowcomp` SSBO emitter collection (GL 4.3), and `gbuffers_terrain.gsh` grass perf.
3. **Entity spike:** Import upstream `walker.geo.json` & `skin_walker_final_default.geo.json` + `skinwalker.animation.json` into Blockbench → `.bbmodel`, verify **BetterModel** renders them as `ItemDisplay` packets on Paper `1.21.11`, test 8-frame alpha-baked `Smiler` fade, and benchmark `ItemDisplay` wall-decal density.
- **Exit gate:** Written spike report confirming exact APIs, Iris reload check, and GL 4.3 vs unified GL 4.1 pack decision.

### Phase 1 — Clean Scaffold, Datapack, Carrier Manifest v2 & Lean Resource Pack
- Scaffold `theback-plugin/`, `datapack/`, `resourcepack/`, `tools/`; source all raw assets strictly from `upstream/` (`SpacePotatoee/MinecraftFoundFootage`).
- Author `carrier-manifest.json` v2 fixing every collision/opacity/marker bug; convert PBR sets to **true LabPBR 1.3** (`_n` alpha = height, `_s` alpha = emissive!), dedupe/compress PNGs; build Modern + Legacy zips + `pack.mcmeta` overlays + font glyph overlays + 65 `sounds.json` events (fix duplicate `light_blink8`).
- Auto-generate `docs/carrier-fidelity.md`.
- **Exit gate:** Plugin jar `< 5 MB`, RP zips `< 25 MB` each, zero manifest/JSON/PNG/OGG validation errors.

### Phase 2 — Core Engine, Custom Dimensions, Worldgen & 120-Fixture Parity Gate
- `TheBackConfig`, `CarrierRegistry` (`EnumSet`), anti-grief/protection, NBT translator, deterministic RNG/noise + Caffeine LRU caches, all 6 exact generators, `LevelDefinition`s + datapack dimension registration, `LightEngine` (Moonrise hook), unified `LightLeaseRegistry`, `/spb` commands, `SelfTest`, snapshot exporter/comparator.
- **Exit gate:** All unit tests green, `SELFTEST RESULT: PASS` (real measured light!), 120/120 parity gate green.

### Phase 3 — Session State Machine, Cutscene, Flashlight & Indexed Flicker
- `SessionStore` (binary `ItemStack.serializeAsBytes()`, resume-safe quit/restart!), `CutsceneManager` (spectator camera rail, exact 4-phase timeline), `FlashlightManager` (NaN-free DDA, pass-through list, `flashlight_on`/`off` item swap, `LightLeaseRegistry`), `FlickerEngine` (chunk-section `FixtureIndex`, scoped blackouts, clean unload/shutdown restore).
- **Exit gate:** Zero duplication/stranding in quit/crash/escape tests; zero DDA/lease edge failures; `< 5ms` blackout spikes.

### Phase 4 — Core Mechanics, Audio, Crates & All Portals/Transitions
- Stamina (`0..300`, `0.8×` modifier, font ActionBar), `Attribute.JUMP_STRENGTH = 0`, carpet `0` fall dmg, `FootstepSystem` (Euclidean, non-doubled), real 27-slot `wooden_crate` loot containers, `backshroom`/`canned_food` items, `SoundCatalog` + all 12 world events, all 9 transitions + L324 wool teleporters + `stuck_in_the_backrooms` + death/void/youCantEscape.
- **Exit gate:** Full vanilla walkthrough across all 6 levels & transitions passes cleanly.

### Phase 5 — Entities (SkinWalker, Smiler, Walker) + Optional SVC Mimicry
- BetterModel `ItemDisplay` rigs + 4-leg/6-leg IK, fake-player SkinWalker disguise, capture/suspicion/reveal/release state machine + locks + glyph overlays, Smiler billboard + stare-cone dispel + server-authoritative glitch damage, Walker bone-follow + 26-ray physics, optional SVC soft-dependency plugin for voice detection & demonized replay.
- **Exit gate:** All 3 entities verified live on vanilla client (and SkinWalker mimicry verified with 2 SVC clients).

### Phase 6 — Iris Shader Pack (Cinema Build + GL 4.1 Fallback)
- Build modular `shaderpack/` shared `/lib/` core + `dimension.properties` + `block.properties` + `item.properties` + `shaders.properties` presets + all 14 rendering recipes (Section 11.3).
- Run `tools/glsl-matrix-check.sh` across every file × macro × profile.
- **Iterate directly against real Iris `1.21.11` client** (using live `R` reload!) until screenshots match the original Found Footage mod's feel across every level & event!
- **Exit gate:** Zero GLSL errors across matrix; signed-off Iris screenshot matrix (`docs/visual-qa-matrix.md`).

### Phase 7 — Cross-Version Testing (`1.21.x` → `26.x`) & Performance Hardening
- Verify ViaVersion/ViaBackwards `v5.x` + dynamic 3-zip (`v1_21_9_plus` / `v1_21_4_to_8` / `Legacy`) resource-pack push, protocol caveats, multi-player load test (10–20 concurrent flashlights, overlapping blackouts, rapid chunk exploration cache cap, pack reject/bad-hash UX, stale world metadata boot).
- **Exit gate:** Full automated + manual QA matrix green.

### Phase 8 — Release Packaging & Documentation
- Reproducible `build.ps1` / `build.sh`, accurate `README.md`, player setup guide (resource pack + optional Iris install + `R` reload note), operator config guide, `GPL-3.0` attribution (noting `fabric.mod.json`'s `LGPL-3.0-only` mismatch).
- **Exit gate:** Clean build from scratch + clean server deploy smoke test = **1:1 Baseline Complete!**

### Post-1:1 Roadmap (Strictly After Phase 8)
- Lobby hub, party matchmaking, instanced single-player/co-op campaign runs, escape leaderboards, optional server-mode survival modules (properly designed Battery, Almond Water/Liquid Pain, Sanity with real HUDs/audio), extra community levels (Level 3, 4, !, 37), and optional Fabric enhanced bridge (`theback:bridge`) for camera Z-roll / F3 suppression / hidden HUD.

---

## 14. Licensing, Attribution & Upstream Source
- **License:** **`upstream/LICENSE` is `GPL-3.0`** (*GNU General Public License v3*), while `upstream/src/main/resources/fabric.mod.json` declares `"license": "LGPL-3.0-only"`. Comply with **`GPL-3.0`** (stricter copyleft) and preserve full credit to **SpacePotato** (*SpacePotatoee*), **Herr Chaos**, and **MetaOne** in `LICENSE`, `plugin.yml`, `pack.mcmeta`, `shaders.properties`, and `README.md`. Request SpacePotatoee's blessing before any public redistribution of bundled textures/audio.
- **Sole upstream source:** `https://github.com/SpacePotatoee/MinecraftFoundFootage` (cloned locally at [`upstream/`](upstream/), commit `0c46c83`, `mod_version=1.1.8`).
- **Workspace hygiene:** The prior `LiteBackrooms/` local clone has been deleted so zero fork code or modified assets contaminate **TheBack**.
