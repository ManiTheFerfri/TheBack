# Phase 3 — Shader Channel, Durable Session Store, Fall Cutscene, Flashlight & Indexed Flicker

> **For agentic workers:** Load `docs/plans/PLAN.md`, `docs/phase-0-decisions.json`, and THIS file only. Every system in Phase 3 must be server-authoritative, crash-safe, and free of `worldTime` sun-spin bugs.

**Goal:** Implement the 23-bit `worldDay` server → Iris signaling channel + Adventure stacked multi-pack join pusher, crash/dupe-safe binary `SessionStore` + `/gimmmiemyinventoryback`, exact 4-phase Level 0 Fall Cutscene (`R_y(cameraRotZ)*R_x(pitch)*R_y(yaw+180°)` matrix decomposition + Iris UV roll) + `/casttothebackrooms`, NaN-free 3D DDA `FlashlightManager`, and chunk-section indexed `FlickerEngine` with exact upstream per-fixture blackout semantics.

**Architecture:** One `PlayerShaderState` record per online player drives `WorldDayShaderChannel` (encoding all 23 bits into `player.setPlayerTime(day * 24000L + timeOfDay, false)` with `/time` protection and a 20-tick heartbeat). `SessionStore`, `CutsceneManager`, `FlashlightManager`, and `FlickerEngine` are clean, focused services wired in `TheBackPlugin`.

**Tech Stack:** Java 25, Paper API, Adventure `ResourcePackRequest`, ViaVersion API (soft-depend), JUnit 5.

**Spec:** [`project.md`](../../project.md) §4.2, §7.3, §8.4, §10.1, §10.2, §10.3, §11.2, §12, §14 (Phase 3).

---

### Task 3.1: `WorldDayShaderChannel` (23-Bit Encoder + `/time` Guard) & Stacked Multi-Pack Delivery

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/shader/PlayerShaderState.java` (mutable per-player state keeping **three independent fields** for bits `0..7` so effects never clobber one another: `warpAngle [0..0.03141592]`, `staticProgress [0..1.0]`, `cutsceneRollDeg [-180..+180]`, plus `glitchTimer [0..4.0]`, `overlayState [0..7]`, `lightState [0..3]`, `flashlightOn`, `isCutscene`, `levelId [0..6]`, `poolroomsTimeOfDay [0..1)`)
- Create: `theback-plugin/src/main/java/com/theback/shader/WorldDayCodec.java` (pure static `int encodeWorldDay(PlayerShaderState)`, `DecodedWorldDay decodeWorldDay(int)`, `int encodeFallbackWorldTime(PlayerShaderState)` + `DecodedWorldDay decodeFallbackWorldTime(int)` for `FALLBACK_WORLDTIME_NON_SUNLIT`, `long toPlayerTimeTicks(int worldDay, int timeOfDay)`)
- Create: `theback-plugin/src/main/java/com/theback/shader/WorldDayShaderChannel.java` (applies `player.setPlayerTime(...)`, 20-tick self-healing heartbeat, cancels `org.bukkit.event.world.TimeSkipEvent` for any `theback:*` world while honoring `LevelManager`'s re-entrant `resettingWorldTime` self-exemption set so `LevelManager`'s own `world.setFullTime(0)` reset is never cancelled, alongside intercepting & cancelling `/time` commands targeting any `theback:*` world via `PlayerCommandPreprocessEvent` + `ServerCommandEvent` — matching `PLAN.md` §A and `project.md:553` — and honors `worldDayCrossVersion` from `docs/phase-0-decisions.json`)
- Create: `theback-plugin/src/main/java/com/theback/compat/MultiPackDeliveryListener.java` (soft-depends ViaVersion `Via.getAPI().getPlayerVersion(uuid)`, pushes `[CorePack, BetterModelPack]` with `replace(false)` and distinct fixed UUIDs + lowercase SHA-1s on `PlayerJoinEvent`)
- Test: `theback-plugin/src/test/java/com/theback/shader/WorldDayCodecTest.java`

**Interfaces:**
- Consumes: `TheBackConfig`, `BackroomsLevelId`, `docs/phase-0-decisions.json`.
- Produces: `WorldDayShaderChannel.update(Player, Consumer<PlayerShaderState>)` and `WorldDayShaderChannel.forceSync(Player)` used by Tasks 3.3–3.5 and Phases 4–5!

**Upstream References:** `project.md` §4.2, §11.2, `PLAN.md` §Shared Contracts (A).

- [ ] **Step 1: Write failing test `WorldDayCodecTest.java`**

```java
package com.theback.shader;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorldDayCodecTest {
    @Test
    void roundTripsAllSevenFieldsIndependently() {
        var s = new PlayerShaderState().warpAngle(0.01570796f).glitchTimer(0.75f)
            .overlayState(5).lightState(3).flashlightOn(true).isCutscene(false).levelId(6);
        int day = WorldDayCodec.encodeWorldDay(s);
        assertTrue(day >= 0 && day <= 8_388_607);
        var d = WorldDayCodec.decodeWorldDay(day);
        assertEquals(0.01570796f, d.warpAngle(), 0.0002f);
        assertEquals(0.75f, d.glitchTimer(), 0.05f);
        assertEquals(5, d.overlayState());
        assertEquals(3, d.lightState());
        assertTrue(d.flashlightOn());
        assertFalse(d.isCutscene());
        assertEquals(6, d.levelId());
    }

    @Test
    void arbitratesBits0To7AcrossCutsceneRollStaticProgressAndWarpWithoutClobber() {
        var s = new PlayerShaderState().levelId(3).warpAngle(0.02f).overlayState(6).staticProgress(0.5f);
        var duringRespawn = WorldDayCodec.decodeWorldDay(WorldDayCodec.encodeWorldDay(s));
        assertEquals(0.5f, duringRespawn.staticProgress(), 0.01f);
        assertEquals(0.0f, duringRespawn.warpAngle(), 1e-6f);
        // Clearing overlayState/staticProgress immediately resumes preserved warpAngle!
        s.overlayState(0).staticProgress(0f);
        var afterRespawn = WorldDayCodec.decodeWorldDay(WorldDayCodec.encodeWorldDay(s));
        assertEquals(0.02f, afterRespawn.warpAngle(), 0.0002f);
        // Cutscene roll round-trips cleanly in [-180, +180]
        var cs = new PlayerShaderState().levelId(1).isCutscene(true).cutsceneRollDeg(83.0f);
        assertEquals(83.0f, WorldDayCodec.decodeWorldDay(WorldDayCodec.encodeWorldDay(cs)).cutsceneRollDeg(), 1.5f);
    }

    @Test
    void roundTripsSymmetricFallbackWorldTimeAcrossAllSixLevelsIncludingL2Overlap() {
        // Level 2 simultaneous warpAngle + exit glitch overlap (independent!)
        var l2 = new PlayerShaderState().levelId(3).flashlightOn(true).warpAngle(0.02f).glitchTimer(0.6f);
        int wtL2 = WorldDayCodec.encodeFallbackWorldTime(l2);
        assertTrue(wtL2 >= 0 && wtL2 < 24000 && (wtL2 & 7) == 3);
        var decL2 = WorldDayCodec.decodeFallbackWorldTime(wtL2);
        assertEquals(3, decL2.levelId());
        assertTrue(decL2.flashlightOn());
        assertEquals(0.02f, decL2.warpAngle(), 0.0012f);
        assertEquals(0.6f, decL2.glitchTimer(), 0.11f);

        // Sunlit levels preserve levelId (4=Poolrooms, 5=InfField) AND a valid solar time, and
        // additionally round-trip flashlightOn / full-screen overlayState: PAYLOAD mode is entered
        // only for full-screen overlays (1,2,3,4,5,7) that hide the sky, so the sun is never disturbed.
        // overlayState == 6 (player-model-only respawn static) stays in NORMAL solar mode on sunlit
        // levels and is intentionally not carried in fallback mode (the sky is visible).
        int wtPool = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(4).poolroomsTimeOfDay(0.25f));
        assertEquals(4, wtPool & 7);
        assertEquals(12004, wtPool); // k = round((12000-4)/32) = 375 -> 32*375 + 4 = 12004 (4-tick delta)
        assertEquals(4, WorldDayCodec.decodeFallbackWorldTime(wtPool).levelId());
        assertEquals(0, WorldDayCodec.decodeFallbackWorldTime(wtPool).overlayState());
        int wtInf = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(5));
        assertEquals(5, wtInf & 7);
        assertEquals(5989, wtInf); // k = round((6000-5)/32) = 187 -> 32*187 + 5 = 5989 (11-tick noon delta)
        assertEquals(5, WorldDayCodec.decodeFallbackWorldTime(wtInf).levelId());
        // Circular wrap at the day boundary: solar = 23999 wraps to k = 0 (worldTime = 4, 5-tick
        // circular delta) instead of clamping to k = 749 (27-tick delta).
        int wtWrap = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(4).poolroomsTimeOfDay(0.7499583f));
        assertEquals(4, wtWrap & 7);
        assertEquals(4, wtWrap); // k = floorMod(round((23999-4)/32), 750) = floorMod(750, 750) = 0 -> 32*0 + 4 = 4
        assertEquals(4, WorldDayCodec.decodeFallbackWorldTime(wtWrap).levelId());

        // flashlightOn round-trips on BOTH sunlit levels without leaving NORMAL (solar) mode
        var poolFl = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(4).poolroomsTimeOfDay(0.25f).flashlightOn(true));
        assertEquals(4, poolFl & 7);
        assertTrue(WorldDayCodec.decodeFallbackWorldTime(poolFl).flashlightOn());
        var infFl = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(5).flashlightOn(true));
        assertEquals(5, infFl & 7);
        assertTrue(WorldDayCodec.decodeFallbackWorldTime(infFl).flashlightOn());

        // full-screen overlayState round-trips on BOTH sunlit levels (PAYLOAD mode)
        var poolOv = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(4).overlayState(2));
        assertEquals(4, poolOv & 7);
        assertEquals(2, WorldDayCodec.decodeFallbackWorldTime(poolOv).overlayState());
        var infOv7 = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(5).overlayState(7));
        assertEquals(7, WorldDayCodec.decodeFallbackWorldTime(infOv7).overlayState());

        // overlayState == 6 (player-model-only respawn static) MUST NOT disturb the sun on sunlit
        // levels: it stays in NORMAL solar mode and decodes as overlayState 0 / staticProgress 0.
        var poolSt = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(4).poolroomsTimeOfDay(0.25f).overlayState(6).staticProgress(0.5f));
        assertEquals(12004, poolSt); // identical to the NORMAL solar value for Poolrooms sunset
        assertEquals(4, poolSt & 7);
        var decPoolSt = WorldDayCodec.decodeFallbackWorldTime(poolSt);
        assertEquals(0, decPoolSt.overlayState());
        assertEquals(0.0f, decPoolSt.staticProgress(), 0.0001f);
        var infSt = WorldDayCodec.encodeFallbackWorldTime(new PlayerShaderState().levelId(5).overlayState(6).staticProgress(1.0f));
        assertEquals(5989, infSt); // identical to the NORMAL solar value for Infinite Field noon
        assertEquals(5, infSt & 7);
        var decInfSt = WorldDayCodec.decodeFallbackWorldTime(infSt);
        assertEquals(0, decInfSt.overlayState());
        assertEquals(0.0f, decInfSt.staticProgress(), 0.0001f);

        // Exhaustive budget check: every sunlit worldTime stays in [0..23999] with the right low bits,
        // and NORMAL-mode values (overlayState == 0 or 6) always decode back to overlayState == 0.
        for (int i = 0; i <= 300; i++) {
            var st = new PlayerShaderState().levelId(4).overlayState(i % 7).staticProgress(i / 300f);
            int wt = WorldDayCodec.encodeFallbackWorldTime(st);
            assertTrue(wt >= 0 && wt < 24000 && (wt & 7) == 4, "sunlit worldTime out of range: " + wt);
            var d = WorldDayCodec.decodeFallbackWorldTime(wt);
            assertEquals(4, d.levelId());
            if (i % 7 == 0 || i % 7 == 6) assertEquals(0, d.overlayState());
        }

        // L0 cutscene roll + L2 respawn staticProgress
        var cs = new PlayerShaderState().levelId(1).isCutscene(true).cutsceneRollDeg(83.0f);
        var decCs = WorldDayCodec.decodeFallbackWorldTime(WorldDayCodec.encodeFallbackWorldTime(cs));
        assertTrue(decCs.isCutscene());
        assertEquals(83.0f, decCs.cutsceneRollDeg(), 17.0f);

        var st = new PlayerShaderState().levelId(3).overlayState(6).staticProgress(0.5f);
        var decSt = WorldDayCodec.decodeFallbackWorldTime(WorldDayCodec.encodeFallbackWorldTime(st));
        assertEquals(6, decSt.overlayState());
        assertEquals(0.5f, decSt.staticProgress(), 0.01f);
    }

    @Test
    void encodesL324GreenWoolHighGlitchUpToFour() {
        var s = new PlayerShaderState().glitchTimer(3.0f).levelId(6);
        int day = WorldDayCodec.encodeWorldDay(s);
        var d = WorldDayCodec.decodeWorldDay(day);
        assertEquals(3.0f, d.glitchTimer(), 0.25f);
        assertEquals(6, d.levelId());
    }

    @Test
    void playerTimePreservesWorldTimeSeparatelyFromWorldDay() {
        var s = new PlayerShaderState().overlayState(2).lightState(1).flashlightOn(true).levelId(1);
        int day = WorldDayCodec.encodeWorldDay(s);
        long ticks = WorldDayCodec.toPlayerTimeTicks(day, 6000);
        assertEquals(day, (int) (ticks / 24000L));
        assertEquals(6000, (int) (ticks % 24000L));
    }
}
```

- [ ] **Step 2: Implement `WorldDayCodec`, `PlayerShaderState`, `WorldDayShaderChannel`, and `MultiPackDeliveryListener`**

Exact encoding inside `WorldDayCodec.encodeWorldDay(PlayerShaderState s)` (strict bits `0..7` priority arbitration — zero clobber between cutscene roll, respawn static, and L2 warp!):
```java
int b07;
if (s.isCutscene()) {
    b07 = Math.clamp(Math.round(((s.cutsceneRollDeg() + 180.0f) / 360.0f) * 255.0f), 0, 255);
} else if (s.overlayState() == 6) {
    b07 = Math.clamp(Math.round(Math.clamp(s.staticProgress(), 0f, 1f) * 255.0f), 0, 255);
} else {
    b07 = Math.clamp(Math.round((Math.clamp(s.warpAngle(), 0f, 0.03141592f) / 0.03141592f) * 255.0f), 0, 255);
}
int glitchQ = (s.glitchTimer() <= 1.0f)
    ? Math.clamp(Math.round(Math.max(0f, s.glitchTimer()) * 24.0f), 0, 24)
    : 24 + Math.clamp(Math.round(((Math.min(4.0f, s.glitchTimer()) - 1.0f) / 3.0f) * 7.0f), 1, 7);
