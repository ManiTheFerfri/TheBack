# Phase 4 — Mechanics, Audio Loops, Crates, World Events & All 9 Transition Routes

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only. Every single formula, sound volume, delay, and transition predicate below is source-verified against `upstream/`.

**Goal:** Implement exact stamina (`0..300` + `ContinuedSprintFix`), no-jump (`JUMP_STRENGTH=0`), carpet fall immunity, Overworld-safe footsteps + swim audio, entity visibility timer, Poolrooms acid water, nametag hiding, custom foods (`backshroom`/`canned_food`), virtual 27-slot `wooden_crate` loot, `AmbienceScheduler` (all 14 looping tracks), `WorldEventScheduler` + all 12 active events + `/backroomsevent`, and `TransitionService` covering all 9 routes (8 active + opt-in L1→L324) + L324 wool teleporters + `stuck_in_the_backrooms` + void rescue + death/`youCantEscape`.

**Architecture:** Clean, modular listeners & tick tasks wired directly in `TheBackPlugin`, sharing `PlayerBackroomsState` (stamina, tired, visibilityTimer, glitchTimer, deathPos, transitionLock) and reusing `WorldDayShaderChannel`, `SessionStore`, and `FlickerEngine` from Phase 3.

**Tech Stack:** Java 25, Paper API, Adventure Components/Titles/ActionBar/Sound, JUnit 5.

**Spec:** [`project.md`](../../project.md) §5.3, §7, §8.4, §9.1 (nametags), §10.2, §10.3, §10.4, §12, §14 (Phase 4).

---

### Task 4.1: Stamina (`0..300` + `ContinuedSprintFix`), No-Jump, Carpet, Visibility, Acid Water & Nametag Hiding

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/mechanics/PlayerMechanicsState.java` (`stamina=300`, `tired=false`, `wantsSprint=false`, `fullStaminaSinceMs`, `visibilityTimer=15`, `visibilityCooldown=0`, `visibleToEntity=false`, `talkingTooLoud=false`, `talkingTooLoudTimer=0`, `prevHorizontalPos`)
- Create: `theback-plugin/src/main/java/com/theback/mechanics/StaminaController.java`
- Create: `theback-plugin/src/main/java/com/theback/mechanics/MovementAndHazardListener.java` (no-jump `JUMP_STRENGTH=0`, carpet `0.0F` fall damage, Poolrooms `!isNoon()` `1.0f/t` `theback:acid_water`, Backrooms scoreboard team `Option.NAME_TAG_VISIBILITY = NEVER`)
- Create: `theback-plugin/src/main/java/com/theback/mechanics/VisibilityTracker.java`
- Test: `theback-plugin/src/test/java/com/theback/mechanics/MechanicsContractTest.java`

**Interfaces:**
- Consumes: `TheBackConfig`, `CarrierRegistry`, `BackroomsLevelId`, `PoolroomsCycleState` (provided in Task 4.4 via a simple `boolean isPoolroomsNoon()` supplier).
- Produces: `VisibilityTracker.isVisibleToEntity(UUID)` and `VisibilityTracker.markTalkingTooLoud(UUID)` (consumed by Phase 5 SkinWalker `FinalFormIdleGoal` & SVC!).

**Upstream References:** `PlayerComponent.java:500-556, 594-635`, `ContinuedSprintFix.java:13-29`, `StaminaBar.java:24-71`, `DisableJumpMixin.java:14-28`, `CarpetBlock.java:15-16`, `EntityMixin.java:28-42`, `EntityRendererMixin.java`, `project.md` §9.1, §10.2.

- [ ] **Step 1: Write failing test `MechanicsContractTest.java`**

Assert:
1. Stamina drains `-1/t` while sprinting from `300` to `0` (`300` ticks); at `0`, `tired` latches `true`, forces sprinting off, adds `+0.05f` exhaustion per tick while `tired == true`, and stays `true` through `stamina == 200`, clearing ONLY at `stamina == 201`!
2. `ContinuedSprintFix`: if `wantsSprint == true` when `stamina` reaches `201`, `shouldResumeSprint()` returns `true` automatically!
3. Slow speed modifier (`-0.2`, `MULTIPLY_TOTAL`) is active iff `(!sneaking && !sprinting) || tired`; removed when sneaking OR non-tired sprinting.
4. `VisibilityTracker`: walking (unsneaked, moving) sets `visibleToEntity = true` after `15` ticks; sprinting sets it after `8` ticks (`-2/t`); stopping resets `visibilityTimer` to `15`; once visible, stays visible for `20` ticks; `markTalkingTooLoud()` sets `visibleToEntity = true` for `20` ticks immediately.
5. `PoolroomsCycleState.isNoon()`: `true` at `0.0` AND `0.5` (midnight!), `false` (acid water active!) at `0.25` AND `0.75`!

- [ ] **Step 2: Implement `PlayerMechanicsState`, `StaminaController`, `MovementAndHazardListener`, and `VisibilityTracker`**

Exact details:
- **Tired exhaustion:** While `tired == true` (from `stamina == 0` until `stamina > 200`), force sprinting off and add `+0.05f` exhaustion per tick via `player.setExhaustion(player.getExhaustion() + 0.05f)` (matching `PlayerComponent.java:502`, `project.md:462`, and Phase 4 Test Gate!).
- **Slow speed modifier:** `Attribute.MOVEMENT_SPEED` (Paper `1.21.3+` enum name — NOT removed `GENERIC_MOVEMENT_SPEED`!), `NamespacedKey("theback", "slow_walk")`, amount `-0.2`, `AttributeModifier.Operation.MULTIPLY_SCALAR_1` (multiplies final speed by `0.8×`).
- **ActionBar stamina gauge:** Map `stamina ∈ [0..300]` to Unicode glyphs `\uE010..\uE020` (font `theback:overlays`), shown while `stamina < 300`, fading smoothly over `1000ms` after reaching `300` then stopping ActionBar packets so it never fights wet-flashlight messages!
- **No-jump:** When player is in any `theback:*` world and `!player.isInWater() && gameMode ∈ {SURVIVAL, ADVENTURE}`, set `Attribute.JUMP_STRENGTH` (NOT removed `GENERIC_JUMP_STRENGTH`!) base value to `0.0`; restore to `0.42` immediately when entering water, switching to Creative/Spectator, leaving Backrooms, quitting, or disabling plugin!
- **Acid water:** Every tick in `theback:poolrooms`, if `!isPoolroomsNoon()`, for every `LivingEntity` in `world.getLivingEntities()` where `entity.isInWater()`, apply `1.0` damage with `DamageSource.builder(RegistryAccess.registryAccess().getRegistry(RegistryKey.DAMAGE_TYPE).getOrThrow(NamespacedKey.fromString("theback:acid_water"))).build()`.
- **Nametag hiding:** On entering any `theback:*` world, add player to scoreboard team `theback_hidden` (`setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER)`); remove on returning to Overworld or quitting.

- [ ] **Step 3: Run `MechanicsContractTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.mechanics.MechanicsContractTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/mechanics/ theback-plugin/src/test/java/com/theback/mechanics/
git commit --no-verify -m "feat: implement stamina, ContinuedSprintFix, no-jump, carpet fall, visibility, acid water, and nametag hiding"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.mechanics.MechanicsContractTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `tired` clears at `stamina > 200` (`201`, NOT `200`).
- [ ] `isNoon()` is `true` at `0.0` AND `0.5`, `false` at `0.25` AND `0.75`.
- [ ] `JUMP_STRENGTH` is restored to `0.42` on water entry, exit, quit, and `onDisable()`.
- [ ] `theback:acid_water` custom damage type is used (yielding `"%1$s burned in Acid!"`).

