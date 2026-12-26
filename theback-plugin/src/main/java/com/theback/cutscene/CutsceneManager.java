package com.theback.cutscene;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import com.theback.compat.svc.SvcBridge;
import com.theback.flashlight.FlashlightManager;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.session.PlayerDataDurabilityVerifier;
import com.theback.session.PlayerSession;
import com.theback.session.SessionLifecycleManager;
import com.theback.session.SessionState;
import com.theback.session.SessionStore;
import com.theback.shader.PlayerShaderState;
import com.theback.shader.WorldDayShaderChannel;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.util.Ticks;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.WorldSaveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Server-tick driven Overworld suffocation detector, 4-phase Level 0 Fall Cutscene controller,
 * {@code ENTERING_FALL} durability gate / rejoin recovery, and {@code /casttothebackrooms}
 * scheduler (zero {@code ScheduledExecutorService} / raw threads).
 */
public final class CutsceneManager implements Listener {
    public static final Key GLITCH_SOUND_KEY = Key.key("theback", "glitch");
    public static final Key FALLING_SOUND_KEY = Key.key("theback", "falling");
    public static final Key NO_ESCAPE_SOUND_KEY = Key.key("theback", "noescape");
    public static final Key OVERLAY_FONT_KEY = Key.key("theback", "overlays");

    public static final int SUFFOCATION_TRIGGER_TICKS = 40;
    public static final int CAST_NOCLIP_DELAY_TICKS = 200;
    public static final int CAST_ENTRY_DELAY_TICKS = 206;

    public static final int TICK_FALL_START = 58;
    public static final int TICK_FALL_BLACKSCREEN_CLEAR = 60;
    public static final int TICK_FALL_END = 197;
    public static final int TICK_PHASE3_BLACKSCREEN = 198;
    public static final int TICK_PHASE3_TITLE = 248;
    public static final int TICK_PHASE4_RESET = 348;
    public static final int TICK_CUTSCENE_END = 388;

    public static final double LEVEL0_SPAWN_X = 1.5;
    public static final double LEVEL0_SPAWN_Y = 22.0;
    public static final double LEVEL0_SPAWN_Z = 1.5;

    private static final int BLACK_SCREEN_PHASE1_STAY_TICKS = 65;
    private static final int BLACK_SCREEN_PHASE3_STAY_TICKS = 55;
    private static final int BLACK_SCREEN_PHASE4_STAY_TICKS = 60;
    private static final int BLACK_SCREEN_HOLD_STAY_TICKS = 80;
    private static final int BLACK_SCREEN_REFRESH_INTERVAL_TICKS = 40;

    private static final Component BLACK_SCREEN_COMPONENT = Component.text("\uE000").font(OVERLAY_FONT_KEY);
    private static final Title BACKROOMS_TITLE_CARD = Title.title(
            Component.text("The Backrooms", NamedTextColor.WHITE),
            Component.text("A Mod By ", NamedTextColor.WHITE)
                    .append(Component.text("SpacePotato", NamedTextColor.GOLD)),
            Title.Times.times(Duration.ZERO, Duration.ofMillis(5000), Duration.ZERO)
    );

    /**
     * Abstraction over player/world/entity/shader operations so the full cutscene timeline,
     * tick {@code 348}/{@code 388} durability gate, and quit/rejoin recovery can be verified in
     * pure JUnit without CraftBukkit.
     */
    public interface CutscenePlayerBridge {
        UUID uniqueId();

        boolean isOnline();

        boolean isInOverworld();

        boolean isSpectator();

        default GameMode gameMode() {
            return isSpectator() ? GameMode.SPECTATOR : GameMode.SURVIVAL;
        }

        boolean isInsideOccludingBlock();

        boolean teleportToLevel0(double x, double y, double z, float yaw, float pitch);

        void zeroVelocity();

        void setSpectatorMode();

        void setSurvivalMode();

        default void setGameMode(GameMode gameMode) {
            if (gameMode == GameMode.SPECTATOR) {
                setSpectatorMode();
            } else {
                setSurvivalMode();
            }
        }

        void setNoGravity(boolean noGravity);

        void spawnCameraRail(double x, double y, double z, float yaw, float pitch);

        void teleportCameraRail(double x, double y, double z, float yaw, float pitch);

        void removeCameraRail();

        boolean isCameraRailTarget(Entity candidate);

        void attachSpectatorCamera();

        void playSound(Key soundKey, float volume, float pitch);

        void stopSound(Key soundKey);

        void stopAllSounds();

        void updateShader(Consumer<PlayerShaderState> mutator);

        void showBlackScreenTitle(int stayTicks);

        void showBackroomsTitleCard();

        void clearTitle();

        boolean captureAndStashForEntry();

