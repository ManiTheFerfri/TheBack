# Cross-Version & Resource-Pack QA Ledger

> **Status:** Initial QA matrix prepared during Phase 7 Task 7.1. **All live-client checks remain `PENDING_HUMAN_VISUAL_QA`** until executed against a running Paper `1.21.11` server with ViaVersion `5.13.2+`, ViaBackwards `v5.x`, BetterModel `3.7+`, and real Minecraft clients.

## Test Environment Baseline

| Component | Target / Expected | Observed |
|---|---|---|
| Server | Paper `1.21.11` (Java 25) | `PENDING_HUMAN_VISUAL_QA` |
| ViaVersion | `5.13.2+` | `PENDING_HUMAN_VISUAL_QA` |
| ViaBackwards | `v5.x` | `PENDING_HUMAN_VISUAL_QA` |
| BetterModel | `3.7+` (API `3.9.0`) | `PENDING_HUMAN_VISUAL_QA` |
| `shader.world-day-cross-version` | `NATIVE_WORLDDAY` (see [`docs/phase-0-decisions.json`](phase-0-decisions.json)) | `PENDING_HUMAN_VISUAL_QA` |
| `betterModelLegacySupport` | `GENERATED_LEGACY_OVERLAY` | `PENDING_HUMAN_VISUAL_QA` |
| `overworld.note-block-carrier-guard` | `true` (default) | `PENDING_HUMAN_VISUAL_QA` |
| `resource-pack.require-pack` | `true` (tested with both `true` and `false`) | `PENDING_HUMAN_VISUAL_QA` |

## 1. Cross-Version Client Matrix

### 1.1 `1.21.1` (Protocol `767` — ViaBackwards + Legacy + BetterModel-Legacy)

Expected pack stack: `[TheBack-RP-Legacy.zip (core-legacy), BetterModel-Legacy.zip (bettermodel-legacy)]` (falls back to `bettermodel` if `bettermodel-legacy-url` is blank).

| Check | Status | Notes |
|---|---|---|
| Custom `note_block` carriers render (no raw vanilla note blocks) | `PENDING_HUMAN_VISUAL_QA` | Verify 28 `note_block` allocations (`powered=true`, `note=1..24`) |
| `flashlight_off` / `flashlight_on` CMD overrides render & toggle | `PENDING_HUMAN_VISUAL_QA` | Verify handheld overrides on legacy item model format |
| BetterModel rigs render via `bettermodel-legacy` overlay | `PENDING_HUMAN_VISUAL_QA` | Verify `GENERATED_LEGACY_OVERLAY` pack stacks cleanly (`replace=false`) |
| Crates, doors/props, and custom audio play cleanly | `PENDING_HUMAN_VISUAL_QA` | Verify `wooden_crate` and `sound-durations.json` cues |
| Iris root `shaders/` decodes `worldDay` `levelId` cleanly | `PENDING_HUMAN_VISUAL_QA` | Verify Backrooms mood/shader activation matches current level |
| Overworld cleanliness `(a)`/`(b)`/`(c)` (see §3) | `PENDING_HUMAN_VISUAL_QA` | Record any visual artifacts observed |

### 1.2 `1.21.4` (Protocol `769` — ViaBackwards + `v1_21_4_to_8`)

Expected pack stack: `[TheBack-RP-v1_21_4_to_8.zip (core-v1_21_4_to_8), BetterModel.zip (bettermodel)]`.

| Check | Status | Notes |
|---|---|---|
| `items/*.json` item models render (flashlight, backrooms items) | `PENDING_HUMAN_VISUAL_QA` | Verify 1.21.4+ item definition schema |
| Stacked BetterModel rigs render cleanly | `PENDING_HUMAN_VISUAL_QA` | Verify distinct slot UUIDs prevent replacement |
| Crates, props, and custom audio play cleanly | `PENDING_HUMAN_VISUAL_QA` | Verify `DISPLAY_*` prop models and footsteps |
| Overworld cleanliness `(a)`/`(b)`/`(c)` (see §3) | `PENDING_HUMAN_VISUAL_QA` | Record any visual artifacts observed |

### 1.3 `1.21.11` (Protocol `774` — Primary Native Target)

Expected pack stack: `[TheBack-RP-v1_21_9_plus.zip (core-v1_21_9_plus), BetterModel.zip (bettermodel)]`.

| Check | Status | Notes |
|---|---|---|
| Vanilla client: custom blocks, BetterModel rigs, flashlight, crates, audio | `PENDING_HUMAN_VISUAL_QA` | Baseline without shaderpack |
| Iris `Cinema-GL43` profile: Backrooms shaders & live `R` reload | `PENDING_HUMAN_VISUAL_QA` | Verify zero shader compile errors after pressing `R` |
| Iris `Compat-GL41` profile: Backrooms shaders & live `R` reload | `PENDING_HUMAN_VISUAL_QA` | Verify zero shader compile errors after pressing `R` |
| Level transitions (L0 → L1 → L2 → Poolrooms → Infinite Field → L324) | `PENDING_HUMAN_VISUAL_QA` | Verify `worldDay` channel switches cleanly |
| Overworld cleanliness `(a)`/`(b)`/`(c)` (see §3) | `PENDING_HUMAN_VISUAL_QA` | Record any visual artifacts observed |

### 1.4 `26.x` (Protocol `775+` — ViaVersion `5.13.2+` + `v1_21_9_plus`)