---

### Task 4.2: Overworld-Safe Footsteps, Custom Food Items & Virtual 27-Slot `wooden_crate`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/mechanics/FootstepManager.java`
- Create: `theback-plugin/src/main/java/com/theback/mechanics/BackroomsItems.java` (`backshroom`, `canned_food`, exact `FoodComponent`/status effects + tooltips)
- Create: `theback-plugin/src/main/java/com/theback/mechanics/CrateLootTable.java` (parses bundled `/data/spb-revamped/loot_tables/crate_loot_table.json` directly!)
- Create: `theback-plugin/src/main/java/com/theback/mechanics/CrateStore.java` (persistent 27-slot virtual inventories keyed by `(world, x, y, z)` in `plugins/TheBack/crates.bin`, populated once on first open, plays `BLOCK_BARREL_OPEN/CLOSE` vol `0.5f`, pitch `0.9..1.0f`)
- Test: `theback-plugin/src/test/java/com/theback/mechanics/CrateLootAndFootstepTest.java`

**Interfaces:**
- Consumes: `CarrierRegistry`, bundled `/data/spb-revamped/loot_tables/crate_loot_table.json`, `SoundCatalog` (Task 4.3), and the committed `docs/step-sound-mute-map.json` (Phase 0 Spike 1 Step 5 — the `Material → vanilla step sound event` table that keeps the muted set and the replay set EXACTLY equal).
- Produces: `BackroomsItems.createBackshroom(int count)`, `BackroomsItems.createCannedFood(int count)`, `CrateStore` listener handling right-click on `wooden_crate` `note_block` carriers!

**Upstream References:** `PlaySprintSoundMixin.java:18-25`, `SprintBlockSoundGroup.java:10-83`, `EntityMixin.java:44-52`, `ModFoodComponents.java:7-10`, `Backshroom.java:13-24`, `CannedFood.java:13-24`, `WoodenCrateBlockEntity.java:24-121`, `crate_loot_table.json:1-33`.

- [ ] **Step 1: Write failing test `CrateLootAndFootstepTest.java`**

Assert:
1. Over 10,000 simulated `CrateLootTable.roll(rng, luck)` calls:
   - At default **`luck = 0.0`**: total roll count is in **`[1, 2]`** (in vanilla `LootPool`, `bonus_rolls: 1` is multiplied by `player.getLuck()` = `0`!); at `luck = 1.0`, total roll count is `[2, 3]`.
   - Every `backshroom` stack rolled has count in **`[1, 3]`** (1 base + `set_count 0..2` with `add=true` — NEVER `0`!).
   - Every `canned_food` stack rolled has count **`1`**.
   - Ratio of `backshroom` rolls to `canned_food` rolls is `~2:1` (`weight 10 : 5`).
