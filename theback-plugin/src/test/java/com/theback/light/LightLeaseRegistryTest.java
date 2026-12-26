package com.theback.light;

import com.theback.level.BackroomsLevelId;
import com.theback.light.LightLeaseRegistry.BlockKey;
import com.theback.light.LightLeaseRegistry.BlockKind;
import com.theback.light.LightLeaseRegistry.BlockSnapshot;
import com.theback.light.LightLeaseRegistry.LightWorldAdapter;
import com.theback.worldgen.RngSource;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LightLeaseRegistryTest {

    private static final class InMemoryWorldAdapter implements LightWorldAdapter {
        private final Map<BlockKey, BlockSnapshot> blocks = new HashMap<>();
        private final Set<BlockKey> unloadedKeys = new HashSet<>();

        void put(BlockKey key, BlockSnapshot snap) {
            blocks.put(key, snap);
        }

        void setUnloaded(BlockKey key, boolean unloaded) {
            if (unloaded) {
                unloadedKeys.add(key);
            } else {
                unloadedKeys.remove(key);
            }
        }

        BlockSnapshot get(BlockKey key) {
            return blocks.getOrDefault(key, BlockSnapshot.air());
        }

        @Override
        public boolean isLoaded(BlockKey key) {
            return !unloadedKeys.contains(key);
        }

        @Override
        public BlockSnapshot readBlock(BlockKey key) {
            return get(key);
        }

        @Override
        public void setLightBlock(BlockKey key, int level, boolean waterlogged) {
            blocks.put(key, BlockSnapshot.light(level, waterlogged));
        }

        @Override
        public void restoreBlock(BlockKey key, BlockSnapshot original) {
            blocks.put(key, original);
        }
    }

    @Test
    void maxLevelDropsAndRestoresAir() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);
        BlockKey key = new BlockKey("theback:level0", 0, 21, 0);
        world.put(key, BlockSnapshot.air());

        assertEquals(0, registry.activeLeaseCount());

        // Assertion 1: two fixture owners leasing at 10 and 15 sets block light to 15
        assertTrue(registry.acquire(key, "fixture:a", 10));
        assertTrue(registry.acquire(key, "fixture:b", 15));
        assertEquals(BlockSnapshot.light(15, false), world.get(key));
        assertEquals(OptionalInt.of(15), registry.activeLevelAt(key));
        assertEquals(2, registry.activeLeaseCount());

        // Assertion 2: releasing 15 drops block light to 10 (does NOT extinguish)
        registry.release(key, "fixture:b");
        assertEquals(BlockSnapshot.light(10, false), world.get(key));
        assertEquals(OptionalInt.of(10), registry.activeLevelAt(key));
        assertEquals(1, registry.activeLeaseCount());

        // Assertion 3 (AIR): releasing 10 restores original AIR
        registry.release(key, "fixture:a");
        assertEquals(BlockSnapshot.air(), world.get(key));
        assertTrue(registry.activeLevelAt(key).isEmpty());
        assertEquals(0, registry.activeLeaseCount());
    }

    @Test
    void preservesWaterloggedAndRestoresWater() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);
        BlockKey key = new BlockKey("theback:poolrooms", 16, 20, 16);
        world.put(key, BlockSnapshot.water());

        assertTrue(registry.acquire(key, "fixture:pool", 12));
        BlockSnapshot lit = world.get(key);
        assertEquals(BlockKind.LIGHT, lit.kind());
        assertEquals(12, lit.lightLevel());
        assertTrue(lit.waterlogged());

        registry.release(key, "fixture:pool");
        assertEquals(BlockSnapshot.water(), world.get(key));
        assertEquals(0, registry.activeLeaseCount());
    }

    @Test
    void rejectsNonReplaceableBlocksWithoutOverwriting() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);

        BlockKey barrier = new BlockKey("theback:level0", 1, 21, 0);
        BlockKey noteBlock = new BlockKey("theback:level0", 2, 21, 0);
        BlockKey stone = new BlockKey("theback:level0", 3, 21, 0);

        world.put(barrier, BlockSnapshot.nonReplaceable());
        world.put(noteBlock, BlockSnapshot.nonReplaceable());
        world.put(stone, BlockSnapshot.nonReplaceable());

        // Assertion 4: BARRIER, NOTE_BLOCK, STONE rejected cleanly
        assertFalse(registry.acquire(barrier, "fixture:x", 12));
        assertFalse(registry.acquire(noteBlock, "fixture:x", 12));
        assertFalse(registry.acquire(stone, "fixture:x", 12));

        assertEquals(BlockSnapshot.nonReplaceable(), world.get(barrier));
        assertEquals(BlockSnapshot.nonReplaceable(), world.get(noteBlock));
        assertEquals(BlockSnapshot.nonReplaceable(), world.get(stone));
        assertEquals(0, registry.activeLeaseCount());
    }

    @Test
    void releaseUnknownIsNoOpAndReleaseAllCleansUpOwner() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);

        BlockKey k1 = new BlockKey("theback:level1", 1, 22, 1);
        BlockKey k2 = new BlockKey("theback:level1", 2, 22, 1);
        BlockKey unknown = new BlockKey("theback:level1", 9, 22, 9);
        world.put(k1, BlockSnapshot.air());
        world.put(k2, BlockSnapshot.caveAir());
        world.put(unknown, BlockSnapshot.air());

        // Assertion 5: unknown release is idempotent no-op
        registry.release(unknown, "fixture:missing");
        registry.releaseAll("fixture:missing");
        assertEquals(0, registry.activeLeaseCount());

        assertTrue(registry.acquire(k1, "flashlight:p1", 13));
        assertTrue(registry.acquire(k2, "flashlight:p1", 13));
        assertTrue(registry.acquire(k2, "fixture:lamp", 10));
        assertEquals(3, registry.activeLeaseCount());

        // Update existing owner level does not double-count activeLeaseCount
        assertTrue(registry.acquire(k1, "flashlight:p1", 11));
        assertEquals(3, registry.activeLeaseCount());
        assertEquals(BlockSnapshot.light(11, false), world.get(k1));

        registry.releaseAll("flashlight:p1");
        assertEquals(BlockSnapshot.air(), world.get(k1));
        assertEquals(BlockSnapshot.light(10, false), world.get(k2));
        assertEquals(1, registry.activeLeaseCount());

        registry.releaseAll("fixture:lamp");
        assertEquals(BlockSnapshot.caveAir(), world.get(k2));
        assertEquals(0, registry.activeLeaseCount());
    }

    @Test
    void countFlashlightOwnersIgnoresFixtures() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);
        BlockKey key = new BlockKey("theback:level0", 5, 21, 5);
        world.put(key, BlockSnapshot.air());

        // Assertion 6: counts ONLY "flashlight:"-prefixed owners
        assertEquals(0, registry.countFlashlightOwnersAt(key));

        assertTrue(registry.acquire(key, "flashlight:uuid-1", 13));
        assertEquals(1, registry.countFlashlightOwnersAt(key));

        assertTrue(registry.acquire(key, "fluorescent:0,25,0", 15));
        assertEquals(1, registry.countFlashlightOwnersAt(key));

        assertTrue(registry.acquire(key, "flashlight:uuid-2", 13));
        assertEquals(2, registry.countFlashlightOwnersAt(key));

        registry.release(key, "flashlight:uuid-1");
        registry.release(key, "flashlight:uuid-2");
        registry.release(key, "fluorescent:0,25,0");
        assertEquals(0, registry.countFlashlightOwnersAt(key));
        assertEquals(0, registry.activeLeaseCount());
    }

    @Test
    void fixturePrecedenceOverFlashlight() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);
        BlockKey key = new BlockKey("theback:level0", 8, 22, 8);
        world.put(key, BlockSnapshot.air());

        // Assertion 7: fixture level=3 beats flashlight level=13
        assertFalse(registry.hasFixtureLeaseAt(key));
        assertTrue(registry.acquire(key, "emergency_light:8,22,8", 3));
        assertTrue(registry.acquire(key, "flashlight:uuid-1", 13));

        assertTrue(registry.hasFixtureLeaseAt(key));
        assertEquals(BlockSnapshot.light(3, false), world.get(key));
        assertEquals(2, registry.activeLeaseCount());

        // Releasing fixture drops precedence to flashlight level=13
        registry.release(key, "emergency_light:8,22,8");
        assertFalse(registry.hasFixtureLeaseAt(key));
        assertEquals(BlockSnapshot.light(13, false), world.get(key));
        assertEquals(1, registry.activeLeaseCount());

        // Releasing flashlight restores AIR and empties registry
        registry.release(key, "flashlight:uuid-1");
        assertEquals(BlockSnapshot.air(), world.get(key));
        assertEquals(0, registry.activeLeaseCount());
    }

    @Test
    void validatesLevelAndOwner() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);
        BlockKey key = new BlockKey("theback:level0", 0, 21, 0);
        world.put(key, BlockSnapshot.air());

        assertFalse(registry.acquire(key, "fixture:a", 0));
        assertFalse(registry.acquire(key, "fixture:a", 16));
        assertFalse(registry.acquire(key, "", 10));
        assertFalse(registry.acquire(key, "   ", 10));
        assertFalse(registry.acquire(key, null, 10));
        assertFalse(registry.acquire(null, "fixture:a", 10));
        assertEquals(0, registry.activeLeaseCount());
    }

    @Test
    void releaseChunkClearAllVoidAirExistingLightAndUnloadedChunkGuard() {
        InMemoryWorldAdapter world = new InMemoryWorldAdapter();
        LightLeaseRegistry registry = new LightLeaseRegistry(world);

        BlockKey inChunk00 = new BlockKey("theback:level0", 4, 21, 7);
        BlockKey inChunk00Void = new BlockKey("theback:level0", 15, 22, 15);
        BlockKey inChunk10 = new BlockKey("theback:level0", 16, 21, 0);
        BlockKey otherWorld = new BlockKey("theback:level1", 4, 21, 7);

        world.put(inChunk00, BlockSnapshot.light(6, true));
        world.put(inChunk00Void, BlockSnapshot.voidAir());
        world.put(inChunk10, BlockSnapshot.air());
        world.put(otherWorld, BlockSnapshot.air());

        assertTrue(registry.acquire(inChunk00, "fixture:a", 12));
        assertTrue(registry.acquire(inChunk00, "flashlight:p1", 13));
        assertTrue(registry.acquire(inChunk00Void, "fixture:b", 9));
        assertTrue(registry.acquire(inChunk10, "fixture:c", 10));
        assertTrue(registry.acquire(otherWorld, "fixture:a", 11));
        assertEquals(5, registry.activeLeaseCount());

        // Pre-existing LIGHT waterlogged state is preserved while leased
        assertEquals(BlockSnapshot.light(12, true), world.get(inChunk00));

        // Unloaded chunk rejects second owner cleanly without creating a ghost lease
        world.setUnloaded(inChunk10, true);
        assertFalse(registry.acquire(inChunk10, "fixture:second", 14));
        assertEquals(5, registry.activeLeaseCount());
        world.setUnloaded(inChunk10, false);

        // releaseChunk evicts only (theback:level0, 0, 0)
        int released = registry.releaseChunk("theback:level0", 0, 0);
        assertEquals(3, released);
        assertEquals(2, registry.activeLeaseCount());
        assertEquals(BlockSnapshot.light(6, true), world.get(inChunk00));
        assertEquals(BlockSnapshot.voidAir(), world.get(inChunk00Void));
        assertEquals(BlockSnapshot.light(10, false), world.get(inChunk10));
        assertEquals(BlockSnapshot.light(11, false), world.get(otherWorld));

        // Unrelated owner index still cleans up remaining leases cleanly
        assertEquals(0, registry.releaseChunk("theback:level0", 0, 0));

        // clearAll restores remaining entries and zeroes activeLeaseCount
        registry.clearAll();
        assertEquals(0, registry.activeLeaseCount());
        assertEquals(BlockSnapshot.air(), world.get(inChunk10));
        assertEquals(BlockSnapshot.air(), world.get(otherWorld));
    }

    @Test
    void backroomsLevelMetadataAndEventDelayBounds() {
        assertEquals(6, BackroomsLevelId.allBackroomsLevels().size());
        assertEquals(BackroomsLevelId.INFINITE_FIELD, BackroomsLevelId.byLevelId("inf_grass").orElseThrow());
        assertEquals(BackroomsLevelId.INFINITE_FIELD, BackroomsLevelId.byWorldKey("theback:infinite_field").orElseThrow());
        assertEquals("world_theback_level0", BackroomsLevelId.LEVEL0.bukkitWorldName());
        assertEquals("world_theback_infinite_field", BackroomsLevelId.INFINITE_FIELD.bukkitWorldName());
        assertEquals(-64, BackroomsLevelId.POOLROOMS.minY());
        assertEquals(-16, BackroomsLevelId.LEVEL324.minY());
        assertFalse(BackroomsLevelId.LEVEL0.hasSkylight());
        assertFalse(BackroomsLevelId.LEVEL1.hasSkylight());
        assertFalse(BackroomsLevelId.LEVEL2.hasSkylight());
        assertTrue(BackroomsLevelId.POOLROOMS.hasSkylight());
        assertTrue(BackroomsLevelId.INFINITE_FIELD.hasSkylight());
        assertTrue(BackroomsLevelId.LEVEL324.hasSkylight());
        assertFalse(BackroomsLevelId.POOLROOMS.allowsTorch());
        assertTrue(BackroomsLevelId.POOLROOMS.hasVanillaLighting());
        assertFalse(BackroomsLevelId.INFINITE_FIELD.allowsTorch());
        assertTrue(BackroomsLevelId.INFINITE_FIELD.hasVanillaLighting());
        assertEquals(0, BackroomsLevelId.OVERWORLD.nextEventDelay(new Random(1)));
        assertEquals(0, BackroomsLevelId.OVERWORLD.nextEventDelay(RngSource.create(1)));

        Random random = new Random(42L);
        RngSource rng = RngSource.create(42L);
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            for (int i = 0; i < 200; i++) {
                int d1 = level.nextEventDelay(random);
                int d2 = level.nextEventDelay(rng);
                assertTrue(d1 >= level.eventDelayMinInclusive() && d1 < level.eventDelayMaxExclusive(),
                        level + " Random delay out of bounds: " + d1);
                assertTrue(d2 >= level.eventDelayMinInclusive() && d2 < level.eventDelayMaxExclusive(),
                        level + " RngSource delay out of bounds: " + d2);
            }
        }
    }

    @Test
    void backroomsOrphanedLightSnapshotRestoresAirOrWaterNeverLocksLightOn() {
        assertEquals(BlockSnapshot.air(),
                LightLeaseRegistry.BukkitLightWorldAdapter.snapshotLightBlock(true, 15, false));
        assertEquals(BlockSnapshot.air(),
                LightLeaseRegistry.BukkitLightWorldAdapter.snapshotLightBlock(true, 13, false));
        assertEquals(BlockSnapshot.water(),
                LightLeaseRegistry.BukkitLightWorldAdapter.snapshotLightBlock(true, 12, true));

        // Non-Backrooms worlds preserve legitimate static LIGHT blocks.
        assertEquals(BlockSnapshot.light(14, false),
                LightLeaseRegistry.BukkitLightWorldAdapter.snapshotLightBlock(false, 14, false));
        assertEquals(BlockSnapshot.light(6, true),
                LightLeaseRegistry.BukkitLightWorldAdapter.snapshotLightBlock(false, 6, true));
    }
}