return (b07 & 0xFF)
    | ((glitchQ & 0x1F) << 8)
    | ((s.overlayState() & 0x07) << 13)
    | ((s.lightState() & 0x03) << 16)
    | ((s.flashlightOn() ? 1 : 0) << 18)
    | ((s.isCutscene() ? 1 : 0) << 19)
    | ((s.levelId() & 0x07) << 20);
```
Symmetric fallback encoder `WorldDayCodec.encodeFallbackWorldTime(PlayerShaderState s)` (used across ALL 6 Backrooms levels when `worldDayCrossVersion == "FALLBACK_WORLDTIME_NON_SUNLIT"`, producing `worldTime ∈ [0..23981] < 24000` with `(worldTime & 7) == s.levelId()` so every level `1..6` is uniquely identified!):
```java
int lvl = s.levelId() & 0x07;
if (lvl == 4 || lvl == 5) {
    // Sunlit levels: `worldTime` is BOTH the level id AND the sky's sun input (Phase 6D computes
    // `sunsetTimer = fract(worldTime/24000 - 0.25)` straight from it), so payload bits may only
    // live where they can never show a wrong sun. Let `x = worldTime >> 3 ∈ [0..2999]`;
    // `x & 2` is the mode marker:
    //   x & 2 == 0 -> NORMAL  : x = (k << 2) | flashlightOn, k ∈ [0..749]
    //                          worldTime = 32k + 8*flashlightOn + lvl -> a VALID solar time
    //                          (circular delta <= 16 ticks / 0.24 deg, incl. the 23999->0 wrap) carrying levelId + flashlightOn
    //   x & 2 == 2 -> PAYLOAD : x = (oIdx << 2) | 2, oIdx ∈ [0..5] for overlayState 1,2,3,4,5,7
    //                          a full-screen overlay hides the sky, so solar time may be replaced
    //   overlayState == 6 (player-model-only respawn static) stays in NORMAL mode: the sky is
    //   visible, so worldTime MUST remain a valid solar time; staticProgress is not carried in
    //   fallback mode on sunlit levels (native-worldDay-only effect there).
    int solar = (lvl == 4)
        ? Math.floorMod(Math.round(s.poolroomsTimeOfDay() * 24000f) + 6000, 24000)
        : 6000; // Infinite Field: fixed Noon
    int x;
    if ((s.overlayState() & 0x07) == 0 || (s.overlayState() & 0x07) == 6) {
        int fl = s.flashlightOn() ? 1 : 0;
        int k = Math.floorMod(Math.round((solar - 8 * fl - lvl) / 32.0f), 750); // 32*750 = 24000 -> circular wrap
        x = (k << 2) | fl;                           // x & 2 == 0; circular delta <= 16 ticks
    } else {
        int oIdx = switch (s.overlayState() & 0x07) { // 1,2,3,4,5,7 -> 0..5
            case 1 -> 0; case 2 -> 1; case 3 -> 2;
            case 4 -> 3; case 5 -> 4; default -> 5;
        };
        x = (oIdx << 2) | 2;                         // x & 2 == 2
    }
    return (x << 3) | lvl;                           // x <= 2997 -> worldTime <= 23981 < 24000
}
if (lvl == 3) { // Level 2: dedicated layout carrying BOTH warpAngle & glitchTimer independently!
    int l2ov = switch (s.overlayState()) { case 1 -> 1; case 2 -> 2; case 6 -> 3; default -> 0; };
    int v;
    if (l2ov == 3) {
        v = Math.clamp(Math.round(Math.clamp(s.staticProgress(), 0f, 1f) * 255.0f), 0, 255);
    } else {
        int warpQ5  = Math.clamp(Math.round((Math.clamp(s.warpAngle(), 0f, 0.03141592f) / 0.03141592f) * 31.0f), 0, 31);
        int glitchQ = Math.clamp(Math.round(Math.clamp(s.glitchTimer(), 0f, 1f) * 10.0f), 0, 10);
        v = (glitchQ << 5) | warpQ5; // 0..351 <= 374
    }
    int payload = (s.flashlightOn() ? 1 : 0) | (l2ov << 1) | (v << 3); // max 2813 <= 2999 (l2ov==3 caps v<=255)
    return (payload << 3) | 3; // max 22507 < 24000
}
// Non-sunlit levels L0 (1), L1 (2), L324 (6): 10-bit base + aux in [0..22]
int packed10 = lvl
    | ((s.lightState() & 0x03) << 3)
    | ((s.flashlightOn() ? 1 : 0) << 5)
    | ((s.isCutscene() ? 1 : 0) << 6)
    | ((s.overlayState() & 0x07) << 7);
int aux;
if (s.isCutscene()) {
    aux = Math.clamp(Math.round(((s.cutsceneRollDeg() + 180.0f) / 360.0f) * 22.0f), 0, 22);
} else if (s.overlayState() == 6) {
    aux = Math.clamp(Math.round(Math.clamp(s.staticProgress(), 0f, 1f) * 22.0f), 0, 22);
} else if (s.glitchTimer() <= 1.0f) {
    aux = Math.clamp(Math.round(Math.max(0f, s.glitchTimer()) * 15.0f), 0, 15);
} else {
    aux = 15 + Math.clamp(Math.round(((Math.min(4.0f, s.glitchTimer()) - 1.0f) / 3.0f) * 7.0f), 1, 7);
}
return (aux << 10) | packed10; // max = (22 << 10) | 1023 = 23551 < 24000
```
In `WorldDayShaderChannel`:
- Overworld (`levelId == 0`): call `player.resetPlayerTime()` so vanilla Overworld daylight works 100% normally!
- Any `theback:*` world (`levelId ∈ 1..6`):
  - **`timeOfDay`** = `(levelId == 4) ? Math.floorMod(Math.round(poolroomsTimeOfDay * 24000f) + 6000, 24000) : 6000;` (the `+6000` offset maps Poolrooms Noon `0.0` → MC Noon `6000`, Sunset `0.25` → `12000`, Midnight `0.50` → `18000`, Sunrise `0.75` → `0`, aligning Iris `shadowModelView` with `PoolroomsDayCycle`!).
  - If `worldDayCrossVersion == "NATIVE_WORLDDAY"`: `player.setPlayerTime(WorldDayCodec.toPlayerTimeTicks(encodedDay, timeOfDay), false);` — with `relative=false` Paper sends `dayTime - dayTime % 24000 + timeOffset` (`ServerPlayer#getPlayerTime`), so `LevelManager` must `world.setFullTime(0)` right after disabling `GameRules.ADVANCE_TIME` and `apply` must assert `world.getFullTime() < 24000` (or subtract the base) so the client sees exactly `encodedDay * 24000 + timeOfDay`.
  - If `worldDayCrossVersion == "FALLBACK_WORLDTIME_NON_SUNLIT"`: send `WorldDayCodec.toPlayerTimeTicks(encodedDay, WorldDayCodec.encodeFallbackWorldTime(state))` for ALL 6 Backrooms levels (`1..6`) — native clients with intact `worldDay != 0` read full 23-bit `worldDay`, while any Via-stripped client receiving `worldDay == 0` decodes the symmetric `worldTime` fallback in Phase 6A's `worldday_decode.glsl` (including sunlit Poolrooms `4` and Infinite Field `5` with solar time intact and full-screen overlays `1,2,3,4,5,7` round-tripping, and independent L2 `warpAngle` + `glitchTimer`; on sunlit levels the player-model-only respawn static `overlayState == 6` is intentionally native-`worldDay`-only so the visible sky/sun is never disturbed)!