2. `FootstepManager.selectFootstep(carrierBlockId, sprinting)`:
   - `carpet_block`: walking → `theback:carpet_walk` (`vol=0.15f`); sprinting → `theback:carpet_run` (`vol=1.0f`).
   - `concrete6`, `pool_tiles`, `road`, `floor_tiling`, `pavement`, `slope`, `new_stairs`, `double_sided_shelf`: walking → `theback:concrete_walk` (`0.15f`); sprinting → `theback:concrete_run` (`1.0f`).
   - `dirt`, `red_dirt`: walking → `theback:grass_walk` (`0.15f`); sprinting → `theback:grass_run` (`1.0f`).
   - **Swimming in Backrooms (`theback:*` worlds):** detect in-water movement (`player.isSwimming()` OR `player.isInWater()` with horizontal/vertical displacement tracked via fluid-distance accumulator matching vanilla `Entity.move()` swim-step cadence), play **`theback:swim`** (`SoundCategory.PLAYERS`) with a **`+0.1f`** volume boost above vanilla's base swim volume (`Math.min(1.0f, baseSwimVol + 0.1f)`, matching `EntityMixin.java:44-52` `playSound(getSwimSound(), volume + 0.1F, ...)`). Because `minecraft:entity.player.swim` / `minecraft:entity.generic.swim` are intentionally NOT muted in `sounds.json` (preserving 100% vanilla Overworld swimming — `PLAN.md` §E mutes ONLY `block.wood.step` and `block.copper.step`), send `player.stopSound(SoundStop.named(Key.key("minecraft:entity.player.swim")))` / `minecraft:entity.generic.swim` before playing `theback:swim` to suppress overlapping server-broadcast vanilla swim packets (noting honestly that a zero-mod client's own local-only `Entity.move()` swim tick cannot be cancelled server-side without a global `sounds.json` mute).
   - **Non-Backrooms worlds (`!LevelManager.isBackroomsWorld(world)` — Overworld, Nether, End, and any custom world):** the client-side `minecraft:block.wood.step` / `minecraft:block.copper.step` events were muted globally in `assets/minecraft/sounds.json`, so the server MUST replay them — **but ONLY for the blocks whose real vanilla step event is exactly one of those two.** Resolve that per material through the committed `docs/step-sound-mute-map.json` (Phase 0 Spike 1 Step 5): `stepEvent(material) == "minecraft:block.wood.step"` → broadcast **`theback:vanilla_wood_step`**; `stepEvent(material) == "minecraft:block.copper.step"` → broadcast **`theback:vanilla_copper_step`** (`vol=0.15f, pitch=1.0f`) at the step location; **ANY other step event → replay NOTHING.** A material-family heuristic is FORBIDDEN: vanilla `1.21.11` defines on the order of **136** footstep events (provisional — Phase 0 measures the exact figure from the locked jar) and roughly **21** further wood/copper-family events are NOT muted (`block.nether_wood.step` for crimson/warped, `block.bamboo_wood.step`, `block.cherry_wood.step`, `block.bamboo.step`, `block.azalea.step`, `block.azalea_leaves.step`, `block.flowering_azalea.step`, `block.cherry_leaves.step`, `block.cherry_sapling.step`, `block.mangrove_roots.step`, `block.muddy_mangrove_roots.step`, `block.nether_sprouts.step`, `block.hanging_roots.step`, `block.roots.step`, `block.moss.step`, `block.moss_carpet.step`, `block.chiseled_bookshelf.step`, `block.hanging_sign.step`, `block.copper_bulb.step`, `block.copper_grate.step`, `block.copper_golem_statue.step` — verify both the count and this list against `docs/step-sound-mute-map.json`, which Phase 0 derived from the locked jar), so replaying those would **double-play** the vanilla step in the Overworld. Broadcast for **BOTH players AND moving non-player living entities that actually emit vanilla block step sounds** (tracked every 2 ticks via `walkDistance` delta — skip silent/flying/floating/aquatic/slime entities that do not emit block step sounds, and **explicitly exclude horses/equines (`AbstractHorse`) on wood**, because vanilla plays the unmuted `minecraft:entity.horse.step_wood` event on wood rather than `block.wood.step`, so replaying would double-play!) — the `16`-block server broadcast radius equals vanilla's own footstep attenuation distance (`16`), so entities beyond 16 blocks from a player (inaudible in vanilla too) lose nothing!

- [ ] **Step 2: Implement `FootstepManager`, `BackroomsItems`, `CrateLootTable`, and `CrateStore`**

