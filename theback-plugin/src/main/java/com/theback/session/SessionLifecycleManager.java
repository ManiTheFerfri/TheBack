package com.theback.session;

import com.theback.level.LevelManager;
import com.theback.session.PlayerSession.EscapeTarget;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.WorldSaveEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Coordinates the 2-phase verified-durability &amp; dupe-proof Backrooms session lifecycle,
 * read-only entry capture, restore quarantine, verified {@code theback:pending_overflow} draining,
 * and rejoin/quit crash recovery.
 */
public final class SessionLifecycleManager implements Listener {
    public static final NamespacedKey RESTORED_SESSION_ID_KEY =
            new NamespacedKey("theback", "restored_session_id");
    public static final NamespacedKey PENDING_OVERFLOW_KEY =
            new NamespacedKey("theback", "pending_overflow");
    public static final String OVERWORLD_KEY = PlayerDataDurabilityVerifier.OVERWORLD_DIMENSION;
    public static final String LEVEL0_KEY = PlayerDataDurabilityVerifier.LEVEL0_DIMENSION;
    public static final String QUARANTINE_ACTION_BAR = "Restoring your inventory\u2026";
    public static final String OVERFLOW_FULL_MESSAGE =
            "Your inventory is full. Free some inventory slots and close your inventory to recover your remaining items. (Server operators can also run /gimmmiemyinventoryback.)";
    public static final String SAFE_RECOVERY_KICK_MESSAGE =
            "Unable to safely synchronize your Backrooms session. Please reconnect.";
    public static final int MAX_ROLLBACK_RETRIES = 10;

    /**
     * Outcome of attempting to drain {@code theback:pending_overflow}.
     */
    public enum OverflowDrainResult {
        /** No pending overflow entries existed to drain. */
        NO_WORK,
        /** All pending overflow entries were drained and verified durable on disk. */
        COMPLETED,
        /** A subset of pending overflow entries was drained and verified durable; remainder stays queued. */
        PARTIAL_VERIFIED,
        /** Drain could not proceed or disk durability verification has not yet succeeded. */
        PENDING_OR_QUARANTINED
    }

    /**
     * Abstraction over player inventory/PDC/teleport/save operations so the full lifecycle protocol
     * can be exercised deterministically in pure JUnit tests without CraftBukkit.
     */
    public interface PlayerBridge {
        UUID uniqueId();

        boolean isOnline();

        boolean isInBackroomsWorld();

        boolean isInOverworld();

        EscapeTarget currentLocation();

        EscapeTarget resolveEscapeTarget(EscapeTarget fallbackOverworldSpawn);

        boolean teleport(EscapeTarget target);

        InventorySnapshot captureSnapshotReadOnly();

        void clearTransientMenuInputSlotsBeforeClose();

        void clearCursor();

        void closeInventory();

        void clearMainArmorOffhand();

        void applyMainArmorOffhand(InventorySnapshot snapshot);

        /**
         * Attempts to insert serialized stacks strictly into free inventory slots via {@code addItem}.
         *
         * @return unplaceable remainder serialized stacks (never dropped on the ground)
         */
        List<byte[]> addOverflowItems(List<byte[]> items);

        void applyVitals(InventorySnapshot snapshot);

        String getPdcString(NamespacedKey key);

        void setPdcString(NamespacedKey key, String value);

        byte[] getPdcBytes(NamespacedKey key);

        void setPdcBytes(NamespacedKey key, byte[] value);

        void removePdc(NamespacedKey key);

        void saveData();

        void sendMessage(String message);

        void sendActionBar(String message);

        void kick(String message);
    }

    private record PendingDrain(byte[] expectedPendingOverflowOrNull) {}

    private final Logger logger;
    private final SessionStore sessionStore;
    private final PlayerDataDurabilityVerifier verifier;
    private final BooleanSupplier stuckInTheBackroomsSupplier;
    private final Function<Player, PlayerBridge> bridgeFactory;
    private final Consumer<Runnable> nextTickScheduler;
    private final Supplier<EscapeTarget> defaultOverworldSpawnSupplier;
    private final Supplier<EscapeTarget> level0FallbackSpawnSupplier;
    private final Supplier<Iterable<? extends PlayerBridge>> onlinePlayersSupplier;

    private final Map<UUID, PendingDrain> pendingOverflowDrainVerify = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> rollbackRetryCounts = new ConcurrentHashMap<>();

