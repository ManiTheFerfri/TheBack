package com.theback.transitions;

import com.theback.config.TheBackConfig;
import com.theback.level.BackroomsLevelId;
import com.theback.shader.PlayerShaderState;
import com.theback.shader.WorldDayCodec;
import com.theback.transitions.TransitionRoute.PuddleCoord;
import com.theback.transitions.TransitionRoute.WoolAction;
import com.theback.transitions.TransitionRoute.WoolTickResult;
import com.theback.transitions.TransitionService.TransitionEnvironment;
import com.theback.transitions.TransitionService.TransitionPlayerBridge;
import com.theback.transitions.TransitionService.TransitionStepEffects;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests covering all 11 Phase 4 Task 4.5 transition, wool teleporter, party-mode, void rescue,
 * and respawn {@code youCantEscape} / {@code staticProgress} / {@code warpAngle} invariants.
 */
class TransitionServiceTest {
    private static final Logger LOGGER = Logger.getLogger("TransitionServiceTest");

    private static TheBackConfig makeConfig(
            int exitSpawnRadius,
            boolean partyMode,
            boolean enableL1ToL324,
            boolean greenWoolRamp
    ) {
        return new TheBackConfig(
                new TheBackConfig.WorldConfig(
                        exitSpawnRadius,
                        "parallel-deterministic",
                        256,
                        10,
                        new TheBackConfig.Level324Config(true, enableL1ToL324)
                ),
                new TheBackConfig.GameplayConfig(false),
                new TheBackConfig.ResourcePackConfig(
                        false, false,
                        "", "", "", "", "", "", "", "", "", ""
                ),
                new TheBackConfig.TransitionsConfig(partyMode, enableL1ToL324, greenWoolRamp),
                new TheBackConfig.EventsConfig(1800, true),
                new TheBackConfig.OverworldConfig(true),
                new TheBackConfig.MechanicsConfig(true, true, 80, 6),
                new TheBackConfig.EntitiesConfig(new TheBackConfig.SkinWalkerConfig(true, 2)),
                new TheBackConfig.DiagnosticsConfig(false)
        );
    }

    // 1. L0 -> L1 predicate, delay, dest, LIGHTS_OUT(80t)
    @Test
    void l0ToL1PredicateDelayDestinationAndLightsOut() {
        assertFalse(TransitionService.isL0ToL1Triggered(11.1, true));
        assertFalse(TransitionService.isL0ToL1Triggered(11.0, false));
        assertTrue(TransitionService.isL0ToL1Triggered(11.0, true));
        assertTrue(TransitionService.isL0ToL1Triggered(8.5, true));

        assertEquals(30, TransitionRoute.L0_TO_L1.delayTicks());
        assertEquals(BackroomsLevelId.LEVEL1, TransitionRoute.L0_TO_L1.to());

        TransitionStepEffects start = TransitionService.evaluateStepEffects(TransitionRoute.L0_TO_L1, 30);
        assertTrue(start.emitLightsOut());
        assertEquals(80, start.lightsOutTicks());
        assertFalse(start.completeTeleport());

        TransitionStepEffects end = TransitionService.evaluateStepEffects(TransitionRoute.L0_TO_L1, 0);
        assertTrue(end.completeTeleport());

        // Same positive chunk
        BackroomsLevelId.SpawnPos samePos = TransitionService.calculateL0ToL1Destination(
                20.5, 11.0, 35.25, 1, 2, 1, 2
        );
        assertEquals(4.5, samePos.x(), 1e-6);
        assertEquals(26.0, samePos.y(), 1e-6);
        assertEquals(3.25, samePos.z(), 1e-6);

        // Negative chunk coordinate arithmetic
        assertEquals(-1, TransitionService.chunkCoord(-1.5));
        assertEquals(-16, TransitionService.chunkStart(-1));
        BackroomsLevelId.SpawnPos negPos = TransitionService.calculateL0ToL1Destination(
                -1.5, 10.0, -17.5, -1, -2, -1, -2
        );
        assertEquals(14.5, negPos.x(), 1e-6);
        assertEquals(25.0, negPos.y(), 1e-6);
        assertEquals(14.5, negPos.z(), 1e-6);
    }

    // 2. L1 -> L2 predicate, delay, dest, LIGHTS_OUT(80t)
    @Test
    void l1ToL2PredicateDelayDestinationAndLightsOut() {
        assertFalse(TransitionService.isL1ToL2Triggered(12.1, true));
        assertFalse(TransitionService.isL1ToL2Triggered(12.0, false));
        assertTrue(TransitionService.isL1ToL2Triggered(12.0, true));

        assertEquals(30, TransitionRoute.L1_TO_L2.delayTicks());
        assertEquals(BackroomsLevelId.LEVEL2, TransitionRoute.L1_TO_L2.to());

        TransitionStepEffects start = TransitionService.evaluateStepEffects(TransitionRoute.L1_TO_L2, 30);
        assertTrue(start.emitLightsOut());
        assertEquals(80, start.lightsOutTicks());

        BackroomsLevelId.SpawnPos dest = TransitionService.calculateL1ToL2Destination(
                20.5, 12.0, 35.25, 1, 2, 1, 2
        );
        assertEquals(3.5, dest.x(), 1e-6); // (20.5 - 16) - 1
        assertEquals(20.0, dest.y(), 1e-6); // 12 + 8
        assertEquals(3.25, dest.z(), 1e-6);
    }

    // 3. L1 -> L324 disabled default + enabled BLUE_WOOL + (53,65,21) + yaw -= 90
    @Test
    void l1ToL324RespectsFeatureFlagBlueWoolDestinationAndYaw() {
        assertFalse(TransitionService.isL1ToL324Triggered(false, 28.0, true, true));
        assertFalse(TransitionService.isL1ToL324Triggered(true, 25.9, true, true));
        assertFalse(TransitionService.isL1ToL324Triggered(true, 26.0, false, true));
        assertFalse(TransitionService.isL1ToL324Triggered(true, 26.0, true, false));
        assertTrue(TransitionService.isL1ToL324Triggered(true, 26.0, true, true));

        assertEquals(30, TransitionRoute.L1_TO_L324.delayTicks());
        assertEquals(new BackroomsLevelId.SpawnPos(53.0, 65.0, 21.0), TransitionRoute.L1_TO_L324.defaultDestination());
        assertEquals(-90.0f, TransitionRoute.L1_TO_L324.yawDelta(), 1e-6f);

        FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.LEVEL1, 10.0, 27.0, 10.0);
        player.yaw = 180.0f;
        player.blockBelow2 = Material.BLUE_WOOL;
        FakeEnvironment env = new FakeEnvironment(makeConfig(300, false, true, false), false, List.of(player));
        TransitionService service = new TransitionService(LOGGER, env, null);

        for (int i = 0; i <= 30; i++) {
            service.tickAll();
        }

