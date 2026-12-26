package com.theback.worldgen.poolrooms;

import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import com.theback.worldgen.ChunkCarrierWriter;
import com.theback.worldgen.MacroCellCache;
import com.theback.worldgen.VirtualStructureWorld;
import com.theback.worldgen.VirtualStructureWorld.PropRecord;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Paper {@link ChunkGenerator} wrapper for Backrooms Poolrooms.
 * Slices strictly chunk {@code (chunkX, chunkZ)} from {@link MacroCellCache}.
 */
public final class PoolroomsChunkGenerator extends ChunkGenerator {
    private final PoolroomsSynthesizer synthesizer;
    private final MacroCellCache macroCellCache;
    private final ChunkCarrierWriter carrierWriter;

    public PoolroomsChunkGenerator(
            PoolroomsSynthesizer synthesizer,
            CarrierRegistry registry,
            int maxCacheSize,
            int cacheExpireMinutes
    ) {
        this.synthesizer = Objects.requireNonNull(synthesizer, "synthesizer");
        this.carrierWriter = new ChunkCarrierWriter(Objects.requireNonNull(registry, "registry"));
        this.macroCellCache = new MacroCellCache(
                maxCacheSize,
                cacheExpireMinutes,
                key -> synthesizer.synthesize(key.mx(), key.mz())
        );
    }

    public PoolroomsChunkGenerator(
            PoolroomsSynthesizer synthesizer,
            CarrierRegistry registry,
            MacroCellCache macroCellCache
    ) {
        this.synthesizer = Objects.requireNonNull(synthesizer, "synthesizer");
        this.carrierWriter = new ChunkCarrierWriter(Objects.requireNonNull(registry, "registry"));
        this.macroCellCache = Objects.requireNonNull(macroCellCache, "macroCellCache");
    }

    public PoolroomsSynthesizer synthesizer() {
        return synthesizer;
    }

    public MacroCellCache macroCellCache() {
        return macroCellCache;
    }

    /**
     * Supplies chunk-local {@code ItemDisplay} / narrow-pole props for {@code DisplayChunkIndex}.
     */
    public List<PropEntry> propsForChunk(int chunkX, int chunkZ) {
        int mx = PoolroomsSynthesizer.chunkToMacro(chunkX);
        int mz = PoolroomsSynthesizer.chunkToMacro(chunkZ);
        VirtualStructureWorld macro = macroCellCache.get(PoolroomsSynthesizer.LEVEL_ID, mx, mz);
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
        int mx = PoolroomsSynthesizer.chunkToMacro(chunkX);
        int mz = PoolroomsSynthesizer.chunkToMacro(chunkZ);
        VirtualStructureWorld macro = macroCellCache.get(PoolroomsSynthesizer.LEVEL_ID, mx, mz);
        carrierWriter.writeSlice(
                macro, chunkX, chunkZ,
                VirtualStructureWorld.POOLROOMS_MIN_Y, VirtualStructureWorld.POOLROOMS_MAX_Y,
                chunkData
        );
    }
}
