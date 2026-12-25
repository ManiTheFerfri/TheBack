package com.theback.flicker;

import com.theback.carrier.CarrierRegistry;
import com.theback.config.TheBackConfig;
import com.theback.flicker.FixtureIndex.FixtureRecord;
import com.theback.flicker.FlickerEngine.FixtureWorldAdapter;
import com.theback.flicker.FlickerEngine.PlayerChunkRef;
import com.theback.level.BackroomsLevelId;
import com.theback.light.LightLeaseRegistry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import com.theback.light.LightLeaseRegistry.BlockSnapshot;
import com.theback.light.LightLeaseRegistry.LightWorldAdapter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FlickerEngineTest {
    private static final String L0_KEY = BackroomsLevelId.LEVEL0.worldKey();
    private static CarrierRegistry registry;

    @BeforeAll
    static void loadRegistry() {
        registry = CarrierRegistry.loadBundled();
    }

    private static TheBackConfig configWith(boolean permanentBlackoutLatch, int activeRadiusChunks) {
        return new TheBackConfig(
                new TheBackConfig.WorldConfig(
                        300, "parallel-deterministic", 256, 10,
                        new TheBackConfig.Level324Config(true, false)
                ),
                new TheBackConfig.GameplayConfig(false),
                new TheBackConfig.ResourcePackConfig(true, true, "", "", "", "", "", "", "", "", "", ""),
                new TheBackConfig.TransitionsConfig(false, false, false),
                new TheBackConfig.EventsConfig(1800, permanentBlackoutLatch),
                new TheBackConfig.OverworldConfig(true),
                new TheBackConfig.MechanicsConfig(true, true, 80, activeRadiusChunks),
                new TheBackConfig.EntitiesConfig(new TheBackConfig.SkinWalkerConfig(true, 2)),
                new TheBackConfig.DiagnosticsConfig(false)
        );
    }

    private record BlinkEvent(String worldKey, int x, int y, int z, double maxDist, float volume, float pitch) {}

    private static final class FakeLightAdapter implements LightWorldAdapter {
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
        final Map<Long, Integer> blockStates = new HashMap<>();
        final Map<Long, Integer> displayStates = new HashMap<>();
        final List<BlinkEvent> blinks = new ArrayList<>();
        final Set<Long> poweredPositions = new HashSet<>();
        final Map<String, LightState> syncedLightStates = new HashMap<>();
        List<PlayerChunkRef> players = List.of(new PlayerChunkRef(L0_KEY, 0, 0));

        @Override
        public void setBlockCarrierState(String worldKey, int x, int y, int z, int stateId) {
            blockStates.put(FixtureIndex.packBlockPos(x, y, z), stateId);
        }

        @Override
        public void setDisplayModelState(String worldKey, int x, int y, int z, int stateId) {
            displayStates.put(FixtureIndex.packBlockPos(x, y, z), stateId);
        }

        @Override
        public void emitLightBlink(String worldKey, int x, int y, int z, double maxDistance, float volume, float pitch) {
            blinks.add(new BlinkEvent(worldKey, x, y, z, maxDistance, volume, pitch));
        }

        @Override
        public boolean isAdjacentRedstonePowered(String worldKey, int x, int y, int z) {
            return poweredPositions.contains(FixtureIndex.packBlockPos(x, y, z));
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

    @Test
    void exactBlackoutAndOffSemanticsPermanentLatchTrueAndFalse() {
        // 1) level0-permanent-blackout-latch = true
        var lightAdapter = new FakeLightAdapter();
        var leaseRegistry = new LightLeaseRegistry(lightAdapter);
        var worldAdapter = new FakeFixtureWorldAdapter();
        var index = new FixtureIndex(registry, new Random(42L));
        var engine = new FlickerEngine(index, leaseRegistry, worldAdapter, configWith(true, 6), new Random(42L));

        int fluoOnId = registry.resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "true", "blackout", "false"));
        int thinOnId = registry.resolveStateId("spb-revamped:thin_fluorescent_light", Map.of("face", "ceiling", "facing", "north", "on", "true", "blackout", "false"));
        int tinyOnId = registry.resolveStateId("spb-revamped:tiny_fluorescent_light", Map.of("on", "true", "blackout", "false"));

        // Space fixtures far apart so they don't copy-chain.
        FixtureRecord fluo = index.registerFixture(L0_KEY, 0, 24, 0, FixtureType.FLUORESCENT, fluoOnId);
        FixtureRecord thin = index.registerFixture(L0_KEY, 4, 24, 0, FixtureType.THIN_FLUORESCENT, thinOnId);
        FixtureRecord tiny = index.registerFixture(L0_KEY, 8, 24, 0, FixtureType.TINY_FLUORESCENT, tinyOnId);
        index.recomputeCopyChains(L0_KEY);

        engine.tick();
        assertTrue(fluo.isLit());
        assertTrue(thin.isLit());
        assertTrue(tiny.isLit());
        assertEquals(15, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 0, 23, 0)).orElse(-1));
        assertEquals(14, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 4, 24, 0)).orElse(-1));
        assertEquals(12, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 8, 24, 0)).orElse(-1));

        // OFF: FLUORESCENT turns off, THIN_FLUORESCENT stays ON, TINY_FLUORESCENT stays ON.
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.OFF);
        assertEquals(LightState.OFF, worldAdapter.syncedLightStates.get(L0_KEY));
        engine.tick();
        assertFalse(fluo.on);
        assertFalse(fluo.isLit());
        assertTrue(leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 0, 23, 0)).isEmpty());
        assertTrue(thin.on, "THIN_FLUORESCENT must stay ON during LightState.OFF");
        assertTrue(thin.isLit());
        assertEquals(14, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 4, 24, 0)).orElse(-1));
        assertTrue(tiny.on);
        assertTrue(tiny.isLit());

        // Restore ON before BLACKOUT.
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.ON);
        engine.tick();
        assertTrue(fluo.isLit());

        // BLACKOUT: FLUORESCENT and THIN go dark; TINY stays ON.
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.BLACKOUT);
        engine.tick();
        assertTrue(fluo.blackout);
        assertFalse(fluo.isLit());
        assertTrue(thin.blackout);
        assertFalse(thin.isLit());
        assertTrue(tiny.on && !tiny.blackout, "TINY_FLUORESCENT ignores BLACKOUT");
        assertEquals(12, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 8, 24, 0)).orElse(-1));

        // Return to ON with permanent latch = true: FLUORESCENT stays latched dark; THIN recovers!
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.ON);
        engine.tick();
        assertTrue(fluo.blackout, "FLUORESCENT must remain permanently latched when latch=true");
        assertFalse(fluo.on);
        assertFalse(fluo.isLit());
        assertTrue(leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 0, 23, 0)).isEmpty());

        assertFalse(thin.blackout, "THIN_FLUORESCENT must recover on ON");
        assertTrue(thin.on);
        assertTrue(thin.isLit());
        assertEquals(14, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 4, 24, 0)).orElse(-1));
        assertTrue(tiny.isLit());

        // 2) level0-permanent-blackout-latch = false -> FLUORESCENT recovers cleanly on ON!
        var leaseRegistry2 = new LightLeaseRegistry(new FakeLightAdapter());
        var worldAdapter2 = new FakeFixtureWorldAdapter();
        var index2 = new FixtureIndex(registry, new Random(7L));
        var engine2 = new FlickerEngine(index2, leaseRegistry2, worldAdapter2, configWith(false, 6), new Random(7L));

        FixtureRecord fluo2 = index2.registerFixture(L0_KEY, 0, 24, 0, FixtureType.FLUORESCENT, fluoOnId);
        engine2.tick();
        engine2.setLightState(BackroomsLevelId.LEVEL0, LightState.BLACKOUT);
        engine2.tick();
        assertTrue(fluo2.blackout);
        assertFalse(fluo2.isLit());

        engine2.setLightState(BackroomsLevelId.LEVEL0, LightState.ON);
        engine2.tick();
        assertFalse(fluo2.blackout, "FLUORESCENT must clear blackout latch when latch=false");
        assertTrue(fluo2.on);
        assertTrue(fluo2.isLit());
        assertEquals(15, leaseRegistry2.activeLevelAt(new BlockKey(L0_KEY, 0, 23, 0)).orElse(-1));
    }

    @Test
    void flickerRandIntRangesAndTinyNeverFlickers() {
        var index = new FixtureIndex(registry, new Random(12345L));
        int fluoOnId = registry.resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "true", "blackout", "false"));
        int thinOnId = registry.resolveStateId("spb-revamped:thin_fluorescent_light", Map.of("face", "ceiling", "facing", "north", "on", "true", "blackout", "false"));
        int tinyOnId = registry.resolveStateId("spb-revamped:tiny_fluorescent_light", Map.of("on", "true", "blackout", "false"));

        Set<Integer> seenFluo = new HashSet<>();
        Set<Integer> seenThin = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            FixtureRecord f = index.registerFixture(L0_KEY, i * 2, 24, 0, FixtureType.FLUORESCENT, fluoOnId);
            assertTrue(f.randInt >= 1 && f.randInt <= 5, "FLUORESCENT randInt out of [1..5]: " + f.randInt);
            seenFluo.add(f.randInt);

            FixtureRecord t = index.registerFixture(L0_KEY, i * 2, 24, 4, FixtureType.THIN_FLUORESCENT, thinOnId);
            assertTrue(t.randInt >= 1 && t.randInt <= 7, "THIN_FLUORESCENT randInt out of [1..7]: " + t.randInt);
            seenThin.add(t.randInt);
        }
        assertEquals(Set.of(1, 2, 3, 4, 5), seenFluo);
        assertEquals(Set.of(1, 2, 3, 4, 5, 6, 7), seenThin);

        // Verify TINY never flickers during 100 ticks of FLICKER.
        var leaseRegistry = new LightLeaseRegistry(new FakeLightAdapter());
        var worldAdapter = new FakeFixtureWorldAdapter();
        var engine = new FlickerEngine(index, leaseRegistry, worldAdapter, configWith(true, 16), new Random(99L));
        FixtureRecord tiny = index.registerFixture(L0_KEY, 0, 24, 8, FixtureType.TINY_FLUORESCENT, tinyOnId);
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.FLICKER);
        for (int t = 0; t < 100; t++) {
            engine.tick();
            assertTrue(tiny.on && !tiny.blackout, "TINY_FLUORESCENT must never flicker");
        }
        assertTrue(worldAdapter.blinks.stream().noneMatch(b -> b.x() == 0 && b.y() == 24 && b.z() == 8));
    }

    @Test
    void copyChainFollowsLeaderWithoutDuplicateSoundOrLease() {
        var leaseRegistry = new LightLeaseRegistry(new FakeLightAdapter());
        var worldAdapter = new FakeFixtureWorldAdapter();
        var index = new FixtureIndex(registry, new Random(1L));
        var engine = new FlickerEngine(index, leaseRegistry, worldAdapter, configWith(true, 6), new Random(1L));

        int fluoOnId = registry.resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "true", "blackout", "false"));
        int thinOnId = registry.resolveStateId("spb-revamped:thin_fluorescent_light", Map.of("face", "ceiling", "facing", "north", "on", "true", "blackout", "false"));

        // FLUORESCENT chain: leader (0,24,0), north-follower (0,24,1), west-follower (1,24,0),
        // and vertical-only neighbor (0,25,0) which MUST remain independent (no `down` check for FLUORESCENT!).
        FixtureRecord fluoLeader = index.registerFixture(L0_KEY, 0, 24, 0, FixtureType.FLUORESCENT, fluoOnId);
        FixtureRecord fluoSouth = index.registerFixture(L0_KEY, 0, 24, 1, FixtureType.FLUORESCENT, fluoOnId);
        FixtureRecord fluoEast = index.registerFixture(L0_KEY, 1, 24, 0, FixtureType.FLUORESCENT, fluoOnId);
        FixtureRecord fluoAbove = index.registerFixture(L0_KEY, 0, 25, 0, FixtureType.FLUORESCENT, fluoOnId);

        // THIN_FLUORESCENT chain: leader (10,20,0), north-follower (10,20,1), west-follower (11,20,0),
        // and down-follower (10,21,0) which MUST copy leader (10,20,0)!
        FixtureRecord thinLeader = index.registerFixture(L0_KEY, 10, 20, 0, FixtureType.THIN_FLUORESCENT, thinOnId);
        FixtureRecord thinSouth = index.registerFixture(L0_KEY, 10, 20, 1, FixtureType.THIN_FLUORESCENT, thinOnId);
        FixtureRecord thinEast = index.registerFixture(L0_KEY, 11, 20, 0, FixtureType.THIN_FLUORESCENT, thinOnId);
        FixtureRecord thinAbove = index.registerFixture(L0_KEY, 10, 21, 0, FixtureType.THIN_FLUORESCENT, thinOnId);

        index.recomputeCopyChains(L0_KEY);

        assertFalse(fluoLeader.copy);
        assertTrue(fluoSouth.copy && fluoSouth.copySourceZ == 0);
        assertTrue(fluoEast.copy && fluoEast.copySourceX == 0);
        assertFalse(fluoAbove.copy, "FLUORESCENT must NOT check down for copy chain");

        assertFalse(thinLeader.copy);
        assertTrue(thinSouth.copy && thinSouth.copySourceZ == 0);
        assertTrue(thinEast.copy && thinEast.copySourceX == 10);
        assertTrue(thinAbove.copy && thinAbove.copySourceY == 20, "THIN_FLUORESCENT MUST check down for copy chain");

        engine.tick();
        // Only the 3 non-copy leaders hold leases: fluoLeader (pos.down), fluoAbove (pos.down), thinLeader (own block).
        assertEquals(3, leaseRegistry.activeLeaseCount());
        assertEquals(15, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 0, 23, 0)).orElse(-1));
        assertTrue(leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 0, 23, 1)).isEmpty());
        assertTrue(leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 1, 23, 0)).isEmpty());
        assertEquals(15, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 0, 24, 0)).orElse(-1));
        assertEquals(14, leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 10, 20, 0)).orElse(-1));
        assertTrue(leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 10, 20, 1)).isEmpty());
        assertTrue(leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 11, 20, 0)).isEmpty());
        assertTrue(leaseRegistry.activeLevelAt(new BlockKey(L0_KEY, 10, 21, 0)).isEmpty());

        // Trigger BLACKOUT -> followers mirror leader state, and ONLY leaders emit LIGHT_BLINK.
        worldAdapter.blinks.clear();
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.BLACKOUT);
        engine.tick();

        assertFalse(fluoSouth.on);
        assertTrue(fluoSouth.blackout);
        assertFalse(thinAbove.on);
        assertTrue(thinAbove.blackout);

        assertEquals(3, worldAdapter.blinks.size(), "Only the 3 leaders should emit LIGHT_BLINK");
        for (BlinkEvent blink : worldAdapter.blinks) {
            if (blink.x() == 10 && blink.y() == 20 && blink.z() == 0) {
                assertEquals(15.0, blink.maxDist(), 1e-6);
                assertEquals(0.2f, blink.volume(), 1e-6f);
            } else {
                assertEquals(20.0, blink.maxDist(), 1e-6);
                assertEquals(0.1f, blink.volume(), 1e-6f);
            }
            assertTrue(blink.pitch() >= 0.9f && blink.pitch() <= 1.1f);
        }
    }

    @Test
    void emergencyLightMountLeaseLevelsAndFourTickRedstoneOffDelay() {
        // Verify exact mount levels 3..8 (red) and 9 (white) plus ceiling_light = 10.
        assertEquals(3, FixtureIndex.resolveLitLeaseLevel(FixtureType.EMERGENCY_LIGHT,
                registry.byStateId(registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "wall", "facing", "east", "red_light", "true")))));
        assertEquals(4, FixtureIndex.resolveLitLeaseLevel(FixtureType.EMERGENCY_LIGHT,
                registry.byStateId(registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "wall", "facing", "west", "red_light", "true")))));
        assertEquals(5, FixtureIndex.resolveLitLeaseLevel(FixtureType.EMERGENCY_LIGHT,
                registry.byStateId(registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "wall", "facing", "north", "red_light", "true")))));
        assertEquals(6, FixtureIndex.resolveLitLeaseLevel(FixtureType.EMERGENCY_LIGHT,
                registry.byStateId(registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "wall", "facing", "south", "red_light", "true")))));
        assertEquals(7, FixtureIndex.resolveLitLeaseLevel(FixtureType.EMERGENCY_LIGHT,
                registry.byStateId(registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "floor", "facing", "north", "red_light", "true")))));
        assertEquals(8, FixtureIndex.resolveLitLeaseLevel(FixtureType.EMERGENCY_LIGHT,
                registry.byStateId(registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "ceiling", "facing", "north", "red_light", "true")))));
        assertEquals(10, FixtureIndex.resolveLitLeaseLevel(FixtureType.CEILING_LIGHT,
                registry.byStateId(registry.resolveStateId("spb-revamped:ceiling_light", Map.of()))));

        var leaseRegistry = new LightLeaseRegistry(new FakeLightAdapter());
        var worldAdapter = new FakeFixtureWorldAdapter();
        var index = new FixtureIndex(registry, new Random(1L));
        var engine = new FlickerEngine(index, leaseRegistry, worldAdapter, configWith(true, 6), new Random(1L));

        int emWhiteId = registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "wall", "facing", "east", "red_light", "false"));
        int emRedId = registry.resolveStateId("spb-revamped:emergency_light", Map.of("face", "wall", "facing", "east", "red_light", "true"));
        FixtureRecord em = index.registerFixture(L0_KEY, 5, 22, 5, FixtureType.EMERGENCY_LIGHT, emWhiteId);
        BlockKey emKey = new BlockKey(L0_KEY, 5, 22, 5);

        engine.tick();
        assertFalse(em.on);
        assertEquals(9, leaseRegistry.activeLevelAt(emKey).orElse(-1));

        // Powering lever at (6, 22, 5) immediately turns red_light = true (0 ticks) and leases level 3.
        worldAdapter.poweredPositions.add(FixtureIndex.packBlockPos(5, 22, 5));
        engine.onAdjacentPowerChanged(L0_KEY, 6, 22, 5, true);
        assertTrue(em.on, "EMERGENCY_LIGHT must turn red immediately at 0t");
        assertEquals(3, leaseRegistry.activeLevelAt(emKey).orElse(-1));
        assertEquals(emRedId, worldAdapter.displayStates.get(FixtureIndex.packBlockPos(5, 22, 5)));

        // Removing redstone power schedules OFF after exactly 4 ticks.
        worldAdapter.poweredPositions.remove(FixtureIndex.packBlockPos(5, 22, 5));
        engine.onAdjacentPowerChanged(L0_KEY, 6, 22, 5, false);

        engine.tick(); // +1t
        assertTrue(em.on, "Must still be ON after 1 tick");
        assertEquals(3, leaseRegistry.activeLevelAt(emKey).orElse(-1));

        engine.tick(); // +2t
        assertTrue(em.on, "Must still be ON after 2 ticks");

        engine.tick(); // +3t
        assertTrue(em.on, "Must still be ON after 3 ticks");
        assertEquals(3, leaseRegistry.activeLevelAt(emKey).orElse(-1));

        engine.tick(); // +4t -> NOW OFF!
        assertFalse(em.on, "Must turn OFF after exactly 4 ticks");
        assertEquals(9, leaseRegistry.activeLevelAt(emKey).orElse(-1));
        assertEquals(emWhiteId, worldAdapter.displayStates.get(FixtureIndex.packBlockPos(5, 22, 5)));
    }

    @Test
    void blackoutTransitionFor2000FixturesCompletesUnderFiveMilliseconds() {
        var leaseRegistry = new LightLeaseRegistry(new FakeLightAdapter());
        var worldAdapter = new FakeFixtureWorldAdapter();
        var index = new FixtureIndex(registry, new Random(2026L));
        var engine = new FlickerEngine(index, leaseRegistry, worldAdapter, configWith(true, 6), new Random(2026L));

        int fluoOnId = registry.resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "true", "blackout", "false"));
        int thinOnId = registry.resolveStateId("spb-revamped:thin_fluorescent_light", Map.of("face", "ceiling", "facing", "north", "on", "true", "blackout", "false"));

        // Register 2,000 spaced fixtures inside the active 13x13 chunk radius [-6..6].
        int count = 0;
        for (int cx = -5; cx <= 4 && count < 2000; cx++) {
            for (int cz = -5; cz <= 4 && count < 2000; cz++) {
                int baseX = cx << 4;
                int baseZ = cz << 4;
                for (int i = 0; i < 20 && count < 2000; i++) {
                    int x = baseX + ((i * 2) & 15);
                    int z = baseZ + ((i / 8) * 3);
                    FixtureType type = (count % 4 == 0) ? FixtureType.THIN_FLUORESCENT : FixtureType.FLUORESCENT;
                    int stateId = (type == FixtureType.THIN_FLUORESCENT) ? thinOnId : fluoOnId;
                    index.registerFixture(L0_KEY, x, 24, z, type, stateId);
                    count++;
                }
            }
        }
        assertEquals(2000, count);
        index.recomputeCopyChains(L0_KEY);

        // Warmup initial tick.
        engine.tick();

        // Measure BLACKOUT transition across all 2,000 fixtures.
        engine.setLightState(BackroomsLevelId.LEVEL0, LightState.BLACKOUT);
        long startNanos = System.nanoTime();
        engine.tick();
        long elapsedNanos = System.nanoTime() - startNanos;
        double elapsedMs = elapsedNanos / 1_000_000.0;

        assertEquals(0, leaseRegistry.activeLeaseCount(), "All 2,000 fixtures must release leases on BLACKOUT");
        assertTrue(elapsedMs < 5.0,
                "2,000-fixture BLACKOUT transition took " + String.format("%.3f", elapsedMs) + " ms (limit < 5.0 ms)");
    }
}
