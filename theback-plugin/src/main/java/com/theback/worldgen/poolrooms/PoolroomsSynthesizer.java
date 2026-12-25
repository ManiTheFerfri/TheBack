package com.theback.worldgen.poolrooms;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.PerlinNoise;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Headless macro-cell synthesizer for Backrooms Poolrooms ({@code y ∈ [0..119]}),
 * matching upstream {@code PoolroomsChunkGenerator}.
 *
 * <p>Macro cell {@code (mx, mz)} is anchored at chunk {@code (mx*5, mz*5)} (block origin
 * {@code (mx*80, mz*80)}) and owns the 5×5 chunk region
 * {@code [mx*80-32 .. mx*80+47] × [0..119] × [mz*80-32 .. mz*80+47]}.
 */
public final class PoolroomsSynthesizer {
    public static final String LEVEL_ID = "poolrooms";
    public static final int FINAL_MAZE_SIZE = 5;
    public static final int MACRO_CELL_BLOCKS = FINAL_MAZE_SIZE * 16; // 80
    public static final int MACRO_CELL_OFFSET = -32;
    public static final double NOISE_SCALE = 0.002;
    public static final int DEFAULT_EXIT_SPAWN_RADIUS = 300;

    public static final long SALT_POOL_NOISE = 0x504F_4F4C_4E4F_4953L;
    public static final long SALT_POOL_CELL = 0x504F_4F4C_4345_4C4CL;
    public static final long SALT_POOL_MEGA = 0x504F_4F4C_4D45_4741L;
    public static final long SALT_POOL_MAZE = 0x504F_4F4C_4D41_5A45L;

    private static final String PURPLE_WOOL_ID = "minecraft:purple_wool";
    private static final List<String> MAIN_MEGA_ROOM_LIST = List.of(
            "16x16", "16x24", "16x32", "24x16", "24x24", "24x32", "32x16", "32x24", "32x32"
    );

    private final StructureRepository templates;
    private final CarrierRegistry registry;
    private final long seed;
    private final int exitSpawnRadius;
    private final PerlinNoise noiseSampler;

    public PoolroomsSynthesizer(
            StructureRepository templates,
            CarrierRegistry registry,
            long seed,
            int exitSpawnRadius
    ) {
        this(
                templates,
                registry,
                seed,
                exitSpawnRadius,
                new PerlinNoise(RngSource.forMacroCell(seed, 0, 0, SALT_POOL_NOISE))
        );
    }

