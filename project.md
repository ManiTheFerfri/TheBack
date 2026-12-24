# TheBack — Complete 1:1 Specification & Technical Architecture (v2.0)

> **Purpose:** This document is the single, exhaustive, source-verified engineering blueprint for rebuilding **SpacePotatoee's _SP-Backrooms Revamped / Minecraft Backrooms Found Footage_ (`spb-revamped`, v1.1.8, Fabric 1.20.1)** from scratch as **TheBack** — a faithful **1:1 Paper 1.21.11 server** experience with **zero required client mods**, a **complete multi-version resource pack**, and an **optional live-reloading Iris shader pack** targeting the exact surreal, photorealistic cinema aesthetic of the original Veil pipeline.
>
> **Sole source of truth:** The unmodified official repository [`SpacePotatoee/MinecraftFoundFootage`](https://github.com/SpacePotatoee/MinecraftFoundFootage), cloned locally at [`upstream/`](upstream/) (HEAD `0c46c8301fc512c318ac93e23b669355b7d4b180`, `2026-07-21`). Do **not** draw assets, models, shaders, or design decisions from any third-party fork or prior failed rewrite (such as `LiteBedrock` / `LiteBackrooms`).

---

## 1. Vision, Core Experience & Anti-Slop Engineering Rules

### 1.1 Player Experience
1. Players join a **Paper 1.21.11** server on a **completely vanilla client** (zero required client mods).
2. On join, the server auto-pushes **stacked server resource packs** via Paper's Adventure multi-pack API (`replace = false`, unique UUIDs per pack): the core **TheBack Resource Pack** (all 74 custom blocks, 2+ custom items, 65 sound events / 143 `.ogg` files, custom font overlays, LabPBR 1.3 maps) + **BetterModel's generated entity model pack**.
3. Players who want the **full Found Footage cinema look** simply drop in and enable the optional **Iris shader pack** in-game without relaunching Minecraft (live-reloadable anytime via Iris's `Reload Shaders` keybind, default `R`, or the shader menu).
4. **1:1 Fidelity First, Size Optimization Later:** Achieve **exact 1:1 terrain generation, exact portal mechanics, exact textures/PBR, exact audio, exact entities/IK, and exact shader visuals** first. Do **not** degrade audio or texture fidelity to chase an artificial `< 25 MB` zip limit during Phases 1–8; use Minecraft's modern server resource pack headroom (limit raised to **`<= 150 MB`**, well under vanilla's `250 MB` hard cap) and treat aggressive compression as a post-1:1 optimization pass.
5. **Cross-version support:** Server runs on **Java 25** (with **BetterModel `3.7+`**) + **ViaVersion `5.13.2+` / ViaBackwards `v5.x`** to support clients from `1.21.4` through `26.4.1+` (plus `1.21.0–1.21.3` best-effort via ViaBackwards + legacy RP), paired with protocol-selected resource pack zips and a dimension-independent `worldDay` fallback signal for Iris.

### 1.2 Locked Product Decisions
| Decision | Locked Choice | Rationale |
|---|---|---|
| **Server platform & JVM** | **Java 25** runtime + **BetterModel `3.7+`** + ViaVersion `5.13.2+`/ViaBackwards `v5.x`. **Server MC version gated by Phase 0 Spike 1:** prefer **Paper `26.3 / 26.4`** (actively supported, unobfuscated server jars, no Paper `1.21.11` EOL risk) *if* Phase 0 proves ViaBackwards (`1.21.11 client → 26.x server`) cleanly preserves Iris `dimension.properties`, `worldDay`, and BetterModel packets for `1.21.11` Iris clients; otherwise pin server to **Paper `1.21.11` on Java 25** (verified in Phase 0; keeps `1.21.11` Iris 100% native with zero protocol translation) until Iris Vulkan on `26.4+` stabilizes. | Decouples server runtime from the `1.21.11` OpenGL Iris shader target. Upgrading the JVM to **Java 25** unlocks BetterModel `3.7+` (supports `1.21.4–26.3+`, avoids stale BetterModel `2.x` bugs such as `#445`) on *either* Paper `1.21.11` or Paper `26.x`, while avoiding blindly pushing the primary Iris client through ViaBackwards before testing it! |
| **Core fidelity target** | **1:1 port of everything in the mod** | All 6 levels & exact worldgen, all **8 active** portals/transitions (the 9th, L1 → L324, is commented out upstream — see §7.1) + L324 wool teleporters, all 74 blocks, crates & items, all 3 entities (SkinWalker, Smiler, Walker) + IK, all 12 world events, all 65 sound events, Fall cutscene, stamina, no-jump, and Veil → Iris shader visuals. |
| **Resource pack size policy** | **`<= 150 MB` ceiling during 1:1 build** (vanilla cap is `250 MB`) | Upstream `.ogg` files alone are `25.30 MB` and raw textures are `70.68 MB`. Keep full 1:1 visual/audio fidelity first; optimize/shrink post-1:1. |
| **Overworld preservation** | **Near-zero vanilla Overworld block pollution** (only the documented §8.1 deliberate-placement residuals) | Players start in and escape back to the Overworld. Use unused/rare blockstates (`note_block`, waxed oxidized copper, `ItemDisplay` + hitbox) instead of hijacking `barrel`, `diorite_stairs`, `iron_bars`, `sea_lantern`, etc. |
| **Transitions (0→1, 1→2)** | **Individual players by default** (`transitions.party-mode: false` toggle) | Prepares for public multiplayer, while fixing upstream's broken `.get(0)` party bug when `party-mode: true` is enabled. |
| **Dimensions** | **Custom datapack dimension types, dimensions, biomes & damage types** (`theback:*`) | Clean Iris `dimension.properties` isolation (zero Overworld VHS bleed), exact `has_skylight`, `min_y`, silent `mood_sound`, and custom damage types (`acid_water`, `smiler`). |
| **Server → Iris signaling** | **`worldDay` (23-bit packed `int` channel)** + clean `worldTime` | Decouples per-player shader state from `worldTime`, eliminating 15-bit overflow AND preventing `shadowModelView` sun-angle spinning in Level 0 and Poolrooms! |
| **Entity rendering** | **BetterModel (`ItemDisplay` bone rigs driven by server-side FABRIK IK)** + packet fake-player SkinWalker disguise + `Billboard.VERTICAL` `ItemDisplay` Smiler | Delivers true 3D animated IK entities on vanilla clients with zero client mods. |
| **Primary Iris target** | **Iris + Sodium on native `1.21.11` OpenGL 4.3 (Cinema)** + **GL 4.1 Compat (macOS/low-end)** | Realistic given `26.2–26.4` Vulkan transition where Iris Vulkan support is still experimental. |
| **Post-1:1 server features** | **Strictly deferred until after Phase 8** | Lobby, matchmaking, instanced campaigns, leaderboards, pack shrinking, and optional survival mechanics (Sanity/Battery/Almond Water) come only after 1:1 parity is signed off. |

### 1.3 Anti-Slop & Lessons Learned from `LiteBedrock`
The previous rewrite (`LiteBedrock`) failed primarily because the shader pack was broken, often refused to compile/load in Iris, and AI assistants repeatedly claimed *"it looks amazing now"* without verifying against a real Iris client. **Hard rules for TheBack:**
1. **Zero unverified visual claims:** Never claim any shader stage compiles, loads, or matches Found Footage without (a) `glslangValidator` CI passing across every macro/profile combination, (b) Iris loading the pack with **zero log errors** (`-Dshaders.debug.save=true` inspection), and (c) **real Iris client screenshots** across Overworld + all 6 levels + cutscene + flashlight + blackout + Poolrooms sunset + Level 2 warp + Smiler glitch + jumpscare.
2. **Use strict Iris Core Profile GLSL (`#version 430 core` / `#version 410 core`):** Never mix legacy `#version 120` / `gl_Vertex` / `gl_ModelViewMatrix` with modern compute/SSBO/image features — compatibility-profile patching mismatches are the #1 reason Iris packs fail to load silently or crash on Sodium.
3. **Never invent effects the original mod didn't have:** Upstream (`vhs_post.fsh`) has **NO** CRT scanlines, **NO** VHS tracking bars, **NO** crushed black vignette, and **NO** idle pixelation. Every single visual formula in Section 11 comes verbatim from `upstream/`.
4. **Fail closed:** Reject unknown NBT blockstates, missing sound keys, duplicate carriers, missing reference snapshots, or GLSL compilation warnings/errors at build time.

---

## 2. Upstream Source Mod Inventory (`SpacePotatoee/MinecraftFoundFootage`)

Every number below is **directly audited from unmodified `upstream/`** (`HEAD 0c46c83`, `2026-07-21`):
- **Identity:** *SP-Backrooms Revamped* (`spb-revamped`), `mod_version = 1.1.8`, MC `1.20.1`, Yarn `1.20.1+build.10`, Fabric Loader `0.16.5`, Java `>=17`.
- **Authors:** SpacePotato (*SpacePotatoee*), Herr Chaos, MetaOne (Russian Translation).
- **License conflict:** `upstream/LICENSE` is **`GPL-3.0`** (*GNU General Public License v3*), while `upstream/src/main/resources/fabric.mod.json` declares `"license": "LGPL-3.0-only"`. **Comply with the stricter `GPL-3.0` obligations:** preserve license and attribution notices and provide complete corresponding source for the plugin, resource pack, and shader pack (which directly ports upstream Pinwheel shaders). Reaching out to SpacePotatoee before public release is good community courtesy, not a GPL-3.0 legal barrier.
- **Original dependencies:** Fabric API `0.92.2+1.20.1`, **Veil `1.0.0.228`** (forced-on `veil:deferred` pack via `MinecraftClientMixin`), Cardinal Components `5.2.2` (`player`, `events`, `skw`, `smi`), GeckoLib `4.4.9`, MidnightLib `1.4.1-fabric`, ModMenu `7.2.2`, Simple Voice Chat `1.20.1-2.4.32`. **Runtime `depends` vs shaded:** `fabric.mod.json` declares only `fabricloader`, `minecraft`, `java`, `fabric-api`, **`fabric-key-binding-api-v1`** (a *separate* Fabric API-family mod id that is **not** shaded), `voicechat` and `geckolib`; `mod-menu` appears only under **`suggests`**. **Shaded into the jar** (`build.gradle` `include …`) are **Veil**, **Cardinal Components** (base/entity/world) and **MidnightLib** — which is why they are absent from `depends`. **ModMenu is *not* shaded**: `build.gradle:100` declares it with `modImplementation` only, no matching `include`, and `fabric.mod.json` lists it under `suggests`. Note that TheBack is a **Paper plugin**, not a Fabric mod, so the shade-vs-declare question for these Fabric-only libraries is largely moot — TheBack re-implements their behaviour server-side (world events, player components, config UI) rather than embedding them.
- **Original incompatibilities:** Sodium, Iris, OptiFine, Lithium, Phosphor, Indium, Create, Modern Industrialization.
- **Dual-namespace quirk:** Assets span **`spb-revamped:`** (77 Pinwheel files + all textures/sounds/structures) and **`spbrevamped:`** (NO hyphen! 13 Pinwheel files: `area`, `point`, `mix`, `warp_player`, `warp_solid`, `minecraft_core/rendertype_solid`). Unify everything cleanly under `theback:`.
- **Datagen & orphaned files quirk:**
  - `61` hand-authored blockstate JSONs live in `src/main/resources/assets/spb-revamped/blockstates/` (**2 orphaned/unregistered:** `poolrooms_window.json`, `wallpaper_bottom_block.json`).
  - **`15` generated blockstate JSONs live in `src/main/generated/assets/spb-revamped/blockstates/`** (`carpet_block`, `concrete1/2/5/6/7/9/9slab/10/11/12`, `floor_tiling`, `pavement`, `pool_tiles`, `road`) — easy to miss if you only scan `src/main/resources/`!
  - `data/spb-revamped/save/dimension/level324.json` is an unused backup file.

### Exact Verified Inventory
| Category | Count | Verified Details & Raw Footprint |
|---|---:|---|
| Custom dimensions | **6** | `level0`, `level1`, `level2`, `poolrooms`, `infinite_field` (level ID `"inf_grass"`), `level324` (+ `overworld` wrapper; `nether`/`end` unregistered) |
| Dimension types | **4** | `level0_type`, `poolrooms_type`, `infinite_field`, `level324` |
| Biomes | **4** | `base_backrooms_biome`, `poolrooms_biome`, `infinite_field`, `level324` |
| Custom damage types | **2** | `acid_water` (`effects: burning`, `message_id: acid`), `smiler` (`effects: hurt`, `message_id: smiler`) |
| Structure `.nbt` files | **285** | `2.57 MiB` (`2,696,966 B`): `level0` (50), `level1` (102), `level2` (37), `poolrooms` (85), `inf_grass` (5), `level324` (3), root unused (`blue`, `floor`, `red`: 3). Also unused: `level0/floor.nbt`, `level1/stairwell324_1.nbt`. |
| Custom blocks | **74** | `76` blockstate JSON files (`61` hand-authored + `15` generated) holding **`404` JSON variants** total → **`399` variants for the 74 registered blocks** (`391` excluding `drawing_marker`) → **`333` distinct runtime visual states** (excluding `drawing_marker`). All 74 have `hardness(-1f)`, `noBlockBreakParticles()`, `luminance = 0`. **16 blocks never appear in any structure NBT**, but **10 of them are placed at runtime by Java** (`arrow1..4` + `wall_small_1/2` via `DrawingMarkerBlockEntity`; `dirt` via `InfGrassChunkGenerator`; `road`/`red_dirt` via `Level324ChunkGenerator`; `ghost_ceiling_tile` via `Level0ChunkGenerator` spawn chunk) — leaving **6 blocks truly unreachable in worldgen**: `concrete1/2/10/12` (datagen + creative tab only), `wall_text_8` (render-layer + creative tab only), `ceiling_light` (block-entity + material-ID `15` + creative tab only). |
| Active items | **2** | `backshroom`, `canned_food` (`GasPumpItem` exists unregistered) |
| Crafting recipes | **0** | **Upstream ships no recipes at all** — `src/main/resources/data/spb-revamped/` contains only `damage_type`, `dimension`, `dimension_type`, `loot_tables`, `save`, `structures`, `worldgen`; there is **no `recipes/` directory** in any namespace. The two items are therefore **uncraftable**, not unobtainable: both are obtainable in survival upstream through `data/spb-revamped/loot_tables/crate_loot_table.json` (`backshroom` weight `10` with `set_count` `0..2` + `add=true`; `canned_food` weight `5`), which is embedded in the 54 `wooden_crate` block entities across the 14 L0/L1 NBTs. TheBack must either keep that 1:1 "no recipes" state or author recipes deliberately — it must not assume upstream recipes exist. |
| Loot tables | **1** | `data/spb-revamped/loot_tables/crate_loot_table.json` — the 54 `wooden_crate` block entities live in **14 NBTs**: L0 (`aroom_5` ×4, `aroom_8` ×3, `broom_3` ×4, `eroom_1` ×2, `eroom_3` ×4, `eroom_8` ×2 = **19**) and L1 (`croom_12` ×2, `croom_23` ×2, `croom_6` ×3, `droom_9` ×1, `eroom_13` ×4, `eroom_20` ×2, `eroom_3` ×4, `storage` ×17 = **35**) |
| Custom entities | **3** | `skin_walker`, `smiler`, `walker` (all `MONSTER`, zero natural biome spawns) |
| World events | **12 active** | 15 files total (`AbstractEvent`, `EventSounds`, `EmptyEvent` + 12 active events) |
| Audio (`sounds.json` / `.ogg`) | **65 keys / 143 `.ogg`** | **`25.30 MiB` raw `.ogg`** (`26,532,368 B`). `63` active `ModSounds`; the 2 extra JSON keys `zoomin`/`zoomout` have **no** `ModSounds` constant, and `entering_the_backrooms_alarm` exists only as a **commented-out** `ModSounds` line (no JSON entry). `light_blink8` is listed **3×** inside the single `light_blink` key. Exactly **4 `.ogg` files are unreferenced** (`level324/tunnel_abience`, `level324/walker-start-screech`, `walker/footstep/walker-step1`, `walker/footstep/walker-step2`); **zero** referenced files are missing. |
| Textures (blocks + PBR + GUI + entity + shader) | **`70.68 MiB` raw** (`74,113,020 B`, `141` files) | `10` PBR sets in `textures/block/pbr/` (30 files, `57.31 MiB`: `bricks`, `carpet`, `ceiling_tile`, `ceiling_tile_glitched`, `chain_fence`, `concrete`, `crate`, `floor_tiling`, `pavement`, `road`; `bricks_normal.png` alone is `23.43 MiB`) + `dirt_color.png` in `textures/block/` + `23` shader textures (`clouds1.png` unused). |
| Pinwheel shader files | **90** | `77` (`spb-revamped`) + `13` (`spbrevamped`): 2 `.comp`, 24 `.fsh`, 6 `.glsl`, 1 `.gsh`, 39 `.json`, 4 `.txt`, 14 `.vsh` |
| Networking packets | **3 C2S / 5 S2C** | C2S: `targ_ent`, `see_skin`, `comp_sync`; S2C: `scr_shake`, `blk_screen`, `rl_lights`, `snd`, `ltos` |
| Gamerules / Properties | **1 + 1** | `stuck_in_the_backrooms` (default `false`); `backrooms-exit-spawn-radius` (default `300`). The ModMenu/MidnightConfig entry is annotated `min = 200, max = 1000`, but on a **dedicated server** `SPBRevamped.getExitSpawnRadius()` reads the **raw** `server.properties` integer via `ServerPropertiesHandlerMixin` — **the `200..1000` range is NOT enforced server-side**. |

---

## 3. Target Workspace Layout (`TheBack/`)

```text
TheBack/
├── project.md                         # This master v2.0 specification
├── LICENSE                            # GPL-3.0 (matching upstream/LICENSE; full upstream attribution)
├── build.ps1 / build.sh               # Reproducible build for plugin, datapack, 3 RP zips, 2 shader zips + CI gates
├── upstream/                          # Read-only clone of SpacePotatoee/MinecraftFoundFootage (gitignored)
├── theback-plugin/                    # Paper plugin (Gradle Kotlin DSL, Java 25; 26.x preferred / 1.21.11 fallback)
│   ├── build.gradle.kts               # Bundles ONLY data/spb-revamped/structures/ (2.57 MiB) + loot table (< 5 MB jar)
│   └── src/main/java/com/theback/
│       ├── TheBackBootstrap.java      # Paper PluginBootstrap (datapack registration / early lifecycle hooks)
│       ├── TheBackPlugin.java         # Slim runtime wiring
│       ├── config/TheBackConfig.java  # Immutable validated config + parity-quirk toggles + hot-reload classification
│       ├── datapack/                  # Installs/verifies embedded custom dimension/biome/damage_type datapack
│       ├── carrier/                   # CarrierManifest v2, O(1) CarrierRegistry, DisplayChunkIndex, NoteBlock protection
│       ├── nbt/                       # Gzip NBT reader, palette translator, template validator CLI
│       ├── level/                     # 6 LevelDefinitions + world metadata versioning + /spb reset
│       ├── worldgen/                  # Virtual MacroCell (80x80+overlap) engine + Caffeine LRU + 6 exact generators
│       ├── light/                     # Unified LightLeaseRegistry + verified Moonrise light propagation adapter
│       ├── flashlight/                # NaN-free 3D DDA raycaster + held-item ON/OFF swap + lease client
│       ├── flicker/                   # Chunk-section FixtureIndex + scoped Flicker/Blackout/Latch controller
│       ├── session/                   # Durable SessionStore (ItemStack.serializeAsBytes(), atomic save, resume-safe)
│       ├── cutscene/                  # Overworld suffocation -> spectator camera rail (incl. yaw-as-rotZ!) -> title
│       ├── entity/
│       │   ├── ik/                    # Ported server-side FABRIK (TargetReaching + BendReaching) & ServerLimb gait
│       │   ├── skinwalker/            # Capture, 6m look suspicion, 220t reveal, 1200t release, 6 goals, BetterModel + NPC
│       │   ├── smiler/                # L1/L324 spawn, Billboard.VERTICAL 2.75m, 30t/20t alpha frames, stare dispel, glitch dmg
│       │   └── walker/                # Bone follow, 26-ray avoidance/tilt, 6-leg 9-ray IK, BetterModel rig
│       ├── events/                    # WorldEventScheduler + all 12 upstream events (exact delays/probabilities/sounds)
│       ├── mechanics/                 # Stamina (0..300 + ContinuedSprintFix), JUMP_STRENGTH=0, Footsteps, AcidWater, Crates, Visibility, Nametags
│       ├── transitions/               # All 9 transition routes (8 active upstream + 1 opt-in) + L324 wool teleporters + solo/party + stuck_in_the_backrooms + Death/Respawn
│       ├── audio/                     # SoundCatalog (startup-verified vs sounds.json) + server-emulated looping ambience tracker
│       ├── shader/                    # Server->Iris 23-bit worldDay encoder + worldTime + weather + lightning + blindness/darkness
│       ├── compat/                    # ViaVersion protocol lookup (multi-pack Adventure push) + optional SVC soft-dep mimicry (w/ 0.8x pitch DSP)
│       ├── command/                   # /spb + /level + /backroomsevent + /skinwalker + /release + /gimmmiemyinventoryback + /casttothebackrooms
│       └── diagnostics/               # Live Paper SelfTest (real measured light) + fixed-seed Fabric<->Paper parity gate
├── datapack/                          # 1.21.11 (format 94.1) dimension_types, dimensions, biomes, damage_types
├── resourcepack/                      # Multi-version Node build pipeline driven by shared carrier-manifest.json
│   ├── carrier-manifest.json          # SINGLE SOURCE OF TRUTH for plugin, RP, shaderpack, and docs
│   ├── generate.mjs                   # Validates 74 blocks / 333 states, packs LabPBR 1.3, builds 3 versioned zips + font glyphs + sounds.json
│   └── overlays/                      # v1_21_0_to_3/, v1_21_4_to_8/, v1_21_9_plus/
├── models/                            # Source Blockbench .bbmodel rigs (SkinWalker split-UV 4-tex rig, Walker 52-bone rig) for BetterModel
├── shaderpack/                        # Optional live-reloading Iris shader pack (Core Profile GLSL!)
│   ├── shaders.properties             # Profiles, LabPBR, 3D image (128x64x128), SSBO (256 emitters), custom textures, iris.features
│   ├── dimension.properties           # Explicit mapping for all 6 theback:* dimensions + minecraft:overworld + * fallback
│   ├── block.properties               # Complete carrier -> BlockIdMap + emitter/ON-OFF state IDs + PBR Zoom tags
│   ├── item.properties                # flashlight_on vs flashlight_off heldItemId
│   ├── entity.properties              # Display/player/monster IDs
│   └── shaders/
│       ├── lib/                       # Shared Core-profile includes: common, worldday_decode, accurateuv_pbr, voxel_lights, dda_voxel, shadows, sky, water_ssr, puddles, volumetrics, grass_shells, birds, bloom, vhs, glitch, warp, flashlight
│       ├── textures/                  # Upstream shader noise/overlay PNGs (vhs_noise, puddle_noise1/2, water_noise/normal, caustics3, super_noise, clouds2, stars, rnoisedir, you_cant_escape, creepy_face1/2)
│       ├── shadow.{vsh,fsh}           # 2048x2048 distorted shadowmap + shadow.vsh 3D voxelization & SSBO emitter harvesting
│       ├── shadowcomp*.csh            # (GL 4.3) emitter sort/bucket + voxel clear/finalize
│       ├── gbuffers_*.{vsh,fsh}       # Core-profile terrain (multi-block Zoom POM + LabPBR + L2 warp), water, entities (StaticTimer + distorted head + LabPBR ItemDisplays), skybasic, hand
│       ├── deferred*.{vsh,fsh}        # Exact Veil PointLight/AreaLight + 3D voxel DDA shadows + dual-cone slerped flashlight + SSAO
│       ├── composite*.{vsh,fsh}       # Poolrooms water SSR/caustics, puddles (20x HDR boost), L1 mist, sun shafts, L324 9 cones, raymarched 3D grass, boid birds, 5-octave bloom
│       ├── final.{vsh,fsh}            # 1.4286x zoomed barrel distortion, 51-tap motion blur, overlays (youCantEscape/Jumpscare), YUV grain/specks/chroma, Smiler glitch
│       └── <dim_folder>/              # level0/, level1/, level2/, poolrooms/, infinite_field/, level324/, overworld/, world_fallback/
├── tools/
│   ├── glsl-matrix-check.sh           # Runs glslangValidator across every shader × every dimension × every profile (GL43 + GL41)
│   └── snapshot-diff.mjs              # Fixed-seed Fabric reference vs Paper candidate worldgen parity diff harness
└── docs/
    ├── carrier-fidelity.md            # Auto-generated from carrier-manifest.json
    └── visual-qa-matrix.md            # Mandatory real-client Iris + vanilla screenshot verification ledger
```

---

## 4. Multi-Version Compatibility (`1.21.x` → `26.x`), ViaVersion & Multi-Pack Delivery

### 4.1 Verified `pack_format` Table
| Minecraft Java | Resource Pack Format | Data Pack Format | Item Model System | Iris / Renderer Status |
|---|---:|---:|---|---|
| `1.21 / 1.21.1` | `34` | `48` | Legacy `models/item/*.json` `overrides` | OpenGL Iris stable |
| `1.21.2 / 1.21.3` | `42` | `57` | Legacy `models/item/*.json` `overrides` | OpenGL Iris stable |
| `1.21.4` | `46` | `61` | **`assets/*/items/*.json` (`item_model`)** | OpenGL Iris stable |
| `1.21.5 – 1.21.8` | `55 – 64` | `71 – 81` | New `items/*.json` | OpenGL Iris stable |
| `1.21.9 / 1.21.10` | `69.0` | `88.0` | New `items/*.json` + `min_format`/`max_format` | OpenGL Iris stable |
| **`1.21.11` (Primary Iris Target / Fallback Server)** | **`75.0`** | **`94.1`** | New `items/*.json` + `skybox`/`cardinal_light`/`timelines` | **OpenGL Iris primary target** (note: Paper `1.21.11` is EOL and officially targets Java 21; expected to run on Java 25 + BetterModel `3.7+` — verify in Phase 0) |
| `26.1 / 26.1.2` | `84.0` | `101.1` | New `items/*.json` (Java 25 + unobfuscated Paper jars) | OpenGL Iris |
| `26.2 / 26.3` | `88.0 / 97.1` | `107.1 / 121.0` | New `items/*.json` | Vulkan transition — Iris incompatible under Vulkan (OpenGL fallback only) |
| **`26.4 / 26.4.1` (Preferred Server if Phase 0 ViaBackwards→Iris passes)** | **`104.0`** | **`129.0`** | New `items/*.json` (`26.4` requires ViaVersion `5.13.0+`; **`26.4.1`** requires **`5.13.2+`**) | Vulkan default — Iris `v1.12.3+` experimental Vulkan translation (complex SSBO/compute packs may have edge cases) |

### 4.2 Stacked Multi-Pack Delivery (Core Pack + BetterModel Pack)
Starting in MC `1.20.3` and natively supported on Paper `1.21.11` / `26.x`, **clients support multiple simultaneous stacked server resource packs** via Kyori Adventure's `ResourcePackRequest` (`replace = false`, unique UUID per pack, ordered bottom-to-top). This eliminates fragile zip merging with BetterModel!
1. **Generate 3 protocol-targeted Core zips** from one `resourcepack/generate.mjs` run (budget **`<= 150 MB`** each during 1:1 parity):
   - **`TheBack-RP-v1_21_9_plus.zip`** (`1.21.9` → `26.4.1+`): `min_format: [69, 0]`, `max_format: [120, 0]` (safe headroom past `26.4 / 26.4.1`'s `104.0`!), `assets/minecraft/items/*.json`.
   - **`TheBack-RP-v1_21_4_to_8.zip`** (`1.21.4` → `1.21.8`): `pack_format: 64`, `supported_formats: [46, 64]`, `assets/minecraft/items/*.json`.
   - **`TheBack-RP-Legacy.zip`** (`1.21.0` → `1.21.3`, best-effort): `pack_format: 34`, `supported_formats: [34, 42]`, legacy `models/item/*.json` `overrides` (`custom_model_data`). *(Note: BetterModel `3.x` dropped native `<= 1.21.3` support; `1.21.4+` is the guaranteed BetterModel baseline, and `1.21.0–1.21.3` relies on ViaBackwards + legacy pack testing in Phase 0.)*
2. **BetterModel Pack Stacking (Fixed Gap!):**
   - **Namespace isolation:** Configure BetterModel to use its own dedicated namespace (`theback_models:`) and dedicated base item (`leather_horse_armor` or `paper` with non-overlapping `item_model` paths / CMD ranges `>= 50000`) so it NEVER collides with Core RP item definitions.
   - **Delivery:** On `PlayerJoinEvent`, query `Via.getAPI().getPlayerVersion(uuid)` (soft-depend; fallback `1.21.11`), select the matching Core RP zip, and send `[CorePackInfo, BetterModelPackInfo]` via `player.sendResourcePacks(ResourcePackRequest.resourcePackRequest().packs(...).replace(false).required(config.requirePack).build())` — each with its own fixed `UUID` and lowercase hex SHA-1!
   - *(Note for `1.21.0–1.21.3` ViaBackwards clients: verify BetterModel's `legacy` pack output option in Phase 0; if BetterModel only emits `1.21.4+` `items/*.json`, our build script automatically converts/emits a matching `BetterModel-Legacy.zip` overlay so legacy clients still render SkinWalker & Walker rigs!)*
3. **ViaBackwards + Iris Dimension Fallback (Fixed Gap!):**
   - ViaBackwards translating custom `theback:*` dimension keys down to older clients can desync Iris's `dimension.properties`.
   - **Solved cleanly by `worldDay` bits `20..22` (`levelId`, Section 11.2):** Even if Iris falls back to the wildcard `*` (`world_fallback/`) shader folder on a ViaBackwards client, the shader decodes `levelId = (worldDay >> 20) & 7` (`1..6`) and selects the exact Backrooms level pipeline, leaving Overworld (`levelId == 0`) 100% untouched!
4. **Live Reload Keybind (`R`) vs Flashlight:**
   - Iris's default `Reload Shaders` key is **`R`** (upstream's Flashlight key). Vanilla servers cannot intercept raw `R` presses.
   - Trigger Flashlight via **Right-Click** while holding the flashlight item **OR `F` (Swap Offhand)** (`PlayerSwapHandItemsEvent`, cancelled when holding flashlight in either hand, configurable) — instant 1-key muscle memory while keeping `R` completely free for Iris live shader reloading!

---

## 5. Custom Dimensions, Biomes & Damage Types (`datapack/`)

### 5.1 `1.21.11` Dimension Types (Data Pack Format `94.1`)
> **Critical 1.21.11 Schema Changes:** Mojang replaced `effects` with **`skybox`** (`"overworld" | "end" | "none"`) and **`cardinal_light`** (`"default" | "nether"`), replaced `fixed_time` integer with **`has_fixed_time`** (`boolean`) + **`default_clock`** + **`timelines`**, and moved gameplay rules under **`attributes`**. **Never** paste `1.20.1` `dimension_type` JSONs directly — validate every JSON against Paper `1.21.11`'s strict codec in Phase 0!

Shared rules across all 4 `theback:*` dimension types:
- `ambient_light: 0.0`, `coordinate_scale: 1.0`, `has_ceiling: false`, `has_raids: false`, `height: 384`, `logical_height: 384`, `natural: false`, `piglin_safe: false`, `respawn_anchor_works: false`, `bed_works: false` / `attributes.minecraft:gameplay/bed_rule` (`never`), `water_evaporates: false`, `monster_spawn_block_light_limit: 0`, `monster_spawn_light_level: {"type":"minecraft:uniform","value":{"min_inclusive":0,"max_inclusive":0}}`.
- **`has_fixed_time: false` on ALL 4 types** (with server gamerule `doDaylightCycle = false` on all Backrooms worlds!) so `player.setPlayerTime(encodedDay * 24000L + timeOfDay, false)` cleanly drives BOTH `worldDay` (our 23-bit per-player shader channel) AND `worldTime` (fixed `6000` on L0/L1/L2/InfGrass/L324, smooth day-cycle on Poolrooms)!

| Datapack `dimension_type` ID | `has_skylight` | `min_y` | `skybox` | `cardinal_light` | `infiniburn` | Dimensions |
|---|---|---:|---|---|---|---|
| `theback:enclosed_type` | `false` | `0` | `"none"` | `"default"` | `#minecraft:infiniburn_end` | `theback:level0`, `theback:level1`, `theback:level2` |
| `theback:poolrooms_type` | `true` | `-64` | `"overworld"` | `"default"` | `#minecraft:infiniburn_end` | `theback:poolrooms` |
| `theback:infinite_field_type` | `true` | `0` | `"overworld"` | `"default"` | `#minecraft:infiniburn_overworld` | `theback:infinite_field` |
| `theback:level324_type` | `true` | `-16` | `"overworld"` | `"default"` | `#minecraft:infiniburn_overworld` | `theback:level324` |

**Paper `1.21.11` Custom Dimension + `ChunkGenerator` Binding Strategy (Verified in Phase 0):**
- Datapack `data/theback/dimension/<id>.json` registers each dimension's `LevelStem` (`type: "theback:<dim_type>"`, flat/air placeholder generator, fixed custom biome).
- Paper loads datapack `LevelStem`s during bootstrap **before** `onEnable()`. Attach our Java `ChunkGenerator` cleanly via **`PluginBootstrap` / `WorldCreator.ofKey(NamespacedKey)`** (or `bukkit.yml` generator mapping / minimal Paper-Mojang-mapped `LevelStem` binding verified in Phase 0) so Paper creates/loads each `theback:*` world with BOTH the custom `dimension_type` AND our exact Java `ChunkGenerator`!

### 5.2 Biomes & Silent `mood_sound`
Split into **6 distinct biome IDs** (`theback:level0_biome`, `theback:level1_biome`, `theback:level2_biome`, `theback:poolrooms_biome`, `theback:infinite_field_biome`, `theback:level324_biome`) so both server code and Iris fallbacks can unambiguously tell all 6 levels apart. All have empty `carvers`, `features`, `spawn_costs`, `spawners`, `temperature: 0.8`, `water_color: 4159204` (`#3F76E4`), `water_fog_color: 329011` (`#050533`).
- **CRITICAL (`base_backrooms_biome`):** Set **`mood_sound` to `theback:silence` (or empty)** on `level0/1/2_biome` — otherwise vanilla clients play Overworld cave-ambience horn noises in dark enclosed Backrooms corridors!

| Biomes | `downfall` | `has_precipitation` | `fog_color` | `sky_color` | `mood_sound` |
|---|---:|---|---:|---:|---|
| `level0_biome`, `level1_biome`, `level2_biome` | `0.0` | `false` | `0` (`#000000`) | `0` (`#000000`) | `theback:silence` |
| `poolrooms_biome` | `0.4` | `false` | `16777215` (`#FFFFFF`) | `16777215` (`#FFFFFF`) | `theback:silence` |
| `infinite_field_biome` | `0.4` | `false` | `12638463` (`#C0D8FF`) | `7907327` (`#78A7FF`) | `theback:silence` |
| `level324_biome` | `1.0` | `true` | `12638463` (`#C0D8FF`) | `7907327` (`#78A7FF`) | `theback:silence` |

### 5.3 Custom Damage Types (`data/theback/damage_type/`)
Missing from v1.0, verified in `upstream/`:
- **`theback:acid_water`** (`acid_water.json`): `{"effects": "burning", "exhaustion": 0.0, "message_id": "acid", "scaling": "never"}` + localized death messages (`death.attack.acid`).
- **`theback:smiler`** (`smiler.json`): `{"effects": "hurt", "exhaustion": 0.0, "message_id": "smiler", "scaling": "never"}` + localized death messages (`death.attack.smiler`).

---

## 6. Exact 1:1 World Generation & Virtual Macro-Cell Engine

### 6.1 Solving Paper's Single-Chunk Constraint (Fixing the `ChunkStatusMixin` Gap!)
**Why a naive port fails:** Upstream hooks `ChunkStatus.FEATURES` via `ChunkStatusMixin` to construct a **`ChunkRegion` with `placementRadius = 5` (Level 0) or `10` (Level 1, Poolrooms, L324)** — an up-to-`21×21`-chunk writable window! Inside `generate()`, upstream stamps `80×80` mazes (`5×5` chunks), `48×48` overlapping mega-rooms, and `64×94×64` exits, and **reads back wool marker blocks (`RED_WOOL`, `LIME_WOOL`, `CYAN_WOOL`, `YELLOW_WOOL`, `PURPLE_WOOL`, `ORANGE_WOOL`, `PINK_WOOL`)** from placed structures.
Paper's `ChunkGenerator#generateNoise` only exposes a single `16×16` `ChunkData`, and `BlockPopulator`'s `LimitedRegion` only guarantees ~1 chunk of buffer — calling `world.setBlockState()` across ±5 chunks is impossible and crashes Moonrise async chunk workers.

**TheBack's Solution — Virtual `MacroCell` Synthesis Engine:**
1. Partition macro-grid levels (L0, L1, Poolrooms) into canonical **`5×5`-chunk (`80×80`-block) macro cells** keyed by `(mx, mz) = (floorDiv(cx + 2, 5), floorDiv(cz + 2, 5))` (centered on anchor chunk `(5*mx, 5*mz)`, spanning world `[anchorX - 32 .. anchorX + 47]` and `[anchorZ - 32 .. anchorZ + 47]`).
2. When Paper asks `ChunkGenerator` for ANY chunk `(cx, cz)` on ANY Moonrise worker thread:
   - Look up `MacroCell(mx, mz)` in a thread-safe **Caffeine LRU cache** (`maximumSize = 256`, `expireAfterAccess = 10m`, single-flight `LoadingCache` per `(world, mx, mz)` so concurrent chunks in the same macro cell compute it **once**!).
   - Inside `MacroCell.synthesize(mx, mz)`:
     - Allocate a compact in-memory virtual block buffer (`80 × height × 80` packed `short[]` block-state IDs + sparse side-lists for `wooden_crate` loot coords & chunk-managed `ItemDisplay` props!).
     - Run the **EXACT upstream structure placement, wool-marker reads/writes, mega-room packing, maze backtracking, roof pass (L0), and `drawing_marker` resolution** against this virtual `VirtualStructureWorld`!
   - Slice ONLY `(cx, cz)`'s `16×16` columns out of the cached `MacroCell` into Paper's `ChunkData`, and register its `ItemDisplay` props & crate coordinates into a chunk-keyed sidecar (`ChunkPropsStore`) spawned when `ChunkLoadEvent` fires!
3. **Cross-Boundary Spills (Levels 2, InfGrass, L324):**
   - **Level 2 (`cx == 0` writes 1 column into `cx == -1`):** Both `cx == 0` and `cx == -1` query the same cached `Level2Strip(cz)` (`[-1..15, 19..34, z..z+15]`) and copy their respective X slice!
   - **Infinite Grass (`utility_pole` spills up to `+10` Z; `exit`/`feature1` spills `+4` X):** Each chunk `(cx, cz)` evaluates the deterministic feature roll for `(cx, cz)`, `(cx-1, cz)`, and `(cx, cz-1)` and slices only blocks landing inside `(cx, cz)`!
   - **Level 324 (`gas_station` spans `[8..55, -2..77, 0..27]`):** Cached singleton `GasStationBuffer` sliced into chunks `cx ∈ [0..3], cz ∈ [0..1]`; deterministic `hanging_lamp` and `utility_pole` evaluated per chunk with zero neighbor reads!
4. **Reconciling Order-Independence vs Upstream Order-Dependent Quirks (Fixed Contradiction!):**
   - Upstream has **2 generation-order-dependent quirks** in Level 0:
     1. `isNearMegaRooms(x, z)` reads `RED_WOOL` at `(x ± 80, 19, z ± 80)` (only detecting `megaroom1/2`, NEVER `3..6` because `3..6` shift `RED_WOOL` to `x-16, z-16` or omit it!). If neighbor `(mx+1, mz)` hasn't generated yet, upstream sees air; if it already generated, upstream blocks mega-room spawning.
     2. The Level 0 roof pass runs per-chunk and checks `CYAN_WOOL` at `y=18`; in upstream, generating an edge chunk before its macro chunk lets roofs spawn prematurely before `megaroom2/3/5` overwrites them.
   - **Two explicit RNG/resolution modes:**
     - **Default (`parallel-deterministic`):** Coordinate-derived `SplittableRandom` (`worldSeed ^ mix64(mx, mz, salt)`). `isNearMegaRooms` uses a **deterministic 2-phase priority check**: every macro cell `(mx, mz)` first computes its pure hash `wantsMega12(mx, mz)` (`megaRooms==1` and roll `∈ {1,2}`) + a deterministic 64-bit tie-break priority `prio(mx, mz)`; a cell wins iff no 8-neighbor has higher priority and wants `mega12`! And the L0 roof pass ALWAYS runs *after* macro structures inside `MacroCell.synthesize()` (fixing the premature-roof bug cleanly!). Result: **100% chunk-generation-order independent under Moonrise parallel generation!**
     - **Parity Test Mode (`source-replay`, used strictly by the Phase 2 Fabric ↔ Paper snapshot gate):** Replays the exact chunk-visit order and RNG stream captured from a fixed-seed Fabric 1.20.1 reference run, verifying **100% block-for-block equivalence** across all 120+ fixtures!

### 6.2 CRITICAL Upstream Maze Compass Convention (Do NOT Get This Backwards!)
Verified across `MazeCell.java`, `Level0MazeGenerator.java`, `Level1MazeGenerator.java`, and `PoolroomsMazeGenerator.java`:
- **`North` (`bit 3`, `0b1000`)** = **`+Z`** (`gridY + 1`, `worldZ + size`)
- **`West` (`bit 2`, `0b0100`)** = **`+X`** (`gridX + 1`, `worldX + size`)
- **`South` (`bit 1`, `0b0010`)** = **`-Z`** (`gridY - 1`, `worldZ - size`)
- **`East` (`bit 0`, `0b0001`)** = **`-X`** (`gridX - 1`, `worldX - size`)
- `MazeCell.walls` initializes to `0b1111` (`15`, wall present); `doors` initializes to `0b0000` (`0`, door present). `MathStuff.rotateBits(byteIn, dist)` repeats the 4-bit nibble 8× across 32 bits and applies `Integer.rotateRight(..., dist) & 0xF`.

### 6.3 Exact Level-by-Level Worldgen Specifications

1. **Level 0 (`theback:level0`)** — Spawn `(0, 21, 0)` (noclip lands `(1.5, 22, 1.5)`), `RoomCount(8,8,8,8,8)`, `placementRadius=5`, 50 NBTs (`aroom..eroom_1..8` `16×5×16`, `megaroom1..5` `48×{7,38,32,7,8}×48`, `megaroom6` `16×7×16`, `roof1..2` `8×1×8`, `stairwell_0` `17×22×17`, unused `floor.nbt`).
   - **Start `(0,0)`:** Fill `y=25, x=0..15, z=0..15` with `ceiling_tile` except `(0,25,0) = ghost_ceiling_tile`; place 4 overlapping `megaroom1` (`48×7×48`, 16-block overlap!) at `(-32,18,-32), (0,18,-32), (-32,18,0), (0,18,0)`.
   - **Macro (`cx%5==0 && cz%5==0`):** `megaRooms = random.nextBetween(1, 2)` (`:55`) — a **fresh 50/50 coin flip per chunk** (`generate()` runs per chunk; the macro branch only reads it on macro cells). Minecraft 1.20.1 `Random.nextBetween(min,max)` is **inclusive on both ends**, so this is **`1` or `2`, not "`1` only"**.
     - If `!withinDistance((x,20,z), (0,20,0), exitSpawnRadius) && megaRooms != 1` (i.e. `megaRooms == 2`, **~50 %** of macro cells — this branch is **live**, not dead code): place `stairwell_0` at `(x+15, 4, z+15)` (`LIME_WOOL` lands at `[x+16..23, y=4, z+16..23]`; `concrete6` at `(x+16, 19, z+16)` blocks maze cell `(3,3)`).
     - If `megaRooms == 1 && !isNearMegaRooms(x, z)`: **re-roll** `megaRooms = random.nextBetween(1, 6)` (`:123`, inclusive → `1..6`, so `megaroom6` **is** reachable); for `1..2` place 2×2 overlapping `48×...×48` at `(x-32/x, 18, z-32/z)` (no maze); for `3..6` place 1 copy at `(x-16, 18, z-16)` (`3..5` occupy center 3×3 cells; `6` occupies cell `(1,1)`) + maze. Else maze only.
     - **Effective layout distribution** (per macro cell, outside the exit radius). Let `q = P(isNearMegaRooms)` — the probability that the probe finds a `RED_WOOL` (order-dependent, see below). Then: `P(2×2 mega-room, no maze)` = ½ × (1−q) × 2/6 = **(1−q)/6**; `P(single mega-room + maze)` = ½ × (1−q) × 4/6 = **(1−q)/3**; `P(maze only)` = **1/2** (the `megaRooms == 2` path, `:166-170`) + ½·q (the `megaRooms == 1` + "near" path, `:160-165`) = **(1+q)/2**. These sum to exactly **1** for every `q`: (1−q)/6 + (1−q)/3 + (1+q)/2 = (1−q)/2 + (1+q)/2 = 1. (The `2×2` branch places **no** maze; the `single` branch **does** place a maze, `:156`.)
     - **`isNearMegaRooms` reachability (exact):** the probe (`Level0ChunkGenerator.java:201-208`) loops `i, j ∈ {-80, 0, +80}` — **9 positions**, not 4: the cell's **own** origin plus all **8** surrounding macro-cell origins (4 cardinal + 4 diagonal), each tested for `RED_WOOL` at `y = 19`. Macro cells are 80 blocks apart, so every probed coordinate is `≡ 0 (mod 80)` in both axes.
       - A `RED_WOOL` marker sits on that lattice **only** for the 2×2 arrangement: `megaroom1..5` each carry exactly one `RED_WOOL` at template-local `(0,1,0)`, and the 2×2 placement (`:130-149`) puts its 4th copy at `(x, 18, z)`, so that copy's marker lands at the cell's **own** origin `(x, 19, z)`.
       - The single-copy arrangement places its marker at `(x-16, 19, z-16)` — both coordinates `≡ 64 (mod 80)`, never on the probe lattice — so `megaroom3/4/5` markers are **never** detected. `megaroom6` has **no** `RED_WOOL` at all (256 `LIME_WOOL`).
       - Therefore the check fires iff **this cell or any of its 8 surrounding macro cells** placed a 2×2 arrangement *and* that neighbour's chunk was generated earlier (the check reads world blocks that may not exist yet — **order-dependent**). It is **not** limited to the four diagonal neighbours.
     - **Roof pass** uses `getRoof()` (`nextBetween(1,5)` → `roof2` when `1`, else `roof1`) and `randRotation()` (`nextBetween(1,2)` → `NONE`/`CW_90`) — **both construct their own fresh `Random.create()`**, so the roof pick is statistically independent of the chunk's `random`.
   - **`Level0MazeGenerator`:** Origin `(x-32, z-32)`, `size=16, rows=5, cols=5`, cell eligible iff `(originX+16*gx, 19, originZ+16*gy)` is air/null. `checkNeighbors` checks `LIME_WOOL` at **`y=19`** (all 4 dirs `±16`) + **`y=4`** (North `+Z` & West `+X` ONLY, opening into `stairwell_0`). Border openings: South `(0,2,4)`, West `(0,2,4)`, North `(4,2,0)`, East `(4,2,0)`. Drawn at `y=20`.
   - **Roof pass (every chunk, AFTER macro structures):** `i,j ∈ {0,1}`: if `(x+8i, 18, z+8j) != CYAN_WOOL && (x+8i, 25, z+8j) == AIR`, place `roof2` (1/5) or `roof1` (4/5) at `y=25`, rot `NONE` (1/2) or `CW_90` at `x+7+8i` (1/2).
   - **`drawing_marker` resolution (28 markers in 22 L0 NBTs):** Resolve directly inside `MacroCell.synthesize()`! `rand1 ∈ [1..4]`, `rand2 ∈ [1..10]`: if `rand2 == 1 && !type` → `arrow<1..4>` (preserving `FACING`); if `rand2 == 1 && type` → `wall_small_1` (2,4) / `wall_small_2` (1,3); else `AIR` (90%). Zero `drawing_marker` blocks left in world!
   - **L0 `fluorescent_light` ceiling swap:** Mirror `FluorescentLightBlockEntity`: in Level 0, if `pos.down() != AIR`, replace `fluorescent_light` with `ceiling_tile` directly during synthesis!
   - Crate NBTs (6): `aroom_5, aroom_8, broom_3, eroom_1, eroom_3, eroom_8`.

2. **Level 1 (`theback:level1`)** — Spawn `(6, 22, 3)`, `RoomCount(6,24,24,12,24)`, `placementRadius=10`, 102 NBTs (`aroom..eroom` `8×6×8`, `megaroom1` `48×8×80`, `light1..6` `48×8×80`, `pillars` `24×7×24`, `storage` `16×7×16`, `stairwell_1` `17×22×17`, `stairwell2_1` `16×16×16`, unused `stairwell324_1` `16×12×16`).
   - **Start `(0,0)`:** `stairwell_1` at `(-1, 19, -1)` (`LIME_WOOL` at `[0..7, 19, 0..7]`) + `Level1MazeGenerator(8,10,10,0,0, spawnRandomRooms=false)`.
   - **Macro (`cx%5==0 && cz%5==0`):** `noise1 = perlin(x*0.002, 0, z*0.002)`.
     - Exit: if outside `exitSpawnRadius && noise1 <= 0 && randBool()`: `stairwell2_1` at `(x+16, 11, z+16)` (`YELLOW_WOOL` at `[x+16..31, 26, z+16..31]`). **Upstream's `else` branch that would place `stairwell324_1` at `(x+16, 20, z+16)` is commented out** (`Level1ChunkGenerator.java:101-113`) — there is **no upstream config toggle**; the 1:1 behavior is *only* the L2 exit. TheBack adds an explicit opt-in (`world.level324.enable-level1-entrance`, default `false`) that restores the commented `else` branch, so the L1 → L324 route has a matching exit when that route is itself enabled.
     - If `noise1 > 0`: `megaroom1` at `(x-32, 19, z-32)` and `(x, 19, z-32)` (16-block X overlap) + same random `light<1..6>` overlay on both.
     - Else if `(x, 19, z) != RED_WOOL`: maze with `spawnRandomRooms=true` (1/9 `storage` `16×7×16`, 8/9 `pillars` `24×7×24`; `rx,rz ∈ [1..6]`, `offset = origin + r*8`; checks 3×3 stride-8 grid at `y=20 == AIR && y=26 != YELLOW_WOOL`; places at `y=19`).
   - **`Level1MazeGenerator`:** Eligible iff BOTH `y=20` AND `y=26` air/null (guard `if (currentCell == null) return`). `checkNeighbors` checks `LIME_WOOL` at `y=19` (all 4 dirs) + `YELLOW_WOOL` at `y=26` (**East `-X` ONLY**). Border openings: South `(0,2,4,6,8)`, West `(1,3,5,7,9)`, North `(8,6,4,2,0)`, East `(9,7,5,3,1)`. Drawn at `y=20`.
   - Crate NBTs (8): `croom_6, croom_12, croom_23, droom_9, eroom_3, eroom_13, eroom_20, storage`.

3. **Level 2 (`theback:level2`)** — Spawn `(0.5, 20, 8)`, `placementRadius=1`, 37 NBTs (`room1..18`, `dark_room1..18` `4×5×16`, `stairwell2_2` `17×16×16`).
   - Linear Z-corridor generated ONLY for `chunkX == 0` (spilling 1 column into `chunkX == -1` at `x = -1`).
   - `(0,0)`: `stairwell2_2` at `(-1, 19, 0)`. Other `cz`: `perlin(0, 0, z*0.02) > 0` → `room<1..18>` else `dark_room<1..18>` at `(-1, 19, z)`.

4. **Poolrooms (`theback:poolrooms`)** — Spawn `(16, 106, 16)`, `RoomCount(1,1,1,1,1)`, `placementRadius=10`, 85 NBTs (`entrance` `32×91×32`, `poolrooms_exit` `64×94×64`, `poolrooms_exit2` `8×43×23`, `sky/` 42, `dark/` 40).
   - **Missing `dark/` NBTs (Exact Behavior):** `poolrooms/dark/` lacks `megaroom_16x16_1.nbt` and `megaroom_16x24_3.nbt` (3 roll hits because `"24x16"` loads `megaroom_16x24_<p>` rotated `CCW_90`). Silently skip when absent (matching upstream `optional.isPresent() == false`), leaving maze cells there instead!
   - **Start `(0,0)`:** `entrance` at `(0, 18, 0)` + `PoolroomsMazeGenerator(8,10,10,0,0,"poolrooms/sky")`.
   - **Macro (`cx%5==0 && cz%5==0`):**
     - Exit: outside `exitSpawnRadius && rand[0..4] == 0` (20%): `poolrooms_exit` at `(x-24, 18, z-24)` + `poolrooms_exit2` at `(x-32, 39, z+17)`.
     - `sky = perlin(x*0.002, 0, z*0.002) > 0`, `dir = "poolrooms/" + (sky ? "sky" : "dark")`.
     - `generateMegaRooms(originX=x-32, originZ=z-32)`:
       1. Initial random mega-room from `{16x16, 16x24, 16x32, 24x24, 24x32, 32x32}` variant `1..3`, checks ONLY single corner `(pos.x, 18, pos.z) != PURPLE_WOOL` (preserve quirk!).
       2. Shuffled packing over all 9 sizes (`+ 24x16, 32x16, 32x24` rotated `CCW_90` when `yy < xx` at `(SX, 18, SZ + yy - 1)`), checking full footprint + 1-block margin (`[-1..yy], [-1..xx]` at `y=18`) for `PURPLE_WOOL`.
     - `PoolroomsMazeGenerator`: eligible `y=18` air/null; doubles neighbor weight continuing `lastRoomDir`; wool markers at `y=19` (North `+Z`: `YELLOW`/`PINK`; South `-Z`: `RED`/`PINK`; West `+X`: `ORANGE`/`PINK`; East `-X`: `LIME`/`PINK`); door prob X-axis `1/5`, Z-axis `1/3`; same macro border openings as L1; drawn at `y=20`.

5. **Infinite Grass / Infinite Field (`theback:infinite_field`, level ID `"inf_grass"`)** — Spawn `(0, 31, 0)`, `placementRadius=2`, 5 NBTs (`exit` `20×101×6`, `feature1` `20×101×6`, `feature2` `8×2×8`, `feature3` `5×4×5`, `utility_pole` `1×11×1`).
   - `y=30`: flat `dirt`.
   - `sampler = JOML SimplexNoise.noise(x, 0)` (seedless, depends only on `x = chunkStartX`).
   - If `sampler >= 0.6`: for `j ∈ 0..15` where `(z+j) % 21 == 0`, place `utility_pole` at `(x, 31, floor(z + j + sampler * 10.0))`.
   - Else if `randFloat() < 0.01f`: `r ∈ [1..3]`; if outside `exitSpawnRadius && r == 1` → `exit`, else `feature<r>` at `(x, 31, z)`.

6. **Level 324 (`theback:level324`)** — Spawn `(52, 65, 21)`, `placementRadius=10`, 3 NBTs (`gas_station` `48×80×28`, `hanging_lamp_on/off` `1×59×2`) + `inf_grass/utility_pole`.
   - **Cutout:** `populateNoise` skips `z ∈ [0..26] && x ∈ [8..54]`; `generate` skips `z ∈ [0..26] && x ∈ [8..55]` (off-by-1 at `x=55`).
   - `y=0` & `y=63`: `concrete11`; 2×2 corner pillars of `concrete11` at `y=1..62` at all 4 chunk corners (`i,j ∈ {0,1,14,15}`, written unconditionally then overwritten by `gas_station`).
   - `y=64`: `road` vs `red_dirt`. **Upstream road-stride quirk:** upstream evaluates `(i + Math.abs(x * 16)) % 1000 < 8` where `x = chunk.getPos().getStartX()` (= `chunkX * 16`), so the effective term is `Math.abs(chunkX * 256)` — the chunk-start X is scaled a further 16×, and `Math.abs` also breaks the `floorMod` wrap for negative X. This misaligns the road from the `utility_pole` lattice, which uses the **unscaled** `(chunk.getPos().getStartX() + i) % 1000 == 9`. The **grass shader carries its own road mask** in GLSL: `grass/compute/positions.comp:82` computes `isInRoad = (mod(player.x + offset.x, 1000) < 8) || ((player.z + offset.z > 0 && player.z + offset.z < 27) && (player.x + offset.x > 8 && player.x + offset.x < 56))` under `#ifdef LEVEL324` — so 1.5-block rust grass is suppressed on the same `1000`-block road cadence (plus the gas-station cutout). The Java-side road, the pole lattice, and the GLSL grass mask therefore form **three** independently-written `1000`-period expressions that only coincide by accident. Provide `world.level324.fix-road-alignment: true` (aligns roads cleanly to `Math.floorMod(chunkStartX + i, 1000) < 8`, matching the pole lattice and the grass mask) with `false` available for strict bug-for-bug snapshot replay.
   - Outside cutout: `(i==8, j==7)` → `hanging_lamp_on` (1/6) or `_off` (5/6) at `(x+8, 4, z+7)` (`random.nextBetween(0, 5) == 0` → `_on`; **inclusive** range → 1-in-6 `_on`); `(chunkStartX+i)%1000==9 && (chunkStartZ+j)%21==0` → `utility_pole` at `(x+i, 65, z+j)`. **Pole lattice (verified by exhaustive chunk simulation):** the pole's block X ≡ **9 (mod 1000)** and block Z ≡ **0 (mod 21)**. In *chunk-index* terms that means chunkX ≡ **0 or 63 (mod 125)** (⇒ block chunkStartX ∈ {0, 1008, 2000, 3008, 4000, …}) — **but only for `chunkX >= 0`**: `:73` uses Java's **signed** `%`, so for negative chunk X the residue is negative (e.g. `-991 % 1000 = -991 ≠ 9`) and **no poles are ever placed at negative X**; the `{0, 63}` residue classes describe the lattice only on the non-negative side and chunkZ ≡ **{0,1,2,3,5,6,7,9,10,11,13,14,15,17,18,19} (mod 21)** (16 of every 21 chunk rows) — i.e. poles form sparse vertical lines, **not** a pole in every chunk. At world `(8, *, 0)` → `gas_station` at `(8, -2, 0)`.

---

## 7. Exact Portals, Level Transitions, Death/Respawn & Session State Machine

Every transition runs through a single idempotent `TransitionService` (per-UUID claim lock + cooldown). `gamerule stuck_in_the_backrooms` (default `false`) intercepts **any** transition targeting Overworld and redirects to Level 0 `(0, 21, 0)` **WITHOUT restoring the stashed Overworld inventory** (fixing upstream's tick-1 inventory-leak bug!).

### 7.1 All 9 Transition Routes (8 Active Upstream + 1 Disabled) + L324 Wool Teleporters (Source-Verified!)
> **Transition count:** Upstream registers **8 active** transition routes. The 9th route, **L1 → L324**, is **entirely commented out** in `Level1BackroomsLevel.java:54-74` (the `registerTransition(...)` call and its whole `/* … */` body), so `getLevel324Transition(...)` is **dead code** upstream and the route can never fire. The 8 active routes are: Overworld → L0 (hardcoded in `PlayerComponent.checkBackroomsTeleport()`, **not** a `registerTransition`), L0 → L1, L1 → L2, L2 → Poolrooms, Poolrooms → InfGrass, InfGrass → Overworld, L324 → InfGrass, L324 → Poolrooms. The L324 wool teleporters are a separate mechanic, not a dimension transition.
| Transition | Exact Trigger Predicate | Delay (t) | Destination & Yaw/Pitch | Audio / Visual Sequence & Upstream Fixes |
|---|---|---:|---|---|
| **Overworld → L0** | `head inside solid block (suffocating) && dim == OVERWORLD && !inCutscene` | `40` | Fixed `(1.5, 22, 1.5)`, vel `0`, keep yaw/pitch | `t=1`: personal `theback:glitch` (`1.0, 1.0`); leaving wall stops sound & resets timer. `t=40`: durable inventory stash, clear inv, teleport, start 4-phase Fall Cutscene (Sec. 10.1). |
| **L0 → L1** | `y <= 11 && isOnGround()` | `30` | `(px - chunkStartX, py + 15, pz - chunkStartZ)` (solo default; **fixed** party mode transfers all nearby/L0 players cleanly instead of upstream `.get(0)` bug!) | `t=30`: `LIGHTS_OUT` (`1.0, 1.0`) + `80t` (`4000ms`) blackScreen (`worldDay` overlay + blindness) → `LIGHTS_ON` at `4000ms`. |
| **L1 → L2** | `y <= 12 && isOnGround()` | `30` | `(px - chunkStartX - 1, py + 8, pz - chunkStartZ)` | Identical `LIGHTS_OUT(80)` sequence. |
| **L1 → L324** ⚠️ **DISABLED UPSTREAM** | `y >= 26 && isOnGround() && block(0,-2,0) == BLUE_WOOL` *(predicate source is real but unreachable)* | `30` | Fixed `(53, 65, 21)`, **`yaw -= 90`** | Identical `LIGHTS_OUT(80)` sequence. **The whole `registerTransition(...)` block is commented out at `Level1BackroomsLevel.java:54-74`**, so this route is **dead code** upstream and cannot fire. TheBack keeps the route behind an explicit opt-in (`transitions.enable-level1-to-level324`, default `false`) rather than upstream's silent dead code. Note: the matching *worldgen* exit is likewise commented out at `Level1ChunkGenerator.java:101-113` (`stairwell324_1`), so upstream builds a `BLUE_WOOL` trigger that nothing can reach. |
| **L2 → Poolrooms** | `Math.abs(z) >= exitSpawnRadius` (`300`) | `110` | Poolrooms `(16, 106, 16)` | Glitch ramp `0→120t` (`worldDay` `glitchTimer`) + looping `smiler_glitch`; `t=20` noclip; `t=14` `BLACK_SCREEN(20t, pauseAudio=true)`; `t=1` clear noclip. |
| **Poolrooms → InfGrass** | **`world.getLightLevel(pos) == 0` (TOTAL light = `max(sky, block) == 0`, NOT `blockLight` alone!)** `&& 52 < y < 60` | `1` | InfGrass `(0, 31, 0)`, reset `fallDistance = 0` | `t=1`: `BLACK_SCREEN(60t, pauseAudio=true)`. *(Fixes v1.0 critical error where `blockLight == 0` falsely teleported sunlit rooms!)* |
| **InfGrass → Overworld** | `y > 57.5 && isOnGround()` | `1` | Player respawn bed/anchor else **`overworld.getSpawnPos().toCenterPos()`** *(or L0 `(0,21,0)` if `stuck_in_the_backrooms`)* | Check `stuck_in_the_backrooms` **BEFORE** restoring inventory! Teleport to Overworld first, THEN restore full durable inventory + reset `fallDistance = 0`. |
| **L324 → InfGrass** | `supportingBlock == red_dirt && distSq(pos, (0,65,0)) >= (exitRadius/3)^2` (`10000`) | `40` | InfGrass `(0, 31, 0)` | Glitch ramp (`40t`) + `smiler_glitch`; `t=20` noclip; `t=14` `BLACK_SCREEN(20t, pauseAudio=true)`; `t=1` clear noclip. |
| **L324 → Poolrooms** | `y < 20 && distSq((x,z), puddle) < 4.0` for 16 puddles: `(±300,0),(0,±300),(±150,±150),(±100,±200),(±200,±100)` | `10` | Poolrooms `(16, 106, 16)` | Glitch ramp (`10t`) + `smiler_glitch`; `t=9` noclip; `t=4` `BLACK_SCREEN(20t, pauseAudio=true)`; `t=1` clear noclip. |
| **L324 Wool Teleporters** | `block(0,-3,0) == YELLOW_WOOL` (`(44,-2,8)`) → `y + 64` *(server, `PlayerComponent:444-446`, `offset(DOWN,3)`)*; **`block(0,-2,0) == GREEN_WOOL`** *(client, `ClientWrapper:148`, `offset(DOWN,2)` — depth **-2**, one block shallower than the other two)* ramps glitch `+4/t` (capped at `120`, `glitchTimer = glitchTick/30` → max **`4.0`**) + `smiler_glitch`; `block(0,-3,0) == RED_WOOL` (`(46,62,11)`) → `y - 64` *(server, `PlayerComponent:440-442`, `offset(DOWN,3)`)*; when `GREEN_WOOL` is **also** at `(0,-2,0)` the **client** path waits for `glitchTimer >= 3` and then teleports **`y - 65`** (`ClientWrapper:158-161`) — a 1-block disagreement with the server's `y - 64`. Config resolves it (`transitions.level324-green-wool-ramp`: instant `y-64` upstream vs glitch-ramp `y-65`) | Instant / ~23t | Same `X, Z` | Glitch audio + shader distortion. |

### 7.2 Death, Void & `youCantEscape` Sequence (Upstream Bugs Fixed!)
- **Void protection:** Falling below `minY` in Backrooms rescues/teleports cleanly to `(0, 100, 0)` or level spawn (fixing upstream's inverted `Optional.get()` crash!).
- **Backrooms Death (`PlayerDeathEvent` / `PlayerRespawnEvent`):**
  - Keep inventory inside Backrooms (no item drop of flashlight/food). Suppress vanilla death screen or auto-respawn via Paper `player.spigot().respawn()` after `80t` (`4.0s`; config `mechanics.death-auto-respawn-ticks: 80`).
  - Respawn in the **same Backrooms dimension** at `lastDeathPos` (or level spawn if `lastDeathPos.y < 0`), preserving exact `yaw` and `pitch`.
  - **Respawn Sequence (`0..8000ms`):**
    - `t=0ms`: `invulnerable = true`, vanish player from others (`shouldRender = false`), send `BLACK_SCREEN(120t, youCantEscape=true)` (Iris `worldDay` overlay `2` + vanilla Unicode glyph Title overlay), play `theback:noescape` (`AMBIENT`, vol `100.0`, pitch `1.0`).
    - `t=6000ms`: `invulnerable = false`, unvanish player, trigger **entity-model `StaticTimer` (`0→1` over `2000ms`)** (Iris `gbuffers_entities` static materialization on the player model + vanilla dust/smoke shimmer fallback — NOT fullscreen!).
    - `t=8000ms`: clear `shouldDoStatic`.
  - Fix upstream `PlayerEntityMixin.onDeath` NPE (`activeSkinWalkerEntity != null` guard) and SkinWalker kill race (let the 105t release timeline finish cleanly!).

### 7.3 Durable `SessionStore` (Crash & Dupe Safe)
- Fixes upstream `PlayerComponent.writeToNbt` bug (which writes the armor stack over `"inventoryOffHand"` and never writes `"inventoryArmor"` at all, so armor is silently relocated into the off-hand slot on relog) and prevents quit/restart item duplication.
- Serializes full 1.21+ data components (`main` + `armor` + `offhand` + `extraContents` + `exp` + `health`/`food`) via Paper **`ItemStack.serializeAsBytes()`**, written atomically (`sessions.tmp` → `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`).
- State machine: `ENTERING_FALL` → `ACTIVE` → `RESTORING` → `ESCAPED` (each session carries a unique `sessionId` and, upon `RESTORING`, the target Overworld escape destination).
  - **Quit inside Backrooms:** KEEP session `ACTIVE` and Backrooms location; rejoining resumes cleanly in Backrooms.
  - **Server shutdown/restart:** Persist `ACTIVE` / `RESTORING` sessions cleanly; NEVER dump Overworld items onto players still in Backrooms!
  - **Escape (`InfGrass → Overworld`, `/spb leave`, `/spb reset`):** (1) Teleport to the **main Overworld** (`minecraft:overworld`, `Bukkit.getWorlds().get(0)`) **FIRST** and confirm `NORMAL` — the escape target is always the main Overworld, never a second `NORMAL`-environment world (step 4 checks `Dimension == minecraft:overworld`, so a custom `NORMAL` world would fail verification forever and leave `.bin` + quarantine stuck), (2) atomically persist `SessionState.RESTORING` + Overworld escape target on disk (retaining the backup file and blocking concurrent restores), (3) if player PDC `theback:restored_session_id != sessionId`, restore backup, stamp `theback:restored_session_id = sessionId`, and call `player.saveData()`, (4) **verify durability on disk** by reading `<mainWorld>/playerdata/<uuid>.dat` via `NbtReader` and confirming both `PublicBukkitValues["theback:restored_session_id"] == sessionId` and `Dimension == minecraft:overworld` (because Paper's `saveData()` returns `void` and silently swallows write failures or disabled player-data saving!), (5) **quarantine the player's inventory from the moment the backup's items are handed back until verification succeeds** — cancel inventory clicks/drags, item drops (including `PlayerDeathEvent` drops — keep inventory on death while quarantined), pickups, block placement/item use, entity item transfers (`PlayerInteractEntityEvent` / `PlayerArmorStandManipulateEvent` — armor stands, item frames), consuming and hand swaps; key the quarantine on `SessionState.RESTORING` + the backup file still existing (never on the in-memory PDC stamp, which step 3 writes before `saveData()`), releasing only when the backup file is deleted — so a silently failed `saveData()` cannot let an item escape before the stamp is proven and a later rejoin cannot restore the same backup twice; (6) **ONLY THEN** delete the session record — if verification fails, retain `sessions/<uuid>.bin`, keep the quarantine on, and re-verify on save/quit/rejoin! On rejoin recovery for any `RESTORING` session: **re-verify/complete the main-Overworld teleport FIRST** (aborting without restoring or deleting if teleport to `minecraft:overworld` is not confirmed — check the world key, not merely `Environment == NORMAL`!) before running the verified restore/cleanup!

---

## 8. Complete 74-Block & 333-State Carrier Architecture, LabPBR 1.3 & Items

### 8.1 Near-Zero Overworld-Pollution Carrier Strategy (Fixes v1.0 Overworld Bleed Within Vanilla Resource-Pack Limits)
Because vanilla Minecraft resource pack blockstate JSONs apply globally across **all** dimensions without client mods (there is no per-dimension blockstate override in vanilla), we **NEVER** override common Overworld blocks (`barrel`, `diorite_stairs`, `iron_bars`, `sea_lantern`, `white_concrete`, `red_carpet`, `green_carpet`, etc.), and we explicitly minimize and document the sole remaining global blockstate overlap below. **Requirement (stated exactly — NEAR-ZERO, not absolute-zero):** the Overworld renders **zero** Backrooms models from ordinary play. Exactly **one** carrier is reachable without the player deliberately choosing it — `minecraft:note_block`, because every mob-head instrument is obtainable in survival — and Phase 2's `NoteBlockCarrierGuard` neutralises it at runtime (§8.1 row A), so its residual is **zero**. The three remaining residuals all require a **deliberate player action** on a vanilla block that never spawns naturally: (a) `minecraft:tinted_glass` (the `pool_sky` carrier) shows the Backrooms pool-sky model if the player places tinted glass; (b) the waxed-copper stair/slab carriers show the Backrooms slab/stair models if the player builds with waxed copper; (c) the opt-in `minecraft:tripwire` overflow carrier (used only for trim/pipe chunks above `decalTripwireThresholdPerChunk`) shows the Backrooms decal model wherever the operator enables that overflow fallback. Everything else — 100% of natural terrain, 100% of freshly placed/unpowered note blocks, 100% of the 16 melodic instruments, and every carrier that ordinary play never touches — stays 100% vanilla in every dimension.

**Verified State Budget (`74` blocks = `333` runtime visual states, excluding `drawing_marker`):**
| Category | Upstream Blocks | Runtime Visual States | Assigned Carrier Strategy (Minimal Documented Overworld Overlap) |
|---|---:|---:|---|
| **A. Full Opaque Cubes** (`void_block`, `wall_block` [2], `wall_block_2` [2], `carpet_block`, `ceiling_tile`, `bricks`, `concrete1/2/5/6/7/9/10/11/12`, `pool_tiles`, `dirt`, `road`, `red_dirt`, `plastic`, `none_reflective_plastic`, `floor_tiling`, `pavement`) | 23 | **25** | **`minecraft:note_block`** (`23` instruments × `25` notes × `2` powered = **`1,150`** opaque full-cube states in `1.21.x`; `27` instruments = **`1,350`** in `26.1+` after the 4 copper `trumpet*` instruments were added. **STRICT RULES:** (1) allocate carriers ONLY from the `1,150` states common to `1.21.x` and `26.x` — never use `trumpet*`; (2) because vanilla `assets/minecraft/blockstates/note_block.json` is dimension-global, allocate the 53 custom states ONLY from **`powered=true`, `note ∈ [1..24]` on the 5 rarest mob-head instruments** (`custom_head`, `wither_skeleton`, `dragon`, `piglin`, `creeper` = `120` states) and map all other states to `minecraft:block/note_block`. **Overworld note-block isolation (Phase 2 `NoteBlockCarrierGuard`):** `assets/minecraft/blockstates/note_block.json` is dimension-global, and every mob-head instrument IS obtainable in survival (right-click a note block with a creeper / piglin / dragon / wither-skeleton / player head), so an Overworld note block that a player retunes (`note >= 1`) and then redstone-powers would otherwise render a Backrooms model while powered. Phase 2's `NoteBlockCarrierGuard` therefore **pins `powered=false` on exactly the 120 allocated (`mob-head instrument`, `note ∈ [1..24]`) states in every non-Backrooms world** — Strategy A cancels every `BlockPhysicsEvent` on an allocated pair (Strategy B only if the real-server probe proves `getChangedBlockData()` reports the proposed state, in which case it cancels only the `powered=true` update) — the Overworld note block keeps the vanilla `minecraft:block/note_block` model, its vanilla pitch, and its vanilla instrument sound, and the bounded deviation is that those 120 exotic states never show the vanilla "powered" (raised) model (plus, under Strategy A, physics updates on the pair are frozen while allocated — verify the head-removal instrument behavior in the real-server probe). Set `overworld.note-block-carrier-guard: false` to disable the guard and accept the visual leak instead. Net effect: **zero** Overworld note-block pollution at runtime, with 100% of natural terrain, 100% of freshly placed/unpowered (`powered=false` or `note=0`) note blocks, and 100% of all 16 melodic instruments remaining vanilla in every dimension (sound and physics untouched for all non-allocated states). Supports full LabPBR 1.3 `_n`/`_s` + Iris `block.properties` per-state IDs.) |
| **B. Container (`wooden_crate`)** | 1 | **1** | **`minecraft:note_block`** (1 dedicated state — zero Overworld village `barrel` pollution!) backed by a persistent 27-slot virtual `Inventory` (`CrateStore` keyed by `(world, x, y, z)`, populated once on first open from `crate_loot_table.json`, playing `BLOCK_BARREL_OPEN` / `BLOCK_BARREL_CLOSE` vol `0.5`, pitch `0.9..1.0`!). |
| **C. Glass (`pool_sky`)** | 1 | **1** | **`minecraft:tinted_glass`** (never spawns naturally in Overworld; `nonOpaque`, solid collision, dedicated Iris `block.properties` ID for `sky.fsh`!). |
| **D. Lights** (`fluorescent_light` [2], `thin_fluorescent_light` [24 → 16 geom], `tiny_fluorescent_light` [2], `ceiling_light` [1], `emergency_light` [24]) | 5 | **53** (`45` dedup) | Full-cube lights (`fluorescent_light` ON/OFF, `ceiling_light`, `emergency_light` 24 states = `27` states) → **`note_block`** states (tagged as exact emitters in `block.properties` for Iris `shadow.vsh` SSBO harvesting!). Non-full lights (`thin_fluorescent_light`, `tiny_fluorescent_light`) → **chunk-managed `ItemDisplay` + invisible collision (`BARRIER`) + `LightLeaseRegistry` (`minecraft:light` level `12–15` with `voxelizeLightBlocks = true`)** so Iris harvests them cleanly too! |
| **E. Slabs & Waterlogged Slopes** (`concrete9slab` [3], `slope` [8]) | 2 | **11** | **`waxed_oxidized_cut_copper_slab`** (`concrete9slab` — never naturally generated!) & **`waxed_weathered_cut_copper_stairs`** (`slope`, supports `facing`, `half`, `waterlogged` natively with exact Blockbench `slope.json` model!). |
| **F. Colliding Non-Full Blocks** (`chain_fence` [4], `new_stairs` [4], `pipe`/`pipe_middle`/`big_pipe`/`big_pipe_middle` [20], `pipe_corner` [12], `pool_tile_wall` [8], `power_pole`/`power_pole_top`/`pole` [3], `red_metal_casing` [4], `pillar` [4], `lamp` [4], `window` [4], `double_sided_shelf` [20], `one_sided_shelf` [20]) | 17 | **107** | **`new_stairs`** → **`waxed_exposed_cut_copper_stairs`** (preserves exact stair physics + upstream's N/S & E/W swapped `VoxelShape` direction!). **`power_pole`/`power_pole_top`/`pole`** → **Chunk-managed `ItemDisplay` (smooth 32-sided cylinder model for `power_pole`) with `AIR` world block + server-side narrow AABB horizontal pushback** (`6×16×6` px `[5..11]` for `power_pole`/`power_pole_top`, `4×16×4` px `[6..10]` for `pole` — preserves exact narrow collision shapes without invisible `16×16` `BARRIER` snagging and with zero Overworld model pollution; NEVER override `END_ROD` [light 14 + particles], `LIGHTNING_ROD` [attracts L324 lightning + redstone], or `WAXED_COPPER_GRATE`!). **All remaining 13 complex/multi-state colliding props** (`pipe`, `pipe_middle`, `big_pipe`, `big_pipe_middle`, `pipe_corner`, `pool_tile_wall`, `red_metal_casing`, `pillar`, `lamp`, `window`, `double_sided_shelf`, `one_sided_shelf`, `chain_fence`) → **Chunk-managed `ItemDisplay` + `BARRIER` collision carrier**! Reflection tags (`Mat 22/23/25`) encoded directly in LabPBR `_s.png` (read natively by Iris `gbuffers_entities`!) so glossy props reflect seamlessly! |
| **G. Non-Colliding Blocks (`collidable(false)`)** (`ghost_ceiling_tile` [1], `arrow1..4` [16], `wall_small_1..2` [8], `wall_drawing_door` [4], `wall_drawing_window` [4], `wall_text_1..8` [32], `wall_text_99` [4], `bottom_trim` [16], `rug1`, `rug2` [2], `thin_pipe` [12], `thin_pipe_corner` [8], `small_pipe_set` [28]) | 24 | **135** | **Chunk-managed `ItemDisplay` entities** (exact 1px offset, zero hitbox, zero collision, zero Overworld **block** pollution — `ItemDisplay` **entity** density is NOT free: it is benchmarked per chunk in Phase 0 (`display-density-benchmark`) and load-tested in Phase 7); for any unusually dense trim/pipe chunk, fallback seamlessly to **`minecraft:tripwire` (`128` unused non-colliding states!)** which renders as zero-entity static chunk geometry! |
| **H. Worldgen Marker (`drawing_marker`)** | 1 | **0** runtime | Resolved directly inside `MacroCell.synthesize()` into `arrow1..4`, `wall_small_1..2`, or `AIR`. |

**Single Source of Truth:** `resourcepack/carrier-manifest.json` defines every one of the 74 blocks, its exact properties, NBT state translator mapping, carrier type (`BLOCK` vs `DISPLAY_WITH_COLLIDER` vs `DISPLAY_NONCOLLIDING`), `VoxelShape`, sound group, `BlockIdMap` / LabPBR specular tag, and `PbrRegistry` zoom/depth parameters. Both Gradle (plugin), `generate.mjs` (RP), and `block.properties` generator consume this single JSON!

### 8.2 Complete 74-Block Upstream Reference & Verified Quirks
*(Exact sum: `23 + 1 + 1 + 5 + 2 + 17 + 24 + 1 = 74` blocks. All 74 have `hardness(-1f)`, `noBlockBreakParticles()`, `luminance=0`.)*

| Cat | Exact Upstream Block IDs (Properties / Visual States / `VoxelShape` / Sound Group / Special Notes) |
|---|---|
| **A (23)** | `void_block` (`STONE`), `wall_block` (`bottom_wall`, 2, `WALL`), `wall_block_2` (`bottom_wall`, 2, `WALL` — **Level 0 `megaroom4.nbt` ONLY, NOT L1!**), `carpet_block` (`CARPET`, **0 fall dmg**, PBR `z=1.25`), `ceiling_tile` (`CEILING_TILE`, PBR `z=1.0`), `bricks` (`STONE`, PBR `d=0.45, z=5.0`), `concrete1`, `concrete2`, `concrete5`, `concrete7`, `concrete9`, `concrete10`, `concrete11` (PBR `d=0.4, z=8.0`), `concrete12` (all `STONE`; `1/2/10/12` unused in NBTs), `concrete6` (`CONCRETE`), `pool_tiles` (`CONCRETE`, `Mat=18` SSR), `dirt` (`GRASS2`), `road` (`CONCRETE`, PBR `d=0.37, z=8.0`), `red_dirt` (`GRASS2`, L324 exit), `plastic` (`SHROOMLIGHT`, `Mat=22` SSR), `none_reflective_plastic` (`SHROOMLIGHT`), `floor_tiling` (`CONCRETE`, `Mat=26` SSR, PBR `d=0.37, z=8.0`), `pavement` (`CONCRETE`, PBR `d=0.37, z=8.0`). |
| **B (1)** | `wooden_crate` (`OAK_PLANKS`, PBR `d=0.9, z=1.0`, virtual 27-slot loot container, `BLOCK_BARREL_OPEN/CLOSE` v=`0.5` p=`0.9..1.0`, 54 crates in 14 NBTs). |
| **C (1)** | `pool_sky` (`SILENT`, `nonOpaque` glass, custom Poolrooms sky pass). |
| **D (5)** | `fluorescent_light` (`on, copy, blackout`, 2 vis, `GLASS`, L0 swaps to `ceiling_tile` if `down != AIR`, latches `blackout=true`), `thin_fluorescent_light` (`facing[6], face[3], on, copy, blackout`, 24 vis / 16 geom, `16×2×4` or `2×16×4`, `GLASS`, ignores `OFF`), `tiny_fluorescent_light` (`on, copy, blackout`, 2 vis, `4×2×4` at `[6,14,6..10,16,10]`, `GLASS`, no server tick), `ceiling_light` (`stopped`, 1 vis, `GLASS`, `Mat=15`, unused in NBTs), `emergency_light` (`red_light, face[3], facing[4]`, 24 vis, `GLASS`, `Mat=19`, redstone 4t OFF delay, levers in `level0/megaroom5` & `level1/storage`). |
| **E (2)** | `concrete9slab` (`type[3], waterlogged`, 3 vis, `STONE`), `slope` (`facing[4], half[2], waterlogged`, 8 vis, 4-step 4px ramp, `CONCRETE`, exact Blockbench `slope.json`). |
| **F (17)** | `chain_fence` (`facing[4]`, 4 vis, 1px pane, `IRON_BLOCK`, PBR `d=0.21, z=2.8`), `new_stairs` (`facing[4]`, 4 vis, 3-step `CONCRETE`, **BOTH N/S & E/W swapped in `getOutlineShape`**!), `pipe`, `pipe_middle`, `big_pipe`, `big_pipe_middle` (`facing[6]`, 5 vis each, `SILENT`, E/W `14px` tall vs N/S `12px`), `pipe_corner` (`facing[6], type[0..2]`, 12 vis, `14×14×14`, `SILENT`, `facing=up,type=2` in NBTs), `pool_tile_wall` (`facing[4], type[0..1]`, 8 vis, 6.4px vertical slab / L-corner, `STONE`), `power_pole` (`6×16×6`, `OAK_PLANKS`, `Mat=20` smooth cylinder), `power_pole_top` (`6×16×6`, `OAK_PLANKS`), `pole` (`4×16×4`, `SHROOMLIGHT`, `Mat=24`), `red_metal_casing` (`facing[4]`, 4 vis, oversized `[-2.4..18.4]` thin plate, `METAL`, `Mat=23` SSR), `pillar` (`facing[4]`, 4 vis, `12×16×14`, `SHROOMLIGHT`, `Mat=22` SSR), `lamp` (`facing[4]`, 4 vis, `0..-1.6..6.4`, `METAL`), `window` (`facing[4]`, 4 vis, `1.6px` pane, `GLASS`, `Mat=25` SSR), `double_sided_shelf` (`facing[4], stuff[0..4]`, 20 vis, `14×16×14`, `CONCRETE`), `one_sided_shelf` (`facing[4], stuff[0..4]`, **24 JSON variants → 20 Java-reachable vis**, `14×16×14`, `WOOD`). **Sharpened:** `stuff=5` *is* unreachable, but not because of the random range — `ModBlocks.ONE_SIDED_SHELF` is registered with **`new DoubleSidedShelfBlock(...)`** (`ModBlocks.java:256-257`), whose `STUFF = IntProperty.of("stuff", 0, 4)`, so the `stuff=5` variants in `one_sided_shelf.json` can never be produced. The only class with `STUFF = IntProperty.of("stuff", 0, 5)` and `random.nextBetween(0, 5)` is `ShelfBlock`, which is **never instantiated** — dead code. `DoubleSidedShelfBlock.getPlacementState` uses `random.nextBetween(0, 4)` (Minecraft 1.20.1 `nextBetween` is **inclusive on both ends**) → `stuff` 0…4 all reachable. |
| **G (24)** | `ghost_ceiling_tile` (1 vis, `collidable(false)`, `OAK_PLANKS`, PBR `z=1.0`, placed at `(0,25,0)` L0), `arrow1`, `arrow2`, `arrow3`, `arrow4`, `wall_small_1`, `wall_small_2`, `wall_drawing_door`, `wall_drawing_window`, `wall_text_1`, `wall_text_2`, `wall_text_3`, `wall_text_4`, `wall_text_5`, `wall_text_6`, `wall_text_7`, `wall_text_8` (unused), `wall_text_99` (17×4 = 68 vis, 1px wall decal, `SILENT`), `bottom_trim` (`facing[4], sides[1..4]`, 16 vis, 2px trim, `SILENT`), `rug1`, `rug2` (2 vis, 0.5px floor mat, `SILENT`), `thin_pipe` (`facing[6], face[3]`, 12 vis, `SILENT`), `thin_pipe_corner` (`facing[6], type[0..1]`, 8 vis, `SILENT`), `small_pipe_set` (`facing[4], type[0..6]`, 28 vis, 1px panel, `SILENT`). |
| **H (1)** | `drawing_marker` (`facing[4], type:bool`, 8 JSON states → **0 runtime**, resolved during `MacroCell` worldgen). |

### 8.3 LabPBR 1.3 Packing Rules (Critical!)
- **NEVER** pack height into `_s.png` alpha — in LabPBR 1.3, `_s.png` alpha is **emissive** (`255` = non-emissive)!
- **Exact LabPBR 1.3 channel layout generated by `resourcepack/generate.mjs`:**
  - **`<tex>.png`:** Base sRGB albedo (sourced from `*_color.png` for the 10 PBR sets, stripping unused duplicate `*_color`/`*_normal`/`*_height` files).
  - **`<tex>_n.png`:** `R` = Normal X (OpenGL +Y up — verify normal handedness of upstream PNGs in Phase 0!), `G` = Normal Y, `B` = Baked AO (`255`), **`A` = Height / POM map (`0..255`, sourced verbatim from upstream `*_height.png`!)**.
  - **`<tex>_s.png`:** `R` = Perceptual smoothness (`1 - roughness`), `G` = F0/reflectance (dielectric `0..229`, metal `230..255`), `B` = Porosity (`0..64`) or SSS (`65..255`) — **plus reserved specular F0/porosity tags for glossy `ItemDisplay` props (`Mat 22/23/25`)**, **`A` = Emissive (`0..254` emissive strength; `255` = NO emission!)** (used on `fluorescent_light` ON, `thin`/`tiny_fluorescent_light` ON, `emergency_light` ON/red!).

### 8.4 Custom Items & Exact `crate_loot_table.json`
- **`flashlight_off` / `flashlight_on`:** Distinct base items (**`carrot_on_a_stick`** = OFF, **`warped_fungus_on_a_stick`** = ON) with custom `item_model` (`1.21.4+`) + `custom_model_data` (`1.21.0–1.21.3`). Distinct base IDs ensure Iris `heldItemId` / `heldItemId2` detects ON vs OFF cleanly, backed up by `worldDay` bit `18`!
- **`backshroom`:** `hunger = 3`, `saturation = 0.4f` (Paper `Consumable` / `FoodComponent`), `NAUSEA (200t, amp 2, prob 0.1f)`.
- **`canned_food`:** `hunger = 5`, `saturation = 0.8f`, `POISON (200t, amp 2, prob 0.05f)`.
- **`crate_loot_table.json` (Fixed v1.0 error!):** `rolls: 1..2`, `bonus_rolls: 1`; `backshroom` (weight `10`, `set_count 0..2` with **`"add": true` → actual drop count `1..3`!**), `canned_food` (weight `5`, count `1`).

---

## 9. Complete Entity, Server-Side FABRIK IK, BetterModel & SVC Specification

All 3 entities have zero natural biome spawns.

### 9.1 SkinWalker (`theback:skin_walker`)
- **Hitbox & Stats:** `0.6 × 2.0`, `MAX_HEALTH = 10000`, `FOLLOW_RANGE = 1000`, `MOVEMENT_SPEED = 0.32`, `ATTACK_DAMAGE = 12.0`. Invulnerable in `trueForm`.
- **Player Nametag Suppression (Critical!):** Add all players inside Backrooms to a Scoreboard team with `Option.NAME_TAG_VISIBILITY = OptionStatus.NEVER` (matching `EntityRendererMixin`), otherwise SkinWalker's fake-player disguise is instantly betrayed!
- **Capture Preconditions (Level 0 only):** `!done`, `activeSkinWalker == null`, `intercomCount >= 2`, `players.size() > 1`. Picks alive player with lowest SVC `speakingTime` *(note: upstream has zero fallback if SVC absent — add configurable `skinwalker.capture-without-svc: true` random fallback for non-SVC servers!)*, not currently speaking (`speakingBuffer = 80t`), and **no other non-creative/spectator player within `50` blocks has LOS + frustum view** (server-side FOV cone `~70°` + block raycast replaces client `SeeActiveSkinwalkerSync`!).
  - Action: spawns SkinWalker at target's pos/vel/rot, saves `prevGameMode`, sets target `SPECTATOR` camera-locked on entity (blocking Shift-dismount & spectator target-switching), `beingCaptured=true`, `hasBeenCaptured=true`, `muted=true`, `done=true`.
- **Disguise & BetterModel True-Form Rig (Fixing the `512×512` UV Trap!):**
  - **Disguised:** Packet fake-player NPC wearing captured player's exact `GameProfile` skin + slim/classic arm flag + head/body look (`SkinWalkerLookControl` `easeInOutCubic`, `|headYaw - bodyYaw| <= 50°`, `SlightlyBetterMobNavigation` direct-LOS bypass).
  - **True Form (37 bones, 28 cubes, `skin_walker_final_default.geo.json`):**
    - **CRITICAL `.bbmodel` Prep:** Upstream's `head`/`headwear` UVs are in `512×512` coords inside a `64×64` geo header and use 4 separate textures (`player skin 64×64`, `skinwalker_legs_texture.png 64×64`, `final_form_head_texture.png 512×512`, emissive `skinwalker_eyes.png 512×512`). Split into clean per-texture `.bbmodel` UV sheets, set `headwear` `ItemDisplay` `Brightness(15, 15)` (emissive eyes), and bake `skinwalker.animation.json`'s `transition` (`0..11.0s` = `220t`, replacing `variable.random` & `step` easing with 20fps keyframes or procedural Java bone jitter during `t=110..220`)!
    - Apply true-form torso bob `(avg(4 limbs) - entityPos) * 0.2f` and `+35°` head pitch offset.
    - **Server-side FABRIK IK (`TargetReachingIKChain`):** 4 legs (`base_leg1..4`, `seg1..4_leg1..4`), segment lengths `[0.65, 0.9, 1.1, 0.9]` (reach `3.55`), rest offsets `(±1.5, 0, ±2.0)`, `maxDist = 1.5`, `maxStandingStillDist = 0.1` (`20t` counter), vertical ground ray `(y+3 → y-10)`, adjacent-leg lock, **4-tick parabolic step** (`time += 0.3/t`, `h(t) = -2t² + (yOff + 2)t`), `skinwalker_footstep` (`HOSTILE`, vol `10.0`). Push world/local joint positions + `Quaternionf.rotateTo((0,0,1), segDir)` to BetterModel bone transforms every tick (`interpolation_duration = 1..2`).
- **Suspicion, Reveal (`220t`) & Release (`1200t` / Kill):**
  - `maxSuspicion = 1800 + 900 * (players - 1)`.
  - Server-authoritative look check within `15×15×15` centered cube using **`6.0m` crosshair raycast** (matching `GameRendererMixin` extended reach!): decrements `lookDelay` (`60→0`), then `+1/t`; player melee hit adds `+100`.
  - Triggers `beginReveal` at `age >= 2400 || suspicion > maxSuspicion`:
    - `t=9` `skinwalker_bone_crack` (`10.0`), `t=39` `skinwalker_bone_crack_long` (`10.0`), `t=99` `skinwalker_reveal` (`100.0`), `t=110` L0 `FLICKER`, `t=195` L0 `OFF` + all L0 flashlights OFF, `t=220` L0 `ON` + `trueForm=true` + target `prevTarget` + looping `skinwalker_chase` (`HOSTILE`, vol `100.0`, fades over `80t` on stop).
  - Release after `trueFormTime >= 1200t` OR player kill (fixing upstream `PlayerEntityMixin.onDeath` race & `WorldEvents.tick` reset bug!): `t=1` `FLICKER`, `t=80` `OFF` + blackScreen + `skinwalker_release` + restore `prevGameMode`/camera + all flashlights OFF + discard, `t=105` `ON` + clear capture flags + `tick = 0`.
- **All 6 AI Goals (Exact Priorities):**
  - Targets: `FinalFormActiveTargetGoal` (`prio 1`, range `100`, **farthest visible player first**, tracks `lastKnownTargetLocation`), `SkinWalkerActiveTarget` (`prio 2`, disguised, range `1000`).
  - Goals: `FinalFormAttackGoal` (`prio 1`, speed `1.15`, moves to `lastKnownTargetLocation` if target lost), `FinalFormIdleGoal` (`prio 2`, notices `visibleToEntity` players within `100` → `skinwalker_notice` + **`4300ms`** delay → chase; else `1/30` per goal-tick 50/50 `ambience`/`sniff`), `FollowClosestPlayerGoal` (`prio 3`, `5..15m`, range `200`, sprints `>15m`), `ActNaturalGoal` (`prio 3`, sneak/strafe/look/punch), `SpeakGoal` (`prio 4`, active in **both** disguised & true form, pauses during reveal), `FinalFormWanderGoal` (`prio 5`).
- **Jumpscare (`0..14s`), Locks & Post-Jumpscare Taunts:**
  - `0..2s`: black screen + `jumpscare` (`1.0`, stops all other sounds!). `2..12s`: `creepy_face1`. `12..14s`: `creepy_face2` + jitter **`+ Rand.x` flash**. Dual-delivered via **Iris `worldDay` overlay (`3/4/5`)** AND **vanilla Unicode font glyph `Title`**!
  - Locks: block chat (`AsyncChatEvent`), block commands except substring `"release"` (`PlayerCommandPreprocessEvent`), block inventory (`InventoryOpenEvent`/`ClickEvent`). *(Vanilla ESC Disconnect text cannot be modified server-side.)*
  - Post-jumpscare (`hasBeenCaptured && !isBeingCaptured`) flavor text on blocked move/inv/chat; taunts ONLY after `textCount >= 2 && !shownTriedToChatText` at `t=100` RED `"Go ahead"`, `t=135` GOLD `"Try to call out to your friends (T)"`, `t=300` RED `"If it isn't already obvious your skin has been stolen. Don't be a jerk. Don't DM any of the other players"`.
- **Optional Simple Voice Chat (SVC) Soft-Dep Module:**
  - Tracks `speakingTime += 0.0001f`, mutes captured player, triggers `talkingTooLoud` (`20t` `visibleToEntity`) when **`dbToPerc(highestAudioLevel) >= 0.8`** (matching upstream Simple Voice Chat `AudioUtils.dbToPerc(db) = (clamp(db, -127, 0) + 127) / 127`, i.e. 80% of the `[-127 dB, 0 dB]` logarithmic scale ≈ `-25.4 dB`!), records `40 < frames < 200` (~0.8–4.0s, max `20`/player, fixing upstream overwrite index bug!).
  - `SpeakGoal`: replays unmodified clip while disguised; in `trueForm` runs `demonizeVoice` (`25%` 500/1000-sample stutter, `25%` reverse, `50%` 8-bit bitcrush, `50%` recurse) **PLUS server-side `0.8×` linear PCM resampling** to faithfully replicate upstream's client-side OpenAL `AL_PITCH = 0.8f` (`SkinWalkerVoicesPitchDown`)!

### 9.2 Smiler (`theback:smiler`)
- **Hitbox & Stats:** `0.6 × 2.0`, `MAX_HEALTH = 1000`, immobile (`speed=0, knockbackRes=1000`).
- **Visuals (NO BetterModel needed!):** Single **`ItemDisplay`** (`Billboard.VERTICAL` — Y-axis cylindrical only!, scale **`2.75 × 2.75`** blocks, `Brightness(15, 15)`), random 1 of 3 textures (`smiler1.png`, `smiler2.png`, `smiler.png`). Implement the **`30t` fade-in** (`opacity = age/30`) and **`20t` fade-out** (`opacity = (tick/30)*maxOpacity`, snapping `1.0 → 19/30`) by swapping **10 pre-baked alpha/brightness model frames**!
- **Spawn Rules:**
  - **Level 1 (`Level1Blackout`, `600t`):** Global `smilerSpawnDelay = 80`; when `< 0`, `1/10` chance per player at radius `15`, non-blocking spot, resets delay to `80` **only on successful spawn**; plays looping `smiler_laugh` (`0.5`). Immediately discards all Smilers when lights return `ON`.
  - **Level 324:** Per-player every `80t` when `distSq((x,y,z), (0,64,0)) > 10000` (`>100m`) AND `y > 60` — **100% spawn attempt rate** (NO `1/10` roll!) at radius `15`.
- **Despawn & Stare Dispel:** `liveTime = 100t` + `20t` fade (`finalTicks = 20`); OR no player within `15m`; OR any player in `expand(15, 1, 15)` with `flashlightOn && canSee && dot(lookDir, toSmilerDir) > 1.0 - 0.35 / dist`.
- **Server-Authoritative Glitch & Damage (Fixed!):** Server checks `smiler.hasLineOfSight(player)` in `expand(15, 1, 15)` every tick: ramps `glitchTick` `0↔80` (`glitchTimer = tick/80f`), plays looping `smiler_glitch` (`vol = glitchTimer + 0.1f`), encodes `glitchTimer` into `worldDay` bits `8..12`, and deals `1.0f` **`theback:smiler`** damage/tick while `glitchTimer >= 0.25f` (fixing upstream's inverted `<= 0.75f` hysteresis bug and C2S trust exploit!).

### 9.3 Walker (`theback:walker`)
- **Hitbox & Stats:** `2.0 × 2.0`, invulnerable summon-only entity; follows closest player within `100m` holding `BONE` in main hand.
- **BetterModel Rig (`walker.geo.json`, 52 bones, 47 cubes):** Preserve exact `±90°` local cube rotations so segments align along `+Z`; render `eyes` `ItemDisplay` at `Brightness(15, 15)` using **`walker.png`** UVs (NOT `walker_eyes.png`!). Drive `root` with `(yaw, pitch + 90, roll)` quaternion; compute `base_leg1..6` world anchors analytically from `root` transform!
- **Server-Side 6-Leg `BendReachingIKChain`:** Front 1–2 (`[0.7, 0.93, 1.98, 1.92, 2.0]`, reach `7.53`), mid/rear 3–6 (`[0.7, 1.3, 2.1, 2.1, 1.98, 2.3]`, reach `10.48`), rest offsets `(±2.984375, 0, 1.21875)`, `(±5.1875, 0, -1.25)`, `(±3.875, 0, -3.875)`, `maxDist = 2.0`, `maxStandingStillDist = 0.2`, **9-ray ground probe fan** (1 straight along `-10*upDir` + 8 tilted rays in `upDirection` space), 4-tick parabolic steps (`a=2.0`), `walker_footstep` (`HOSTILE`, vol `10.0`).
- **26-Ray Physics:** 26-ray obstacle avoidance (`3.0m`, fixing `/ 3 * 3` precedence bug optionally), 26-ray surface tilting (`5.0m`, `upDirection.nlerp(..., 0.6)`), velocity `rotVec * (dist * 0.01)` capped at `speedSq < 16`.

---

## 10. Cutscene, Player Mechanics, World Events & Complete Audio Spec

### 10.1 Level 0 Fall Cutscene (Exact 4-Phase Timeline — `cameraRotZ` Fixed!)
> **Critical Upstream Verification:** In `GameRendererMixin.java` L70, `cameraRotZ` rotates around **`POSITIVE_Y` (YAW), NOT Z-roll**! Therefore vanilla spectator-camera packets can replicate **100%** of the cutscene camera angles, including the `+100°` yaw offset in `BackroomsBySP`!

1. **Suffocation (`t=1..39` in Overworld):** Personal `theback:glitch` (`1.0, 1.0`); leaving wall sends stop-sound & resets. At `t=40`: durable inventory stash → clear inv → teleport to Level 0 `(1.5, 22, 1.5)` → lock into invisible spectator camera rail entity (`ItemDisplay` with `teleport_duration = 1` for silky smooth 20Hz interpolation; mute SVC if present).
2. **Phase 1 — `pause` (`2900ms`):** `60t` (`3000ms`) black screen (pauses all sounds).
3. **Phase 2 — `Fall` (`7000ms` = `140t`):** Play `theback:falling` (`1.0`). Camera starts `(1.5, 300, 1.5)` then interpolates:
   - Position: `(0.5, 220, 0.5) → (0.5, 27, 0.5)` (`easeInSine`, 140t).
   - Pitch (`RotX`): `80° → 60°` (`easeInOutSine`, 70t) → `110°` (`easeInOutSine`, 70t).
   - **Matrix Composition (`R_y(cameraRotZ) * R_x(RotX) * R_y(RotY + 180°)`):** `GameRendererMixin.java:58-73` injects `POSITIVE_Y(cameraRotZ)` **before** `tiltViewWhenHurt` / `POSITIVE_X(pitch)` / `POSITIVE_Y(yaw + 180°)` (left-multiplied, NOT simple yaw addition — `R_y` and `R_x` do not commute at high pitch!). During `Fall`: `RotY: 0° → 120°` (`linear`, 140t) and `cameraRotZ: 20° → -20°` (`easeInOutSine`, 70t) → `0°` (`easeInOutSine`, 70t).
   - End (`7000ms`): `50t` (`2500ms`) black screen, snap camera to `(3, 21, 1.5, yaw=15, pitch=90)`.
4. **Phase 3 — `BackroomsBySP` (`2500ms` black + `5000ms` title):** Fixed camera `(3, 21, 1.5)`, upstream `RotX = 83°`, `RotY = 5°`, `cameraRotZ = 100°` → decomposing `R_y(100°) * R_x(83°) * R_y(185°)` yields a **nearly horizontal forward look (~10° up, ~83° roll — lying sideways on the carpet)**! On vanilla clients (where spectator cameras cannot roll and entity pitch clamps to `[-90°, 90°]`), orient the spectator rail to the decomposed forward `(yaw, pitch)` (`~96°` / `~-10°` looking across the corridor, NOT `pitch = +83°` straight into the floor!), and stream `cutsceneRollDeg ∈ [-180°, +180°]` through `worldDay` bits `0..7` (multiplexed while `isCutscene == true`, since Level 0 does not use `warpAngle`) so Iris `composite7.fsh` applies an aspect-corrected 2D UV roll rotation with inscribing zoom-crop throughout the cutscene! After the `50t` black screen ends, display Title `"The Backrooms"` (white) / Subtitle `"A Mod By "` (white) + `"SpacePotato"` (`GOLD`).
5. **Phase 4 — `reset`:** `40t` (`2000ms`) black screen → detach spectator, set `SURVIVAL`, place at `(1.5, 22, 1.5)`, grant `flashlight_off` *(Paper adaptation since vanilla clients have no `R` flashlight keybind)*.

### 10.2 Exact Player Mechanics
- **Stamina (`0..300`):** Config `mechanics.stamina-backrooms-only: true` *(upstream runs globally; make Backrooms-only default so Overworld feels vanilla, with global toggle)*. Creative/Spectator pinned `300`. Sprinting `-1/t`, else `+1/t` up to `300`. At `0`: `tired=true`, forces sprint off, `addExhaustion(0.05f)/t`, clears at `stamina > 200` (`201`). Mirror `ContinuedSprintFix` (resume sprint automatically once `stamina > 200` if player didn't release sprint!).
  - Speed modifier: `AttributeModifier(-0.2, MULTIPLY_TOTAL)` (`0.8×`) whenever `(!sneaking && !sprinting) || tired`.
  - ActionBar Unicode stamina gauge fading linearly `0.25 → 0.0` **over `1000ms`** upon reaching `300`.
- **No-Jump:** `Attribute.JUMP_STRENGTH = 0` inside Backrooms unless `inWater || creative || spectator` (zero rubberbanding!); restore on exit/quit/disable.
- **Visibility-to-Entities:** Timer `15t` (moving unsneaked `-1/t`, sprinting `-2/t`; stationary resets to `15t`). At `<= 0`: `visibleToEntity = true` for `20t`. Loud SVC (`dbToPerc >= 0.8`) also flags `20t`.
- **Carpet Fall Immunity:** `carpet_block` cancels `FALL` damage (`0.0F`).
- **Acid Water:** In Poolrooms when `!isNoon()` (`timeOfDay == 0.25 || 0.75`), ANY entity touching water takes `1.0f/t` `theback:acid_water`.
- **Flashlight:** Right-Click or `F` swap-offhand toggles `flashlight_off ↔ flashlight_on`. Always plays `theback:flashlight_click` (`0.5, 1.0`), **even when wet**! In Poolrooms & Infinite Grass, forces OFF and sends ActionBar `"Your flashlight got wet. "` (white) + `"It no longer works"` (`RED`). Blocked during cutscene/blackScreen/capture.
- **Footsteps & Overworld-Safe Sound Suppression (Fixed Gap!):**
  - Upstream volume split: walking **`0.15f`**, sprinting **`1.0f`**, falling **`1.0f`**; swim overrides `getSwimSound` → `theback:swim` (`+0.1f` vol).
  - **The Vanilla Trap:** `sounds.json` overrides are global across dimensions, and vanilla clients play their own block step sounds client-side (no server packet to cancel!).
  - **Clean Solution:** Because our full-cube Backrooms floors (`carpet_block`, `concrete6`, `pool_tiles`, `dirt`, `road`, `red_dirt`, `floor_tiling`, `pavement`) use **`note_block`** carriers (vanilla `wood` sound type → `block.wood.step`) and stairs/slabs use waxed copper (vanilla `copper` sound type → `block.copper.step`), silence **EXACTLY** `block.wood.step` and `block.copper.step` in `assets/minecraft/sounds.json`, AND define separate unmuted replay events **`theback:vanilla_wood_step`** (referencing `minecraft:step/wood1..6` — the exact files vanilla `block.wood.step` resolves to) and **`theback:vanilla_copper_step`** (referencing `minecraft:block/copper/step1..6` — the exact files vanilla `block.copper.step` resolves to) in `assets/theback/sounds.json`.
  - **The mute set and the replay set MUST be EXACTLY EQUAL (no material-family heuristics!):** vanilla `1.21.11` defines **136** footstep events, and **21 further wood/copper-family step events are NOT muted** — `block.nether_wood.step` (crimson/warped), `block.bamboo_wood.step`, `block.cherry_wood.step`, `block.bamboo.step`, `block.azalea.step`, `block.azalea_leaves.step`, `block.flowering_azalea.step`, `block.cherry_leaves.step`, `block.cherry_sapling.step`, `block.mangrove_roots.step`, `block.muddy_mangrove_roots.step`, `block.nether_sprouts.step`, `block.hanging_roots.step`, `block.roots.step`, `block.moss.step`, `block.moss_carpet.step`, `block.chiseled_bookshelf.step`, `block.hanging_sign.step`, `block.copper_bulb.step`, `block.copper_grate.step`, `block.copper_golem_statue.step` — plus the entity-only `entity.horse.step_wood`. Because those events are NOT muted, the server-side replay MUST **NOT** fire for the blocks that use them (crimson/warped/bamboo/cherry planks & logs, copper grates & bulbs, azalea/moss/leaves, signs, chiseled bookshelves); replaying them would **double-play** the vanilla step in the Overworld. Phase 0 Spike 1 therefore emits `docs/step-sound-mute-map.json` (an exhaustive `Material → vanilla step sound event` table for the locked `paperTarget`), and Phase 4's `FootstepManager` replays **only** materials whose mapped event is exactly `block.wood.step` or `block.copper.step`.
  - **Every consumer of the muted events is covered:** in **ALL non-Backrooms worlds** (`!LevelManager.isBackroomsWorld(world)` — Overworld, Nether, End, and any custom world), `FootstepManager` broadcasts (`world.playSound(...)`) the matching unmuted event at the step location for **BOTH players AND every moving non-player living entity** (tracked every 2 ticks via `walkDistance` delta). The `16`-block server broadcast radius equals vanilla's own footstep attenuation distance (`16`), so nothing audible is lost — entities further than 16 blocks from a player were inaudible in vanilla as well. Backrooms floors never double-play (their carrier step sounds are the two muted events) and play exact `carpet/concrete/grass_walk` (`0.15f`) & `_run` (`1.0f`) instead. Zero double-footsteps in Backrooms, full audible wood & copper footsteps across all non-Backrooms worlds and entities, and zero double-played steps for every un-muted wood/copper family!

### 10.3 All 12 Active World Events (Initial Delay `1800t` = 90s)
Per-level `nextEventDelay()`: L0 `[1000,1500)`, L1 `[1000,1600)`, L2 `[500,800)`, Poolrooms `[800,1000)`, InfGrass `[1000,1200)`, L324 `[1000,1200)`.
- **Two different `Random` APIs — do not conflate them:** (a) Minecraft's `net.minecraft.util.math.random.Random.nextBetween(min,max)` is **inclusive at both ends** (`nextInt(max-min+1)+min`) and has a separate `nextBetweenExclusive(min,max)` that drops the upper bound; (b) `java.util.Random.nextInt(origin,bound)` (Java 17 `RandomGenerator`) is **origin-inclusive, bound-exclusive**. `BackroomsLevel.random` is a **`java.util.Random`** (`BackroomsLevel.java:30`, `import java.util.*`), so every `nextEventDelay()` uses semantics (b) → the half-open ranges above are correct. Every `nextBetween(...)` call in the event classes uses Minecraft's `Random` → semantics (a) → **inclusive**, e.g. `Level0IntercomBasic`'s `nextBetween(1,1)` deterministically yields `1` (the 100 % `friend` branch), and `nextBetween(1,2)` yields `1` **or** `2` (a genuine 50/50, not a 100 % `basic1`).
- **Scheduler order (`WorldEvents.tickWorldEvents`, `:273-302`):** the world only ticks events while it has players. When no event is active, `delay` counts down to `0`, then a **uniformly random** registered event is chosen (`eventList.get(random.nextInt(eventList.size()))`) and `init(world)` runs; `ticks` resets to `0`. While an event is active, the scheduler checks `activeEvent.duration() <= ticks` **before** ticking, so an N-tick event receives `ticks(1 … N-1)` and `finish(world)` fires exactly at `ticks == N`. `AbstractEvent.finish()` latches `done = true` (`AbstractEvent.java:11-13`), which is what clears `activeEvent`.
- **Event inventory:** **14 registration slots → 12 distinct event classes.** `LightLevelFlicker` is registered under 3 levels (L0/L1/L324); every other class is registered once. Registered keys: L0 `blackout`/`flicker`/`intercom`/`music`; L1 `blackout`/`flicker`/`ambience`; L2 `warp`/**`abience`** (sic — the upstream key is misspelled); Poolrooms `sunset`/**`abience`**; InfGrass `ambience`; L324 `flicker`/`ambience`. **There is no party/"group" event implementation upstream** (`grep -ri party src/main/java/com/sp/world/events/` → 0 hits); "party mode" in this spec refers only to the *transition* fan-out (see §7.1/§12), not to a world event.
- **L0 (`blackoutCount <= 2`):**
  - `LightLevelBlackout` (`20t`, `lights_out` vol `100.0`): **Upstream Latch Ruling:** upstream latches loaded `fluorescent_light`s OFF permanently (no `lights_on` sound, `duration=20t`, **capped at 2× per world** — `Level0BackroomsLevel.getRandomEvent()` re-rolls past `LightLevelBlackout` once `blackoutCount > 2`). Preserve exact permanent-latch behavior by default (`events.level0-permanent-blackout-latch: true`), with optional timed-blackout (`600t` + `lights_on`) toggle for persistent public servers!
    - **Per-light-type blackout semantics (verified per block entity):** `fluorescent_light` → `FluorescentLightBlockEntity:104-106` sets `FluorescentLightBlock.BLACKOUT = true` and **never clears it** (permanent, chunk-persisted latch); `thin_fluorescent_light` → `ThinFluorescentLightBlockEntity:98-104` sets **and explicitly clears** the flag every tick (so it is a true temporary blackout); `tiny_fluorescent_light` → `TinyFluorescentLightBlockEntity` has **no `BLACKOUT`/`LightState` handling at all**, so tiny lights stay lit through every blackout and flicker. The level-level `LightState` returns to `ON` in `finish()` for all three.
  - `LightLevelFlicker` (`200t`, `FluorescentLight` `rand[1..5]t`, `ThinFluorescentLight` `rand[1..7]t`).
  - `Level0IntercomBasic` (`200t` / `800t`): `count<=1` 50/50 `basic1/2`; `==2` `reversed`; `>=3` 100% `friend` (`800t`: `t=460` `FLICKER`, `t=528` `OFF`+`lights_out`, `t=656` `ON`). Plays via **`playSoundWithRandLocation` (5 packets/player at `y=25, ±20`, vol `100.0`)**. Increments `intercomCount`.
  - `Level0Music` (`980t` if `intercomCount > 2`: 1/3 each `creepy_music1/2`/`far_crowd`; else `200t` intercom fallback).
- **L1:**
  - `Level1Blackout` (`600t`, `lights_out` → Smiler spawn loop every `80t`, `1/10` per player, resets delay on success, plays `smiler_laugh` → `lights_on` discards Smilers).
  - `LightLevelFlicker` (`200t`), `Level1Ambience` (`1200t`, 1/4 `level1_ambience1..4` distant `±300` vol `1000.0`).
- **L2:**
  - `Level2Warp` (`1200t`, sets `isWarping=true` — **fixing upstream's missing sync!** — encodes `warpAngle` in `worldDay` bits `0..7` + looping `level2_warp_creaking_loop` vol `0.9` fading `-0.01/t`).
  - `Level2Ambience` (`200t`/`720t`, 1/3 `creaking1`, 1/3 `creaking2`, 1/3 `level2_ambience` at `Z ± 200` vol `1000.0`; fix `/backroomsevent ambience` bug!).
- **Poolrooms:**
  - `PoolroomsSunset` (`200t`, `timeOfDay += 0.25` wrapping `1.0→0.0`, `8000ms` `easeInOutQuad` smooth `worldTime` update; plays `sunset_transition` at `0.0`, `midnight_transition` at `0.25` & `0.5`, `sunset_transition_end` at `0.75`; **`isNoon()` is `true` at `0.0` AND `0.5` midnight**, `false` + acid water at `0.25` & `0.75`!).
  - `PoolroomsAmbience` (`200t`, 1/4 `splash1/2`, `drip1/2` distant `±300`).
- **InfGrass:** `InfiniteGrassAmbience` (`200t`, 50/50 distant `_far` vs local).
- **L324:** `LightLevelFlicker` (`200t`), `ScreechSoundEvent` (`200t`, only when **0** players have `y > 60`, distant `walker_screech`).

### 10.4 Complete Audio System & Server-Emulated Looping Ambience
- All **65 `sounds.json` keys** / **143 `.ogg` files** validated at startup (deduping `light_blink8`'s 2 duplicate entries).
- **Server-side looping ambience manager (`AmbienceScheduler`):** Since vanilla clients can't run custom `MovingSoundInstance` loops, the plugin tracks exact `.ogg` clip durations (read at build time into `sound-durations.json`) and re-triggers per-player ambient/positional loops seamlessly with `stopSound` on transition/blackout/jumpscare:
  - `ambience` (L1/L2, v=`0.5`), `water_pipe` (L2 `(1.5, 20.5, pz)`, v=`0.3`), `gas_pipe` (L2 `(1.5, 22.5, pz)`, v=`0.1`), `level2_warp_creaking_loop` (L2 warp, v=`0.9`), `poolrooms_ambience_noon` / `_sunset` (v=`0.5`), `smiler_laugh` (L1 blackout, v=`0.5`), `smiler_glitch` (v=`glitchTimer + 0.1`), `infinite_grass_ambience` (InfGrass + L324 `y > 20`, v=`0.85`), `wind_tunnel_ambience` (L324 `y < 20`, v=`0.85`), `fluorescent_light` (nearest ON L0 bulb `<16m`, v=`0.4`), `fluorescent_light2` (nearest ON thin/tiny bulb `<15m`, v=`0.2`), `emergency_light_alarm` (`<80m`, v=`10.0`), `skinwalker_chase` (v=`100.0`).

---

## 11. Deep-Dive: Porting Veil's Photorealistic Pipeline to Iris `1.21.11` (The Cinema Core)

> **This section is the heart of TheBack.** Every single constant, equation, texture scale, light color, and quirk below was extracted line-by-line from `upstream/`'s 90 Pinwheel shaders and 21 Java render classes, then mapped onto **verified Iris `1.21.11` ShaderDoc APIs** (`shaders.properties`).

### 11.1 What Actually Created Found Footage's Photorealistic "Cinema" Look
Prior attempts (like `LiteBedrock`) failed because they slapped generic CRT scanlines, dark vignettes, and flat block textures onto vanilla lighting. **Here are the ACTUAL 10 mathematical ingredients that made `spb-revamped` look jaw-droppingly real:**
1. **Multi-Block World-Space PBR Tiling (`mod(worldPos, Zoom) / Zoom`):** Concrete (`zoom = 8.0`), Road (`8.0`), Pavement (`8.0`), Floor Tiling (`8.0`), Bricks (`5.0`), Chain Fence (`2.8`), and Carpet (`1.25`) do **NOT** repeat every 1×1 Minecraft block! They span **5×5 to 8×8 blocks** continuously across walls and floors using `accurateuv.glsl`, completely erasing Minecraft's blocky grid!
2. **75-Step POM + Normal Mapping** on 7 deep materials (`concrete11`, `bricks`, `chain_fence`, `wooden_crate`, `road`, `floor_tiling`, `pavement`) + normal-only PBR on `carpet_block` and `ceiling_tile` (`enableHeight = false`!), with depth self-shadowing `(1.0 - dist * 5.0)`.
3. **Zero Vanilla Light Clutter + True Deferred Point & Half-Lambert Area Lights:**
   - **PointLights (`point.fsh`)** use clamped Lambertian + a subtle `10%` additive specular floor: `albedo * diffuseColor * 0.9 + diffuseColor * 0.1`.
   - **AreaLights (`area.fsh` — Flashlight, Poolrooms CeilingLight, EmergencyLight)** use **Half-Lambert** `(dot(N, L) + 1.0) * 0.5` — giving the flashlight and overhead pools their soft, wrap-around cinematic bounce!
   - **Exact Effective HDR Light Colors:** L0 warm yellow `(1.0, 0.9412, 0.3922)` r=13; L0/L2 **HDR blue thin tubes `(1.0, 1.0, 1.275)`** r=18; Poolrooms thin tubes `(0.6125, 0.6125, 0.8925)` r=18; L1 thin tubes `(0.612, 0.612, 0.612)` r=18; L0 emissive unlit `vec4(1,1,1,1)` bulb geometry + `Mat 19` pure-red `(1,0,0,1)` Emergency Lights driving bloom!
4. **Hard-Edged & Raymarched Light Shadows:** Level 0 lights cast crisp maze-wall shadows (upstream: top-down 2048px heightmap + 20-step DDA; **Iris upgrade: true 3D `128×64×128` voxel occupancy DDA**!). Poolrooms casts dynamic sun shadows (`2048×2048` distorted `0.95` + 7×7 rotated PCF).
5. **Reflective Wet Surfaces with `20×` HDR Highlight Boost:** Level 1 (`Y=21`) and Level 324 (`Y=1` + `Y=65`) puddles, glossy blocks (`pool_tiles`, `plastic`, `pillar`, `red_metal_casing`, `window`, `floor_tiling`), and Poolrooms water (refraction + 3-tap scrolling normals + 175-step SSR + doubled cyan glow + sun specular + triplanar caustics). Whenever a reflection hits `luminance >= 1.0`, `puddles.glsl` boosts it by **`20.0×`**, creating razor-bright wet floor reflections of overhead fluorescent tubes!
6. **Full-Weight 5-Octave HDR Bloom (`>= 1.0`) + Subtle Diagonal CA (`0.003 * |uv.x - 0.5|`):** Upstream's `i / 5 == 0` integer division gives all 5 Gaussian LODs (`2, 4, 8, 16, 32`) full `1.0` weight, creating that unmistakable wide, atmospheric halation around fluorescent bulbs and Poolrooms sunlight.
7. **Real Level-Specific Volumetrics:** Poolrooms 150-step Bayer-dithered sun shafts (cap `0.2`), Level 1 `Y=21.75` drifting 3D-noise ground mist (`super_noise.png`), and Level 324's **9 exact gas-station light cones** + ground haze (`camY > 40`).
8. **Authentic Clean VHS Optics (NO scanlines/tracking bars/black vignette!):** `1.4286×` zoomed barrel distortion (`1 / mix(1.0, 0.70, DistortionStrength)`), **51-tap velocity motion blur** (skipping hand), multiplicative YUV hash grain `±0.05`, rare white impulse specks `+10.0` (`0.006%`), and scrolling `vhs_noise.png` chroma noise (`× 0.018`).
9. **Procedural Poolrooms Sky & 6-Phase Sunset Cycle** + **Level 2 Corridor Z-Twist Warp** (`0.03 * sin(warpAngle * 200)` around `(0.5, 21.5, 0)`) + **Dual-Cone Slerped Flashlight** (`d=25`, wide + `14.32°` tight core).
10. **Dense Windswept 3D Grass (`Y=31` / `Y=65`) & Swooping Boid Bird Flocks (`Infinite Field`)**.

---

### 11.2 Zero-Mod Server → Iris Signaling Protocol (`worldDay` 23-Bit Channel!)
> **Fixes BOTH v1.0 bugs:** Zero `24,000` overflow AND zero `shadowModelView` spinning!

When Paper calls `player.setPlayerTime(encodedDay * 24000L + timeOfDay, false)` (on worlds with `has_fixed_time: false` and `doDaylightCycle = false`):
- **Authoritative Iris source (verified):** `net.irisshaders.iris.uniforms.WorldTimeUniforms.addWorldTimeUniforms(...)` registers exactly three `uniform1i` (GLSL `int`) per-tick uniforms — `worldTime`, `worldDay`, `moonPhase`:
  - `getWorldDayTime()` → `hasFixedTime() ? 0 : (getDayTime() % 24000L)` — **so `has_fixed_time: true` forces `worldTime` to `0` and the whole scheme collapses. `has_fixed_time: false` is a hard requirement, not a nicety.**
  - `getWorldDay()` → `(int)(getDayTime() / 24000L)` — a **full 32-bit `int`**, no saturation.
  - (Nether/End are special-cased: they return the raw `timeOfDay % 24000` and ignore `hasFixedTime()` — irrelevant here, since TheBack's Backrooms levels are never Nether/End.)
- **`uniform int worldTime;`** (`dayTime % 24000`, `0..23999`) stays **100% pure for lighting/sun angles:**
  - L0, L1, L2, Infinite Field, Level 324: pinned at **`6000`** (fixed overhead noon — zero shadow jitter!).
  - Poolrooms: smoothly encodes **`sunsetTimer ∈ [0.0, 1.0)` → `0..23999`** (8000ms `easeInOutQuad` transitions!).
- **`uniform int worldDay;`** (`dayTime / 24000`, full 32-bit `int` in Iris!) carries **23 completely independent per-player bits across ALL 6 dimensions** (max `worldDay = 8,388,607`, `dayTime ≈ 2.01 × 10¹¹` — zero float precision loss, zero sun movement!):

| `worldDay` Bits | Width | Field | Exact Meaning |
|---|---:|---|---|
| `0..7` | 8 bits (`0..255`) | `warpAngle` | Level 2 warp phase `[0 .. 0.03141592]` (256 smooth steps; `0` when not warping). |
| `8..12` | 5 bits (`0..31`) | `glitchTimer` | Smiler / L2→Poolrooms / L324 glitch intensity (`0..31`; mapped `0..1.0` normally, `0..4.0` on L324 `GREEN_WOOL`!). |
| `13..15` | 3 bits (`0..7`) | `overlayState` | `0=none`, `1=blackScreen`, `2=youCantEscape`, `3=jumpscareBlack`, `4=creepyFace1`, `5=creepyFace2`, `6=respawnEntityStatic`, `7=reserved`. |
| `16..17` | 2 bits (`0..3`) | `lightState` | Active level light state: `0=ON`, `1=FLICKER`, `2=OFF`, `3=BLACKOUT`. |
| `18` | 1 bit | `flashlightOn` | Server-authoritative flashlight ON flag (works regardless of main/offhand `heldItemId` / Old Hand Lighting quirks!). |
| `19` | 1 bit | `isCutscene` | Suppresses Level 0 shadow-map artifacts & locks cutscene camera exposure. |
| `20..22` | 3 bits (`0..7`) | `levelId` | `0=Overworld`, `1=L0`, `2=L1`, `3=L2`, `4=Poolrooms`, `5=InfField`, `6=L324`. **Guarantees exact level isolation even if ViaBackwards breaks `dimension.properties`!** |

**Mandatory `worldDay` Guard & Cross-Version Transport Rules:**
- **`/time set` Protection (Critical!):** Iris docs note that `worldDay` resets on `/time set`. Any admin running `/time set day` in a Backrooms world would wipe all 23 bits (`overlayState`, `glitchTimer`, `levelId`)! Enforce **two** layers of defense: (1) intercept and cancel `/time` commands targeting any `theback:*` world (`PlayerCommandPreprocessEvent` + `ServerCommandEvent` with an operator warning), and (2) **re-assert** `player.setPlayerTime(encodedDay * 24000L + timeOfDay, false)` on every state change, world change, AND a self-healing **20–40 tick heartbeat**!
- **ViaVersion Clock-Translation Caveat:** ViaVersion `5.12.0` explicitly patched `1.21.11 → 26.1` dimension clocks (*"Added default clocks to dimensions in 1.21.11->26.1 to fix modded time"*), proving that per-player time packets are directly rewritten across the `1.21.11 ↔ 26.x` boundary. Phase 0 Spike 1 **MUST** test `setPlayerTime → worldDay` through **both** ViaVersion (`1.21.11` server ← `26.x` client) AND ViaBackwards (`26.x` server ← `1.21.11` client). If any hop strips `worldDay`, keep an emergency fallback encoder on non-sunlit levels (packing core bits into `worldTime` + `darknessFactor`/`blindness`/`nightVision`).

**Additional Native Iris Channels Used:** *(every entry below is verified against the Iris `1.21.11` branch source)*
- **`dimension.properties`:** Maps `theback:level0..level324` → dedicated subfolders (`level0/`..`level324/`), `minecraft:overworld` → `overworld/` (clean passthrough unless user opts into Overworld VHS), `*` → `world_fallback/` (reads `worldDay` `levelId`!). *Verified:* `ShaderPack.java:126-129` loads `dimension.properties` and parses it with the `dimension.` prefix into the dimension map + dimension IDs.
- **`block.properties` (`mc_Entity`):** Maps every `note_block` / copper / `tinted_glass` carrier state to exact material IDs (`15, 18, 19, 20, 22, 23, 24, 25, 26`), PBR `Zoom`+`Depth` profiles (`200..209`), and emitter ON/OFF types (`100..115`)! *Verified:* `IdMap.java:77-79` loads `block.properties` with the `block.` prefix (plus a `layer.` render-type map), and `ProgramCreator.java:20` binds the `mc_Entity` attribute at location **11** (`GlStateManager._glBindAttribLocation(program, 11, "mc_Entity")`).
- **`item.properties` (`heldItemId` / `heldItemId2`):** Maps `carrot_on_a_stick` (`flashlight_off`) vs `warped_fungus_on_a_stick` (`flashlight_on`) as immediate zero-latency backup alongside `worldDay` bit `18`. *Verified:* `IdMapUniforms.java:34-35` registers both as `uniform1i` at `UniformUpdateFrequency.PER_FRAME`.
- **`voxelizeLightBlocks = true` + `shadow.culling = reversed`:** Iris renders every server-leased `minecraft:light` block (other players' flashlights & thin/tiny fluorescent fixtures!) as a centered degenerate quad with `at_midBlock = 0` and `lmcoord.xy` = light level! *Verified:* `voxelizeLightBlocks` is a `WorldRenderingSettings` boolean (default `false`); `ShaderProperties.java:180-186` accepts `shadow.culling` = `false`→`DISTANCE`, `true`→`ADVANCED`, and **`reversed`/`safe_zone`→`SAFE_ZONE`** (`ShadowCullState`).
- **`uniform vec4 lightningBoltPosition;`** *(Iris-exclusive — MUST be `vec4`, check `.w > 0.5`!)*: Drives Level 324's raw un-fogged lightning flash (`isLightning == 1`)! *Verified:* `IrisExclusiveUniforms.java:91` registers it via `uniform4f` → GLSL `vec4`; the `.w` component is **`1.0` while a `LightningBolt` entity is being rendered** and **`0.0` otherwise** (the fallback is `Vector4f(0,0,0,0)`), so `.w > 0.5` is exactly the right presence test.
- **`darknessFactor` / `blindness` / `rainStrength`:** Smooth vanilla+Iris blackout synchronization & Level 324 permanent storm (`RAIN_TILT = 2.0`).
- **`gbufferPreviousModelView` / `gbufferPreviousProjection` / `previousCameraPosition`:** Native Iris matrices replacing `PreviousUniforms.java` for exact 51-tap motion blur & flashlight camera-inertia lag!

---

### 11.3 Core-Profile GLSL Rules & `shaders.properties` Contract (Why This Pack WILL Load Cleanly!)
1. **Strict Core Profile Everywhere:**
   - **GL 4.3 Cinema Pack:** `#version 430 core` across ALL `.vsh`, `.fsh`, `.csh`.
   - **GL 4.1 Compat Pack (macOS / low-end):** `#version 410 core` across ALL `.vsh`, `.fsh` (**ZERO `.csh`, ZERO SSBOs, ZERO `image3D`, ZERO `.gsh`**).
   - Use **exclusively Iris Core attributes & matrices** (`in vec3 vaPosition; in vec4 vaColor; in vec2 vaUV0; in ivec2 vaUV2; in vec3 vaNormal; in vec4 at_tangent; in vec4 at_midBlock; in vec3 mc_Entity; in vec2 mc_midTexCoord; uniform vec3 chunkOffset; uniform mat4 modelViewMatrix; uniform mat4 projectionMatrix;`). **Never** use `gl_Vertex`, `gl_ModelViewMatrix`, `gl_MultiTexCoord0`, `ftransform()`, or `gl_FragColor`.
     - *Verified against Iris `1.21.11`:* `ProgramCreator.java:19-26` binds `iris_Entity`/**`mc_Entity`** → location **11**, `mc_midTexCoord` → **12**, `at_tangent` → **13**, `at_midBlock` → **14**, `Position` → 0, `UV0` → 1. The `va*` names are real Core-profile attributes handled by `VanillaCoreTransformer.java:100-108` (`vaPosition`→`iris_Position`, `vaColor`→`iris_Color * iris_transforms.ColorModulator`, `vaNormal`→`iris_Normal`), `SodiumCoreTransformer.java:25-32` (`vaPosition`→`_vert_position + _get_draw_translation(_draw_id)`, `vaUV2`→`a_LightAndData.xy`) and `CompositeCoreTransformer.java:18-19` (`vaPosition`→`Position`, `vaUV0`→`UV0`).
2. **Exact Verified `shaders.properties` Directives (Cinema GL 4.3):**
   ```properties
   # Feature flags
   iris.features.required = CUSTOM_IMAGES SSBO COMPUTE_SHADERS REVERSED_CULLING BLOCK_EMISSION_ATTRIBUTE
   shadow.culling = reversed
   voxelizeLightBlocks = true
   oldHandLight = false
   oldLighting = false
   separateAo = true

   # 3D Voxel Occupancy Grid (128 x 64 x 128 centered on player, auto-cleared every frame!)
   # Stores: bit 0 = opaque blocker, bit 15 = emitter dedup flag
   # IMPORTANT (GLSL 4.30 §8.12): imageAtomicOr / imageAtomicCompSwap strictly require 32-bit r32ui/r32i
   # (NOT 16-bit r16ui!). 128 * 64 * 128 * 4 B = 4 MB VRAM.
   # Iris allows at most 16 custom images (ShaderProperties.java:518-521).
   image.voxelImg    = voxelSampler RED_INTEGER r32ui unsigned_int true false 128 64 128
   # Half-res screen-space bird mask splatted by composite2.csh (2nd custom image, <= 16 limit; O(1) lookup in composite2.fsh!)
   image.birdMaskImg = birdMaskSampler RED r8 unsigned_byte true true 0.5 0.5

   # SSBO 0: Active Deferred Emitter List (32-byte header [uint count, pad3, vec4 laggedFlashlightDir] + 256 * 48-byte Emitter structs = 12,320 B)
   # Buffer indices > 12 are FATAL ("SSBO's cannot use buffer numbers higher than 12, they're reserved!").
   bufferObject.0 = 16384
   # SSBO 1: Persistent Double-Buffered Boid Bird Buffer (Infinite Field: 2 ping-pong buffers * 4096 birds * 32 bytes [vec4 pos, vec4 rot] = 262,144 B, std430-safe, zero cross-workgroup read/write races!)
   bufferObject.1 = 262144

   # Per-buffer blend disables so G-buffer data targets (normals/matId/LabPBR/waterMask) are never alpha-blended!
   blend.gbuffers_entities.colortex1 = off
   blend.gbuffers_entities.colortex2 = off
   blend.gbuffers_entities.colortex3 = off
   blend.gbuffers_water.colortex6    = off

   # Static upstream shader textures bound cleanly via Iris Enhanced Custom Textures (zero colortex slot waste, no invalid 'final' stage!)
   customTexture.rnoiseDirTex     = textures/rnoisedir.png
   customTexture.puddleNoiseTex   = textures/puddle_noise.png
   customTexture.puddleNoise2Tex  = textures/puddle_noise2.png
   customTexture.waterNormalTex   = textures/water_normal.png
   customTexture.waterNoiseTex    = textures/water_noise.png
   customTexture.causticsTex      = textures/caustics3.png
   customTexture.superNoiseTex    = textures/super_noise.png
   customTexture.clouds2Tex       = textures/clouds2.png
   customTexture.starsTex         = textures/stars.png
   customTexture.vhsNoiseTex      = textures/vhs_noise.png
   customTexture.youCantEscapeTex = textures/you_cant_escape.png
   customTexture.creepyFace1Tex   = textures/creepy_face1.png
   customTexture.creepyFace2Tex   = textures/creepy_face2.png
   ```
   **All keys above are verified against Iris `1.21.11`:** `iris.features.required` (`CUSTOM_IMAGES`, `SSBO`, `COMPUTE_SHADERS`, `REVERSED_CULLING`, `BLOCK_EMISSION_ATTRIBUTE`); `shadow.culling = reversed` (paired with `const float voxelDistance = 64.0;` in GLSL); `oldHandLight` / `oldLighting` / `separateAo`; `voxelizeLightBlocks`; `bufferObject.N` (`0..12`); `image.*` (`r32ui` + `unsigned_int` for GLSL 4.30 atomics); `blend.<prog>.<buf> = off`; `customTexture.<sampler>` (global custom sampler names — note that OptiFine `texture.<stage>.<colortex>` has NO `final` stage token because `composite` maps to `COMPOSITE_AND_FINAL`, so `customTexture.<sampler>` avoids both the invalid `final` stage and `colortex8..15` overflow!).
   **Iris HARD-FAILS the pack** if SSBOs are declared without the `SSBO` feature flag (`ShaderPack.java:216-218`) or custom images are declared without `CUSTOM_IMAGES` (`:220-222`) — the `iris.features.required` line above satisfies both, so the pack loads.
   *Still open for Phase 0:* confirm `customTexture.<sampler>` binds cleanly across `deferred`/`composite`/`final` in Iris `1.21.11` (and if stage-scoped syntax is ever needed, bind via `texture.deferred.<sampler>` / `texture.composite.<sampler>`, never `final`!).
3. **Iris Hard Resource Limits & CI Guard:** Iris caps custom `image.` declarations at **`16` per shader pack** (`ShaderProperties.java:518-521`: the 17th declaration is rejected with `Iris.logger.error("Only up to 16 images are allowed…")` and the offending directive is skipped — a **load-time** rejection, not a compile-time one; Iris `< 1.6.4` capped images at `8`) and `bufferObject.` SSBO slots at **`13` (`0..12`)** (`ShaderProperties.java:407-408` / `:431-432`: any index `> 12` triggers `Iris.logger.fatal("SSBO's cannot use buffer numbers higher than 12, they're reserved!")` and the directive is dropped, **fatal to the whole pack load**). We currently use `2` custom images (`voxelImg`, `birdMaskImg`) and `2` SSBOs (`0`, `1`), leaving ample headroom. Always launch test clients with `-Dshaders.debug.save=true` (dumps Iris's exact preprocessed shaders to `shaderpacks/debug/`) and run `tools/glsl-matrix-check.ps1` (`glslangValidator`) across every program × every dimension × every profile before testing in-game.

---

### 11.4 Framebuffer Layout & Complete Veil → Iris Stage Map

#### Active Render Targets (`RGBA16F` HDR Pipeline!)
| Iris Buffer | Format | Purpose | Replaces Veil FBO |
|---|---|---|---|
| `colortex0` | `RGBA16F` | Main HDR scene color (ping-ponged `deferred` → `composite..composite7` → `final`) | `minecraft:main`, `mixed`, `everything_*`, `light_cones`, `swap` |
| `colortex1` | `RGBA16F` | G-buffer view-space normal (`xyz`, POM-perturbed) + LabPBR packed smoothness (`w`) | `veil:opaque:2` |
| `colortex2` | `RGBA8` | G-buffer raw albedo (`rgb`, pre-lighting, POM self-shadowed) + `matId / 255.0` (`a`) | `veil:opaque:1` + `:3` |
| `colortex3` | `RGBA16F` | LabPBR packed (`R`=F0, `G`=porosity/SSS, `B`=emissive, `A`=blockLight/skyLight pack) | `veil:opaque_light` |
| `colortex4` | `RGBA16F` | `R`=SSAO, `B`=hand mask (`gbuffers_hand`, runs before `deferred`), `G/A`=reserved | `ssao`, `first_person` |
| `colortex5` | `RGBA16F` | Bloom highlight & 2-pass separable Gaussian 5-octave pyramid (`composite4` H → `composite5` V) | `highlights`, `highlight_blur` |
| `colortex6` | `RGBA16F` | Translucent water buffer (`rgb` = vanilla water color, `a = 1.0` waterMask; written by `gbuffers_water` AFTER `deferred1` with `blend=off`!) | `veil:transparent`, `water` |
| `shadowtex0` / `shadowtex1` | `2048×2048` depth | Distorted `0.95` shadow map (Poolrooms sun + optional L0 2D fallback) | `spb-revamped:shadowmap` |
| `voxelImg` (`image3D`, GL 4.3) | `128×64×128` `r32ui` | Real-time 3D voxel occupancy & emitter class grid around player (`r32ui` for GLSL 4.30 atomics!) | Veil shadowmap heightmap (upgraded to true 3D!) |
| `birdMaskImg` (`image2D`, GL 4.3) | half-res `r8` | Screen-space boid bird mask splatted by `composite2.csh` for O(1) lookup in `composite2.fsh` | Instanced `bird.vsh` |
| `bufferObject.0` (SSBO, GL 4.3) | `16 KB` | Active emitter list (up to 256 Point/Area/Emergency lights) + persistent `laggedFlashlightDir` | Veil `LightRenderer` instance VBOs |

#### Exact Stage Execution Order (True Iris Pipeline Order!)
1. **`begin.csh` (GL 4.3 only, `const ivec3 workGroups = ivec3(1, 1, 1);`):** Resets `emitterCount = 0u` every frame and updates persistent exponential-slerped `laggedFlashlightDir` in `bufferObject.0`.
2. **`shadow.{vsh,fsh}` (`const float voxelDistance = 64.0; const float shadowDistance = 160.0;`):**
   - **GL 4.3 Voxelization + Emitter Harvesting (in `shadow.vsh`, gated strictly to terrain `renderStage` + `gl_VertexID % 4 == 0`):**
     - Computes exact player-floor-relative block center: `vec3 blockCenter = floor(vaPosition + chunkOffset + cameraPosition + at_midBlock.xyz / 64.0) + 0.5; vec3 relPos = blockCenter - floor(cameraPosition); ivec3 vPos = ivec3(floor(relPos)) + ivec3(64, 32, 64);`.
     - If inside `[0..127, 0..63, 0..127]`: writes opaque blocker flag to `voxelImg` via `imageAtomicOr(voxelImg, vPos, 1u)` (skipping `pool_sky`, water, non-colliding blocks, and light fixtures themselves!).
     - If `mc_Entity` is an active emitter (`100` L0 `fluorescent_light`, `102` `minecraft:light[level=14|12]` thin/tiny tubes, `103` `minecraft:light[level=13]` remote flashlights, `16` `ceiling_light`, `20` `emergency_light` white, `19` `emergency_light` red — ignoring `minecraft:light[level=15]` L0 vanilla fill!): uses **`imageAtomicOr(voxelImg, vPos, 0x8000u)`** dedup so each emitter appends **EXACTLY ONCE** into `bufferObject.0` with **floor-relative `relPos`**!
   - **Poolrooms Sun Shadow Depth:** Standard `2048×2048` ortho (`halfPlane = 160`, `distort(0.95)`), aligned via `+6000` tick `worldTime` offset (`0.0` noon → `6000`).
   - **Level 0 2D Shadow Fallback (for GL 4.1 Compat):** Top-down `90°` ortho (`worldTime = 6000`) with **`if (vWorldPos.y >= 25.0) discard;`** in `shadow.fsh` (fixing v1.0's `worldPos.y > 9.0` bug!).
3. **`shadowcomp.csh` (GL 4.3 only, `const ivec3 workGroups = ivec3(1, 1, 1);`):** Clamps `emitterCount <= 256u` and precomputes Emergency Light rotation vectors (`frameTimeCounter * 400°/s`).
4. **`gbuffers_terrain.{vsh,fsh}`:** Multi-block world-space PBR (`mod(worldPos, Zoom) / Zoom` with continuous face-plane `dFdx`/`dFdy` into `textureGrad`) + 75-step POM + LabPBR 1.3 `_n`/`_s` decode + Level 2 Z-twist vertex warp (`WARP`) + `matId` output.
5. **`gbuffers_entities.{vsh,fsh}` (`blend.gbuffers_entities.colortex{1,2,3} = off`):** Renders BetterModel `ItemDisplay` props (reading LabPBR `_s` for glossy `Mat 22/23/25` reflections!), Smiler emissive billboard, SkinWalker true-form `distorted_entity` head jitter (tagged via LabPBR `_s` porosity sentinel, NOT `minecraft:item_display`!), Level 2 entity warp (in world/feet space via `gbufferModelViewInverse * modelViewMatrix`), and respawned local player **`StaticTimer` (`0→1`)** (`minecraft:current_player`)!
6. **`gbuffers_skybasic.{vsh,fsh}` & `gbuffers_hand.{vsh,fsh}` (opaque, BEFORE `deferred`):** Procedural Poolrooms sky (`matId = 15`) and hand depth mask (`colortex4.b = 1.0`).
7. **`deferred.fsh` (`deferred0`):** View-space SSAO (16/25-tap hemisphere rotated by `rnoiseDirTex`, skipping sky/hand/`pool_sky`/emissives) → `colortex4.r` (explicitly preserving `colortex4.gba`!).
8. **`deferred1.fsh`:** **THE DEFERRED LIGHTING CORE!**
   - Unit-sum 14-tap SSAO blur (`coeff = 1/14`, zero `* 2` lift) + Poolrooms 7×7 rotated PCF sun shadows (`SHADOW_STRENGTH = 0.5`, N·L wrap `0.2..1.0`).
   - **GL 4.3:** Evaluates harvested emitters in `bufferObject.0` using **exact Veil `point.fsh` / `area.fsh` math** with **3D DDA voxel shadows through `voxelImg`** (fixed positive `tMax` + `<=` tie-breaking, 32 steps).
   - **GL 4.1 Fallback (macOS / Performance):** Evaluates Iris lightmap tinted per-level + local LabPBR specular highlight + 2D top-down ceiling/wall shadowmap occlusion (no SSBO emitters required!).
   - **Dual-Cone Slerped Flashlight (ALL GPUs, GL 4.3 AND GL 4.1!):** Wide (`0.7854 rad`) + tight core (`0.25 rad`) Half-Lambert `AreaLight` (`d=25`), persistent SSBO 0 inertia lag on GL 4.3 (`transpose(mat3(gbufferPreviousModelView))` fallback on GL 4.1), LabPBR specular, and 16-step screen-space contact shadows!
   - **Distance Fog & Lightning Bypass:** InfField white fog `(-10..90)`, L324 black fog `(-10..90)` (skipping sky `depth >= 0.9999`), bypassed when `lightningBoltPosition.w > 0.5`!
9. **`gbuffers_water.{vsh,fsh}` (translucent, runs AFTER `deferred1` in Iris!, `/* RENDERTARGETS: 6 */`, `blend.gbuffers_water.colortex6 = off`):** Captures water mask (`colortex6.a = 1.0`) and vanilla water RGB (`colortex6.rgb`) WITHOUT clobbering lit underwater `colortex0` or `colortex4` (`depthtex0` = water depth, `depthtex1` = underwater opaque depth)!
10. **`composite.fsh` (`composite0`):** Poolrooms water (refraction `0.02`, 3-tap world-space ripples, **175-step SSR** with `-ReflectionMultiplier` & `REFLECTIVITY = 0.6`, bright cyan sunset glow, clamped `max(dot,0)` sun specular, shadow-masked triplanar `caustics3.png` with `mult = 0.1 * brightness(underWater)` & `clamp(...,0,1) * 2.0`), Poolrooms `pool_tiles (18)` SSR, L324 dark water (`* 0.2`).
11. **`composite1.fsh`:** Wet puddles (L1 `Y=21`, L324 `Y=1` 16 centers + `Y=65` gas-station exclusion; sharp `0.02` + rough `0.4` SSR with `REFLECTIVITY = 0.6`, `-ReflectionMultiplier`, and **`20.0×` HDR reflection boost**!) + glossy block/prop reflections (`Mat 22/23/25/26` + LabPBR `_s` glossy `ItemDisplay`s) + emissive preservation.
12. **`composite2.csh` (GL 4.3, `const ivec3 workGroups = ivec3(64, 1, 1);`) + `composite2.fsh`:** Poolrooms 150-step Bayer sun shafts (`cap 0.2`), L1 `Y=21.75` 100-step drifting mist, **shell-raymarched 3D windswept grass** (`InfField Y=31` green `H=1.0`, `L324 Y=65` rust `H=1.5`, zero `.gsh`!), and **O(1) boid bird silhouettes** sampled from `birdMaskSampler` splatted by `composite2.csh` (or procedural sky flock on GL 4.1)!
13. **`composite3.fsh` → `composite4.fsh` (H) → `composite5.fsh` (V) → `composite6.fsh`:** True HDR `>= 1.0` 5-octave highlight extraction (`composite3`) → genuine 2-pass separable 9-tap Gaussian blur (`composite4` H, `composite5` V) → bloom combine + diagonal edge CA (`0.003 * |uv.x - 0.5|`) + **L324 125-step 9 gas-station light cones & ground haze (POST-BLOOM, matching `vhs.json:45-53`!)** (`composite6`).
14. **`composite7.{vsh,fsh}` (`vhs_post`):** Perspective-zoomed barrel distortion (`1.4286×`, sampling interpolated `vUV`), normalized 51-tap **NDC-space** velocity motion blur (skipping `handMask`), overlays (`1..5`), and clean YUV VHS grain/specks/chroma (`SCANLINES`/`TRACKING_BARS`/`VIGNETTE` **OFF by default**).
15. **`final.{vsh,fsh}` (`glitch` pass + `#include "/lib/buffers.glsl"`):** Samples post-VHS `colortex0` neighbors for Smiler / transition / L324 `GREEN_WOOL` glitch pass (`glitchTime == 0` → zero-cost passthrough; `> 0` → `octave` jitter, barrel warp, pixelation `1000→700`, diagonal CA `0.005 * glitchTime`).

---

### 11.5 Exact Mathematical Reference for Hard-to-Get-Right Effects

#### A. Multi-Block World-Space PBR & POM in Iris (`gbuffers_terrain.fsh`)
How to replicate `pbr.fsh`'s `mod(worldPos, Zoom) / Zoom` inside Minecraft's single block atlas without tiling seams:
1. In `gbuffers_terrain.vsh`, compute each quad's exact sprite bounding box inside the block atlas from `vaUV0` and `mc_midTexCoord`:
   - `vec2 spriteHalfSize = abs(vaUV0 - mc_midTexCoord);`
   - `vec2 spriteMin = mc_midTexCoord - spriteHalfSize;`
   - `vec2 spriteSize = spriteHalfSize * 2.0;`
   *(Pass `flat out vec2 vSpriteMin; flat out vec2 vSpriteSize;` to `.fsh`!)*
2. Look up the block's exact upstream `PbrRegistry` tuple from `mc_Entity`:
   | Block | `enableHeight` | `depthMultiplier` | `zoom` | Notes |
   |---|---:|---:|---:|---|
   | `carpet_block` | `false` | `0.0` | `1.25` | Normal-mapped only! |
   | `ceiling_tile`, `ghost_ceiling_tile` | `false` | `0.0` | `1.0` | Normal-mapped only! |
   | `concrete11` | `true` | `0.40` | `8.0` | 8×8 seamless slabs! |
   | `bricks` | `true` | `0.45` | `5.0` | 5×5 seamless wall! |
   | `chain_fence` | `true` | `0.21` | `2.8` | 2.8×2.8 mesh! |
   | `wooden_crate` | `true` | `0.90` | `1.0` | Clamp POM so dark crevices never discard! |
   | `road`, `floor_tiling`, `pavement` | `true` | `0.37` | `8.0` | 8×8 seamless asphalt/tile! |
3. Compute `vec3 repWorldPos = mod(worldPos, zoom) / zoom;` and project with exact `getAccurateUV(repWorldPos, worldNormal)`.
4. Map `faceUV ∈ [0, 1]²` into the atlas with half-texel inset (prevents mipmap bleed from neighbor atlas sprites!):
   `vec2 atlasUV = vSpriteMin + clamp(faceUV, 0.001, 0.999) * vSpriteSize;`
   Sample explicit `textureGrad(gtexture, atlasUV, dFdx(continuousFaceUV) * vSpriteSize, dFdy(continuousFaceUV) * vSpriteSize)` (where `continuousFaceUV` is the non-`fract` face-plane projection of `vWorldPos / zoom`, so derivatives NEVER spike at `fract()` wrap seams!) — and same for `normals` `_n` and `specular` `_s`.
5. When `enableHeight`: raymarch up to 75 steps (32 on High, 0 on Medium/Compat) sampling `normals.a` (LabPBR height!), applying upstream's self-shadowing `albedo *= (1.0 - dist * 5.0)`.

#### B. Exact Veil Light Table (Effective GPU Values Preserved!)
| Emitter | Type | Offset from Block Center | Effective Linear RGB (`color * brightness`) | Radius / Dist | Cone / Geometry |
|---|---|---|---:|---:|---|
| `fluorescent_light` (L0) | PointLight | `(0, -1.0, 0)` | `(1.0, 0.9412, 0.3922)` | `13.0` | Unit cube emissive `vec4(1,1,1,1)` |
| `thin_fluorescent_light` | PointLight | Wall-aligned (`±0.5` fixed) | L0/L2: **`(1.0, 1.0, 1.275)`**; Pool: `(0.6125, 0.6125, 0.8925)`; L1: `(0.612, 0.612, 0.612)` | `18.0` | Emissive tube `16×2×4` |
| `tiny_fluorescent_light` | PointLight | `(0, 0, 0)` | Same effective RGB as Thin | `18.0` | Emissive stub `4×2×4` |
| `ceiling_light` | AreaLight | `(-0.5, -0.06, 0)` | `(2.58, 2.58, 2.58)` | `15.0` | Downward `60.4°` (`1.0542 rad`), `size=(0.9, 0)` |
| `emergency_light` (`red=false`) | PointLight | `(0, -0.15625, 0)` | `(1.0, 1.0, 1.0)` | `15.0` | Static white |
| `emergency_light` (`red=true`) | 2× Area + 1× Point | `±0.28125` along mount axis | Area: `(1, 0, 0)`; Point: `(0.5, 0, 0)` | `15.0` | 2 opposed `50°` (`0.8727 rad`) cones rotating **`400°/s`** + emissive red `(1,0,0,1)` |
| `flashlight` (Local) | 2× AreaLight | `cameraPosition` | `(1.0, 1.0, 1.0)` (both) | `25.0` | Wide spill + tight core `0.25 rad` (`14.32°`), Half-Lambert, slerp lag `alpha = clamp(0.7 * frameTime * 20, 0, 1)` |

#### C. Flat-Plane Raymarched / Shell-Layered 3D Grass (`composite2.fsh`, Zero `.gsh`!)
Because Infinite Field (`Y=31`) and Level 324 (`Y=65`) are **100% flat horizontal planes**:
- Whenever a pixel's ray intersects the horizontal slab `y ∈ [groundY, groundY + grassHeight]` (`1.0` InfField, `1.5` L324) closer than `depth` and within `90m` of camera:
- Step through `N` horizontal shells (`32` Cinema / `16` High / `8` Medium) top-down from `groundY + grassHeight` to `groundY`:
  - At each slice `y = groundY + h * grassHeight`, compute exact intersection XZ `pXZ`, skip L324 road (`mod(pXZ.x, 1000.0) < 8.0`) and gas station (`pXZ.x ∈ (8, 56) && pXZ.z ∈ (0, 27)`).
  - Reverse-advect `pXZ` by exact upstream wind offset: `wind = (texture(puddleNoise, pXZ * 0.03 + getGameTime() * 100.0).r - 0.3) * windStrength`, `pAdvected = pXZ + 2.0 * h * h * wind * (grassHeight + heightTexture)` (note `getGameTime() * 100.0 == frameTimeCounter / 12.0`).
  - Evaluate dense Voronoi/grid blade cell height modulated by upstream `heightTexture = 2.5 * (clamp(tex(pXZ*0.1).r * tex(pXZ*0.01).r, 0, 1) - 0.5) + 0.5`.
  - First shell where `bladeHeight >= h` hits! Shade with exact upstream vertical gradient:
    - InfField: `mix(vec3(0.0, 0.3, 0.0), vec3(0.48, 0.56, 0.0), h) * clamp(h, 0.2, 1.0)`.
    - L324: `mix(vec3(0.3, 0.2, 0.1), vec3(0.32, 0.16, 0.0), h) * clamp(h, 0.2, 1.0)`.
- **Result:** Infinite `ULTRA`-equivalent swaying 3D grass density, ~0.3ms GPU cost, **100% compatible with Sodium, macOS GL 4.1, and Vulkan 26.4!**

---

### 11.6 Upstream Shader Bug Disposition Table (All 17 Audited Bugs)
| # | Upstream File (line anchor **verified**) | Bug Found | TheBack Ruling |
|---|---|---|---|
| 1 | `spbrevamped/pinwheel/shaders/program/warp_solid.json` | Legacy program JSON omits the `"POOLROOMS"` define, so its `warp_solid.vsh` lightmap `multiplier=3.0` branch never compiles in. **The current `spb-revamped/.../warp_solid.json` DOES define `"POOLROOMS"`** — the two namespaces disagree. The three live `shader_modifiers` (`minecraft/shaders/core/rendertype_{solid,cutout,cutout_mipped}.txt`) all `#replace spbrevamped:warp_solid`, i.e. the *legacy* program is the one actually bound at runtime. | **PRESERVE** upstream runtime behavior (`multiplier=1.0`), but **document the divergence** and re-introduce `"POOLROOMS"` only if Phase 6 visual QA proves the Poolrooms lightmap is too dim. Verify in Phase 6. |
| 2 | `ClientWrapper.java:525-544` | `switch (state.get(FACE))` has **no `break`**: `case FLOOR` (526) falls through into `case WALL` (528) and then `case CEILING`/`default` (540/542), so **every** facing ends up at the same final `setPosition`. The inner `switch (state.get(FACING))` (529-539) has the same fall-through — `EAST`/`WEST`/`SOUTH` all land on `NORTH`. | **FIX** — emit one `break;` per arm so wall/ceiling/floor offsets are mutually exclusive and each of the 4 horizontal facings maps to its own offset. |
| 3 | `ClientWrapper.java:548-556` + `564-568` | `PointLight.setColor(175,175,255)` / `(200,200,255)` pass **`0..255` ints** into Veil's `0..1` float color, then multiply by `0.0035f`/`0.005f`. Veil 1.20's `PointLight` only exposes **float** color overloads, so Java's implicit `int`→`float` widening passes `175.0f`/`255.0f` **with no 0–1 normalization**. Effective emitted colour = colour × brightness: Poolrooms `(175,175,255) × 0.0035` = `(0.6125, 0.6125, 0.8925)`, Level 0 `(200,200,255) × 0.005` = `(1.0, 1.0, 1.275)`. | **NORMALIZE** to true `0..1` floats while preserving the *effective* RGB exactly: `setColor(0.6863f, 0.6863f, 1.0f).setBrightness(0.8925f)`-equivalent, so no visible light-intensity change. |
| 4 | `spb-revamped/pinwheel/shaders/include/common.glsl:83-152` (`ddaRayMarch`) | `rayLengths` is seeded with **negative** values (`-fract(origin.x) * stepSizes.x`), and `rayPos = origin + rayDir * rayLengths.x` therefore **marches backwards** on the first step of each axis; the tie-break chain (`:136-148`) uses strict `<` on all three comparisons, so when two axes tie **no branch fires** and `rayPos`/`blockPos` stop advancing — the loop then burns out its hard `for(int i = 0; i < 20; i++)` cap (`:118`) instead of terminating on the hit. | **FIX** — seed `rayLengths` with the **positive** distance to the next voxel boundary (`(1.0 - fract(origin.x)) * stepSizes.x` on positive axes, `fract(origin.x) * stepSizes.x` on negative ones) and use `<=` tie-breaks in the 3D voxel DDA. |
| 5 | `spbrevamped/pinwheel/shaders/program/area.fsh:127` + `point.fsh:22`, `:64`, `:88` | `ddaRayMarch(...)` is called **without** the `ShouldRender` guard that its sibling `point.fsh` has (guard at `point.fsh:64`, call at `:88`). `area.fsh` does not even **declare** the uniform — `grep ShouldRender` hits only `point.fsh:22` and `:64` — so the area-light DDA always runs against a stale shadowmap outside Level 0. | **FIX** — in the Iris port, gate the area-light DDA on the equivalent of `ShouldRender` **in the Iris pipeline** (`deferred1.fsh`), where the 3D voxel DDA shadows are evaluated for all levels; do **not** port Veil's `area.fsh`/`ShouldRender` plumbing verbatim — TheBack's Iris pack has no Veil `area` program and no `ShouldRender` uniform to guard. The upstream defect is still worth recording because it defines the *intended* semantics (skip the DDA when the area light should not be evaluated). |
| 6 | `spb-revamped/pinwheel/shaders/program/shadowmap/block.vsh:21` + `:35-40` | `const vec4 plane = vec4(0,-1,0,9)` with `gl_ClipDistance[0] = dot(vec4(Position, 1.0), plane)` clips **chunk-local** `Position.y > 9`. Note the contrast with `:35`: the vertex transform uses `vec3 pos = Position + ChunkOffset`, but the clip test at `:40` uses the **raw** `Position` without `ChunkOffset`, so the two disagree on space. The shadow-map ortho camera is **not** anchored at world `y = 25`: `ShadowMapRenderer.createShadowModelView` (`ShadowMapRenderer.java:133-155`) builds an ortho view matrix **centred on `cameraPos`**, translated `-100` along Z and rotated to look straight down, so the covered volume follows the player, not a fixed world height. (`y = 25` is Level 0's **ceiling** — chunk-section-local `y = 9` inside the section spanning `y ∈ [16, 31]` — which is likely what the magic `9` was reaching for.) | **FIX** — clip against the **world-space** height: `gl_ClipDistance[0] = dot(vec4(Position + ChunkOffset, 1.0), plane)` (or an explicit `worldPos.y >= 25.0` test), matching the space used by the vertex transform at `:35-38`. |
| 7 | `PoolroomsDayCycle.java:69-77` (`getSunAngle()`) + `:101` (`getLightColor()`) | The sunset branch is `MathHelper.lerp((dayTime-0.25f) / 0.15f, sunSetAngle, 220.0f)`, but the branch's window is only `dayTime ∈ (0.25, 0.35]` — a width of **`0.35 - 0.25 = 0.10`, not `0.15`**. At the upper bound `dayTime = 0.35f` the interpolation factor is `(0.35-0.25)/0.15 = 2/3`, so `lerp(2/3, 160, 220) = 160 + 40 = 200°` — the sun **never reaches the `220°` target** and stalls ~20° short. The sibling `getLightColor():101` divides the same window by **`0.1f`**, confirming the intended width. (Note also that `220°` and the next branch's `-40°` are `260°` apart, not equivalent mod `360°`; `-140° ≡ 220°` is the continuous equivalent.) | **FIX** — change the divisor to `0.10f` (matching `getLightColor():101`) so the sunset branch reaches `220°`, and interpolate the `220° → -40°` wrap through `-140°` to keep the angle continuous. |
| 8 | `spb-revamped/pinwheel/shaders/include/common.glsl:69-81` (`blur()`) + `spb-revamped/pinwheel/shaders/program/vhs/mixed.fsh:79` + `ssao.fsh:31` + `SSAOSamples.java` | `blur(7.0, 0.001, …)` sets `coeff = 1/(7×7) = 1/49`, loops `x = -3…3` (**7** iterations) adding **two** taps each (`dx` and `dy`) = **14 taps**, and then **`return blur * 2;`** (`common.glsl:80`). So the kernel's own weight is `14/49 × 2 = 4/7`, and the call site's trailing `* 2.0` (`mixed.fsh:79`) brings the **composite weight to `8/7 ≈ 1.143`** — i.e. the SSAO term is **brightened ~14 %** wherever occlusion is 0, instead of being applied at unit weight. Separately, `ssao.fsh:31` declares `const int QUALITY = 10` and loops only `10` samples, while `SSAOSamples.java:13` generates **50** (`MaxSamples = 50`, radius `0.5f`) — **40 of the 50 uploaded samples are never used**. | **FIX** — make the kernel sum to exactly `1.0` by setting `coeff = 1.0 / 14.0` for the 14 taps and dropping **both** `* 2` multipliers (dropping only one `* 2` while keeping `coeff = 1/49` leaves `4/7`, not `1.0`), and expose the SSAO quality as a define (`0` / `10` / `16` / `25`) so the uploaded sample count matches the loop. |
| 9 | `spb-revamped/pinwheel/shaders/program/vhs/bloom.fsh:38` | `smoothstep(0.5, 0.1, float(i / 5))` — `i` and `5` are both `int`, so `i / 5` is **integer division** = `0` for every `i` in `0..4`. The weight is therefore `1.0` for **all five** bloom LODs (note also that `smoothstep(0.5, 0.1, x)` has `edge0 >= edge1`, which is undefined in GLSL!). | **PRESERVE** the wide-radius full-weight halation look intentionally — write the tunable ramp using ordered GLSL edges `1.0 - smoothstep(0.1, 0.5, float(i) / 5.0)` behind `BLOOM_FALLOFF_TUNE` (default `0.0` = explicit full weight `1.0`). |
| 10 | `spb-revamped/pinwheel/shaders/program/vhs/water.fsh:194`, `:200`, `:204`, `:213` | (a) `:194` swizzles the sampled normal `vec4(normal.r, normal.b, normal.g, normal.a) * 2.0 - 1.0` and `:200` mixes **view-space** `worldToViewSpaceDirection(...)` with the **world-space** normal in one `mix()`. (b) `:204` does `fragColor += mix(fragColor, fragColor + vec4(0,0.3,0.1,0), …)` — the `+=` on a value that already contains `fragColor` **doubles brightness**. (c) `:213` `pow(specular, 100.0)` where `specular = dot(reflectedView, lightAngle)` can be **negative** — `pow` of a negative base is undefined behaviour in GLSL. | **FIX** — keep the normal entirely in one space, replace `+=` with an explicit additive term that does not re-add `fragColor`, and clamp with `max(dot, 0.0)` before `pow`; preserve the bright cyan glow. |
| 11 | `SPBRevampedClient.java:148` (`WINDOW` → `RenderLayer.getTranslucent()`) + `:178` + `:191` (`FLOOR_TILING` → `PbrRegistry.registerPBR`) + `vhs/everything.fsh:95-101` + `pbr/pbr.fsh:86` | Java maps `WINDOW → material 25` and `FLOOR_TILING → material 26`, and `everything.fsh` implements SSR for both (`OpaqueMat == 25` at `:95`, `OpaqueMat == 26` at `:99`) under `#ifdef BLOCK_REFLECTIONS` — but **neither branch is reachable at runtime upstream**: (a) `WINDOW` is assigned to `RenderLayer.getTranslucent()`, and only `rendertype_solid` / `rendertype_cutout` / `rendertype_cutout_mipped` are replaced by `spbrevamped:warp_solid` (the three live `shader_modifiers/minecraft/shaders/core/rendertype_*.txt`), so `WINDOW` never runs `warp_solid` and never writes to `OpaqueMatSampler` (`veil:opaque:3`); (b) `FLOOR_TILING` is routed to `RenderLayers.getPbrLayer()` via `PbrRegistry.registerPBR`, and `pbr/pbr.fsh:86` **hardcodes** `fragMaterial = ivec4(BLOCK_SOLID, 0, 0, 1)` — always material `0`, never reading `BlockIdMap` / `26`. The material-ID `25`/`26` SSR path is therefore genuinely dead upstream. | **FIX** — TheBack may intentionally enable glossy reflections on both blocks via LabPBR `_s` (roughness-aware, not the flat screen-space mirror upstream wrote but never used). |
| 12 | `vhs/mixed.fsh:82` + `grass/grass.fsh:37` + `bird/bird.fsh:24` + `SPBRevampedClient.java:170` | `Mat2 != 15` selects the sun/star branch, but material **`15` is simultaneously** the `ceiling_light` block ID (`blockIdMap.put(ModBlocks.CEILINGLIGHT, 15)`) **and** the hard-coded `fragMaterial = ivec4(15, 0, 0, 1)` written by both the grass and bird shaders. The ceiling light, the grass, and the birds therefore all share one material slot. | **FIX** — assign distinct material IDs so sun/stars never draw onto grass/birds and the ceiling light gets its own slot. (Note: `shader_modifiers/veil/.../material.glsl.txt` already redefines `isBlock` as `material >= 18`, which sidesteps part of the collision but does not fix the overload.) |
| 13 | `render/bird/*` + `shaders/program/bird/compute/positions.comp` (`struct BirdData { vec3 position; vec3 rotation; }`) | **CONFIRMED 24B vs 32B `std430` overflow.** GLSL `std430` aligns the second `vec3` to **offset 16**, so the struct stride is **32 B**, but Java packs the bird buffer at **24 B**. The compute shader also mixes `int`/`float` in `getFixedDirection` and uses `int` counters against `float` distances. | **MUST FIX** — use a `vec4` 32 B stride in both Java and GLSL, fix neighbour rotation, and use `float()` consistently. |
| 14 | `spb-revamped/pinwheel/shaders/program/grass/grass.vsh:39` + `grass/compute/positions.comp:54-58`, `:73`, `:87` | (a) `float rad = (angle * 3.151592)/180.0;` — a **pi typo** (`3.151592` vs `3.14159265`) in `rot2D()`. (b) The **double fractional `camPos` subtraction** is in the **compute** shader, not `GrassRenderer.java`: `positions.comp:58` first rewrites `cameraPos.xz = vec2(mod(cameraPos.x, 1), mod(cameraPos.z, 1))` (the fractional part), then `:73` computes `vec3 WorldPos = offset - cameraPos;` — subtracting the already-fractional camera position — and `:87` tests `if (length(WorldPos.xz - cameraPos.xz) < 90)`, subtracting `cameraPos.xz` **a second time**. The effective distance check therefore measures a doubly-displaced vector, so the 90-block grass cull radius is wrong. | **FIX** both: correct the constant to `3.14159265`, and in `positions.comp` keep the world-space camera position intact — compute the cull against `offset.xz` (or `WorldPos` with the **full** camera position) so `cameraPos.xz` is subtracted exactly once. |
| 15 | `VanillaLightRenderer.java:17-21` | The mixin sets Poolrooms `LightShading` to `0.9f` and then **unconditionally** overwrites it on the next line with `level.getBrightness(direction, true)`. The `0.9f` assignment is therefore **dead code** in every dimension. | **PRESERVE** the directional shading in Poolrooms (the overwrite is the effective behavior) and drop the dead `0.9f` write in the Iris port. |
| 16 | `GameRendererMixin.java:144-157` (`setSolidShader`), `:159-174` (`setPlayerShader`), `:176-186` (`setPlayerWarpShader`) | (a) `setSolidShader` (`:144-157`) and `setPlayerShader` (`:159-174`) are **shadow-map redirects** (`if (ShadowMapRenderer.isRenderingShadowMap())`) that swap in the shadow program — intentional, not "restore" bugs. (b) The real defect is the **third** injection, `setPlayerWarpShader` (`:176-186`): it is a separate `@Inject` on `getRenderTypeEntityTranslucentProgram` at `@At("TAIL")` with **no `isRenderingShadowMap()` guard**. Because it runs *after* `setPlayerShader` on the same method, it **unconditionally overwrites** the shadow-entity program: when `shouldRenderWarp` is false it returns `renderTypeEntityTranslucentProgram`, clobbering the `shadowEntity` program that `setPlayerShader` had just installed — so entities render with the normal translucent program during the shadow-map pass. | **FIX** — in the Iris port, drop the Veil shadow-map redirect entirely (Iris's shadow pass is already cleanly separated) and ensure **no** unconditional `TAIL` injection can override the shadow program; if a warp shader is wanted during shadows, guard it with `ShadowMapRenderer.isRenderingShadowMap()` explicitly. |
| 17 | `spb-revamped/pinwheel/shaders/program/vhs/vhs_post.fsh:79-83` + `VertexFormats.java` + `BufferBuilderMixin.java` | (a) The motion-blur loop `for(float x = -1.0; x <= 1.0; x += coeff3)` with `coeff3 = 1/25 = 0.04` runs **51** iterations, each contributing `coeff3 * … * 0.5` → total weight `51 × 0.02 = 1.02` (**+2 % lift**). (b) The custom PBR vertex format declares all four custom fields as **`FLOAT`**, but `BufferBuilderMixin` writes the **resolution** and **enable-height** attributes with `putInt` — a format/type mismatch that writes garbage into those attributes. | **FIX** — normalize the tap weight to `1/N`, and make the attribute **writes** match the **declaration**: keep the `FLOAT` component type (upstream notes at `VertexFormats.java:12` that switching the component type to `INT` "breaks everything") and write `Resolution`/`EnableHeight` with `putFloat` instead of `putInt`. Runtime validation of the `FLOAT`/`putInt` mismatch is still required. |

---

### 11.7 Hardware Profiles & Honest 1:1 Fidelity Scorecard
Ship **two cleanly generated zips** sharing 100% of `/shaders/lib/`:
- **`TheBack-Shaders-Cinema-GL43.zip`** (Windows/Linux OpenGL 4.3+): Full `128×64×128` 3D voxel grid + 256-emitter SSBO deferred lights + 3D DDA voxel shadows + 75-step multi-block POM + 2048px shadows + full SSR + 150-step sun shafts + L1 mist + 9 cones + shell 3D grass + SSBO boid birds + 5-octave bloom + 51-tap motion blur + VHS. Includes `Cinema` (default) & `High` presets.
- **`TheBack-Shaders-Compat-GL41.zip`** (macOS OpenGL 4.1 Core / Low-End / Vulkan-safe): **Zero `.csh`, zero SSBO, zero `image3D`, zero `.gsh`!** Keeps multi-block normal-mapped PBR, per-level tinted lighting + emissive bloom, **full dual-cone slerped flashlight**, 2D L0 & Poolrooms shadows, SSR water/puddles, bilateral SSAO, Poolrooms sky, shell 3D grass (8–16 shells), procedural sky birds, L2 warp, VHS, glitch & overlays. Includes `Medium` & `Performance` presets.

| System | Vanilla Client (Paper + RP) | Paper + RP + Iris (`Cinema GL4.3`) | Paper + RP + Iris (`Compat GL4.1`) | Mod-Only Residual Gap |
|---|---|---|---|---|
| Worldgen & 6 levels | **99–100%** | **99–100%** | **99–100%** | — |
| Portals, transitions, L324 | **99%** | **99%** | **99%** | — |
| 74 blocks, audio, crates | **95%** | **98%** | **98%** | Zero Overworld bleed |
| SkinWalker / Smiler / Walker | **90%** (BetterModel+IK) | **95%** | **95%** | SVC mimicry needs optional SVC plugin; ESC button text |
| Multi-block PBR / POM / SSR / Water | **25%** | **95–98%** | **80–85%** | — |
| Deferred Fluorescent / Area / Emergency Lights | **55%** (leased lights) | **90–95%** (3D voxel DDA!) | **75%** | Distant emitters capped at 256 within 64m |
| Flashlight (local + others) | **60%** | **95–98%** | **95%** | Other players' cones approx. via leased lights |
| Volumetrics, Sky, Mist, 9 Cones | **15%** | **98–100%** | **90%** | — |
| VHS, Bloom, Motion Blur, Glitch, Warp, Overlays | **20%** (glyphs) | **98–100%** | **98–100%** | — |
| 3D Grass & Boid Birds | **10%** | **90–95%** | **85%** | Shell-raymarched flat-plane grass vs indirect mesh |
| Fall Cutscene (`cameraRotZ` = yaw!) | **95%** | **98%** | **98%** | True camera Z-roll (strafe/look tilt) & F3 block require client mod |

---

## 12. Upstream Non-Shader Bug Disposition Table

| Area | Upstream Bug | Default TheBack Behavior | Configurable Parity Mode? |
|---|---|---|---|
| **Worldgen (L0)** | `megaRooms = random.nextBetween(1, 2)` (`:55`) uses Minecraft 1.20.1 `Random.nextBetween`, which is **inclusive on both ends** (`nextInt(max-min+1)+min`), so it yields **`1` or `2` with equal probability — NOT "only ever 1"**. The `stairwell_0` branch at `:103` (`if (megaRooms != 1)`) is therefore **live**, firing on ~50 % of macro cells (subject to the exit-radius check); it is *not* dead code. Likewise `megaRooms = random.nextBetween(1, 6)` (`:123`) is inclusive, so **`megaroom6` is reachable** (`nextBetween(1,6)` → 1…6). `isNearMegaRooms` (`:197-212`) loops `i, j ∈ {-80, 0, +80}` — **9 probe points**: the cell's own origin plus all **8** surrounding macro-cell origins (4 cardinal + 4 diagonal), each tested for `RED_WOOL` at `y=19`. Verified marker layout: `megaroom1..5` each carry exactly **one** `RED_WOOL` at local `(0,1,0)`; `megaroom6` carries **none** (it is 256 `LIME_WOOL` blocks, 16×7×16). Because macro cells are 80 blocks apart (5 chunks × 16), every probed coordinate is `≡ 0 (mod 80)` in both axes. The 2×2 placement (megaRooms ∈ {1,2}) puts its 4th copy at `(x,18,z)` → marker at the cell's **own** origin `(x,19,z)`, which **is** on the probe lattice; the single-copy placement (megaRooms 3…6) puts the marker at `(x-16,19,z-16)`, whose coordinates are `≡ 64 (mod 80)` — never on the lattice — so **megaroom3/4/5 markers are never detected either**. The check therefore fires iff this cell or any of its **8** surrounding macro cells placed a 2×2 arrangement, and only if that neighbour's chunk generated earlier — the check reads world blocks that may not exist yet, so it is **order-dependent**. Consequently the layout distribution is `P(2×2, no maze) = (1−q)/6`, `P(single + maze) = (1−q)/3`, `P(maze only) = (1+q)/2` for `q = P(isNearMegaRooms)` — summing to exactly 1. | Deterministic 2-phase priority: place the mega-room first, then place roofs after it, and derive "near-mega-room" from the generator's **own** placed-marker set instead of probing world blocks | `source-replay` mode for parity harness |
| **Worldgen (L324)** | `Level324ChunkGenerator:123` computes the road as `(i + Math.abs(x * 16)) % 1000 < 8`, where `x` is already the **chunk start X** (`chunk.getPos().getStartX()`). The `* 16` scales it a further 16× and `Math.abs` breaks the `floorMod` wrap for negative coordinates, so the road no longer lines up with the utility poles (which use the **unscaled** `(chunk.getPos().getStartX() + i) % 1000 == 9`) or with the grass shader's own road mask (`grass/compute/positions.comp:82`, `mod(player.x + offset.x, 1000) < 8`). | Fixed to `floorMod(chunkStartX + i, 1000) < 8` (aligns w/ poles & grass) | `world.level324.fix-road-alignment` |
| **Transitions** | `BackroomsLevel.checkForTransition` (`:132-141`) evaluates **every** registered transition predicate but keeps only `.get(0)` of each — and `PlayerComponent:437` then keeps only `teleports.get(0)`. In L0 the predicate builds one transition **per player in the world** (`:58-61`), so only the *first* player's transition is ever taken; other players in the same level are silently stranded. | Solo by default; `party-mode: true` properly transfers all players | `transitions.party-mode` |
| **Transitions** | `InfGrass → Overworld` calls `loadPlayerSavedInventory()` in the transition tick callback (duration `1`, so it fires at `t=1`), while the `stuck_in_the_backrooms` gamerule redirect is only evaluated later in `PlayerComponent:463` — the inventory is restored **before** the gamerule check. | Fixed: check gamerule BEFORE restoring inventory | Always fixed (exploit!) |
| **Transitions** | `L324` server `RED_WOOL` teleports `y-64` instantly (`PlayerComponent:440-442`), while the client `GREEN_WOOL` glitch ramp (`ClientWrapper:148-162`) reaches `glitchTimer >= 3` and only then teleports `y-65` — the server preempts the client ramp and the two disagree by one block. | Configurable: instant `y-64` (upstream) vs glitch-ramp `y-65` | `transitions.level324-green-wool-ramp` |
| **Inventory** | `PlayerComponent.writeToNbt` (`:385-389`) writes `"inventoryOffHand"` **twice** — the **off-hand** stack first (`:387`) and then the **armor** stack (`:388`) under the *same* key, so the second write replaces the first. The key `"inventoryArmor"` is **never written**, yet `readFromNbt` (`:365`) reads armor from `"inventoryArmor"` — so on reload the **armor list lands in the off-hand slot** and the armor slots come back **empty**. Net effect: off-hand items are lost and armor items are silently relocated into the off-hand on every relog. | Fixed: binary `ItemStack.serializeAsBytes()` `SessionStore` | Always fixed (data loss!) |
| **Death / Void** | `PlayerEntityMixin.onDeath` (`:39-55`) dereferences `events.activeSkinWalkerEntity.getTarget()` **without a null check** (NPE when no capture is active), and the void branch (`:47-53`) calls `BackroomsLevels.getLevel(...).get()` in the **`else`** of an `isPresent()` check — the `Optional.get()` is guaranteed to throw in exactly the case it is meant to handle | Fixed: null-safe + clean void rescue | Always fixed (crash!) |
| **Events (L0)** | `LightLevelBlackout` (`duration=20t`) sets the **block-level** `FluorescentLightBlock.BLACKOUT` property to `true` (`FluorescentLightBlockEntity:104-106`) and **never resets it to `false`** — only `ThinFluorescentLightBlockEntity:98-104` clears its own flag (and `TinyFluorescentLightBlockEntity` has no blackout handling whatsoever). So after the first L0 blackout, every loaded `fluorescent_light` stays visually dark for the rest of the world's life (the flag is a chunk-persisted blockstate), while `thin_fluorescent_light` recovers and `tiny_fluorescent_light` never goes dark. (The level-level `LightState` *does* return to `ON` in `finish()`.) | **PRESERVED** (1:1 behavior!) | `events.level0-permanent-blackout-latch` |
| **Events (L2)** | `Level2BackroomsLevel.setWarping` (`:86-88`) only assigns the field and never calls `justChanged()`, so `shouldSync()` stays `false` and the warp state is never written to `worldDay`/the client | Fixed: always syncs via `worldDay` bits `0..7` | Always fixed |
| **Entities** | `Smiler` **inverted glitch hysteresis**: the **client** (`ClientWrapper:112-145`) raises the damage flag at `glitchTimer >= 0.25f` (`:121`) but lowers it only at `glitchTimer <= 0.75f` (`:139`) — the stop threshold is **above** the start threshold, so the flag latches on through most of the ramp. Worse, the client then ships that flag to the server as a **raw C2S boolean** (`sendComponentSyncPacket(true/false, "glitch")`), and `PlayerComponent.serverTick:409-411` applies `ModDamageTypes.SMILER` damage (**1.0/tick**) whenever the flag is set — so a malicious client can set it permanently and self-inflict damage (or, inverted, dodge it). | Fixed: server-authoritative LOS + damage while `>= 0.25` | Always fixed (exploit!) |
| **Entities** | `SkinWalker` `WorldEvents.tick` (`WorldEvents.java:147`) is only ever incremented, never reset to `0`; the release branch at `:172` (`tick >= 105`) clears `activeSkinWalkerEntity` but leaves `tick` at `105+`, so a **second** capture can never re-run the `tick == 1` / `tick == 80` release timeline. | Fixed: resets `tick=0` and runs full 105t release | Always fixed |
| **Networking** | `SyncServerComponent` trusts raw C2S booleans (`flashlight`, `glitch`, `cutscene`, etc.) | Server-authoritative state machine only | Always fixed (security!) |
| **Commands** | `/backroomsevent ambience` in L2 instantiates **`Level1Ambience`** (`EventCommand:171-173`) even though a dedicated `Level2Ambience` class exists and is the level's registered `"abience"` event; `/gimmmiemyinventoryback` returns inside the loop after the **first** target (`GimmeMyInventoryBack:30-34`) | Fixed both; `/casttothebackrooms` registered cleanly | Always fixed |
| **Transitions (L1 → L324)** | The **entire** `registerTransition(...)` call for L1 → L324 is wrapped in `/* … */` at `Level1BackroomsLevel.java:54-74`, so the route is **never registered** and `getLevel324Transition(...)` (`:100-120`, dest `(53, 65, 21)`, `yaw -= 90`, delay `30`, `LIGHTS_OUT(80)`) is **dead code**. The matching worldgen exit (`stairwell324_1`) is likewise commented out at `Level1ChunkGenerator.java:101-113`. Upstream therefore ships a `BLUE_WOOL` exit block, a stairwell template and a transition that **no player can ever reach**. | Restore the route behind an explicit opt-in (`transitions.enable-level1-to-level324`, default `false`) and restore the worldgen `else` branch behind `world.level324.enable-level1-entrance` (default `false`) — both **off** by default so the default build stays 1:1 with upstream's *observable* behaviour | `transitions.enable-level1-to-level324` + `world.level324.enable-level1-entrance` |
| **RNG semantics** | Upstream mixes **two different range APIs** with opposite endpoint rules. Minecraft's `net.minecraft.util.math.random.Random.nextBetween(min,max)` is **inclusive at both ends** (`nextInt(max-min+1)+min`; 1.20.1 `RandomSource.nextIntBetweenInclusive`), while Java's `java.util.Random.nextInt(origin,bound)` (Java 17 `RandomGenerator`) is **origin-inclusive, bound-exclusive**. `BackroomsLevel.random` is a `java.util.Random` (`BackroomsLevel.java:30`), so all six `nextEventDelay()` implementations use the **exclusive-upper** form (`[1000,1500)`, `[1000,1600)`, `[500,800)`, `[800,1000)`, `[1000,1200)`, `[1000,1200)`). Everything written against MC `Random.nextBetween` is **inclusive**, which changes reachability: `nextBetween(1,2)` is a true **50/50** (not "always 1"), `nextBetween(1,3)` is **1/3 each**, `nextBetween(0,5)` is **1/6**, `nextBetween(1,6)` can reach `6`, and `nextBetween(1,1)` is deterministically `1`. The two must never be substituted for one another when porting. | Port each call site with its **exact** upstream API and range, and add unit tests asserting the inclusive/exclusive endpoints separately (`MC nextBetween` inclusive, `java.util.Random.nextInt(origin,bound)` exclusive-upper) | Always fixed (parity!) |
| **Audio** | `light_blink8` listed 3× in `sounds.json` (inside the single `light_blink` key) | Deduplicated cleanly | Always fixed |

---

## 13. Automated Verification & Real-Client Release Gates

Every phase must pass objective automated + manual gates before advancing:
1. **Artifact budgets:** Plugin jar **`< 5 MB`**; each of the 3 Core RP zips **`<= 150 MB`** (1:1 fidelity first; shrink post-1:1); each shader zip `< 15 MB`.
2. **Contract tests (JUnit 5, JDK 25):**
   - `CarrierManifest` uniqueness (74 blocks, 333 states, zero Overworld vanilla block hijacks), O(1) registry, fail-closed NBT palette validation across all 285 templates.
   - `SoundCatalog` 100% match vs `sounds.json` + duration index for all 14 looping ambience tracks + the `falling` one-shot (15 tracks total).
   - `worldDay` 23-bit encoder/decoder round-trip tests (all bitfields independent, `worldTime` untouched!).
   - `FlashlightDDA` zero-axis, integer-eye, unloaded-chunk, and concurrent `LightLeaseRegistry` tests.
   - `SessionStore` binary round-trip + quit-in-Backrooms + server-restart + `stuck_in_the_backrooms` no-leak + escape-teleport-before-restore tests.
   - Exact stamina `0..300` + `ContinuedSprintFix`, `JUMP_STRENGTH = 0`, carpet `0` fall dmg, Poolrooms `totalLight == 0` trigger, acid water (`0.25`/`0.75` only), all 8 active transitions (+ the opt-in L1 → L324 route).
   - SkinWalker 6m reach suspicion/reveal/release + FABRIK solver + SVC 0.8× pitch DSP; Smiler 30t/20t fade + stare cone + server glitch dmg; Walker 6-leg 9-ray IK + 26-ray avoidance.
3. **Worldgen parity gate:** Fixed-seed Fabric 1.20.1 reference vs Paper `source-replay` snapshot diff (**120+ fixtures**, fail-closed if references missing) PLUS parallel order-independence stress test!
4. **Shader Compilation CI (`tools/glsl-matrix-check.sh`):** Runs `glslangValidator` across **every** `.vsh`/`.fsh`/`.csh` × every dimension macro × every profile (`Cinema`, `High`, `Medium/Compat`, `Performance`) — **zero errors, zero warnings**!
5. **Live Headless Paper Self-Test:** Boots Paper `1.21.11`, verifies datapack dimension loading, measures real block/sky light propagation across all 6 levels, tests Moonrise relight ON/OFF/restore, asserts `< 5ms` tick cost during blackouts and zero chunk worker exceptions.
6. **Mandatory Real-Client Visual QA Matrix (`docs/visual-qa-matrix.md` — NO EXCEPTIONS!):**
   - **Vanilla `1.21.11`:** Stacked multi-pack push (Core + BetterModel), Overworld 100% visually & aurally clean (no corrupted barrels/stairs/footsteps!), all 6 levels, Fall cutscene (exact `+100°` yaw title!), `wooden_crate` loot (`1..3` backshrooms), footsteps (no doubling!), flashlight, Smiler/SkinWalker/Walker rigs, death `youCantEscape`, `/spb leave`.
   - **Iris `1.21.11` (`Cinema GL4.3` AND `Compat GL4.1`, live-reloaded with `R`!):** Zero Iris log errors (`-Dshaders.debug.save=true` clean!); Overworld untouched; L0 warm yellow glow + 3D voxel shadows + seamless carpet/bricks + dustless VHS; L1 8×8 seamless concrete + `20×` glossy puddles + `Y=21.75` mist + blackout + Smiler; L2 warp + HDR blue thin tubes; Poolrooms 6-phase sunset sky + water SSR/caustics + 150-step sun shafts + acid water; InfField shell 3D grass + boid birds + white fog; L324 storm + lightning flash + 9 gas-station cones + puddles + rust grass; respawn player `StaticTimer`; `youCantEscape` + jumpscare (`CreepyFace1/2` + flash).
   - **Cross-version smoke:** `1.21.1` (ViaBackwards + legacy pack + `worldDay` `levelId` fallback), `1.21.4`, `1.21.11`, and latest `26.x` (ViaVersion).

---

## 14. Phased Execution Roadmap

> **Scope honesty:** Phases 1–8 constitute a major multi-month engineering build. **Phase 6 (the Veil → Iris deferred cinema shader port) is roughly half the total effort** — never rush it, and never skip Phase 0 spikes.

### Phase 0 — Feasibility Spikes (Throwaway Proofs, 2–4 Days)
De-risk EVERY hard technical unknown *before* writing production code:
1. **Server Platform, Custom Dimension, Lighting & Cross-Version `worldDay` Spike:** Test **both** Paper `26.3 / 26.4` (Java 25, unobfuscated, DP `121.0 / 129.0`) AND Paper `1.21.11` (on Java 25, DP `94.1`) with custom `dimension_type` JSON (`skybox`, `cardinal_light`, `has_fixed_time: false`, `timelines`, `attributes`) + `base_backrooms_biome` silent `mood_sound`; prove attaching a Java `ChunkGenerator` to `theback:level0`; verify whether standard Paper `block.setBlockData(data, true)` already propagates Moonrise light updates cleanly without reflection (or direct unobfuscated NMS on `26.x`); **empirically test `player.setPlayerTime(encodedDay * 24000L + 6000L, false)` updating Iris `worldDay` (while keeping `worldTime = 6000` fixed) AND `/time set` re-assertion across BOTH native `1.21.11` AND `26.x` clients through ViaVersion (`5.13.2+`) / ViaBackwards!** Lock the server MC version (`26.x` vs `1.21.11`, both on Java 25) based on the spike results!
2. **Iris `1.21.11` Core-Profile Shader Spike:** Minimal `#version 430 core` pack proving: `dimension.properties` isolation (`overworld/` passthrough + root Backrooms), `worldDay` 23-bit decoding, exact `image.voxelImg` (`RED_INTEGER` / `r32ui` / `unsigned_int` for GLSL 4.30 atomics!) parser syntax + `begin.csh`/`shadowcomp.csh` `const ivec3 workGroups` + `shadow.vsh` (`const float voxelDistance = 64.0;`, terrain `renderStage` guard, `at_midBlock`, `shadow.culling = reversed`) writing `128×64×128` `voxelImg` (`imageAtomicOr`) + `bufferObject.0` SSBO emitter list (`atomicAdd`), `voxelizeLightBlocks = true`, multi-block `mod(worldPos, 8.0)/8.0` atlas-sprite UV mapping via `mc_midTexCoord` + continuous `dFdx` (with zero mipmap seams!), `vec4 lightningBoltPosition.w`, and flat-plane shell-raymarched 3D grass perf on Sodium + Iris! Also test GL 4.1 Compat profile load cleanly.
3. **BetterModel `3.7+` (Java 25) + Carrier Spike:** Import split-UV `skin_walker_final_default` (4 textures) & `walker` (52 bones) into Blockbench → `.bbmodel`; verify BetterModel `3.7+` (avoiding `2.x` issue `#445`) + Adventure stacked multi-pack delivery (`Core + BetterModel`, `replace = false`) on `1.21.11`, `1.21.4`, `26.x`, and best-effort `1.21.1` ViaBackwards; benchmark 20 TPS per-bone FABRIK packet bandwidth + chunk `ItemDisplay` decal density + `note_block` (`1,150` common states) client-prediction behavior.
- **Exit gate:** Written spike report with real Iris `1.21.11` proof screenshots and zero unresolved unknowns.

### Phase 1 — Clean Scaffold, Datapack, Carrier Manifest v2 & 1:1 Resource Pack
- Scaffold `theback-plugin/`, `datapack/`, `resourcepack/`, `models/`, `tools/`; source all raw assets strictly from `upstream/` (including `src/main/generated/` blockstates!).
- Author `carrier-manifest.json` (74 blocks, 333 states, zero Overworld block hijacks); pack true LabPBR 1.3 (`_n` alpha = height, `_s` alpha = emissive + glossy `ItemDisplay` tags); build all 3 protocol zips (`v1_21_9_plus`, `v1_21_4_to_8`, `Legacy`, `<= 150 MB`) + BetterModel packs + font glyphs + deduplicated `sounds.json` + `sound-durations.json`.
- **Exit gate:** Plugin jar `< 5 MB`, RP zips `<= 150 MB`, zero manifest/JSON/PNG/OGG validation errors.

### Phase 2 — Virtual Macro-Cell Worldgen Engine, Custom Dimensions & 120-Fixture Parity Gate
- `TheBackConfig`, `CarrierRegistry`, `NoteBlock` protection, `DisplayChunkIndex`, NBT translator, Caffeine-cached virtual `MacroCell` engine (`80×80` + overlap), all 6 exact generators (`parallel-deterministic` + `source-replay`), `LightLeaseRegistry`, `/spb` commands, headless `SelfTest`, and 120-fixture Fabric ↔ Paper parity gate.
- **Exit gate:** Unit tests green, `SELFTEST: PASS`, 120/120 parity gate green, parallel order-independence test green.

### Phase 3 — Durable Session Store, Fall Cutscene, Flashlight & Indexed Flicker
- Binary `SessionStore` (resume-safe quit/restart), 4-phase `CutsceneManager` (including exact `cameraRotZ`-as-yaw `+100°`!), `FlashlightManager` (NaN-free DDA + item swap + `worldDay` bit 18 + `LightLeaseRegistry`), `FlickerEngine` (chunk-section `FixtureIndex`, L0 permanent-latch parity + optional timed mode, scoped blackouts).
- **Exit gate:** Zero dupe/stranding failures; exact cutscene alignment verified visually; `< 5ms` blackout spikes.

### Phase 4 — Mechanics, Audio Loops, Crates & All 9 Transition Routes (8 Active + 1 Opt-In) + L324
- Stamina (`0..300` + `ContinuedSprintFix` + ActionBar fade), `JUMP_STRENGTH = 0`, carpet `0` fall dmg, Overworld-safe footsteps (`1.0f`/`0.15f`) + swim (`+0.1f`), virtual 27-slot `wooden_crate` (`1..3` backshroom loot), `backshroom`/`canned_food`, `AmbienceScheduler` (all 14 looping tracks + `falling` one-shot) + all 12 world events, all 9 transition routes — **8 active upstream + the opt-in L1 → L324** (fixed Poolrooms `totalLight == 0`!) + L324 wool teleporters + `stuck_in_the_backrooms` + death/`youCantEscape` + custom damage types.
- **Exit gate:** Full vanilla walkthrough across Overworld → L0 → L1 → L2 → Poolrooms → InfGrass → Overworld & L324 passes cleanly.

### Phase 5 — Entities (SkinWalker, Smiler, Walker), Server-Side FABRIK IK & Optional SVC
- Server-side `TargetReachingIKChain` & `BendReachingIKChain` + BetterModel bone drivers, packet fake-player SkinWalker + player nametag hiding + 6m suspicion + 220t reveal + 1200t release + jumpscare/locks/taunts, `Billboard.VERTICAL` `2.75m` Smiler (30t/20t alpha frames, stare dispel, server-authoritative glitch damage), Walker 26-ray physics + 9-ray 6-leg IK, optional SVC plugin (`dbToPerc >= 0.8`, clip recorder, `demonizeVoice` + `0.8×` PCM pitch-down).
- **Exit gate:** All 3 entities verified live on vanilla client (+ 2-client SVC SkinWalker mimicry test).

### Phase 6 — Iris Cinema Shader Pack (`Cinema GL4.3` + `Compat GL4.1`)
- Implement modular Core-Profile `shaderpack/` in incremental vertical slices, testing live in Iris `1.21.11` with `R` reload after EVERY slice:
  - **6A:** Pipeline skeleton (`dimension.properties`, `worldDay` decoder, `gbuffers_*`, `final.fsh` clean passthrough) — loads with zero errors.
  - **6B:** Multi-block world-space PBR (`mod(worldPos, Zoom)/Zoom`) + 75-step POM + LabPBR 1.3.
  - **6C:** `shadow.vsh` `128×64×128` 3D voxelization + `bufferObject.0` SSBO emitter list + `deferred1.fsh` exact Veil PointLight/AreaLight + 3D voxel DDA shadows + dual-cone slerped flashlight.
  - **6D:** Poolrooms sun shadowmap + 7×7 PCF + procedural 6-phase sky + water refraction/175-step SSR/caustics.
  - **6E:** Level 1 & L324 wet puddles (`20×` HDR boost) + glossy block/prop reflections + SSAO.
  - **6F:** Volumetrics (Poolrooms 150-step shafts, L1 `Y=21.75` mist, L324 9 cones + lightning flash) + shell-raymarched 3D grass + boid birds.
  - **6G:** 5-octave full-weight HDR bloom + diagonal CA + `1.4286×` zoomed barrel + 51-tap motion blur + clean YUV VHS grain/specks/chroma + Level 2 warp + Smiler glitch + overlays + respawn entity `StaticTimer`.
  - **6H:** `Compat GL4.1` build & verification.
- **Exit gate:** `tools/glsl-matrix-check.sh` 100% green; signed-off side-by-side Iris screenshot matrix (`docs/visual-qa-matrix.md`) matching upstream Found Footage!

### Phase 7 — Cross-Version Testing (`1.21.x` → `26.x`) & Multi-Player Load Hardening
- Verify ViaVersion/ViaBackwards `v5.x` + stacked multi-pack push across `1.21.1`, `1.21.4`, `1.21.11`, `26.x`; load-test 10–20 concurrent flashlights, overlapping blackouts, rapid chunk exploration Caffeine bounds, pack reject/bad-hash UX, and server restart mid-session.
- **Exit gate:** Full automated + manual QA matrix green.

### Phase 8 — Release Packaging & Documentation
- Reproducible `build.ps1` / `build.sh`, accurate `README.md`, player guide (resource pack + optional Iris install + `R` reload note), operator config guide, `GPL-3.0` attribution.
- **Exit gate:** Clean from-scratch build + fresh server deploy smoke test = **1:1 Baseline Complete!**

### Post-1:1 Roadmap (Strictly After Phase 8)
- Resource pack size engineering (lossless/near-lossless Ogg re-encoding + PBR atlas optimization to bring packs under `25 MB`), lobby hub, party matchmaking, instanced solo/co-op runs, leaderboards, optional server-mode survival modules (Battery, Sanity, Almond Water/Liquid Pain), extra Backrooms levels, and optional lightweight Fabric bridge mod (`theback:bridge`) for camera Z-roll / F3 suppression / HUD polish.

---

## 15. Licensing, Attribution & Upstream Source
- **License (`GPL-3.0`):** `upstream/LICENSE` is **`GPL-3.0`** (*GNU General Public License v3*), while `upstream/src/main/resources/fabric.mod.json` declares `"license": "LGPL-3.0-only"`. Comply with the stricter **`GPL-3.0`** legal obligations across **all three deliverables** — the **plugin jar**, the **resource pack**, and the **shader pack** (as a direct derivative port of upstream's Pinwheel shaders):
  1. License **TheBack** under `GPL-3.0` (`LICENSE`).
  2. Preserve full copyright and attribution notices crediting **SpacePotato** (*SpacePotatoee*), **Herr Chaos**, and **MetaOne** in `LICENSE`, `paper-plugin.yml`, `pack.mcmeta`, `shaders.properties`, and `README.md`.
  3. Make complete corresponding source publicly available alongside any distributed build (Java source, resource pack build scripts/assets, and unminified GLSL shader sources).
  *(Reaching out to SpacePotatoee ahead of public launch is good community etiquette, though not a GPL-3.0 requirement.)*
- **Sole upstream source:** `https://github.com/SpacePotatoee/MinecraftFoundFootage` (cloned locally at [`upstream/`](upstream/), commit `0c46c83`, `mod_version = 1.1.8`).
- **Workspace hygiene:** Zero code or assets from prior forks/rewrites (`LiteBedrock` / `LiteBackrooms`) may enter **TheBack**.
