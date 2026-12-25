package com.theback.worldgen;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.StructureRepository;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.VirtualStructureWorld.BlockEntry;
import com.theback.worldgen.inffield.InfGrassChunkGenerator;
import com.theback.worldgen.level0.Level0Synthesizer;
import com.theback.worldgen.level1.Level1Synthesizer;
import com.theback.worldgen.level2.Level2Synthesizer;
import com.theback.worldgen.level324.Level324ChunkGenerator;
import com.theback.worldgen.poolrooms.PoolroomsSynthesizer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dual Parity Gate (PLAN.md Task 2.6):
 * <ul>
 *   <li><b>Gate A ({@code source-replay}):</b> Replays {@code tools/parity-refs/visit-order.json}
 *       into chunk-paged sparse replay worlds with exact {@code rngCallsBefore}/{@code rngCallsAfter}
 *       assertions, emits 120 canonical JSONs to {@code theback-plugin/build/parity-replay-actual/},
 *       and verifies 100% block-for-block equality against {@code tools/parity-refs/}.</li>
 *   <li><b>Gate B ({@code parallel-deterministic}):</b> Synthesizes all 120 target chunks in
 *       {@code parallel-deterministic} mode (seed {@code 0x5B2026L}), verifies forward/reversed/shuffled
 *       order-independence and upstream geometry invariants, emits 120 canonical JSONs to
 *       {@code theback-plugin/build/parity-actual/}, and verifies 100% match against
 *       {@code tools/parity-golden/} (or writes {@code tools/parity-golden/} when
 *       {@code -Dtheback.updateGolden=true}).</li>
 * </ul>
 */
class ParitySnapshotTest {
    private static final int EXPECTED_FIXTURES = 120;
    private static final long DEFAULT_SEED = 0x5B2026L;
    private static final int DEFAULT_EXIT_RADIUS = 300;
    private static final Gson GSON = new Gson();

    private static Path repoRoot;
    private static Path refsDir;
    private static Path goldenDir;
    private static Path replayActualDir;
    private static Path goldenActualDir;

    private static CarrierRegistry registry;
    private static StructureRepository templates;

    record FixtureSpec(String fileName, String level, int cx, int cz, int minY, int maxY) {}

    record VisitEntry(int order, int seq, String level, int cx, int cz, long rngCallsBefore, long rngCallsAfter) {}

    @BeforeAll
    static void setUp() {
        repoRoot = resolveRepoRoot();
        refsDir = repoRoot.resolve("tools/parity-refs");
        goldenDir = repoRoot.resolve("tools/parity-golden");
        replayActualDir = repoRoot.resolve("theback-plugin/build/parity-replay-actual");
        goldenActualDir = repoRoot.resolve("theback-plugin/build/parity-actual");

        registry = CarrierRegistry.loadBundled();
        templates = new StructureRepository(registry);
    }

