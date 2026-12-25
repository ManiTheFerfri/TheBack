# Phase 2 — Virtual Macro-Cell Worldgen Engine, Custom Dimensions & 120-Fixture Parity Gate

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only. Pay extreme attention to the **inverted maze compass (`North=+Z / West=+X`)** and the **two RNG endpoint semantics (`MC nextBetween` inclusive vs `java.util.Random.nextInt` exclusive-upper)**!

**Goal:** Implement validated `TheBackConfig`, O(1) `CarrierRegistry` + `NoteBlock` protection + the Overworld `NoteBlockCarrierGuard` + `DisplayChunkIndex`, fail-closed Gzip NBT structure loader & palette translator (all 285 NBTs), Caffeine-cached virtual `MacroCell` (`80×80`) engine, all 6 exact upstream chunk/maze generators (`parallel-deterministic` + `source-replay`), `LightLeaseRegistry`, `/spb` (including `/spb gamerule stuck_in_the_backrooms`) & `/level` commands, headless Paper `SelfTest`, and a deterministic golden-snapshot & structural-invariant parity harness.

**Architecture:** Moonrise async chunk threads never touch neighbor worlds OR chunk PDC (`ChunkData` has no `PersistentDataContainer` and `world.getChunkAt` deadlocks Moonrise!). Instead, `ChunkGenerator#generateNoise` queries a single-flight Caffeine `LoadingCache<MacroCellKey, MacroCell>` that runs exact upstream structure + maze placement inside a per-level-height-bounded `short[]` `VirtualStructureWorld`, copies ONLY the requested `16×16` chunk slice into Paper's `ChunkData`, and leaves the `MacroCell`'s chunk-scoped `ItemDisplay` prop list cached for main-thread `ChunkLoadEvent` to persist once into chunk PDC (`theback:props_v1`)!

**Tech Stack:** Java 25, Paper API, Caffeine, JOML (`SimplexNoise`), JUnit 5, Node (`tools/snapshot-diff.mjs`).

**Spec:** [`project.md`](../../project.md) §5, §6, §8.1, §8.2, §12, §13, §14 (Phase 2).

---

### Task 2.1: `TheBackConfig`, `CarrierRegistry`, `NoteBlock` Protection + Overworld Carrier Guard & `DisplayChunkIndex`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/config/TheBackConfig.java`
- Create: `theback-plugin/src/main/java/com/theback/carrier/CarrierDefinition.java`
- Create: `theback-plugin/src/main/java/com/theback/carrier/CarrierRegistry.java`
- Create: `theback-plugin/src/main/java/com/theback/carrier/NoteBlockProtectionListener.java`
- Create: `theback-plugin/src/main/java/com/theback/carrier/NoteBlockCarrierGuard.java` (prevents an Overworld note block from EVER reaching an allocated carrier state — builds its guarded `(instrument, note)` set directly from `CarrierRegistry` (**ONLY the 28 manifest-allocated pairs**, e.g. `custom_head:1..24` + `wither_skeleton:1..4` — NOT all 120 mob-head pairs; the other 92 unallocated mob-head pairs map to vanilla `minecraft:block/note_block` and stay untouched!) and uses **Strategy A ONLY**: evicts stale `wasPowered` entries before checking `isAllocatedCarrierPair` (and on `BlockBreakEvent`/`ChunkUnloadEvent`), runs `onPlayerInteract` and `onBlockPlace` at **`EventPriority.MONITOR, ignoreCancelled = true`** to clear `nb.setPowered(false)` (`applyPhysics=false`) on right-click tune into an allocated pair, schedule a 1-tick post-tune sync when tuning **away** from an allocated pair into an unallocated pair while indirectly powered (re-setting `nb.setPowered(true)` with `applyPhysics=false` and evicting `wasPowered` on the next tick instead of mutating synchronously while still allocated), and clear `nb.setPowered(false)` on `y+1` skull placement above an already-powered allocated pair, plus belt-and-suspenders clearing in `BlockPhysicsEvent`, cancels `BlockPhysicsEvent` on the 28 allocated pairs outside Backrooms worlds to keep `powered=false` AND manually triggers the vanilla mob-head note sound on rising redstone edge (`!wasPowered && block.isBlockIndirectlyPowered()`) so BOTH vanilla appearance AND vanilla redstone note sound are preserved! See `project.md` §8.1 row A.)
- Create: `theback-plugin/src/main/java/com/theback/carrier/ChunkPropsStore.java`
- Create: `theback-plugin/src/main/java/com/theback/carrier/DisplayChunkIndex.java`
- Create: `theback-plugin/src/main/java/com/theback/carrier/NarrowPoleCollisionListener.java` (enforces exact `6×16×6` px `power_pole`/`power_pole_top` & `4×16×4` px `pole` horizontal AABB pushback against `AIR` blocks indexed by `DisplayChunkIndex` — zero invisible `16×16` `BARRIER` snagging and zero Overworld block pollution!)
- Create: `theback-plugin/src/main/resources/config.yml`
- Test: `theback-plugin/src/test/java/com/theback/carrier/CarrierRegistryTest.java`

