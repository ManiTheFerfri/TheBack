package com.theback.entity.skinwalker;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
