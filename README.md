# TheBack

**TheBack** is a 1:1 Paper `1.21.11` server port of *SP-Backrooms Revamped* (v1.1.8). Players join on a completely vanilla Minecraft client with zero required client mods—custom blocks, props, entities, audio, and UI overlays arrive automatically via stacked server resource packs, with an optional live-reloading Iris `1.21.11` shader pack for full atmospheric lighting, PBR, reflections, and post-processing.

All six Backrooms dimensions (`level0`, `level1`, `level2`, `poolrooms`, `infinite_field`, `level324`) run server-side with isolated inventories and an untouched Overworld guarantee.

> [!NOTE]
> **QA Status:** Headless verification (worldgen, carriers, datapack schema, GLSL compilation, plugin unit tests, and Paper `1.21.11-133` runtime probes) is recorded in [`docs/phase-0-spike-report.md`](docs/phase-0-spike-report.md). All live GUI client visual, shader, and cross-version checks remain tracked as `PENDING_HUMAN_VISUAL_QA` until verified in a real Minecraft/Iris client.

---

## Verified Compatibility Matrix

Locked architecture targets from [`docs/phase-0-decisions.json`](docs/phase-0-decisions.json) and [`tools/exporter-deps.json`](tools/exporter-deps.json):

| Component | Target / Version | Notes |
|---|---|---|
| **Server** | Paper `1.21.11` build `133` (`STABLE`, commit `55000b1`) | Datapack format `[94, 1]`, `playerDataVersion: 4671`, `EQUIPMENT_TAG` player equipment schema |
| **Java Runtime** | Java `25` | Tested headless on Java `25.0.2` LTS |
| **BetterModel** | `3.9.0` (`namespace: theback_models`) | Paper adapter `V1_21_R7`; animated bone API `addLocalRotModifier`; generated legacy overlay (`GENERATED_LEGACY_OVERLAY`) |
| **ViaVersion** | `5.13.2+` | Optional; routes `26.x` (protocol `775+`) clients to `TheBack-RP-v1_21_9_plus.zip` + `bettermodel` |
| **ViaBackwards** | `v5.x` | Optional; routes `1.21.4–1.21.8` (`769–772`) to `v1_21_4_to_8` and `1.21.1–1.21.3` (`767–768`) to `legacy` + `bettermodel_legacy` |
| **Simple Voice Chat** | `2.5.27` | Optional; enables voice capture for SkinWalkers (falls back cleanly when absent) |
| **Client (Vanilla)** | `1.21.11` primary; `1.21.4–26.x` supported; `1.21.1–1.21.3` best-effort | Zero required client mods; auto-accept stacked Core + BetterModel server resource packs |
| **Optional Shaders** | Iris `1.21.11` (`Cinema-GL43` / `Compat-GL41`) | `Cinema-GL43` (OpenGL 4.3+ Windows/Linux) and `Compat-GL41` (OpenGL 4.1 macOS/low-end); live reload with `R` |

### Key Locked Decisions (`docs/phase-0-decisions.json`)

- `paperLightPropagation`: `API_SET_BLOCK_DATA`
- `worldDayCrossVersion`: `NATIVE_WORLDDAY` (provisional AFK safe default; live ViaVersion/Iris check in `PENDING_HUMAN_VISUAL_QA`)
- `irisCustomTextureMode`: `CUSTOM_TEXTURE_GLOBAL`
- `upstreamNormalHandedness`: `OPENGL_PLUS_Y` (per-set override `normalFlipOverrides: ["floor_tiling"]`)
- `thinColliderBlock`: `BARRIER`
- `poleColliderStrategy`: `NARROW_AABB_PUSHBACK`
- `noteBlockGuardVerified`: `true` (`NoteBlockCarrierGuard` keeps Overworld note blocks vanilla by default)

---

## Documentation

- **[Player Guide](docs/player-guide.md)** — Joining vanilla, optional Iris shaders (`Cinema-GL43` vs `Compat-GL41`), flashlight controls (`Right-Click` / `F` vs Iris `R`), entering, survival rules, and exiting.
- **[Operator Guide](docs/operator-guide.md)** — Prerequisites, first-boot datapack restart, `config.yml` resource-pack URLs/SHA-1s (`dist/RP-SHA1SUMS.json`), boot-only vs hot-reloadable config table, commands & permissions, `/time` guard warning, `dist/` artifacts, and troubleshooting.
- **[Carrier Fidelity Matrix](docs/carrier-fidelity.md)** — Complete mapping of all 74 registered blocks, 333 runtime states, 28 `note_block` allocations, and 101 custom item entries.
- **[Phase 0 Spike Report](docs/phase-0-spike-report.md)** — Headless Paper `1.21.11-133`, BetterModel `3.9.0`, Iris `1.10.8+mc1.21.11`, and normal-handedness verification results.
- **[Cross-Version & Resource-Pack QA Ledger](docs/cross-version-qa.md)** — Protocol routing, pack-decline UX, Overworld cleanliness checks, and unit test coverage.
- **[Visual QA Matrix](docs/visual-qa-matrix.md)** — Per-level live-client visual and shader checklist (`17 × 3 = 51` cells).

---

## Quick Build

### Prerequisites & Setup

- **Java `25` (`JDK 25`)** and **Node `24.x`** on `PATH`.
- **`glslangValidator`** (Khronos glslang): place at `.tools/glslangValidator.exe` on Windows (`tools/check-env.ps1` checks this exact path), or on `PATH` / `.tools/glslangValidator` on Linux/macOS.
- Clone the upstream reference repository into `upstream/` at the pinned commit:

  ```bash
  git clone https://github.com/SpacePotatoee/MinecraftFoundFootage.git upstream
  git -C upstream checkout 0c46c8301fc512c318ac93e23b669355b7d4b180
  ```

- Install the resource pack Node dependencies (`archiver`, `pngjs`):

  ```bash
  npm ci --prefix resourcepack
  ```

> [!NOTE]
> `tools/check-env.ps1` and `tools/check-env.sh` validate these prerequisites and report missing items, but do **not** install them or run `npm ci`.

Build all 9 release deliverables, run automated tests, validate GLSL shaders, verify checksums, and run the GPL-3.0 release audit in one command:

**Windows (PowerShell):**

```powershell
pwsh -NoProfile -File build.ps1
```

**Linux / macOS (Bash):**

```bash
./build.sh
```

Both scripts assemble release archives and checksums (`SHA256SUMS.txt` and `RP-SHA1SUMS.json`) into `dist/` and enforce size budgets (`< 5 MB` plugin jar, `<= 150 MB` each Core RP zip, `< 15 MB` each shader zip) plus full GPL-3.0 attribution. See [`docs/operator-guide.md`](docs/operator-guide.md) for deployment instructions.

---

## License & Attribution (GPL-3.0)

**TheBack** is free software licensed under the **GNU General Public License v3.0 (`GPL-3.0`)**. See the full license text in [`LICENSE`](LICENSE).

This project is a derivative server port of **SP-Backrooms Revamped** (*MinecraftFoundFootage*) by:

- **SpacePotato (`SpacePotatoee`)** — Original creator & lead author of *SP-Backrooms Revamped*
- **Herr Chaos** — Original upstream contributor
- **MetaOne** — Original upstream contributor

Upstream repository: <https://github.com/SpacePotatoee/MinecraftFoundFootage>

All derived plugin descriptors, datapack metadata, resource packs, BetterModel packs, and shader packs shipped in `dist/` retain GPL-3.0 licensing and upstream attribution to **SpacePotato (`SpacePotatoee`)**, **Herr Chaos**, and **MetaOne**.
