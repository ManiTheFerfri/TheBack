package com.theback.worldgen.level324;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;
import com.theback.worldgen.VirtualStructureWorld.BlockEntry;
import com.theback.worldgen.VirtualStructureWorld.PropRecord;
import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Headless synthesizer and Paper {@link ChunkGenerator} for Backrooms Level 324
 * ({@code y ∈ [-2..85]}), matching upstream {@code Level324ChunkGenerator}.
 *
 * <p>Caches {@code level324/gas_station} ({@code 48×80×28} anchored at {@code (8, -2, 0)})
 * in a shared {@code GasStationBuffer}, slicing cleanly across {@code cx ∈ [0..3], cz ∈ [0..1]}
 * and overwriting corner pillars inside its footprint.
 *
 * <p>Supports {@code fix-road-alignment}:
 * <ul>
 *   <li>{@code true} (default): aligned {@code Math.floorMod(worldX, 1000) < 8} road,
 *       aligned {@code Math.floorMod(worldX, 1000) == 9 && Math.floorMod(worldZ, 21) == 0}
 *       pole lattice (working at negative X/Z), and aligned cutout ({@code x < 56}).</li>
 *   <li>{@code false} (exact upstream parity): {@code (i + Math.abs(x * 16)) % 1000 < 8} road,
 *       off-by-1 cutout ({@code x < 55} noise vs {@code x < 56} structures), and signed
 *       {@code %} pole lattice (zero poles at negative X).</li>
 * </ul>
 */
public final class Level324ChunkGenerator extends ChunkGenerator {
    public static final String LEVEL_ID = "level324";
    public static final int MIN_Y = -2;
    public static final int MAX_Y = 85;

    public static final int GAS_STATION_X = 8;
    public static final int GAS_STATION_Y = -2;
    public static final int GAS_STATION_Z = 0;
    public static final int GAS_STATION_WIDTH = 48;
    public static final int GAS_STATION_HEIGHT = 80;
    public static final int GAS_STATION_DEPTH = 28;
    public static final int GAS_STATION_MAX_X = GAS_STATION_X + GAS_STATION_WIDTH - 1; // 55
    public static final int GAS_STATION_MAX_Y = GAS_STATION_Y + GAS_STATION_HEIGHT - 1; // 77
    public static final int GAS_STATION_MAX_Z = GAS_STATION_Z + GAS_STATION_DEPTH - 1; // 27

    public static final long SALT_L324_CHUNK = 0x4C33_3234_4348_4B31L;

    private static final String CONCRETE11_ID = "spb-revamped:concrete11";
    private static final String ROAD_ID = "spb-revamped:road";
    private static final String RED_DIRT_ID = "spb-revamped:red_dirt";

    private final StructureRepository templates;
    private final CarrierRegistry registry;
    private final long seed;
    private final boolean fixRoadAlignment;

    private final int concrete11StateId;
    private final int roadStateId;
    private final int redDirtStateId;

    private volatile VirtualStructureWorld gasStationBuffer;
    private final ConcurrentHashMap<Integer, BlockData> carrierBlockDataCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, BlockData> vanillaBlockDataCache = new ConcurrentHashMap<>();

