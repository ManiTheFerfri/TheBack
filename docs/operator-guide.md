# TheBack — Operator Guide

This guide covers deploying, configuring, administering, and troubleshooting **TheBack** (`v0.1.0`) on a Paper `1.21.11` server.

---

## 1. Server Requirements

| Requirement | Version / Configuration | Required? |
|---|---|---|
| **Java** | **Java `25`** (tested on `25.0.2` LTS) | **Yes** |
| **Server** | **Paper `1.21.11` build `133`** (`STABLE`, commit `55000b1`) | **Yes** |
| **TheBack Plugin** | `dist/TheBack-plugin-0.1.0.jar` (`< 5 MB`, shaded Caffeine, no bundled `.png`/`.ogg` or `joml`) | **Yes** |
| **BetterModel** | **`3.9.0`** — requires `namespace: "theback_models"`, **`pack.use-obfuscation: false`**, **`pack.rotation-mode: LEGACY`**, `module.player-animation: true`, `module.player-armor: false`, `item: leather_horse_armor`, and `dist/TheBack-BetterModel-Sources.zip` extracted into `plugins/BetterModel/models/` (see exact `config.yml` snippet below) | Recommended (required for Walker & SkinWalker rigs) |
| **ViaVersion** | **`5.13.2+`** (enables `26.x` / protocol `775+` clients) | Optional (needed for multi-version) |
| **ViaBackwards** | **`v5.x`** (enables `1.21.1–1.21.8` / protocols `767–772`) | Optional (needed for older clients) |
| **Simple Voice Chat** | **`2.5.27`** (enables voice capture for SkinWalkers; plugin degrades gracefully when absent) | Optional |

> [!IMPORTANT]
> Before restarting after Boot 1, add all six Backrooms world generator mappings to **`bukkit.yml`** so Paper binds TheBack's custom chunk generators (`paper-plugin.yml` uses `load: STARTUP`; see [`docs/phase-0-decisions.json`](phase-0-decisions.json)):
>
> ```yaml
> worlds:
>   world_theback_level0:
>     generator: TheBack:level0
>   world_theback_level1:
>     generator: TheBack:level1
>   world_theback_level2:
>     generator: TheBack:level2
>   world_theback_poolrooms:
>     generator: TheBack:poolrooms
>   world_theback_infinite_field:
>     generator: TheBack:infinite_field
>   world_theback_level324:
>     generator: TheBack:level324
> ```
>
> Without these mappings, the six Backrooms dimensions remain on the datapack's `minecraft:flat` empty-layer generators. This example assumes the default `server.properties` `level-name=world` (Paper `1.21.11` prefixes custom datapack world names as `<level-name>_<namespace>_<path>`; if `level-name` is customized, update the `world_` prefix in each key accordingly and keep the explicit `TheBack:<id>` values). Only the default `level-name=world` layout has been end-to-end verified in headless smoke tests.

> [!IMPORTANT]
> **Mandatory `plugins/BetterModel/config.yml` settings when hosting `dist/TheBack-BetterModel-Pack.zip`:** BetterModel `3.9.0` defaults to `pack.use-obfuscation: true`, `pack.rotation-mode: AUTO`, `module.player-armor: true`, and `namespace: "bettermodel"`. Using `dist/TheBack-BetterModel-Pack.zip` with `use-obfuscation: true` causes the server to emit obfuscated `item_model` keys that do not exist in the unobfuscated hosted zip, breaking 100% of Walker and SkinWalker models (purple-and-black missing-model cubes). Set:
>
> ```yaml
> module:
>   model: true
>   player-animation: true
>   player-armor: false
> pack:
>   use-obfuscation: false
>   rotation-mode: LEGACY
> item: leather_horse_armor
> namespace: "theback_models"
> ```
>
> *(If you prefer to keep `pack.use-obfuscation: true`, you must host your own server-generated `BetterModel/build.zip` — with the SkinWalker `*_s.png` specular map injected — instead of `dist/TheBack-BetterModel-Pack.zip`, and compute `resource-pack.bettermodel-sha1` from that final custom zip rather than using the `bettermodel` hash in `dist/RP-SHA1SUMS.json`.)*

