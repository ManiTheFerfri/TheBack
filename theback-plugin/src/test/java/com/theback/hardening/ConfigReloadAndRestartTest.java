package com.theback.hardening;

import com.theback.config.TheBackConfig;
import com.theback.session.InventorySnapshot;
import com.theback.session.PlayerDataDurabilityVerifier;
import com.theback.session.PlayerSession;
import com.theback.session.PlayerSession.EscapeTarget;
import com.theback.session.SessionLifecycleManager;
import com.theback.session.SessionState;
import com.theback.session.SessionStore;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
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
    // 2. /spb reload classification: hot-reloadable vs boot-only
    // -------------------------------------------------------------------------

    @Test
    void spbReloadAppliesHotReloadableKeysAndWarnsOnBootOnlyKeys() {
        YamlConfiguration yaml = new YamlConfiguration();
        // Boot-only keys
        yaml.set("world.exit-spawn-radius", 300);
        yaml.set("world.rng-mode", "parallel-deterministic");
        yaml.set("world.macro-cache-max-size", 256);
        yaml.set("world.macro-cache-expire-minutes", 10);
        yaml.set("world.level324.fix-road-alignment", true);
        yaml.set("world.level324.enable-level1-entrance", false);
        // Hot-reloadable keys
        yaml.set("transitions.party-mode", false);
        yaml.set("events.level0-permanent-blackout-latch", true);
        yaml.set("mechanics.stamina-backrooms-only", true);
        yaml.set("shader.world-day-cross-version", "NATIVE_WORLDDAY");

        TheBackConfig boot = TheBackConfig.load(yaml, LOGGER);
        assertEquals(300, boot.world().exitSpawnRadius());
        assertEquals("parallel-deterministic", boot.world().rngMode());
        assertFalse(boot.transitions().partyMode());
        assertTrue(boot.events().level0PermanentBlackoutLatch());
        assertTrue(boot.mechanics().staminaBackroomsOnly());
        assertEquals("NATIVE_WORLDDAY", boot.shader().worldDayCrossVersion());

        // Mutate both hot-reloadable and boot-only keys.
        yaml.set("transitions.party-mode", true);
        yaml.set("events.level0-permanent-blackout-latch", false);
        yaml.set("mechanics.stamina-backrooms-only", false);
        yaml.set("shader.world-day-cross-version", "FALLBACK_WORLDTIME_NON_SUNLIT");

        yaml.set("world.exit-spawn-radius", 600);
        yaml.set("world.rng-mode", "source-replay");

        TheBackConfig.ReloadResult result = boot.reload(yaml, LOGGER);
        TheBackConfig reloaded = result.config();

        // Hot-reloadable keys take effect immediately.
        assertTrue(reloaded.transitions().partyMode());
        assertFalse(reloaded.events().level0PermanentBlackoutLatch());
        assertFalse(reloaded.mechanics().staminaBackroomsOnly());
        assertEquals("FALLBACK_WORLDTIME_NON_SUNLIT", reloaded.shader().worldDayCrossVersion());

        // Boot-only keys retain their original boot values.
        assertEquals(300, reloaded.world().exitSpawnRadius());
        assertEquals("parallel-deterministic", reloaded.world().rngMode());

        // Non-empty warnings identify both changed boot-only keys.
        List<String> warnings = result.restartRequiredWarnings();
        assertEquals(2, warnings.size(), "Expected exactly 2 restart-required warnings, got " + warnings);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.exit-spawn-radius")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("world.rng-mode")));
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
            dos.writeInt(0);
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
}