    public PoolroomsSynthesizer(
            StructureRepository templates,
            CarrierRegistry registry,
            long seed,
            int exitSpawnRadius,
            PerlinNoise noiseSampler
    ) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.registry = Objects.requireNonNull(registry, "registry");
        if (exitSpawnRadius <= 0) {
            throw new IllegalArgumentException("exitSpawnRadius must be > 0, got " + exitSpawnRadius);
        }
        this.seed = seed;
        this.exitSpawnRadius = exitSpawnRadius;
        this.noiseSampler = Objects.requireNonNull(noiseSampler, "noiseSampler");
    }

    public PoolroomsSynthesizer(StructureRepository templates, CarrierRegistry registry, long seed) {
        this(templates, registry, seed, DEFAULT_EXIT_SPAWN_RADIUS);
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
                VirtualStructureWorld.POOLROOMS_MIN_Y,
                minZ,
                minX + MACRO_CELL_BLOCKS - 1,
                VirtualStructureWorld.POOLROOMS_MAX_Y,
                minZ + MACRO_CELL_BLOCKS - 1
        );
    }

    public long seed() {
        return seed;
    }

    public int exitSpawnRadius() {
        return exitSpawnRadius;
    }

    public PerlinNoise noiseSampler() {
        return noiseSampler;
    }

    /**
     * Synthesizes a complete Poolrooms macro cell in {@code parallel-deterministic} mode
     * (100% chunk-order independent).
     */
    public VirtualStructureWorld synthesize(int mx, int mz) {
        VirtualStructureWorld world = createMacroCellWorld(mx, mz);
        int x = macroOriginX(mx);
        int z = macroOriginZ(mz);

        if (mx == 0 && mz == 0) {
            placeTemplate(world, "poolrooms/entrance", 0, 18, 0, BlockRotation.NONE);
            RngSource mazeRng = RngSource.forMacroCell(seed, mx, mz, SALT_POOL_MAZE);
            PoolroomsMazeGenerator maze = new PoolroomsMazeGenerator(8, 10, 10, x, z, "poolrooms/sky");
            maze.setup(world, templates, registry, mazeRng);
            return world;
        }

        if (isOutsideExitSpawnRadius(x, z)) {
            RngSource cellRng = RngSource.forMacroCell(seed, mx, mz, SALT_POOL_CELL);
            if (cellRng.nextBetweenInclusive(0, 4) == 0) {
                placeTemplate(world, "poolrooms/poolrooms_exit", x - 24, 18, z - 24, BlockRotation.NONE);
                placeTemplate(world, "poolrooms/poolrooms_exit2", x - 32, 39, z + 17, BlockRotation.NONE);
            }
        }

        double noise = noiseSampler.sample(x * NOISE_SCALE, 0.0, z * NOISE_SCALE);
        boolean shouldSky = noise > 0.0;

        RngSource megaRng = RngSource.forMacroCell(seed, mx, mz, SALT_POOL_MEGA);
        generateMegaRooms(world, shouldSky, x - 32, z - 32, megaRng);

        RngSource mazeRng = RngSource.forMacroCell(seed, mx, mz, SALT_POOL_MAZE);
        PoolroomsMazeGenerator maze = new PoolroomsMazeGenerator(
                8, 10, 10, x, z, "poolrooms/" + (shouldSky ? "sky" : "dark"));
        maze.setup(world, templates, registry, mazeRng);
        return world;
    }

    /**
     * Generates a single chunk {@code (cx, cz)} into {@code world} in {@code source-replay} mode,
     * matching upstream {@code PoolroomsChunkGenerator.generate()} verbatim using the generator's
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
            placeTemplate(world, "poolrooms/entrance", 0, 18, 0, BlockRotation.NONE);
            PoolroomsMazeGenerator maze = new PoolroomsMazeGenerator(8, 10, 10, x, z, "poolrooms/sky");
            maze.setupReplay(world, templates, registry, stream);
            return;
        }

        if (cx % FINAL_MAZE_SIZE != 0 || cz % FINAL_MAZE_SIZE != 0) {
            return;
        }

        if (isOutsideExitSpawnRadius(x, z)) {
            int exit = replayRandom.nextBetweenInclusive(0, 4);
            if (exit == 0) {
                placeTemplate(world, "poolrooms/poolrooms_exit", x - 24, 18, z - 24, BlockRotation.NONE);
                placeTemplate(world, "poolrooms/poolrooms_exit2", x - 32, 39, z + 17, BlockRotation.NONE);
            }
        }

        double noise = replayNoiseSampler.sample(x * NOISE_SCALE, 0.0, z * NOISE_SCALE);
        boolean shouldSky = noise > 0.0;

        generateMegaRooms(world, shouldSky, x - 32, z - 32, stream.nextRandom());

        PoolroomsMazeGenerator maze = new PoolroomsMazeGenerator(
                8, 10, 10, x, z, "poolrooms/" + (shouldSky ? "sky" : "dark"));
        maze.setupReplay(world, templates, registry, stream);
    }

    /**
     * Exact port of upstream {@code PoolroomsChunkGenerator.generateMegaRooms}.
     * Silently skips absent templates such as {@code poolrooms/dark/megaroom_16x16_1}
     * and {@code poolrooms/dark/megaroom_16x24_3}.
     */
    public void generateMegaRooms(
            VirtualStructureWorld world,
            boolean sky,
            int originX,
            int originZ,
            RngSource random
    ) {
        int size = 8;
        int rows = 10;
        int cols = 10;
        String levelDirectory = sky ? "poolrooms/sky" : "poolrooms/dark";

        int w = random.nextBetweenInclusive(1, 6);
        int p = random.nextBetweenInclusive(1, 3);

        String roomPath = switch (w) {
            case 1 -> levelDirectory + "/megaroom_16x16_" + p;
            case 2 -> levelDirectory + "/megaroom_16x24_" + p;
            case 3 -> levelDirectory + "/megaroom_16x32_" + p;
            case 4 -> levelDirectory + "/megaroom_24x24_" + p;
            case 5 -> levelDirectory + "/megaroom_24x32_" + p;
            default -> levelDirectory + "/megaroom_32x32_" + p;
        };

        int directoryLength = levelDirectory.length();
        int roomWidth = Integer.parseInt(roomPath.substring(directoryLength + 10, directoryLength + 12));
        int roomHeight = Integer.parseInt(roomPath.substring(directoryLength + 13, directoryLength + 15));

        int randX = random.nextBetweenInclusive(1, cols - (1 + (roomWidth / size)));
        int randY = random.nextBetweenInclusive(1, rows - (1 + (roomHeight / size)));

        int initX = randX + ((size - 1) * randX) + originX;
        int initZ = randY + ((size - 1) * randY) + originZ;

        Optional<StructureTemplate> optional = templates.find(roomPath);
        if (optional.isPresent() && !PURPLE_WOOL_ID.equals(world.getBlock(initX, 18, initZ).blockId())) {
            world.placeTemplate(optional.get(), initX, 18, initZ, BlockRotation.NONE, registry);
        }

        List<String> megaRoomList = new ArrayList<>(MAIN_MEGA_ROOM_LIST);
        while (!megaRoomList.isEmpty()) {
            int ind = random.nextBetweenInclusive(0, megaRoomList.size() - 1);
            String currentMegaRoom = megaRoomList.get(ind);
            int xx = Integer.parseInt(currentMegaRoom.substring(0, 2));
            int yy = Integer.parseInt(currentMegaRoom.substring(3, 5));
            p = random.nextBetweenInclusive(1, 3);

            BlockRotation rotation;
            if (yy < xx) {
                rotation = BlockRotation.COUNTERCLOCKWISE_90;
                roomPath = levelDirectory + "/megaroom_" + yy + "x" + xx + "_" + p;
            } else {
                rotation = BlockRotation.NONE;
                roomPath = levelDirectory + "/megaroom_" + xx + "x" + yy + "_" + p;
            }
            roomWidth = xx;
            roomHeight = yy;

            boolean placed = false;
            for (int ay = 1; ay < rows - (roomHeight / size); ay++) {
                for (int ax = 1; ax < cols - (roomWidth / size); ax++) {
                    if (placed) {
                        continue;
                    }
                    int sx = ax + ((size - 1) * ax) + originX;
                    int sz = ay + ((size - 1) * ay) + originZ;

                    boolean clear = true;
                    for (int ry = -1; ry <= roomHeight && clear; ry++) {
                        for (int bx = -1; bx <= roomWidth; bx++) {
                            if (PURPLE_WOOL_ID.equals(world.getBlock(sx + bx, 18, sz + ry).blockId())) {
                                clear = false;
                                break;
                            }
                        }
                    }

                    if (clear) {
                        optional = templates.find(roomPath);
                        if (optional.isPresent()) {
                            if (rotation == BlockRotation.COUNTERCLOCKWISE_90) {
                                world.placeTemplate(optional.get(), sx, 18, sz + (roomHeight - 1), rotation, registry);
                            } else {
                                world.placeTemplate(optional.get(), sx, 18, sz, rotation, registry);
                            }
                            placed = true;
                            break;
                        }
                    }
                }
            }
            megaRoomList.remove(ind);
        }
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