    @Test
    void gateA_sourceReplayMatchesFabricReferences120Of120() throws IOException {
        Path visitOrderPath = refsDir.resolve("visit-order.json");
        assertTrue(Files.isRegularFile(visitOrderPath), "Missing " + visitOrderPath);

        JsonObject visitOrder;
        try (Reader reader = Files.newBufferedReader(visitOrderPath, StandardCharsets.UTF_8)) {
            visitOrder = JsonParser.parseReader(reader).getAsJsonObject();
        }

        long seed = parseHexOrDecLong(visitOrder.get("seed").getAsString());
        int exitSpawnRadius = visitOrder.get("exitSpawnRadius").getAsInt();
        long expectedTotalDraws = visitOrder.get("totalRngDraws").getAsLong();

        List<String> initDraws = new ArrayList<>();
        for (JsonElement el : visitOrder.getAsJsonArray("initDraws")) {
            initDraws.add(el.getAsString());
        }

        List<VisitEntry> visits = new ArrayList<>();
        for (JsonElement el : visitOrder.getAsJsonArray("visits")) {
            JsonObject obj = el.getAsJsonObject();
            visits.add(new VisitEntry(
                    obj.get("order").getAsInt(),
                    obj.get("seq").getAsInt(),
                    obj.get("level").getAsString(),
                    obj.get("cx").getAsInt(),
                    obj.get("cz").getAsInt(),
                    obj.get("rngCallsBefore").getAsLong(),
                    obj.get("rngCallsAfter").getAsLong()
            ));
        }
        visits.sort(Comparator.comparingInt(VisitEntry::seq));

        List<FixtureSpec> specs = loadFixtureSpecs();
        assertEquals(EXPECTED_FIXTURES, specs.size(), "Expected 120 parity reference fixtures");

        // Initialize persistent generator RNGs in EXACT initDraws order
        RngSource.ReplayStream stream = new RngSource.ReplayStream(seed);
        RngSource infGrassRng = null;
        RngSource level1Rng = null;
        PerlinNoise level1Noise = null;
        PerlinNoise level2Noise = null;
        RngSource level324Rng = null;
        RngSource poolroomsRng = null;
        PerlinNoise poolroomsNoise = null;

        for (String name : initDraws) {
            switch (name) {
                case "InfGrassChunkGenerator" -> infGrassRng = stream.nextRandom();
                case "Level1ChunkGenerator" -> {
                    level1Rng = stream.nextRandom();
                    level1Noise = new PerlinNoise(level1Rng);
                }
                case "Level2ChunkGenerator" -> level2Noise = new PerlinNoise(stream.nextRandom());
                case "Level324ChunkGenerator" -> level324Rng = stream.nextRandom();
                case "PoolroomsChunkGenerator" -> {
                    poolroomsRng = stream.nextRandom();
                    poolroomsNoise = new PerlinNoise(poolroomsRng);
                }
                default -> fail("Unexpected initDraws entry: " + name);
            }
        }
        assertEquals(5L, stream.drawCount(), "Expected exactly 5 init draws");
        assertNotNull(infGrassRng);
        assertNotNull(level1Rng);
        assertNotNull(level1Noise);
        assertNotNull(level2Noise);
        assertNotNull(level324Rng);
        assertNotNull(poolroomsRng);
        assertNotNull(poolroomsNoise);

        // Chunk-paged sparse replay worlds (never allocate huge dense short[] arrays)
        VirtualStructureWorld level0World = VirtualStructureWorld.createPagedSparse(0, 63);
        VirtualStructureWorld level1World = VirtualStructureWorld.createPagedSparse(0, 47);
        VirtualStructureWorld level2World = VirtualStructureWorld.createPagedSparse(19, 34);
        VirtualStructureWorld poolroomsWorld = VirtualStructureWorld.createPagedSparse(0, 119);
        VirtualStructureWorld infGrassWorld = VirtualStructureWorld.createPagedSparse(30, 135);
        VirtualStructureWorld level324World = VirtualStructureWorld.createPagedSparse(-2, 85);

        Level0Synthesizer l0Synth = new Level0Synthesizer(templates, registry, seed, exitSpawnRadius);
        Level1Synthesizer l1Synth = new Level1Synthesizer(templates, registry, seed, exitSpawnRadius, false, level1Noise);
        Level2Synthesizer l2Synth = new Level2Synthesizer(templates, registry, seed, level2Noise);
        PoolroomsSynthesizer poolSynth = new PoolroomsSynthesizer(templates, registry, seed, exitSpawnRadius, poolroomsNoise);
        InfGrassChunkGenerator infGen = new InfGrassChunkGenerator(templates, registry, seed, exitSpawnRadius);
        Level324ChunkGenerator l324Gen = new Level324ChunkGenerator(templates, registry, seed, false);

        Map<Long, RngSource> level0MarkerRngs = new HashMap<>();

        for (VisitEntry v : visits) {
            assertEquals(v.rngCallsBefore(), stream.drawCount(),
                    () -> "RNG draw drift BEFORE seq=" + v.seq() + " (" + v.level() + " " + v.cx() + "," + v.cz() + ")");

            switch (v.level()) {
                case "level0" -> l0Synth.generateChunkReplay(level0World, v.cx(), v.cz(), stream, level0MarkerRngs);
                case "level1" -> l1Synth.generateChunkReplay(level1World, v.cx(), v.cz(), level1Rng, level1Noise, stream);
                case "level2" -> l2Synth.generateChunkReplay(level2World, v.cx(), v.cz(), level2Noise, stream);
                case "poolrooms" -> poolSynth.generateChunkReplay(poolroomsWorld, v.cx(), v.cz(), poolroomsRng, poolroomsNoise, stream);
                case "inf_grass" -> infGen.generateChunkReplay(infGrassWorld, v.cx(), v.cz(), infGrassRng);
                case "level324" -> {
                    l324Gen.populateNoiseHeadless(level324World, v.cx(), v.cz());
                    l324Gen.generateChunkReplay(level324World, v.cx(), v.cz(), level324Rng);
                }
                default -> fail("Unknown level in visit-order.json: " + v.level());
            }

            assertEquals(v.rngCallsAfter(), stream.drawCount(),
                    () -> "RNG draw drift AFTER seq=" + v.seq() + " (" + v.level() + " " + v.cx() + "," + v.cz() + ")");
        }
        assertEquals(expectedTotalDraws, stream.drawCount(), "Total replay RNG draws mismatch");

        // Post-synthesis resolution on Level 0 target chunks (orthogonal neighbors are all populated)
        for (FixtureSpec spec : specs) {
            if ("level0".equals(spec.level())) {
                int minX = spec.cx() << 4;
                int minZ = spec.cz() << 4;
                l0Synth.resolvePostSynthesisReplayInBounds(
                        level0World,
                        minX, minX + 15,
                        spec.minY(), spec.maxY(),
                        minZ, minZ + 15,
                        level0MarkerRngs,
                        () -> {
                            throw new IllegalStateException(
                                    "Unexpected missing drawing_marker seed in chunk (" + spec.cx() + "," + spec.cz() + ")");
                        }
                );
            }
        }

        // Emit all 120 canonical JSONs and verify exact 1:1 match against tools/parity-refs/
        recreateDirectory(replayActualDir);
        List<String> failures = new ArrayList<>();
        for (FixtureSpec spec : specs) {
            VirtualStructureWorld world = switch (spec.level()) {
                case "level0" -> level0World;
                case "level1" -> level1World;
                case "level2" -> level2World;
                case "poolrooms" -> poolroomsWorld;
                case "inf_grass" -> infGrassWorld;
                case "level324" -> level324World;
                default -> throw new IllegalStateException("Unknown level: " + spec.level());
            };
            String actualJson = serializeChunk(world, spec);
            Files.writeString(replayActualDir.resolve(spec.fileName()), actualJson, StandardCharsets.UTF_8);

            try {
                assertChunkMatchesReference(spec, replayActualDir.resolve(spec.fileName()), refsDir.resolve(spec.fileName()), "Gate A");
            } catch (AssertionError err) {
                failures.add(err.getMessage());
            }
        }
        assertTrue(failures.isEmpty(),
                "Gate A had " + failures.size() + "/" + EXPECTED_FIXTURES + " mismatching fixtures; first 10:\n"
                        + String.join("\n", failures.subList(0, Math.min(10, failures.size()))));
    }