        void closeInventory();

        void clearCursor();

        void clearMainArmorOffhand();

        void saveData();

        void giveFlashlightOff();
    }

    /**
     * Scheduler handle seam for {@code /casttothebackrooms} delayed tasks.
     */
    @FunctionalInterface
    public interface DelayedScheduler {
        CancellableTask schedule(long delayTicks, Runnable action);
    }

    @FunctionalInterface
    public interface CancellableTask {
        void cancel();
    }

    private static final class ActiveCutscene {
        final CutscenePlayerBridge bridge;
        int elapsedTicks;
        boolean resetApplied;
        boolean flashlightGranted;
        boolean awaitingVerificationHold;
        int holdRefreshCounter;

        ActiveCutscene(CutscenePlayerBridge bridge) {
            this.bridge = bridge;
        }
    }

    private static final class PendingCastState {
        final CutscenePlayerBridge bridge;
        final List<CancellableTask> tasks;
        GameMode previousGameMode;
        boolean gravityDisabled;

        PendingCastState(CutscenePlayerBridge bridge, List<CancellableTask> tasks) {
            this.bridge = bridge;
            this.tasks = tasks;
        }
    }

    private final Logger logger;
    private final SessionLifecycleManager sessionLifecycleManager;
    private final SessionStore sessionStore;
    private final PlayerDataDurabilityVerifier verifier;
    private final Function<Player, CutscenePlayerBridge> bridgeFactory;
    private final Supplier<Iterable<? extends CutscenePlayerBridge>> onlinePlayersSupplier;
    private volatile DelayedScheduler delayedScheduler;
    private volatile SvcBridge svcBridge = SvcBridge.NOOP;

    private final Map<UUID, Integer> suffocationTicks = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveCutscene> activeCutscenes = new ConcurrentHashMap<>();
    private final Set<UUID> lockedAwaitingEntryVerification = ConcurrentHashMap.newKeySet();
    private final Set<UUID> joinRecoveryTeleported = ConcurrentHashMap.newKeySet();
    private final Set<UUID> svcMutedPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PendingCastState> pendingCasts = new ConcurrentHashMap<>();
    private final Map<UUID, CutscenePlayerBridge> activeBridges = new ConcurrentHashMap<>();

    private final Map<UUID, Integer> lockedHoldRefreshCounters = new ConcurrentHashMap<>();

    private BukkitTask tickTask;