Exact food items & effects (`DataComponentTypes.FOOD` + `CONSUMABLE` + `ITEM_MODEL` + `MAX_STACK_SIZE` + `PlayerItemConsumeEvent`):
- `backshroom`: base `Material.MUSHROOM_STEW` (for Legacy CMD `1003` compatibility), **explicitly set `DataComponentTypes.MAX_STACK_SIZE` = `64` AND call `item.unsetData(DataComponentTypes.USE_REMAINDER)`** (so `1..3` stacked crate drops work and eating NEVER gives an empty bowl!), `DataComponentTypes.ITEM_MODEL = NamespacedKey("theback", "backshroom")`, `FoodProperties.food().nutrition(3).saturation(2.4f).build()` (`3 * 2 * 0.4f = 2.4f`), `CONSUMABLE`, `10%` chance `PotionEffect(NAUSEA, 200, 2)` (Level III!), display name `"Backshrooms"`, lore `"If you've got nothing else to eat"` (`DARK_PURPLE`, italic).
- `canned_food`: base `Material.COOKED_BEEF` (Legacy CMD `1004`), `DataComponentTypes.ITEM_MODEL = NamespacedKey("theback", "canned_food")`, `FoodProperties.food().nutrition(5).saturation(8.0f).build()` (`5 * 2 * 0.8f = 8.0f`), `CONSUMABLE`, `5%` chance `PotionEffect(POISON, 200, 2)` (Level III!), display name `"Canned Food"`, lore `"Could be rotten"` (`DARK_PURPLE`, italic).
- `CrateStore`: intercepts `PlayerInteractEvent` (`RIGHT_CLICK_BLOCK`) on `wooden_crate` carrier BEFORE `NoteBlockProtectionListener` swallows it, **MUST call `event.setCancelled(true)` AND schedule next-tick `player.sendBlockChange(loc, data)`** (so opening a crate NEVER retunes the note block or plays a harp note!), opens 27-slot `Bukkit.createInventory(holder, 27, Component.text("Wooden Crate"))`, plays `Sound.BLOCK_BARREL_OPEN` (`vol=0.5f, pitch=0.9f + rng.nextFloat()*0.1f`) when viewer count goes `0 → 1`, and `Sound.BLOCK_BARREL_CLOSE` on `InventoryCloseEvent` when viewer count returns `1 → 0`. Saves modified contents to disk on close & `onDisable()`.

- [ ] **Step 3: Run `CrateLootAndFootstepTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.mechanics.CrateLootAndFootstepTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/mechanics/FootstepManager.java theback-plugin/src/main/java/com/theback/mechanics/BackroomsItems.java theback-plugin/src/main/java/com/theback/mechanics/CrateLootTable.java theback-plugin/src/main/java/com/theback/mechanics/CrateStore.java theback-plugin/src/test/java/com/theback/mechanics/CrateLootAndFootstepTest.java
git commit --no-verify -m "feat: implement Overworld-safe footsteps, backshroom/canned_food items, and virtual wooden_crate loot"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.mechanics.CrateLootAndFootstepTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `backshroom` crate drops are `1..3` (never `0`!).
- [ ] Walking volume is `0.15f`, sprinting volume is `1.0f`, and in-water movement (`player.isSwimming()` / `isInWater()`) in Backrooms plays `theback:swim` with `+0.1f` volume boost while suppressing overlapping server-sent vanilla swim packets (`stopSound`) and keeping Overworld swim vanilla.
- [ ] Non-Backrooms wooden & copper footsteps broadcast unmuted `theback:vanilla_wood_step` / `theback:vanilla_copper_step` for players and nearby step-emitting living entities (excluding horses on wood where `entity.horse.step_wood` is unmuted) across Overworld/Nether/End; Backrooms floors never double-play.
- [ ] The replay set is derived from `docs/step-sound-mute-map.json` per material (ZERO material-family heuristics): crimson/warped/bamboo/cherry woods, copper grates & bulbs, azalea/moss/leaves, signs and chiseled bookshelves are **NOT** replayed (their vanilla step events are not muted → no double-play), while every `block.wood.step` / `block.copper.step` material **IS** replayed (no silence).

---

### Task 4.3: `SoundCatalog` & Server-Emulated `AmbienceScheduler` (All 14 Looping Tracks)

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/audio/SoundCatalog.java` (loads bundled `/sound-durations.json`, verifies all 65 `theback:*` keys exist at startup, provides `int durationTicks(String key)` and `Key key(String name)`)
- Create: `theback-plugin/src/main/java/com/theback/audio/AmbienceScheduler.java` (per-player active loop map `Map<UUID, Map<String, ActiveLoop>>`, re-triggers each track cleanly `2` ticks before `durationTicks` expires, sends `player.stopSound(SoundStop.named(...))` immediately when condition becomes false or on dimension change / blackout / jumpscare!)
- Test: `theback-plugin/src/test/java/com/theback/audio/SoundCatalogTest.java`

**Interfaces:**
- Consumes: Bundled `/sound-durations.json` (Phase 1 Task 1.5), `FlickerEngine.getNearestLitFixture(...)`, `WorldEventScheduler` / `TransitionService` / `CutsceneManager` state flags.
- Produces: `SoundCatalog`, `AmbienceScheduler.stopAllForPlayer(Player)` (used by Cutscene & Jumpscare!).

**Upstream References:** `project.md` §10.4, `FluorescentLightSoundInstance.java:21-68`, `ThinFluorescentLightSoundInstance.java:21-73`, `TinyFluorescentLightSoundInstance.java:54-59`, `EmergencyAlarmSoundInstance.java:19-66`, `CreakingSoundInstance.java:32-40`.

