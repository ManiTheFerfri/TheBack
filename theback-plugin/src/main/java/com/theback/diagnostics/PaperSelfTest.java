package com.theback.diagnostics;

import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.light.LightLeaseRegistry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import com.theback.worldgen.inffield.InfGrassChunkGenerator;
import com.theback.worldgen.level0.Level0ChunkGenerator;
import com.theback.worldgen.level1.Level1ChunkGenerator;
import com.theback.worldgen.level2.Level2ChunkGenerator;
import com.theback.worldgen.level324.Level324ChunkGenerator;
import com.theback.worldgen.poolrooms.PoolroomsChunkGenerator;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Headless Paper runtime self-test verifying all 6 Backrooms dimensions, spawn chunk generation,
 * world time pinning, and real Starlight/Moonrise {@code getLightFromBlocks()} propagation
 * {@code 0 -> 12 -> 0} through {@link LightLeaseRegistry}.
 */
public final class PaperSelfTest {
    private static final String PROBE_OWNER = "selftest:light-probe";
    private static final int PROBE_LEVEL = 12;
    private static final int MAX_POLL_TICKS = 5;
    private static final int[] SEARCH_OFFSETS = {0, 1, -1, 2, -2};
    private static final Map<BackroomsLevelId, Class<? extends ChunkGenerator>> EXPECTED_GENERATORS = Map.of(
            BackroomsLevelId.LEVEL0, Level0ChunkGenerator.class,
            BackroomsLevelId.LEVEL1, Level1ChunkGenerator.class,
            BackroomsLevelId.LEVEL2, Level2ChunkGenerator.class,
            BackroomsLevelId.POOLROOMS, PoolroomsChunkGenerator.class,
            BackroomsLevelId.INFINITE_FIELD, InfGrassChunkGenerator.class,
            BackroomsLevelId.LEVEL324, Level324ChunkGenerator.class
    );

    private final Function<BackroomsLevelId, World> worldLookup;
    private final LightLeaseRegistry lightLeaseRegistry;
    private final Logger logger;
    private final BiConsumer<Long, Runnable> delayedScheduler;
    private final Runnable shutdownAction;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public PaperSelfTest(Plugin plugin, LevelManager levelManager, LightLeaseRegistry lightLeaseRegistry) {
        this(
                Objects.requireNonNull(plugin, "plugin").getLogger(),
                Objects.requireNonNull(levelManager, "levelManager")::getWorld,
                lightLeaseRegistry,
                (delayTicks, task) -> Bukkit.getScheduler().runTaskLater(plugin, task, delayTicks),
                Bukkit::shutdown
        );
    }

