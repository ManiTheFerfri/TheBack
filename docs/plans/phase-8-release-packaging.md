# Phase 8 — Reproducible Release Packaging, GPL-3.0 Audit & Clean Deploy Gate

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only. This is the final 1:1 parity sign-off phase — keep post-1:1 features (pack shrinking, lobby/matchmaking, sanity/battery) strictly out of scope!

**Goal:** Deliver one-command reproducible builds (`build.ps1` + `build.sh`) assembling all release deliverables into `dist/` with checksums and hard size/CI gates, audit full `GPL-3.0` attribution and zero-slop cleanliness, write accurate `README.md`, `docs/player-guide.md`, and `docs/operator-guide.md`, and pass a clean from-scratch server deployment smoke test!

**Architecture:** `build.ps1` (Windows primary) and `build.sh` (Linux/macOS parity) orchestrate the exact ordered pipeline (`check-env` → `resourcepack` → `models` → `shaderpack` → `glsl-matrix-check` → `theback-plugin` Gradle `test jar verifyJarBudget` → `snapshot-diff` → `dist/` + `SHA256SUMS.txt`).

**Tech Stack:** PowerShell (`pwsh`), Bash, Java 25, Gradle, Node 24, `glslangValidator`.

**Spec:** [`project.md`](../../project.md) §13, §14 (Phase 8), §15.

---

### Task 8.1: Reproducible One-Command Build Scripts (`build.ps1` & `build.sh`)

**Files:**
- Create: `build.ps1`
- Create: `build.sh`
- Create: `tools/audit-release.mjs` (verifies `dist/` budgets, GPL-3.0 notices, zero forbidden words/files from prior rewrites, valid JSON/zip structures, and exact `SHA256SUMS.txt` match!)

**Interfaces:**
- Consumes: All buildable modules (`resourcepack/`, `models/`, `shaderpack/`, `datapack/`, `theback-plugin/`, `tools/`).
- Produces: Clean `dist/` directory containing:
  1. `TheBack-plugin-<ver>.jar` (`< 5 MB`)
  2. `TheBack-RP-v1_21_9_plus.zip` (`<= 150 MB`)
  3. `TheBack-RP-v1_21_4_to_8.zip` (`<= 150 MB`)
  4. `TheBack-RP-Legacy.zip` (`<= 150 MB`)
  5. `TheBack-BetterModel-Sources.zip` (`.bbmodel` files for `plugins/BetterModel/models/`)
  6. `TheBack-Shaders-Cinema-GL43.zip` (`< 15 MB`)
  7. `TheBack-Shaders-Compat-GL41.zip` (`< 15 MB`)
  8. `SHA256SUMS.txt` & `RP-SHA1SUMS.json` (ready to paste into `config.yml`!)

- [ ] **Step 1: Write failing release audit script `tools/audit-release.mjs`**

Assert against `dist/` and repository:
1. All 7 release archives + `SHA256SUMS.txt` + `RP-SHA1SUMS.json` exist in `dist/`.
2. Budgets enforced strictly:
   - `TheBack-plugin-*.jar` `< 5 MB` and contains ZERO `.png`/`.ogg`.
   - Each `TheBack-RP-*.zip` `<= 150 MB`.
   - Each `TheBack-Shaders-*.zip` `< 15 MB`.
3. GPL-3.0 compliance check:
   - `LICENSE` exists and contains `"GNU GENERAL PUBLIC LICENSE"` + `"Version 3"` + `"SpacePotato"` + `"Herr Chaos"` + `"MetaOne"`.
   - `paper-plugin.yml`, every `pack.mcmeta`, `shaders.properties`, and `README.md` credit `"SpacePotato"` (`SpacePotatoee`), `"Herr Chaos"`, and `"MetaOne"` and state `GPL-3.0`.
4. Anti-slop / hygiene check:
   - Zero occurrences of `"LiteBedrock"` or `"LiteBackrooms"` in `theback-plugin/`, `resourcepack/`, `shaderpack/`, `datapack/`, `models/`!
   - Zero occurrences of `"trumpet"` in `carrier-manifest.json`, `block.properties`, or `note_block.json`!
   - Every SHA-256 hash in `dist/SHA256SUMS.txt` matches the actual file on disk!

- [ ] **Step 2: Write `build.ps1` and `build.sh`**