Expected pack stack: `[TheBack-RP-v1_21_9_plus.zip (core-v1_21_9_plus), BetterModel.zip (bettermodel)]`.

| Check | Status | Notes |
|---|---|---|
| All 28 `note_block` carriers render with zero `trumpet*` instrument conflicts | `PENDING_HUMAN_VISUAL_QA` | Carriers use `custom_head:1..24` and `wither_skeleton:1..4` |
| Stacked BetterModel rigs render cleanly | `PENDING_HUMAN_VISUAL_QA` | Verify `addLocalRotModifier` animations across ViaVersion |
| Flashlight, crates, and audio function end-to-end | `PENDING_HUMAN_VISUAL_QA` | Verify dynamic lighting (`LightLeaseRegistry`) |
| Overworld cleanliness `(a)`/`(b)`/`(c)` (see §3) | `PENDING_HUMAN_VISUAL_QA` | Record any visual artifacts observed |

## 2. Pack-Decline & Bad-Hash UX (`ResourcePackStatusListener`)

| Scenario | `require-pack` | Expected Outcome | Live-Client Status |
|---|---|---|---|
| `DECLINED` on Core or BetterModel slot | `true` | Clean kick naming missing slot + status, instructing player to set Server Resource Packs to Enabled and rejoin; operator warning logged | `PENDING_HUMAN_VISUAL_QA` |
| `FAILED_DOWNLOAD` (bad SHA-1 / unreachable URL) | `true` | Clean kick naming slot + status, instructing player to contact operator; operator warning logs UUID, slot, status, URL/SHA-1 hint | `PENDING_HUMAN_VISUAL_QA` |
| `INVALID_URL` | `true` | Clean kick + operator warning with URL validation hint | `PENDING_HUMAN_VISUAL_QA` |
| `FAILED_RELOAD` (corrupt archive / JSON error) | `true` | Clean kick + operator warning with archive/JSON hint | `PENDING_HUMAN_VISUAL_QA` |
| `DISCARDED` (incompatible `pack_format`) | `true` | Clean kick + operator warning with `pack_format`/routing hint | `PENDING_HUMAN_VISUAL_QA` |
| Any of the 5 failure statuses above | `false` | Player stays connected, receives clear warning naming slot + status; operator warning logs full diagnostics | `PENDING_HUMAN_VISUAL_QA` |
| Unrelated plugin / `server.properties` pack UUID | `true` / `false` | Ignored by `ResourcePackStatusListener` | `PENDING_HUMAN_VISUAL_QA` |
| `resource-pack.enabled: false` | `true` / `false` | Ignored by `ResourcePackStatusListener` | `PENDING_HUMAN_VISUAL_QA` |
| `PlayerQuitEvent` cleanup | any | Player removed from per-pack status tracking map | `PENDING_HUMAN_VISUAL_QA` |

## 3. Overworld Cleanliness Verification

Checked explicitly as three separate items across `1.21.1`, `1.21.4`, `1.21.11`, and `26.x`:

| Item | Requirement | Live-Client Status |
|---|---|---|
| **(a)** Common Overworld blocks | No carrier overrides a common Overworld block (`barrel`, `diorite_stairs`, `iron_bars`, `sea_lantern`, `white_concrete`, `red_carpet`, `green_carpet`, …) | `PENDING_HUMAN_VISUAL_QA` |
| **(b)** Documented §8.1 residuals | Only documented residuals are reachable in the Overworld: deliberately placed `tinted_glass` (`pool_sky`), waxed-copper stair/slab (`new_stairs`, `slope`, `concrete9slab`), and the opt-in `tripwire` overflow carrier only where `decalTripwireThresholdPerChunk` is enabled (ordinary play reaches none of them) | `PENDING_HUMAN_VISUAL_QA` |
| **(c)** `NoteBlockCarrierGuard` default & escape hatch | With `overworld.note-block-carrier-guard: true` (default), every Overworld note block stays on the vanilla model. With `overworld.note-block-carrier-guard: false`, note-block model leaks are deliberately permitted (escape hatch, not a failure). | `PENDING_HUMAN_VISUAL_QA` |

## 4. Automated Unit Test Coverage

Unit tests added in `theback-plugin/src/test/java/com/theback/compat/ProtocolPackSelectorTest.java`:
- Protocol routing: `767`/`768` → `core-legacy` + `bettermodel-legacy` (and fallback to `bettermodel` when legacy URL blank); `769`/`772` → `core-v1_21_4_to_8` + `bettermodel`; `773`/`774`/`775`/`776` → `core-v1_21_9_plus` + `bettermodel`.
- SHA-1 validation fail-closed checks on all 5 pack slots (wrong length, non-hex, leading/trailing whitespace, blank whitespace-only) plus existing `TheBackConfig` contract (empty accepted, valid 40-char uppercase accepted and lowercased by `MultiPackDeliveryListener.selectPacks`).
- `ResourcePackStatusListener` coverage across all 5 known pack UUIDs and all 5 failure statuses (`DECLINED`, `FAILED_DOWNLOAD`, `INVALID_URL`, `FAILED_RELOAD`, `DISCARDED`) for both `requirePack = true` and `requirePack = false`, plus `SUCCESSFULLY_LOADED`/`ACCEPTED`/`DOWNLOADED`, unrelated pack UUID ignore, `enabled = false` ignore, and `clearPlayer` cleanup.

Unified Gradle gate (`test shadowJar verifyJarBudget`) is executed by the coordinator after parallel Phase 7 tasks complete.