    public SessionLifecycleManager(
            Plugin plugin,
            SessionStore sessionStore,
            PlayerDataDurabilityVerifier verifier,
            LevelManager levelManager
    ) {
        this(
                Objects.requireNonNull(plugin, "plugin").getLogger(),
                sessionStore,
                verifier,
                Objects.requireNonNull(levelManager, "levelManager")::isStuckInTheBackrooms,
                BukkitPlayerBridge::new,
                task -> Bukkit.getScheduler().runTask(plugin, task),
                SessionLifecycleManager::resolveMainOverworldSpawn,
                SessionLifecycleManager::defaultLevel0Spawn,
                () -> {
                    List<PlayerBridge> bridges = new ArrayList<>();
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        bridges.add(new BukkitPlayerBridge(p));
                    }
                    return bridges;
                }
        );
    }

    public SessionLifecycleManager(
            Logger logger,
            SessionStore sessionStore,
            PlayerDataDurabilityVerifier verifier,
            BooleanSupplier stuckInTheBackroomsSupplier,
            Function<Player, PlayerBridge> bridgeFactory,
            Consumer<Runnable> nextTickScheduler,
            Supplier<EscapeTarget> defaultOverworldSpawnSupplier,
            Supplier<EscapeTarget> level0FallbackSpawnSupplier,
            Supplier<Iterable<? extends PlayerBridge>> onlinePlayersSupplier
    ) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.stuckInTheBackroomsSupplier = Objects.requireNonNull(stuckInTheBackroomsSupplier, "stuckInTheBackroomsSupplier");
        this.bridgeFactory = Objects.requireNonNull(bridgeFactory, "bridgeFactory");
        this.nextTickScheduler = Objects.requireNonNull(nextTickScheduler, "nextTickScheduler");
        this.defaultOverworldSpawnSupplier = Objects.requireNonNull(defaultOverworldSpawnSupplier, "defaultOverworldSpawnSupplier");
        this.level0FallbackSpawnSupplier = Objects.requireNonNull(level0FallbackSpawnSupplier, "level0FallbackSpawnSupplier");
        this.onlinePlayersSupplier = Objects.requireNonNull(onlinePlayersSupplier, "onlinePlayersSupplier");
    }

    /**
     * Exact restore-quarantine predicate:
     * {@code (state == RESTORING || (state == ACTIVE && !inBackroomsWorld)) [session present] || pendingOverflowDrainVerify}.
     *
     * <p>Normal {@code ACTIVE} players inside a Backrooms world also retain {@code .bin} and are
     * NEVER quarantined. In-memory PDC {@code theback:restored_session_id} is intentionally ignored.
     */
    public boolean isQuarantined(UUID playerId, boolean inBackroomsWorld) {
        if (playerId == null) {
            return false;
        }
        if (pendingOverflowDrainVerify.containsKey(playerId)) {
            return true;
        }
        Optional<PlayerSession> opt = sessionStore.get(playerId);
        if (opt.isEmpty()) {
            return false;
        }
        SessionState state = opt.get().state();
        return state == SessionState.RESTORING
                || (state == SessionState.ACTIVE && !inBackroomsWorld);
    }

    /**
     * Exposed for {@code CutsceneManager} (Task 3.3) to hold the cutscene lock, black-screen overlay,
     * and pickup/interaction quarantine until cleared Backrooms state is verified on disk.
     */
    public boolean isEnteringFall(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        return sessionStore.get(playerId)
                .map(s -> s.state() == SessionState.ENTERING_FALL)
                .orElse(false);
    }

    public boolean isPendingOverflowDrainVerification(UUID playerId) {
        return playerId != null && pendingOverflowDrainVerify.containsKey(playerId);
    }

    public boolean hasSession(UUID playerId) {
        return sessionStore.get(playerId).isPresent();
    }

    public static boolean isInOverworld(World world) {
        return world != null && world.getKey() != null && OVERWORLD_KEY.equals(world.getKey().asString());
    }

    /**
     * Shared entry capture helper for suffocation tick {@code 40} and {@code /casttothebackrooms} tick {@code 206}.
     *
     * <ol>
     *   <li>Captures {@link InventorySnapshot} strictly read-only (main, armor, offhand, cursor, and
     *       {@link InventorySnapshot#transientMenuInputSlots(InventoryType)}).</li>
     *   <li>Calls {@link SessionStore#stashIfAbsent(UUID, InventorySnapshot, SessionState)} with
     *       {@link SessionState#ENTERING_FALL}. Aborts with ZERO mutations if it returns {@code false}.</li>
     *   <li>Only on success: clears transient menu input slots <em>before</em> {@code closeInventory()},
     *       clears cursor, closes inventory, and clears main/armor/offhand.</li>
     * </ol>
     */
    public boolean captureAndStashForEntry(Player player) {
        return captureAndStashForEntry(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public boolean captureAndStashForEntry(PlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID playerId = bridge.uniqueId();
        if (pendingOverflowDrainVerify.containsKey(playerId)) {
            logger.warning("Rejecting Backrooms entry capture for " + playerId
                    + ": pending_overflow drain verification is still active.");
            return false;
        }
        InventorySnapshot snapshot = bridge.captureSnapshotReadOnly();
        if (!sessionStore.stashIfAbsent(playerId, snapshot, SessionState.ENTERING_FALL)) {
            return false;
        }
        bridge.clearTransientMenuInputSlotsBeforeClose();
        bridge.clearCursor();
        bridge.closeInventory();
        bridge.clearMainArmorOffhand();
        return true;
    }

    /**
     * Player escape entry point (e.g. {@code InfGrass -> Overworld} or {@code /spb leave}).
     */
    public boolean escapeToOverworld(Player player, boolean stuckInTheBackrooms) {
        return escapeToOverworld(bridgeFactory.apply(Objects.requireNonNull(player, "player")), stuckInTheBackrooms);
    }

    public boolean escapeToOverworld(PlayerBridge bridge, boolean stuckInTheBackrooms) {
        Objects.requireNonNull(bridge, "bridge");
        if (stuckInTheBackrooms) {
            return false;
        }
        return runEscapeOrAdminRestore(bridge);
    }

    /**
     * Admin restore entry point for {@code /gimmmiemyinventoryback}. Bypasses {@code stuck_in_the_backrooms}
     * while enforcing the full 2-phase verified-durability protocol and {@code minecraft:overworld} check.
     */
    public boolean restoreForAdmin(Player player) {
        return restoreForAdmin(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public boolean restoreForAdmin(PlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        Optional<PlayerSession> opt = sessionStore.get(bridge.uniqueId());
        if (opt.isEmpty()) {
            return false;
        }
        if (opt.get().state() == SessionState.RESTORING) {
            return recoverRestoringSession(bridge, opt.get());
        }
        return runEscapeOrAdminRestore(bridge);
    }

    private boolean runEscapeOrAdminRestore(PlayerBridge bridge) {
        UUID playerId = bridge.uniqueId();
        Optional<PlayerSession> opt = sessionStore.get(playerId);
        if (opt.isEmpty()) {
            return false;
        }
        if (opt.get().state() == SessionState.RESTORING) {
            return recoverRestoringSession(bridge, opt.get());
        }

        EscapeTarget preEscapeBackroomsLoc = bridge.isInBackroomsWorld() ? bridge.currentLocation() : null;
        EscapeTarget overworldDest = bridge.resolveEscapeTarget(defaultOverworldSpawnSupplier.get());
        if (overworldDest == null || !OVERWORLD_KEY.equals(overworldDest.worldKey())) {
            overworldDest = defaultOverworldSpawnSupplier.get();
        }
        if (overworldDest == null || !OVERWORLD_KEY.equals(overworldDest.worldKey())) {
            logger.severe("Cannot escape " + playerId + ": main Overworld destination is unavailable.");
            return false;
        }

        if (!bridge.isInOverworld()) {
            if (!bridge.teleport(overworldDest) || !bridge.isInOverworld()) {
                logger.warning("Escape teleport to minecraft:overworld failed for " + playerId + "; aborting restore.");
                return false;
            }
        }

        Optional<PlayerSession> begun = sessionStore.beginRestore(playerId, overworldDest);
        if (begun.isEmpty()) {
            logger.severe("beginRestore failed for " + playerId + " after teleport to Overworld; attempting rollback.");
            handleBeginRestoreFailure(bridge, preEscapeBackroomsLoc, overworldDest);
            return false;
        }

        rollbackRetryCounts.remove(playerId);
        return applyAndVerifyRestore(bridge, begun.get());
    }

    private void handleBeginRestoreFailure(
            PlayerBridge bridge,
            EscapeTarget preEscapeBackroomsLoc,
            EscapeTarget overworldDest
    ) {
        UUID playerId = bridge.uniqueId();
        if (preEscapeBackroomsLoc != null) {
            boolean rolledBack = bridge.teleport(preEscapeBackroomsLoc) && bridge.isInBackroomsWorld();
            if (rolledBack) {
                rollbackRetryCounts.remove(playerId);
                return;
            }
        }

        // Player is outside Backrooms with ACTIVE session -> quarantine predicate holds immediately.
        int attempt = rollbackRetryCounts.merge(playerId, 1, Integer::sum);
        if (attempt >= MAX_ROLLBACK_RETRIES) {
            rollbackRetryCounts.remove(playerId);
            logger.severe("Repeated rollback failures for " + playerId + "; kicking for safe rejoin recovery.");
            bridge.kick(SAFE_RECOVERY_KICK_MESSAGE);
            return;
        }

        nextTickScheduler.accept(() -> retryRollbackOrBeginRestore(bridge, preEscapeBackroomsLoc, overworldDest));
    }

    private void retryRollbackOrBeginRestore(
            PlayerBridge bridge,
            EscapeTarget preEscapeBackroomsLoc,
            EscapeTarget overworldDest
    ) {
        if (!bridge.isOnline()) {
            return;
        }
        UUID playerId = bridge.uniqueId();
        Optional<PlayerSession> opt = sessionStore.get(playerId);
        if (opt.isEmpty()) {
            rollbackRetryCounts.remove(playerId);
            return;
        }
        if (opt.get().state() == SessionState.RESTORING) {
            rollbackRetryCounts.remove(playerId);
            recoverRestoringSession(bridge, opt.get());
            return;
        }
        if (opt.get().state() == SessionState.ACTIVE && bridge.isInBackroomsWorld()) {
            rollbackRetryCounts.remove(playerId);
            return;
        }

        Optional<PlayerSession> begun = sessionStore.beginRestore(playerId, overworldDest);
        if (begun.isPresent()) {
            rollbackRetryCounts.remove(playerId);
            if (!bridge.isInOverworld()) {
                recoverRestoringSession(bridge, begun.get());
            } else {
                applyAndVerifyRestore(bridge, begun.get());
            }
            return;
        }

        handleBeginRestoreFailure(bridge, preEscapeBackroomsLoc, overworldDest);
    }

    private boolean recoverRestoringSession(PlayerBridge bridge, PlayerSession session) {
        UUID playerId = bridge.uniqueId();
        if (!bridge.isInOverworld()) {
            EscapeTarget dest = session.escapeTarget() != null && OVERWORLD_KEY.equals(session.escapeTarget().worldKey())
                    ? session.escapeTarget()
                    : defaultOverworldSpawnSupplier.get();
            if (dest == null || !OVERWORLD_KEY.equals(dest.worldKey()) || !bridge.teleport(dest) || !bridge.isInOverworld()) {
                logger.warning("Aborting RESTORING recovery for " + playerId
                        + ": player is not in minecraft:overworld; retaining session backup.");
                return false;
            }
        }
        return applyAndVerifyRestore(bridge, session);
    }

    private boolean applyAndVerifyRestore(PlayerBridge bridge, PlayerSession session) {
        UUID playerId = bridge.uniqueId();
        UUID sessionId = session.sessionId();
        String expectedStamp = sessionId.toString();

        // Only hand items back if the in-memory PDC stamp does not already match this sessionId.
        // If a crash happened after .dat persisted the stamp but before .bin delete, we skip re-giving items
        // and go straight to durability verification + stale .bin deletion (ZERO item duplication!).
        if (!expectedStamp.equals(bridge.getPdcString(RESTORED_SESSION_ID_KEY))) {
            InventorySnapshot snap = session.snapshot();
            bridge.clearTransientMenuInputSlotsBeforeClose();
            bridge.clearCursor();
            bridge.closeInventory();
            bridge.applyMainArmorOffhand(snap);

            List<byte[]> overflow = snap.overflow();
            if (!overflow.isEmpty()) {
                List<byte[]> unplaceable = bridge.addOverflowItems(overflow);
                if (!unplaceable.isEmpty() && !mergeAndStorePendingOverflow(bridge, unplaceable)) {
                    return false;
                }
            }

            bridge.applyVitals(snap);
            bridge.setPdcString(RESTORED_SESSION_ID_KEY, expectedStamp);
            bridge.saveData();
        }

        boolean completed = sessionStore.completeRestoreIfDurable(playerId, sessionId, verifier);
        if (!completed) {
            logger.severe("Restore durability check or backup deletion failed for " + playerId
                    + " (sessionId=" + sessionId + "); retaining .bin and quarantine.");
            return false;
        }
        return true;
    }

    private boolean mergeAndStorePendingOverflow(PlayerBridge bridge, List<byte[]> unplaceable) {
        List<byte[]> merged = new ArrayList<>();
        byte[] existing = bridge.getPdcBytes(PENDING_OVERFLOW_KEY);
        if (existing != null) {
            try {
                merged.addAll(InventorySnapshot.decodeOverflowList(existing));
            } catch (IOException ex) {
                logger.log(Level.SEVERE, "Existing theback:pending_overflow PDC for " + bridge.uniqueId()
                        + " could not be decoded; refusing to overwrite existing bytes.", ex);
                return false;
            }
        }
        merged.addAll(unplaceable);
        try {
            bridge.setPdcBytes(PENDING_OVERFLOW_KEY, InventorySnapshot.encodeOverflowList(merged));
            return true;
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Failed to encode theback:pending_overflow for " + bridge.uniqueId(), ex);
            return false;
        }
    }

    /**
     * Drains {@code theback:pending_overflow} strictly into free inventory slots in {@code minecraft:overworld}.
     * NEVER drops items on the ground.
     *
     * <p>When {@code >= 1} item (or partial stack) moves into the player's inventory, enters
     * {@code pendingOverflowDrainVerify} quarantine BEFORE releasing the items and holds it until
     * {@link PlayerDataDurabilityVerifier#isOverflowDrainDurableOnDisk(UUID, byte[])} confirms the
     * updated PDC state on disk.
     */
    public boolean drainPendingOverflow(Player player) {
        return drainPendingOverflow(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public boolean drainPendingOverflow(PlayerBridge bridge) {
        OverflowDrainResult result = drainPendingOverflowWithResult(bridge);
        return result == OverflowDrainResult.COMPLETED
                || result == OverflowDrainResult.NO_WORK
                || result == OverflowDrainResult.PARTIAL_VERIFIED;
    }

    public OverflowDrainResult drainPendingOverflowWithResult(Player player) {
        return drainPendingOverflowWithResult(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public OverflowDrainResult drainPendingOverflowWithResult(PlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID playerId = bridge.uniqueId();

        if (!bridge.isInOverworld()) {
            return OverflowDrainResult.PENDING_OR_QUARANTINED;
        }
        // Never drain while a .bin backup exists, an unresolved backup exists, or a restore is still pending.
        if (sessionStore.get(playerId).isPresent() || sessionStore.hasUnresolvedBackup(playerId)) {
            return OverflowDrainResult.PENDING_OR_QUARANTINED;
        }

        // If already awaiting on-disk verification of a previous drain, re-verify first.
        PendingDrain pending = pendingOverflowDrainVerify.get(playerId);
        if (pending != null) {
            if (!verifyPendingDrain(bridge, pending, false)) {
                return OverflowDrainResult.PENDING_OR_QUARANTINED;
            }
            return pending.expectedPendingOverflowOrNull() == null
                    ? OverflowDrainResult.COMPLETED
                    : OverflowDrainResult.PARTIAL_VERIFIED;
        }

        byte[] rawPending = bridge.getPdcBytes(PENDING_OVERFLOW_KEY);
        if (rawPending == null) {
            return OverflowDrainResult.NO_WORK;
        }

        List<byte[]> items;
        try {
            items = InventorySnapshot.decodeOverflowList(rawPending);
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Failed to decode theback:pending_overflow for " + playerId, ex);
            return OverflowDrainResult.PENDING_OR_QUARANTINED;
        }

        if (items.isEmpty()) {
            PendingDrain drain = new PendingDrain(null);
            pendingOverflowDrainVerify.put(playerId, drain);
            bridge.removePdc(PENDING_OVERFLOW_KEY);
            bridge.saveData();
            return verifyPendingDrain(bridge, drain, false)
                    ? OverflowDrainResult.COMPLETED
                    : OverflowDrainResult.PENDING_OR_QUARANTINED;
        }

        List<byte[]> remainder = bridge.addOverflowItems(items);
        if (byteListsEqual(items, remainder)) {
            bridge.sendMessage(OVERFLOW_FULL_MESSAGE);
            return OverflowDrainResult.PENDING_OR_QUARANTINED;
        }

        byte[] expectedBytes = null;
        if (!remainder.isEmpty()) {
            try {
                expectedBytes = InventorySnapshot.encodeOverflowList(remainder);
            } catch (IOException ex) {
                logger.log(Level.SEVERE, "Failed to encode updated theback:pending_overflow for " + playerId, ex);
                return OverflowDrainResult.PENDING_OR_QUARANTINED;
            }
        }

        // Enter quarantine BEFORE releasing items / returning.
        PendingDrain drain = new PendingDrain(expectedBytes);
        pendingOverflowDrainVerify.put(playerId, drain);

        if (expectedBytes == null) {
            bridge.removePdc(PENDING_OVERFLOW_KEY);
        } else {
            bridge.setPdcBytes(PENDING_OVERFLOW_KEY, expectedBytes);
        }
        bridge.saveData();

        boolean verified = verifyPendingDrain(bridge, drain, false);
        if (!verified) {
            return OverflowDrainResult.PENDING_OR_QUARANTINED;
        }
        if (expectedBytes != null) {
            bridge.sendMessage(OVERFLOW_FULL_MESSAGE);
            return OverflowDrainResult.PARTIAL_VERIFIED;
        }
        return OverflowDrainResult.COMPLETED;
    }

    private boolean verifyPendingDrain(PlayerBridge bridge, PendingDrain drain, boolean saveFirst) {
        UUID playerId = bridge.uniqueId();
        if (saveFirst) {
            bridge.saveData();
        }
        if (verifier.isOverflowDrainDurableOnDisk(playerId, drain.expectedPendingOverflowOrNull())) {
            pendingOverflowDrainVerify.remove(playerId);
            return true;
        }
        logger.warning("theback:pending_overflow drain not yet durable on disk for " + playerId
                + "; keeping player quarantined.");
        return false;
    }

    private static boolean byteListsEqual(List<byte[]> a, List<byte[]> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!Arrays.equals(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    public void handleJoin(Player player) {
        handleJoin(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public void handleJoin(PlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID playerId = bridge.uniqueId();
        Optional<PlayerSession> opt = sessionStore.get(playerId);
        if (opt.isPresent()) {
            PlayerSession session = opt.get();
            switch (session.state()) {
                case RESTORING -> {
                    if (recoverRestoringSession(bridge, session)) {
                        drainPendingOverflow(bridge);
                    }
                }
                case ACTIVE -> {
                    if (!bridge.isInBackroomsWorld()) {
                        logger.warning("Player " + playerId
                                + " joined outside Backrooms with ACTIVE session; quarantining and recovering.");
                        EscapeTarget fallbackBackrooms = level0FallbackSpawnSupplier.get();
                        EscapeTarget overworldDest = bridge.resolveEscapeTarget(defaultOverworldSpawnSupplier.get());
                        handleBeginRestoreFailure(bridge, fallbackBackrooms, overworldDest);
                    }
                }
                case ENTERING_FALL -> {
                    // Handled by CutsceneManager's ENTERING_FALL recovery (places at Level 0,
                    // locks screen, clears cursor+inv, verifies isClearedBackroomsStateDurable).
                }
                case ESCAPED -> {
                    // Nothing to recover.
                }
            }
            return;
        }

        PendingDrain pendingDrain = pendingOverflowDrainVerify.get(playerId);
        if (pendingDrain != null) {
            byte[] loadedPendingBytes = bridge.getPdcBytes(PENDING_OVERFLOW_KEY);
            if (!Arrays.equals(loadedPendingBytes, pendingDrain.expectedPendingOverflowOrNull())) {
                logger.warning("Reconciling stale pending_overflow drain verification for " + playerId
                        + " against newly loaded playerdata PDC.");
                pendingOverflowDrainVerify.remove(playerId, pendingDrain);
            }
        }

        // No .bin session -> auto-drain pending overflow if in minecraft:overworld.
        if (bridge.isInOverworld()) {
            drainPendingOverflow(bridge);
        }
    }

    public void handleQuit(Player player) {
        handleQuit(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    /**
     * Paper fires {@code PlayerQuitEvent} BEFORE {@code PlayerList.save()} writes {@code <uuid>.dat},
     * so we MUST call {@code player.saveData()} FIRST before verifying on-disk durability.
     */
    public void handleQuit(PlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID playerId = bridge.uniqueId();
        rollbackRetryCounts.remove(playerId);

        PendingDrain pendingDrain = pendingOverflowDrainVerify.get(playerId);
        if (pendingDrain != null) {
            verifyPendingDrain(bridge, pendingDrain, true);
        }

        Optional<PlayerSession> opt = sessionStore.get(playerId);
        if (opt.isEmpty()) {
            return;
        }
        PlayerSession session = opt.get();
        if (session.state() == SessionState.RESTORING) {
            bridge.saveData();
            sessionStore.completeRestoreIfDurable(playerId, session.sessionId(), verifier);
        }
        // ACTIVE sessions inside Backrooms MUST remain untouched on quit.
    }

    public void handleWorldSave() {
        for (PlayerBridge bridge : onlinePlayersSupplier.get()) {
            UUID playerId = bridge.uniqueId();
            PendingDrain pendingDrain = pendingOverflowDrainVerify.get(playerId);
            if (pendingDrain != null) {
                verifyPendingDrain(bridge, pendingDrain, false);
            }
            Optional<PlayerSession> opt = sessionStore.get(playerId);
            if (opt.isPresent() && opt.get().state() == SessionState.RESTORING) {
                sessionStore.completeRestoreIfDurable(playerId, opt.get().sessionId(), verifier);
            }
        }
    }

    public void handleInventoryClose(Player player) {
        handleInventoryClose(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public void handleInventoryClose(PlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        if (bridge.isInOverworld() && sessionStore.get(bridge.uniqueId()).isEmpty()) {
            drainPendingOverflow(bridge);
        }
    }

    // ---------- Event Listeners ----------

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        handleJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        handleQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldSave(WorldSaveEvent event) {
        if (isInOverworld(event.getWorld())) {
            handleWorldSave();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            handleInventoryClose(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onEntityPickupItem(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (isQuarantined(player)) {
            event.setCancelled(true);
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        Player player = event.getPlayer();
        if (isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerItemConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerSwapHandItems(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (isQuarantined(player)) {
            event.setCancelled(true);
            notifyQuarantined(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (isQuarantined(player)) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setKeepLevel(true);
            event.setDroppedExp(0);
            notifyQuarantined(player);
        }
    }

    private boolean isQuarantined(Player player) {
        return isQuarantined(player.getUniqueId(), LevelManager.isBackroomsWorld(player.getWorld()));
    }

    private void notifyQuarantined(Player player) {
        player.sendActionBar(Component.text(QUARANTINE_ACTION_BAR));
    }

    private static EscapeTarget resolveMainOverworldSpawn() {
        List<World> worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) {
            return null;
        }
        World main = worlds.get(0);
        if (main == null) {
            return null;
        }
        Location spawn = main.getSpawnLocation().toCenterLocation();
        return toEscapeTarget(spawn);
    }

    private static EscapeTarget defaultLevel0Spawn() {
        return new EscapeTarget(LEVEL0_KEY, 1.5, 22.0, 1.5, 0.0f, 0.0f);
    }

    private static EscapeTarget toEscapeTarget(Location loc) {
        if (loc == null || loc.getWorld() == null || loc.getWorld().getKey() == null) {
            return null;
        }
        return new EscapeTarget(
                loc.getWorld().getKey().asString(),
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                loc.getYaw(),
                loc.getPitch()
        );
    }

    private static World resolveWorld(EscapeTarget target) {
        if (target == null || target.worldKey() == null) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(target.worldKey());
        if (key != null) {
            World world = Bukkit.getWorld(key);
            if (world != null) {
                return world;
            }
        }
        if (OVERWORLD_KEY.equals(target.worldKey()) && !Bukkit.getWorlds().isEmpty()) {
            return Bukkit.getWorlds().get(0);
        }
        return null;
    }

    private static final class BukkitPlayerBridge implements PlayerBridge {
        private final Player player;

        private BukkitPlayerBridge(Player player) {
            this.player = player;
        }

        @Override
        public UUID uniqueId() {
            return player.getUniqueId();
        }

        @Override
        public boolean isOnline() {
            return player.isOnline();
        }

        @Override
        public boolean isInBackroomsWorld() {
            return LevelManager.isBackroomsWorld(player.getWorld());
        }

        @Override
        public boolean isInOverworld() {
            return SessionLifecycleManager.isInOverworld(player.getWorld());
        }

        @Override
        public EscapeTarget currentLocation() {
            return toEscapeTarget(player.getLocation());
        }

        @Override
        public EscapeTarget resolveEscapeTarget(EscapeTarget fallbackOverworldSpawn) {
            Location respawn = player.getRespawnLocation();
            if (respawn != null && SessionLifecycleManager.isInOverworld(respawn.getWorld())) {
                return toEscapeTarget(respawn);
            }
            return fallbackOverworldSpawn;
        }

        @Override
        public boolean teleport(EscapeTarget target) {
            World world = resolveWorld(target);
            if (world == null) {
                return false;
            }
            Location loc = new Location(world, target.x(), target.y(), target.z(), target.yaw(), target.pitch());
            return player.teleport(loc);
        }

        @Override
        public InventorySnapshot captureSnapshotReadOnly() {
            return InventorySnapshot.captureFromPlayer(player);
        }

        @Override
        public void clearTransientMenuInputSlotsBeforeClose() {
            InventoryView openView = player.getOpenInventory();
            if (openView == null) {
                return;
            }
            Inventory top = openView.getTopInventory();
            if (top == null) {
                return;
            }
            for (int slot : InventorySnapshot.transientMenuInputSlots(top.getType())) {
                if (slot >= 0 && slot < top.getSize()) {
                    top.setItem(slot, null);
                }
            }
        }

        @Override
        public void clearCursor() {
            player.setItemOnCursor(ItemStack.empty());
        }

        @Override
        public void closeInventory() {
            player.closeInventory();
        }

        @Override
        public void clearMainArmorOffhand() {
            PlayerInventory inv = player.getInventory();
            inv.setStorageContents(new ItemStack[InventorySnapshot.MAIN_SIZE]);
            inv.setArmorContents(new ItemStack[InventorySnapshot.ARMOR_SIZE]);
            inv.setItemInOffHand(null);
        }

        @Override
        public void applyMainArmorOffhand(InventorySnapshot snapshot) {
            PlayerInventory inv = player.getInventory();
            byte[][] mainBytes = snapshot.main();
            ItemStack[] main = new ItemStack[InventorySnapshot.MAIN_SIZE];
            for (int i = 0; i < InventorySnapshot.MAIN_SIZE; i++) {
                main[i] = mainBytes[i] == null ? null : ItemStack.deserializeBytes(mainBytes[i]);
            }
            inv.setStorageContents(main);

            byte[][] armorBytes = snapshot.armor();
            ItemStack[] armor = new ItemStack[InventorySnapshot.ARMOR_SIZE];
            for (int i = 0; i < InventorySnapshot.ARMOR_SIZE; i++) {
                armor[i] = armorBytes[i] == null ? null : ItemStack.deserializeBytes(armorBytes[i]);
            }
            inv.setArmorContents(armor);

            byte[] offhandBytes = snapshot.offhand();
            inv.setItemInOffHand(offhandBytes == null ? null : ItemStack.deserializeBytes(offhandBytes));
        }

        @Override
        public List<byte[]> addOverflowItems(List<byte[]> items) {
            if (items.isEmpty()) {
                return List.of();
            }
            ItemStack[] stacks = new ItemStack[items.size()];
            for (int i = 0; i < items.size(); i++) {
                stacks[i] = ItemStack.deserializeBytes(items.get(i));
            }
            HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(stacks);
            if (leftover.isEmpty()) {
                return List.of();
            }
            List<byte[]> out = new ArrayList<>(leftover.size());
            for (int i = 0; i < stacks.length; i++) {
                ItemStack rem = leftover.get(i);
                if (rem != null && !rem.isEmpty()) {
                    out.add(rem.serializeAsBytes());
                }
            }
            return out;
        }

        @Override
        public void applyVitals(InventorySnapshot snapshot) {
            player.setLevel(Math.max(0, snapshot.level()));
            player.setExp(Math.clamp(snapshot.exp(), 0.0f, 1.0f));
            AttributeInstance maxHealthAttr = player.getAttribute(Attribute.MAX_HEALTH);
            double maxHealth = maxHealthAttr != null ? maxHealthAttr.getValue() : 20.0;
            double targetHealth = snapshot.health() <= 0.0
                    ? maxHealth
                    : Math.clamp(snapshot.health(), 0.0, maxHealth);
            player.setHealth(targetHealth);
            player.setFoodLevel(Math.clamp(snapshot.foodLevel(), 0, 20));
            player.setSaturation(Math.max(0.0f, snapshot.saturation()));
        }

        @Override
        public String getPdcString(NamespacedKey key) {
            PersistentDataContainer pdc = player.getPersistentDataContainer();
            return pdc.get(key, PersistentDataType.STRING);
        }

        @Override
        public void setPdcString(NamespacedKey key, String value) {
            player.getPersistentDataContainer().set(key, PersistentDataType.STRING, value);
        }

        @Override
        public byte[] getPdcBytes(NamespacedKey key) {
            return player.getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY);
        }

        @Override
        public void setPdcBytes(NamespacedKey key, byte[] value) {
            player.getPersistentDataContainer().set(key, PersistentDataType.BYTE_ARRAY, value);
        }

        @Override
        public void removePdc(NamespacedKey key) {
            player.getPersistentDataContainer().remove(key);
        }

        @Override
        public void saveData() {
            player.saveData();
        }

        @Override
        public void sendMessage(String message) {
            player.sendMessage(message);
        }

        @Override
        public void sendActionBar(String message) {
            player.sendActionBar(Component.text(message));
        }

        @Override
        public void kick(String message) {
            player.kick(Component.text(message));
        }
    }
}