    public CutsceneManager(
            Plugin plugin,
            SessionLifecycleManager sessionLifecycleManager,
            SessionStore sessionStore,
            PlayerDataDurabilityVerifier verifier,
            WorldDayShaderChannel shaderChannel,
            FlashlightManager flashlightManager,
            LevelManager levelManager
    ) {
        this(
                Objects.requireNonNull(plugin, "plugin").getLogger(),
                sessionLifecycleManager,
                sessionStore,
                verifier,
                player -> new BukkitCutscenePlayerBridge(
                        player,
                        sessionLifecycleManager,
                        shaderChannel,
                        flashlightManager,
                        levelManager
                ),
                () -> {
                    List<CutscenePlayerBridge> out = new ArrayList<>();
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        out.add(new BukkitCutscenePlayerBridge(
                                p,
                                sessionLifecycleManager,
                                shaderChannel,
                                flashlightManager,
                                levelManager
                        ));
                    }
                    return out;
                },
                (delayTicks, action) -> {
                    BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, action, delayTicks);
                    return task::cancel;
                }
        );
    }

    public CutsceneManager(
            Logger logger,
            SessionLifecycleManager sessionLifecycleManager,
            SessionStore sessionStore,
            PlayerDataDurabilityVerifier verifier,
            Function<Player, CutscenePlayerBridge> bridgeFactory,
            Supplier<Iterable<? extends CutscenePlayerBridge>> onlinePlayersSupplier,
            DelayedScheduler delayedScheduler
    ) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.sessionLifecycleManager = Objects.requireNonNull(sessionLifecycleManager, "sessionLifecycleManager");
        this.sessionStore = Objects.requireNonNull(sessionStore, "sessionStore");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.bridgeFactory = Objects.requireNonNull(bridgeFactory, "bridgeFactory");
        this.onlinePlayersSupplier = Objects.requireNonNull(onlinePlayersSupplier, "onlinePlayersSupplier");
        this.delayedScheduler = Objects.requireNonNull(delayedScheduler, "delayedScheduler");
    }

    /**
     * Wires the optional Simple Voice Chat bridge used to mute players during the fall cutscene
     * (and any locked {@code ENTERING_FALL} recovery hold).
     */
    public void setSvcBridge(SvcBridge svcBridge) {
        this.svcBridge = svcBridge != null ? svcBridge : SvcBridge.NOOP;
    }

    /**
     * Returns {@code true} while a player is inside the 4-phase cutscene OR held locked awaiting
     * {@code ENTERING_FALL} cleared-state durability verification.
     */
    public boolean isInCutscene(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        return activeCutscenes.containsKey(playerId) || lockedAwaitingEntryVerification.contains(playerId);
    }

    public boolean isAwaitingEntryVerification(UUID playerId) {
        return playerId != null && lockedAwaitingEntryVerification.contains(playerId);
    }

    public void startTask(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stopTask();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stopTask() {
        BukkitTask task = this.tickTask;
        if (task != null) {
            task.cancel();
            this.tickTask = null;
        }
    }

    /**
     * Cancels repeating tasks, pending {@code /casttothebackrooms} tasks, and removes spawned
     * camera rails on plugin disable without altering session states or dropping items.
     */
    public void cancelAndCleanupAll() {
        stopTask();
        for (UUID uuid : new ArrayList<>(pendingCasts.keySet())) {
            cancelPendingCast(uuid);
        }
        suffocationTicks.clear();
        for (ActiveCutscene cutscene : activeCutscenes.values()) {
            cutscene.bridge.removeCameraRail();
            cutscene.bridge.setNoGravity(false);
            if (cutscene.bridge.isOnline() && (!cutscene.resetApplied || cutscene.bridge.isSpectator())) {
                cutscene.bridge.setSurvivalMode();
            }
        }
        for (UUID uuid : new ArrayList<>(svcMutedPlayers)) {
            unmuteForCutscene(uuid);
        }
        activeCutscenes.clear();
        activeBridges.clear();
        lockedAwaitingEntryVerification.clear();
        lockedHoldRefreshCounters.clear();
    }

    /**
     * Triggers the 4-phase Level 0 Fall Cutscene immediately for {@code player}.
     * Callers must already have stashed &amp; cleared the Overworld inventory via
     * {@link SessionLifecycleManager#captureAndStashForEntry(Player)}.
     */
    public void startFallCutscene(Player player) {
        startFallCutscene(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public void startFallCutscene(CutscenePlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID uuid = bridge.uniqueId();
        cancelPendingCast(uuid);
        suffocationTicks.remove(uuid);
        lockedAwaitingEntryVerification.remove(uuid);

        ActiveCutscene previous = activeCutscenes.remove(uuid);
        if (previous != null) {
            previous.bridge.removeCameraRail();
        }

        bridge.teleportToLevel0(LEVEL0_SPAWN_X, LEVEL0_SPAWN_Y, LEVEL0_SPAWN_Z, 0.0f, 0.0f);
        bridge.zeroVelocity();
        bridge.setNoGravity(false);
        bridge.spawnCameraRail(LEVEL0_SPAWN_X, LEVEL0_SPAWN_Y, LEVEL0_SPAWN_Z, 0.0f, 0.0f);
        bridge.setSpectatorMode();

        ActiveCutscene cutscene = new ActiveCutscene(bridge);
        activeCutscenes.put(uuid, cutscene);
        activeBridges.put(uuid, bridge);
        muteForCutscene(uuid);

        // Attach spectator camera AFTER storing ActiveCutscene & cameraRail so
        // PlayerStartSpectatingEntityEvent recognizes our rail target and allows it.
        bridge.attachSpectatorCamera();

        // Tick 0: black screen + stop all sounds ONCE (never repeat at ticks 58..59).
        bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(0.0f).overlayState(1));
        bridge.showBlackScreenTitle(BLACK_SCREEN_PHASE1_STAY_TICKS);
        bridge.stopAllSounds();
    }

    /**
     * Schedules {@code /casttothebackrooms} for {@code player} via Bukkit's scheduler:
     * <ul>
     *   <li>{@code 200t} (10,000 ms): noclip visual ({@code SPECTATOR} + no gravity) and
     *       {@code theback:noescape} ({@code 1.0f, 1.0f}).</li>
     *   <li>{@code 206t} (10,300 ms): shared {@link SessionLifecycleManager#captureAndStashForEntry(Player)},
     *       then {@link #startFallCutscene(Player)} on success.</li>
     * </ul>
     */
    public void triggerCastToBackrooms(Player player) {
        triggerCastToBackrooms(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public void triggerCastToBackrooms(CutscenePlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID uuid = bridge.uniqueId();
        if (isInCutscene(uuid)) {
            return;
        }
        cancelPendingCast(uuid);

        List<CancellableTask> tasks = new ArrayList<>(2);
        PendingCastState castState = new PendingCastState(bridge, tasks);
        pendingCasts.put(uuid, castState);

        CancellableTask noclipTask = delayedScheduler.schedule(CAST_NOCLIP_DELAY_TICKS, () -> {
            if (pendingCasts.get(uuid) != castState || !bridge.isOnline() || isInCutscene(uuid)) {
                return;
            }
            GameMode currentMode = bridge.gameMode();
            if (currentMode != GameMode.SPECTATOR) {
                castState.previousGameMode = currentMode;
                bridge.setSpectatorMode();
            }
            castState.gravityDisabled = true;
            bridge.setNoGravity(true);
            bridge.playSound(NO_ESCAPE_SOUND_KEY, 1.0f, 1.0f);
        });

        CancellableTask entryTask = delayedScheduler.schedule(CAST_ENTRY_DELAY_TICKS, () -> {
            if (!pendingCasts.remove(uuid, castState)) {
                return;
            }
            if (!bridge.isOnline() || isInCutscene(uuid)) {
                return;
            }
            if (bridge.captureAndStashForEntry()) {
                startFallCutscene(bridge);
            } else {
                restorePendingCastState(castState);
            }
        });

        tasks.add(noclipTask);
        tasks.add(entryTask);
    }

    /**
     * Advances the Overworld suffocation detector and every active cutscene by 1 server tick.
     */
    public void tick() {
        tickSuffocation();
        tickCutscenes();
        tickLockedHolds();
    }

    private void tickSuffocation() {
        for (CutscenePlayerBridge bridge : onlinePlayersSupplier.get()) {
            UUID uuid = bridge.uniqueId();
            if (isInCutscene(uuid) || !bridge.isInOverworld() || bridge.isSpectator()) {
                clearSuffocationIfActive(bridge);
                continue;
            }
            if (bridge.isInsideOccludingBlock()) {
                int ticks = suffocationTicks.merge(uuid, 1, Integer::sum);
                if (ticks == 1) {
                    bridge.playSound(GLITCH_SOUND_KEY, 1.0f, 1.0f);
                    bridge.updateShader(s -> s.overlayState(1));
                    bridge.showBlackScreenTitle(SUFFOCATION_TRIGGER_TICKS);
                } else if (ticks >= SUFFOCATION_TRIGGER_TICKS) {
                    suffocationTicks.remove(uuid);
                    if (bridge.captureAndStashForEntry()) {
                        startFallCutscene(bridge);
                    } else {
                        bridge.stopSound(GLITCH_SOUND_KEY);
                        bridge.updateShader(s -> s.overlayState(0));
                        bridge.clearTitle();
                    }
                }
            } else {
                clearSuffocationIfActive(bridge);
            }
        }
    }

    private void clearSuffocationIfActive(CutscenePlayerBridge bridge) {
        UUID uuid = bridge.uniqueId();
        if (suffocationTicks.remove(uuid) != null) {
            bridge.stopSound(GLITCH_SOUND_KEY);
            if (!isInCutscene(uuid)) {
                bridge.updateShader(s -> s.overlayState(0));
                bridge.clearTitle();
            }
        }
    }

    private void tickCutscenes() {
        for (Map.Entry<UUID, ActiveCutscene> entry : new ArrayList<>(activeCutscenes.entrySet())) {
            UUID uuid = entry.getKey();
            ActiveCutscene cutscene = entry.getValue();
            CutscenePlayerBridge bridge = cutscene.bridge;

            if (!bridge.isOnline()) {
                bridge.removeCameraRail();
                activeCutscenes.remove(uuid, cutscene);
                activeBridges.remove(uuid, bridge);
                unmuteForCutscene(uuid);
                continue;
            }

            int tick = ++cutscene.elapsedTicks;

            if (tick == TICK_FALL_START) {
                bridge.playSound(FALLING_SOUND_KEY, 1.0f, 1.0f);
            }

            if (tick >= TICK_FALL_START && tick <= TICK_FALL_END) {
                int frameIndex = (int) Math.round((tick - TICK_FALL_START) * 140.0 / 139.0);
                CutsceneEasing.CutsceneFrame frame = CutsceneEasing.sampleFrame(frameIndex);
                bridge.teleportCameraRail(frame.x(), frame.y(), frame.z(), frame.yaw(), frame.pitch());
                if (tick == TICK_FALL_BLACKSCREEN_CLEAR) {
                    bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(frame.rollDeg()).overlayState(0));
                    bridge.clearTitle();
                } else {
                    bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(frame.rollDeg()));
                }
                continue;
            }

            if (tick == TICK_PHASE3_BLACKSCREEN) {
                bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(0.0f).overlayState(1));
                bridge.showBlackScreenTitle(BLACK_SCREEN_PHASE3_STAY_TICKS);
                bridge.stopAllSounds();
                bridge.teleportCameraRail(3.0, 21.0, 1.5, 15.0f, 90.0f);
                continue;
            }

            if (tick == TICK_PHASE3_TITLE) {
                CutsceneEasing.CameraPose pose = CutsceneEasing.composeUpstreamCamera(83.0f, 5.0f, 100.0f);
                bridge.teleportCameraRail(3.0, 21.0, 1.5, pose.yaw(), pose.pitch());
                bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(pose.rollDeg()).overlayState(0));
                bridge.clearTitle();
                bridge.showBackroomsTitleCard();
                continue;
            }

            if (tick == TICK_PHASE4_RESET) {
                cutscene.resetApplied = true;
                bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(0.0f).overlayState(1));
                bridge.showBlackScreenTitle(BLACK_SCREEN_PHASE4_STAY_TICKS);
                bridge.removeCameraRail();
                bridge.setSurvivalMode();
                bridge.setNoGravity(false);
                bridge.teleportToLevel0(LEVEL0_SPAWN_X, LEVEL0_SPAWN_Y, LEVEL0_SPAWN_Z, 0.0f, 0.0f);
                bridge.zeroVelocity();

                if (!attemptClearAndActivate(bridge, cutscene)) {
                    lockedAwaitingEntryVerification.add(uuid);
                    logger.severe("ENTERING_FALL cleared state not durable at tick 348 for " + uuid
                            + "; holding cutscene lock & black screen until verified on disk.");
                }
                continue;
            }

            if (tick >= TICK_CUTSCENE_END) {
                if (isSessionActive(uuid)) {
                    finishAndReleaseLock(bridge);
                } else {
                    // Hold lock + black screen + quarantine until cleared Backrooms state is verified.
                    cutscene.awaitingVerificationHold = true;
                    lockedAwaitingEntryVerification.add(uuid);
                    if (cutscene.holdRefreshCounter++ % BLACK_SCREEN_REFRESH_INTERVAL_TICKS == 0) {
                        bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(0.0f).overlayState(1));
                        bridge.showBlackScreenTitle(BLACK_SCREEN_HOLD_STAY_TICKS);
                    }
                }
            }
        }
    }

    private void tickLockedHolds() {
        for (UUID uuid : new ArrayList<>(lockedAwaitingEntryVerification)) {
            if (activeCutscenes.containsKey(uuid)) {
                continue;
            }
            CutscenePlayerBridge bridge = activeBridges.get(uuid);
            if (bridge == null || !bridge.isOnline()) {
                continue;
            }
            int count = lockedHoldRefreshCounters.merge(uuid, 1, Integer::sum);
            if (count % BLACK_SCREEN_REFRESH_INTERVAL_TICKS == 0) {
                bridge.showBlackScreenTitle(BLACK_SCREEN_HOLD_STAY_TICKS);
            }
        }
    }

    private boolean attemptClearAndActivate(CutscenePlayerBridge bridge, ActiveCutscene cutsceneOrNull) {
        UUID uuid = bridge.uniqueId();
        bridge.clearCursor();
        bridge.closeInventory();
        bridge.clearMainArmorOffhand();
        bridge.saveData();

        if (!verifier.isClearedBackroomsStateDurable(uuid)) {
            return false;
        }
        if (cutsceneOrNull == null || !cutsceneOrNull.flashlightGranted) {
            bridge.giveFlashlightOff();
            if (cutsceneOrNull != null) {
                cutsceneOrNull.flashlightGranted = true;
            }
        }
        sessionStore.markState(uuid, SessionState.ACTIVE);
        if (!isSessionActive(uuid)) {
            if (cutsceneOrNull != null) {
                cutsceneOrNull.flashlightGranted = false;
            }
            return false;
        }
        if (bridge.isOnline()) {
            bridge.saveData();
        }
        return true;
    }

    private boolean isSessionActive(UUID uuid) {
        return sessionStore.get(uuid)
                .map(PlayerSession::state)
                .orElse(null) == SessionState.ACTIVE;
    }

    private void finishAndReleaseLock(CutscenePlayerBridge bridge) {
        UUID uuid = bridge.uniqueId();
        ActiveCutscene removed = activeCutscenes.remove(uuid);
        if (removed != null) {
            removed.bridge.removeCameraRail();
            removed.bridge.setNoGravity(false);
            if (removed.bridge.isOnline() && (!removed.resetApplied || removed.bridge.isSpectator())) {
                removed.bridge.setSurvivalMode();
            }
        }
        lockedAwaitingEntryVerification.remove(uuid);
        joinRecoveryTeleported.remove(uuid);
        lockedHoldRefreshCounters.remove(uuid);
        activeBridges.remove(uuid);
        unmuteForCutscene(uuid);
        bridge.updateShader(s -> s.isCutscene(false).cutsceneRollDeg(0.0f).overlayState(0));
        bridge.clearTitle();
    }

    private void muteForCutscene(UUID uuid) {
        svcMutedPlayers.add(uuid);
        svcBridge.setMuted(uuid, SvcBridge.MuteReason.CUTSCENE, true);
    }

    private void unmuteForCutscene(UUID uuid) {
        if (svcMutedPlayers.remove(uuid)) {
            svcBridge.setMuted(uuid, SvcBridge.MuteReason.CUTSCENE, false);
        }
    }

    /**
     * Cancels any active cutscene, pending cast, or entry-verification hold for a player
     * after an admin inventory restore succeeds (or directly when invoked by admin tooling).
     */
    public void cancelForAdminRestore(Player player) {
        Objects.requireNonNull(player, "player");
        UUID uuid = player.getUniqueId();
        cancelPendingCast(uuid);
        suffocationTicks.remove(uuid);
        ActiveCutscene cutscene = activeCutscenes.get(uuid);
        CutscenePlayerBridge bridge = cutscene != null ? cutscene.bridge : activeBridges.get(uuid);
        if (bridge == null) {
            bridge = bridgeFactory.apply(player);
        }
        finishAndReleaseLock(bridge);
    }

    private void restorePendingCastState(PendingCastState castState) {
        CutscenePlayerBridge bridge = castState.bridge;
        if (!bridge.isOnline() || activeCutscenes.containsKey(bridge.uniqueId())) {
            return;
        }
        if (castState.gravityDisabled) {
            bridge.setNoGravity(false);
            castState.gravityDisabled = false;
        }
        if (castState.previousGameMode != null) {
            bridge.setGameMode(castState.previousGameMode);
            castState.previousGameMode = null;
        }
    }

    private void cancelPendingCast(UUID uuid) {
        PendingCastState castState = pendingCasts.remove(uuid);
        if (castState != null) {
            for (CancellableTask task : castState.tasks) {
                task.cancel();
            }
            restorePendingCastState(castState);
        }
    }

    // ---------- Lifecycle Recovery Hooks (testable via Bridge) ----------

    public void handleJoin(Player player) {
        handleJoin(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    public void handleJoin(CutscenePlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID uuid = bridge.uniqueId();
        if (!sessionLifecycleManager.isEnteringFall(uuid)) {
            return;
        }

        // Engage cutscene lock + black screen + quarantine FIRST while recovering ENTERING_FALL.
        lockedAwaitingEntryVerification.add(uuid);
        activeBridges.put(uuid, bridge);
        bridge.setNoGravity(false);
        bridge.setSurvivalMode();
        bridge.updateShader(s -> s.isCutscene(true).cutsceneRollDeg(0.0f).overlayState(1));
        bridge.showBlackScreenTitle(BLACK_SCREEN_HOLD_STAY_TICKS);

        boolean teleported = bridge.teleportToLevel0(LEVEL0_SPAWN_X, LEVEL0_SPAWN_Y, LEVEL0_SPAWN_Z, 0.0f, 0.0f);
        if (!teleported) {
            muteForCutscene(uuid);
            logger.warning("ENTERING_FALL rejoin recovery failed to teleport " + uuid
                    + " to Level 0; keeping lock, black screen, and quarantine active.");
            return;
        }
        joinRecoveryTeleported.add(uuid);
        bridge.zeroVelocity();

        if (attemptClearAndActivate(bridge, null)) {
            finishAndReleaseLock(bridge);
        } else {
            muteForCutscene(uuid);
            logger.warning("ENTERING_FALL rejoin recovery could not verify cleared state for " + uuid
                    + "; keeping lock, black screen, and quarantine active.");
        }
    }

    public void handleQuit(Player player) {
        handleQuit(bridgeFactory.apply(Objects.requireNonNull(player, "player")));
    }

    /**
     * Paper fires {@code PlayerQuitEvent} BEFORE {@code PlayerList.save()} writes {@code <uuid>.dat},
     * so we call {@code saveData()} FIRST before checking {@code isClearedBackroomsStateDurable}.
     */
    public void handleQuit(CutscenePlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID uuid = bridge.uniqueId();
        cancelPendingCast(uuid);
        suffocationTicks.remove(uuid);

        ActiveCutscene cutscene = activeCutscenes.remove(uuid);
        if (cutscene != null) {
            cutscene.bridge.removeCameraRail();
            cutscene.bridge.setNoGravity(false);
        }
        activeBridges.remove(uuid);
        unmuteForCutscene(uuid);

        if (sessionLifecycleManager.isEnteringFall(uuid)) {
            bridge.saveData();
            boolean teleportedHold = joinRecoveryTeleported.remove(uuid);
            boolean wasLockedHold = lockedAwaitingEntryVerification.contains(uuid);
            boolean readyToActivate = (cutscene != null && cutscene.resetApplied)
                    || (cutscene == null && wasLockedHold && teleportedHold);
            if (readyToActivate && verifier.isClearedBackroomsStateDurable(uuid)) {
                boolean hadFlashlight = cutscene != null && cutscene.flashlightGranted;
                sessionStore.markState(uuid, SessionState.ACTIVE);
                if (isSessionActive(uuid)) {
                    if (!hadFlashlight) {
                        bridge.giveFlashlightOff();
                        if (cutscene != null) {
                            cutscene.flashlightGranted = true;
                        }
                    }
                    bridge.saveData();
                }
            }
            lockedAwaitingEntryVerification.remove(uuid);
            lockedHoldRefreshCounters.remove(uuid);
        } else {
            lockedAwaitingEntryVerification.remove(uuid);
            joinRecoveryTeleported.remove(uuid);
            lockedHoldRefreshCounters.remove(uuid);
        }
    }

    public void handleWorldSave() {
        for (CutscenePlayerBridge bridge : onlinePlayersSupplier.get()) {
            UUID uuid = bridge.uniqueId();
            if (!sessionLifecycleManager.isEnteringFall(uuid)) {
                continue;
            }
            ActiveCutscene cutscene = activeCutscenes.get(uuid);
            if (cutscene != null && !cutscene.resetApplied) {
                continue;
            }
            if (attemptClearAndActivate(bridge, cutscene)) {
                if (cutscene == null || cutscene.awaitingVerificationHold || cutscene.elapsedTicks >= TICK_CUTSCENE_END) {
                    finishAndReleaseLock(bridge);
                }
            }
        }
    }

    // ---------- Event Listeners ----------

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerStopSpectating(PlayerStopSpectatingEntityEvent event) {
        if (isInCutscene(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerStartSpectating(PlayerStartSpectatingEntityEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (!isInCutscene(uuid)) {
            return;
        }
        ActiveCutscene cutscene = activeCutscenes.get(uuid);
        if (cutscene != null && cutscene.bridge.isCameraRailTarget(event.getNewSpectatorTarget())) {
            return;
        }
        event.setCancelled(true);
    }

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
        if (BackroomsLevelId.byWorld(event.getWorld()).orElse(null) != BackroomsLevelId.LEVEL0) {
            return;
        }
        handleWorldSave();
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onEntityPickupItem(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && isQuarantinedForEntry(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (isQuarantinedForEntry(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        if (isQuarantinedForEntry(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        if (isQuarantinedForEntry(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        if (isQuarantinedForEntry(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && isQuarantinedForEntry(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && isQuarantinedForEntry(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerSwapHandItems(PlayerSwapHandItemsEvent event) {
        if (isQuarantinedForEntry(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerItemConsume(PlayerItemConsumeEvent event) {
        if (isQuarantinedForEntry(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (isQuarantinedForEntry(event.getEntity().getUniqueId())) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setKeepLevel(true);
            event.setDroppedExp(0);
        }
    }

    private boolean isQuarantinedForEntry(UUID uuid) {
        return isInCutscene(uuid) || sessionLifecycleManager.isEnteringFall(uuid);
    }

    // ---------- Real Bukkit Bridge ----------

    private static final class BukkitCutscenePlayerBridge implements CutscenePlayerBridge {
        private static final Map<UUID, ItemDisplay> CAMERA_RAILS = new ConcurrentHashMap<>();

        private final Player player;
        private final SessionLifecycleManager sessionLifecycleManager;
        private final WorldDayShaderChannel shaderChannel;
        private final FlashlightManager flashlightManager;
        private final LevelManager levelManager;

        BukkitCutscenePlayerBridge(
                Player player,
                SessionLifecycleManager sessionLifecycleManager,
                WorldDayShaderChannel shaderChannel,
                FlashlightManager flashlightManager,
                LevelManager levelManager
        ) {
            this.player = player;
            this.sessionLifecycleManager = sessionLifecycleManager;
            this.shaderChannel = shaderChannel;
            this.flashlightManager = flashlightManager;
            this.levelManager = levelManager;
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
        public boolean isInOverworld() {
            return SessionLifecycleManager.isInOverworld(player.getWorld());
        }

        @Override
        public boolean isSpectator() {
            return player.getGameMode() == GameMode.SPECTATOR;
        }

        @Override
        public GameMode gameMode() {
            return player.getGameMode();
        }

        @Override
        public boolean isInsideOccludingBlock() {
            return player.getEyeLocation().getBlock().getType().isOccluding();
        }

        @Override
        public boolean teleportToLevel0(double x, double y, double z, float yaw, float pitch) {
            World level0 = levelManager.getWorld(BackroomsLevelId.LEVEL0);
            if (level0 == null) {
                return false;
            }
            return player.teleport(new Location(level0, x, y, z, yaw, pitch));
        }

        @Override
        public void zeroVelocity() {
            player.setVelocity(new Vector(0.0, 0.0, 0.0));
        }

        @Override
        public void setSpectatorMode() {
            player.setGameMode(GameMode.SPECTATOR);
        }

        @Override
        public void setSurvivalMode() {
            player.setGameMode(GameMode.SURVIVAL);
        }

        @Override
        public void setGameMode(GameMode gameMode) {
            player.setGameMode(Objects.requireNonNull(gameMode, "gameMode"));
        }

        @Override
        public void setNoGravity(boolean noGravity) {
            player.setGravity(!noGravity);
        }

        @Override
        public void spawnCameraRail(double x, double y, double z, float yaw, float pitch) {
            removeCameraRail();
            World level0 = levelManager.getWorld(BackroomsLevelId.LEVEL0);
            if (level0 == null) {
                return;
            }
            Location loc = new Location(level0, x, y, z, yaw, pitch);
            ItemDisplay rail = level0.spawn(loc, ItemDisplay.class, entity -> {
                entity.setPersistent(false);
                entity.setTeleportDuration(1);
                entity.setGravity(false);
                entity.setInvulnerable(true);
                entity.setSilent(true);
            });
            CAMERA_RAILS.put(player.getUniqueId(), rail);
        }

        @Override
        public void teleportCameraRail(double x, double y, double z, float yaw, float pitch) {
            ItemDisplay rail = CAMERA_RAILS.get(player.getUniqueId());
            if (rail == null || !rail.isValid()) {
                return;
            }
            World level0 = levelManager.getWorld(BackroomsLevelId.LEVEL0);
            if (level0 == null) {
                return;
            }
            rail.teleport(new Location(level0, x, y, z, yaw, pitch));
        }

        @Override
        public void removeCameraRail() {
            ItemDisplay rail = CAMERA_RAILS.remove(player.getUniqueId());
            if (rail != null && rail.isValid()) {
                if (player.isOnline() && rail.equals(player.getSpectatorTarget())) {
                    player.setSpectatorTarget(null);
                }
                rail.remove();
            }
        }

        @Override
        public boolean isCameraRailTarget(Entity candidate) {
            if (candidate == null) {
                return false;
            }
            ItemDisplay rail = CAMERA_RAILS.get(player.getUniqueId());
            return rail != null && rail.equals(candidate);
        }

        @Override
        public void attachSpectatorCamera() {
            ItemDisplay rail = CAMERA_RAILS.get(player.getUniqueId());
            if (rail != null && rail.isValid()) {
                player.setSpectatorTarget(rail);
            }
        }

        @Override
        public void playSound(Key soundKey, float volume, float pitch) {
            player.playSound(
                    Sound.sound(soundKey, Sound.Source.MASTER, volume, pitch),
                    Sound.Emitter.self()
            );
        }

        @Override
        public void stopSound(Key soundKey) {
            player.stopSound(SoundStop.named(soundKey));
        }

        @Override
        public void stopAllSounds() {
            player.stopAllSounds();
        }

        @Override
        public void updateShader(Consumer<PlayerShaderState> mutator) {
            shaderChannel.update(player, mutator);
        }

        @Override
        public void showBlackScreenTitle(int stayTicks) {
            Title title = Title.title(
                    BLACK_SCREEN_COMPONENT,
                    Component.empty(),
                    Title.Times.times(Duration.ZERO, Ticks.duration(stayTicks), Duration.ZERO)
            );
            player.showTitle(title);
        }

        @Override
        public void showBackroomsTitleCard() {
            player.showTitle(BACKROOMS_TITLE_CARD);
        }

        @Override
        public void clearTitle() {
            player.clearTitle();
        }

        @Override
        public boolean captureAndStashForEntry() {
            return sessionLifecycleManager.captureAndStashForEntry(player);
        }

        @Override
        public void closeInventory() {
            player.closeInventory();
        }

        @Override
        public void clearCursor() {
            player.setItemOnCursor(ItemStack.empty());
        }

        @Override
        public void clearMainArmorOffhand() {
            player.getInventory().clear();
            player.getInventory().setArmorContents(new ItemStack[4]);
            player.getInventory().setItemInOffHand(ItemStack.empty());
        }

        @Override
        public void saveData() {
            player.saveData();
        }

        @Override
        public void giveFlashlightOff() {
            flashlightManager.giveFlashlightOff(player);
        }
    }
}