- In `MultiPackDeliveryListener`: map protocol version (`>= 773` `1.21.9+` → `v1_21_9_plus`, `769..772` `1.21.4..1.21.8` → `v1_21_4_to_8`, `<= 768` `1.21.0..1.21.3` → `Legacy` + BetterModel legacy pack if configured) and send via `player.sendResourcePacks(ResourcePackRequest.resourcePackRequest().packs(list).replace(false).required(config.requirePack()).build())`.

- [ ] **Step 3: Run `WorldDayCodecTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.shader.WorldDayCodecTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/shader/ theback-plugin/src/main/java/com/theback/compat/MultiPackDeliveryListener.java theback-plugin/src/test/java/com/theback/shader/
git commit --no-verify -m "feat: implement 23-bit worldDay shader channel with symmetric worldTime fallback, /time guard, and multi-pack push"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.shader.WorldDayCodecTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `worldDay` never exceeds 23 bits (`<= 8,388,607`).
- [ ] Overworld players call `resetPlayerTime()` (never trapped on fake time in Overworld!).
- [ ] `/time` commands AND `org.bukkit.event.world.TimeSkipEvent` (honoring `LevelManager`'s re-entrant `resettingWorldTime` self-exemption set) in any `theback:*` world are blocked AND a 20-tick heartbeat re-asserts `setPlayerTime`.
- [ ] `MultiPackDeliveryListener` uses `replace(false)` with distinct fixed UUIDs per pack.

---

### Task 3.2: Crash & Dupe-Safe Binary `SessionStore` + `/gimmmiemyinventoryback`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/session/SessionState.java` (`enum { ENTERING_FALL, ACTIVE, RESTORING, ESCAPED }`)
- Create: `theback-plugin/src/main/java/com/theback/session/InventorySnapshot.java` (`byte[]` binary serialization via Paper `ItemStack.serializeAsBytes()` / `deserializeBytes()` for `main[36]`, `armor[4]`, `offhand[1]`, `List<byte[]> overflow` [optional extra serialized `ItemStack`s captured purely read-only from non-empty `player.getItemOnCursor()` and ALL transient open-menu input slots via `transientMenuInputSlots(InventoryType)` (`CRAFTING` `1..4`, `WORKBENCH` `1..9`, `ANVIL` `0..1`, `ENCHANTING` `0..1`, `GRINDSTONE` `0..1`, `SMITHING` `0..2`, `STONECUTTER` `0`, `LOOM` `0..2`, `CARTOGRAPHY` `0..1`, `BEACON` `0`, `MERCHANT` `0..1` — **excluding all result/output slots** and leaving persistent block containers like chests/furnaces untouched!) — restored via `player.getInventory().addItem(...)`, with any still-unplaceable remainder persisted atomically into player PDC `theback:pending_overflow` (`PersistentDataType.BYTE_ARRAY`, same `ItemStack.serializeAsBytes()` encoding) — NEVER dropped on the ground!], `level`, `exp`, `health`, `foodLevel`, `saturation` — do NOT separately serialize `extraContents`, because in Bukkit `PlayerInventory`, `getExtraContents()` IS `[offhand]`!)
- Create: `theback-plugin/src/main/java/com/theback/session/PlayerSession.java` (`record PlayerSession(UUID playerId, UUID sessionId, SessionState state, InventorySnapshot snapshot, EscapeTarget escapeTarget)` where `EscapeTarget` stores the main Overworld world name (`minecraft:overworld`) + `(x, y, z, yaw, pitch)` once transitioning to `RESTORING`!)
- Create: `theback-plugin/src/main/java/com/theback/session/PlayerDataDurabilityVerifier.java` (reads `<mainWorld>/playerdata/<uuid>.dat` via Phase 2's `NbtReader`; exposes `boolean isRestoredDurablyOnDisk(UUID playerId, UUID sessionId)` confirming BOTH `BukkitValues["theback:restored_session_id"] == sessionId` AND `Dimension == minecraft:overworld`, `boolean isOverflowDrainDurableOnDisk(UUID playerId, byte[] expectedPendingOverflowOrNull)` confirming `BukkitValues["theback:pending_overflow"]` on disk matches the exact post-drain bytes (or is absent when `expectedPendingOverflowOrNull == null`) AND `Dimension == minecraft:overworld`, AND `boolean isClearedBackroomsStateDurable(UUID playerId)` confirming `Dimension == theback:level0` AND empty `Inventory` (main 0–35) **and** empty `equipment` (`head`/`chest`/`legs`/`feet`/`offhand` — in 1.21.11 armor/offhand live in the entity `equipment` compound, not `Inventory`; assert on a real server that a stripped player's `.dat` has no `equipment` entries and record the observed schema in `docs/phase-0-decisions.json`) — because Paper's `player.saveData()` returns `void` and silently swallows write errors or disabled player-data saving! Entity/player PDC is serialized under the `BukkitValues` compound (`CraftEntity#storeBukkitValues`), not `PublicBukkitValues` (block entities/items only); the value is a plain `StringTag` at `BukkitValues."theback:restored_session_id"`.)
- Create: `theback-plugin/src/main/java/com/theback/session/SessionStore.java` (atomic file save `sessions/<uuid>.bin.tmp` with `FileChannel.force(true)` → `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`, in-memory map hydrated on boot)
- Create: `theback-plugin/src/main/java/com/theback/command/GimmeMyInventoryBackCommand.java` (fixes upstream's early-`return` bug so ALL targets in the selector are processed, routes every target with a stashed session through `SessionStore`'s durable `RESTORING` / `completeRestoreIfDurable(...)` path — teleporting the target to `minecraft:overworld` first if still inside a `theback:*` world, verifying on-disk `.dat` durability before deleting `sessions/<uuid>.bin`, and engaging Restore Quarantine until confirmed so it NEVER leaks Overworld items into Backrooms or duplicates them on a later escape — and once `.bin` is deleted and Restore Quarantine is inactive [or when no stashed session exists], invokes the verified overflow-drain helper to move `theback:pending_overflow` strictly into free `PlayerInventory` slots via `addItem(...)`, keeping the player quarantined until `isOverflowDrainDurableOnDisk(...)` confirms the updated `theback:pending_overflow` [or key removal] in `<uuid>.dat`, or messaging the player to free inventory slots and run `/gimmmiemyinventoryback` if still full — NEVER dropping items to the ground!)
- Test: `theback-plugin/src/test/java/com/theback/session/SessionStoreTest.java`

**Interfaces:**
- Consumes: Plugin data folder (`plugins/TheBack/sessions/`), `NbtReader` (Phase 2).
- Produces:
  - `boolean stashIfAbsent(UUID, InventorySnapshot, SessionState)` (idempotent — generates unique `sessionId`, NEVER overwrites an existing Overworld backup if player re-enters or restarts!)
  - `Optional<PlayerSession> get(UUID)`
  - `void markState(UUID, SessionState)`
  - `Optional<PlayerSession> beginRestore(UUID, EscapeTarget overworldDest)` (atomically transitions `ACTIVE`/`ENTERING_FALL` → `RESTORING` + persists `overworldDest` on disk while **retaining** `sessions/<uuid>.bin` and blocking concurrent restore attempts in-memory!)
  - `boolean completeRestoreIfDurable(UUID playerId, UUID sessionId, PlayerDataDurabilityVerifier verifier)` (deletes `sessions/<uuid>.bin` **IF AND ONLY IF** `verifier.isRestoredDurablyOnDisk(playerId, sessionId)` returns `true`! If `Files.deleteIfExists(binPath)` throws `IOException`, log severe, return `false`, and keep quarantine active until a retry deletes it cleanly!)

**Upstream References:** `PlayerComponent.java:365-390` (upstream armor/offhand overwrite bug), `GimmeMyInventoryBack.java:28-36`, `project.md` §7.3, §12.

- [ ] **Step 1: Write failing test `SessionStoreTest.java`**

