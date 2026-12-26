package com.theback.transitions;

import com.theback.carrier.CarrierDefinition;
import com.theback.carrier.CarrierRegistry;
import com.theback.config.TheBackConfig;
import com.theback.cutscene.CutsceneManager;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.session.SessionLifecycleManager;
import com.theback.shader.PlayerShaderState;
import com.theback.shader.WorldDayShaderChannel;
import com.theback.transitions.TransitionRoute.WoolAction;
import com.theback.transitions.TransitionRoute.WoolTickResult;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.util.Ticks;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Tick-driven controller for all 9 Backrooms cross-dimension transitions, fixed {@code party-mode}
 * companion offsets, and Level 324 wool teleporters.
 *
 * <p>Uses a per-UUID claim lock and post-transition cooldown to prevent double-fires. Pure static
 * predicates and coordinate helpers are exposed for headless JUnit testing.
 */
public final class TransitionService implements Listener {
    public static final Key LIGHTS_OUT_SOUND_KEY = Key.key("theback", "lights_out");
    public static final Key LIGHTS_ON_SOUND_KEY = Key.key("theback", "lights_on");
    public static final Key OVERLAY_FONT_KEY = CutsceneManager.OVERLAY_FONT_KEY;
    public static final Component BLACK_SCREEN_COMPONENT = Component.text("\uE000").font(OVERLAY_FONT_KEY);
    public static final int DEFAULT_COOLDOWN_TICKS = 20;

    /**
     * Player snapshot and effect bridge allowing headless JUnit tests to exercise full tick
     * choreography without CraftBukkit.
     */
    public interface TransitionPlayerBridge {
        UUID uniqueId();

        boolean isOnline();

        BackroomsLevelId level();

        double x();

        double y();

        double z();

        float yaw();

        float pitch();

        boolean onGround();

        int skyLight();

        int blockLight();

        Material blockTypeBelow(int depth);

        String supportingBlockCarrierId();

        void teleport(BackroomsLevelId targetLevel, double x, double y, double z, float yaw, float pitch, boolean resetFallDistance);

        void teleportInPlace(double x, double y, double z, float yaw, float pitch);

        void setYaw(float yaw);

        /**
         * Enables or disables transition noclip. The live Bukkit bridge uses temporary
         * {@link GameMode#SPECTATOR}, capturing and restoring {@code prevGameMode},
         * {@code prevAllowFlight}, and {@code prevFlying} (leaving players already in
         * {@code SPECTATOR} untouched).
         */
        void setNoClip(boolean noClip);

        void showLightsOut(int stayTicks);

        void showBlackScreen(int stayTicks);

        void clearOverlay();

        /**
         * Plays {@code theback:lights_on} when an {@code 80t} lights-out overlay expires.
         */
        default void playLightsOn() {
        }

        /**
         * Clears a lights-out overlay and plays {@code theback:lights_on} if the overlay was owned
         * and cleared.
         */
        default void clearLightsOutOverlay() {
            clearOverlay();
            playLightsOn();
        }

        void updateShader(Consumer<PlayerShaderState> mutator);

        /**
         * Delegates Overworld escape to {@link SessionLifecycleManager#escapeToOverworld(Player, boolean)}.
         */
        boolean escapeToOverworld(boolean stuckInTheBackrooms);
    }

    /**
     * Environment adapter for enumerating online players and level companions.
     */
    public interface TransitionEnvironment {
        Collection<? extends TransitionPlayerBridge> onlinePlayers();

        List<? extends TransitionPlayerBridge> playersInLevel(BackroomsLevelId level);

        boolean isStuckInTheBackrooms();

        TheBackConfig config();
    }

    /**
     * Immutable side-effect plan for a single tick of an active transition countdown.
     */
    public record TransitionStepEffects(
            boolean emitLightsOut,
            int lightsOutTicks,
            boolean applyYawDelta,
            float yawDelta,
            boolean emitBlackScreen,
            int blackScreenTicks,
            Boolean noClipState,
            float glitchTimer,
            boolean completeTeleport
    ) {
    }

    private record SavedNoClipState(GameMode gameMode, boolean allowFlight, boolean flying) {
    }

    private static final class ActiveTransition {
        final TransitionRoute route;
        final BackroomsLevelId.SpawnPos destination;
        final float targetYaw;
        final boolean hasTargetYaw;
        final int totalDuration;
        int remainingTicks;
        boolean noClipApplied;
        boolean glitchApplied;

        ActiveTransition(TransitionRoute route, BackroomsLevelId.SpawnPos destination, float triggerYaw) {
            this.route = route;
            this.destination = destination;
            this.hasTargetYaw = route.yawDelta() != 0.0f;
            this.targetYaw = triggerYaw + route.yawDelta();
            this.totalDuration = route.delayTicks();
            this.remainingTicks = route.delayTicks();
        }
    }

    private final Logger logger;
    private final TransitionEnvironment environment;
    private final SessionLifecycleManager sessionLifecycleManager;
    private final LevelManager levelManager;
    private final WorldDayShaderChannel shaderChannel;
    private final Predicate<UUID> blockedPredicate;

    private final Map<UUID, ActiveTransition> activeTransitions = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cooldownUntilTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> greenWoolGlitchTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> overlayClearAtTick = new ConcurrentHashMap<>();
    private final Set<UUID> overlayLightsOnPending = ConcurrentHashMap.newKeySet();
    private final Map<UUID, TransitionPlayerBridge> activeBridges = new ConcurrentHashMap<>();
    private final Map<UUID, SavedNoClipState> noClipSnapshots = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lightsOutOverlayTokens = new ConcurrentHashMap<>();

    record OverlayClearResult(boolean clearedOverlay, boolean playLightsOn) {
    }

    /**
     * Clears an active {@code overlayState == 1} (preserving existing title-clearing behavior)
     * and reports whether {@code lights_on} should still be emitted based on the recorded
     * {@link PlayerShaderState#overlayGeneration()} owner token.
     */
    static OverlayClearResult evaluateAndClearOverlay(PlayerShaderState state, Long expectedLightsOutToken) {
        if (state == null || state.overlayState() != 1) {
            return new OverlayClearResult(false, false);
        }
        boolean playLightsOn = expectedLightsOutToken != null
                && state.overlayGeneration() == expectedLightsOutToken;
        state.overlayState(0);
        return new OverlayClearResult(true, playLightsOn);
    }

    private long tickCounter;
    private BukkitTask tickTask;