---

## 2. First-Boot Datapack Installation (Restart Once)

On **Boot 1**, `DatapackInstaller` automatically extracts the bundled **`theback-datapack`** (containing all 6 Backrooms dimensions and environment attributes, datapack format `[94, 1]`) into `<world>/datapacks/theback-datapack/` and writes a `.theback-sha256` verification marker.

1. Start the server once so `DatapackInstaller` installs `theback-datapack`.
2. **Stop and restart the server once** after the initial install so Paper loads all 6 custom Backrooms dimensions (`world_theback_level0`, `world_theback_level1`, `world_theback_level2`, `world_theback_poolrooms`, `world_theback_infinite_field`, `world_theback_level324`).
3. To verify the deployment automatically on startup, set `diagnostics.self-test-on-startup: true`, restart, and confirm `SELFTEST: PASS` in the console (or run `/spb selftest` manually). Set it back to `false` for normal operation.

Subsequent boots verify the SHA-256 marker and skip redundant writes unless the bundled datapack changes or files were altered.

---

## 3. Hosting Resource Packs & Configuring `config.yml`

> [!IMPORTANT]
> **First-boot prerequisite:** `config.yml` ships with `resource-pack.enabled: true` and `resource-pack.require-pack: true`, while every Core URL and SHA-1 defaults to `""`. A fresh server will boot normally but reject every joining player until you configure the joining tier's Core URL and 40-char lowercase SHA-1 (or explicitly set `resource-pack.enabled: false` / `require-pack: false` for testing) and run `/spb reload`.

Host the **5 client-facing resource-pack zips** from `dist/` over HTTPS (or HTTP) with direct-download URLs, then paste their URLs and **40-character lowercase SHA-1 hashes** from **`dist/RP-SHA1SUMS.json`** into `plugins/TheBack/config.yml` (if you instead host a custom server-generated `BetterModel/build.zip` with `*_s.png` injected, calculate `resource-pack.bettermodel-sha1` from that final custom zip, not `dist/RP-SHA1SUMS.json`):

| `dist/RP-SHA1SUMS.json` Key | `dist/` Archive | `config.yml` URL Key | `config.yml` SHA-1 Key | Routed Client Protocols |
|---|---|---|---|---|
| `v1_21_9_plus` | `TheBack-RP-v1_21_9_plus.zip` | `resource-pack.core-v1-21-9-plus-url` | `resource-pack.core-v1-21-9-plus-sha1` | `>= 773` (`1.21.9–1.21.11`, `26.x`) |
| `v1_21_4_to_8` | `TheBack-RP-v1_21_4_to_8.zip` | `resource-pack.core-v1-21-4-to-8-url` | `resource-pack.core-v1-21-4-to-8-sha1` | `769–772` (`1.21.4–1.21.8`) |
| `legacy` *(lowercase)* | `TheBack-RP-Legacy.zip` | `resource-pack.core-legacy-url` | `resource-pack.core-legacy-sha1` | `<= 768` (`1.21.1–1.21.3`) |
| `bettermodel` | `TheBack-BetterModel-Pack.zip` | `resource-pack.bettermodel-url` | `resource-pack.bettermodel-sha1` | `>= 769` (`1.21.4+`; never used as a fallback for `<= 768`) |
| `bettermodel_legacy` | `TheBack-BetterModel-Legacy.zip` | `resource-pack.bettermodel-legacy-url` | `resource-pack.bettermodel-legacy-sha1` | `<= 768` (`1.21.1–1.21.3`; both URL and SHA-1 are required) |

