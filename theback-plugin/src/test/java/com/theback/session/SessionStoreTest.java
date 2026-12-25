package com.theback.session;

import com.theback.command.GimmeMyInventoryBackCommand;
import com.theback.level.BackroomsLevelId;
import com.theback.session.PlayerSession.EscapeTarget;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class SessionStoreTest {
    private static final Logger TEST_LOGGER = Logger.getLogger("SessionStoreTest");
    private static final EscapeTarget OVERWORLD_SPAWN =
            new EscapeTarget("minecraft:overworld", 0.5, 64.0, 0.5, 0.0f, 0.0f);
    private static final EscapeTarget LEVEL0_SPAWN =
            new EscapeTarget("theback:level0", 1.5, 22.0, 1.5, 0.0f, 0.0f);

    @TempDir
    Path tempDir;

    // -------------------------------------------------------------------------
    // 1. Round-trip serialization (armor/offhand/overflow distinct!)
    // -------------------------------------------------------------------------

    @Test
    void roundTripsSessionAndSnapshotWithDistinctArmorOffhandAndOverflow() throws IOException {
        byte[][] main = new byte[InventorySnapshot.MAIN_SIZE][];
        for (int i = 0; i < InventorySnapshot.MAIN_SIZE; i++) {
            main[i] = ("main-" + i).getBytes(StandardCharsets.UTF_8);
        }
        byte[][] armor = new byte[][]{
                "boots".getBytes(StandardCharsets.UTF_8),
                "legs".getBytes(StandardCharsets.UTF_8),
                "chest".getBytes(StandardCharsets.UTF_8),
                "helm".getBytes(StandardCharsets.UTF_8)
        };
        byte[] offhand = "shield-offhand".getBytes(StandardCharsets.UTF_8);
        List<byte[]> overflow = List.of(
                "cursor-item".getBytes(StandardCharsets.UTF_8),
                "anvil-slot-0".getBytes(StandardCharsets.UTF_8),
                "workbench-slot-5".getBytes(StandardCharsets.UTF_8)
        );

        InventorySnapshot snap = new InventorySnapshot(main, armor, offhand, overflow, 17, 0.42f, 18.5, 16, 4.5f);
        UUID playerId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        EscapeTarget target = new EscapeTarget("minecraft:overworld", 12.5, 70.0, -33.5, 90.0f, -15.0f);
        PlayerSession original = new PlayerSession(playerId, sessionId, SessionState.RESTORING, snap, target);

        byte[] encoded = original.encode();
        PlayerSession decoded = PlayerSession.decode(encoded);

        assertEquals(playerId, decoded.playerId());
        assertEquals(sessionId, decoded.sessionId());
        assertEquals(SessionState.RESTORING, decoded.state());
        assertEquals(target, decoded.escapeTarget());
        assertEquals(snap, decoded.snapshot());

        // Regression guard against upstream armor-overwrites-offhand bug
        assertArrayEquals("boots".getBytes(StandardCharsets.UTF_8), decoded.snapshot().armor()[0]);
        assertArrayEquals("legs".getBytes(StandardCharsets.UTF_8), decoded.snapshot().armor()[1]);
        assertArrayEquals("chest".getBytes(StandardCharsets.UTF_8), decoded.snapshot().armor()[2]);
        assertArrayEquals("helm".getBytes(StandardCharsets.UTF_8), decoded.snapshot().armor()[3]);
        assertArrayEquals(offhand, decoded.snapshot().offhand());
        assertEquals(3, decoded.snapshot().overflow().size());
        assertArrayEquals("cursor-item".getBytes(StandardCharsets.UTF_8), decoded.snapshot().overflow().get(0));
        assertArrayEquals("anvil-slot-0".getBytes(StandardCharsets.UTF_8), decoded.snapshot().overflow().get(1));
        assertArrayEquals("workbench-slot-5".getBytes(StandardCharsets.UTF_8), decoded.snapshot().overflow().get(2));

        // Defensive copy verification
        byte[] mutatedOffhand = decoded.snapshot().offhand();
        mutatedOffhand[0] = 'X';
        assertArrayEquals(offhand, decoded.snapshot().offhand());

        // Overflow list codec round-trip + corrupt rejection
        byte[] overflowEncoded = InventorySnapshot.encodeOverflowList(overflow);
        List<byte[]> overflowDecoded = InventorySnapshot.decodeOverflowList(overflowEncoded);
        assertEquals(3, overflowDecoded.size());
        assertArrayEquals("cursor-item".getBytes(StandardCharsets.UTF_8), overflowDecoded.get(0));
        assertThrows(IOException.class, () -> InventorySnapshot.decodeOverflowList(new byte[]{1, 2, 3, 4}));
        assertThrows(IOException.class, () -> InventorySnapshot.decode(new byte[]{1, 2, 3, 4}));
    }

    // -------------------------------------------------------------------------
    // 2. stashIfAbsent idempotency across ACTIVE / ENTERING_FALL / RESTORING
    // -------------------------------------------------------------------------

    @Test
    void stashIfAbsentNeverOverwritesActiveEnteringFallOrRestoringBackup() {
        SessionStore store = new SessionStore(tempDir.resolve("sessions"), TEST_LOGGER);
        UUID playerId = UUID.randomUUID();
        InventorySnapshot original = snapshotWithTag("original");
        InventorySnapshot replacement = snapshotWithTag("replacement");

        assertTrue(store.stashIfAbsent(playerId, original, SessionState.ENTERING_FALL));
        UUID originalSessionId = store.get(playerId).orElseThrow().sessionId();

        // Must NOT overwrite ENTERING_FALL
        assertFalse(store.stashIfAbsent(playerId, replacement, SessionState.ENTERING_FALL));
        assertEquals(originalSessionId, store.get(playerId).orElseThrow().sessionId());
        assertEquals(original, store.get(playerId).orElseThrow().snapshot());

        // Must NOT overwrite ACTIVE
        store.markState(playerId, SessionState.ACTIVE);
        assertFalse(store.stashIfAbsent(playerId, replacement, SessionState.ACTIVE));
        assertEquals(originalSessionId, store.get(playerId).orElseThrow().sessionId());
        assertEquals(original, store.get(playerId).orElseThrow().snapshot());

        // Must NOT overwrite RESTORING
        assertTrue(store.beginRestore(playerId, OVERWORLD_SPAWN).isPresent());
        assertFalse(store.stashIfAbsent(playerId, replacement, SessionState.ENTERING_FALL));
        assertEquals(originalSessionId, store.get(playerId).orElseThrow().sessionId());
        assertEquals(original, store.get(playerId).orElseThrow().snapshot());
    }

    // -------------------------------------------------------------------------
    // 3. Reloading a fresh SessionStore restores all states identically
    // -------------------------------------------------------------------------

    @Test
    void reloadingFreshSessionStoreRestoresAllStatesIdentically() {
        Path sessionsDir = tempDir.resolve("sessions-reload");
        SessionStore first = new SessionStore(sessionsDir, TEST_LOGGER);

        UUID idActive = UUID.randomUUID();
        UUID idEntering = UUID.randomUUID();
        UUID idRestoring = UUID.randomUUID();
        UUID idEscaped = UUID.randomUUID();

        first.stashIfAbsent(idActive, snapshotWithTag("active"), SessionState.ACTIVE);
        first.stashIfAbsent(idEntering, snapshotWithTag("entering"), SessionState.ENTERING_FALL);
        first.stashIfAbsent(idRestoring, snapshotWithTag("restoring"), SessionState.ACTIVE);
        first.beginRestore(idRestoring, OVERWORLD_SPAWN);
        first.stashIfAbsent(idEscaped, snapshotWithTag("escaped"), SessionState.ACTIVE);
        first.markState(idEscaped, SessionState.ESCAPED);

        SessionStore reloaded = new SessionStore(sessionsDir, TEST_LOGGER);

        assertEquals(first.get(idActive), reloaded.get(idActive));
        assertEquals(first.get(idEntering), reloaded.get(idEntering));
        assertEquals(first.get(idRestoring), reloaded.get(idRestoring));
        assertEquals(first.get(idEscaped), reloaded.get(idEscaped));
        assertEquals(SessionState.ACTIVE, reloaded.get(idActive).orElseThrow().state());
        assertEquals(SessionState.ENTERING_FALL, reloaded.get(idEntering).orElseThrow().state());
        assertEquals(SessionState.RESTORING, reloaded.get(idRestoring).orElseThrow().state());
        assertEquals(SessionState.ESCAPED, reloaded.get(idEscaped).orElseThrow().state());
    }

    // -------------------------------------------------------------------------
    // 4. 2-phase restore, durability verification, quarantine, rollback, crash
    // -------------------------------------------------------------------------

    @Test
    void beginRestoreConcurrencySilentSaveFailureDeleteIoExceptionAndCompletion() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-2phase");
        Path playerdataDir = tempDir.resolve("playerdata-2phase");
        Files.createDirectories(playerdataDir);

        AtomicBoolean failDelete = new AtomicBoolean(false);
        SessionStore.FileOps fileOps = new SessionStore.FileOps() {
            @Override
            public void atomicWrite(Path tmpPath, Path targetPath, byte[] bytes) throws IOException {
                SessionStore.DEFAULT_FILE_OPS.atomicWrite(tmpPath, targetPath, bytes);
            }

            @Override
            public boolean deleteIfExists(Path path) throws IOException {
                if (failDelete.get()) {
                    throw new IOException("simulated delete failure");
                }
                return SessionStore.DEFAULT_FILE_OPS.deleteIfExists(path);
            }
        };

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER, fileOps);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();
        store.stashIfAbsent(playerId, snapshotWithTag("gear"), SessionState.ACTIVE);

        Optional<PlayerSession> begun = store.beginRestore(playerId, OVERWORLD_SPAWN);
        assertTrue(begun.isPresent());
        UUID sessionId = begun.get().sessionId();
        assertEquals(SessionState.RESTORING, begun.get().state());
        assertTrue(Files.isRegularFile(store.binPath(playerId)), ".bin must be retained in RESTORING");

        // Concurrent second beginRestore is rejected
        assertTrue(store.beginRestore(playerId, OVERWORLD_SPAWN).isEmpty());

        // Silent saveData() failure: .dat missing -> completeRestoreIfDurable returns false & retains .bin
        assertFalse(store.completeRestoreIfDurable(playerId, sessionId, verifier));
        assertTrue(Files.isRegularFile(store.binPath(playerId)));
        assertEquals(SessionState.RESTORING, store.get(playerId).orElseThrow().state());

        // Write valid durable .dat, but simulate delete IOException
        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", sessionId.toString(), null, List.of(), Map.of());
        failDelete.set(true);
        assertFalse(store.completeRestoreIfDurable(playerId, sessionId, verifier));
        assertTrue(Files.isRegularFile(store.binPath(playerId)));
        assertEquals(SessionState.RESTORING, store.get(playerId).orElseThrow().state());

        // Once delete succeeds, .bin is deleted and session is removed
        failDelete.set(false);
        assertTrue(store.completeRestoreIfDurable(playerId, sessionId, verifier));
        assertFalse(Files.exists(store.binPath(playerId)));
        assertTrue(store.get(playerId).isEmpty());
    }

    @Test
    void rejoinDestinationCheckAbortsWhenOverworldTeleportFails() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-destcheck");
        Path playerdataDir = tempDir.resolve("playerdata-destcheck");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();
        store.stashIfAbsent(playerId, snapshotWithTag("overworld-kit"), SessionState.ACTIVE);
        store.beginRestore(playerId, OVERWORLD_SPAWN);

        FakeBridge bridge = new FakeBridge(playerId);
        bridge.inBackrooms = true;
        bridge.inOverworld = false;
        bridge.allowTeleportToOverworld = false;

        SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());
        manager.handleJoin(bridge);

        // Must abort without restoring inside Backrooms or deleting .bin
        assertFalse(bridge.appliedMainArmorOffhand);
        assertTrue(Files.isRegularFile(store.binPath(playerId)));
        assertEquals(SessionState.RESTORING, store.get(playerId).orElseThrow().state());
        assertTrue(manager.isQuarantined(playerId, true));
    }

    @Test
    void quarantineCancelsAllEventsKeepsDeathDropsAndRespectsPredicate() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-quarantine");
        Path playerdataDir = tempDir.resolve("playerdata-quarantine");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();

        store.stashIfAbsent(playerId, snapshotWithTag("kit"), SessionState.ACTIVE);

        // Normal ACTIVE session inside Backrooms retains .bin and MUST NOT be quarantined!
        FakeBridge bridge = new FakeBridge(playerId);
        bridge.inBackrooms = true;
        bridge.inOverworld = false;
        SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());
        assertFalse(manager.isQuarantined(playerId, true));

        // Transition to RESTORING with silent saveData() failure:
        // in-memory PDC ALREADY has stamp, but on-disk .dat still lacks stamp -> MUST STAY QUARANTINED!
        bridge.inBackrooms = false;
        bridge.inOverworld = true;
        bridge.persistOnSaveData = false;
        assertFalse(manager.escapeToOverworld(bridge, false));
        UUID sessionId = store.get(playerId).orElseThrow().sessionId();
        assertEquals(sessionId.toString(), bridge.getPdcString(SessionLifecycleManager.RESTORED_SESSION_ID_KEY));
        assertTrue(Files.isRegularFile(store.binPath(playerId)));
        assertTrue(manager.isQuarantined(playerId, false));

        // Verify ALL quarantine event listeners cancel actions for quarantined player
        Player player = fakePlayer(playerId, false); // non-Backrooms world
        InventoryView view = fakeInventoryView(player);

        InventoryClickEvent click = new InventoryClickEvent(
                view, InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        manager.onInventoryClick(click);
        assertTrue(click.isCancelled());

        InventoryDragEvent drag = new InventoryDragEvent(view, null, null, false, Map.of());
        manager.onInventoryDrag(drag);
        assertTrue(drag.isCancelled());

        Item fakeItem = proxy(Item.class);
        PlayerDropItemEvent drop = new PlayerDropItemEvent(player, fakeItem);
        manager.onPlayerDropItem(drop);
        assertTrue(drop.isCancelled());

        EntityPickupItemEvent pickup = new EntityPickupItemEvent(player, fakeItem, 0);
        manager.onEntityPickupItem(pickup);
        assertTrue(pickup.isCancelled());

        PlayerInteractEvent interact = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, null, org.bukkit.block.BlockFace.UP, EquipmentSlot.HAND);
        manager.onPlayerInteract(interact);
        assertTrue(interact.isCancelled());
        assertEquals(Event.Result.DENY, interact.useInteractedBlock());
        assertEquals(Event.Result.DENY, interact.useItemInHand());

        ArmorStand armorStand = proxy(ArmorStand.class);
        PlayerInteractEntityEvent interactEntity = new PlayerInteractEntityEvent(player, armorStand, EquipmentSlot.HAND);
        manager.onPlayerInteractEntity(interactEntity);
        assertTrue(interactEntity.isCancelled());

        PlayerArmorStandManipulateEvent armorStandEvent = new PlayerArmorStandManipulateEvent(
                player, armorStand, null, null, EquipmentSlot.CHEST, EquipmentSlot.HAND);
        manager.onPlayerArmorStandManipulate(armorStandEvent);
        assertTrue(armorStandEvent.isCancelled());

        PlayerItemConsumeEvent consume = new PlayerItemConsumeEvent(player, null, EquipmentSlot.HAND);
        manager.onPlayerItemConsume(consume);
        assertTrue(consume.isCancelled());

        PlayerSwapHandItemsEvent swap = new PlayerSwapHandItemsEvent(player, null, null);
        manager.onPlayerSwapHandItems(swap);
        assertTrue(swap.isCancelled());

        List<ItemStack> drops = new ArrayList<>();
        drops.add(null);
        PlayerDeathEvent death = new PlayerDeathEvent(
                player, proxy(DamageSource.class), drops, 42, Component.empty(), false);
        assertEquals(1, death.getDrops().size());
        manager.onPlayerDeath(death);
        assertTrue(death.getKeepInventory());
        assertTrue(death.getDrops().isEmpty());
        assertTrue(death.getKeepLevel());
        assertEquals(0, death.getDroppedExp());

        // Once .dat is durably written and completeRestoreIfDurable runs via WorldSaveEvent, quarantine lifts!
        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", sessionId.toString(), null, List.of(), Map.of());
        manager.handleWorldSave();
        assertFalse(Files.exists(store.binPath(playerId)));
        assertFalse(manager.isQuarantined(playerId, false));

        // Same interactions are now allowed again
        PlayerArmorStandManipulateEvent armorStandAfter = new PlayerArmorStandManipulateEvent(
                player, armorStand, null, null, EquipmentSlot.CHEST, EquipmentSlot.HAND);
        manager.onPlayerArmorStandManipulate(armorStandAfter);
        assertFalse(armorStandAfter.isCancelled());
    }

    @Test
    void rollbackFailureGuardQuarantinesSchedulesRetryAndKicksAfterMaxRetries() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-rollback");
        Path playerdataDir = tempDir.resolve("playerdata-rollback");
        Files.createDirectories(playerdataDir);

        AtomicBoolean failWrite = new AtomicBoolean(false);
        SessionStore.FileOps fileOps = new SessionStore.FileOps() {
            @Override
            public void atomicWrite(Path tmpPath, Path targetPath, byte[] bytes) throws IOException {
                if (failWrite.get()) {
                    throw new IOException("disk full");
                }
                SessionStore.DEFAULT_FILE_OPS.atomicWrite(tmpPath, targetPath, bytes);
            }

            @Override
            public boolean deleteIfExists(Path path) throws IOException {
                return SessionStore.DEFAULT_FILE_OPS.deleteIfExists(path);
            }
        };

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER, fileOps);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();
        store.stashIfAbsent(playerId, snapshotWithTag("kit"), SessionState.ACTIVE);

        FakeBridge bridge = new FakeBridge(playerId);
        bridge.inBackrooms = true;
        bridge.inOverworld = false;
        bridge.allowTeleportToOverworld = true;
        bridge.allowTeleportToBackrooms = false; // rollback teleport FAILS!

        Deque<Runnable> scheduled = new ArrayDeque<>();
        SessionLifecycleManager manager = newManager(store, verifier, bridge, scheduled);

        failWrite.set(true);
        assertFalse(manager.escapeToOverworld(bridge, false));

        // Player is outside Backrooms with ACTIVE session -> immediately quarantined!
        assertEquals(SessionState.ACTIVE, store.get(playerId).orElseThrow().state());
        assertFalse(bridge.inBackrooms);
        assertTrue(manager.isQuarantined(playerId, false));
        assertEquals(1, scheduled.size());

        // Drain retries until MAX_ROLLBACK_RETRIES triggers clean kick
        int guard = 0;
        while (!scheduled.isEmpty() && guard++ < 50) {
            scheduled.removeFirst().run();
        }
        assertTrue(bridge.kicked);
        assertEquals(SessionLifecycleManager.SAFE_RECOVERY_KICK_MESSAGE, bridge.lastKickMessage);
    }

    @Test
    void isClearedBackroomsStateDurableChecksDimensionInventoryAndEquipmentTag() throws IOException {
        Path playerdataDir = tempDir.resolve("playerdata-cleared");
        Files.createDirectories(playerdataDir);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();

        // Missing file -> fail closed
        assertFalse(verifier.isClearedBackroomsStateDurable(playerId));

        // Wrong dimension -> false
        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", null, null, List.of(), Map.of());
        assertFalse(verifier.isClearedBackroomsStateDurable(playerId));

        // Non-empty main Inventory -> false
        writePlayerDat(playerdataDir, playerId, "theback:level0", null, null,
                List.of("minecraft:diamond"), Map.of());
        assertFalse(verifier.isClearedBackroomsStateDurable(playerId));

        // Empty main Inventory, non-empty equipment compound (EQUIPMENT_TAG) -> false
        for (String slot : List.of("head", "chest", "legs", "feet", "offhand")) {
            writePlayerDat(playerdataDir, playerId, "theback:level0", null, null,
                    List.of(), Map.of(slot, "minecraft:iron_chestplate"));
            assertFalse(verifier.isClearedBackroomsStateDurable(playerId), "slot " + slot + " must fail cleared check");
        }

        // Empty Inventory + absent/empty equipment + theback:level0 -> true
        writePlayerDat(playerdataDir, playerId, "theback:level0", null, null, List.of(), Map.of());
        assertTrue(verifier.isClearedBackroomsStateDurable(playerId));
    }

    @Test
    void postDatPreDeleteCrashRecoveryDeletesStaleBinWithoutDuplicatingItems() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-crash-dup");
        Path playerdataDir = tempDir.resolve("playerdata-crash-dup");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();
        store.stashIfAbsent(playerId, snapshotWithTag("precious"), SessionState.ACTIVE);
        UUID sessionId = store.beginRestore(playerId, OVERWORLD_SPAWN).orElseThrow().sessionId();

        // Simulate crash AFTER .dat durably committed restored_session_id, BEFORE .bin deleted
        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", sessionId.toString(), null, List.of(), Map.of());

        FakeBridge bridge = new FakeBridge(playerId);
        bridge.inBackrooms = false;
        bridge.inOverworld = true;
        bridge.pdcStrings.put(SessionLifecycleManager.RESTORED_SESSION_ID_KEY, sessionId.toString());

        SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());
        manager.handleJoin(bridge);

        assertFalse(bridge.appliedMainArmorOffhand, "Must NOT re-give items when PDC stamp already matches");
        assertEquals(0, bridge.addOverflowCallCount, "Must NOT re-add overflow when PDC stamp already matches");
        assertFalse(Files.exists(store.binPath(playerId)), "Stale .bin must be deleted once durable");
        assertFalse(manager.isQuarantined(playerId, false));
    }

    // -------------------------------------------------------------------------
    // 5. Read-only entry capture, overflow crash-safety, verified drain
    // -------------------------------------------------------------------------

    @Test
    void transientMenuInputSlotsCoverAllExpectedMenusAndExcludeContainers() {
        assertArrayEquals(new int[]{1, 2, 3, 4}, InventorySnapshot.transientMenuInputSlots("CRAFTING"));
        assertArrayEquals(new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9}, InventorySnapshot.transientMenuInputSlots("WORKBENCH"));
        assertArrayEquals(new int[]{0, 1}, InventorySnapshot.transientMenuInputSlots("ANVIL"));
        assertArrayEquals(new int[]{0, 1}, InventorySnapshot.transientMenuInputSlots("ENCHANTING"));
        assertArrayEquals(new int[]{0, 1}, InventorySnapshot.transientMenuInputSlots("GRINDSTONE"));
        assertArrayEquals(new int[]{0, 1, 2}, InventorySnapshot.transientMenuInputSlots("SMITHING"));
        assertArrayEquals(new int[]{0, 1, 2}, InventorySnapshot.transientMenuInputSlots("SMITHING_NEW"));
        assertArrayEquals(new int[]{0}, InventorySnapshot.transientMenuInputSlots("STONECUTTER"));
        assertArrayEquals(new int[]{0, 1, 2}, InventorySnapshot.transientMenuInputSlots("LOOM"));
        assertArrayEquals(new int[]{0, 1}, InventorySnapshot.transientMenuInputSlots("CARTOGRAPHY"));
        assertArrayEquals(new int[]{0}, InventorySnapshot.transientMenuInputSlots("BEACON"));
        assertArrayEquals(new int[]{0, 1}, InventorySnapshot.transientMenuInputSlots("MERCHANT"));

        // Persistent containers must return empty (never touched!)
        assertEquals(0, InventorySnapshot.transientMenuInputSlots("CHEST").length);
        assertEquals(0, InventorySnapshot.transientMenuInputSlots("FURNACE").length);
        assertEquals(0, InventorySnapshot.transientMenuInputSlots("BARREL").length);
        assertEquals(0, InventorySnapshot.transientMenuInputSlots("SHULKER_BOX").length);
        assertEquals(0, InventorySnapshot.transientMenuInputSlots("HOPPER").length);
        assertEquals(0, InventorySnapshot.transientMenuInputSlots((String) null).length);
        assertEquals(0, InventorySnapshot.transientMenuInputSlots((InventoryType) null).length);
    }

    @Test
    void readOnlyEntryCaptureAbortSafetyAndClearBeforeCloseOrdering() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-entry");
        Path playerdataDir = tempDir.resolve("playerdata-entry");
        Files.createDirectories(playerdataDir);

        AtomicBoolean failWrite = new AtomicBoolean(true);
        SessionStore.FileOps fileOps = new SessionStore.FileOps() {
            @Override
            public void atomicWrite(Path tmpPath, Path targetPath, byte[] bytes) throws IOException {
                if (failWrite.get()) {
                    throw new IOException("simulated write failure");
                }
                SessionStore.DEFAULT_FILE_OPS.atomicWrite(tmpPath, targetPath, bytes);
            }

            @Override
            public boolean deleteIfExists(Path path) throws IOException {
                return SessionStore.DEFAULT_FILE_OPS.deleteIfExists(path);
            }
        };

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER, fileOps);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);

        for (String menuType : List.of("CRAFTING", "WORKBENCH", "ANVIL")) {
            UUID playerId = UUID.randomUUID();
            FakeBridge bridge = new FakeBridge(playerId);
            bridge.entrySnapshot = fullSnapshotWithMenuOverflow(menuType);
            SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());

            // Failed stashIfAbsent -> ZERO mutations!
            failWrite.set(true);
            assertFalse(manager.captureAndStashForEntry(bridge));
            assertTrue(bridge.operations.isEmpty(), "Abort must leave inventory/cursor/menu untouched for " + menuType);

            // Succeeding stashIfAbsent -> clears input slots BEFORE closeInventory(), then cursor & main/armor/offhand
            failWrite.set(false);
            assertTrue(manager.captureAndStashForEntry(bridge));
            assertEquals(List.of(
                    "clearTransientMenuInputSlotsBeforeClose",
                    "clearCursor",
                    "closeInventory",
                    "clearMainArmorOffhand"
            ), bridge.operations);
            assertEquals(SessionState.ENTERING_FALL, store.get(playerId).orElseThrow().state());
            assertTrue(store.get(playerId).orElseThrow().snapshot().overflow().size() >= 2);
        }

        // Pending RESTORING session rejects entry capture cleanly with ZERO mutations
        UUID restoringId = UUID.randomUUID();
        failWrite.set(false);
        store.stashIfAbsent(restoringId, snapshotWithTag("orig"), SessionState.ACTIVE);
        store.beginRestore(restoringId, OVERWORLD_SPAWN);
        FakeBridge restoringBridge = new FakeBridge(restoringId);
        restoringBridge.entrySnapshot = fullSnapshotWithMenuOverflow("ANVIL");
        SessionLifecycleManager manager = newManager(store, verifier, restoringBridge, new ArrayDeque<>());
        assertFalse(manager.captureAndStashForEntry(restoringBridge));
        assertTrue(restoringBridge.operations.isEmpty());
    }

    @Test
    void overflowPreSaveCrashAndPostDatPreDeleteCrashPreservePendingOverflowWithoutDupes() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-overflow-crash");
        Path playerdataDir = tempDir.resolve("playerdata-overflow-crash");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();

        byte[] existingOverflowItem = "existing-overflow".getBytes(StandardCharsets.UTF_8);
        byte[] newOverflowItem = "anvil-overflow".getBytes(StandardCharsets.UTF_8);
        byte[] existingEncoded = InventorySnapshot.encodeOverflowList(List.of(existingOverflowItem));
        byte[] expectedMerged = InventorySnapshot.encodeOverflowList(List.of(existingOverflowItem, newOverflowItem));

        byte[][] main = new byte[InventorySnapshot.MAIN_SIZE][];
        Arrays.fill(main, "filled".getBytes(StandardCharsets.UTF_8));
        InventorySnapshot snap = new InventorySnapshot(
                main,
                new byte[InventorySnapshot.ARMOR_SIZE][],
                "off".getBytes(StandardCharsets.UTF_8),
                List.of(newOverflowItem),
                5, 0.2f, 20.0, 20, 5.0f
        );
        store.stashIfAbsent(playerId, snap, SessionState.ACTIVE);

        FakeBridge bridge = new FakeBridge(playerId, playerdataDir);
        bridge.inBackrooms = true;
        bridge.inOverworld = false;
        bridge.pdcBytes.put(SessionLifecycleManager.PENDING_OVERFLOW_KEY, existingEncoded);
        bridge.rejectAllOverflowAdds = true; // inventory completely full!
        bridge.persistOnSaveData = false;    // (i) simulate crash BEFORE saveData() persists .dat

        SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());
        assertFalse(manager.escapeToOverworld(bridge, false));

        UUID sessionId = store.get(playerId).orElseThrow().sessionId();
        assertArrayEquals(expectedMerged, bridge.getPdcBytes(SessionLifecycleManager.PENDING_OVERFLOW_KEY));
        assertEquals(sessionId.toString(), bridge.getPdcString(SessionLifecycleManager.RESTORED_SESSION_ID_KEY));
        assertTrue(Files.isRegularFile(store.binPath(playerId)));
        assertTrue(manager.isQuarantined(playerId, false));

        // (ii) Simulate crash AFTER .dat durably committed restored_session_id + pending_overflow, BEFORE .bin delete
        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", sessionId.toString(),
                expectedMerged, List.of(), Map.of());
        bridge.addOverflowCallCount = 0;
        bridge.addOverflowCalls.clear();
        bridge.appliedMainArmorOffhand = false;
        bridge.messages.clear();
        bridge.persistOnSaveData = true;

        manager.handleJoin(bridge);
        assertFalse(Files.exists(store.binPath(playerId)));
        assertFalse(bridge.appliedMainArmorOffhand);
        // Restore did NOT re-apply session.snapshot().overflow(); only the post-restore
        // drainPendingOverflow ran on the full inventory using the already-merged PDC list.
        assertEquals(1, bridge.addOverflowCallCount);
        assertEquals(1, bridge.addOverflowCalls.size());
        assertEquals(2, bridge.addOverflowCalls.get(0).size());
        assertArrayEquals(existingOverflowItem, bridge.addOverflowCalls.get(0).get(0));
        assertArrayEquals(newOverflowItem, bridge.addOverflowCalls.get(0).get(1));
        assertArrayEquals(expectedMerged, bridge.getPdcBytes(SessionLifecycleManager.PENDING_OVERFLOW_KEY));
        assertTrue(bridge.messages.contains(SessionLifecycleManager.OVERFLOW_FULL_MESSAGE));
    }

    @Test
    void corruptExistingPendingOverflowAbortsRestoreWithoutStampingSavingOrDeletingSession() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-corrupt-overflow");
        Path playerdataDir = tempDir.resolve("playerdata-corrupt-overflow");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();

        byte[] corruptExisting = new byte[]{1, 2, 3};
        byte[] newOverflowItem = "new-overflow".getBytes(StandardCharsets.UTF_8);

        byte[][] main = new byte[InventorySnapshot.MAIN_SIZE][];
        Arrays.fill(main, "filled".getBytes(StandardCharsets.UTF_8));
        InventorySnapshot snap = new InventorySnapshot(
                main,
                new byte[InventorySnapshot.ARMOR_SIZE][],
                "off".getBytes(StandardCharsets.UTF_8),
                List.of(newOverflowItem),
                5, 0.2f, 20.0, 20, 5.0f
        );
        store.stashIfAbsent(playerId, snap, SessionState.ACTIVE);

        FakeBridge bridge = new FakeBridge(playerId, playerdataDir);
        bridge.inBackrooms = true;
        bridge.inOverworld = false;
        bridge.pdcBytes.put(SessionLifecycleManager.PENDING_OVERFLOW_KEY, corruptExisting);
        bridge.rejectAllOverflowAdds = true;

        SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());
        assertFalse(manager.escapeToOverworld(bridge, false));

        assertNull(bridge.getPdcString(SessionLifecycleManager.RESTORED_SESSION_ID_KEY),
                "Must NOT stamp RESTORED_SESSION_ID_KEY when pending_overflow merge fails");
        assertEquals(0, bridge.saveDataCalls,
                "Must NOT call saveData() when pending_overflow merge fails");
        assertArrayEquals(corruptExisting, bridge.getPdcBytes(SessionLifecycleManager.PENDING_OVERFLOW_KEY),
                "Must retain original corrupt pending_overflow bytes untouched");
        assertTrue(Files.isRegularFile(store.binPath(playerId)),
                "Must retain sessions/<uuid>.bin when pending_overflow merge fails");
        assertEquals(SessionState.RESTORING, store.get(playerId).orElseThrow().state());
        assertTrue(manager.isQuarantined(playerId, false),
                "Player must remain quarantined when pending_overflow merge fails");
    }

    @Test
    void pendingOverflowDrainHoldsQuarantineUntilDurableOnDisk() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-drain");
        Path playerdataDir = tempDir.resolve("playerdata-drain");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();

        byte[] item1 = "sword-overflow".getBytes(StandardCharsets.UTF_8);
        byte[] item2 = "pick-overflow".getBytes(StandardCharsets.UTF_8);
        byte[] initialBytes = InventorySnapshot.encodeOverflowList(List.of(item1, item2));
        byte[] remainingBytes = InventorySnapshot.encodeOverflowList(List.of(item2));

        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", null, initialBytes, List.of(), Map.of());

        FakeBridge bridge = new FakeBridge(playerId, playerdataDir);
        bridge.inBackrooms = false;
        bridge.inOverworld = true;
        bridge.pdcBytes.put(SessionLifecycleManager.PENDING_OVERFLOW_KEY, initialBytes);
        bridge.rejectAllOverflowAdds = true;

        SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());

        // Inventory still full -> ZERO drops, PDC preserved, message sent, NOT quarantined
        assertFalse(manager.drainPendingOverflow(bridge));
        assertArrayEquals(initialBytes, bridge.getPdcBytes(SessionLifecycleManager.PENDING_OVERFLOW_KEY));
        assertTrue(bridge.messages.contains(SessionLifecycleManager.OVERFLOW_FULL_MESSAGE));
        assertFalse(manager.isQuarantined(playerId, false));

        // Free 1 slot, but saveData() silently fails -> MUST STAY QUARANTINED!
        bridge.rejectAllOverflowAdds = false;
        bridge.maxOverflowItemsAccepted = 1;
        bridge.persistOnSaveData = false;
        assertFalse(manager.drainPendingOverflow(bridge));
        assertArrayEquals(remainingBytes, bridge.getPdcBytes(SessionLifecycleManager.PENDING_OVERFLOW_KEY));
        assertTrue(manager.isPendingOverflowDrainVerification(playerId));
        assertTrue(manager.isQuarantined(playerId, false));

        // WorldSaveEvent while .dat still old -> STILL quarantined!
        manager.handleWorldSave();
        assertTrue(manager.isQuarantined(playerId, false));

        // Quit MUST call saveData() FIRST before checking .dat!
        bridge.persistOnSaveData = true;
        bridge.saveDataCalls = 0;
        bridge.operations.clear();
        manager.handleQuit(bridge);
        assertEquals(1, bridge.saveDataCalls);
        assertFalse(manager.isPendingOverflowDrainVerification(playerId));
        assertFalse(manager.isQuarantined(playerId, false));

        // Now free another slot and drain completely -> key removed and verified!
        bridge.maxOverflowItemsAccepted = 10;
        assertTrue(manager.drainPendingOverflow(bridge));
        assertNull(bridge.getPdcBytes(SessionLifecycleManager.PENDING_OVERFLOW_KEY));
        assertFalse(manager.isQuarantined(playerId, false));
        assertTrue(verifier.isOverflowDrainDurableOnDisk(playerId, null));
    }

    // -------------------------------------------------------------------------
    // 6. /gimmmiemyinventoryback processes ALL targets (fixes early-return bug)
    // -------------------------------------------------------------------------

    @Test
    void gimmeMyInventoryBackProcessesAllMatchedTargetsAndEnforcesPermission() {
        assertEquals("gimmmiemyinventoryback", GimmeMyInventoryBackCommand.COMMAND_NAME);

        Player p1 = fakePlayer(UUID.randomUUID(), false);
        Player p2 = fakePlayer(UUID.randomUUID(), false);
        Player p3 = fakePlayer(UUID.randomUUID(), false);

        List<UUID> restored = new ArrayList<>();
        List<UUID> drained = new ArrayList<>();

        AtomicBoolean isAdmin = new AtomicBoolean(false);
        GimmeMyInventoryBackCommand cmd = new GimmeMyInventoryBackCommand(
                (sender, sel) -> List.of(p1, p2, p3),
                p -> p.getUniqueId().equals(p1.getUniqueId()) || p.getUniqueId().equals(p2.getUniqueId()),
                p -> {
                    restored.add(p.getUniqueId());
                    return p.getUniqueId().equals(p1.getUniqueId()); // p1 succeeds, p2 stays quarantined
                },
                p -> {
                    drained.add(p.getUniqueId());
                    return true;
                },
                s -> isAdmin.get()
        );

        List<String> messages = new ArrayList<>();
        CommandSender sender = fakeSender(messages);
        CommandSourceStack source = fakeSourceStack(sender);

        assertFalse(cmd.canUse(sender));
        cmd.execute(source, new String[]{"@a"});
        assertTrue(restored.isEmpty());
        assertTrue(drained.isEmpty());

        isAdmin.set(true);
        assertTrue(cmd.canUse(sender));
        cmd.execute(source, new String[]{"@a"});

        // Both p1 and p2 must be restored (no early return!); p1 drains after restore, p2 does NOT drain while pending, p3 drains directly
        assertEquals(List.of(p1.getUniqueId(), p2.getUniqueId()), restored);
        assertEquals(List.of(p1.getUniqueId(), p3.getUniqueId()), drained);
    }

    @Test
    void captureAndStashForEntryRejectsWhilePendingOverflowDrainVerificationActive() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-entry-pending-drain");
        Path playerdataDir = tempDir.resolve("playerdata-entry-pending-drain");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();

        byte[] item1 = "emerald".getBytes(StandardCharsets.UTF_8);
        byte[] initialBytes = InventorySnapshot.encodeOverflowList(List.of(item1));
        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", null, initialBytes, List.of(), Map.of());

        FakeBridge bridge = new FakeBridge(playerId, playerdataDir);
        bridge.inOverworld = true;
        bridge.pdcBytes.put(SessionLifecycleManager.PENDING_OVERFLOW_KEY, initialBytes);
        bridge.persistOnSaveData = false; // forces pendingOverflowDrainVerify!

        SessionLifecycleManager manager = newManager(store, verifier, bridge, new ArrayDeque<>());
        assertEquals(SessionLifecycleManager.OverflowDrainResult.PENDING_OR_QUARANTINED,
                manager.drainPendingOverflowWithResult(bridge));
        assertTrue(manager.isPendingOverflowDrainVerification(playerId));

        bridge.operations.clear();
        assertFalse(manager.captureAndStashForEntry(bridge));
        assertTrue(bridge.operations.isEmpty());
        assertTrue(store.get(playerId).isEmpty());
    }

    @Test
    void handleJoinReconcilesStalePendingOverflowDrainAgainstReloadedPdc() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-reconcile-drain");
        Path playerdataDir = tempDir.resolve("playerdata-reconcile-drain");
        Files.createDirectories(playerdataDir);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        PlayerDataDurabilityVerifier verifier = new PlayerDataDurabilityVerifier(playerdataDir, TEST_LOGGER);
        UUID playerId = UUID.randomUUID();

        byte[] item1 = "item-1".getBytes(StandardCharsets.UTF_8);
        byte[] item2 = "item-2".getBytes(StandardCharsets.UTF_8);
        byte[] initialBytes = InventorySnapshot.encodeOverflowList(List.of(item1, item2));
        writePlayerDat(playerdataDir, playerId, "minecraft:overworld", null, initialBytes, List.of(), Map.of());

        FakeBridge first = new FakeBridge(playerId, playerdataDir);
        first.inOverworld = true;
        first.pdcBytes.put(SessionLifecycleManager.PENDING_OVERFLOW_KEY, initialBytes);
        first.maxOverflowItemsAccepted = 1;
        first.persistOnSaveData = false; // in-memory drained item1, but .dat still has [item1, item2]

        SessionLifecycleManager manager = newManager(store, verifier, first, new ArrayDeque<>());
        assertFalse(manager.drainPendingOverflow(first));
        assertTrue(manager.isPendingOverflowDrainVerification(playerId));

        // Player rejoins with freshly reloaded playerdata (.dat still has [item1, item2]).
        FakeBridge rejoined = new FakeBridge(playerId, playerdataDir);
        rejoined.inOverworld = true;
        rejoined.pdcBytes.put(SessionLifecycleManager.PENDING_OVERFLOW_KEY, initialBytes);
        rejoined.maxOverflowItemsAccepted = 10;
        rejoined.persistOnSaveData = true;

        manager.handleJoin(rejoined);

        // Reconciled from reloaded PDC: drained both items, updated .dat, cleared quarantine!
        assertEquals(1, rejoined.addOverflowCallCount);
        assertEquals(2, rejoined.addOverflowCalls.get(0).size());
        assertNull(rejoined.getPdcBytes(SessionLifecycleManager.PENDING_OVERFLOW_KEY));
        assertFalse(manager.isPendingOverflowDrainVerification(playerId));
        assertTrue(verifier.isOverflowDrainDurableOnDisk(playerId, null));
    }

    @Test
    void unresolvedCorruptBackupPreventsStashOverwriteAndExposesFlag() throws IOException {
        Path sessionsDir = tempDir.resolve("sessions-unresolved");
        Files.createDirectories(sessionsDir);
        UUID corruptId = UUID.randomUUID();
        Path corruptFile = sessionsDir.resolve(corruptId + ".bin");
        byte[] corruptBytes = new byte[]{0x01, 0x02, 0x03, 0x04};
        Files.write(corruptFile, corruptBytes);

        SessionStore store = new SessionStore(sessionsDir, TEST_LOGGER);
        assertTrue(store.hasUnresolvedBackup(corruptId));
        assertTrue(store.get(corruptId).isEmpty());
        assertFalse(store.stashIfAbsent(corruptId, snapshotWithTag("overwrite"), SessionState.ENTERING_FALL));
        assertArrayEquals(corruptBytes, Files.readAllBytes(corruptFile));

        // Also guards against an unhydrated .bin file appearing on disk after startup.
        UUID lateId = UUID.randomUUID();
        assertFalse(store.hasUnresolvedBackup(lateId));
        Path lateFile = sessionsDir.resolve(lateId + ".bin");
        Files.write(lateFile, corruptBytes);
        assertFalse(store.stashIfAbsent(lateId, snapshotWithTag("late"), SessionState.ENTERING_FALL));
        assertTrue(store.hasUnresolvedBackup(lateId));
        assertArrayEquals(corruptBytes, Files.readAllBytes(lateFile));
    }

    @Test
    void gimmeMyInventoryBackInvokesOnRestoreSucceededOnlyOnSuccessAndReportsAccurateCounts() {
        Player pRestored = fakePlayer(UUID.randomUUID(), false);
        Player pFailed = fakePlayer(UUID.randomUUID(), false);
        Player pDrained = fakePlayer(UUID.randomUUID(), false);
        Player pNoWork = fakePlayer(UUID.randomUUID(), false);
        Player pPartial = fakePlayer(UUID.randomUUID(), false);

        List<UUID> postRestoreCallbacks = new ArrayList<>();
        GimmeMyInventoryBackCommand cmd = GimmeMyInventoryBackCommand.withDrainResult(
                (sender, sel) -> List.of(pRestored, pFailed, pDrained, pNoWork, pPartial),
                p -> p.getUniqueId().equals(pRestored.getUniqueId()) || p.getUniqueId().equals(pFailed.getUniqueId()),
                p -> p.getUniqueId().equals(pRestored.getUniqueId()),
                p -> {
                    if (p.getUniqueId().equals(pDrained.getUniqueId())) {
                        return SessionLifecycleManager.OverflowDrainResult.COMPLETED;
                    }
                    if (p.getUniqueId().equals(pNoWork.getUniqueId())) {
                        return SessionLifecycleManager.OverflowDrainResult.NO_WORK;
                    }
                    if (p.getUniqueId().equals(pPartial.getUniqueId())) {
                        return SessionLifecycleManager.OverflowDrainResult.PARTIAL_VERIFIED;
                    }
                    return SessionLifecycleManager.OverflowDrainResult.NO_WORK;
                },
                s -> true,
                p -> postRestoreCallbacks.add(p.getUniqueId())
        );

        List<String> messages = new ArrayList<>();
        cmd.execute(fakeSourceStack(fakeSender(messages)), new String[]{"@a"});

        assertEquals(List.of(pRestored.getUniqueId()), postRestoreCallbacks);
        assertEquals(1, messages.size());
        assertEquals(
                "Processed 5 player(s): 1 restored, 1 overflow drained, 1 no work, 2 pending/partial/quarantined.",
                messages.get(0)
        );
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static InventorySnapshot snapshotWithTag(String tag) {
        byte[][] main = new byte[InventorySnapshot.MAIN_SIZE][];
        main[0] = tag.getBytes(StandardCharsets.UTF_8);
        byte[][] armor = new byte[InventorySnapshot.ARMOR_SIZE][];
        armor[3] = ("helm-" + tag).getBytes(StandardCharsets.UTF_8);
        return new InventorySnapshot(main, armor, ("off-" + tag).getBytes(StandardCharsets.UTF_8),
                List.of(), 3, 0.5f, 19.0, 18, 4.0f);
    }

    private static InventorySnapshot fullSnapshotWithMenuOverflow(String typeName) {
        byte[][] main = new byte[InventorySnapshot.MAIN_SIZE][];
        for (int i = 0; i < InventorySnapshot.MAIN_SIZE; i++) {
            main[i] = ("slot-" + i).getBytes(StandardCharsets.UTF_8);
        }
        List<byte[]> overflow = new ArrayList<>();
        overflow.add("cursor".getBytes(StandardCharsets.UTF_8));
        for (int slot : InventorySnapshot.transientMenuInputSlots(typeName)) {
            overflow.add((typeName + "-" + slot).getBytes(StandardCharsets.UTF_8));
        }
        return new InventorySnapshot(main, new byte[InventorySnapshot.ARMOR_SIZE][],
                "offhand".getBytes(StandardCharsets.UTF_8), overflow, 1, 0.1f, 20.0, 20, 5.0f);
    }

    private static SessionLifecycleManager newManager(
            SessionStore store,
            PlayerDataDurabilityVerifier verifier,
            FakeBridge singlePlayer,
            Deque<Runnable> scheduled
    ) {
        return new SessionLifecycleManager(
                TEST_LOGGER,
                store,
                verifier,
                () -> false,
                p -> singlePlayer,
                scheduled::addLast,
                () -> OVERWORLD_SPAWN,
                () -> LEVEL0_SPAWN,
                () -> List.of(singlePlayer)
        );
    }

    private static final class FakeBridge implements SessionLifecycleManager.PlayerBridge {
        private final UUID id;
        private final Path playerdataDir;
        boolean online = true;
        boolean inBackrooms = false;
        boolean inOverworld = true;
        boolean allowTeleportToOverworld = true;
        boolean allowTeleportToBackrooms = true;
        boolean persistOnSaveData = true;
        boolean rejectAllOverflowAdds = false;
        int maxOverflowItemsAccepted = Integer.MAX_VALUE;
        boolean appliedMainArmorOffhand = false;
        int addOverflowCallCount = 0;
        final List<List<byte[]>> addOverflowCalls = new ArrayList<>();
        int saveDataCalls = 0;
        boolean kicked = false;
        String lastKickMessage;
        InventorySnapshot entrySnapshot = InventorySnapshot.empty();
        final List<String> operations = new ArrayList<>();
        final List<String> messages = new ArrayList<>();
        final Map<NamespacedKey, String> pdcStrings = new HashMap<>();
        final Map<NamespacedKey, byte[]> pdcBytes = new HashMap<>();

        FakeBridge(UUID id) {
            this(id, null);
        }

        FakeBridge(UUID id, Path playerdataDir) {
            this.id = id;
            this.playerdataDir = playerdataDir;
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
                if (!allowTeleportToOverworld) return false;
                inOverworld = true;
                inBackrooms = false;
                return true;
            }
            if (target.worldKey().startsWith("theback:")) {
                if (!allowTeleportToBackrooms) return false;
                inBackrooms = true;
                inOverworld = false;
                return true;
            }
            return false;
        }

        @Override
        public InventorySnapshot captureSnapshotReadOnly() {
            return entrySnapshot;
        }

        @Override
        public void clearTransientMenuInputSlotsBeforeClose() {
            operations.add("clearTransientMenuInputSlotsBeforeClose");
        }

        @Override
        public void clearCursor() {
            operations.add("clearCursor");
        }

        @Override
        public void closeInventory() {
            operations.add("closeInventory");
        }

        @Override
        public void clearMainArmorOffhand() {
            operations.add("clearMainArmorOffhand");
        }

        @Override
        public void applyMainArmorOffhand(InventorySnapshot snapshot) {
            appliedMainArmorOffhand = true;
        }

        @Override
        public List<byte[]> addOverflowItems(List<byte[]> items) {
            addOverflowCallCount++;
            addOverflowCalls.add(List.copyOf(items));
            if (rejectAllOverflowAdds) {
                return List.copyOf(items);
            }
            int accept = Math.min(maxOverflowItemsAccepted, items.size());
            return List.copyOf(items.subList(accept, items.size()));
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
            if (persistOnSaveData && playerdataDir != null) {
                try {
                    writePlayerDat(
                            playerdataDir,
                            id,
                            inOverworld ? "minecraft:overworld" : "theback:level0",
                            pdcStrings.get(SessionLifecycleManager.RESTORED_SESSION_ID_KEY),
                            pdcBytes.get(SessionLifecycleManager.PENDING_OVERFLOW_KEY),
                            List.of(),
                            Map.of()
                    );
                } catch (IOException ex) {
                    throw new RuntimeException(ex);
                }
            }
        }

        @Override
        public void sendMessage(String message) {
            messages.add(message);
        }

        @Override
        public void sendActionBar(String message) {
        }

        @Override
        public void kick(String message) {
            kicked = true;
            lastKickMessage = message;
            online = false;
        }
    }

    private static void writePlayerDat(
            Path playerdataDir,
            UUID playerId,
            String dimension,
            String restoredSessionId,
            byte[] pendingOverflow,
            List<String> inventoryItemIds,
            Map<String, String> equipmentItemIds
    ) throws IOException {
        Files.createDirectories(playerdataDir);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(new GZIPOutputStream(baos))) {
            // Root TAG_Compound ""
            dos.writeByte(10);
            dos.writeUTF("");

            // Dimension TAG_String
            writeStringTag(dos, "Dimension", dimension);

            // BukkitValues TAG_Compound
            if (restoredSessionId != null || pendingOverflow != null) {
                dos.writeByte(10);
                dos.writeUTF("BukkitValues");
                if (restoredSessionId != null) {
                    writeStringTag(dos, PlayerDataDurabilityVerifier.RESTORED_SESSION_ID_KEY, restoredSessionId);
                }
                if (pendingOverflow != null) {
                    dos.writeByte(7);
                    dos.writeUTF(PlayerDataDurabilityVerifier.PENDING_OVERFLOW_KEY);
                    dos.writeInt(pendingOverflow.length);
                    dos.write(pendingOverflow);
                }
                dos.writeByte(0);
            }

            // Inventory TAG_List of TAG_Compound
            dos.writeByte(9);
            dos.writeUTF("Inventory");
            dos.writeByte(10);
            dos.writeInt(inventoryItemIds.size());
            for (int i = 0; i < inventoryItemIds.size(); i++) {
                dos.writeByte(1);
                dos.writeUTF("Slot");
                dos.writeByte(i);
                writeStringTag(dos, "id", inventoryItemIds.get(i));
                dos.writeByte(3);
                dos.writeUTF("count");
                dos.writeInt(1);
                dos.writeByte(0);
            }

            // equipment TAG_Compound (MC 1.21.11 EQUIPMENT_TAG schema)
            if (!equipmentItemIds.isEmpty()) {
                dos.writeByte(10);
                dos.writeUTF("equipment");
                for (Map.Entry<String, String> entry : equipmentItemIds.entrySet()) {
                    dos.writeByte(10);
                    dos.writeUTF(entry.getKey());
                    writeStringTag(dos, "id", entry.getValue());
                    dos.writeByte(3);
                    dos.writeUTF("count");
                    dos.writeInt(1);
                    dos.writeByte(0);
                }
                dos.writeByte(0);
            }

            dos.writeByte(0); // end root compound
        }
        Files.write(playerdataDir.resolve(playerId + ".dat"), baos.toByteArray());
    }

    private static void writeStringTag(DataOutputStream dos, String name, String value) throws IOException {
        dos.writeByte(8);
        dos.writeUTF(name);
        dos.writeUTF(value);
    }

    private static Player fakePlayer(UUID id, boolean backroomsWorld) {
        World world = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getKey" -> backroomsWorld
                            ? BackroomsLevelId.LEVEL0.namespacedKey()
                            : BackroomsLevelId.OVERWORLD.namespacedKey();
                    case "getName" -> backroomsWorld ? "world_theback_level0" : "world";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                }
        );
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getWorld" -> world;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static InventoryView fakeInventoryView(Player player) {
        return (InventoryView) Proxy.newProxyInstance(
                InventoryView.class.getClassLoader(),
                new Class<?>[]{InventoryView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getPlayer" -> player;
                    case "convertSlot" -> args[0];
                    case "getType" -> null;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static CommandSender fakeSender(List<String> messages) {
        return (CommandSender) Proxy.newProxyInstance(
                CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class},
                (proxy, method, args) -> {
                    if ("sendMessage".equals(method.getName()) && args != null && args.length == 1) {
                        messages.add(String.valueOf(args[0]));
                        return null;
                    }
                    if ("equals".equals(method.getName())) return proxy == args[0];
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    return defaultValue(method.getReturnType());
                }
        );
    }

    private static CommandSourceStack fakeSourceStack(CommandSender sender) {
        return (CommandSourceStack) Proxy.newProxyInstance(
                CommandSourceStack.class.getClassLoader(),
                new Class<?>[]{CommandSourceStack.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getSender" -> sender;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> iface) {
        return (T) Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (p, method, args) -> switch (method.getName()) {
                    case "equals" -> p == args[0];
                    case "hashCode" -> System.identityHashCode(p);
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == char.class) return '\0';
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0.0f;
        if (returnType == double.class) return 0.0d;
        return null;
    }
}