    /**
     * Live Paper/Bukkit constructor.
     */
    public TransitionService(
            Plugin plugin,
            LevelManager levelManager,
            SessionLifecycleManager sessionLifecycleManager,
            WorldDayShaderChannel shaderChannel,
            CarrierRegistry carrierRegistry,
            Supplier<TheBackConfig> configSupplier,
            Predicate<UUID> blockedPredicate
    ) {
        Objects.requireNonNull(plugin, "plugin");
        this.logger = plugin.getLogger();
        this.sessionLifecycleManager = Objects.requireNonNull(sessionLifecycleManager, "sessionLifecycleManager");
        this.levelManager = Objects.requireNonNull(levelManager, "levelManager");
        this.shaderChannel = Objects.requireNonNull(shaderChannel, "shaderChannel");
        this.blockedPredicate = blockedPredicate != null ? blockedPredicate : uuid -> false;
        this.environment = new BukkitTransitionEnvironment(
                this.levelManager,
                this.sessionLifecycleManager,
                this.shaderChannel,
                Objects.requireNonNull(carrierRegistry, "carrierRegistry"),
                Objects.requireNonNull(configSupplier, "configSupplier"),
                this.noClipSnapshots,
                this.lightsOutOverlayTokens
        );
    }

    /**
     * Testable constructor without live Bukkit dependencies.
     */
    public TransitionService(
            Logger logger,
            TransitionEnvironment environment,
            Predicate<UUID> blockedPredicate
    ) {
        this(logger, environment, null, null, blockedPredicate != null ? blockedPredicate : uuid -> false);
    }