> [!NOTE]
> The intermediate build output `resourcepack/build/checksums.json` uses `"Legacy"` with a capital `L` for the legacy Core pack. The final release manifest **`dist/RP-SHA1SUMS.json`** normalizes that key to lowercase **`"legacy"`** and includes both `"bettermodel"` and `"bettermodel_legacy"`. `MultiPackDeliveryListener` also lowercases valid SHA-1 hashes automatically and rejects non-hex or wrong-length values. For legacy clients (`<= 768`), if either `bettermodel-legacy-url` or `bettermodel-legacy-sha1` is blank, the BetterModel overlay is omitted with a console warning rather than falling back to the incompatible `1.21.4+` pack — those clients receive Core only even with `require-pack: true`, and a successful Core load does not establish BetterModel delivery (`ResourcePackStatusListener` sees no failure from the omitted overlay).

Packs are pushed stacked (`replace: false`) using deterministic slot UUIDs so Core and BetterModel packs never overwrite one another.

---

## 4. Complete `config.yml` Reference (Boot-Only vs Hot-Reloadable)

`TheBackConfig.reload(...)` preserves all `world.*` keys and `diagnostics.self-test-on-startup` until restart and logs a restart-required warning if any changed. All other keys reload immediately when running `/spb reload`. Note that after changing `resource-pack.*` settings and running `/spb reload`, already-connected players keep their existing pack offer and join-time `require-pack` policy and must disconnect and rejoin for pack changes to take effect (since `MultiPackDeliveryListener` sends packs only on `PlayerJoinEvent`).

