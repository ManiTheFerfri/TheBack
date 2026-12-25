package com.theback.worldgen;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.NbtReader.CompoundTag;
import com.theback.nbt.NbtReader.IntTag;
import com.theback.nbt.NbtReader.ListTag;
import com.theback.nbt.NbtReader.StringTag;
import com.theback.nbt.NbtReader.Tag;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.RngSource.ReplayStream;
import com.theback.worldgen.VirtualStructureWorld.CrateRecord;
import com.theback.worldgen.VirtualStructureWorld.PropRecord;
import com.theback.worldgen.maze.MathStuff;
import com.theback.worldgen.maze.MazeCell;
import com.theback.worldgen.maze.MazeCell.ResolvedRoom;
import com.theback.worldgen.maze.MazeCell.RoomCount;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MazeAndRngContractTest {

    @Test
    void rngNextBetweenInclusiveCoversBothEndpointsAndSingleValue() {
        RngSource rng = RngSource.create(0x12345678L);

        int ones = 0;
        int twos = 0;
        for (int i = 0; i < 10_000; i++) {
            int v = rng.nextBetweenInclusive(1, 2);
            assertTrue(v == 1 || v == 2, "Expected 1 or 2, got " + v);
            if (v == 1) ones++;
            else twos++;
        }
        assertTrue(ones > 4_000 && twos > 4_000,
                "Expected roughly 50/50 split over 10,000 samples, got ones=" + ones + ", twos=" + twos);

        for (int i = 0; i < 100; i++) {
            assertEquals(1, rng.nextBetweenInclusive(1, 1));
        }

        Set<Integer> zeroToFive = new HashSet<>();
        for (int i = 0; i < 2_000; i++) {
            int v = rng.nextBetweenInclusive(0, 5);
            assertTrue(v >= 0 && v <= 5, "Out of [0..5]: " + v);
            zeroToFive.add(v);
        }
        assertEquals(Set.of(0, 1, 2, 3, 4, 5), zeroToFive);

        boolean hitSix = false;
        for (int i = 0; i < 2_000; i++) {
            int v = rng.nextBetweenInclusive(1, 6);
            assertTrue(v >= 1 && v <= 6);
            if (v == 6) hitSix = true;
        }
        assertTrue(hitSix, "nextBetweenInclusive(1, 6) must hit 6");
        assertThrows(IllegalArgumentException.class, () -> rng.nextBetweenInclusive(5, 3));
    }

    @Test
    void rngNextIntExclusiveNeverReturnsBound() {
        RngSource rng = RngSource.create(0xCAFEBABEL);
        for (int i = 0; i < 50_000; i++) {
            int v = rng.nextIntExclusive(1000, 1500);
            assertTrue(v >= 1000 && v < 1500, "Out of [1000, 1499]: " + v);
        }
        assertThrows(IllegalArgumentException.class, () -> rng.nextIntExclusive(5, 5));
        assertThrows(IllegalArgumentException.class, () -> rng.nextIntExclusive(6, 5));
    }

    @Test
    void rngMatchesMc1201CheckedRandomLcgAndReplayStream() {
        long seed = 0x5B2026L;
        RngSource mc = RngSource.create(seed);
        Random javaLcg = new Random(seed);

        for (int i = 0; i < 50; i++) {
            assertEquals(javaLcg.nextInt(100), mc.nextInt(100));
            assertEquals(javaLcg.nextInt(16), mc.nextInt(16));
            assertEquals(javaLcg.nextBoolean(), mc.nextBoolean());
            assertEquals(javaLcg.nextFloat(), mc.nextFloat());
            assertEquals(javaLcg.nextDouble(), mc.nextDouble());
            assertEquals(javaLcg.nextLong(), mc.nextLong());
        }

        // Verify ReplayStream matches splitmix64-stream-v1 exact formula
        ReplayStream stream = new ReplayStream(0x5B2026L);
        long expectedState = 0x5B2026L;
        for (int i = 0; i < 10; i++) {
            expectedState += 0x9E3779B97F4A7C15L;
            long z = expectedState;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            long expected = z ^ (z >>> 31);
            assertEquals(expected, stream.nextChildSeed());
        }
        assertEquals(10L, stream.drawCount());

        // Macro cell seeding determinism
        RngSource a = RngSource.forMacroCell(42L, 3, -7, 0x101L);
        RngSource b = RngSource.forMacroCell(42L, 3, -7, 0x101L);
        RngSource c = RngSource.forMacroCell(42L, 3, -6, 0x101L);
        assertEquals(a.nextLong(), b.nextLong());
        assertNotEquals(RngSource.forMacroCell(42L, 3, -7, 0x101L).nextLong(), c.nextLong());
    }

    @Test
    void mathStuffRotateBitsMatchesUpstream() {
        assertEquals(0b1000, MathStuff.rotateBits(0b1000, 0));
        assertEquals(0b0100, MathStuff.rotateBits(0b1000, 1));
        assertEquals(0b0010, MathStuff.rotateBits(0b1000, 2));
        assertEquals(0b0001, MathStuff.rotateBits(0b1000, 3));
        assertEquals(0b1000, MathStuff.rotateBits(0b1000, 4));

        // Negative distances (Java Integer.rotateRight treats negative shift mod 32 = rotate left)
        assertEquals(0b0001, MathStuff.rotateBits(0b1000, -1));
        assertEquals(0b0010, MathStuff.rotateBits(0b1000, -2));
        assertEquals(0b0100, MathStuff.rotateBits(0b1000, -3));
        assertEquals(0b1000, MathStuff.rotateBits(0b1000, -4));

        // Multi-bit pattern 1101
        assertEquals(0b1101, MathStuff.rotateBits(0b1101, 0));
        assertEquals(0b1110, MathStuff.rotateBits(0b1101, 1));
        assertEquals(0b0111, MathStuff.rotateBits(0b1101, 2));
        assertEquals(0b1011, MathStuff.rotateBits(0b1101, 3));
    }

    @Test
    void mazeCellAll16WallPatternsMatchUpstream() {
        Map<Integer, String> expectedLetter = Map.ofEntries(
                Map.entry(0, "aroom"),
                Map.entry(1, "broom"),
                Map.entry(2, "broom"),
                Map.entry(3, "croom"),
                Map.entry(4, "broom"),
                Map.entry(5, "droom"),
                Map.entry(6, "croom"),
                Map.entry(7, "eroom"),
                Map.entry(8, "broom"),
                Map.entry(9, "croom"),
                Map.entry(10, "droom"),
                Map.entry(11, "eroom"),
                Map.entry(12, "croom"),
                Map.entry(13, "eroom"),
                Map.entry(14, "eroom"),
                Map.entry(15, "aroom")
        );
        Map<Integer, BlockRotation> expectedRot = Map.ofEntries(
                Map.entry(0, BlockRotation.NONE),
                Map.entry(1, BlockRotation.COUNTERCLOCKWISE_90),
                Map.entry(2, BlockRotation.NONE),
                Map.entry(3, BlockRotation.COUNTERCLOCKWISE_90),
                Map.entry(4, BlockRotation.CLOCKWISE_90),
                Map.entry(5, BlockRotation.NONE),
                Map.entry(6, BlockRotation.NONE),
                Map.entry(7, BlockRotation.NONE),
                Map.entry(8, BlockRotation.CLOCKWISE_180),
                Map.entry(9, BlockRotation.CLOCKWISE_180),
                Map.entry(10, BlockRotation.CLOCKWISE_90),
                Map.entry(11, BlockRotation.COUNTERCLOCKWISE_90),
                Map.entry(12, BlockRotation.CLOCKWISE_90),
                Map.entry(13, BlockRotation.CLOCKWISE_180),
                Map.entry(14, BlockRotation.CLOCKWISE_90),
                Map.entry(15, BlockRotation.NONE)
        );

        for (int walls = 0; walls <= 15; walls++) {
            ResolvedRoom noDoors = MazeCell.resolveWalls("level0", walls, 1, 2, 3, 4, 5);
            String letter = expectedLetter.get(walls);
            int num = switch (letter) {
                case "aroom" -> 1;
                case "broom" -> 2;
                case "croom" -> 3;
                case "droom" -> 4;
                case "eroom" -> 5;
                default -> throw new AssertionError();
            };
            assertEquals("level0/" + letter + "_" + num, noDoors.templatePath(), "walls=" + walls);
            assertEquals(expectedRot.get(walls), noDoors.rotation(), "walls=" + walls);

            ResolvedRoom withDoors = MazeCell.resolveWallsWithDoors("level0", walls, 0, 1, 2, 3, 4, 5);
            assertEquals(noDoors.templatePath(), withDoors.templatePath(), "withDoors walls=" + walls);
            assertEquals(noDoors.rotation(), withDoors.rotation(), "withDoors rot walls=" + walls);
        }

        // Verify placement anchors for cellSize = 16 at (worldX=100, worldZ=200)
        MazeCell cell = new MazeCell(200, 100, 16, 0, 0);
        assertArrayEquals(new int[]{100, 20, 200}, cell.placementAnchor(BlockRotation.NONE));
        assertArrayEquals(new int[]{115, 20, 200}, cell.placementAnchor(BlockRotation.CLOCKWISE_90));
        assertArrayEquals(new int[]{100, 20, 215}, cell.placementAnchor(BlockRotation.COUNTERCLOCKWISE_90));
        assertArrayEquals(new int[]{115, 20, 215}, cell.placementAnchor(BlockRotation.CLOCKWISE_180));
    }

    @Test
    void mazeCellAll16AroomDoorPatternsAndAllHelpersMatchUpstream() {
        record Expect(String path, BlockRotation rot) {}
        Map<Integer, Expect> aroomExpected = Map.ofEntries(
                Map.entry(0, new Expect("level0/aroom_7", BlockRotation.NONE)),
                Map.entry(8, new Expect("level0/aroom_1door_7", BlockRotation.NONE)),
                Map.entry(4, new Expect("level0/aroom_1door_7", BlockRotation.COUNTERCLOCKWISE_90)),
                Map.entry(2, new Expect("level0/aroom_1door_7", BlockRotation.CLOCKWISE_180)),
                Map.entry(1, new Expect("level0/aroom_1door_7", BlockRotation.CLOCKWISE_90)),
                Map.entry(9, new Expect("level0/aroom_cornerdoor_7", BlockRotation.NONE)),
                Map.entry(3, new Expect("level0/aroom_cornerdoor_7", BlockRotation.CLOCKWISE_90)),
                Map.entry(6, new Expect("level0/aroom_cornerdoor_7", BlockRotation.CLOCKWISE_180)),
                Map.entry(12, new Expect("level0/aroom_cornerdoor_7", BlockRotation.COUNTERCLOCKWISE_90)),
                Map.entry(10, new Expect("level0/aroom_halldoor_7", BlockRotation.NONE)),
                Map.entry(5, new Expect("level0/aroom_halldoor_7", BlockRotation.CLOCKWISE_90)),
                Map.entry(13, new Expect("level0/aroom_3door_7", BlockRotation.NONE)),
                Map.entry(11, new Expect("level0/aroom_3door_7", BlockRotation.CLOCKWISE_90)),
                Map.entry(7, new Expect("level0/aroom_3door_7", BlockRotation.CLOCKWISE_180)),
                Map.entry(14, new Expect("level0/aroom_3door_7", BlockRotation.COUNTERCLOCKWISE_90)),
                Map.entry(15, new Expect("level0/aroom_4door_7", BlockRotation.NONE))
        );
        for (int doors = 0; doors <= 15; doors++) {
            ResolvedRoom res = MazeCell.resolveWallsWithDoors("level0", 0, doors, 7, 1, 1, 1, 1);
            Expect exp = aroomExpected.get(doors);
            assertEquals(exp.path, res.templatePath(), "aroom doors=" + doors);
            assertEquals(exp.rot, res.rotation(), "aroom rot doors=" + doors);
        }

        // threeWayDoor (all 16 door values)
        for (int doors = 0; doors <= 15; doors++) {
            String expected = switch (doors) {
                case 0 -> "level0/broom_3";
                case 1 -> "level0/broom_1door_east_3";
                case 4 -> "level0/broom_1door_west_3";
                case 8 -> "level0/broom_1door_north_3";
                case 9 -> "level0/broom_2door_1_3";
                case 12 -> "level0/broom_2door_2_3";
                case 5 -> "level0/broom_2door_3";
                default -> "level0/broom_3door_3";
            };
            assertEquals(expected, MazeCell.threeWayDoor("level0", doors, 3), "threeWayDoor=" + doors);
        }

        // cornerDoor (all 16 door values)
        for (int doors = 0; doors <= 15; doors++) {
            String expected = switch (doors) {
                case 0 -> "level0/croom_4";
                case 1 -> "level0/croom_1door_1_4";
                case 8 -> "level0/croom_1door_2_4";
                default -> "level0/croom_2door_4";
            };
            assertEquals(expected, MazeCell.cornerDoor("level0", doors, 4), "cornerDoor=" + doors);
        }

        // hallwayDoor (all 16 door values)
        for (int doors = 0; doors <= 15; doors++) {
            String expected = switch (doors) {
                case 0 -> "level0/droom_5";
                case 2 -> "level0/droom_1door_1_5";
                case 8 -> "level0/droom_1door_2_5";
                default -> "level0/droom_2door_5";
            };
            assertEquals(expected, MazeCell.hallwayDoor("level0", doors, 5), "hallwayDoor=" + doors);
        }

        // singleDoor (all 16 door values)
        for (int doors = 0; doors <= 15; doors++) {
            String expected = doors == 8 ? "level0/eroom_door_6" : "level0/eroom_6";
            assertEquals(expected, MazeCell.singleDoor("level0", doors, 6), "singleDoor=" + doors);
        }

        // Verify stateful door rotation matches upstream for walls=8 (rotateBits(doors, 2))
        MazeCell cell = new MazeCell(0, 0, 16, 0, 0);
        cell.setWalls(MazeCell.NORTH); // 8
        cell.addSouthDoor();           // 2 -> rotated by 2 becomes 8 (north)
        ResolvedRoom res = cell.resolveWallsWithDoors("level0", new RoomCount(1), RngSource.create(1L));
        assertEquals("level0/broom_1door_north_1", res.templatePath());
        assertEquals(BlockRotation.CLOCKWISE_180, res.rotation());
        assertEquals(MazeCell.NORTH, cell.getDoors());
    }

    @Test
    void macroCellCacheComputesExactlyOnceUnder25ConcurrentThreads() throws Exception {
        AtomicInteger computeCount = new AtomicInteger(0);
        MacroCellCache cache = new MacroCellCache(64, 10, key -> {
            computeCount.incrementAndGet();
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
            return VirtualStructureWorld.forMacroCell(key.levelId(), key.mx(), key.mz());
        });

        int threads = 25;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<VirtualStructureWorld>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return cache.get("level0", 0, 0);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            VirtualStructureWorld first = futures.get(0).get(10, TimeUnit.SECONDS);
            for (Future<VirtualStructureWorld> f : futures) {
                assertSame(first, f.get(10, TimeUnit.SECONDS));
            }
            assertEquals(1, computeCount.get(), "MacroCellCache must compute (level0, 0, 0) exactly once");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void virtualStructureWorldBoundsVoidAirStatePreservationAndRecords() {
        CarrierRegistry registry = CarrierRegistry.loadBundled();

        // Per-level Y-bounds and exact byte sizes
        VirtualStructureWorld l0 = VirtualStructureWorld.forMacroCell("level0", 0, 0);
        assertEquals(0, l0.minY());
        assertEquals(63, l0.maxY());
        assertEquals(80 * 64 * 80 * 2, l0.byteSize());

        VirtualStructureWorld l1 = VirtualStructureWorld.forMacroCell("level1", 0, 0);
        assertEquals(0, l1.minY());
        assertEquals(47, l1.maxY());
        assertEquals(80 * 48 * 80 * 2, l1.byteSize());

        VirtualStructureWorld pool = VirtualStructureWorld.forMacroCell("poolrooms", 0, 0);
        assertEquals(0, pool.minY());
        assertEquals(119, pool.maxY());
        assertEquals(80 * 120 * 80 * 2, pool.byteSize());

        // Find a DISPLAY_* carrier state ID for PropRecord testing
        int displayStateId = registry.blocks().values().stream()
                .filter(b -> b.carrierType().startsWith("DISPLAY_"))
                .flatMap(b -> b.states().stream())
                .findFirst()
                .orElseThrow()
                .stateId();
        String displayBlockId = registry.byStateId(displayStateId).upstreamBlockId();
        Map<String, String> displayProps = registry.byStateId(displayStateId).when();

        // Build synthetic structure template containing:
        // (0,0,0): structure_void (SKIP)
        // (1,0,0): air (OVERWRITE)
        // (2,0,0): drawing_marker[facing=north,type=arrows] (WORLDGEN_MARKER)
        // (3,0,0): lever[face=wall,facing=north,powered=false] (VANILLA_BLOCK)
        // (4,0,0): wooden_crate with LootTable NBT (CrateRecord)
        // (5,0,0): DISPLAY_* carrier (PropRecord)
        // (6,0,0): red_concrete placed outside bounds when anchor is near edge (CLIP)
        List<Tag> palette = List.of(
                paletteCompound("minecraft:structure_void", Map.of()),
                paletteCompound("minecraft:air", Map.of()),
                paletteCompound("spb-revamped:drawing_marker", Map.of("facing", "north", "type", "arrows")),
                paletteCompound("minecraft:lever", Map.of("face", "wall", "facing", "north", "powered", "false")),
                paletteCompound("spb-revamped:wooden_crate", Map.of()),
                paletteCompound(displayBlockId, displayProps),
                paletteCompound("minecraft:red_concrete", Map.of())
        );

        CompoundTag crateNbt = new CompoundTag(Map.of(
                "LootTable", new StringTag("spb-revamped:crate_loot_table")
        ));

        List<Tag> blocks = List.of(
                blockCompound(0, 0, 0, 0, null),
                blockCompound(1, 0, 0, 1, null),
                blockCompound(2, 0, 0, 2, null),
                blockCompound(3, 0, 0, 3, null),
                blockCompound(4, 0, 0, 4, crateNbt),
                blockCompound(5, 0, 0, 5, null),
                blockCompound(6, 0, 0, 6, null)
        );

        CompoundTag root = new CompoundTag(Map.of(
                "DataVersion", new IntTag(3465),
                "size", new ListTag((byte) 3, List.of(new IntTag(7), new IntTag(1), new IntTag(1))),
                "palette", new ListTag((byte) 10, palette),
                "blocks", new ListTag((byte) 10, blocks)
        ));

        StructureTemplate tpl = StructureTemplate.fromNbt("test/synthetic", root, registry);

        // Pre-fill (10,20,10) and (11,20,10) with blue_concrete and (11,20,10) with a stale prop
        l0.setVanillaBlock(10, 20, 10, "minecraft:blue_concrete", Map.of());
        l0.setVanillaBlock(11, 20, 10, "minecraft:blue_concrete", Map.of());
        l0.recordProp(new PropRecord(11, 20, 10, displayStateId));

        // Place with NONE at (10, 20, 10)
        l0.placeTemplate(tpl, 10, 20, 10, BlockRotation.NONE, registry);
        assertEquals("minecraft:blue_concrete", l0.getCanonicalState(10, 20, 10), "structure_void must skip");
        assertEquals("minecraft:air", l0.getCanonicalState(11, 20, 10), "air must overwrite");
        assertEquals("spb-revamped:drawing_marker[facing=north,type=arrows]", l0.getCanonicalState(12, 20, 10));
        assertEquals("minecraft:lever[face=wall,facing=north,powered=false]", l0.getCanonicalState(13, 20, 10));
        assertEquals(List.of(new CrateRecord(14, 20, 10, "spb-revamped:crate_loot_table", "north")), l0.crates());
        assertEquals(List.of(new PropRecord(15, 20, 10, displayStateId)), l0.props());
        assertEquals(List.of(new PropRecord(15, 20, 10, displayStateId)), l0.slicePropsForChunk(0, 0));
        assertTrue(l0.slicePropsForChunk(1, 0).isEmpty());

        // Place rotated CLOCKWISE_90 at (79, 20, 77) so local (2,0,0)->(79,20,79) stays in bounds
        // and local (3,0,0)..(6,0,0)->z=80..83 clip cleanly!
        l0.placeTemplate(tpl, 79, 20, 77, BlockRotation.CLOCKWISE_90, registry);
        assertEquals("spb-revamped:drawing_marker[facing=east,type=arrows]", l0.getCanonicalState(79, 20, 79));
        assertEquals("minecraft:air", l0.getCanonicalState(79, 20, 80), "OOB read must return air");
        assertEquals(StructureTemplate.SENTINEL_VANILLA_AIR, l0.getCarrierStateId(79, 64, 79));

        // OOB write safely clips
        assertDoesNotThrow(() -> l0.setVanillaBlock(-5, 100, 999, "minecraft:red_concrete", Map.of()));
    }

    @Test
    void perlinNoiseIsDeterministicVariesAndFinite() {
        PerlinNoise a = new PerlinNoise(RngSource.create(0xDEADBEEFL));
        PerlinNoise b = new PerlinNoise(RngSource.create(0xDEADBEEFL));
        PerlinNoise c = new PerlinNoise(RngSource.create(0x12345678L));

        assertEquals(a.originX, b.originX);
        assertEquals(a.originY, b.originY);
        assertEquals(a.originZ, b.originZ);
        assertTrue(a.originX >= 0.0 && a.originX < 256.0);

        Set<Double> distinct = new HashSet<>();
        boolean differsFromOtherSeed = false;
        for (int ix = -10; ix <= 10; ix++) {
            for (int iz = -10; iz <= 10; iz++) {
                double x = ix * 0.37;
                double z = iz * 0.41;
                double v1 = a.sample(x, 0.0, z);
                double v2 = b.sample(x, 0.0, z);
                double v3 = c.sample(x, 0.0, z);
                assertEquals(v1, v2, 0.0, "PerlinNoise must be deterministic for same seed");
                assertTrue(Double.isFinite(v1) && Math.abs(v1) <= 2.0, "Unexpected noise value: " + v1);
                distinct.add(v1);
                if (Double.compare(v1, v3) != 0) {
                    differsFromOtherSeed = true;
                }
            }
        }
        assertTrue(distinct.size() > 100, "PerlinNoise must vary across coordinates");
        assertTrue(differsFromOtherSeed, "PerlinNoise must differ across seeds");
    }

    private static CompoundTag paletteCompound(String name, Map<String, String> props) {
        Map<String, Tag> map = new LinkedHashMap<>();
        map.put("Name", new StringTag(name));
        if (!props.isEmpty()) {
            Map<String, Tag> propTags = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : props.entrySet()) {
                propTags.put(e.getKey(), new StringTag(e.getValue()));
            }
            map.put("Properties", new CompoundTag(propTags));
        }
        return new CompoundTag(map);
    }

    private static CompoundTag blockCompound(int x, int y, int z, int state, CompoundTag nbt) {
        Map<String, Tag> map = new LinkedHashMap<>();
        map.put("pos", new ListTag((byte) 3, List.of(new IntTag(x), new IntTag(y), new IntTag(z))));
        map.put("state", new IntTag(state));
        if (nbt != null) {
            map.put("nbt", nbt);
        }
        return new CompoundTag(map);
    }
}