        assertEquals(BackroomsLevelId.LEVEL324, player.teleportedLevel);
        assertEquals(53.0, player.teleportedX, 1e-6);
        assertEquals(65.0, player.teleportedY, 1e-6);
        assertEquals(21.0, player.teleportedZ, 1e-6);
        assertEquals(90.0f, player.teleportedYaw, 1e-4f);
        assertEquals(1, player.lightsOutCalls);
    }

    // 4. L2 -> Poolrooms |z| >= exitSpawnRadius + 110t choreography (20/14/1)
    @Test
    void l2ToPoolroomsChoreographyAtTicks20And14And1() {
        assertFalse(TransitionService.isL2ToPoolroomsTriggered(299.9, 300));
        assertTrue(TransitionService.isL2ToPoolroomsTriggered(300.0, 300));
        assertTrue(TransitionService.isL2ToPoolroomsTriggered(-300.0, 300));
        assertEquals(110, TransitionRoute.L2_TO_POOLROOMS.delayTicks());

        TransitionStepEffects at20 = TransitionService.evaluateStepEffects(TransitionRoute.L2_TO_POOLROOMS, 20);
        assertEquals(Boolean.TRUE, at20.noClipState());
        assertEquals(90.0f / 120.0f, at20.glitchTimer(), 1e-5f);

        TransitionStepEffects at14 = TransitionService.evaluateStepEffects(TransitionRoute.L2_TO_POOLROOMS, 14);
        assertTrue(at14.emitBlackScreen());
        assertEquals(20, at14.blackScreenTicks());

        TransitionStepEffects at1 = TransitionService.evaluateStepEffects(TransitionRoute.L2_TO_POOLROOMS, 1);
        assertEquals(Boolean.FALSE, at1.noClipState());

        TransitionStepEffects at0 = TransitionService.evaluateStepEffects(TransitionRoute.L2_TO_POOLROOMS, 0);
        assertTrue(at0.completeTeleport());
        assertEquals(0.0f, at0.glitchTimer(), 1e-6f);

        // Full runtime tick drive verifying double-fire lock and clean noclip/glitch teardown
        FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.LEVEL2, 0.5, 20.0, -305.0);
        FakeEnvironment env = new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(player));
        TransitionService service = new TransitionService(LOGGER, env, null);

        service.tickAll();
        assertTrue(service.isTransitioning(player.uniqueId()));
        for (int i = 0; i < 110; i++) {
            service.tickAll();
        }
        assertFalse(service.isTransitioning(player.uniqueId()));
        assertEquals(BackroomsLevelId.POOLROOMS, player.teleportedLevel);
        assertEquals(16.0, player.teleportedX, 1e-6);
        assertEquals(106.0, player.teleportedY, 1e-6);
        assertEquals(16.0, player.teleportedZ, 1e-6);
        assertFalse(player.noClip);
        assertEquals(0.0f, player.shader.glitchTimer(), 1e-6f);
        assertEquals(1, player.blackScreenCalls);
        assertTrue(player.noClipHistory.contains(true));
        assertTrue(player.noClipHistory.contains(false));
    }

    // 5. Poolrooms -> InfGrass TOTAL light max(skyLight, blockLight) == 0
    @Test
    void poolroomsToInfGrassRequiresTotalLightZero() {
        // Sky light 15, block light 0 MUST NOT trigger!
        assertFalse(TransitionService.isPoolroomsToInfGrassTriggered(15, 0, 55.0));
        // Block light > 0 MUST NOT trigger!
        assertFalse(TransitionService.isPoolroomsToInfGrassTriggered(0, 1, 55.0));
        // Boundary y values excluded (52 < y < 60)
        assertFalse(TransitionService.isPoolroomsToInfGrassTriggered(0, 0, 52.0));
        assertFalse(TransitionService.isPoolroomsToInfGrassTriggered(0, 0, 60.0));
        // True only when max(sky, block) == 0 and 52 < y < 60
        assertTrue(TransitionService.isPoolroomsToInfGrassTriggered(0, 0, 52.1));
        assertTrue(TransitionService.isPoolroomsToInfGrassTriggered(0, 0, 59.9));

        FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.POOLROOMS, 10.0, 55.0, 10.0);
        player.skyLight = 0;
        player.blockLight = 0;
        FakeEnvironment env = new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(player));
        TransitionService service = new TransitionService(LOGGER, env, null);

        service.tickAll(); // triggers + remaining 1 -> BLACK_SCREEN(60)
        service.tickAll(); // remaining 0 -> teleport
        assertEquals(BackroomsLevelId.INFINITE_FIELD, player.teleportedLevel);
        assertEquals(0.0, player.teleportedX, 1e-6);
        assertEquals(31.0, player.teleportedY, 1e-6);
        assertEquals(0.0, player.teleportedZ, 1e-6);
        assertTrue(player.lastResetFallDistance);
        assertEquals(1, player.blackScreenCalls);
        assertEquals(60, player.lastBlackScreenTicks);
    }

    // 6. InfGrass -> Overworld stuck flag handling
    @Test
    void infGrassExitRedirectsToLevel0WhenStuckAndEscapesWhenNotStuck() {
        assertFalse(TransitionService.isInfGrassToOverworldTriggered(57.5, true));
        assertFalse(TransitionService.isInfGrassToOverworldTriggered(58.0, false));
        assertTrue(TransitionService.isInfGrassToOverworldTriggered(57.6, true));

        // Stuck == true -> redirects to Level 0 (0, 21, 0), NEVER invokes escapeToOverworld / SessionStore!
        FakeTransitionPlayer stuckPlayer = new FakeTransitionPlayer(BackroomsLevelId.INFINITE_FIELD, 5.0, 58.0, 5.0);
        FakeEnvironment stuckEnv = new FakeEnvironment(makeConfig(300, false, false, false), true, List.of(stuckPlayer));
        TransitionService stuckService = new TransitionService(LOGGER, stuckEnv, null);

        stuckService.tickAll();
        stuckService.tickAll();
        assertEquals(0, stuckPlayer.escapeCalls);
        assertEquals(BackroomsLevelId.LEVEL0, stuckPlayer.teleportedLevel);
        assertEquals(0.0, stuckPlayer.teleportedX, 1e-6);
        assertEquals(21.0, stuckPlayer.teleportedY, 1e-6);
        assertEquals(0.0, stuckPlayer.teleportedZ, 1e-6);

        // Stuck == false -> invokes escapeToOverworld(false) (teleport FIRST, then restore backup)
        FakeTransitionPlayer freePlayer = new FakeTransitionPlayer(BackroomsLevelId.INFINITE_FIELD, 5.0, 58.0, 5.0);
        FakeEnvironment freeEnv = new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(freePlayer));
        TransitionService freeService = new TransitionService(LOGGER, freeEnv, null);

        freeService.tickAll();
        freeService.tickAll();
        assertEquals(1, freePlayer.escapeCalls);
        assertNull(freePlayer.teleportedLevel); // handled exclusively by SessionLifecycleManager.escapeToOverworld
    }

    // 7. L324 -> InfGrass red_dirt + radius/3 + 40t glitch ramp
    @Test
    void l324ToInfGrassRequiresRedDirtAndThirdRadiusAndRampsGlitch() {
        assertFalse(TransitionService.isL324ToInfGrassTriggered("minecraft:grass_block", 120.0, 65.0, 0.0, 300));
        assertFalse(TransitionService.isL324ToInfGrassTriggered(TransitionRoute.RED_DIRT_BLOCK_ID, 99.0, 65.0, 0.0, 300));
        assertTrue(TransitionService.isL324ToInfGrassTriggered(TransitionRoute.RED_DIRT_BLOCK_ID, 100.0, 65.0, 0.0, 300));
        assertEquals(40, TransitionRoute.L324_TO_INFGRASS.delayTicks());

        FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.LEVEL324, 120.0, 65.0, 0.0);
        player.supportingCarrierId = TransitionRoute.RED_DIRT_BLOCK_ID;
        FakeEnvironment env = new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(player));
        TransitionService service = new TransitionService(LOGGER, env, null);

        float maxGlitchSeen = 0.0f;
        for (int i = 0; i <= 40; i++) {
            service.tickAll();
            maxGlitchSeen = Math.max(maxGlitchSeen, player.shader.glitchTimer());
        }
        assertTrue(maxGlitchSeen > 0.25f, "Expected glitch ramp during 40t L324->InfGrass transition");
        assertEquals(0.0f, player.shader.glitchTimer(), 1e-6f);
        assertEquals(BackroomsLevelId.INFINITE_FIELD, player.teleportedLevel);
        assertEquals(0.0, player.teleportedX, 1e-6);
        assertEquals(31.0, player.teleportedY, 1e-6);
        assertEquals(0.0, player.teleportedZ, 1e-6);
        assertTrue(player.noClipHistory.contains(true));
        assertFalse(player.noClip);
    }

    // 8. L324 -> Poolrooms y < 20 + all 16 puddle coords + 10t glitch ramp
    @Test
    void l324ToPoolroomsMatchesAll16PuddleCoordsBelowY20() {
        assertEquals(16, TransitionRoute.PUDDLE_COORDS.size());
        for (PuddleCoord puddle : TransitionRoute.PUDDLE_COORDS) {
            assertTrue(
                    TransitionService.isL324ToPoolroomsTriggered(puddle.x(), 19.9, puddle.z()),
                    "Expected puddle trigger at (" + puddle.x() + ", " + puddle.z() + ")"
            );
            assertTrue(
                    TransitionService.isL324ToPoolroomsTriggered(puddle.x() + 1.5, 19.9, puddle.z()),
                    "Expected trigger inside radius < 2 at (" + puddle.x() + ", " + puddle.z() + ")"
            );
            assertFalse(
                    TransitionService.isL324ToPoolroomsTriggered(puddle.x() + 2.0, 19.9, puddle.z()),
                    "Expected no trigger at exact distance squared == 4"
            );
            assertFalse(
                    TransitionService.isL324ToPoolroomsTriggered(puddle.x(), 20.0, puddle.z()),
                    "Expected no trigger at y == 20.0"
            );
        }

        FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.LEVEL324, 150.0, 15.0, -150.0);
        FakeEnvironment env = new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(player));
        TransitionService service = new TransitionService(LOGGER, env, null);

        float maxGlitchSeen = 0.0f;
        for (int i = 0; i <= 10; i++) {
            service.tickAll();
            maxGlitchSeen = Math.max(maxGlitchSeen, player.shader.glitchTimer());
        }
        assertTrue(maxGlitchSeen > 0.0f);
        assertEquals(0.0f, player.shader.glitchTimer(), 1e-6f);
        assertEquals(BackroomsLevelId.POOLROOMS, player.teleportedLevel);
        assertEquals(16.0, player.teleportedX, 1e-6);
        assertEquals(106.0, player.teleportedY, 1e-6);
        assertEquals(16.0, player.teleportedZ, 1e-6);
        assertTrue(player.noClipHistory.contains(true));
        assertFalse(player.noClip);
    }

    // 9. L324 wool teleporters (YELLOW +64, RED -64, GREEN ramp -> -65)
    @Test
    void l324WoolTeleportersSupportYellowRedAndGreenRamp() {
        // YELLOW_WOOL -> +64
        WoolTickResult yellow = TransitionService.evaluateWoolTeleporter(true, false, false, false, 0);
        assertEquals(WoolAction.YELLOW_UP_64, yellow.action());
        assertEquals(64.0, yellow.deltaY(), 1e-6);

        // RED_WOOL when ramp disabled -> instant -64
        WoolTickResult redInstant = TransitionService.evaluateWoolTeleporter(false, true, false, false, 0);
        assertEquals(WoolAction.RED_DOWN_64, redInstant.action());
        assertEquals(-64.0, redInstant.deltaY(), 1e-6);

        // RED_WOOL when ramp enabled -> does NOT instant teleport
        WoolTickResult redBlocked = TransitionService.evaluateWoolTeleporter(false, true, false, true, 0);
        assertEquals(WoolAction.NONE, redBlocked.action());
        assertEquals(0.0, redBlocked.deltaY(), 1e-6);

        // GREEN_WOOL ramps +4/t (glitchTimer = tick/30, max 4.0) and triggers -65 at >= 3.0 when enabled
        int tick = 0;
        WoolTickResult result = null;
        int steps = 0;
        while (steps < 30) {
            steps++;
            result = TransitionService.evaluateWoolTeleporter(false, true, true, true, tick);
            tick = result.nextGlitchTick();
            if (result.action() == WoolAction.GREEN_RAMP_DOWN_65) {
                break;
            }
            assertEquals(WoolAction.GREEN_RAMPING, result.action());
        }
        assertNotNull(result);
        assertEquals(WoolAction.GREEN_RAMP_DOWN_65, result.action());
        assertEquals(-65.0, result.deltaY(), 1e-6);
        assertEquals(0, result.nextGlitchTick());
        assertEquals(0.0f, result.nextGlitchTimer(), 1e-6f);
        assertTrue(result.resetGlitch());
        assertEquals(23, steps); // 23 * 4 = 92; 92 / 30 = 3.0667 >= 3.0

        // When ramp disabled, GREEN_WOOL clamps at 120 / 30 = 4.0 without teleporting
        int visualTick = 0;
        for (int i = 0; i < 40; i++) {
            WoolTickResult visual = TransitionService.evaluateWoolTeleporter(false, false, true, false, visualTick);
            assertEquals(WoolAction.GREEN_RAMPING, visual.action());
            assertEquals(0.0, visual.deltaY(), 1e-6);
            visualTick = visual.nextGlitchTick();
        }
        assertEquals(120, visualTick);
    }

    // 10. Fixed party-mode: stairwell players keep relative offset, non-stairwell companions land at target spawnPos
    @Test
    void partyModeKeepsStairwellOffsetAndPlacesOtherChunkCompanionsAtTargetSpawnPos() {
        FakeTransitionPlayer trigger = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 20.5, 11.0, 35.25);
        FakeTransitionPlayer sameChunkCompanion = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 22.0, 12.0, 36.5);
        FakeTransitionPlayer farCompanion = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 100.5, 22.0, 200.5);

        FakeEnvironment env = new FakeEnvironment(
                makeConfig(300, true, false, false),
                false,
                List.of(trigger, sameChunkCompanion, farCompanion)
        );
        TransitionService service = new TransitionService(LOGGER, env, null);

        for (int i = 0; i <= 30; i++) {
            service.tickAll();
        }

        // Trigger player keeps relative offset in L1
        assertEquals(BackroomsLevelId.LEVEL1, trigger.teleportedLevel);
        assertEquals(4.5, trigger.teleportedX, 1e-6);
        assertEquals(26.0, trigger.teleportedY, 1e-6);
        assertEquals(3.25, trigger.teleportedZ, 1e-6);

        // Companion in same stairwell chunk keeps relative offset
        assertEquals(BackroomsLevelId.LEVEL1, sameChunkCompanion.teleportedLevel);
        assertEquals(6.0, sameChunkCompanion.teleportedX, 1e-6);
        assertEquals(27.0, sameChunkCompanion.teleportedY, 1e-6);
        assertEquals(4.5, sameChunkCompanion.teleportedZ, 1e-6);

        // Companion in another chunk lands safely at Level 1 spawnPos (6, 22, 3), NEVER y=35+ above ceiling!
        assertEquals(BackroomsLevelId.LEVEL1, farCompanion.teleportedLevel);
        assertEquals(6.0, farCompanion.teleportedX, 1e-6);
        assertEquals(22.0, farCompanion.teleportedY, 1e-6);
        assertEquals(3.0, farCompanion.teleportedZ, 1e-6);

        // Same check for L1 -> L2 party mode
        FakeTransitionPlayer l1Trigger = new FakeTransitionPlayer(BackroomsLevelId.LEVEL1, 20.5, 12.0, 35.25);
        FakeTransitionPlayer l1Far = new FakeTransitionPlayer(BackroomsLevelId.LEVEL1, 150.0, 25.0, 150.0);
        FakeEnvironment env2 = new FakeEnvironment(makeConfig(300, true, false, false), false, List.of(l1Trigger, l1Far));
        TransitionService service2 = new TransitionService(LOGGER, env2, null);

        for (int i = 0; i <= 30; i++) {
            service2.tickAll();
        }

        assertEquals(BackroomsLevelId.LEVEL2, l1Trigger.teleportedLevel);
        assertEquals(3.5, l1Trigger.teleportedX, 1e-6);
        assertEquals(20.0, l1Trigger.teleportedY, 1e-6);
        assertEquals(3.25, l1Trigger.teleportedZ, 1e-6);

        assertEquals(BackroomsLevelId.LEVEL2, l1Far.teleportedLevel);
        assertEquals(0.5, l1Far.teleportedX, 1e-6);
        assertEquals(20.0, l1Far.teleportedY, 1e-6);
        assertEquals(8.0, l1Far.teleportedZ, 1e-6);
    }

    // 11. Respawn during active Level2Warp preserves warpAngle & prevInvulnerable, clamps void death < 0
    @Test
    void noEscapeSequencePreservesWarpAngleAndPrevInvulnerableAndClampsVoidDeath() {
        // Void rescue predicate
        assertTrue(DeathAndVoidListener.shouldVoidRescue(BackroomsLevelId.LEVEL0, -0.1));
        assertFalse(DeathAndVoidListener.shouldVoidRescue(BackroomsLevelId.LEVEL0, 0.0));
        assertTrue(DeathAndVoidListener.shouldVoidRescue(BackroomsLevelId.POOLROOMS, -64.5));
        assertFalse(DeathAndVoidListener.shouldVoidRescue(BackroomsLevelId.OVERWORLD, -100.0));

        // Void death < 0 clamps to spawnPos while preserving yaw/pitch
        DeathAndVoidListener.RespawnTarget clamped = DeathAndVoidListener.resolveRespawnTarget(
                BackroomsLevelId.LEVEL1, 42.0, -5.0, -19.0, 123.5f, -15.0f
        );
        assertEquals(6.0, clamped.x(), 1e-6);
        assertEquals(22.0, clamped.y(), 1e-6);
        assertEquals(3.0, clamped.z(), 1e-6);
        assertEquals(123.5f, clamped.yaw(), 1e-5f);
        assertEquals(-15.0f, clamped.pitch(), 1e-5f);

        // Normal death >= 0 preserves exact coords & yaw/pitch
        DeathAndVoidListener.RespawnTarget exact = DeathAndVoidListener.resolveRespawnTarget(
                BackroomsLevelId.LEVEL2, 12.5, 20.0, -44.25, -45.0f, 10.0f
        );
        assertEquals(12.5, exact.x(), 1e-6);
        assertEquals(20.0, exact.y(), 1e-6);
        assertEquals(-44.25, exact.z(), 1e-6);
        assertEquals(-45.0f, exact.yaw(), 1e-5f);
        assertEquals(10.0f, exact.pitch(), 1e-5f);

        // Active Level2Warp during youCantEscape respawn sequence
        DeathAndVoidListener listener = new DeathAndVoidListener(LOGGER);
        FakeNoEscapePlayer player = new FakeNoEscapePlayer(true); // prevInvulnerable == true!
        final float activeWarpAngle = 0.025f;
        player.shader.levelId(3).warpAngle(activeWarpAngle);

        listener.startNoEscapeSequence(player);
        assertTrue(player.invulnerable);
        assertTrue(player.vanished);
        assertEquals(2, player.shader.overlayState());
        assertEquals(1, player.noEscapeTitleCalls);
        assertEquals(1, player.noEscapeSoundCalls);
        assertEquals(activeWarpAngle, player.shader.warpAngle(), 1e-6f);

        // Advance to t = 119 (just before 6000ms)
        for (int i = 0; i < 119; i++) {
            listener.tickAll();
        }
        assertTrue(player.invulnerable);
        assertTrue(player.vanished);

        // Advance to t = 120 (6000ms): unvanish + restore prevInvulnerable (true!) + overlayState=6
        listener.tickAll();
        assertFalse(player.vanished);
        assertTrue(player.invulnerable, "prevInvulnerable=true MUST be restored, NEVER hardcoded false");
        assertEquals(6, player.shader.overlayState());
        assertEquals(0.0f, player.shader.staticProgress(), 1e-6f);
        assertEquals(activeWarpAngle, player.shader.warpAngle(), 1e-6f);
        assertTrue(player.particleCalls > 0);

        // Advance to t = 140 (7000ms): midpoint staticProgress = 0.5, warpAngle still untouched!
        for (int i = 0; i < 20; i++) {
            listener.tickAll();
        }
        assertEquals(6, player.shader.overlayState());
        assertEquals(0.5f, player.shader.staticProgress(), 1e-4f);
        assertEquals(activeWarpAngle, player.shader.warpAngle(), 1e-6f);

        // Codec prioritizes staticProgress when overlayState == 6
        int encodedStatic = WorldDayCodec.encodeWorldDay(player.shader);
        WorldDayCodec.DecodedWorldDay decodedStatic = WorldDayCodec.decodeWorldDay(encodedStatic);
        assertEquals(6, decodedStatic.overlayState());
        assertEquals(0.5f, decodedStatic.staticProgress(), 0.01f);

        // Advance to t = 160 (8000ms): clears ONLY overlayState=0 & staticProgress=0; warpAngle resumes!
        for (int i = 0; i < 20; i++) {
            listener.tickAll();
        }
        assertFalse(listener.isInNoEscapeSequence(player.uniqueId()));
        assertEquals(0, player.shader.overlayState());
        assertEquals(0.0f, player.shader.staticProgress(), 1e-6f);
        assertEquals(activeWarpAngle, player.shader.warpAngle(), 1e-6f);
        assertTrue(player.clearTitleCalls > 0);

        // Codec resumes outputting warpAngle cleanly after static ends
        int encodedWarp = WorldDayCodec.encodeWorldDay(player.shader);
        WorldDayCodec.DecodedWorldDay decodedWarp = WorldDayCodec.decodeWorldDay(encodedWarp);
        assertEquals(0, decodedWarp.overlayState());
        assertEquals(activeWarpAngle, decodedWarp.warpAngle(), 0.001f);

        // Verify cleanupAll restores prevInvulnerable=true if plugin disables mid-sequence
        FakeNoEscapePlayer midQuitPlayer = new FakeNoEscapePlayer(true);
        listener.startNoEscapeSequence(midQuitPlayer);
        assertTrue(midQuitPlayer.vanished);
        listener.cleanupAll();
        assertFalse(midQuitPlayer.vanished);
        assertTrue(midQuitPlayer.invulnerable);
        assertEquals(0, midQuitPlayer.shader.overlayState());
    }

    // 12. prevInvulnerable = false restore path (normal player)
    @Test
    void noEscapeSequenceRestoresPrevInvulnerableFalseAt6000AndOnCleanup() {
        DeathAndVoidListener listener = new DeathAndVoidListener(LOGGER);
        FakeNoEscapePlayer player = new FakeNoEscapePlayer(false);

        listener.startNoEscapeSequence(player);
        assertTrue(player.invulnerable);
        assertTrue(player.vanished);

        for (int i = 0; i < 120; i++) {
            listener.tickAll();
        }
        assertFalse(player.vanished);
        assertFalse(player.invulnerable, "prevInvulnerable=false MUST be restored at t=120");
        assertEquals(6, player.shader.overlayState());

        // Cleanup mid-sequence before t=120 also restores false
        FakeNoEscapePlayer earlyCleanup = new FakeNoEscapePlayer(false);
        listener.startNoEscapeSequence(earlyCleanup);
        assertTrue(earlyCleanup.invulnerable);
        listener.cleanupNoEscapeSequence(earlyCleanup.uniqueId());
        assertFalse(earlyCleanup.vanished);
        assertFalse(earlyCleanup.invulnerable);
        assertEquals(0, earlyCleanup.shader.overlayState());
    }

    // 13. cleanupAll() mid L2 -> Poolrooms restores noclip, resets glitchTimer, clears overlay & green wool glitch
    @Test
    void cleanupAllMidL2ToPoolroomsAndWithPendingOverlayAndWoolGlitch() {
        FakeTransitionPlayer l2Player = new FakeTransitionPlayer(BackroomsLevelId.LEVEL2, 0.5, 20.0, -305.0);
        FakeTransitionPlayer woolPlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL324, 10.0, 65.0, 10.0);
        woolPlayer.blockBelow2 = Material.GREEN_WOOL;
        FakeTransitionPlayer overlayPlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 0.0, 25.0, 0.0);

        FakeEnvironment env = new FakeEnvironment(
                makeConfig(300, false, false, false),
                false,
                List.of(l2Player, woolPlayer, overlayPlayer)
        );
        TransitionService service = new TransitionService(LOGGER, env, null);

        // Advance L2->Poolrooms to tick remaining=14 (noclip=true, glitch>0, and black screen overlay active)
        // Trigger overlayPlayer at i==50 so by i==96 it has completed L0->L1 and only has overlayClearAtTick pending
        for (int i = 0; i <= 96; i++) {
            if (i == 50) {
                overlayPlayer.y = 10.0;
            }
            service.tickAll();
        }
        assertTrue(service.isTransitioning(l2Player.uniqueId()));
        assertTrue(l2Player.noClip, "Expected noclip active at remaining=14");
        assertTrue(l2Player.shader.glitchTimer() > 0.0f);
        assertTrue(service.hasGreenWoolGlitch(woolPlayer.uniqueId()));
        assertTrue(woolPlayer.shader.glitchTimer() > 0.0f);
        assertFalse(service.isTransitioning(overlayPlayer.uniqueId()));
        assertTrue(service.hasOverlayClearPending(overlayPlayer.uniqueId()));

        service.cleanupAll();

        assertFalse(service.isTransitioning(l2Player.uniqueId()));
        assertFalse(l2Player.noClip, "cleanupAll MUST restore noclip");
        assertEquals(0.0f, l2Player.shader.glitchTimer(), 1e-6f);
        assertTrue(l2Player.clearOverlayCalls > 0);
        assertFalse(service.hasGreenWoolGlitch(woolPlayer.uniqueId()));
        assertEquals(0.0f, woolPlayer.shader.glitchTimer(), 1e-6f);
        assertFalse(service.hasOverlayClearPending(overlayPlayer.uniqueId()));
        assertTrue(overlayPlayer.clearOverlayCalls > 0);
        assertFalse(service.hasActiveBridge(l2Player.uniqueId()));
        assertFalse(service.hasActiveBridge(overlayPlayer.uniqueId()));
    }

    // 14. tickLevel324Wool runtime loop: cooldown enforcement + leaving Level 324 glitch reset
    @Test
    void tickLevel324WoolEnforcesCooldownAndResetsGlitchWhenLeavingLevel324() {
        FakeTransitionPlayer yellowPlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL324, 10.0, 65.0, 10.0);
        yellowPlayer.blockBelow3 = Material.YELLOW_WOOL;
        FakeTransitionPlayer greenPlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL324, 20.0, 130.0, 20.0);
        greenPlayer.blockBelow2 = Material.GREEN_WOOL;

        FakeEnvironment env = new FakeEnvironment(
                makeConfig(300, false, false, true),
                false,
                List.of(yellowPlayer, greenPlayer)
        );
        TransitionService service = new TransitionService(LOGGER, env, null);

        // Tick 1: yellow teleports +64 and starts 5t cooldown
        service.tickAll();
        assertEquals(129.0, yellowPlayer.y, 1e-6);

        // Ticks 2..5: still on cooldown -> must NOT teleport again
        for (int i = 0; i < 4; i++) {
            service.tickAll();
            assertEquals(129.0, yellowPlayer.y, 1e-6);
        }

        // Tick 6: cooldown expired -> teleports +64 again
        service.tickAll();
        assertEquals(193.0, yellowPlayer.y, 1e-6);

        // Green player ramps glitch while on Level 324
        assertTrue(greenPlayer.shader.glitchTimer() > 0.0f);
        assertTrue(service.hasGreenWoolGlitch(greenPlayer.uniqueId()));

        // Leaving Level 324 to another Backrooms level MUST reset glitchTimer to 0.0f
        greenPlayer.level = BackroomsLevelId.LEVEL0;
        greenPlayer.y = 25.0;
        service.tickAll();
        assertFalse(service.hasGreenWoolGlitch(greenPlayer.uniqueId()));
        assertEquals(0.0f, greenPlayer.shader.glitchTimer(), 1e-6f);

        // Also test leaving Level 324 to Overworld resets glitchTimer
        greenPlayer.level = BackroomsLevelId.LEVEL324;
        greenPlayer.y = 130.0;
        service.tickAll();
        assertTrue(greenPlayer.shader.glitchTimer() > 0.0f);
        greenPlayer.level = BackroomsLevelId.OVERWORLD;
        service.tickAll();
        assertFalse(service.hasGreenWoolGlitch(greenPlayer.uniqueId()));
        assertEquals(0.0f, greenPlayer.shader.glitchTimer(), 1e-6f);
    }

    // 15. Active transition cancellation on world change, blockedPredicate, and disconnect
    @Test
    void activeTransitionAbortsOnWorldChangeBlockedAndDisconnect() {
        FakeTransitionPlayer worldChangePlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL2, 0.5, 20.0, -305.0);
        FakeTransitionPlayer blockedPlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL2, 0.5, 20.0, -305.0);
        FakeTransitionPlayer disconnectPlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL2, 0.5, 20.0, -305.0);
        List<UUID> blocked = new ArrayList<>();

        FakeEnvironment env = new FakeEnvironment(
                makeConfig(300, false, false, false),
                false,
                List.of(worldChangePlayer, blockedPlayer, disconnectPlayer)
        );
        TransitionService service = new TransitionService(LOGGER, env, blocked::contains);

        // Run until remaining=14 so noclip=true, glitch>0, and black screen overlay is active
        for (int i = 0; i <= 96; i++) {
            service.tickAll();
        }
        assertTrue(worldChangePlayer.noClip);
        assertTrue(blockedPlayer.noClip);
        assertTrue(disconnectPlayer.noClip);

        // Trigger all 3 abort conditions
        worldChangePlayer.level = BackroomsLevelId.LEVEL0;
        blocked.add(blockedPlayer.uniqueId());
        disconnectPlayer.online = false;

        service.tickAll();

        // World change player: fully restored and overlay cleared
        assertFalse(service.isTransitioning(worldChangePlayer.uniqueId()));
        assertFalse(service.hasActiveBridge(worldChangePlayer.uniqueId()));
        assertFalse(service.hasOverlayClearPending(worldChangePlayer.uniqueId()));
        assertFalse(worldChangePlayer.noClip);
        assertEquals(0.0f, worldChangePlayer.shader.glitchTimer(), 1e-6f);
        assertTrue(worldChangePlayer.clearOverlayCalls > 0);

        // Blocked player: fully restored and overlay cleared
        assertFalse(service.isTransitioning(blockedPlayer.uniqueId()));
        assertFalse(service.hasActiveBridge(blockedPlayer.uniqueId()));
        assertFalse(service.hasOverlayClearPending(blockedPlayer.uniqueId()));
        assertFalse(blockedPlayer.noClip);
        assertEquals(0.0f, blockedPlayer.shader.glitchTimer(), 1e-6f);
        assertTrue(blockedPlayer.clearOverlayCalls > 0);

        // Disconnected player: noclip restored, glitch reset, overlay NOT called while offline
        assertFalse(service.isTransitioning(disconnectPlayer.uniqueId()));
        assertFalse(service.hasActiveBridge(disconnectPlayer.uniqueId()));
        assertFalse(service.hasOverlayClearPending(disconnectPlayer.uniqueId()));
        assertFalse(disconnectPlayer.noClip);
        assertEquals(0.0f, disconnectPlayer.shader.glitchTimer(), 1e-6f);
        assertEquals(0, disconnectPlayer.clearOverlayCalls);
    }

    // 16. party-mode skips companions on cooldown
    @Test
    void partyModeSkipsCompanionsOnCooldown() {
        FakeTransitionPlayer trigger = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 20.5, 11.0, 35.25);
        FakeTransitionPlayer cooldownCompanion = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 22.0, 11.0, 36.5);
        FakeTransitionPlayer readyCompanion = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 100.5, 22.0, 200.5);

        // Put cooldownCompanion on cooldown by completing its own L0->L1 transition (then returning it to L0)
        List<FakeTransitionPlayer> dynamicPlayers = new ArrayList<>(List.of(cooldownCompanion));
        FakeEnvironment sharedEnv = new FakeEnvironment(makeConfig(300, true, false, false), false, dynamicPlayers);
        TransitionService service = new TransitionService(LOGGER, sharedEnv, null);

        for (int i = 0; i <= 30; i++) {
            service.tickAll();
        }
        assertEquals(BackroomsLevelId.LEVEL1, cooldownCompanion.teleportedLevel);
        // Move cooldownCompanion back to L0 while still inside the 20t post-transition cooldown
        cooldownCompanion.level = BackroomsLevelId.LEVEL0;
        cooldownCompanion.y = 22.0; // above trigger threshold so it doesn't self-trigger
        cooldownCompanion.teleportedLevel = null;

        // Add trigger and readyCompanion in L0 while cooldownCompanion is on cooldown
        dynamicPlayers.add(trigger);
        dynamicPlayers.add(readyCompanion);

        service.tickAll();
        assertTrue(service.isTransitioning(trigger.uniqueId()));
        assertTrue(service.isTransitioning(readyCompanion.uniqueId()));
        assertFalse(service.isTransitioning(cooldownCompanion.uniqueId()),
                "party-mode MUST skip companions currently on cooldown");
    }

    // 17. youCantEscape cleanup on world switch, second death, quit during t=120..159, and overlay guard
    @Test
    void noEscapeSequenceCleanupOnSecondDeathQuitMidStaticAndGuardsForeignOverlay() {
        DeathAndVoidListener listener = new DeathAndVoidListener(LOGGER);

        // Second death / restart mid-sequence cleanly resets previous state without double-restore leak
        FakeNoEscapePlayer secondDeath = new FakeNoEscapePlayer(true);
        listener.startNoEscapeSequence(secondDeath);
        for (int i = 0; i < 50; i++) {
            listener.tickAll();
        }
        assertTrue(secondDeath.vanished);
        listener.startNoEscapeSequence(secondDeath);
        assertTrue(listener.isInNoEscapeSequence(secondDeath.uniqueId()));
        assertTrue(secondDeath.vanished);
        assertTrue(secondDeath.invulnerable);
        assertEquals(2, secondDeath.noEscapeTitleCalls);

        // World switch cleanup clears sequence & restores state
        listener.cleanupNoEscapeSequence(secondDeath.uniqueId());
        assertFalse(listener.isInNoEscapeSequence(secondDeath.uniqueId()));
        assertFalse(secondDeath.vanished);
        assertTrue(secondDeath.invulnerable);
        assertEquals(0, secondDeath.shader.overlayState());

        // Quit during t=120..159 removes sequence without sending shader/title calls to offline player
        FakeNoEscapePlayer quitMidStatic = new FakeNoEscapePlayer(false);
        listener.startNoEscapeSequence(quitMidStatic);
        for (int i = 0; i < 130; i++) {
            listener.tickAll();
        }
        assertEquals(6, quitMidStatic.shader.overlayState());
        assertTrue(quitMidStatic.shader.staticProgress() > 0.0f);
        quitMidStatic.online = false;
        listener.tickAll();
        assertFalse(listener.isInNoEscapeSequence(quitMidStatic.uniqueId()));
        assertEquals(0, quitMidStatic.clearTitleCalls);

        // Foreign overlayState=1 MUST NOT be overwritten by t=120..160 updates
        FakeNoEscapePlayer foreignOverlay = new FakeNoEscapePlayer(false);
        listener.startNoEscapeSequence(foreignOverlay);
        foreignOverlay.shader.overlayState(1);
        for (int i = 0; i < 160; i++) {
            listener.tickAll();
        }
        assertEquals(1, foreignOverlay.shader.overlayState(),
                "tickNoEscapeSequence MUST NOT overwrite unrelated overlayState=1");
        assertEquals(0.0f, foreignOverlay.shader.staticProgress(), 1e-6f);
    }

    // 18. GREEN_WOOL ramp explicitly tested with redWoolThreeBelow = false
    @Test
    void greenWoolRampTriggersWithoutRedWoolThreeBelow() {
        int tick = 0;
        WoolTickResult result = null;
        int steps = 0;
        while (steps < 30) {
            steps++;
            result = TransitionService.evaluateWoolTeleporter(false, false, true, true, tick);
            tick = result.nextGlitchTick();
            if (result.action() == WoolAction.GREEN_RAMP_DOWN_65) {
                break;
            }
            assertEquals(WoolAction.GREEN_RAMPING, result.action());
        }
        assertNotNull(result);
        assertEquals(WoolAction.GREEN_RAMP_DOWN_65, result.action());
        assertEquals(-65.0, result.deltaY(), 1e-6);
        assertEquals(23, steps);
    }

    // 19. activeBridges removed after overlayClearAtTick expires (both online and offline)
    @Test
    void activeBridgesRemovedWhenOverlayClearExpiresOnlineAndOffline() {
        FakeTransitionPlayer onlinePlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 0.0, 10.0, 0.0);
        FakeTransitionPlayer offlinePlayer = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 0.0, 10.0, 0.0);

        FakeEnvironment env = new FakeEnvironment(
                makeConfig(300, false, false, false),
                false,
                List.of(onlinePlayer, offlinePlayer)
        );
        TransitionService service = new TransitionService(LOGGER, env, null);

        // Complete L0->L1 (30t countdown, lights_out stays 80t -> 50t remaining after teleport)
        for (int i = 0; i <= 30; i++) {
            service.tickAll();
        }
        assertFalse(service.isTransitioning(onlinePlayer.uniqueId()));
        assertTrue(service.hasOverlayClearPending(onlinePlayer.uniqueId()));
        assertTrue(service.hasActiveBridge(onlinePlayer.uniqueId()));
        assertTrue(service.hasActiveBridge(offlinePlayer.uniqueId()));

        // offlinePlayer disconnects after teleport while overlay clear is still pending
        offlinePlayer.online = false;

        // Advance until lights_out overlay expires
        for (int i = 0; i < 60; i++) {
            service.tickAll();
        }

        assertFalse(service.hasOverlayClearPending(onlinePlayer.uniqueId()));
        assertFalse(service.hasActiveBridge(onlinePlayer.uniqueId()),
                "activeBridges entry MUST be removed once overlayClearAtTick expires (online)");
        assertTrue(onlinePlayer.clearOverlayCalls > 0);

        assertFalse(service.hasOverlayClearPending(offlinePlayer.uniqueId()));
        assertFalse(service.hasActiveBridge(offlinePlayer.uniqueId()),
                "activeBridges entry MUST be removed once overlayClearAtTick expires (offline)");
        assertEquals(0, offlinePlayer.clearOverlayCalls);
    }

    // 20. L1 -> L324 preserves -90 yaw delta even if client look packets arrive during countdown
    @Test
    void l1ToL324AppliesYawDeltaReliablyWhenLookPacketArrivesMidCountdown() {
        FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.LEVEL1, 10.0, 27.0, 10.0);
        player.yaw = 180.0f;
        player.blockBelow2 = Material.BLUE_WOOL;
        FakeEnvironment env = new FakeEnvironment(makeConfig(300, false, true, false), false, List.of(player));
        TransitionService service = new TransitionService(LOGGER, env, null);

        service.tickAll(); // t=30: sets yaw to 90.0f
        assertEquals(90.0f, player.yaw, 1e-4f);

        // Simulate client look packet reverting yaw back to 180.0f mid-countdown
        player.yaw = 180.0f;
        for (int i = 0; i < 30; i++) {
            service.tickAll();
        }

        assertEquals(BackroomsLevelId.LEVEL324, player.teleportedLevel);
        assertEquals(90.0f, player.teleportedYaw, 1e-4f);
    }

    // 21. Disconnect before auto-respawn retains Backrooms death target and resumes on reconnect (PR #8 Inline #11)
    @Test
    void disconnectBeforeAutoRespawnRetainsDeathTargetAndResumesOnReconnect() {
        DeathAndVoidListener listener = new DeathAndVoidListener(LOGGER);
        UUID playerId = UUID.randomUUID();
        DeathAndVoidListener.RespawnTarget target = DeathAndVoidListener.resolveRespawnTarget(
                BackroomsLevelId.LEVEL1, 14.5, 22.0, -8.25, 45.0f, -10.0f
        );
        listener.recordDeathTarget(playerId, target);

        // Player disconnects while still dead before auto-respawn fires
        listener.handlePlayerQuitState(playerId, true);
        assertEquals(target, listener.getPendingDeathTarget(playerId),
                "Pending Backrooms death target MUST be preserved when player quits while dead");

        // Player reconnects still dead -> should reschedule auto-respawn and keep target for respawn event
        assertTrue(listener.handlePlayerJoinDeathState(playerId, true));
        assertEquals(target, listener.consumeDeathTarget(playerId));
        assertNull(listener.getPendingDeathTarget(playerId));

        // After respawn consumes target, youCantEscape starts normally
        FakeNoEscapePlayer respawned = new FakeNoEscapePlayer(false);
        listener.startNoEscapeSequence(respawned);
        assertTrue(listener.isInNoEscapeSequence(respawned.uniqueId()));

        // Reconnect while NOT dead prunes stale death target
        UUID staleId = UUID.randomUUID();
        listener.recordDeathTarget(staleId, target);
        assertFalse(listener.handlePlayerJoinDeathState(staleId, false));
        assertNull(listener.getPendingDeathTarget(staleId));

        // Quit while NOT dead removes any stale death target
        UUID aliveId = UUID.randomUUID();
        listener.recordDeathTarget(aliveId, target);
        listener.handlePlayerQuitState(aliveId, false);
        assertNull(listener.getPendingDeathTarget(aliveId));
    }

    // 22. Viewer disconnect and reconnect during ticks 0..119 hides vanished target again (PR #8 Inline #12)
    @Test
    void viewerDisconnectAndReconnectDuringNoEscapeRehidesTarget() {
        DeathAndVoidListener listener = new DeathAndVoidListener(LOGGER);
        FakeNoEscapePlayer target = new FakeNoEscapePlayer(false);
        UUID viewerId = UUID.randomUUID();
        int[] hideCalls = {0};

        listener.startNoEscapeSequence(target);

        // Initial hide at t=0
        assertTrue(DeathAndVoidListener.hideFromViewerIfVisible(
                target.uniqueId(), true, viewerId, true, target.hiddenFromViewers, () -> hideCalls[0]++
        ));
        assertEquals(1, hideCalls[0]);
        assertTrue(target.hiddenFromViewers.contains(viewerId));

        // Even if viewerId is still in hiddenFromViewers, viewer.canSee(target) == true triggers hide again
        assertTrue(DeathAndVoidListener.hideFromViewerIfVisible(
                target.uniqueId(), true, viewerId, true, target.hiddenFromViewers, () -> hideCalls[0]++
        ));
        assertEquals(2, hideCalls[0]);

        // Viewer already hidden (canSee == false) does not trigger redundant hide
        assertFalse(DeathAndVoidListener.hideFromViewerIfVisible(
                target.uniqueId(), true, viewerId, false, target.hiddenFromViewers, () -> hideCalls[0]++
        ));
        assertEquals(2, hideCalls[0]);

        // Self-hide is always skipped
        assertFalse(DeathAndVoidListener.hideFromViewerIfVisible(
                target.uniqueId(), true, target.uniqueId(), true, target.hiddenFromViewers, () -> hideCalls[0]++
        ));
        assertEquals(2, hideCalls[0]);

        // Viewer quits during ticks 0..119 -> removed from active sequence's hiddenFromViewers
        listener.handlePlayerQuitState(viewerId, false);
        assertFalse(target.hiddenFromViewers.contains(viewerId),
                "Quitting viewer MUST be removed from active sequence hiddenFromViewers");

        // Viewer reconnects during ticks 0..119 -> re-hidden and re-added
        for (int i = 0; i < 60; i++) {
            listener.tickAll();
        }
        assertTrue(DeathAndVoidListener.hideFromViewerIfVisible(
                target.uniqueId(), true, viewerId, true, target.hiddenFromViewers, () -> hideCalls[0]++
        ));
        assertEquals(3, hideCalls[0]);
        assertTrue(target.hiddenFromViewers.contains(viewerId));
    }

    // 23. INFGRASS_TO_OVERWORLD logs accurately when player arrived in Overworld with pending restore/quarantine
    @Test
    void infGrassEscapeFailureLogsAccurateWorldWhenPlayerArrivedInOverworld() {
        List<String> messages = new ArrayList<>();
        Logger capturingLogger = Logger.getLogger("InfGrassEscapeLogTest");
        capturingLogger.setUseParentHandlers(false);
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) { messages.add(record.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        capturingLogger.addHandler(handler);
        try {
            FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.INFINITE_FIELD, 5.0, 58.0, 5.0) {
                @Override
                public boolean escapeToOverworld(boolean stuckInTheBackrooms) {
                    this.level = BackroomsLevelId.OVERWORLD;
                    return false; // arrived in Overworld, restore/quarantine pending
                }
            };
            FakeEnvironment env = new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(player));
            TransitionService service = new TransitionService(capturingLogger, env, null);
            service.tickAll();
            service.tickAll();

            assertEquals(1, messages.size());
            assertTrue(messages.get(0).contains("pending restore/quarantine"),
                    "Expected accurate Overworld restore/quarantine warning, got: " + messages.get(0));
            assertFalse(messages.get(0).contains("remains in Infinite Field"));
        } finally {
            capturingLogger.removeHandler(handler);
        }
    }

    // 24. M-3: theback:lights_on fires exactly 80 ticks after showLightsOut on L0->L1, L1->L2, L1->L324
    @Test
    void lightsOutEmitsLightsOnAfter80TicksAndNotOnBlackScreenOrCleanup() {
        // L0 -> L1
        FakeTransitionPlayer l0 = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 0.0, 10.0, 0.0);
        assertLightsOutTriggersLightsOnAt80Ticks(l0, makeConfig(300, false, false, false));

        // L1 -> L2
        FakeTransitionPlayer l1 = new FakeTransitionPlayer(BackroomsLevelId.LEVEL1, 0.0, 11.0, 0.0);
        assertLightsOutTriggersLightsOnAt80Ticks(l1, makeConfig(300, false, false, false));

        // L1 -> L324
        FakeTransitionPlayer l1Blue = new FakeTransitionPlayer(BackroomsLevelId.LEVEL1, 10.0, 27.0, 10.0);
        l1Blue.blockBelow2 = Material.BLUE_WOOL;
        assertLightsOutTriggersLightsOnAt80Ticks(l1Blue, makeConfig(300, false, true, false));

        // Black-screen-only route (POOLROOMS -> INFGRASS) must NOT emit lights_on
        FakeTransitionPlayer pool = new FakeTransitionPlayer(BackroomsLevelId.POOLROOMS, 0.0, 55.0, 0.0);
        pool.skyLight = 0;
        pool.blockLight = 0;
        TransitionService poolSvc = new TransitionService(
                LOGGER, new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(pool)), null);
        for (int i = 0; i < 70; i++) {
            poolSvc.tickAll();
        }
        assertEquals(1, pool.blackScreenCalls);
        assertEquals(1, pool.clearOverlayCalls);
        assertEquals(0, pool.lightsOnCalls, "Non-lights-out black screen MUST NOT emit theback:lights_on");

        // cleanupAll() before tick 80 clears overlay without emitting lights_on
        FakeTransitionPlayer aborted = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 0.0, 10.0, 0.0);
        TransitionService abortSvc = new TransitionService(
                LOGGER, new FakeEnvironment(makeConfig(300, false, false, false), false, List.of(aborted)), null);
        for (int i = 0; i < 40; i++) {
            abortSvc.tickAll();
        }
        assertEquals(1, aborted.lightsOutCalls);
        assertEquals(0, aborted.lightsOnCalls);
        abortSvc.cleanupAll();
        assertEquals(0, aborted.lightsOnCalls, "cleanupAll() MUST NOT emit theback:lights_on");
        assertTrue(aborted.clearOverlayCalls > 0);
    }

    private static void assertLightsOutTriggersLightsOnAt80Ticks(FakeTransitionPlayer player, TheBackConfig cfg) {
        TransitionService service = new TransitionService(
                LOGGER, new FakeEnvironment(cfg, false, List.of(player)), null);
        // Tick 1 fires showLightsOut(80) and schedules clear at tickCounter = 81.
        service.tickAll();
        assertEquals(1, player.lightsOutCalls);
        assertEquals(0, player.lightsOnCalls);

        // Ticks 2..80: lights_on must NOT fire early.
        for (int i = 2; i <= 80; i++) {
            service.tickAll();
            assertEquals(0, player.lightsOnCalls, "lights_on must not fire before tick 81 (at tick " + i + ")");
        }

        // Tick 81: overlay expires and lights_on fires exactly once.
        service.tickAll();
        assertEquals(1, player.lightsOnCalls, "lights_on MUST fire when 80t lights-out overlay expires");
        assertEquals(1, player.clearOverlayCalls);

        // Subsequent ticks must not replay lights_on.
        for (int i = 0; i < 10; i++) {
            service.tickAll();
        }
        assertEquals(1, player.lightsOnCalls);
    }

    @Test
    void escapingToOverworldCancelsPendingLightsOnOverlay() {
        TheBackConfig cfg = makeConfig(300, false, false, false);
        FakeTransitionPlayer player = new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, 20.5, 11.0, 35.25);
        TransitionService service = new TransitionService(
                LOGGER, new FakeEnvironment(cfg, false, List.of(player)), null);

        // Tick 1: starts L0->L1 transition, emits LIGHTS_OUT(80), schedules clear & lights_on at tick 81.
        service.tickAll();
        assertEquals(1, player.lightsOutCalls);
        assertEquals(0, player.lightsOnCalls);

        // Complete the teleport to LEVEL1 at tick 31 (overlay still pending for 50 more ticks).
        for (int i = 0; i < 30; i++) {
            service.tickAll();
        }
        assertEquals(BackroomsLevelId.LEVEL1, player.level);
        assertFalse(service.isTransitioning(player.uniqueId()));
        assertEquals(0, player.lightsOnCalls);

        // Changing to another Backrooms level keeps pending lights_on intact.
        service.handleWorldChanged(player.uniqueId(), BackroomsLevelId.LEVEL1, null);
        assertEquals(0, player.clearOverlayCalls);

        // Player escapes to Overworld before tick 81 -> cancels pending lights_on and clears overlay silently.
        player.level = BackroomsLevelId.OVERWORLD;
        service.handleWorldChanged(player.uniqueId(), BackroomsLevelId.OVERWORLD, null);
        assertEquals(1, player.clearOverlayCalls);
        assertEquals(0, player.lightsOnCalls);

        // Advancing well past tick 81 must NOT fire theback:lights_on in Overworld.
        for (int i = 0; i < 100; i++) {
            service.tickAll();
        }
        assertEquals(0, player.lightsOnCalls);
    }

    // ---------- Minimal Test Fakes ----------

    private static final class FakeEnvironment implements TransitionEnvironment {
        private final TheBackConfig config;
        private final boolean stuck;
        private final List<FakeTransitionPlayer> players;

        private FakeEnvironment(TheBackConfig config, boolean stuck, List<FakeTransitionPlayer> players) {
            this.config = config;
            this.stuck = stuck;
            this.players = players;
        }

        @Override
        public Collection<? extends TransitionPlayerBridge> onlinePlayers() {
            return players;
        }

        @Override
        public List<? extends TransitionPlayerBridge> playersInLevel(BackroomsLevelId level) {
            List<TransitionPlayerBridge> out = new ArrayList<>();
            for (FakeTransitionPlayer p : players) {
                if (p.level == level) {
                    out.add(p);
                }
            }
            return out;
        }

        @Override
        public boolean isStuckInTheBackrooms() {
            return stuck;
        }

        @Override
        public TheBackConfig config() {
            return config;
        }
    }

    private static class FakeTransitionPlayer implements TransitionPlayerBridge {
        final UUID id = UUID.randomUUID();
        boolean online = true;
        BackroomsLevelId level;
        double x, y, z;
        float yaw = 0.0f;
        float pitch = 0.0f;
        boolean onGround = true;
        int skyLight = 0;
        int blockLight = 0;
        Material blockBelow2 = Material.AIR;
        Material blockBelow3 = Material.AIR;
        String supportingCarrierId = null;

        final PlayerShaderState shader = new PlayerShaderState();
        final List<Boolean> noClipHistory = new ArrayList<>();
        boolean noClip = false;
        int lightsOutCalls = 0;
        int lightsOnCalls = 0;
        int blackScreenCalls = 0;
        int lastBlackScreenTicks = 0;
        int clearOverlayCalls = 0;
        int escapeCalls = 0;

        BackroomsLevelId teleportedLevel;
        double teleportedX, teleportedY, teleportedZ;
        float teleportedYaw;
        boolean lastResetFallDistance;

        private FakeTransitionPlayer(BackroomsLevelId level, double x, double y, double z) {
            this.level = level;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override public UUID uniqueId() { return id; }
        @Override public boolean isOnline() { return online; }
        @Override public BackroomsLevelId level() { return level; }
        @Override public double x() { return x; }
        @Override public double y() { return y; }
        @Override public double z() { return z; }
        @Override public float yaw() { return yaw; }
        @Override public float pitch() { return pitch; }
        @Override public boolean onGround() { return onGround; }
        @Override public int skyLight() { return skyLight; }
        @Override public int blockLight() { return blockLight; }
        @Override public Material blockTypeBelow(int depth) {
            return switch (depth) {
                case 2 -> blockBelow2;
                case 3 -> blockBelow3;
                default -> Material.AIR;
            };
        }
        @Override public String supportingBlockCarrierId() { return supportingCarrierId; }

        @Override
        public void teleport(
                BackroomsLevelId targetLevel,
                double tx,
                double ty,
                double tz,
                float tyaw,
                float tpitch,
                boolean resetFallDistance
        ) {
            this.teleportedLevel = targetLevel;
            this.teleportedX = tx;
            this.teleportedY = ty;
            this.teleportedZ = tz;
            this.teleportedYaw = tyaw;
            this.lastResetFallDistance = resetFallDistance;
            this.level = targetLevel;
            this.x = tx;
            this.y = ty;
            this.z = tz;
            this.yaw = tyaw;
            this.pitch = tpitch;
        }

        @Override
        public void teleportInPlace(double tx, double ty, double tz, float tyaw, float tpitch) {
            this.x = tx;
            this.y = ty;
            this.z = tz;
            this.yaw = tyaw;
            this.pitch = tpitch;
        }

        @Override public void setYaw(float yaw) { this.yaw = yaw; }

        @Override
        public void setNoClip(boolean noClip) {
            this.noClip = noClip;
            this.noClipHistory.add(noClip);
        }

        @Override public void showLightsOut(int stayTicks) { lightsOutCalls++; }

        @Override
        public void showBlackScreen(int stayTicks) {
            blackScreenCalls++;
            lastBlackScreenTicks = stayTicks;
        }

        @Override public void clearOverlay() { clearOverlayCalls++; }

        @Override public void playLightsOn() { lightsOnCalls++; }

        @Override
        public void updateShader(Consumer<PlayerShaderState> mutator) {
            mutator.accept(shader);
        }

        @Override
        public boolean escapeToOverworld(boolean stuckInTheBackrooms) {
            escapeCalls++;
            return !stuckInTheBackrooms;
        }
    }

    @Test
    void evaluateAndClearOverlaySuppressesLightsOnAfterCutsceneTakesOwnership() {
        PlayerShaderState state = new PlayerShaderState();
        // L0->L1 lights_out takes overlayState(1) and records owner token.
        state.overlayState(1);
        long lightsOutToken = state.overlayGeneration();

        // Uncontested expiry clears overlay/title AND plays lights_on.
        TransitionService.OverlayClearResult owned = TransitionService.evaluateAndClearOverlay(state, lightsOutToken);
        assertTrue(owned.clearedOverlay());
        assertTrue(owned.playLightsOn());
        assertEquals(0, state.overlayState());

        // Pending lights_out taken over by cutscene writing overlayState(1) again:
        // existing title-clearing behavior is preserved, but lights_on is suppressed.
        state.overlayState(1);
        long firstToken = state.overlayGeneration();
        state.overlayState(1); // cutscene takes screen ownership
        assertTrue(state.overlayGeneration() > firstToken);
        TransitionService.OverlayClearResult hijacked = TransitionService.evaluateAndClearOverlay(state, firstToken);
        assertTrue(hijacked.clearedOverlay());
        assertFalse(hijacked.playLightsOn(), "lights_on must not play after another effect takes overlay ownership");
        assertEquals(0, state.overlayState());

        // No lights_out token (e.g., black screen replacement) clears without lights_on.
        state.overlayState(1);
        TransitionService.OverlayClearResult noToken = TransitionService.evaluateAndClearOverlay(state, null);
        assertTrue(noToken.clearedOverlay());
        assertFalse(noToken.playLightsOn());
        assertEquals(0, state.overlayState());

        // Foreign overlayState=2 (death/noescape) is untouched.
        state.overlayState(2);
        TransitionService.OverlayClearResult foreign = TransitionService.evaluateAndClearOverlay(state, firstToken);
        assertFalse(foreign.clearedOverlay());
        assertFalse(foreign.playLightsOn());
        assertEquals(2, state.overlayState());
    }

    private static final class FakeNoEscapePlayer implements DeathAndVoidListener.NoEscapePlayerBridge {
        final UUID id = UUID.randomUUID();
        boolean online = true;
        boolean invulnerable;
        boolean vanished;
        final PlayerShaderState shader = new PlayerShaderState();
        int noEscapeTitleCalls;
        int clearTitleCalls;
        int noEscapeSoundCalls;
        int particleCalls;
        final Set<UUID> hiddenFromViewers = new HashSet<>();

        private FakeNoEscapePlayer(boolean initialInvulnerable) {
            this.invulnerable = initialInvulnerable;
        }

        @Override public UUID uniqueId() { return id; }
        @Override public boolean isOnline() { return online; }
        @Override public boolean isInvulnerable() { return invulnerable; }
        @Override public void setInvulnerable(boolean invulnerable) { this.invulnerable = invulnerable; }
        @Override public void setVanished(boolean vanished) { this.vanished = vanished; }
        @Override public void showNoEscapeTitle(int stayTicks) { noEscapeTitleCalls++; }
        @Override public void clearTitle() { clearTitleCalls++; }
        @Override public void playNoEscapeSound() { noEscapeSoundCalls++; }
        @Override public void spawnShimmerParticles() { particleCalls++; }
        @Override public void updateShader(Consumer<PlayerShaderState> mutator) { mutator.accept(shader); }
        @Override public void onViewerQuit(UUID viewerId) { hiddenFromViewers.remove(viewerId); }
    }
}
