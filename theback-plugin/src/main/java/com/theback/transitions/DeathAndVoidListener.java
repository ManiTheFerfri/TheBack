package com.theback.transitions;

import com.theback.config.TheBackConfig;
import com.theback.cutscene.CutsceneManager;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.shader.PlayerShaderState;
import com.theback.shader.WorldDayShaderChannel;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.util.Ticks;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Handles Backrooms void rescue, {@code keepInventory} deaths, {@code 80t} auto-respawn preserving
 * yaw/pitch (clamping {@code y < 0} deaths to {@code level.spawnPos()}), and the {@code 0..8000ms}
 * {@code youCantEscape} respawn sequence.
 *
 * <p>Critical invariants:
 * <ul>
 *     <li>Captures {@code prevInvulnerable = player.isInvulnerable()} at {@code t=0} BEFORE
 *         enabling invulnerability, and restores {@code prevInvulnerable} at {@code t=6000ms},
 *         quit, and plugin disable (NEVER hardcodes {@code false}).</li>
 *     <li>At {@code t=6000..8000ms} ({@code 120..160t}), sets {@code overlayState=6} and ramps
 *         separate {@link PlayerShaderState#staticProgress()} linearly {@code 0.0 -> 1.0} over
 *         {@code 40t}; clears ONLY {@code overlayState=0, staticProgress=0.0f} at {@code t=8000ms}
 *         so any active {@code Level2Warp} {@code warpAngle} resumes untouched.</li>
 * </ul>
 */
public final class DeathAndVoidListener implements Listener {
    public static final Key NO_ESCAPE_SOUND_KEY = CutsceneManager.NO_ESCAPE_SOUND_KEY;
    public static final Key OVERLAY_FONT_KEY = CutsceneManager.OVERLAY_FONT_KEY;
    public static final Component NO_ESCAPE_GLYPH = Component.text("\uE001").font(OVERLAY_FONT_KEY);

    public static final int DEFAULT_AUTO_RESPAWN_TICKS = 80;
    public static final int NO_ESCAPE_STATIC_START_TICK = 120; // 6000ms
    public static final int NO_ESCAPE_END_TICK = 160;          // 8000ms
    public static final int NO_ESCAPE_STATIC_DURATION_TICKS = NO_ESCAPE_END_TICK - NO_ESCAPE_STATIC_START_TICK;
    public static final float NO_ESCAPE_SOUND_VOLUME = 100.0f;

    /**
     * Bridge interface allowing deterministic pure-JUnit testing of the {@code 0..8000ms}
     * {@code youCantEscape} sequence without CraftBukkit.
     */
    public interface NoEscapePlayerBridge {
        UUID uniqueId();

        boolean isOnline();

        boolean isInvulnerable();

        void setInvulnerable(boolean invulnerable);

        void setVanished(boolean vanished);

        void showNoEscapeTitle(int stayTicks);

        void clearTitle();

        void playNoEscapeSound();

        void spawnShimmerParticles();

        void updateShader(Consumer<PlayerShaderState> mutator);

        default void onViewerQuit(UUID viewerId) {
        }
    }

    /**
     * Pure respawn coordinate record preserving look angles.
     */
    public record RespawnTarget(
            BackroomsLevelId level,
            double x,
            double y,
            double z,
            float yaw,
            float pitch
    ) {
    }

    private static final class ActiveNoEscape {
        final NoEscapePlayerBridge bridge;
        final boolean prevInvulnerable;
        int elapsedTicks;
        boolean restoredAt6000;

        ActiveNoEscape(NoEscapePlayerBridge bridge, boolean prevInvulnerable) {
            this.bridge = bridge;
            this.prevInvulnerable = prevInvulnerable;
        }
    }

    private final Logger logger;
    private final Plugin plugin;
    private final LevelManager levelManager;
    private final WorldDayShaderChannel shaderChannel;
    private final Supplier<TheBackConfig> configSupplier;

    private final Map<UUID, RespawnTarget> lastDeathPositions = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> pendingRespawnTasks = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveNoEscape> activeNoEscapeSequences = new ConcurrentHashMap<>();

    private BukkitTask tickTask;

    /**
     * Live Paper/Bukkit constructor.
     */
    public DeathAndVoidListener(
            Plugin plugin,
            LevelManager levelManager,
            WorldDayShaderChannel shaderChannel,
            Supplier<TheBackConfig> configSupplier
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.logger = plugin.getLogger();
        this.levelManager = Objects.requireNonNull(levelManager, "levelManager");
        this.shaderChannel = Objects.requireNonNull(shaderChannel, "shaderChannel");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
    }

    /**
     * Pure headless constructor for unit testing sequence state transitions without CraftBukkit.
     */
    public DeathAndVoidListener(Logger logger) {
        this.plugin = null;
        this.logger = Objects.requireNonNull(logger, "logger");
        this.levelManager = null;
        this.shaderChannel = null;
        this.configSupplier = null;
    }

    // ---------- Pure Static Helpers ----------

    public static boolean shouldVoidRescue(BackroomsLevelId level, double y) {
        return level != null && level.isBackrooms() && y < level.minY();
    }

    /**
     * Computes the Backrooms respawn target matching upstream {@code PlayerManagerMixin}:
     * clamps any death below {@code y = 0} to {@code level.spawnPos()}, always preserving yaw/pitch.
     */
    public static RespawnTarget resolveRespawnTarget(
            BackroomsLevelId level,
            double deathX,
            double deathY,
            double deathZ,
            float yaw,
            float pitch
    ) {
        Objects.requireNonNull(level, "level");
        if (deathY < 0.0) {
            BackroomsLevelId.SpawnPos spawn = level.spawnPos();
            return new RespawnTarget(level, spawn.x(), spawn.y(), spawn.z(), yaw, pitch);
        }
        return new RespawnTarget(level, deathX, deathY, deathZ, yaw, pitch);
    }

    /**
     * Computes the linear {@code staticProgress} ramp over ticks {@code 120..160} ({@code 6000..8000ms}).
     */
    public static float computeStaticProgress(int elapsedTicks) {
        if (elapsedTicks < NO_ESCAPE_STATIC_START_TICK) {
            return 0.0f;
        }
        if (elapsedTicks >= NO_ESCAPE_END_TICK) {
            return 0.0f;
        }
        return Math.clamp(
                (elapsedTicks - NO_ESCAPE_STATIC_START_TICK) / (float) NO_ESCAPE_STATIC_DURATION_TICKS,
                0.0f,
                1.0f
        );
    }

    // ---------- Lifecycle ----------

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stop();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        BukkitTask task = this.tickTask;
        if (task != null) {
            task.cancel();
            this.tickTask = null;
        }
    }

    public void cleanupAll() {
        stop();
        for (BukkitTask task : pendingRespawnTasks.values()) {
            task.cancel();
        }
        pendingRespawnTasks.clear();
        lastDeathPositions.clear();

        for (UUID uuid : new ArrayList<>(activeNoEscapeSequences.keySet())) {
            cleanupNoEscapeSequence(uuid);
        }
    }

    public boolean isInNoEscapeSequence(UUID playerId) {
        return playerId != null && activeNoEscapeSequences.containsKey(playerId);
    }

    // ---------- Testable Sequence State Machine ----------

    public void startNoEscapeSequence(NoEscapePlayerBridge bridge) {
        Objects.requireNonNull(bridge, "bridge");
        UUID uuid = bridge.uniqueId();
        cleanupNoEscapeSequence(uuid);

        boolean prevInvulnerable = bridge.isInvulnerable();
        ActiveNoEscape seq = new ActiveNoEscape(bridge, prevInvulnerable);
        activeNoEscapeSequences.put(uuid, seq);

        bridge.setInvulnerable(true);
        bridge.setVanished(true);
        bridge.updateShader(s -> s.overlayState(2));
        bridge.showNoEscapeTitle(NO_ESCAPE_STATIC_START_TICK);
        bridge.playNoEscapeSound();
    }

    public void tickAll() {
        for (UUID uuid : new ArrayList<>(activeNoEscapeSequences.keySet())) {
            tickNoEscapeSequence(uuid);
        }
    }

    public void tickNoEscapeSequence(UUID uuid) {
        ActiveNoEscape seq = activeNoEscapeSequences.get(uuid);
        if (seq == null) {
            return;
        }
        NoEscapePlayerBridge bridge = seq.bridge;
        if (!bridge.isOnline()) {
            cleanupNoEscapeSequence(uuid);
            return;
        }

        int tick = ++seq.elapsedTicks;

        if (tick == NO_ESCAPE_STATIC_START_TICK && !seq.restoredAt6000) {
            seq.restoredAt6000 = true;
            bridge.setVanished(false);
            bridge.setInvulnerable(seq.prevInvulnerable);
            bridge.updateShader(s -> {
                if (s.overlayState() == 2 || s.overlayState() == 6) {
                    s.overlayState(6);
                }
                s.staticProgress(0.0f);
            });
            bridge.spawnShimmerParticles();
            return;
        }

        if (tick > NO_ESCAPE_STATIC_START_TICK && tick < NO_ESCAPE_END_TICK) {
            float progress = computeStaticProgress(tick);
            bridge.updateShader(s -> {
                if (s.overlayState() == 2 || s.overlayState() == 6) {
                    s.overlayState(6);
                }
                s.staticProgress(progress);
            });
            bridge.spawnShimmerParticles();
            return;
        }

        if (tick >= NO_ESCAPE_END_TICK) {
            activeNoEscapeSequences.remove(uuid, seq);
            if (!seq.restoredAt6000) {
                seq.restoredAt6000 = true;
                bridge.setVanished(false);
                bridge.setInvulnerable(seq.prevInvulnerable);
            }
            // Clear ONLY overlayState=0 (when still owned) and staticProgress=0.0f; NEVER mutate warpAngle!
            bridge.updateShader(s -> {
                if (s.overlayState() == 2 || s.overlayState() == 6) {
                    s.overlayState(0);
                }
                s.staticProgress(0.0f);
            });
            bridge.clearTitle();
        }
    }

    public void cleanupNoEscapeSequence(UUID uuid) {
        if (uuid == null) {
            return;
        }
        ActiveNoEscape removed = activeNoEscapeSequences.remove(uuid);
        if (removed == null) {
            return;
        }
        NoEscapePlayerBridge bridge = removed.bridge;
        if (!removed.restoredAt6000) {
            bridge.setVanished(false);
            bridge.setInvulnerable(removed.prevInvulnerable);
        }
        if (bridge.isOnline()) {
            bridge.updateShader(s -> {
                if (s.overlayState() == 2 || s.overlayState() == 6) {
                    s.overlayState(0);
                }
                s.staticProgress(0.0f);
            });
            bridge.clearTitle();
        }
    }

    // ---------- Event Listeners ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        World world = to.getWorld();
        if (world == null) {
            return;
        }
        BackroomsLevelId level = BackroomsLevelId.byWorld(world).orElse(null);
        if (level == null || !shouldVoidRescue(level, to.getY())) {
            return;
        }
        Player player = event.getPlayer();
        player.setFallDistance(0.0f);
        Vector velocity = player.getVelocity();
        if (velocity.getY() < 0.0) {
            player.setVelocity(new Vector(velocity.getX(), 0.0, velocity.getZ()));
        }
        BackroomsLevelId.SpawnPos spawn = level.spawnPos();
        Location safe = spawn.toLocation(world, to.getYaw(), to.getPitch());
        event.setTo(safe);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID uuid = player.getUniqueId();
        cleanupNoEscapeSequence(uuid);

        World world = player.getWorld();
        BackroomsLevelId level = BackroomsLevelId.byWorld(world).orElse(null);
        if (level == null || !level.isBackrooms()) {
            return;
        }

        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.getDrops().clear();
        event.setDroppedExp(0);

        Location deathLoc = player.getLocation();
        RespawnTarget target = resolveRespawnTarget(
                level,
                deathLoc.getX(),
                deathLoc.getY(),
                deathLoc.getZ(),
                deathLoc.getYaw(),
                deathLoc.getPitch()
        );
        lastDeathPositions.put(uuid, target);

        scheduleAutoRespawn(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        RespawnTarget target = consumeDeathTarget(uuid);
        if (target == null) {
            return;
        }

        World targetWorld = levelManager != null ? levelManager.getWorld(target.level()) : null;
        if (targetWorld != null) {
            event.setRespawnLocation(new Location(
                    targetWorld,
                    target.x(),
                    target.y(),
                    target.z(),
                    target.yaw(),
                    target.pitch()
            ));
        } else {
            logger.warning("Respawn world unavailable for " + target.level().worldKey() + " (player " + uuid + ").");
        }

        if (plugin != null && shaderChannel != null) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && BackroomsLevelId.isBackroomsWorld(player.getWorld())) {
                    startNoEscapeSequence(new BukkitNoEscapePlayerBridge(plugin, player, shaderChannel));
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (!BackroomsLevelId.isBackroomsWorld(player.getWorld())) {
            cleanupNoEscapeSequence(player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (plugin == null) {
            return;
        }
        Player joiner = event.getPlayer();
        UUID joinerId = joiner.getUniqueId();
        if (handlePlayerJoinDeathState(joinerId, joiner.isDead())) {
            scheduleAutoRespawn(joiner);
        }
        for (ActiveNoEscape seq : activeNoEscapeSequences.values()) {
            if (seq.restoredAt6000) {
                continue;
            }
            if (seq.bridge instanceof BukkitNoEscapePlayerBridge bukkitBridge) {
                bukkitBridge.hideFromViewer(joiner, joinerId);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        handlePlayerQuitState(player.getUniqueId(), player.isDead());
    }

    void recordDeathTarget(UUID uuid, RespawnTarget target) {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(target, "target");
        lastDeathPositions.put(uuid, target);
    }

    RespawnTarget getPendingDeathTarget(UUID uuid) {
        return uuid == null ? null : lastDeathPositions.get(uuid);
    }

    RespawnTarget consumeDeathTarget(UUID uuid) {
        cancelPendingRespawn(uuid);
        return lastDeathPositions.remove(uuid);
    }

    void handlePlayerQuitState(UUID uuid, boolean isDead) {
        cancelPendingRespawn(uuid);
        if (!isDead) {
            lastDeathPositions.remove(uuid);
        }
        removeViewerFromActiveSequences(uuid);
        cleanupNoEscapeSequence(uuid);
    }

    boolean handlePlayerJoinDeathState(UUID uuid, boolean isDead) {
        if (!lastDeathPositions.containsKey(uuid)) {
            return false;
        }
        if (isDead) {
            return true;
        }
        lastDeathPositions.remove(uuid);
        return false;
    }

    private void removeViewerFromActiveSequences(UUID viewerId) {
        if (viewerId == null) {
            return;
        }
        for (ActiveNoEscape seq : activeNoEscapeSequences.values()) {
            seq.bridge.onViewerQuit(viewerId);
        }
    }

    private void scheduleAutoRespawn(Player player) {
        if (plugin == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        cancelPendingRespawn(uuid);
        int delayTicks = resolveAutoRespawnTicks();
        BukkitTask respawnTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pendingRespawnTasks.remove(uuid);
            if (player.isOnline() && player.isDead()) {
                player.spigot().respawn();
            }
        }, delayTicks);
        pendingRespawnTasks.put(uuid, respawnTask);
    }

    static boolean hideFromViewerIfVisible(
            UUID targetId,
            boolean targetOnline,
            UUID viewerId,
            boolean viewerCanSeeTarget,
            Set<UUID> hiddenFromViewers,
            Runnable hideAction
    ) {
        if (viewerId.equals(targetId) || !targetOnline || !viewerCanSeeTarget) {
            return false;
        }
        hiddenFromViewers.add(viewerId);
        hideAction.run();
        return true;
    }

    private void cancelPendingRespawn(UUID uuid) {
        BukkitTask prev = pendingRespawnTasks.remove(uuid);
        if (prev != null) {
            prev.cancel();
        }
    }

    private int resolveAutoRespawnTicks() {
        if (configSupplier == null) {
            return DEFAULT_AUTO_RESPAWN_TICKS;
        }
        TheBackConfig cfg = configSupplier.get();
        return cfg != null ? cfg.mechanics().deathAutoRespawnTicks() : DEFAULT_AUTO_RESPAWN_TICKS;
    }

    // ---------- Live Paper/Bukkit Bridge ----------

    private static final class BukkitNoEscapePlayerBridge implements NoEscapePlayerBridge {
        private final Plugin plugin;
        private final Player player;
        private final WorldDayShaderChannel shaderChannel;
        private final boolean prevInvisible;
        private final Set<UUID> hiddenFromViewers = ConcurrentHashMap.newKeySet();

        private BukkitNoEscapePlayerBridge(Plugin plugin, Player player, WorldDayShaderChannel shaderChannel) {
            this.plugin = plugin;
            this.player = player;
            this.shaderChannel = shaderChannel;
            this.prevInvisible = player.isInvisible();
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
        public boolean isInvulnerable() {
            return player.isInvulnerable();
        }

        @Override
        public void setInvulnerable(boolean invulnerable) {
            player.setInvulnerable(invulnerable);
        }

        @Override
        public void setVanished(boolean vanished) {
            if (vanished) {
                player.setInvisible(true);
                for (Player other : Bukkit.getOnlinePlayers()) {
                    hideFromViewer(other, other.getUniqueId());
                }
            } else {
                player.setInvisible(prevInvisible);
                for (UUID viewerId : new ArrayList<>(hiddenFromViewers)) {
                    if (hiddenFromViewers.remove(viewerId)) {
                        Player other = Bukkit.getPlayer(viewerId);
                        if (other != null && other.isOnline()) {
                            other.showPlayer(plugin, player);
                        }
                    }
                }
            }
        }

        void hideFromViewer(Player viewer, UUID viewerId) {
            hideFromViewerIfVisible(
                    player.getUniqueId(),
                    player.isOnline(),
                    viewerId,
                    viewer.canSee(player),
                    hiddenFromViewers,
                    () -> viewer.hidePlayer(plugin, player)
            );
        }

        @Override
        public void onViewerQuit(UUID viewerId) {
            hiddenFromViewers.remove(viewerId);
        }

        @Override
        public void showNoEscapeTitle(int stayTicks) {
            player.showTitle(Title.title(
                    NO_ESCAPE_GLYPH,
                    Component.empty(),
                    Title.Times.times(Duration.ZERO, Ticks.duration(stayTicks), Duration.ZERO)
            ));
        }

        @Override
        public void clearTitle() {
            player.clearTitle();
        }

        @Override
        public void playNoEscapeSound() {
            player.playSound(Sound.sound(NO_ESCAPE_SOUND_KEY, Sound.Source.AMBIENT, NO_ESCAPE_SOUND_VOLUME, 1.0f));
        }

        @Override
        public void spawnShimmerParticles() {
            Location loc = player.getLocation().add(0.0, 1.0, 0.0);
            player.spawnParticle(Particle.WHITE_ASH, loc, 6, 0.4, 0.6, 0.4, 0.01);
        }

        @Override
        public void updateShader(Consumer<PlayerShaderState> mutator) {
            shaderChannel.update(player, mutator);
        }
    }
}