| Key | Default | Reload Mode | Purpose |
|---|---|---|---|
| `world.exit-spawn-radius` | `300` | **Boot-only** | Minimum distance (blocks from `(0, 0)`) inside Backrooms dimensions before level exits generate/trigger (`L0/L1/Poolrooms/InfGrass` exits, `L2 \|z\| >= R`, `L324` 3D distance from `(0, 65, 0) >= R / 3` using integer division; matches upstream `backrooms-exit-spawn-radius`) |
| `world.rng-mode` | `parallel-deterministic` | **Boot-only** | Worldgen RNG mode (`source-replay` is test-only and rejected on live servers) |
| `world.macro-cache-max-size` | `256` | **Boot-only** | Caffeine macro-cell cache entry limit |
| `world.macro-cache-expire-minutes` | `10` | **Boot-only** | Caffeine macro-cell cache TTL |
| `world.level324.fix-road-alignment` | `true` | **Boot-only** | `true` fixes upstream road/pole alignment (`floorMod(x,1000)<8`); `false` reproduces upstream bug |
| `world.level324.enable-level1-entrance` | `false` | **Boot-only** | `true` restores commented-out `stairwell324_1` entrance in Level 1 |
| `gameplay.stuck-in-the-backrooms` | `false` | **Hot-reloadable** | Prevents leaving Backrooms (also live-toggleable via `/spb gamerule stuck_in_the_backrooms <true\|false>`) |
| `resource-pack.enabled` | `true` | **Hot-reloadable** | Enables stacked pack delivery and status tracking |
| `resource-pack.require-pack` | `true` | **Hot-reloadable** | `true` requests a kick on missing/invalid Core pack or any pack failure status (`PlayerKickEvent` remains cancellable by other plugins, which overrides rejection and logs a `SEVERE` warning); `false` warns and keeps player connected |
| `resource-pack.core-v1-21-9-plus-url` / `-sha1` | `""` | **Hot-reloadable** | Core RP URL & 40-char hex SHA-1 for `1.21.9+` / `26.x` |
| `resource-pack.core-v1-21-4-to-8-url` / `-sha1` | `""` | **Hot-reloadable** | Core RP URL & 40-char hex SHA-1 for `1.21.4–1.21.8` |
| `resource-pack.core-legacy-url` / `-sha1` | `""` | **Hot-reloadable** | Core RP URL & 40-char hex SHA-1 for `<= 1.21.3` |
| `resource-pack.bettermodel-url` / `-sha1` | `""` | **Hot-reloadable** | BetterModel `1.21.4+` RP URL & 40-char hex SHA-1 |
| `resource-pack.bettermodel-legacy-url` / `-sha1` | `""` | **Hot-reloadable** | BetterModel legacy overlay RP URL & 40-char hex SHA-1 |
| `shader.world-day-cross-version` | `NATIVE_WORLDDAY` | **Hot-reloadable** | `NATIVE_WORLDDAY` or `FALLBACK_WORLDTIME_NON_SUNLIT`; **must match** the shader pack build mode |
| `transitions.party-mode` | `false` | **Hot-reloadable** | `false` = solo default; `true` = multi-player party transfer |
| `transitions.enable-level1-to-level324` | `false` | **Hot-reloadable** | Enables opt-in Level 1 → Level 324 route |
| `transitions.level324-green-wool-ramp` | `false` | **Hot-reloadable** | `false` = instant `y-64` (upstream server); `true` = glitch ramp `y-65` |
| `events.initial-delay-ticks` | `1800` | **Hot-reloadable** | Initial delay before the world event scheduler starts rolling events. `/spb reload` only **shortens** an untouched level's initial delay (before that level has ticked or run an event): increasing the value (for example, `1800` -> `3600`) leaves an untouched level's existing delay at `1800`, and already-active/ticked levels are unchanged — restart the server for an increased initial delay to take effect |
| `events.level0-permanent-blackout-latch` | `true` | **Hot-reloadable** | `true` = 1:1 upstream permanent Level 0 fluorescent blackout latch; `false` = 600t timed + lights on |
| `overworld.note-block-carrier-guard` | `true` | **Hot-reloadable** | Keeps Overworld note blocks on the vanilla model (`false` permits visual leaks) |
| `mechanics.stamina-backrooms-only` | `true` | **Hot-reloadable** | `true` restricts stamina to Backrooms dimensions; `false` applies globally |
| `mechanics.flashlight-swap-offhand-toggle` | `true` | **Hot-reloadable** | Allows `F` (Swap Offhand) to toggle flashlight when held in either hand |
| `mechanics.death-auto-respawn-ticks` | `80` | **Hot-reloadable** | Auto-respawn delay (`4.0s`, matching upstream `DeathScreenMixin`) |
| `mechanics.flicker-active-radius-chunks` | `6` | **Hot-reloadable** | Chunk radius around online players ticked by `FlickerEngine` |
| `entities.skinwalker.capture-without-svc` | `true` | **Hot-reloadable** | Random capture fallback when Simple Voice Chat is not installed |
| `entities.skinwalker.require-min-players` | `2` | **Hot-reloadable** | Minimum players required for natural SkinWalker behavior |
| `diagnostics.self-test-on-startup` | `false` | **Boot-only** | Preserved across `/spb reload` with a restart-required warning; only executes automatically during server startup (`ServerLoadEvent`). Run `/spb selftest` manually at runtime |

---

## 5. Commands & Permissions

All commands are registered programmatically via Paper's Brigadier `BasicCommand` API (`paper-plugin.yml` defines no static `commands:` or `permissions:` block). Admin access checks **`sender.isOp() || sender.hasPermission("theback.admin")`**.

