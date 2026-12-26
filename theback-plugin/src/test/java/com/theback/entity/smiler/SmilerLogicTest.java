package com.theback.entity.smiler;

import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmilerLogicTest {

    @Test
    void fadeInAndZeroPaddedModelAndCmdMapping() {
        SmilerInstance smiler = new SmilerInstance(1, 0.0, 22.0, 0.0);
        assertEquals(0, smiler.getAge());
        assertEquals(100, smiler.getLiveTime());
        assertEquals(20, smiler.getFinalTicks());
        assertEquals(0.0f, smiler.getOpacity(), 1e-6f);
        assertEquals(0, smiler.getAlphaFrame());
        assertFalse(smiler.isDisappearing());
        assertFalse(smiler.isDiscarded());

        int prevFrame = 0;
        for (int t = 1; t <= 30; t++) {
            smiler.tickLifecycle(true, false);
            float expectedOpacity = Math.min((float) t / 30.0f, 1.0f);
            assertEquals(expectedOpacity, smiler.getOpacity(), 1e-6f, "opacity at tick " + t);
            assertEquals(expectedOpacity, smiler.getMaxOpacity(), 1e-6f, "maxOpacity at tick " + t);
            int frame = smiler.getAlphaFrame();
            assertEquals(Math.clamp((int) Math.ceil(expectedOpacity * 10.0f), 1, 10), frame);
            assertTrue(frame >= prevFrame && frame >= 1 && frame <= 10);
            prevFrame = frame;
        }
        assertEquals(1.0f, smiler.getOpacity(), 1e-6f);
        assertEquals(10, smiler.getAlphaFrame());

        // Empty threshold boundary
        assertEquals(0, SmilerInstance.opacityToAlphaFrame(0.0f));
        assertEquals(0, SmilerInstance.opacityToAlphaFrame(0.01f));
        assertEquals(0, SmilerInstance.opacityToAlphaFrame(-0.5f));
        assertEquals(0, SmilerInstance.opacityToAlphaFrame(Float.NaN));
        assertEquals(1, SmilerInstance.opacityToAlphaFrame(0.011f));
        assertEquals(10, SmilerInstance.opacityToAlphaFrame(1.0f));

        // Exhaustive check of zero-padded model IDs and legacy CMD 1101..1130
        int expectedCmd = 1101;
        for (int variant = 1; variant <= 3; variant++) {
            for (int frame = 1; frame <= 10; frame++) {
                String pad = frame < 10 ? "0" + frame : String.valueOf(frame);
                assertEquals("theback:smiler_" + variant + "_a" + pad, SmilerInstance.modelId(variant, frame));
                assertEquals(expectedCmd, SmilerInstance.legacyCustomModelData(variant, frame));
                expectedCmd++;
            }
        }
        assertEquals(1131, expectedCmd);

        assertThrows(IllegalArgumentException.class, () -> SmilerInstance.modelId(0, 1));
        assertThrows(IllegalArgumentException.class, () -> SmilerInstance.modelId(4, 1));
        assertThrows(IllegalArgumentException.class, () -> SmilerInstance.legacyCustomModelData(1, 0));
        assertThrows(IllegalArgumentException.class, () -> SmilerInstance.legacyCustomModelData(1, 11));
    }

    @Test
    void fadeOutSnapsFromOneToNineteenThirtiethsAndDiscardsAtZero() {
        SmilerInstance smiler = new SmilerInstance(2, 0.0, 22.0, 0.0);
        for (int t = 1; t <= 30; t++) {
            smiler.tickLifecycle(true, false);
        }
        assertEquals(1.0f, smiler.getOpacity(), 1e-6f);
        assertEquals(1.0f, smiler.getMaxOpacity(), 1e-6f);

        // Tick 1 of fade-out: snaps from 1.0 -> 19/30
        smiler.tickLifecycle(true, true);
        assertTrue(smiler.isDisappearing());
        assertEquals(19, smiler.getFinalTicks());
        assertEquals(19.0f / 30.0f, smiler.getOpacity(), 1e-6f);
        assertFalse(smiler.isDiscarded());

        // Remaining 18 ticks keep it alive
        for (int remaining = 18; remaining >= 1; remaining--) {
            smiler.tickLifecycle(true, false);
            assertEquals(remaining, smiler.getFinalTicks());
            assertEquals((float) remaining / 30.0f, smiler.getOpacity(), 1e-6f);
            assertFalse(smiler.isDiscarded());
        }

        // Tick 20 of fade-out: finalTicks -> 0, discarded
        smiler.tickLifecycle(true, false);
        assertEquals(0, smiler.getFinalTicks());
        assertEquals(0.0f, smiler.getOpacity(), 1e-6f);
        assertEquals(0, smiler.getAlphaFrame());
        assertTrue(smiler.isDiscarded());

        // Partial fade-in interrupted by disappear preserves maxOpacity
        SmilerInstance partial = new SmilerInstance(3, 0.0, 22.0, 0.0);
        for (int t = 1; t <= 15; t++) {
            partial.tickLifecycle(true, false);
        }
        assertEquals(0.5f, partial.getMaxOpacity(), 1e-6f);
        partial.startDisappearing();
        partial.tickLifecycle(true, false);
        assertEquals((19.0f / 30.0f) * 0.5f, partial.getOpacity(), 1e-6f);
    }

    @Test
    void stareDispelUsesExactDotProductAtTenMeters() {
        // Player eyes at (0, 23.7, 0) looking straight along +Z toward Smiler eye (0, 22.0 + 1.7, 10) = (0, 23.7, 10)
        double smilerX = 0.0;
        double smilerY = 22.0;
        double smilerZ = 10.0;
        double eyeX = 0.0;
        double eyeY = 23.7;
        double eyeZ = 0.0;

        // At 10m, threshold = 1.0 - 0.35 / 10.0 = 0.965
        assertTrue(SmilerInstance.shouldDispel(
                0.0, 0.0, 1.0, eyeX, eyeY, eyeZ, smilerX, smilerY, smilerZ, true, true));

        // Flashlight OFF does NOT dispel
        assertFalse(SmilerInstance.shouldDispel(
                0.0, 0.0, 1.0, eyeX, eyeY, eyeZ, smilerX, smilerY, smilerZ, true, false));

        // 25 degrees off (cos(25 deg) ~= 0.9063 < 0.965) does NOT dispel even with flashlight ON
        double rad25 = Math.toRadians(25.0);
        assertFalse(SmilerInstance.shouldDispel(
                Math.sin(rad25), 0.0, Math.cos(rad25), eyeX, eyeY, eyeZ, smilerX, smilerY, smilerZ, true, true));

        // !canSee does NOT dispel
        assertFalse(SmilerInstance.shouldDispel(
                0.0, 0.0, 1.0, eyeX, eyeY, eyeZ, smilerX, smilerY, smilerZ, false, true));

        // 15 degrees off (cos(15 deg) ~= 0.9659 > 0.965) DOES dispel with flashlight ON & LOS
        double rad15 = Math.toRadians(15.0);
        assertTrue(SmilerInstance.shouldDispel(
                Math.sin(rad15), 0.0, Math.cos(rad15), eyeX, eyeY, eyeZ, smilerX, smilerY, smilerZ, true, true));

        // Zero-distance guard returns false cleanly (no NaN)
        assertFalse(SmilerInstance.isPlayerStaring(
                0.0, 0.0, 1.0, 0.0, 23.7, 10.0, smilerX, smilerY, smilerZ, true));
    }

    @Test
    void glitchRampDamageStartsAtTick20AndStopsImmediatelyBelowPoint25() {
        int tick = 0;
        // Ramp up 1..19: no damage
        for (int expected = 1; expected <= 19; expected++) {
            SmilerManager.GlitchStepResult res = SmilerManager.stepGlitch(tick, true);
            tick = res.nextTick();
            assertEquals(expected, tick);
            assertEquals(expected / 80.0f, res.glitchTimer(), 1e-6f);
            assertFalse(res.shouldDamage(), "Should not damage at tick " + expected);
        }

        // Tick 20 (0.25f): damage starts
        SmilerManager.GlitchStepResult at20 = SmilerManager.stepGlitch(tick, true);
        assertEquals(20, at20.nextTick());
        assertEquals(0.25f, at20.glitchTimer(), 1e-6f);
        assertTrue(at20.shouldDamage());

        // Ramp all the way to 80 and clamp at 80
        tick = at20.nextTick();
        for (int i = 21; i <= 85; i++) {
            SmilerManager.GlitchStepResult res = SmilerManager.stepGlitch(tick, true);
            tick = res.nextTick();
            assertEquals(Math.min(i, 80), tick);
            assertTrue(res.shouldDamage());
        }
        assertEquals(80, tick);

        // Decay from 80 -> 20: damage remains active while glitchTimer >= 0.25f
        for (int expected = 79; expected >= 20; expected--) {
            SmilerManager.GlitchStepResult res = SmilerManager.stepGlitch(tick, false);
            tick = res.nextTick();
            assertEquals(expected, tick);
            assertTrue(res.shouldDamage(), "Damage active at tick " + expected);
        }

        // Decay from 20 -> 19 (0.2375f < 0.25f): damage stops IMMEDIATELY (no inverted 0.75f latch!)
        SmilerManager.GlitchStepResult at19 = SmilerManager.stepGlitch(tick, false);
        assertEquals(19, at19.nextTick());
        assertEquals(19.0f / 80.0f, at19.glitchTimer(), 1e-6f);
        assertFalse(at19.shouldDamage());

        // Decay to 0 clamps cleanly at 0
        SmilerManager.GlitchStepResult at0 = SmilerManager.stepGlitch(0, false);
        assertEquals(0, at0.nextTick());
        assertEquals(0.0f, at0.glitchTimer(), 1e-6f);
        assertFalse(at0.shouldDamage());
    }

    @Test
    void level324SpawnEligibilityAndLevel1DiscardAndHeightConstants() {
        assertEquals(80, SmilerManager.LEVEL324_SPAWN_DELAY_TICKS);

        // Eligible: distSq > 10000 && y > 60
        assertTrue(SmilerManager.isEligibleLevel324SpawnPos(101.0, 64.0, 0.0));
        assertTrue(SmilerManager.isEligibleLevel324SpawnPos(0.0, 61.0, 101.0));

        // Rejected: distSq == 10000 exactly or < 10000
        assertFalse(SmilerManager.isEligibleLevel324SpawnPos(100.0, 64.0, 0.0));
        assertFalse(SmilerManager.isEligibleLevel324SpawnPos(50.0, 64.0, 50.0));

        // Rejected: y <= 60 even when distSq > 10000
        assertFalse(SmilerManager.isEligibleLevel324SpawnPos(200.0, 60.0, 0.0));
        assertFalse(SmilerManager.isEligibleLevel324SpawnPos(200.0, 20.0, 0.0));

        // Level 1 discards on any lightState != BLACKOUT
        assertFalse(SmilerManager.shouldDiscardForLightState(BackroomsLevelId.LEVEL1, LightState.BLACKOUT));
        assertTrue(SmilerManager.shouldDiscardForLightState(BackroomsLevelId.LEVEL1, LightState.ON));
        assertTrue(SmilerManager.shouldDiscardForLightState(BackroomsLevelId.LEVEL1, LightState.OFF));
        assertTrue(SmilerManager.shouldDiscardForLightState(BackroomsLevelId.LEVEL1, LightState.FLICKER));
        assertFalse(SmilerManager.shouldDiscardForLightState(BackroomsLevelId.LEVEL324, LightState.ON));

        // Exact display center (y + 1.375) and eye height (y + 1.7)
        assertEquals(1.375, SmilerInstance.DISPLAY_CENTER_Y_OFFSET, 1e-9);
        assertEquals(1.7, SmilerInstance.EYE_HEIGHT_OFFSET, 1e-9);
        assertEquals(23.375, SmilerInstance.displayCenterY(22.0), 1e-9);
        assertEquals(23.7, SmilerInstance.eyeY(22.0), 1e-9);

        // Spawn offset is 14m horizontal and block-centered so worst-case diagonals stay inside keep-alive range
        double[] spawnPos = SmilerManager.computeSpawnPosition(10.0, 22.0, 5.0, 0.0);
        assertEquals(10.5, spawnPos[0], 1e-9);
        assertEquals(22.0, spawnPos[1], 1e-9);
        assertEquals(19.5, spawnPos[2], 1e-9);
        assertTrue(SmilerInstance.isInKeepAliveRange(10.0, 22.0, 5.0, spawnPos[0], spawnPos[1], spawnPos[2]));

        // Worst-case fractional player position on 45-degree diagonal stays inside the 15m keep-alive sphere
        double[] diagSpawn = SmilerManager.computeSpawnPosition(10.01, 22.0, 5.01, Math.PI / 4.0);
        assertTrue(SmilerInstance.isInKeepAliveRange(10.01, 22.0, 5.01, diagSpawn[0], diagSpawn[1], diagSpawn[2]));
    }

    @Test
    void glitchOwnershipRelinquishesWhenExternalWriterChangesTimer() {
        SmilerManager.GlitchOwnershipTracker tracker = new SmilerManager.GlitchOwnershipTracker();
        UUID playerId = UUID.randomUUID();

        // External writer already owns a positive glitchTimer: do not acquire or overwrite
        assertEquals(SmilerManager.GlitchWriteDecision.RELINQUISH,
                tracker.evaluateWrite(playerId, 0.75f, 0.0125f));
        assertFalse(tracker.isOwned(playerId));

        // Clean channel (null or 0.0f): Smiler acquires and records writes
        assertEquals(SmilerManager.GlitchWriteDecision.ACQUIRE_AND_WRITE,
                tracker.evaluateWrite(playerId, null, 0.25f));
        tracker.recordWrite(playerId, 0.25f);
        assertTrue(tracker.isOwned(playerId));
        assertEquals(0.25f, tracker.lastWritten(playerId));

        // Unchanged value skips write
        assertEquals(SmilerManager.GlitchWriteDecision.SKIP_UNCHANGED,
                tracker.evaluateWrite(playerId, 0.25f, 0.25f));

        // Matching previous value allows continued ramp write
        assertEquals(SmilerManager.GlitchWriteDecision.WRITE,
                tracker.evaluateWrite(playerId, 0.25f, 0.2625f));
        tracker.recordWrite(playerId, 0.2625f);

        // Mid-ramp external modification relinquishes ownership immediately
        assertEquals(SmilerManager.GlitchWriteDecision.RELINQUISH,
                tracker.evaluateWrite(playerId, 0.90f, 0.275f));
        assertFalse(tracker.isOwned(playerId));
        assertNull(tracker.lastWritten(playerId));

        // Decay-to-0 / reset after external modification must NOT zero out the channel
        tracker.recordWrite(playerId, 0.40f);
        assertFalse(tracker.releaseForReset(playerId, 0.85f));
        assertFalse(tracker.isOwned(playerId));
        assertNull(tracker.lastWritten(playerId));

        // Decay-to-0 / reset when Smiler's value is still intact MUST zero out the channel
        tracker.recordWrite(playerId, 0.125f);
        assertTrue(tracker.releaseForReset(playerId, 0.125f));
        assertFalse(tracker.isOwned(playerId));
        assertNull(tracker.lastWritten(playerId));

        // Missing state (null existing) during reset does not write
        tracker.recordWrite(playerId, 0.125f);
        assertFalse(tracker.releaseForReset(playerId, null));
        assertFalse(tracker.isOwned(playerId));
    }

    @Test
    void naturalLiveTimeExpirationTransitionsToDisappearingThenDiscardsAfter20Ticks() {
        SmilerInstance smiler = new SmilerInstance(1, 0.0, 22.0, 0.0);
        assertEquals(100, smiler.getLiveTime());
        assertEquals(20, smiler.getFinalTicks());

        // Ticks 1..100: liveTime drains 100 -> 0 while player stays in range
        for (int t = 1; t <= 100; t++) {
            smiler.tickLifecycle(true, false);
            assertEquals(100 - t, smiler.getLiveTime(), "liveTime at tick " + t);
            assertFalse(smiler.isDisappearing(), "should not disappear at tick " + t);
            assertFalse(smiler.isDiscarded(), "should not discard at tick " + t);
            assertEquals(20, smiler.getFinalTicks());
        }
        assertEquals(0, smiler.getLiveTime());
        assertEquals(1.0f, smiler.getOpacity(), 1e-6f);

        // Tick 101: liveTime == 0 triggers disappearing and first fade-out tick (20 -> 19)
        smiler.tickLifecycle(true, false);
        assertTrue(smiler.isDisappearing());
        assertEquals(19, smiler.getFinalTicks());
        assertEquals(19.0f / 30.0f, smiler.getOpacity(), 1e-6f);
        assertFalse(smiler.isDiscarded());

        // Remaining 18 ticks keep Smiler alive
        for (int remaining = 18; remaining >= 1; remaining--) {
            smiler.tickLifecycle(true, false);
            assertEquals(remaining, smiler.getFinalTicks());
            assertFalse(smiler.isDiscarded());
        }

        // Tick 120 (20th disappearing tick): discarded
        smiler.tickLifecycle(true, false);
        assertEquals(0, smiler.getFinalTicks());
        assertEquals(0.0f, smiler.getOpacity(), 1e-6f);
        assertTrue(smiler.isDiscarded());
    }

    @Test
    void keepAliveRangeAllowsJumpingWhileActiveRangeEnforcesVerticalBand() {
        double sx = 0.0;
        double sy = 22.0;
        double sz = 0.0;

        // Boundary dist == 15.0 horizontally (|dy| == 0): inside both
        assertTrue(SmilerInstance.isInKeepAliveRange(15.0, 22.0, 0.0, sx, sy, sz));
        assertTrue(SmilerInstance.isInActiveRange(15.0, 22.0, 0.0, sx, sy, sz));

        // Active range uses exact box bounds expand(15, 1, 15): corner (14, 0, 14) is inside active range,
        // while outside the spherical keep-alive range (distSq = 392 > 225)
        assertTrue(SmilerInstance.isInActiveRange(14.0, 22.0, 14.0, sx, sy, sz));
        assertFalse(SmilerInstance.isInKeepAliveRange(14.0, 22.0, 14.0, sx, sy, sz));

        // Slightly outside dist == 15.0 horizontally: outside both
        assertFalse(SmilerInstance.isInKeepAliveRange(15.01, 22.0, 0.0, sx, sy, sz));
        assertFalse(SmilerInstance.isInActiveRange(15.01, 22.0, 0.0, sx, sy, sz));

        // Slightly outside vertical band |dy| == 1.01: kept alive, outside active range
        assertTrue(SmilerInstance.isInKeepAliveRange(0.0, 23.01, 0.0, sx, sy, sz));
        assertFalse(SmilerInstance.isInActiveRange(0.0, 23.01, 0.0, sx, sy, sz));

        // Boundary |dy| == 1.0 directly next to Smiler: inside both
        assertTrue(SmilerInstance.isInKeepAliveRange(0.0, 23.0, 2.0, sx, sy, sz));
        assertTrue(SmilerInstance.isInActiveRange(0.0, 23.0, 2.0, sx, sy, sz));
        assertTrue(SmilerInstance.isInKeepAliveRange(0.0, 21.0, 2.0, sx, sy, sz));
        assertTrue(SmilerInstance.isInActiveRange(0.0, 21.0, 2.0, sx, sy, sz));

        // Jump height |dy| == 1.25 directly in front of Smiler: kept alive, outside active band
        assertTrue(SmilerInstance.isInKeepAliveRange(0.0, 23.25, 2.0, sx, sy, sz));
        assertFalse(SmilerInstance.isInActiveRange(0.0, 23.25, 2.0, sx, sy, sz));

        // Box corner vs sphere boundary: dx = 15.0, |dy| = 1.0 -> inside box, outside sphere (distSq = 226.0 > 225.0)
        assertFalse(SmilerInstance.isInKeepAliveRange(15.0, 23.0, 0.0, sx, sy, sz));
        assertTrue(SmilerInstance.isInActiveRange(15.0, 23.0, 0.0, sx, sy, sz));

        // Exact 3D sphere boundary with |dy| > 1.0: dy = 9.0, dz = 12.0 -> dist = 15.0
        assertTrue(SmilerInstance.isInKeepAliveRange(0.0, 31.0, 12.0, sx, sy, sz));
        assertFalse(SmilerInstance.isInActiveRange(0.0, 31.0, 12.0, sx, sy, sz));
    }

    @Test
    void level324SpawnDelayTracksPerPlayerAndNeverUnderflows() {
        SmilerManager manager = new SmilerManager(null, null, null, null);
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();

        assertEquals(SmilerManager.LEVEL324_SPAWN_DELAY_TICKS, manager.getLevel324SpawnDelay(p1));
        assertEquals(SmilerManager.LEVEL324_SPAWN_DELAY_TICKS, manager.getLevel324SpawnDelay(p2));
        assertEquals(SmilerManager.LEVEL324_SPAWN_DELAY_TICKS, manager.getLevel324SpawnDelay());
        assertEquals(79, SmilerManager.stepLevel324Delay(80));
        assertEquals(0, SmilerManager.stepLevel324Delay(1));
        assertEquals(0, SmilerManager.stepLevel324Delay(0));
        assertEquals(0, SmilerManager.stepLevel324Delay(-5));
    }
}
