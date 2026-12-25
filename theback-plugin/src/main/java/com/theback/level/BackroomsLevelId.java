package com.theback.level;

import com.theback.worldgen.RngSource;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Canonical metadata for all 6 Backrooms dimensions plus the Overworld representation,
 * matching upstream {@code BackroomsLevels} and {@code docs/plans/PLAN.md}.
 */
public enum BackroomsLevelId {
    LEVEL0(
            "level0",
            "theback:level0",
            "world_theback_level0",
            new SpawnPos(0.0, 21.0, 0.0),
            1,
            true,
            false,
            0,
            false,
            1000,
            1500
    ),
    LEVEL1(
            "level1",
            "theback:level1",
            "world_theback_level1",
            new SpawnPos(6.0, 22.0, 3.0),
            2,
            true,
            false,
            0,
            false,
            1000,
            1600
    ),
    LEVEL2(
            "level2",
            "theback:level2",
            "world_theback_level2",
            new SpawnPos(0.5, 20.0, 8.0),
            3,
            true,
            false,
            0,
            false,
            500,
            800
    ),
    POOLROOMS(
            "poolrooms",
            "theback:poolrooms",
            "world_theback_poolrooms",
            new SpawnPos(16.0, 106.0, 16.0),
            4,
            false,
            true,
            -64,
            true,
            800,
            1000
    ),
    INFINITE_FIELD(
            "inf_grass",
            "theback:infinite_field",
            "world_theback_infinite_field",
            new SpawnPos(0.0, 31.0, 0.0),
            5,
            false,
            true,
            0,
            true,
            1000,
            1200
    ),
    LEVEL324(
            "level324",
            "theback:level324",
            "world_theback_level324",
            new SpawnPos(52.0, 65.0, 21.0),
            6,
            true,
            false,
            -16,
            true,
            1000,
            1200
    ),
    OVERWORLD(
            "overworld",
            "minecraft:overworld",
            "world",
            new SpawnPos(0.0, 200.0, 0.0),
            0,
            true,
            false,
            -64,
            true,
            0,
            0
    );

    public record SpawnPos(double x, double y, double z) {
        public Location toLocation(World world, float yaw, float pitch) {
            return new Location(Objects.requireNonNull(world, "world"), x, y, z, yaw, pitch);
        }
    }

    private static final List<BackroomsLevelId> BACKROOMS_ONLY = List.of(
            LEVEL0, LEVEL1, LEVEL2, POOLROOMS, INFINITE_FIELD, LEVEL324
    );
    private static final Map<String, BackroomsLevelId> BY_LEVEL_ID = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(BackroomsLevelId::levelId, Function.identity()));
    private static final Map<String, BackroomsLevelId> BY_WORLD_KEY = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(BackroomsLevelId::worldKey, Function.identity()));
    private static final Map<String, BackroomsLevelId> BY_BUKKIT_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(BackroomsLevelId::bukkitWorldName, Function.identity()));

    private final String levelId;
    private final String worldKey;
    private final String bukkitWorldName;
    private final SpawnPos spawnPos;
    private final int worldDayLevelId;
    private final boolean allowsTorch;
    private final boolean hasVanillaLighting;
    private final int minY;
    private final boolean hasSkylight;
    private final int eventDelayMinInclusive;
    private final int eventDelayMaxExclusive;

    BackroomsLevelId(
            String levelId,
            String worldKey,
            String bukkitWorldName,
            SpawnPos spawnPos,
            int worldDayLevelId,
            boolean allowsTorch,
            boolean hasVanillaLighting,
            int minY,
            boolean hasSkylight,
            int eventDelayMinInclusive,
            int eventDelayMaxExclusive
    ) {
        this.levelId = levelId;
        this.worldKey = worldKey;
        this.bukkitWorldName = bukkitWorldName;
        this.spawnPos = spawnPos;
        this.worldDayLevelId = worldDayLevelId;
        this.allowsTorch = allowsTorch;
        this.hasVanillaLighting = hasVanillaLighting;
        this.minY = minY;
        this.hasSkylight = hasSkylight;
        this.eventDelayMinInclusive = eventDelayMinInclusive;
        this.eventDelayMaxExclusive = eventDelayMaxExclusive;
    }

    public String levelId() {
        return levelId;
    }

    public String worldKey() {
        return worldKey;
    }

    public String bukkitWorldName() {
        return bukkitWorldName;
    }

    public NamespacedKey namespacedKey() {
        return NamespacedKey.fromString(worldKey);
    }

    public SpawnPos spawnPos() {
        return spawnPos;
    }

    public int worldDayLevelId() {
        return worldDayLevelId;
    }

    public boolean allowsTorch() {
        return allowsTorch;
    }

    public boolean hasVanillaLighting() {
        return hasVanillaLighting;
    }

    public int minY() {
        return minY;
    }

    public boolean hasSkylight() {
        return hasSkylight;
    }

    public int eventDelayMinInclusive() {
        return eventDelayMinInclusive;
    }

    public int eventDelayMaxExclusive() {
        return eventDelayMaxExclusive;
    }

    public boolean isBackrooms() {
        return this != OVERWORLD;
    }

    public int nextEventDelay(Random random) {
        if (this == OVERWORLD) {
            return 0;
        }
        Objects.requireNonNull(random, "random");
        return random.nextInt(eventDelayMinInclusive, eventDelayMaxExclusive);
    }

    public int nextEventDelay(RngSource rng) {
        if (this == OVERWORLD) {
            return 0;
        }
        Objects.requireNonNull(rng, "rng");
        return rng.nextIntExclusive(eventDelayMinInclusive, eventDelayMaxExclusive);
    }

    public static Optional<BackroomsLevelId> byLevelId(String levelId) {
        if (levelId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_LEVEL_ID.get(levelId));
    }

    public static Optional<BackroomsLevelId> byWorldKey(String worldKey) {
        if (worldKey == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_WORLD_KEY.get(worldKey));
    }

    public static Optional<BackroomsLevelId> byWorld(World world) {
        if (world == null) {
            return Optional.empty();
        }
        NamespacedKey key = world.getKey();
        if (key != null) {
            BackroomsLevelId match = BY_WORLD_KEY.get(key.asString());
            if (match != null) {
                return Optional.of(match);
            }
        }
        return Optional.ofNullable(BY_BUKKIT_NAME.get(world.getName()));
    }

    public static boolean isBackroomsWorld(World world) {
        return byWorld(world).map(BackroomsLevelId::isBackrooms).orElse(false);
    }

    public static List<BackroomsLevelId> allBackroomsLevels() {
        return BACKROOMS_ONLY;
    }
}
