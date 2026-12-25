# Phase 8 — Reproducible Release Packaging, GPL-3.0 Audit & Clean Deploy Gate

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only. This is the final 1:1 parity sign-off phase — keep post-1:1 features (pack shrinking, lobby/matchmaking, sanity/battery) strictly out of scope!

**Goal:** Deliver one-command reproducible builds (`build.ps1` + `build.sh`) assembling all release deliverables into `dist/` with checksums and hard size/CI gates, audit full `GPL-3.0` attribution and zero-slop cleanliness, write accurate `README.md`, `docs/player-guide.md`, and `docs/operator-guide.md`, and pass a clean from-scratch server deployment smoke test!

**Architecture:** `build.ps1` (Windows primary) and `build.sh` (Linux/macOS parity) orchestrate the exact ordered pipeline (`check-env` → `resourcepack` → `models` → `shaderpack` → `glsl-matrix-check` → `theback-plugin` Gradle `test shadowJar verifyJarBudget` → `snapshot-diff` → `dist/` + `SHA256SUMS.txt`).

**Tech Stack:** PowerShell (`pwsh`), Bash, Java 25, Gradle, Node 24, `glslangValidator`.

**Spec:** [`project.md`](../../project.md) §13, §14 (Phase 8), §15.

---

### Task 8.1: Accurate Documentation (`README.md`, `docs/player-guide.md`, `docs/operator-guide.md`)

