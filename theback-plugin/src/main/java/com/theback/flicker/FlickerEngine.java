package com.theback.flicker;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierDefinition.ItemEntry;
import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.DisplayChunkIndex;
import com.theback.config.TheBackConfig;
import com.theback.flicker.FixtureIndex.FixtureRecord;
import com.theback.level.BackroomsLevelId;
import com.theback.light.LightLeaseRegistry;
import com.theback.shader.WorldDayShaderChannel;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Chunk-scoped Backrooms lighting & flicker simulation engine matching exact upstream
 * per-fixture semantics:
 * <ul>
 *     <li>{@link FixtureType#FLUORESCENT}: {@code randInt ∈ [1..5]}; permanent blackout latch
 *         when {@code level0-permanent-blackout-latch=true}; {@code OFF} turns off; {@code FLICKER}
 *         (when {@code !blackout}) turns off then sets {@code on = rng.nextBoolean()} when
 *         {@code ticks % randInt == 0}; leases {@code level=15} at {@code pos.down()} for leaders
 *         only; emits {@code theback:light_blink} ({@code dist=20, vol=0.1f, pitch=0.9..1.1f}).</li>
 *     <li>{@link FixtureType#THIN_FLUORESCENT}: {@code randInt ∈ [1..7]}; blackout recovers on
 *         {@code ON}; {@code OFF} stays {@code ON}; {@code FLICKER} rolls {@code 1..2 == 1} when
 *         {@code ticks % randInt == 0}; leases {@code level=14} in own block for leaders only;
 *         emits {@code theback:light_blink} ({@code dist=15, vol=0.2f, pitch=0.9..1.1f}).</li>
 *     <li>{@link FixtureType#TINY_FLUORESCENT}: always {@code ON}; leases {@code level=12} in own
 *         block.</li>
 *     <li>{@link FixtureType#EMERGENCY_LIGHT}: leases {@code level=3..8} when {@code red_light=true}
 *         and {@code level=9} when {@code red_light=false}; adjacent redstone powers ON immediately
 *         ({@code 0t}) and schedules OFF after exactly {@code 4} ticks.</li>
 *     <li>{@link FixtureType#CEILING_LIGHT}: always {@code ON}; leases {@code level=10} in own
 *         block.</li>
 * </ul>
 */
public final class FlickerEngine implements Listener {
    public static final Key LIGHT_BLINK_SOUND_KEY = Key.key("theback", "light_blink");
    public static final double FLUORESCENT_BLINK_DISTANCE = 20.0;
    public static final float FLUORESCENT_BLINK_VOLUME = 0.1f;
    public static final double THIN_BLINK_DISTANCE = 15.0;
    public static final float THIN_BLINK_VOLUME = 0.2f;
    public static final int EMERGENCY_REDSTONE_OFF_DELAY_TICKS = 4;

    private static final int WORLD_COUNT = BackroomsLevelId.values().length;
    private static final long[] EMPTY_LONG_ARRAY = new long[0];

    public record PlayerChunkRef(String worldKey, int chunkX, int chunkZ) {
        public PlayerChunkRef {
            Objects.requireNonNull(worldKey, "worldKey");
        }
    }

    /**
     * Abstraction over world mutation, sound playback, redstone queries, and shader sync so
     * {@link FlickerEngine} is 100% unit-testable without CraftBukkit.
     */
    public interface FixtureWorldAdapter {
        void setBlockCarrierState(String worldKey, int x, int y, int z, int stateId);

        void setDisplayModelState(String worldKey, int x, int y, int z, int stateId);

        void emitLightBlink(String worldKey, int x, int y, int z, double maxDistance, float volume, float pitch);

        boolean isAdjacentRedstonePowered(String worldKey, int x, int y, int z);

        List<PlayerChunkRef> getOnlinePlayers();

        void syncWorldLightState(String worldKey, LightState state);

        default void syncLatchedLights(String worldKey, int chunkX, int chunkZ, long[] packedPositions) {}
    }

    private final FixtureIndex fixtureIndex;
    private final LightLeaseRegistry lightLeaseRegistry;
    private final FixtureWorldAdapter adapter;
    private final RandomGenerator rng;
    private final WorldDayShaderChannel shaderChannel;

    private final LightState[] levelStates = new LightState[WORLD_COUNT];
    private final Map<String, BackroomsLevelId> levelByWorldKey = new HashMap<>();
    private final List<FixtureRecord> pendingEmergencyOff = new ArrayList<>();
    private final Map<String, Set<Long>> activeChunkScratch = new HashMap<>();
    private final Set<FixtureRecord> advancedLeadersThisTick = new HashSet<>();

    private volatile int activeRadiusChunks;
    private volatile boolean level0PermanentBlackoutLatch;
    private int currentTick;
    private BukkitTask tickTask;

    public FlickerEngine(
            CarrierRegistry carrierRegistry,
            LightLeaseRegistry lightLeaseRegistry,
            WorldDayShaderChannel shaderChannel,
            TheBackConfig config
    ) {
        this(
                new FixtureIndex(carrierRegistry),
                lightLeaseRegistry,
                new BukkitFixtureWorldAdapter(carrierRegistry, shaderChannel),
                config,
                ThreadLocalRandom.current(),
                shaderChannel
        );
    }

    public FlickerEngine(
            FixtureIndex fixtureIndex,
            LightLeaseRegistry lightLeaseRegistry,
            FixtureWorldAdapter adapter,
            TheBackConfig config,
            RandomGenerator rng
    ) {
        this(fixtureIndex, lightLeaseRegistry, adapter, config, rng, null);
    }

    FlickerEngine(
            FixtureIndex fixtureIndex,
            LightLeaseRegistry lightLeaseRegistry,
            FixtureWorldAdapter adapter,
            TheBackConfig config,
            RandomGenerator rng,
            WorldDayShaderChannel shaderChannel
    ) {
        this.fixtureIndex = Objects.requireNonNull(fixtureIndex, "fixtureIndex");
        this.lightLeaseRegistry = Objects.requireNonNull(lightLeaseRegistry, "lightLeaseRegistry");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.rng = Objects.requireNonNull(rng, "rng");
        this.shaderChannel = shaderChannel;

        for (int i = 0; i < WORLD_COUNT; i++) {
            levelStates[i] = LightState.ON;
        }
        for (BackroomsLevelId id : BackroomsLevelId.values()) {
            levelByWorldKey.put(id.worldKey(), id);
        }

        if (config != null) {
            applyConfig(config);
        } else {
            this.activeRadiusChunks = 6;
            this.level0PermanentBlackoutLatch = true;
        }
    }

    public void applyConfig(TheBackConfig config) {
        Objects.requireNonNull(config, "config");
        this.activeRadiusChunks = Math.max(1, config.mechanics().flickerActiveRadiusChunks());
        this.level0PermanentBlackoutLatch = config.events().level0PermanentBlackoutLatch();
    }

    public FixtureIndex getFixtureIndex() {
        return fixtureIndex;
    }

    public void setLightState(BackroomsLevelId level, LightState state) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(state, "state");
        levelStates[level.ordinal()] = state;
        adapter.syncWorldLightState(level.worldKey(), state);
    }

    public LightState getLightState(BackroomsLevelId level) {
        Objects.requireNonNull(level, "level");
        return levelStates[level.ordinal()];
    }

    public int getCurrentTick() {
        return currentTick;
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
     * Returns the nearest lit fixture of the given {@code type} within {@code maxDist} blocks of
     * {@code location}, or {@link Optional#empty()} if none match.
     */
    public Optional<FixtureRecord> getNearestLitFixture(Location location, FixtureType type, double maxDist) {
        if (location == null || location.getWorld() == null || type == null || maxDist < 0.0) {
            return Optional.empty();
        }
        World world = location.getWorld();
        NamespacedKey key = world.getKey();
        String worldKey = key != null ? key.asString() : world.getName();
        return getNearestLitFixture(worldKey, location.getX(), location.getY(), location.getZ(), type, maxDist);
    }

    public Optional<FixtureRecord> getNearestLitFixture(
            String worldKey,
            double x,
            double y,
            double z,
            FixtureType type,
            double maxDist
    ) {
        if (worldKey == null || type == null || maxDist < 0.0) {
            return Optional.empty();
        }
        int centerChunkX = ((int) Math.floor(x)) >> 4;
        int centerChunkZ = ((int) Math.floor(z)) >> 4;
        int chunkRadius = ((int) Math.ceil(maxDist)) >> 4;
        if ((chunkRadius << 4) < maxDist) {
            chunkRadius++;
        }
        double bestDistSq = maxDist * maxDist;
        FixtureRecord best = null;

        for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
            for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
                FixtureRecord[] arr = fixtureIndex.getChunkFixtureArray(worldKey, centerChunkX + dx, centerChunkZ + dz);
                for (int i = 0; i < arr.length; i++) {
                    FixtureRecord rec = arr[i];
                    if (rec.type != type || !rec.isLit()) {
                        continue;
                    }
                    double rx = (rec.x + 0.5) - x;
                    double ry = (rec.y + 0.5) - y;
                    double rz = (rec.z + 0.5) - z;
                    double dSq = rx * rx + ry * ry + rz * rz;
                    if (dSq <= bestDistSq) {
                        bestDistSq = dSq;
                        best = rec;
                    }
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Advances the simulation by 1 server tick:
     * <ol>
     *     <li>Processes any {@link FixtureType#EMERGENCY_LIGHT} scheduled 4-tick OFF timers.</li>
     *     <li>Ticks fixtures strictly within {@code flickerActiveRadiusChunks} of online players.</li>
     * </ol>
     */
    public void tick() {
        currentTick++;
        advancedLeadersThisTick.clear();
        processPendingEmergencyOff();

        List<PlayerChunkRef> players = adapter.getOnlinePlayers();
        if (players == null || players.isEmpty()) {
            return;
        }

        int radius = this.activeRadiusChunks;
        int playerCount = players.size();

        if (playerCount == 1) {
            // Fast path: zero dedup allocations for a single player.
            PlayerChunkRef p = players.get(0);
            BackroomsLevelId level = levelByWorldKey.get(p.worldKey());
            if (level == null || !level.isBackrooms()) {
                return;
            }
            LightState state = levelStates[level.ordinal()];
            boolean permanentLatch = (level == BackroomsLevelId.LEVEL0) && level0PermanentBlackoutLatch;
            String worldKey = p.worldKey();
            int cx = p.chunkX();
            int cz = p.chunkZ();
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    FixtureRecord[] arr = fixtureIndex.getChunkFixtureArray(worldKey, cx + dx, cz + dz);
                    if (arr.length > 0) {
                        tickChunkArray(arr, state, permanentLatch);
                    }
                }
            }
            return;
        }

        // Multi-player path: reuse per-world dedup sets so overlapping chunks tick exactly once.
        for (Set<Long> set : activeChunkScratch.values()) {
            set.clear();
        }
        for (int i = 0; i < playerCount; i++) {
            PlayerChunkRef p = players.get(i);
            BackroomsLevelId level = levelByWorldKey.get(p.worldKey());
            if (level == null || !level.isBackrooms()) {
                continue;
            }
            Set<Long> seen = activeChunkScratch.computeIfAbsent(p.worldKey(), k -> new HashSet<>());
            int cx = p.chunkX();
            int cz = p.chunkZ();
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    seen.add(FixtureIndex.packChunkKey(cx + dx, cz + dz));
                }
            }
        }
        for (Map.Entry<String, Set<Long>> entry : activeChunkScratch.entrySet()) {
            Set<Long> chunks = entry.getValue();
            if (chunks.isEmpty()) {
                continue;
            }
            String worldKey = entry.getKey();
            BackroomsLevelId level = levelByWorldKey.get(worldKey);
            if (level == null || !level.isBackrooms()) {
                continue;
            }
            LightState state = levelStates[level.ordinal()];
            boolean permanentLatch = (level == BackroomsLevelId.LEVEL0) && level0PermanentBlackoutLatch;
            for (Long chunkKey : chunks) {
                FixtureRecord[] arr = fixtureIndex.getChunkFixtureArrayByKey(worldKey, chunkKey);
                if (arr.length > 0) {
                    tickChunkArray(arr, state, permanentLatch);
                }
            }
        }
    }

    private void tickChunkArray(FixtureRecord[] arr, LightState state, boolean permanentLatch) {
        // First pass: tick non-copy leaders and standalone fixtures.
        int followerCount = 0;
        boolean latchDirty = false;
        for (int i = 0; i < arr.length; i++) {
            FixtureRecord rec = arr[i];
            if (rec.copy && rec.copyLeader != null) {
                followerCount++;
                continue;
            }
            if ((rec.type == FixtureType.FLUORESCENT || rec.type == FixtureType.THIN_FLUORESCENT)
                    && !advancedLeadersThisTick.add(rec)) {
                continue;
            }
            if (tickSingleFixture(rec, state, permanentLatch)) {
                latchDirty = true;
            }
        }
        if (followerCount > 0) {
            // Second pass: synchronize copy followers to their resolved root leader (no lease, no sound).
            for (int i = 0; i < arr.length; i++) {
                FixtureRecord rec = arr[i];
                if (!rec.copy || rec.copyLeader == null) {
                    continue;
                }
                FixtureRecord leader = resolveAndAdvanceLeader(rec, state, permanentLatch);
                if (leader == null) {
                    continue;
                }
                if (tickCopyFollower(rec, leader, permanentLatch)) {
                    latchDirty = true;
                }
            }
        }
        if (latchDirty) {
            persistChunkLatchedLights(arr, state, permanentLatch);
        }
    }

    private FixtureRecord resolveAndAdvanceLeader(
            FixtureRecord follower,
            LightState state,
            boolean permanentLatch
    ) {
        FixtureRecord current = follower.copySource != null ? follower.copySource : follower.copyLeader;
        if (current == null) {
            return null;
        }
        int guard = 0;
        Set<FixtureRecord> visited = null;
        while (current.copySource != null && current.copySource != current && guard++ < 4096) {
            FixtureRecord next = current.copySource;
            if (next == follower) {
                break;
            }
            if (guard > 16) {
                if (visited == null) {
                    visited = new HashSet<>();
                    visited.add(follower);
                }
                if (!visited.add(current)) {
                    break;
                }
            }
            current = next;
        }
        FixtureRecord leader = current;
        if (fixtureIndex.getFixtureAt(leader.worldKey, leader.x, leader.y, leader.z) != leader) {
            return null;
        }
        if (leader != follower && advancedLeadersThisTick.add(leader)) {
            if (tickSingleFixture(leader, state, permanentLatch)) {
                FixtureRecord[] leaderChunk = fixtureIndex.getChunkFixtureArrayByKey(leader.worldKey, leader.chunkKey);
                if (leaderChunk.length > 0) {
                    persistChunkLatchedLights(leaderChunk, state, permanentLatch);
                }
            }
        }
        return leader;
    }

    private boolean tickSingleFixture(FixtureRecord rec, LightState state, boolean permanentLatch) {
        // If a fixture just transitioned from copy follower to standalone/leader, clear copy flag cache.
        rec.lastAppliedCopy = false;

        return switch (rec.type) {
            case FLUORESCENT -> tickFluorescentLeader(rec, state, permanentLatch);
            case THIN_FLUORESCENT -> {
                tickThinFluorescentLeader(rec, state);
                yield false;
            }
            case TINY_FLUORESCENT, CEILING_LIGHT -> {
                syncAlwaysOnDisplay(rec);
                yield false;
            }
            case EMERGENCY_LIGHT -> {
                syncEmergencyLight(rec);
                yield false;
            }
        };
    }

    private boolean tickFluorescentLeader(FixtureRecord rec, LightState state, boolean permanentLatch) {
        int ticks = rec.ticks + 1;
        boolean prevOn = rec.on;
        boolean prevBlackout = rec.blackout;
        boolean on = prevOn;
        boolean blackout = prevBlackout;

        if (state == LightState.BLACKOUT) {
            blackout = true;
            on = false;
        } else if (state == LightState.OFF) {
            if (!permanentLatch) {
                blackout = false;
            }
            on = false;
        } else if (state == LightState.FLICKER) {
            if (!permanentLatch) {
                blackout = false;
            }
            on = false;
            if (!blackout && (ticks % rec.randInt == 0)) {
                on = rng.nextBoolean();
            }
        } else {
            // LightState.ON
            if (!permanentLatch) {
                blackout = false;
            }
            if (!blackout) {
                on = true;
            } else {
                on = false;
            }
        }

        if (ticks > 100) {
            ticks = 1;
        }
        rec.ticks = ticks;
        rec.prevOn = prevOn;
        rec.on = on;
        rec.blackout = blackout;

        boolean effectiveLit = on && !blackout;
        if (!rec.initialized || effectiveLit != rec.lastAppliedOn) {
            rec.lastAppliedOn = effectiveLit;
            int targetStateId = effectiveLit ? rec.litStateId : rec.unlitStateId;
            if (targetStateId > 0) {
                adapter.setBlockCarrierState(rec.worldKey, rec.x, rec.y, rec.z, targetStateId);
            }
        }

        int desiredLease = effectiveLit ? rec.litLeaseLevel : 0;
        if (!rec.initialized || desiredLease != rec.lastAppliedLeaseLevel) {
            updateLease(rec, desiredLease);
        }

        if (rec.initialized && prevOn != on) {
            float pitch = 0.9f + rng.nextFloat() * 0.2f;
            adapter.emitLightBlink(
                    rec.worldKey, rec.x, rec.y, rec.z,
                    FLUORESCENT_BLINK_DISTANCE, FLUORESCENT_BLINK_VOLUME, pitch
            );
        }
        rec.initialized = true;
        return prevBlackout != blackout;
    }

    private void persistChunkLatchedLights(FixtureRecord[] arr, LightState state, boolean permanentLatch) {
        if (arr.length == 0) {
            return;
        }
        FixtureRecord first = arr[0];
        if (!BackroomsLevelId.LEVEL0.worldKey().equals(first.worldKey)) {
            return;
        }
        int chunkX = first.x >> 4;
        int chunkZ = first.z >> 4;
        if (permanentLatch) {
            adapter.syncLatchedLights(first.worldKey, chunkX, chunkZ, collectLatchedPositions(arr));
        } else if (state != LightState.BLACKOUT) {
            adapter.syncLatchedLights(first.worldKey, chunkX, chunkZ, EMPTY_LONG_ARRAY);
        }
    }

    private static long[] collectLatchedPositions(FixtureRecord[] arr) {
        int count = 0;
        for (int i = 0; i < arr.length; i++) {
            FixtureRecord rec = arr[i];
            if (rec.type == FixtureType.FLUORESCENT && rec.blackout) {
                count++;
            }
        }
        if (count == 0) {
            return EMPTY_LONG_ARRAY;
        }
        long[] packed = new long[count];
        int idx = 0;
        for (int i = 0; i < arr.length; i++) {
            FixtureRecord rec = arr[i];
            if (rec.type == FixtureType.FLUORESCENT && rec.blackout) {
                packed[idx++] = FixtureIndex.packBlockPos(rec.x, rec.y, rec.z);
            }
        }
        return packed;
    }

    private static long[] collectLatchedPositions(List<FixtureRecord> records) {
        int count = 0;
        for (int i = 0; i < records.size(); i++) {
            FixtureRecord rec = records.get(i);
            if (rec.type == FixtureType.FLUORESCENT && rec.blackout) {
                count++;
            }
        }
        if (count == 0) {
            return EMPTY_LONG_ARRAY;
        }
        long[] packed = new long[count];
        int idx = 0;
        for (int i = 0; i < records.size(); i++) {
            FixtureRecord rec = records.get(i);
            if (rec.type == FixtureType.FLUORESCENT && rec.blackout) {
                packed[idx++] = FixtureIndex.packBlockPos(rec.x, rec.y, rec.z);
            }
        }
        return packed;
    }

    private void tickThinFluorescentLeader(FixtureRecord rec, LightState state) {
        int ticks = rec.ticks + 1;
        boolean prevOn = rec.on;
        boolean on = prevOn;
        boolean blackout;

        if (state == LightState.BLACKOUT) {
            blackout = true;
            on = false;
        } else if (state == LightState.FLICKER) {
            blackout = false;
            if (ticks % rec.randInt == 0) {
                // Exact upstream parity: random.nextBetween(1, 2) == 1
                on = (rng.nextInt(1, 3) == 1);
            }
        } else {
            // LightState.ON and LightState.OFF both stay ON (ThinFluorescentLightBlockEntity.java:90-121)
            blackout = false;
            on = true;
        }

        if (ticks > 100) {
            ticks = 1;
        }
        rec.ticks = ticks;
        rec.prevOn = prevOn;
        rec.on = on;
        rec.blackout = blackout;

        boolean effectiveLit = on && !blackout;
        if (!rec.initialized || effectiveLit != rec.lastAppliedOn) {
            rec.lastAppliedOn = effectiveLit;
            int targetStateId = effectiveLit ? rec.litStateId : rec.unlitStateId;
            if (targetStateId > 0) {
                adapter.setDisplayModelState(rec.worldKey, rec.x, rec.y, rec.z, targetStateId);
            }
        }

        int desiredLease = effectiveLit ? rec.litLeaseLevel : 0;
        if (!rec.initialized || desiredLease != rec.lastAppliedLeaseLevel) {
            updateLease(rec, desiredLease);
        }

        if (rec.initialized && prevOn != on) {
            float pitch = 0.9f + rng.nextFloat() * 0.2f;
            adapter.emitLightBlink(
                    rec.worldKey, rec.x, rec.y, rec.z,
                    THIN_BLINK_DISTANCE, THIN_BLINK_VOLUME, pitch
            );
        }
        rec.initialized = true;
    }

    private boolean tickCopyFollower(FixtureRecord rec, FixtureRecord leader, boolean permanentLatch) {
        boolean prevBlackout = rec.blackout;
        boolean preserveLatchedBlackout = permanentLatch
                && rec.type == FixtureType.FLUORESCENT
                && prevBlackout;

        boolean targetOn = !preserveLatchedBlackout && leader.on;
        boolean targetBlackout = preserveLatchedBlackout || leader.blackout;
        boolean effectiveLit = targetOn && !targetBlackout;
        rec.prevOn = rec.on;
        rec.on = targetOn;
        rec.blackout = targetBlackout;

        // Release any stale lease if this fixture was previously a standalone leader.
        if (rec.lastAppliedLeaseLevel != 0) {
            updateLease(rec, 0);
        }

        if (!rec.initialized || effectiveLit != rec.lastAppliedOn || !rec.lastAppliedCopy) {
            rec.lastAppliedOn = effectiveLit;
            rec.lastAppliedCopy = true;
            int targetStateId = effectiveLit ? rec.litStateId : rec.unlitStateId;
            if (targetStateId > 0) {
                if (rec.type == FixtureType.FLUORESCENT) {
                    adapter.setBlockCarrierState(rec.worldKey, rec.x, rec.y, rec.z, targetStateId);
                } else {
                    adapter.setDisplayModelState(rec.worldKey, rec.x, rec.y, rec.z, targetStateId);
                }
            }
        }
        rec.initialized = true;
        return prevBlackout != rec.blackout;
    }

    private void syncAlwaysOnDisplay(FixtureRecord rec) {
        rec.on = true;
        rec.blackout = false;
        if (!rec.initialized || !rec.lastAppliedOn) {
            rec.lastAppliedOn = true;
            if (rec.litStateId > 0) {
                adapter.setDisplayModelState(rec.worldKey, rec.x, rec.y, rec.z, rec.litStateId);
            }
        }
        if (!rec.initialized || rec.lastAppliedLeaseLevel != rec.litLeaseLevel) {
            updateLease(rec, rec.litLeaseLevel);
        }
        rec.initialized = true;
    }

    private void syncEmergencyLight(FixtureRecord rec) {
        boolean isRed = rec.on;
        if (!rec.initialized || isRed != rec.lastAppliedOn) {
            rec.lastAppliedOn = isRed;
            int targetStateId = isRed ? rec.litStateId : rec.unlitStateId;
            if (targetStateId > 0) {
                adapter.setDisplayModelState(rec.worldKey, rec.x, rec.y, rec.z, targetStateId);
            }
        }
        int desiredLease = isRed ? rec.litLeaseLevel : rec.unlitLeaseLevel;
        if (!rec.initialized || desiredLease != rec.lastAppliedLeaseLevel) {
            updateLease(rec, desiredLease);
        }
        rec.initialized = true;
    }

    private void updateLease(FixtureRecord rec, int desiredLeaseLevel) {
        if (desiredLeaseLevel > 0) {
            if (lightLeaseRegistry.acquire(rec.leaseKey, rec.leaseOwner, desiredLeaseLevel)) {
                rec.lastAppliedLeaseLevel = desiredLeaseLevel;
            }
        } else {
            lightLeaseRegistry.release(rec.leaseKey, rec.leaseOwner);
            rec.lastAppliedLeaseLevel = 0;
        }
    }

    /**
     * Handles an adjacent redstone power state change affecting any {@link FixtureType#EMERGENCY_LIGHT}
     * orthogonally adjacent to {@code (sourceX, sourceY, sourceZ)}.
     * <ul>
     *     <li>Powering ON sets {@code red_light = true} immediately ({@code 0t}) and cancels any pending OFF timer.</li>
     *     <li>Removing power schedules {@code red_light = false} after exactly {@code 4} ticks.</li>
     * </ul>
     */
    public void onAdjacentPowerChanged(String worldKey, int sourceX, int sourceY, int sourceZ, boolean powered) {
        List<FixtureRecord> adjacent = fixtureIndex.getEmergencyLightsAdjacentTo(worldKey, sourceX, sourceY, sourceZ);
        if (adjacent.isEmpty()) {
            return;
        }
        for (int i = 0; i < adjacent.size(); i++) {
            applyEmergencyPowerSignal(adjacent.get(i), powered);
        }
    }

    /**
     * Re-evaluates redstone power for any {@link FixtureType#EMERGENCY_LIGHT} orthogonally adjacent
     * to {@code (sourceX, sourceY, sourceZ)} by querying {@link FixtureWorldAdapter#isAdjacentRedstonePowered}.
     */
    public void onAdjacentPowerChanged(String worldKey, int sourceX, int sourceY, int sourceZ) {
        List<FixtureRecord> adjacent = fixtureIndex.getEmergencyLightsAdjacentTo(worldKey, sourceX, sourceY, sourceZ);
        if (adjacent.isEmpty()) {
            return;
        }
        for (int i = 0; i < adjacent.size(); i++) {
            FixtureRecord rec = adjacent.get(i);
            boolean powered = adapter.isAdjacentRedstonePowered(rec.worldKey, rec.x, rec.y, rec.z);
            applyEmergencyPowerSignal(rec, powered);
        }
    }

    private void applyEmergencyPowerSignal(FixtureRecord rec, boolean powered) {
        if (powered) {
            if (rec.redstoneOffDueTick != -1) {
                rec.redstoneOffDueTick = -1;
                pendingEmergencyOff.remove(rec);
            }
            if (!rec.on || !rec.initialized) {
                rec.prevOn = rec.on;
                rec.on = true;
                syncEmergencyLight(rec);
            }
        } else {
            if (rec.on && rec.redstoneOffDueTick == -1) {
                rec.redstoneOffDueTick = currentTick + EMERGENCY_REDSTONE_OFF_DELAY_TICKS;
                pendingEmergencyOff.add(rec);
            } else if (!rec.initialized) {
                syncEmergencyLight(rec);
            }
        }
    }

    private void processPendingEmergencyOff() {
        if (pendingEmergencyOff.isEmpty()) {
            return;
        }
        for (int i = pendingEmergencyOff.size() - 1; i >= 0; i--) {
            FixtureRecord rec = pendingEmergencyOff.get(i);
            if (rec.redstoneOffDueTick < 0) {
                pendingEmergencyOff.remove(i);
                continue;
            }
            if (currentTick < rec.redstoneOffDueTick) {
                continue;
            }
            pendingEmergencyOff.remove(i);
            rec.redstoneOffDueTick = -1;
            if (rec.on && !adapter.isAdjacentRedstonePowered(rec.worldKey, rec.x, rec.y, rec.z)) {
                rec.prevOn = rec.on;
                rec.on = false;
                syncEmergencyLight(rec);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        syncPlayerLightState(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        syncPlayerLightState(event.getPlayer());
    }

    private void syncPlayerLightState(Player player) {
        if (shaderChannel == null) {
            return;
        }
        Optional<BackroomsLevelId> levelOpt = BackroomsLevelId.byWorld(player.getWorld());
        int code = (levelOpt.isPresent() && levelOpt.get().isBackrooms())
                ? levelStates[levelOpt.get().ordinal()].code()
                : LightState.ON.code();
        shaderChannel.update(player, s -> s.lightState(code));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        World world = chunk.getWorld();
        if (!BackroomsLevelId.isBackroomsWorld(world)) {
            return;
        }
        fixtureIndex.hydrateChunk(chunk);
        NamespacedKey key = world.getKey();
        String worldKey = key != null ? key.asString() : world.getName();
        reconcileHydratedEmergencyLights(worldKey, chunk.getX(), chunk.getZ());
    }

    void reconcileHydratedEmergencyLights(String worldKey, int chunkX, int chunkZ) {
        FixtureRecord[] arr = fixtureIndex.getChunkFixtureArray(worldKey, chunkX, chunkZ);
        for (int i = 0; i < arr.length; i++) {
            FixtureRecord rec = arr[i];
            if (rec.type != FixtureType.EMERGENCY_LIGHT) {
                continue;
            }
            boolean powered = adapter.isAdjacentRedstonePowered(rec.worldKey, rec.x, rec.y, rec.z);
            if (powered) {
                applyEmergencyPowerSignal(rec, true);
            } else if (rec.on) {
                rec.redstoneOffDueTick = -1;
                pendingEmergencyOff.remove(rec);
                rec.prevOn = rec.on;
                rec.on = false;
                syncEmergencyLight(rec);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onChunkUnload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        World world = chunk.getWorld();
        if (!BackroomsLevelId.isBackroomsWorld(world)) {
            return;
        }
        NamespacedKey key = world.getKey();
        String worldKey = key != null ? key.asString() : world.getName();
        List<FixtureRecord> removed = fixtureIndex.unregisterChunk(worldKey, chunk.getX(), chunk.getZ());
        if (BackroomsLevelId.LEVEL0.worldKey().equals(worldKey)) {
            if (level0PermanentBlackoutLatch) {
                FixtureIndex.writeLatchedLights(chunk, collectLatchedPositions(removed));
            } else if (levelStates[BackroomsLevelId.LEVEL0.ordinal()] == LightState.ON) {
                FixtureIndex.writeLatchedLights(chunk, null);
            }
        }
        for (int i = 0; i < removed.size(); i++) {
            FixtureRecord rec = removed.get(i);
            if (rec.redstoneOffDueTick != -1) {
                rec.redstoneOffDueTick = -1;
                pendingEmergencyOff.remove(rec);
            }
            if (rec.lastAppliedLeaseLevel != 0) {
                lightLeaseRegistry.release(rec.leaseKey, rec.leaseOwner);
                rec.lastAppliedLeaseLevel = 0;
            }
        }
    }

    static boolean shouldHandleLeverInteract(
            EquipmentSlot hand,
            boolean sneaking,
            boolean mainHandNonEmpty,
            boolean offHandNonEmpty
    ) {
        if (sneaking && (mainHandNonEmpty || offHandNonEmpty)) {
            return false;
        }
        if (hand == EquipmentSlot.HAND) {
            return true;
        }
        return hand == EquipmentSlot.OFF_HAND && !mainHandNonEmpty;
    }

    private static boolean isNonEmpty(ItemStack item) {
        return item != null && !item.isEmpty();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        PlayerInventory inv = player.getInventory();
        if (!shouldHandleLeverInteract(
                event.getHand(),
                player.isSneaking(),
                isNonEmpty(inv.getItemInMainHand()),
                isNonEmpty(inv.getItemInOffHand())
        )) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null || clicked.getType() != Material.LEVER) {
            return;
        }
        World world = clicked.getWorld();
        if (!BackroomsLevelId.isBackroomsWorld(world)) {
            return;
        }
        NamespacedKey key = world.getKey();
        String worldKey = key != null ? key.asString() : world.getName();
        if (!fixtureIndex.hasAnyEmergencyLights(worldKey)) {
            return;
        }
        BlockData data = clicked.getBlockData();
        if (!(data instanceof Switch sw)) {
            return;
        }
        // PlayerInteractEvent fires before vanilla flips the lever state.
        boolean nextPowered = !sw.isPowered();
        onAdjacentPowerChanged(worldKey, clicked.getX(), clicked.getY(), clicked.getZ(), nextPowered);
        Block attached = getLeverAttachedBlock(clicked, sw);
        if (attached != null) {
            onAdjacentPowerChanged(worldKey, attached.getX(), attached.getY(), attached.getZ(), nextPowered);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockRedstone(BlockRedstoneEvent event) {
        Block block = event.getBlock();
        World world = block.getWorld();
        if (!BackroomsLevelId.isBackroomsWorld(world)) {
            return;
        }
        NamespacedKey key = world.getKey();
        String worldKey = key != null ? key.asString() : world.getName();
        if (!fixtureIndex.hasAnyEmergencyLights(worldKey)) {
            return;
        }
        boolean powered = event.getNewCurrent() > 0;
        onAdjacentPowerChanged(worldKey, block.getX(), block.getY(), block.getZ(), powered);
        if (block.getType() == Material.LEVER && block.getBlockData() instanceof Switch sw) {
            Block attached = getLeverAttachedBlock(block, sw);
            if (attached != null) {
                onAdjacentPowerChanged(worldKey, attached.getX(), attached.getY(), attached.getZ(), powered);
            }
        }
    }

    private static Block getLeverAttachedBlock(Block lever, Switch sw) {
        BlockFace attachedFace = switch (sw.getAttachedFace()) {
            case FLOOR -> BlockFace.DOWN;
            case CEILING -> BlockFace.UP;
            case WALL -> sw.getFacing().getOppositeFace();
        };
        return lever.getRelative(attachedFace);
    }

    /**
     * Live Paper/Bukkit adapter for {@link FlickerEngine}.
     */
    public static final class BukkitFixtureWorldAdapter implements FixtureWorldAdapter {
        private final CarrierRegistry carrierRegistry;
        private final WorldDayShaderChannel shaderChannel;
        private final Map<Integer, ItemStack> displayItemCache = new ConcurrentHashMap<>();

        public BukkitFixtureWorldAdapter(CarrierRegistry carrierRegistry, WorldDayShaderChannel shaderChannel) {
            this.carrierRegistry = carrierRegistry;
            this.shaderChannel = shaderChannel;
        }

        private static World resolveWorld(String worldKey) {
            NamespacedKey key = NamespacedKey.fromString(worldKey);
            if (key != null) {
                World byKey = Bukkit.getWorld(key);
                if (byKey != null) {
                    return byKey;
                }
            }
            return Bukkit.getWorld(worldKey);
        }

        @Override
        public void setBlockCarrierState(String worldKey, int x, int y, int z, int stateId) {
            if (carrierRegistry == null) {
                return;
            }
            World world = resolveWorld(worldKey);
            if (world == null || !world.isChunkLoaded(x >> 4, z >> 4)) {
                return;
            }
            CarrierState state = carrierRegistry.byStateId(stateId);
            if (state.carrierBlock() == null) {
                return;
            }
            Block block = world.getBlockAt(x, y, z);
            BlockData data = carrierRegistry.createBlockData(state, false);
            block.setBlockData(data, false);
        }

        @Override
        public void setDisplayModelState(String worldKey, int x, int y, int z, int stateId) {
            if (carrierRegistry == null) {
                return;
            }
            World world = resolveWorld(worldKey);
            if (world == null || !world.isChunkLoaded(x >> 4, z >> 4)) {
                return;
            }
            CarrierState state = carrierRegistry.byStateId(stateId);
            if (state.itemModel() == null) {
                return;
            }
            Location center = new Location(world, x + 0.5, y + 0.5, z + 0.5);
            Collection<Entity> nearby = world.getNearbyEntities(center, 0.45, 0.45, 0.45,
                    e -> e instanceof ItemDisplay);
            if (nearby.isEmpty()) {
                return;
            }
            ItemStack item = displayItemCache.computeIfAbsent(stateId, ignored -> createDisplayItemStack(state));
            for (Entity entity : nearby) {
                Byte flag = entity.getPersistentDataContainer()
                        .get(DisplayChunkIndex.MANAGED_PROP_KEY, PersistentDataType.BYTE);
                if (flag != null && flag == (byte) 1 && entity instanceof ItemDisplay display) {
                    display.setItemStack(item);
                }
            }
        }

        private ItemStack createDisplayItemStack(CarrierState state) {
            ItemEntry entry = carrierRegistry.item(state.itemModel());
            Material baseMaterial = Material.PAPER;
            if (entry != null) {
                Material resolved = Material.matchMaterial(entry.baseMaterial());
                if (resolved != null) {
                    baseMaterial = resolved;
                }
            }
            ItemStack stack = new ItemStack(baseMaterial);
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                NamespacedKey modelKey = NamespacedKey.fromString(state.itemModel());
                if (modelKey != null) {
                    meta.setItemModel(modelKey);
                }
                if (state.legacyCmd() != null) {
                    meta.setCustomModelData(state.legacyCmd());
                } else if (entry != null) {
                    meta.setCustomModelData(entry.legacyCmd());
                }
                stack.setItemMeta(meta);
            }
            return stack;
        }

        @Override
        public void emitLightBlink(
                String worldKey, int x, int y, int z,
                double maxDistance, float volume, float pitch
        ) {
            World world = resolveWorld(worldKey);
            if (world == null) {
                return;
            }
            double cx = x + 0.5;
            double cy = y + 0.5;
            double cz = z + 0.5;
            double maxDistSq = maxDistance * maxDistance;
            Sound sound = Sound.sound(LIGHT_BLINK_SOUND_KEY, Sound.Source.AMBIENT, volume, pitch);
            for (Player player : world.getPlayers()) {
                Location loc = player.getLocation();
                double dx = loc.getX() - cx;
                double dy = loc.getY() - cy;
                double dz = loc.getZ() - cz;
                if (dx * dx + dy * dy + dz * dz <= maxDistSq) {
                    player.playSound(sound, cx, cy, cz);
                }
            }
        }

        private static final BlockFace[] ORTHOGONAL_FACES = {
                BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST,
                BlockFace.WEST, BlockFace.UP, BlockFace.DOWN
        };

        @Override
        public boolean isAdjacentRedstonePowered(String worldKey, int x, int y, int z) {
            World world = resolveWorld(worldKey);
            if (world == null || !world.isChunkLoaded(x >> 4, z >> 4)) {
                return false;
            }
            Block block = world.getBlockAt(x, y, z);
            if (block.isBlockPowered() || block.isBlockIndirectlyPowered()) {
                return true;
            }
            for (BlockFace face : ORTHOGONAL_FACES) {
                Block rel = block.getRelative(face);
                if (rel.getType() == Material.LEVER && rel.getBlockData() instanceof Switch sw && sw.isPowered()) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public List<PlayerChunkRef> getOnlinePlayers() {
            Collection<? extends Player> online = Bukkit.getOnlinePlayers();
            if (online.isEmpty()) {
                return List.of();
            }
            List<PlayerChunkRef> refs = new ArrayList<>(online.size());
            for (Player player : online) {
                World world = player.getWorld();
                if (!BackroomsLevelId.isBackroomsWorld(world)) {
                    continue;
                }
                NamespacedKey key = world.getKey();
                String worldKey = key != null ? key.asString() : world.getName();
                Location loc = player.getLocation();
                refs.add(new PlayerChunkRef(worldKey, loc.getBlockX() >> 4, loc.getBlockZ() >> 4));
            }
            return refs;
        }

        @Override
        public void syncWorldLightState(String worldKey, LightState state) {
            if (shaderChannel == null) {
                return;
            }
            World world = resolveWorld(worldKey);
            if (world == null) {
                return;
            }
            int code = state.code();
            for (Player player : world.getPlayers()) {
                shaderChannel.update(player, s -> s.lightState(code));
            }
        }

        @Override
        public void syncLatchedLights(String worldKey, int chunkX, int chunkZ, long[] packedPositions) {
            World world = resolveWorld(worldKey);
            if (world == null || !world.isChunkLoaded(chunkX, chunkZ)) {
                return;
            }
            FixtureIndex.writeLatchedLights(world.getChunkAt(chunkX, chunkZ), packedPositions);
        }
    }
}
