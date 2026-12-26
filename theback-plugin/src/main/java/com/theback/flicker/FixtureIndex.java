package com.theback.flicker;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.ChunkPropsStore;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Per-{@code (worldKey, chunkKey)} index of Backrooms light fixtures with:
 * <ul>
 *     <li>O(1) spatial lookup for copy-chain leader resolution ({@code north}/{@code west} for
 *         {@link FixtureType#FLUORESCENT}; {@code north}/{@code west}/{@code down} for
 *         {@link FixtureType#THIN_FLUORESCENT}; none for others).</li>
 *     <li>Dedicated O(1) orthogonal-neighbor index for {@link FixtureType#EMERGENCY_LIGHT}.</li>
 *     <li>Pre-resolved {@code lit}/{@code unlit} carrier state IDs, {@code leaseKey}, and
 *         {@code leaseOwner} for zero-allocation hot-loop ticking.</li>
 * </ul>
 */
public final class FixtureIndex {
    public static final NamespacedKey LATCHED_LIGHTS_KEY = new NamespacedKey("theback", "latched_lights_v1");

    public static final int FLUORESCENT_LEASE_LEVEL = 15;
    public static final int THIN_FLUORESCENT_LEASE_LEVEL = 14;
    public static final int TINY_FLUORESCENT_LEASE_LEVEL = 12;
    public static final int CEILING_LIGHT_LEASE_LEVEL = 10;
    public static final int EMERGENCY_WHITE_LEASE_LEVEL = 9;

    public static final int EMERGENCY_RED_WALL_EAST_LEASE_LEVEL = 3;
    public static final int EMERGENCY_RED_WALL_WEST_LEASE_LEVEL = 4;
    public static final int EMERGENCY_RED_WALL_NORTH_LEASE_LEVEL = 5;
    public static final int EMERGENCY_RED_WALL_SOUTH_LEASE_LEVEL = 6;
    public static final int EMERGENCY_RED_FLOOR_LEASE_LEVEL = 7;
    public static final int EMERGENCY_RED_CEILING_LEASE_LEVEL = 8;

    private static final FixtureRecord[] EMPTY_RECORDS = new FixtureRecord[0];
    private static final int[][] ORTHOGONAL_OFFSETS = {
            {1, 0, 0}, {-1, 0, 0},
            {0, 1, 0}, {0, -1, 0},
            {0, 0, 1}, {0, 0, -1}
    };

    /**
     * Mutable runtime record for a single indexed light fixture.
     * For {@link FixtureType#EMERGENCY_LIGHT}, {@link #on} represents {@code red_light == true}.
     */
    public static final class FixtureRecord {
        public final String worldKey;
        public final long chunkKey;
        public final int x;
        public final int y;
        public final int z;
        public final FixtureType type;
        public final int baseStateId;
        public final int litStateId;
        public final int unlitStateId;
        public final int litLeaseLevel;
        public final int unlitLeaseLevel;
        public final BlockKey leaseKey;
        public final String leaseOwner;

        public boolean on;
        public boolean blackout;
        public int randInt;
        public int ticks;
        public boolean prevOn;
        public boolean copy;
        public int copySourceX;
        public int copySourceY;
        public int copySourceZ;

        // Cached references maintained by FixtureIndex / FlickerEngine for zero-allocation ticks.
        FixtureRecord copySource;
        FixtureRecord copyLeader;
        boolean initialized;
        boolean lastAppliedOn;
        int lastAppliedLeaseLevel;
        boolean lastAppliedCopy;
        int redstoneOffDueTick = -1;

        FixtureRecord(
                String worldKey,
                int x,
                int y,
                int z,
                FixtureType type,
                int baseStateId,
                int litStateId,
                int unlitStateId,
                boolean initialOn,
                boolean initialBlackout,
                int randInt,
                int litLeaseLevel
        ) {
            this(worldKey, x, y, z, type, baseStateId, litStateId, unlitStateId,
                    initialOn, initialBlackout, randInt, litLeaseLevel,
                    type == FixtureType.EMERGENCY_LIGHT ? EMERGENCY_WHITE_LEASE_LEVEL : 0);
        }

        FixtureRecord(
                String worldKey,
                int x,
                int y,
                int z,
                FixtureType type,
                int baseStateId,
                int litStateId,
                int unlitStateId,
                boolean initialOn,
                boolean initialBlackout,
                int randInt,
                int litLeaseLevel,
                int unlitLeaseLevel
        ) {
            this.worldKey = worldKey;
            this.chunkKey = packChunkKey(x >> 4, z >> 4);
            this.x = x;
            this.y = y;
            this.z = z;
            this.type = type;
            this.baseStateId = baseStateId;
            this.litStateId = litStateId;
            this.unlitStateId = unlitStateId;
            this.litLeaseLevel = litLeaseLevel;
            this.unlitLeaseLevel = unlitLeaseLevel;
            int leaseY = (type == FixtureType.FLUORESCENT) ? (y - 1) : y;
            this.leaseKey = new BlockKey(worldKey, x, leaseY, z);
            this.leaseOwner = "fixture:" + worldKey + ":" + x + ":" + y + ":" + z;
            this.on = initialOn;
            this.blackout = initialBlackout;
            this.prevOn = initialOn;
            this.randInt = randInt;
            this.ticks = 0;
        }

        public boolean isLit() {
            return switch (type) {
                case FLUORESCENT, THIN_FLUORESCENT -> !copy && on && !blackout;
                case TINY_FLUORESCENT, CEILING_LIGHT -> on;
                case EMERGENCY_LIGHT -> on;
            };
        }

        public int activeLeaseLevel() {
            return switch (type) {
                case FLUORESCENT, THIN_FLUORESCENT -> (!copy && on && !blackout) ? litLeaseLevel : 0;
                case TINY_FLUORESCENT, CEILING_LIGHT -> on ? litLeaseLevel : 0;
                case EMERGENCY_LIGHT -> on ? litLeaseLevel : unlitLeaseLevel;
            };
        }
    }

    /**
     * Seed describing a non-display block fixture (such as {@code NOTE_BLOCK} {@code FLUORESCENT})
     * for chunk hydration without CraftBukkit.
     */
    public record BlockFixtureSeed(int x, int y, int z, FixtureType type, int baseStateId) {
        public BlockFixtureSeed {
            Objects.requireNonNull(type, "type");
        }
    }

    private static final class WorldFixtures {
        final Map<Long, List<FixtureRecord>> byChunk = new HashMap<>();
        final Map<Long, FixtureRecord[]> chunkArrays = new HashMap<>();
        final Map<Long, FixtureRecord> byPos = new HashMap<>();
        final Map<Long, FixtureRecord> emergencyByPos = new HashMap<>();
        int totalFixtures;

        FixtureRecord[] getChunkArray(long chunkKey) {
            FixtureRecord[] arr = chunkArrays.get(chunkKey);
            return arr != null ? arr : EMPTY_RECORDS;
        }

        void rebuildChunkArray(long chunkKey) {
            List<FixtureRecord> list = byChunk.get(chunkKey);
            if (list == null || list.isEmpty()) {
                byChunk.remove(chunkKey);
                chunkArrays.remove(chunkKey);
            } else {
                chunkArrays.put(chunkKey, list.toArray(EMPTY_RECORDS));
            }
        }
    }

    private final CarrierRegistry registry;
    private final RandomGenerator rng;
    private final Map<String, WorldFixtures> worlds = new HashMap<>();

    public FixtureIndex(CarrierRegistry registry) {
        this(registry, ThreadLocalRandom.current());
    }

    public FixtureIndex(CarrierRegistry registry, RandomGenerator rng) {
        this.registry = registry;
        this.rng = Objects.requireNonNull(rng, "rng");
    }

    public static long packChunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public static long packBlockPos(int x, int y, int z) {
        return (((long) (x & 0x3FFFFFF)) << 38)
                | (((long) (z & 0x3FFFFFF)) << 12)
                | ((long) (y & 0xFFF));
    }

    /**
     * Resolves the canonical {@code lightLeaseLevel} for a fixture state, honoring any positive
     * manifest override and falling back to the Phase 6A/6C table for states whose manifest field
     * is currently {@code null}.
     */
    public static int resolveLitLeaseLevel(FixtureType type, CarrierState state) {
        if (state != null && state.lightLeaseLevel() != null && state.lightLeaseLevel() > 0
                && (type != FixtureType.EMERGENCY_LIGHT || !"false".equals(state.when().get("red_light")))) {
            return state.lightLeaseLevel();
        }
        if (type == null) {
            return 0;
        }
        return switch (type) {
            case FLUORESCENT -> FLUORESCENT_LEASE_LEVEL;
            case THIN_FLUORESCENT -> THIN_FLUORESCENT_LEASE_LEVEL;
            case TINY_FLUORESCENT -> TINY_FLUORESCENT_LEASE_LEVEL;
            case CEILING_LIGHT -> CEILING_LIGHT_LEASE_LEVEL;
            case EMERGENCY_LIGHT -> resolveEmergencyRedLeaseLevel(state != null ? state.when() : Map.of());
        };
    }

    public static int resolveUnlitLeaseLevel(FixtureType type, CarrierState state) {
        if (type != FixtureType.EMERGENCY_LIGHT) {
            return 0;
        }
        if (state != null && state.lightLeaseLevel() != null && state.lightLeaseLevel() > 0
                && !"true".equals(state.when().get("red_light"))) {
            return state.lightLeaseLevel();
        }
        return EMERGENCY_WHITE_LEASE_LEVEL;
    }

    public static int resolveEmergencyRedLeaseLevel(Map<String, String> whenProps) {
        if (whenProps == null || whenProps.isEmpty()) {
            return EMERGENCY_RED_FLOOR_LEASE_LEVEL;
        }
        String face = whenProps.getOrDefault("face", "floor");
        return switch (face) {
            case "ceiling" -> EMERGENCY_RED_CEILING_LEASE_LEVEL;
            case "wall" -> switch (whenProps.getOrDefault("facing", "north")) {
                case "east" -> EMERGENCY_RED_WALL_EAST_LEASE_LEVEL;
                case "west" -> EMERGENCY_RED_WALL_WEST_LEASE_LEVEL;
                case "north" -> EMERGENCY_RED_WALL_NORTH_LEASE_LEVEL;
                case "south" -> EMERGENCY_RED_WALL_SOUTH_LEASE_LEVEL;
                default -> EMERGENCY_RED_WALL_NORTH_LEASE_LEVEL;
            };
            default -> EMERGENCY_RED_FLOOR_LEASE_LEVEL;
        };
    }

    /**
     * Registers a fixture using its upstream type and carrier {@code baseStateId}.
     * Automatically resolves paired {@code lit}/{@code unlit} states and {@code litLeaseLevel}
     * from {@link CarrierRegistry} when available.
     */
    public FixtureRecord registerFixture(
            String worldKey,
            int x,
            int y,
            int z,
            FixtureType type,
            int baseStateId
    ) {
        return registerFixture(worldKey, x, y, z, type, baseStateId, -1, false);
    }

    /**
     * Headless-friendly registration overload supporting explicit {@code litLeaseLevel} and
     * whether to immediately recompute copy chains for the world.
     */
    public FixtureRecord registerFixture(
            String worldKey,
            int x,
            int y,
            int z,
            FixtureType type,
            int baseStateId,
            int explicitLitLeaseLevel,
            boolean recomputeChains
    ) {
        Objects.requireNonNull(worldKey, "worldKey");
        Objects.requireNonNull(type, "type");

        CarrierState state = (registry != null && baseStateId > 0) ? safeByStateId(baseStateId) : null;
        int litStateId = baseStateId;
        int unlitStateId = baseStateId;
        boolean initialOn = (type != FixtureType.EMERGENCY_LIGHT);
        boolean initialBlackout = false;

        if (state != null) {
            Map<String, String> when = state.when();
            switch (type) {
                case FLUORESCENT, THIN_FLUORESCENT -> {
                    initialOn = !"false".equals(when.get("on"));
                    initialBlackout = "true".equals(when.get("blackout"));
                    litStateId = resolvePairedStateId(state, "on", "true", "blackout", "false", baseStateId);
                    unlitStateId = resolvePairedStateId(state, "on", "false", "blackout", "false", baseStateId);
                }
                case TINY_FLUORESCENT -> {
                    initialOn = true;
                    initialBlackout = false;
                    litStateId = resolvePairedStateId(state, "on", "true", "blackout", "false", baseStateId);
                    unlitStateId = resolvePairedStateId(state, "on", "false", "blackout", "false", baseStateId);
                }
                case EMERGENCY_LIGHT -> {
                    initialOn = "true".equals(when.get("red_light"));
                    initialBlackout = false;
                    litStateId = resolvePairedStateId(state, "red_light", "true", null, null, baseStateId);
                    unlitStateId = resolvePairedStateId(state, "red_light", "false", null, null, baseStateId);
                }
                case CEILING_LIGHT -> {
                    initialOn = true;
                    initialBlackout = false;
                }
            }
        }

        CarrierState litState = (litStateId == baseStateId)
                ? state
                : (registry != null && litStateId > 0 ? safeByStateId(litStateId) : null);
        CarrierState unlitState = (unlitStateId == baseStateId)
                ? state
                : (registry != null && unlitStateId > 0 ? safeByStateId(unlitStateId) : null);
        int litLeaseLevel = explicitLitLeaseLevel > 0
                ? explicitLitLeaseLevel
                : resolveLitLeaseLevel(type, litState != null ? litState : state);
        int unlitLeaseLevel = resolveUnlitLeaseLevel(type, unlitState);
        int randInt = rollRandInt(type);

        return insertRecord(
                worldKey,
                x,
                y,
                z,
                type,
                baseStateId,
                litStateId,
                unlitStateId,
                initialOn,
                initialBlackout,
                randInt,
                litLeaseLevel,
                unlitLeaseLevel,
                recomputeChains
        );
    }

    /**
     * Registers a fixture with explicit {@code lit}/{@code unlit} state IDs, initial state,
     * and {@code litLeaseLevel} (ideal for headless unit tests and custom fixtures).
     */
    public FixtureRecord registerFixture(
            String worldKey,
            int x,
            int y,
            int z,
            FixtureType type,
            int baseStateId,
            int litStateId,
            int unlitStateId,
            boolean initialOn,
            int litLeaseLevel
    ) {
        return insertRecord(
                Objects.requireNonNull(worldKey, "worldKey"),
                x,
                y,
                z,
                Objects.requireNonNull(type, "type"),
                baseStateId,
                litStateId,
                unlitStateId,
                initialOn,
                false,
                rollRandInt(type),
                litLeaseLevel > 0 ? litLeaseLevel : resolveLitLeaseLevel(type, null),
                resolveUnlitLeaseLevel(type, null),
                false
        );
    }

    private FixtureRecord insertRecord(
            String worldKey,
            int x,
            int y,
            int z,
            FixtureType type,
            int baseStateId,
            int litStateId,
            int unlitStateId,
            boolean initialOn,
            boolean initialBlackout,
            int randInt,
            int litLeaseLevel,
            int unlitLeaseLevel,
            boolean recomputeChains
    ) {
        WorldFixtures wf = worlds.computeIfAbsent(worldKey, k -> new WorldFixtures());
        long posKey = packBlockPos(x, y, z);

        FixtureRecord existing = wf.byPos.remove(posKey);
        if (existing != null) {
            removeFromChunkList(wf, existing);
            wf.emergencyByPos.remove(posKey);
            wf.totalFixtures--;
        }

        FixtureRecord rec = new FixtureRecord(
                worldKey, x, y, z, type,
                baseStateId, litStateId, unlitStateId,
                initialOn, initialBlackout, randInt, litLeaseLevel, unlitLeaseLevel
        );
        wf.byPos.put(posKey, rec);
        wf.byChunk.computeIfAbsent(rec.chunkKey, k -> new ArrayList<>()).add(rec);
        wf.rebuildChunkArray(rec.chunkKey);
        if (type == FixtureType.EMERGENCY_LIGHT) {
            wf.emergencyByPos.put(posKey, rec);
        }
        wf.totalFixtures++;

        if (recomputeChains) {
            recomputeCopyChains(worldKey);
        }
        return rec;
    }

    public static Set<Long> readLatchedLights(Chunk chunk) {
        Objects.requireNonNull(chunk, "chunk");
        long[] raw = chunk.getPersistentDataContainer().get(LATCHED_LIGHTS_KEY, PersistentDataType.LONG_ARRAY);
        if (raw == null || raw.length == 0) {
            return Set.of();
        }
        Set<Long> result = new HashSet<>(raw.length);
        for (long packed : raw) {
            result.add(packed);
        }
        return result;
    }

    public static void writeLatchedLights(Chunk chunk, long[] packedPositions) {
        Objects.requireNonNull(chunk, "chunk");
        PersistentDataContainer pdc = chunk.getPersistentDataContainer();
        if (packedPositions == null || packedPositions.length == 0) {
            if (pdc.has(LATCHED_LIGHTS_KEY, PersistentDataType.LONG_ARRAY)) {
                pdc.remove(LATCHED_LIGHTS_KEY);
            }
        } else {
            pdc.set(LATCHED_LIGHTS_KEY, PersistentDataType.LONG_ARRAY, packedPositions);
        }
    }

    /**
     * Hydrates a live Bukkit chunk from {@link ChunkPropsStore} ({@code DISPLAY_NONCOLLIDING}
     * fixtures), a {@link ChunkSnapshot} scan for managed {@code NOTE_BLOCK}
     * {@link FixtureType#FLUORESCENT} fixtures, and {@link #LATCHED_LIGHTS_KEY} for permanently
     * blacked-out Level 0 fluorescent fixtures.
     */
    public int hydrateChunk(Chunk chunk) {
        Objects.requireNonNull(chunk, "chunk");
        World world = chunk.getWorld();
        NamespacedKey key = world.getKey();
        String worldKey = key != null ? key.asString() : world.getName();
        int chunkX = chunk.getX();
        int chunkZ = chunk.getZ();

        Optional<List<PropEntry>> storedProps = ChunkPropsStore.read(chunk);
        List<PropEntry> props = storedProps.orElse(List.of());
        Set<Long> latchedPositions = readLatchedLights(chunk);

        List<BlockFixtureSeed> blockFixtures = scanFluorescentNoteBlocks(chunk);
        return hydrateChunk(worldKey, chunkX, chunkZ, props, blockFixtures, latchedPositions);
    }

    /**
     * Headless-friendly chunk hydration from decoded {@link PropEntry} list and optional
     * {@link BlockFixtureSeed} list. Replaces any existing index entries for that chunk and
     * recomputes copy chains across the world.
     */
    public int hydrateChunk(
            String worldKey,
            int chunkX,
            int chunkZ,
            List<PropEntry> props,
            List<BlockFixtureSeed> blockFixtures
    ) {
        return hydrateChunk(worldKey, chunkX, chunkZ, props, blockFixtures, Set.of());
    }

    /**
     * Headless-friendly chunk hydration overload that also restores persisted permanent blackout
     * latch state for {@link FixtureType#FLUORESCENT} fixtures whose packed block position is
     * present in {@code latchedPositions}.
     */
    public int hydrateChunk(
            String worldKey,
            int chunkX,
            int chunkZ,
            List<PropEntry> props,
            List<BlockFixtureSeed> blockFixtures,
            Set<Long> latchedPositions
    ) {
        Objects.requireNonNull(worldKey, "worldKey");
        List<FixtureRecord> removed = unregisterChunkInternal(worldKey, chunkX, chunkZ);

        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int added = 0;

        if (props != null && registry != null) {
            for (PropEntry entry : props) {
                CarrierState state = safeByStateId(entry.stateId());
                if (state == null) {
                    continue;
                }
                FixtureType type = FixtureType.fromUpstreamBlockId(state.upstreamBlockId());
                if (type == null) {
                    continue;
                }
                int wx = baseX + entry.relX();
                int wz = baseZ + entry.relZ();
                FixtureRecord rec = registerFixture(worldKey, wx, entry.y(), wz, type, entry.stateId(), -1, false);
                if (type == FixtureType.FLUORESCENT && latchedPositions != null
                        && latchedPositions.contains(packBlockPos(wx, entry.y(), wz))) {
                    rec.blackout = true;
                    rec.on = false;
                    rec.prevOn = false;
                }
                added++;
            }
        }

        if (blockFixtures != null) {
            for (BlockFixtureSeed seed : blockFixtures) {
                FixtureRecord rec = registerFixture(worldKey, seed.x(), seed.y(), seed.z(), seed.type(), seed.baseStateId(), -1, false);
                if (seed.type() == FixtureType.FLUORESCENT && latchedPositions != null
                        && latchedPositions.contains(packBlockPos(seed.x(), seed.y(), seed.z()))) {
                    rec.blackout = true;
                    rec.on = false;
                    rec.prevOn = false;
                }
                added++;
            }
        }

        if (added > 0 || !removed.isEmpty()) {
            recomputeCopyChains(worldKey);
        }
        return added;
    }

    private List<BlockFixtureSeed> scanFluorescentNoteBlocks(Chunk chunk) {
        if (registry == null) {
            return List.of();
        }
        World world = chunk.getWorld();
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        ChunkSnapshot snapshot = chunk.getChunkSnapshot(false, false, false);
        int sections = (maxY - minY) >> 4;

        List<BlockFixtureSeed> found = null;
        for (int sec = 0; sec < sections; sec++) {
            if (snapshot.isSectionEmpty(sec)) {
                continue;
            }
            int secMinY = minY + (sec << 4);
            for (int y = secMinY; y < secMinY + 16; y++) {
                for (int rx = 0; rx < 16; rx++) {
                    for (int rz = 0; rz < 16; rz++) {
                        if (snapshot.getBlockType(rx, y, rz) != Material.NOTE_BLOCK) {
                            continue;
                        }
                        BlockData data = snapshot.getBlockData(rx, y, rz);
                        CarrierState state = registry.byBlockData(data);
                        if (state != null && "spb-revamped:fluorescent_light".equals(state.upstreamBlockId())) {
                            if (found == null) {
                                found = new ArrayList<>();
                            }
                            found.add(new BlockFixtureSeed(
                                    baseX + rx, y, baseZ + rz,
                                    FixtureType.FLUORESCENT,
                                    state.stateId()
                            ));
                        }
                    }
                }
            }
        }
        return found == null ? List.of() : found;
    }

    /**
     * Unregisters all fixtures belonging to the specified chunk, returning the removed records
     * so callers (such as {@link FlickerEngine}) can release any held leases cleanly.
     */
    public List<FixtureRecord> unregisterChunk(String worldKey, int chunkX, int chunkZ) {
        List<FixtureRecord> removed = unregisterChunkInternal(worldKey, chunkX, chunkZ);
        if (!removed.isEmpty()) {
            recomputeCopyChains(worldKey);
        }
        return removed;
    }

    private List<FixtureRecord> unregisterChunkInternal(String worldKey, int chunkX, int chunkZ) {
        if (worldKey == null) {
            return List.of();
        }
        WorldFixtures wf = worlds.get(worldKey);
        if (wf == null) {
            return List.of();
        }
        long chunkKey = packChunkKey(chunkX, chunkZ);
        List<FixtureRecord> list = wf.byChunk.remove(chunkKey);
        wf.chunkArrays.remove(chunkKey);
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        for (FixtureRecord rec : list) {
            long posKey = packBlockPos(rec.x, rec.y, rec.z);
            wf.byPos.remove(posKey);
            if (rec.type == FixtureType.EMERGENCY_LIGHT) {
                wf.emergencyByPos.remove(posKey);
            }
            wf.totalFixtures--;
        }
        if (wf.totalFixtures <= 0) {
            worlds.remove(worldKey);
        }
        return list;
    }

    public void clearWorld(String worldKey) {
        if (worldKey != null) {
            worlds.remove(worldKey);
        }
    }

    /**
     * Recomputes exact upstream copy-chain leaders across all indexed fixtures in {@code worldKey}:
     * <ul>
     *     <li>{@link FixtureType#FLUORESCENT}: checks {@code north (z-1)}, then {@code west (x-1)} (NO {@code down}).</li>
     *     <li>{@link FixtureType#THIN_FLUORESCENT}: checks {@code north (z-1)}, {@code west (x-1)}, then {@code down (y-1)}.</li>
     *     <li>All other fixture types: never copy.</li>
     * </ul>
     */
    public void recomputeCopyChains(String worldKey) {
        WorldFixtures wf = worlds.get(worldKey);
        if (wf == null || wf.byPos.isEmpty()) {
            return;
        }
        // Pass 1: link each fixture to its immediate upstream neighbor.
        for (FixtureRecord rec : wf.byPos.values()) {
            FixtureRecord src = null;
            if (rec.type == FixtureType.FLUORESCENT) {
                src = findSameType(wf, rec.x, rec.y, rec.z - 1, FixtureType.FLUORESCENT);
                if (src == null) {
                    src = findSameType(wf, rec.x - 1, rec.y, rec.z, FixtureType.FLUORESCENT);
                }
            } else if (rec.type == FixtureType.THIN_FLUORESCENT) {
                src = findSameType(wf, rec.x, rec.y, rec.z - 1, FixtureType.THIN_FLUORESCENT);
                if (src == null) {
                    src = findSameType(wf, rec.x - 1, rec.y, rec.z, FixtureType.THIN_FLUORESCENT);
                }
                if (src == null) {
                    src = findSameType(wf, rec.x, rec.y - 1, rec.z, FixtureType.THIN_FLUORESCENT);
                }
            }
            if (src != null) {
                rec.copy = true;
                rec.copySource = src;
                rec.copySourceX = src.x;
                rec.copySourceY = src.y;
                rec.copySourceZ = src.z;
            } else {
                rec.copy = false;
                rec.copySource = null;
                rec.copyLeader = null;
                rec.copySourceX = 0;
                rec.copySourceY = 0;
                rec.copySourceZ = 0;
            }
        }
        // Pass 2: resolve transitive DAG root leader once (O(chain depth), cycle-guarded).
        for (FixtureRecord rec : wf.byPos.values()) {
            if (!rec.copy || rec.copySource == null) {
                continue;
            }
            FixtureRecord leader = rec.copySource;
            int guard = 0;
            while (leader.copySource != null && guard++ < 4096) {
                leader = leader.copySource;
            }
            rec.copyLeader = leader;
        }
    }

    public FixtureRecord getFixtureAt(String worldKey, int x, int y, int z) {
        WorldFixtures wf = worlds.get(worldKey);
        return wf == null ? null : wf.byPos.get(packBlockPos(x, y, z));
    }

    public FixtureRecord[] getChunkFixtureArray(String worldKey, int chunkX, int chunkZ) {
        WorldFixtures wf = worlds.get(worldKey);
        return wf == null ? EMPTY_RECORDS : wf.getChunkArray(packChunkKey(chunkX, chunkZ));
    }

    public FixtureRecord[] getChunkFixtureArrayByKey(String worldKey, long chunkKey) {
        WorldFixtures wf = worlds.get(worldKey);
        return wf == null ? EMPTY_RECORDS : wf.getChunkArray(chunkKey);
    }

    public List<FixtureRecord> getFixturesInChunk(String worldKey, int chunkX, int chunkZ) {
        FixtureRecord[] arr = getChunkFixtureArray(worldKey, chunkX, chunkZ);
        return arr.length == 0 ? List.of() : Arrays.asList(arr);
    }

    /**
     * Returns all indexed fixtures in chunks within Chebyshev radius {@code radiusChunks}
     * around {@code (centerChunkX, centerChunkZ)}.
     */
    public List<FixtureRecord> getFixturesInRadius(
            String worldKey,
            int centerChunkX,
            int centerChunkZ,
            int radiusChunks
    ) {
        if (worldKey == null || radiusChunks < 0) {
            return List.of();
        }
        WorldFixtures wf = worlds.get(worldKey);
        if (wf == null || wf.chunkArrays.isEmpty()) {
            return List.of();
        }
        List<FixtureRecord> result = null;
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                FixtureRecord[] arr = wf.getChunkArray(packChunkKey(centerChunkX + dx, centerChunkZ + dz));
                if (arr.length > 0) {
                    if (result == null) {
                        result = new ArrayList<>(arr.length);
                    }
                    Collections.addAll(result, arr);
                }
            }
        }
        return result == null ? List.of() : result;
    }

    public Collection<FixtureRecord> getAllFixturesInWorld(String worldKey) {
        WorldFixtures wf = worlds.get(worldKey);
        if (wf == null || wf.byPos.isEmpty()) {
            return List.of();
        }
        return Collections.unmodifiableCollection(wf.byPos.values());
    }

    /**
     * O(1) orthogonal neighbor lookup for {@link FixtureType#EMERGENCY_LIGHT} fixtures adjacent to
     * a lever or redstone block at {@code (x, y, z)}.
     */
    public List<FixtureRecord> getEmergencyLightsAdjacentTo(String worldKey, int x, int y, int z) {
        if (worldKey == null) {
            return List.of();
        }
        WorldFixtures wf = worlds.get(worldKey);
        if (wf == null || wf.emergencyByPos.isEmpty()) {
            return List.of();
        }
        List<FixtureRecord> result = null;
        for (int[] off : ORTHOGONAL_OFFSETS) {
            FixtureRecord rec = wf.emergencyByPos.get(packBlockPos(x + off[0], y + off[1], z + off[2]));
            if (rec != null) {
                if (result == null) {
                    result = new ArrayList<>(2);
                }
                result.add(rec);
            }
        }
        return result == null ? List.of() : result;
    }

    public boolean hasAnyEmergencyLights(String worldKey) {
        WorldFixtures wf = worlds.get(worldKey);
        return wf != null && !wf.emergencyByPos.isEmpty();
    }

    public int totalFixtures(String worldKey) {
        WorldFixtures wf = worlds.get(worldKey);
        return wf == null ? 0 : wf.totalFixtures;
    }

    public int totalFixturesAllWorlds() {
        int sum = 0;
        for (WorldFixtures wf : worlds.values()) {
            sum += wf.totalFixtures;
        }
        return sum;
    }

    private int rollRandInt(FixtureType type) {
        return switch (type) {
            case FLUORESCENT -> rng.nextInt(1, 6);        // [1..5] inclusive
            case THIN_FLUORESCENT -> rng.nextInt(1, 8);   // [1..7] inclusive
            default -> 1;
        };
    }

    private CarrierState safeByStateId(int stateId) {
        try {
            return registry.byStateId(stateId);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private int resolvePairedStateId(
            CarrierState state,
            String key1,
            String val1,
            String key2,
            String val2,
            int fallback
    ) {
        Map<String, String> props = new HashMap<>(state.when());
        props.put(key1, val1);
        if (key2 != null && val2 != null) {
            props.put(key2, val2);
        }
        try {
            return registry.resolveStateId(state.upstreamBlockId(), props);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    private static FixtureRecord findSameType(WorldFixtures wf, int x, int y, int z, FixtureType type) {
        FixtureRecord rec = wf.byPos.get(packBlockPos(x, y, z));
        return (rec != null && rec.type == type) ? rec : null;
    }

    private static void removeFromChunkList(WorldFixtures wf, FixtureRecord rec) {
        List<FixtureRecord> list = wf.byChunk.get(rec.chunkKey);
        if (list != null) {
            list.remove(rec);
            wf.rebuildChunkArray(rec.chunkKey);
        }
    }
}
