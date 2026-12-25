package com.theback.events;

import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;

/**
 * Base contract for all Backrooms scheduled world events.
 *
 * <p>Mirrors upstream {@code com.sp.world.events.AbstractEvent} with both Bukkit {@link World}
 * entrypoints and an {@link EventHost} overload so all 12 events execute deterministically in JUnit
 * without a live CraftBukkit server.
 */
public abstract class BackroomsEvent {
    @FunctionalInterface
    interface LiveHostResolver {
        EventHost resolve(World world);
    }

    private static final AtomicReference<LiveHostResolver> LIVE_HOST_RESOLVER = new AtomicReference<>();

    private boolean done;
    private EventHost cachedFallbackHost;
    private World cachedFallbackWorld;

    static void registerLiveHostResolver(LiveHostResolver resolver) {
        LIVE_HOST_RESOLVER.set(resolver);
    }

    static void unregisterLiveHostResolver(LiveHostResolver resolver) {
        LIVE_HOST_RESOLVER.compareAndSet(resolver, null);
    }

    public final void init(World world) {
        init(resolveHost(world));
    }

    public final void tick(int ticks, World world) {
        tick(ticks, resolveHost(world));
    }

    public final void finish(World world) {
        finish(resolveHost(world));
    }

    public abstract void init(EventHost host);

    public void tick(int ticks, EventHost host) {
    }

    public void finish(EventHost host) {
        this.done = true;
    }

    public abstract int duration();

    public boolean isDone() {
        return this.done;
    }

    protected final void markDone() {
        this.done = true;
    }

    /**
     * Execution context supplied by {@link WorldEventScheduler} (or test harnesses) to decouple
     * event logic from live CraftBukkit state.
     */
    public interface EventHost {
        BackroomsLevelId levelId();

        WorldEventState state();

        RandomGenerator random();

        int playerCount();

        List<Double> playerYPositions();

        void setLightState(LightState state);

        LightState getLightState();

        void playSound(String soundKey);

        void playSoundWithRandLocation(String soundKey, int yLevel, int range);

        void playDistantSound(String soundKey);

        void playLevel2Sound(String soundKey);

        void syncWarpAngle(float warpAngle);

        void syncPoolroomsTimeOfDay(float visualTimeOfDay);

        default boolean isLevel0PermanentBlackoutLatch() {
            return true;
        }

        default boolean attemptSmilerSpawn() {
            return false;
        }

        default World bukkitWorld() {
            return null;
        }
    }

    private EventHost resolveHost(World world) {
        LiveHostResolver resolver = LIVE_HOST_RESOLVER.get();
        if (resolver != null) {
            EventHost live = resolver.resolve(world);
            if (live != null) {
                return live;
            }
        }
        if (cachedFallbackHost == null || cachedFallbackWorld != world) {
            cachedFallbackWorld = world;
            cachedFallbackHost = fallbackHost(world);
        }
        return cachedFallbackHost;
    }

    private static EventHost fallbackHost(World world) {
        BackroomsLevelId levelId = BackroomsLevelId.byWorld(world).orElse(BackroomsLevelId.OVERWORLD);
        WorldEventState ephemeralState = new WorldEventState();
        return new FallbackWorldEventHost(world, levelId, ephemeralState);
    }

    private static final class FallbackWorldEventHost implements EventHost {
        private final World world;
        private final BackroomsLevelId levelId;
        private final WorldEventState state;
        private LightState lightState = LightState.ON;

        private FallbackWorldEventHost(World world, BackroomsLevelId levelId, WorldEventState state) {
            this.world = world;
            this.levelId = Objects.requireNonNull(levelId, "levelId");
            this.state = Objects.requireNonNull(state, "state");
        }

        @Override
        public BackroomsLevelId levelId() {
            return levelId;
        }

        @Override
        public WorldEventState state() {
            return state;
        }

        @Override
        public RandomGenerator random() {
            return ThreadLocalRandom.current();
        }

        @Override
        public int playerCount() {
            return world != null ? world.getPlayers().size() : 0;
        }

        @Override
        public List<Double> playerYPositions() {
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
        public void setLightState(LightState state) {
            if (state != null) {
                this.lightState = state;
            }
        }

        @Override
        public LightState getLightState() {
            return lightState;
        }

        @Override
        public void playSound(String soundKey) {
            if (world != null) {
                EventSounds.playSound(world, soundKey);
            }
        }

        @Override
        public void playSoundWithRandLocation(String soundKey, int yLevel, int range) {
            if (world != null) {
                EventSounds.playSoundWithRandLocation(world, soundKey, yLevel, range);
            }
        }

        @Override
        public void playDistantSound(String soundKey) {
            if (world != null) {
                EventSounds.playDistantSound(world, soundKey);
            }
        }

        @Override
        public void playLevel2Sound(String soundKey) {
            if (world != null) {
                EventSounds.playLevel2Sound(world, soundKey);
            }
        }

        @Override
        public void syncWarpAngle(float warpAngle) {
        }

        @Override
        public void syncPoolroomsTimeOfDay(float visualTimeOfDay) {
        }

        @Override
        public World bukkitWorld() {
            return world;
        }
    }
}