- [ ] **Step 1: Write failing test `SoundCatalogTest.java`**

Assert `SoundCatalog.loadBundled()` contains all 65 keys and every one of the 14 looping ambience tracks (plus `falling` one-shot) has `durationTicks >= 10`:
`ambience`, `water_pipe`, `gas_pipe`, `level2_warp_creaking_loop`, `poolrooms_ambience_noon`, `poolrooms_ambience_sunset`, `smiler_laugh`, `smiler_glitch`, `infinite_grass_ambience`, `wind_tunnel_ambience`, `fluorescent_light`, `fluorescent_light2`, `emergency_light_alarm`, `skinwalker_chase`, `falling`.

- [ ] **Step 2: Implement `SoundCatalog` and `AmbienceScheduler`**

Exact loop activation matrix in `AmbienceScheduler.tick(Player)` (all muted when `inCutscene || overlayState ∈ {1, 3, 4, 5}`):
| Track (`theback:*`) | `SoundCategory` | Active Condition | Source Pos | Volume |
|---|---|---|---|---:|
| `ambience` | `AMBIENT` | `LEVEL1` or `LEVEL2` | player | `0.5f` |
| `water_pipe` | `AMBIENT` | `LEVEL2` | `(1.5, 20.5, pz)` | `0.3f` |
| `gas_pipe` | `AMBIENT` | `LEVEL2` | `(1.5, 22.5, pz)` | `0.1f` |
| `level2_warp_creaking_loop` | `AMBIENT` | `LEVEL2 && (isWarping \|\| warpAngle > 0.0f)` | player | `0.9f` (fading `-0.01/t` during `t=1200..1250` unwind) |
| `poolrooms_ambience_noon` | `AMBIENT` | `POOLROOMS && isNoon()` | player | `0.5f` |
| `poolrooms_ambience_sunset` | `AMBIENT` | `POOLROOMS && !isNoon()` | player | `0.5f` |
| `smiler_laugh` | `AMBIENT` | `LEVEL1 && lightState == BLACKOUT` | player | `0.5f` |
| `smiler_glitch` | `AMBIENT` | `glitchTimer > 0.0f` | player | `glitchTimer + 0.1f` (uncapped, matching upstream `SmilerGlitchSoundInstance.tick()`) |
| `infinite_grass_ambience` | `AMBIENT` | `INFINITE_FIELD` OR (`LEVEL324 && py >= 20`) | player | `0.85f` |
| `wind_tunnel_ambience` | `AMBIENT` | `LEVEL324 && py < 20` | player | `0.85f` |
| `fluorescent_light` | `BLOCKS` | nearest lit non-copy `FLUORESCENT` `< 16m` | fixture `(x, y-0.5, z)` | `0.4f` |
| `fluorescent_light2` | `BLOCKS` | nearest lit non-copy `THIN`/`TINY` `< 15m && lightState != BLACKOUT` | fixture | `0.2f` |
| `emergency_light_alarm` | `BLOCKS` | nearest red `EMERGENCY_LIGHT` `< 80m && lightState != BLACKOUT` | fixture | `10.0f` |
| `skinwalker_chase` | `HOSTILE` | active true-form SkinWalker chasing in `LEVEL0` | SkinWalker pos | `100.0f` |

Exact upstream loop edge cases:
- **`BLACKOUT` muting:** `fluorescent_light2` (including `TINY_FLUORESCENT`, matching `TinyFluorescentLightSoundInstance.java:54-59`) and `emergency_light_alarm` (`EmergencyAlarmSoundInstance.java:51`) **mute during L0/L1 `BLACKOUT`** (`stopSound` immediately when `lightState == BLACKOUT`) even though `TINY_FLUORESCENT` stays visually lit!
- **`level2_warp_creaking_loop` unwind fade:** continues playing through the `t=1200..1250` unwind window after `isWarping` clears while fading volume at `-0.01/t` (matching `CreakingSoundInstance.java:32-40`), stopping once `warpAngle` returns to zero twist!

