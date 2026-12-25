package com.theback.worldgen.level1;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.worldgen.PerlinNoise;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;

import java.util.Objects;

/**
 * Headless macro-cell synthesizer for Backrooms Level 1 ({@code y ∈ [0..47]}),
 * matching upstream {@code Level1ChunkGenerator}.
 *
 * <p>Macro cell {@code (mx, mz)} is anchored at chunk {@code (mx*5, mz*5)} (block origin
 * {@code (mx*80, mz*80)}) and owns the 5×5 chunk region
 * {@code [mx*80-32 .. mx*80+47] × [0..47] × [mz*80-32 .. mz*80+47]}.
 *
 * <p>Supports both:
 * <ul>
 *   <li>{@code parallel-deterministic}: deterministic world-level {@link PerlinNoise} +
 *       per-macro-cell {@link RngSource#forMacroCell} (100% chunk-order independent).</li>
 *   <li>{@code source-replay}: {@link #generateChunkReplay} accepting the advancing field
 *       {@link RngSource} and {@link PerlinNoise} initialized from it, matching
 *       {@code Level1ChunkGenerator}'s {@code random} + {@code noiseSampler} fields verbatim.</li>
 * </ul>
 */
public final class Level1Synthesizer {
    public static final String LEVEL_ID = "level1";
    public static final int FINAL_MAZE_SIZE = 5;
    public static final int MACRO_CELL_BLOCKS = FINAL_MAZE_SIZE * 16; // 80
    public static final int MACRO_CELL_OFFSET = -32;
    public static final double NOISE_SCALE = 0.002;
    public static final int DEFAULT_EXIT_SPAWN_RADIUS = 300;
    public static final boolean DEFAULT_ENABLE_LEVEL1_ENTRANCE = false;

    public static final long SALT_L1_NOISE = 0x4C31_5F4E_4F49_5345L;
    public static final long SALT_L1_CELL = 0x4C31_5F43_454C_4C31L;
    public static final long SALT_L1_MAZE = 0x4C31_5F4D_415A_4531L;

    private static final String RED_WOOL_ID = "minecraft:red_wool";

    private final StructureRepository templates;
    private final CarrierRegistry registry;
    private final long seed;
    private final int exitSpawnRadius;
    private final boolean enableLevel1Entrance;
    private final PerlinNoise noiseSampler;

    public Level1Synthesizer(
            StructureRepository templates,
            CarrierRegistry registry,
            long seed,
            int exitSpawnRadius,
            boolean enableLevel1Entrance
    ) {
        this(
                templates,
                registry,
                seed,
                exitSpawnRadius,
                enableLevel1Entrance,
                new PerlinNoise(RngSource.forMacroCell(seed, 0, 0, SALT_L1_NOISE))
        );
    }

