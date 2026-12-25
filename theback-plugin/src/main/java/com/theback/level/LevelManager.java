package com.theback.level;

import com.theback.config.TheBackConfig;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.TimeSkipEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Manages Backrooms world gamerules, fixed day-0 world time, {@code TimeSkipEvent} guards,
 * permanent Level 324 storm, and {@code stuck_in_the_backrooms} state.
 */
public final class LevelManager implements Listener {
    public static final NamespacedKey STUCK_PDC_KEY = new NamespacedKey("theback", "stuck_in_the_backrooms");
    public static final NamespacedKey STUCK_CONFIG_PDC_KEY = new NamespacedKey("theback", "stuck_in_the_backrooms_config");

    private final Logger logger;
    private final Set<UUID> resettingWorldTime = ConcurrentHashMap.newKeySet();
    private volatile boolean stuckInTheBackrooms;
    private volatile boolean lastConfigStuck;

    public LevelManager(Plugin plugin, TheBackConfig initialConfig) {
        this(Objects.requireNonNull(plugin, "plugin").getLogger(), initialConfig);
    }

    public LevelManager(Logger logger, TheBackConfig initialConfig) {
        this.logger = Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(initialConfig, "initialConfig");
        boolean initialStuck = initialConfig.gameplay().stuckInTheBackrooms();
        this.stuckInTheBackrooms = initialStuck;
        this.lastConfigStuck = initialStuck;
    }

    public static boolean isBackroomsWorld(World world) {
        return BackroomsLevelId.isBackroomsWorld(world);
    }

    /**
     * Applies Backrooms gamerules/time/weather to all currently loaded worlds
     * (handles both {@code POSTWORLD} and late registration cases).
     */
    public void configureLoadedWorlds() {
        for (World world : Bukkit.getWorlds()) {
            handleWorldLoaded(world);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onWorldLoad(WorldLoadEvent event) {
        handleWorldLoaded(event.getWorld());
    }

    private void handleWorldLoaded(World world) {
        Optional<BackroomsLevelId> opt = BackroomsLevelId.byWorld(world);
        if (opt.isEmpty()) {
            return;
        }
        BackroomsLevelId level = opt.get();
        if (level == BackroomsLevelId.OVERWORLD) {
            loadStuckFlagFromOverworld(world);
            return;
        }
        configureBackroomsWorld(world, level);
    }

    private void configureBackroomsWorld(World world, BackroomsLevelId level) {
        world.setGameRule(GameRules.ADVANCE_TIME, false);
        world.setGameRule(GameRules.SPAWN_MOBS, false);
        world.setGameRule(GameRules.ADVANCE_WEATHER, false);

        UUID uid = world.getUID();
        resettingWorldTime.add(uid);
        try {
            world.setFullTime(0L);
        } finally {
            resettingWorldTime.remove(uid);
        }

        if (level == BackroomsLevelId.LEVEL324) {
            world.setStorm(true);
            world.setThundering(true);
            world.setWeatherDuration(Integer.MAX_VALUE);
            world.setThunderDuration(Integer.MAX_VALUE);
        }

        logger.info("Configured Backrooms world " + level.worldKey() + " (" + world.getName()
                + ", minY=" + world.getMinHeight()
                + ", hasSkylight=" + world.hasSkyLight()
                + ", fullTime=" + world.getFullTime() + ")");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTimeSkip(TimeSkipEvent event) {
        World world = event.getWorld();
        if (!BackroomsLevelId.isBackroomsWorld(world)) {
            return;
        }
        if (resettingWorldTime.contains(world.getUID())) {
            return;
        }
        event.setCancelled(true);
    }

    public World getWorld(BackroomsLevelId level) {
        Objects.requireNonNull(level, "level");
        NamespacedKey key = level.namespacedKey();
        if (key != null) {
            World byKey = Bukkit.getWorld(key);
            if (byKey != null) {
                return byKey;
            }
        }
        return Bukkit.getWorld(level.bukkitWorldName());
    }

    public boolean isResettingWorldTime(UUID worldId) {
        return worldId != null && resettingWorldTime.contains(worldId);
    }

    public boolean isStuckInTheBackrooms() {
        return stuckInTheBackrooms;
    }

    public void setStuckInTheBackrooms(boolean stuck) {
        setStuckInTheBackrooms(stuck, getWorld(BackroomsLevelId.OVERWORLD));
    }

    public void setStuckInTheBackrooms(boolean stuck, World overworld) {
        this.stuckInTheBackrooms = stuck;
        if (overworld != null) {
            writeStuckPdc(overworld.getPersistentDataContainer(), stuck, this.lastConfigStuck);
        }
    }

    public void applyConfig(TheBackConfig config) {
        Objects.requireNonNull(config, "config");
        boolean nextStuck = config.gameplay().stuckInTheBackrooms();
        if (nextStuck != lastConfigStuck) {
            lastConfigStuck = nextStuck;
            setStuckInTheBackrooms(nextStuck);
        }
    }

    void applyConfig(TheBackConfig config, World overworld) {
        Objects.requireNonNull(config, "config");
        boolean nextStuck = config.gameplay().stuckInTheBackrooms();
        if (nextStuck != lastConfigStuck) {
            lastConfigStuck = nextStuck;
            setStuckInTheBackrooms(nextStuck, overworld);
        }
    }

    void loadStuckFlagFromOverworld(World overworld) {
        PersistentDataContainer pdc = overworld.getPersistentDataContainer();
        Byte storedOverride = pdc.get(STUCK_PDC_KEY, PersistentDataType.BYTE);
        Byte storedYaml = pdc.get(STUCK_CONFIG_PDC_KEY, PersistentDataType.BYTE);
        boolean currentYaml = this.lastConfigStuck;
        if (storedYaml != null && (storedYaml != 0) == currentYaml) {
            if (storedOverride != null) {
                this.stuckInTheBackrooms = storedOverride != 0;
            } else {
                this.stuckInTheBackrooms = currentYaml;
                pdc.set(STUCK_PDC_KEY, PersistentDataType.BYTE, toByte(currentYaml));
            }
            return;
        }
        this.stuckInTheBackrooms = currentYaml;
        writeStuckPdc(pdc, currentYaml, currentYaml);
    }

    private static void writeStuckPdc(PersistentDataContainer pdc, boolean stuckOverride, boolean configYaml) {
        pdc.set(STUCK_PDC_KEY, PersistentDataType.BYTE, toByte(stuckOverride));
        pdc.set(STUCK_CONFIG_PDC_KEY, PersistentDataType.BYTE, toByte(configYaml));
    }

    private static byte toByte(boolean value) {
        return (byte) (value ? 1 : 0);
    }
}