Exact ordered steps in `build.ps1` (`$ErrorActionPreference = "Stop"`):
1. `pwsh -File tools/check-env.ps1`
2. `node resourcepack/build-manifest.mjs && node resourcepack/pack-pbr.mjs && node resourcepack/generate.mjs && node --test resourcepack/test/*.test.mjs`
3. `node models/build-bbmodels.mjs && node --test models/test/*.test.mjs`
4. `node shaderpack/build-shaders.mjs && node --test shaderpack/test/*.test.mjs`
5. `pwsh -File tools/glsl-matrix-check.ps1`
6. `Push-Location theback-plugin; ./gradlew clean test jar verifyJarBudget; Pop-Location`
7. `node tools/snapshot-diff.mjs`
8. Copy all 7 outputs into clean `dist/`, compute `dist/SHA256SUMS.txt` and `dist/RP-SHA1SUMS.json` (lowercase SHA-1 for Minecraft `config.yml`).
9. `node tools/audit-release.mjs`

Add `/dist/` to `.gitignore` so release zips are never accidentally committed!

- [ ] **Step 3: Run `pwsh -File build.ps1` and verify PASS**

Run: `pwsh -File build.ps1`
Expected: Exits `0`, prints `RELEASE_AUDIT_PASS` and exact sizes of all 7 `dist/` artifacts.

- [ ] **Step 4: Commit**

```powershell
git add .gitignore build.ps1 build.sh tools/audit-release.mjs
git commit -m "build: add reproducible build.ps1/build.sh pipeline and GPL-3.0 release audit gate"
```

**Task Test:** `pwsh -File build.ps1` exits `0` and prints `RELEASE_AUDIT_PASS` with all 7 `dist/` artifacts under budget.

**Task Review Checklist:**
- [ ] `/dist/` is gitignored (`git status --short` shows zero `dist/` files).
- [ ] `tools/audit-release.mjs` rejects any jar `>= 5 MB`, RP `> 150 MB`, shader zip `>= 15 MB`, missing GPL-3.0 notice, or `trumpet*` / `LiteBedrock` match.
- [ ] `dist/SHA256SUMS.txt` and `dist/RP-SHA1SUMS.json` match the freshly built files byte-for-byte.

---

### Task 8.2: Accurate Documentation (`README.md`, `docs/player-guide.md`, `docs/operator-guide.md`)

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
- Hosting the resource pack zips (`TheBack-RP-*.zip` + BetterModel pack) and pasting URLs + lowercase SHA-1s from `dist/RP-SHA1SUMS.json` into `plugins/TheBack/config.yml`.
- Complete `config.yml` reference (explicitly marking boot-only vs `/spb reload` hot-reloadable keys, plus parity toggles `fix-road-alignment`, `enable-level1-to-level324`, `level0-permanent-blackout-latch`, `party-mode`, `capture-without-svc`).
- Complete command & permission table (`/spb`, `/level`, `/backroomsevent`, `/skinwalker`, `/release`, `/gimmmiemyinventoryback`, `/casttothebackrooms`) and gamerule `stuck_in_the_backrooms`.
- Important `/time` warning (explaining why `/time` is blocked in `theback:*` worlds to protect the 23-bit `worldDay` shader channel).

- [ ] **Step 4: Re-run `node tools/audit-release.mjs` and commit**

Run: `node tools/audit-release.mjs`
Expected: `RELEASE_AUDIT_PASS`.
```powershell
git add README.md docs/player-guide.md docs/operator-guide.md
git commit -m "docs: add README, player guide, and operator deployment guide with GPL-3.0 attribution"
```

**Task Test:** `node tools/audit-release.mjs` exits `0` (`RELEASE_AUDIT_PASS`).

**Task Review Checklist:**
- [ ] `README.md` credits SpacePotato (`SpacePotatoee`), Herr Chaos, and MetaOne under `GPL-3.0`.
- [ ] `docs/player-guide.md` documents `F` / Right-Click flashlight vs `R` Iris reload and `Cinema-GL43` vs `Compat-GL41` selection.
- [ ] `docs/operator-guide.md` accurately separates boot-only vs `/spb reload` keys and documents the `/time` protection guard.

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

- [ ] `git log --format="%h %an <%ae> | %cn <%ce> | %s" -n 30` confirms EVERY commit has strictly `Mani Keikhosravi <darkking7055@gmail.com>` and zero AI co-author trailers.
- [ ] All 7 `dist/` artifacts meet size budgets (`< 5 MB` jar, `<= 150 MB` RPs, `< 15 MB` shaders) and full GPL-3.0 attribution.
- [ ] Post-1:1 features (pack shrinking, lobby/matchmaking, optional survival modules) remain strictly untouched until after 1:1 sign-off.

**Once all checks pass, TheBack 1:1 Baseline is complete and ready for Post-1:1 work.**
