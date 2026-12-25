package com.theback.events;

import com.theback.config.TheBackConfig;
import com.theback.flicker.FlickerEngine;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.shader.WorldDayShaderChannel;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/**
 * Per-level Backrooms world event scheduler matching upstream {@code WorldEvents.serverTick()}.
 *
 * <ul>
 *     <li>Initial delay is {@code 1800} ticks per level; levels with {@code 0} players do not tick.</li>
 *     <li>Checks {@code activeEvent.duration() <= ticks} <strong>before</strong> ticking
 *         (ticks {@code 1..N-1}, calls {@code finish()} at {@code ticks == N}).</li>
 *     <li>Uses exclusive-upper {@link Random#nextInt(int, int)} ranges via
 *         {@link BackroomsLevelId#nextEventDelay(Random)}.</li>
 *     <li>Re-rolls Level 0 {@code LightLevelBlackout} once {@code blackoutCount > 2}.</li>
 * </ul>
 */
public final class WorldEventScheduler {
    private final SchedulerAdapter adapter;
    private final Random random;
    private final Map<BackroomsLevelId, WorldEventState> states = new EnumMap<>(BackroomsLevelId.class);
    private final Map<BackroomsLevelId, BackroomsEvent.EventHost> hosts = new EnumMap<>(BackroomsLevelId.class);

    private final BackroomsEvent.LiveHostResolver liveHostResolver = this::resolveLiveHost;

    private volatile int initialDelayTicks;
    private volatile boolean level0PermanentBlackoutLatch;
    private volatile Predicate<World> smilerSpawner;
    private BukkitTask tickTask;

    /**
     * Abstraction allowing headless JUnit testing of all 12 events and scheduler rules without
     * CraftBukkit.
     */
    public interface SchedulerAdapter {
        int playerCount(BackroomsLevelId level);

        List<Double> playerYPositions(BackroomsLevelId level);

        void setLightState(BackroomsLevelId level, LightState state);

        LightState getLightState(BackroomsLevelId level);

        void playSound(BackroomsLevelId level, String soundKey);

        void playSoundWithRandLocation(BackroomsLevelId level, String soundKey, int yLevel, int range);

        void playDistantSound(BackroomsLevelId level, String soundKey);

        void playLevel2Sound(BackroomsLevelId level, String soundKey);

        void syncWarpAngle(BackroomsLevelId level, float warpAngle);

        void syncPoolroomsTimeOfDay(BackroomsLevelId level, float visualTimeOfDay);

        default World bukkitWorld(BackroomsLevelId level) {
            return null;
        }
    }

    public WorldEventScheduler(
            LevelManager levelManager,
            FlickerEngine flickerEngine,
            WorldDayShaderChannel shaderChannel
    ) {
        this(levelManager, flickerEngine, shaderChannel, WorldEventState.INITIAL_DELAY_TICKS);
    }

    public WorldEventScheduler(
            LevelManager levelManager,
            FlickerEngine flickerEngine,
            WorldDayShaderChannel shaderChannel,
            int initialDelayTicks
    ) {
        this(levelManager, flickerEngine, shaderChannel, initialDelayTicks, true);
    }

    public WorldEventScheduler(
            LevelManager levelManager,
            FlickerEngine flickerEngine,
            WorldDayShaderChannel shaderChannel,
            int initialDelayTicks,
            boolean level0PermanentBlackoutLatch
    ) {
        this(
                new BukkitSchedulerAdapter(
                        Objects.requireNonNull(levelManager, "levelManager"),
                        Objects.requireNonNull(flickerEngine, "flickerEngine"),
                        shaderChannel
                ),
                new Random(),
                initialDelayTicks,
                level0PermanentBlackoutLatch
        );
    }

    public WorldEventScheduler(SchedulerAdapter adapter, Random random) {
        this(adapter, random, WorldEventState.INITIAL_DELAY_TICKS, true);
    }

    public WorldEventScheduler(SchedulerAdapter adapter, Random random, int initialDelayTicks) {
        this(adapter, random, initialDelayTicks, true);
    }

