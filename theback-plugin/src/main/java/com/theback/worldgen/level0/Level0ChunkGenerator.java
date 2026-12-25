package com.theback.worldgen.level0;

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
 * Paper {@link ChunkGenerator} wrapper for Backrooms Level 0.
 * Slices strictly chunk {@code (chunkX, chunkZ)} from {@link MacroCellCache} without touching
 * neighbor worlds or chunk PDC.
 */
public final class Level0ChunkGenerator extends ChunkGenerator {
    private final Level0Synthesizer synthesizer;
    private final CarrierRegistry registry;
    private final MacroCellCache macroCellCache;

    private final ConcurrentHashMap<Integer, BlockData> carrierBlockDataCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, BlockData> vanillaBlockDataCache = new ConcurrentHashMap<>();

    public Level0ChunkGenerator(
            Level0Synthesizer synthesizer,
            CarrierRegistry registry,
            int maxCacheSize,
            int cacheExpireMinutes
    ) {
        this.synthesizer = Objects.requireNonNull(synthesizer, "synthesizer");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.macroCellCache = new MacroCellCache(
                maxCacheSize,
                cacheExpireMinutes,
                key -> synthesizer.synthesize(key.mx(), key.mz())
        );
    }

    public Level0ChunkGenerator(
            Level0Synthesizer synthesizer,
            CarrierRegistry registry,
            MacroCellCache macroCellCache
    ) {
        this.synthesizer = Objects.requireNonNull(synthesizer, "synthesizer");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.macroCellCache = Objects.requireNonNull(macroCellCache, "macroCellCache");
    }

    public Level0Synthesizer synthesizer() {
        return synthesizer;
    }

    public MacroCellCache macroCellCache() {
        return macroCellCache;
    }

    /**
     * Supplies chunk-local {@code ItemDisplay} / narrow-pole props for {@code DisplayChunkIndex}
     * to persist in {@code theback:props_v1} on the main thread during {@code ChunkLoadEvent}.
     */
    public List<PropEntry> propsForChunk(int chunkX, int chunkZ) {
        int mx = Level0Synthesizer.chunkToMacro(chunkX);
        int mz = Level0Synthesizer.chunkToMacro(chunkZ);
        VirtualStructureWorld macro = macroCellCache.get(Level0Synthesizer.LEVEL_ID, mx, mz);
        List<PropRecord> records = macro.slicePropsForChunk(chunkX, chunkZ);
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
        int mx = Level0Synthesizer.chunkToMacro(chunkX);
        int mz = Level0Synthesizer.chunkToMacro(chunkZ);
        VirtualStructureWorld macro = macroCellCache.get(Level0Synthesizer.LEVEL_ID, mx, mz);

        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int minY = Math.max(VirtualStructureWorld.LEVEL0_MIN_Y, chunkData.getMinHeight());
        int maxY = Math.min(VirtualStructureWorld.LEVEL0_MAX_Y, chunkData.getMaxHeight() - 1);

        for (int y = minY; y <= maxY; y++) {
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = baseX + lx;
                    BlockEntry entry = macro.getBlock(wx, y, wz);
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
