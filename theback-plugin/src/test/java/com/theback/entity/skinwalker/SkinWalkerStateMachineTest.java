package com.theback.entity.skinwalker;

import com.theback.flicker.LightState;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkinWalkerStateMachineTest {
    private static final SkinWalkerState.LosChecker CLEAR_LOS = (ax, ay, az, bx, by, bz) -> true;
    private static final SkinWalkerState.LosChecker BLOCKED_LOS = (ax, ay, az, bx, by, bz) -> false;

    private static SkinWalkerState.CaptureCandidate candidate(
            UUID id,
            double x, double y, double z,
            double lookX, double lookY, double lookZ,
            boolean speaking,
            double speakingTime
    ) {
        return new SkinWalkerState.CaptureCandidate(
                id,
                x, y, z,
                x, y + 1.62, z,
                lookX, lookY, lookZ,
                false,
                true,
                speaking,
                speakingTime
        );
    }

    @Test
    void capturePreconditionsAndTargetSelection() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID c = UUID.fromString("00000000-0000-0000-0000-000000000003");

        // All facing away from each other (b looks along +Z so it sees neither a nor c).
        List<SkinWalkerState.CaptureCandidate> speakingTimes = List.of(
                candidate(a, 0, 0, 0, -1, 0, 0, false, 0.5),
                candidate(b, 20, 0, 0, 0, 0, 1, false, 0.1),
                candidate(c, 40, 0, 0, 1, 0, 0, false, 0.3)
        );

        // Blocked by intercomCount < 2, players < min, done == true.
        assertTrue(SkinWalkerState.selectCaptureTarget(
                speakingTimes, 1, 3, 2, false, true, true, CLEAR_LOS, new Random(1)).isEmpty());
        assertTrue(SkinWalkerState.selectCaptureTarget(
                speakingTimes, 2, 1, 2, false, true, true, CLEAR_LOS, new Random(1)).isEmpty());
        assertTrue(SkinWalkerState.selectCaptureTarget(
                speakingTimes, 2, 3, 2, true, true, true, CLEAR_LOS, new Random(1)).isEmpty());

        // SVC available: picks lowest speakingTime [0.5, 0.1, 0.3] -> 0.1 (b).
        assertEquals(Optional.of(b), SkinWalkerState.selectCaptureTarget(
                speakingTimes, 2, 3, 2, false, true, false, CLEAR_LOS, new Random(1)));

        // Rejects speaking player (b is speaking -> picks c with 0.3).
        List<SkinWalkerState.CaptureCandidate> bSpeaking = List.of(
                candidate(a, 0, 0, 0, -1, 0, 0, false, 0.5),
                candidate(b, 20, 0, 0, 0, 0, 1, true, 0.1),
                candidate(c, 40, 0, 0, 1, 0, 0, false, 0.3)
        );
        assertEquals(Optional.of(c), SkinWalkerState.selectCaptureTarget(
                bSpeaking, 2, 3, 2, false, true, false, CLEAR_LOS, new Random(1)));

        // Rejects target seen within 50m and FOV <= 70 deg with clear LOS.
        List<SkinWalkerState.CaptureCandidate> aLookingAtB = List.of(
                candidate(a, 0, 0, 0, 1, 0, 0, false, 0.5), // looks straight at b (20m away)
                candidate(b, 20, 0, 0, 1, 0, 0, false, 0.1)
        );
        // b is seen by a -> only a is eligible.
        assertEquals(Optional.of(a), SkinWalkerState.selectCaptureTarget(
                aLookingAtB, 2, 2, 2, false, true, false, CLEAR_LOS, new Random(1)));
        // Blocked LOS means a does NOT see b -> b wins by lower speakingTime.
        assertEquals(Optional.of(b), SkinWalkerState.selectCaptureTarget(
                aLookingAtB, 2, 2, 2, false, true, false, BLOCKED_LOS, new Random(1)));

        // Exactly 70 deg edge is inside FOV; 71 deg is outside FOV.
        double rad70 = Math.toRadians(70.0);
        double rad71 = Math.toRadians(71.0);
        assertTrue(SkinWalkerState.isWithinFov(0, 0, 0, 1, 0, 0,
                Math.cos(rad70) * 10, 0, Math.sin(rad70) * 10, 50.0, 70.0));
        assertFalse(SkinWalkerState.isWithinFov(0, 0, 0, 1, 0, 0,
                Math.cos(rad71) * 10, 0, Math.sin(rad71) * 10, 50.0, 70.0));
        // Beyond 50m is outside view distance.
        assertFalse(SkinWalkerState.isWithinFov(0, 0, 0, 1, 0, 0, 50.1, 0, 0, 50.0, 70.0));

        // SVC unavailable: captureWithoutSvc false -> empty; true -> picks unseen candidate.
        assertTrue(SkinWalkerState.selectCaptureTarget(
                speakingTimes, 2, 3, 2, false, false, false, CLEAR_LOS, new Random(1)).isEmpty());
        Optional<UUID> fallback = SkinWalkerState.selectCaptureTarget(
                speakingTimes, 2, 3, 2, false, false, true, CLEAR_LOS, new Random(42));
        assertTrue(fallback.isPresent());
        assertTrue(List.of(a, b, c).contains(fallback.get()));
    }

    @Test
    void maxSuspicionFormula() {
        assertEquals(1800, SkinWalkerState.maxSuspicion(1));
        assertEquals(2700, SkinWalkerState.maxSuspicion(2));
        assertEquals(3600, SkinWalkerState.maxSuspicion(3));
        assertEquals(5400, SkinWalkerState.maxSuspicion(5));
    }

    @Test
    void lookDelayHitSuspicionAndRevealTrigger() {
        UUID viewer = UUID.randomUUID();
        SkinWalkerState state = new SkinWalkerState(2); // maxSuspicion = 2700
        assertEquals(2700, state.getMaxSuspicion());

        // First 60 ticks count lookDelay down from 60 -> 0 with 0 suspicion added.
        for (int i = 0; i < 60; i++) {
            assertFalse(state.tickLookSuspicion(viewer, true));
        }
        assertEquals(0, state.getLookDelay(viewer));
        assertEquals(0, state.getSuspicion());

        // Next tick adds +1 suspicion.
        assertFalse(state.tickLookSuspicion(viewer, true));
        assertEquals(1, state.getSuspicion());

        // Looking away resets lookDelay back to 60.
        assertFalse(state.tickLookSuspicion(viewer, false));
        assertEquals(60, state.getLookDelay(viewer));

        // Melee hit adds +100 suspicion.
        state.addHitSuspicion();
        assertEquals(101, state.getSuspicion());

        // Strict > threshold: suspicion == maxSuspicion does NOT trigger reveal.
        state.setSuspicion(2700);
        assertFalse(state.shouldTriggerReveal());
        state.setSuspicion(2701);
        assertTrue(state.shouldTriggerReveal());

        // Age trigger at >= 2400 ticks.
        SkinWalkerState ageState = new SkinWalkerState(3);
        for (int i = 0; i < 2399; i++) {
            assertFalse(ageState.tickDisguiseAge());
        }
        assertFalse(ageState.isBeginReveal());
        assertTrue(ageState.tickDisguiseAge());
        assertTrue(ageState.isBeginReveal());
    }

    @Test
    void revealScheduleMatchesExactTicks() {
        SkinWalkerState state = new SkinWalkerState(2);
        state.setBeginReveal(true);

        SkinWalkerState.RevealStep t0 = state.stepReveal();
        assertEquals(0, t0.tick());
        assertTrue(t0.playTransition());
        assertNull(t0.soundKey());
        assertEquals(SkinWalkerState.LightDirective.NONE, t0.lightDirective());

        for (int t = 1; t <= 220; t++) {
            SkinWalkerState.RevealStep step = state.stepReveal();
            assertEquals(t, step.tick());
            assertFalse(step.playTransition());
            switch (t) {
                case 9 -> {
                    assertEquals(SkinWalkerState.SOUND_BONE_CRACK, step.soundKey());
                    assertEquals(10.0f, step.soundVolume());
                    assertEquals(1.0f, step.soundPitch());
                }
                case 39 -> {
                    assertEquals(SkinWalkerState.SOUND_BONE_CRACK_LONG, step.soundKey());
                    assertEquals(10.0f, step.soundVolume());
                    assertEquals(1.0f, step.soundPitch());
                }
                case 99 -> {
                    assertEquals(SkinWalkerState.SOUND_REVEAL, step.soundKey());
                    assertEquals(100.0f, step.soundVolume());
                    assertEquals(1.0f, step.soundPitch());
                }
                case 110 -> assertEquals(SkinWalkerState.LightDirective.FLICKER, step.lightDirective());
                case 195 -> {
                    assertEquals(SkinWalkerState.LightDirective.OFF, step.lightDirective());
                    assertTrue(step.turnOffFlashlights());
                }
                case 220 -> {
                    assertEquals(SkinWalkerState.LightDirective.ON, step.lightDirective());
                    assertTrue(step.completeReveal());
                }
                default -> {
                    assertNull(step.soundKey());
                    assertEquals(SkinWalkerState.LightDirective.NONE, step.lightDirective());
                    assertFalse(step.turnOffFlashlights());
                    assertFalse(step.completeReveal());
                }
            }
        }

        assertTrue(state.isTrueForm());
        assertFalse(state.isBeginReveal());
    }

    @Test
    void releaseScheduleAndSecondCaptureReset() {
        SkinWalkerState state = new SkinWalkerState(2);
        state.setTrueForm(true);

        // Auto-triggers release at trueFormTime == 1200.
        for (int i = 0; i < 1199; i++) {
            assertFalse(state.tickTrueFormAge());
        }
        assertTrue(state.tickTrueFormAge());
        assertTrue(state.isBeginRelease());

        for (int t = 1; t <= 105; t++) {
            SkinWalkerState.ReleaseStep step = state.stepRelease();
            assertEquals(t, step.tick());
            switch (t) {
                case 1 -> assertEquals(SkinWalkerState.LightDirective.FLICKER, step.lightDirective());
                case 80 -> {
                    assertEquals(SkinWalkerState.LightDirective.OFF, step.lightDirective());
                    assertTrue(step.executeRelease());
                    assertTrue(step.turnOffFlashlights());
                }
                case 105 -> {
                    assertEquals(SkinWalkerState.LightDirective.ON, step.lightDirective());
                    assertTrue(step.completeRelease());
                }
                default -> {
                    assertEquals(SkinWalkerState.LightDirective.NONE, step.lightDirective());
                    assertFalse(step.executeRelease());
                    assertFalse(step.turnOffFlashlights());
                    assertFalse(step.completeRelease());
                }
            }
        }

        // Critical fix: releaseTick must reset to 0 so a 2nd /skinwalker capture works cleanly.
        assertEquals(0, state.getReleaseTick());
        assertFalse(state.isBeginRelease());
        assertFalse(state.isTrueForm());

        state.setTrueForm(true);
        state.setBeginRelease(true);
        SkinWalkerState.ReleaseStep secondFirstTick = state.stepRelease();
        assertEquals(1, secondFirstTick.tick());
        assertEquals(SkinWalkerState.LightDirective.FLICKER, secondFirstTick.lightDirective());
    }

    @Test
    void jumpscareTimelineMatchesExactWindows() {
        SkinWalkerState.CapturedPlayerState captured = new SkinWalkerState.CapturedPlayerState();
        captured.beginCapture(UUID.randomUUID(), 1000L);

        SkinWalkerState.JumpscareStep s0 = captured.evaluateJumpscare(1000L);
        assertEquals(3, s0.overlayState());
        assertTrue(s0.playJumpscareSound());
        assertTrue(s0.stopOtherSounds());
        assertFalse(s0.finished());

        SkinWalkerState.JumpscareStep s1999 = captured.evaluateJumpscare(2999L);
        assertEquals(3, s1999.overlayState());
        assertFalse(s1999.playJumpscareSound());
        assertTrue(s1999.stopOtherSounds());

        SkinWalkerState.JumpscareStep s2000 = captured.evaluateJumpscare(3000L);
        assertEquals(4, s2000.overlayState());
        assertFalse(s2000.finished());

        SkinWalkerState.JumpscareStep s11999 = captured.evaluateJumpscare(12999L);
        assertEquals(4, s11999.overlayState());

        SkinWalkerState.JumpscareStep s12000 = captured.evaluateJumpscare(13000L);
        assertEquals(5, s12000.overlayState());
        assertFalse(s12000.finished());

        SkinWalkerState.JumpscareStep s14000 = captured.evaluateJumpscare(15000L);
        assertEquals(0, s14000.overlayState());
        assertTrue(s14000.finished());
        assertFalse(captured.isBeingCaptured());
        assertTrue(captured.hasBeenCaptured());
    }

    @Test
    void postJumpscareLocksFlavorTextsAndTauntSchedule() {
        // Command lock allows ONLY commands containing "release".
        assertTrue(SkinWalkerState.isCommandAllowedWhileCaptured("/release Steve"));
        assertTrue(SkinWalkerState.isCommandAllowedWhileCaptured("/theback:RELEASE Steve"));
        assertFalse(SkinWalkerState.isCommandAllowedWhileCaptured("/spb leave"));
        assertFalse(SkinWalkerState.isCommandAllowedWhileCaptured("/spawn"));

        SkinWalkerState.CapturedPlayerState captured = new SkinWalkerState.CapturedPlayerState();
        captured.beginCapture(UUID.randomUUID(), 0L);
        // Start jumpscare at 0ms and finish it at 14s.
        captured.evaluateJumpscare(0L);
        captured.evaluateJumpscare(14000L);

        // Two distinct vanilla-observable attempts -> move + inventory.
        SkinWalkerState.FlavorMessage move = captured.recordAttempt(SkinWalkerState.AttemptType.MOVE).orElseThrow();
        assertEquals(SkinWalkerState.FLAVOR_MOVE1 + SkinWalkerState.FLAVOR_MOVE2, move.plainText());
        assertEquals(SkinWalkerState.TextColor.WHITE, move.primaryColor());
        assertEquals(SkinWalkerState.TextColor.RED, move.secondaryColor());
        assertTrue(captured.recordAttempt(SkinWalkerState.AttemptType.MOVE).isEmpty());

        SkinWalkerState.FlavorMessage inv = captured.recordAttempt(SkinWalkerState.AttemptType.INVENTORY).orElseThrow();
        assertEquals(SkinWalkerState.FLAVOR_INVENTORY, inv.plainText());
        assertEquals(SkinWalkerState.TextColor.RED, inv.primaryColor());
        assertEquals(2, captured.getTextCount());

        // Taunts fire at t=100, t=135, t=300 with exact en_us.json text and colors.
        for (int t = 1; t <= 300; t++) {
            Optional<SkinWalkerState.FlavorMessage> taunt = captured.tickTaunt();
            if (t == 100) {
                SkinWalkerState.FlavorMessage m = taunt.orElseThrow();
                assertEquals(SkinWalkerState.TAUNT_1, m.plainText());
                assertEquals(SkinWalkerState.TextColor.RED, m.primaryColor());
            } else if (t == 135) {
                SkinWalkerState.FlavorMessage m = taunt.orElseThrow();
                assertEquals(SkinWalkerState.TAUNT_2, m.plainText());
                assertEquals(SkinWalkerState.TextColor.GOLD, m.primaryColor());
            } else if (t == 300) {
                SkinWalkerState.FlavorMessage m = taunt.orElseThrow();
                assertEquals(SkinWalkerState.TAUNT_3 + SkinWalkerState.TAUNT_4, m.plainText());
                assertEquals(SkinWalkerState.TextColor.RED, m.primaryColor());
                assertEquals(SkinWalkerState.TextColor.RED, m.secondaryColor());
            } else {
                assertTrue(taunt.isEmpty(), "Unexpected taunt at t=" + t);
            }
        }
        assertTrue(captured.isShownTextTaunt());

        // Leave and chat flavor strings match en_us.json exactly.
        SkinWalkerState.FlavorMessage leave = captured.recordAttempt(SkinWalkerState.AttemptType.LEAVE).orElseThrow();
        assertEquals(SkinWalkerState.FLAVOR_LEAVE, leave.plainText());
        SkinWalkerState.FlavorMessage chat = captured.recordAttempt(SkinWalkerState.AttemptType.CHAT).orElseThrow();
        assertEquals(SkinWalkerState.FLAVOR_CHAT, chat.plainText());

        // Chat attempt suppresses taunts if shown before taunt completes.
        SkinWalkerState.CapturedPlayerState chatFirst = new SkinWalkerState.CapturedPlayerState();
        chatFirst.beginCapture(UUID.randomUUID(), 0L);
        chatFirst.evaluateJumpscare(0L);
        chatFirst.evaluateJumpscare(14000L);
        chatFirst.recordAttempt(SkinWalkerState.AttemptType.MOVE);
        chatFirst.recordAttempt(SkinWalkerState.AttemptType.CHAT);
        assertEquals(2, chatFirst.getTextCount());
        for (int t = 1; t <= 300; t++) {
            assertTrue(chatFirst.tickTaunt().isEmpty());
        }
    }

    @Test
    void earlyReleaseSuppressesJumpscareAndTaunts() {
        SkinWalkerState.CapturedPlayerState captured = new SkinWalkerState.CapturedPlayerState();
        captured.beginCapture(UUID.randomUUID(), 100L);
        SkinWalkerState.JumpscareStep initial = captured.evaluateJumpscare(100L);
        assertEquals(SkinWalkerState.OVERLAY_JUMPSCARE_BLACK, initial.overlayState());
        assertFalse(initial.finished());

        captured.markBeingReleased(true);
        assertTrue(captured.isBeingReleased());

        // Jumpscare evaluation returns OVERLAY_NONE / finished when beingReleased is true.
        SkinWalkerState.JumpscareStep duringRelease = captured.evaluateJumpscare(500L);
        assertEquals(SkinWalkerState.OVERLAY_NONE, duringRelease.overlayState());
        assertFalse(duringRelease.playJumpscareSound());
        assertTrue(duringRelease.finished());
        assertEquals(SkinWalkerState.OVERLAY_NONE, captured.getOverlayState());

        // Taunts and flavor attempts are suppressed while beingReleased is true.
        SkinWalkerState.CapturedPlayerState postJumpscare = new SkinWalkerState.CapturedPlayerState();
        postJumpscare.beginCapture(UUID.randomUUID(), 0L);
        postJumpscare.evaluateJumpscare(0L);
        postJumpscare.evaluateJumpscare(14000L);
        assertTrue(postJumpscare.recordAttempt(SkinWalkerState.AttemptType.MOVE).isPresent());
        assertTrue(postJumpscare.recordAttempt(SkinWalkerState.AttemptType.INVENTORY).isPresent());
        postJumpscare.markBeingReleased(true);
        assertTrue(postJumpscare.recordAttempt(SkinWalkerState.AttemptType.LEAVE).isEmpty());
        for (int t = 1; t <= 300; t++) {
            assertTrue(postJumpscare.tickTaunt().isEmpty());
        }
    }

    @Test
    void stateResetClearsAllFields() {
        UUID viewer = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        SkinWalkerState state = new SkinWalkerState(3);
        state.resetForNewCapture(target, 3);
        state.setAge(500);
        state.setSuspicion(420);
        state.setTrueForm(true);
        state.setBeginReveal(true);
        state.stepReveal();
        state.setBeginRelease(true);
        state.stepRelease();
        state.setTrueFormTime(123);
        state.setChasing(true);
        state.setIdle(true);
        state.setNoticing(true);
        state.setShouldLookAtTarget(false);
        state.setShouldActNatural(true);
        state.setCurrentlyActingNatural(true);
        state.setSneaking(true);
        state.tickLookSuspicion(viewer, true);

        state.reset();

        assertNull(state.getTargetPlayerUuid());
        assertEquals(0, state.getAge());
        assertEquals(0, state.getSuspicion());
        assertEquals(SkinWalkerState.BASE_MAX_SUSPICION, state.getMaxSuspicion());
        assertFalse(state.isTrueForm());
        assertFalse(state.isBeginReveal());
        assertFalse(state.isBeginRelease());
        assertEquals(0, state.getRevealTick());
        assertEquals(0, state.getReleaseTick());
        assertEquals(0, state.getTrueFormTime());
        assertFalse(state.isChasing());
        assertFalse(state.isIdle());
        assertFalse(state.isNoticing());
        assertTrue(state.shouldLookAtTarget());
        assertFalse(state.shouldActNatural());
        assertFalse(state.isCurrentlyActingNatural());
        assertFalse(state.isSneaking());
        assertEquals(SkinWalkerState.LOOK_DELAY_TICKS, state.getLookDelay(viewer));
    }

    @Test
    void trueFormIkUsesTorsoHipSocketsAndNonFlippedRestYaw() {
        // C-3 regression: floor rest offset rotates by -bodyYawDeg (NO +180 deg flip).
        Vector3d origin = new Vector3d(10.0, 20.0, 30.0);
        Vector3d frontLeftRest = new Vector3d(1.5, 0.0, 2.0);
        Vector3d yaw0 = SkinWalkerAi.computeRestOffsetWorld(origin, frontLeftRest, 0.0f, 1.0);
        assertEquals(11.5, yaw0.x, 1.0e-6);
        assertEquals(20.0, yaw0.y, 1.0e-6);
        assertEquals(32.0, yaw0.z, 1.0e-6);

        // At Minecraft yaw=90 (facing -X), forward (+Z) rotates to -X and left (+X) rotates to +Z.
        Vector3d yaw90 = SkinWalkerAi.computeRestOffsetWorld(origin, frontLeftRest, 90.0f, 1.0);
        assertEquals(8.0, yaw90.x, 1.0e-6);
        assertEquals(20.0, yaw90.y, 1.0e-6);
        assertEquals(31.5, yaw90.z, 1.0e-6);

        // Hip sockets must sit up on the SkinWalker torso back, strictly distinct from floor rest offsets.
        Vector3d bob = new Vector3d(0.0, 0.15, 0.0);
        for (int i = 0; i < SkinWalkerAi.LEG_COUNT; i++) {
            Vector3d hipOffset = SkinWalkerAi.getLegHipOffset(i);
            assertTrue(hipOffset.y > 1.0 && hipOffset.y < 1.5, "hip socket y must be on torso back: " + hipOffset);
            assertTrue(Math.abs(hipOffset.x) < 0.25, "hip socket x must be attached near spine: " + hipOffset);
            assertTrue(hipOffset.z < 0.0, "hip socket z must be on back of leaning torso: " + hipOffset);

            Vector3d hipWorld = SkinWalkerAi.computeHipBaseWorld(origin, hipOffset, 0.0f, 1.0, bob);
            assertEquals(origin.y + hipOffset.y + bob.y, hipWorld.y, 1.0e-6);
            assertTrue(hipWorld.distance(yaw0) > 1.0, "hip socket must be distinct from floor target");
        }

        // Minor #1 regression: foot-step threshold tightens from 1.5 to 0.1 after 20 ticks standing still.
        assertEquals(SkinWalkerAi.IK_MAX_DIST, SkinWalkerAi.maxFootStepDistance(0), 1.0e-6);
        assertEquals(SkinWalkerAi.IK_MAX_DIST, SkinWalkerAi.maxFootStepDistance(SkinWalkerAi.IK_STAND_STILL_COUNTER_MAX - 1), 1.0e-6);
        assertEquals(SkinWalkerAi.IK_MAX_STANDING_STILL_DIST, SkinWalkerAi.maxFootStepDistance(SkinWalkerAi.IK_STAND_STILL_COUNTER_MAX), 1.0e-6);
    }

    @Test
    void finalFormTargetDropsAfter100TicksWithoutLosAndReleaseBlackScreenConstantIs1() {
        // M-5.1 regression: release blackScreen matches shader overlayState == 1.
        assertEquals(1, SkinWalkerState.OVERLAY_BLACK_SCREEN);

        // M-5.3 regression: FinalFormActiveTargetGoal enforces 100-tick LOS timeout and 100m cap.
        double maxRangeSq = SkinWalkerAi.FINAL_TARGET_RANGE * SkinWalkerAi.FINAL_TARGET_RANGE;
        assertFalse(SkinWalkerAi.shouldDropFinalFormTarget(true, true, 50.0 * 50.0, maxRangeSq, 0));
        assertFalse(SkinWalkerAi.shouldDropFinalFormTarget(true, true, 50.0 * 50.0, maxRangeSq, 100));
        assertTrue(SkinWalkerAi.shouldDropFinalFormTarget(true, true, 50.0 * 50.0, maxRangeSq, 101));
        assertTrue(SkinWalkerAi.shouldDropFinalFormTarget(true, true, 100.1 * 100.1, maxRangeSq, 0));
        assertTrue(SkinWalkerAi.shouldDropFinalFormTarget(false, true, 10.0 * 10.0, maxRangeSq, 0));
        assertTrue(SkinWalkerAi.shouldDropFinalFormTarget(true, false, 10.0 * 10.0, maxRangeSq, 0));
    }

    @Test
    void worldBobRotatesIntoEntityLocalForwardAcrossAllCardinals() {
        double mag = 0.35;
        double bobY = -0.12;

        // Forward direction in Minecraft for yaw=0 (+Z), 90 (-X), 180 (-Z), 270 (+X).
        float[] yaws = {0.0f, 90.0f, 180.0f, 270.0f};
        double[][] worldForward = {
                {0.0, bobY, mag},
                {-mag, bobY, 0.0},
                {0.0, bobY, -mag},
                {mag, bobY, 0.0}
        };

        for (int i = 0; i < yaws.length; i++) {
            Vector3f local = SkinWalkerAi.worldBobToEntityLocal(
                    worldForward[i][0], worldForward[i][1], worldForward[i][2], yaws[i]
            );
            assertEquals(0.0f, local.x, 1.0e-5f, "yaw=" + yaws[i] + " local.x");
            assertEquals((float) bobY, local.y, 1.0e-5f, "yaw=" + yaws[i] + " local.y");
            assertEquals((float) mag, local.z, 1.0e-5f, "yaw=" + yaws[i] + " local.z");
        }

        // Exact inverse of computeRestOffsetWorld at arbitrary yaw.
        Vector3d localSample = new Vector3d(0.25, -0.1, 0.4);
        float yaw = 137.5f;
        Vector3d worldSample = SkinWalkerAi.computeRestOffsetWorld(new Vector3d(0, 0, 0), localSample, yaw, 1.0);
        Vector3f roundTrip = SkinWalkerAi.worldBobToEntityLocal(worldSample.x, worldSample.y, worldSample.z, yaw);
        assertEquals((float) localSample.x, roundTrip.x, 1.0e-5f);
        assertEquals((float) localSample.y, roundTrip.y, 1.0e-5f);
        assertEquals((float) localSample.z, roundTrip.z, 1.0e-5f);

        // SVC channel update epsilon suppresses stationary jitter.
        assertFalse(SkinWalkerAi.hasMovedBeyondEpsilon(10.0, 20.0, 30.0, 10.0, 20.0, 30.0, 1.0e-4));
        assertFalse(SkinWalkerAi.hasMovedBeyondEpsilon(10.0, 20.0, 30.0, 10.005, 20.0, 30.0, 1.0e-4));
        assertTrue(SkinWalkerAi.hasMovedBeyondEpsilon(10.0, 20.0, 30.0, 10.02, 20.0, 30.0, 1.0e-4));
    }

    @Test
    void legJointConversionMatchesTorsoBobYawFrameAndRoundTripsHipBase() {
        Vector3d entityPos = new Vector3d(10.0, 20.0, 30.0);
        Vector3d bobWorld = new Vector3d(0.4, -0.15, -0.25);
        for (float yaw : new float[]{0.0f, 90.0f, 180.0f, 270.0f, 137.5f}) {
            Vector3d hipOffset = SkinWalkerAi.getLegHipOffset(0);
            Vector3d hipWorld = SkinWalkerAi.computeHipBaseWorld(entityPos, hipOffset, yaw, 1.0, bobWorld);
            Vector3d hipLocal = SkinWalkerAi.worldToEntityLocal(hipWorld, entityPos, yaw);
            Vector3f torsoBobLocal = SkinWalkerAi.worldBobToEntityLocal(bobWorld.x, bobWorld.y, bobWorld.z, yaw);

            assertEquals(hipOffset.x + torsoBobLocal.x, hipLocal.x, 1.0e-5, "yaw=" + yaw + " hipLocal.x");
            assertEquals(hipOffset.y + torsoBobLocal.y, hipLocal.y, 1.0e-5, "yaw=" + yaw + " hipLocal.y");
            assertEquals(hipOffset.z + torsoBobLocal.z, hipLocal.z, 1.0e-5, "yaw=" + yaw + " hipLocal.z");
        }
    }

    @Test
    void solveLegsWithTorsoBobUsesCurrentTickBobForHipBases() {
        Vector3d entityPos = new Vector3d(0.0, 20.0, 0.0);
        float yaw = 90.0f;
        List<com.theback.entity.ik.ServerLimb> limbs = new java.util.ArrayList<>();
        List<com.theback.entity.ik.TargetReachingIKChain> chains = new java.util.ArrayList<>();
        Vector3d sumFeet = new Vector3d();
        for (int i = 0; i < SkinWalkerAi.LEG_COUNT; i++) {
            com.theback.entity.ik.ServerLimb limb = new com.theback.entity.ik.ServerLimb(0.0, 0.0, 0.0, null);
            limb.set(new Vector3d(2.0, 21.5, 0.0));
            limbs.add(limb);
            chains.add(new com.theback.entity.ik.TargetReachingIKChain(SkinWalkerAi.LEG_SEGMENT_LENGTHS));
            sumFeet.add(limb.getPos());
        }
        Vector3d currentBob = SkinWalkerAi.computeTorsoBobWorld(sumFeet, entityPos);
        Vector3f torsoLocal = SkinWalkerAi.worldBobToEntityLocal(currentBob.x, currentBob.y, currentBob.z, yaw);
        Vector3d expectedHip = SkinWalkerAi.getLegHipOffset(0).add(torsoLocal.x, torsoLocal.y, torsoLocal.z);

        Vector3f[] recordedSeg1Pos = new Vector3f[1];
        SkinWalkerRig recordingRig = new SkinWalkerRig() {
            @Override public void updateHeadLook(float bodyYawDeg, float headYawDeg, float pitchDeg) {}
            @Override public void playTransitionAnimation() {}
            @Override public void switchToTrueForm(org.bukkit.entity.Entity carrier) {}
            @Override public void updateTrueFormTorso(Vector3f torsoOffset, float headPitchOffsetDeg) {}
            @Override public void updateLegSegment(int leg1Based, int seg1Based, Vector3f localPos, org.joml.Quaternionf localRot) {
                if (leg1Based == 1 && seg1Based == 1) {
                    recordedSeg1Pos[0] = new Vector3f(localPos);
                }
            }
            @Override public void close() {}
        };
        SkinWalkerAi.solveLegsWithTorsoBob(limbs, chains, entityPos, yaw, 1.0, currentBob, recordingRig);
        assertNotNull(recordedSeg1Pos[0]);
        assertEquals((float) expectedHip.x, recordedSeg1Pos[0].x, 1.0e-4f);
        assertEquals((float) expectedHip.y, recordedSeg1Pos[0].y, 1.0e-4f);
        assertEquals((float) expectedHip.z, recordedSeg1Pos[0].z, 1.0e-4f);
    }

    @Test
    void savedRevealTargetValidationEnforcesFinalTargetRange() {
        double max = SkinWalkerAi.FINAL_TARGET_RANGE;
        assertTrue(SkinWalkerManager.isSavedRevealTargetValid(true, true, false, max * max));
        assertFalse(SkinWalkerManager.isSavedRevealTargetValid(true, true, false, (max + 0.1) * (max + 0.1)));
        assertFalse(SkinWalkerManager.isSavedRevealTargetValid(true, true, true, 16.0));
        assertFalse(SkinWalkerManager.isSavedRevealTargetValid(false, true, false, 16.0));
        assertFalse(SkinWalkerManager.isSavedRevealTargetValid(true, false, false, 16.0));
        assertFalse(SkinWalkerManager.isSavedRevealTargetValid(true, true, false, Double.NaN));
    }

    @Test
    void skinWalkerLightDirectivesPreserveBlackoutAndExternalState() {
        // Pre-existing Level 1 BLACKOUT must never be overwritten by SkinWalker directives.
        assertNull(SkinWalkerManager.computeDirectiveLightState(
                LightState.BLACKOUT, SkinWalkerState.LightDirective.FLICKER, null));
        assertNull(SkinWalkerManager.computeDirectiveLightState(
                LightState.BLACKOUT, SkinWalkerState.LightDirective.OFF, null));
        assertNull(SkinWalkerManager.computeDirectiveLightState(
                LightState.BLACKOUT, SkinWalkerState.LightDirective.ON, null));

        // Normal flow on an ON level: SkinWalker can flicker -> off -> restore ON.
        assertEquals(LightState.FLICKER, SkinWalkerManager.computeDirectiveLightState(
                LightState.ON, SkinWalkerState.LightDirective.FLICKER, null));
        assertEquals(LightState.OFF, SkinWalkerManager.computeDirectiveLightState(
                LightState.FLICKER, SkinWalkerState.LightDirective.OFF, LightState.FLICKER));
        assertEquals(LightState.ON, SkinWalkerManager.computeDirectiveLightState(
                LightState.OFF, SkinWalkerState.LightDirective.ON, LightState.OFF));
        assertTrue(SkinWalkerManager.shouldRestoreAlteredLight(LightState.OFF, LightState.OFF));

        // If an independent blackout starts after SkinWalker wrote FLICKER/OFF, cleanup preserves it.
        assertFalse(SkinWalkerManager.shouldRestoreAlteredLight(LightState.BLACKOUT, LightState.FLICKER));
        assertFalse(SkinWalkerManager.shouldRestoreAlteredLight(LightState.BLACKOUT, LightState.OFF));
        assertFalse(SkinWalkerManager.shouldRestoreAlteredLight(LightState.OFF, LightState.FLICKER));
        assertNull(SkinWalkerManager.computeDirectiveLightState(
                LightState.ON, SkinWalkerState.LightDirective.ON, null));
    }
}