    public WorldEventScheduler(
            SchedulerAdapter adapter,
            Random random,
            int initialDelayTicks,
            boolean level0PermanentBlackoutLatch
    ) {
        if (initialDelayTicks < 0) {
            throw new IllegalArgumentException("initialDelayTicks must be >= 0, got " + initialDelayTicks);
        }
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.random = Objects.requireNonNull(random, "random");
        this.initialDelayTicks = initialDelayTicks;
        this.level0PermanentBlackoutLatch = level0PermanentBlackoutLatch;
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            WorldEventState state = new WorldEventState(initialDelayTicks);
            states.put(level, state);
            hosts.put(level, new LevelEventHost(level, state));
        }
        BackroomsEvent.registerLiveHostResolver(this.liveHostResolver);
    }

    public int getInitialDelayTicks() {
        return initialDelayTicks;
    }

    public boolean isLevel0PermanentBlackoutLatch() {
        return level0PermanentBlackoutLatch;
    }

    public void applyConfig(TheBackConfig config) {
        Objects.requireNonNull(config, "config");
        int newInitialDelayTicks = config.events().initialDelayTicks();
        this.initialDelayTicks = newInitialDelayTicks;
        this.level0PermanentBlackoutLatch = config.events().level0PermanentBlackoutLatch();
        for (WorldEventState state : states.values()) {
            if (state.getActiveEvent() == null && state.getTicks() == 0 && state.getDelay() > newInitialDelayTicks) {
                state.setDelay(newInitialDelayTicks);
            }
        }
    }

    public WorldEventState getState(BackroomsLevelId level) {
        Objects.requireNonNull(level, "level");
        WorldEventState state = states.get(level);
        if (state == null) {
            throw new IllegalArgumentException("Not a Backrooms level: " + level);
        }
        return state;
    }

    public boolean isPoolroomsNoon() {
        return getState(BackroomsLevelId.POOLROOMS).isPoolroomsNoon();
    }

    public boolean isLevel2Warping() {
        return getState(BackroomsLevelId.LEVEL2).isWarping();
    }

    public float getLevel2WarpAngle() {
        return getState(BackroomsLevelId.LEVEL2).getWarpAngle();
    }

    public float getPoolroomsVisualTimeOfDay() {
        return getState(BackroomsLevelId.POOLROOMS).getPoolroomsVisualTimeOfDay();
    }

    public int getIntercomCount() {
        return getState(BackroomsLevelId.LEVEL0).getIntercomCount();
    }

    public void setSmilerSpawner(Predicate<World> smilerSpawner) {
        this.smilerSpawner = smilerSpawner;
    }

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stop();
        BackroomsEvent.registerLiveHostResolver(this.liveHostResolver);
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        BukkitTask task = this.tickTask;
        if (task != null) {
            task.cancel();
            this.tickTask = null;
        }
        BackroomsEvent.unregisterLiveHostResolver(this.liveHostResolver);
    }

    private BackroomsEvent.EventHost resolveLiveHost(World world) {
        if (world == null) {
            return null;
        }
        return BackroomsLevelId.byWorld(world)
                .map(hosts::get)
                .orElse(null);
    }

    public void tickAll() {
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            tickLevel(level);
        }
    }

    public void tickLevel(BackroomsLevelId level) {
        if (level == null || !level.isBackrooms()) {
            return;
        }
        if (adapter.playerCount(level) <= 0) {
            return;
        }
        WorldEventState state = states.get(level);
        BackroomsEvent.EventHost host = hosts.get(level);

        state.incrementTicks();

        BackroomsEvent active = state.getActiveEvent();
        if (active == null) {
            int nextDelay = state.getDelay() - 1;
            if (nextDelay > 0) {
                state.setDelay(nextDelay);
            } else {
                state.setDelay(0);
                BackroomsEvent chosen = pickRandomEvent(level, state);
                if (chosen != null) {
                    state.setActiveEvent(chosen);
                    chosen.init(host);
                    state.setTicks(0);
                    state.setDelay(level.nextEventDelay(random));
                }
            }
        } else {
            if (active.duration() <= state.getTicks()) {
                active.finish(host);
                if (active.isDone()) {
                    state.setActiveEvent(null);
                }
            } else {
                active.tick(state.getTicks(), host);
            }
        }

        if (level == BackroomsLevelId.LEVEL2) {
            AllEvents.Level2Warp.advanceWarpTick(state, host);
        }
    }

    /**
     * Immediately finishes any active event in {@code level} and starts the named event, matching
     * upstream {@code EventCommand.setEvent()}.
     */
    public BackroomsEvent triggerEvent(BackroomsLevelId level, String eventName) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(eventName, "eventName");
        Optional<BackroomsEvent> created = AllEvents.createForLevel(level, eventName);
        if (created.isEmpty()) {
            throw new IllegalArgumentException(
                    "Event '" + eventName + "' is not valid for level " + level.levelId());
        }
        return triggerEvent(level, created.get());
    }

    /**
     * Immediately finishes any active event in {@code level} and starts the provided event instance.
     */
    public BackroomsEvent triggerEvent(BackroomsLevelId level, BackroomsEvent next) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(next, "next");
        WorldEventState state = getState(level);
        BackroomsEvent.EventHost host = hosts.get(level);
        BackroomsEvent previous = state.getActiveEvent();
        if (previous != null) {
            previous.finish(host);
        }
        state.setActiveEvent(next);
        next.init(host);
        state.setTicks(0);
        return next;
    }

    private BackroomsEvent pickRandomEvent(BackroomsLevelId level, WorldEventState state) {
        List<String> pool = AllEvents.eventNamesForLevel(level);
        if (pool.isEmpty()) {
            return null;
        }
        BackroomsEvent chosen = createFromPool(level, pool);
        if (level == BackroomsLevelId.LEVEL0 && chosen instanceof AllEvents.LightLevelBlackout) {
            state.incrementBlackoutCount();
            if (state.getBlackoutCount() > 2) {
                while (chosen instanceof AllEvents.LightLevelBlackout) {
                    chosen = createFromPool(level, pool);
                }
            }
        }
        return chosen;
    }

    private BackroomsEvent createFromPool(BackroomsLevelId level, List<String> pool) {
        String name = pool.get(random.nextInt(pool.size()));
        return AllEvents.createForLevel(level, name).orElse(null);
    }

    private final class LevelEventHost implements BackroomsEvent.EventHost {
        private final BackroomsLevelId level;
        private final WorldEventState state;

        private LevelEventHost(BackroomsLevelId level, WorldEventState state) {
            this.level = level;
            this.state = state;
        }

        @Override
        public BackroomsLevelId levelId() {
            return level;
        }

        @Override
        public WorldEventState state() {
            return state;
        }

        @Override
        public RandomGenerator random() {
            return random;
        }

        @Override
        public int playerCount() {
            return adapter.playerCount(level);
        }

        @Override
        public List<Double> playerYPositions() {
            return adapter.playerYPositions(level);
        }

        @Override
        public void setLightState(LightState lightState) {
            adapter.setLightState(level, lightState);
        }

        @Override
        public LightState getLightState() {
            return adapter.getLightState(level);
        }

        @Override
        public void playSound(String soundKey) {
            adapter.playSound(level, soundKey);
        }

        @Override
        public void playSoundWithRandLocation(String soundKey, int yLevel, int range) {
            adapter.playSoundWithRandLocation(level, soundKey, yLevel, range);
        }

        @Override
        public void playDistantSound(String soundKey) {
            adapter.playDistantSound(level, soundKey);
        }

        @Override
        public void playLevel2Sound(String soundKey) {
            adapter.playLevel2Sound(level, soundKey);
        }

        @Override
        public void syncWarpAngle(float warpAngle) {
            adapter.syncWarpAngle(level, warpAngle);
        }

        @Override
        public void syncPoolroomsTimeOfDay(float visualTimeOfDay) {
            adapter.syncPoolroomsTimeOfDay(level, visualTimeOfDay);
        }

        @Override
        public boolean isLevel0PermanentBlackoutLatch() {
            return level0PermanentBlackoutLatch;
        }

        @Override
        public boolean attemptSmilerSpawn() {
            Predicate<World> spawner = smilerSpawner;
            if (spawner == null) {
                return false;
            }
            World world = adapter.bukkitWorld(level);
            if (world == null) {
                return false;
            }
            return spawner.test(world);
        }

        @Override
        public World bukkitWorld() {
            return adapter.bukkitWorld(level);
        }
    }

    /**
     * Live Paper/Bukkit adapter wired to {@link LevelManager}, {@link FlickerEngine}, and
     * {@link WorldDayShaderChannel}.
     */
    public static final class BukkitSchedulerAdapter implements SchedulerAdapter {
        private final LevelManager levelManager;
        private final FlickerEngine flickerEngine;
        private final WorldDayShaderChannel shaderChannel;

        public BukkitSchedulerAdapter(
                LevelManager levelManager,
                FlickerEngine flickerEngine,
                WorldDayShaderChannel shaderChannel
        ) {
            this.levelManager = Objects.requireNonNull(levelManager, "levelManager");
            this.flickerEngine = Objects.requireNonNull(flickerEngine, "flickerEngine");
            this.shaderChannel = shaderChannel;
        }

        @Override
        public int playerCount(BackroomsLevelId level) {
            World world = levelManager.getWorld(level);
            return world != null ? world.getPlayers().size() : 0;
        }

        @Override
        public List<Double> playerYPositions(BackroomsLevelId level) {
            World world = levelManager.getWorld(level);
            if (world == null) {
                return List.of();
            }
            List<Player> players = world.getPlayers();
            List<Double> ys = new ArrayList<>(players.size());
            for (Player player : players) {
                ys.add(player.getLocation().getY());
            }
            return ys;
        }

        @Override
        public void setLightState(BackroomsLevelId level, LightState state) {
            flickerEngine.setLightState(level, state);
        }

        @Override
        public LightState getLightState(BackroomsLevelId level) {
            return flickerEngine.getLightState(level);
        }

        @Override
        public void playSound(BackroomsLevelId level, String soundKey) {
            EventSounds.playSound(levelManager.getWorld(level), soundKey);
        }

        @Override
        public void playSoundWithRandLocation(BackroomsLevelId level, String soundKey, int yLevel, int range) {
            EventSounds.playSoundWithRandLocation(levelManager.getWorld(level), soundKey, yLevel, range);
        }

        @Override
        public void playDistantSound(BackroomsLevelId level, String soundKey) {
            EventSounds.playDistantSound(levelManager.getWorld(level), soundKey);
        }

        @Override
        public void playLevel2Sound(BackroomsLevelId level, String soundKey) {
            EventSounds.playLevel2Sound(levelManager.getWorld(level), soundKey);
        }

        @Override
        public void syncWarpAngle(BackroomsLevelId level, float warpAngle) {
            if (shaderChannel == null) {
                return;
            }
            World world = levelManager.getWorld(level);
            if (world == null) {
                return;
            }
            for (Player player : world.getPlayers()) {
                shaderChannel.update(player, s -> s.warpAngle(warpAngle));
            }
        }

        @Override
        public void syncPoolroomsTimeOfDay(BackroomsLevelId level, float visualTimeOfDay) {
            if (shaderChannel == null) {
                return;
            }
            World world = levelManager.getWorld(level);
            if (world == null) {
                return;
            }
            for (Player player : world.getPlayers()) {
                shaderChannel.update(player, s -> s.poolroomsTimeOfDay(visualTimeOfDay));
            }
        }

        @Override
        public World bukkitWorld(BackroomsLevelId level) {
            return levelManager.getWorld(level);
        }
    }
}