    @Test
    void gateB_parallelDeterministicMatchesGoldenAndInvariants() throws IOException {
        boolean updateGolden = Boolean.getBoolean("theback.updateGolden");
        List<FixtureSpec> specs = loadFixtureSpecs();
        assertEquals(EXPECTED_FIXTURES, specs.size(), "Expected 120 fixture specs");

        Level0Synthesizer l0Synth = new Level0Synthesizer(templates, registry, DEFAULT_SEED, DEFAULT_EXIT_RADIUS);
        Level1Synthesizer l1Synth = new Level1Synthesizer(templates, registry, DEFAULT_SEED, DEFAULT_EXIT_RADIUS, false);
        Level2Synthesizer l2Synth = new Level2Synthesizer(templates, registry, DEFAULT_SEED);
        PoolroomsSynthesizer poolSynth = new PoolroomsSynthesizer(templates, registry, DEFAULT_SEED, DEFAULT_EXIT_RADIUS);
        InfGrassChunkGenerator infGen = new InfGrassChunkGenerator(templates, registry, DEFAULT_SEED, DEFAULT_EXIT_RADIUS);
        Level324ChunkGenerator l324Gen = new Level324ChunkGenerator(templates, registry, DEFAULT_SEED, true);

        // 1. Synthesize in forward order
        Map<String, String> forward = synthesizeAll(specs, l0Synth, l1Synth, l2Synth, poolSynth, infGen, l324Gen);

        // 2. Reversed order-independence check
        List<FixtureSpec> reversedSpecs = new ArrayList<>(specs);
        Collections.reverse(reversedSpecs);
        Map<String, String> reversed = synthesizeAll(reversedSpecs, l0Synth, l1Synth, l2Synth, poolSynth, infGen, l324Gen);
        assertEquals(forward, reversed, "Parallel-deterministic output differed in reversed order");

        // 3. Shuffled order-independence check
        List<FixtureSpec> shuffledSpecs = new ArrayList<>(specs);
        Collections.shuffle(shuffledSpecs, new Random(0x5B2026L));
        Map<String, String> shuffled = synthesizeAll(shuffledSpecs, l0Synth, l1Synth, l2Synth, poolSynth, infGen, l324Gen);
        assertEquals(forward, shuffled, "Parallel-deterministic output differed in shuffled order");

        // 4. Upstream geometry invariants
        verifyGeometryInvariants(l0Synth, l1Synth, l2Synth, poolSynth, infGen, l324Gen);

        // 5. Write parity-actual (and golden when -Dtheback.updateGolden=true)
        recreateDirectory(goldenActualDir);
        if (updateGolden) {
            recreateDirectory(goldenDir);
        } else {
            assertTrue(Files.isDirectory(goldenDir),
                    "Missing tools/parity-golden/. Run once with -Dtheback.updateGolden=true after Gate A passes.");
        }

        for (FixtureSpec spec : specs) {
            String json = forward.get(spec.fileName());
            Path actualPath = goldenActualDir.resolve(spec.fileName());
            Files.writeString(actualPath, json, StandardCharsets.UTF_8);

            Path goldenPath = goldenDir.resolve(spec.fileName());
            if (updateGolden) {
                Files.writeString(goldenPath, json, StandardCharsets.UTF_8);
            } else {
                assertTrue(Files.isRegularFile(goldenPath), "Missing golden snapshot: " + goldenPath);
                assertChunkMatchesReference(spec, actualPath, goldenPath, "Gate B");
            }
        }
    }

