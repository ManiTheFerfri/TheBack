package com.theback.hardening;

import com.github.benmanes.caffeine.cache.Scheduler;
import com.github.benmanes.caffeine.cache.Ticker;
import com.theback.carrier.CarrierRegistry;
import com.theback.config.TheBackConfig;
import com.theback.flashlight.FlashlightDda;
import com.theback.flashlight.FlashlightManager;
import com.theback.flicker.FixtureIndex;
import com.theback.flicker.FixtureIndex.FixtureRecord;
import com.theback.flicker.FixtureType;
import com.theback.flicker.FlickerEngine;
import com.theback.flicker.FlickerEngine.FixtureWorldAdapter;
import com.theback.flicker.FlickerEngine.PlayerChunkRef;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import com.theback.light.LightLeaseRegistry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import com.theback.light.LightLeaseRegistry.BlockSnapshot;
import com.theback.light.LightLeaseRegistry.LightWorldAdapter;
import com.theback.nbt.StructureRepository;
import com.theback.shader.PlayerShaderState;
import com.theback.transitions.TransitionService;
import com.theback.transitions.TransitionService.TransitionEnvironment;
import com.theback.transitions.TransitionService.TransitionPlayerBridge;
import com.theback.worldgen.MacroCellCache;
import com.theback.worldgen.MacroCellKey;
import com.theback.worldgen.VirtualStructureWorld;
import com.theback.worldgen.level0.Level0Synthesizer;
import org.bukkit.Material;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 7 Task 7.2 multi-player load, concurrency, cache-bound, and party-transition stress suite.
 */
class MultiPlayerLoadTest {
    private static final Logger LOGGER = Logger.getLogger("MultiPlayerLoadTest");
    private static final String L0_KEY = BackroomsLevelId.LEVEL0.worldKey();
    private static final String L1_KEY = BackroomsLevelId.LEVEL1.worldKey();
    private static final long TEST_SEED = 0x5B2026_7200L;

    private static CarrierRegistry registry;
    private static StructureRepository templates;

    @BeforeAll
    static void setUp() {
        registry = CarrierRegistry.loadBundled();
        templates = new StructureRepository(registry);
    }

    private static TheBackConfig testConfig(boolean partyMode, boolean permanentLatch, int flickerRadius) {
        return new TheBackConfig(
                new TheBackConfig.WorldConfig(
                        300, "parallel-deterministic", 256, 10,
                        new TheBackConfig.Level324Config(true, false)
                ),
                new TheBackConfig.GameplayConfig(false),
                new TheBackConfig.ResourcePackConfig(false, false, "", "", "", "", "", "", "", "", "", ""),
                new TheBackConfig.TransitionsConfig(partyMode, false, false),
                new TheBackConfig.EventsConfig(1800, permanentLatch),
                new TheBackConfig.OverworldConfig(true),
                new TheBackConfig.MechanicsConfig(true, true, 80, flickerRadius),
                new TheBackConfig.EntitiesConfig(new TheBackConfig.SkinWalkerConfig(true, 2)),
                new TheBackConfig.DiagnosticsConfig(false)
        );
    }

    // -------------------------------------------------------------------------
    // 1. 20 concurrent moving flashlights x 100 ticks
    // -------------------------------------------------------------------------

