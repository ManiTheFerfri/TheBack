package com.theback.diagnostics;

import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.light.LightLeaseRegistry;
import com.theback.light.LightLeaseRegistry.BlockKey;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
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

    private final Plugin plugin;
    private final LevelManager levelManager;
    private final LightLeaseRegistry lightLeaseRegistry;
    private final Logger logger;

    public PaperSelfTest(Plugin plugin, LevelManager levelManager, LightLeaseRegistry lightLeaseRegistry) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.levelManager = Objects.requireNonNull(levelManager, "levelManager");
        this.lightLeaseRegistry = Objects.requireNonNull(lightLeaseRegistry, "lightLeaseRegistry");
        this.logger = plugin.getLogger();
    }

    public void runOnStartup() {
        run(true, null);
    }

    public void runInteractive(CommandSender sender) {
        Objects.requireNonNull(sender, "sender");
        run(false, sender::sendMessage);
    }

    public void run(boolean shutdownOnComplete, Consumer<String> feedback) {
        List<String> failures = new ArrayList<>();

        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            World world = levelManager.getWorld(level);
            if (world == null) {
                failures.add("Missing world: " + level.worldKey() + " (" + level.bukkitWorldName() + ")");
                continue;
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

        World level0 = levelManager.getWorld(BackroomsLevelId.LEVEL0);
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

        pollLightUp(probeBlock, probeKey, baselineLeases, 1, failures, shutdownOnComplete, feedback);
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
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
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
        }, 1L);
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
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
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
        }, 1L);
    }

    private void finish(List<String> failures, boolean shutdownOnComplete, Consumer<String> feedback) {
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
            Bukkit.shutdown();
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