| Command | Arguments / Subcommands | Permission | Notes |
|---|---|---|---|
| `/spb leave` | — | **All players** | Returns player to Overworld & restores stashed inventory unless blocked by `stuck_in_the_backrooms`, cutscenes, death/void, or SkinWalker capture |
| `/spb info` | — | `theback.admin` / OP | Shows plugin version, RNG mode, exit radius, `stuck_in_the_backrooms`, active light leases, and loaded world stats |
| `/spb reload` | — | `theback.admin` / OP | Hot-reloads non-`world.*` config keys and reports any restart-required warnings |
| `/spb selftest` | — | `theback.admin` / OP | Runs `PaperSelfTest` diagnostics on demand |
| `/spb reset` | `<level>` | `theback.admin` / OP | Checks level occupancy and prints disk folder name (live disk deletion is blocked while running) |
| `/spb gamerule` | `stuck_in_the_backrooms [true\|false]` | `theback.admin` / OP | Reads or updates the Backrooms exit lock (persisted across restarts) |
| `/spb summon` | `<walker\|smiler>` | `theback.admin` / OP | Summons a Walker or Smiler at the executor's location |
| `/level` | `<levelId>` | `theback.admin` / OP | Teleports to spawn of `level0`, `level1`, `level2`, `poolrooms`, `inf_grass`, `level324`, or `overworld` |
| `/backroomsevent` | `<flicker\|blackout\|intercom\|music\|ambience\|warp\|sunset>` | `theback.admin` / OP | Triggers a valid event in the current Backrooms dimension (supports `/execute in <dim> at <target> run /backroomsevent ...`) |
| `/skinwalker` | `<target>` | `theback.admin` / OP | Force-captures an online player with a SkinWalker |
| `/release` | `<target>` | `theback.admin` / OP | Releases a captured player from a SkinWalker |
| `/gimmmiemyinventoryback` | `<targets>` | `theback.admin` / OP | Exact upstream triple-`m` spelling; restores stashed inventories & drains pending overflow for **all** matched selector targets (`@a`, `@p`, `@s`, `@r`, name) |
| `/casttothebackrooms` | `<targets>` | `theback.admin` / OP | Triggers the Fall Cutscene for all matched target player(s) |

---

## 6. Critical Warning: `/time` Protection Guard

> [!CAUTION]
> **Do NOT disable, bypass, or override `WorldDayShaderChannel`'s `/time` command guard or `LevelManager`'s `TimeSkipEvent` guard in `theback:*` worlds.**

TheBack encodes per-player level ID, flashlight state, event flags, and overlay states into the client's **23-bit `worldDay` shader channel** via `ClientboundSetTimePacket` / `Player#setPlayerTime(day * 24000L + 6000L, false)` while keeping Backrooms server worlds anchored at `fullTime = 0` (`ADVANCE_TIME = false`). Allowing vanilla `/time` commands to mutate a `theback:*` world's time corrupts shader state for players (wrong level lighting, broken flashlight cone, stuck overlays, or broken Poolrooms sunset interpolation).

Use `/backroomsevent sunset` (inside `theback:poolrooms`) to trigger the Poolrooms sunset event safely.

---

## 7. Release Artifacts (`dist/`)

Running `build.ps1` / `build.sh` outputs **9 release archives** plus **2 checksum files** into `dist/`:

| # | File | Budget / Format | Purpose |
|---:|---|---|---|
| 1 | `TheBack-plugin-0.1.0.jar` | `< 5 MB`, no `.png`/`.ogg` | Paper plugin jar (install in `plugins/`) |
| 2 | `TheBack-RP-v1_21_9_plus.zip` | `<= 150 MB` | Hosted Core RP for `1.21.9–1.21.11` & `26.x` |
| 3 | `TheBack-RP-v1_21_4_to_8.zip` | `<= 150 MB` | Hosted Core RP for `1.21.4–1.21.8` |
| 4 | `TheBack-RP-Legacy.zip` | `<= 150 MB` | Hosted Core RP for `1.21.1–1.21.3` |
| 5 | `TheBack-BetterModel-Sources.zip` | `.bbmodel` source pack | Extract into `plugins/BetterModel/models/` (`namespace: "theback_models"`, `use-obfuscation: false`, `rotation-mode: LEGACY`) |
| 6 | `TheBack-BetterModel-Pack.zip` | `<= 150 MB`, `1.21.4+` / `26.x` | Hosted BetterModel RP (`use-obfuscation: false`, `rotation-mode: LEGACY`, `max_format: 120`, GPL-3.0 `pack.mcmeta` + SkinWalker `*_s.png`) |
| 7 | `TheBack-BetterModel-Legacy.zip` | `1.21.0–1.21.3` overlay | Hosted BetterModel legacy RP (always emitted for both native and generated branches) |
| 8 | `TheBack-Shaders-Cinema-GL43.zip` | `< 15 MB` | Optional Iris OpenGL 4.3+ shader pack (Windows/Linux) |
| 9 | `TheBack-Shaders-Compat-GL41.zip` | `< 15 MB` | Optional Iris OpenGL 4.1 shader pack (macOS/low-end) |
| 10 | `SHA256SUMS.txt` | SHA-256 manifest | Integrity checksums for all 9 archives in `dist/` |
| 11 | `RP-SHA1SUMS.json` | Lowercase SHA-1 JSON | Ready-to-paste hashes for `v1_21_9_plus`, `v1_21_4_to_8`, `legacy`, `bettermodel`, `bettermodel_legacy` |