- [ ] **Step 3: Run `SoundCatalogTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.audio.SoundCatalogTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/audio/ theback-plugin/src/test/java/com/theback/audio/
git commit --no-verify -m "feat: add SoundCatalog and server-emulated 14-track AmbienceScheduler"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.audio.SoundCatalogTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] All 65 keys verified at startup (fail-closed if any missing).
- [ ] Changing dimensions immediately sends `stopSound` for all tracks from the previous level.

---

### Task 4.4: `WorldEventScheduler`, All 12 Active Events & `/backroomsevent` Command

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/events/BackroomsEvent.java` (`void init(World)`, `void tick(int ticks, World)`, `void finish(World)`, `int duration()`, `boolean isDone()`)
- Create: `theback-plugin/src/main/java/com/theback/events/EventSounds.java` (`playSound` vol `100`, `playSoundWithRandLocation` 5× at `y=25, ±20` vol `100`, `playDistantSound` shared `±300` vol `1000`, `playLevel2Sound` `Z ± 200` vol `1000`, all `SoundCategory.AMBIENT` (Bukkit) / `net.kyori.adventure.sound.Sound.Source.AMBIENT` (Adventure), pitch `1.0f`)
- Create: `theback-plugin/src/main/java/com/theback/events/WorldEventState.java` (per-level persistent state: `blackoutCount`, `intercomCount`, `isWarping`, `warpTick`, `poolroomsTimeOfDay`, `poolroomsSunsetTransitioning`, `poolroomsVisualTimeOfDay`, `delay`, `ticks`, `activeEvent`)
- Create: `theback-plugin/src/main/java/com/theback/events/AllEvents.java` (clean static/nested implementations of all 12 active events — no unnecessary 15-file class explosion unless helpful, or 12 crisp small files under `events/impl/`!)
- Create: `theback-plugin/src/main/java/com/theback/events/WorldEventScheduler.java`
- Create: `theback-plugin/src/main/java/com/theback/command/BackroomsEventCommand.java` (`/backroomsevent <flicker|blackout|intercom|music|ambience|warp|sunset>`, fixing upstream's L2 `ambience` → `Level2Ambience` bug AND adding `LEVEL324 → ScreechSoundEvent` to the `ambience` handler — fixing upstream's omission in `EventCommand.java:155-184` so all 12 active world events trigger cleanly!)
- Test: `theback-plugin/src/test/java/com/theback/events/WorldEventSchedulerTest.java`

**Interfaces:**
- Consumes: `FlickerEngine`, `WorldDayShaderChannel`, `TheBackConfig`, `SoundCatalog`, `SmilerSpawner` callback (hooked in Phase 5 Task 5.3 for `Level1Blackout`!).
- Produces: `WorldEventScheduler.getState(BackroomsLevelId)`, `isPoolroomsNoon()`, `isLevel2Warping()`, `getIntercomCount()` (used by Phase 5 SkinWalker capture precondition `intercomCount >= 2`!).

**Upstream References:** `WorldEvents.java:46, 91-99, 274-303`, `EventSounds.java:15-119`, all 12 event files in `world/events/**`, `EventCommand.java:1-223`, `PoolroomsDayCycle.java:36-37`, `project.md` §10.3, §12.

- [ ] **Step 1: Write failing test `WorldEventSchedulerTest.java`**