Assert (using temp dir, pure binary payloads without needing full CraftBukkit server):
1. Round-trip preserves `sessionId`, `escapeTarget`, `main`, `armor`, `offhand`, AND `overflow` separately (explicit regression test for upstream's armor-overwrites-offhand bug!).
2. Calling `stashIfAbsent` a second time for an already `ACTIVE` or `RESTORING` UUID does NOT overwrite the original Overworld backup (prevents wiping saved items on L0 re-entry / `stuck_in_the_backrooms`!).
3. Reloading a fresh `SessionStore` instance from the same directory restores all `ACTIVE`, `ENTERING_FALL`, and `RESTORING` sessions identically (simulating server crash/restart!).
4. **2-phase crash-safe, verified-durability & destination-checked restore tests:**
   - `beginRestore(uuid, overworldDest)` marks session `RESTORING` on disk while **keeping `sessions/<uuid>.bin` present**; a concurrent second `beginRestore(...)` returns `Optional.empty()`.
   - **Silent `saveData()` failure & delete-IOException tests (CRITICAL):** When `saveData()` returns normally WITHOUT writing `<uuid>.dat` (`verifier.isRestoredDurablyOnDisk(...) == false`), OR when `Files.deleteIfExists(binPath)` throws `IOException`, `completeRestoreIfDurable(...)` returns `false`, **RETAINS `sessions/<uuid>.bin` on disk**, and keeps quarantine active (backup is NEVER deleted until `.dat` is proven durable!).
   - **Destination-check on rejoin recovery test:** If a player rejoins with a `RESTORING` session while still inside a Backrooms world and the Overworld teleport fails (`inOverworld == false`), recovery **aborts without restoring inventory inside Backrooms and retains `sessions/<uuid>.bin`**!
   - **Restore-quarantine & rollback-failure tests:** with a session in `RESTORING` whose on-disk `<uuid>.dat` does NOT yet carry `theback:restored_session_id`, that player's `InventoryClickEvent`, `InventoryDragEvent`, `PlayerDropItemEvent`, `EntityPickupItemEvent`, block-placing `PlayerInteractEvent`, `PlayerInteractEntityEvent`, `PlayerArmorStandManipulateEvent` (placing a restored item on an armor stand / item frame), `PlayerItemConsumeEvent`, `PlayerSwapHandItemsEvent` and `PlayerDeathEvent` item/XP drops (`keepInventory = true`, `keepLevel = true`, `droppedExp = 0`) are all **cancelled** (items visible but frozen; death keeps inventory and XP); once `completeRestoreIfDurable(...)` confirms the stamp and deletes `sessions/<uuid>.bin`, the same interactions are allowed again. **Armor-stand transfer test:** a quarantined player's `PlayerArmorStandManipulateEvent` (placing a restored item on an armor stand) is cancelled, so no restored item can leave the inventory through an entity interaction before durability is confirmed. **Critical predicate test:** when step 3 has already stamped `theback:restored_session_id` in the in-memory player PDC but `saveData()` failed silently (on-disk `.dat` still lacks the stamp, `sessions/<uuid>.bin` still exists), the player MUST remain quarantined — the quarantine predicate is strictly **`SessionState.RESTORING || (SessionState.ACTIVE && !LevelManager.isBackroomsWorld(player.getWorld()))`** (with `.bin` present), never `.bin` existence alone (normal `ACTIVE` sessions inside Backrooms also retain `.bin` and MUST NEVER be quarantined!) and never the in-memory PDC value. **Rollback-failure guard test:** simulate `beginRestore(...)` failing followed by a failed rollback teleport (`!rolledBack`, player still outside Backrooms in `SessionState.ACTIVE`) — assert the player is immediately quarantined (never left unguarded!), retry is scheduled for the next tick, and repeated rollback failure kicks the player cleanly with a safe recovery message. **Death-while-quarantined test:** killing the quarantined player drops zero items and zero XP (`keepInventory == true`, `keepLevel == true`, `droppedExp == 0`) and leaves the backup intact.
   - **Cleared-state durability test:** `isClearedBackroomsStateDurable(playerId)` returns `false` while `<uuid>.dat` still holds the original Overworld items, and `true` once `<uuid>.dat` shows `Dimension == theback:level0` + empty main/armor/offhand.
   - Simulating a crash AFTER `.dat` durably persisted `pdcRestoredSessionId == session.sessionId()` (but before `.bin` delete): after confirming player is in `minecraft:overworld` (`Bukkit.getWorlds().get(0)`), `retryPendingRestore(...)` sees matching `sessionId`, confirms durability, deletes stale `.bin`, and returns `Optional.empty()` (**ZERO item duplication!**).
   - Normal completion: once `verifier` confirms `<uuid>.dat` holds `theback:restored_session_id == sessionId` and `minecraft:overworld`, `completeRestoreIfDurable(...)` deletes `sessions/<uuid>.bin` and returns `true`!
5. **Read-only entry capture (cursor + ALL transient open menus), atomic `theback:pending_overflow` crash-safety, and verified-durability drain tests:**
   - **(a) Read-only capture & abort-safety (including `ANVIL` on BOTH entry paths!):** populate all 36 main slots PLUS a non-empty cursor item AND transient open-menu input slots (`CRAFTING` `1..4`, `WORKBENCH` `1..9`, AND `ANVIL` `0..1` tested on **both** suffocation tick `40` and `/casttothebackrooms` tick `206`, with output/result slots excluded and persistent containers like chests untouched!) → simulate `stashIfAbsent(..., ENTERING_FALL)` failing (`IOException`) or rejecting due to a pending `RESTORING` session → assert entry aborts cleanly with **zero** player inventory, cursor, or open-menu mutations (no `addItem`/`clear`/`closeInventory` ran!). Then run a succeeding `stashIfAbsent`: assert `InventorySnapshot.overflow` captured cursor + `CRAFTING`/`WORKBENCH`/`ANVIL` input items read-only, all `transientMenuInputSlots(type)` input slots are cleared **before** `player.closeInventory()` (preventing `AbstractContainerMenu#removed` / `clearContainer` from returning/dropping items into the Overworld!), and cursor/main/armor/offhand are cleared only after `stashIfAbsent` succeeds.
   - **(b) Pre-`saveData()` crash and post-`.dat`/pre-`.bin`-delete crash with `overflow`:** restore a full 36-slot `main` + `armor` + `offhand` + non-empty `overflow` on escape → assert ZERO items are dropped on the ground and any unplaceable remainder (merged with any pre-existing `theback:pending_overflow` PDC array) is written to player PDC `theback:pending_overflow` (`PersistentDataType.BYTE_ARRAY`, same `ItemStack.serializeAsBytes()` encoding) alongside `theback:restored_session_id = sessionId` **before** `player.saveData()`. Simulate (i) a crash before `saveData()` persists `<uuid>.dat`: `.bin` is retained, zero ground-dropped dupes exist, and rejoin retries cleanly; and (ii) a crash after `<uuid>.dat` durably commits `Inventory`/`equipment` + `theback:restored_session_id` + `theback:pending_overflow` but before `.bin` delete: rejoin sees matching `sessionId`, confirms durability, deletes stale `.bin` with ZERO item duplication, and leaves `theback:pending_overflow` intact!
   - **(c) Verified-durability `theback:pending_overflow` draining once inventory slots free up:** after `.bin` is deleted and Restore Quarantine lifts, assert that while inventory is still full, drain attempts drop ZERO items to the ground, preserve `theback:pending_overflow`, and message the player to free inventory slots and run `/gimmmiemyinventoryback`; once slots are freed and auto-drain (`InventoryCloseEvent` / `PlayerJoinEvent` in `minecraft:overworld`) or manual `/gimmmiemyinventoryback` moves items via `addItem(...)`, assert the player enters `pendingOverflowDrainVerify` quarantine BEFORE releasing the items: if `saveData()` silently fails (`isOverflowDrainDurableOnDisk(...) == false`), the player **stays quarantined** (cannot move drained items into a chest or drop them!) and retries on `WorldSaveEvent` / `PlayerQuitEvent` (calling `player.saveData()` first) / next join; only once `isOverflowDrainDurableOnDisk(...)` confirms `<uuid>.dat` on disk holds the exact post-drain `theback:pending_overflow` bytes (or key removal) is quarantine released!

- [ ] **Step 2: Implement `SessionState`, `InventorySnapshot`, `PlayerSession`, `PlayerDataDurabilityVerifier`, `SessionStore`, and `GimmeMyInventoryBackCommand`**

Critical lifecycle rules (2-Phase Verified-Durability & Dupe-Proof Restore Protocol):
- **Quit in Backrooms:** Do NOT restore inventory or delete session! Leave session `ACTIVE` on disk; on rejoin in a `theback:*` world, player resumes seamlessly.
- **Quit during `ENTERING_FALL` (crash between backup-persist and inventory-clear):** on rejoin the player may still be carrying their **original Overworld inventory**, because the crash happened before the cleared state was saved. Recovery MUST run in this order: (1) place at Level 0 `(1.5, 22, 1.5)` in `SURVIVAL` and **explicitly engage** the same cutscene lock, black-screen overlay (`overlayState = 1` + vanilla `\uE000` black-screen Title), and pickup/interaction quarantine as ticks `348`/`388`; (2) call **`player.closeInventory()` and `player.setItemOnCursor(ItemStack.empty())` BEFORE clearing main/armor/offhand** to the Backrooms starting state (empty) — so cursor/crafting-grid items cannot sneak into Backrooms and dupe on escape — then call `player.saveData()`; (3) verify that cleared state durably on disk with `PlayerDataDurabilityVerifier.isClearedBackroomsStateDurable(playerId)` (reads `<uuid>.dat` and confirms `Dimension == theback:level0` + empty main/armor/offhand — **not** `isRestoredDurablyOnDisk`, which checks the Overworld restore stamp and can never pass in `theback:level0`); (4) **only then** grant `flashlight_off`, release the cutscene lock/quarantine + clear `overlayState = 0` + `player.clearTitle()`, and transition the session to `ACTIVE`. If `isClearedBackroomsStateDurable(playerId)` returns `false` on rejoin, explicitly engage and hold that black-screen/lock/quarantine + retry loop (matching ticks `348`/`388`) and retry on `WorldSaveEvent` / `PlayerQuitEvent` (calling `player.saveData()` FIRST before reading `<uuid>.dat`, since Paper fires `PlayerQuitEvent` before `PlayerList.save()` writes disk!) / next join. Step 4 is idempotent (an already-cleared inventory just gets the flashlight granted again), so this order is safe whether the crash landed before or after the original clear. NEVER mark `ACTIVE` while original Overworld items are still in the player's inventory — otherwise the player keeps them inside Backrooms and the later escape restore duplicates them.
- **Server shutdown (`onDisable`):** Flush all dirty sessions atomically; NEVER dump Overworld items onto players still inside Backrooms.
- **Escape (`InfGrass → Overworld` or `/spb leave`):**
  1. Check `stuck_in_the_backrooms` FIRST; if `false`, record the player's pre-escape Backrooms location, resolve the destination inside the **main Overworld** (`Bukkit.getWorlds().get(0)`, key `minecraft:overworld` — for `InfGrass → Overworld`, use the player's bed/anchor respawn location **only if** its world is `minecraft:overworld`, falling back to `Bukkit.getWorlds().get(0).getSpawnLocation().toCenterLocation()` otherwise), teleport to `minecraft:overworld` FIRST, and verify `player.getWorld().getKey().equals(Key.key("minecraft", "overworld"))` — the escape target is always the main Overworld, never a second `NORMAL`-environment world (a custom `NORMAL` world would pass an `Environment == NORMAL` check but fail step 4's `Dimension == minecraft:overworld` forever, leaving `.bin` + quarantine stuck).
  2. Call `beginRestore(uuid, escapeTarget)` → atomically persists `SessionState.RESTORING` + `escapeTarget` to disk (keeping the backup file intact!) and blocks any concurrent restore call. **Failure handling:** if `beginRestore(...)` fails to persist `SessionState.RESTORING` on disk (e.g., IO error or concurrent conflict), log a severe operator error and attempt rollback: `boolean rolledBack = player.teleport(preEscapeBackroomsLoc) && LevelManager.isBackroomsWorld(player.getWorld());`. If `rolledBack`, abort the escape cleanly (preserving the invariant `ACTIVE ⇔ Backrooms`). If `!rolledBack`, do **NOT** return unguarded: the extended quarantine predicate (`SessionState.RESTORING || (SessionState.ACTIVE && !LevelManager.isBackroomsWorld(player.getWorld()))`) immediately freezes interactions/drops/death-drops, schedule a next-tick retry of the rollback-teleport or `beginRestore(...)`, and cleanly kick the player with a safe recovery message if rollback repeatedly fails so rejoin recovery resolves it!
  3. Check player PDC `theback:restored_session_id`: if `!session.sessionId().toString().equals(pdcVal)`: restore `main`, `armor`, `offhand`, call `player.getInventory().addItem(...)` for any `overflow` stacks, and serialize any still-unplaceable remainder (merged with any existing `theback:pending_overflow` PDC array) into player PDC **`theback:pending_overflow`** (`PersistentDataType.BYTE_ARRAY`, same `ItemStack.serializeAsBytes()` encoding — **NEVER** drop unplaceable `overflow` items at the player's feet in `minecraft:overworld`!), restore `exp`, `health`, `food`, write `session.sessionId().toString()` into player PDC `theback:restored_session_id`, and call `player.saveData()`. Both `Inventory`/`equipment`, `theback:restored_session_id`, and `theback:pending_overflow` then commit atomically in the single `<uuid>.dat` write verified in step 4!
  4. Call **`completeRestoreIfDurable(uuid, session.sessionId(), verifier)`**, which reads `<mainWorld>/playerdata/<uuid>.dat` via `NbtReader` and deletes `sessions/<uuid>.bin` **ONLY IF** the on-disk `.dat` confirms `BukkitValues["theback:restored_session_id"] == sessionId` AND `Dimension == minecraft:overworld`! If `saveData()` returned without writing (e.g. player-data saving disabled or swallowed IO error), OR if `Files.deleteIfExists(binPath)` throws `IOException`, log a severe warning, return `false`, **retain `sessions/<uuid>.bin`** (keeping quarantine active!), and re-run `completeRestoreIfDurable` on `WorldSaveEvent` / `PlayerQuitEvent` (calling **`player.saveData()` before reading `<uuid>.dat`**, because Paper fires `PlayerQuitEvent` before `PlayerList.save()` writes disk!) / next join! After `sessions/<uuid>.bin` is deleted and Restore Quarantine lifts, drain `theback:pending_overflow` strictly into free `PlayerInventory` slots via `addItem(...)` (auto-draining on `InventoryCloseEvent` / `PlayerJoinEvent` in `minecraft:overworld` and on `/gimmmiemyinventoryback`, NEVER dropping to the ground!): whenever a drain actually moves `>= 1` stack into `PlayerInventory`, record the expected post-drain `theback:pending_overflow` bytes (or `null` when fully drained) in an in-memory `Map<UUID, byte[]> pendingOverflowDrainVerify` (keeping the player inside Restore Quarantine!), write the updated remainder (or remove the key) in player PDC, call `player.saveData()`, and call `verifier.isOverflowDrainDurableOnDisk(uuid, expectedBytes)` — **releasing quarantine ONLY once `<uuid>.dat` on disk confirms the updated `theback:pending_overflow` state** (if verification fails, retain quarantine and re-verify on `WorldSaveEvent` / `PlayerQuitEvent` [calling `player.saveData()` first] / next `PlayerJoinEvent`, so a silently failed `saveData()` can NEVER let a drained item escape into a chest and duplicate after a crash!). If inventory is still full, message the player to free inventory slots and run `/gimmmiemyinventoryback`.
- **Crash recovery on `PlayerJoinEvent` / `PlayerQuitEvent`:**
  - **Defensive `(outside Backrooms && SessionState.ACTIVE)` guard:** if a player is ever observed outside a `theback:*` world (`!LevelManager.isBackroomsWorld(player.getWorld())`) while their session is still `SessionState.ACTIVE` (e.g. crash between step 1 teleport and step 2 disk persist, or a failed step 2 rollback teleport), the extended quarantine predicate keeps them frozen immediately — never leave an unguarded non-Backrooms `ACTIVE` player: log a warning and either rollback-teleport them back to their Backrooms location (`player.teleport(...) && LevelManager.isBackroomsWorld(player.getWorld())`, preserving `ACTIVE ⇔ Backrooms`) or retry `beginRestore(...)` into the full `RESTORING` protocol, cleanly kicking the player with a safe recovery message if rollback repeatedly fails so rejoin recovery resolves it.
  - **Pending `SessionState.RESTORING` recovery (on `PlayerJoinEvent`):**
    1. **FIRST verify destination:** if `!player.getWorld().getKey().equals(Key.key("minecraft", "overworld"))`, teleport player to `session.escapeTarget()` (falling back to the main Overworld spawn) and re-check `player.getWorld().getKey().equals(Key.key("minecraft", "overworld"))`. If the teleport is cancelled or fails, **STOP immediately — do NOT restore inventory inside Backrooms and do NOT delete `sessions/<uuid>.bin`!**
    2. Once confirmed in `minecraft:overworld` (`Bukkit.getWorlds().get(0)`): if player PDC `theback:restored_session_id` already equals `session.sessionId()`, run `completeRestoreIfDurable(...)` (deletes stale `.bin` once on-disk `.dat` confirms `sessionId` — zero duplication!); otherwise run steps 3–4 cleanly!
- **Restore quarantine (dupe prevention while durability is unconfirmed or rollback fails):** from the moment the backup's items are handed back until `completeRestoreIfDurable(...)` returns `true` (on-disk `<uuid>.dat` proves `theback:restored_session_id == sessionId` and `Files.deleteIfExists(binPath)` succeeds), OR while `pendingOverflowDrainVerify.containsKey(uuid)` awaits on-disk verification of a `theback:pending_overflow` drain (`isOverflowDrainDurableOnDisk(...)`), OR whenever a failed escape rollback leaves an `ACTIVE` session outside Backrooms, the player is **quarantined**: cancel `InventoryClickEvent`, `InventoryDragEvent`, `PlayerDropItemEvent`, `EntityPickupItemEvent`, `PlayerInteractEvent` (block place / item use), `PlayerInteractEntityEvent` + `PlayerArmorStandManipulateEvent` (item frames / armor stands / any entity item transfer), `PlayerItemConsumeEvent`, `PlayerSwapHandItemsEvent` and `PlayerDeathEvent` item/XP drops (`setKeepInventory(true)`, `getDrops().clear()`, **`setKeepLevel(true)`, `setDroppedExp(0)`** to prevent XP dupes as well as item dupes!), and show `Restoring your inventory…` on the ActionBar. The quarantine predicate is strictly **`(SessionState.RESTORING || (SessionState.ACTIVE && !LevelManager.isBackroomsWorld(player.getWorld())))` [with `sessions/<uuid>.bin` present] `|| pendingOverflowDrainVerify.containsKey(uuid)`** — normal `ACTIVE` players inside Backrooms ALSO keep `sessions/<uuid>.bin` on disk and are **NEVER** quarantined! Quarantine is released **only** when `completeRestoreIfDurable(...)` proves durability and deletes `sessions/<uuid>.bin` without `IOException` (transitioning out of `RESTORING`), when `isOverflowDrainDurableOnDisk(...)` confirms the post-drain `theback:pending_overflow` bytes/absence in `<uuid>.dat` (removing `uuid` from `pendingOverflowDrainVerify`), or when a failed escape rolls back cleanly into a `theback:*` world (`ACTIVE && LevelManager.isBackroomsWorld(player.getWorld())`). It MUST NOT be keyed on the in-memory PDC `theback:restored_session_id != sessionId`: step 3 writes that stamp before `saveData()`, so a silently failed save would otherwise release the quarantine while the backup still exists. This closes the window in which `saveData()` silently fails (on initial restore OR on later overflow drain) or rollback fails: no item or XP can leave the player's inventory before the on-disk state is proven, so a later rejoin can never restore or drain the same item twice and duplicate it. If durability is never confirmed the player stays quarantined (items visible but frozen) rather than able to dupe — log severe and retry on `WorldSaveEvent` / `PlayerQuitEvent` (calling `player.saveData()` before reading `<uuid>.dat`, since Paper fires `PlayerQuitEvent` before `PlayerList.save()` writes disk!) / next join as specified above.

- [ ] **Step 3: Run `SessionStoreTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.session.SessionStoreTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/session/ theback-plugin/src/main/java/com/theback/command/GimmeMyInventoryBackCommand.java theback-plugin/src/test/java/com/theback/session/
git commit --no-verify -m "feat: implement crash-safe 2-phase binary SessionStore and multi-target /gimmmiemyinventoryback"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.session.SessionStoreTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `armor`, `offhand`, and `overflow` (cursor and ALL transient open-menu input slots via `transientMenuInputSlots(InventoryType)`: `CRAFTING` `1..4`, `WORKBENCH` `1..9`, `ANVIL` `0..1`, `ENCHANTING` `0..1`, `GRINDSTONE` `0..1`, `SMITHING` `0..2`, `STONECUTTER` `0`, `LOOM` `0..2`, `CARTOGRAPHY` `0..1`, `BEACON` `0`, `MERCHANT` `0..1` — excluding all output/result slots — captured purely read-only before `stashIfAbsent` so failure/abort leaves player cursor & open menus untouched, and success clears those input slots before `closeInventory()`) are serialized under distinct fields; any still-unplaceable `overflow` remainder commits atomically into player PDC `theback:pending_overflow` alongside `theback:restored_session_id` before `player.saveData()` (NEVER dropped on the ground!), survives pre-`saveData()` and post-`.dat`/pre-`.bin`-delete crashes without duplication, and drains strictly into free slots on `InventoryCloseEvent` / `PlayerJoinEvent` in `minecraft:overworld` and `/gimmmiemyinventoryback` while holding `pendingOverflowDrainVerify` quarantine until `isOverflowDrainDurableOnDisk(...)` proves `<uuid>.dat` updated on disk.
- [ ] Backup `.bin` is retained in `RESTORING` state until `PlayerDataDurabilityVerifier` confirms `<uuid>.dat` on disk contains `theback:restored_session_id == sessionId` + `minecraft:overworld`, and `PlayerJoinEvent` recovery verifies the Overworld teleport before restoring or deleting!
- [ ] `/gimmmiemyinventoryback` loops over ALL target players (does not `return 1` on the first player), routes every target through `SessionStore`'s durable `RESTORING` / `completeRestoreIfDurable(...)` path (teleporting to `minecraft:overworld` first if still in Backrooms and verifying `.dat` durability before deleting `.bin` so Overworld items never leak into Backrooms or duplicate on escape), and drains `theback:pending_overflow` strictly into free slots once `.bin` is deleted and Restore Quarantine lifts — holding `pendingOverflowDrainVerify` quarantine until `isOverflowDrainDurableOnDisk(...)` confirms `<uuid>.dat` updated on disk (or messaging player if still full — NEVER dropping to the ground!).

---

### Task 3.3: 4-Phase Level 0 Fall Cutscene (`R_y(cameraRotZ) * R_x(pitch) * R_y(yaw+180)`) & `/casttothebackrooms`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/cutscene/CutsceneEasing.java` (`easeInSine(t)`, `easeInOutSine(t)`, `easeInOutQuad(t)`, exact matrix composition `M = R_y(rad(cameraRotZ)) * R_x(rad(rotX)) * R_y(rad(rotY + 180))` decomposed into vanilla `(yaw, pitch)` clamped to `pitch ∈ [-90°, 90°]` + `rollDeg`, `sampleFrame(int tick)` for `tick ∈ [0..140]`!)
- Create: `theback-plugin/src/main/java/com/theback/cutscene/CutsceneManager.java` (suffocation detector in Overworld skipping `SPECTATOR` + 4-phase server spectator camera rail + vanilla Unicode blackScreen Title fallback + Iris `worldDay` `isCutscene`/`overlayState` sync!)
- Create: `theback-plugin/src/main/java/com/theback/command/CastToTheBackroomsCommand.java`
- Test: `theback-plugin/src/test/java/com/theback/cutscene/CutsceneTimelineTest.java`

**Interfaces:**
- Consumes: `SessionStore`, `WorldDayShaderChannel`, `LevelManager`, `BackroomsItems` (or flashlight factory).
- Produces: `CutsceneManager.isInCutscene(UUID)`, `CutsceneManager.startFallCutscene(Player)`, `CutsceneManager.triggerCastToBackrooms(Player)`.

**Upstream References:** `PlayerComponent.java:537-568`, `CutsceneManager.java:56-277`, `GameRendererMixin.java:58-74`, `TitleText.java:16-50`, `CastToTheBackroomsCommand.java:32-55`, `project.md` §10.1.

- [ ] **Step 1: Write failing test `CutsceneTimelineTest.java`**

Assert exact decomposed frames from `CutsceneEasing.composeUpstreamCamera(rotX, rotY, cameraRotZ)` (matching `GameRendererMixin.java:58-73` left-multiplied `R_y(cameraRotZ) * R_x(rotX) * R_y(rotY + 180)`!):
1. Fall tick `0`: pos `(0.5, 220.0, 0.5)`, raw `rotX=80°`, `rotY=0°`, `cameraRotZ=20°`, decomposed `pitch ∈ [-90°, 90°]`.
2. Fall tick `70` (midpoint): raw `rotX=60°`, `rotY=60°`, `cameraRotZ=-20°`.
3. Fall tick `140` (end): pos `(0.5, 27.0, 0.5)`, raw `rotX=110°` clamped to `[-90°, 90°]` → **`rotX = 90°`** (matching MC 1.20.1 `Entity.setPitch` in `CutsceneManager.java:132`, preventing an unnatural 180° upside-down roll flip when `rotX` exceeds `90°`!), `rotY=120°`, `cameraRotZ=0°` → straight-down `pitch = 90.0°`, `yaw = 120.0°`, `rollDeg = 0.0°` (zero 180° flip!).
4. Phase 3 (`BackroomsBySP`) camera at `(3.0, 21.0, 1.5)` with raw `(rotX=83°, rotY=5°, cameraRotZ=100°)`: full exact `R_y(100°) * R_x(83°) * R_y(185°)` decomposition points **nearly horizontally across the carpet** (`eff_yaw ≈ 96.23°`, `eff_pitch ≈ -9.92°`, `roll ≈ -82.89°`, NOT staring `83°` straight down at the floor!)!
5. Tick `348` durability gate & rejoin-after-failure: with a fake `PlayerDataDurabilityVerifier` returning `isClearedBackroomsStateDurable == false`, the session stays `ENTERING_FALL` and `flashlight_off` is not granted; tick `388` keeps the player locked with the black-screen overlay and cancels pickups/interactions (no item can be acquired while `ENTERING_FALL`); then simulate the player quitting while still `ENTERING_FALL` and rejoining while verification still returns `false` — assert that the cutscene lock + black-screen overlay + pickup/interaction quarantine stay active on rejoin until recovery verifies cleared state on disk (`isClearedBackroomsStateDurable == true`), and only then grants `flashlight_off`, releases the cutscene lock, and marks `ACTIVE`.

- [ ] **Step 2: Implement `CutsceneEasing`, `CutsceneManager`, and `CastToTheBackroomsCommand`**

Exact tick-by-tick sequence in `CutsceneManager`:
- **Suffocation detector (Overworld only, `!isInCutscene(uuid)` AND `player.getGameMode() != GameMode.SPECTATOR`!):**
  - Check if player eye block is solid occluding (`player.getEyeLocation().getBlock().getType().isOccluding()` — skips `SPECTATOR` matching MC `Entity.isInWall()` `!noPhysics`!).
  - Increment `suffocationTicks`:
    - `== 1`: play personal `theback:glitch` (`vol=1.0f, pitch=1.0f`) **and set `overlayState = 1` (blackScreen)** — exact upstream `SPBRevampedClient.java:392-398`: `blackScreen = 1` while `player.isInsideWall() && !cutscene.isPlaying` (the screen goes black immediately during the 40-tick suffocation countdown, before the cutscene starts!). Because the Overworld shader is a passthrough and `WorldDayShaderChannel` resets player time there (`levelId == 0`), `overlayState = 1` cannot render in the Overworld — **also send the vanilla `\uE000` black-screen Title** (font `theback:overlays`, `fadeIn=0ms, stay=2000ms` (`Ticks.duration(40)`), `fadeOut=0ms`, held for the 40-tick countdown) so the screen goes black immediately during the countdown, matching upstream's client-side `blackScreen = 1`.
    - `== 40`: invoke the shared entry-capture helper (shared with `/casttothebackrooms` tick `206`): **(1)** build `InventorySnapshot` **purely read-only** without mutating the player's inventory, cursor, or open menu — read `main[36]`, `armor[4]`, `offhand[1]`, and collect any non-empty `player.getItemOnCursor()` plus ALL transient open-menu input slots via `transientMenuInputSlots(topInventory.getType())` (`CRAFTING` `1..4`, `WORKBENCH` `1..9`, `ANVIL` `0..1`, `ENCHANTING` `0..1`, `GRINDSTONE` `0..1`, `SMITHING` `0..2`, `STONECUTTER` `0`, `LOOM` `0..2`, `CARTOGRAPHY` `0..1`, `BEACON` `0`, `MERCHANT` `0..1` — **excluding all result/output slots** and leaving persistent block containers like chests/furnaces untouched!) directly into `InventorySnapshot.overflow` (NO `addItem`/`clear`/`closeInventory` yet!); **(2)** call `SessionStore.stashIfAbsent(..., ENTERING_FALL)` first — if persistence fails (`IOException`) or a `RESTORING` session is pending, abort entry cleanly with **zero** player items modified (resetting `suffocationTicks = 0` and clearing `overlayState = 0` + countdown black-screen Title); **(3)** **only after `stashIfAbsent` succeeds:** clear those `transientMenuInputSlots(type)` input slots **before** calling `player.closeInventory()` (preventing `AbstractContainerMenu#removed` / `clearContainer` from returning/dropping menu input items into the Overworld!), clear `player.setItemOnCursor(ItemStack.empty())`, call `player.closeInventory()`, and clear `main`/`armor`/`offhand` (so cursor/menu input items cannot sneak into Backrooms and dupe on escape; tick `348` persists + verifies the cleared state before `ACTIVE`), reset `suffocationTicks = 0`, and call `startFallCutscene(player)`.
  - If player leaves wall before `40`: send `player.stopSound(SoundStop.named(Key.key("theback:glitch")))`, reset `suffocationTicks = 0`, clear `overlayState = 0` (only if not in a cutscene), and clear the countdown black-screen Title (`player.clearTitle()` / `resetTitle()`), so leaving the wall restores the Overworld view.
- **`startFallCutscene(player)` (server-tick driven, zero unmanaged `ScheduledExecutorService` threads!):**
  - Teleport player to `theback:level0` `(1.5, 22.0, 1.5)`, velocity `0`, spawn invisible `ItemDisplay` camera rail (`persistent=false, teleportDuration=1`), set player `GameMode.SPECTATOR` + `player.setSpectatorTarget(cameraRail)`. Listen to `com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent` (`getPlayer()`, `getSpectatorTarget()`) & `com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent` (`getPlayer()`, `getCurrentSpectatorTarget()`, `getNewSpectatorTarget()`) — **both extend `PlayerEvent`, so use `getPlayer()` (`getSpectator()` does NOT exist!)** — while `isInCutscene(uuid)`: cancel `PlayerStopSpectatingEntityEvent` unconditionally to keep the camera locked on the rail, and in `PlayerStartSpectatingEntityEvent` **allow `event.getNewSpectatorTarget().equals(cameraRail)`** (cancelling only other targets) so `CutsceneManager` never cancels its own `player.setSpectatorTarget(cameraRail)` call!
  - Set `worldDay` `isCutscene = true, cutsceneRollDeg = 0f, overlayState = 1 (blackScreen)` + send vanilla Unicode black-screen Title (`\uE000`, font `theback:overlays`).
  - **Tick `0` (Phase 1 — `pause`, `60t` = `3000ms` black screen):** Hold black screen (`overlayState = 1` + vanilla `\uE000` black-screen Title) and stop all sounds **once at tick `0`** (do **NOT** repeatedly stop sounds during ticks `58..59`, which would kill `theback:falling` started at tick `58`!). The `2900ms` pause timer ends at tick `58` (Phase 2 starts), while upstream's `60t` black screen stays up until tick `60` (`3000ms`).
  - **Tick `58` (Phase 2 start — `Fall`, `140t` = `7000ms`):** Play `theback:falling` (`vol=1.0f, pitch=1.0f`), place camera rail at `(1.5, 300.0, 1.5, yaw=0, pitch=90)`.
  - **Tick `60`:** Clear black screen (`overlayState = 0`) **and explicitly call `player.clearTitle()`** so vanilla clients clear `\uE000`.
  - **Ticks `58..197` (`140` ticks; `i = round((tick - 58) * 140.0 / 139.0)` → `i = 0..140` inclusive!):** Clamp `rotX` to `[-90°, 90°]` during Fall (matching MC 1.20.1 `Entity.setPitch` in `CutsceneManager.java:132`, preventing an unnatural 180° upside-down roll flip at tick `140` when raw `rotX = 110°`), teleport camera rail each tick to `(0.5, y(i), 0.5)` using `CutsceneEasing.sampleFrame(i)` decomposed `(yaw, pitch)`, AND push `frame.rollDeg()` into `PlayerShaderState.cutsceneRollDeg` (encoded in `worldDay` bits `0..7` while `isCutscene == true`, consumed by Phase 6G's `composite7.fsh` 2D UV roll rotation!) (Paper `teleport_duration = 1` smoothly interpolates 20Hz → client frame rate!).
  - **Tick `198` (Phase 2 end → Phase 3 impact black screen, `50t` = `2500ms`):** Set `overlayState = 1, cutsceneRollDeg = 0f` + vanilla `\uE000` black screen, stop sounds, snap camera rail to `(3.0, 21.0, 1.5, yaw=15f, pitch=90f)`.
  - **Tick `248` (Phase 3 title card, `100t` = `5000ms`):** Clear black screen (`overlayState = 0`) **and explicitly call `player.clearTitle()`** (clearing `\uE000` cleanly before showing the title card), compute `var f = CutsceneEasing.composeUpstreamCamera(83f, 5f, 100f)` (full exact `R_y(100°) * R_x(83°) * R_y(185°)` decomposition → `eff_yaw ≈ 96.23°`, `eff_pitch ≈ -9.92°`, `roll ≈ -82.89°`), snap camera rail to `(3.0, 21.0, 1.5, f.yaw(), f.pitch())` AND set `PlayerShaderState.cutsceneRollDeg = f.rollDeg()` (synced via `worldDay` bits `0..7` so Iris `composite7.fsh` tilts the view sideways onto the carpet!), send Adventure Title: main `"The Backrooms"` (`NamedTextColor.WHITE`), subtitle `"A Mod By "` (`WHITE`) + `"SpacePotato"` (`GOLD`), times `(fadeIn=0ms, stay=5000ms, fadeOut=0ms)`.
  - **Tick `348` (Phase 4 reset, `40t` = `2000ms`):** Set `overlayState = 1, cutsceneRollDeg = 0f` + vanilla `\uE000` black screen; remove camera rail, set `GameMode.SURVIVAL`, teleport to `(1.5, 22.0, 1.5)`. **Before marking `ACTIVE`:** call **`player.closeInventory()` and `player.setItemOnCursor(ItemStack.empty())` BEFORE clearing main/armor/offhand** to the Backrooms starting state (empty), call `player.saveData()`, and verify the cleared state durably on disk with `PlayerDataDurabilityVerifier.isClearedBackroomsStateDurable(playerId)` (same order as the `ENTERING_FALL` recovery above); **only then** grant `flashlight_off` in slot 0 and mark `SessionStore` `ACTIVE`. If verification fails, keep the session `ENTERING_FALL` **and keep the cutscene lock + black-screen overlay in place** (tick `388` only releases them once the session is `ACTIVE`), retrying on `WorldSaveEvent` / `PlayerQuitEvent` (calling `player.saveData()` FIRST before reading `<uuid>.dat`, since Paper fires `PlayerQuitEvent` before `PlayerList.save()` writes disk!) / next join — NEVER mark `ACTIVE` while the cleared inventory is not proven on disk (a crash after `ACTIVE` persists but before the cleared inventory is saved would reload the original items while the backup remains → duplication on escape).
  - **Tick `388`:** **Only if the session is `ACTIVE`** (cleared state verified at tick `348`), clear `isCutscene = false, cutsceneRollDeg = 0f, overlayState = 0`, **explicitly call `player.clearTitle()`** so vanilla clients clear `\uE000`, and remove the cutscene lock. If verification failed and the session is still `ENTERING_FALL`, keep the player in the safe entry state — keep the cutscene lock + black-screen overlay (`overlayState = 1`) and cancel item pickup/interaction (same quarantine predicate as `ENTERING_FALL`) — and retry the clear + `player.saveData()` + `isClearedBackroomsStateDurable` verification on `WorldSaveEvent` / `PlayerQuitEvent` (calling `player.saveData()` before reading `<uuid>.dat`!) / next join; release the lock, call `player.clearTitle()`, and clear `isCutscene` **only** once the session transitions to `ACTIVE`, so a player can never acquire items while `ENTERING_FALL` (which a rejoin recovery would clear again, deleting them).
- **`/casttothebackrooms <targets>`:** Using Paper's Bukkit scheduler (NOT raw threads!), at `200t` (`10,000ms`): enable noclip (`SPECTATOR` / no-gravity visual shake) + play `theback:noescape` (`1.0, 1.0`); at `206t` (`10,300ms`): invoke the exact same shared entry-capture helper as suffocation tick `40`: **(1)** build `InventorySnapshot` **purely read-only** without mutating the player's inventory, cursor, or open menu — read `main[36]`, `armor[4]`, `offhand[1]`, and collect any non-empty `player.getItemOnCursor()` plus ALL transient open-menu input slots via `transientMenuInputSlots(topInventory.getType())` (`CRAFTING` `1..4`, `WORKBENCH` `1..9`, `ANVIL` `0..1`, `ENCHANTING` `0..1`, `GRINDSTONE` `0..1`, `SMITHING` `0..2`, `STONECUTTER` `0`, `LOOM` `0..2`, `CARTOGRAPHY` `0..1`, `BEACON` `0`, `MERCHANT` `0..1` — **excluding all result/output slots** and leaving persistent block containers untouched!) directly into `InventorySnapshot.overflow` (NO `addItem`/`clear`/`closeInventory` yet!); **(2)** call `SessionStore.stashIfAbsent(..., ENTERING_FALL)` first — if persistence fails (`IOException`) or a `RESTORING` session is pending, abort entry cleanly with **zero** player items modified; **(3)** **only after `stashIfAbsent` succeeds:** clear those `transientMenuInputSlots(type)` input slots **before** calling `player.closeInventory()` (preventing `AbstractContainerMenu#removed` / `clearContainer` from returning/dropping menu input items into the Overworld!), clear `player.setItemOnCursor(ItemStack.empty())`, call `player.closeInventory()`, and clear `main`/`armor`/`offhand` FIRST (exact upstream `suffocationTimer = 40` parity!; tick `348` persists + verifies the cleared state before `ACTIVE`) — THEN trigger `startFallCutscene(target)`!

- [ ] **Step 3: Run `CutsceneTimelineTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.cutscene.CutsceneTimelineTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/cutscene/ theback-plugin/src/main/java/com/theback/command/CastToTheBackroomsCommand.java theback-plugin/src/test/java/com/theback/cutscene/
git commit --no-verify -m "feat: implement exact 4-phase Level 0 Fall Cutscene with Iris roll channel and /casttothebackrooms"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.cutscene.CutsceneTimelineTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `CutsceneEasing` composes left-multiplied `R_y(cameraRotZ) * R_x(rotX) * R_y(rotY + 180)` and clamps entity pitch to `[-90°, 90°]` (Phase 3 looks nearly horizontally across the room, NOT 83° straight into the floor!).
- [ ] Suffocation detector skips `GameMode.SPECTATOR`; `/casttothebackrooms` stashes & clears Overworld inventory before `startFallCutscene`.
- [ ] Spectator dismount/target-switch events are cancelled during cutscene, with zero raw `ScheduledExecutorService` threads.

---

### Task 3.4: NaN-Free 3D DDA `FlashlightManager`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/flashlight/FlashlightDda.java` (pure math 3D Amanatides-Woo DDA raycaster: takes `(eyeX, eyeY, eyeZ)`, `(dirX, dirY, dirZ)`, `maxDist = 25.0`, `Predicate<BlockPos> isOpaque`, `Predicate<BlockPos> isChunkLoaded` → returns list of 1–3 air positions along beam & hit-adjacent block for `LightLeaseRegistry`)
- Create: `theback-plugin/src/main/java/com/theback/flashlight/FlashlightItemFactory.java` (creates `flashlight_off` on `CARROT_ON_A_STICK` with `item_model = theback:flashlight_off` + CMD `1001`, and `flashlight_on` on `WARPED_FUNGUS_ON_A_STICK` with `item_model = theback:flashlight_on` + CMD `1002`, tagged PDC `theback:flashlight = 1`)
- Create: `theback-plugin/src/main/java/com/theback/flashlight/FlashlightManager.java` (Right-Click + `F` `PlayerSwapHandItemsEvent` toggle, ALWAYS plays `theback:flashlight_click` `0.5f, 1.0f`, wet check in Poolrooms/InfField, `LightLeaseRegistry` updates every 2 ticks, `WorldDayShaderChannel` bit `18` sync, `forceOff(Player)` / `forceAllOffInWorld(World)` API for SkinWalker reveal & blackouts!)
- Test: `theback-plugin/src/test/java/com/theback/flashlight/FlashlightDdaTest.java`

**Interfaces:**
- Consumes: `LightLeaseRegistry`, `WorldDayShaderChannel`, `CutsceneManager`, `BackroomsLevelId`, `TheBackConfig`.
- Produces: `FlashlightManager.isOn(UUID)`, `forceOff(Player)`, `forceAllOff(World)`, `giveFlashlightOff(Player)` (used by Cutscene, Smiler stare dispel in Phase 5, and SkinWalker reveal/release!).

**Upstream References:** `ClientWrapper.java:218-250`, `FlashlightRenderer.java:25-93`, `lang/en_us.json:169-170`, `project.md` §4.2, §8.4, §10.2.

- [ ] **Step 1: Write failing test `FlashlightDdaTest.java`**

Assert:
1. Exact axis-aligned rays `(1, 0, 0)`, `(0, -1, 0)`, `(0, 0, 1)` produce ZERO `NaN`/`Infinity` coordinates and stop cleanly at the face before an opaque wall at `x = 10`.
2. Exact integer eye coordinates `(5.0, 22.0, 5.0)` looking `-X` (`(-1, 0, 0)`) do NOT stall or step backwards!
3. Crossing into an unloaded chunk (`isChunkLoaded == false`) terminates cleanly without touching unloaded blocks.
4. Zero-length direction `(0, 0, 0)` returns empty without throwing.
5. `maxDist = 25.0` never returns positions beyond 25 blocks.

- [ ] **Step 2: Implement `FlashlightDda`, `FlashlightItemFactory`, and `FlashlightManager`**

Exact NaN-free DDA initialization (MUST normalize `(dirX, dirY, dirZ)` first so `maxDist = 25.0` is true world blocks!):
```java
double len = Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
if (len < 1e-7) return List.of();
double dx = dirX / len, dy = dirY / len, dz = dirZ / len;
double stepDistX = (Math.abs(dx) < 1e-7) ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
int stepX = (dx >= 0.0) ? 1 : -1;
double tMaxX = (Math.abs(dx) < 1e-7) ? Double.POSITIVE_INFINITY
    : ((dx > 0.0) ? ((bx + 1.0 - eyeX) * stepDistX) : ((eyeX - bx) * stepDistX));
```
(Identical for Y and Z; advance whichever axis has minimum `tMax` using `<=` tie-breaking!)
Place 2 leased lights per lit player using **reserved flashlight levels + fixture-precedence stepping + owner-aware client filtering** (preventing Phase 6C double-lighting WITHOUT fragile proximity skips!): one near-beam light (`level=11` at ~4m or hit-1, mapped to `mc_Entity = 104` and ignored by Iris `shadow.vsh`/`shadow.fsh`) and one impact light (**`level=13`** at the last air block before solid hit, or `12m` in open space — mapped to `mc_Entity = 103` in Phase 6C!), owned by `"flashlight:" + uuid`. **Fixture-precedence stepping:** check `lightLeaseRegistry.hasFixtureLeaseAt(impactPos)` (from Phase 2's updated `LightLeaseRegistry`, where fixture leases take precedence over `"flashlight:"` leases!): if `true`, step `impactPos` back 1 air cell along the DDA ray (falling back to skipping lease placement only if no adjacent non-fixture air cell exists) so **BOTH** the fixture emitter (`thin_fluorescent_light` [`level=14`], `tiny_fluorescent_light` [`level=12`], `ceiling_light` [`level=10`], `emergency_light` [`level=3..9`]) **AND** the flashlight's `level=13` illuminate simultaneously without ever clobbering the fixture block! **Owner-aware packet filter:** send client-only `player.sendBlockChange(impactPos, LIGHT[level=11])` to `player` alone **ONLY when `lightLeaseRegistry.countFlashlightOwnersAt(impactPos) == 1` AND the winning world block at `impactPos` is `LIGHT[level=13]`** (so `player`'s Iris shader skips their own impact lease while teammates still receive `level=13`, AND aiming a flashlight near a fixture light NEVER hides that fixture's Iris emitter for the local player!); whenever a teammate ALSO leases `impactPos` (`countFlashlightOwnersAt > 1`), another fixture owns a different winning level, or `player` aims away, send the actual world block state (`impactPos.getBlock().getBlockData()`, e.g. `LIGHT[level=13]` / fixture light / air) back to `player` so nearby teammate beams and fixtures ALWAYS illuminate cleanly! Release all leases immediately on toggle OFF, quit, death, or level change.

- [ ] **Step 3: Run `FlashlightDdaTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.flashlight.FlashlightDdaTest } finally { Pop-Location }`
Expected: PASS.

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/flashlight/ theback-plugin/src/test/java/com/theback/flashlight/
git commit --no-verify -m "feat: implement NaN-free 3D DDA FlashlightManager with owner-aware filtering and F-key toggle"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.flashlight.FlashlightDdaTest } finally { Pop-Location }` exits `0`.

**Task Review Checklist:**
- [ ] `flashlight_off` uses `CARROT_ON_A_STICK` and `flashlight_on` uses `WARPED_FUNGUS_ON_A_STICK` (distinct base IDs for Iris `heldItemId`!).
- [ ] `theback:flashlight_click` (`0.5, 1.0`) ALWAYS plays on toggle attempt, **even in Poolrooms & Infinite Field**!
- [ ] Wet ActionBar text matches upstream verbatim: `"Your flashlight got wet. "` + `RED("It no longer works")`.
- [ ] Zero `NaN` on axis-aligned rays or integer coordinates.

---

### Task 3.5: Chunk-Section `FixtureIndex` & `FlickerEngine`

**Files:**
- Create: `theback-plugin/src/main/java/com/theback/flicker/LightState.java` (`enum { ON(0), FLICKER(1), OFF(2), BLACKOUT(3) }`)
- Create: `theback-plugin/src/main/java/com/theback/flicker/FixtureType.java` (`FLUORESCENT`, `THIN_FLUORESCENT`, `TINY_FLUORESCENT`, `EMERGENCY_LIGHT`, `CEILING_LIGHT`)
- Create: `theback-plugin/src/main/java/com/theback/flicker/FixtureIndex.java` (indexes light fixture positions per loaded `(world, chunkX, chunkZ)` from chunk scan / `ChunkPropsStore`, computes upstream copy-chain leaders: `fluorescent` checks `north/west`, `thin` checks `north/west/down`, `tiny` no copy-chain!)
- Create: `theback-plugin/src/main/java/com/theback/flicker/FlickerEngine.java` (per-level `LightState`, scoped tick loop only over chunks within `config` active radius of online players, `worldDay` bits `16..17`, `LIGHT_BLINK` sound on leader transition `prevOn != on` within `20m` vol `0.1f` / `15m` vol `0.2f` pitch `0.9..1.1`, `emergency_light` 4-tick redstone OFF delay!)
- Test: `theback-plugin/src/test/java/com/theback/flicker/FlickerEngineTest.java`

**Interfaces:**
- Consumes: `CarrierRegistry`, `LightLeaseRegistry`, `WorldDayShaderChannel`, `DisplayChunkIndex`, `TheBackConfig`.
- Produces: `FlickerEngine.setLightState(BackroomsLevelId, LightState)`, `FlickerEngine.getLightState(BackroomsLevelId)`, `FlickerEngine.getNearestLitFixture(Location, FixtureType, double maxDist)` (consumed by Phase 4 `AmbienceScheduler` for `fluorescent_light` / `fluorescent_light2` / `emergency_light_alarm` hum!).

**Upstream References:** `FluorescentLightBlockEntity.java:20-153`, `ThinFluorescentLightBlockEntity.java:21-146`, `TinyFluorescentLightBlockEntity.java:21-82`, `EmergencyLightBlock.java:75-94`, `project.md` §10.3, §12.

- [ ] **Step 1: Write failing test `FlickerEngineTest.java`**

Assert:
1. **Per-fixture blackout & OFF semantics (exact upstream parity):**
   - Setting Level 0 `BLACKOUT` → `ON` with `level0-permanent-blackout-latch = true`: `FLUORESCENT` latches `blackout=true` permanently (stays unlit after `ON`!), `THIN_FLUORESCENT` goes dark during `BLACKOUT` and **turns back ON** on `ON`, `TINY_FLUORESCENT` stays **ON** throughout!
   - Setting Level 0 `OFF` (`LightState.OFF`): `FLUORESCENT` turns OFF, **`THIN_FLUORESCENT` stays ON** (`ThinFluorescentLightBlockEntity.java:90-121`), and `TINY_FLUORESCENT` stays ON!
   - Setting `level0-permanent-blackout-latch = false`: `FLUORESCENT` turns back `ON` cleanly when `ON` is restored!
2. **Flicker rates:** `FLUORESCENT` rolls `randInt ∈ [1..5]` (inclusive); `THIN_FLUORESCENT` rolls `randInt ∈ [1..7]` (inclusive); `TINY_FLUORESCENT` never flickers!
3. **Copy chain:** A `FLUORESCENT` fixture whose north or west neighbor is also `FLUORESCENT` copies its state and does NOT double-emit `LIGHT_BLINK` sound or duplicate `LightLeaseRegistry` lights.
4. **Emergency light redstone:** Because `EMERGENCY_LIGHT` uses a `DISPLAY_NONCOLLIDING` + `minecraft:light` carrier (not a vanilla redstone consumer, so Bukkit does not fire `BlockRedstoneEvent` on the fixture block itself), detect lever toggles via `PlayerInteractEvent` (and `BlockRedstoneEvent` on `LEVER`/redstone blocks adjacent to indexed `EMERGENCY_LIGHT` fixtures)! Powering ON sets `red_light = true` immediately (`0t`); removing redstone power schedules `red_light = false` after **4 ticks** (`EmergencyLightBlock.java:81`).
5. **Performance test:** Ticking 2,000 indexed fixtures during a `BLACKOUT` state transition finishes in **`< 5 ms`**.

- [ ] **Step 2: Implement `LightState`, `FixtureType`, `FixtureIndex`, and `FlickerEngine`**

- Active radius reads `config.mechanics().flickerActiveRadiusChunks()` (`PLAN.md` §C, default `6`).
- When a `FLUORESCENT` block transitions `lit ↔ unlit`, swap its `note_block` carrier state between `fluorescent_light[lit]` (`mc_Entity=100`) and `fluorescent_light[unlit]` (`mc_Entity=101`) AND acquire/release its `LightLeaseRegistry` **`minecraft:light[level=15]`** at `pos.down()` (only for non-copy leaders — `level=15` [and `level=11`] map to `mc_Entity = 104` in `block.properties` and are ignored by Iris `shadow.vsh`/`shadow.fsh`, so Level 0 NEVER double-lights!).
- When a `THIN_FLUORESCENT` transitions `lit ↔ unlit`, swap its `ItemDisplay` model between `lit`/`unlit` AND acquire/release its `LightLeaseRegistry` **`minecraft:light[level=14]`** in its **own block** (`DISPLAY_NONCOLLIDING` + `minecraft:light` is a tiny collision trade-off vs upstream `ModBlocks.java:93,244`'s thin 2px collision shape so `minecraft:light` can occupy the fixture block cleanly; `level=14` maps to `mc_Entity=102` in Iris, and `relPos` is then the fixture block center, matching upstream runtime!).
- `TINY_FLUORESCENT` keeps its `lit` `ItemDisplay` model and `LightLeaseRegistry` **`minecraft:light[level=12]`** placed in its **own block** (same tiny `DISPLAY_NONCOLLIDING` + `minecraft:light` collision trade-off vs upstream `ModBlocks.java:93,244`'s 2px shape so `minecraft:light` can occupy the fixture block cleanly; `level=12` maps to `mc_Entity=102` in Iris, `relPos` = fixture block center!).
- `EMERGENCY_LIGHT` uses `DISPLAY_NONCOLLIDING` + `LightLeaseRegistry` in its own block (matching Commit 2's move off opaque `note_block`): swap its `ItemDisplay` model between white (`red_light=false`) and red (`red_light=true`) and lease **`minecraft:light[level=3..8]`** (the 6 red mount orientations: WALL EAST/WEST/NORTH/SOUTH, FLOOR, CEILING) when `red_light == true` or **`minecraft:light[level=9]`** (white static PointLight) when `red_light == false`!
- `CEILING_LIGHT` uses `DISPLAY_NONCOLLIDING` + `LightLeaseRegistry` **`minecraft:light[level=10]`** placed in its own block (matching Commit 2's move off opaque `note_block`, preserving its non-cube shape while exposing the Poolrooms `ceiling_light` AreaLight emitter directly to Iris!).

- [ ] **Step 3: Run `FlickerEngineTest` and verify PASS**

Run: `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.flicker.FlickerEngineTest } finally { Pop-Location }`
Expected: PASS (including `< 5 ms` transition benchmark!).

- [ ] **Step 4: Commit**

```powershell
git add theback-plugin/src/main/java/com/theback/flicker/ theback-plugin/src/test/java/com/theback/flicker/
git commit --no-verify -m "feat: implement chunk-section FixtureIndex and FlickerEngine with exact per-fixture blackout parity"
```

**Task Test:** `Push-Location theback-plugin; try { .\gradlew.bat test --tests com.theback.flicker.FlickerEngineTest } finally { Pop-Location }` exits `0` (including `< 5 ms` 2,000-fixture blackout benchmark).

**Task Review Checklist:**
- [ ] `FLUORESCENT` latches `blackout=true` permanently in L0 when `level0-permanent-blackout-latch=true`; `THIN_FLUORESCENT` recovers; `TINY_FLUORESCENT` ignores blackout/flicker.
- [ ] Copy-chain followers (`north/west` for fluorescent, `north/west/down` for thin) never double-emit blink sounds or duplicate light leases.
- [ ] `EMERGENCY_LIGHT` turns ON immediately (`0t`) and schedules OFF after exactly `4` ticks.

---

## Phase 3 Test Gate

1. `Push-Location theback-plugin; try { .\gradlew.bat test shadowJar verifyJarBudget } finally { Pop-Location }` → ALL tests PASS (`WorldDayCodecTest`, `SessionStoreTest`, `CutsceneTimelineTest`, `FlashlightDdaTest`, `FlickerEngineTest`), jar `< 5 MB`.
2. **Real `1.21.11` Vanilla Client Verification:**
   - Suffocate in sand in Overworld → `theback:glitch` plays → at `40t` inventory stashes & clears → full 4-phase Fall Cutscene plays → Phase 3 camera gazes horizontally across the corridor (`CutsceneEasing.composeUpstreamCamera(83, 5, 100)`) with `"The Backrooms"` / `"A Mod By SpacePotato"` → wakes up at `(1.5, 22, 1.5)` holding `flashlight_off`.
   - Press `F` and Right-Click → toggles `flashlight_off ↔ flashlight_on` with click sound and moving beam light.
   - Quit mid-Backrooms, restart server, rejoin → still in Backrooms with Backrooms inventory; run `/spb leave` → returns to Overworld with full original main + armor + offhand inventory intact (zero duplication!).

## Phase 3 Review Gate

- [ ] `worldDay` bits `0..22` never drift on `/time set` or `TimeSkipEvent`, Poolrooms uses `+6000` tick offset, and Overworld calls `resetPlayerTime()`.
- [ ] `SessionStore` never loses armor/offhand and never restores Overworld inventory while player is still in Backrooms.
- [ ] Fall cutscene Phase 3 decomposes left-multiplied `R_y(100°) * R_x(83°) * R_y(185°)` cleanly (horizontal gaze, NOT staring 83° straight into the carpet!).
- [ ] `FlashlightDda` handles zero-axis and unloaded chunks with zero `NaN`.
- [ ] `FlickerEngine` reproduces exact permanent L0 `fluorescent_light` latch vs temporary `thin_fluorescent_light` vs immune `tiny_fluorescent_light`, with `< 5 ms` blackout cost.
