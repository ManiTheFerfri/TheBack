package com.theback.cutscene;

import com.theback.compat.svc.SvcBridge;
import com.theback.session.InventorySnapshot;
import com.theback.session.PlayerDataDurabilityVerifier;
import com.theback.session.PlayerSession;
import com.theback.session.SessionLifecycleManager;
import com.theback.session.SessionState;
import com.theback.session.SessionStore;
import com.theback.shader.PlayerShaderState;
import net.kyori.adventure.key.Key;
import org.bukkit.GameMode;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class CutsceneTimelineTest {

    @Test
    void fallTick0MatchesUpstreamStartPoseAndClampedPitch() {
        CutsceneEasing.CutsceneFrame frame = CutsceneEasing.sampleFrame(0);
        CutsceneEasing.CameraPose expected = CutsceneEasing.composeUpstreamCamera(80.0f, 0.0f, 20.0f);

        assertEquals(0, frame.tick());
        assertEquals(0.5, frame.x(), 1e-6);
        assertEquals(220.0, frame.y(), 1e-6);
        assertEquals(0.5, frame.z(), 1e-6);
        assertTrue(frame.pitch() >= -90.0f && frame.pitch() <= 90.0f);
        assertEquals(expected.yaw(), frame.yaw(), 1e-4f);
        assertEquals(expected.pitch(), frame.pitch(), 1e-4f);
        assertEquals(expected.rollDeg(), frame.rollDeg(), 1e-4f);
    }

    @Test
    void fallTick70MatchesMidpointRawAngles() {
        CutsceneEasing.CutsceneFrame frame = CutsceneEasing.sampleFrame(70);
        CutsceneEasing.CameraPose expected = CutsceneEasing.composeUpstreamCamera(60.0f, 60.0f, -20.0f);

        assertEquals(70, frame.tick());
        assertTrue(frame.pitch() >= -90.0f && frame.pitch() <= 90.0f);
        assertEquals(expected.yaw(), frame.yaw(), 1e-4f);
        assertEquals(expected.pitch(), frame.pitch(), 1e-4f);
        assertEquals(expected.rollDeg(), frame.rollDeg(), 1e-4f);
    }

    @Test
    void fallTick140ClampsRotXTo90WithoutFlip() {
        CutsceneEasing.CutsceneFrame frame = CutsceneEasing.sampleFrame(140);

        assertEquals(140, frame.tick());
        assertEquals(0.5, frame.x(), 1e-6);
        assertEquals(27.0, frame.y(), 1e-6);
        assertEquals(0.5, frame.z(), 1e-6);
        assertEquals(90.0f, frame.pitch(), 1e-4f);
        assertEquals(120.0f, frame.yaw(), 1e-4f);
        assertEquals(0.0f, frame.rollDeg(), 1e-4f);
    }

    @Test
    void phase3CameraPointsNearlyHorizontallyAcrossCarpet() {
        CutsceneEasing.CameraPose pose = CutsceneEasing.composeUpstreamCamera(83.0f, 5.0f, 100.0f);

        assertEquals(96.23f, pose.yaw(), 0.25f);
        assertEquals(-9.92f, pose.pitch(), 0.25f);
        assertEquals(-82.89f, pose.rollDeg(), 0.25f);
    }

    @Test
    void tick348And388HoldLockAndBlackScreenAcrossQuitRejoinUntilClearedStateDurable(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        AtomicBoolean clearedDurable = new AtomicBoolean(false);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger) {
            @Override
            public boolean isClearedBackroomsStateDurable(UUID playerId) {
                return clearedDurable.get();
            }
        };

        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID playerId = UUID.randomUUID();
        InventorySnapshot empty = new InventorySnapshot(
                new byte[36][],
                new byte[4][],
                null,
                List.of(),
                0,
                0.0f,
                20.0f,
                20,
                5.0f
        );
        assertTrue(store.stashIfAbsent(playerId, empty, SessionState.ENTERING_FALL));

        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        List<FakeCutsceneBridge> online = List.of(bridge);
        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                player -> new FakeCutsceneBridge(player.getUniqueId()),
                () -> online,
                (delay, action) -> () -> {}
        );

        manager.startFallCutscene(bridge);
        assertTrue(manager.isInCutscene(playerId));
        assertEquals(1, bridge.stopAllSoundsCount);
        assertEquals(1, bridge.shader.overlayState());

        // Advance to tick 348 while cleared state verification returns false.
        for (int i = 0; i < CutsceneManager.TICK_PHASE4_RESET; i++) {
            manager.tick();
        }
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
        assertEquals(0, bridge.flashlightGrantCount);
        assertTrue(manager.isInCutscene(playerId));
        assertEquals(1, bridge.shader.overlayState());

        // Ensure stopAllSounds ran at tick 0 and tick 198, never during ticks 58..59.
        assertEquals(2, bridge.stopAllSoundsCount);

        // Advance through tick 388: must stay locked with black screen while ENTERING_FALL.
        for (int i = CutsceneManager.TICK_PHASE4_RESET; i < CutsceneManager.TICK_CUTSCENE_END; i++) {
            manager.tick();
        }
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
        assertEquals(0, bridge.flashlightGrantCount);
        assertTrue(manager.isInCutscene(playerId));
        assertEquals(1, bridge.shader.overlayState());
        assertTrue(bridge.shader.isCutscene());

        // Simulate quit + rejoin while verification STILL returns false.
        manager.handleQuit(bridge);
        assertTrue(bridge.saveDataCount >= 2);
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
        assertEquals(0, bridge.flashlightGrantCount);

        bridge.clearTitleCount = 0;
        manager.handleJoin(bridge);
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
        assertEquals(0, bridge.flashlightGrantCount);
        assertTrue(manager.isInCutscene(playerId));
        assertTrue(manager.isAwaitingEntryVerification(playerId));
        assertEquals(1, bridge.shader.overlayState());
        assertTrue(bridge.shader.isCutscene());
        assertEquals(0, bridge.clearTitleCount);

        // Now flip durability verifier to true and trigger WorldSaveEvent recovery.
        clearedDurable.set(true);
        manager.handleWorldSave();
        assertEquals(SessionState.ACTIVE, store.get(playerId).orElseThrow().state());
        assertEquals(1, bridge.flashlightGrantCount);
        assertFalse(manager.isInCutscene(playerId));
        assertFalse(manager.isAwaitingEntryVerification(playerId));
        assertFalse(bridge.shader.isCutscene());
        assertEquals(0, bridge.shader.overlayState());
        assertTrue(bridge.clearTitleCount >= 1);
    }

    @Test
    void handleJoinReturnsEarlyWithoutWipingInventoryWhenTeleportFails(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger) {
            @Override
            public boolean isClearedBackroomsStateDurable(UUID playerId) {
                return true;
            }
        };

        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID playerId = UUID.randomUUID();
        InventorySnapshot empty = new InventorySnapshot(
                new byte[36][],
                new byte[4][],
                null,
                List.of(),
                0,
                0.0f,
                20.0f,
                20,
                5.0f
        );
        assertTrue(store.stashIfAbsent(playerId, empty, SessionState.ENTERING_FALL));

        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        bridge.teleportSucceeds = false;
        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                () -> List.of(bridge),
                (delay, action) -> () -> {}
        );

        manager.handleJoin(bridge);

        assertEquals(0, bridge.clearInventoryCount);
        assertEquals(0, bridge.clearCursorCount);
        assertEquals(0, bridge.closeInventoryCount);
        assertEquals(0, bridge.saveDataCount);
        assertEquals(0, bridge.flashlightGrantCount);
        assertTrue(manager.isInCutscene(playerId));
        assertTrue(manager.isAwaitingEntryVerification(playerId));
        assertTrue(bridge.shader.isCutscene());
        assertEquals(1, bridge.shader.overlayState());
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
    }

    @Test
    void cancelAndCleanupAllAndCancelForAdminRestoreRestoreSurvivalOnActiveFall(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger);
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID id1 = UUID.randomUUID();
        FakeCutsceneBridge b1 = new FakeCutsceneBridge(id1);
        b1.currentGameMode = GameMode.SURVIVAL;
        b1.spectator = false;

        UUID id2 = UUID.randomUUID();
        FakeCutsceneBridge b2 = new FakeCutsceneBridge(id2);
        b2.currentGameMode = GameMode.SURVIVAL;
        b2.spectator = false;

        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                p -> b2,
                () -> List.of(b1, b2),
                (delay, action) -> () -> {}
        );

        // Start both fall cutscenes (switches both to SPECTATOR with rail spawned).
        manager.startFallCutscene(b1);
        manager.startFallCutscene(b2);
        assertEquals(GameMode.SPECTATOR, b1.currentGameMode);
        assertEquals(GameMode.SPECTATOR, b2.currentGameMode);
        assertTrue(b1.railSpawned);
        assertTrue(b2.railSpawned);

        // Cancel b2 via cancelForAdminRestore BEFORE tick 348 -> restores SURVIVAL and removes rail.
        org.bukkit.entity.Player mockP2 = (org.bukkit.entity.Player) java.lang.reflect.Proxy.newProxyInstance(
                org.bukkit.entity.Player.class.getClassLoader(),
                new Class<?>[]{org.bukkit.entity.Player.class},
                (proxy, method, args) -> "getUniqueId".equals(method.getName()) ? id2 : null
        );
        manager.cancelForAdminRestore(mockP2);
        assertFalse(manager.isInCutscene(id2));
        assertFalse(b2.railSpawned);
        assertEquals(GameMode.SURVIVAL, b2.currentGameMode);
        assertFalse(b2.shader.isCutscene());
        assertEquals(0, b2.shader.overlayState());

        // Cancel remaining b1 via cancelAndCleanupAll -> restores SURVIVAL and removes rail.
        manager.cancelAndCleanupAll();
        assertFalse(manager.isInCutscene(id1));
        assertFalse(b1.railSpawned);
        assertEquals(GameMode.SURVIVAL, b1.currentGameMode);
    }

    @Test
    void tickSuffocationClearsOverlayAndTitleWhenLeavingOverworldBeforeTick40(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger);
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID playerId = UUID.randomUUID();
        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        bridge.inOverworld = true;
        bridge.insideOccludingBlock = true;
        bridge.shader.levelId(0).overlayState(0);

        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                () -> List.of(bridge),
                (delay, action) -> () -> {}
        );

        // Tick 1: starts suffocation overlay + glitch sound.
        manager.tick();
        assertEquals(1, bridge.shader.overlayState());
        assertTrue(bridge.playedSounds.contains(CutsceneManager.GLITCH_SOUND_KEY));

        // Player runs /level level0 before tick 40 -> leaves Overworld.
        bridge.inOverworld = false;
        bridge.clearTitleCount = 0;
        manager.tick();

        assertEquals(0, bridge.shader.overlayState());
        assertEquals(1, bridge.clearTitleCount);
        assertTrue(bridge.stoppedSounds.contains(CutsceneManager.GLITCH_SOUND_KEY));
    }

    @Test
    void markStateFailureResetsFlashlightGrantedSoRetryLeavesExactOneAndSavesAfterActive(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        AtomicBoolean failWrite = new AtomicBoolean(false);
        SessionStore.FileOps fileOps = new SessionStore.FileOps() {
            @Override
            public void atomicWrite(Path tmpPath, Path targetPath, byte[] bytes) throws IOException {
                if (failWrite.get()) {
                    throw new IOException("simulated markState write failure");
                }
                SessionStore.DEFAULT_FILE_OPS.atomicWrite(tmpPath, targetPath, bytes);
            }

            @Override
            public boolean deleteIfExists(Path path) throws IOException {
                return SessionStore.DEFAULT_FILE_OPS.deleteIfExists(path);
            }
        };
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger, fileOps);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger) {
            @Override
            public boolean isClearedBackroomsStateDurable(UUID playerId) {
                return true;
            }
        };
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID playerId = UUID.randomUUID();
        assertTrue(store.stashIfAbsent(playerId, InventorySnapshot.empty(), SessionState.ENTERING_FALL));

        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                () -> List.of(bridge),
                (delay, action) -> () -> {}
        );

        manager.startFallCutscene(bridge);
        failWrite.set(true);

        // Advance to tick 348: verifier passes, flashlight granted (simulated in inv = 1),
        // markState(ACTIVE) fails -> must keep ENTERING_FALL and reset flashlightGranted.
        for (int i = 0; i < CutsceneManager.TICK_PHASE4_RESET; i++) {
            manager.tick();
        }
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
        assertEquals(1, bridge.inventoryFlashlights);
        assertTrue(manager.isAwaitingEntryVerification(playerId));

        // Now markState succeeds on handleWorldSave retry: clears inv, re-grants EXACTLY 1,
        // marks ACTIVE, and calls saveData() again after granting.
        failWrite.set(false);
        int savesBeforeRetry = bridge.saveDataCount;
        manager.handleWorldSave();
        assertEquals(SessionState.ACTIVE, store.get(playerId).orElseThrow().state());
        assertEquals(1, bridge.inventoryFlashlights);
        assertEquals(savesBeforeRetry + 2, bridge.saveDataCount);
        // Cutscene holds Phase 4 black screen until tick 388, then releases cleanly.
        assertTrue(manager.isInCutscene(playerId));
        for (int i = CutsceneManager.TICK_PHASE4_RESET; i < CutsceneManager.TICK_CUTSCENE_END; i++) {
            manager.tick();
        }
        assertFalse(manager.isInCutscene(playerId));
    }

    @Test
    void handleQuitSavesDataAfterGrantingFlashlightOnActiveTransition(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        AtomicBoolean clearedDurable = new AtomicBoolean(false);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger) {
            @Override
            public boolean isClearedBackroomsStateDurable(UUID playerId) {
                return clearedDurable.get();
            }
        };
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID playerId = UUID.randomUUID();
        assertTrue(store.stashIfAbsent(playerId, InventorySnapshot.empty(), SessionState.ENTERING_FALL));

        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                () -> List.of(bridge),
                (delay, action) -> () -> {}
        );

        manager.startFallCutscene(bridge);
        for (int i = 0; i < CutsceneManager.TICK_PHASE4_RESET; i++) {
            manager.tick();
        }
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());

        int savesBeforeQuit = bridge.saveDataCount;
        clearedDurable.set(true);
        manager.handleQuit(bridge);

        assertEquals(SessionState.ACTIVE, store.get(playerId).orElseThrow().state());
        assertEquals(1, bridge.inventoryFlashlights);
        assertEquals(savesBeforeQuit + 2, bridge.saveDataCount);
        assertFalse(manager.isAwaitingEntryVerification(playerId));
    }

    @Test
    void handleQuitRetriesActivationAfterFailedJoinRecoveryHoldAndCleansUpState(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        AtomicBoolean clearedDurable = new AtomicBoolean(false);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger) {
            @Override
            public boolean isClearedBackroomsStateDurable(UUID playerId) {
                return clearedDurable.get();
            }
        };
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID playerId = UUID.randomUUID();
        assertTrue(store.stashIfAbsent(playerId, InventorySnapshot.empty(), SessionState.ENTERING_FALL));

        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                () -> List.of(bridge),
                (delay, action) -> () -> {}
        );

        // Rejoin teleports to Level 0, fails durability check -> holds lock WITHOUT activeCutscenes entry.
        manager.handleJoin(bridge);
        assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
        assertTrue(manager.isAwaitingEntryVerification(playerId));
        assertEquals(0, bridge.flashlightGrantCount);

        // Player disconnects now that disk state IS durable -> handleQuit must retry and promote to ACTIVE!
        clearedDurable.set(true);
        int savesBeforeQuit = bridge.saveDataCount;
        manager.handleQuit(bridge);

        assertEquals(SessionState.ACTIVE, store.get(playerId).orElseThrow().state());
        assertEquals(1, bridge.flashlightGrantCount);
        assertEquals(savesBeforeQuit + 2, bridge.saveDataCount);
        assertFalse(manager.isAwaitingEntryVerification(playerId));
    }

    @Test
    void tick58SkipsRedundantY300RailTeleport(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger);
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        UUID playerId = UUID.randomUUID();
        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                () -> List.of(bridge),
                (delay, action) -> () -> {}
        );

        manager.startFallCutscene(bridge);
        for (int i = 0; i < CutsceneManager.TICK_FALL_START; i++) {
            manager.tick();
        }
        assertFalse(bridge.sawY300RailTeleport, "Tick 58 must not emit redundant teleportCameraRail(1.5, 300.0, 1.5)");
        assertEquals(1, bridge.tick58RailTeleports);
    }

    @Test
    void pendingCastRestoresActualPreviousGameModeWhenEntryCaptureFails(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger);
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        List<Runnable> scheduledActions = new ArrayList<>();
        UUID playerId = UUID.randomUUID();
        FakeCutsceneBridge bridge = new FakeCutsceneBridge(playerId);
        bridge.currentGameMode = GameMode.CREATIVE;
        bridge.captureSucceeds = false;

        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                () -> List.of(bridge),
                (delay, action) -> {
                    scheduledActions.add(action);
                    return () -> {};
                }
        );

        manager.triggerCastToBackrooms(bridge);
        assertEquals(2, scheduledActions.size());

        // Tick 200: switches CREATIVE -> SPECTATOR + noGravity(true).
        scheduledActions.get(0).run();
        assertEquals(GameMode.SPECTATOR, bridge.currentGameMode);

        // Tick 206: capture fails -> must restore CREATIVE (NOT SURVIVAL).
        scheduledActions.get(1).run();
        assertEquals(GameMode.CREATIVE, bridge.currentGameMode);
        assertFalse(manager.isInCutscene(playerId));
    }

    @Test
    void fallCutsceneMutesSvcOnStartAndUnmutesOnEveryExitPath(@TempDir Path tempDir) {
        Logger logger = Logger.getLogger("CutsceneTimelineTest");
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), logger);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(tempDir.resolve("playerdata"), logger) {
            @Override
            public boolean isClearedBackroomsStateDurable(UUID playerId) {
                return true;
            }
        };
        SessionLifecycleManager lifecycleManager = new SessionLifecycleManager(
                logger,
                store,
                verifier,
                () -> false,
                ignored -> {
                    throw new UnsupportedOperationException();
                },
                Runnable::run,
                () -> new PlayerSession.EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f),
                () -> new PlayerSession.EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f),
                List::of
        );

        RecordingSvcBridge svc = new RecordingSvcBridge();
        List<FakeCutsceneBridge> online = new ArrayList<>();
        CutsceneManager manager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                player -> new FakeCutsceneBridge(player.getUniqueId()),
                () -> online,
                (delay, action) -> () -> {}
        );
        manager.setSvcBridge(svc);

        // 1. Completion at tick 388 unmutes.
        UUID pComplete = UUID.randomUUID();
        assertTrue(store.stashIfAbsent(pComplete, InventorySnapshot.empty(), SessionState.ENTERING_FALL));
        FakeCutsceneBridge bComplete = new FakeCutsceneBridge(pComplete);
        online.add(bComplete);
        manager.startFallCutscene(bComplete);
        assertTrue(svc.isMuted(pComplete));
        for (int i = 0; i < CutsceneManager.TICK_CUTSCENE_END; i++) {
            manager.tick();
        }
        assertFalse(manager.isInCutscene(pComplete));
        assertFalse(svc.isMuted(pComplete));

        // 2. Abort when player goes offline during tickCutscenes unmutes.
        UUID pAbort = UUID.randomUUID();
        FakeCutsceneBridge bAbort = new FakeCutsceneBridge(pAbort);
        online.add(bAbort);
        manager.startFallCutscene(bAbort);
        assertTrue(svc.isMuted(pAbort));
        bAbort.online = false;
        manager.tick();
        assertFalse(manager.isInCutscene(pAbort));
        assertFalse(svc.isMuted(pAbort));

        // 3. cancelForAdminRestore unmutes (and does NOT call setMuted(false) for unrelated players).
        UUID pAdmin = UUID.randomUUID();
        FakeCutsceneBridge bAdmin = new FakeCutsceneBridge(pAdmin);
        online.add(bAdmin);
        manager.startFallCutscene(bAdmin);
        assertTrue(svc.isMuted(pAdmin));
        org.bukkit.entity.Player mockAdmin = (org.bukkit.entity.Player) java.lang.reflect.Proxy.newProxyInstance(
                org.bukkit.entity.Player.class.getClassLoader(),
                new Class<?>[]{org.bukkit.entity.Player.class},
                (proxy, method, args) -> "getUniqueId".equals(method.getName()) ? pAdmin : null
        );
        manager.cancelForAdminRestore(mockAdmin);
        assertFalse(svc.isMuted(pAdmin));

        UUID pUnrelated = UUID.randomUUID();
        svc.setMuted(pUnrelated, true); // e.g. muted by SkinWalker
        org.bukkit.entity.Player mockUnrelated = (org.bukkit.entity.Player) java.lang.reflect.Proxy.newProxyInstance(
                org.bukkit.entity.Player.class.getClassLoader(),
                new Class<?>[]{org.bukkit.entity.Player.class},
                (proxy, method, args) -> "getUniqueId".equals(method.getName()) ? pUnrelated : null
        );
        manager.cancelForAdminRestore(mockUnrelated);
        assertTrue(svc.isMuted(pUnrelated), "CutsceneManager must not unmute players it did not mute");

        // 4. handleQuit unmutes.
        UUID pQuit = UUID.randomUUID();
        FakeCutsceneBridge bQuit = new FakeCutsceneBridge(pQuit);
        online.add(bQuit);
        manager.startFallCutscene(bQuit);
        assertTrue(svc.isMuted(pQuit));
        manager.handleQuit(bQuit);
        assertFalse(svc.isMuted(pQuit));

        // 5. cancelAndCleanupAll unmutes.
        UUID pCleanup = UUID.randomUUID();
        FakeCutsceneBridge bCleanup = new FakeCutsceneBridge(pCleanup);
        online.add(bCleanup);
        manager.startFallCutscene(bCleanup);
        assertTrue(svc.isMuted(pCleanup));
        manager.cancelAndCleanupAll();
        assertFalse(svc.isMuted(pCleanup));

        // 6. Overlapping SkinWalker capture mute survives cutscene completion and vice versa.
        RecordingSvcBridge backingSvc = new RecordingSvcBridge();
        SvcBridge.DelegatingSvcBridge sharedBridge = new SvcBridge.DelegatingSvcBridge();
        sharedBridge.setDelegate(backingSvc);
        CutsceneManager sharedManager = new CutsceneManager(
                logger,
                lifecycleManager,
                store,
                verifier,
                player -> new FakeCutsceneBridge(player.getUniqueId()),
                () -> online,
                (delay, action) -> () -> {}
        );
        sharedManager.setSvcBridge(sharedBridge);
        UUID pOverlap = UUID.randomUUID();
        FakeCutsceneBridge bOverlap = new FakeCutsceneBridge(pOverlap);
        online.add(bOverlap);
        sharedManager.startFallCutscene(bOverlap);
        sharedBridge.setMuted(pOverlap, SvcBridge.MuteReason.SKINWALKER, true);
        assertTrue(backingSvc.isMuted(pOverlap));
        sharedManager.handleQuit(bOverlap);
        assertTrue(backingSvc.isMuted(pOverlap),
                "Cutscene completion/quit must preserve active SkinWalker mute");
        sharedBridge.setMuted(pOverlap, SvcBridge.MuteReason.SKINWALKER, false);
        assertFalse(backingSvc.isMuted(pOverlap));
    }

    private static final class RecordingSvcBridge implements SvcBridge {
        private final java.util.Map<UUID, Boolean> muted = new java.util.HashMap<>();

        boolean isMuted(UUID id) {
            return muted.getOrDefault(id, Boolean.FALSE);
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public double getSpeakingTime(UUID playerId) {
            return 0.0;
        }

        @Override
        public boolean isSpeaking(UUID playerId) {
            return false;
        }

        @Override
        public void setMuted(UUID playerId, boolean muted) {
            this.muted.put(playerId, muted);
        }

        @Override
        public void playClipAt(UUID capturedPlayer, org.bukkit.Location pos, boolean trueForm) {
        }

        @Override
        public void stopChannel(UUID entityId) {
        }
    }

    private static final class FakeCutsceneBridge implements CutsceneManager.CutscenePlayerBridge {
        final UUID id;
        final PlayerShaderState shader = new PlayerShaderState().levelId(1);
        final List<Key> playedSounds = new ArrayList<>();
        final List<Key> stoppedSounds = new ArrayList<>();
        int stopAllSoundsCount;
        int flashlightGrantCount;
        int inventoryFlashlights;
        int saveDataCount;
        int clearTitleCount;
        int closeInventoryCount;
        int clearCursorCount;
        int clearInventoryCount;
        boolean online = true;
        boolean inOverworld;
        boolean insideOccludingBlock;
        boolean spectator;
        GameMode currentGameMode = GameMode.SURVIVAL;
        boolean railSpawned;
        boolean teleportSucceeds = true;
        boolean captureSucceeds = true;

        FakeCutsceneBridge(UUID id) {
            this.id = id;
        }

        @Override
        public UUID uniqueId() {
            return id;
        }

        @Override
        public boolean isOnline() {
            return online;
        }

        @Override
        public boolean isInOverworld() {
            return inOverworld;
        }

        @Override
        public boolean isSpectator() {
            return currentGameMode == GameMode.SPECTATOR;
        }

        @Override
        public GameMode gameMode() {
            return currentGameMode;
        }

        @Override
        public boolean isInsideOccludingBlock() {
            return insideOccludingBlock;
        }

        @Override
        public boolean teleportToLevel0(double x, double y, double z, float yaw, float pitch) {
            return teleportSucceeds;
        }

        @Override
        public void zeroVelocity() {
        }

        @Override
        public void setSpectatorMode() {
            currentGameMode = GameMode.SPECTATOR;
            spectator = true;
        }

        @Override
        public void setSurvivalMode() {
            currentGameMode = GameMode.SURVIVAL;
            spectator = false;
        }

        @Override
        public void setGameMode(GameMode gameMode) {
            currentGameMode = gameMode;
            spectator = gameMode == GameMode.SPECTATOR;
        }

        @Override
        public void setNoGravity(boolean noGravity) {
        }

        @Override
        public void spawnCameraRail(double x, double y, double z, float yaw, float pitch) {
            railSpawned = true;
        }

        boolean sawY300RailTeleport;
        int tick58RailTeleports;

        @Override
        public void teleportCameraRail(double x, double y, double z, float yaw, float pitch) {
            if (y == 300.0) {
                sawY300RailTeleport = true;
            }
            tick58RailTeleports++;
        }

        @Override
        public void removeCameraRail() {
            railSpawned = false;
        }

        @Override
        public boolean isCameraRailTarget(Entity candidate) {
            return false;
        }

        @Override
        public void attachSpectatorCamera() {
        }

        @Override
        public void playSound(Key soundKey, float volume, float pitch) {
            playedSounds.add(soundKey);
        }

        @Override
        public void stopSound(Key soundKey) {
            stoppedSounds.add(soundKey);
        }

        @Override
        public void stopAllSounds() {
            stopAllSoundsCount++;
        }

        @Override
        public void updateShader(Consumer<PlayerShaderState> mutator) {
            mutator.accept(shader);
        }

        @Override
        public void showBlackScreenTitle(int stayTicks) {
        }

        @Override
        public void showBackroomsTitleCard() {
        }

        @Override
        public void clearTitle() {
            clearTitleCount++;
        }

        @Override
        public boolean captureAndStashForEntry() {
            return captureSucceeds;
        }

        @Override
        public void closeInventory() {
            closeInventoryCount++;
        }

        @Override
        public void clearCursor() {
            clearCursorCount++;
        }

        @Override
        public void clearMainArmorOffhand() {
            clearInventoryCount++;
            inventoryFlashlights = 0;
        }

        @Override
        public void saveData() {
            saveDataCount++;
        }

        @Override
        public void giveFlashlightOff() {
            flashlightGrantCount++;
            inventoryFlashlights++;
        }
    }
}
