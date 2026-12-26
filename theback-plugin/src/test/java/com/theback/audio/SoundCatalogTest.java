package com.theback.audio;

import com.theback.audio.AmbienceScheduler.ActiveLoop;
import com.theback.audio.AmbienceScheduler.AmbienceContext;
import com.theback.audio.AmbienceScheduler.LoopCommand;
import com.theback.audio.AmbienceScheduler.LoopCommand.Action;
import com.theback.audio.AmbienceScheduler.LoopSpec;
import com.theback.audio.AmbienceScheduler.PlayerSnapshot;
import com.theback.audio.AmbienceScheduler.Vec3;
import com.theback.flicker.FixtureIndex;
import com.theback.flicker.FixtureType;
import com.theback.flicker.FlickerEngine;
import com.theback.flicker.FlickerEngine.FixtureWorldAdapter;
import com.theback.flicker.FlickerEngine.PlayerChunkRef;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import com.theback.light.LightLeaseRegistry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import com.theback.light.LightLeaseRegistry.BlockSnapshot;
import com.theback.light.LightLeaseRegistry.LightWorldAdapter;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoundCatalogTest {
    private static final float EPS = 1e-5f;
    private static final double DEPS = 1e-6;

    @Test
    void loadBundledContainsAll65KeysAndExcludedOverworldReplays() {
        SoundCatalog catalog = SoundCatalog.loadBundled();

        assertEquals(65, catalog.size());
        assertEquals(SoundCatalog.EXPECTED_EVENT_COUNT, catalog.keys().size());
        assertEquals(SoundCatalog.REQUIRED_EVENT_KEYS, catalog.keys());

        assertFalse(catalog.hasKey("vanilla_wood_step"));
        assertFalse(catalog.hasKey("vanilla_copper_step"));
        assertFalse(catalog.hasKey("vanilla_stone_step"));
        assertTrue(catalog.hasKey("theback:ambience"));
        assertEquals(Key.key("theback", "ambience"), catalog.key("ambience"));
        assertEquals(Key.key("theback", "ambience"), catalog.key("theback:ambience"));
    }

    @Test
    void all14LoopingTracksAndFallingHaveAtLeast10Ticks() {
        SoundCatalog catalog = SoundCatalog.loadBundled();

        List<String> required = List.of(
                "ambience",
                "water_pipe",
                "gas_pipe",
                "level2_warp_creaking_loop",
                "poolrooms_ambience_noon",
                "poolrooms_ambience_sunset",
                "smiler_laugh",
                "smiler_glitch",
                "infinite_grass_ambience",
                "wind_tunnel_ambience",
                "fluorescent_light",
                "fluorescent_light2",
                "emergency_light_alarm",
                "skinwalker_chase",
                "falling"
        );
        assertEquals(15, required.size());
        for (String track : required) {
            assertTrue(catalog.hasKey(track), "Missing required sound key: " + track);
            assertTrue(catalog.durationMs(track) > 0, "durationMs must be positive for " + track);
            assertTrue(catalog.durationTicks(track) >= 10,
                    "Expected durationTicks >= 10 for " + track + ", got " + catalog.durationTicks(track));
            assertEquals(SoundCatalog.msToTicks(catalog.durationMs(track)), catalog.durationTicks(track));
        }
    }

    @Test
    void loadFromJsonFailsClosedOnMalformedOrIncompleteCatalog() {
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson(null));
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson("   "));
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson("{not valid json"));
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson("[]"));
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson("{\"schemaVersion\":1}"));
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson(
                "{\"events\":{\"ambience\":{\"durationMs\":1000}}}"));

        // Build a complete 65-key JSON, then test missing key, extra key, and invalid duration.
        String validJson = buildValidJson(null, false, 1000);
        SoundCatalog valid = SoundCatalog.loadFromJson(validJson);
        assertEquals(65, valid.size());

        String missingOne = buildValidJson("smiler_laugh", false, 1000);
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson(missingOne));

        String withExtra = buildValidJson(null, true, 1000);
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson(withExtra));

        String badDuration = buildValidJson(null, false, 0);
        assertThrows(IllegalStateException.class, () -> SoundCatalog.loadFromJson(badDuration));

        // Duplicate normalized keys ("ambience" + "theback:ambience") must fail closed.
        String duplicateNormalized = buildValidJson(null, false, 1000)
                .replace("\"ambience\":{\"durationMs\":1000}",
                        "\"ambience\":{\"durationMs\":1000},\"theback:ambience\":{\"durationMs\":2000}");
        IllegalStateException dupEx = assertThrows(
                IllegalStateException.class, () -> SoundCatalog.loadFromJson(duplicateNormalized));
        assertTrue(dupEx.getMessage().contains("ambience"));
    }

    @Test
    void level1AndLevel2AmbienceAndPipes() {
        UUID id = UUID.randomUUID();

        Map<String, LoopSpec> l0 = AmbienceScheduler.evaluateDesiredLoops(
                snapshot(id, BackroomsLevelId.LEVEL0, 0, 21, 0), Map.of());
        assertFalse(l0.containsKey(AmbienceScheduler.TRACK_AMBIENCE));
        assertFalse(l0.containsKey(AmbienceScheduler.TRACK_WATER_PIPE));
        assertFalse(l0.containsKey(AmbienceScheduler.TRACK_GAS_PIPE));

        Map<String, LoopSpec> l1 = AmbienceScheduler.evaluateDesiredLoops(
                snapshot(id, BackroomsLevelId.LEVEL1, 5, 22, -3), Map.of());
        LoopSpec amb1 = l1.get(AmbienceScheduler.TRACK_AMBIENCE);
        assertNotNull(amb1);
        assertEquals(Sound.Source.AMBIENT, amb1.source());
        assertTrue(amb1.playerRelative());
        assertEquals(0.5f, amb1.volume(), EPS);
        assertFalse(l1.containsKey(AmbienceScheduler.TRACK_WATER_PIPE));
        assertFalse(l1.containsKey(AmbienceScheduler.TRACK_GAS_PIPE));

        Map<String, LoopSpec> l2 = AmbienceScheduler.evaluateDesiredLoops(
                snapshot(id, BackroomsLevelId.LEVEL2, 10.0, 20.0, 42.5), Map.of());
        assertTrue(l2.containsKey(AmbienceScheduler.TRACK_AMBIENCE));

        LoopSpec water = l2.get(AmbienceScheduler.TRACK_WATER_PIPE);
        assertNotNull(water);
        assertEquals(Sound.Source.AMBIENT, water.source());
        assertFalse(water.playerRelative());
        assertEquals(1.5, water.x(), DEPS);
        assertEquals(20.5, water.y(), DEPS);
        assertEquals(42.5, water.z(), DEPS);
        assertEquals(0.3f, water.volume(), EPS);

        LoopSpec gas = l2.get(AmbienceScheduler.TRACK_GAS_PIPE);
        assertNotNull(gas);
        assertEquals(Sound.Source.AMBIENT, gas.source());
        assertFalse(gas.playerRelative());
        assertEquals(1.5, gas.x(), DEPS);
        assertEquals(22.5, gas.y(), DEPS);
        assertEquals(42.5, gas.z(), DEPS);
        assertEquals(0.1f, gas.volume(), EPS);
    }

    @Test
    void level2WarpCreakingUnwindFadesByPoint01PerTickAndStops() {
        SoundCatalog catalog = SoundCatalog.loadBundled();
        AmbienceScheduler scheduler = new AmbienceScheduler(catalog, AmbienceContext.EMPTY);
        UUID id = UUID.randomUUID();

        // Active warping starts at 0.9f.
        List<LoopCommand> start = scheduler.stepPlayer(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                false, 0, LightState.ON,
                true, 0.015f, true, 0.0f,
                null, null, null, null));
        assertTrue(hasCommand(start, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));
        assertEquals(0.9f, scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING).volume(), EPS);

        // After isWarping clears with warpAngle > 0.0f, fade -0.01f/tick.
        PlayerSnapshot unwinding = new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                false, 0, LightState.ON,
                false, 0.01f, true, 0.0f,
                null, null, null, null);
        scheduler.stepPlayer(unwinding);
        ActiveLoop after1 = scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING);
        assertNotNull(after1);
        assertTrue(after1.fadingOut());
        assertEquals(0.89f, after1.volume(), EPS);

        scheduler.stepPlayer(unwinding);
        ActiveLoop after2 = scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING);
        assertNotNull(after2);
        assertEquals(0.88f, after2.volume(), EPS);

        // When warpAngle reaches 0.0f, stop immediately.
        List<LoopCommand> warpDone = scheduler.stepPlayer(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                false, 0, LightState.ON,
                false, 0.0f, true, 0.0f,
                null, null, null, null));
        assertTrue(hasCommand(warpDone, Action.STOP, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));
        assertFalse(scheduler.activeLoopsFor(id).containsKey(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));

        // If warpAngle remains positive, fading stops once volume reaches <= 0.0f (90 ticks from 0.9f).
        scheduler.stepPlayer(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                false, 0, LightState.ON,
                true, 0.02f, true, 0.0f,
                null, null, null, null));
        boolean stopped = false;
        for (int i = 0; i < 95; i++) {
            List<LoopCommand> cmds = scheduler.stepPlayer(unwinding);
            if (hasCommand(cmds, Action.STOP, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING)
                    && !hasCommand(cmds, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING)) {
                stopped = true;
                break;
            }
        }
        assertTrue(stopped, "Creaking loop must stop once faded volume reaches <= 0.0f");

        // Subsequent ticks of the same unwind must NOT restart PLAY at base volume.
        for (int i = 0; i < 10; i++) {
            List<LoopCommand> cmds = scheduler.stepPlayer(unwinding);
            assertFalse(hasCommand(cmds, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING),
                    "Creaking loop must not restart during the same unwind after fade completes (tick +" + (i + 1) + ")");
            assertFalse(hasCommand(cmds, Action.STOP, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));
            assertFalse(scheduler.activeLoopsFor(id).containsKey(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));
        }

        // A new warp clears creakingFadeCompleted and starts fresh at 0.9f.
        List<LoopCommand> newWarp = scheduler.stepPlayer(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                false, 0, LightState.ON,
                true, 0.02f, true, 0.0f,
                null, null, null, null));
        assertTrue(hasCommand(newWarp, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));
        assertEquals(0.9f, scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING).volume(), EPS);

        // Next unwind fades cleanly from 0.9f to 0.89f again.
        scheduler.stepPlayer(unwinding);
        ActiveLoop restartedFade = scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING);
        assertNotNull(restartedFade);
        assertTrue(restartedFade.fadingOut());
        assertEquals(0.89f, restartedFade.volume(), EPS);

        // Fade to STOP again, then verify warpAngle <= 0.0f clears the completed state.
        boolean stoppedAgain = false;
        for (int i = 0; i < 95; i++) {
            List<LoopCommand> cmds = scheduler.stepPlayer(unwinding);
            if (hasCommand(cmds, Action.STOP, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING)
                    && !hasCommand(cmds, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING)) {
                stoppedAgain = true;
                break;
            }
        }
        assertTrue(stoppedAgain);
        scheduler.stepPlayer(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                false, 0, LightState.ON,
                false, 0.0f, true, 0.0f,
                null, null, null, null));
        List<LoopCommand> afterReset = scheduler.stepPlayer(unwinding);
        assertTrue(hasCommand(afterReset, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));
        assertEquals(0.89f, scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING).volume(), EPS);

        // Fade to STOP again, then verify dimension change clears the completed state.
        boolean stoppedThird = false;
        for (int i = 0; i < 95; i++) {
            List<LoopCommand> cmds = scheduler.stepPlayer(unwinding);
            if (hasCommand(cmds, Action.STOP, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING)
                    && !hasCommand(cmds, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING)) {
                stoppedThird = true;
                break;
            }
        }
        assertTrue(stoppedThird);
        scheduler.stepPlayer(snapshot(id, BackroomsLevelId.LEVEL1, 0, 22, 0));
        List<LoopCommand> backInL2 = scheduler.stepPlayer(unwinding);
        assertTrue(hasCommand(backInL2, Action.PLAY, AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING));
        assertEquals(0.89f, scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING).volume(), EPS);
    }

    @Test
    void fixtureLoopsStopAndRestartWhenNearestFixtureChanges() {
        SoundCatalog catalog = SoundCatalog.loadBundled();
        AmbienceScheduler scheduler = new AmbienceScheduler(catalog, AmbienceContext.EMPTY);
        UUID id = UUID.randomUUID();

        Vec3 flA = new Vec3(2.5, 24.5, 0.5);
        Vec3 flB = new Vec3(6.5, 24.5, 0.5);
        Vec3 fl2A = new Vec3(3.5, 24.5, 1.5);
        Vec3 fl2B = new Vec3(7.5, 24.5, 1.5);
        Vec3 alarmA = new Vec3(10.5, 22.5, 0.5);
        Vec3 alarmB = new Vec3(20.5, 22.5, 0.5);

        PlayerSnapshot atA = new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                false, 0, LightState.ON, false, 0.0f, true, 0.0f,
                flA, fl2A, alarmA, null);
        List<LoopCommand> initial = scheduler.stepPlayer(atA);
        assertTrue(hasCommand(initial, Action.PLAY, AmbienceScheduler.TRACK_FLUORESCENT_LIGHT));
        assertTrue(hasCommand(initial, Action.PLAY, AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2));
        assertTrue(hasCommand(initial, Action.PLAY, AmbienceScheduler.TRACK_EMERGENCY_ALARM));

        // Same fixtures on subsequent ticks -> no STOP and no restart PLAY.
        for (int i = 0; i < 3; i++) {
            List<LoopCommand> unchanged = scheduler.stepPlayer(atA);
            assertTrue(unchanged.isEmpty(), "Expected no commands while nearest fixtures remain unchanged");
        }
        assertEquals(catalog.durationTicks(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT) - 3,
                scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT).remainingTicks());
        assertEquals(catalog.durationTicks(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2) - 3,
                scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2).remainingTicks());
        assertEquals(catalog.durationTicks(AmbienceScheduler.TRACK_EMERGENCY_ALARM) - 3,
                scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_EMERGENCY_ALARM).remainingTicks());

        // Switching all 3 nearest fixtures from A to B emits STOP then PLAY at B and resets remainingTicks.
        PlayerSnapshot atB = new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                false, 0, LightState.ON, false, 0.0f, true, 0.0f,
                flB, fl2B, alarmB, null);
        List<LoopCommand> switched = scheduler.stepPlayer(atB);

        assertStopBeforePlayAt(switched, AmbienceScheduler.TRACK_FLUORESCENT_LIGHT, 6.5, 24.0, 0.5);
        assertStopBeforePlayAt(switched, AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2, 7.5, 24.5, 1.5);
        assertStopBeforePlayAt(switched, AmbienceScheduler.TRACK_EMERGENCY_ALARM, 20.5, 22.5, 0.5);

        assertEquals(catalog.durationTicks(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT),
                scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT).remainingTicks());
        assertEquals(catalog.durationTicks(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2),
                scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2).remainingTicks());
        assertEquals(catalog.durationTicks(AmbienceScheduler.TRACK_EMERGENCY_ALARM),
                scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_EMERGENCY_ALARM).remainingTicks());

        // Staying at B keeps playing without restarting.
        assertTrue(scheduler.stepPlayer(atB).isEmpty());
    }

    private static void assertStopBeforePlayAt(
            List<LoopCommand> commands, String track, double x, double y, double z) {
        int stopIdx = -1;
        int playIdx = -1;
        LoopCommand playCmd = null;
        for (int i = 0; i < commands.size(); i++) {
            LoopCommand cmd = commands.get(i);
            if (!track.equals(cmd.track())) {
                continue;
            }
            if (cmd.action() == Action.STOP && stopIdx < 0) {
                stopIdx = i;
            } else if (cmd.action() == Action.PLAY && playIdx < 0) {
                playIdx = i;
                playCmd = cmd;
            }
        }
        assertTrue(stopIdx >= 0, "Expected STOP for " + track);
        assertTrue(playIdx > stopIdx, "Expected PLAY after STOP for " + track);
        assertNotNull(playCmd);
        assertEquals(x, playCmd.x(), DEPS);
        assertEquals(y, playCmd.y(), DEPS);
        assertEquals(z, playCmd.z(), DEPS);
    }

    @Test
    void poolroomsNoonSunsetSmilerAndOutdoorTunnelTracks() {
        UUID id = UUID.randomUUID();

        // Poolrooms noon vs sunset switch
        Map<String, LoopSpec> noon = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.POOLROOMS, 0, 106, 0,
                false, 0, LightState.ON, false, 0.0f, true, 0.0f,
                null, null, null, null), Map.of());
        assertTrue(noon.containsKey(AmbienceScheduler.TRACK_POOLROOMS_NOON));
        assertFalse(noon.containsKey(AmbienceScheduler.TRACK_POOLROOMS_SUNSET));
        assertEquals(0.5f, noon.get(AmbienceScheduler.TRACK_POOLROOMS_NOON).volume(), EPS);

        Map<String, LoopSpec> sunset = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.POOLROOMS, 0, 106, 0,
                false, 0, LightState.ON, false, 0.0f, false, 0.0f,
                null, null, null, null), Map.of());
        assertFalse(sunset.containsKey(AmbienceScheduler.TRACK_POOLROOMS_NOON));
        assertTrue(sunset.containsKey(AmbienceScheduler.TRACK_POOLROOMS_SUNSET));
        assertEquals(0.5f, sunset.get(AmbienceScheduler.TRACK_POOLROOMS_SUNSET).volume(), EPS);

        // smiler_laugh only in LEVEL1 && BLACKOUT
        Map<String, LoopSpec> l1Blackout = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL1, 0, 22, 0,
                false, 0, LightState.BLACKOUT, false, 0.0f, true, 0.0f,
                null, null, null, null), Map.of());
        assertEquals(0.5f, l1Blackout.get(AmbienceScheduler.TRACK_SMILER_LAUGH).volume(), EPS);

        Map<String, LoopSpec> l0Blackout = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                false, 0, LightState.BLACKOUT, false, 0.0f, true, 0.0f,
                null, null, null, null), Map.of());
        assertFalse(l0Blackout.containsKey(AmbienceScheduler.TRACK_SMILER_LAUGH));

        // smiler_glitch uncapped: glitchTimer + 0.1f
        Map<String, LoopSpec> glitch = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                false, 0, LightState.ON, false, 0.0f, true, 3.5f,
                null, null, null, null), Map.of());
        assertEquals(3.6f, glitch.get(AmbienceScheduler.TRACK_SMILER_GLITCH).volume(), EPS);
        assertEquals(Sound.Source.AMBIENT, glitch.get(AmbienceScheduler.TRACK_SMILER_GLITCH).source());

        // infinite_grass_ambience vs wind_tunnel_ambience
        Map<String, LoopSpec> infGrass = AmbienceScheduler.evaluateDesiredLoops(
                snapshot(id, BackroomsLevelId.INFINITE_FIELD, 0, 31, 0), Map.of());
        assertEquals(0.85f, infGrass.get(AmbienceScheduler.TRACK_INFINITE_GRASS).volume(), EPS);
        assertFalse(infGrass.containsKey(AmbienceScheduler.TRACK_WIND_TUNNEL));

        Map<String, LoopSpec> l324Surface = AmbienceScheduler.evaluateDesiredLoops(
                snapshot(id, BackroomsLevelId.LEVEL324, 0, 20.0, 0), Map.of());
        assertEquals(0.85f, l324Surface.get(AmbienceScheduler.TRACK_INFINITE_GRASS).volume(), EPS);
        assertFalse(l324Surface.containsKey(AmbienceScheduler.TRACK_WIND_TUNNEL));

        Map<String, LoopSpec> l324Tunnel = AmbienceScheduler.evaluateDesiredLoops(
                snapshot(id, BackroomsLevelId.LEVEL324, 0, 19.99, 0), Map.of());
        assertFalse(l324Tunnel.containsKey(AmbienceScheduler.TRACK_INFINITE_GRASS));
        assertEquals(0.85f, l324Tunnel.get(AmbienceScheduler.TRACK_WIND_TUNNEL).volume(), EPS);
    }

    @Test
    void fixtureLoopsDistancesBlackoutMutingAndThinTinyLookup() {
        UUID id = UUID.randomUUID();

        // fluorescent_light < 16m, pos=(cx, cy-0.5, cz), vol=0.4f
        Map<String, LoopSpec> fluorOk = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                false, 0, LightState.ON, false, 0.0f, true, 0.0f,
                new Vec3(10.5, 24.5, 0.5),
                new Vec3(5.5, 24.5, 0.5),
                new Vec3(70.5, 21.0, 0.5),
                null), Map.of());
        LoopSpec fl = fluorOk.get(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT);
        assertEquals(Sound.Source.BLOCK, fl.source());
        assertEquals(10.5, fl.x(), DEPS);
        assertEquals(24.0, fl.y(), DEPS);
        assertEquals(0.5, fl.z(), DEPS);
        assertEquals(0.4f, fl.volume(), EPS);

        LoopSpec fl2 = fluorOk.get(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2);
        assertEquals(Sound.Source.BLOCK, fl2.source());
        assertEquals(0.2f, fl2.volume(), EPS);

        LoopSpec alarm = fluorOk.get(AmbienceScheduler.TRACK_EMERGENCY_ALARM);
        assertEquals(Sound.Source.BLOCK, alarm.source());
        assertEquals(10.0f, alarm.volume(), EPS);

        // Exact boundary distances rejected (strict < 16, < 15, < 80).
        Map<String, LoopSpec> atBoundary = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                false, 0, LightState.ON, false, 0.0f, true, 0.0f,
                new Vec3(16.0, 21, 0),
                new Vec3(15.0, 21, 0),
                new Vec3(80.0, 21, 0),
                null), Map.of());
        assertFalse(atBoundary.containsKey(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT));
        assertFalse(atBoundary.containsKey(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2));
        assertFalse(atBoundary.containsKey(AmbienceScheduler.TRACK_EMERGENCY_ALARM));

        // BLACKOUT mutes fluorescent_light, fluorescent_light2, and emergency_light_alarm.
        Map<String, LoopSpec> blackout = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL1, 0, 21, 0,
                false, 0, LightState.BLACKOUT, false, 0.0f, true, 0.0f,
                new Vec3(1.5, 22.5, 0.5),
                new Vec3(1.5, 22.5, 0.5),
                new Vec3(1.5, 22.5, 0.5),
                null), Map.of());
        assertFalse(blackout.containsKey(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT));
        assertFalse(blackout.containsKey(AmbienceScheduler.TRACK_FLUORESCENT_LIGHT2));
        assertFalse(blackout.containsKey(AmbienceScheduler.TRACK_EMERGENCY_ALARM));

        // Verify FlickerEngine helper picks both THIN and TINY (nearest wins, copy excluded, non-red excluded).
        FixtureIndex index = new FixtureIndex(null);
        String l1Key = BackroomsLevelId.LEVEL1.worldKey();
        index.registerFixture(l1Key, 8, 22, 0, FixtureType.THIN_FLUORESCENT, 1, 1, 2, true, 14);
        index.registerFixture(l1Key, 4, 22, 0, FixtureType.TINY_FLUORESCENT, 3, 3, 4, true, 12);
        // Copy follower adjacent to THIN (west leader at 8,22,0): must be ignored by nearest lookup.
        index.registerFixture(l1Key, 9, 22, 0, FixtureType.THIN_FLUORESCENT, 1, 1, 2, true, 14);
        index.registerFixture(l1Key, 20, 22, 0, FixtureType.EMERGENCY_LIGHT, 5, 5, 6, false, 7);
        index.registerFixture(l1Key, 30, 22, 0, FixtureType.EMERGENCY_LIGHT, 5, 5, 6, true, 7);
        index.recomputeCopyChains(l1Key);

        FlickerEngine engine = new FlickerEngine(
                index,
                new LightLeaseRegistry(new NoOpLightAdapter()),
                new NoOpFixtureAdapter(),
                null,
                new Random(42L));

        Vec3 nearest2Tiny = AmbienceScheduler.findNearestFluorescent2Center(
                engine, BackroomsLevelId.LEVEL1, 0.5, 22.5, 0.5, AmbienceScheduler.FLUORESCENT2_MAX_DIST);
        assertEquals(new Vec3(4.5, 22.5, 0.5), nearest2Tiny);

        Vec3 nearest2Thin = AmbienceScheduler.findNearestFluorescent2Center(
                engine, BackroomsLevelId.LEVEL1, 10.5, 22.5, 0.5, AmbienceScheduler.FLUORESCENT2_MAX_DIST);
        assertEquals(new Vec3(8.5, 22.5, 0.5), nearest2Thin);

        // Only the red emergency light at x=30 matches (white at x=20 ignored).
        Vec3 nearestAlarm = AmbienceScheduler.findNearestEmergencyAlarmCenter(
                engine, BackroomsLevelId.LEVEL1, 0.5, 22.5, 0.5, AmbienceScheduler.EMERGENCY_ALARM_MAX_DIST);
        assertEquals(new Vec3(30.5, 22.5, 0.5), nearestAlarm);
    }

    @Test
    void skinwalkerChaseOnlyInLevel0() {
        UUID id = UUID.randomUUID();
        Vec3 swPos = new Vec3(12.0, 21.0, -7.0);

        Map<String, LoopSpec> l0 = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                false, 0, LightState.ON, false, 0.0f, true, 0.0f,
                null, null, null, swPos), Map.of());
        LoopSpec chase = l0.get(AmbienceScheduler.TRACK_SKINWALKER_CHASE);
        assertNotNull(chase);
        assertEquals(Sound.Source.HOSTILE, chase.source());
        assertFalse(chase.playerRelative());
        assertEquals(12.0, chase.x(), DEPS);
        assertEquals(21.0, chase.y(), DEPS);
        assertEquals(-7.0, chase.z(), DEPS);
        assertEquals(100.0f, chase.volume(), EPS);

        Map<String, LoopSpec> l1 = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL1, 0, 21, 0,
                false, 0, LightState.ON, false, 0.0f, true, 0.0f,
                null, null, null, swPos), Map.of());
        assertFalse(l1.containsKey(AmbienceScheduler.TRACK_SKINWALKER_CHASE));
    }

    @Test
    void mutesAllLoopsDuringCutsceneAndOverlayStates1345() {
        SoundCatalog catalog = SoundCatalog.loadBundled();
        AmbienceScheduler scheduler = new AmbienceScheduler(catalog, AmbienceContext.EMPTY);
        UUID id = UUID.randomUUID();

        // Start active loops in LEVEL2.
        List<LoopCommand> initial = scheduler.stepPlayer(snapshot(id, BackroomsLevelId.LEVEL2, 0, 20, 0));
        assertEquals(3, initial.size());

        // Cutscene mutes everything immediately.
        List<LoopCommand> cutsceneStop = scheduler.stepPlayer(new PlayerSnapshot(
                id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                true, 0, LightState.ON, false, 0.0f, true, 0.0f,
                null, null, null, null));
        assertEquals(3, cutsceneStop.size());
        assertTrue(cutsceneStop.stream().allMatch(c -> c.action() == Action.STOP));
        assertEquals(0, scheduler.trackedPlayerCount());

        for (int ov : Set.of(1, 3, 4, 5)) {
            assertTrue(AmbienceScheduler.shouldMuteAll(BackroomsLevelId.LEVEL2, false, ov));
            Map<String, LoopSpec> muted = AmbienceScheduler.evaluateDesiredLoops(new PlayerSnapshot(
                    id, BackroomsLevelId.LEVEL2, 0, 20, 0,
                    false, ov, LightState.ON, false, 0.0f, true, 1.0f,
                    new Vec3(1, 20, 0), new Vec3(1, 20, 0), new Vec3(1, 20, 0), null), Map.of());
            assertTrue(muted.isEmpty(), "Expected all loops muted for overlayState=" + ov);
        }

        for (int ov : Set.of(0, 2, 6, 7)) {
            assertFalse(AmbienceScheduler.shouldMuteAll(BackroomsLevelId.LEVEL2, false, ov));
        }
    }

    @Test
    void dimensionChangeStopsAllPreviousLevelTracks() {
        SoundCatalog catalog = SoundCatalog.loadBundled();
        AmbienceScheduler scheduler = new AmbienceScheduler(catalog, AmbienceContext.EMPTY);
        UUID id = UUID.randomUUID();

        scheduler.stepPlayer(snapshot(id, BackroomsLevelId.LEVEL2, 0, 20, 0));
        assertEquals(Set.of("ambience", "water_pipe", "gas_pipe"), scheduler.activeLoopsFor(id).keySet());

        // LEVEL2 -> LEVEL1 stops all previous tracks (including ambience) before starting LEVEL1 ambience.
        List<LoopCommand> l2ToL1 = scheduler.stepPlayer(snapshot(id, BackroomsLevelId.LEVEL1, 0, 22, 0));
        assertTrue(hasCommand(l2ToL1, Action.STOP, "ambience"));
        assertTrue(hasCommand(l2ToL1, Action.STOP, "water_pipe"));
        assertTrue(hasCommand(l2ToL1, Action.STOP, "gas_pipe"));
        assertTrue(hasCommand(l2ToL1, Action.PLAY, "ambience"));
        assertEquals(Set.of("ambience"), scheduler.activeLoopsFor(id).keySet());

        // Leaving Backrooms to OVERWORLD stops remaining tracks and cleans up maps.
        List<LoopCommand> toOverworld = scheduler.stepPlayer(snapshot(id, BackroomsLevelId.OVERWORLD, 0, 70, 0));
        assertEquals(1, toOverworld.size());
        assertEquals(Action.STOP, toOverworld.get(0).action());
        assertEquals("ambience", toOverworld.get(0).track());
        assertEquals(0, scheduler.trackedPlayerCount());
        assertEquals(0, scheduler.trackedLevelCount());
    }

    @Test
    void retriggersExactlyTwoTicksBeforeDurationExpires() {
        SoundCatalog catalog = SoundCatalog.loadBundled();
        AmbienceScheduler scheduler = new AmbienceScheduler(catalog, AmbienceContext.EMPTY);
        UUID id = UUID.randomUUID();
        int gasTicks = catalog.durationTicks(AmbienceScheduler.TRACK_GAS_PIPE);
        PlayerSnapshot snap = snapshot(id, BackroomsLevelId.LEVEL2, 0, 20, 0);

        List<LoopCommand> first = scheduler.stepPlayer(snap);
        assertTrue(hasCommand(first, Action.PLAY, AmbienceScheduler.TRACK_GAS_PIPE));
        assertEquals(gasTicks, scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_GAS_PIPE).remainingTicks());

        // Ticks until remainingTicks == 3 must NOT re-trigger gas_pipe.
        for (int remaining = gasTicks - 1; remaining > AmbienceScheduler.RETRIGGER_LEAD_TICKS; remaining--) {
            List<LoopCommand> cmds = scheduler.stepPlayer(snap);
            assertFalse(hasCommand(cmds, Action.PLAY, AmbienceScheduler.TRACK_GAS_PIPE),
                    "Should not re-trigger gas_pipe at remainingTicks=" + remaining);
            assertEquals(remaining,
                    scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_GAS_PIPE).remainingTicks());
        }

        // Exactly at remainingTicks == 2 (RETRIGGER_LEAD_TICKS), re-trigger PLAY and reset duration.
        List<LoopCommand> retrigger = scheduler.stepPlayer(snap);
        assertTrue(hasCommand(retrigger, Action.PLAY, AmbienceScheduler.TRACK_GAS_PIPE));
        assertEquals(gasTicks, scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_GAS_PIPE).remainingTicks());
    }

    @Test
    void fluorescent2QueriedInLevel2AndPoolroomsAndSkippedOnBlackoutOrOverworld() {
        for (BackroomsLevelId level : List.of(
                BackroomsLevelId.LEVEL0,
                BackroomsLevelId.LEVEL1,
                BackroomsLevelId.LEVEL2,
                BackroomsLevelId.POOLROOMS,
                BackroomsLevelId.LEVEL324,
                BackroomsLevelId.INFINITE_FIELD
        )) {
            assertTrue(AmbienceScheduler.shouldQueryFluorescent2(level),
                    "Expected fluorescent_light2 query enabled for " + level);
        }
        assertFalse(AmbienceScheduler.shouldQueryFluorescent2(BackroomsLevelId.OVERWORLD));
        assertFalse(AmbienceScheduler.shouldQueryFluorescent2(null));

        Vec3 marker = new Vec3(4.5, 22.5, 6.5);
        int[] queryCalls = {0};
        AmbienceContext ctx = new AmbienceContext() {
            @Override
            public Vec3 nearestFluorescent2Center(
                    BackroomsLevelId level, double px, double py, double pz, double maxDist) {
                queryCalls[0]++;
                assertEquals(AmbienceScheduler.FLUORESCENT2_MAX_DIST, maxDist, DEPS);
                return (level == BackroomsLevelId.LEVEL2 || level == BackroomsLevelId.POOLROOMS) ? marker : null;
            }
        };

        assertEquals(marker, AmbienceScheduler.resolveFluorescent2Center(
                ctx, BackroomsLevelId.LEVEL2, 0, 20, 0, LightState.ON));
        assertEquals(marker, AmbienceScheduler.resolveFluorescent2Center(
                ctx, BackroomsLevelId.POOLROOMS, 0, 106, 0, LightState.ON));
        assertEquals(2, queryCalls[0]);

        // Blackout and Overworld must short-circuit without querying.
        assertEquals(null, AmbienceScheduler.resolveFluorescent2Center(
                ctx, BackroomsLevelId.LEVEL2, 0, 20, 0, LightState.BLACKOUT));
        assertEquals(null, AmbienceScheduler.resolveFluorescent2Center(
                ctx, BackroomsLevelId.OVERWORLD, 0, 70, 0, LightState.ON));
        assertEquals(2, queryCalls[0]);
    }

    @Test
    void smilerGlitchAndCreakingFadeRetriggerOnSteppedVolumeChanges() {
        SoundCatalog catalog = SoundCatalog.loadBundled();
        AmbienceScheduler scheduler = new AmbienceScheduler(catalog, AmbienceContext.EMPTY);
        UUID id = UUID.randomUUID();

        // Drive smiler_glitch from tick 1 (1/80 = 0.0125 -> vol 0.1125) to tick 80 (1.0 -> vol 1.1).
        List<Float> glitchPlayVolumes = new java.util.ArrayList<>();
        for (int t = 1; t <= 80; t++) {
            float glitch = t / 80.0f;
            List<LoopCommand> cmds = scheduler.stepPlayer(new PlayerSnapshot(
                    id, BackroomsLevelId.LEVEL0, 0, 21, 0,
                    false, 0, LightState.ON, false, 0.0f, true, glitch,
                    null, null, null, null));
            int stopIdx = -1;
            int playIdx = -1;
            for (int i = 0; i < cmds.size(); i++) {
                LoopCommand cmd = cmds.get(i);
                if (!AmbienceScheduler.TRACK_SMILER_GLITCH.equals(cmd.track())) {
                    continue;
                }
                if (cmd.action() == Action.STOP) {
                    stopIdx = i;
                } else if (cmd.action() == Action.PLAY) {
                    playIdx = i;
                    glitchPlayVolumes.add(cmd.volume());
                }
            }
            if (t > 1 && playIdx >= 0) {
                assertTrue(stopIdx >= 0 && stopIdx < playIdx,
                        "Expected STOP before stepped PLAY re-trigger at t=" + t);
            }
        }
        // Must NOT stay stuck at initial 0.1125f across the 14.5s loop.
        assertTrue(glitchPlayVolumes.size() >= 4,
                "Expected stepped re-triggers during 80t smiler_glitch ramp, got " + glitchPlayVolumes);
        assertEquals(0.1125f, glitchPlayVolumes.get(0), EPS);
        assertTrue(glitchPlayVolumes.get(glitchPlayVolumes.size() - 1) >= 0.85f,
                "Expected smiler_glitch playing volume to crescendo >= 0.85f, got " + glitchPlayVolumes);
        assertEquals(glitchPlayVolumes.get(glitchPlayVolumes.size() - 1),
                scheduler.activeLoopsFor(id).get(AmbienceScheduler.TRACK_SMILER_GLITCH).playingVolume(), EPS);

        // Drive level2_warp_creaking_loop unwind (0.9 -> 0.3 over 60t) and verify stepped fade re-triggers.
        UUID id2 = UUID.randomUUID();
        scheduler.stepPlayer(new PlayerSnapshot(
                id2, BackroomsLevelId.LEVEL2, 0, 20, 0,
                false, 0, LightState.ON, true, 0.02f, true, 0.0f,
                null, null, null, null));
        List<Float> creakFadePlays = new java.util.ArrayList<>();
        for (int t = 1; t <= 60; t++) {
            List<LoopCommand> cmds = scheduler.stepPlayer(new PlayerSnapshot(
                    id2, BackroomsLevelId.LEVEL2, 0, 20, 0,
                    false, 0, LightState.ON, false, 0.01f, true, 0.0f,
                    null, null, null, null));
            int stopIdx = -1;
            int playIdx = -1;
            for (int i = 0; i < cmds.size(); i++) {
                LoopCommand cmd = cmds.get(i);
                if (!AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING.equals(cmd.track())) {
                    continue;
                }
                if (cmd.action() == Action.STOP) {
                    stopIdx = i;
                } else if (cmd.action() == Action.PLAY) {
                    playIdx = i;
                    creakFadePlays.add(cmd.volume());
                }
            }
            if (playIdx >= 0) {
                assertTrue(stopIdx >= 0 && stopIdx < playIdx,
                        "Expected STOP before stepped fade PLAY at unwind tick " + t);
            }
        }
        assertEquals(2, creakFadePlays.size(),
                "Expected 2 stepped fade PLAY updates (~0.64f, ~0.38f) over 60t unwind, got " + creakFadePlays);
        assertEquals(0.64f, creakFadePlays.get(0), 1e-3f);
        assertEquals(0.38f, creakFadePlays.get(1), 1e-3f);
    }

    private static PlayerSnapshot snapshot(UUID id, BackroomsLevelId level, double x, double y, double z) {
        return new PlayerSnapshot(
                id, level, x, y, z,
                false, 0, LightState.ON,
                false, 0.0f, true, 0.0f,
                null, null, null, null);
    }

    private static boolean hasCommand(List<LoopCommand> commands, Action action, String track) {
        for (LoopCommand cmd : commands) {
            if (cmd.action() == action && cmd.track().equals(track)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void creakingVolumeRestoresWhenNewWarpStartsDuringUnwind() {
        SoundCatalog catalog = SoundCatalog.loadBundled();
        AmbienceScheduler scheduler = new AmbienceScheduler(catalog, new AmbienceScheduler.AmbienceContext() {});
        UUID playerId = UUID.randomUUID();

        // Start warp -> plays creaking at CREAKING_BASE_VOLUME (0.9f).
        List<LoopCommand> startCmds = scheduler.stepPlayer(new PlayerSnapshot(
                playerId, BackroomsLevelId.LEVEL2, 0.0, 20.0, 0.0,
                false, 0, LightState.ON, true, 12.0f,
                false, 0.0f, null, null, null, null
        ));
        assertTrue(startCmds.stream().anyMatch(c ->
                c.action() == LoopCommand.Action.PLAY
                        && AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING.equals(c.track())
                        && Math.abs(c.volume() - AmbienceScheduler.CREAKING_BASE_VOLUME) < 1.0e-5f));

        // Unwind for 26 ticks so playback volume drops from 0.9f to 0.64f.
        boolean sawFadedReplay = false;
        for (int t = 0; t < 26; t++) {
            List<LoopCommand> cmds = scheduler.stepPlayer(new PlayerSnapshot(
                    playerId, BackroomsLevelId.LEVEL2, 0.0, 20.0, 0.0,
                    false, 0, LightState.ON, false, 12.0f,
                    false, 0.0f, null, null, null, null
            ));
            if (cmds.stream().anyMatch(c ->
                    c.action() == LoopCommand.Action.PLAY
                            && AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING.equals(c.track())
                            && c.volume() < 0.70f)) {
                sawFadedReplay = true;
            }
        }
        assertTrue(sawFadedReplay, "Expected creaking fade replay during 26-tick unwind");

        // Immediately start another warp: fadingOut() becomes false and volume must restore to 0.9f.
        List<LoopCommand> restartCmds = scheduler.stepPlayer(new PlayerSnapshot(
                playerId, BackroomsLevelId.LEVEL2, 0.0, 20.0, 0.0,
                false, 0, LightState.ON, true, 12.0f,
                false, 0.0f, null, null, null, null
        ));
        assertTrue(restartCmds.stream().anyMatch(c ->
                        c.action() == LoopCommand.Action.STOP
                                && AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING.equals(c.track())),
                "Expected stop of faded creaking loop when new warp starts");
        assertTrue(restartCmds.stream().anyMatch(c ->
                        c.action() == LoopCommand.Action.PLAY
                                && AmbienceScheduler.TRACK_LEVEL2_WARP_CREAKING.equals(c.track())
                                && Math.abs(c.volume() - AmbienceScheduler.CREAKING_BASE_VOLUME) < 1.0e-5f),
                "Expected creaking replay at base volume 0.9f when new warp starts during unwind");
    }

    private static String buildValidJson(String omitKey, boolean addExtra, int durationMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"schemaVersion\":1,\"events\":{");
        boolean first = true;
        for (String key : SoundCatalog.REQUIRED_EVENT_KEYS) {
            if (key.equals(omitKey)) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(key).append("\":{\"durationMs\":").append(durationMs).append('}');
        }
        if (addExtra) {
            sb.append(",\"unexpected_extra\":{\"durationMs\":").append(durationMs).append('}');
        }
        sb.append("}}");
        return sb.toString();
    }

    private static final class NoOpLightAdapter implements LightWorldAdapter {
        @Override
        public BlockSnapshot readBlock(BlockKey key) {
            return BlockSnapshot.air();
        }

        @Override
        public void setLightBlock(BlockKey key, int level, boolean waterlogged) {
        }

        @Override
        public void restoreBlock(BlockKey key, BlockSnapshot original) {
        }
    }

    private static final class NoOpFixtureAdapter implements FixtureWorldAdapter {
        @Override
        public void setBlockCarrierState(String worldKey, int x, int y, int z, int stateId) {
        }

        @Override
        public void setDisplayModelState(String worldKey, int x, int y, int z, int stateId) {
        }

        @Override
        public void emitLightBlink(String worldKey, int x, int y, int z, double maxDistance, float volume, float pitch) {
        }

        @Override
        public boolean isAdjacentRedstonePowered(String worldKey, int x, int y, int z) {
            return false;
        }

        @Override
        public List<PlayerChunkRef> getOnlinePlayers() {
            return List.of();
        }

        @Override
        public void syncWorldLightState(String worldKey, LightState state) {
        }
    }
}