    private TransitionService(
            Logger logger,
            TransitionEnvironment environment,
            SessionLifecycleManager sessionLifecycleManager,
            LevelManager levelManager,
            Predicate<UUID> blockedPredicate
    ) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.sessionLifecycleManager = sessionLifecycleManager;
        this.levelManager = levelManager;
        this.shaderChannel = null;
        this.blockedPredicate = Objects.requireNonNull(blockedPredicate, "blockedPredicate");
    }

    // ---------- Pure Static Predicates & Coordinate Math ----------

    public static int chunkCoord(double worldCoord) {
        return ((int) Math.floor(worldCoord)) >> 4;
    }

    public static int chunkStart(int chunkCoord) {
        return chunkCoord << 4;
    }

    public static boolean isL0ToL1Triggered(double y, boolean onGround) {
        return y <= TransitionRoute.LEVEL0_TO_1_MAX_Y && onGround;
    }

    /**
     * Computes L0 -> L1 destination preserving relative stairwell offset only for players in the
     * triggering player's chunk; non-stairwell companions land safely at Level 1 spawnPos.
     */
    public static BackroomsLevelId.SpawnPos calculateL0ToL1Destination(
            double px,
            double py,
            double pz,
            int triggerChunkX,
            int triggerChunkZ,
            int playerChunkX,
            int playerChunkZ
    ) {
        if (playerChunkX == triggerChunkX && playerChunkZ == triggerChunkZ) {
            return new BackroomsLevelId.SpawnPos(
                    px - chunkStart(triggerChunkX),
                    py + 15.0,
                    pz - chunkStart(triggerChunkZ)
            );
        }
        return BackroomsLevelId.LEVEL1.spawnPos();
    }

    public static boolean isL1ToL2Triggered(double y, boolean onGround) {
        return y <= TransitionRoute.LEVEL1_TO_2_MAX_Y && onGround;
    }

    /**
     * Computes L1 -> L2 destination preserving relative stairwell offset only for players in the
     * triggering player's chunk; non-stairwell companions land safely at Level 2 spawnPos.
     */
    public static BackroomsLevelId.SpawnPos calculateL1ToL2Destination(
            double px,
            double py,
            double pz,
            int triggerChunkX,
            int triggerChunkZ,
            int playerChunkX,
            int playerChunkZ
    ) {
        if (playerChunkX == triggerChunkX && playerChunkZ == triggerChunkZ) {
            return new BackroomsLevelId.SpawnPos(
                    (px - chunkStart(triggerChunkX)) - 1.0,
                    py + 8.0,
                    pz - chunkStart(triggerChunkZ)
            );
        }
        return BackroomsLevelId.LEVEL2.spawnPos();
    }

    public static boolean isL1ToL324Triggered(
            boolean enableLevel1ToLevel324,
            double y,
            boolean onGround,
            boolean blueWoolTwoBelow
    ) {
        return enableLevel1ToLevel324 && y >= TransitionRoute.LEVEL1_TO_324_MIN_Y && onGround && blueWoolTwoBelow;
    }

    public static boolean isL2ToPoolroomsTriggered(double z, int exitSpawnRadius) {
        return Math.abs(z) >= exitSpawnRadius;
    }

    /**
     * Total light check matching upstream {@code world.getLightLevel(pos) == 0}:
     * {@code Math.max(skyLight, blockLight) == 0}. Daylight ({@code sky=15, block=0}) does NOT trigger.
     */
    public static boolean isPoolroomsToInfGrassTriggered(int skyLight, int blockLight, double y) {
        int totalLight = Math.max(skyLight, blockLight);
        return totalLight == 0
                && y > TransitionRoute.POOLROOMS_EXIT_MIN_Y_EXCLUSIVE
                && y < TransitionRoute.POOLROOMS_EXIT_MAX_Y_EXCLUSIVE;
    }

    public static boolean isInfGrassToOverworldTriggered(double y, boolean onGround) {
        return y > TransitionRoute.INFGRASS_EXIT_MIN_Y_EXCLUSIVE && onGround;
    }

    public static TransitionRoute resolveInfGrassExitRoute(boolean stuckInTheBackrooms) {
        return stuckInTheBackrooms
                ? TransitionRoute.INFGRASS_TO_LEVEL0_STUCK
                : TransitionRoute.INFGRASS_TO_OVERWORLD;
    }

    public static boolean isL324ToInfGrassTriggered(
            String supportingBlockCarrierId,
            double x,
            double y,
            double z,
            int exitSpawnRadius
    ) {
        if (!TransitionRoute.RED_DIRT_BLOCK_ID.equals(supportingBlockCarrierId)) {
            return false;
        }
        int thirdRadius = exitSpawnRadius / 3;
        double minDistSq = (double) thirdRadius * thirdRadius;
        double dx = x - TransitionRoute.LEVEL324_INFGRASS_ORIGIN_X;
        double dy = y - TransitionRoute.LEVEL324_INFGRASS_ORIGIN_Y;
        double dz = z - TransitionRoute.LEVEL324_INFGRASS_ORIGIN_Z;
        return (dx * dx + dy * dy + dz * dz) >= minDistSq;
    }

    public static boolean isNearAnyLevel324Puddle(double x, double z) {
        for (TransitionRoute.PuddleCoord puddle : TransitionRoute.PUDDLE_COORDS) {
            if (puddle.distanceSquared(x, z) < TransitionRoute.PUDDLE_DISTANCE_SQ_EXCLUSIVE) {
                return true;
            }
        }
        return false;
    }

    public static boolean isL324ToPoolroomsTriggered(double x, double y, double z) {
        return y < TransitionRoute.LEVEL324_POOL_MAX_Y && isNearAnyLevel324Puddle(x, z);
    }

    /**
     * Evaluates Level 324 wool teleporters matching upstream {@code PlayerComponent} and
     * {@code ClientWrapper}.
     *
     * <p>Note: the {@code greenWoolTwoBelow} ramp branch intentionally does not require
     * {@code redWoolThreeBelow}, matching the Phase 4 Task 4.5 specification.
     */
    public static WoolTickResult evaluateWoolTeleporter(
            boolean yellowWoolThreeBelow,
            boolean redWoolThreeBelow,
            boolean greenWoolTwoBelow,
            boolean level324GreenWoolRamp,
            int currentGlitchTick
    ) {
        if (yellowWoolThreeBelow) {
            return new WoolTickResult(WoolAction.YELLOW_UP_64, TransitionRoute.WOOL_YELLOW_DELTA_Y, currentGlitchTick, -1.0f, false);
        }
        if (redWoolThreeBelow && !level324GreenWoolRamp) {
            return new WoolTickResult(WoolAction.RED_DOWN_64, TransitionRoute.WOOL_RED_DELTA_Y, currentGlitchTick, -1.0f, false);
        }
        if (greenWoolTwoBelow) {
            int nextTick = Math.min(Math.max(currentGlitchTick, 0) + TransitionRoute.GREEN_WOOL_TICK_STEP, TransitionRoute.GREEN_WOOL_MAX_TICK);
            float nextTimer = Math.min(nextTick / TransitionRoute.GREEN_WOOL_TIMER_DIVISOR, 4.0f);
            if (level324GreenWoolRamp && nextTimer >= TransitionRoute.GREEN_WOOL_TRIGGER_THRESHOLD) {
                return new WoolTickResult(WoolAction.GREEN_RAMP_DOWN_65, TransitionRoute.WOOL_GREEN_RAMP_DELTA_Y, 0, 0.0f, true);
            }
            return new WoolTickResult(WoolAction.GREEN_RAMPING, 0.0, nextTick, nextTimer, false);
        }
        if (currentGlitchTick > 0) {
            int nextTick = Math.max(currentGlitchTick - 1, 0);
            float nextTimer = nextTick == 0 ? 0.0f : Math.max(nextTick / 80.0f, 0.0f);
            return new WoolTickResult(WoolAction.GLITCH_DECAY, 0.0, nextTick, nextTimer, nextTick == 0);
        }
        return new WoolTickResult(WoolAction.NONE, 0.0, 0, 0.0f, false);
    }

    /**
     * Pure step evaluator returning exact per-tick effects for a given route and remaining tick count.
     */
    public static TransitionStepEffects evaluateStepEffects(TransitionRoute route, int remainingTicks) {
        Objects.requireNonNull(route, "route");
        int elapsed = Math.max(0, route.delayTicks() - remainingTicks);
        float glitchTimer = 0.0f;
        boolean emitLightsOut = false;
        int lightsOutTicks = 0;
        boolean applyYawDelta = false;
        float yawDelta = 0.0f;
        boolean emitBlackScreen = false;
        int blackScreenTicks = 0;
        Boolean noClipState = null;

        switch (route) {
            case L0_TO_L1, L1_TO_L2 -> {
                if (remainingTicks == 30) {
                    emitLightsOut = true;
                    lightsOutTicks = TransitionRoute.LIGHTS_OUT_STAY_TICKS;
                }
            }
            case L1_TO_L324 -> {
                if (remainingTicks == 30) {
                    applyYawDelta = true;
                    yawDelta = route.yawDelta();
                    emitLightsOut = true;
                    lightsOutTicks = TransitionRoute.LIGHTS_OUT_STAY_TICKS;
                }
            }
            case L2_TO_POOLROOMS -> {
                glitchTimer = remainingTicks == 0
                        ? 0.0f
                        : Math.min(elapsed / TransitionRoute.TRANSITION_GLITCH_DIVISOR, 1.0f);
                if (remainingTicks == 20) {
                    noClipState = Boolean.TRUE;
                } else if (remainingTicks == 14) {
                    emitBlackScreen = true;
                    blackScreenTicks = TransitionRoute.L2_POOL_BLACKSCREEN_STAY_TICKS;
                } else if (remainingTicks == 1 || remainingTicks == 0) {
                    noClipState = Boolean.FALSE;
                }
            }
            case POOLROOMS_TO_INFGRASS -> {
                if (remainingTicks == 1) {
                    emitBlackScreen = true;
                    blackScreenTicks = TransitionRoute.POOL_INFGRASS_BLACKSCREEN_STAY_TICKS;
                }
            }
            case INFGRASS_TO_OVERWORLD, INFGRASS_TO_LEVEL0_STUCK -> {
                // Immediate next-tick redirect / Overworld escape + restore
            }
            case L324_TO_INFGRASS -> {
                glitchTimer = remainingTicks == 0
                        ? 0.0f
                        : Math.min(elapsed / TransitionRoute.TRANSITION_GLITCH_DIVISOR, 1.0f);
                if (remainingTicks == 20) {
                    noClipState = Boolean.TRUE;
                } else if (remainingTicks == 14) {
                    emitBlackScreen = true;
                    blackScreenTicks = TransitionRoute.L324_INFGRASS_BLACKSCREEN_STAY_TICKS;
                } else if (remainingTicks == 1 || remainingTicks == 0) {
                    noClipState = Boolean.FALSE;
                }
            }
            case L324_TO_POOLROOMS -> {
                glitchTimer = remainingTicks == 0
                        ? 0.0f
                        : Math.min(elapsed / TransitionRoute.TRANSITION_GLITCH_DIVISOR, 1.0f);
                if (remainingTicks == 9) {
                    noClipState = Boolean.TRUE;
                } else if (remainingTicks == 4) {
                    emitBlackScreen = true;
                    blackScreenTicks = TransitionRoute.L324_POOL_BLACKSCREEN_STAY_TICKS;
                } else if (remainingTicks == 1 || remainingTicks == 0) {
                    noClipState = Boolean.FALSE;
                }
            }
        }

        return new TransitionStepEffects(
                emitLightsOut,
                lightsOutTicks,
                applyYawDelta,
                yawDelta,
                emitBlackScreen,
                blackScreenTicks,
                noClipState,
                glitchTimer,
                remainingTicks == 0
        );
    }

    /**
     * Pure route evaluator returning the first matching transition route for a player's current state,
     * or {@code null} when no transition predicate holds.
     */
    public static TransitionRoute detectRoute(
            BackroomsLevelId level,
            double x,
            double y,
            double z,
            boolean onGround,
            int skyLight,
            int blockLight,
            boolean blueWoolTwoBelow,
            String supportingBlockCarrierId,
            int exitSpawnRadius,
            boolean enableLevel1ToLevel324,
            boolean stuckInTheBackrooms
    ) {
        if (level == null || !level.isBackrooms()) {
            return null;
        }
        return switch (level) {
            case LEVEL0 -> isL0ToL1Triggered(y, onGround) ? TransitionRoute.L0_TO_L1 : null;
            case LEVEL1 -> {
                if (isL1ToL2Triggered(y, onGround)) {
                    yield TransitionRoute.L1_TO_L2;
                }
                if (isL1ToL324Triggered(enableLevel1ToLevel324, y, onGround, blueWoolTwoBelow)) {
                    yield TransitionRoute.L1_TO_L324;
                }
                yield null;
            }
            case LEVEL2 -> isL2ToPoolroomsTriggered(z, exitSpawnRadius) ? TransitionRoute.L2_TO_POOLROOMS : null;
            case POOLROOMS -> isPoolroomsToInfGrassTriggered(skyLight, blockLight, y)
                    ? TransitionRoute.POOLROOMS_TO_INFGRASS
                    : null;
            case INFINITE_FIELD -> isInfGrassToOverworldTriggered(y, onGround)
                    ? resolveInfGrassExitRoute(stuckInTheBackrooms)
                    : null;
            case LEVEL324 -> {
                if (isL324ToInfGrassTriggered(supportingBlockCarrierId, x, y, z, exitSpawnRadius)) {
                    yield TransitionRoute.L324_TO_INFGRASS;
                }
                if (isL324ToPoolroomsTriggered(x, y, z)) {
                    yield TransitionRoute.L324_TO_POOLROOMS;
                }
                yield null;
            }
            case OVERWORLD -> null;
        };
    }

    // ---------- Lifecycle & Public API ----------

    public boolean isTransitioning(UUID playerId) {
        return playerId != null && activeTransitions.containsKey(playerId);
    }

    boolean hasActiveBridge(UUID playerId) {
        return playerId != null && activeBridges.containsKey(playerId);
    }

    boolean hasOverlayClearPending(UUID playerId) {
        return playerId != null && overlayClearAtTick.containsKey(playerId);
    }

    boolean hasGreenWoolGlitch(UUID playerId) {
        return playerId != null && greenWoolGlitchTicks.containsKey(playerId);
    }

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
        Map<UUID, TransitionPlayerBridge> onlineById = new HashMap<>();
        for (TransitionPlayerBridge bridge : environment.onlinePlayers()) {
            if (bridge != null && bridge.isOnline()) {
                onlineById.put(bridge.uniqueId(), bridge);
            }
        }
        Set<UUID> clearedOverlays = new HashSet<>();
        Set<UUID> resetGlitch = new HashSet<>();
        for (Map.Entry<UUID, ActiveTransition> entry : activeTransitions.entrySet()) {
            UUID uuid = entry.getKey();
            ActiveTransition active = entry.getValue();
            TransitionPlayerBridge bridge = activeBridges.get(uuid);
            if (bridge == null || !bridge.isOnline()) {
                bridge = onlineById.get(uuid);
            }
            if (bridge != null && bridge.isOnline()) {
                if (active.noClipApplied) {
                    bridge.setNoClip(false);
                    active.noClipApplied = false;
                }
                if (active.glitchApplied) {
                    bridge.updateShader(s -> s.glitchTimer(0.0f));
                    active.glitchApplied = false;
                    resetGlitch.add(uuid);
                }
                bridge.clearOverlay();
                clearedOverlays.add(uuid);
            }
        }
        for (UUID uuid : overlayClearAtTick.keySet()) {
            if (clearedOverlays.contains(uuid)) {
                continue;
            }
            TransitionPlayerBridge bridge = activeBridges.get(uuid);
            if (bridge == null || !bridge.isOnline()) {
                bridge = onlineById.get(uuid);
            }
            if (bridge != null && bridge.isOnline()) {
                bridge.clearOverlay();
                clearedOverlays.add(uuid);
            }
        }
        for (UUID uuid : greenWoolGlitchTicks.keySet()) {
            if (resetGlitch.contains(uuid)) {
                continue;
            }
            TransitionPlayerBridge bridge = activeBridges.get(uuid);
            if (bridge == null || !bridge.isOnline()) {
                bridge = onlineById.get(uuid);
            }
            if (bridge != null && bridge.isOnline()) {
                bridge.updateShader(s -> s.glitchTimer(0.0f));
                resetGlitch.add(uuid);
            }
        }
        for (UUID uuid : new ArrayList<>(noClipSnapshots.keySet())) {
            TransitionPlayerBridge bridge = activeBridges.get(uuid);
            if (bridge == null || !bridge.isOnline()) {
                bridge = onlineById.get(uuid);
            }
            if (bridge != null && bridge.isOnline()) {
                bridge.setNoClip(false);
            }
        }
        activeTransitions.clear();
        cooldownUntilTick.clear();
        greenWoolGlitchTicks.clear();
        overlayClearAtTick.clear();
        overlayLightsOnPending.clear();
        activeBridges.clear();
        noClipSnapshots.clear();
        lightsOutOverlayTokens.clear();
    }

    /**
     * Escape helper for {@code /spb leave}. Respects {@code stuck_in_the_backrooms} and delegates
     * to {@link SessionLifecycleManager#escapeToOverworld(Player, boolean)} when a session exists,
     * or teleports directly to Overworld spawn when no session is present.
     */
    public boolean escapeToOverworld(Player player) {
        Objects.requireNonNull(player, "player");
        if (sessionLifecycleManager == null || levelManager == null) {
            return false;
        }
        boolean stuck = levelManager.isStuckInTheBackrooms();
        if (stuck) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        boolean escaped = sessionLifecycleManager.hasSession(uuid)
                ? sessionLifecycleManager.escapeToOverworld(player, false)
                : teleportDirectlyToOverworld(player, levelManager);
        if (escaped) {
            boolean hadWoolGlitch = greenWoolGlitchTicks.containsKey(uuid);
            clearPlayerState(uuid, null);
            if (hadWoolGlitch && shaderChannel != null) {
                shaderChannel.update(player, s -> s.glitchTimer(0.0f));
            }
        }
        return escaped;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        clearPlayerState(uuid, null);
        restoreNoClipDirect(player, noClipSnapshots);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        BackroomsLevelId newLevel = BackroomsLevelId.byWorld(player.getWorld()).orElse(null);
        handleWorldChanged(uuid, newLevel, player);
        if (newLevel != BackroomsLevelId.LEVEL324
                && greenWoolGlitchTicks.remove(uuid) != null
                && shaderChannel != null) {
            shaderChannel.update(player, s -> s.glitchTimer(0.0f));
        }
    }

    void handleWorldChanged(UUID uuid, BackroomsLevelId newLevel, Player bukkitPlayerOrNull) {
        ActiveTransition active = activeTransitions.get(uuid);
        if (active != null && newLevel != active.route.from()) {
            clearPlayerState(uuid, activeBridges.get(uuid));
            if (bukkitPlayerOrNull != null) {
                restoreNoClipDirect(bukkitPlayerOrNull, noClipSnapshots);
            }
        } else if (newLevel == null || !newLevel.isBackrooms()) {
            boolean hadLightsOn = overlayLightsOnPending.remove(uuid);
            boolean hadOverlay = overlayClearAtTick.remove(uuid) != null;
            lightsOutOverlayTokens.remove(uuid);
            if (hadLightsOn || hadOverlay) {
                TransitionPlayerBridge bridge = activeBridges.get(uuid);
                if (bridge != null && bridge.isOnline()) {
                    bridge.clearOverlay();
                }
                if (!activeTransitions.containsKey(uuid) && !overlayClearAtTick.containsKey(uuid)) {
                    activeBridges.remove(uuid);
                }
            }
        }
    }

    public void tickAll() {
        tickCounter++;
        TheBackConfig config = environment.config();
        int exitSpawnRadius = config.world().exitSpawnRadius();
        boolean partyMode = config.transitions().partyMode();
        boolean enableL1ToL324 = config.transitions().enableLevel1ToLevel324();
        boolean greenWoolRamp = config.transitions().level324GreenWoolRamp();
        boolean stuck = environment.isStuckInTheBackrooms();

        // 1. Clear expired transition overlays
        for (Map.Entry<UUID, Long> entry : new ArrayList<>(overlayClearAtTick.entrySet())) {
            if (tickCounter >= entry.getValue()) {
                UUID uuid = entry.getKey();
                if (overlayClearAtTick.remove(uuid, entry.getValue())) {
                    boolean playLightsOn = overlayLightsOnPending.remove(uuid);
                    TransitionPlayerBridge bridge = activeBridges.get(uuid);
                    if (bridge != null && bridge.isOnline()) {
                        if (playLightsOn) {
                            bridge.clearLightsOutOverlay();
                        } else {
                            bridge.clearOverlay();
                        }
                    }
                    if (!activeTransitions.containsKey(uuid) && !overlayClearAtTick.containsKey(uuid)) {
                        activeBridges.remove(uuid);
                    }
                }
            }
        }

        // 2. Scan online players for wool teleporters and new transition triggers
        for (TransitionPlayerBridge bridge : environment.onlinePlayers()) {
            if (!bridge.isOnline()) {
                continue;
            }
            UUID uuid = bridge.uniqueId();
            if (blockedPredicate.test(uuid)) {
                continue;
            }
            BackroomsLevelId level = bridge.level();
            if (level != BackroomsLevelId.LEVEL324 && greenWoolGlitchTicks.remove(uuid) != null) {
                bridge.updateShader(s -> s.glitchTimer(0.0f));
            }
            if (level == null || !level.isBackrooms()) {
                continue;
            }

            if (level == BackroomsLevelId.LEVEL324 && !isTransitioning(uuid)) {
                tickLevel324Wool(bridge, greenWoolRamp);
            }

            if (isTransitioning(uuid) || isOnCooldown(uuid)) {
                continue;
            }

            boolean blueWoolBelow = level == BackroomsLevelId.LEVEL1
                    && bridge.blockTypeBelow(2) == Material.BLUE_WOOL;
            String supportingCarrier = level == BackroomsLevelId.LEVEL324
                    ? bridge.supportingBlockCarrierId()
                    : null;

            TransitionRoute route = detectRoute(
                    level,
                    bridge.x(),
                    bridge.y(),
                    bridge.z(),
                    bridge.onGround(),
                    bridge.skyLight(),
                    bridge.blockLight(),
                    blueWoolBelow,
                    supportingCarrier,
                    exitSpawnRadius,
                    enableL1ToL324,
                    stuck
            );
            if (route != null) {
                triggerRoute(bridge, route, partyMode);
            }
        }

        // 3. Advance all active transitions
        for (Map.Entry<UUID, ActiveTransition> entry : new ArrayList<>(activeTransitions.entrySet())) {
            UUID uuid = entry.getKey();
            ActiveTransition active = entry.getValue();
            TransitionPlayerBridge bridge = activeBridges.get(uuid);
            if (bridge == null || !bridge.isOnline() || blockedPredicate.test(uuid) || bridge.level() != active.route.from()) {
                clearPlayerState(uuid, bridge);
                continue;
            }
            advanceTransition(uuid, bridge, active, stuck);
        }
    }

    private void tickLevel324Wool(TransitionPlayerBridge bridge, boolean greenWoolRamp) {
        UUID uuid = bridge.uniqueId();
        Material threeBelow = bridge.blockTypeBelow(3);
        Material twoBelow = bridge.blockTypeBelow(2);
        int currentTick = greenWoolGlitchTicks.getOrDefault(uuid, 0);

        WoolTickResult result = evaluateWoolTeleporter(
                threeBelow == Material.YELLOW_WOOL,
                threeBelow == Material.RED_WOOL,
                twoBelow == Material.GREEN_WOOL,
                greenWoolRamp,
                currentTick
        );

        switch (result.action()) {
            case YELLOW_UP_64, RED_DOWN_64 -> {
                if (!isOnCooldown(uuid)) {
                    bridge.teleportInPlace(
                            bridge.x(),
                            bridge.y() + result.deltaY(),
                            bridge.z(),
                            bridge.yaw(),
                            bridge.pitch()
                    );
                    cooldownUntilTick.put(uuid, tickCounter + 5L);
                }
            }
            case GREEN_RAMPING -> {
                greenWoolGlitchTicks.put(uuid, result.nextGlitchTick());
                bridge.updateShader(s -> s.glitchTimer(result.nextGlitchTimer()));
            }
            case GREEN_RAMP_DOWN_65 -> {
                if (!isOnCooldown(uuid)) {
                    greenWoolGlitchTicks.remove(uuid);
                    bridge.updateShader(s -> s.glitchTimer(0.0f));
                    bridge.teleportInPlace(
                            bridge.x(),
                            bridge.y() + result.deltaY(),
                            bridge.z(),
                            bridge.yaw(),
                            bridge.pitch()
                    );
                    cooldownUntilTick.put(uuid, tickCounter + 5L);
                }
            }
            case GLITCH_DECAY -> {
                if (result.nextGlitchTick() == 0) {
                    greenWoolGlitchTicks.remove(uuid);
                } else {
                    greenWoolGlitchTicks.put(uuid, result.nextGlitchTick());
                }
                bridge.updateShader(s -> s.glitchTimer(result.nextGlitchTimer()));
            }
            case NONE -> {
                // No change
            }
        }
    }

    private void triggerRoute(TransitionPlayerBridge trigger, TransitionRoute route, boolean partyMode) {
        int triggerChunkX = chunkCoord(trigger.x());
        int triggerChunkZ = chunkCoord(trigger.z());

        boolean supportsParty = partyMode && (
                route == TransitionRoute.L0_TO_L1
                        || route == TransitionRoute.L1_TO_L2
                        || route == TransitionRoute.L1_TO_L324
        );

        if (!supportsParty) {
            claimTransition(trigger, route, resolveDestination(route, trigger, triggerChunkX, triggerChunkZ));
            return;
        }

        for (TransitionPlayerBridge member : environment.playersInLevel(route.from())) {
            UUID memberId = member.uniqueId();
            if (!member.isOnline()
                    || isTransitioning(memberId)
                    || isOnCooldown(memberId)
                    || blockedPredicate.test(memberId)) {
                continue;
            }
            BackroomsLevelId.SpawnPos dest = resolveDestination(route, member, triggerChunkX, triggerChunkZ);
            claimTransition(member, route, dest);
        }
    }

    private static BackroomsLevelId.SpawnPos resolveDestination(
            TransitionRoute route,
            TransitionPlayerBridge player,
            int triggerChunkX,
            int triggerChunkZ
    ) {
        int playerChunkX = chunkCoord(player.x());
        int playerChunkZ = chunkCoord(player.z());
        return switch (route) {
            case L0_TO_L1 -> calculateL0ToL1Destination(
                    player.x(), player.y(), player.z(),
                    triggerChunkX, triggerChunkZ,
                    playerChunkX, playerChunkZ
            );
            case L1_TO_L2 -> calculateL1ToL2Destination(
                    player.x(), player.y(), player.z(),
                    triggerChunkX, triggerChunkZ,
                    playerChunkX, playerChunkZ
            );
            default -> route.defaultDestination();
        };
    }

    private void claimTransition(TransitionPlayerBridge bridge, TransitionRoute route, BackroomsLevelId.SpawnPos dest) {
        UUID uuid = bridge.uniqueId();
        ActiveTransition active = new ActiveTransition(route, dest, bridge.yaw());
        if (activeTransitions.putIfAbsent(uuid, active) != null) {
            return;
        }
        activeBridges.put(uuid, bridge);
    }

    private void advanceTransition(UUID uuid, TransitionPlayerBridge bridge, ActiveTransition active, boolean stuck) {
        TransitionRoute route = active.route;
        int remaining = active.remainingTicks;
        TransitionStepEffects effects = evaluateStepEffects(route, remaining);

        if (effects.applyYawDelta()) {
            bridge.setYaw(bridge.yaw() + effects.yawDelta());
        }
        if (effects.emitLightsOut()) {
            bridge.showLightsOut(effects.lightsOutTicks());
            overlayClearAtTick.put(uuid, tickCounter + effects.lightsOutTicks());
            overlayLightsOnPending.add(uuid);
        }
        if (effects.emitBlackScreen()) {
            bridge.showBlackScreen(effects.blackScreenTicks());
            overlayClearAtTick.put(uuid, tickCounter + effects.blackScreenTicks());
            overlayLightsOnPending.remove(uuid);
        }
        if (effects.noClipState() != null) {
            bridge.setNoClip(effects.noClipState());
            active.noClipApplied = effects.noClipState();
        }
        if (isGlitchRampRoute(route) && !effects.completeTeleport()) {
            float glitch = effects.glitchTimer();
            active.glitchApplied = true;
            bridge.updateShader(s -> s.glitchTimer(glitch));
        }

        if (effects.completeTeleport()) {
            completeTransition(uuid, bridge, active, stuck);
            return;
        }

        active.remainingTicks = remaining - 1;
    }

    private void completeTransition(UUID uuid, TransitionPlayerBridge bridge, ActiveTransition active, boolean stuck) {
        TransitionRoute route = active.route;
        activeTransitions.remove(uuid, active);
        greenWoolGlitchTicks.remove(uuid);
        cooldownUntilTick.put(uuid, tickCounter + DEFAULT_COOLDOWN_TICKS);

        if (active.noClipApplied) {
            bridge.setNoClip(false);
            active.noClipApplied = false;
        }
        if (active.glitchApplied) {
            bridge.updateShader(s -> s.glitchTimer(0.0f));
            active.glitchApplied = false;
        }

        if (route == TransitionRoute.INFGRASS_TO_OVERWORLD || route == TransitionRoute.INFGRASS_TO_LEVEL0_STUCK) {
            if (stuck) {
                BackroomsLevelId.SpawnPos l0 = BackroomsLevelId.LEVEL0.spawnPos();
                bridge.teleport(BackroomsLevelId.LEVEL0, l0.x(), l0.y(), l0.z(), bridge.yaw(), bridge.pitch(), true);
            } else {
                boolean escaped = bridge.escapeToOverworld(false);
                if (!escaped) {
                    BackroomsLevelId after = bridge.level();
                    if (after != null && !after.isBackrooms()) {
                        logger.warning("Overworld escape for " + uuid
                                + " arrived in " + after.worldKey() + " with pending restore/quarantine.");
                    } else {
                        logger.warning("Overworld escape failed for " + uuid + "; player remains in Infinite Field.");
                    }
                }
            }
            activeBridges.remove(uuid);
            return;
        }

        BackroomsLevelId.SpawnPos dest = active.destination;
        float destinationYaw = active.hasTargetYaw ? active.targetYaw : bridge.yaw();
        bridge.teleport(route.to(), dest.x(), dest.y(), dest.z(), destinationYaw, bridge.pitch(), route.resetFallDistance());
        if (!overlayClearAtTick.containsKey(uuid)) {
            activeBridges.remove(uuid);
        }
    }

    private static boolean isGlitchRampRoute(TransitionRoute route) {
        return route == TransitionRoute.L2_TO_POOLROOMS
                || route == TransitionRoute.L324_TO_INFGRASS
                || route == TransitionRoute.L324_TO_POOLROOMS;
    }

    private boolean isOnCooldown(UUID uuid) {
        Long until = cooldownUntilTick.get(uuid);
        if (until == null) {
            return false;
        }
        if (tickCounter >= until) {
            cooldownUntilTick.remove(uuid, until);
            return false;
        }
        return true;
    }

    private void clearPlayerState(UUID uuid, TransitionPlayerBridge bridge) {
        ActiveTransition active = activeTransitions.remove(uuid);
        cooldownUntilTick.remove(uuid);
        boolean hadWoolGlitch = greenWoolGlitchTicks.remove(uuid) != null;
        boolean hadOverlay = overlayClearAtTick.remove(uuid) != null;
        overlayLightsOnPending.remove(uuid);
        lightsOutOverlayTokens.remove(uuid);
        TransitionPlayerBridge removedBridge = activeBridges.remove(uuid);
        TransitionPlayerBridge target = bridge != null ? bridge : removedBridge;
        if (target != null) {
            if (active != null && active.noClipApplied) {
                target.setNoClip(false);
                active.noClipApplied = false;
            }
            if ((active != null && active.glitchApplied) || hadWoolGlitch) {
                if (active != null) {
                    active.glitchApplied = false;
                }
                target.updateShader(s -> s.glitchTimer(0.0f));
            }
            if (hadOverlay && target.isOnline()) {
                target.clearOverlay();
            }
        }
    }

    private static void restoreNoClipDirect(Player player, Map<UUID, SavedNoClipState> noClipSnapshots) {
        SavedNoClipState saved = noClipSnapshots.remove(player.getUniqueId());
        if (saved == null) {
            return;
        }
        player.setGameMode(saved.gameMode());
        player.setAllowFlight(saved.allowFlight());
        if (saved.allowFlight()) {
            player.setFlying(saved.flying());
        }
    }

    private static boolean teleportDirectlyToOverworld(Player player, LevelManager levelManager) {
        World overworld = levelManager.getWorld(BackroomsLevelId.OVERWORLD);
        if (overworld == null) {
            List<World> worlds = Bukkit.getWorlds();
            if (!worlds.isEmpty()) {
                overworld = worlds.get(0);
            }
        }
        if (overworld == null) {
            return false;
        }
        Location spawn = overworld.getSpawnLocation().toCenterLocation();
        spawn.setYaw(player.getLocation().getYaw());
        spawn.setPitch(player.getLocation().getPitch());
        player.setFallDistance(0.0f);
        return player.teleport(spawn);
    }

    // ---------- Live Paper/Bukkit Implementation ----------

    private static final class BukkitTransitionEnvironment implements TransitionEnvironment {
        private final LevelManager levelManager;
        private final SessionLifecycleManager sessionLifecycleManager;
        private final WorldDayShaderChannel shaderChannel;
        private final CarrierRegistry carrierRegistry;
        private final Supplier<TheBackConfig> configSupplier;
        private final Map<UUID, SavedNoClipState> noClipSnapshots;
        private final Map<UUID, Long> lightsOutOverlayTokens;

        private BukkitTransitionEnvironment(
                LevelManager levelManager,
                SessionLifecycleManager sessionLifecycleManager,
                WorldDayShaderChannel shaderChannel,
                CarrierRegistry carrierRegistry,
                Supplier<TheBackConfig> configSupplier,
                Map<UUID, SavedNoClipState> noClipSnapshots,
                Map<UUID, Long> lightsOutOverlayTokens
        ) {
            this.levelManager = levelManager;
            this.sessionLifecycleManager = sessionLifecycleManager;
            this.shaderChannel = shaderChannel;
            this.carrierRegistry = carrierRegistry;
            this.configSupplier = configSupplier;
            this.noClipSnapshots = noClipSnapshots;
            this.lightsOutOverlayTokens = lightsOutOverlayTokens;
        }

        @Override
        public Collection<? extends TransitionPlayerBridge> onlinePlayers() {
            List<TransitionPlayerBridge> out = new ArrayList<>();
            for (Player player : Bukkit.getOnlinePlayers()) {
                out.add(wrap(player));
            }
            return out;
        }

        @Override
        public List<? extends TransitionPlayerBridge> playersInLevel(BackroomsLevelId level) {
            World world = levelManager.getWorld(level);
            if (world == null) {
                return List.of();
            }
            List<TransitionPlayerBridge> out = new ArrayList<>();
            for (Player player : world.getPlayers()) {
                out.add(wrap(player));
            }
            return out;
        }

        @Override
        public boolean isStuckInTheBackrooms() {
            return levelManager.isStuckInTheBackrooms();
        }

        @Override
        public TheBackConfig config() {
            return configSupplier.get();
        }

        private BukkitPlayerBridge wrap(Player player) {
            return new BukkitPlayerBridge(
                    player,
                    levelManager,
                    sessionLifecycleManager,
                    shaderChannel,
                    carrierRegistry,
                    noClipSnapshots,
                    lightsOutOverlayTokens
            );
        }
    }

    private static final class BukkitPlayerBridge implements TransitionPlayerBridge {
        private final Player player;
        private final LevelManager levelManager;
        private final SessionLifecycleManager sessionLifecycleManager;
        private final WorldDayShaderChannel shaderChannel;
        private final CarrierRegistry carrierRegistry;
        private final Map<UUID, SavedNoClipState> noClipSnapshots;
        private final Map<UUID, Long> lightsOutOverlayTokens;

        private BukkitPlayerBridge(
                Player player,
                LevelManager levelManager,
                SessionLifecycleManager sessionLifecycleManager,
                WorldDayShaderChannel shaderChannel,
                CarrierRegistry carrierRegistry,
                Map<UUID, SavedNoClipState> noClipSnapshots,
                Map<UUID, Long> lightsOutOverlayTokens
        ) {
            this.player = player;
            this.levelManager = levelManager;
            this.sessionLifecycleManager = sessionLifecycleManager;
            this.shaderChannel = shaderChannel;
            this.carrierRegistry = carrierRegistry;
            this.noClipSnapshots = noClipSnapshots;
            this.lightsOutOverlayTokens = lightsOutOverlayTokens;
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
        public BackroomsLevelId level() {
            return BackroomsLevelId.byWorld(player.getWorld()).orElse(null);
        }

        @Override
        public double x() {
            return player.getLocation().getX();
        }

        @Override
        public double y() {
            return player.getLocation().getY();
        }

        @Override
        public double z() {
            return player.getLocation().getZ();
        }

        @Override
        public float yaw() {
            return player.getLocation().getYaw();
        }

        @Override
        public float pitch() {
            return player.getLocation().getPitch();
        }

        @Override
        public boolean onGround() {
            return ((Entity) player).isOnGround();
        }

        @Override
        public int skyLight() {
            Block block = player.getLocation().getBlock();
            return block.getLightFromSky();
        }

        @Override
        public int blockLight() {
            Block block = player.getLocation().getBlock();
            return block.getLightFromBlocks();
        }

        @Override
        public Material blockTypeBelow(int depth) {
            Location loc = player.getLocation();
            return loc.getWorld().getBlockAt(loc.getBlockX(), loc.getBlockY() - depth, loc.getBlockZ()).getType();
        }

        @Override
        public String supportingBlockCarrierId() {
            Location loc = player.getLocation();
            World world = loc.getWorld();
            Block support = world.getBlockAt(loc.getBlockX(), loc.getBlockY() - 1, loc.getBlockZ());
            CarrierDefinition.CarrierState state = carrierRegistry.byBlockData(support.getBlockData());
            return state != null ? state.upstreamBlockId() : null;
        }

        @Override
        public void teleport(
                BackroomsLevelId targetLevel,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                boolean resetFallDistance
        ) {
            World world = levelManager.getWorld(targetLevel);
            if (world == null) {
                return;
            }
            if (resetFallDistance) {
                player.setFallDistance(0.0f);
            }
            player.teleport(new Location(world, x, y, z, yaw, pitch));
        }

        @Override
        public void teleportInPlace(double x, double y, double z, float yaw, float pitch) {
            player.teleport(new Location(player.getWorld(), x, y, z, yaw, pitch));
        }

        @Override
        public void setYaw(float yaw) {
            player.setRotation(yaw, player.getLocation().getPitch());
        }

        @Override
        public void setNoClip(boolean noClip) {
            if (noClip) {
                if (player.getGameMode() == GameMode.SPECTATOR) {
                    return;
                }
                noClipSnapshots.computeIfAbsent(player.getUniqueId(), ignored -> new SavedNoClipState(
                        player.getGameMode(),
                        player.getAllowFlight(),
                        player.isFlying()
                ));
                player.setGameMode(GameMode.SPECTATOR);
            } else {
                restoreNoClipDirect(player, noClipSnapshots);
            }
        }

        @Override
        public void showLightsOut(int stayTicks) {
            shaderChannel.update(player, s -> {
                s.overlayState(1);
                lightsOutOverlayTokens.put(player.getUniqueId(), s.overlayGeneration());
            });
            player.showTitle(Title.title(
                    BLACK_SCREEN_COMPONENT,
                    Component.empty(),
                    Title.Times.times(Duration.ZERO, Ticks.duration(stayTicks), Duration.ZERO)
            ));
            player.playSound(Sound.sound(LIGHTS_OUT_SOUND_KEY, Sound.Source.AMBIENT, 1.0f, 1.0f));
        }

        @Override
        public void showBlackScreen(int stayTicks) {
            lightsOutOverlayTokens.remove(player.getUniqueId());
            shaderChannel.update(player, s -> s.overlayState(1));
            player.showTitle(Title.title(
                    BLACK_SCREEN_COMPONENT,
                    Component.empty(),
                    Title.Times.times(Duration.ZERO, Ticks.duration(stayTicks), Duration.ZERO)
            ));
        }

        private OverlayClearResult clearOverlayIfOwned(Long expectedLightsOutToken) {
            OverlayClearResult[] result = {new OverlayClearResult(false, false)};
            shaderChannel.update(player, s -> result[0] = evaluateAndClearOverlay(s, expectedLightsOutToken));
            if (result[0].clearedOverlay()) {
                player.clearTitle();
            }
            return result[0];
        }

        @Override
        public void clearOverlay() {
            lightsOutOverlayTokens.remove(player.getUniqueId());
            clearOverlayIfOwned(null);
        }

        @Override
        public void playLightsOn() {
            player.playSound(Sound.sound(LIGHTS_ON_SOUND_KEY, Sound.Source.AMBIENT, 1.0f, 1.0f));
        }

        @Override
        public void clearLightsOutOverlay() {
            Long expectedToken = lightsOutOverlayTokens.remove(player.getUniqueId());
            if (clearOverlayIfOwned(expectedToken).playLightsOn()) {
                playLightsOn();
            }
        }

        @Override
        public void updateShader(Consumer<PlayerShaderState> mutator) {
            shaderChannel.update(player, mutator);
        }

        @Override
        public boolean escapeToOverworld(boolean stuckInTheBackrooms) {
            if (stuckInTheBackrooms) {
                return false;
            }
            if (!sessionLifecycleManager.hasSession(player.getUniqueId())) {
                return teleportDirectlyToOverworld(player, levelManager);
            }
            return sessionLifecycleManager.escapeToOverworld(player, false);
        }
    }
}
