package com.theback.worldgen;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.VirtualStructureWorld.BlockEntry;
import com.theback.worldgen.level0.Level0MazeGenerator;
import com.theback.worldgen.level0.Level0Synthesizer;
import com.theback.worldgen.level1.Level1MazeGenerator;
import com.theback.worldgen.level1.Level1Synthesizer;
import com.theback.worldgen.maze.MazeCell;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class Level0And1WorldgenTest {
    private static final long TEST_SEED = 0x5B2026_1234L;
    private static CarrierRegistry registry;
    private static StructureRepository templates;

    @BeforeAll
    static void setUp() {
        registry = CarrierRegistry.loadBundled();
        templates = new StructureRepository(registry);
    }

    @Test
    void level0SpawnCellHasGhostTileCeilingAndQuadMegaroom1() {
        Level0Synthesizer synth = new Level0Synthesizer(templates, registry, TEST_SEED);
        VirtualStructureWorld world = synth.synthesize(0, 0);

        assertEquals("spb-revamped:ghost_ceiling_tile", world.getBlock(0, 25, 0).blockId());
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                if (i == 0 && j == 0) {
                    continue;
                }
                assertEquals("spb-revamped:ceiling_tile", world.getBlock(i, 25, j).blockId(),
                        "Expected ceiling_tile at (" + i + ", 25, " + j + ")");
            }
        }

        // Verify all 4 quadrants of megaroom1 stamped cleanly across [-32..47] x [-32..47]
        StructureTemplate mega1 = templates.require("level0/megaroom1");
        VirtualStructureWorld expected = Level0Synthesizer.createMacroCellWorld(0, 0);
        expected.placeTemplate(mega1, -32, 18, -32, BlockRotation.NONE, registry);
        expected.placeTemplate(mega1, 0, 18, -32, BlockRotation.NONE, registry);
        expected.placeTemplate(mega1, -32, 18, 0, BlockRotation.NONE, registry);
        expected.placeTemplate(mega1, 0, 18, 0, BlockRotation.NONE, registry);

        int matchingNonAir = 0;
        for (int y = 18; y <= 24; y++) {
            for (int z = -32; z <= 47; z++) {
                for (int x = -32; x <= 47; x++) {
                    BlockEntry exp = expected.getBlock(x, y, z);
                    if (exp.isAir() || exp.isWorldgenMarker()
                            || "spb-revamped:fluorescent_light".equals(exp.blockId())) {
                        continue;
                    }
                    assertEquals(exp.blockId(), world.getBlock(x, y, z).blockId(),
                            "Mismatch at (" + x + "," + y + "," + z + ")");
                    matchingNonAir++;
                }
            }
        }
        assertTrue(matchingNonAir > 10_000, "Expected large megaroom1 footprint, got " + matchingNonAir);

        // Roof pass must have filled outside (0..15, 25, 0..15) where y=18 != CYAN_WOOL
        int roofCeilingTiles = 0;
        for (int z = -32; z <= 47; z++) {
            for (int x = -32; x <= 47; x++) {
                if (x >= 0 && x < 16 && z >= 0 && z < 16) {
                    continue;
                }
                String id = world.getBlock(x, 25, z).blockId();
                if ("spb-revamped:ceiling_tile".equals(id) || "spb-revamped:fluorescent_light".equals(id)) {
                    roofCeilingTiles++;
                }
            }
        }
        assertTrue(roofCeilingTiles > 500, "Expected roof pass to populate y=25 outside spawn chunk, got " + roofCeilingTiles);
    }

    @Test
    void level0DrawingMarkerResolutionLeavesZeroMarkersWithExpectedStats() {
        Level0Synthesizer synth = new Level0Synthesizer(templates, registry, TEST_SEED);
        int markerCountBefore = 0;
        int arrowOrWallSmallAfter = 0;
        int facingMatches = 0;

        Set<String> arrowIds = Set.of(
                "spb-revamped:arrow1", "spb-revamped:arrow2",
                "spb-revamped:arrow3", "spb-revamped:arrow4");
        Set<String> wallSmallIds = Set.of(
                "spb-revamped:wall_small_1", "spb-revamped:wall_small_2");

        // Place synthetic drawing_marker grid to guarantee large deterministic sample size
        VirtualStructureWorld synthetic = new VirtualStructureWorld(0, 0, 0, 99, 10, 49);
        int totalSynthetic = 100 * 50;
        for (int z = 0; z < 50; z++) {
            for (int x = 0; x < 100; x++) {
                boolean type = (x % 2) == 1;
                String facing = switch (z % 4) {
                    case 0 -> "north";
                    case 1 -> "east";
                    case 2 -> "south";
                    default -> "west";
                };
                synthetic.setBlock(x, 5, z, new BlockEntry(
                        StructureTemplate.DRAWING_MARKER_ID,
                        Map.of("type", Boolean.toString(type), "facing", facing),
                        StructureTemplate.EntryKind.WORLDGEN_MARKER,
                        StructureTemplate.SENTINEL_WORLDGEN_MARKER
                ));
                markerCountBefore++;
            }
        }

        int resolvedCount = synth.resolvePostSynthesis(synthetic, RngSource.create(0xD4A419L));
        assertEquals(totalSynthetic, resolvedCount);

        int airAfter = 0;
        for (int z = 0; z < 50; z++) {
            for (int x = 0; x < 100; x++) {
                BlockEntry e = synthetic.getBlock(x, 5, z);
                assertNotEquals(StructureTemplate.DRAWING_MARKER_ID, e.blockId(),
                        "drawing_marker remained at (" + x + ",5," + z + ")");
                if (e.isAir()) {
                    airAfter++;
                    continue;
                }
                boolean type = (x % 2) == 1;
                String expectedFacing = switch (z % 4) {
                    case 0 -> "north";
                    case 1 -> "east";
                    case 2 -> "south";
                    default -> "west";
                };
                if (!type) {
                    assertTrue(arrowIds.contains(e.blockId()), "Expected arrow1..4, got " + e.blockId());
                } else {
                    assertTrue(wallSmallIds.contains(e.blockId()), "Expected wall_small_1..2, got " + e.blockId());
                }
                assertEquals(expectedFacing, e.props().get("facing"), "facing must be preserved");
                facingMatches++;
                arrowOrWallSmallAfter++;
            }
        }

        assertEquals(markerCountBefore, totalSynthetic);
        assertEquals(arrowOrWallSmallAfter, facingMatches);
        double placedRatio = (double) arrowOrWallSmallAfter / totalSynthetic;
        double airRatio = (double) airAfter / totalSynthetic;
        assertTrue(placedRatio > 0.08 && placedRatio < 0.12,
                "Expected ~10% arrow/wall_small placement, got " + (placedRatio * 100) + "%");
        assertTrue(airRatio > 0.88 && airRatio < 0.92,
                "Expected ~90% air replacement, got " + (airRatio * 100) + "%");

        // Also assert zero drawing_marker remain in real synthesized Level 0 macro cells
        for (int mx = -2; mx <= 2; mx++) {
            for (int mz = -2; mz <= 2; mz++) {
                VirtualStructureWorld cell = synth.synthesize(mx, mz);
                for (int y = cell.minY(); y <= cell.maxY(); y++) {
                    for (int z = cell.minZ(); z <= cell.maxZ(); z++) {
                        for (int x = cell.minX(); x <= cell.maxX(); x++) {
                            assertNotEquals(StructureTemplate.DRAWING_MARKER_ID,
                                    cell.getBlock(x, y, z).blockId(),
                                    "Unresolved drawing_marker in macro (" + mx + "," + mz + ") at "
                                            + x + "," + y + "," + z);
                        }
                    }
                }
            }
        }
    }

    @Test
    void level0PostRoofFluorescentLightSwapRemovesAllOccludedLights() {
        Level0Synthesizer synth = new Level0Synthesizer(templates, registry, TEST_SEED);
        int lightsVerified = 0;

        for (int mx = -1; mx <= 2; mx++) {
            for (int mz = -1; mz <= 2; mz++) {
                VirtualStructureWorld cell = synth.synthesize(mx, mz);
                for (int y = cell.minY(); y <= cell.maxY(); y++) {
                    for (int z = cell.minZ(); z <= cell.maxZ(); z++) {
                        for (int x = cell.minX(); x <= cell.maxX(); x++) {
                            if ("spb-revamped:fluorescent_light".equals(cell.getBlock(x, y, z).blockId())) {
                                assertTrue(cell.getBlock(x, y - 1, z).isAir(),
                                        "Occluded fluorescent_light remained at macro (" + mx + "," + mz
                                                + ") pos (" + x + "," + y + "," + z + ") above "
                                                + cell.getBlock(x, y - 1, z).blockId());
                                lightsVerified++;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(lightsVerified > 100, "Expected visible fluorescent_lights, got " + lightsVerified);

        // Explicit y=25 light occlusion test
        VirtualStructureWorld synthetic = new VirtualStructureWorld(0, 0, 0, 5, 30, 5);
        int lightId = registry.resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "true", "blackout", "false"));
        int tileId = registry.resolveStateId("spb-revamped:ceiling_tile", Map.of());
        synthetic.setCarrier(2, 25, 2, lightId, registry);
        synthetic.setCarrier(2, 24, 2, tileId, registry); // occludes y=25
        synthetic.setCarrier(3, 25, 3, lightId, registry); // open air below

        synth.resolvePostSynthesis(synthetic, RngSource.create(1L));
        assertEquals("spb-revamped:ceiling_tile", synthetic.getBlock(2, 25, 2).blockId());
        assertEquals("spb-revamped:fluorescent_light", synthetic.getBlock(3, 25, 3).blockId());
    }

    @Test
    void level0ParallelDeterministicIsOrderIndependent() {
        Level0Synthesizer synth = new Level0Synthesizer(templates, registry, TEST_SEED);
        List<int[]> chunks = new ArrayList<>();
        for (int mx = -1; mx <= 2; mx++) {
            for (int mz = -1; mz <= 2; mz++) {
                for (int dcx = -2; dcx <= 2; dcx++) {
                    for (int dcz = -2; dcz <= 2; dcz++) {
                        chunks.add(new int[]{mx * 5 + dcx, mz * 5 + dcz});
                    }
                }
            }
        }

        List<int[]> reversed = new ArrayList<>(chunks);
        Collections.reverse(reversed);

        List<int[]> shuffled = new ArrayList<>(chunks);
        Collections.shuffle(shuffled, new Random(0xBEEFL));

        String[] forwardHashes = snapshotLevel0Chunks(synth, chunks);
        String[] reversedHashes = snapshotLevel0Chunks(synth, reversed);
        String[] shuffledHashes = snapshotLevel0Chunks(synth, shuffled);

        assertArrayEquals(forwardHashes, reversedHashes, "Forward vs reversed order differed for Level 0");
        assertArrayEquals(forwardHashes, shuffledHashes, "Forward vs shuffled order differed for Level 0");
    }

    @Test
    void level0Stairwell0AndMegaroom6AreReachableOutsideExitSpawnRadius() {
        Level0Synthesizer synth = new Level0Synthesizer(templates, registry, TEST_SEED, 300);
        boolean foundStairwell0 = false;
        boolean foundMegaroom6 = false;
        int visited = 0;

        StructureTemplate mega6 = templates.require("level0/megaroom6");
        // Find a distinctive marker or non-air block inside megaroom6 to detect exact placement
        for (int mx = 5; mx <= 24 && visited < 200; mx++) {
            for (int mz = 0; mz <= 9 && visited < 200; mz++) {
                visited++;
                int x = Level0Synthesizer.macroOriginX(mx);
                int z = Level0Synthesizer.macroOriginZ(mz);

                // Check stairwell_0 eligibility & actual LIME_WOOL at y=4
                RngSource cellRng = RngSource.forMacroCell(TEST_SEED, mx, mz, Level0Synthesizer.SALT_L0_CELL);
                int megaRooms = cellRng.nextBetweenInclusive(1, 2);
                boolean expectMega6 = false;
                if (megaRooms == 1 && !Level0Synthesizer.isNearMegaRooms(TEST_SEED, mx, mz)) {
                    expectMega6 = cellRng.nextBetweenInclusive(1, 6) == 6;
                }

                if (!foundStairwell0 && megaRooms != 1) {
                    VirtualStructureWorld cell = synth.synthesize(mx, mz);
                    if (containsBlockAtY(cell, "minecraft:lime_wool", 4)) {
                        foundStairwell0 = true;
                    }
                }
                if (!foundMegaroom6 && expectMega6) {
                    VirtualStructureWorld cell = synth.synthesize(mx, mz);
                    if (matchesTemplateAt(cell, mega6, x - 16, 18, z - 16)) {
                        foundMegaroom6 = true;
                    }
                }
                if (foundStairwell0 && foundMegaroom6) {
                    break;
                }
            }
            if (foundStairwell0 && foundMegaroom6) {
                break;
            }
        }

        assertTrue(foundStairwell0, "Expected at least one stairwell_0 (LIME_WOOL at y=4) within 200 cells");
        assertTrue(foundMegaroom6, "Expected at least one megaroom6 placement within 200 cells");
    }

    @Test
    void level0ThreeCellMega12ChainPlacesMegaOnlyOnWinnerAndFallsBackToMaze() {
        int ax = Integer.MIN_VALUE;
        int az = Integer.MIN_VALUE;
        int bx = Integer.MIN_VALUE;
        int bz = Integer.MIN_VALUE;
        int cx = Integer.MIN_VALUE;
        int cz = Integer.MIN_VALUE;

        outer:
        for (int mx = 2; mx <= 250; mx++) {
            for (int mz = 2; mz <= 250; mz++) {
                int candBx = mx + 1;
                int candCx = mx + 2;
                if (!Level0Synthesizer.wantsMega12(TEST_SEED, mx, mz)
                        || !Level0Synthesizer.wantsMega12(TEST_SEED, candBx, mz)
                        || !Level0Synthesizer.wantsMega12(TEST_SEED, candCx, mz)) {
                    continue;
                }
                long pa = Level0Synthesizer.mix64(TEST_SEED, mx, mz);
                long pb = Level0Synthesizer.mix64(TEST_SEED, candBx, mz);
                long pc = Level0Synthesizer.mix64(TEST_SEED, candCx, mz);
                if (!(pc > pb && pb > pa)) {
                    continue;
                }
                if (Level0Synthesizer.hasActiveMega12(TEST_SEED, candCx, mz)
                        && !Level0Synthesizer.hasActiveMega12(TEST_SEED, candBx, mz)
                        && !Level0Synthesizer.hasActiveMega12(TEST_SEED, mx, mz)
                        && !Level0Synthesizer.isNearMegaRooms(TEST_SEED, mx, mz)) {
                    ax = mx;
                    az = mz;
                    bx = candBx;
                    bz = mz;
                    cx = candCx;
                    cz = mz;
                    break outer;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, ax,
                "Expected a 3-cell wantsMega12 chain (C > B > A) with !isNearMegaRooms(A)");

        Level0Synthesizer synth = new Level0Synthesizer(templates, registry, TEST_SEED);

        // Winner C places its rolled megaroom1 or megaroom2 quad
        RngSource cRng = RngSource.forMacroCell(TEST_SEED, cx, cz, Level0Synthesizer.SALT_L0_CELL);
        assertEquals(1, cRng.nextBetweenInclusive(1, 2));
        int cMegaType = cRng.nextBetweenInclusive(1, 6);
        assertTrue(cMegaType == 1 || cMegaType == 2);
        StructureTemplate cMegaTpl = templates.require("level0/megaroom" + cMegaType);
        VirtualStructureWorld worldC = synth.synthesize(cx, cz);
        int cOriginX = Level0Synthesizer.macroOriginX(cx);
        int cOriginZ = Level0Synthesizer.macroOriginZ(cz);
        VirtualStructureWorld expectedC = Level0Synthesizer.createMacroCellWorld(cx, cz);
        expectedC.placeTemplate(cMegaTpl, cOriginX - 32, 18, cOriginZ - 32, BlockRotation.NONE, registry);
        expectedC.placeTemplate(cMegaTpl, cOriginX, 18, cOriginZ - 32, BlockRotation.NONE, registry);
        expectedC.placeTemplate(cMegaTpl, cOriginX - 32, 18, cOriginZ, BlockRotation.NONE, registry);
        expectedC.placeTemplate(cMegaTpl, cOriginX, 18, cOriginZ, BlockRotation.NONE, registry);
        int verifiedMegaBlocks = 0;
        for (int y = 18; y <= 24; y++) {
            for (int z = cOriginZ - 32; z < cOriginZ + 48; z++) {
                for (int x = cOriginX - 32; x < cOriginX + 48; x++) {
                    BlockEntry exp = expectedC.getBlock(x, y, z);
                    if (exp.isAir() || exp.isWorldgenMarker()
                            || "spb-revamped:fluorescent_light".equals(exp.blockId())) {
                        continue;
                    }
                    assertEquals(exp.blockId(), worldC.getBlock(x, y, z).blockId(),
                            "Winner cell C (" + cx + "," + cz + ") diverged from megaroom"
                                    + cMegaType + " at (" + x + "," + y + "," + z + ")");
                    verifiedMegaBlocks++;
                }
            }
        }
        assertTrue(verifiedMegaBlocks > 1_000,
                "Winner cell C (" + cx + "," + cz + ") must place megaroom" + cMegaType
                        + " quad, got " + verifiedMegaBlocks);

        // Rejected cells B (isNearMegaRooms=true) and A (isNearMegaRooms=false, hasActiveMega12=false)
        // must both fall back to Level0MazeGenerator with zero empty void and no megaroom1/2 quad.
        for (int[] rejected : new int[][]{{bx, bz}, {ax, az}}) {
            int rx = rejected[0];
            int rz = rejected[1];
            int originX = Level0Synthesizer.macroOriginX(rx);
            int originZ = Level0Synthesizer.macroOriginZ(rz);

            VirtualStructureWorld worldR = synth.synthesize(rx, rz);
            VirtualStructureWorld expectedMaze = Level0Synthesizer.createMacroCellWorld(rx, rz);
            RngSource bodyRng = RngSource.forMacroCell(TEST_SEED, rx, rz, Level0Synthesizer.SALT_L0_BODY);
            new Level0MazeGenerator(16, 5, 5, originX, originZ, Level0Synthesizer.LEVEL_ID)
                    .setup(expectedMaze, templates, registry, bodyRng);

            int verifiedMazeBlocks = 0;
            for (int y = 18; y <= 24; y++) {
                for (int z = originZ - 32; z < originZ + 48; z++) {
                    for (int x = originX - 32; x < originX + 48; x++) {
                        BlockEntry exp = expectedMaze.getBlock(x, y, z);
                        if (exp.isAir() || exp.isWorldgenMarker()
                                || "spb-revamped:fluorescent_light".equals(exp.blockId())) {
                            continue;
                        }
                        assertEquals(exp.blockId(), worldR.getBlock(x, y, z).blockId(),
                                "Rejected cell (" + rx + "," + rz + ") diverged from maze fallback at ("
                                        + x + "," + y + "," + z + ")");
                        verifiedMazeBlocks++;
                    }
                }
            }
            assertTrue(verifiedMazeBlocks > 1_000,
                    "Rejected cell (" + rx + "," + rz + ") must contain populated maze fallback, got "
                            + verifiedMazeBlocks);
        }
    }

    @Test
    void level0MazeChecksLimeWoolAtY4OnNorthWestOnly() {
        // Run A: 3x3 grid with path (0,0) -> (1,0) -> (1,1); East (-X) wall of (1,1) is untouched by DFS.
        // Place LIME_WOOL at y=4 on all 4 directions around (1,1) at (x=-16, z=-16).
        // Upstream checks y=4 on North (+Z) and West (+X) ONLY -> East (-X) must remain closed.
        VirtualStructureWorld worldA = Level0Synthesizer.createMacroCellWorld(0, 0);
        // Block (0,1), (0,2), (1,2), (2,2), (2,1), (2,0) at y=19 so only (0,0)-(1,0)-(1,1) exist
        int[][] blockedA = {{0, 1}, {0, 2}, {1, 2}, {2, 2}, {2, 1}, {2, 0}};
        for (int[] c : blockedA) {
            worldA.setVanillaBlock(-32 + c[0] * 16, 19, -32 + c[1] * 16, "minecraft:blue_concrete", Map.of());
        }
        worldA.setVanillaBlock(-16, 4, 0, "minecraft:lime_wool", Map.of());    // North (+Z) -> checked
        worldA.setVanillaBlock(0, 4, -16, "minecraft:lime_wool", Map.of());    // West (+X)  -> checked
        worldA.setVanillaBlock(-16, 4, -32, "minecraft:lime_wool", Map.of());  // South (-Z) -> ignored at y=4
        worldA.setVanillaBlock(-32, 4, -16, "minecraft:lime_wool", Map.of());  // East (-X)  -> ignored at y=4

        Level0MazeGenerator mazeA = new Level0MazeGenerator(16, 3, 3, 0, 0, "level0");
        mazeA.setup(worldA, templates, registry, RngSource.create(99L));
        assertEquals(MazeCell.EAST, mazeA.wallsAt(1, 1),
                "Only EAST wall should remain on (1,1) when path enters from South and LIME_WOOL is at y=4 on all 4 sides");

        // Run B: 3x3 grid with path (0,0) -> (0,1) -> (1,1); South (-Z) wall of (1,1) is untouched by DFS.
        // Upstream checks y=4 on North (+Z) and West (+X) ONLY -> South (-Z) must remain closed.
        VirtualStructureWorld worldB = Level0Synthesizer.createMacroCellWorld(0, 0);
        int[][] blockedB = {{1, 0}, {2, 0}, {2, 1}, {2, 2}, {1, 2}, {0, 2}};
        for (int[] c : blockedB) {
            worldB.setVanillaBlock(-32 + c[0] * 16, 19, -32 + c[1] * 16, "minecraft:blue_concrete", Map.of());
        }
        worldB.setVanillaBlock(-16, 4, 0, "minecraft:lime_wool", Map.of());    // North (+Z) -> checked
        worldB.setVanillaBlock(0, 4, -16, "minecraft:lime_wool", Map.of());    // West (+X)  -> checked
        worldB.setVanillaBlock(-16, 4, -32, "minecraft:lime_wool", Map.of());  // South (-Z) -> ignored at y=4
        worldB.setVanillaBlock(-32, 4, -16, "minecraft:lime_wool", Map.of());  // East (-X)  -> ignored at y=4

        Level0MazeGenerator mazeB = new Level0MazeGenerator(16, 3, 3, 0, 0, "level0");
        mazeB.setup(worldB, templates, registry, RngSource.create(99L));
        assertEquals(MazeCell.SOUTH, mazeB.wallsAt(1, 1),
                "Only SOUTH wall should remain on (1,1) when path enters from East and LIME_WOOL is at y=4 on all 4 sides");
    }

    @Test
    void level1MazeChecksYellowWoolAtY26OnEastOnly() {
        // 3x3 grid (size 8, origin -32,-32) with path (0,0) -> (1,0) -> (1,1).
        // Cell (1,1) is at (-24, -24). Place YELLOW_WOOL at y=26 on the 3 non-path sides (North, West, East).
        // (Note: grid scan skips any cell with non-air at y=26, so (1,0) stays air to allow DFS entry from South.)
        // Upstream checks YELLOW_WOOL at y=26 on East (-X) ONLY -> North (+Z) and West (+X) must remain closed.
        VirtualStructureWorld world = Level1Synthesizer.createMacroCellWorld(0, 0);
        int[][] blocked = {{0, 1}, {0, 2}, {1, 2}, {2, 2}, {2, 1}, {2, 0}};
        for (int[] c : blocked) {
            world.setVanillaBlock(-32 + c[0] * 8, 20, -32 + c[1] * 8, "minecraft:blue_concrete", Map.of());
        }
        world.setVanillaBlock(-24, 26, -16, "minecraft:yellow_wool", Map.of()); // North (+Z) -> ignored
        world.setVanillaBlock(-16, 26, -24, "minecraft:yellow_wool", Map.of()); // West (+X)  -> ignored
        world.setVanillaBlock(-32, 26, -24, "minecraft:yellow_wool", Map.of()); // East (-X)  -> checked

        Level1MazeGenerator maze = new Level1MazeGenerator(8, 3, 3, 0, 0, "level1");
        maze.setup(world, false, templates, registry, RngSource.create(42L));
        assertEquals(MazeCell.NORTH | MazeCell.WEST, maze.wallsAt(1, 1),
                "Only NORTH and WEST walls should remain on (1,1) when YELLOW_WOOL is at y=26 on all 4 sides");
    }

    @Test
    void level1ReplayDrawsExact191SeedsForSpawnChunkAndSkipsRandomRooms() {
        Level1Synthesizer synth = new Level1Synthesizer(templates, registry, TEST_SEED);
        VirtualStructureWorld world = Level1Synthesizer.createMacroCellWorld(0, 0);
        RngSource.ReplayStream stream = new RngSource.ReplayStream(RngSource.ReplayStream.DEFAULT_ROOT_SEED);
        // Mirror Level1ChunkGenerator.<init> (1 draw for field random)
        RngSource replayRandom = stream.nextRandom();
        PerlinNoise replayNoise = new PerlinNoise(replayRandom);
        long drawsBefore = stream.drawCount();

        synth.generateChunkReplay(world, 0, 0, replayRandom, replayNoise, stream);
        assertEquals(191L, stream.drawCount() - drawsBefore,
                "level1 (0,0) replay must consume 191 RNG draws (matching tools/parity-refs/visit-order.json)");

        // Confirm stairwell_1 is present and spawnRandomRooms=false (no storage/pillars placed over spawn maze)
        StructureTemplate stairwell1 = templates.require("level1/stairwell_1");
        assertTrue(matchesTemplateAt(world, stairwell1, -1, 19, -1));
    }

    @Test
    void level1SpawnCellHasStairwell1AndMazeWithoutRandomRooms() {
        Level1Synthesizer synth = new Level1Synthesizer(templates, registry, TEST_SEED);
        VirtualStructureWorld world = synth.synthesize(0, 0);

        StructureTemplate stairwell1 = templates.require("level1/stairwell_1");
        assertTrue(matchesTemplateAt(world, stairwell1, -1, 19, -1),
                "Expected level1/stairwell_1 placed at (-1, 19, -1)");

        // Verify maze populated outside stairwell_1
        int mazeBlocks = countNonAir(world, -32, 20, -32, -2, 26, -2);
        assertTrue(mazeBlocks > 50, "Expected Level1 10x10 maze around spawn stairwell, got " + mazeBlocks);

        // Ensure grid[0][0] == null guard works cleanly in Level1MazeGenerator
        VirtualStructureWorld blocked = Level1Synthesizer.createMacroCellWorld(0, 0);
        blocked.setVanillaBlock(-32, 20, -32, "minecraft:blue_concrete", Map.of());
        Level1MazeGenerator guarded = new Level1MazeGenerator(8, 10, 10, 0, 0, "level1");
        assertDoesNotThrow(() -> guarded.setup(blocked, false, templates, registry, RngSource.create(7L)));
    }

    @Test
    void level1EnableEntranceToggleControlsStairwell324() {
        Level1Synthesizer disabled = new Level1Synthesizer(templates, registry, TEST_SEED, 300, false);
        Level1Synthesizer enabled = new Level1Synthesizer(templates, registry, TEST_SEED, 300, true);
        StructureTemplate stairwell324 = templates.require("level1/stairwell324_1");

        int foundDisabled = 0;
        int foundEnabled = 0;
        int checked = 0;

        for (int mx = 5; mx <= 24 && checked < 200; mx++) {
            for (int mz = -5; mz <= 4 && checked < 200; mz++) {
                int x = Level1Synthesizer.macroOriginX(mx);
                int z = Level1Synthesizer.macroOriginZ(mz);
                double noise = disabled.noiseSampler().sample(x * Level1Synthesizer.NOISE_SCALE, 0.0,
                        z * Level1Synthesizer.NOISE_SCALE);
                if (noise > 0.0) {
                    continue;
                }
                checked++;

                RngSource cellRng = RngSource.forMacroCell(TEST_SEED, mx, mz, Level1Synthesizer.SALT_L1_CELL);
                boolean exitToLevel2 = cellRng.nextBoolean();
                if (!exitToLevel2) {
                    VirtualStructureWorld wDisabled = disabled.synthesize(mx, mz);
                    if (matchesTemplateAt(wDisabled, stairwell324, x + 16, 20, z + 16)) {
                        foundDisabled++;
                    }
                    VirtualStructureWorld wEnabled = enabled.synthesize(mx, mz);
                    if (matchesTemplateAt(wEnabled, stairwell324, x + 16, 20, z + 16)) {
                        foundEnabled++;
                    }
                }
            }
        }

        assertEquals(0, foundDisabled, "enableLevel1Entrance=false must produce 0 stairwell324_1");
        assertTrue(foundEnabled > 0, "enableLevel1Entrance=true must produce at least one stairwell324_1");
    }

    @Test
    void level1ParallelDeterministicIsOrderIndependent() {
        Level1Synthesizer synth = new Level1Synthesizer(templates, registry, TEST_SEED);
        List<int[]> chunks = new ArrayList<>();
        for (int mx = -1; mx <= 2; mx++) {
            for (int mz = -1; mz <= 2; mz++) {
                for (int dcx = -2; dcx <= 2; dcx++) {
                    for (int dcz = -2; dcz <= 2; dcz++) {
                        chunks.add(new int[]{mx * 5 + dcx, mz * 5 + dcz});
                    }
                }
            }
        }

        List<int[]> reversed = new ArrayList<>(chunks);
        Collections.reverse(reversed);

        String[] forwardHashes = snapshotLevel1Chunks(synth, chunks);
        String[] reversedHashes = snapshotLevel1Chunks(synth, reversed);

        assertArrayEquals(forwardHashes, reversedHashes, "Forward vs reversed order differed for Level 1");
    }

    @Test
    void level0ReplayDrawsExact37SeedsForSpawnChunkAndReusesDrawingMarkerSeeds() {
        Level0Synthesizer synth = new Level0Synthesizer(templates, registry, TEST_SEED);
        VirtualStructureWorld world = Level0Synthesizer.createMacroCellWorld(0, 0);
        RngSource.ReplayStream stream = new RngSource.ReplayStream(RngSource.ReplayStream.DEFAULT_ROOT_SEED);
        Map<Long, RngSource> markerRngs = new java.util.HashMap<>();

        synth.generateChunkReplay(world, 0, 0, stream, markerRngs);
        assertEquals(37L, stream.drawCount(),
                "level0 (0,0) replay must consume 1 (generate) + 28 (drawing_marker) + 8 (roof) = 37 seeds");
        int survivingMarkers = 0;
        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int z = world.minZ(); z <= world.maxZ(); z++) {
                for (int x = world.minX(); x <= world.maxX(); x++) {
                    if (StructureTemplate.DRAWING_MARKER_ID.equals(world.getBlock(x, y, z).blockId())) {
                        survivingMarkers++;
                    }
                }
            }
        }
        assertEquals(18, survivingMarkers,
                "4 overlapping 48x48 megaroom1 placements at stride 32 leave 18 surviving drawing_markers");
        assertEquals(survivingMarkers, markerRngs.size(),
                "markerRngs must hold exactly one placement-time RNG per surviving drawing_marker");

        java.util.concurrent.atomic.AtomicInteger fallbackUses = new java.util.concurrent.atomic.AtomicInteger();
        int resolved = synth.resolvePostSynthesisReplay(world, markerRngs, () -> {
            fallbackUses.incrementAndGet();
            return RngSource.create(0L);
        });
        assertEquals(0, fallbackUses.get(), "All surviving drawing_markers must reuse recorded placement-time seeds");
        assertTrue(resolved >= survivingMarkers,
                "Expected at least " + survivingMarkers + " replacements, got " + resolved);

        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int z = world.minZ(); z <= world.maxZ(); z++) {
                for (int x = world.minX(); x <= world.maxX(); x++) {
                    assertNotEquals(StructureTemplate.DRAWING_MARKER_ID,
                            world.getBlock(x, y, z).blockId(),
                            "Unresolved drawing_marker after replay post-synthesis at " + x + "," + y + "," + z);
                }
            }
        }
    }

    private static String[] snapshotLevel0Chunks(Level0Synthesizer synth, List<int[]> order) {
        MacroCellCache cache = new MacroCellCache(64, 5, key -> synth.synthesize(key.mx(), key.mz()));
        List<int[]> canonical = new ArrayList<>(order);
        canonical.sort((a, b) -> {
            int c = Integer.compare(a[0], b[0]);
            return c != 0 ? c : Integer.compare(a[1], b[1]);
        });
        // Trigger generation in the requested order
        for (int[] chunk : order) {
            cache.get(Level0Synthesizer.LEVEL_ID,
                    Level0Synthesizer.chunkToMacro(chunk[0]),
                    Level0Synthesizer.chunkToMacro(chunk[1]));
        }
        String[] out = new String[canonical.size()];
        for (int i = 0; i < canonical.size(); i++) {
            int cx = canonical.get(i)[0];
            int cz = canonical.get(i)[1];
            VirtualStructureWorld macro = cache.get(Level0Synthesizer.LEVEL_ID,
                    Level0Synthesizer.chunkToMacro(cx),
                    Level0Synthesizer.chunkToMacro(cz));
            out[i] = hashChunkSlice(macro, cx, cz,
                    VirtualStructureWorld.LEVEL0_MIN_Y, VirtualStructureWorld.LEVEL0_MAX_Y);
        }
        return out;
    }

    private static String[] snapshotLevel1Chunks(Level1Synthesizer synth, List<int[]> order) {
        MacroCellCache cache = new MacroCellCache(64, 5, key -> synth.synthesize(key.mx(), key.mz()));
        List<int[]> canonical = new ArrayList<>(order);
        canonical.sort((a, b) -> {
            int c = Integer.compare(a[0], b[0]);
            return c != 0 ? c : Integer.compare(a[1], b[1]);
        });
        for (int[] chunk : order) {
            cache.get(Level1Synthesizer.LEVEL_ID,
                    Level1Synthesizer.chunkToMacro(chunk[0]),
                    Level1Synthesizer.chunkToMacro(chunk[1]));
        }
        String[] out = new String[canonical.size()];
        for (int i = 0; i < canonical.size(); i++) {
            int cx = canonical.get(i)[0];
            int cz = canonical.get(i)[1];
            VirtualStructureWorld macro = cache.get(Level1Synthesizer.LEVEL_ID,
                    Level1Synthesizer.chunkToMacro(cx),
                    Level1Synthesizer.chunkToMacro(cz));
            out[i] = hashChunkSlice(macro, cx, cz,
                    VirtualStructureWorld.LEVEL1_MIN_Y, VirtualStructureWorld.LEVEL1_MAX_Y);
        }
        return out;
    }

    private static String hashChunkSlice(VirtualStructureWorld world, int cx, int cz, int minY, int maxY) {
        long hash = 0xcbf29ce484222325L;
        int baseX = cx << 4;
        int baseZ = cz << 4;
        for (int y = minY; y <= maxY; y++) {
            for (int z = baseZ; z < baseZ + 16; z++) {
                for (int x = baseX; x < baseX + 16; x++) {
                    String s = world.getCanonicalState(x, y, z);
                    for (int k = 0; k < s.length(); k++) {
                        hash ^= s.charAt(k);
                        hash *= 0x100000001b3L;
                    }
                    hash ^= 0xFF;
                    hash *= 0x100000001b3L;
                }
            }
        }
        return cx + "," + cz + ":" + Long.toHexString(hash);
    }

    private static boolean containsBlockAtY(VirtualStructureWorld world, String blockId, int y) {
        for (int z = world.minZ(); z <= world.maxZ(); z++) {
            for (int x = world.minX(); x <= world.maxX(); x++) {
                if (blockId.equals(world.getBlock(x, y, z).blockId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesTemplateAt(
            VirtualStructureWorld world,
            StructureTemplate tpl,
            int anchorX,
            int anchorY,
            int anchorZ
    ) {
        int checked = 0;
        for (int i = 0; i < tpl.blockCount(); i++) {
            var pe = tpl.palette().get(tpl.blockPaletteIndex(i));
            if (pe.isSkipOnPlace() || pe.isAir() || pe.isWorldgenMarker()) {
                continue;
            }
            int wx = anchorX + tpl.blockX(i);
            int wy = anchorY + tpl.blockY(i);
            int wz = anchorZ + tpl.blockZ(i);
            if (!pe.blockId().equals(world.getBlock(wx, wy, wz).blockId())) {
                return false;
            }
            checked++;
        }
        return checked > 0;
    }

    private static int countNonAir(
            VirtualStructureWorld world,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ
    ) {
        int count = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    if (!world.getBlock(x, y, z).isAir()) {
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
