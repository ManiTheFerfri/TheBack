package com.theback.worldgen.level2;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import com.theback.worldgen.MacroCellCache;
import com.theback.worldgen.VirtualStructureWorld;
import com.theback.worldgen.VirtualStructureWorld.BlockEntry;
import com.theback.worldgen.VirtualStructureWorld.PropRecord;
import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paper {@link ChunkGenerator} wrapper for Backrooms Level 2.
 *
 * <p>Slices {@code Level2Strip(chunkZ)} from {@link MacroCellCache}:
 * <ul>
 *   <li>{@code chunkX == 0}: slices {@code x ∈ [0..15]} into {@code lx ∈ [0..15]}.</li>
 *   <li>{@code chunkX == -1}: slices the spilled {@code x == -1} wall column into {@code lx == 15}.</li>
 *   <li>All other {@code chunkX}: empty.</li>
 * </ul>
 */
public final class Level2ChunkGenerator extends ChunkGenerator {
    private final Level2Synthesizer synthesizer;
    private final CarrierRegistry registry;
    private final MacroCellCache stripCache;

    private final ConcurrentHashMap<Integer, BlockData> carrierBlockDataCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, BlockData> vanillaBlockDataCache = new ConcurrentHashMap<>();

    public Level2ChunkGenerator(
            Level2Synthesizer synthesizer,
            CarrierRegistry registry,
            int maxCacheSize,
            int cacheExpireMinutes
    ) {
        this.synthesizer = Objects.requireNonNull(synthesizer, "synthesizer");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.stripCache = new MacroCellCache(
                maxCacheSize,
                cacheExpireMinutes,
                key -> synthesizer.synthesizeStrip(key.mz())
        );
    }

    public Level2ChunkGenerator(
            Level2Synthesizer synthesizer,
            CarrierRegistry registry,
            MacroCellCache stripCache
    ) {
        this.synthesizer = Objects.requireNonNull(synthesizer, "synthesizer");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.stripCache = Objects.requireNonNull(stripCache, "stripCache");
    }

    public Level2Synthesizer synthesizer() {
        return synthesizer;
    }

    public MacroCellCache stripCache() {
        return stripCache;
    }

    /**
     * Supplies chunk-local {@code ItemDisplay} / narrow-pole props for {@code DisplayChunkIndex}.
     */
    public List<PropEntry> propsForChunk(int chunkX, int chunkZ) {
        if (chunkX != 0 && chunkX != -1) {
            return List.of();
        }
        VirtualStructureWorld strip = stripCache.get(Level2Synthesizer.LEVEL_ID, 0, chunkZ);
        List<PropRecord> records = strip.slicePropsForChunk(chunkX, chunkZ);
        if (records.isEmpty()) {
            return List.of();
        }
        List<PropEntry> out = new ArrayList<>(records.size());
        for (PropRecord p : records) {
            out.add(new PropEntry(p.x() & 15, p.y(), p.z() & 15, p.carrierStateId()));
        }
        return List.copyOf(out);
    }

    @Override
    public void generateNoise(WorldInfo worldInfo, Random random, int chunkX, int chunkZ, ChunkData chunkData) {
        if (chunkX != 0 && chunkX != -1) {
            return;
        }
        VirtualStructureWorld strip = stripCache.get(Level2Synthesizer.LEVEL_ID, 0, chunkZ);
        int baseZ = chunkZ << 4;
        int minY = Math.max(Level2Synthesizer.STRIP_MIN_Y, chunkData.getMinHeight());
        int maxY = Math.min(Level2Synthesizer.STRIP_MAX_Y, chunkData.getMaxHeight() - 1);

        int lxStart = chunkX == -1 ? 15 : 0;
        int lxEnd = 15;

        for (int y = minY; y <= maxY; y++) {
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                for (int lx = lxStart; lx <= lxEnd; lx++) {
                    int wx = chunkX == -1 ? -1 : lx;
                    BlockEntry entry = strip.getBlock(wx, y, wz);
                    if (entry.isAir() || entry.isSkipOnPlace() || entry.isWorldgenMarker()) {
                        continue;
                    }
                    if (entry.isCarrier()) {
                        CarrierState state = registry.byStateId(entry.carrierStateId());
                        if (state.carrierBlock() != null) {
                            chunkData.setBlock(lx, y, lz, carrierBlockData(state));
                        }
                    } else if (entry.isVanillaBlock()) {
                        chunkData.setBlock(lx, y, lz, vanillaBlockData(entry.toCanonicalString()));
                    }
                }
            }
        }
    }

    private BlockData carrierBlockData(CarrierState state) {
        return carrierBlockDataCache.computeIfAbsent(
                state.stateId(),
                id -> registry.createBlockData(state, false)
        );
    }

    private BlockData vanillaBlockData(String canonicalState) {
        return vanillaBlockDataCache.computeIfAbsent(canonicalState, Bukkit::createBlockData);
    }
}