Assert:
1. Initial `delay == 1800`; does NOT tick while player count is `0`; picks uniformly from level's registered events at `delay == 0`; checks `activeEvent.duration() <= ticks` BEFORE ticking so an `N`-tick event ticks `1..N-1` and calls `finish()` at `ticks == N`.
2. Per-level `nextEventDelay()` uses **`java.util.Random.nextInt(origin, bound)` exclusive-upper**: L0 `[1000,1500)`, L1 `[1000,1600)`, L2 `[500,800)`, Poolrooms `[800,1000)`, InfGrass `[1000,1200)`, L324 `[1000,1200)`.
3. Level 0 `blackoutCount > 2` re-rolls past `LightLevelBlackout` (max 2 natural blackouts).
4. `Level0IntercomBasic` progression: `count<=1` → 50/50 `basic1/2` (`200t`), `==2` → `reversed` (`200t`), `>=3` → 100% `friend` (`800t`: `t=460` `FLICKER`, `t=528` `OFF` + `lights_out`, `t=656` `ON`), increments `intercomCount` every time.
5. `Level0Music`: if `intercomCount > 2` plays `creepy_music1/2`/`far_crowd` (`980t`); else falls back to intercom (`200t`) and increments `intercomCount`.
6. `Level2Warp` (`1200t`): sets `isWarping = true` AND advances `warpAngle = (tick * 0.03141592f * 0.002f) % 0.03141592f` into `WorldDayShaderChannel`; when `isWarping` clears at `tick = 1200`, continues unwinding cleanly until `warpAngle == 0 || Math.abs(warpAngle - 0.03141592f * 0.5f) < 1e-5f` (`tick = 1250`, zero sine twist — exact `SPBRevampedClient.java:598-605` parity!) before resetting `warpTick = 0`!
7. `PoolroomsSunset` (`200t`): advances `timeOfDay` by `+0.25f` (`0.0→0.25→0.5→0.75→1.0` — keeping `timeOfDay == 1.0f` throughout the `0.75 → 1.0` transition and wrapping `1.0f → 0.0f` **only in `finish()`** per `PoolroomsSunset.java:22,39`, preventing `easeInOutQuad` from rewinding the sun backwards!), plays `sunset_transition` at `0.0`, `midnight_transition` at `0.25` & `0.5`, `sunset_transition_end` at `0.75`, smoothly interpolates `visualTimeOfDay` over `160t` (`8000ms`) via `easeInOutQuad`!
8. `ScreechSoundEvent`: plays ONLY when zero players in L324 have `y > 60`.
9. `/backroomsevent ambience` in Level 2 triggers `Level2Ambience` (NOT `Level1Ambience`!), and in Level 324 triggers `ScreechSoundEvent` (fixing upstream's omission in `EventCommand.java:155-184`).

- [ ] **Step 2: Implement all 12 events, `EventSounds`, `WorldEventScheduler`, and `BackroomsEventCommand`**
- [ ] **Step 3: Run `WorldEventSchedulerTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.events.WorldEventSchedulerTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/events/ theback-plugin/src/main/java/com/theback/command/BackroomsEventCommand.java theback-plugin/src/test/java/com/theback/events/
git commit --no-verify -m "feat: implement WorldEventScheduler, all 12 upstream world events, and fixed /backroomsevent"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.events.WorldEventSchedulerTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] All 12 active events implemented with exact durations (`20, 200, 200/800, 980/200, 1200, 600, 200/720, 1200, 200, 200, 200, 200`).
- [ ] `Level0IntercomBasic` plays 5 sound packets at `(px±20, 25, pz±20)` per player.
- [ ] `Level2Warp` actively syncs `warpAngle` into `WorldDayShaderChannel` bits `0..7`.
- [ ] `/backroomsevent ambience` in L2 runs `Level2Ambience` and in L324 runs `ScreechSoundEvent` (all 12 active world events triggerable via `/backroomsevent`).

---

### Task 4.5: `TransitionService` (All 9 Routes), L324 Wool Teleporters, Void Rescue & Death/`youCantEscape`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/transitions/TransitionRoute.java`
- Create: `theback-plugin/src/main/java/com/theback/transitions/TransitionService.java` (per-UUID claim lock + cooldown, all 9 transition routes — 8 active + opt-in L1→L324, solo vs fixed `party-mode`, `stuck_in_the_backrooms` gamerule check BEFORE inventory restore, L324 16 puddle coords, L324 wool teleporters!)
- Create: `theback-plugin/src/main/java/com/theback/transitions/DeathAndVoidListener.java` (void rescue, keepInventory in Backrooms, `80t` auto-respawn at `(lastDeathPos.getY() < 0 ? level.spawnPos() : lastDeathPos)` preserving yaw/pitch — matching `PlayerManagerMixin.java:65-67` so void deaths never respawn below `y = 0`, and guarding `if (player.isDead()) player.spigot().respawn()` in case player clicked Respawn early! — `0..8000ms` `youCantEscape` sequence: `t=0` capture `boolean prevInvulnerable = player.isInvulnerable()` before `player.setInvulnerable(true)` (`SPBRevamped.java:102,113`) + vanish + `overlayState=2` + vanilla `\uE001` Title + `theback:noescape` vol `100.0f`; `t=6000ms` unvanish + restore **`player.setInvulnerable(prevInvulnerable)`** (NEVER hardcode `setInvulnerable(false)`!) + `overlayState=6` ramping **separate `PlayerShaderState.staticProgress`** linearly `0.0 → 1.0` over `40t` [NEVER mutating `PlayerShaderState.warpAngle`!] + vanilla particle shimmer; `t=8000ms` clear ONLY `overlayState=0, staticProgress=0.0f` so any active `Level2Warp` `warpAngle` immediately resumes untouched!; ALSO restore `player.setInvulnerable(prevInvulnerable)` on `PlayerQuitEvent` / `onDisable()` while active so invulnerability NEVER leaks!)
- Test: `theback-plugin/src/test/java/com/theback/transitions/TransitionServiceTest.java`

**Interfaces:**
- Consumes: `SessionStore`, `WorldDayShaderChannel`, `LevelManager`, `CutsceneManager`, `TheBackConfig`, `SoundCatalog`.
- Produces: `TransitionService.isTransitioning(UUID)`, `TransitionService.escapeToOverworld(Player)` (also called by `/spb leave`), `DeathAndVoidListener`.

**Upstream References:** `PlayerComponent.java:411-479`, `Level0..324BackroomsLevel.java`, `PlayerEntityMixin.java:38-72`, `PlayerManagerMixin.java:35-106`, `SPBRevamped.java:93-128`, `project.md` §7.1, §7.2, §12.

- [ ] **Step 1: Write failing test `TransitionServiceTest.java`**

Assert EVERY transition predicate and destination formula:
1. **L0 → L1:** `y <= 11 && onGround`, delay `30`, dest `(px - chunkStartX, py + 15, pz - chunkStartZ)`, `LIGHTS_OUT(80t)`.
2. **L1 → L2:** `y <= 12 && onGround`, delay `30`, dest `(px - chunkStartX - 1, py + 8, pz - chunkStartZ)`, `LIGHTS_OUT(80t)`.
3. **L1 → L324:** disabled when `transitions.enable-level1-to-level324 == false`; when `true`: `y >= 26 && onGround && block(0,-2,0)==BLUE_WOOL`, delay `30`, dest `(53, 65, 21)`, **`yaw -= 90`**.
4. **L2 → Poolrooms:** `Math.abs(z) >= exitSpawnRadius`, delay `110`, dest `(16, 106, 16)`, glitch ramp + `t=20` noclip, `t=14` `BLACK_SCREEN(20t)`, `t=1` clear noclip.
5. **Poolrooms → InfGrass:** **`Math.max(skyLight, blockLight) == 0`** (`totalLight == 0` — assert sunlit room with `skyLight=15, blockLight=0` does NOT trigger!) `&& y > 52 && y < 60`, delay `1`, dest `(0, 31, 0)`, `fallDistance = 0`, `BLACK_SCREEN(60t)`.
6. **InfGrass → Overworld:** `y > 57.5 && onGround`, delay `1`:
   - When `stuck_in_the_backrooms == true`: redirects to Level 0 `(0, 21, 0)` and **SessionStore backup is NOT consumed or restored**!
   - When `stuck_in_the_backrooms == false`: teleports to Overworld respawn/spawn FIRST, THEN restores backup!
7. **L324 → InfGrass:** supporting block `red_dirt` `&& distSq((x,y,z),(0,65,0)) >= (exitRadius/3)^2`, delay `40` (ramps `glitchTimer = elapsed / 120.0f`, clears `glitchTimer = 0` on teleport!), dest `(0, 31, 0)`.
8. **L324 → Poolrooms:** `y < 20 && distSq((x,z), any of 16 puddles) < 4.0`, delay `10` (ramps `glitchTimer = elapsed / 120.0f`, clears `glitchTimer = 0` on teleport!), dest `(16, 106, 16)`.
9. **L324 wool teleporters:** `block(0,-3,0)==YELLOW_WOOL` → `y+64`; `block(0,-3,0)==RED_WOOL` → `y-64` (instant when `level324-green-wool-ramp=false`); `block(0,-2,0)==GREEN_WOOL` → glitch ramp `+4/t` (`glitchTimer = tick/30`, max `4.0`) + when `level324-green-wool-ramp=true` and `glitchTimer >= 3.0` → `y-65` and reset `glitchTimer = 0`!
10. **Party mode fix:** With `party-mode = true` and 3 players in L0 (1 in stairwell chunk at `y=11`, 2 wandering in other chunks at `y=20`), ALL 3 transition to L1 — players in the triggering player's stairwell chunk keep their relative `(px - chunkStartX, py + 15, pz - chunkStartZ)` offset, while companions in other chunks land safely at **`targetLevel.spawnPos()`** (`(6, 22, 3)` in L1, `(0.5, 20, 8)` in L2 — NEVER `y = 35` above the ceiling!).
11. **Respawn during active `Level2Warp`:** Ramping `staticProgress` (`overlayState=6`) at `t=6000..8000ms` and clearing it at `t=8000ms` NEVER clears `PlayerShaderState.warpAngle` — `WorldDayShaderChannel` resumes transmitting the intact `warpAngle` immediately at `t=8000ms`!

- [ ] **Step 2: Implement `TransitionRoute`, `TransitionService`, and `DeathAndVoidListener`**
- [ ] **Step 3: Run `TransitionServiceTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.transitions.TransitionServiceTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/transitions/ theback-plugin/src/test/java/com/theback/transitions/
git commit --no-verify -m "feat: implement TransitionService (all 9 routes + L324 wool) and Death/youCantEscape sequence"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.transitions.TransitionServiceTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] Poolrooms → InfGrass checks **TOTAL light** (`max(skyLight, blockLight) == 0`), never `blockLight` alone.
- [ ] `InfGrass → Overworld` checks `stuck_in_the_backrooms` BEFORE consuming/restoring `SessionStore`.
- [ ] `L1 → L324` is disabled by default (`enable-level1-to-level324: false`) and applies `yaw -= 90` when enabled.
- [ ] Void rescue and `PlayerDeathEvent` are null-safe (zero inverted `Optional.get()` or null SkinWalker NPEs).

---

## Phase 4 Test Gate

1. `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }` → ALL Phase 1–4 JUnit tests PASS, jar `< 5 MB`.
2. **Full Vanilla `1.21.11` Walkthrough Test:**
   - Start in Overworld with armor + offhand + hotbar items → suffocate → Fall Cutscene → explore L0 → open a `wooden_crate` (verify `1..3` backshrooms / `1` canned food + barrel sounds) → sprint until stamina `0` (verify tired + exhaustion + auto-resume after `201`) → jump (verify `JUMP_STRENGTH=0`) → descend stairwell L0 → L1 → L2 → walk `300m` → Poolrooms → verify acid water hurts ONLY during sunset/sunrise (`0.25`/`0.75`) → enter dark exit (`totalLight == 0`) → InfGrass → climb exit → return to Overworld with full original armor/offhand/hotbar intact!
   - Test `/level level324`: verify storm, wool teleporters (`YELLOW_WOOL` +64, `RED_WOOL` -64), puddle teleport (`(300, 0)`), and `red_dirt` exit (`>= 100m`).
   - Die in Backrooms → verify `80t` auto-respawn at death spot + `6000ms` `youCantEscape` + `theback:noescape` + `6000..8000ms` static materialization.

## Phase 4 Review Gate

- [ ] Poolrooms → InfGrass checks **TOTAL light** (`max(sky, block) == 0`), NOT `blockLight` alone.
- [ ] `stuck_in_the_backrooms` never leaks/restores Overworld inventory on redirect to Level 0.
- [ ] `wooden_crate` drops `1..3` backshrooms (never `0`) and uses `note_block` carrier (zero Overworld `barrel` hijack).
- [ ] Footsteps have zero doubling in Backrooms and Overworld wood footsteps still work normally.
- [ ] All 12 world events trigger via `/backroomsevent` (including L2 `Level2Ambience` and L324 `ScreechSoundEvent` via `/backroomsevent ambience`) with zero console errors.
