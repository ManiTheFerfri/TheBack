package com.theback.cutscene;

import com.theback.session.InventorySnapshot;
import com.theback.session.PlayerDataDurabilityVerifier;
import com.theback.session.PlayerSession;
import com.theback.session.SessionLifecycleManager;
import com.theback.session.SessionState;
import com.theback.session.SessionStore;
import com.theback.shader.PlayerShaderState;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
                ignored -> {
                    throw new UnsupportedOperationException();
                },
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

    private static final class FakeCutsceneBridge implements CutsceneManager.CutscenePlayerBridge {
        final UUID id;
        final PlayerShaderState shader = new PlayerShaderState().levelId(1);
        final List<Key> playedSounds = new ArrayList<>();
        int stopAllSoundsCount;
        int flashlightGrantCount;
        int saveDataCount;
        int clearTitleCount;
        int closeInventoryCount;
        int clearCursorCount;
        int clearInventoryCount;
        boolean online = true;
        boolean spectator;
        boolean railSpawned;
        boolean teleportSucceeds = true;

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
            return false;
        }

        @Override
        public boolean isSpectator() {
            return spectator;
        }

        @Override
        public boolean isInsideOccludingBlock() {
            return false;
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
            spectator = true;
        }

        @Override
        public void setSurvivalMode() {
            spectator = false;
        }

        @Override
        public void setNoGravity(boolean noGravity) {
        }

        @Override
        public void spawnCameraRail(double x, double y, double z, float yaw, float pitch) {
            railSpawned = true;
        }

        @Override
        public void teleportCameraRail(double x, double y, double z, float yaw, float pitch) {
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
            return true;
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
        }

        @Override
        public void saveData() {
            saveDataCount++;
        }

        @Override
        public void giveFlashlightOff() {
            flashlightGrantCount++;
        }
    }
}
