# Phase 7 — Cross-Version Verification (`1.21.x → 26.x`) & Multi-Player Load Hardening

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only.

**Goal:** Verify full cross-version compatibility (`1.21.1`, `1.21.4`, `1.21.11`, and latest `26.x`) with ViaVersion `5.13.2+` / ViaBackwards `v5.x` + stacked multi-pack push + `worldDay` `levelId` fallback, harden resource-pack reject/bad-hash UX, and prove multi-player load resilience (20 concurrent flashlights, overlapping blackouts, bounded Caffeine exploration cache, mid-session restarts, and `/spb reload` classification).

**Architecture:** Focused hardening listeners (`ResourcePackStatusListener`), automated JUnit concurrency/load tests (`MultiPlayerLoadTest`), and a structured cross-version smoke ledger (`docs/cross-version-qa.md`).

**Tech Stack:** Java 25, Paper API, ViaVersion `5.13.2+`, ViaBackwards `v5.x`, BetterModel `3.7+`, JUnit 5.

**Spec:** [`project.md`](../../project.md) §4, §13, §14 (Phase 7).

---

### Task 7.1: Pack Reject / Bad-Hash UX & Cross-Version Protocol Verification (`1.21.1`, `1.21.4`, `1.21.11`, `26.x`)

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/compat/ResourcePackStatusListener.java` (handles `PlayerResourcePackStatusEvent` (`event.getID()` returns the pack `UUID`, `event.getStatus()` returns the nested `PlayerResourcePackStatusEvent.Status` enum): tracks per-pack UUID status for BOTH Core and BetterModel packs; handles ALL five failure statuses — **`PlayerResourcePackStatusEvent.Status.DECLINED`, `FAILED_DOWNLOAD`, `INVALID_URL`, `FAILED_RELOAD`, AND `DISCARDED`** (Paper 1.21+ sends `DISCARDED` on incompatible `pack_format` or invalid archive)! When `config.requirePack()` is `true`, kicks cleanly with a plain actionable message — NEVER leaves player walking on untextured note blocks! When `requirePack == false`, sends a clear warning and logs bad-hash/URL/reload/discard diagnostics for operators!)
- Create: `theback-plugin/src/test/java/com/theback/compat/ProtocolPackSelectorTest.java` (tests `MultiPackDeliveryListener`'s protocol routing: `767` `1.21.1` and `768` `1.21.2`/`1.21.3` → `Legacy` + `BetterModel-Legacy`, `769` `1.21.4` and `772` `1.21.8` → `v1_21_4_to_8` + `BetterModel`, `773` `1.21.9` / `774` `1.21.11` / `>= 775` `26.x` → `v1_21_9_plus` + `BetterModel`; verifies `TheBackConfig`'s lowercase 40-char hex SHA-1 validation fails closed on malformed hashes!)
- Create: `docs/cross-version-qa.md`

**Interfaces:**
- Consumes: `MultiPackDeliveryListener`, `TheBackConfig`.
- Produces: Safe resource-pack failure handling + verified 4-version smoke ledger.

- [ ] **Step 1: Write failing test `ProtocolPackSelectorTest.java`**

Assert:
1. Protocol `767` (`1.21.1`) and `768` (`1.21.2`/`1.21.3`) select `Legacy` Core pack + `BetterModel-Legacy` (if `GENERATED_LEGACY_OVERLAY`) or native BetterModel legacy pack.
2. Protocol `769` (`1.21.4`) and `772` (`1.21.8`) select `v1_21_4_to_8` Core pack + standard BetterModel pack.
3. Protocol `773` (`1.21.9`), `774` (`1.21.11`), and `26.4.1` protocol select `v1_21_9_plus` Core pack + standard BetterModel pack.
4. Invalid SHA-1 string (wrong length or non-hex) throws `IllegalArgumentException` at config validation time (fail-closed!).

- [ ] **Step 2: Implement `ResourcePackStatusListener` and protocol selector validation, run unit tests**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.compat.ProtocolPackSelectorTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 3: Execute live 4-client smoke test and record results in `docs/cross-version-qa.md`**

Test each client version connecting to the server (with ViaVersion `5.13.2+` + ViaBackwards `v5.x` + BetterModel `3.7+`):
1. **`1.21.1` (ViaBackwards + `TheBack-RP-Legacy.zip`):** Verify custom blocks render (no raw note blocks), `flashlight_off`/`on` CMD overrides work, BetterModel rigs render, and Iris root `shaders/` decodes `worldDay` `levelId` cleanly!
2. **`1.21.4` (`TheBack-RP-v1_21_4_to_8.zip`):** Verify `items/*.json` models, stacked BetterModel rigs, crates, and audio.
3. **`1.21.11` (Primary Target, `TheBack-RP-v1_21_9_plus.zip`):** Verify Vanilla + Iris `Cinema-GL43` + Iris `Compat-GL41` (live `R` reload!).
4. **Latest `26.x` (`26.4.1`, ViaVersion `5.13.2+`, `TheBack-RP-v1_21_9_plus.zip`):** Verify custom blocks (zero `trumpet*` instrument conflicts!), stacked BetterModel rigs, flashlight, crates, and Overworld cleanliness!
5. **Pack-decline test:** Click "No" on resource pack prompt with `require-pack: true` → clean disconnect message; test bad SHA-1 URL → server logs operator error and handles cleanly.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/compat/ theback-plugin/src/test/java/com/theback/compat/ docs/cross-version-qa.md
git commit --no-verify -m "feat: add ResourcePackStatusListener, SHA-1 validation, and cross-version QA verification"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.compat.ProtocolPackSelectorTest } finally { Pop-Location }` exits `0` AND `docs/cross-version-qa.md` logs passing smoke tests across `1.21.1`, `1.21.4`, `1.21.11`, and `26.x`.

**Task Review Checklist:**
- [ ] Invalid SHA-1 hashes fail closed at config load time.
- [ ] Declining a required resource pack kicks cleanly with an actionable message.
- [ ] `1.21.1` Iris client via ViaBackwards renders Backrooms cleanly via root `shaders/` + `worldDay` `levelId`.
- [ ] `26.x` client renders all 28 `note_block` carriers cleanly with zero `trumpet*` instrument conflicts.

---

### Task 7.2: Multi-Player Load, Concurrency, Restart & Hot-Reload Hardening

**Files:**
- Create: `theback-plugin/src/test/java/com/theback/hardening/MultiPlayerLoadTest.java`
- Create: `theback-plugin/src/test/java/com/theback/hardening/ConfigReloadAndRestartTest.java`

**Interfaces:**
- Consumes: `LightLeaseRegistry`, `FlashlightDda`, `FlickerEngine`, `MacroCellCache`, `SessionStore`, `TransitionService`, `TheBackConfig`.
- Produces: Automated regression suite proving stability under 20 concurrent players, rapid chunk generation, server restarts, and `/spb reload`.

- [ ] **Step 1: Write `MultiPlayerLoadTest.java` asserting 4 concrete stress invariants**

1. **20 concurrent moving flashlights (`100` ticks):** 20 simulated players sweeping `FlashlightDda` across overlapping corridors sharing blocks in `LightLeaseRegistry` → assert average tick time **`< 2.0 ms`**, ZERO `ConcurrentModificationException`, and after all 20 players toggle OFF / disconnect, `LightLeaseRegistry.activeLeaseCount() == 0` (ZERO leaked light blocks!).
2. **Overlapping L0 + L1 blackouts & flickers:** Trigger `FLICKER` + `BLACKOUT` simultaneously across 2,000 indexed fixtures in L0 and 2,000 in L1 → assert every transition tick completes in **`< 5.0 ms`**.
3. **Rapid 1,000-chunk exploration bound:** Generate 1,000 distinct chunks (40 macro cells) across 8 parallel worker threads against a `MacroCellCache` configured with `macro-cache-max-size: 32` → assert cache size NEVER exceeds `32` after cleanup, ZERO exceptions, and regenerating an evicted macro cell reproduces **100% identical block arrays**!
4. **Party-mode 10-player simultaneous transition:** All 10 players hit L0 → L1 trigger on the same tick with `party-mode: true` → assert all 10 claim cleanly once (zero duplicate transition schedules, zero stranded players!).

- [ ] **Step 2: Write `ConfigReloadAndRestartTest.java` asserting restart & reload safety**

1. **Mid-session server restart:** 5 players are `ACTIVE` in Backrooms, 2 are `ENTERING_FALL`, 1 is in Overworld (`ESCAPED`/absent). Shutdown `SessionStore` and construct fresh `SessionStore` from disk → assert all 5 `ACTIVE` backups remain intact (NOT prematurely restored!), both `ENTERING_FALL` resume safely, and escaping player restores main+armor+offhand cleanly once.
2. **`/spb reload` classification:** Change a hot-reloadable key (`transitions.party-mode`, `events.level0-permanent-blackout-latch`, `mechanics.stamina-backrooms-only`) AND a boot-only key (`world.exit-spawn-radius`, `world.rng-mode`) → assert hot-reloadable keys update immediately while boot-only keys keep their boot value and return a non-empty `restartRequiredWarnings` list!

- [ ] **Step 3: Fix any defects surfaced by the stress tests, verify all tests PASS, and commit**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }`
Expected: ALL tests PASS (including stress tests within latency budgets!).

```powershell
git add theback-plugin/src/main/java/com/theback/ theback-plugin/src/test/java/com/theback/hardening/
git commit --no-verify -m "test: add 20-player load, cache-bound, mid-session restart, and hot-reload hardening suite"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.hardening.MultiPlayerLoadTest --tests com.theback.hardening.ConfigReloadAndRestartTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] 20-flashlight load test averages `< 2.0 ms/tick` and leaves `0` leaked light leases after disconnect.
- [ ] 1,000-chunk parallel exploration stays bounded by Caffeine `maximumSize` and reproduces 100% identical blocks on cache eviction reload.
- [ ] `/spb reload` applies hot-reloadable keys immediately and warns (without mutating) on boot-only keys.

---

## Phase 7 Test Gate

1. `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }` → ALL unit + load + restart tests PASS, zero leaked light leases, `< 2 ms` 20-flashlight tick, `< 5 ms` blackout tick.
2. `docs/cross-version-qa.md` completed with real test results for `1.21.1`, `1.21.4`, `1.21.11`, and `26.x`.

## Phase 7 Review Gate

- [ ] All 4 protocol versions (`1.21.1`, `1.21.4`, `1.21.11`, `26.x`) render custom blocks and BetterModel entities with **near-zero** Overworld pollution, checked as three separate items: (a) no carrier overrides a common Overworld block (`barrel`, `diorite_stairs`, `iron_bars`, `sea_lantern`, `white_concrete`, `red_carpet`, `green_carpet`, …); (b) the ONLY Backrooms models reachable in the Overworld are the documented `project.md` §8.1 residuals — a deliberately placed `tinted_glass` / waxed-copper stair-or-slab, and the opt-in `tripwire` overflow carrier only where the operator enabled `decalTripwireThresholdPerChunk` (ordinary play reaches none of them); (c) Phase 2's `NoteBlockCarrierGuard` is **enabled by default** and keeps every Overworld note block on the vanilla model — verify that explicitly, and confirm that `overworld.note-block-carrier-guard: false` **deliberately permits** note-block model leaks (escape hatch, not a failure).
- [ ] Declining a required resource pack disconnects cleanly with an explanatory message.
- [ ] `LightLeaseRegistry` leaks ZERO `minecraft:light` blocks after 20 players disconnect mid-flashlight.
- [ ] Restarting the server mid-Backrooms NEVER dumps Overworld inventories onto players still inside Backrooms.