---

## 8. Troubleshooting

### Resource-Pack Failures (`ResourcePackStatusListener`)

`ResourcePackStatusListener` tracks all 5 deterministic pack slots (`core-v1_21_9_plus`, `core-v1_21_4_to_8`, `core-legacy`, `bettermodel`, `bettermodel-legacy`). On any failure status:
- If `resource-pack.require-pack: true`, the player is cleanly kicked once with the failing slot and status.
- If `resource-pack.require-pack: false`, the player stays connected and receives a warning.
- The server console always logs `player`, `slot`, `packUuid`, `status`, `requirePack`, and a diagnostic `hint`:

| Status | Server Hint & Fix |
|---|---|
| `DECLINED` | Player clicked decline or has server resource packs disabled. Instruct them to edit the server entry, set **Server Resource Packs: Enabled**, and rejoin. |
| `FAILED_DOWNLOAD` | Check direct HTTPS/HTTP URL reachability, TLS certificate validity, and that the `config.yml` SHA-1 matches `dist/RP-SHA1SUMS.json` (40 hex chars). |
| `INVALID_URL` | Ensure every non-empty `*-url` key in `config.yml` is a valid absolute `http://` or `https://` URL with no trailing spaces. |
| `FAILED_RELOAD` | Client could not parse the zip archive. Verify archive integrity against `dist/SHA256SUMS.txt`, JSON syntax, and re-upload cleanly. |
| `DISCARDED` | Client rejected the pack (`pack_format` mismatch or invalid archive). Verify ViaVersion/ViaBackwards routing and confirm the URL points to the right versioned zip. |

*(Packs from unrelated plugins or `server.properties` with unknown UUIDs are ignored automatically.)*

### Other Common Issues

- **Backrooms dimensions show `NOT LOADED` in `/spb info`:** Restart once after Boot 1 so Paper loads the newly installed `theback-datapack`, and verify `bukkit.yml` generator mappings.
- **Walkers / SkinWalkers invisible or purple-and-black cubes:** Confirm BetterModel `3.9.0` is installed with `namespace: "theback_models"`, `pack.use-obfuscation: false`, `pack.rotation-mode: LEGACY`, `module.player-animation: true`, `module.player-armor: false`, and `item: leather_horse_armor`, that `TheBack-BetterModel-Sources.zip` is extracted under `plugins/BetterModel/models/`, and that `bettermodel-url` / `bettermodel-sha1` (and both legacy equivalents for `<= 768` clients) are configured. If you keep `use-obfuscation: true`, host your own server-generated `BetterModel/build.zip` (with `*_s.png` injected) instead of `dist/TheBack-BetterModel-Pack.zip`, and calculate `bettermodel-sha1` from that final custom zip rather than using the `bettermodel` hash in `dist/RP-SHA1SUMS.json`.
- **Overworld note blocks look like Backrooms blocks:** Ensure `overworld.note-block-carrier-guard: true` (default) and run `/spb reload`.
- **Shader state looks wrong across Minecraft versions:** Confirm `shader.world-day-cross-version` in `config.yml` matches the shader pack build's `worldDayCrossVersion` mode (`NATIVE_WORLDDAY` or `FALLBACK_WORLDTIME_NON_SUNLIT`).
- **Stuck player inventory recovery:** Run `/gimmmiemyinventoryback <player>` (exact triple-`m` spelling) to restore stashed inventory and drain any pending overflow.