    public Level1Synthesizer(
            StructureRepository templates,
            CarrierRegistry registry,
            long seed,
            int exitSpawnRadius,
            boolean enableLevel1Entrance,
            PerlinNoise noiseSampler
    ) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.registry = Objects.requireNonNull(registry, "registry");
        if (exitSpawnRadius <= 0) {
            throw new IllegalArgumentException("exitSpawnRadius must be > 0, got " + exitSpawnRadius);
        }
        this.seed = seed;
        this.exitSpawnRadius = exitSpawnRadius;
        this.enableLevel1Entrance = enableLevel1Entrance;
        this.noiseSampler = Objects.requireNonNull(noiseSampler, "noiseSampler");
    }

    public Level1Synthesizer(StructureRepository templates, CarrierRegistry registry, long seed) {
        this(templates, registry, seed, DEFAULT_EXIT_SPAWN_RADIUS, DEFAULT_ENABLE_LEVEL1_ENTRANCE);
    }

    public static int chunkToMacro(int chunkCoord) {
        return Math.floorDiv(chunkCoord + 2, FINAL_MAZE_SIZE);
    }

    public static int macroOriginX(int mx) {
        return mx * MACRO_CELL_BLOCKS;
    }

    public static int macroOriginZ(int mz) {
        return mz * MACRO_CELL_BLOCKS;
    }

    public static int macroMinX(int mx) {
        return macroOriginX(mx) + MACRO_CELL_OFFSET;
    }

    public static int macroMinZ(int mz) {
        return macroOriginZ(mz) + MACRO_CELL_OFFSET;
    }

    public static VirtualStructureWorld createMacroCellWorld(int mx, int mz) {
        int minX = macroMinX(mx);
        int minZ = macroMinZ(mz);
        return new VirtualStructureWorld(
                minX,
                VirtualStructureWorld.LEVEL1_MIN_Y,
                minZ,
                minX + MACRO_CELL_BLOCKS - 1,
                VirtualStructureWorld.LEVEL1_MAX_Y,
                minZ + MACRO_CELL_BLOCKS - 1
        );
    }

    public long seed() {
        return seed;
    }

    public int exitSpawnRadius() {
        return exitSpawnRadius;
    }

    public boolean enableLevel1Entrance() {
        return enableLevel1Entrance;
    }

    public PerlinNoise noiseSampler() {
        return noiseSampler;
    }

    /**
     * Synthesizes a complete Level 1 macro cell in {@code parallel-deterministic} mode
     * (100% chunk-order independent).
     */
    public VirtualStructureWorld synthesize(int mx, int mz) {
        VirtualStructureWorld world = createMacroCellWorld(mx, mz);
        int x = macroOriginX(mx);
        int z = macroOriginZ(mz);

        if (mx == 0 && mz == 0) {
            placeTemplate(world, "level1/stairwell_1", -1, 19, -1, BlockRotation.NONE);
            RngSource mazeRng = RngSource.forMacroCell(seed, mx, mz, SALT_L1_MAZE);
            Level1MazeGenerator maze = new Level1MazeGenerator(8, 10, 10, x, z, LEVEL_ID);
            maze.setup(world, false, templates, registry, mazeRng);
            return world;
        }

        RngSource cellRng = RngSource.forMacroCell(seed, mx, mz, SALT_L1_CELL);
        double noise1 = noiseSampler.sample(x * NOISE_SCALE, 0.0, z * NOISE_SCALE);

        if (isOutsideExitSpawnRadius(x, z) && noise1 <= 0.0) {
            boolean exitToLevel2 = cellRng.nextBoolean();
            if (exitToLevel2) {
                placeTemplate(world, "level1/stairwell2_1", x + 16, 11, z + 16, BlockRotation.NONE);
            } else if (enableLevel1Entrance) {
                placeTemplate(world, "level1/stairwell324_1", x + 16, 20, z + 16, BlockRotation.NONE);
            }
        }

        if (noise1 > 0.0) {
            if (placeMegaRoomPair(world, x, z, cellRng)) {
                return world;
            }
        }

        if (!RED_WOOL_ID.equals(world.getBlock(x, 19, z).blockId())) {
            RngSource mazeRng = RngSource.forMacroCell(seed, mx, mz, SALT_L1_MAZE);
            Level1MazeGenerator maze = new Level1MazeGenerator(8, 10, 10, x, z, LEVEL_ID);
            maze.setup(world, true, templates, registry, mazeRng);
        }

        return world;
    }

    /**
     * Generates a single chunk {@code (cx, cz)} into {@code world} in {@code source-replay} mode,
     * matching upstream {@code Level1ChunkGenerator.generate()} verbatim using the generator's
     * persistent {@code replayRandom} + {@code replayNoiseSampler} fields and {@code stream}.
     */
    public void generateChunkReplay(
            VirtualStructureWorld world,
            int cx,
            int cz,
            RngSource replayRandom,
            PerlinNoise replayNoiseSampler,
            RngSource.ReplayStream stream
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(replayRandom, "replayRandom");
        Objects.requireNonNull(replayNoiseSampler, "replayNoiseSampler");
        Objects.requireNonNull(stream, "stream");

        int x = cx * 16;
        int z = cz * 16;

        if (cx == 0 && cz == 0) {
            placeTemplate(world, "level1/stairwell_1", -1, 19, -1, BlockRotation.NONE);
            Level1MazeGenerator maze = new Level1MazeGenerator(8, 10, 10, x, z, LEVEL_ID);
            maze.setupReplay(world, false, templates, registry, stream);
            return;
        }

        if (cx % FINAL_MAZE_SIZE != 0 || cz % FINAL_MAZE_SIZE != 0) {
            return;
        }

        double noise1 = replayNoiseSampler.sample(x * NOISE_SCALE, 0.0, z * NOISE_SCALE);

        if (isOutsideExitSpawnRadius(x, z) && noise1 <= 0.0) {
            boolean exitToLevel2 = replayRandom.nextBoolean();
            if (exitToLevel2) {
                placeTemplate(world, "level1/stairwell2_1", x + 16, 11, z + 16, BlockRotation.NONE);
            } else if (enableLevel1Entrance) {
                placeTemplate(world, "level1/stairwell324_1", x + 16, 20, z + 16, BlockRotation.NONE);
            }
        }

        if (noise1 > 0.0) {
            if (placeMegaRoomPair(world, x, z, replayRandom)) {
                return;
            }
        }

        if (!RED_WOOL_ID.equals(world.getBlock(x, 19, z).blockId())) {
            Level1MazeGenerator maze = new Level1MazeGenerator(8, 10, 10, x, z, LEVEL_ID);
            maze.setupReplay(world, true, templates, registry, stream);
        }
    }

    private boolean placeMegaRoomPair(VirtualStructureWorld world, int x, int z, RngSource random) {
        var megaOpt = templates.find("level1/megaroom1");
        if (megaOpt.isEmpty()) {
            return false;
        }
        var megaTpl = megaOpt.get();
        world.placeTemplate(megaTpl, x - 32, 19, z - 32, BlockRotation.NONE, registry);
        world.placeTemplate(megaTpl, x, 19, z - 32, BlockRotation.NONE, registry);

        int lightNum = random.nextBetweenInclusive(1, 6);
        templates.find("level1/light" + lightNum).ifPresent(lightTpl -> {
            world.placeTemplate(lightTpl, x - 32, 19, z - 32, BlockRotation.NONE, registry);
            world.placeTemplate(lightTpl, x, 19, z - 32, BlockRotation.NONE, registry);
        });
        return true;
    }

    private void placeTemplate(
            VirtualStructureWorld world,
            String templatePath,
            int x,
            int y,
            int z,
            BlockRotation rotation
    ) {
        templates.find(templatePath).ifPresent(tpl ->
                world.placeTemplate(tpl, x, y, z, rotation, registry));
    }

    private boolean isOutsideExitSpawnRadius(int x, int z) {
        long distSq = (long) x * (long) x + (long) z * (long) z;
        long radSq = (long) exitSpawnRadius * (long) exitSpawnRadius;
        return distSq >= radSq;
    }
}
