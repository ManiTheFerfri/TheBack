package com.theback.mechanics;

import com.theback.level.BackroomsLevelId;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.attribute.AttributeModifier;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MechanicsContractTest {

    @Test
    void staminaDrainsToZeroLatchesTiredAddsExhaustionAndClearsAt201() {
        PlayerMechanicsState state = new PlayerMechanicsState();
        assertEquals(300, state.getStamina());
        assertFalse(state.isTired());
        assertTrue(state.shouldStopSprinting());

        // Drain from 300 down to 1 (299 ticks sprinting)
        for (int i = 0; i < 299; i++) {
            StaminaController.StaminaTickResult r = StaminaController.tickState(state, false, true, false, i * 50L);
            assertFalse(r.tired(), "Should not be tired at tick " + (i + 1) + " stamina=" + r.stamina());
            assertEquals(0.0f, r.exhaustionToAdd());
        }
        assertEquals(1, state.getStamina());

        // Tick 300: hits 0 and latches tired=true
        StaminaController.StaminaTickResult exhausted = StaminaController.tickState(state, false, true, false, 15_000L);
        assertEquals(0, exhausted.stamina());
        assertTrue(exhausted.tired());
        assertTrue(exhausted.forceStopSprint());
        assertFalse(exhausted.shouldResumeSprint());
        assertEquals(0.05f, exhausted.exhaustionToAdd(), 1e-6f);

        // Regen 1..200: stays tired throughout, adding +0.05f exhaustion each tick
        for (int expectedStamina = 1; expectedStamina <= 200; expectedStamina++) {
            StaminaController.StaminaTickResult r = StaminaController.tickState(state, false, false, false, 15_000L + expectedStamina * 50L);
            assertEquals(expectedStamina, r.stamina());
            assertTrue(r.tired(), "Must stay tired at stamina=" + expectedStamina);
            assertTrue(r.forceStopSprint());
            assertFalse(r.shouldResumeSprint());
            assertEquals(0.05f, r.exhaustionToAdd(), 1e-6f);
        }

        // Regen 200 -> 201: clears tired
        StaminaController.StaminaTickResult cleared = StaminaController.tickState(state, false, false, false, 26_000L);
        assertEquals(201, cleared.stamina());
        assertFalse(cleared.tired(), "Tired must clear at stamina == 201");
        assertFalse(cleared.forceStopSprint());
        assertEquals(0.05f, cleared.exhaustionToAdd(), 1e-6f);
    }

    @Test
    void continuedSprintFixResumesSprintAt201WhenWantsSprint() {
        PlayerMechanicsState state = new PlayerMechanicsState();
        state.setStamina(200);
        state.setTired(true);
        state.setShouldStopSprinting(false); // START_SPRINTING was received, never released

        StaminaController.StaminaTickResult resumed = StaminaController.tickState(state, false, false, false, 1000L);
        assertEquals(201, resumed.stamina());
        assertFalse(resumed.tired());
        assertTrue(resumed.shouldResumeSprint(), "ContinuedSprintFix must auto-resume sprint at 201");
        assertFalse(resumed.slowModifierActive(), "Resumed sprint must not apply slow modifier");

        // When player released sprint (shouldStopSprinting == true), do NOT auto-resume
        PlayerMechanicsState released = new PlayerMechanicsState();
        released.setStamina(200);
        released.setTired(true);
        released.setShouldStopSprinting(true);

        StaminaController.StaminaTickResult stayedStopped = StaminaController.tickState(released, false, false, false, 1000L);
        assertEquals(201, stayedStopped.stamina());
        assertFalse(stayedStopped.tired());
        assertFalse(stayedStopped.shouldResumeSprint());
        assertTrue(stayedStopped.slowModifierActive());
    }

    @Test
    void creativeAndSpectatorPinStaminaTo300() {
        PlayerMechanicsState state = new PlayerMechanicsState();
        state.setStamina(120);

        StaminaController.StaminaTickResult result = StaminaController.tickState(state, true, true, false, 5000L);
        assertEquals(300, result.stamina());
        assertEquals(300, state.getStamina());
    }

    @Test
    void slowSpeedModifierConditionMatchesUpstream() {
        assertTrue(StaminaController.shouldApplySlowModifier(false, false, false));
        assertFalse(StaminaController.shouldApplySlowModifier(true, false, false));
        assertFalse(StaminaController.shouldApplySlowModifier(false, true, false));
        assertFalse(StaminaController.shouldApplySlowModifier(true, true, false));
        assertTrue(StaminaController.shouldApplySlowModifier(true, false, true));
        assertTrue(StaminaController.shouldApplySlowModifier(false, true, true));
        assertTrue(StaminaController.shouldApplySlowModifier(false, false, true));
        assertEquals(-0.2, StaminaController.SLOW_SPEED_AMOUNT, 1e-9);
    }

    @Test
    void staminaActionBarGlyphsAndFadeWindow() {
        assertEquals(0, StaminaController.glyphFrame(0));
        assertEquals(16, StaminaController.glyphFrame(300));
        assertEquals('\uE010', StaminaController.STAMINA_GLYPH_EMPTY + StaminaController.glyphFrame(0));
        assertEquals('\uE020', StaminaController.STAMINA_GLYPH_EMPTY + StaminaController.glyphFrame(300));

        PlayerMechanicsState state = new PlayerMechanicsState();
        // Already full on spawn: hidden
        StaminaController.StaminaTickResult fullInitial = StaminaController.tickState(state, false, false, false, 1000L);
        assertFalse(fullInitial.showActionBar());

        // Drain 1 tick: shown immediately
        StaminaController.StaminaTickResult drained = StaminaController.tickState(state, false, true, false, 1050L);
        assertEquals(299, drained.stamina());
        assertTrue(drained.showActionBar());

        // Reach 300: starts 1000ms fade
        StaminaController.StaminaTickResult reachedFull = StaminaController.tickState(state, false, false, false, 2000L);
        assertEquals(300, reachedFull.stamina());
        assertTrue(reachedFull.showActionBar());
        assertEquals(1.0f, reachedFull.fadeAlpha(), 1e-4f);

        // Midway through fade (500ms)
        StaminaController.StaminaTickResult midFade = StaminaController.tickState(state, false, false, false, 2500L);
        assertTrue(midFade.showActionBar());
        assertEquals(0.5f, midFade.fadeAlpha(), 1e-4f);

        // After 1000ms: hidden again
        StaminaController.StaminaTickResult afterFade = StaminaController.tickState(state, false, false, false, 3000L);
        assertFalse(afterFade.showActionBar());
        assertEquals(0.0f, afterFade.fadeAlpha(), 1e-4f);
    }

    @Test
    void visibilityWalk15TicksSprint8TicksResetAndCooldown20() {
        // Walking (unsneaked, moving) -> visible on tick 15
        PlayerMechanicsState walker = new PlayerMechanicsState();
        for (int t = 1; t <= 14; t++) {
            assertFalse(VisibilityTracker.tickState(walker, false, false, 0.2), "Should not be visible on walk tick " + t);
        }
        assertTrue(VisibilityTracker.tickState(walker, false, false, 0.2), "Should be visible on walk tick 15");

        // Stays visible for 20 cooldown ticks, clears on tick 21
        for (int c = 1; c <= 20; c++) {
            assertTrue(VisibilityTracker.tickState(walker, false, false, 0.0), "Should remain visible on cooldown tick " + c);
        }
        assertFalse(VisibilityTracker.tickState(walker, false, false, 0.0), "Should clear visibility after 20 cooldown ticks");
        assertEquals(15, walker.getVisibilityTimer());

        // Unsneaked sprinting -> visible on tick 8 (-2/t)
        PlayerMechanicsState sprinter = new PlayerMechanicsState();
        for (int t = 1; t <= 7; t++) {
            assertFalse(VisibilityTracker.tickState(sprinter, false, true, 0.3), "Should not be visible on sprint tick " + t);
        }
        assertTrue(VisibilityTracker.tickState(sprinter, false, true, 0.3), "Should be visible on sprint tick 8");

        // Stopping resets visibilityTimer to 15
        PlayerMechanicsState stopper = new PlayerMechanicsState();
        for (int t = 0; t < 10; t++) {
            assertFalse(VisibilityTracker.tickState(stopper, false, false, 0.2));
        }
        assertEquals(5, stopper.getVisibilityTimer());
        assertFalse(VisibilityTracker.tickState(stopper, false, false, 0.0));
        assertEquals(15, stopper.getVisibilityTimer());
    }

    @Test
    void visibilityTalkingTooLoudLasts21Ticks() {
        VisibilityTracker tracker = new VisibilityTracker();
        UUID id = UUID.randomUUID();
        assertFalse(tracker.isVisibleToEntity(id));

        tracker.markTalkingTooLoud(id);
        PlayerMechanicsState state = tracker.getState(id);
        assertNotNull(state);
        assertTrue(tracker.isVisibleToEntity(id));

        // 21 ticks (talkingTooLoudTimer 20..0) keep visibleToEntity = true
        for (int t = 1; t <= 21; t++) {
            assertTrue(VisibilityTracker.tickState(state, true, false, 0.0),
                    "Should remain visible during talkingTooLoud tick " + t);
        }
        // Tick 22 clears talkingTooLoud and visibleToEntity
        assertFalse(VisibilityTracker.tickState(state, true, false, 0.0));
        assertFalse(state.isTalkingTooLoud());
        assertEquals(20, state.getTalkingTooLoudTimer());
    }

    @Test
    void noJumpAcidWaterAndPoolroomsNoonPredicates() {
        assertTrue(MovementAndHazardListener.shouldBlockJump(true, false, false));
        assertFalse(MovementAndHazardListener.shouldBlockJump(true, true, false));
        assertFalse(MovementAndHazardListener.shouldBlockJump(true, false, true));
        assertFalse(MovementAndHazardListener.shouldBlockJump(false, false, false));

        assertTrue(MovementAndHazardListener.isPoolroomsNoon(0.0f));
        assertTrue(MovementAndHazardListener.isPoolroomsNoon(0.5f));
        assertFalse(MovementAndHazardListener.isPoolroomsNoon(0.25f));
        assertFalse(MovementAndHazardListener.isPoolroomsNoon(0.75f));

        assertTrue(MovementAndHazardListener.shouldApplyAcidWater(BackroomsLevelId.POOLROOMS, false, true));
        assertFalse(MovementAndHazardListener.shouldApplyAcidWater(BackroomsLevelId.POOLROOMS, true, true));
        assertFalse(MovementAndHazardListener.shouldApplyAcidWater(BackroomsLevelId.POOLROOMS, false, false));
        assertFalse(MovementAndHazardListener.shouldApplyAcidWater(BackroomsLevelId.LEVEL0, false, true));

        assertEquals(-1.0, MovementAndHazardListener.NO_JUMP_AMOUNT, 1e-9);
        assertEquals(AttributeModifier.Operation.MULTIPLY_SCALAR_1, MovementAndHazardListener.NO_JUMP_OPERATION);
    }

    @Test
    void updateHorizontalSpeedTracksDeltaAndResets() {
        PlayerMechanicsState state = new PlayerMechanicsState();
        assertEquals(0.0, state.updateHorizontalSpeed(10.0, 20.0), 1e-9);
        assertEquals(5.0, state.updateHorizontalSpeed(13.0, 24.0), 1e-9);
        assertEquals(0.0, state.updateHorizontalSpeed(13.0, 24.0), 1e-9);

        state.resetPrevHorizontalPos();
        assertEquals(0.0, state.updateHorizontalSpeed(100.0, 200.0), 1e-9);
        assertEquals(1.0, state.updateHorizontalSpeed(101.0, 200.0), 1e-9);

        state.reset();
        assertEquals(0.0, state.updateHorizontalSpeed(-50.0, 75.0), 1e-9);
    }

    @Test
    void staminaGlyphUsesOverlaysFontAndClampsRange() {
        Component empty = StaminaController.staminaGlyph(0);
        assertEquals("\uE010", ((TextComponent) empty).content());
        assertEquals(StaminaController.OVERLAYS_FONT, empty.font());

        Component full = StaminaController.staminaGlyph(300);
        assertEquals("\uE020", ((TextComponent) full).content());
        assertEquals(StaminaController.OVERLAYS_FONT, full.font());

        Component under = StaminaController.staminaGlyph(-50);
        assertEquals("\uE010", ((TextComponent) under).content());

        Component over = StaminaController.staminaGlyph(999);
        assertEquals("\uE020", ((TextComponent) over).content());

        Component mid = StaminaController.staminaGlyph(150);
        assertEquals("\uE018", ((TextComponent) mid).content());

        // Fade luminance progression
        Component fullAlpha = StaminaController.staminaGlyph(300, 1.0f);
        assertEquals("\uE020", ((TextComponent) fullAlpha).content());
        assertNull(fullAlpha.color(), "fadeAlpha=1.0f should leave default full-bright white color");

        Component halfAlpha = StaminaController.staminaGlyph(300, 0.5f);
        assertEquals(TextColor.color(128, 128, 128), halfAlpha.color());

        Component quarterAlpha = StaminaController.staminaGlyph(300, 0.25f);
        assertEquals(TextColor.color(64, 64, 64), quarterAlpha.color());

        Component zeroAlpha = StaminaController.staminaGlyph(300, 0.0f);
        assertEquals(TextColor.color(0, 0, 0), zeroAlpha.color());

        // Out-of-range fadeAlpha clamps safely
        assertEquals(TextColor.color(0, 0, 0), StaminaController.staminaGlyph(300, -0.5f).color());
        assertNull(StaminaController.staminaGlyph(300, 1.5f).color());
    }

    @Test
    void carpetFallImmunityChecksFullPlayerFootprintCornersAndEdgeEps() {
        double hw = MovementAndHazardListener.DEFAULT_FOOTPRINT_HALF_WIDTH;

        // Player center is over concrete (0, 0), but negative-X edge overhangs carpet (-1, 0).
        assertTrue(MovementAndHazardListener.isFootprintOnCarpet(
                0.2 - hw, 0.2 + hw, 0.5 - hw, 0.5 + hw,
                (bx, bz) -> bx == -1 && bz == 0
        ), "Overhanging -X edge on carpet must cancel fall damage");

        // Positive-X and positive-Z diagonal corner overhangs carpet (1, 1).
        assertTrue(MovementAndHazardListener.isFootprintOnCarpet(
                0.8 - hw, 0.8 + hw, 0.8 - hw, 0.8 + hw,
                (bx, bz) -> bx == 1 && bz == 1
        ), "Overhanging (+X, +Z) corner on carpet must cancel fall damage");

        // Negative-Z edge overhangs carpet (0, -1).
        assertTrue(MovementAndHazardListener.isFootprintOnCarpet(
                0.5 - hw, 0.5 + hw, 0.1 - hw, 0.1 + hw,
                (bx, bz) -> bx == 0 && bz == -1
        ), "Overhanging -Z edge on carpet must cancel fall damage");

        // Grazing exact integer boundary plane x == 1.0 while wholly over concrete x == 0 must NOT trigger carpet (1, 0).
        assertFalse(MovementAndHazardListener.isFootprintOnCarpet(
                0.4, 1.0, 0.2, 0.8,
                (bx, bz) -> bx == 1 && bz == 0
        ), "Grazing exact plane x=1.0 must not falsely protect from fall damage");

        // Footprint wholly over concrete returns false.
        assertFalse(MovementAndHazardListener.isFootprintOnCarpet(
                0.5 - hw, 0.5 + hw, 0.5 - hw, 0.5 + hw,
                (bx, bz) -> bx == 1 && bz == 0
        ));
    }

    @Test
    void seedSprintOnEntrySeedsOnlyWhenEnteringWhileSprintingAndNotTired() {
        PlayerMechanicsState state = new PlayerMechanicsState();
        assertFalse(state.wantsSprint());

        // Entering while sprinting and not tired seeds wantsSprint=true
        StaminaController.seedSprintOnEntry(state, true, true);
        assertTrue(state.wantsSprint());

        // Subsequent stop-sprint event clears wantsSprint and staying inside does NOT re-seed it
        state.setShouldStopSprinting(true);
        StaminaController.seedSprintOnEntry(state, false, true);
        assertFalse(state.wantsSprint());

        // Entering while NOT sprinting does not seed
        StaminaController.seedSprintOnEntry(state, true, false);
        assertFalse(state.wantsSprint());

        // Entering while tired does not seed
        state.setTired(true);
        StaminaController.seedSprintOnEntry(state, true, true);
        assertFalse(state.wantsSprint());
    }
}