    public Level324ChunkGenerator(
            StructureRepository templates,
            CarrierRegistry registry,
            long seed,
            boolean fixRoadAlignment
    ) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.seed = seed;
        this.fixRoadAlignment = fixRoadAlignment;
        this.concrete11StateId = registry.resolveStateId(CONCRETE11_ID, Map.of());
        this.roadStateId = registry.resolveStateId(ROAD_ID, Map.of());
        this.redDirtStateId = registry.resolveStateId(RED_DIRT_ID, Map.of());
    }

    public Level324ChunkGenerator(StructureRepository templates, CarrierRegistry registry, long seed) {
        this(templates, registry, seed, true);
    }

    public static VirtualStructureWorld createChunkWorld(int cx, int cz) {
        int baseX = cx << 4;
        int baseZ = cz << 4;
        return new VirtualStructureWorld(baseX, MIN_Y, baseZ, baseX + 15, MAX_Y, baseZ + 15);
    }

    public long seed() {
        return seed;
    }

    public boolean fixRoadAlignment() {
        return fixRoadAlignment;
    }

    /**
     * Returns the lazily cached {@code 48×80×28} {@code GasStationBuffer} anchored at
     * {@code (8, -2, 0)}.
     */
    public VirtualStructureWorld gasStationBuffer() {
        VirtualStructureWorld buf = this.gasStationBuffer;
        if (buf == null) {
            synchronized (this) {
                buf = this.gasStationBuffer;
                if (buf == null) {
                    buf = new VirtualStructureWorld(
                            GAS_STATION_X,
                            GAS_STATION_Y,
                            GAS_STATION_Z,
                            GAS_STATION_MAX_X,
                            GAS_STATION_MAX_Y,
                            GAS_STATION_MAX_Z
                    );
                    VirtualStructureWorld target = buf;
                    templates.find("level324/gas_station").ifPresent(tpl ->
                            target.placeTemplate(tpl, GAS_STATION_X, GAS_STATION_Y, GAS_STATION_Z,
                                    BlockRotation.NONE, registry));
                    this.gasStationBuffer = buf;
                }
            }
        }
        return buf;
    }

    /**
     * Synthesizes a complete chunk {@code (cx, cz)} in {@code parallel-deterministic} mode
     * (100% chunk-order independent), slicing {@code GasStationBuffer} over corner pillars
     * for all 8 overlapping chunks ({@code cx ∈ [0..3], cz ∈ [0..1]}).
     */
    public VirtualStructureWorld synthesizeChunk(int cx, int cz) {
        VirtualStructureWorld world = createChunkWorld(cx, cz);
        populateNoiseHeadless(world, cx, cz);
        RngSource rng = RngSource.forMacroCell(seed, cx, cz, SALT_L324_CHUNK);
        generateChunkStructures(world, cx, cz, rng, false);
        overlayGasStationSlice(world, cx, cz);
        return world;
    }

    /**
     * Runs Level 324 terrain noise (floor/ceiling/road/red_dirt + 4× corner pillars) for chunk
     * {@code (cx, cz)} into {@code world}.
     */
    public void populateNoiseHeadless(VirtualStructureWorld world, int cx, int cz) {
        Objects.requireNonNull(world, "world");
        int x = cx << 4;
        int z = cz << 4;
        int cutoutMaxX = fixRoadAlignment ? 56 : 55;

        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                int wx = x + i;
                int wz = z + j;
                boolean inCutout = (wz > -1 && wz < 27) && (wx > 7 && wx < cutoutMaxX);
                if (!inCutout) {
                    world.setCarrier(wx, 0, wz, concrete11StateId, registry);
                    world.setCarrier(wx, 63, wz, concrete11StateId, registry);

                    boolean isRoad = fixRoadAlignment
                            ? Math.floorMod(wx, 1000) < 8
                            : (i + Math.abs(x * 16)) % 1000 < 8;
                    world.setCarrier(wx, 64, wz, isRoad ? roadStateId : redDirtStateId, registry);
                }
            }
        }

        // 4x 2x2 corner pillars at y=1..62
        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 2; j++) {
                for (int k = 1; k < 63; k++) {
                    world.setCarrier(x + i, k, z + j, concrete11StateId, registry);
                }
            }
            for (int j = 14; j < 16; j++) {
                for (int k = 1; k < 63; k++) {
                    world.setCarrier(x + i, k, z + j, concrete11StateId, registry);
                }
            }
        }
        for (int i = 14; i < 16; i++) {
            for (int j = 0; j < 2; j++) {
                for (int k = 1; k < 63; k++) {
                    world.setCarrier(x + i, k, z + j, concrete11StateId, registry);
                }
            }
            for (int j = 14; j < 16; j++) {
                for (int k = 1; k < 63; k++) {
                    world.setCarrier(x + i, k, z + j, concrete11StateId, registry);
                }
            }
        }
    }

    /**
     * Generates structures for chunk {@code (cx, cz)} into {@code world} in {@code source-replay} mode,
     * matching upstream {@code Level324ChunkGenerator.generate()} verbatim using the generator's
     * persistent {@code replayRandom} field.
     */
    public void generateChunkReplay(
            VirtualStructureWorld world,
            int cx,
            int cz,
            RngSource replayRandom
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(replayRandom, "replayRandom");
        generateChunkStructures(world, cx, cz, replayRandom, true);
    }

    /**
     * Supplies chunk-local {@code ItemDisplay} / narrow-pole props for {@code DisplayChunkIndex}.
     */
    public List<PropEntry> propsForChunk(int chunkX, int chunkZ) {
        VirtualStructureWorld chunk = synthesizeChunk(chunkX, chunkZ);
        List<PropRecord> records = chunk.slicePropsForChunk(chunkX, chunkZ);
        if (records.isEmpty()) {
            return List.of();
        }
        List<PropEntry> out = new ArrayList<>(records.size());
        for (PropRecord p : records) {
            out.add(new PropEntry(p.x() & 15, p.y(), p.z() & 15, p.carrierStateId()));
        }
        return List.copyOf(out);
    }

    @Override
    public void generateNoise(WorldInfo worldInfo, Random random, int chunkX, int chunkZ, ChunkData chunkData) {
        VirtualStructureWorld chunk = synthesizeChunk(chunkX, chunkZ);
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int minY = Math.max(MIN_Y, chunkData.getMinHeight());
        int maxY = Math.min(MAX_Y, chunkData.getMaxHeight() - 1);

        for (int y = minY; y <= maxY; y++) {
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = baseX + lx;
                    BlockEntry entry = chunk.getBlock(wx, y, wz);
                    if (entry.isAir() || entry.isSkipOnPlace() || entry.isWorldgenMarker()) {
                        continue;
                    }
                    if (entry.isCarrier()) {
                        CarrierState state = registry.byStateId(entry.carrierStateId());
                        if (state.carrierBlock() != null) {
                            chunkData.setBlock(lx, y, lz, carrierBlockData(state));
                        }
                    } else if (entry.isVanillaBlock()) {
                        chunkData.setBlock(lx, y, lz, vanillaBlockData(entry.toCanonicalString()));
                    }
                }
            }
        }
    }

    private void generateChunkStructures(
            VirtualStructureWorld world,
            int cx,
            int cz,
            RngSource random,
            boolean placeGasStationDirectly
    ) {
        int x = cx << 4;
        int z = cz << 4;

        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                int wx = x + i;
                int wz = z + j;
                boolean inStructCutout = (wz > -1 && wz < 27) && (wx > 7 && wx < 56);
                if (!inStructCutout) {
                    if (i == 8 && j == 7) {
                        String lampPath = "level324/hanging_lamp"
                                + (random.nextBetweenInclusive(0, 5) == 0 ? "_on" : "_off");
                        templates.find(lampPath).ifPresent(tpl ->
                                world.placeTemplate(tpl, wx, 4, wz, BlockRotation.NONE, registry));
                    }

                    boolean isPole = fixRoadAlignment
                            ? (Math.floorMod(wx, 1000) == 9 && Math.floorMod(wz, 21) == 0)
                            : ((wx % 1000 == 9) && (wz % 21 == 0));
                    if (isPole) {
                        templates.find("inf_grass/utility_pole").ifPresent(tpl ->
                                world.placeTemplate(tpl, wx, 65, wz, BlockRotation.NONE, registry));
                    }
                }

                if (placeGasStationDirectly && wx == GAS_STATION_X && wz == GAS_STATION_Z) {
                    templates.find("level324/gas_station").ifPresent(tpl ->
                            world.placeTemplate(tpl, GAS_STATION_X, GAS_STATION_Y, GAS_STATION_Z,
                                    BlockRotation.NONE, registry));
                }
            }
        }
    }

    private void overlayGasStationSlice(VirtualStructureWorld world, int cx, int cz) {
        int chunkMinX = cx << 4;
        int chunkMaxX = chunkMinX + 15;
        int chunkMinZ = cz << 4;
        int chunkMaxZ = chunkMinZ + 15;

        int minX = Math.max(chunkMinX, GAS_STATION_X);
        int maxX = Math.min(chunkMaxX, GAS_STATION_MAX_X);
        int minZ = Math.max(chunkMinZ, GAS_STATION_Z);
        int maxZ = Math.min(chunkMaxZ, GAS_STATION_MAX_Z);
        if (minX > maxX || minZ > maxZ) {
            return;
        }

        VirtualStructureWorld buf = gasStationBuffer();
        for (int y = GAS_STATION_Y; y <= GAS_STATION_MAX_Y; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    // gas_station.nbt contains no structure_void, so every voxel in its 48x80x28
                    // footprint intentionally overwrites the chunk (including minecraft:air).
                    world.setBlock(x, y, z, buf.getBlock(x, y, z));
                }
            }
        }
        // Preserve display props and crates from the gas station buffer slice
        for (PropRecord prop : buf.slicePropsForChunk(cx, cz)) {
            world.recordProp(prop);
        }
        for (VirtualStructureWorld.CrateRecord crate : buf.sliceCratesForChunk(cx, cz)) {
            world.recordCrate(crate);
        }
    }

    private BlockData carrierBlockData(CarrierState state) {
        return carrierBlockDataCache.computeIfAbsent(
                state.stateId(),
                id -> registry.createBlockData(state, false)
        );
    }

    private BlockData vanillaBlockData(String canonicalState) {
        return vanillaBlockDataCache.computeIfAbsent(canonicalState, Bukkit::createBlockData);
    }
}