    private void verifyGeometryInvariants(
            Level0Synthesizer l0Synth,
            Level1Synthesizer l1Synth,
            Level2Synthesizer l2Synth,
            PoolroomsSynthesizer poolSynth,
            InfGrassChunkGenerator infGen,
            Level324ChunkGenerator l324Gen
    ) {
        // Level 0: (0,25,0) == ghost_ceiling_tile, zero drawing_marker, roof coverage
        VirtualStructureWorld l0Spawn = l0Synth.synthesize(0, 0);
        assertEquals("spb-revamped:ghost_ceiling_tile", l0Spawn.getBlock(0, 25, 0).blockId());
        int roofTiles = 0;
        for (int y = l0Spawn.minY(); y <= l0Spawn.maxY(); y++) {
            for (int z = l0Spawn.minZ(); z <= l0Spawn.maxZ(); z++) {
                for (int x = l0Spawn.minX(); x <= l0Spawn.maxX(); x++) {
                    BlockEntry e = l0Spawn.getBlock(x, y, z);
                    assertNotEquals(StructureTemplate.DRAWING_MARKER_ID, e.blockId(),
                            "Unresolved drawing_marker at (" + x + "," + y + "," + z + ")");
                    if (y == 25 && !e.isAir()) {
                        roofTiles++;
                    }
                }
            }
        }
        assertTrue(roofTiles >= 1000, "Expected extensive Level 0 roof coverage at y=25, got " + roofTiles);

        // Level 1: (0,0) has stairwell_1
        VirtualStructureWorld l1Spawn = l1Synth.synthesize(0, 0);
        int l1NonAir = countNonAir(l1Spawn, 0, 0, 0, 15, 47, 15);
        assertTrue(l1NonAir > 200, "Expected Level 1 stairwell_1 in chunk (0,0), got " + l1NonAir);
        assertTrue(templates.find("level1/stairwell_1").isPresent());

        // Level 2: cx=-1 has non-empty west wall (lx=15 -> world x=-1)
        VirtualStructureWorld l2Strip0 = l2Synth.synthesizeStrip(0);
        int l2WestWall = countNonAir(l2Strip0, -1, 19, 0, -1, 34, 15);
        assertTrue(l2WestWall > 0, "Expected non-empty Level 2 west wall at x=-1 (lx=15 of cx=-1)");

        // Poolrooms: (0,0) has entrance + valid CCW_90 mega room placement
        VirtualStructureWorld poolSpawn = poolSynth.synthesize(0, 0);
        assertTrue(countNonAir(poolSpawn, 0, 0, 0, 15, 119, 15) > 200, "Expected Poolrooms entrance in (0,0)");
        VirtualStructureWorld poolCcw = PoolroomsSynthesizer.createMacroCellWorld(1, 0);
        poolSynth.generateMegaRooms(poolCcw, true, PoolroomsSynthesizer.macroOriginX(1) - 32,
                PoolroomsSynthesizer.macroOriginZ(0) - 32, RngSource.create(0x1234L));
        assertTrue(countNonAir(poolCcw, poolCcw.minX(), 18, poolCcw.minZ(), poolCcw.maxX(), 50, poolCcw.maxZ()) > 500,
                "Expected Poolrooms mega rooms (including CCW_90) placed");

        // InfGrass: y=30 is 100% spb-revamped:dirt
        VirtualStructureWorld inf0 = infGen.synthesizeChunk(0, 0);
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                assertEquals("spb-revamped:dirt", inf0.getBlock(lx, 30, lz).blockId(),
                        "InfGrass y=30 must be 100% dirt at (" + lx + ",30," + lz + ")");
            }
        }

        // Level 324: gas_station 8-chunk slice (cx in 0..3, cz in 0..1) + aligned road/pole
        VirtualStructureWorld gasBuf = l324Gen.gasStationBuffer();
        for (int cz = 0; cz <= 1; cz++) {
            for (int cx = 0; cx <= 3; cx++) {
                VirtualStructureWorld slice = l324Gen.synthesizeChunk(cx, cz);
                int minX = Math.max(cx << 4, Level324ChunkGenerator.GAS_STATION_X);
                int maxX = Math.min((cx << 4) + 15, Level324ChunkGenerator.GAS_STATION_MAX_X);
                int minZ = Math.max(cz << 4, Level324ChunkGenerator.GAS_STATION_Z);
                int maxZ = Math.min((cz << 4) + 15, Level324ChunkGenerator.GAS_STATION_MAX_Z);
                for (int y = Level324ChunkGenerator.GAS_STATION_Y; y <= Level324ChunkGenerator.GAS_STATION_MAX_Y; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        for (int x = minX; x <= maxX; x++) {
                            assertEquals(gasBuf.getCanonicalState(x, y, z), slice.getCanonicalState(x, y, z),
                                    "Gas station mismatch at (" + x + "," + y + "," + z + ")");
                        }
                    }
                }
            }
        }
        // Aligned road/pole at negative X
        VirtualStructureWorld negRoad = l324Gen.synthesizeChunk(-63, 0); // x in [-1008..-993]; -1000..-993 is road
        assertEquals("spb-revamped:road", negRoad.getBlock(-1000, 64, 0).blockId());
        assertEquals("spb-revamped:road", negRoad.getBlock(-993, 64, 0).blockId());
        VirtualStructureWorld negPole = l324Gen.synthesizeChunk(-62, 0); // x in [-992..-977]; -991 has floorMod(-991,1000)==9
        assertTrue(countNonAir(negPole, -991, 65, 0, -991, 75, 0) > 0,
                "Expected aligned utility pole at (-991, 65+, 0) with fix-road-alignment=true");
    }

    private Map<String, String> synthesizeAll(
            List<FixtureSpec> specs,
            Level0Synthesizer l0Synth,
            Level1Synthesizer l1Synth,
            Level2Synthesizer l2Synth,
            PoolroomsSynthesizer poolSynth,
            InfGrassChunkGenerator infGen,
            Level324ChunkGenerator l324Gen
    ) {
        Map<String, String> out = new TreeMap<>();
        for (FixtureSpec spec : specs) {
            VirtualStructureWorld world = switch (spec.level()) {
                case "level0" -> l0Synth.synthesize(Level0Synthesizer.chunkToMacro(spec.cx()), Level0Synthesizer.chunkToMacro(spec.cz()));
                case "level1" -> l1Synth.synthesize(Level1Synthesizer.chunkToMacro(spec.cx()), Level1Synthesizer.chunkToMacro(spec.cz()));
                case "level2" -> l2Synth.synthesizeStrip(spec.cz());
                case "poolrooms" -> poolSynth.synthesize(PoolroomsSynthesizer.chunkToMacro(spec.cx()), PoolroomsSynthesizer.chunkToMacro(spec.cz()));
                case "inf_grass" -> infGen.synthesizeChunk(spec.cx(), spec.cz());
                case "level324" -> l324Gen.synthesizeChunk(spec.cx(), spec.cz());
                default -> throw new IllegalStateException("Unknown level: " + spec.level());
            };
            out.put(spec.fileName(), serializeChunk(world, spec));
        }
        return out;
    }

    private static List<FixtureSpec> loadFixtureSpecs() throws IOException {
        List<FixtureSpec> specs = new ArrayList<>();
        try (var stream = Files.list(refsDir)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.endsWith(".json") && !"visit-order.json".equals(n);
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path p : files) {
                try (Reader reader = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                    JsonObject obj = JsonParser.parseReader(reader).getAsJsonObject();
                    specs.add(new FixtureSpec(
                            p.getFileName().toString(),
                            obj.get("level").getAsString(),
                            obj.get("cx").getAsInt(),
                            obj.get("cz").getAsInt(),
                            obj.get("minY").getAsInt(),
                            obj.get("maxY").getAsInt()
                    ));
                }
            }
        }
        return specs;
    }

    private static String serializeChunk(VirtualStructureWorld world, FixtureSpec spec) {
        int baseX = spec.cx() << 4;
        int baseZ = spec.cz() << 4;

        List<String> palette = new ArrayList<>();
        Map<String, Integer> paletteIdx = new LinkedHashMap<>();
        JsonArray blocks = new JsonArray();

        for (int y = spec.minY(); y <= spec.maxY(); y++) {
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = baseX + lx;
                    BlockEntry entry = world.getBlock(wx, y, wz);
                    if (entry.isAir() || entry.isSkipOnPlace()) {
                        continue;
                    }
                    String state = entry.toCanonicalString();
                    if ("minecraft:air".equals(state)) {
                        continue;
                    }
                    Integer idx = paletteIdx.get(state);
                    if (idx == null) {
                        idx = palette.size();
                        palette.add(state);
                        paletteIdx.put(state, idx);
                    }
                    JsonArray tuple = new JsonArray();
                    tuple.add(lx);
                    tuple.add(y);
                    tuple.add(lz);
                    tuple.add(idx);
                    blocks.add(tuple);
                }
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("level", spec.level());
        root.addProperty("cx", spec.cx());
        root.addProperty("cz", spec.cz());
        root.addProperty("minY", spec.minY());
        root.addProperty("maxY", spec.maxY());
        JsonArray palArr = new JsonArray();
        for (String s : palette) {
            palArr.add(s);
        }
        root.add("palette", palArr);
        root.add("blocks", blocks);
        return GSON.toJson(root);
    }

    private static void assertChunkMatchesReference(
            FixtureSpec spec,
            Path actualPath,
            Path expectedPath,
            String gateLabel
    ) throws IOException {
        Map<String, String> expected = readBlockMap(expectedPath);
        Map<String, String> actual = readBlockMap(actualPath);

        if (expected.equals(actual)) {
            return;
        }

        List<String> diffs = new ArrayList<>();
        for (Map.Entry<String, String> e : expected.entrySet()) {
            String act = actual.getOrDefault(e.getKey(), "minecraft:air");
            if (!e.getValue().equals(act)) {
                diffs.add(e.getKey());
            }
        }
        for (String k : actual.keySet()) {
            if (!expected.containsKey(k)) {
                diffs.add(k);
            }
        }
        diffs.sort((a, b) -> {
            String[] pa = a.split("\\|");
            String[] pb = b.split("\\|");
            int cy = Integer.compare(Integer.parseInt(pa[0]), Integer.parseInt(pb[0]));
            if (cy != 0) return cy;
            int cz = Integer.compare(Integer.parseInt(pa[1]), Integer.parseInt(pb[1]));
            if (cz != 0) return cz;
            return Integer.compare(Integer.parseInt(pa[2]), Integer.parseInt(pb[2]));
        });

        String first = diffs.get(0);
        String[] parts = first.split("\\|");
        int y = Integer.parseInt(parts[0]);
        int lz = Integer.parseInt(parts[1]);
        int lx = Integer.parseInt(parts[2]);
        int wx = (spec.cx() << 4) + lx;
        int wz = (spec.cz() << 4) + lz;
        String expState = expected.getOrDefault(first, "minecraft:air");
        String actState = actual.getOrDefault(first, "minecraft:air");
        fail("MISMATCH [" + gateLabel + "]: (level=" + spec.level()
                + ", cx=" + spec.cx() + ", cz=" + spec.cz()
                + ", x=" + wx + ", y=" + y + ", z=" + wz
                + ", expected=" + expState + ", actual=" + actState
                + ") [" + diffs.size() + " differing blocks in " + spec.fileName() + "]");
    }

    private static Map<String, String> readBlockMap(Path path) throws IOException {
        JsonObject obj;
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            obj = JsonParser.parseReader(reader).getAsJsonObject();
        }
        JsonArray palArr = obj.getAsJsonArray("palette");
        String[] pal = new String[palArr.size()];
        for (int i = 0; i < palArr.size(); i++) {
            pal[i] = palArr.get(i).getAsString();
        }
        JsonArray blocks = obj.getAsJsonArray("blocks");
        Map<String, String> map = new HashMap<>(blocks.size() * 2);
        for (JsonElement el : blocks) {
            JsonArray row = el.getAsJsonArray();
            int lx = row.get(0).getAsInt();
            int y = row.get(1).getAsInt();
            int lz = row.get(2).getAsInt();
            int idx = row.get(3).getAsInt();
            map.put(y + "|" + lz + "|" + lx, pal[idx]);
        }
        return map;
    }

    private static int countNonAir(VirtualStructureWorld w, int x0, int y0, int z0, int x1, int y1, int z1) {
        int count = 0;
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    if (!w.getBlock(x, y, z).isAir()) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static long parseHexOrDecLong(String raw) {
        String s = raw.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) {
            return Long.parseUnsignedLong(s.substring(2), 16);
        }
        return Long.parseLong(s);
    }

    private static void recreateDirectory(Path dir) throws IOException {
        if (Files.exists(dir)) {
            try (var walk = Files.walk(dir)) {
                List<Path> toDelete = walk.sorted(Comparator.reverseOrder()).toList();
                for (Path p : toDelete) {
                    Files.deleteIfExists(p);
                }
            }
        }
        Files.createDirectories(dir);
    }

    private static Path resolveRepoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(cwd.resolve("tools/parity-refs"))) {
            return cwd;
        }
        Path parent = cwd.getParent();
        if (parent != null && Files.isDirectory(parent.resolve("tools/parity-refs"))) {
            return parent;
        }
        throw new IllegalStateException("Could not locate repo root containing tools/parity-refs from " + cwd);
    }
}