**Interfaces:**
- Consumes: Bundled `/carrier-manifest.json` from Phase 1 Task 1.3.
- Produces:
  - `TheBackConfig.load(FileConfiguration)` (immutable record matching `PLAN.md` §Shared Contracts C) and `TheBackConfig.reload(FileConfiguration)` → `ReloadResult(TheBackConfig config, List<String> restartRequiredWarnings)` (hot-reloadable keys — every section except `world` — apply immediately; boot-only `world.*` keys keep their boot value and are listed in `restartRequiredWarnings`; consumed by `/spb reload` and Phase 7's `ConfigReloadAndRestartTest`)
  - `CarrierRegistry`: `int resolveStateId(String upstreamBlockId, Map<String, String> props)` (O(1), fail-closed on unknown block/property!), `CarrierState byStateId(int id)`, `CarrierState byBlockData(BlockData data)`, `boolean isManagedNoteBlock(BlockData data)`
  - `NoteBlockCarrierGuard`: `boolean isAllocatedCarrierPair(String instrument, int note)` (built directly from `CarrierRegistry` — true iff the pair is one of the **28** manifest-allocated `(mob-head instrument, note ∈ [1..24])` pairs, e.g. `custom_head:1..24` + `wither_skeleton:1..4`, NOT all 120 mob-head pairs!), `void onBlockPhysics(BlockPhysicsEvent e)` (Strategy A ONLY: in non-Backrooms worlds, BEFORE checking `isAllocatedCarrierPair`, removes stale `wasPowered` entries if `block.getType() != Material.NOTE_BLOCK || !block.isBlockIndirectlyPowered()`; then for any of the 28 allocated pairs, clears `nb.setPowered(false)` (`applyPhysics=false`) if `nb.isPowered()` is observed, cancels physics to keep `powered=false`, AND manually triggers the vanilla mob-head note sound on rising redstone edge `!wasPowered && block.isBlockIndirectlyPowered()`), `void onPlayerInteract(PlayerInteractEvent e)` (**`EventPriority.MONITOR, ignoreCancelled = true`** — clears `nb.setPowered(false)` with `applyPhysics=false` right before vanilla right-click tuning enters one of the 28 allocated pairs, seeding `wasPowered` if indirectly powered, without cancelling tuning; AND when right-click tuning **away** from an allocated pair into an unallocated pair `isAllocatedCarrierPair(instrument, note) && !isAllocatedCarrierPair(instrument, (note + 1) % 25)` while `block.isBlockIndirectlyPowered()`, schedules a **1-tick post-tune sync** [NEVER setting `nb.setPowered(true)` synchronously while `note` is still allocated!] that verifies on the next tick the block is now an unallocated `note_block`, `!nb.isPowered()`, and `block.isBlockIndirectlyPowered()`, then sets `nb.setPowered(true)` (`applyPhysics=false`) and removes `key` from `wasPowered`), `void onBlockPlace(BlockPlaceEvent e)` (**`EventPriority.MONITOR, ignoreCancelled = true`** — clears `nb.setPowered(false)` with `applyPhysics=false` and seeds `wasPowered` if a mob head/skull is placed at `y+1` above an already-powered note block whose resulting `(headInstrument, note)` is in the 28 allocated pairs), plus `onBlockBreak(BlockBreakEvent)` / `onChunkUnload(ChunkUnloadEvent)` `wasPowered` cleanup. Config key `overworld.note-block-carrier-guard` (default `true`; `false` restores the unguarded behaviour and accepts the visual leak).
  - `DisplayChunkIndex`: spawns/despawns chunk-managed `ItemDisplay` props on `ChunkLoadEvent`/`ChunkUnloadEvent` (tagging each entity with PDC `theback:managed_prop = 1` so stale props are cleaned idempotently with zero duplication!).

**Upstream References:** `project.md` §8.1, §8.2, §12.

- [ ] **Step 1: Write failing test `CarrierRegistryTest.java`**

Assert:
1. `CarrierRegistry.loadBundled()` loads all 74 blocks without throwing.
2. `resolveStateId("spb-revamped:wall_block", Map.of("bottom_wall", "true"))` and `"false"` map to two distinct `note_block` carriers.
3. `resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "true", "copy", "false", "blackout", "false"))` maps to `lit`; setting `blackout="true"` maps to `unlit`.
4. `resolveStateId("spb-revamped:new_stairs", Map.of("facing", "north"))` maps to `waxed_exposed_cut_copper_stairs[facing=south]` (exact N/S swap!) and `east` ↔ `west`.
5. Unknown block ID `"spb-revamped:does_not_exist"` throws `IllegalArgumentException` (fail-closed!).
6. Zero `note_block` entries contain `"trumpet"`, `"powered": "false"`, `"note": "0"`, or melodic Overworld instruments (`harp`..`pling`).
7. `NarrowPoleCollisionListener` math: player moving beside a `power_pole` (`halfWidth=0.1875`, `[5..11]` px, centered at `x + 0.5`) at **`x - 0.05`** (distance `0.55 > 0.3 + 0.1875 = 0.4875` from center) passes cleanly without snagging, while overlapping `|dx| < 0.4875 && |dz| < 0.4875` pushes cleanly along the minimum-penetration horizontal axis!
8. `NoteBlockProtectionListener`: ignores `NotePlayEvent`, `BlockPhysicsEvent`, and `PlayerInteractEvent` in non-Backrooms worlds (e.g. `minecraft:overworld`) EVEN IF a block matches an allocated `BlockData`, while cancelling them inside `theback:*` worlds (except `wooden_crate` right-click)!
9. `NoteBlockCarrierGuard`: (a) using the 28 manifest-allocated pairs built from `CarrierRegistry`, `isAllocatedCarrierPair("custom_head", 1)` and `isAllocatedCarrierPair("wither_skeleton", 1)` are `true`, while `isAllocatedCarrierPair("creeper", 1)`, `isAllocatedCarrierPair("wither_skeleton", 24)` (unallocated mob-head pairs!), `isAllocatedCarrierPair("custom_head", 0)`, and `isAllocatedCarrierPair("harp", 1)` are all `false`; (b) a `BlockPhysicsEvent` on an allocated pair (`note_block[instrument=custom_head,note=1]` / `note_block[instrument=wither_skeleton,note=1]`) in `minecraft:overworld` is **CANCELLED** (the Overworld note block keeps the vanilla model and stays `powered=false`, clearing `nb.setPowered(false)` if ever observed `true`) AND on a rising redstone edge (`!wasPowered && block.isBlockIndirectlyPowered()`) the guard manually plays the vanilla mob-head note sound, while the same event inside a `theback:*` world is **NOT** cancelled by the guard (the Backrooms carrier keeps working); (c) a `BlockPhysicsEvent` on an unallocated mob-head pair (`note_block[instrument=creeper,note=1]` or `note_block[instrument=wither_skeleton,note=24]`) OR a melodic instrument (`note_block[instrument=bass,note=1]`) in the Overworld is **NOT** cancelled; (d) Overworld `PlayerInteractEvent` (`EventPriority.MONITOR, ignoreCancelled = true`) right-click tune (`!player.isSneaking()` or hands empty) from a powered `note=0` into allocated `(custom_head, 1)` clears `nb.setPowered(false)` (`applyPhysics=false`), seeds `wasPowered` if indirectly powered, and leaves the event uncancelled so vanilla tuning + sound proceed — while a cancelled interact (e.g. protection plugin) is ignored with zero block mutation; (e) Overworld `BlockPlaceEvent` (`EventPriority.MONITOR, ignoreCancelled = true`) placing a `wither_skeleton` skull at `y+1` above a powered `note_block[note=1]` clears `nb.setPowered(false)` (`applyPhysics=false`) and seeds `wasPowered` — while a cancelled place is ignored with zero block mutation; (f) **tuning away from an allocated pair while continuously powered:** right-click tuning away from an allocated pair into an unallocated pair (`isAllocatedCarrierPair(instrument, note) && !isAllocatedCarrierPair(instrument, (note + 1) % 25)`, e.g. `(wither_skeleton, 4)` → `(wither_skeleton, 5)` or `(custom_head, 24)` → `(custom_head, 0)`) while `block.isBlockIndirectlyPowered()` does **NOT** set `nb.setPowered(true)` synchronously while `note` is still allocated (preventing a Backrooms model flicker/leak if a protection plugin cancels the interact!), and instead schedules a 1-tick post-tune sync that on the next tick verifies the block is now an unallocated `note_block`, `!nb.isPowered()`, and `block.isBlockIndirectlyPowered()`, then sets `nb.setPowered(true)` (`applyPhysics=false`) and removes `key` from `wasPowered` (so a subsequent unrelated neighbor update does NOT fire a spurious rising-edge sound!); (g) **stale `wasPowered` latch sequence:** power allocated `(wither_skeleton, 1)` (plays rising-edge sound) → retune to `note=0` → unpower (physics at `note=0` evicts `wasPowered` before the allocated-pair check!) → retune back to `note=1` → repower plays the rising-edge sound again (and `BlockBreakEvent` / `ChunkUnloadEvent` also evict `wasPowered` entries); (h) with `overworld.note-block-carrier-guard: false` the Overworld event is NOT cancelled (escape hatch); (i) the guard compiles against Paper `1.21.11` WITHOUT `BlockPhysicsEvent#getNewData()` or `getChangedBlockData()` (using Strategy A ONLY — cancelling iff the block's CURRENT state is one of the 28 allocated pairs), plus the real-server redstone probe described in Step 2.

- [ ] **Step 2: Implement `TheBackConfig`, `CarrierRegistry`, `NoteBlockProtectionListener`, `NoteBlockCarrierGuard`, `ChunkPropsStore`, `DisplayChunkIndex`, and `NarrowPoleCollisionListener`**

- `NoteBlockCarrierGuard` (the Overworld half of the note-block carrier contract — complements `NoteBlockProtectionListener`, which protects the Backrooms carriers):
  - **WHY:** `assets/minecraft/blockstates/note_block.json` is dimension-global, so the **28 manifest-allocated** `(mob-head instrument, note ∈ [1..24], powered=true)` states (drawn from the 120-state mob-head pool, e.g. `custom_head:1..24` + `wither_skeleton:1..4` — the other 92 unallocated mob-head pairs map to vanilla `minecraft:block/note_block` and stay untouched!) are reachable in the Overworld — and every mob-head instrument is obtainable in survival by placing a mob-head block **on top of (`y+1`)** a note block (NOT by right-clicking!). Without this guard, an Overworld note block on one of those 28 allocated pairs that becomes redstone-powered (either powered in place, right-click tuned while already powered, or given a skull at `y+1` while already powered) renders a Backrooms model while powered (a visible Overworld leak the resource pack cannot avoid). Vanilla `note_block` has **no** raised powered model — the sole visual change on `powered=true` would be our own custom blockstate entry.
  - **HOW (Strategy A ONLY, exact 28-pair set from `CarrierRegistry`):** build the guarded `(instrument, note)` set directly from `CarrierRegistry` (ONLY the **28** manifest-allocated pairs — NOT all 120 mob-head pairs!). On every listener below, FIRST `if (LevelManager.isBackroomsWorld(world)) return;` — the guard NEVER touches Backrooms carriers:
    - **Do NOT call `event.getNewData()` (does not exist on Paper `1.21.11`) and do NOT use `event.getChangedBlockData()` (it reports the triggering neighbor block, NOT a proposed target state — Strategy B is non-viable and dropped).**
    - **`onBlockPhysics(BlockPhysicsEvent e)` — stale `wasPowered` eviction + Strategy A + rising-edge vanilla note playback:**
      1. **FIRST (BEFORE checking `isAllocatedCarrierPair`):** if `wasPowered.contains(key)` and (`block.getType() != Material.NOTE_BLOCK` || `!block.isBlockIndirectlyPowered()`), call `wasPowered.remove(key)` so unpowering while retuned to `note=0` (or after breaking/replacing the block) NEVER leaves a stale latch that suppresses future rising edges!
      2. Then check if `block`'s **current** `BlockData` is a `note_block` matching `isAllocatedCarrierPair(instrument, note)` (one of the 28 allocated pairs). If not, return without cancelling.
      3. **Belt-and-suspenders:** if `nb.isPowered()` is ever observed `true` on an allocated pair, call `nb.setPowered(false); block.setBlockData(nb, false);` before cancelling.
      4. Cancel `BlockPhysicsEvent` so `powered` stays `false` and the client keeps rendering the vanilla `minecraft:block/note_block` model. When `!wasPowered.contains(key) && block.isBlockIndirectlyPowered()`, manually trigger the vanilla mob-head note sound at the note block (and emit the note particle) and add `key` to `wasPowered`! That way cancelling `BlockPhysicsEvent` does **not** silence redstone-triggered mob-head note blocks — acceptance test `(4)` passes cleanly!
    - **`onPlayerInteract(PlayerInteractEvent e)` (`@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)`) — close right-click tune-into loophole & sync tune-away:** on `RIGHT_CLICK_BLOCK` targeting a `note_block` when `!player.isSneaking()` or hands are empty:
      - **Tuning into an allocated pair:** if `nb.isPowered()` and `isAllocatedCarrierPair(instrument, (note + 1) % 25)`, call `nb.setPowered(false); block.setBlockData(nb, false);` right before vanilla cycles `note` (and add `key` to `wasPowered` if `block.isBlockIndirectlyPowered()` so no duplicate rising-edge sound fires). Do **NOT** cancel the event so vanilla tuning and tune sound run normally!
      - **Tuning away from an allocated pair while continuously powered:** if `isAllocatedCarrierPair(instrument, note) && !isAllocatedCarrierPair(instrument, (note + 1) % 25)` while `block.isBlockIndirectlyPowered()`, schedule a **1-tick post-tune sync** (**NEVER** set `nb.setPowered(true)` synchronously while `note` is still allocated — that would flicker or leak the Backrooms model if a protection plugin cancels the interact!): on the next tick, verify the block is now an unallocated `note_block`, `!nb.isPowered()`, and `block.isBlockIndirectlyPowered()`, then set `nb.setPowered(true)` (`applyPhysics=false`) and remove `key` from `wasPowered` (preventing a spurious rising-edge sound on the next unrelated neighbor update).
    - **`onBlockPlace(BlockPlaceEvent e)` (`@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)`) — close `y+1` head-place loophole:** when placing a mob head/skull at `y+1` above an already-powered `note_block` whose resulting `(headInstrument, note)` is in `isAllocatedCarrierPair(...)`, call `nb.setPowered(false); below.setBlockData(nb, false);` and seed `wasPowered` if `below.isBlockIndirectlyPowered()`.
    - **`onBlockBreak(BlockBreakEvent e)` & `onChunkUnload(ChunkUnloadEvent e)`:** remove `key` from `wasPowered` on block break and evict all `wasPowered` entries belonging to the unloaded chunk on chunk unload.
    - **Bounded side effect to verify:** because the cancellation is on the note block itself, test removing the mob-head block at `y+1` in the real-server probe (Phase 0 Spike 1) — if `instrument` stays frozen while allocated, narrow the cancellation to redstone updates (verified to still pin `powered=false`) or document the frozen-instrument behavior explicitly.
    - **Real-server acceptance (a unit test is NOT sufficient):** in `minecraft:overworld` place a note block with an actually allocated mob head at `y+1` (e.g. `wither_skeleton` skull, producing `instrument=wither_skeleton`, tuned to `note=1`), apply a redstone power source, and confirm (1) `powered` stays `false` (`getBlockData()`), (2) the rendered model stays `minecraft:block/note_block`, (3) `note`/`instrument` are unchanged, and (4) the rising-edge vanilla mob-head note sound plays cleanly; also test (5) power at `note=0` → right-click tune to allocated `note=1` (`powered == false`, vanilla model, vanilla tune sound), (6) place skull at `y+1` above an already-powered `note_block[note=1]` (`powered == false`, vanilla model), (7) tune away from an allocated pair while continuously powered (e.g. `(wither_skeleton, 4)` → `(wither_skeleton, 5)`: next tick `powered == true`, `key` evicted from `wasPowered`, unrelated neighbor update produces no spurious rising-edge sound), (8) power at `note=1` → retune to `note=0` → unpower → retune back to `note=1` → repower (rising-edge sound plays again), and (9) remove the head at `y+1` and record whether `instrument` updates. Repeat with an unallocated mob-head pair (`instrument=creeper, note=1` or `wither_skeleton, 24`) and melodic `instrument=bass` (both must power normally!) and inside `theback:level0` (must power normally). Attach the screenshots to the Phase 2 Review Gate. An admin `/setblock note_block[...]` that writes `powered=true` directly bypasses all physics and is a documented residual outside this guard's scope.
  - **DEVIATION (bounded and documented):** the Overworld note block keeps its vanilla model (vanilla `note_block` has NO raised powered model), its vanilla pitch (`note`), and its vanilla redstone mob-head note sound (via rising-edge playback); the only bounded side effect to watch is physics updates on the 28 allocated pairs while `y+1` head removal is probed. `overworld.note-block-carrier-guard: false` disables the guard and accepts the visual leak instead.
  - **NEVER** reset or rewrite the note block's `note` value, NEVER cancel `NotePlayEvent`/`PlayerInteractEvent` in non-Backrooms worlds (the Overworld `PlayerInteractEvent` handler only clears `powered=false` without cancelling so vanilla tuning + sound run normally), and NEVER touch a note block outside the 28 manifest-allocated pairs (all 16 melodic instruments and the 92 unallocated mob-head pairs stay untouched).
- `NoteBlockProtectionListener` (STRICTLY scoped to Backrooms worlds!):
  - **FIRST** check `if (!LevelManager.isBackroomsWorld(event.getBlock().getWorld())) return;` on ALL THREE handlers (`NotePlayEvent`, `BlockPhysicsEvent`, `PlayerInteractEvent`), so Overworld note blocks are NEVER cancelled even if their `BlockData` matches an allocated state!
  - Inside `theback:*` worlds:
    - Cancel `NotePlayEvent` for all `note_block`s.
    - Cancel `BlockPhysicsEvent` when `registry.isManagedNoteBlock(event.getBlock().getBlockData())` (prevents redstone/adjacent-block updates from changing `instrument`/`powered`!).
    - Cancel `PlayerInteractEvent` (`RIGHT_CLICK_BLOCK`) when `registry.isManagedNoteBlock(event.getBlock().getBlockData())` (preserving the `wooden_crate` exception handled by Phase 4's `CrateStore`!) and schedule next-tick `player.sendBlockChange(loc, data)` so client prediction never shows a retuned note block.
- `ChunkPropsStore`: persists compact binary records `(relX, y, relZ, carrierStateId)` in chunk PDC (`theback:props_v1`) — written strictly on the **main thread** during `ChunkLoadEvent` (when `theback:props_v1` is absent, pulling the chunk's prop slice from `MacroCellCache` and writing it to `chunk.getPersistentDataContainer()` — **NEVER** from async `ChunkGenerator#generateNoise`!).
- `DisplayChunkIndex` + `NarrowPoleCollisionListener`: on `ChunkLoadEvent`, ensures `ChunkPropsStore` has hydrated `theback:props_v1`, removes any orphan `ItemDisplay` with `theback:managed_prop` not matching the list, spawns missing `ItemDisplay`s (`persistent = false` so they never bloat region `.mca` entity storage — regenerated deterministically on chunk load from compact `props_v1`!), and indexes all `collider == NARROW_AABB` pole coordinates (`power_pole`/`power_pole_top` `halfWidth=0.1875`, `pole` `halfWidth=0.125`) for `NarrowPoleCollisionListener` to enforce narrow horizontal pushback on `PlayerMoveEvent` inside `theback:*` worlds! On `ChunkUnloadEvent`, removes both `ItemDisplay`s and narrow-pole index entries cleanly.

- [ ] **Step 3: Run test and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.carrier.CarrierRegistryTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/resources/config.yml theback-plugin/src/main/java/com/theback/config/ theback-plugin/src/main/java/com/theback/carrier/ theback-plugin/src/test/java/com/theback/carrier/
git commit --no-verify -m "feat: implement TheBackConfig, O(1) CarrierRegistry, scoped NoteBlock protection, Overworld NoteBlock carrier guard, DisplayChunkIndex, and narrow pole collision"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.carrier.CarrierRegistryTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `DisplayChunkIndex` spawns `ItemDisplay`s with `setPersistent(false)` backed by chunk PDC `props_v1` (prevents entity duplication on reload/crash!).
- [ ] `CarrierRegistry` fails closed on unknown upstream block names.
- [ ] `NoteBlockProtectionListener` checks `LevelManager.isBackroomsWorld(...)` BEFORE `registry.isManagedNoteBlock(...)`, preserving Overworld note blocks and the `wooden_crate` exception.
- [ ] `NoteBlockCarrierGuard` builds its guarded set directly from `CarrierRegistry` (**ONLY the 28 manifest-allocated pairs**, NOT all 120 mob-head pairs), uses Strategy A ONLY (cancels `BlockPhysicsEvent` on the 28 allocated pairs outside Backrooms worlds to keep `powered=false` + belt-and-suspenders `setPowered(false)` + rising-edge vanilla sound), runs `onPlayerInteract` and `onBlockPlace` at **`EventPriority.MONITOR, ignoreCancelled = true`** to close the right-click tune-into and `y+1` skull placement loopholes AND schedule a 1-tick post-tune sync when tuning **away** from an allocated pair into an unallocated pair while continuously powered (never setting `nb.setPowered(true)` synchronously while still allocated; next tick verifies unallocated `note_block` + `!nb.isPowered()` + `isBlockIndirectlyPowered()`, sets `nb.setPowered(true)` with `applyPhysics=false`, and evicts `key` from `wasPowered`), evicts stale `wasPowered` entries before `isAllocatedCarrierPair` (plus `BlockBreakEvent`/`ChunkUnloadEvent`), the real-server probe verifies `powered == false` + vanilla model + rising-edge sound + powered-tune + tune-away-while-powered + stale-latch cleanup + unallocated mob-head passthrough + `y+1` head-removal behavior, and the guard NEVER alters the note block's `note` value.
- [ ] `NarrowPoleCollisionListener` enforces exact `6×16×6` / `4×16×4` px horizontal AABB pushback for poles without placing `16×16` `BARRIER` blocks.

---

### Task 2.2: Gzip Structure NBT Loader, BlockRotation Math & Fail-Closed 285-NBT Validator

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/nbt/NbtReader.java` (clean, ~180-line pure-Java Gzip NBT parser supporting all 12 NBT tags — zero NMS dependency!)
- Create: `theback-plugin/src/main/java/com/theback/nbt/BlockRotation.java` (`NONE`, `CLOCKWISE_90`, `CLOCKWISE_180`, `COUNTERCLOCKWISE_90` + exact Minecraft `rotate(x, z)` and property rotation for `facing`, `axis`, `rotation`!)
- Create: `theback-plugin/src/main/java/com/theback/nbt/StructureTemplate.java` (compact immutable template: `sizeX/Y/Z`, `int[] paletteCarrierIds`, `int[] packedBlocks`, `List<MarkerEntry>` for wool markers / `wooden_crate` / `drawing_marker` / `fluorescent_light` / `lever`!)
- Create: `theback-plugin/src/main/java/com/theback/nbt/StructureRepository.java` (lazy-cached loader over `/data/spb-revamped/structures/<name>.nbt` returning `Optional<StructureTemplate>` — returns `Optional.empty()` for the 2 intentionally missing `poolrooms/dark/` NBTs!)
- Test: `theback-plugin/src/test/java/com/theback/nbt/All285StructuresValidationTest.java`

**Interfaces:**
- Consumes: `CarrierRegistry`, bundled `/data/spb-revamped/structures/**/*.nbt` (all 285 files).
- Produces: `StructureRepository.find(String relativePath)` → `Optional<StructureTemplate>`, `StructureTemplate.rotatePos(int lx, int ly, int lz, BlockRotation rot)` and `rotateState(int stateId, BlockRotation rot)`.

**Upstream References:** `upstream/src/main/resources/data/spb-revamped/structures/**` (285 files), `MazeCell.java:247-271` (exact pivot/rotation offsets), `PoolroomsChunkGenerator.java:227-236`.

- [ ] **Step 1: Write failing test `All285StructuresValidationTest.java`**

Scan ALL 285 `.nbt` files in `/data/spb-revamped/structures/` and assert:
1. Every single one of the 285 `.nbt` files parses without error.
2. Every palette entry (`minecraft:*` OR `spb-revamped:*`) translates cleanly via `CarrierRegistry` (for `spb-revamped:*`) or vanilla material table (for `minecraft:*`, e.g., `air`, `structure_void`, `water`, `red_wool`, `lime_wool`, `cyan_wool`, `yellow_wool`, `purple_wool`, `orange_wool`, `pink_wool`, `blue_wool`, `green_wool`, `lever`, `iron_bars`, etc.) — **ZERO unknown blocks**!
3. Exact crate audit: exactly **54** `wooden_crate` block entities found across the exact **14** NBTs (`level0`: `aroom_5`×4, `aroom_8`×3, `broom_3`×4, `eroom_1`×2, `eroom_3`×4, `eroom_8`×2 = 19; `level1`: `croom_6`×3, `croom_12`×2, `croom_23`×2, `droom_9`×1, `eroom_3`×4, `eroom_13`×4, `eroom_20`×2, `storage`×17 = 35).
4. Exact `drawing_marker` audit: exactly **28** `drawing_marker` blocks found across 22 Level 0 NBTs.
5. `StructureRepository.find("poolrooms/dark/megaroom_16x16_1")` and `"poolrooms/dark/megaroom_16x24_3"` return `Optional.empty()`.
6. Verify `BlockRotation` math matches vanilla `StructureTemplate.transformAround(pos, NONE, rot, pivot)`:
   - `NONE`: `(x, y, z)`
   - `CLOCKWISE_90`: `(-z, y, x)` relative to pivot (so `pivot + (-lz, ly, lx)`)
   - `CLOCKWISE_180`: `(-x, y, -z)` relative to pivot
   - `COUNTERCLOCKWISE_90`: `(z, y, -x)` relative to pivot!

- [ ] **Step 2: Implement `NbtReader`, `BlockRotation`, `StructureTemplate`, and `StructureRepository`**

Important subtle details to get 100% right:
- **`minecraft:structure_void`** in any `.nbt` MUST NOT overwrite existing blocks in `VirtualStructureWorld` (skip it during placement, matching vanilla `StructureTemplate.place`!). **`minecraft:air`** DOES overwrite existing blocks.
- When rotating a palette block by `BlockRotation`: rotate horizontal `facing` (`north → east → south → west` for `CW_90`), `axis` (`x ↔ z` for `CW_90`/`CCW_90`), `facing` on `wall_mount`/`6-way` blocks (`up`/`down` unchanged, horizontal rotated), and `lever` `facing`!
- Preserve `PoolroomsChunkGenerator`'s `place(world, pos, pivot, data, random, 2)` distinction where `pos != pivot` (`COUNTERCLOCKWISE_90` uses `pos=(X, 18, Z + roomHeight - 1)` and `pivot=(X, 19, Z + roomWidth - 1)` — wait: in vanilla `StructureTemplate.place(world, pos, pivot, placementData, random, flags)`, the `pivot` parameter is actually `blockPos` passed to `StructureProcessor`s, while **rotation pivot inside `StructureTemplate.transform()` is ALWAYS `placementData.getPosition()` = `(0, 0, 0)` local origin**! Verify that in `StructureTemplate.transform(placementData, blockPos)`! That means a local block `(lx, ly, lz)` placed at `pos` with `placementData` (default pivot `BlockPos.ORIGIN`) lands at:
  - `NONE`: `(pos.x + lx, pos.y + ly, pos.z + lz)`
  - `CLOCKWISE_90`: `(pos.x - lz, pos.y + ly, pos.z + lx)`
  - `CLOCKWISE_180`: `(pos.x - lx, pos.y + ly, pos.z - lz)`
  - `COUNTERCLOCKWISE_90`: `(pos.x + lz, pos.y + ly, pos.z - lx)`!
  Check this against `MazeCell.java:247-271`: for a `16×16` room (`lx, lz ∈ 0..15`), `CW_90` passes `pos = (wx + 15, 20, wz)` so `pos.x - lz ∈ [wx..wx+15]` and `pos.z + lx ∈ [wz..wz+15]`! And for `PoolroomsChunkGenerator` `CCW_90` on a `16×24` template (`lx ∈ 0..15, lz ∈ 0..23`) placed as `24×16` (`roomWidth=24, roomHeight=16`), `pos = (X, 18, Z + 15)` so `pos.x + lz ∈ [X..X+23]` and `pos.z - lx ∈ [Z..Z+15]`! The math matches to the single block!).

- [ ] **Step 3: Run `All285StructuresValidationTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.nbt.All285StructuresValidationTest } finally { Pop-Location }`
Expected: PASS (all 285 NBTs, 54 crates, 28 drawing markers verified!).

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/nbt/ theback-plugin/src/test/java/com/theback/nbt/
git commit --no-verify -m "feat: add Gzip NBT structure loader, exact vanilla rotation math, and 285-NBT validation gate"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.nbt.All285StructuresValidationTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `minecraft:structure_void` is skipped on placement; `minecraft:air` overwrites.
- [ ] `CCW_90` lands `(lx, lz)` at `(pos.x + lz, pos.z - lx)` and `CW_90` lands at `(pos.x - lz, pos.z + lx)`.
- [ ] All 285 `.nbt` files pass with zero unknown palette blocks.

---

### Task 2.3: Virtual `MacroCell` Synthesis Engine, `RngSource` & `MazeCell`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/worldgen/RngSource.java` (explicit methods: `nextBetweenInclusive(int min, int max)` for MC `Random.nextBetween`, `nextIntExclusive(int origin, int bound)` for `java.util.Random.nextInt(origin, bound)`, `nextBoolean()`, `nextFloat()`, deterministic `forMacroCell(long worldSeed, int mx, int mz, long salt)`)
- Create: `theback-plugin/src/main/java/com/theback/worldgen/VirtualStructureWorld.java` (`short[]` packed block buffer covering `(minX..maxX, minY..maxY, minZ..maxZ)` + crate list + display-prop list; out-of-bounds reads return `AIR` and out-of-bounds writes safely clip!)
- Create: `theback-plugin/src/main/java/com/theback/worldgen/MacroCellKey.java` (`record MacroCellKey(String levelId, int mx, int mz)`)
- Create: `theback-plugin/src/main/java/com/theback/worldgen/MacroCellCache.java` (single-flight Caffeine `LoadingCache<MacroCellKey, VirtualStructureWorld>`)
- Create: `theback-plugin/src/main/java/com/theback/worldgen/maze/MathStuff.java` (`rotateBits(int byteIn, int distance)` verbatim from `upstream/src/main/java/com/sp/util/MathStuff.java:68-78`)
- Create: `theback-plugin/src/main/java/com/theback/worldgen/maze/MazeCell.java` (exact 4-bit wall/door masks, room-letter & `BlockRotation` table, and all 5 door helpers from `MazeCell.java:74-480`)
- Create: `theback-plugin/src/main/java/com/theback/worldgen/PerlinNoise.java` (exact MC 1.20.1 `PerlinNoiseSampler` port for L1/L2/Poolrooms `0.002` / `0.02` noise!)
- Test: `theback-plugin/src/test/java/com/theback/worldgen/MazeAndRngContractTest.java`

**Interfaces:**
- Consumes: `StructureRepository`, `CarrierRegistry`, `TheBackConfig`.
- Produces: Reusable virtual synthesis engine, exact `MazeCell`, exact `RngSource`, exact `PerlinNoise`, thread-safe `MacroCellCache`.

**Upstream References:** `MathStuff.java:68-78`, `MazeCell.java:33-554`, `project.md` §6.1, §6.2, §12 (RNG semantics).

- [ ] **Step 1: Write failing test `MazeAndRngContractTest.java`**

Assert:
1. `RngSource.nextBetweenInclusive(1, 2)` hits BOTH `1` and `2` (~50/50 over 10,000 samples); `nextBetweenInclusive(1, 1)` ALWAYS returns `1`; `nextBetweenInclusive(0, 5)` hits all 6 values `0..5`; `nextBetweenInclusive(1, 6)` hits `6`!
2. `RngSource.nextIntExclusive(1000, 1500)` NEVER returns `1500` and always returns `[1000, 1499]`.
3. `MathStuff.rotateBits(0b1000, 1) == 0b0100`, `rotateBits(0b1000, 2) == 0b0010`, `rotateBits(0b1000, 3) == 0b0001`.
4. Verify ALL 16 4-bit `walls` values (`0..15`) in `MazeCell` produce the exact room letter (`aroom`/`broom`/`croom`/`droom`/`eroom`) and exact `BlockRotation` from `MazeCell.java:74-377`.
5. Verify ALL 16 `aroom` door bit patterns (`0..15`) and all `threeWayDoor`/`cornerDoor`/`hallwayDoor`/`singleDoor` patterns map to the exact upstream template names (`aroom_1door_`, `aroom_cornerdoor_`, `aroom_halldoor_`, `aroom_3door_`, `aroom_4door_`, `broom_1door_east_`, `broom_1door_west_`, `broom_1door_north_`, `broom_2door_1_`, `broom_2door_2_`, `broom_2door_`, `broom_3door_`, `croom_1door_1_`, `croom_1door_2_`, `croom_2door_`, `droom_1door_1_`, `droom_1door_2_`, `droom_2door_`, `eroom_door_`).
6. Verify `MacroCellCache` computes `(level0, 0, 0)` ONCE when 25 concurrent threads request all 25 chunks of macro cell `(0, 0)` simultaneously!

- [ ] **Step 2: Implement `RngSource`, `VirtualStructureWorld`, `MacroCellCache`, `MathStuff`, `MazeCell`, and `PerlinNoise`**

Key exact snippet for `MazeCell` inverted compass (NEVER change!):
```java
// Upstream MazeCell compass (Level0/Level1/PoolroomsMazeGenerator):
// North = bit 3 (0b1000) = gridY + 1 = +Z
// West  = bit 2 (0b0100) = gridX + 1 = +X
// South = bit 1 (0b0010) = gridY - 1 = -Z
// East  = bit 0 (0b0001) = gridX - 1 = -X
public static final int NORTH = 1 << 3; // +Z
public static final int WEST  = 1 << 2; // +X
public static final int SOUTH = 1 << 1; // -Z
public static final int EAST  = 1;      // -X
```
Allocate `VirtualStructureWorld` for `MacroCell(mx, mz)` with exact **per-level Y-bounds** (NEVER allocate full 384-block height or 256 cached cells burn `1.26 GB` RAM!):
- Level 0: `y ∈ [0..63]` (`64` height → `80×64×80×2B = 800 KB`/cell, fits `stairwell_0` `y=4..25` & `megaroom2` `y=18..55`!)
- Level 1: `y ∈ [0..47]` (`48` height → `600 KB`/cell)
- Poolrooms: `y ∈ [0..119]` (`120` height → `1.5 MB`/cell, fits `poolrooms_exit` `y=18..111`!)
- Anchor chunk `(5*mx, 5*mz)`, `anchorX = mx * 80`, `anchorZ = mz * 80`.
- World span of the 25 owned chunks `(5*mx - 2 .. 5*mx + 2)`: `x ∈ [anchorX - 32 .. anchorX + 47]`, `z ∈ [anchorZ - 32 .. anchorZ + 47]` (`80 × height × 80`).
- **Overlap note:** In Level 0, `megaroom1/2` 2×2 places copies at `(anchorX - 32, 18, anchorZ - 32)` through `(anchorX, 18, anchorZ)` with size `48×...×48` → spans `[anchorX - 32 .. anchorX + 47]`, fitting **EXACTLY** inside the `80×80` MacroCell with ZERO spill outside `(mx, mz)`!
- In Level 1, `megaroom1` (`48×8×80`) at `(anchorX - 32, 19, anchorZ - 32)` and `(anchorX, 19, anchorZ - 32)` spans `x ∈ [anchorX - 32 .. anchorX + 47]`, `z ∈ [anchorZ - 32 .. anchorZ + 47]` → **EXACTLY** `80×80`!
- In Poolrooms, `poolrooms_exit` (`64×94×64`) at `(anchorX - 24, 18, anchorZ - 24)` spans `[anchorX - 24 .. anchorX + 39]` and `poolrooms_exit2` (`8×43×23`) at `(anchorX - 32, 39, anchorZ + 17)` spans `x ∈ [anchorX - 32 .. anchorX - 25], z ∈ [anchorZ + 17 .. anchorZ + 39]` → **EXACTLY** inside `80×80`!
- Only `Level0` `stairwell_0` (`17×22×17` at `(anchorX + 15, 4, anchorZ + 15)`) spans `[anchorX + 15 .. anchorX + 31]` → inside `80×80`!
- Only `Level1` `(0,0)` `stairwell_1` (`17×22×17` at `(-1, 19, -1)`) spans `[-1 .. 15]` → inside `(0,0)`'s `[-32 .. 47]`!

- [ ] **Step 3: Run test and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.worldgen.MazeAndRngContractTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/worldgen/ theback-plugin/src/test/java/com/theback/worldgen/
git commit --no-verify -m "feat: implement VirtualStructureWorld, single-flight MacroCellCache, RngSource, and MazeCell"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.worldgen.MazeAndRngContractTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `MazeCell.NORTH = 8 (+Z)`, `WEST = 4 (+X)`, `SOUTH = 2 (-Z)`, `EAST = 1 (-X)`.
- [ ] `RngSource` has distinct `nextBetweenInclusive` and `nextIntExclusive` methods tested at both endpoints.
- [ ] Single-flight `MacroCellCache` test passes with 25 concurrent threads.

---

### Task 2.4: Exact Level 0 & Level 1 Generators

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level0/Level0MazeGenerator.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level0/Level0Synthesizer.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level0/Level0ChunkGenerator.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level1/Level1MazeGenerator.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level1/Level1Synthesizer.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level1/Level1ChunkGenerator.java`
- Test: `theback-plugin/src/test/java/com/theback/worldgen/Level0And1WorldgenTest.java`

**Interfaces:**
- Consumes: `MacroCellCache`, `StructureRepository`, `MazeCell`, `RngSource`, `PerlinNoise`, `TheBackConfig`.
- Produces: Paper `ChunkGenerator`s for `theback:level0` and `theback:level1` plus pure-Java `Synthesizer`s testable without booting Paper!

**Upstream References:**
- `Level0ChunkGenerator.java:55-239`, `Level0MazeGenerator.java:33-156`, `DrawingMarkerBlockEntity.java:22-64`, `FluorescentLightBlockEntity.java:68-75`
- `Level1ChunkGenerator.java:37-163`, `Level1MazeGenerator.java:42-252`
- `project.md` §6.3 (1 & 2).

- [ ] **Step 1: Write failing test `Level0And1WorldgenTest.java`**

Assert:
1. **Level 0 `(0, 0)` spawn cell:** `(0, 25, 0)` is `ghost_ceiling_tile`, every other `(x, 25, z)` for `x, z ∈ 0..15` is `ceiling_tile`, 4 overlapping `megaroom1` copies stamped at `(-32,18,-32), (0,18,-32), (-32,18,0), (0,18,0)`.
2. **Level 0 `drawing_marker` resolution:** Zero `drawing_marker` blocks remain in any synthesized Level 0 macro cell; ~10% resolve to `arrow1..4` / `wall_small_1..2` preserving `facing`, ~90% to `AIR`.
3. **Level 0 `fluorescent_light` ceiling swap:** Every `fluorescent_light` with non-air `pos.down()` (including `y=25` lights placed by `roof1`/`roof2`!) is replaced by `ceiling_tile` in a final synthesis pass running **AFTER the roof pass**.
4. **Level 0 order-independence:** Generating chunks of macro cells `(-1,-1)..(2,2)` in forward order vs reversed order vs shuffled order produces **100% identical block arrays**!
5. **Level 0 `stairwell_0` & `megaroom6` reachability:** Across 200 macro cells outside `exitSpawnRadius`, both `stairwell_0` (`LIME_WOOL` at `y=4`) and `megaroom6` appear (proving `nextBetweenInclusive(1,2)` and `nextBetweenInclusive(1,6)`!).
6. **Level 1 `(0, 0)` spawn cell:** `stairwell_1` at `(-1, 19, -1)` + `10×10` maze (`size=8`, `spawnRandomRooms=false`).
7. **Level 1 `enable-level1-entrance` toggle:** `false` (default) places ZERO `stairwell324_1` exits across 200 cells; `true` places `stairwell324_1` at `(x+16, 20, z+16)` on the `else` branch!
8. **Level 1 order-independence:** Forward vs reversed chunk generation produces 100% identical blocks.

- [ ] **Step 2: Implement Level 0 & Level 1 synthesizers, maze generators, and Paper `ChunkGenerator` wrappers**

Exact critical details:
- **Level 0 `parallel-deterministic` 2-phase `isNearMegaRooms(mx, mz)`:**
  - Pure helper `boolean wantsMega12(long seed, int mx, int mz)`:
    - If `mx == 0 && mz == 0`: return **`true`** (spawn cell `(0, 0)` ALWAYS stamps 4× `megaroom1` putting `RED_WOOL` at `(0, 19, 0)`, blocking the cell itself and all 8 neighbors `(-1,-1)..(1,1)` (9 cells)!).
    - Else instantiate **ONE** `RngSource rng = RngSource.forMacroCell(seed, mx, mz, SALT_L0_CELL);` and draw sequentially from that single stream: `boolean isMega = rng.nextBetweenInclusive(1, 2) == 1; int megaType = isMega ? rng.nextBetweenInclusive(1, 6) : 0; return megaType == 1 || megaType == 2;` (NEVER call `forMacroCell(...)` twice!).
  - Pure helper `boolean hasActiveMega12(long seed, int mx, int mz)`: `(mx == 0 && mz == 0)` OR (`wantsMega12(seed, mx, mz)` AND no 8-neighbor `(nx, nz)` is `(0, 0)` or has `wantsMega12 && mix64(seed, nx, nz) > mix64(seed, mx, mz)`). Any cell where an 8-neighbor has `hasActiveMega12 == true` (including `megaroom3..6` attempts!) falls back cleanly to `Level0MazeGenerator`, matching upstream `isNearMegaRooms` blocking ALL mega-rooms adjacent to `RED_WOOL`!
  - In `source-replay` mode, check `RED_WOOL` at `(x + i, 19, z + j)` for `i, j ∈ {-80, 0, +80}` against already-generated neighbor macro cells (exact upstream order-dependent replay!).
- **Level 0 roof pass & post-roof `fluorescent_light` swap:** The roof pass ALWAYS runs inside `Level0Synthesizer` *after* mega-rooms and maze, looping all 25 chunks of the macro cell (`i,j ∈ {0,1}`: if `(cx*16 + 8i, 18, cz*16 + 8j) != CYAN_WOOL && (..., 25, ...) == AIR`, place `roof2` 1/5 else `roof1` 4/5 at `y=25`, `NONE` 1/2 else `CW_90` at `x + 7 + 8i` 1/2). **Immediately AFTER the roof pass completes**, run the `fluorescent_light` → `ceiling_tile` swap (`if (block == fluorescent_light && block(pos.down()) != AIR) set(pos, ceiling_tile)`) so every `y=25` `fluorescent_light` placed by `roof1`/`roof2` above a wall or pillar is cleanly replaced!
- **Level 1 `Level1MazeGenerator`:**
  - Border openings: South `0,2,4,6,8`; West `1,3,5,7,9`; North `8,6,4,2,0`; East `9,7,5,3,1`.
  - Wool checks: `LIME_WOOL` at `y=19` (all 4 dirs) + `YELLOW_WOOL` at `y=26` (**East `-X` ONLY**!).
  - Null guard on `grid[0][0]`: `if (currentCell == null) return;`.
  - `spawnRandomRooms`: 1/9 `level1/storage`, 8/9 `level1/pillars`, `rx,rz ∈ [1..6]`, checks 3×3 stride-8 at `y=20 == AIR && y=26 != YELLOW_WOOL`, places at `(x + rx*8, 19, z + rz*8)`.

- [ ] **Step 3: Run `Level0And1WorldgenTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.worldgen.Level0And1WorldgenTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/worldgen/level0/ theback-plugin/src/main/java/com/theback/worldgen/level1/ theback-plugin/src/test/java/com/theback/worldgen/Level0And1WorldgenTest.java
git commit --no-verify -m "feat: implement exact Level 0 and Level 1 virtual MacroCell generators"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.worldgen.Level0And1WorldgenTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] Level 0 roof pass runs AFTER mega-rooms & maze (zero premature roofs).
- [ ] Level 0 `drawing_marker` blocks are 100% resolved during synthesis.
- [ ] Level 0 `fluorescent_light` swaps to `ceiling_tile` when `pos.down() != AIR` in a pass running **AFTER the roof pass**.
- [ ] Level 1 `stairwell324_1` is OFF by default (`enable-level1-entrance: false`).

---

### Task 2.5: Exact Level 2, Poolrooms, Infinite Field & Level 324 Generators

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level2/Level2Synthesizer.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level2/Level2ChunkGenerator.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/poolrooms/PoolroomsMazeGenerator.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/poolrooms/PoolroomsSynthesizer.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/poolrooms/PoolroomsChunkGenerator.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/inffield/InfGrassChunkGenerator.java`
- Create: `theback-plugin/src/main/java/com/theback/worldgen/level324/Level324ChunkGenerator.java`
- Test: `theback-plugin/src/test/java/com/theback/worldgen/Levels2To324WorldgenTest.java`

**Interfaces:**
- Consumes: `MacroCellCache`, `StructureRepository`, `MazeCell`, `RngSource`, `PerlinNoise`, `org.joml.SimplexNoise`, `TheBackConfig`.
- Produces: Paper `ChunkGenerator`s for `theback:level2`, `theback:poolrooms`, `theback:infinite_field`, `theback:level324`.

**Upstream References:**
- `Level2ChunkGenerator.java:33-86`
- `PoolroomsChunkGenerator.java:38-244`, `PoolroomsMazeGenerator.java:34-269`
- `InfGrassChunkGenerator.java:72-134`
- `Level324ChunkGenerator.java:48-161`
- `project.md` §6.3 (3–6).

- [ ] **Step 1: Write failing test `Levels2To324WorldgenTest.java`**

Assert:
1. **Level 2:** Chunk `(-1, 0)` receives the `x = -1` wall column of `stairwell2_2` (`(-1, 19, 0)`), and chunks `(-1, cz)` receive `x = -1` of `room<1..18>` / `dark_room<1..18>`, while chunks `cx <= -2` and `cx >= 1` are empty!
2. **Poolrooms:** `(0, 0)` places `entrance` at `(0, 18, 0)` + `poolrooms/sky` maze; `dark/` macro cells silently skip missing `megaroom_16x16_1` and `megaroom_16x24_3` without throwing; `24x16`/`32x16`/`32x24` rotate `CCW_90` cleanly inside the 1-block margin with zero overlap; `PoolroomsMazeGenerator` honors upstream's **2× straight-corridor bias** (`lastRoomDir`), opens doors into all **5 directional wool markers at `y=19`** (`YELLOW` +Z North, `RED` -Z South, `ORANGE` +X West, `LIME` -X East, `PINK` all 4 dirs), opens exact **macro border openings** (`S: 0,2,4,6,8; W: 1,3,5,7,9; N: 8,6,4,2,0; E: 9,7,5,3,1`), and places doors at ~20% on X-axis (`1/5`) and ~33% on Z-axis (`1/3`).
3. **Infinite Field:** `y=30` is 100% `dirt`; `SimplexNoise.noise(chunkStartX, 0) >= 0.6` spawns `utility_pole` at `(x, 31, floor(z + j + sampler * 10.0))` cleanly even when `sampler * 10.0` spills into `cz + 1`!
4. **Level 324:**
   - `gas_station` at `(8, -2, 0)` cleanly slices across chunks `cx ∈ [0..3], cz ∈ [0..1]` and overwrites corner pillars inside its footprint.
   - `fix-road-alignment = true`: `road` lands at `Math.floorMod(worldX, 1000) < 8` AND `utility_pole` lands at `Math.floorMod(worldX, 1000) == 9 && Math.floorMod(worldZ, 21) == 0` (works cleanly at negative X too, e.g. `worldX = -1000..-993` road + `worldX = -991` utility pole!).
   - `fix-road-alignment = false`: reproduces exact upstream `(i + Math.abs(chunkStartX * 16)) % 1000 < 8` AND exact cutout off-by-1 (`x < 55` noise vs `x < 56` structures) AND signed `%` pole lattice (zero poles at negative X, poles at `worldX % 1000 == 9 && worldZ % 21 == 0`)!
   - `hanging_lamp_on` appears ~1/6 (`nextBetweenInclusive(0, 5) == 0`) at `(x+8, 4, z+7)` outside cutout.

- [ ] **Step 2: Implement Level 2, Poolrooms, Infinite Field, and Level 324 generators**

Exact boundary-spill implementations:
- **Level 2:** Cache `Level2Strip(cz)` (`17×16×16` covering `x ∈ [-1..15], y ∈ [19..34], z ∈ [cz*16 .. cz*16+15]`). `cx == 0` slices `x ∈ [0..15]`; `cx == -1` slices `x == -1`; all other `cx` return empty!
- **Poolrooms (`PoolroomsMazeGenerator` exact parity rules):**
  - Eligible cell iff `y=18` is air/null; drawn at `y=20`.
  - **2× straight-corridor bias (`lastRoomDir`):** when choosing the next unvisited neighbor, add the neighbor continuing in `lastRoomDir` twice (2× selection weight).
  - **All 5 directional wool markers at `y=19`:** open corridor walls into `YELLOW_WOOL` (North `+Z`), `RED_WOOL` (South `-Z`), `ORANGE_WOOL` (West `+X`), `LIME_WOOL` (East `-X`), and `PINK_WOOL` (all 4 directions).
  - **Exact macro border openings:** `South: 0,2,4,6,8`; `West: 1,3,5,7,9`; `North: 8,6,4,2,0`; `East: 9,7,5,3,1` (same openings as Level 1).
  - Door probability: `1/5` on X-axis (`West`/`East`), `1/3` on Z-axis (`North`/`South`).
- **Infinite Field:** For chunk `(cx, cz)`, fill `y=30` with `dirt`, then evaluate deterministic feature/pole placements for neighbor chunks `(cx, cz)`, `(cx - 1, cz)`, `(cx, cz - 1)` and clip blocks to `(cx, cz)`! (Feature templates are `20×101×6` → X spill up to `+4` into `(cx + 1, cz)` while Z stays inside the source chunk; `utility_pole` spills up to `+10` Z into `(cx, cz + 1)` — so the diagonal `(cx - 1, cz - 1)` can never reach `(cx, cz)`.)
- **Level 324:** Singleton cached `GasStationBuffer` (`48×80×28` at `(8, -2, 0)`). Fill `y=0, y=63` `concrete11`, `y=64` `road`/`red_dirt`, 4× `2×2` corner pillars `y=1..62` (`i,j ∈ {0,1,14,15}`), stamp `hanging_lamp` at `(x+8, 4, z+7)` and `utility_pole` at `(x+i, 65, z+j)` outside cutout, then overlay `GasStationBuffer` slice if `cx ∈ [0..3] && cz ∈ [0..1]`!

- [ ] **Step 3: Run `Levels2To324WorldgenTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.worldgen.Levels2To324WorldgenTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/worldgen/level2/ theback-plugin/src/main/java/com/theback/worldgen/poolrooms/ theback-plugin/src/main/java/com/theback/worldgen/inffield/ theback-plugin/src/main/java/com/theback/worldgen/level324/ theback-plugin/src/test/java/com/theback/worldgen/Levels2To324WorldgenTest.java
git commit --no-verify -m "feat: implement exact Level 2, Poolrooms, Infinite Field, and Level 324 chunk generators"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.worldgen.Levels2To324WorldgenTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] Level 2 `cx == -1` receives the spilled `x = -1` wall column.
- [ ] Poolrooms `dark/` missing `megaroom_16x16_1` and `megaroom_16x24_3` silently skip without error.
- [ ] Infinite Field uses exact `org.joml.SimplexNoise.noise(chunkStartX, 0)`.
- [ ] Level 324 `fix-road-alignment` toggles cleanly between aligned `floorMod` and upstream bug-for-bug replay.

---

### Task 2.6: `LevelManager`, `LightLeaseRegistry`, `/spb` + `/level`, Headless Paper `SelfTest` & 120-Chunk Deterministic Golden Parity Gate

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/level/BackroomsLevelId.java` (enum `LEVEL0`, `LEVEL1`, `LEVEL2`, `POOLROOMS`, `INFINITE_FIELD`, `LEVEL324`, `OVERWORLD` with exact `levelId`, `worldKey`, `spawnPos`, `worldDayLevelId (0..6)`, `allowsTorch`, `hasVanillaLighting`, `nextEventDelay(Random)`)
- Create: `theback-plugin/src/main/java/com/theback/level/LevelManager.java` (binds all 6 `theback:*` worlds using the Phase 0 Spike 1 verified method — **initializing world gamerules, `setFullTime(0)`, and L324 storm via `WorldLoadEvent` when running at `STARTUP`** since worlds are not yet loaded during `onEnable()`, plus configuring any already-loaded worlds if running at `POSTWORLD`! Sets `GameRules.ADVANCE_TIME = false`, `GameRules.SPAWN_MOBS = false`, `GameRules.ADVANCE_WEATHER = false` (the 1.21.11 names; `doDaylightCycle`/`doMobSpawning`/`doWeatherCycle` are removal-deprecated), calls `world.setFullTime(0)` right after disabling `ADVANCE_TIME` (assert `getFullTime() < 24000`) AND cancels `TimeSkipEvent` (`SkipReason.CUSTOM` included) for `theback:*` worlds — because Paper's `CraftWorld#setFullTime` fires `TimeSkipEvent` (`SkipReason.CUSTOM`) and aborts if cancelled, guard `LevelManager`'s own reset with a re-entrant self-exemption flag `Set<UUID> resettingWorldTime` (`try { resettingWorldTime.add(world.getUID()); world.setFullTime(0); } finally { resettingWorldTime.remove(world.getUID()); }`) and have the `TimeSkipEvent` listener `return` early while `resettingWorldTime.contains(event.getWorld().getUID())` (same pattern as Phase 0 Spike 1 so `LevelManager`'s own reset is never cancelled by its listener!), forces thunder+rain in `level324`, tracks `stuckInTheBackrooms` via `config.yml` + world PDC — **note:** Paper/Bukkit plugins CANNOT register custom vanilla `GameRule`s, so expose `/spb gamerule stuck_in_the_backrooms <true|false>`!)
- Create: `theback-plugin/src/main/java/com/theback/light/LightLeaseRegistry.java` (ref-counted per-block `Map<BlockKey, Map<LeaseOwner, Integer>>` placing `minecraft:light[level=winningLevel]` **ONLY when the target block is replaceable (`AIR`, `CAVE_AIR`, `VOID_AIR`, `WATER`, or `LIGHT`)** — NEVER overwrites solid walls, `BARRIER` colliders, or pipes! — with **fixture precedence over `"flashlight:"` leases**: if ANY non-`"flashlight:"` (fixture) lease exists at `key`, emit the max fixture level (`minecraft:light[level=maxFixtureLevel]`), and ONLY fall back to flashlight levels (`13`/`11`, max flashlight level) when NO fixture lease exists at `key`, so a flashlight beam at `level=13` can never overwrite an `emergency_light` `level=3..9` or `ceiling_light` `level=10` Iris emitter ID! Restores original air/waterlogged state when all leases release, using `paperLightPropagation` from `docs/phase-0-decisions.json`!). **Public API — declare these now, downstream phases consume them:** `acquire(...)`, `release(...)`, `releaseAll(LeaseOwner)` where `LeaseOwner` is a `String` (flashlights use `"flashlight:" + uuid`), `boolean hasFixtureLeaseAt(BlockKey)` (true iff at least one non-`"flashlight:"` lease exists at `key`), `int countFlashlightOwnersAt(BlockKey)` (Phase 3 Task 3.4's owner-aware flashlight filter → Phase 6C `mc_Entity = 103` remote-flashlight emitters depend on this exact signature), and `int activeLeaseCount()` (Phase 7's zero-leak gate asserts `activeLeaseCount() == 0` after 20 players disconnect)
- Create: `theback-plugin/src/main/java/com/theback/command/SpbCommand.java` (`/spb info`, `/spb reload`, `/spb selftest`, `/spb reset <level>`, `/spb leave`, `/spb gamerule stuck_in_the_backrooms [true|false]`) — `/spb reload` calls `TheBackConfig.reload(...)`, applies hot-reloadable keys immediately, and reports `restartRequiredWarnings` to the sender without mutating boot-only keys
- Create: `theback-plugin/src/main/java/com/theback/command/LevelCommand.java` (`/level <levelId>` matching `LevelCommand.java:20-50`, permission `theback.admin`, default OP)
- Create: `theback-plugin/src/main/java/com/theback/diagnostics/PaperSelfTest.java` (boots when `diagnostics.self-test-on-startup: true` or `/spb selftest`, verifies all 6 dimensions loaded with exact `minY` & `hasSkylight`, forces chunk generation around spawn in all 6 levels, measures real `getLightFromBlocks()` ON→OFF via `LightLeaseRegistry`, asserts zero exceptions, prints `SELFTEST: PASS` and exits cleanly in CI mode!)
- Create: `theback-plugin/src/test/java/com/theback/light/LightLeaseRegistryTest.java`
- Create: `tools/fabric-parity-dumper/` (minimal dev-only Fabric 1.20.1 mixin + dump command running alongside `upstream/` that: **(1) runs under JDK 17 or 21** — MC `1.20.1` + Gradle `8.12` cannot run on Java 25!; **(2) replaces `Random.create()` inside `spb-revamped` chunk/maze generators with a monotonically advancing child-seed stream derived from `0x5B2026L`** — NEVER a constant `Random.create(0x5B2026L)` on every call! — and seeds field-initialized `PerlinNoiseSampler`s consistently; **(3) ticks Level 0 chunks (or runs `DrawingMarkerBlockEntity` / `FluorescentLightBlockEntity` tick-deferred resolution) before dumping**; and logs the exact chunk-visit order & RNG calls to `tools/parity-refs/visit-order.json` while exporting 120 canonical upstream block-state chunk snapshots into `tools/parity-refs/`)
- Create: `tools/snapshot-diff.mjs` + `theback-plugin/src/test/java/com/theback/worldgen/ParitySnapshotTest.java` (runs **BOTH** gates: (1) independent Fabric 1.20.1 reference parity gate replaying `tools/parity-refs/visit-order.json` in Paper `source-replay` mode and diffing all 120 chunks block-for-block against `tools/parity-refs/` — matching `project.md:240-242` & §13 item 3! — AND (2) Paper `parallel-deterministic` regression gate verifying order-independence and matching `tools/parity-golden/`!)

**Interfaces:**
- Consumes: All 6 `ChunkGenerator`s, `TheBackConfig`, `DatapackInstaller`, `DisplayChunkIndex`.
- Produces: Bootable Paper plugin with all 6 live worlds, `LightLeaseRegistry` (consumed by Phase 3 Flashlight & Flicker!), `PaperSelfTest`, and 120-chunk deterministic parity regression gate.

**Upstream References:** `BackroomsLevels.java`, `LevelCommand.java:20-50`, `project.md` §6.1, §13.

- [ ] **Step 1: Write failing unit tests `LightLeaseRegistryTest.java`**

Assert:
1. Two fixture owners leasing `(0, 21, 0)` at levels `10` and `15` sets block light to `15`.
2. Releasing the `15` lease drops block light to `10` (does NOT extinguish!).
3. Releasing the `10` lease restores original `AIR` (or `WATER` if waterlogged!).
4. Attempting to lease a non-replaceable block (`BARRIER`, `NOTE_BLOCK`, `STONE`) is rejected cleanly without overwriting the block!
5. Releasing an unknown lease is an idempotent no-op, and `releaseAll(owner)` cleans up all blocks leased by a disconnected player or extinguished fixture.
6. `countFlashlightOwnersAt(key)` counts **only `flashlight:`-prefixed owners** (fixture leases must NOT count — Phase 3 treats `> 1` as “a second player's flashlight” and would then send the owner `LIGHT[level=13]`, exposing their own impact emitter to Iris and defeating the self-light filter): `0` for an unleased key; `1` when only `"flashlight:" + uuid` leases it; **still `1` when a fluorescent fixture leases the same key too**; and `2` only when a second flashlight owner (`"flashlight:" + otherUuid`) leases it.
7. **Fixture-vs-flashlight precedence (`hasFixtureLeaseAt`):** acquiring a fixture lease (e.g. `"emergency_light:..."` at `level=3`) AND a `"flashlight:" + uuid` lease at `level=13` on the same `BlockKey` keeps the world block at **`level=3`** (non-`"flashlight:"` fixture leases take precedence over `"flashlight:"` leases!) and returns `hasFixtureLeaseAt(key) == true`; releasing the fixture lease while `"flashlight:" + uuid` remains active flips `hasFixtureLeaseAt(key)` to `false` and updates the world block to `level=13`; releasing the flashlight lease then restores `AIR`.
8. `activeLeaseCount()` starts at `0`, increments once per successful `acquire`, and returns `0` after every lease is released (the Phase 7 leak gate).

- [ ] **Step 2: Implement `BackroomsLevelId`, `LevelManager`, `LightLeaseRegistry`, `SpbCommand`, `LevelCommand`, `PaperSelfTest`, and wire into `TheBackPlugin` & `TheBackBootstrap`**
- [ ] **Step 3: Capture 120 Fabric 1.20.1 reference fixtures (`tools/fabric-parity-dumper/`), implement `ParitySnapshotTest.java`, and build `tools/snapshot-diff.mjs` (Dual Gate: Fabric Reference Parity + Paper Deterministic Regression)**

1. **Independent Fabric 1.20.1 reference capture (`tools/fabric-parity-dumper/`):** Run the minimal dev-only Fabric 1.20.1 harness on `upstream/` (`0c46c83`) observing **3 mandatory prerequisites**:
   - **JDK 17 or 21 runtime:** MC `1.20.1` + Gradle `8.12` cannot run on Java 25 — invoke `tools/fabric-parity-dumper/` with `JAVA_HOME` pointing to JDK 17 or 21 (only needed when regenerating `tools/parity-refs/`; the committed fixtures run under Java 25 in CI!).
   - **Monotonically advancing child-seed stream (NEVER constant seed!):** Replace `Random.create()` with an advancing counter/SplitMix64 child-seed stream rooted at **`0x5B2026L`** (never returning `Random.create(0x5B2026L)` verbatim on every call, which would collapse every room/roof roll to the same value!) and seed all field-initialized `PerlinNoiseSampler`s consistently from the same root seed.
   - **Tick-deferred Level 0 block-entity resolution before dump:** Tick every generated Level 0 chunk (or explicitly match `DrawingMarkerBlockEntity` & `FluorescentLightBlockEntity` tick-deferred resolution) BEFORE snapshotting blocks — otherwise raw `drawing_marker` and unswapped `fluorescent_light` blocks remain in `tools/parity-refs/` and Gate A `120/120` fails!
   Capture 120 chunks (20 per level: spawn rooms, seam borders, negative-X coordinates, L2 `cx=-1` wall spill, L324 gas-station slice, Poolrooms `CCW_90` rooms, InfField pole spill), recording the exact chunk-visit order (`tools/parity-refs/visit-order.json`) and canonical upstream block-state snapshots (`tools/parity-refs/<level>_<cx>_<cz>.json`) — committed cleanly as the independent ground-truth reference fixtures!
2. **`ParitySnapshotTest.java` (runs BOTH modes with valid Java `long` seed `0x5B2026L`):**
   - **`source-replay` mode:** replays `tools/parity-refs/visit-order.json` with the exact seeded Fabric RNG stream, translates each generated block back to its canonical `spb-revamped:*` / `minecraft:*` blockstate, and writes all 120 snapshots to `theback-plugin/build/parity-replay-actual/`.
   - **`parallel-deterministic` mode:** runs deterministic `0x5B2026L` synthesis in forward, reversed, and parallel-shuffled chunk order (asserting 100% order-independence + all upstream geometry invariants: L0 `(0,25,0)` `ghost_ceiling_tile`, zero leftover `drawing_marker`, L0 roof coverage, L1 `(0,0)` `stairwell_1`, L2 `cx=-1` wall column, Poolrooms `(0,0)` `entrance` + valid `CCW_90` fits, InfField `y=30` `dirt` + pole spill, L324 `gas_station` 8-chunk slice with zero protruding pillars & road/pole alignment) and writes canonical digests to `theback-plugin/build/parity-actual/` (compared against `tools/parity-golden/`).
3. **`tools/snapshot-diff.mjs` (Fail-Closed on BOTH gates!):**
   - **Gate A (Independent Fabric Reference Parity):** if `tools/parity-refs/` has `< 120` fixture files → exit `1` (`FAIL_CLOSED: missing Fabric reference fixtures`); compare every block `(x, y, z)` in `theback-plugin/build/parity-replay-actual/` block-for-block against `tools/parity-refs/`; print first mismatching `(level, cx, cz, x, y, z, expected, actual)` and exit `1` on any diff.
   - **Gate B (Paper Parallel-Deterministic Regression):** if `tools/parity-golden/` has `< 120` files → exit `1` (`FAIL_CLOSED: missing golden snapshots`); diff all 120 digests against `theback-plugin/build/parity-actual/`.
   - When BOTH gates pass 120/120, print `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%` and exit `0`.

- [ ] **Step 4: Run unit tests, live headless Paper `SelfTest`, and 120-chunk parity gate**

Run:
```powershell
Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }
node tools/snapshot-diff.mjs
```
And boot headless Paper in `run/selftest/` with `diagnostics.self-test-on-startup: true`, verifying `SELFTEST: PASS` in `logs/latest.log`.

- [ ] **Step 5: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/level/ theback-plugin/src/main/java/com/theback/light/ theback-plugin/src/main/java/com/theback/command/ theback-plugin/src/main/java/com/theback/diagnostics/ theback-plugin/src/main/java/com/theback/TheBackPlugin.java theback-plugin/src/main/java/com/theback/TheBackBootstrap.java theback-plugin/src/test/java/com/theback/light/ theback-plugin/src/test/java/com/theback/worldgen/ParitySnapshotTest.java tools/fabric-parity-dumper/ tools/parity-refs/ tools/snapshot-diff.mjs tools/parity-golden/
git commit --no-verify -m "feat: add LevelManager, LightLeaseRegistry, /spb + /level commands, headless SelfTest, and Fabric+Paper 120-chunk parity gate"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.light.LightLeaseRegistryTest --tests com.theback.worldgen.ParitySnapshotTest } finally { Pop-Location }` exits `0`, `node tools/snapshot-diff.mjs` prints `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`, and headless Paper prints `SELFTEST: PASS`.

**Task Review Checklist:**
- [ ] `LightLeaseRegistry` guards replaceable blocks (`AIR`/`WATER`/`LIGHT`), gives non-`"flashlight:"` fixture leases precedence over `"flashlight:"` leases (exposing `hasFixtureLeaseAt(BlockKey)`), preserves waterlogged state on release, and never overwrites `BARRIER` or solid blocks.
- [ ] `tools/snapshot-diff.mjs` fails closed (exits `1`) if `< 120` files exist in EITHER `tools/parity-refs/` (independent Fabric 1.20.1 fixtures) OR `tools/parity-golden/`.
- [ ] `LevelManager` sets `GameRules.ADVANCE_TIME=false`, `GameRules.SPAWN_MOBS=false`, `GameRules.ADVANCE_WEATHER=false` on all 6 Backrooms worlds, wraps `world.setFullTime(0)` (after disabling `ADVANCE_TIME`) in the `resettingWorldTime` `try/finally` self-exemption flag (`try { resettingWorldTime.add(world.getUID()); world.setFullTime(0); } finally { resettingWorldTime.remove(world.getUID()); }`) so its `TimeSkipEvent` listener (cancelling all `theback:*` skips including `SkipReason.CUSTOM`) never cancels `LevelManager`'s own reset, forces storm on `theback:level324`, and exposes `stuck_in_the_backrooms` via `/spb gamerule` (NOT impossible custom vanilla `GameRule` registration).

---

## Phase 2 Test Gate

1. `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }` → ALL unit tests PASS, jar `< 5 MB`.
2. `node tools/snapshot-diff.mjs` → `PARITY_GATE_PASS: 120/120 Fabric reference + 120/120 deterministic golden matched 100%`.
3. Headless Paper boot with `diagnostics.self-test-on-startup: true` → `SELFTEST: PASS`, real measured `getLightFromBlocks()` transitions `0 → 12 → 0`, zero Moonrise worker exceptions.

## Phase 2 Review Gate

- [ ] All 6 dimensions load cleanly with exact `min_y` (`0, 0, 0, -64, 0, -16`) and `has_skylight` (`F, F, F, T, T, T`).
- [ ] `/level level0`, `level1`, `level2`, `poolrooms`, `inf_grass`, `level324` teleport cleanly onto solid terrain on a real `1.21.11` vanilla client.
- [ ] Level 0 has zero remaining `drawing_marker` blocks, zero premature roofs, and `(0,25,0)` is non-colliding `ghost_ceiling_tile`.
- [ ] Level 2 has intact walls on `x = -1` (no missing west wall!).
- [ ] Level 324 `gas_station` renders intact across all 8 chunks with zero protruding corner pillars inside the building.