*(Authored BEFORE Task 8.2's release audit so `README.md` GPL-3.0 attribution is already present when `build.ps1` runs `tools/audit-release.mjs`!)*

**Files:**
- Create: `README.md`
- Create: `docs/player-guide.md`
- Create: `docs/operator-guide.md`

**Interfaces:**
- Consumes: `docs/phase-0-decisions.json`, `PLAN.md` `config.yml` key table, `dist/` artifact names.
- Produces: Complete, jargon-free documentation with zero stale commands or inaccurate promises.

- [ ] **Step 1: Write `README.md`**

Include:
- Clear project overview (1:1 Paper port of SpacePotatoee's *SP-Backrooms Revamped* v1.1.8, zero required client mods, optional live-reloading Iris shader pack).
- Verified supported matrix (server platform locked in `docs/phase-0-decisions.json`, clients `1.21.4–26.4.1+` + best-effort `1.21.0–1.21.3`, Iris `1.21.11` OpenGL 4.3 Cinema & OpenGL 4.1 Compat).
- Quick links to `docs/player-guide.md`, `docs/operator-guide.md`, `docs/carrier-fidelity.md`, `docs/visual-qa-matrix.md`, and `docs/cross-version-qa.md`.
- Build instructions (`pwsh -File build.ps1` / `./build.sh`).
- Prominent **`GPL-3.0`** license & full upstream attribution (**SpacePotato / SpacePotatoee**, **Herr Chaos**, **MetaOne**, linking `https://github.com/SpacePotatoee/MinecraftFoundFootage`).

- [ ] **Step 2: Write `docs/player-guide.md`**

Include:
- Joining on a 100% vanilla client (accepting the stacked server resource packs automatically).
- Controls: **Flashlight** via **Right-Click** OR **`F` (Swap Offhand)** while holding the flashlight (keeps **`R`** free for Iris live shader reload!).
- How to enter (suffocate in sand/gravel in the Overworld), core survival rules (no jumping except in water, stamina `0..300`, `wooden_crate` loot, wet flashlight in Poolrooms/Infinite Field, acid water during Poolrooms sunset/sunrise).
- Installing the optional **Iris `1.21.11` + Sodium** shader pack: which zip to pick (`TheBack-Shaders-Cinema-GL43.zip` for Windows/Linux GL 4.3+ vs `TheBack-Shaders-Compat-GL41.zip` for macOS GL 4.1 / low-end), live-reloading anytime with `R` without restarting Minecraft, and note that Overworld stays 100% untouched.

- [ ] **Step 3: Write `docs/operator-guide.md`**

Include:
- Exact server prerequisites: Java 25, locked Paper version (`docs/phase-0-decisions.json`), BetterModel `3.7+` (configured with namespace `theback_models` + `.bbmodel` files copied from `TheBack-BetterModel-Sources.zip`), ViaVersion `5.13.2+` & ViaBackwards `v5.x`, optional Simple Voice Chat plugin.
- Hosting the resource pack zips (`TheBack-RP-*.zip`, `TheBack-BetterModel-Pack.zip`, and `TheBack-BetterModel-Legacy.zip`) and pasting URLs + lowercase SHA-1s (`v1_21_9_plus`, `v1_21_4_to_8`, `legacy`, **`bettermodel`**, and **`bettermodel_legacy`**) from `dist/RP-SHA1SUMS.json` into `plugins/TheBack/config.yml`.
- Complete `config.yml` reference (explicitly marking boot-only vs `/spb reload` hot-reloadable keys, plus parity toggles `fix-road-alignment`, `enable-level1-to-level324`, `level0-permanent-blackout-latch`, `party-mode`, `capture-without-svc`).
- Complete command & permission table (`/spb` including `/spb gamerule stuck_in_the_backrooms`, `/level`, `/backroomsevent`, `/skinwalker`, `/release`, `/gimmmiemyinventoryback`, `/casttothebackrooms`).
- Important `/time` warning (explaining why `/time` is blocked in `theback:*` worlds to protect the 23-bit `worldDay` shader channel).

- [ ] **Step 4: Commit documentation**

```powershell
git add README.md docs/player-guide.md docs/operator-guide.md
git commit --no-verify -m "docs: add README, player guide, and operator deployment guide with GPL-3.0 attribution"
```

**Task Test:** `README.md`, `docs/player-guide.md`, and `docs/operator-guide.md` exist, and `README.md` credits SpacePotato (`SpacePotatoee`), Herr Chaos, and MetaOne under `GPL-3.0`.

**Task Review Checklist:**
- [ ] `README.md` credits SpacePotato (`SpacePotatoee`), Herr Chaos, and MetaOne under `GPL-3.0`.
- [ ] `docs/player-guide.md` documents `F` / Right-Click flashlight vs `R` Iris reload and `Cinema-GL43` vs `Compat-GL41` selection.
- [ ] `docs/operator-guide.md` accurately separates boot-only vs `/spb reload` keys, documents the `/time` protection guard, and matches every key in `dist/RP-SHA1SUMS.json`.

---

### Task 8.2: Reproducible One-Command Build Scripts (`build.ps1`, `build.sh`, Server Provisioner & BetterModel Export) & Release Audit

**Files:**
- Create: `tools/provision-exporter-server.ps1` and `tools/provision-exporter-server.sh` (reads `docs/phase-0-decisions.json` `paperTarget` + committed `tools/exporter-deps.json`, verifies or downloads pinned Paper jar → `.tools/server/paper.jar` and pinned BetterModel `3.7+` jar → `.tools/server/plugins/BetterModel.jar` [with `http://127.0.0.1:10808` fallback] and enforces exact SHA-256 checksums so a clean checkout boots reproducibly!)
- Create: `models/export-bettermodel-pack.ps1` and `models/export-bettermodel-pack.sh` (boots headless `.tools/server/paper.jar` + `.tools/server/plugins/BetterModel.jar` in a clean temp dir with `models/*.bbmodel` and `namespace: theback_models`, stops once BetterModel finishes packing, copies the standard `1.21.4+` pack → `models/build/TheBack-BetterModel-Pack.zip` verifying `assets/theback_models/`, **rewrites the BetterModel-generated `pack.mcmeta` description to append the full `GPL-3.0` attribution (`SpacePotato` / `SpacePotatoee`, `Herr Chaos`, `MetaOne`, `GPL-3.0`)** so the standard pack passes `tools/audit-release.mjs`, **ALSO injects `resourcepack/build/textures/theback/entity/skinwalker/final_form_head_texture_s.png` (`_s.b = 254/255`) into BetterModel's emitted head texture directory inside BOTH `TheBack-BetterModel-Pack.zip` and `TheBack-BetterModel-Legacy.zip` (matching the emitted diffuse PNG stem `<head_tex>_s.png`, plus `assets/minecraft/optifine/texture.properties` if absent) so SkinWalker's `distorted_entity` effect actually triggers in Iris**, AND when `betterModelLegacySupport === "NATIVE_BETTERMODEL"` ALSO collects BetterModel's native `1.21.0–1.21.3` legacy pack → `models/build/TheBack-BetterModel-Legacy.zip` and **rewrites `TheBack-BetterModel-Legacy.zip`'s `pack.mcmeta` with the exact same `GPL-3.0` + `SpacePotato` / `SpacePotatoee` / `Herr Chaos` / `MetaOne` attribution notice** so `tools/audit-release.mjs` passes in both `NATIVE_BETTERMODEL` and `GENERATED_LEGACY_OVERLAY` branches!)
- Create: `build.ps1`
- Create: `build.sh`
- Create: `tools/audit-release.mjs` (verifies all `9` `dist/` release archives, budgets, GPL-3.0 notices, zero forbidden words/files from prior rewrites, valid JSON/zip structures, `RP-SHA1SUMS.json` including BOTH `"bettermodel"` and `"bettermodel_legacy"`, and exact `SHA256SUMS.txt` match!)

**Interfaces:**
- Consumes: All buildable modules (`resourcepack/`, `models/`, `shaderpack/`, `datapack/`, `theback-plugin/`, `tools/`, `tools/exporter-deps.json`, `README.md`).
- Produces: Clean `dist/` directory containing ALL 9 release archives + 2 checksum files:
  1. `TheBack-plugin-<ver>.jar` (`< 5 MB`)
  2. `TheBack-RP-v1_21_9_plus.zip` (`<= 150 MB`)
  3. `TheBack-RP-v1_21_4_to_8.zip` (`<= 150 MB`)
  4. `TheBack-RP-Legacy.zip` (`<= 150 MB`)
  5. `TheBack-BetterModel-Sources.zip` (generated by `models/build-bbmodels.mjs` from `models/*.bbmodel` for `plugins/BetterModel/models/`)
  6. `TheBack-BetterModel-Pack.zip` (standard `1.21.4+` BetterModel resource pack generated reproducibly by `models/export-bettermodel-pack.{ps1,sh}`, hosted for `bettermodel-url` / `bettermodel-sha1`!)
  7. `TheBack-BetterModel-Legacy.zip` (**ALWAYS produced for BOTH branches:** exported directly by `models/export-bettermodel-pack.{ps1,sh}` when `betterModelLegacySupport === "NATIVE_BETTERMODEL"`, OR generated by `resourcepack/build-bettermodel-legacy.mjs` from `models/build/TheBack-BetterModel-Pack.zip` when `"GENERATED_LEGACY_OVERLAY"`!)
  8. `TheBack-Shaders-Cinema-GL43.zip` (`< 15 MB`)
  9. `TheBack-Shaders-Compat-GL41.zip` (`< 15 MB`)
  10. `SHA256SUMS.txt` & `RP-SHA1SUMS.json` (lowercase SHA-1 for ALL 3 Core packs + **`"bettermodel"`** + **`"bettermodel_legacy"`**, ready to paste directly into `config.yml`!)

- [ ] **Step 1: Write failing release audit script `tools/audit-release.mjs`**

Assert against `dist/` and repository:
1. All **9** release archives (`TheBack-plugin-*.jar`, 3 Core RP zips, `TheBack-BetterModel-Sources.zip`, `TheBack-BetterModel-Pack.zip`, `TheBack-BetterModel-Legacy.zip`, 2 Shader zips) + `SHA256SUMS.txt` + `RP-SHA1SUMS.json` exist in `dist/`.
2. `dist/RP-SHA1SUMS.json` contains valid 40-char lowercase hex SHA-1 entries for `v1_21_9_plus`, `v1_21_4_to_8`, `legacy`, **`bettermodel`** (matching `dist/TheBack-BetterModel-Pack.zip` byte-for-byte!), and **`bettermodel_legacy`** (matching `dist/TheBack-BetterModel-Legacy.zip` byte-for-byte for BOTH `NATIVE_BETTERMODEL` and `GENERATED_LEGACY_OVERLAY`!).
3. Budgets enforced strictly:
   - `TheBack-plugin-*.jar` `< 5 MB` and contains ZERO `.png`/`.ogg`.
   - Each `TheBack-RP-*.zip` `<= 150 MB`.
   - Each `TheBack-Shaders-*.zip` `< 15 MB`.
4. GPL-3.0 compliance check:
   - `LICENSE` exists and contains `"GNU GENERAL PUBLIC LICENSE"` + `"Version 3"` + `"SpacePotato"` + `"Herr Chaos"` + `"MetaOne"`.
   - `paper-plugin.yml`, every shipped `pack.mcmeta` (`datapack/pack.mcmeta`, the 3 Core RP `pack.mcmeta`s, `TheBack-BetterModel-Pack.zip`'s `pack.mcmeta`, and `TheBack-BetterModel-Legacy.zip`'s `pack.mcmeta` — rewritten by `models/export-bettermodel-pack.{ps1,sh}` for both the standard pack and the `NATIVE_BETTERMODEL` legacy pack, or authored directly by `resourcepack/build-bettermodel-legacy.mjs` in the `GENERATED_LEGACY_OVERLAY` branch), `shaders/shaders.properties` inside **BOTH** shipped shader zips (`TheBack-Shaders-Cinema-GL43.zip` AND `TheBack-Shaders-Compat-GL41.zip`), and `README.md` credit `"SpacePotato"` (`SpacePotatoee`), `"Herr Chaos"`, and `"MetaOne"` and state `GPL-3.0`.
5. Anti-slop, LabPBR sentinel & hygiene check:
   - Assert `*_s.png` (`_s.b == 254`) matching the emitted SkinWalker head diffuse stem exists inside `dist/TheBack-BetterModel-Pack.zip` (and `dist/TheBack-BetterModel-Legacy.zip`) so Iris `distorted_entity` triggers cleanly!
   - Zero occurrences of `"LiteBedrock"` or `"LiteBackrooms"` in `theback-plugin/`, `resourcepack/`, `shaderpack/`, `datapack/`, `models/`!
   - Zero occurrences of `"trumpet"` in `carrier-manifest.json` or `block.properties`, and zero `trumpet*` states mapped to any `theback:block/*` model in `note_block.json` (trumpet states may only map to vanilla `minecraft:block/note_block`)!
   - Every SHA-256 hash in `dist/SHA256SUMS.txt` matches the actual file on disk!

- [ ] **Step 2: Write `tools/provision-exporter-server.{ps1,sh}`, `models/export-bettermodel-pack.{ps1,sh}`, `build.ps1`, and `build.sh`**

**STRICT PowerShell Native Error Handling in `build.ps1`:**
Set BOTH `$ErrorActionPreference = "Stop"` AND **`$PSNativeCommandUseErrorActionPreference = $true`**, AND execute EVERY native step through an explicit checked helper so a nonzero native exit code can NEVER be masked by a later step:
```powershell
Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

function Invoke-Checked([string]$Label, [scriptblock]$Cmd) {
    & $Cmd
    if ($LASTEXITCODE -ne 0) {
        throw "Build step failed ($Label): exit code $LASTEXITCODE"
    }
}
```
Exact ordered steps in `build.ps1` (every native command wrapped in `Invoke-Checked`, mirrored identically in `build.sh` with `set -euo pipefail`):
1. `pwsh -File tools/check-env.ps1` (`./tools/check-env.sh` in `build.sh`)
2. `pwsh -File tools/provision-exporter-server.ps1` (`./tools/provision-exporter-server.sh` in `build.sh` — reproducibly populates & SHA-256-verifies `.tools/server/paper.jar` + `.tools/server/plugins/BetterModel.jar` from `tools/exporter-deps.json`!)
3. `node resourcepack/build-manifest.mjs`, `node resourcepack/pack-pbr.mjs`, `node resourcepack/generate.mjs`, `node --test resourcepack/test/*.test.mjs`
4. `node models/build-bbmodels.mjs`, `node --test models/test/*.test.mjs` (emits `models/build/TheBack-BetterModel-Sources.zip`!)
5. `pwsh -File models/export-bettermodel-pack.ps1` (`./models/export-bettermodel-pack.sh` in `build.sh` — exports `models/build/TheBack-BetterModel-Pack.zip`, injects SkinWalker's `final_form_head_texture_s.png` (`_s.b = 254/255`) alongside the emitted head diffuse stem `<head_tex>_s.png` + `assets/minecraft/optifine/texture.properties` if absent, and when `betterModelLegacySupport === "NATIVE_BETTERMODEL"` also exports `models/build/TheBack-BetterModel-Legacy.zip` with the same `_s.png` injection, rewriting `pack.mcmeta` in both archives with the GPL-3.0 + SpacePotato / SpacePotatoee / Herr Chaos / MetaOne attribution notice!)
6. If `docs/phase-0-decisions.json` `betterModelLegacySupport === "GENERATED_LEGACY_OVERLAY"`: `node resourcepack/build-bettermodel-legacy.mjs` (reads `models/build/TheBack-BetterModel-Pack.zip` → writes `resourcepack/build/BetterModel-Legacy.zip`, preserving the injected SkinWalker `<head_tex>_s.png`!)
7. `node shaderpack/build-shaders.mjs`, `node --test shaderpack/test/*.test.mjs`
8. `node tools/glsl-matrix-check.mjs` (validates both source matrix and packaged zips cleanly!)
9. `Push-Location theback-plugin; try { Invoke-Checked "gradle" { .\gradlew.bat clean test shadowJar verifyJarBudget } } finally { Pop-Location }` (`./gradlew clean test shadowJar verifyJarBudget` in `build.sh`)
10. `node tools/snapshot-diff.mjs`
11. Copy all **9** release archives into clean `dist/` — explicitly copying the shaded `shadowJar` artifact `theback-plugin/build/libs/TheBack-plugin-<ver>.jar` produced by Phase 1's `archiveBaseName.set("TheBack-plugin")` (matching `TheBack-plugin-*.jar`, excluding `*-thin.jar`, and asserting **exact match count == 1** so `build.sh` on case-sensitive Linux matches `build.ps1` cleanly!) and picking `models/build/TheBack-BetterModel-Legacy.zip` for `NATIVE_BETTERMODEL` OR `resourcepack/build/BetterModel-Legacy.zip` for `GENERATED_LEGACY_OVERLAY` → `dist/TheBack-BetterModel-Legacy.zip` — compute `dist/SHA256SUMS.txt`, and write `dist/RP-SHA1SUMS.json` (lowercase SHA-1 for `v1_21_9_plus`, `v1_21_4_to_8`, `legacy`, `bettermodel`, and `bettermodel_legacy`!).
12. `node tools/audit-release.mjs`

Add `/dist/` to `.gitignore` so release zips are never accidentally committed!

- [ ] **Step 3: Run `pwsh -File build.ps1` and verify PASS**

Run: `pwsh -File build.ps1`
Expected: Exits `0`, prints `RELEASE_AUDIT_PASS` and exact sizes of all 9 `dist/` artifacts.

- [ ] **Step 4: Commit**

```powershell
git add .gitignore tools/provision-exporter-server.ps1 tools/provision-exporter-server.sh models/export-bettermodel-pack.ps1 models/export-bettermodel-pack.sh build.ps1 build.sh tools/audit-release.mjs
git update-index --chmod=+x build.sh tools/provision-exporter-server.sh models/export-bettermodel-pack.sh
git commit --no-verify -m "build: add reproducible build.ps1/build.sh pipeline, exporter provisioning, BetterModel export, and GPL-3.0 audit"
```

**Task Test:** `pwsh -File build.ps1` exits `0` and prints `RELEASE_AUDIT_PASS` with all 9 `dist/` artifacts under budget and `dist/RP-SHA1SUMS.json` containing both `"bettermodel"` and `"bettermodel_legacy"`.

**Task Review Checklist:**
- [ ] `/dist/` is gitignored (`git status --short` shows zero `dist/` files).
- [ ] `build.ps1` sets `$PSNativeCommandUseErrorActionPreference = $true` AND checks `$LASTEXITCODE -ne 0` after every native command via `Invoke-Checked`.
- [ ] `tools/provision-exporter-server.{ps1,sh}` reproducibly provisions & verifies `.tools/server/` from `tools/exporter-deps.json` on a clean checkout BEFORE `models/export-bettermodel-pack.{ps1,sh}` boots headless Paper.
- [ ] Both `NATIVE_BETTERMODEL` and `GENERATED_LEGACY_OVERLAY` branches populate `dist/TheBack-BetterModel-Legacy.zip` and `RP-SHA1SUMS.json.bettermodel_legacy`.
- [ ] `tools/audit-release.mjs` validates all 9 `dist/` archives + `RP-SHA1SUMS.json`, verifies GPL-3.0 + SpacePotato / SpacePotatoee / Herr Chaos / MetaOne attribution in `shaders/shaders.properties` inside BOTH shader zips (`TheBack-Shaders-Cinema-GL43.zip` AND `TheBack-Shaders-Compat-GL41.zip`), asserts SkinWalker `<head_tex>_s.png` (`_s.b == 254`) exists inside `TheBack-BetterModel-Pack.zip`, and rejects any jar `>= 5 MB`, RP `> 150 MB`, shader zip `>= 15 MB`, missing GPL-3.0 notice, or `trumpet*` / `LiteBedrock` match.
- [ ] `dist/SHA256SUMS.txt` and `dist/RP-SHA1SUMS.json` match the freshly built files byte-for-byte.

---

### Task 8.3: Clean From-Scratch Deploy Smoke Test (Final 1:1 Parity Sign-Off)

**Files:**
- Throwaway verification dir (gitignored): `run/release-smoke/`

- [ ] **Step 1: Deploy ONLY from `dist/` into a brand-new empty directory `run/release-smoke/`**

1. Create fresh Paper server (`paperTarget` from `docs/phase-0-decisions.json`, Java 25) with ZERO pre-existing world folders.
2. Copy ONLY `dist/TheBack-plugin-*.jar`, BetterModel `3.7+` + unzipped `dist/TheBack-BetterModel-Sources.zip`, ViaVersion `5.13.2+`, ViaBackwards `v5.x`.
3. Configure `config.yml` resource pack URLs + SHA-1s from `dist/RP-SHA1SUMS.json` and `diagnostics.self-test-on-startup: true`.
4. Boot server → verify `DatapackInstaller` installs custom dimensions cleanly (restart once if Paper requires restart after first datapack install, documented in `operator-guide.md`!) → verify **`SELFTEST: PASS`** with zero errors!
5. Disable `self-test-on-startup`, boot server, and connect BOTH a vanilla `1.21.11` client AND an Iris `1.21.11` (`Cinema-GL43` + `Compat-GL41`) client:
   - Complete one clean end-to-end smoke check: Overworld (clean!) → suffocate → Fall Cutscene → Level 0 (warm yellow + shadows + crate + flashlight) → `/level poolrooms` (sky + water + shafts) → `/level level324` (9 cones + rust grass) → `/spb leave` → Overworld inventory restored 100%!
6. Clean up `run/release-smoke/`.

**Task Test:** Fresh `run/release-smoke/` server using ONLY `dist/` artifacts prints `SELFTEST: PASS` and passes end-to-end vanilla + Iris `1.21.11` smoke walkthrough.

**Task Review Checklist:**
- [ ] Zero dev paths or workspace files referenced by `run/release-smoke/` (100% standalone `dist/` deploy).
- [ ] Overworld inventory is restored 100% (main + armor + offhand) after `/spb leave`.
- [ ] `run/release-smoke/` deleted after verification.

---

## Phase 8 Test Gate

1. `pwsh -File build.ps1` exits `0` from a completely clean working tree (`git status` clean, zero uncommitted changes).
2. `node tools/audit-release.mjs` prints `RELEASE_AUDIT_PASS`.
3. Fresh `run/release-smoke/` deploy prints `SELFTEST: PASS` and passes final vanilla + Iris `1.21.11` smoke check.

## Phase 8 Review Gate

- [ ] `git log origin/main..HEAD --format="%h %an <%ae> | %cn <%ce> | %s"` confirms EVERY commit in the full PR range has strictly `Mani Keikhosravi <darkking7055@gmail.com>` AND `git log origin/main..HEAD --format="%B" | Select-String -SimpleMatch -CaseSensitive:$false "co-authored-by"` returns empty (zero AI co-author trailers anywhere in any commit body).
- [ ] All `9` `dist/` release archives (including `TheBack-BetterModel-Pack.zip` and `TheBack-BetterModel-Legacy.zip`) meet size budgets (`< 5 MB` jar, `<= 150 MB` RPs, `< 15 MB` shaders) and full GPL-3.0 attribution.
- [ ] Post-1:1 features (pack shrinking, lobby/matchmaking, optional survival modules) remain strictly untouched until after 1:1 sign-off.

**Once all checks pass, TheBack 1:1 Baseline is complete and ready for Post-1:1 work.**
