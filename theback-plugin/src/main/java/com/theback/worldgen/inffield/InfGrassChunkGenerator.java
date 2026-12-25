package com.theback.worldgen.inffield;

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
import org.joml.SimplexNoise;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Headless synthesizer and Paper {@link ChunkGenerator} for Backrooms Infinite Field
 * ({@code y ∈ [30..135]}), matching upstream {@code InfGrassChunkGenerator}.
 *
 * <p>Uses {@link SimplexNoise#noise(float, float)} provided by Paper's runtime JOML dependency
 * (never shaded). In {@code parallel-deterministic} mode, evaluates neighbor chunks
 * {@code (cx - 1, cz)}, {@code (cx, cz - 1)}, and {@code (cx, cz)} clipped to chunk
 * {@code (cx, cz)} so X feature spill ({@code exit}/{@code feature1}, width 20) and Z utility-pole
 * spill ({@code sampler * 10.0}) are completely chunk-order independent.
 */
public final class InfGrassChunkGenerator extends ChunkGenerator {
    public static final String LEVEL_ID = "infinite_field";
    public static final int MIN_Y = 30;
    public static final int MAX_Y = 135;
    public static final int DIRT_Y = 30;
    public static final int DEFAULT_EXIT_SPAWN_RADIUS = 300;
    public static final long SALT_INF_CHUNK = 0x494E_4647_4348_4B31L;

    private static final String DIRT_ID = "spb-revamped:dirt";

    private final StructureRepository templates;
    private final CarrierRegistry registry;
    private final long seed;
    private final int exitSpawnRadius;
    private final int dirtStateId;

    private final ConcurrentHashMap<Integer, BlockData> carrierBlockDataCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, BlockData> vanillaBlockDataCache = new ConcurrentHashMap<>();

    public InfGrassChunkGenerator(
            StructureRepository templates,
            CarrierRegistry registry,
            long seed,
            int exitSpawnRadius
    ) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.registry = Objects.requireNonNull(registry, "registry");
        if (exitSpawnRadius <= 0) {
            throw new IllegalArgumentException("exitSpawnRadius must be > 0, got " + exitSpawnRadius);
        }
        this.seed = seed;
        this.exitSpawnRadius = exitSpawnRadius;
        this.dirtStateId = registry.resolveStateId(DIRT_ID, Map.of());
    }

    public InfGrassChunkGenerator(StructureRepository templates, CarrierRegistry registry, long seed) {
        this(templates, registry, seed, DEFAULT_EXIT_SPAWN_RADIUS);
    }

    public static VirtualStructureWorld createChunkWorld(int cx, int cz) {
        int baseX = cx << 4;
        int baseZ = cz << 4;
        return new VirtualStructureWorld(baseX, MIN_Y, baseZ, baseX + 15, MAX_Y, baseZ + 15);
    }

    public long seed() {
        return seed;
    }

    public int exitSpawnRadius() {
        return exitSpawnRadius;
    }

    /**
     * Synthesizes a complete chunk {@code (cx, cz)} in {@code parallel-deterministic} mode,
     * including clipped neighbor spill from {@code (cx - 1, cz)} and {@code (cx, cz - 1)}.
     */
    public VirtualStructureWorld synthesizeChunk(int cx, int cz) {
        VirtualStructureWorld world = createChunkWorld(cx, cz);
        fillDirtLayer(world, cx, cz);

        // Fixed canonical order ensures 100% chunk-order independence:
        // (cx - 1, cz) may spill exit/feature1 up to +4 blocks into X;
        // (cx, cz - 1) may spill utility_pole up to +10 blocks into Z.
        generateChunkStructures(world, cx - 1, cz, RngSource.forMacroCell(seed, cx - 1, cz, SALT_INF_CHUNK));
        generateChunkStructures(world, cx, cz - 1, RngSource.forMacroCell(seed, cx, cz - 1, SALT_INF_CHUNK));
        generateChunkStructures(world, cx, cz, RngSource.forMacroCell(seed, cx, cz, SALT_INF_CHUNK));
        return world;
    }

    /**
     * Generates a single chunk {@code (cx, cz)} into {@code world} in {@code source-replay} mode,
     * matching upstream {@code InfGrassChunkGenerator.populateNoise()} + {@code generate()}
     * verbatim using the generator's persistent {@code replayRandom} field.
     */
    public void generateChunkReplay(
            VirtualStructureWorld world,
            int cx,
            int cz,
            RngSource replayRandom
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(replayRandom, "replayRandom");
        fillDirtLayer(world, cx, cz);
        generateChunkStructures(world, cx, cz, replayRandom);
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

    private void fillDirtLayer(VirtualStructureWorld world, int cx, int cz) {
        int baseX = cx << 4;
        int baseZ = cz << 4;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                world.setCarrier(baseX + lx, DIRT_Y, baseZ + lz, dirtStateId, registry);
            }
        }
    }

    private void generateChunkStructures(VirtualStructureWorld world, int cx, int cz, RngSource random) {
        int x = cx << 4;
        int z = cz << 4;

        // Raw unscaled JOML SimplexNoise.noise(chunkStartX, 0) matching upstream verbatim
        float sampler = SimplexNoise.noise(x, 0);
        if (sampler >= 0.6f) {
            var poleOpt = templates.find("inf_grass/utility_pole");
            if (poleOpt.isPresent()) {
                var poleTpl = poleOpt.get();
                for (int j = 0; j < 16; j++) {
                    if ((z + j) % 21 == 0) {
                        int poleZ = (int) Math.floor(z + j + sampler * 10.0f);
                        world.placeTemplate(poleTpl, x, 31, poleZ, BlockRotation.NONE, registry);
                    }
                }
            }
        } else {
            float rand = random.nextFloat();
            if (rand < 0.01f) {
                String featurePath = randFeature(isOutsideExitSpawnRadius(x, z), random);
                templates.find(featurePath).ifPresent(tpl ->
                        world.placeTemplate(tpl, x, 31, z, BlockRotation.NONE, registry));
            }
        }
    }

    private static String randFeature(boolean allowExit, RngSource random) {
        int rand = random.nextBetweenInclusive(1, 3);
        if (allowExit && rand == 1) {
            return "inf_grass/exit";
        }
        return "inf_grass/feature" + rand;
    }

    private boolean isOutsideExitSpawnRadius(int x, int z) {
        long distSq = (long) x * (long) x + (long) z * (long) z;
        long radSq = (long) exitSpawnRadius * (long) exitSpawnRadius;
        return distSq >= radSq;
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
