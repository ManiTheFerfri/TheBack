package com.theback.diagnostics;

import com.theback.level.BackroomsLevelId;
import com.theback.light.LightLeaseRegistry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import com.theback.light.LightLeaseRegistry.BlockSnapshot;
import com.theback.light.LightLeaseRegistry.LightWorldAdapter;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.generator.ChunkGenerator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaperSelfTestRegressionTest {

    @Test
    void verifyGeneratorRejectsNullAndFallbackGenerators() {
        ChunkGenerator fallback = new ChunkGenerator() {};
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            String nullErr = PaperSelfTest.verifyGenerator(level, null);
            assertNotNull(nullErr, level + " must fail when generator is null");
            assertTrue(nullErr.contains("actual=null"), nullErr);

            String wrongErr = PaperSelfTest.verifyGenerator(level, fallback);
            assertNotNull(wrongErr, level + " must fail for fallback ChunkGenerator");
            assertTrue(wrongErr.contains("actual=" + fallback.getClass().getName()), wrongErr);
        }
    }

    @Test
    void overlappingRunsAreRejectedUntilFirstRunFinishes() {
        AtomicInteger probeLight = new AtomicInteger(0);
        LightWorldAdapter adapter = new LightWorldAdapter() {
            private final Map<BlockKey, BlockSnapshot> blocks = new HashMap<>();

            @Override
            public BlockSnapshot readBlock(BlockKey key) {
                return blocks.getOrDefault(key, BlockSnapshot.air());
            }

            @Override
            public void setLightBlock(BlockKey key, int level, boolean waterlogged) {
                blocks.put(key, BlockSnapshot.light(level, waterlogged));
                probeLight.set(level);
            }

            @Override
            public void restoreBlock(BlockKey key, BlockSnapshot original) {
                blocks.put(key, original);
                probeLight.set(0);
            }
        };
        LightLeaseRegistry registry = new LightLeaseRegistry(adapter);

        Map<BackroomsLevelId, World> worlds = new HashMap<>();
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            worlds.put(level, fakeWorld(level, probeLight));
        }

        Deque<Runnable> tasks = new ArrayDeque<>();
        PaperSelfTest selfTest = new PaperSelfTest(
                Logger.getAnonymousLogger(),
                worlds::get,
                registry,
                (delay, task) -> tasks.addLast(task),
                () -> {}
        );

        List<String> firstFeedback = new ArrayList<>();
        List<String> secondFeedback = new ArrayList<>();
        List<String> thirdFeedback = new ArrayList<>();

        selfTest.run(false, firstFeedback::add);
        assertTrue(selfTest.isRunning());
        assertEquals(1, tasks.size());

        // Overlapping invocation is cleanly rejected without scheduling a second probe
        selfTest.run(false, secondFeedback::add);
        assertEquals(List.of("Self-test is already running."), secondFeedback);
        assertEquals(1, tasks.size());

        // Drain light-up (12) and light-down (0) polls
        tasks.removeFirst().run();
        assertEquals(1, tasks.size());
        tasks.removeFirst().run();

        assertFalse(selfTest.isRunning());
        assertEquals(1, firstFeedback.size());
        assertEquals(0, registry.activeLeaseCount());

        // After completion, a new run is allowed
        selfTest.run(false, thirdFeedback::add);
        assertTrue(selfTest.isRunning());
        assertEquals(1, tasks.size());
        assertTrue(thirdFeedback.isEmpty());
    }

    private static World fakeWorld(BackroomsLevelId level, AtomicInteger probeLight) {
        final World[] ref = new World[1];
        ref[0] = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getKey" -> level.namespacedKey();
                    case "getName" -> level.bukkitWorldName();
                    case "getMinHeight" -> level.minY();
                    case "hasSkyLight" -> level.hasSkylight();
                    case "getFullTime" -> 0L;
                    case "getGenerator" -> null;
                    case "getChunkAt" -> null;
                    case "getBlockAt" -> {
                        int x = (Integer) args[0];
                        int y = (Integer) args[1];
                        int z = (Integer) args[2];
                        yield fakeAirBlock(ref[0], x, y, z, probeLight);
                    }
                    case "equals" -> p == args[0];
                    case "hashCode" -> System.identityHashCode(p);
                    default -> defaultValue(method.getReturnType());
                }
        );
        return ref[0];
    }

    private static Block fakeAirBlock(World world, int x, int y, int z, AtomicInteger probeLight) {
        return (Block) Proxy.newProxyInstance(
                Block.class.getClassLoader(),
                new Class<?>[]{Block.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getWorld" -> world;
                    case "getX" -> x;
                    case "getY" -> y;
                    case "getZ" -> z;
                    case "getType" -> Material.AIR;
                    case "getLightFromBlocks" -> (byte) probeLight.get();
                    case "equals" -> p == args[0];
                    case "hashCode" -> System.identityHashCode(p);
                    default -> defaultValue(method.getReturnType());
                }
        );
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