    PaperSelfTest(
            Logger logger,
            Function<BackroomsLevelId, World> worldLookup,
            LightLeaseRegistry lightLeaseRegistry,
            BiConsumer<Long, Runnable> delayedScheduler,
            Runnable shutdownAction
    ) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.worldLookup = Objects.requireNonNull(worldLookup, "worldLookup");
        this.lightLeaseRegistry = Objects.requireNonNull(lightLeaseRegistry, "lightLeaseRegistry");
        this.delayedScheduler = Objects.requireNonNull(delayedScheduler, "delayedScheduler");
        this.shutdownAction = Objects.requireNonNull(shutdownAction, "shutdownAction");
    }

    public void runOnStartup() {
        run(true, null);
    }

    public void runInteractive(CommandSender sender) {
        Objects.requireNonNull(sender, "sender");
        run(false, sender::sendMessage);
    }

    public void run(boolean shutdownOnComplete, Consumer<String> feedback) {
        if (!running.compareAndSet(false, true)) {
            String busyMessage = "Self-test is already running.";
            logger.info(busyMessage);
            if (feedback != null) {
                feedback.accept(busyMessage);
            }
            return;
        }

        List<String> failures = new ArrayList<>();
        BlockKey acquiredProbeKey = null;
        boolean asyncStarted = false;

        try {
            for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
                World world = worldLookup.apply(level);
                if (world == null) {
                    failures.add("Missing world: " + level.worldKey() + " (" + level.bukkitWorldName() + ")");
                    continue;
                }
                String generatorError = verifyGenerator(level, world.getGenerator());
                if (generatorError != null) {
                    failures.add(generatorError);
                }
                if (world.getMinHeight() != level.minY()) {
                    failures.add(level.worldKey() + " minY expected=" + level.minY() + " actual=" + world.getMinHeight());
                }
                if (world.hasSkyLight() != level.hasSkylight()) {
                    failures.add(level.worldKey() + " hasSkylight expected=" + level.hasSkylight()
                            + " actual=" + world.hasSkyLight());
                }
                long fullTime = world.getFullTime();
                if (fullTime >= 24000L) {
                    failures.add(level.worldKey() + " fullTime expected < 24000, actual=" + fullTime);
                }
                try {
                    int cx = ((int) Math.floor(level.spawnPos().x())) >> 4;
                    int cz = ((int) Math.floor(level.spawnPos().z())) >> 4;
                    world.getChunkAt(cx, cz);
                } catch (RuntimeException ex) {
                    failures.add(level.worldKey() + " spawn chunk generation threw " + ex);
                }
            }

            World level0 = worldLookup.apply(BackroomsLevelId.LEVEL0);
            if (level0 == null) {
                finish(failures, shutdownOnComplete, feedback);
                return;
            }

            Block probeBlock = findDarkReplaceableBlock(level0, BackroomsLevelId.LEVEL0.spawnPos());
            if (probeBlock == null) {
                failures.add("Could not find replaceable dark block near Level 0 spawn for light probe");
                finish(failures, shutdownOnComplete, feedback);
                return;
            }

            int baselineLeases = lightLeaseRegistry.activeLeaseCount();
            BlockKey probeKey = BlockKey.of(probeBlock);
            boolean acquired = lightLeaseRegistry.acquire(probeKey, PROBE_OWNER, PROBE_LEVEL);
            if (!acquired) {
                failures.add("LightLeaseRegistry.acquire failed at " + probeKey);
                finish(failures, shutdownOnComplete, feedback);
                return;
            }
            acquiredProbeKey = probeKey;

            pollLightUp(probeBlock, probeKey, baselineLeases, 1, failures, shutdownOnComplete, feedback);
            asyncStarted = true;
        } catch (RuntimeException ex) {
            if (acquiredProbeKey != null) {
                lightLeaseRegistry.release(acquiredProbeKey, PROBE_OWNER);
            }
            failures.add("Self-test threw unexpected error: " + ex);
            finish(failures, shutdownOnComplete, feedback);
        } finally {
            if (!asyncStarted) {
                running.set(false);
            }
        }
    }

    static String verifyGenerator(BackroomsLevelId level, ChunkGenerator generator) {
        Class<? extends ChunkGenerator> expected = EXPECTED_GENERATORS.get(level);
        if (expected == null) {
            return null;
        }
        if (generator == null) {
            return level.worldKey() + " generator expected=" + expected.getName() + " actual=null";
        }
        if (!expected.isInstance(generator)) {
            return level.worldKey() + " generator expected=" + expected.getName()
                    + " actual=" + generator.getClass().getName();
        }
        return null;
    }

    boolean isRunning() {
        return running.get();
    }

    private void pollLightUp(
            Block probeBlock,
            BlockKey probeKey,
            int baselineLeases,
            int attempt,
            List<String> failures,
            boolean shutdownOnComplete,
            Consumer<String> feedback
    ) {
        delayedScheduler.accept(1L, () -> {
            try {
                int observed = probeBlock.getLightFromBlocks();
                if (observed == PROBE_LEVEL) {
                    lightLeaseRegistry.release(probeKey, PROBE_OWNER);
                    pollLightDown(probeBlock, probeKey, baselineLeases, 1, failures, shutdownOnComplete, feedback);
                    return;
                }
                if (attempt >= MAX_POLL_TICKS) {
                    failures.add("Light probe failed to reach " + PROBE_LEVEL + " at " + probeKey
                            + " after " + MAX_POLL_TICKS + " ticks (last=" + observed + ")");
                    lightLeaseRegistry.release(probeKey, PROBE_OWNER);
                    finish(failures, shutdownOnComplete, feedback);
                    return;
                }
                pollLightUp(probeBlock, probeKey, baselineLeases, attempt + 1, failures, shutdownOnComplete, feedback);
            } catch (RuntimeException ex) {
                failures.add("Light probe up-phase threw " + ex);
                lightLeaseRegistry.release(probeKey, PROBE_OWNER);
                finish(failures, shutdownOnComplete, feedback);
            }
        });
    }

    private void pollLightDown(
            Block probeBlock,
            BlockKey probeKey,
            int baselineLeases,
            int attempt,
            List<String> failures,
            boolean shutdownOnComplete,
            Consumer<String> feedback
    ) {
        delayedScheduler.accept(1L, () -> {
            try {
                int observed = probeBlock.getLightFromBlocks();
                if (observed == 0) {
                    int expectedLeases = shutdownOnComplete ? 0 : baselineLeases;
                    if (lightLeaseRegistry.activeLeaseCount() != expectedLeases) {
                        failures.add("activeLeaseCount expected " + expectedLeases
                                + " after probe release, actual=" + lightLeaseRegistry.activeLeaseCount());
                    }
                    finish(failures, shutdownOnComplete, feedback);
                    return;
                }
                if (attempt >= MAX_POLL_TICKS) {
                    failures.add("Light probe failed to return to 0 at " + probeKey
                            + " after " + MAX_POLL_TICKS + " ticks (last=" + observed + ")");
                    finish(failures, shutdownOnComplete, feedback);
                    return;
                }
                pollLightDown(probeBlock, probeKey, baselineLeases, attempt + 1, failures, shutdownOnComplete, feedback);
            } catch (RuntimeException ex) {
                failures.add("Light probe down-phase threw " + ex);
                lightLeaseRegistry.release(probeKey, PROBE_OWNER);
                finish(failures, shutdownOnComplete, feedback);
            }
        });
    }

    private void finish(List<String> failures, boolean shutdownOnComplete, Consumer<String> feedback) {
        running.set(false);
        String message;
        if (failures.isEmpty()) {
            message = "SELFTEST: PASS (all 6 Backrooms dimensions verified, light 0->12->0 confirmed)";
            logger.info(message);
        } else {
            message = "SELFTEST: FAIL — " + String.join("; ", failures);
            logger.severe(message);
        }
        if (feedback != null) {
            feedback.accept(message);
        }
        if (shutdownOnComplete) {
            shutdownAction.run();
        }
    }

    private static Block findDarkReplaceableBlock(World world, BackroomsLevelId.SpawnPos spawn) {
        int bx = (int) Math.floor(spawn.x());
        int by = (int) Math.floor(spawn.y());
        int bz = (int) Math.floor(spawn.z());
        for (int dy = 0; dy <= 3; dy++) {
            for (int dx : SEARCH_OFFSETS) {
                for (int dz : SEARCH_OFFSETS) {
                    Block candidate = world.getBlockAt(bx + dx, by + dy, bz + dz);
                    Material type = candidate.getType();
                    boolean isAir = type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR;
                    if (isAir && candidate.getLightFromBlocks() == 0) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }
}
