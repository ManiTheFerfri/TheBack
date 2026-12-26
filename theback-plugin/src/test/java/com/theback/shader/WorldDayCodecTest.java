package com.theback.shader;

import com.theback.compat.MultiPackDeliveryListener;
import com.theback.config.TheBackConfig;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorldDayCodecTest {
    private static final String SHA_A = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final String SHA_B = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";
    private static final String SHA_C = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC";
    private static final String SHA_D = "DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD";
    private static final String SHA_E = "EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE";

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

    @Test
    void multiPackSelectionHandlesAllProtocolTiersSkippingAndLowercaseSha1() {
        var fullCfg = new TheBackConfig.ResourcePackConfig(
                true, true,
                "https://cdn.example/core-1219.zip", SHA_A,
                "https://cdn.example/core-1214.zip", SHA_B,
                "https://cdn.example/core-legacy.zip", SHA_C,
                "https://cdn.example/bm.zip", SHA_D,
                "https://cdn.example/bm-legacy.zip", SHA_E
        );

        // Distinct deterministic UUIDs across all 5 pack slots
        Set<UUID> allIds = Set.of(
                MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS,
                MultiPackDeliveryListener.UUID_CORE_V1_21_4_TO_8,
                MultiPackDeliveryListener.UUID_CORE_LEGACY,
                MultiPackDeliveryListener.UUID_BETTERMODEL,
                MultiPackDeliveryListener.UUID_BETTERMODEL_LEGACY
        );
        assertEquals(5, allIds.size());

        // Tier 1: 1.21.9+ (>= 773)
        for (int proto : List.of(774, 773)) {
            var packs = MultiPackDeliveryListener.selectPacks(proto, fullCfg);
            assertEquals(2, packs.size());
            assertEquals(MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, packs.get(0).id());
            assertEquals(SHA_A.toLowerCase(), packs.get(0).sha1Lower());
            assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL, packs.get(1).id());
            assertEquals(SHA_D.toLowerCase(), packs.get(1).sha1Lower());
        }

        // Tier 2: 1.21.4-1.21.8 (769..772)
        for (int proto : List.of(772, 769)) {
            var packs = MultiPackDeliveryListener.selectPacks(proto, fullCfg);
            assertEquals(2, packs.size());
            assertEquals(MultiPackDeliveryListener.UUID_CORE_V1_21_4_TO_8, packs.get(0).id());
            assertEquals(SHA_B.toLowerCase(), packs.get(0).sha1Lower());
            assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL, packs.get(1).id());
            assertEquals(SHA_D.toLowerCase(), packs.get(1).sha1Lower());
        }

        // Tier 3: Legacy (<= 768) uses legacy BetterModel when non-blank
        for (int proto : List.of(768, 767)) {
            var packs = MultiPackDeliveryListener.selectPacks(proto, fullCfg);
            assertEquals(2, packs.size());
            assertEquals(MultiPackDeliveryListener.UUID_CORE_LEGACY, packs.get(0).id());
            assertEquals(SHA_C.toLowerCase(), packs.get(0).sha1Lower());
            assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL_LEGACY, packs.get(1).id());
            assertEquals(SHA_E.toLowerCase(), packs.get(1).sha1Lower());
        }

        // Legacy clients (<= 768) omit BetterModel when betterModelLegacyUrl/Sha1 are blank
        // rather than falling back to the incompatible 1.21.4+ BetterModel pack (min_format 46)
        var legacyFallbackCfg = new TheBackConfig.ResourcePackConfig(
                true, true,
                "https://cdn.example/core-1219.zip", SHA_A,
                "", SHA_B,
                "https://cdn.example/core-legacy.zip", SHA_C,
                "https://cdn.example/bm.zip", SHA_D,
                "", ""
        );
        var legacyFallbackPacks = MultiPackDeliveryListener.selectPacks(768, legacyFallbackCfg);
        assertEquals(1, legacyFallbackPacks.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_LEGACY, legacyFallbackPacks.get(0).id());

        // Missing URL or missing SHA-1 skips that pack cleanly
        var sparseCfg = new TheBackConfig.ResourcePackConfig(
                true, true,
                "https://cdn.example/core-1219.zip", "",
                "", SHA_B,
                "", "",
                "https://cdn.example/bm.zip", SHA_D,
                "", ""
        );
        var sparsePacks = MultiPackDeliveryListener.selectPacks(774, sparseCfg);
        assertEquals(1, sparsePacks.size());
        assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL, sparsePacks.get(0).id());

        // Disabled config returns empty list
        var disabledCfg = new TheBackConfig.ResourcePackConfig(
                false, true,
                "https://cdn.example/core-1219.zip", SHA_A,
                "https://cdn.example/core-1214.zip", SHA_B,
                "https://cdn.example/core-legacy.zip", SHA_C,
                "https://cdn.example/bm.zip", SHA_D,
                "https://cdn.example/bm-legacy.zip", SHA_E
        );
        assertTrue(MultiPackDeliveryListener.selectPacks(774, disabledCfg).isEmpty());
    }

    @Test
    void blocksVanillaTimeCommandsTargetingBackroomsWorlds() {
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand("/time set day", "theback:level0"));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand("/minecraft:time add 1000", "theback:poolrooms"));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand("time query daytime", "theback:level2"));
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand("/time set day", "minecraft:overworld"));
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand("/time set day", (String) null));
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand("/timer start", "theback:level0"));
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand("/say hello", "theback:level0"));

        // /execute in ... run time ...
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 run time set day", (String) null));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute as @a at @s in theback:infinite_field run minecraft:time set noon", "minecraft:overworld"));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute as @a run execute in theback:level324 run /time set 0", (String) null));
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 in minecraft:overworld run time set day", (String) null));
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in minecraft:overworld run time set day", "theback:level0"));

        // /execute ... at <player|selector> overrides execution dimension
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 at Alice run time set day",
                "minecraft:overworld",
                name -> "Alice".equals(name) ? "minecraft:overworld" : null));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 at Alice run time set day",
                "minecraft:overworld",
                name -> "Alice".equals(name) ? "theback:level0" : null));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in minecraft:overworld at Alice run time set day",
                "minecraft:overworld",
                name -> "Alice".equals(name) ? "theback:level0" : null));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 at Bob run time set day",
                "minecraft:overworld",
                name -> null));
        assertFalse(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 at @s run time set day",
                "minecraft:overworld"));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 at @s run time set day",
                "theback:level0"));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in theback:level0 at @e[type=pig] run time set day",
                "minecraft:overworld"));
        assertTrue(WorldDayShaderChannel.isBlockedTimeCommand(
                "/execute in minecraft:overworld at @a run time set day",
                "theback:level0"));
    }
}
