package com.theback.worldgen;

import com.theback.carrier.CarrierDefinition.BlockDefinition;
import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureRepository;
import com.theback.nbt.StructureTemplate;
import com.theback.worldgen.VirtualStructureWorld.BlockEntry;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.generator.ChunkGenerator.ChunkData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for {@link ChunkCarrierWriter}:
 * <ul>
 *   <li>CRITICAL-1: All 13 {@code DISPLAY_WITH_COLLIDER} ({@code BARRIER}) blocks (100 states)
 *       emit {@link Material#BARRIER}, while {@code NARROW_AABB} and {@code NONE} stay {@code AIR}.</li>
 *   <li>MAJOR-6: {@code waterlogged=true} carrier blocks (e.g. {@code poolrooms/poolrooms_exit2.nbt}'s
 *       6 {@code spb-revamped:slope} blocks) emit waterlogged {@link BlockData} and cache separately
 *       from dry states.</li>
 * </ul>
 */
class ChunkCarrierWriterTest {
    private static CarrierRegistry registry;
    private static StructureRepository templates;

    @BeforeAll
    static void setUp() {
        registry = CarrierRegistry.loadBundled();
        templates = new StructureRepository(registry);
    }

    @Test
    void all100BarrierColliderStatesEmitMaterialBarrierAndNonBarrierDisplayStatesStayAir() {
        RecordedChunkData chunkData = new RecordedChunkData(0, 256);
        ChunkCarrierWriter writer = new ChunkCarrierWriter(
                registry,
                (state, waterlogged) -> fakeBlockData(state.carrierBlock(), waterlogged),
                canonical -> fakeBlockData(canonical, false)
        );

        int barrierBlocks = 0;
        int barrierStates = 0;
        int narrowStates = 0;
        int noneStates = 0;
        int idx = 0;

        for (BlockDefinition def : registry.blocks().values()) {
            if (!def.carrierType().startsWith("DISPLAY_")) {
                continue;
            }
            if ("BARRIER".equals(def.collider())) {
                barrierBlocks++;
            }
            for (CarrierState state : def.states()) {
                int lx = idx & 15;
                int lz = (idx >> 4) & 15;
                int y = (idx >> 8) & 127;
                idx++;

                BlockEntry entry = new BlockEntry(
                        state.upstreamBlockId(),
                        state.when(),
                        StructureTemplate.EntryKind.CARRIER,
                        state.stateId()
                );
                writer.writeEntry(chunkData.proxy, lx, y, lz, entry);

                String key = RecordedChunkData.key(lx, y, lz);
                if ("BARRIER".equals(state.collider())) {
                    barrierStates++;
                    assertEquals(Material.BARRIER, chunkData.materials.get(key),
                            "Expected BARRIER for " + state.upstreamBlockId() + " state " + state.stateId());
                    assertNull(chunkData.blockData.get(key));
                } else {
                    if ("NARROW_AABB".equals(state.collider())) {
                        narrowStates++;
                    } else {
                        noneStates++;
                    }
                    assertNull(chunkData.materials.get(key),
                            "Expected AIR for non-BARRIER display prop " + state.upstreamBlockId());
                    assertNull(chunkData.blockData.get(key),
                            "Expected AIR for non-BARRIER display prop " + state.upstreamBlockId());
                }
            }
        }

        assertEquals(13, barrierBlocks, "Expected 13 DISPLAY_WITH_COLLIDER BARRIER block types");
        assertEquals(100, barrierStates, "Expected 100 BARRIER runtime states");
        assertTrue(narrowStates >= 3, "Expected pole, power_pole, power_pole_top NARROW_AABB states");
        assertTrue(noneStates > 0, "Expected non-colliding display states");
    }

    @Test
    void realStructuresEmitBarrierForDisplayCollidersAndKeepNarrowAabbAir() {
        List<String> fixtureNames = List.of(
                "level0/stairwell_0",
                "level1/broom_10",
                "level2/room1",
                "poolrooms/poolrooms_exit2",
                "level324/gas_station"
        );
        ChunkCarrierWriter writer = new ChunkCarrierWriter(
                registry,
                (state, waterlogged) -> fakeBlockData(state.carrierBlock(), waterlogged),
                canonical -> fakeBlockData(canonical, false)
        );

        int totalBarriers = 0;
        for (String name : fixtureNames) {
            StructureTemplate tpl = templates.require(name);
            VirtualStructureWorld world = new VirtualStructureWorld(
                    0, 0, 0,
                    Math.max(15, tpl.sizeX() - 1),
                    Math.max(15, tpl.sizeY() - 1),
                    Math.max(15, tpl.sizeZ() - 1)
            );
            world.placeTemplate(tpl, 0, 0, 0, BlockRotation.NONE, registry);

            int structBarriers = 0;
            for (int cx = 0; cx <= (tpl.sizeX() - 1) >> 4; cx++) {
                for (int cz = 0; cz <= (tpl.sizeZ() - 1) >> 4; cz++) {
                    RecordedChunkData chunkData = new RecordedChunkData(0, Math.max(16, tpl.sizeY()));
                    writer.writeSlice(world, cx, cz, 0, tpl.sizeY() - 1, chunkData.proxy);

                    int baseX = cx << 4;
                    int baseZ = cz << 4;
                    for (int y = 0; y < tpl.sizeY(); y++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int wz = baseZ + lz;
                            if (wz >= tpl.sizeZ()) continue;
                            for (int lx = 0; lx < 16; lx++) {
                                int wx = baseX + lx;
                                if (wx >= tpl.sizeX()) continue;
                                BlockEntry entry = world.getBlock(wx, y, wz);
                                if (!entry.isCarrier()) continue;
                                CarrierState state = registry.byStateId(entry.carrierStateId());
                                String key = RecordedChunkData.key(lx, y, lz);
                                if ("BARRIER".equals(state.collider()) && state.carrierBlock() == null) {
                                    assertEquals(Material.BARRIER, chunkData.materials.get(key),
                                            "Missing BARRIER in " + name + " at (" + wx + "," + y + "," + wz
                                                    + ") for " + state.upstreamBlockId());
                                    structBarriers++;
                                } else if ("NARROW_AABB".equals(state.collider())) {
                                    assertNull(chunkData.materials.get(key),
                                            "NARROW_AABB pole must remain AIR in " + name);
                                }
                            }
                        }
                    }
                }
            }
            assertTrue(structBarriers > 0, "Expected at least one BARRIER collider in " + name);
            totalBarriers += structBarriers;
        }
        assertTrue(totalBarriers > 0);
    }

    @Test
    void poolroomsExit2PreservesAllSixWaterloggedSlopesAndCachesSeparatelyFromDry() {
        StructureTemplate exit2 = templates.require("poolrooms/poolrooms_exit2");
        VirtualStructureWorld world = new VirtualStructureWorld(
                0, 0, 0,
                Math.max(15, exit2.sizeX() - 1),
                Math.max(15, exit2.sizeY() - 1),
                Math.max(15, exit2.sizeZ() - 1)
        );
        world.placeTemplate(exit2, 0, 0, 0, BlockRotation.NONE, registry);

        AtomicInteger wetFactoryCalls = new AtomicInteger();
        AtomicInteger dryFactoryCalls = new AtomicInteger();
        ChunkCarrierWriter writer = new ChunkCarrierWriter(
                registry,
                (state, waterlogged) -> {
                    if (waterlogged) {
                        wetFactoryCalls.incrementAndGet();
                    } else {
                        dryFactoryCalls.incrementAndGet();
                    }
                    return fakeWaterloggedBlockData(state.carrierBlock(), waterlogged);
                },
                canonical -> fakeBlockData(canonical, false)
        );

        int wetSlopeCount = 0;
        int drySlopeCount = 0;
        for (int cx = 0; cx <= (exit2.sizeX() - 1) >> 4; cx++) {
            for (int cz = 0; cz <= (exit2.sizeZ() - 1) >> 4; cz++) {
                RecordedChunkData chunkData = new RecordedChunkData(0, Math.max(16, exit2.sizeY()));
                writer.writeSlice(world, cx, cz, 0, exit2.sizeY() - 1, chunkData.proxy);

                int baseX = cx << 4;
                int baseZ = cz << 4;
                for (int y = 0; y < exit2.sizeY(); y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int wz = baseZ + lz;
                        if (wz >= exit2.sizeZ()) continue;
                        for (int lx = 0; lx < 16; lx++) {
                            int wx = baseX + lx;
                            if (wx >= exit2.sizeX()) continue;
                            BlockEntry entry = world.getBlock(wx, y, wz);
                            if (!"spb-revamped:slope".equals(entry.blockId())) {
                                continue;
                            }
                            BlockData written = chunkData.blockData.get(RecordedChunkData.key(lx, y, lz));
                            assertNotNull(written, "Expected slope BlockData at (" + wx + "," + y + "," + wz + ")");
                            assertInstanceOf(Waterlogged.class, written);
                            boolean expectedWet = "true".equals(entry.props().get("waterlogged"));
                            assertEquals(expectedWet, ((Waterlogged) written).isWaterlogged(),
                                    "Slope waterlogged mismatch at (" + wx + "," + y + "," + wz + ")");
                            if (expectedWet) {
                                wetSlopeCount++;
                            } else {
                                drySlopeCount++;
                            }
                        }
                    }
                }
            }
        }

        assertEquals(6, wetSlopeCount, "poolrooms_exit2.nbt must emit exactly 6 waterlogged slopes");
        assertEquals(0, drySlopeCount, "poolrooms_exit2.nbt contains only the 6 wet slopes");
        assertEquals(2, wetFactoryCalls.get(), "Expected 2 distinct wet slope states (facing=north/south) cached");

        // Verify dry slopes (including facing=north/half=bottom, same stateId as exit2's wet slope)
        // cache separately in the same writer instance and stay dry.
        StructureTemplate exit1 = templates.require("poolrooms/poolrooms_exit");
        VirtualStructureWorld dryWorld = new VirtualStructureWorld(
                0, 0, 0,
                Math.max(15, exit1.sizeX() - 1),
                Math.max(15, exit1.sizeY() - 1),
                Math.max(15, exit1.sizeZ() - 1)
        );
        dryWorld.placeTemplate(exit1, 0, 0, 0, BlockRotation.NONE, registry);
        int exit1DrySlopes = 0;
        for (int cx = 0; cx <= (exit1.sizeX() - 1) >> 4; cx++) {
            for (int cz = 0; cz <= (exit1.sizeZ() - 1) >> 4; cz++) {
                RecordedChunkData chunkData = new RecordedChunkData(0, Math.max(16, exit1.sizeY()));
                writer.writeSlice(dryWorld, cx, cz, 0, exit1.sizeY() - 1, chunkData.proxy);

                int baseX = cx << 4;
                int baseZ = cz << 4;
                for (int y = 0; y < exit1.sizeY(); y++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int wz = baseZ + lz;
                        if (wz >= exit1.sizeZ()) continue;
                        for (int lx = 0; lx < 16; lx++) {
                            int wx = baseX + lx;
                            if (wx >= exit1.sizeX()) continue;
                            BlockEntry entry = dryWorld.getBlock(wx, y, wz);
                            if (!"spb-revamped:slope".equals(entry.blockId())) {
                                continue;
                            }
                            BlockData written = chunkData.blockData.get(RecordedChunkData.key(lx, y, lz));
                            assertNotNull(written, "Expected dry slope BlockData at (" + wx + "," + y + "," + wz + ")");
                            assertInstanceOf(Waterlogged.class, written);
                            assertFalse(((Waterlogged) written).isWaterlogged(),
                                    "Dry slope in poolrooms_exit.nbt must not inherit wet cache entry at ("
                                            + wx + "," + y + "," + wz + ")");
                            exit1DrySlopes++;
                        }
                    }
                }
            }
        }
        assertTrue(exit1DrySlopes > 0, "Expected dry slopes in poolrooms/poolrooms_exit.nbt");
        assertTrue(dryFactoryCalls.get() > 0, "Expected distinct dry slope factory calls");
    }

    private static BlockData fakeBlockData(String id, boolean waterlogged) {
        String s = id + "[waterlogged=" + waterlogged + "]";
        return (BlockData) Proxy.newProxyInstance(
                BlockData.class.getClassLoader(),
                new Class<?>[]{BlockData.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getAsString" -> s;
                    case "toString" -> s;
                    case "hashCode" -> s.hashCode();
                    case "equals" -> p == args[0];
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Waterlogged fakeWaterloggedBlockData(String id, boolean waterlogged) {
        String s = id + "[waterlogged=" + waterlogged + "]";
        return (Waterlogged) Proxy.newProxyInstance(
                Waterlogged.class.getClassLoader(),
                new Class<?>[]{Waterlogged.class},
                (p, method, args) -> switch (method.getName()) {
                    case "isWaterlogged" -> waterlogged;
                    case "getAsString" -> s;
                    case "toString" -> s;
                    case "hashCode" -> s.hashCode();
                    case "equals" -> p == args[0];
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static final class RecordedChunkData {
        final Map<String, Material> materials = new HashMap<>();
        final Map<String, BlockData> blockData = new HashMap<>();
        final ChunkData proxy;

        RecordedChunkData(int minHeight, int maxHeight) {
            this.proxy = (ChunkData) Proxy.newProxyInstance(
                    ChunkData.class.getClassLoader(),
                    new Class<?>[]{ChunkData.class},
                    (p, method, args) -> switch (method.getName()) {
                        case "getMinHeight" -> minHeight;
                        case "getMaxHeight" -> maxHeight;
                        case "setBlock" -> {
                            int x = (Integer) args[0];
                            int y = (Integer) args[1];
                            int z = (Integer) args[2];
                            if (args[3] instanceof Material mat) {
                                materials.put(key(x, y, z), mat);
                                blockData.remove(key(x, y, z));
                            } else if (args[3] instanceof BlockData bd) {
                                blockData.put(key(x, y, z), bd);
                                materials.remove(key(x, y, z));
                            }
                            yield null;
                        }
                        default -> defaultValue(method.getReturnType());
                    }
            );
        }

        static String key(int x, int y, int z) {
            return x + "," + y + "," + z;
        }
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == char.class) return '\0';
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0.0f;
        if (returnType == double.class) return 0.0d;
        return null;
    }
}
