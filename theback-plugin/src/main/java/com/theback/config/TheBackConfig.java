package com.theback.config;

import com.theback.shader.WorldDayShaderChannel;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Immutable, validated plugin configuration matching PLAN.md Shared Contracts (C).
 * Boot-only {@code world.*} values are preserved across {@link #reload(FileConfiguration)}.
 */
public record TheBackConfig(
        WorldConfig world,
        GameplayConfig gameplay,
        ResourcePackConfig resourcePack,
        ShaderConfig shader,
        TransitionsConfig transitions,
        EventsConfig events,
        OverworldConfig overworld,
        MechanicsConfig mechanics,
        EntitiesConfig entities,
        DiagnosticsConfig diagnostics
) {
    // source-replay is permitted here for ParitySnapshotTest / config unit tests; TheBackPlugin rejects it at live startup.
    public static final Set<String> VALID_RNG_MODES = Set.of("parallel-deterministic", "source-replay");
    public static final String DEFAULT_WORLD_DAY_CROSS_VERSION = WorldDayShaderChannel.MODE_NATIVE_WORLDDAY;
    public static final Set<String> VALID_WORLD_DAY_CROSS_VERSION_MODES = Set.of(
            WorldDayShaderChannel.MODE_NATIVE_WORLDDAY,
            WorldDayShaderChannel.MODE_FALLBACK_WORLDTIME_NON_SUNLIT
    );
    private static final Logger LOGGER = Logger.getLogger(TheBackConfig.class.getName());
    private static final Pattern SHA1_HEX_PATTERN = Pattern.compile("^[0-9a-fA-F]{40}$");

    public TheBackConfig {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(gameplay, "gameplay");
        Objects.requireNonNull(resourcePack, "resourcePack");
        Objects.requireNonNull(shader, "shader");
        Objects.requireNonNull(transitions, "transitions");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(overworld, "overworld");
        Objects.requireNonNull(mechanics, "mechanics");
        Objects.requireNonNull(entities, "entities");
        Objects.requireNonNull(diagnostics, "diagnostics");
    }

    public TheBackConfig(
            WorldConfig world,
            GameplayConfig gameplay,
            ResourcePackConfig resourcePack,
            TransitionsConfig transitions,
            EventsConfig events,
            OverworldConfig overworld,
            MechanicsConfig mechanics,
            EntitiesConfig entities,
            DiagnosticsConfig diagnostics
    ) {
        this(
                world,
                gameplay,
                resourcePack,
                new ShaderConfig(DEFAULT_WORLD_DAY_CROSS_VERSION),
                transitions,
                events,
                overworld,
                mechanics,
                entities,
                diagnostics
        );
    }

    public record Level324Config(
            boolean fixRoadAlignment,
            boolean enableLevel1Entrance
    ) {}

    public record WorldConfig(
            int exitSpawnRadius,
            String rngMode,
            int macroCacheMaxSize,
            int macroCacheExpireMinutes,
            Level324Config level324
    ) {
        public WorldConfig {
            if (exitSpawnRadius <= 0) {
                throw new IllegalArgumentException("world.exit-spawn-radius must be > 0, got " + exitSpawnRadius);
            }
            if (rngMode == null || !VALID_RNG_MODES.contains(rngMode)) {
                throw new IllegalArgumentException(
                        "world.rng-mode must be one of " + VALID_RNG_MODES + ", got '" + rngMode + "'");
            }
            if (macroCacheMaxSize <= 0) {
                throw new IllegalArgumentException("world.macro-cache-max-size must be > 0, got " + macroCacheMaxSize);
            }
            if (macroCacheExpireMinutes <= 0) {
                throw new IllegalArgumentException(
                        "world.macro-cache-expire-minutes must be > 0, got " + macroCacheExpireMinutes);
            }
            Objects.requireNonNull(level324, "world.level324");
        }
    }

    public record GameplayConfig(boolean stuckInTheBackrooms) {}

    public record ResourcePackConfig(
            boolean enabled,
            boolean requirePack,
            String coreV1219PlusUrl,
            String coreV1219PlusSha1,
            String coreV1214To8Url,
            String coreV1214To8Sha1,
            String coreLegacyUrl,
            String coreLegacySha1,
            String betterModelUrl,
            String betterModelSha1,
            String betterModelLegacyUrl,
            String betterModelLegacySha1
    ) {
        public ResourcePackConfig {
            coreV1219PlusUrl = nonNullString(coreV1219PlusUrl);
            coreV1219PlusSha1 = validateSha1("resource-pack.core-v1-21-9-plus-sha1", coreV1219PlusSha1);
            coreV1214To8Url = nonNullString(coreV1214To8Url);
            coreV1214To8Sha1 = validateSha1("resource-pack.core-v1-21-4-to-8-sha1", coreV1214To8Sha1);
            coreLegacyUrl = nonNullString(coreLegacyUrl);
            coreLegacySha1 = validateSha1("resource-pack.core-legacy-sha1", coreLegacySha1);
            betterModelUrl = nonNullString(betterModelUrl);
            betterModelSha1 = validateSha1("resource-pack.bettermodel-sha1", betterModelSha1);
            betterModelLegacyUrl = nonNullString(betterModelLegacyUrl);
            betterModelLegacySha1 = validateSha1("resource-pack.bettermodel-legacy-sha1", betterModelLegacySha1);
        }

        private static String nonNullString(String value) {
            return value == null ? "" : value;
        }

        private static String validateSha1(String key, String value) {
            String normalized = nonNullString(value);
            if (!normalized.isEmpty() && !SHA1_HEX_PATTERN.matcher(normalized).matches()) {
                throw new IllegalArgumentException(key + " must be empty or 40 hex chars, got '" + normalized + "'");
            }
            return normalized;
        }
    }

    public record ShaderConfig(String worldDayCrossVersion) {
        public ShaderConfig {
            worldDayCrossVersion = normalizeWorldDayCrossVersion(worldDayCrossVersion, null);
        }
    }

    private static String normalizeWorldDayCrossVersion(String raw, Logger logger) {
        String candidate = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (VALID_WORLD_DAY_CROSS_VERSION_MODES.contains(candidate)) {
            return candidate;
        }
        if (logger != null) {
            logger.warning("Invalid shader.world-day-cross-version '" + raw
                    + "'; expected one of " + VALID_WORLD_DAY_CROSS_VERSION_MODES
                    + ". Defaulting to '" + DEFAULT_WORLD_DAY_CROSS_VERSION + "'.");
        }
        return DEFAULT_WORLD_DAY_CROSS_VERSION;
    }

    public record TransitionsConfig(
            boolean partyMode,
            boolean enableLevel1ToLevel324,
            boolean level324GreenWoolRamp
    ) {}

    public record EventsConfig(
            int initialDelayTicks,
            boolean level0PermanentBlackoutLatch
    ) {
        public EventsConfig {
            if (initialDelayTicks < 0) {
                throw new IllegalArgumentException(
                        "events.initial-delay-ticks must be >= 0, got " + initialDelayTicks);
            }
        }
    }

    public record OverworldConfig(boolean noteBlockCarrierGuard) {}

    public record MechanicsConfig(
            boolean staminaBackroomsOnly,
            boolean flashlightSwapOffhandToggle,
            int deathAutoRespawnTicks,
            int flickerActiveRadiusChunks
    ) {
        public MechanicsConfig {
            if (deathAutoRespawnTicks < 0) {
                throw new IllegalArgumentException(
                        "mechanics.death-auto-respawn-ticks must be >= 0, got " + deathAutoRespawnTicks);
            }
            if (flickerActiveRadiusChunks < 1) {
                throw new IllegalArgumentException(
                        "mechanics.flicker-active-radius-chunks must be >= 1, got " + flickerActiveRadiusChunks);
            }
        }
    }

    public record SkinWalkerConfig(
            boolean captureWithoutSvc,
            int requireMinPlayers
    ) {
        public SkinWalkerConfig {
            if (requireMinPlayers < 1) {
                throw new IllegalArgumentException(
                        "entities.skinwalker.require-min-players must be >= 1, got " + requireMinPlayers);
            }
        }
    }

    public record EntitiesConfig(SkinWalkerConfig skinWalker) {
        public EntitiesConfig {
            Objects.requireNonNull(skinWalker, "entities.skinwalker");
        }
    }

    public record DiagnosticsConfig(boolean selfTestOnStartup) {}

    public record ReloadResult(TheBackConfig config, List<String> restartRequiredWarnings) {
        public ReloadResult {
            Objects.requireNonNull(config, "config");
            restartRequiredWarnings = List.copyOf(Objects.requireNonNull(restartRequiredWarnings, "restartRequiredWarnings"));
        }
    }

    public static TheBackConfig load(FileConfiguration cfg) {
        return load(cfg, LOGGER);
    }

    public static TheBackConfig load(FileConfiguration cfg, Logger logger) {
        Objects.requireNonNull(cfg, "cfg");

        WorldConfig world = new WorldConfig(
                cfg.getInt("world.exit-spawn-radius", 300),
                cfg.getString("world.rng-mode", "parallel-deterministic"),
                cfg.getInt("world.macro-cache-max-size", 256),
                cfg.getInt("world.macro-cache-expire-minutes", 10),
                new Level324Config(
                        cfg.getBoolean("world.level324.fix-road-alignment", true),
                        cfg.getBoolean("world.level324.enable-level1-entrance", false)
                )
        );

        GameplayConfig gameplay = new GameplayConfig(
                cfg.getBoolean("gameplay.stuck-in-the-backrooms", false)
        );

        ResourcePackConfig resourcePack = new ResourcePackConfig(
                cfg.getBoolean("resource-pack.enabled", true),
                cfg.getBoolean("resource-pack.require-pack", true),
                cfg.getString("resource-pack.core-v1-21-9-plus-url", ""),
                cfg.getString("resource-pack.core-v1-21-9-plus-sha1", ""),
                cfg.getString("resource-pack.core-v1-21-4-to-8-url", ""),
                cfg.getString("resource-pack.core-v1-21-4-to-8-sha1", ""),
                cfg.getString("resource-pack.core-legacy-url", ""),
                cfg.getString("resource-pack.core-legacy-sha1", ""),
                cfg.getString("resource-pack.bettermodel-url", ""),
                cfg.getString("resource-pack.bettermodel-sha1", ""),
                cfg.getString("resource-pack.bettermodel-legacy-url", ""),
                cfg.getString("resource-pack.bettermodel-legacy-sha1", "")
        );

        ShaderConfig shader = new ShaderConfig(normalizeWorldDayCrossVersion(
                cfg.getString("shader.world-day-cross-version", DEFAULT_WORLD_DAY_CROSS_VERSION),
                logger
        ));

        TransitionsConfig transitions = new TransitionsConfig(
                cfg.getBoolean("transitions.party-mode", false),
                cfg.getBoolean("transitions.enable-level1-to-level324", false),
                cfg.getBoolean("transitions.level324-green-wool-ramp", false)
        );

        EventsConfig events = new EventsConfig(
                cfg.getInt("events.initial-delay-ticks", 1800),
                cfg.getBoolean("events.level0-permanent-blackout-latch", true)
        );

        OverworldConfig overworld = new OverworldConfig(
                cfg.getBoolean("overworld.note-block-carrier-guard", true)
        );

        MechanicsConfig mechanics = new MechanicsConfig(
                cfg.getBoolean("mechanics.stamina-backrooms-only", true),
                cfg.getBoolean("mechanics.flashlight-swap-offhand-toggle", true),
                cfg.getInt("mechanics.death-auto-respawn-ticks", 80),
                cfg.getInt("mechanics.flicker-active-radius-chunks", 6)
        );

        EntitiesConfig entities = new EntitiesConfig(
                new SkinWalkerConfig(
                        cfg.getBoolean("entities.skinwalker.capture-without-svc", true),
                        cfg.getInt("entities.skinwalker.require-min-players", 2)
                )
        );

        DiagnosticsConfig diagnostics = new DiagnosticsConfig(
                cfg.getBoolean("diagnostics.self-test-on-startup", false)
        );

        return new TheBackConfig(
                world,
                gameplay,
                resourcePack,
                shader,
                transitions,
                events,
                overworld,
                mechanics,
                entities,
                diagnostics
        );
    }

    /**
     * Hot-reloads all sections except boot-only {@code world.*} and {@code diagnostics.self-test-on-startup}.
     * Any changed boot-only key keeps its original boot value and is reported in
     * {@link ReloadResult#restartRequiredWarnings()}.
     */
    public ReloadResult reload(FileConfiguration cfg) {
        return reload(cfg, LOGGER);
    }

    /**
     * Hot-reloads all sections except boot-only {@code world.*} and {@code diagnostics.self-test-on-startup},
     * routing validation fallback warnings to {@code logger}.
     */
    public ReloadResult reload(FileConfiguration cfg, Logger logger) {
        TheBackConfig parsed = load(cfg, logger);
        List<String> warnings = new ArrayList<>();

        WorldConfig prevWorld = this.world;
        WorldConfig nextWorld = parsed.world;

        if (prevWorld.exitSpawnRadius() != nextWorld.exitSpawnRadius()) {
            warnings.add("world.exit-spawn-radius changed (" + prevWorld.exitSpawnRadius()
                    + " -> " + nextWorld.exitSpawnRadius() + "); restart required");
        }
        if (!prevWorld.rngMode().equals(nextWorld.rngMode())) {
            warnings.add("world.rng-mode changed (" + prevWorld.rngMode()
                    + " -> " + nextWorld.rngMode() + "); restart required");
        }
        if (prevWorld.macroCacheMaxSize() != nextWorld.macroCacheMaxSize()) {
            warnings.add("world.macro-cache-max-size changed (" + prevWorld.macroCacheMaxSize()
                    + " -> " + nextWorld.macroCacheMaxSize() + "); restart required");
        }
        if (prevWorld.macroCacheExpireMinutes() != nextWorld.macroCacheExpireMinutes()) {
            warnings.add("world.macro-cache-expire-minutes changed (" + prevWorld.macroCacheExpireMinutes()
                    + " -> " + nextWorld.macroCacheExpireMinutes() + "); restart required");
        }
        if (prevWorld.level324().fixRoadAlignment() != nextWorld.level324().fixRoadAlignment()) {
            warnings.add("world.level324.fix-road-alignment changed (" + prevWorld.level324().fixRoadAlignment()
                    + " -> " + nextWorld.level324().fixRoadAlignment() + "); restart required");
        }
        if (prevWorld.level324().enableLevel1Entrance() != nextWorld.level324().enableLevel1Entrance()) {
            warnings.add("world.level324.enable-level1-entrance changed (" + prevWorld.level324().enableLevel1Entrance()
                    + " -> " + nextWorld.level324().enableLevel1Entrance() + "); restart required");
        }
        if (this.diagnostics.selfTestOnStartup() != parsed.diagnostics.selfTestOnStartup()) {
            warnings.add("diagnostics.self-test-on-startup changed (" + this.diagnostics.selfTestOnStartup()
                    + " -> " + parsed.diagnostics.selfTestOnStartup() + "); restart required");
        }

        TheBackConfig merged = new TheBackConfig(
                prevWorld,
                parsed.gameplay,
                parsed.resourcePack,
                parsed.shader,
                parsed.transitions,
                parsed.events,
                parsed.overworld,
                parsed.mechanics,
                parsed.entities,
                this.diagnostics
        );
        return new ReloadResult(merged, warnings);
    }
}
