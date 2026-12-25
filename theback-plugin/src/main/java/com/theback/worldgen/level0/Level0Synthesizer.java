package com.theback.worldgen.level0;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.RngSource;
import com.theback.worldgen.VirtualStructureWorld;
import com.theback.worldgen.VirtualStructureWorld.BlockEntry;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Headless macro-cell synthesizer for Backrooms Level 0 ({@code y ∈ [0..63]}),
 * matching upstream {@code Level0ChunkGenerator}, {@code DrawingMarkerBlockEntity},
 * and {@code FluorescentLightBlockEntity}.
 *
 * <p>Macro cell {@code (mx, mz)} is anchored at chunk {@code (mx*5, mz*5)} (block origin
 * {@code (mx*80, mz*80)}) and owns the 5×5 chunk region
 * {@code [mx*80-32 .. mx*80+47] × [0..63] × [mz*80-32 .. mz*80+47]}.
 *
 * <p>Supports both:
 * <ul>
 *   <li>{@code parallel-deterministic}: pure per-macro-cell synthesis using {@link RngSource#forMacroCell}
 *       with 2-phase {@link #hasActiveMega12(long, int, int)} neighbor arbitration (100% chunk-order independent).</li>
 *   <li>{@code source-replay}: advancing {@link RngSource.ReplayStream} matching the Fabric parity dumper's
 *       exact {@code Random.create()} call sequence and cross-macro-cell {@code RED_WOOL} checks.</li>
 * </ul>
 */
public final class Level0Synthesizer {
    public static final String LEVEL_ID = "level0";
    public static final int FINAL_MAZE_SIZE = 5;
    public static final int MACRO_CELL_BLOCKS = FINAL_MAZE_SIZE * 16; // 80
    public static final int MACRO_CELL_OFFSET = -32;
    public static final int DEFAULT_EXIT_SPAWN_RADIUS = 300;

    public static final long SALT_L0_CELL = 0x4C30_5F43_454C_4C31L;
    public static final long SALT_L0_BODY = 0x4C30_5F42_4F44_5931L;
    public static final long SALT_L0_ROOF = 0x4C30_5F52_4F4F_4631L;
    public static final long SALT_L0_POST = 0x4C30_5F50_4F53_5431L;

    private static final String CEILING_TILE_ID = "spb-revamped:ceiling_tile";
    private static final String GHOST_CEILING_TILE_ID = "spb-revamped:ghost_ceiling_tile";
    private static final String FLUORESCENT_LIGHT_ID = "spb-revamped:fluorescent_light";
    private static final String RED_WOOL_ID = "minecraft:red_wool";
    private static final String CYAN_WOOL_ID = "minecraft:cyan_wool";

    private final StructureRepository templates;
    private final CarrierRegistry registry;
    private final long seed;
    private final int exitSpawnRadius;

    private final int ceilingTileStateId;
    private final int ghostCeilingTileStateId;

    public Level0Synthesizer(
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
        this.ceilingTileStateId = registry.resolveStateId(CEILING_TILE_ID, Map.of());
        this.ghostCeilingTileStateId = registry.resolveStateId(GHOST_CEILING_TILE_ID, Map.of());
    }

    public Level0Synthesizer(StructureRepository templates, CarrierRegistry registry, long seed) {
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
                VirtualStructureWorld.LEVEL0_MIN_Y,
                minZ,
                minX + MACRO_CELL_BLOCKS - 1,
                VirtualStructureWorld.LEVEL0_MAX_Y,
                minZ + MACRO_CELL_BLOCKS - 1
        );
    }

    public long seed() {
        return seed;
    }

    public int exitSpawnRadius() {
        return exitSpawnRadius;
    }

    /**
     * Phase 1 of {@code parallel-deterministic} {@code isNearMegaRooms}:
     * returns {@code true} for {@code (0, 0)}, or when the single macro-cell RNG roll selects
     * {@code megaRooms == 1} and {@code megaType ∈ {1, 2}}.
     */
    public static boolean wantsMega12(long seed, int mx, int mz) {
        if (mx == 0 && mz == 0) {
            return true;
        }
        RngSource rng = RngSource.forMacroCell(seed, mx, mz, SALT_L0_CELL);
        boolean isMega = rng.nextBetweenInclusive(1, 2) == 1;
        int megaType = isMega ? rng.nextBetweenInclusive(1, 6) : 0;
        return megaType == 1 || megaType == 2;
    }

    /**
     * Deterministic symmetric priority hash for resolving adjacent {@code wantsMega12} conflicts
     * in {@code parallel-deterministic} mode.
     */
    public static long mix64(long seed, int mx, int mz) {
        long h = RngSource.mix64(seed ^ (SALT_L0_CELL * RngSource.GOLDEN_GAMMA));
        h = RngSource.mix64(h + ((long) mx * RngSource.GOLDEN_GAMMA));
        return RngSource.mix64(h + ((long) mz * 0xBF58476D1CE4E5B9L));
    }

    /**
     * Phase 2 of {@code parallel-deterministic} {@code isNearMegaRooms}:
     * {@code (0, 0)} always wins; otherwise a cell keeps its mega-room 1/2 iff it wants one
     * and no 8-neighbor is {@code (0, 0)} or has {@code wantsMega12} with higher {@link #mix64}.
     */
    public static boolean hasActiveMega12(long seed, int mx, int mz) {
        if (mx == 0 && mz == 0) {
            return true;
        }
        if (!wantsMega12(seed, mx, mz)) {
            return false;
        }
        long myPriority = mix64(seed, mx, mz);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int nx = mx + dx;
                int nz = mz + dz;
                if (nx == 0 && nz == 0) {
                    return false;
                }
                if (wantsMega12(seed, nx, nz)) {
                    long np = mix64(seed, nx, nz);
                    if (np > myPriority || (np == myPriority && compareCoords(nx, nz, mx, mz) > 0)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static int compareCoords(int ax, int az, int bx, int bz) {
        int cmp = Integer.compare(ax, bx);
        return cmp != 0 ? cmp : Integer.compare(az, bz);
    }

    /**
     * Returns {@code true} if any 8-neighbor macro cell has an active mega-room 1 or 2.
     */
    public static boolean isNearMegaRooms(long seed, int mx, int mz) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                if (hasActiveMega12(seed, mx + dx, mz + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Upstream world-space {@code isNearMegaRooms} check used in {@code source-replay} mode:
     * checks {@code RED_WOOL} at {@code (x + i, 19, z + j)} for {@code i, j ∈ {-80, 0, +80}}.
     */
    public static boolean isNearMegaRoomsWorld(VirtualStructureWorld world, int x, int z) {
        for (int i = -80; i <= 80; i += 80) {
            for (int j = -80; j <= 80; j += 80) {
                if (RED_WOOL_ID.equals(world.getBlock(x + i, 19, z + j).blockId())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Synthesizes a complete Level 0 macro cell in {@code parallel-deterministic} mode
     * (100% chunk-order independent, including roof pass and post-synthesis resolution).
     */
    public VirtualStructureWorld synthesize(int mx, int mz) {
        VirtualStructureWorld world = createMacroCellWorld(mx, mz);
        int x = macroOriginX(mx);
        int z = macroOriginZ(mz);

        RngSource cellRng = RngSource.forMacroCell(seed, mx, mz, SALT_L0_CELL);
        // Unconditional draw matching upstream Level0ChunkGenerator.generate()
        int megaRooms = cellRng.nextBetweenInclusive(1, 2);

        if (mx == 0 && mz == 0) {
            placeSpawnCell(world, x, z);
        } else {
            RngSource bodyRng = RngSource.forMacroCell(seed, mx, mz, SALT_L0_BODY);
            if (isOutsideExitSpawnRadius(x, z) && megaRooms != 1) {
                placeTemplate(world, "level0/stairwell_0", x + 15, 4, z + 15, BlockRotation.NONE);
            }

            if (megaRooms == 1) {
                if (!isNearMegaRooms(seed, mx, mz)) {
                    int megaType = cellRng.nextBetweenInclusive(1, 6);
                    if (megaType == 1 || megaType == 2) {
                        if (hasActiveMega12(seed, mx, mz)) {
                            placeMegaRoomQuad(world, "level0/megaroom" + megaType, x, z);
                        } else {
                            Level0MazeGenerator maze = new Level0MazeGenerator(16, 5, 5, x, z, LEVEL_ID);
                            maze.setup(world, templates, registry, bodyRng);
                        }
                    } else {
                        placeTemplate(world, "level0/megaroom" + megaType, x - 16, 18, z - 16, BlockRotation.NONE);
                        Level0MazeGenerator maze = new Level0MazeGenerator(16, 5, 5, x, z, LEVEL_ID);
                        maze.setup(world, templates, registry, bodyRng);
                    }
                } else {
                    Level0MazeGenerator maze = new Level0MazeGenerator(16, 5, 5, x, z, LEVEL_ID);
                    maze.setup(world, templates, registry, bodyRng);
                }
            } else {
                Level0MazeGenerator maze = new Level0MazeGenerator(16, 5, 5, x, z, LEVEL_ID);
                maze.setup(world, templates, registry, bodyRng);
            }
        }

        // Roof pass runs AFTER mega-rooms & maze across all 25 chunks of the macro cell
        RngSource roofRng = RngSource.forMacroCell(seed, mx, mz, SALT_L0_ROOF);
        int anchorChunkX = mx * FINAL_MAZE_SIZE;
        int anchorChunkZ = mz * FINAL_MAZE_SIZE;
        for (int dcx = -2; dcx <= 2; dcx++) {
            for (int dcz = -2; dcz <= 2; dcz++) {
                runRoofPass(world, (anchorChunkX + dcx) * 16, (anchorChunkZ + dcz) * 16, () -> roofRng);
            }
        }

        // Post-roof fluorescent_light -> ceiling_tile swap & drawing_marker resolution
        RngSource postRng = RngSource.forMacroCell(seed, mx, mz, SALT_L0_POST);
        resolvePostSynthesis(world, () -> postRng);
        return world;
    }

    public static long packPos(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
    }

    /**
     * Generates a single chunk {@code (cx, cz)} into {@code world} in {@code source-replay} mode,
     * matching upstream {@code Level0ChunkGenerator.generate()} and {@code Level0ChunkGeneratorRngMixin}
     * verbatim. Draws one child seed per placed {@code spb-revamped:drawing_marker} block entity at
     * placement time (matching {@code DrawingMarkerBlockEntity.<init>}) so the stream stays exact
     * (e.g. {@code level0 (0, 0)} consumes {@code 1 + 28 + 8 = 37} draws).
     */
    public void generateChunkReplay(
            VirtualStructureWorld world,
            int cx,
            int cz,
            RngSource.ReplayStream stream
    ) {
        generateChunkReplay(world, cx, cz, stream, null);
    }

    /**
     * Generates a single chunk {@code (cx, cz)} into {@code world} in {@code source-replay} mode,
     * recording each placed {@code spb-revamped:drawing_marker}'s placement-time {@link RngSource}
     * into {@code drawingMarkerRngs} (keyed by {@link #packPos(int, int, int)}) for exact reuse in
     * {@link #resolvePostSynthesisReplay(VirtualStructureWorld, Map, Supplier)}.
     *
     * <p>The caller's {@code world} buffer must cover all placed templates so
     * {@link #recordDrawingMarkerSeeds} consumes every placement-time marker seed.
     */
    public void generateChunkReplay(
            VirtualStructureWorld world,
            int cx,
            int cz,
            RngSource.ReplayStream stream,
            Map<Long, RngSource> drawingMarkerRngs
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(stream, "stream");

        Level0MazeGenerator.TemplatePlacementListener listener =
                (tpl, px, py, pz, rot) -> recordDrawingMarkerSeeds(world, tpl, px, py, pz, rot, stream, drawingMarkerRngs);

        int x = cx * 16;
        int z = cz * 16;
        RngSource random = stream.nextRandom();
        int megaRooms = random.nextBetweenInclusive(1, 2);

        if (cx == 0 && cz == 0) {
            placeSpawnCellReplay(world, x, z, stream, drawingMarkerRngs);
        } else if (cx % FINAL_MAZE_SIZE == 0 && cz % FINAL_MAZE_SIZE == 0) {
            if (isOutsideExitSpawnRadius(x, z) && megaRooms != 1) {
                placeTemplateReplay(world, "level0/stairwell_0", x + 15, 4, z + 15, BlockRotation.NONE, stream, drawingMarkerRngs);
            }

            if (megaRooms == 1) {
                if (!isNearMegaRoomsWorld(world, x, z)) {
                    megaRooms = random.nextBetweenInclusive(1, 6);
                    if (megaRooms == 1 || megaRooms == 2) {
                        placeMegaRoomQuadReplay(world, "level0/megaroom" + megaRooms, x, z, stream, drawingMarkerRngs);
                    } else {
                        placeTemplateReplay(world, "level0/megaroom" + megaRooms, x - 16, 18, z - 16, BlockRotation.NONE, stream, drawingMarkerRngs);
                        Level0MazeGenerator maze = new Level0MazeGenerator(16, 5, 5, x, z, LEVEL_ID);
                        maze.setupReplay(world, templates, registry, stream, listener);
                    }
                } else {
                    Level0MazeGenerator maze = new Level0MazeGenerator(16, 5, 5, x, z, LEVEL_ID);
                    maze.setupReplay(world, templates, registry, stream, listener);
                }
            } else {
                Level0MazeGenerator maze = new Level0MazeGenerator(16, 5, 5, x, z, LEVEL_ID);
                maze.setupReplay(world, templates, registry, stream, listener);
            }
        }

        // Roof pass always runs for every chunk, calling getRoof() and randRotation() unconditionally
        runRoofPassReplay(world, x, z, stream, drawingMarkerRngs);
    }

    /**
     * Runs Level 0 post-synthesis resolution across the entire {@code world} buffer:
     * <ol>
     *   <li><b>Fluorescent light ceiling swap</b> (matching {@code FluorescentLightBlockEntity.tick()}):
     *       every {@code spb-revamped:fluorescent_light} whose {@code pos.down()} is non-air is replaced
     *       with {@code spb-revamped:ceiling_tile}. Note: upstream's {@code copy} property is aliased
     *       to the same runtime carrier state in {@code carrier-manifest.json} and preserved verbatim
     *       in {@link VirtualStructureWorld} block props.</li>
     *   <li><b>Drawing marker resolution</b> (matching {@code DrawingMarkerBlockEntity.tick()}):
     *       for every {@code spb-revamped:drawing_marker}, draws {@code rand ∈ [1..4]} and {@code rand2 ∈ [1..10]}.
     *       If {@code rand2 == 1 && !type}, places {@code arrow1..4}; if {@code rand2 == 1 && type}, places
     *       {@code wall_small_1} ({@code rand ∈ {2,4}}) or {@code wall_small_2} ({@code rand ∈ {1,3}}),
     *       preserving {@code facing}; otherwise replaces with {@code minecraft:air}.</li>
     * </ol>
     *
     * @return total number of blocks replaced (lights swapped + drawing markers resolved)
     */
    public int resolvePostSynthesis(VirtualStructureWorld world, Supplier<RngSource> rngSupplier) {
        return resolvePostSynthesisReplay(world, null, rngSupplier);
    }

    /**
     * Variant of {@link #resolvePostSynthesis} for {@code source-replay} mode that reuses each
     * {@code spb-revamped:drawing_marker}'s placement-time {@link RngSource} recorded in
     * {@code drawingMarkerRngs} (keyed by {@link #packPos(int, int, int)}).
     */
    public int resolvePostSynthesisReplay(
            VirtualStructureWorld world,
            Map<Long, RngSource> drawingMarkerRngs,
            Supplier<RngSource> fallbackRngSupplier
    ) {
        if (world.isPaged()) {
            throw new IllegalArgumentException(
                    "Unbounded paged world requires resolvePostSynthesisReplayInBounds(...)");
        }
        return resolvePostSynthesisReplayInBounds(
                world,
                world.minX(),
                world.maxX(),
                world.minY(),
                world.maxY(),
                world.minZ(),
                world.maxZ(),
                drawingMarkerRngs,
                fallbackRngSupplier
        );
    }

    /**
     * Resolves fluorescent light ceiling swaps and {@code spb-revamped:drawing_marker} entities
     * strictly inside {@code [minX..maxX] × [minY..maxY] × [minZ..maxZ]}. Safe for chunk-paged
     * sparse replay worlds whose {@code minX/maxX/minZ/maxZ} are unbounded.
     */
    public int resolvePostSynthesisReplayInBounds(
            VirtualStructureWorld world,
            int minX,
            int maxX,
            int minY,
            int maxY,
            int minZ,
            int maxZ,
            Map<Long, RngSource> drawingMarkerRngs,
            Supplier<RngSource> fallbackRngSupplier
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(fallbackRngSupplier, "fallbackRngSupplier");

        int replaced = 0;

        // Pass 1: FluorescentLightBlockEntity.tick() — swap occluded lights to ceiling_tile
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    BlockEntry entry = world.getBlock(x, y, z);
                    if (entry.isCarrier() && FLUORESCENT_LIGHT_ID.equals(entry.blockId())) {
                        if (!world.getBlock(x, y - 1, z).isAir()) {
                            world.setCarrier(x, y, z, ceilingTileStateId, registry);
                            replaced++;
                        }
                    }
                }
            }
        }

        // Pass 2: DrawingMarkerBlockEntity.tick() — resolve every drawing_marker to arrow/wall_small or air
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    BlockEntry entry = world.getBlock(x, y, z);
                    if (entry.isWorldgenMarker() && StructureTemplate.DRAWING_MARKER_ID.equals(entry.blockId())) {
                        RngSource rng = drawingMarkerRngs != null
                                ? drawingMarkerRngs.get(packPos(x, y, z))
                                : null;
                        if (rng == null) {
                            rng = fallbackRngSupplier.get();
                        }
                        int rand = rng.nextBetweenInclusive(1, 4);
                        int rand2 = rng.nextBetweenInclusive(1, 10);
                        boolean type = Boolean.parseBoolean(entry.props().getOrDefault("type", "false"));
                        String facing = entry.props().getOrDefault("facing", "north");

                        if (rand2 == 1 && !type) {
                            String arrowId = switch (rand) {
                                case 2 -> "spb-revamped:arrow2";
                                case 3 -> "spb-revamped:arrow3";
                                case 4 -> "spb-revamped:arrow4";
                                default -> "spb-revamped:arrow1";
                            };
                            world.setCarrier(x, y, z, registry.resolveStateId(arrowId, Map.of("facing", facing)), registry);
                        } else if (rand2 == 1 && type) {
                            String wallId = switch (rand) {
                                case 2, 4 -> "spb-revamped:wall_small_1";
                                default -> "spb-revamped:wall_small_2";
                            };
                            world.setCarrier(x, y, z, registry.resolveStateId(wallId, Map.of("facing", facing)), registry);
                        } else {
                            world.setAir(x, y, z);
                        }
                        replaced++;
                    }
                }
            }
        }

        return replaced;
    }

    /**
     * Convenience overload for {@code parallel-deterministic} callers passing a single {@link RngSource}.
     */
    public int resolvePostSynthesis(VirtualStructureWorld world, RngSource rng) {
        Objects.requireNonNull(rng, "rng");
        return resolvePostSynthesis(world, () -> rng);
    }

    private void placeSpawnCell(VirtualStructureWorld world, int x, int z) {
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                if (i == 0 && j == 0) {
                    world.setCarrier(i, 25, j, ghostCeilingTileStateId, registry);
                } else {
                    world.setCarrier(i, 25, j, ceilingTileStateId, registry);
                }
            }
        }
        world.setCarrier(0, 25, 0, ghostCeilingTileStateId, registry);
        placeMegaRoomQuad(world, "level0/megaroom1", x, z);
    }

    private void placeSpawnCellReplay(
            VirtualStructureWorld world,
            int x,
            int z,
            RngSource.ReplayStream stream,
            Map<Long, RngSource> drawingMarkerRngs
    ) {
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                if (i == 0 && j == 0) {
                    world.setCarrier(i, 25, j, ghostCeilingTileStateId, registry);
                } else {
                    world.setCarrier(i, 25, j, ceilingTileStateId, registry);
                }
            }
        }
        world.setCarrier(0, 25, 0, ghostCeilingTileStateId, registry);
        placeMegaRoomQuadReplay(world, "level0/megaroom1", x, z, stream, drawingMarkerRngs);
    }

    private void placeMegaRoomQuad(VirtualStructureWorld world, String templatePath, int x, int z) {
        templates.find(templatePath).ifPresent(tpl -> {
            world.placeTemplate(tpl, x - 32, 18, z - 32, BlockRotation.NONE, registry);
            world.placeTemplate(tpl, x, 18, z - 32, BlockRotation.NONE, registry);
            world.placeTemplate(tpl, x - 32, 18, z, BlockRotation.NONE, registry);
            world.placeTemplate(tpl, x, 18, z, BlockRotation.NONE, registry);
        });
    }

    private void placeMegaRoomQuadReplay(
            VirtualStructureWorld world,
            String templatePath,
            int x,
            int z,
            RngSource.ReplayStream stream,
            Map<Long, RngSource> drawingMarkerRngs
    ) {
        templates.find(templatePath).ifPresent(tpl -> {
            int[][] anchors = {
                    {x - 32, 18, z - 32},
                    {x, 18, z - 32},
                    {x - 32, 18, z},
                    {x, 18, z}
            };
            for (int[] a : anchors) {
                world.placeTemplate(tpl, a[0], a[1], a[2], BlockRotation.NONE, registry);
                recordDrawingMarkerSeeds(world, tpl, a[0], a[1], a[2], BlockRotation.NONE, stream, drawingMarkerRngs);
            }
        });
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

    private void placeTemplateReplay(
            VirtualStructureWorld world,
            String templatePath,
            int x,
            int y,
            int z,
            BlockRotation rotation,
            RngSource.ReplayStream stream,
            Map<Long, RngSource> drawingMarkerRngs
    ) {
        templates.find(templatePath).ifPresent(tpl -> {
            world.placeTemplate(tpl, x, y, z, rotation, registry);
            recordDrawingMarkerSeeds(world, tpl, x, y, z, rotation, stream, drawingMarkerRngs);
        });
    }

    private static void recordDrawingMarkerSeeds(
            VirtualStructureWorld world,
            StructureTemplate tpl,
            int posX,
            int posY,
            int posZ,
            BlockRotation rot,
            RngSource.ReplayStream stream,
            Map<Long, RngSource> drawingMarkerRngs
    ) {
        int count = tpl.blockCount();
        for (int i = 0; i < count; i++) {
            var pe = tpl.palette().get(tpl.blockPaletteIndex(i));
            if (pe.isSkipOnPlace()) {
                continue;
            }
            int lx = tpl.blockX(i);
            int ly = tpl.blockY(i);
            int lz = tpl.blockZ(i);
            int wx = posX + rot.rotateX(lx, ly, lz);
            int wy = posY + rot.rotateY(lx, ly, lz);
            int wz = posZ + rot.rotateZ(lx, ly, lz);
            if (!world.isInBounds(wx, wy, wz)) {
                continue;
            }
            if (pe.isWorldgenMarker() && StructureTemplate.DRAWING_MARKER_ID.equals(pe.blockId())) {
                RngSource markerRng = stream.nextRandom();
                if (drawingMarkerRngs != null) {
                    drawingMarkerRngs.put(packPos(wx, wy, wz), markerRng);
                }
            } else if (drawingMarkerRngs != null) {
                drawingMarkerRngs.remove(packPos(wx, wy, wz));
            }
        }
    }

    private void runRoofPass(
            VirtualStructureWorld world,
            int x,
            int z,
            Supplier<RngSource> rngSupplier
    ) {
        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 2; j++) {
                String roofPath = rngSupplier.get().nextBetweenInclusive(1, 5) == 1
                        ? "level0/roof2"
                        : "level0/roof1";
                BlockRotation rotation = rngSupplier.get().nextBetweenInclusive(1, 2) == 1
                        ? BlockRotation.NONE
                        : BlockRotation.CLOCKWISE_90;

                int checkX = x + 8 * i;
                int checkZ = z + 8 * j;
                if (!CYAN_WOOL_ID.equals(world.getBlock(checkX, 18, checkZ).blockId())
                        && world.getBlock(checkX, 25, checkZ).isAir()) {
                    int placeX = rotation == BlockRotation.CLOCKWISE_90
                            ? (x + 7) + 8 * i
                            : x + 8 * i;
                    placeTemplate(world, roofPath, placeX, 25, checkZ, rotation);
                }
            }
        }
    }

    private void runRoofPassReplay(
            VirtualStructureWorld world,
            int x,
            int z,
            RngSource.ReplayStream stream,
            Map<Long, RngSource> drawingMarkerRngs
    ) {
        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 2; j++) {
                String roofPath = stream.nextRandom().nextBetweenInclusive(1, 5) == 1
                        ? "level0/roof2"
                        : "level0/roof1";
                BlockRotation rotation = stream.nextRandom().nextBetweenInclusive(1, 2) == 1
                        ? BlockRotation.NONE
                        : BlockRotation.CLOCKWISE_90;

                int checkX = x + 8 * i;
                int checkZ = z + 8 * j;
                if (!CYAN_WOOL_ID.equals(world.getBlock(checkX, 18, checkZ).blockId())
                        && world.getBlock(checkX, 25, checkZ).isAir()) {
                    int placeX = rotation == BlockRotation.CLOCKWISE_90
                            ? (x + 7) + 8 * i
                            : x + 8 * i;
                    placeTemplateReplay(world, roofPath, placeX, 25, checkZ, rotation, stream, drawingMarkerRngs);
                }
            }
        }
    }

    private boolean isOutsideExitSpawnRadius(int x, int z) {
        long distSq = (long) x * (long) x + (long) z * (long) z;
        long radSq = (long) exitSpawnRadius * (long) exitSpawnRadius;
        return distSq >= radSq;
    }
}
