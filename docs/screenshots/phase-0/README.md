# Phase 0 Proof Screenshots (Pending Human GUI Capture)

> These 4 screenshots require a live GUI Minecraft `1.21.11` Fabric + Sodium + Iris client and were **not** fabricated during the headless AFK Phase 0 run. Capture each PNG directly into `docs/screenshots/phase-0/` using the exact filenames below.

| Filename | Spike | Status | What Must Be Visible |
|---|---|---|---|
| `spike1-worldday-iris.png` | Spike 1 | `PENDING_HUMAN_VISUAL_QA` | In `theback:level0` with Iris `enableDebugOptions=true`: debug HUD bar decoding all 23 `worldDay` bits for `1048581` (`0x100005`, bit 18 clear), `1310725` (`0x140005`, bit 18 set), and `8388607` (`0x7FFFFF`), plus `worldTime == 6000` (not drifted or reset to `0`). |
| `spike2-voxel-ssbo-pbr.png` | Spike 2 | `PENDING_HUMAN_VISUAL_QA` | In `theback:level0` running the Core-Profile GL 4.3 pack (`#version 430 core`): `voxelImg` (`r32ui`) writes, SSBO `emitterCount > 0` lighting around `minecraft:light`, seamless `8×8` atlas tiling with `textureGrad` (zero seam/mipmap fringe), and FPS readout (`>= 60 FPS` shell grass). |
| `spike2-overworld-clean.png` | Spike 2 | `PENDING_HUMAN_VISUAL_QA` | In `minecraft:overworld` with the same GL 4.3 shader pack active: zero Backrooms debug tint, zero voxel lighting artifacts, and clean vanilla rendering (`dimension.properties` routing confirmed). |
| `spike3-bettermodel-multipack.png` | Spike 3 | `PENDING_HUMAN_VISUAL_QA` | Native `1.21.11` client receiving stacked `[Core, BetterModel]` resource packs (`replace = false`, namespace `theback_models`): custom `note_block` textures and animated BetterModel entity rig rendered simultaneously with zero override conflict. |

## Capture Steps (Summary)

1. Start Paper `1.21.11-133` (Java `25.0.2`, SHA-256 pinned in `tools/exporter-deps.json`) with the datapack/plugin/BetterModel `3.9.0` (pre-seeding the 6 `betterModelPaperLibraries` from `repo1.maven.org/maven2`).
2. Launch Fabric `1.21.11` + Sodium `0.8.14+mc1.21.11` + Iris `1.10.8+mc1.21.11` with `enableDebugOptions=true` in `config/iris.properties`.
3. Capture `spike1-worldday-iris.png` after testing `/spike1 worldday 1048581`, `1310725`, and `8388607` (also verify `/time set 0` cancellation and `TimeSkipEvent` bypass cancellation).
4. Load the GL 4.3 proof pack in `theback:level0` → capture `spike2-voxel-ssbo-pbr.png` (also press `R` ×3, inspect `patched_shaders/` for `SodiumTransformer.replaceMCEntity`, and verify `Iris.getCurrentDimension()` fallback). Return to Overworld → capture `spike2-overworld-clean.png`. Switch to the GL 4.1 pack and press `R` to confirm zero Iris log errors.
5. Push stacked `[Core, BetterModel]` packs on `PlayerJoinEvent` → capture `spike3-bettermodel-multipack.png` (also verify live animated bone transforms on a `Husk` carrier and record FPS with 64 and 128 `ItemDisplay` decals in one chunk).
