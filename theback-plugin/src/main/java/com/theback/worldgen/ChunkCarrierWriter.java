package com.theback.worldgen;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.worldgen.VirtualStructureWorld.BlockEntry;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator.ChunkData;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Shared {@link ChunkData} emission helper for all 6 Backrooms chunk generators.
 *
 * <p>Guarantees consistent handling of:
 * <ul>
 *   <li>Solid carrier blocks with {@code waterlogged=true} preserved (e.g. {@code poolrooms_exit2.nbt} slopes).</li>
 *   <li>{@code DISPLAY_WITH_COLLIDER} blocks whose {@code collider} is {@code BARRIER}
 *       (emitting {@link Material#BARRIER} while keeping {@code NARROW_AABB} and {@code NONE} as {@code AIR}).</li>
 *   <li>Vanilla blocks emitted with canonical blockstate strings.</li>
 * </ul>
 */
public final class ChunkCarrierWriter {
    private final CarrierRegistry registry;
    private final BiFunction<CarrierState, Boolean, BlockData> carrierDataFactory;
    private final Function<String, BlockData> vanillaDataFactory;

    private final ConcurrentHashMap<Integer, BlockData> carrierBlockDataCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, BlockData> vanillaBlockDataCache = new ConcurrentHashMap<>();

    public ChunkCarrierWriter(CarrierRegistry registry) {
        this(
                Objects.requireNonNull(registry, "registry"),
                registry::createBlockData,
                Bukkit::createBlockData
        );
    }

    ChunkCarrierWriter(
            CarrierRegistry registry,
            BiFunction<CarrierState, Boolean, BlockData> carrierDataFactory,
            Function<String, BlockData> vanillaDataFactory
    ) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.carrierDataFactory = Objects.requireNonNull(carrierDataFactory, "carrierDataFactory");
        this.vanillaDataFactory = Objects.requireNonNull(vanillaDataFactory, "vanillaDataFactory");
    }

    /**
     * Copies the {@code 16×16} chunk slice {@code (chunkX, chunkZ)} bounded by
     * {@code [levelMinY..levelMaxY]} from {@code source} into {@code chunkData}.
     */
    public void writeSlice(
            VirtualStructureWorld source,
            int chunkX,
            int chunkZ,
            int levelMinY,
            int levelMaxY,
            ChunkData chunkData
    ) {
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int minY = Math.max(levelMinY, chunkData.getMinHeight());
        int maxY = Math.min(levelMaxY, chunkData.getMaxHeight() - 1);

        for (int y = minY; y <= maxY; y++) {
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                for (int lx = 0; lx < 16; lx++) {
                    int wx = baseX + lx;
                    writeEntry(chunkData, lx, y, lz, source.getBlock(wx, y, wz));
                }
            }
        }
    }

    /**
     * Emits a single {@link BlockEntry} into {@code chunkData} at chunk-local coordinates.
     */
    public void writeEntry(ChunkData chunkData, int lx, int y, int lz, BlockEntry entry) {
        if (entry.isAir() || entry.isSkipOnPlace() || entry.isWorldgenMarker()) {
            return;
        }
        if (entry.isCarrier()) {
            CarrierState state = registry.byStateId(entry.carrierStateId());
            if (state.carrierBlock() != null) {
                boolean waterlogged = "true".equals(entry.props().get("waterlogged"));
                chunkData.setBlock(lx, y, lz, carrierBlockData(state, waterlogged));
            } else if ("BARRIER".equals(state.collider())) {
                chunkData.setBlock(lx, y, lz, Material.BARRIER);
            }
        } else if (entry.isVanillaBlock()) {
            chunkData.setBlock(lx, y, lz, vanillaBlockData(entry.toCanonicalString()));
        }
    }

    private BlockData carrierBlockData(CarrierState state, boolean waterlogged) {
        int cacheKey = (state.stateId() << 1) | (waterlogged ? 1 : 0);
        return carrierBlockDataCache.computeIfAbsent(
                cacheKey,
                k -> carrierDataFactory.apply(state, waterlogged)
        );
    }

    private BlockData vanillaBlockData(String canonicalState) {
        return vanillaBlockDataCache.computeIfAbsent(canonicalState, vanillaDataFactory);
    }
}