    @Test
    void twentyConcurrentMovingFlashlightsStaySafeFastAndLeakZeroLeases() throws Exception {
        ConcurrentLightAdapter adapter = new ConcurrentLightAdapter();
        LightLeaseRegistry leaseRegistry = new LightLeaseRegistry(adapter);

        // Verify shared-block ref-counting keeps the block lit until the final owner releases.
        BlockKey sharedKey = new BlockKey(L0_KEY, 8, 20, 8);
        String refOwnerA = FlashlightManager.ownerKey(UUID.randomUUID());
        String refOwnerB = FlashlightManager.ownerKey(UUID.randomUUID());
        assertTrue(leaseRegistry.acquire(sharedKey, refOwnerA, FlashlightManager.LEVEL_NEAR));
        assertTrue(leaseRegistry.acquire(sharedKey, refOwnerB, FlashlightManager.LEVEL_IMPACT));
        assertEquals(2, leaseRegistry.countFlashlightOwnersAt(sharedKey));
        assertEquals(FlashlightManager.LEVEL_IMPACT, leaseRegistry.activeLevelAt(sharedKey).orElse(-1));

        leaseRegistry.release(sharedKey, refOwnerB);
        assertEquals(1, leaseRegistry.countFlashlightOwnersAt(sharedKey));
        assertEquals(FlashlightManager.LEVEL_NEAR, leaseRegistry.activeLevelAt(sharedKey).orElse(-1));
        assertEquals(FlashlightManager.LEVEL_NEAR, adapter.lightLevels.get(sharedKey));

        // Verify FlashlightManager self-impact masking semantics on solo vs shared beams.
        assertTrue(FlashlightManager.shouldMaskSelfImpact(1, FlashlightManager.LEVEL_IMPACT));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(2, FlashlightManager.LEVEL_IMPACT));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(1, FlashlightManager.LEVEL_NEAR));

        leaseRegistry.release(sharedKey, refOwnerA);
        assertEquals(0, leaseRegistry.activeLeaseCount());
        assertTrue(leaseRegistry.activeLevelAt(sharedKey).isEmpty());
        assertNull(adapter.lightLevels.get(sharedKey));

        // Verify FlashlightManager.selectImpactCell steps back past fixture-leased cells.
        FlashlightDda.BlockCoord air0 = new FlashlightDda.BlockCoord(1, 20, 1);
        FlashlightDda.BlockCoord air1 = new FlashlightDda.BlockCoord(2, 20, 1);
        FlashlightDda.RayResult fixtureStepRay = new FlashlightDda.RayResult(List.of(air0, air1), air0, air1, true);
        BlockKey fixtureKey = new BlockKey(L0_KEY, air1.x(), air1.y(), air1.z());
        assertTrue(leaseRegistry.acquire(fixtureKey, "fixture:test", 15));
        assertEquals(
                air0,
                FlashlightManager.selectImpactCell(
                        fixtureStepRay,
                        c -> leaseRegistry.hasFixtureLeaseAt(new BlockKey(L0_KEY, c.x(), c.y(), c.z()))
                )
        );
        leaseRegistry.release(fixtureKey, "fixture:test");
        assertEquals(0, leaseRegistry.activeLeaseCount());

        // Simulate 20 players sweeping overlapping corridors (walls at x = -2 and x = 18, z = -2 and z = 18).
        int playerCount = 20;
        int warmupTicks = 15;
        int measuredTicks = 100;

        String[] owners = new String[playerCount];
        BlockKey[] lastNear = new BlockKey[playerCount];
        BlockKey[] lastImpact = new BlockKey[playerCount];
        for (int i = 0; i < playerCount; i++) {
            owners[i] = FlashlightManager.ownerKey(UUID.randomUUID());
        }

        ExecutorService pool = Executors.newFixedThreadPool(playerCount);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            long totalNanos = 0L;
            for (int tick = 0; tick < warmupTicks + measuredTicks; tick++) {
                final int currentTick = tick;
                CountDownLatch done = new CountDownLatch(playerCount);
                long tickStart = System.nanoTime();

                for (int p = 0; p < playerCount; p++) {
                    final int playerIdx = p;
                    pool.execute(() -> {
                        try {
                            double eyeX = 2.5 + (playerIdx % 5) * 2.5;
                            double eyeY = 20.5;
                            double eyeZ = 2.5 + (playerIdx / 5) * 2.5;
                            double angle = (currentTick * 0.17) + (playerIdx * Math.PI / 10.0);
                            double dirX = Math.cos(angle);
                            double dirZ = Math.sin(angle);
                            double dirY = Math.sin(currentTick * 0.09 + playerIdx) * 0.15;

                            FlashlightDda.RayResult ray = FlashlightDda.trace(
                                    eyeX, eyeY, eyeZ,
                                    dirX, dirY, dirZ,
                                    FlashlightDda.DEFAULT_MAX_DISTANCE,
                                    coord -> coord.x() <= -2 || coord.x() >= 18 || coord.z() <= -2 || coord.z() >= 18
                                            || coord.y() <= 17 || coord.y() >= 25,
                                    coord -> true
                            );

                            BlockKey newNear = ray.nearPos() == null
                                    ? null
                                    : new BlockKey(L0_KEY, ray.nearPos().x(), ray.nearPos().y(), ray.nearPos().z());
                            FlashlightDda.BlockCoord impactCoord = FlashlightManager.selectImpactCell(
                                    ray,
                                    c -> leaseRegistry.hasFixtureLeaseAt(new BlockKey(L0_KEY, c.x(), c.y(), c.z()))
                            );
                            BlockKey newImpact = impactCoord == null
                                    ? null
                                    : new BlockKey(L0_KEY, impactCoord.x(), impactCoord.y(), impactCoord.z());

                            String owner = owners[playerIdx];
                            BlockKey prevNear = lastNear[playerIdx];
                            BlockKey prevImpact = lastImpact[playerIdx];

                            if (prevNear != null && !prevNear.equals(newNear) && !prevNear.equals(newImpact)) {
                                leaseRegistry.release(prevNear, owner);
                            }
                            if (prevImpact != null && !prevImpact.equals(newNear) && !prevImpact.equals(newImpact)) {
                                leaseRegistry.release(prevImpact, owner);
                            }
                            if (newNear != null) {
                                leaseRegistry.acquire(newNear, owner, FlashlightManager.LEVEL_NEAR);
                            }
                            if (newImpact != null && !newImpact.equals(newNear)) {
                                leaseRegistry.acquire(newImpact, owner, FlashlightManager.LEVEL_IMPACT);
                            }

                            lastNear[playerIdx] = newNear;
                            lastImpact[playerIdx] = newImpact;
                        } catch (Throwable t) {
                            failure.compareAndSet(null, t);
                        } finally {
                            done.countDown();
                        }
                    });
                }

                done.await();
                long tickElapsed = System.nanoTime() - tickStart;
                if (failure.get() != null) {
                    fail("Concurrent flashlight sweep failed on tick " + tick, failure.get());
                }
                if (tick >= warmupTicks) {
                    totalNanos += tickElapsed;
                }
            }

            // Disconnect / toggle OFF all 20 players using releaseAll(owner), matching FlashlightManager.releasePlayerLights.
            for (int p = 0; p < playerCount; p++) {
                leaseRegistry.releaseAll(owners[p]);
            }

            assertEquals(0, leaseRegistry.activeLeaseCount(), "Zero light leases may leak after disconnect");
            assertTrue(adapter.lightLevels.isEmpty(), "All minecraft:light blocks must be restored");

            double avgTickMs = (totalNanos / (double) measuredTicks) / 1_000_000.0;
            assertTrue(avgTickMs < 2.0,
                    "20-flashlight avg tick took " + String.format("%.3f", avgTickMs) + " ms (limit < 2.0 ms)");
        } finally {
            pool.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // 2. Overlapping L0 + L1 blackouts & flickers (4,000 total fixtures)
    // -------------------------------------------------------------------------

    @Test
    void overlappingLevel0AndLevel1BlackoutsAndFlickersStayUnderFiveMilliseconds() {
        int fluoOnId = registry.resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "true", "blackout", "false"));
        int thinOnId = registry.resolveStateId("spb-revamped:thin_fluorescent_light",
                Map.of("face", "ceiling", "facing", "north", "on", "true", "blackout", "false"));

        // Warm up JIT on an isolated instance so measured transition ticks reflect steady state.
        LightLeaseRegistry warmupLeases = new LightLeaseRegistry(new FastSingleThreadLightAdapter());
        FakeFixtureWorldAdapter warmupAdapter = new FakeFixtureWorldAdapter(
                List.of(new PlayerChunkRef(L0_KEY, 0, 0), new PlayerChunkRef(L1_KEY, 0, 0))
        );
        FixtureIndex warmupIndex = new FixtureIndex(registry, new Random(100L));
        populateFixtures(warmupIndex, L0_KEY, fluoOnId, thinOnId, 2000);
        populateFixtures(warmupIndex, L1_KEY, fluoOnId, thinOnId, 2000);
        FlickerEngine warmupEngine = new FlickerEngine(
                warmupIndex, warmupLeases, warmupAdapter, testConfig(false, false, 6), new Random(100L)
        );
        warmupEngine.tick();
        warmupEngine.setLightState(BackroomsLevelId.LEVEL0, LightState.FLICKER);
        warmupEngine.setLightState(BackroomsLevelId.LEVEL1, LightState.BLACKOUT);
        for (int i = 0; i < 10; i++) {
            warmupEngine.tick();
        }
        warmupEngine.setLightState(BackroomsLevelId.LEVEL0, LightState.BLACKOUT);
        warmupEngine.setLightState(BackroomsLevelId.LEVEL1, LightState.FLICKER);
        for (int i = 0; i < 10; i++) {
            warmupEngine.tick();
        }

        // Measured run with 2,000 fixtures in L0 + 2,000 fixtures in L1 = 4,000 active fixtures.
        LightLeaseRegistry leaseRegistry = new LightLeaseRegistry(new FastSingleThreadLightAdapter());
        FakeFixtureWorldAdapter worldAdapter = new FakeFixtureWorldAdapter(
                List.of(new PlayerChunkRef(L0_KEY, 0, 0), new PlayerChunkRef(L1_KEY, 0, 0))
        );
        FixtureIndex index = new FixtureIndex(registry, new Random(2026L));
        List<FixtureRecord> allL0 = populateFixtures(index, L0_KEY, fluoOnId, thinOnId, 2000);
        List<FixtureRecord> allL1 = populateFixtures(index, L1_KEY, fluoOnId, thinOnId, 2000);
        assertEquals(2000, allL0.size());
        assertEquals(2000, allL1.size());

        FlickerEngine engine = new FlickerEngine(
                index, leaseRegistry, worldAdapter, testConfig(false, true, 6), new Random(2026L)
        );
        engine.tick(); // hydrate all 4,000 fixtures in ON state

        for (FixtureRecord rec : allL0) {
            assertTrue(rec.on && !rec.blackout, "Every L0 fixture must be lit after initial ON tick");
            if (!rec.copy) {
                assertEquals(1, rec.ticks, "Every L0 leader fixture must be covered by PlayerChunkRef and ticked");
            }
        }
        for (FixtureRecord rec : allL1) {
            assertTrue(rec.on && !rec.blackout, "Every L1 fixture must be lit after initial ON tick");
            if (!rec.copy) {
                assertEquals(1, rec.ticks, "Every L1 leader fixture must be covered by PlayerChunkRef and ticked");
            }
        }

        // Simultaneous L0 FLICKER + L1 BLACKOUT transition tick
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.FLICKER);
        engine.setLightState(BackroomsLevelId.LEVEL1, LightState.BLACKOUT);
        long start1 = System.nanoTime();
        engine.tick();
        double elapsed1Ms = (System.nanoTime() - start1) / 1_000_000.0;
        assertTrue(elapsed1Ms < 5.0,
                "Overlapping L0 FLICKER + L1 BLACKOUT tick took " + String.format("%.3f", elapsed1Ms) + " ms (limit < 5.0 ms)");
        for (FixtureRecord rec : allL1) {
            assertTrue(rec.blackout && !rec.on, "Every L1 fixture must be blacked out after tick 1");
        }

        // Simultaneous L0 BLACKOUT + L1 FLICKER transition tick
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.BLACKOUT);
        engine.setLightState(BackroomsLevelId.LEVEL1, LightState.FLICKER);
        long start2 = System.nanoTime();
        engine.tick();
        double elapsed2Ms = (System.nanoTime() - start2) / 1_000_000.0;
        assertTrue(elapsed2Ms < 5.0,
                "Overlapping L0 BLACKOUT + L1 FLICKER tick took " + String.format("%.3f", elapsed2Ms) + " ms (limit < 5.0 ms)");
        for (FixtureRecord rec : allL0) {
            assertTrue(rec.blackout && !rec.on, "Every L0 fixture must be blacked out after tick 2");
        }

        // Simultaneous full BLACKOUT releases every lease across all 4,000 fixtures
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.BLACKOUT);
        engine.setLightState(BackroomsLevelId.LEVEL1, LightState.BLACKOUT);
        long start3 = System.nanoTime();
        engine.tick();
        double elapsed3Ms = (System.nanoTime() - start3) / 1_000_000.0;
        assertTrue(elapsed3Ms < 5.0,
                "Overlapping L0+L1 BLACKOUT tick took " + String.format("%.3f", elapsed3Ms) + " ms (limit < 5.0 ms)");
        assertEquals(0, leaseRegistry.activeLeaseCount(), "All 4,000 fixtures must release leases on BLACKOUT");
        for (FixtureRecord rec : allL0) {
            assertTrue(rec.blackout && !rec.on, "Every L0 fixture must be blacked out after full BLACKOUT tick");
        }
        for (FixtureRecord rec : allL1) {
            assertTrue(rec.blackout && !rec.on, "Every L1 fixture must be blacked out after full BLACKOUT tick");
        }
    }

    private static List<FixtureRecord> populateFixtures(
            FixtureIndex index,
            String worldKey,
            int fluoOnId,
            int thinOnId,
            int targetCount
    ) {
        List<FixtureRecord> out = new ArrayList<>(targetCount);
        int count = 0;
        for (int cx = -5; cx <= 4 && count < targetCount; cx++) {
            for (int cz = -5; cz <= 4 && count < targetCount; cz++) {
                int baseX = cx << 4;
                int baseZ = cz << 4;
                for (int i = 0; i < 20 && count < targetCount; i++) {
                    int x = baseX + ((i * 2) & 15);
                    int z = baseZ + ((i / 8) * 3);
                    FixtureType type = (count % 4 == 0) ? FixtureType.THIN_FLUORESCENT : FixtureType.FLUORESCENT;
                    int stateId = (type == FixtureType.THIN_FLUORESCENT) ? thinOnId : fluoOnId;
                    out.add(index.registerFixture(worldKey, x, 24, z, type, stateId));
                    count++;
                }
            }
        }
        index.recomputeCopyChains(worldKey);
        return out;
    }

    // -------------------------------------------------------------------------
    // 3. Rapid 1,000-chunk exploration bound (40 macro cells, maxSize=32, 8 threads)
    // -------------------------------------------------------------------------

    @Test
    void rapidOneThousandChunkExplorationStaysBoundedAndDeterministic() throws Exception {
        Level0Synthesizer synthesizer = new Level0Synthesizer(templates, registry, TEST_SEED);
        int maxCacheSize = 32;
        int macroXCount = 8;
        int macroZCount = 5; // 8 * 5 = 40 macro cells * 25 chunks = 1,000 distinct chunks

        ConcurrentHashMap<String, Short> statePalette = new ConcurrentHashMap<>();
        AtomicInteger nextPaletteId = new AtomicInteger(0);
        ConcurrentHashMap<MacroCellKey, short[]> firstLoadSnapshots = new ConcurrentHashMap<>();

        MacroCellCache cache = new MacroCellCache(
                maxCacheSize,
                10,
                key -> {
                    VirtualStructureWorld world = synthesizer.synthesize(key.mx(), key.mz());
                    firstLoadSnapshots.computeIfAbsent(key, k -> snapshotBlocks(world, statePalette, nextPaletteId));
                    return world;
                }
        );

        List<int[]> chunks = new ArrayList<>(1000);
        for (int mx = 0; mx < macroXCount; mx++) {
            for (int mz = 0; mz < macroZCount; mz++) {
                for (int ox = -2; ox <= 2; ox++) {
                    for (int oz = -2; oz <= 2; oz++) {
                        int cx = mx * Level0Synthesizer.FINAL_MAZE_SIZE + ox;
                        int cz = mz * Level0Synthesizer.FINAL_MAZE_SIZE + oz;
                        chunks.add(new int[]{cx, cz});
                    }
                }
            }
        }
        assertEquals(1000, chunks.size());

        ExecutorService pool = Executors.newFixedThreadPool(8);
        Set<Long> visitedChunks = ConcurrentHashMap.newKeySet();
        try {
            List<Future<?>> futures = new ArrayList<>(chunks.size());
            for (int[] c : chunks) {
                final int cx = c[0];
                final int cz = c[1];
                futures.add(pool.submit(() -> {
                    int mx = Level0Synthesizer.chunkToMacro(cx);
                    int mz = Level0Synthesizer.chunkToMacro(cz);
                    VirtualStructureWorld macro = cache.get(Level0Synthesizer.LEVEL_ID, mx, mz);
                    // Confirm sampled chunk slice corner coordinates stay within macro-cell bounds.
                    int wx = cx << 4;
                    int wz = cz << 4;
                    assertTrue(macro.isInBounds(wx, 24, wz));
                    assertTrue(macro.isInBounds(wx + 15, 25, wz + 15));
                    visitedChunks.add(FixtureIndex.packChunkKey(cx, cz));
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1000, visitedChunks.size(), "All 1,000 distinct chunks must be visited");
        assertEquals(40, firstLoadSnapshots.size(), "Expected exactly 40 distinct macro cells");

        cache.cleanUp();
        assertTrue(cache.estimatedSize() <= maxCacheSize,
                "Cache size " + cache.estimatedSize() + " exceeded maximumSize " + maxCacheSize);

        // Identify naturally evicted macro cells and prove reload produces 100% identical block arrays.
        List<MacroCellKey> evictedKeys = new ArrayList<>();
        for (MacroCellKey key : firstLoadSnapshots.keySet()) {
            if (cache.getIfPresent(key) == null) {
                evictedKeys.add(key);
            }
        }
        assertTrue(evictedKeys.size() >= (40 - maxCacheSize),
                "Expected at least 8 evicted macro cells, got " + evictedKeys.size());

        for (MacroCellKey evicted : evictedKeys) {
            short[] before = firstLoadSnapshots.get(evicted);
            VirtualStructureWorld reloaded = cache.get(evicted);
            short[] after = snapshotBlocks(reloaded, statePalette, nextPaletteId);
            assertArrayEquals(before, after,
                    "Evicted macro cell " + evicted + " must regenerate 100% identical block arrays");
        }

        cache.cleanUp();
        assertTrue(cache.estimatedSize() <= maxCacheSize,
                "Cache size after reload " + cache.estimatedSize() + " exceeded maximumSize " + maxCacheSize);
    }

    @Test
    void macroCellCacheSchedulesProactiveIdleEvictionWithoutManualCleanUp() {
        assertSame(Scheduler.systemScheduler(), MacroCellCache.defaultScheduler(),
                "Default MacroCellCache constructor must use Scheduler.systemScheduler()");

        AtomicLong clockNanos = new AtomicLong(0L);
        Ticker fakeTicker = clockNanos::get;
        java.util.Queue<Runnable> scheduledTasks = new java.util.concurrent.ConcurrentLinkedQueue<>();
        CountDownLatch scheduledLatch = new CountDownLatch(1);
        Scheduler fakeScheduler = (executor, command, delay, unit) -> {
            scheduledTasks.add(command);
            scheduledLatch.countDown();
            return CompletableFuture.completedFuture(null);
        };

        Level0Synthesizer synthesizer = new Level0Synthesizer(templates, registry, TEST_SEED);
        MacroCellCache cache = new MacroCellCache(
                16,
                10,
                key -> synthesizer.synthesize(key.mx(), key.mz()),
                fakeTicker,
                fakeScheduler
        );

        MacroCellKey key = new MacroCellKey(Level0Synthesizer.LEVEL_ID, 0, 0);
        assertNotNull(cache.get(key));
        assertNotNull(cache.getIfPresent(key));

        // Wait for Caffeine's async buffer drain to register the expiration task on fakeScheduler.
        try {
            assertTrue(scheduledLatch.await(5, TimeUnit.SECONDS),
                    "MacroCellCache must schedule proactive eviction on idle expiry (not rely on disabledScheduler)");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("Interrupted waiting for Caffeine scheduler");
        }

        // Advance past expireAfterAccess (10 min) and fire Caffeine's scheduled maintenance task
        // WITHOUT calling cache.get(...) or cache.cleanUp() directly.
        clockNanos.addAndGet(TimeUnit.MINUTES.toNanos(11));
        Runnable task;
        while ((task = scheduledTasks.poll()) != null) {
            task.run();
        }

        assertNull(cache.getIfPresent(key),
                "Expired macro cell must be evicted by scheduled idle maintenance");
        assertEquals(0L, cache.estimatedSize());
    }

    private static short[] snapshotBlocks(
            VirtualStructureWorld world,
            ConcurrentHashMap<String, Short> palette,
            AtomicInteger nextId
    ) {
        int minX = world.minX();
        int maxX = world.maxX();
        int minY = world.minY();
        int maxY = world.maxY();
        int minZ = world.minZ();
        int maxZ = world.maxZ();
        int w = maxX - minX + 1;
        int h = maxY - minY + 1;
        int d = maxZ - minZ + 1;
        short[] out = new short[w * h * d];
        int idx = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    String key = world.getBlock(x, y, z).toCanonicalString();
                    Short id = palette.computeIfAbsent(key, k -> {
                        int assigned = nextId.getAndIncrement();
                        if (assigned > Short.MAX_VALUE) {
                            throw new IllegalStateException("Palette overflow: " + assigned);
                        }
                        return (short) assigned;
                    });
                    out[idx++] = id;
                }
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // 4. Party-mode 10-player simultaneous L0 -> L1 transition
    // -------------------------------------------------------------------------

    @Test
    void partyModeTenPlayerSimultaneousTransitionClaimsExactlyOnce() {
        List<FakeTransitionPlayer> players = new ArrayList<>(10);
        // 5 players inside the same stairwell chunk (1, 2) and 5 players in distinct far chunks.
        for (int i = 0; i < 10; i++) {
            double x;
            double z;
            if (i < 5) {
                x = 16.5 + i;
                z = 32.5 + i;
            } else {
                x = 100.5 + i * 32.0;
                z = 200.5 + i * 32.0;
            }
            players.add(new FakeTransitionPlayer(BackroomsLevelId.LEVEL0, x, 10.0, z));
        }

        TheBackConfig cfg = testConfig(true, true, 6);
        TransitionEnvironment env = new TransitionEnvironment() {
            @Override
            public Collection<? extends TransitionPlayerBridge> onlinePlayers() {
                return players;
            }

            @Override
            public List<? extends TransitionPlayerBridge> playersInLevel(BackroomsLevelId level) {
                List<TransitionPlayerBridge> matching = new ArrayList<>();
                for (FakeTransitionPlayer p : players) {
                    if (p.level == level) {
                        matching.add(p);
                    }
                }
                return matching;
            }

            @Override
            public boolean isStuckInTheBackrooms() {
                return false;
            }

            @Override
            public TheBackConfig config() {
                return cfg;
            }
        };

        TransitionService service = new TransitionService(LOGGER, env, null);

        // Tick 1: all 10 trigger simultaneously -> each must be claimed exactly once.
        service.tickAll();
        for (FakeTransitionPlayer p : players) {
            assertTrue(service.isTransitioning(p.uniqueId()), "Player " + p.id + " must be transitioning on tick 1");
            assertEquals(0, p.teleportCount, "No player should teleport prematurely");
        }

        // Advance remaining 30 ticks (total 31 ticks = 0..30).
        for (int t = 1; t <= 30; t++) {
            service.tickAll();
        }

        BackroomsLevelId.SpawnPos defaultL1 = BackroomsLevelId.LEVEL1.spawnPos();
        for (int i = 0; i < players.size(); i++) {
            FakeTransitionPlayer p = players.get(i);
            assertFalse(service.isTransitioning(p.uniqueId()), "Player " + i + " must not remain transitioning");
            assertEquals(1, p.teleportCount, "Player " + i + " must teleport exactly once (zero duplicates)");
            assertEquals(BackroomsLevelId.LEVEL1, p.level, "Player " + i + " must land in Level 1 (zero stranded)");
            if (i < 5) {
                assertEquals((16.5 + i) - 16.0, p.teleportedX, 1e-6);
                assertEquals(25.0, p.teleportedY, 1e-6);
                assertEquals((32.5 + i) - 32.0, p.teleportedZ, 1e-6);
            } else {
                assertEquals(defaultL1.x(), p.teleportedX, 1e-6);
                assertEquals(defaultL1.y(), p.teleportedY, 1e-6);
                assertEquals(defaultL1.z(), p.teleportedZ, 1e-6);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Test Adapters
    // -------------------------------------------------------------------------

    private static final class ConcurrentLightAdapter implements LightWorldAdapter {
        final ConcurrentHashMap<BlockKey, Integer> lightLevels = new ConcurrentHashMap<>();

        @Override
        public BlockSnapshot readBlock(BlockKey key) {
            return BlockSnapshot.air();
        }

        @Override
        public void setLightBlock(BlockKey key, int level, boolean waterlogged) {
            lightLevels.put(key, level);
        }

        @Override
        public void restoreBlock(BlockKey key, BlockSnapshot original) {
            lightLevels.remove(key);
        }
    }

    private static final class FastSingleThreadLightAdapter implements LightWorldAdapter {
        final Map<BlockKey, Integer> lightLevels = new HashMap<>();

        @Override
        public BlockSnapshot readBlock(BlockKey key) {
            return BlockSnapshot.air();
        }

        @Override
        public void setLightBlock(BlockKey key, int level, boolean waterlogged) {
            lightLevels.put(key, level);
        }

        @Override
        public void restoreBlock(BlockKey key, BlockSnapshot original) {
            lightLevels.remove(key);
        }
    }

    private static final class FakeFixtureWorldAdapter implements FixtureWorldAdapter {
        private final List<PlayerChunkRef> players;
        final Map<String, LightState> syncedLightStates = new HashMap<>();

        FakeFixtureWorldAdapter(List<PlayerChunkRef> players) {
            this.players = players;
        }

        @Override
        public void setBlockCarrierState(String worldKey, int x, int y, int z, int stateId) {
        }

        @Override
        public void setDisplayModelState(String worldKey, int x, int y, int z, int stateId) {
        }

        @Override
        public void emitLightBlink(String worldKey, int x, int y, int z, double maxDistance, float volume, float pitch) {
        }

        @Override
        public boolean isAdjacentRedstonePowered(String worldKey, int x, int y, int z) {
            return false;
        }

        @Override
        public List<PlayerChunkRef> getOnlinePlayers() {
            return players;
        }

        @Override
        public void syncWorldLightState(String worldKey, LightState state) {
            syncedLightStates.put(worldKey, state);
        }
    }

    private static final class FakeTransitionPlayer implements TransitionPlayerBridge {
        final UUID id = UUID.randomUUID();
        BackroomsLevelId level;
        double x;
        double y;
        double z;
        float yaw;
        float pitch;
        int teleportCount;
        double teleportedX;
        double teleportedY;
        double teleportedZ;
        final PlayerShaderState shader = new PlayerShaderState();

        FakeTransitionPlayer(BackroomsLevelId level, double x, double y, double z) {
            this.level = level;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public UUID uniqueId() {
            return id;
        }

        @Override
        public boolean isOnline() {
            return true;
        }

        @Override
        public BackroomsLevelId level() {
            return level;
        }

        @Override
        public double x() {
            return x;
        }

        @Override
        public double y() {
            return y;
        }

        @Override
        public double z() {
            return z;
        }

        @Override
        public float yaw() {
            return yaw;
        }

        @Override
        public float pitch() {
            return pitch;
        }

        @Override
        public boolean onGround() {
            return true;
        }

        @Override
        public int skyLight() {
            return 0;
        }

        @Override
        public int blockLight() {
            return 0;
        }

        @Override
        public Material blockTypeBelow(int depth) {
            return Material.AIR;
        }

        @Override
        public String supportingBlockCarrierId() {
            return null;
        }

        @Override
        public void teleport(BackroomsLevelId targetLevel, double x, double y, double z, float yaw, float pitch, boolean resetFallDistance) {
            this.teleportCount++;
            this.level = targetLevel;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
            this.teleportedX = x;
            this.teleportedY = y;
            this.teleportedZ = z;
        }

        @Override
        public void teleportInPlace(double x, double y, double z, float yaw, float pitch) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
        }

        @Override
        public void setYaw(float yaw) {
            this.yaw = yaw;
        }

        @Override
        public void setNoClip(boolean noClip) {
        }

        @Override
        public void showLightsOut(int stayTicks) {
        }

        @Override
        public void showBlackScreen(int stayTicks) {
        }

        @Override
        public void clearOverlay() {
        }

        @Override
        public void updateShader(Consumer<PlayerShaderState> mutator) {
            mutator.accept(shader);
        }

        @Override
        public boolean escapeToOverworld(boolean stuckInTheBackrooms) {
            return false;
        }
    }
}
