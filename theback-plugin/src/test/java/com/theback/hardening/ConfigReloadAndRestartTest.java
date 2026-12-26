package com.theback.hardening;

import com.theback.config.TheBackConfig;
import com.theback.cutscene.CutsceneManager;
import com.theback.session.InventorySnapshot;
import com.theback.session.PlayerDataDurabilityVerifier;
import com.theback.session.PlayerSession;
import com.theback.session.PlayerSession.EscapeTarget;
import com.theback.session.SessionLifecycleManager;
import com.theback.session.SessionState;
import com.theback.session.SessionStore;
import com.theback.shader.PlayerShaderState;
import net.kyori.adventure.key.Key;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 7 Task 7.2 mid-session server restart and {@code /spb reload} classification suite.
 */
class ConfigReloadAndRestartTest {
    private static final Logger LOGGER = Logger.getLogger("ConfigReloadAndRestartTest");
    private static final EscapeTarget OVERWORLD_SPAWN =
            new EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f);
    private static final EscapeTarget LEVEL0_SPAWN =
            new EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f);

    @TempDir
    Path tempDir;

    // -------------------------------------------------------------------------
    // 1. Mid-session server restart: 5 ACTIVE, 2 ENTERING_FALL, 1 escaping
    // -------------------------------------------------------------------------

    @Test
    void midSessionRestartPreservesActiveEnteringFallAndEscapingRestoreOnce() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions");
        Path playerdataDir = tempDir.resolve("playerdata");
        Files.createDirectories(playerdataDir);

        SessionStore initialStore = new SessionStore(sessionsDir, LOGGER);

        List<UUID> activeIds = new ArrayList<>();
        Map<UUID, InventorySnapshot> expectedSnapshots = new HashMap<>();
        for (int i = 0; i < 5; i++) {
            UUID id = UUID.randomUUID();
            InventorySnapshot snap = snapshotWithDistinctSlots("active-" + i);
            assertTrue(initialStore.stashIfAbsent(id, snap, SessionState.ACTIVE));
            activeIds.add(id);
            expectedSnapshots.put(id, snap);
        }

        List<UUID> enteringIds = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            UUID id = UUID.randomUUID();
            InventorySnapshot snap = snapshotWithDistinctSlots("entering-" + i);
            assertTrue(initialStore.stashIfAbsent(id, snap, SessionState.ENTERING_FALL));
            enteringIds.add(id);
            expectedSnapshots.put(id, snap);
        }

        UUID escapingId = UUID.randomUUID();
        InventorySnapshot escapingSnap = snapshotWithDistinctSlots("escaping");
        assertTrue(initialStore.stashIfAbsent(escapingId, escapingSnap, SessionState.ACTIVE));
        expectedSnapshots.put(escapingId, escapingSnap);

        initialStore.flushAll();

        // Simulate server restart by constructing a brand-new SessionStore from disk.
        SessionStore reloadedStore = new SessionStore(sessionsDir, LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, LOGGER);

        Map<UUID, FakeBridge> bridges = new HashMap<>();
        Deque<Runnable> scheduled = new ArrayDeque<>();
        SessionLifecycleManager manager = new SessionLifecycleManager(
                LOGGER,
                reloadedStore,
                verifier,
                () -> false,
                p -> null,
                scheduled::addLast,
                () -> OVERWORLD_SPAWN,
                () -> LEVEL0_SPAWN,
                bridges::values
        );

        // Verify all 5 ACTIVE backups are intact and NOT prematurely restored or quarantined in Backrooms.
        for (UUID id : activeIds) {
            PlayerSession session = reloadedStore.get(id).orElseThrow();
            assertEquals(SessionState.ACTIVE, session.state());
            assertEquals(expectedSnapshots.get(id), session.snapshot());
            assertTrue(Files.isRegularFile(reloadedStore.binPath(id)));
            assertFalse(manager.isQuarantined(id, true));

            FakeBridge bridge = new FakeBridge(id, playerdataDir, true, false);
            bridges.put(id, bridge);
            manager.handleJoin(bridge);
            assertEquals(0, bridge.applyMainArmorOffhandCalls,
                    "ACTIVE player inside Backrooms must NEVER receive Overworld backup prematurely");
            assertTrue(Files.isRegularFile(reloadedStore.binPath(id)));
            assertEquals(SessionState.ACTIVE, reloadedStore.get(id).orElseThrow().state());
        }

        // Verify both ENTERING_FALL sessions survive restart intact and resume safely.
        for (UUID id : enteringIds) {
            PlayerSession session = reloadedStore.get(id).orElseThrow();
            assertEquals(SessionState.ENTERING_FALL, session.state());
            assertEquals(expectedSnapshots.get(id), session.snapshot());
            assertTrue(Files.isRegularFile(reloadedStore.binPath(id)));
            assertTrue(manager.isEnteringFall(id));

            FakeBridge bridge = new FakeBridge(id, playerdataDir, true, false);
            bridges.put(id, bridge);
            manager.handleJoin(bridge);
            assertEquals(0, bridge.applyMainArmorOffhandCalls,
                    "ENTERING_FALL player must NOT receive Overworld backup during restart resume");
            assertTrue(Files.isRegularFile(reloadedStore.binPath(id)));
            assertEquals(SessionState.ENTERING_FALL, reloadedStore.get(id).orElseThrow().state());
        }

        // Verify escaping player restores main + armor + offhand exactly once via beginRestore + completeRestoreIfDurable.
        PlayerSession escapingSession = reloadedStore.get(escapingId).orElseThrow();
        assertEquals(SessionState.ACTIVE, escapingSession.state());
        assertEquals(escapingSnap, escapingSession.snapshot());

        FakeBridge escapingBridge = new FakeBridge(escapingId, playerdataDir, false, true);
        bridges.put(escapingId, escapingBridge);

        // Drive the real escape lifecycle (beginRestore -> applyMainArmorOffhand -> saveData -> completeRestoreIfDurable).
        assertTrue(manager.escapeToOverworld(escapingBridge, false));
        assertEquals(1, escapingBridge.applyMainArmorOffhandCalls);
        assertEquals(escapingSnap, escapingBridge.lastAppliedSnapshot);
        assertArrayEquals(escapingSnap.armor()[3], escapingBridge.lastAppliedSnapshot.armor()[3]);
        assertArrayEquals(escapingSnap.offhand(), escapingBridge.lastAppliedSnapshot.offhand());
        assertEquals(1, escapingBridge.saveDataCalls);
        assertFalse(Files.exists(reloadedStore.binPath(escapingId)), "Escaped player .bin must be deleted once durable");
        assertTrue(reloadedStore.get(escapingId).isEmpty());

        // Second escape attempt is a strict no-op (never duplicates items).
        assertFalse(manager.escapeToOverworld(escapingBridge, false));
        assertEquals(1, escapingBridge.applyMainArmorOffhandCalls);

        // Also directly verify beginRestore + completeRestoreIfDurable semantics on one of the surviving ACTIVE players.
        UUID secondEscapeId = activeIds.get(0);
        Optional<PlayerSession> begun = reloadedStore.beginRestore(secondEscapeId, OVERWORLD_SPAWN);
        assertTrue(begun.isPresent());
        assertEquals(SessionState.RESTORING, begun.get().state());
        assertTrue(reloadedStore.beginRestore(secondEscapeId, OVERWORLD_SPAWN).isEmpty(),
                "Concurrent second beginRestore must be rejected");
        UUID secondSessionId = begun.get().sessionId();
        assertFalse(reloadedStore.completeRestoreIfDurable(secondEscapeId, secondSessionId, verifier),
                "Must retain .bin until durable .dat is verified");
        assertTrue(Files.isRegularFile(reloadedStore.binPath(secondEscapeId)));

        writePlayerDat(playerdataDir, secondEscapeId, "minecraft:overworld", secondSessionId.toString());
        assertTrue(reloadedStore.completeRestoreIfDurable(secondEscapeId, secondSessionId, verifier));
        assertFalse(Files.exists(reloadedStore.binPath(secondEscapeId)));
        assertTrue(reloadedStore.get(secondEscapeId).isEmpty());
    }

    // -------------------------------------------------------------------------
    // 1b. Joint SessionLifecycleManager + CutsceneManager ENTERING_FALL resume
    // -------------------------------------------------------------------------

    @Test
    void enteringFallRestartResumeViaCutsceneManagerClearsVerifiesAndActivates() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-cutscene");
        Path playerdataDir = tempDir.resolve("playerdata-cutscene");
        Files.createDirectories(playerdataDir);

        SessionStore initialStore = new SessionStore(sessionsDir, LOGGER);
        UUID failingId = UUID.randomUUID();
        UUID succeedingId = UUID.randomUUID();
        assertTrue(initialStore.stashIfAbsent(failingId, snapshotWithDistinctSlots("fail-enter"), SessionState.ENTERING_FALL));
        assertTrue(initialStore.stashIfAbsent(succeedingId, snapshotWithDistinctSlots("ok-enter"), SessionState.ENTERING_FALL));
        initialStore.flushAll();

        // Simulate restart with fresh SessionStore, SessionLifecycleManager, and CutsceneManager.
        SessionStore reloadedStore = new SessionStore(sessionsDir, LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, LOGGER);
        Map<UUID, FakeBridge> sessionBridges = new HashMap<>();
        List<FakeCutsceneBridge> cutsceneBridges = new ArrayList<>();
        SessionLifecycleManager lifecycle = new SessionLifecycleManager(
                LOGGER,
                reloadedStore,
                verifier,
                () -> false,
                p -> null,
                Runnable::run,
                () -> OVERWORLD_SPAWN,
                () -> LEVEL0_SPAWN,
                sessionBridges::values
        );
        CutsceneManager cutscene = new CutsceneManager(
                LOGGER,
                lifecycle,
                reloadedStore,
                verifier,
                p -> null,
                () -> cutsceneBridges,
                (delay, action) -> () -> {}
        );

        // Case A: teleport fails -> keep lock, black screen, quarantine, and ENTERING_FALL state intact.
        FakeBridge failingSessionBridge = new FakeBridge(failingId, playerdataDir, true, false);
        sessionBridges.put(failingId, failingSessionBridge);
        FakeCutsceneBridge failingCutsceneBridge = new FakeCutsceneBridge(failingId, playerdataDir, false);
        cutsceneBridges.add(failingCutsceneBridge);

        lifecycle.handleJoin(failingSessionBridge);
        cutscene.handleJoin(failingCutsceneBridge);

        assertTrue(cutscene.isInCutscene(failingId), "Failed teleport must keep cutscene lock engaged");
        assertTrue(lifecycle.isEnteringFall(failingId));
        assertEquals(SessionState.ENTERING_FALL, reloadedStore.get(failingId).orElseThrow().state());
        assertEquals(0, failingCutsceneBridge.clearMainArmorOffhandCalls);
        assertEquals(0, failingCutsceneBridge.giveFlashlightCalls);
        assertEquals(0, failingSessionBridge.applyMainArmorOffhandCalls);

        // Case B: teleport succeeds -> clear inventory, save durable .dat, grant flashlight once, transition to ACTIVE, unlock.
        FakeBridge okSessionBridge = new FakeBridge(succeedingId, playerdataDir, true, false);
        sessionBridges.put(succeedingId, okSessionBridge);
        FakeCutsceneBridge okCutsceneBridge = new FakeCutsceneBridge(succeedingId, playerdataDir, true);
        cutsceneBridges.add(okCutsceneBridge);

        lifecycle.handleJoin(okSessionBridge);
        cutscene.handleJoin(okCutsceneBridge);

        assertEquals(1, okCutsceneBridge.teleportCalls);
        assertEquals(CutsceneManager.LEVEL0_SPAWN_X, okCutsceneBridge.lastTeleportX, 1e-6);
        assertEquals(CutsceneManager.LEVEL0_SPAWN_Y, okCutsceneBridge.lastTeleportY, 1e-6);
        assertEquals(CutsceneManager.LEVEL0_SPAWN_Z, okCutsceneBridge.lastTeleportZ, 1e-6);
        assertTrue(okCutsceneBridge.clearMainArmorOffhandCalls >= 1);
        assertEquals(1, okCutsceneBridge.giveFlashlightCalls);
        assertEquals(0, okSessionBridge.applyMainArmorOffhandCalls,
                "Overworld backup must never be restored when resuming ENTERING_FALL into Level 0");
        assertEquals(SessionState.ACTIVE, reloadedStore.get(succeedingId).orElseThrow().state());
        assertFalse(lifecycle.isEnteringFall(succeedingId));
        assertFalse(cutscene.isInCutscene(succeedingId), "Verified ACTIVE resume must release cutscene lock");
    }

    // -------------------------------------------------------------------------
    // 2. /spb reload classification: hot-reloadable vs boot-only (all keys)
    // -------------------------------------------------------------------------

    @Test
    void spbReloadAppliesHotReloadableKeysAndWarnsOnBootOnlyKeys() {
        YamlConfiguration yaml = new YamlConfiguration();
        // Boot-only keys (6 world.* + diagnostics.self-test-on-startup = 7)
        yaml.set("world.exit-spawn-radius", 300);
        yaml.set("world.rng-mode", "parallel-deterministic");
        yaml.set("world.macro-cache-max-size", 256);
        yaml.set("world.macro-cache-expire-minutes", 10);
        yaml.set("world.level324.fix-road-alignment", true);
        yaml.set("world.level324.enable-level1-entrance", false);
        yaml.set("diagnostics.self-test-on-startup", false);

        // Hot-reloadable keys
        yaml.set("gameplay.stuck-in-the-backrooms", false);
        yaml.set("resource-pack.enabled", true);
        yaml.set("resource-pack.require-pack", true);
        yaml.set("resource-pack.core-v1-21-9-plus-url", "https://a.invalid/9.zip");
        yaml.set("resource-pack.core-v1-21-9-plus-sha1", "1111111111111111111111111111111111111111");
        yaml.set("resource-pack.core-v1-21-4-to-8-url", "https://a.invalid/4.zip");
        yaml.set("resource-pack.core-v1-21-4-to-8-sha1", "2222222222222222222222222222222222222222");
        yaml.set("resource-pack.core-legacy-url", "https://a.invalid/l.zip");
        yaml.set("resource-pack.core-legacy-sha1", "3333333333333333333333333333333333333333");
        yaml.set("resource-pack.bettermodel-url", "https://a.invalid/bm.zip");
        yaml.set("resource-pack.bettermodel-sha1", "4444444444444444444444444444444444444444");
        yaml.set("resource-pack.bettermodel-legacy-url", "https://a.invalid/bml.zip");
        yaml.set("resource-pack.bettermodel-legacy-sha1", "5555555555555555555555555555555555555555");
        yaml.set("shader.world-day-cross-version", "NATIVE_WORLDDAY");
        yaml.set("transitions.party-mode", false);
        yaml.set("transitions.enable-level1-to-level324", false);
        yaml.set("transitions.level324-green-wool-ramp", false);
        yaml.set("events.initial-delay-ticks", 1800);
        yaml.set("events.level0-permanent-blackout-latch", true);
        yaml.set("overworld.note-block-carrier-guard", true);
        yaml.set("mechanics.stamina-backrooms-only", true);
        yaml.set("mechanics.flashlight-swap-offhand-toggle", true);
        yaml.set("mechanics.death-auto-respawn-ticks", 80);
        yaml.set("mechanics.flicker-active-radius-chunks", 6);
        yaml.set("entities.skinwalker.capture-without-svc", true);
        yaml.set("entities.skinwalker.require-min-players", 2);

        TheBackConfig boot = TheBackConfig.load(yaml, LOGGER);

        // Mutate ALL hot-reloadable keys.
        yaml.set("gameplay.stuck-in-the-backrooms", true);
        yaml.set("resource-pack.enabled", false);
        yaml.set("resource-pack.require-pack", false);
        yaml.set("resource-pack.core-v1-21-9-plus-url", "https://b.invalid/9.zip");
        yaml.set("resource-pack.core-v1-21-9-plus-sha1", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        yaml.set("resource-pack.core-v1-21-4-to-8-url", "https://b.invalid/4.zip");
        yaml.set("resource-pack.core-v1-21-4-to-8-sha1", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
        yaml.set("resource-pack.core-legacy-url", "https://b.invalid/l.zip");
        yaml.set("resource-pack.core-legacy-sha1", "cccccccccccccccccccccccccccccccccccccccc");
        yaml.set("resource-pack.bettermodel-url", "https://b.invalid/bm.zip");
        yaml.set("resource-pack.bettermodel-sha1", "dddddddddddddddddddddddddddddddddddddddd");
        yaml.set("resource-pack.bettermodel-legacy-url", "https://b.invalid/bml.zip");
        yaml.set("resource-pack.bettermodel-legacy-sha1", "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
        yaml.set("shader.world-day-cross-version", "FALLBACK_WORLDTIME_NON_SUNLIT");
        yaml.set("transitions.party-mode", true);
        yaml.set("transitions.enable-level1-to-level324", true);
        yaml.set("transitions.level324-green-wool-ramp", true);
        yaml.set("events.initial-delay-ticks", 900);
        yaml.set("events.level0-permanent-blackout-latch", false);
        yaml.set("overworld.note-block-carrier-guard", false);
        yaml.set("mechanics.stamina-backrooms-only", false);
        yaml.set("mechanics.flashlight-swap-offhand-toggle", false);
        yaml.set("mechanics.death-auto-respawn-ticks", 40);
        yaml.set("mechanics.flicker-active-radius-chunks", 8);
        yaml.set("entities.skinwalker.capture-without-svc", false);
        yaml.set("entities.skinwalker.require-min-players", 3);

        // Mutate ALL 7 boot-only keys.
        yaml.set("world.exit-spawn-radius", 600);
        yaml.set("world.rng-mode", "source-replay");
        yaml.set("world.macro-cache-max-size", 512);
        yaml.set("world.macro-cache-expire-minutes", 20);
        yaml.set("world.level324.fix-road-alignment", false);
        yaml.set("world.level324.enable-level1-entrance", true);
        yaml.set("diagnostics.self-test-on-startup", true);

        TheBackConfig.ReloadResult result = boot.reload(yaml, LOGGER);
        TheBackConfig reloaded = result.config();

        // All hot-reloadable keys take effect immediately.
        assertTrue(reloaded.gameplay().stuckInTheBackrooms());
        assertFalse(reloaded.resourcePack().enabled());
        assertFalse(reloaded.resourcePack().requirePack());
        assertEquals("https://b.invalid/9.zip", reloaded.resourcePack().coreV1219PlusUrl());
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", reloaded.resourcePack().coreV1219PlusSha1());
        assertEquals("https://b.invalid/4.zip", reloaded.resourcePack().coreV1214To8Url());
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", reloaded.resourcePack().coreV1214To8Sha1());
        assertEquals("https://b.invalid/l.zip", reloaded.resourcePack().coreLegacyUrl());
        assertEquals("cccccccccccccccccccccccccccccccccccccccc", reloaded.resourcePack().coreLegacySha1());
        assertEquals("https://b.invalid/bm.zip", reloaded.resourcePack().betterModelUrl());
        assertEquals("dddddddddddddddddddddddddddddddddddddddd", reloaded.resourcePack().betterModelSha1());
        assertEquals("https://b.invalid/bml.zip", reloaded.resourcePack().betterModelLegacyUrl());
        assertEquals("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", reloaded.resourcePack().betterModelLegacySha1());
        assertEquals("FALLBACK_WORLDTIME_NON_SUNLIT", reloaded.shader().worldDayCrossVersion());
        assertTrue(reloaded.transitions().partyMode());
        assertTrue(reloaded.transitions().enableLevel1ToLevel324());
        assertTrue(reloaded.transitions().level324GreenWoolRamp());
        assertEquals(900, reloaded.events().initialDelayTicks());
        assertFalse(reloaded.events().level0PermanentBlackoutLatch());
        assertFalse(reloaded.overworld().noteBlockCarrierGuard());
        assertFalse(reloaded.mechanics().staminaBackroomsOnly());
        assertFalse(reloaded.mechanics().flashlightSwapOffhandToggle());
        assertEquals(40, reloaded.mechanics().deathAutoRespawnTicks());
        assertEquals(8, reloaded.mechanics().flickerActiveRadiusChunks());
        assertFalse(reloaded.entities().skinWalker().captureWithoutSvc());
        assertEquals(3, reloaded.entities().skinWalker().requireMinPlayers());

        // All 7 boot-only keys retain their original boot values.
        assertEquals(300, reloaded.world().exitSpawnRadius());
        assertEquals("parallel-deterministic", reloaded.world().rngMode());
        assertEquals(256, reloaded.world().macroCacheMaxSize());
        assertEquals(10, reloaded.world().macroCacheExpireMinutes());
        assertTrue(reloaded.world().level324().fixRoadAlignment());
        assertFalse(reloaded.world().level324().enableLevel1Entrance());
        assertFalse(reloaded.diagnostics().selfTestOnStartup());

        // Warnings identify all 7 changed boot-only keys.
        List<String> warnings = result.restartRequiredWarnings();
        assertEquals(7, warnings.size(), "Expected exactly 7 restart-required warnings, got " + warnings);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.exit-spawn-radius")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.rng-mode")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.macro-cache-max-size")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.macro-cache-expire-minutes")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.level324.fix-road-alignment")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.level324.enable-level1-entrance")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("diagnostics.self-test-on-startup")));
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static InventorySnapshot snapshotWithDistinctSlots(String tag) {
        byte[][] main = new byte[InventorySnapshot.MAIN_SIZE][];
        main[0] = ("main-" + tag).getBytes(StandardCharsets.UTF_8);
        byte[][] armor = new byte[InventorySnapshot.ARMOR_SIZE][];
        armor[0] = ("boots-" + tag).getBytes(StandardCharsets.UTF_8);
        armor[3] = ("helm-" + tag).getBytes(StandardCharsets.UTF_8);
        byte[] offhand = ("offhand-" + tag).getBytes(StandardCharsets.UTF_8);
        return new InventorySnapshot(main, armor, offhand, List.of(), 4, 0.25f, 20.0, 20, 5.0f);
    }

    private static void writePlayerDat(
            Path playerdataDir,
            UUID playerId,
            String dimension,
            String restoredSessionId
    ) throws IOException {
        writePlayerDat(playerdataDir, playerId, dimension, restoredSessionId, false);
    }

    private static void writePlayerDat(
            Path playerdataDir,
            UUID playerId,
            String dimension,
            String restoredSessionId,
            boolean includeInventoryItem
    ) throws IOException {
        Files.createDirectories(playerdataDir);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(new GZIPOutputStream(baos))) {
            dos.writeByte(10);
            dos.writeUTF("");
            writeStringTag(dos, "Dimension", dimension);
            if (restoredSessionId != null) {
                dos.writeByte(10);
                dos.writeUTF("BukkitValues");
                writeStringTag(dos, PlayerDataDurabilityVerifier.RESTORED_SESSION_ID_KEY, restoredSessionId);
                dos.writeByte(0);
            }
            dos.writeByte(9);
            dos.writeUTF("Inventory");
            dos.writeByte(10);
            if (includeInventoryItem) {
                dos.writeInt(1);
                writeStringTag(dos, "id", "minecraft:diamond");
                dos.writeByte(3);
                dos.writeUTF("count");
                dos.writeInt(1);
                dos.writeByte(1);
                dos.writeUTF("Slot");
                dos.writeByte(0);
                dos.writeByte(0);
            } else {
                dos.writeInt(0);
            }
            dos.writeByte(0);
        }
        Files.write(playerdataDir.resolve(playerId + ".dat"), baos.toByteArray());
    }

    private static void writeStringTag(DataOutputStream dos, String name, String value) throws IOException {
        dos.writeByte(8);
        dos.writeUTF(name);
        dos.writeUTF(value);
    }

    private static final class FakeBridge implements SessionLifecycleManager.PlayerBridge {
        private final UUID id;
        private final Path playerdataDir;
        boolean inBackrooms;
        boolean inOverworld;
        int applyMainArmorOffhandCalls;
        int saveDataCalls;
        InventorySnapshot lastAppliedSnapshot;
        final Map<NamespacedKey, String> pdcStrings = new HashMap<>();
        final Map<NamespacedKey, byte[]> pdcBytes = new HashMap<>();

        FakeBridge(UUID id, Path playerdataDir, boolean inBackrooms, boolean inOverworld) {
            this.id = id;
            this.playerdataDir = playerdataDir;
            this.inBackrooms = inBackrooms;
            this.inOverworld = inOverworld;
        }

        @Override
        public UUID uniqueId() {
            return id;
        }

        @Override
        public boolean isOnline() {
            return true;
        }

        @Override
        public boolean isInBackroomsWorld() {
            return inBackrooms;
        }

        @Override
        public boolean isInOverworld() {
            return inOverworld;
        }

        @Override
        public EscapeTarget currentLocation() {
            return inBackrooms ? LEVEL0_SPAWN : OVERWORLD_SPAWN;
        }

        @Override
        public EscapeTarget resolveEscapeTarget(EscapeTarget fallbackOverworldSpawn) {
            return fallbackOverworldSpawn;
        }

        @Override
        public boolean teleport(EscapeTarget target) {
            if ("minecraft:overworld".equals(target.worldKey())) {
                inOverworld = true;
                inBackrooms = false;
                return true;
            }
            if (target.worldKey().startsWith("theback:")) {
                inBackrooms = true;
                inOverworld = false;
                return true;
            }
            return false;
        }

        @Override
        public InventorySnapshot captureSnapshotReadOnly() {
            return InventorySnapshot.empty();
        }

        @Override
        public void clearTransientMenuInputSlotsBeforeClose() {
        }

        @Override
        public void clearCursor() {
        }

        @Override
        public void closeInventory() {
        }

        @Override
        public void clearMainArmorOffhand() {
        }

        @Override
        public void applyMainArmorOffhand(InventorySnapshot snapshot) {
            applyMainArmorOffhandCalls++;
            lastAppliedSnapshot = snapshot;
        }

        @Override
        public List<byte[]> addOverflowItems(List<byte[]> items) {
            return List.of();
        }

        @Override
        public void applyVitals(InventorySnapshot snapshot) {
        }

        @Override
        public String getPdcString(NamespacedKey key) {
            return pdcStrings.get(key);
        }

        @Override
        public void setPdcString(NamespacedKey key, String value) {
            pdcStrings.put(key, value);
        }

        @Override
        public byte[] getPdcBytes(NamespacedKey key) {
            byte[] v = pdcBytes.get(key);
            return v == null ? null : v.clone();
        }

        @Override
        public void setPdcBytes(NamespacedKey key, byte[] value) {
            pdcBytes.put(key, value.clone());
        }

        @Override
        public void removePdc(NamespacedKey key) {
            pdcBytes.remove(key);
            pdcStrings.remove(key);
        }

        @Override
        public void saveData() {
            saveDataCalls++;
            try {
                writePlayerDat(
                        playerdataDir,
                        id,
                        inOverworld ? "minecraft:overworld" : "theback:level0",
                        pdcStrings.get(SessionLifecycleManager.RESTORED_SESSION_ID_KEY)
                );
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        }

        @Override
        public void sendMessage(String message) {
        }

        @Override
        public void sendActionBar(String message) {
        }

        @Override
        public void kick(String message) {
        }
    }

    private static final class FakeCutsceneBridge implements CutsceneManager.CutscenePlayerBridge {
        private final UUID id;
        private final Path playerdataDir;
        private final boolean teleportSucceeds;
        int teleportCalls;
        double lastTeleportX;
        double lastTeleportY;
        double lastTeleportZ;
        int clearMainArmorOffhandCalls;
        int giveFlashlightCalls;
        boolean hasInventoryItem = true;
        boolean inOverworld = true;
        final PlayerShaderState shader = new PlayerShaderState();

        FakeCutsceneBridge(UUID id, Path playerdataDir, boolean teleportSucceeds) {
            this.id = id;
            this.playerdataDir = playerdataDir;
            this.teleportSucceeds = teleportSucceeds;
        }

        @Override
        public UUID uniqueId() {
            return id;
        }

        @Override
        public boolean isOnline() {
            return true;
        }

        @Override
        public boolean isInOverworld() {
            return inOverworld;
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isInsideOccludingBlock() {
            return false;
        }

        @Override
        public boolean teleportToLevel0(double x, double y, double z, float yaw, float pitch) {
            teleportCalls++;
            if (!teleportSucceeds) {
                return false;
            }
            lastTeleportX = x;
            lastTeleportY = y;
            lastTeleportZ = z;
            inOverworld = false;
            return true;
        }

        @Override
        public void zeroVelocity() {
        }

        @Override
        public void setSpectatorMode() {
        }

        @Override
        public void setSurvivalMode() {
        }

        @Override
        public void setNoGravity(boolean noGravity) {
        }

        @Override
        public void spawnCameraRail(double x, double y, double z, float yaw, float pitch) {
        }

        @Override
        public void teleportCameraRail(double x, double y, double z, float yaw, float pitch) {
        }

        @Override
        public void removeCameraRail() {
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
        }

        @Override
        public void stopSound(Key soundKey) {
        }

        @Override
        public void stopAllSounds() {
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
        }

        @Override
        public boolean captureAndStashForEntry() {
            return false;
        }

        @Override
        public void closeInventory() {
        }

        @Override
        public void clearCursor() {
        }

        @Override
        public void clearMainArmorOffhand() {
            clearMainArmorOffhandCalls++;
            hasInventoryItem = false;
        }

        @Override
        public void saveData() {
            try {
                writePlayerDat(
                        playerdataDir,
                        id,
                        inOverworld ? "minecraft:overworld" : "theback:level0",
                        null,
                        hasInventoryItem
                );
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        }

        @Override
        public void giveFlashlightOff() {
            giveFlashlightCalls++;
        }
    }
}
