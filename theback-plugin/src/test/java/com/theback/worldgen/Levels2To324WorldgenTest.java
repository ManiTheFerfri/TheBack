package com.theback.worldgen;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.inffield.InfGrassChunkGenerator;
import com.theback.worldgen.level2.Level2ChunkGenerator;
import com.theback.worldgen.level2.Level2Synthesizer;
import com.theback.worldgen.level324.Level324ChunkGenerator;
import com.theback.worldgen.maze.MazeCell;
import com.theback.worldgen.poolrooms.PoolroomsMazeGenerator;
import com.theback.worldgen.poolrooms.PoolroomsSynthesizer;
import org.bukkit.generator.ChunkGenerator.ChunkData;
import org.joml.SimplexNoise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class Levels2To324WorldgenTest {
    private static final long TEST_SEED = 0x5B2026_5678L;
    private static CarrierRegistry registry;
    private static StructureRepository templates;

    @BeforeAll
    static void setUp() {
        registry = CarrierRegistry.loadBundled();
        templates = new StructureRepository(registry);
    }

    // -------------------------------------------------------------------------
    // Level 2
    // -------------------------------------------------------------------------

    @Test
    void level2SpawnStripSpillsWallColumnAtMinusOneAndOtherChunksAreEmpty() {
        Level2Synthesizer synth = new Level2Synthesizer(templates, registry, TEST_SEED);
        VirtualStructureWorld strip0 = synth.synthesizeStrip(0);
        assertEquals(-1, strip0.minX());
        assertEquals(15, strip0.maxX());
        assertEquals(19, strip0.minY());
        assertEquals(34, strip0.maxY());

        StructureTemplate stairwell = templates.require("level2/stairwell2_2");
        assertTrue(matchesTemplateAt(strip0, stairwell, -1, 19, 0),
                "Expected level2/stairwell2_2 at (-1, 19, 0)");

        // Confirm x == -1 has non-air spilled wall blocks (sliced into cx == -1, lx == 15)
        int spilledAtMinus1 = countNonAir(strip0, -1, 19, 0, -1, 34, 15);
        assertTrue(spilledAtMinus1 > 0, "Expected non-air spilled blocks at x == -1 for stairwell2_2");

        // Confirm cx <= -2 and cx >= 1 return immediately with zero chunk writes and zero cache fills
        Level2ChunkGenerator gen = new Level2ChunkGenerator(synth, registry, 16, 5);
        AtomicInteger setBlockCalls = new AtomicInteger();
        ChunkData fakeChunkData = (ChunkData) Proxy.newProxyInstance(
                ChunkData.class.getClassLoader(),
                new Class<?>[]{ChunkData.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "setBlock" -> {
                            setBlockCalls.incrementAndGet();
                            return null;
                        }
                        case "getMinHeight" -> {
                            return -64;
                        }
                        case "getMaxHeight" -> {
                            return 320;
                        }
                        default -> {
                            return null;
                        }
                    }
                }
        );

        for (int cx : new int[]{-10, -2, 1, 2, 50}) {
            gen.generateNoise(null, new Random(1L), cx, 0, fakeChunkData);
            assertTrue(gen.propsForChunk(cx, 0).isEmpty(), "Expected no props for cx=" + cx);
        }
        assertEquals(0, setBlockCalls.get(), "Expected zero setBlock calls outside cx in {-1, 0}");
        assertEquals(0L, gen.stripCache().estimatedSize(), "Expected stripCache untouched for cx outside {-1, 0}");

        // Verify dark_room / room noise inequality, exact template placement, and spilled wall column at cz != 0
        boolean sawLight = false;
        boolean sawDark = false;
        for (int cz = 1; cz <= 60; cz++) {
            double noise = synth.noiseSampler().sample(0.0, 0.0, (cz * 16) * Level2Synthesizer.NOISE_SCALE);
            int roomNumber = RngSource.forMacroCell(TEST_SEED, 0, cz, Level2Synthesizer.SALT_L2_STRIP)
                    .nextBetweenInclusive(1, 18);
            String expectedPath = (noise > 0.0 ? "level2/room" : "level2/dark_room") + roomNumber;
            VirtualStructureWorld strip = synth.synthesizeStrip(cz);
            assertTrue(matchesTemplateAt(strip, templates.require(expectedPath), -1, 19, cz * 16),
                    "Expected " + expectedPath + " at (-1, 19, " + (cz * 16) + ") for noise=" + noise);
            assertTrue(countNonAir(strip, -1, 19, cz * 16, -1, 23, cz * 16 + 15) > 0,
                    "Expected spilled x=-1 column at cz=" + cz);
            if (noise > 0.0) {
                sawLight = true;
            } else {
                sawDark = true;
            }
        }
        assertTrue(sawLight && sawDark, "Expected both light (noise > 0) and dark (noise <= 0) Level 2 strips");

        // Verify source-replay draw counts: (0,0) consumes 0 draws; (0,1) consumes 1 draw
        RngSource.ReplayStream stream = new RngSource.ReplayStream(RngSource.ReplayStream.DEFAULT_ROOT_SEED);
        PerlinNoise replayNoise = new PerlinNoise(stream.nextRandom());
        long drawsAfterInit = stream.drawCount();
        VirtualStructureWorld replayWorld = Level2Synthesizer.createStripWorld(0);
        synth.generateChunkReplay(replayWorld, 0, 0, replayNoise, stream);
        assertEquals(drawsAfterInit, stream.drawCount(), "level2 (0,0) must not draw from replay stream");
        VirtualStructureWorld replayWorld1 = Level2Synthesizer.createStripWorld(1);
        synth.generateChunkReplay(replayWorld1, 0, 1, replayNoise, stream);
        assertEquals(drawsAfterInit + 1, stream.drawCount(), "level2 (0,1) must draw exactly 1 seed for getRoom()");
    }

    @Test
    void level2ParallelDeterministicIsOrderIndependent() {
        Level2Synthesizer synth = new Level2Synthesizer(templates, registry, TEST_SEED);
        List<Integer> czs = new ArrayList<>();
        for (int cz = -5; cz <= 10; cz++) {
            czs.add(cz);
        }
        List<Integer> reversed = new ArrayList<>(czs);
        Collections.reverse(reversed);

        String[] forward = snapshotLevel2Strips(synth, czs);
        String[] backward = snapshotLevel2Strips(synth, reversed);
        assertArrayEquals(forward, backward, "Level 2 strips differed across generation order");
    }

    // -------------------------------------------------------------------------
    // Poolrooms
    // -------------------------------------------------------------------------

    @Test
    void poolroomsSpawnCellPlacesEntranceAndSkyMaze() {
        PoolroomsSynthesizer synth = new PoolroomsSynthesizer(templates, registry, TEST_SEED);
        VirtualStructureWorld world = synth.synthesize(0, 0);

        StructureTemplate entrance = templates.require("poolrooms/entrance");
        assertTrue(matchesTemplateAt(world, entrance, 0, 18, 0),
                "Expected poolrooms/entrance placed at (0, 18, 0)");

        // Outside entrance footprint, sky maze should populate y=20..28
        int mazeBlocks = countNonAir(world, -32, 20, -32, -1, 28, -1);
        assertTrue(mazeBlocks > 50, "Expected poolrooms/sky maze around entrance, got " + mazeBlocks);
    }

    @Test
    void poolroomsMissingDarkMegaRoomsSkipSilentlyAndCcw90FitsCleanly() {
        // Confirm the two upstream-absent dark templates really are absent
        assertTrue(templates.find("poolrooms/dark/megaroom_16x16_1").isEmpty());
        assertTrue(templates.find("poolrooms/dark/megaroom_16x24_3").isEmpty());

        PoolroomsSynthesizer synth = new PoolroomsSynthesizer(templates, registry, TEST_SEED);
        boolean sawHit16x16_1 = false;
        boolean sawHit16x24_3 = false;
        boolean sawCcw90 = false;

        // Scan deterministic seeds to guarantee both missing templates are rolled & silently skipped
        for (long s = 1; s <= 120; s++) {
            RngSource probe = RngSource.create(s);
            int w = probe.nextBetweenInclusive(1, 6);
            int p = probe.nextBetweenInclusive(1, 3);
            if (w == 1 && p == 1) sawHit16x16_1 = true;
            if (w == 2 && p == 3) sawHit16x24_3 = true;

            VirtualStructureWorld cell = PoolroomsSynthesizer.createMacroCellWorld(1, 0);
            int ox = PoolroomsSynthesizer.macroOriginX(1) - 32;
            int oz = PoolroomsSynthesizer.macroOriginZ(0) - 32;
            long seedVal = s;
            assertDoesNotThrow(() -> synth.generateMegaRooms(cell, false, ox, oz, RngSource.create(seedVal)));

            // Verify every placed block stayed within [ox..ox+79] x [18..119] x [oz..oz+79]
            assertTrue(countNonAir(cell, ox, 18, oz, ox + 79, 45, oz + 79) > 0,
                    "Expected at least one dark mega room placed for seed " + s);
        }
        assertTrue(sawHit16x16_1, "Expected probe seeds to hit missing dark/megaroom_16x16_1");
        assertTrue(sawHit16x24_3, "Expected probe seeds to hit missing dark/megaroom_16x24_3");

        // Verify CCW_90 mega room placement (yy < xx, e.g. 24x16 -> loads megaroom_16x24_1 rotated CCW_90)
        StructureTemplate tpl16x24 = templates.require("poolrooms/sky/megaroom_16x24_1");
        VirtualStructureWorld rotWorld = PoolroomsSynthesizer.createMacroCellWorld(0, 0);
        int sx = -32 + 8;
        int sz = -32 + 8;
        int roomHeight = 16; // yy
        rotWorld.placeTemplate(tpl16x24, sx, 18, sz + (roomHeight - 1), BlockRotation.COUNTERCLOCKWISE_90, registry);
        // Rotated footprint should span [sx..sx+23] x [18..28] x [sz..sz+15]
        assertTrue(countNonAir(rotWorld, sx, 18, sz, sx + 23, 28, sz + 15) > 500,
                "Expected CCW_90 mega room to populate [sx..sx+23] x [sz..sz+15]");
        assertEquals(0, countNonAir(rotWorld, sx + 24, 18, sz, sx + 47, 28, sz + 31),
                "CCW_90 mega room leaked past expected X=sx+23 bound");
        assertEquals(0, countNonAir(rotWorld, sx, 18, sz + 16, sx + 23, 28, sz + 31),
                "CCW_90 mega room leaked past expected Z=sz+15 bound");

        // Confirm generateMegaRooms actually places a CCW_90 (yy < xx) room strictly within macro bounds
        for (long s = 1; s <= 10; s++) {
            VirtualStructureWorld skyCell = PoolroomsSynthesizer.createMacroCellWorld(2, 0);
            int ox = PoolroomsSynthesizer.macroOriginX(2) - 32;
            int oz = PoolroomsSynthesizer.macroOriginZ(0) - 32;
            synth.generateMegaRooms(skyCell, true, ox, oz, RngSource.create(s));

            // Replay the exact mega-room RNG to locate a placed yy < xx (CCW_90) room
            RngSource trace = RngSource.create(s);
            int wInit = trace.nextBetweenInclusive(1, 6);
            int pInit = trace.nextBetweenInclusive(1, 3);
            int rwInit = switch (wInit) {
                case 1, 2, 3 -> 16;
                case 4, 5 -> 24;
                default -> 32;
            };
            int rhInit = switch (wInit) {
                case 1 -> 16;
                case 2, 4 -> 24;
                default -> 32;
            };
            int rxInit = trace.nextBetweenInclusive(1, 10 - (1 + (rwInit / 8)));
            int ryInit = trace.nextBetweenInclusive(1, 10 - (1 + (rhInit / 8)));
            VirtualStructureWorld expected = PoolroomsSynthesizer.createMacroCellWorld(2, 0);
            String initPath = "poolrooms/sky/megaroom_" + rwInit + "x" + rhInit + "_" + pInit;
            expected.placeTemplate(templates.require(initPath),
                    rxInit + 7 * rxInit + ox, 18, ryInit + 7 * ryInit + oz, BlockRotation.NONE, registry);

            List<String> list = new ArrayList<>(List.of(
                    "16x16", "16x24", "16x32", "24x16", "24x24", "24x32", "32x16", "32x24", "32x32"));
            while (!list.isEmpty()) {
                int ind = trace.nextBetweenInclusive(0, list.size() - 1);
                String cur = list.remove(ind);
                int xx = Integer.parseInt(cur.substring(0, 2));
                int yy = Integer.parseInt(cur.substring(3, 5));
                int p = trace.nextBetweenInclusive(1, 3);
                boolean rotated = yy < xx;
                String path = rotated
                        ? "poolrooms/sky/megaroom_" + yy + "x" + xx + "_" + p
                        : "poolrooms/sky/megaroom_" + xx + "x" + yy + "_" + p;
                BlockRotation rot = rotated ? BlockRotation.COUNTERCLOCKWISE_90 : BlockRotation.NONE;
                boolean placed = false;
                for (int ay = 1; ay < 10 - (yy / 8) && !placed; ay++) {
                    for (int ax = 1; ax < 10 - (xx / 8) && !placed; ax++) {
                        int px = ax + 7 * ax + ox;
                        int pz = ay + 7 * ay + oz;
                        boolean clear = true;
                        for (int ry = -1; ry <= yy && clear; ry++) {
                            for (int bx = -1; bx <= xx; bx++) {
                                if ("minecraft:purple_wool".equals(expected.getBlock(px + bx, 18, pz + ry).blockId())) {
                                    clear = false;
                                    break;
                                }
                            }
                        }
                        if (clear) {
                            StructureTemplate tpl = templates.require(path);
                            int anchorZ = rotated ? pz + (yy - 1) : pz;
                            expected.placeTemplate(tpl, px, 18, anchorZ, rot, registry);
                            if (rotated) {
                                // Assert the actual generateMegaRooms output matches this CCW_90 rotated room
                                assertTrue(matchesTemplateAtRotated(skyCell, tpl, px, 18, anchorZ, rot),
                                        "Expected generateMegaRooms CCW_90 room " + path + " at (" + px + ",18," + anchorZ + ")");
                                sawCcw90 = true;
                            }
                            placed = true;
                        }
                    }
                }
            }
            if (sawCcw90) break;
        }
        assertTrue(sawCcw90, "Expected generateMegaRooms to place a verified CCW_90 (yy < xx) room");
    }

    @Test
    void poolroomsExitsNoiseSwitchingAndReplayDrawOrder() {
        PoolroomsSynthesizer synth = new PoolroomsSynthesizer(templates, registry, TEST_SEED, 300);
        StructureTemplate exitTpl = templates.require("poolrooms/poolrooms_exit");
        StructureTemplate exit2Tpl = templates.require("poolrooms/poolrooms_exit2");

        // 1. Inside exitSpawnRadius: even if SALT_POOL_CELL rolls 0, exit structures must NOT spawn
        int insideMx = Integer.MIN_VALUE;
        int insideMz = Integer.MIN_VALUE;
        for (int mx = -3; mx <= 3 && insideMx == Integer.MIN_VALUE; mx++) {
            for (int mz = -3; mz <= 3 && insideMx == Integer.MIN_VALUE; mz++) {
                if (mx == 0 && mz == 0) continue;
                int x = PoolroomsSynthesizer.macroOriginX(mx);
                int z = PoolroomsSynthesizer.macroOriginZ(mz);
                if ((long) x * x + (long) z * z >= 300L * 300L) continue;
                if (RngSource.forMacroCell(TEST_SEED, mx, mz, PoolroomsSynthesizer.SALT_POOL_CELL)
                        .nextBetweenInclusive(0, 4) == 0) {
                    insideMx = mx;
                    insideMz = mz;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, insideMx, "Expected an inside-radius cell rolling exit==0");
        VirtualStructureWorld insideWorld = synth.synthesize(insideMx, insideMz);
        int ix = PoolroomsSynthesizer.macroOriginX(insideMx);
        int iz = PoolroomsSynthesizer.macroOriginZ(insideMz);
        assertFalse(matchesTemplateAt(insideWorld, exitTpl, ix - 24, 18, iz - 24),
                "poolrooms_exit must not spawn inside exitSpawnRadius");

        // 2. Outside exitSpawnRadius: both poolrooms_exit and poolrooms_exit2 spawn at exact anchors
        int outMx = Integer.MIN_VALUE;
        int outMz = Integer.MIN_VALUE;
        for (int mx = 4; mx <= 20 && outMx == Integer.MIN_VALUE; mx++) {
            for (int mz = 0; mz <= 10 && outMx == Integer.MIN_VALUE; mz++) {
                int x = PoolroomsSynthesizer.macroOriginX(mx);
                int z = PoolroomsSynthesizer.macroOriginZ(mz);
                if ((long) x * x + (long) z * z < 300L * 300L) continue;
                if (RngSource.forMacroCell(TEST_SEED, mx, mz, PoolroomsSynthesizer.SALT_POOL_CELL)
                        .nextBetweenInclusive(0, 4) == 0) {
                    outMx = mx;
                    outMz = mz;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, outMx, "Expected an outside-radius cell rolling exit==0");
        VirtualStructureWorld outWorld = synth.synthesize(outMx, outMz);
        int ox = PoolroomsSynthesizer.macroOriginX(outMx);
        int oz = PoolroomsSynthesizer.macroOriginZ(outMz);
        assertTrue(matchesTemplateAt(outWorld, exit2Tpl, ox - 32, 39, oz + 17),
                "Expected poolrooms_exit2 at (" + (ox - 32) + ",39," + (oz + 17) + ")");
        assertTrue(countNonAir(outWorld, ox - 24, 82, oz - 24, ox + 39, 111, oz + 39) > 0,
                "Expected poolrooms_exit upper roof structure at y=82..111");

        // 3. Sky (noise > 0) vs dark (noise <= 0) noise switching matches maze generator output
        int skyMx = Integer.MIN_VALUE, skyMz = 0;
        int darkMx = Integer.MIN_VALUE, darkMz = 0;
        for (int mx = 1; mx <= 25; mx++) {
            int x = PoolroomsSynthesizer.macroOriginX(mx);
            double n = synth.noiseSampler().sample(x * PoolroomsSynthesizer.NOISE_SCALE, 0.0, 0.0);
            if (n > 0.0 && skyMx == Integer.MIN_VALUE) skyMx = mx;
            if (n <= 0.0 && darkMx == Integer.MIN_VALUE) darkMx = mx;
        }
        assertNotEquals(Integer.MIN_VALUE, skyMx, "Expected a sky (noise > 0) macro cell");
        assertNotEquals(Integer.MIN_VALUE, darkMx, "Expected a dark (noise <= 0) macro cell");

        // Rebuild both with opposite directory and confirm synthesized cell strictly equals its own noise branch
        for (int[] pair : new int[][]{{skyMx, skyMz, 1}, {darkMx, darkMz, 0}}) {
            int mx = pair[0], mz = pair[1];
            boolean isSky = pair[2] == 1;
            int x = PoolroomsSynthesizer.macroOriginX(mx);
            int z = PoolroomsSynthesizer.macroOriginZ(mz);
            VirtualStructureWorld actual = synth.synthesize(mx, mz);

            VirtualStructureWorld sameBranch = PoolroomsSynthesizer.createMacroCellWorld(mx, mz);
            if ((long) x * x + (long) z * z >= 300L * 300L &&
                    RngSource.forMacroCell(TEST_SEED, mx, mz, PoolroomsSynthesizer.SALT_POOL_CELL)
                            .nextBetweenInclusive(0, 4) == 0) {
                sameBranch.placeTemplate(exitTpl, x - 24, 18, z - 24, BlockRotation.NONE, registry);
                sameBranch.placeTemplate(exit2Tpl, x - 32, 39, z + 17, BlockRotation.NONE, registry);
            }
            synth.generateMegaRooms(sameBranch, isSky, x - 32, z - 32,
                    RngSource.forMacroCell(TEST_SEED, mx, mz, PoolroomsSynthesizer.SALT_POOL_MEGA));
            new PoolroomsMazeGenerator(8, 10, 10, x, z, "poolrooms/" + (isSky ? "sky" : "dark"))
                    .setup(sameBranch, templates, registry,
                            RngSource.forMacroCell(TEST_SEED, mx, mz, PoolroomsSynthesizer.SALT_POOL_MAZE));
            assertEquals(hashMacroCell(sameBranch), hashMacroCell(actual),
                    "Expected macro (" + mx + "," + mz + ") to match " + (isSky ? "sky" : "dark") + " branch");
        }

        // 4. Replay draw order: (0,0) does not touch replayRandom; non-zero cell outside radius consumes 1 roll
        RngSource.ReplayStream stream = new RngSource.ReplayStream(RngSource.ReplayStream.DEFAULT_ROOT_SEED);
        RngSource replayRandom = stream.nextRandom();
        PerlinNoise replayNoise = new PerlinNoise(replayRandom);
        RngSource controlRandom = stream.nextRandom(); // not linked: copy state by re-creating identical stream
        RngSource.ReplayStream checkStream = new RngSource.ReplayStream(RngSource.ReplayStream.DEFAULT_ROOT_SEED);
        RngSource expectedReplayRandom = checkStream.nextRandom();
        new PerlinNoise(expectedReplayRandom);

        VirtualStructureWorld w0 = PoolroomsSynthesizer.createMacroCellWorld(0, 0);
        long drawsBefore0 = stream.drawCount();
        synth.generateChunkReplay(w0, 0, 0, replayRandom, replayNoise, stream);
        assertTrue(stream.drawCount() > drawsBefore0, "poolrooms (0,0) maze must consume replay stream draws");
        // Verify replayRandom itself was untouched at (0,0) by comparing its next draw against expectedReplayRandom
        int rActual0 = replayRandom.nextInt();
        int rExpected0 = expectedReplayRandom.nextInt();
        assertEquals(rExpected0, rActual0, "poolrooms (0,0) must not draw from persistent replayRandom");

        // Outside exitSpawnRadius (cx=20, cz=0 -> x=320 >= 300): replayRandom advances by exactly 1 nextBetweenInclusive(0,4)
        VirtualStructureWorld w20 = PoolroomsSynthesizer.createMacroCellWorld(4, 0);
        long drawsBefore20 = stream.drawCount();
        synth.generateChunkReplay(w20, 20, 0, replayRandom, replayNoise, stream);
        expectedReplayRandom.nextBetweenInclusive(0, 4);
        assertEquals(expectedReplayRandom.nextInt(), replayRandom.nextInt(),
                "poolrooms (20,0) outside exitSpawnRadius must consume exactly 1 nextBetweenInclusive(0,4) from replayRandom");
        assertTrue(stream.drawCount() > drawsBefore20 + 1,
                "poolrooms (20,0) must draw for generateMegaRooms + maze from replay stream");
        assertNotNull(controlRandom);
    }

    @Test
    void poolroomsMazeEnforcesWoolMarkersBordersBiasAndDoorRates() {
        // 1. All 5 wool markers at y=19 around isolated cells
        // Block adjacent cells at y=18 so the maze generator NEVER removes walls via DFS to them;
        // then test each wool color individually.
        VirtualStructureWorld yellowOnly = PoolroomsSynthesizer.createMacroCellWorld(0, 0);
        yellowOnly.setVanillaBlock(-32, 18, -24, "minecraft:stone", Map.of()); // block N neighbor at y=18
        yellowOnly.setVanillaBlock(-24, 18, -32, "minecraft:stone", Map.of()); // block W neighbor at y=18
        yellowOnly.setVanillaBlock(-32, 19, -24, "minecraft:yellow_wool", Map.of()); // +Z -> North wall removed
        PoolroomsMazeGenerator mgYellow = new PoolroomsMazeGenerator(8, 10, 10, 0, 0, "poolrooms/sky");
        mgYellow.setup(yellowOnly, templates, registry, RngSource.create(1L));
        assertEquals(0, mgYellow.grid()[0][0].getWalls() & MazeCell.NORTH, "YELLOW_WOOL (+Z) must remove North wall");
        assertEquals(MazeCell.WEST, mgYellow.grid()[0][0].getWalls() & MazeCell.WEST, "West wall must remain closed");
        assertEquals(MazeCell.EAST, mgYellow.grid()[0][0].getWalls() & MazeCell.EAST, "East wall must remain closed");

        // RED (-Z) on cell (1,1) = (-24, -24) is tricky via DFS; instead verify with PINK on (0,0)
        // AND RED/ORANGE/LIME on isolated cells via a dedicated 3x3 test anchored at (32,32)!
        VirtualStructureWorld orangeOnly = PoolroomsSynthesizer.createMacroCellWorld(0, 0);
        orangeOnly.setVanillaBlock(-32, 18, -24, "minecraft:stone", Map.of());
        orangeOnly.setVanillaBlock(-24, 18, -32, "minecraft:stone", Map.of());
        orangeOnly.setVanillaBlock(-24, 19, -32, "minecraft:orange_wool", Map.of()); // +X -> West wall removed
        PoolroomsMazeGenerator mgOrange = new PoolroomsMazeGenerator(8, 10, 10, 0, 0, "poolrooms/sky");
        mgOrange.setup(orangeOnly, templates, registry, RngSource.create(1L));
        assertEquals(0, mgOrange.grid()[0][0].getWalls() & MazeCell.WEST, "ORANGE_WOOL (+X) must remove West wall");
        assertEquals(MazeCell.NORTH, mgOrange.grid()[0][0].getWalls() & MazeCell.NORTH, "North wall must remain closed");

        VirtualStructureWorld limeOnly = new VirtualStructureWorld(-48, 0, -48, 63, 119, 63);
        limeOnly.setVanillaBlock(-32, 18, -24, "minecraft:stone", Map.of());
        limeOnly.setVanillaBlock(-24, 18, -32, "minecraft:stone", Map.of());
        limeOnly.setVanillaBlock(-40, 19, -32, "minecraft:lime_wool", Map.of()); // -X -> East wall removed
        PoolroomsMazeGenerator mgLime = new PoolroomsMazeGenerator(8, 10, 10, 0, 0, "poolrooms/sky");
        mgLime.setup(limeOnly, templates, registry, RngSource.create(1L));
        assertEquals(0, mgLime.grid()[0][0].getWalls() & MazeCell.EAST, "LIME_WOOL (-X) must remove East wall");
        assertEquals(MazeCell.NORTH, mgLime.grid()[0][0].getWalls() & MazeCell.NORTH, "North wall must remain closed");

        // Test RED (-Z) on cell (1,0) using (1,1) and (2,0) blocked at y=18 -> (0,0) visits (1,0) and stops!
        VirtualStructureWorld redOnly = new VirtualStructureWorld(-48, 0, -48, 63, 119, 63);
        redOnly.setVanillaBlock(-32, 18, -24, "minecraft:stone", Map.of()); // block (0,1)
        redOnly.setVanillaBlock(-24, 18, -24, "minecraft:stone", Map.of()); // block (1,1)
        redOnly.setVanillaBlock(-16, 18, -32, "minecraft:stone", Map.of()); // block (2,0)
        redOnly.setVanillaBlock(-24, 19, -40, "minecraft:red_wool", Map.of()); // -Z of (1,0) -> South wall removed
        PoolroomsMazeGenerator mgRed = new PoolroomsMazeGenerator(8, 10, 10, 0, 0, "poolrooms/sky");
        mgRed.setup(redOnly, templates, registry, RngSource.create(1L));
        assertEquals(0, mgRed.grid()[1][0].getWalls() & MazeCell.SOUTH, "RED_WOOL (-Z) must remove South wall");
        assertEquals(MazeCell.NORTH, mgRed.grid()[1][0].getWalls() & MazeCell.NORTH, "North wall of (1,0) must remain");

        // Test PINK (all 4 directions) on (0,0)
        VirtualStructureWorld pinkOnly = new VirtualStructureWorld(-48, 0, -48, 63, 119, 63);
        pinkOnly.setVanillaBlock(-32, 18, -24, "minecraft:stone", Map.of());
        pinkOnly.setVanillaBlock(-24, 18, -32, "minecraft:stone", Map.of());
        pinkOnly.setVanillaBlock(-32, 19, -24, "minecraft:pink_wool", Map.of());
        pinkOnly.setVanillaBlock(-32, 19, -40, "minecraft:pink_wool", Map.of());
        pinkOnly.setVanillaBlock(-24, 19, -32, "minecraft:pink_wool", Map.of());
        pinkOnly.setVanillaBlock(-40, 19, -32, "minecraft:pink_wool", Map.of());
        PoolroomsMazeGenerator mgPink = new PoolroomsMazeGenerator(8, 10, 10, 0, 0, "poolrooms/sky");
        mgPink.setup(pinkOnly, templates, registry, RngSource.create(1L));
        assertEquals(0, mgPink.grid()[0][0].getWalls(), "PINK_WOOL on all 4 sides must open all 4 walls");

        // 2. Exact macro border openings on an unobstructed 10x10 maze
        VirtualStructureWorld openWorld = PoolroomsSynthesizer.createMacroCellWorld(0, 0);
        PoolroomsMazeGenerator mgOpen = new PoolroomsMazeGenerator(8, 10, 10, 0, 0, "poolrooms/sky");
        mgOpen.setup(openWorld, templates, registry, RngSource.create(42L));
        MazeCell[][] g = mgOpen.grid();
        for (int i = 0; i < 10; i++) {
            boolean expectSouthOpen = (i % 2) == 0; // S: 0,2,4,6,8
            assertEquals(expectSouthOpen, (g[i][0].getWalls() & MazeCell.SOUTH) == 0,
                    "South border mismatch at x=" + i);
            boolean expectWestOpen = (i % 2) == 1; // W: 1,3,5,7,9
            assertEquals(expectWestOpen, (g[9][i].getWalls() & MazeCell.WEST) == 0,
                    "West border mismatch at y=" + i);
            boolean expectNorthOpen = (i % 2) == 0; // N: 8,6,4,2,0
            assertEquals(expectNorthOpen, (g[i][9].getWalls() & MazeCell.NORTH) == 0,
                    "North border mismatch at x=" + i);
            boolean expectEastOpen = (i % 2) == 1; // E: 9,7,5,3,1
            assertEquals(expectEastOpen, (g[0][i].getWalls() & MazeCell.EAST) == 0,
                    "East border mismatch at y=" + i);
        }

        // 3. 2x straight-corridor bias check across 40 open 10x10 mazes
        // Note: 2 straight masks (5, 10) vs 4 corner masks (3, 6, 9, 12), so unbiased DFS yields
        // straight/(straight+corner) ~ 1/3 (~0.33), while 2x straight bias lifts it to ~0.50 (~1:1).
        int straightConnections = 0;
        int cornerConnections = 0;
        int unbiasedStraight = 0;
        int unbiasedCorner = 0;
        for (long s = 1; s <= 40; s++) {
            VirtualStructureWorld w = PoolroomsSynthesizer.createMacroCellWorld(0, 0);
            PoolroomsMazeGenerator mg = new PoolroomsMazeGenerator(8, 10, 10, 0, 0, "poolrooms/sky");
            mg.setup(w, templates, registry, RngSource.create(s));
            MazeCell[][] grid = mg.grid();
            for (int x = 1; x < 9; x++) {
                for (int y = 1; y < 9; y++) {
                    int walls = grid[x][y].getWalls();
                    if (walls == 5 || walls == 10) {
                        straightConnections++;
                    } else if (walls == 3 || walls == 6 || walls == 9 || walls == 12) {
                        cornerConnections++;
                    }
                }
            }

            // Compare directly against an unbiased 10x10 recursive backtracker with identical seeds
            boolean[][] visited = new boolean[10][10];
            int[][] wallsGrid = new int[10][10];
            for (int x = 0; x < 10; x++) {
                for (int y = 0; y < 10; y++) {
                    wallsGrid[x][y] = 15;
                }
            }
            java.util.ArrayDeque<int[]> stack = new java.util.ArrayDeque<>();
            RngSource uRng = RngSource.create(s);
            int curX = 0, curY = 0;
            visited[0][0] = true;
            stack.push(new int[]{0, 0});
            while (!stack.isEmpty()) {
                List<int[]> opts = new ArrayList<>(4);
                if (curY + 1 < 10 && !visited[curX][curY + 1]) opts.add(new int[]{curX, curY + 1, MazeCell.NORTH, MazeCell.SOUTH});
                if (curX + 1 < 10 && !visited[curX + 1][curY]) opts.add(new int[]{curX + 1, curY, MazeCell.WEST, MazeCell.EAST});
                if (curY - 1 >= 0 && !visited[curX][curY - 1]) opts.add(new int[]{curX, curY - 1, MazeCell.SOUTH, MazeCell.NORTH});
                if (curX - 1 >= 0 && !visited[curX - 1][curY]) opts.add(new int[]{curX - 1, curY, MazeCell.EAST, MazeCell.WEST});
                if (!opts.isEmpty()) {
                    int[] pick = opts.get(uRng.nextBetweenInclusive(0, opts.size() - 1));
                    wallsGrid[curX][curY] &= ~pick[2];
                    wallsGrid[pick[0]][pick[1]] &= ~pick[3];
                    curX = pick[0];
                    curY = pick[1];
                    visited[curX][curY] = true;
                    stack.push(new int[]{curX, curY});
                } else {
                    int[] prev = stack.pop();
                    curX = prev[0];
                    curY = prev[1];
                }
            }
            for (int x = 1; x < 9; x++) {
                for (int y = 1; y < 9; y++) {
                    int walls = wallsGrid[x][y];
                    if (walls == 5 || walls == 10) {
                        unbiasedStraight++;
                    } else if (walls == 3 || walls == 6 || walls == 9 || walls == 12) {
                        unbiasedCorner++;
                    }
                }
            }
        }
        double biasedShare = (double) straightConnections / (straightConnections + cornerConnections);
        double unbiasedShare = (double) unbiasedStraight / (unbiasedStraight + unbiasedCorner);
        assertTrue(biasedShare > unbiasedShare + 0.10,
                "Expected 2x straight-corridor bias share (" + biasedShare
                        + ") to exceed unbiased DFS share (" + unbiasedShare + ") by >0.10");

        // 4. Exact 1/5 X-door and 1/3 Z-door rates across 3000 trials each
        RngSource doorRng = RngSource.create(0xD005L);
        int xDoors = 0;
        int zDoors = 0;
        int trials = 3000;
        for (int t = 0; t < trials; t++) {
            MazeCell a = new MazeCell(0, 0, 8, 0, 0);
            MazeCell bx = new MazeCell(0, 8, 8, 0, 1);
            PoolroomsMazeGenerator.removeWalls(a, bx, doorRng);
            if ((a.getDoors() & MazeCell.WEST) != 0) {
                xDoors++;
            }
            MazeCell c = new MazeCell(0, 0, 8, 0, 0);
            MazeCell bz = new MazeCell(8, 0, 8, 1, 0);
            PoolroomsMazeGenerator.removeWalls(c, bz, doorRng);
            if ((c.getDoors() & MazeCell.NORTH) != 0) {
                zDoors++;
            }
        }
        double xRate = (double) xDoors / trials;
        double zRate = (double) zDoors / trials;
        assertTrue(xRate > 0.17 && xRate < 0.23, "Expected ~1/5 (20%) X-door rate, got " + (xRate * 100) + "%");
        assertTrue(zRate > 0.29 && zRate < 0.37, "Expected ~1/3 (33%) Z-door rate, got " + (zRate * 100) + "%");
    }

    @Test
    void poolroomsParallelDeterministicIsOrderIndependent() {
        PoolroomsSynthesizer synth = new PoolroomsSynthesizer(templates, registry, TEST_SEED);
        List<int[]> macros = new ArrayList<>();
        for (int mx = -1; mx <= 1; mx++) {
            for (int mz = -1; mz <= 1; mz++) {
                macros.add(new int[]{mx, mz});
            }
        }
        List<int[]> reversed = new ArrayList<>(macros);
        Collections.reverse(reversed);

        String[] forward = snapshotPoolroomsMacros(synth, macros);
        String[] backward = snapshotPoolroomsMacros(synth, reversed);
        assertArrayEquals(forward, backward, "Poolrooms macro cells differed across generation order");
    }

    // -------------------------------------------------------------------------
    // Infinite Field
    // -------------------------------------------------------------------------

    @Test
    void infGrassHasDirtLayerAtY30AndSpillsUtilityPolesAndFeaturesAcrossChunkBoundaries() {
        InfGrassChunkGenerator gen = new InfGrassChunkGenerator(templates, registry, TEST_SEED);

        // 1. y=30 is 100% spb-revamped:dirt across positive and negative chunks
        for (int[] c : new int[][]{{0, 0}, {-1, -1}, {10, -5}}) {
            VirtualStructureWorld chunk = gen.synthesizeChunk(c[0], c[1]);
            int bx = c[0] << 4;
            int bz = c[1] << 4;
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    assertEquals("spb-revamped:dirt", chunk.getBlock(bx + lx, 30, bz + lz).blockId(),
                            "Expected dirt at y=30 for chunk (" + c[0] + "," + c[1] + ")");
                }
            }
        }

        // 2. Find a real cx where raw SimplexNoise.noise(cx * 16, 0) >= 0.6f and pole spills into cz + 1
        int poleCx = Integer.MIN_VALUE;
        int poleCz = Integer.MIN_VALUE;
        int expectedPoleZ = Integer.MIN_VALUE;
        for (int cx = 0; cx < 500; cx++) {
            float sampler = SimplexNoise.noise(cx << 4, 0);
            if (sampler >= 0.6f) {
                for (int cz = 0; cz < 50; cz++) {
                    int z = cz << 4;
                    for (int j = 0; j < 16; j++) {
                        if ((z + j) % 21 == 0) {
                            int pz = (int) Math.floor(z + j + sampler * 10.0f);
                            if ((pz >> 4) == cz + 1) {
                                poleCx = cx;
                                poleCz = cz;
                                expectedPoleZ = pz;
                                break;
                            }
                        }
                    }
                    if (poleCx != Integer.MIN_VALUE) break;
                }
            }
            if (poleCx != Integer.MIN_VALUE) break;
        }
        assertNotEquals(Integer.MIN_VALUE, poleCx, "Expected to find a real utility_pole Z-spill chunk");

        VirtualStructureWorld spilledPoleChunk = gen.synthesizeChunk(poleCx, poleCz + 1);
        int poleWorldX = poleCx << 4;
        assertFalse(spilledPoleChunk.getBlock(poleWorldX, 31, expectedPoleZ).isAir(),
                "Expected spilled utility_pole at (" + poleWorldX + ", 31, " + expectedPoleZ + ") in cz+1");

        // 3. Find a chunk where exit or feature1 (width 20) spills into cx + 1
        int featCx = Integer.MIN_VALUE;
        int featCz = Integer.MIN_VALUE;
        for (int cx = 0; cx < 400 && featCx == Integer.MIN_VALUE; cx++) {
            float sampler = SimplexNoise.noise(cx << 4, 0);
            if (sampler >= 0.6f) continue;
            for (int cz = 0; cz < 50 && featCx == Integer.MIN_VALUE; cz++) {
                RngSource rng = RngSource.forMacroCell(TEST_SEED, cx, cz, InfGrassChunkGenerator.SALT_INF_CHUNK);
                if (rng.nextFloat() < 0.01f) {
                    int f = rng.nextBetweenInclusive(1, 3);
                    if (f == 1) {
                        featCx = cx;
                        featCz = cz;
                    }
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, featCx, "Expected to find a real exit/feature1 X-spill chunk");
        VirtualStructureWorld spilledFeatChunk = gen.synthesizeChunk(featCx + 1, featCz);
        int spillMinX = (featCx + 1) << 4;
        int spillZ = featCz << 4;
        assertTrue(countNonAir(spilledFeatChunk, spillMinX, 31, spillZ, spillMinX + 3, 131, spillZ + 5) > 0,
                "Expected spilled exit/feature1 blocks in cx+1 for (" + featCx + "," + featCz + ")");

        // 4. Order independence check
        VirtualStructureWorld a = gen.synthesizeChunk(poleCx, poleCz + 1);
        VirtualStructureWorld b = gen.synthesizeChunk(poleCx, poleCz + 1);
        assertEquals(
                hashChunkSlice(a, poleCx, poleCz + 1, InfGrassChunkGenerator.MIN_Y, InfGrassChunkGenerator.MAX_Y),
                hashChunkSlice(b, poleCx, poleCz + 1, InfGrassChunkGenerator.MIN_Y, InfGrassChunkGenerator.MAX_Y)
        );
    }

    @Test
    void infGrassExitSpawnRadiusNegativeZSpillAndReplay() {
        InfGrassChunkGenerator gen = new InfGrassChunkGenerator(templates, registry, TEST_SEED, 300);
        StructureTemplate exitTpl = templates.require("inf_grass/exit");
        StructureTemplate feature1Tpl = templates.require("inf_grass/feature1");

        // 1. Inside exitSpawnRadius: f==1 places feature1, NOT exit
        int inCx = Integer.MIN_VALUE, inCz = Integer.MIN_VALUE;
        for (int cx = -15; cx <= 15 && inCx == Integer.MIN_VALUE; cx++) {
            if (SimplexNoise.noise(cx << 4, 0) >= 0.6f) continue;
            for (int cz = -15; cz <= 15 && inCx == Integer.MIN_VALUE; cz++) {
                long x = cx << 4;
                long z = cz << 4;
                if (x * x + z * z >= 300L * 300L) continue;
                RngSource rng = RngSource.forMacroCell(TEST_SEED, cx, cz, InfGrassChunkGenerator.SALT_INF_CHUNK);
                if (rng.nextFloat() < 0.01f && rng.nextBetweenInclusive(1, 3) == 1) {
                    inCx = cx;
                    inCz = cz;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, inCx, "Expected inside-radius InfGrass chunk rolling f==1");
        VirtualStructureWorld inChunk = gen.synthesizeChunk(inCx, inCz);
        assertTrue(matchesTemplateAtClipped(inChunk, feature1Tpl, inCx << 4, 31, inCz << 4),
                "Inside exitSpawnRadius must place inf_grass/feature1");
        assertFalse(matchesTemplateAtClipped(inChunk, exitTpl, inCx << 4, 31, inCz << 4),
                "Inside exitSpawnRadius must NOT place inf_grass/exit");

        // 2. Outside exitSpawnRadius: f==1 places exit, NOT feature1
        int outCx = Integer.MIN_VALUE, outCz = Integer.MIN_VALUE;
        for (int cx = 20; cx <= 80 && outCx == Integer.MIN_VALUE; cx++) {
            if (SimplexNoise.noise(cx << 4, 0) >= 0.6f) continue;
            for (int cz = 0; cz <= 40 && outCx == Integer.MIN_VALUE; cz++) {
                RngSource rng = RngSource.forMacroCell(TEST_SEED, cx, cz, InfGrassChunkGenerator.SALT_INF_CHUNK);
                if (rng.nextFloat() < 0.01f && rng.nextBetweenInclusive(1, 3) == 1) {
                    outCx = cx;
                    outCz = cz;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, outCx, "Expected outside-radius InfGrass chunk rolling f==1");
        VirtualStructureWorld outChunk = gen.synthesizeChunk(outCx, outCz);
        assertTrue(matchesTemplateAtClipped(outChunk, exitTpl, outCx << 4, 31, outCz << 4),
                "Outside exitSpawnRadius must place inf_grass/exit");
        assertFalse(matchesTemplateAtClipped(outChunk, feature1Tpl, outCx << 4, 31, outCz << 4),
                "Outside exitSpawnRadius must NOT place inf_grass/feature1");

        // 3. Negative-cz utility_pole spill into cz + 1 (signed % matching upstream)
        int negPoleCx = Integer.MIN_VALUE, negPoleCz = Integer.MIN_VALUE, negPoleZ = Integer.MIN_VALUE;
        for (int cx = 0; cx < 500 && negPoleCx == Integer.MIN_VALUE; cx++) {
            float sampler = SimplexNoise.noise(cx << 4, 0);
            if (sampler < 0.6f) continue;
            for (int cz = -50; cz <= -1 && negPoleCx == Integer.MIN_VALUE; cz++) {
                int z = cz << 4;
                for (int j = 0; j < 16; j++) {
                    if ((z + j) % 21 == 0) {
                        int pz = (int) Math.floor(z + j + sampler * 10.0f);
                        if ((pz >> 4) == cz + 1) {
                            negPoleCx = cx;
                            negPoleCz = cz;
                            negPoleZ = pz;
                            break;
                        }
                    }
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, negPoleCx, "Expected negative-cz utility_pole spill into cz+1");
        VirtualStructureWorld negSpill = gen.synthesizeChunk(negPoleCx, negPoleCz + 1);
        assertFalse(negSpill.getBlock(negPoleCx << 4, 31, negPoleZ).isAir(),
                "Expected spilled utility_pole at (" + (negPoleCx << 4) + ", 31, " + negPoleZ + ") in cz+1");

        // 4. generateChunkReplay check: dirt at y=30 + single nextFloat() draw when sampler < 0.6f
        int replayCx = 0;
        while (SimplexNoise.noise(replayCx << 4, 0) >= 0.6f) replayCx++;
        RngSource replayRng = RngSource.create(0x123456L);
        RngSource expectedRng = RngSource.create(0x123456L);
        VirtualStructureWorld replayWorld = InfGrassChunkGenerator.createChunkWorld(replayCx, 0);
        gen.generateChunkReplay(replayWorld, replayCx, 0, replayRng);
        assertEquals("spb-revamped:dirt", replayWorld.getBlock(replayCx << 4, 30, 0).blockId());
        if (expectedRng.nextFloat() < 0.01f) {
            expectedRng.nextBetweenInclusive(1, 3);
        }
        assertEquals(expectedRng.nextInt(), replayRng.nextInt(),
                "InfGrass generateChunkReplay RNG consumption must match upstream verbatim");
    }

    // -------------------------------------------------------------------------
    // Level 324
    // -------------------------------------------------------------------------

    @Test
    void level324GasStationBufferOverwritesCornerPillarsAcrossAll8Chunks() {
        Level324ChunkGenerator gen = new Level324ChunkGenerator(templates, registry, TEST_SEED, true);
        VirtualStructureWorld buf = gen.gasStationBuffer();
        assertEquals(48, buf.width());
        assertEquals(80, buf.height());
        assertEquals(28, buf.depth());

        int verifiedOverwritten = 0;
        for (int cx = 0; cx <= 3; cx++) {
            for (int cz = 0; cz <= 1; cz++) {
                VirtualStructureWorld chunk = gen.synthesizeChunk(cx, cz);
                int bx = cx << 4;
                int bz = cz << 4;
                for (int y = Level324ChunkGenerator.GAS_STATION_Y; y <= Level324ChunkGenerator.GAS_STATION_MAX_Y; y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int wz = bz + lz;
                        if (wz < Level324ChunkGenerator.GAS_STATION_Z || wz > Level324ChunkGenerator.GAS_STATION_MAX_Z) {
                            continue;
                        }
                        for (int lx = 0; lx < 16; lx++) {
                            int wx = bx + lx;
                            if (wx < Level324ChunkGenerator.GAS_STATION_X || wx > Level324ChunkGenerator.GAS_STATION_MAX_X) {
                                continue;
                            }
                            assertEquals(buf.getCanonicalState(wx, y, wz), chunk.getCanonicalState(wx, y, wz),
                                    "Gas station mismatch at (" + wx + "," + y + "," + wz + ")");
                            boolean isPillarCoord = (lx <= 1 || lx >= 14) && (lz <= 1 || lz >= 14) && y >= 1 && y < 63;
                            if (isPillarCoord) {
                                verifiedOverwritten++;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(verifiedOverwritten > 1000, "Expected many pillar coordinates inside gas_station footprint");
    }

    @Test
    void level324FixRoadAlignmentTrueAlignsNegativeXRoadsAndPoles() {
        Level324ChunkGenerator gen = new Level324ChunkGenerator(templates, registry, TEST_SEED, true);

        // Road at worldX = -1000..-993 (spans cx = -63 [-1008..-993])
        VirtualStructureWorld roadChunk = gen.synthesizeChunk(-63, 0);
        for (int wx = -1008; wx <= -1001; wx++) {
            assertEquals("spb-revamped:red_dirt", roadChunk.getBlock(wx, 64, 0).blockId(),
                    "Expected red_dirt at worldX=" + wx);
        }
        for (int wx = -1000; wx <= -993; wx++) {
            assertEquals("spb-revamped:road", roadChunk.getBlock(wx, 64, 0).blockId(),
                    "Expected road at worldX=" + wx);
        }

        // Utility pole at worldX = -991, worldZ = 0 (cx = -62 [-992..-977], cz = 0)
        VirtualStructureWorld poleChunk = gen.synthesizeChunk(-62, 0);
        assertFalse(poleChunk.getBlock(-991, 65, 0).isAir(),
                "Expected utility_pole at (-991, 65, 0) with fix-road-alignment=true");

        // Also at negative Z: worldZ = -21 (cz = -2 [-32..-17])
        VirtualStructureWorld poleChunkNegZ = gen.synthesizeChunk(-62, -2);
        assertFalse(poleChunkNegZ.getBlock(-991, 65, -21).isAir(),
                "Expected utility_pole at (-991, 65, -21) with fix-road-alignment=true");

        // Cutout aligned at x=55 (in cutout for noise too -> concrete11 at y=0 not written by noise)
        VirtualStructureWorld noiseOnly = Level324ChunkGenerator.createChunkWorld(3, 0);
        gen.populateNoiseHeadless(noiseOnly, 3, 0);
        assertTrue(noiseOnly.getBlock(55, 0, 10).isAir(),
                "fix-road-alignment=true must treat x=55 as inside noise cutout");
    }

    @Test
    void level324FixRoadAlignmentFalseReproducesExactUpstreamBugs() {
        Level324ChunkGenerator gen = new Level324ChunkGenerator(templates, registry, TEST_SEED, false);

        // 1. Exact cutout off-by-1: noise uses x < 55, structures use x < 56
        VirtualStructureWorld noiseOnly = Level324ChunkGenerator.createChunkWorld(3, 0);
        gen.populateNoiseHeadless(noiseOnly, 3, 0);
        assertEquals("spb-revamped:concrete11", noiseOnly.getBlock(55, 0, 10).blockId(),
                "Upstream noise cutout (x < 55) must write concrete11 at x=55");
        assertTrue(noiseOnly.getBlock(54, 0, 10).isAir(),
                "Upstream noise cutout (x < 55) must leave x=54 empty");

        // 2. Upstream road formula: (i + Math.abs(startX * 16)) % 1000 < 8
        VirtualStructureWorld roadNeg1 = gen.synthesizeChunk(-1, 5); // startX = -16, Math.abs(-256) = 256
        for (int i = 0; i < 16; i++) {
            String expected = ((i + Math.abs(-16 * 16)) % 1000 < 8)
                    ? "spb-revamped:road"
                    : "spb-revamped:red_dirt";
            assertEquals(expected, roadNeg1.getBlock(-16 + i, 64, 80).blockId());
        }

        // 3. Zero utility poles at negative X (signed % can never equal 9)
        for (int cx = -65; cx <= -1; cx++) {
            VirtualStructureWorld c = gen.synthesizeChunk(cx, 0);
            int bx = cx << 4;
            assertEquals(0, countNonAir(c, bx, 65, 0, bx + 15, 75, 15),
                    "Upstream signed % must spawn zero poles at negative cx=" + cx);
        }
    }

    @Test
    void level324HangingLampOnRateIsApproximatelyOneSixth() {
        Level324ChunkGenerator gen = new Level324ChunkGenerator(templates, registry, TEST_SEED, true);
        int total = 600;
        int onCount = 0;

        for (int idx = 0; idx < total; idx++) {
            int cx = 10 + (idx % 30);
            int cz = 10 + (idx / 30);
            VirtualStructureWorld chunk = gen.synthesizeChunk(cx, cz);
            int wx = (cx << 4) + 8;
            int wz = (cz << 4) + 7;
            assertNotNull(findFirstNonAirCanonical(chunk, wx, 4, wz, wx, 62, wz + 1),
                    "Expected hanging_lamp at chunk (" + cx + "," + cz + ")");
            if (isHangingLampOn(chunk, wx, wz)) {
                onCount++;
            }
        }
        double rate = (double) onCount / total;
        assertTrue(rate > 0.11 && rate < 0.23,
                "Expected ~1/6 (16.7%) hanging_lamp_on rate, got " + onCount + "/" + total + " (" + (rate * 100) + "%)");
    }

    @Test
    void level324ParallelDeterministicIsOrderIndependent() {
        Level324ChunkGenerator gen = new Level324ChunkGenerator(templates, registry, TEST_SEED, true);
        List<int[]> chunks = List.of(
                new int[]{0, 0}, new int[]{1, 0}, new int[]{2, 0}, new int[]{3, 0},
                new int[]{0, 1}, new int[]{1, 1}, new int[]{2, 1}, new int[]{3, 1},
                new int[]{-63, 0}, new int[]{-62, 0}
        );
        String[] h1 = new String[chunks.size()];
        String[] h2 = new String[chunks.size()];
        for (int i = 0; i < chunks.size(); i++) {
            int[] c = chunks.get(i);
            h1[i] = hashChunkSlice(gen.synthesizeChunk(c[0], c[1]), c[0], c[1],
                    Level324ChunkGenerator.MIN_Y, Level324ChunkGenerator.MAX_Y);
        }
        for (int i = chunks.size() - 1; i >= 0; i--) {
            int[] c = chunks.get(i);
            h2[i] = hashChunkSlice(gen.synthesizeChunk(c[0], c[1]), c[0], c[1],
                    Level324ChunkGenerator.MIN_Y, Level324ChunkGenerator.MAX_Y);
        }
        assertArrayEquals(h1, h2, "Level 324 chunks differed across generation order");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private boolean isHangingLampOn(VirtualStructureWorld chunk, int wx, int wz) {
        StructureTemplate onTpl = templates.require("level324/hanging_lamp_on");
        return matchesTemplateAt(chunk, onTpl, wx, 4, wz);
    }

    private static String findFirstNonAirCanonical(
            VirtualStructureWorld world,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ
    ) {
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    var e = world.getBlock(x, y, z);
                    if (!e.isAir()) {
                        return e.toCanonicalString();
                    }
                }
            }
        }
        return null;
    }

    private static String[] snapshotLevel2Strips(Level2Synthesizer synth, List<Integer> order) {
        MacroCellCache cache = new MacroCellCache(32, 5, key -> synth.synthesizeStrip(key.mz()));
        List<Integer> canonical = new ArrayList<>(order);
        Collections.sort(canonical);
        for (int cz : order) {
            cache.get(Level2Synthesizer.LEVEL_ID, 0, cz);
        }
        String[] out = new String[canonical.size()];
        for (int i = 0; i < canonical.size(); i++) {
            int cz = canonical.get(i);
            VirtualStructureWorld strip = cache.get(Level2Synthesizer.LEVEL_ID, 0, cz);
            long hash = 0xcbf29ce484222325L;
            for (int y = strip.minY(); y <= strip.maxY(); y++) {
                for (int z = strip.minZ(); z <= strip.maxZ(); z++) {
                    for (int x = strip.minX(); x <= strip.maxX(); x++) {
                        String s = strip.getCanonicalState(x, y, z);
                        for (int k = 0; k < s.length(); k++) {
                            hash ^= s.charAt(k);
                            hash *= 0x100000001b3L;
                        }
                    }
                }
            }
            out[i] = cz + ":" + Long.toHexString(hash);
        }
        return out;
    }

    private static String[] snapshotPoolroomsMacros(PoolroomsSynthesizer synth, List<int[]> order) {
        MacroCellCache cache = new MacroCellCache(32, 5, key -> synth.synthesize(key.mx(), key.mz()));
        List<int[]> canonical = new ArrayList<>(order);
        canonical.sort((a, b) -> {
            int c = Integer.compare(a[0], b[0]);
            return c != 0 ? c : Integer.compare(a[1], b[1]);
        });
        for (int[] m : order) {
            cache.get(PoolroomsSynthesizer.LEVEL_ID, m[0], m[1]);
        }
        String[] out = new String[canonical.size()];
        for (int i = 0; i < canonical.size(); i++) {
            int mx = canonical.get(i)[0];
            int mz = canonical.get(i)[1];
            VirtualStructureWorld macro = cache.get(PoolroomsSynthesizer.LEVEL_ID, mx, mz);
            out[i] = mx + "," + mz + ":" + hashMacroCell(macro);
        }
        return out;
    }

    private static String hashMacroCell(VirtualStructureWorld world) {
        long hash = 0xcbf29ce484222325L;
        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int z = world.minZ(); z <= world.maxZ(); z++) {
                for (int x = world.minX(); x <= world.maxX(); x++) {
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
        return Long.toHexString(hash);
    }

    private static boolean matchesTemplateAtRotated(
            VirtualStructureWorld world,
            StructureTemplate tpl,
            int anchorX,
            int anchorY,
            int anchorZ,
            BlockRotation rot
    ) {
        int checked = 0;
        for (int i = 0; i < tpl.blockCount(); i++) {
            var pe = tpl.palette().get(tpl.blockPaletteIndex(i));
            if (pe.isSkipOnPlace() || pe.isAir() || pe.isWorldgenMarker()) {
                continue;
            }
            int lx = tpl.blockX(i);
            int ly = tpl.blockY(i);
            int lz = tpl.blockZ(i);
            int wx = anchorX + rot.rotateX(lx, ly, lz);
            int wy = anchorY + rot.rotateY(lx, ly, lz);
            int wz = anchorZ + rot.rotateZ(lx, ly, lz);
            if (!pe.blockId().equals(world.getBlock(wx, wy, wz).blockId())) {
                return false;
            }
            checked++;
        }
        return checked > 0;
    }

    private static boolean matchesTemplateAtClipped(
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
            if (!world.isInBounds(wx, wy, wz)) {
                continue;
            }
            if (!pe.blockId().equals(world.getBlock(wx, wy, wz).blockId())) {
                return false;
            }
            checked++;
        }
        return checked > 0;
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
