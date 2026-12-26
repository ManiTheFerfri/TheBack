package com.theback.light;

import com.theback.level.BackroomsLevelId;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Light;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkUnloadEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Ref-counted per-block {@code minecraft:light} lease manager with:
 * <ul>
 *     <li>Replaceable-only guard ({@code AIR}, {@code CAVE_AIR}, {@code VOID_AIR}, source {@code WATER}, {@code LIGHT}).</li>
 *     <li>Fixture-over-flashlight precedence: non-{@code "flashlight:"} leases always outrank {@code "flashlight:"} leases.</li>
 *     <li>Exact original-state restoration (including {@code waterlogged=true} source water).</li>
 *     <li>Chunk-unload lease eviction via {@link #releaseChunk(String, int, int)} / {@link ChunkUnloadEvent}.</li>
 * </ul>
 */
public final class LightLeaseRegistry implements Listener {
    public static final String FLASHLIGHT_OWNER_PREFIX = "flashlight:";
    public static final int MIN_LIGHT_LEVEL = 1;
    public static final int MAX_LIGHT_LEVEL = 15;

    public record BlockKey(String worldKey, int x, int y, int z) {
        public BlockKey {
            if (worldKey == null || worldKey.isBlank()) {
                throw new IllegalArgumentException("worldKey must be non-blank");
            }
        }

        public static BlockKey of(World world, int x, int y, int z) {
            Objects.requireNonNull(world, "world");
            NamespacedKey key = world.getKey();
            String worldId = key != null ? key.asString() : world.getName();
            return new BlockKey(worldId, x, y, z);
        }

        public static BlockKey of(Block block) {
            Objects.requireNonNull(block, "block");
            return of(block.getWorld(), block.getX(), block.getY(), block.getZ());
        }
    }

    public enum BlockKind {
        AIR,
        CAVE_AIR,
        VOID_AIR,
        WATER,
        LIGHT,
        NON_REPLACEABLE
    }

    public record BlockSnapshot(BlockKind kind, boolean waterlogged, int lightLevel) {
        public BlockSnapshot {
            Objects.requireNonNull(kind, "kind");
        }

        public boolean isReplaceable() {
            return kind != BlockKind.NON_REPLACEABLE;
        }

        public static BlockSnapshot air() {
            return new BlockSnapshot(BlockKind.AIR, false, 0);
        }

        public static BlockSnapshot caveAir() {
            return new BlockSnapshot(BlockKind.CAVE_AIR, false, 0);
        }

        public static BlockSnapshot voidAir() {
            return new BlockSnapshot(BlockKind.VOID_AIR, false, 0);
        }

        public static BlockSnapshot water() {
            return new BlockSnapshot(BlockKind.WATER, true, 0);
        }

        public static BlockSnapshot light(int level, boolean waterlogged) {
            return new BlockSnapshot(BlockKind.LIGHT, waterlogged, level);
        }

        public static BlockSnapshot nonReplaceable() {
            return new BlockSnapshot(BlockKind.NON_REPLACEABLE, false, 0);
        }
    }

    public interface LightWorldAdapter {
        default boolean isLoaded(BlockKey key) {
            return true;
        }

        BlockSnapshot readBlock(BlockKey key);

        void setLightBlock(BlockKey key, int level, boolean waterlogged);

        void restoreBlock(BlockKey key, BlockSnapshot original);
    }

    private static final class LeaseEntry {
        final BlockSnapshot original;
        final Map<String, Integer> ownerLevels = new HashMap<>();
        int lastAppliedLevel = -1;

        LeaseEntry(BlockSnapshot original) {
            this.original = original;
        }

        int computeWinningLevel() {
            int maxFixture = 0;
            int maxFlashlight = 0;
            for (Map.Entry<String, Integer> e : ownerLevels.entrySet()) {
                int level = e.getValue();
                if (isFlashlightOwner(e.getKey())) {
                    if (level > maxFlashlight) {
                        maxFlashlight = level;
                    }
                } else {
                    if (level > maxFixture) {
                        maxFixture = level;
                    }
                }
            }
            return maxFixture > 0 ? maxFixture : maxFlashlight;
        }

        boolean hasFixtureLease() {
            for (String owner : ownerLevels.keySet()) {
                if (!isFlashlightOwner(owner)) {
                    return true;
                }
            }
            return false;
        }

        int countFlashlightOwners() {
            int count = 0;
            for (String owner : ownerLevels.keySet()) {
                if (isFlashlightOwner(owner)) {
                    count++;
                }
            }
            return count;
        }
    }

    private final LightWorldAdapter adapter;
    private final Map<BlockKey, LeaseEntry> entries = new HashMap<>();
    private final Map<String, Set<BlockKey>> keysByOwner = new HashMap<>();
    private int activeLeases;

    public LightLeaseRegistry() {
        this(new BukkitLightWorldAdapter());
    }

    public LightLeaseRegistry(LightWorldAdapter adapter) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
    }

    public static boolean isFlashlightOwner(String owner) {
        return owner != null && owner.startsWith(FLASHLIGHT_OWNER_PREFIX);
    }

    public synchronized boolean acquire(BlockKey key, String owner, int level) {
        if (key == null || owner == null || owner.isBlank()) {
            return false;
        }
        if (level < MIN_LIGHT_LEVEL || level > MAX_LIGHT_LEVEL) {
            return false;
        }
        if (!adapter.isLoaded(key)) {
            return false;
        }

        LeaseEntry entry = entries.get(key);
        if (entry == null) {
            BlockSnapshot snap = adapter.readBlock(key);
            if (snap == null || !snap.isReplaceable()) {
                return false;
            }
            entry = new LeaseEntry(snap);
            entries.put(key, entry);
        }

        Integer previous = entry.ownerLevels.put(owner, level);
        if (previous == null) {
            activeLeases++;
            keysByOwner.computeIfAbsent(owner, k -> new HashSet<>()).add(key);
        }

        int winning = entry.computeWinningLevel();
        if (winning != entry.lastAppliedLevel) {
            adapter.setLightBlock(key, winning, entry.original.waterlogged());
            entry.lastAppliedLevel = winning;
        }
        return true;
    }

    public synchronized void release(BlockKey key, String owner) {
        if (key == null || owner == null || owner.isBlank()) {
            return;
        }
        releaseInternal(key, owner, true);
    }

    public synchronized void releaseAll(String owner) {
        if (owner == null || owner.isBlank()) {
            return;
        }
        Set<BlockKey> owned = keysByOwner.remove(owner);
        if (owned == null || owned.isEmpty()) {
            return;
        }
        for (BlockKey key : owned) {
            releaseInternal(key, owner, false);
        }
    }

    public synchronized void clearAll() {
        for (Map.Entry<BlockKey, LeaseEntry> e : entries.entrySet()) {
            adapter.restoreBlock(e.getKey(), e.getValue().original);
        }
        entries.clear();
        keysByOwner.clear();
        activeLeases = 0;
    }

    /**
     * Releases and restores all leases residing in the specified chunk, returning the number of
     * {@code (key, owner)} leases removed. Safe to invoke on {@link ChunkUnloadEvent}.
     */
    public synchronized int releaseChunk(String worldKey, int chunkX, int chunkZ) {
        if (worldKey == null || worldKey.isBlank()) {
            return 0;
        }
        List<BlockKey> toRemove = null;
        for (BlockKey key : entries.keySet()) {
            if (key.worldKey().equals(worldKey) && (key.x() >> 4) == chunkX && (key.z() >> 4) == chunkZ) {
                if (toRemove == null) {
                    toRemove = new ArrayList<>();
                }
                toRemove.add(key);
            }
        }
        if (toRemove == null) {
            return 0;
        }
        int released = 0;
        for (BlockKey key : toRemove) {
            LeaseEntry entry = entries.remove(key);
            if (entry == null) {
                continue;
            }
            for (String owner : entry.ownerLevels.keySet()) {
                Set<BlockKey> owned = keysByOwner.get(owner);
                if (owned != null) {
                    owned.remove(key);
                    if (owned.isEmpty()) {
                        keysByOwner.remove(owner);
                    }
                }
            }
            int count = entry.ownerLevels.size();
            activeLeases -= count;
            released += count;
            adapter.restoreBlock(key, entry.original);
        }
        return released;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChunkUnload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        World world = chunk.getWorld();
        NamespacedKey key = world.getKey();
        String worldKey = key != null ? key.asString() : world.getName();
        releaseChunk(worldKey, chunk.getX(), chunk.getZ());
    }

    public synchronized boolean hasFixtureLeaseAt(BlockKey key) {
        if (key == null) {
            return false;
        }
        LeaseEntry entry = entries.get(key);
        return entry != null && entry.hasFixtureLease();
    }

    public synchronized int countFlashlightOwnersAt(BlockKey key) {
        if (key == null) {
            return 0;
        }
        LeaseEntry entry = entries.get(key);
        return entry != null ? entry.countFlashlightOwners() : 0;
    }

    public synchronized int activeLeaseCount() {
        return activeLeases;
    }

    public synchronized OptionalInt activeLevelAt(BlockKey key) {
        if (key == null) {
            return OptionalInt.empty();
        }
        LeaseEntry entry = entries.get(key);
        if (entry == null || entry.lastAppliedLevel <= 0) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(entry.lastAppliedLevel);
    }

    private void releaseInternal(BlockKey key, String owner, boolean updateOwnerIndex) {
        LeaseEntry entry = entries.get(key);
        if (entry == null) {
            return;
        }
        Integer removed = entry.ownerLevels.remove(owner);
        if (removed == null) {
            return;
        }
        activeLeases--;

        if (updateOwnerIndex) {
            Set<BlockKey> owned = keysByOwner.get(owner);
            if (owned != null) {
                owned.remove(key);
                if (owned.isEmpty()) {
                    keysByOwner.remove(owner);
                }
            }
        }

        if (entry.ownerLevels.isEmpty()) {
            entries.remove(key);
            adapter.restoreBlock(key, entry.original);
        } else {
            int winning = entry.computeWinningLevel();
            if (winning != entry.lastAppliedLevel) {
                adapter.setLightBlock(key, winning, entry.original.waterlogged());
                entry.lastAppliedLevel = winning;
            }
        }
    }

    public static final class BukkitLightWorldAdapter implements LightWorldAdapter {
        private static World resolveWorld(String worldKey) {
            NamespacedKey key = NamespacedKey.fromString(worldKey);
            if (key != null) {
                World byKey = Bukkit.getWorld(key);
                if (byKey != null) {
                    return byKey;
                }
            }
            return Bukkit.getWorld(worldKey);
        }

        private static Block resolveLoadedBlock(BlockKey key) {
            World world = resolveWorld(key.worldKey());
            if (world == null) {
                return null;
            }
            if (!world.isChunkLoaded(key.x() >> 4, key.z() >> 4)) {
                return null;
            }
            return world.getBlockAt(key.x(), key.y(), key.z());
        }

        @Override
        public boolean isLoaded(BlockKey key) {
            return resolveLoadedBlock(key) != null;
        }

        /**
         * Resolves a pre-existing {@code LIGHT} block snapshot.
         * Backrooms worlds contain zero static vanilla {@code minecraft:light} blocks (verified
         * across all 285 upstream NBTs and Java worldgen), so any unleased {@code LIGHT} block
         * encountered on read is an orphan left behind by an unclean crash autosave and must
         * restore to {@code WATER} (if waterlogged) or {@code AIR} rather than locking lights on.
         */
        static BlockSnapshot snapshotLightBlock(boolean isBackroomsWorld, int lightLevel, boolean waterlogged) {
            if (isBackroomsWorld) {
                return waterlogged ? BlockSnapshot.water() : BlockSnapshot.air();
            }
            return BlockSnapshot.light(lightLevel, waterlogged);
        }

        @Override
        public BlockSnapshot readBlock(BlockKey key) {
            Block block = resolveLoadedBlock(key);
            if (block == null) {
                return BlockSnapshot.nonReplaceable();
            }
            return switch (block.getType()) {
                case AIR -> BlockSnapshot.air();
                case CAVE_AIR -> BlockSnapshot.caveAir();
                case VOID_AIR -> BlockSnapshot.voidAir();
                case WATER -> {
                    BlockData data = block.getBlockData();
                    if (data instanceof Levelled levelled && levelled.getLevel() == 0) {
                        yield BlockSnapshot.water();
                    }
                    yield BlockSnapshot.nonReplaceable();
                }
                case LIGHT -> {
                    BlockData data = block.getBlockData();
                    if (data instanceof Light light) {
                        yield snapshotLightBlock(
                                BackroomsLevelId.isBackroomsWorld(block.getWorld()),
                                light.getLevel(),
                                light.isWaterlogged()
                        );
                    }
                    yield BlockSnapshot.nonReplaceable();
                }
                default -> BlockSnapshot.nonReplaceable();
            };
        }

        @Override
        public void setLightBlock(BlockKey key, int level, boolean waterlogged) {
            Block block = resolveLoadedBlock(key);
            if (block == null) {
                return;
            }
            BlockData data = Material.LIGHT.createBlockData();
            if (data instanceof Light light) {
                light.setLevel(level);
                light.setWaterlogged(waterlogged);
                block.setBlockData(light, true);
            }
        }

        @Override
        public void restoreBlock(BlockKey key, BlockSnapshot original) {
            Block block = resolveLoadedBlock(key);
            if (block == null) {
                return;
            }
            if (block.getType() != Material.LIGHT) {
                return;
            }
            switch (original.kind()) {
                case AIR -> block.setBlockData(Material.AIR.createBlockData(), true);
                case CAVE_AIR -> block.setBlockData(Material.CAVE_AIR.createBlockData(), true);
                case VOID_AIR -> block.setBlockData(Material.VOID_AIR.createBlockData(), true);
                case WATER -> block.setBlockData(Material.WATER.createBlockData(), true);
                case LIGHT -> {
                    BlockData data = Material.LIGHT.createBlockData();
                    if (data instanceof Light light) {
                        light.setLevel(Math.max(0, Math.min(MAX_LIGHT_LEVEL, original.lightLevel())));
                        light.setWaterlogged(original.waterlogged());
                        block.setBlockData(light, true);
                    }
                }
                case NON_REPLACEABLE -> {
                    // Never overwrite non-replaceable blocks.
                }
            }
        }
    }
}
