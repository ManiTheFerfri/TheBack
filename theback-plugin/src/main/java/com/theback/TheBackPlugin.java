package com.theback;

import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import com.theback.carrier.DisplayChunkIndex;
import com.theback.carrier.NarrowPoleCollisionListener;
import com.theback.carrier.NoteBlockCarrierGuard;
import com.theback.carrier.NoteBlockProtectionListener;
import com.theback.command.CastToTheBackroomsCommand;
import com.theback.command.GimmeMyInventoryBackCommand;
import com.theback.command.LevelCommand;
import com.theback.command.SpbCommand;
import com.theback.compat.MultiPackDeliveryListener;
import com.theback.config.TheBackConfig;
import com.theback.cutscene.CutsceneManager;
import com.theback.datapack.DatapackInstaller;
import com.theback.diagnostics.PaperSelfTest;
import com.theback.flashlight.FlashlightManager;
import com.theback.flicker.FlickerEngine;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.light.LightLeaseRegistry;
import com.theback.nbt.StructureRepository;
import com.theback.session.PlayerDataDurabilityVerifier;
import com.theback.session.SessionLifecycleManager;
import com.theback.session.SessionStore;
import com.theback.shader.WorldDayShaderChannel;
import com.theback.worldgen.MacroCellCache;
import com.theback.worldgen.inffield.InfGrassChunkGenerator;
import com.theback.worldgen.level0.Level0ChunkGenerator;
import com.theback.worldgen.level0.Level0Synthesizer;
import com.theback.worldgen.level1.Level1ChunkGenerator;
import com.theback.worldgen.level1.Level1Synthesizer;
import com.theback.worldgen.level2.Level2ChunkGenerator;
import com.theback.worldgen.level2.Level2Synthesizer;
import com.theback.worldgen.level324.Level324ChunkGenerator;
import com.theback.worldgen.poolrooms.PoolroomsChunkGenerator;
import com.theback.worldgen.poolrooms.PoolroomsSynthesizer;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

public final class TheBackPlugin extends JavaPlugin {
    public static final long DEFAULT_WORLD_SEED = 0x5B2026L;

    private volatile TheBackConfig activeConfig;
    private Level0ChunkGenerator level0Generator;
    private Level1ChunkGenerator level1Generator;
    private Level2ChunkGenerator level2Generator;
    private PoolroomsChunkGenerator poolroomsGenerator;
    private InfGrassChunkGenerator infGrassGenerator;
    private Level324ChunkGenerator level324Generator;

    private LevelManager levelManager;
    private LightLeaseRegistry lightLeaseRegistry;
    private NoteBlockProtectionListener noteBlockProtectionListener;
    private NoteBlockCarrierGuard noteBlockCarrierGuard;
    private DisplayChunkIndex displayChunkIndex;
    private NarrowPoleCollisionListener narrowPoleCollisionListener;
    private WorldDayShaderChannel worldDayShaderChannel;
    private MultiPackDeliveryListener multiPackDeliveryListener;
    private SessionStore sessionStore;
    private SessionLifecycleManager sessionLifecycleManager;
    private FlashlightManager flashlightManager;
    private CutsceneManager cutsceneManager;
    private FlickerEngine flickerEngine;
    private PaperSelfTest paperSelfTest;

    @Override
    public void onEnable() {
        String version = getPluginMeta().getVersion();

        saveDefaultConfig();
        TheBackConfig config = TheBackConfig.load(getConfig());
        validateRuntimeRngMode(config.world().rngMode());
        this.activeConfig = config;

        String levelName = readServerProperty("level-name", "world");
        installBundledDatapack(levelName);

        long worldSeed = readConfiguredWorldSeed();
        TheBackConfig.WorldConfig worldCfg = config.world();
        int exitSpawnRadius = worldCfg.exitSpawnRadius();

        CarrierRegistry carrierRegistry = CarrierRegistry.loadBundled();
        StructureRepository structures = new StructureRepository(carrierRegistry);

        Level0Synthesizer level0Synth = new Level0Synthesizer(structures, carrierRegistry, worldSeed, exitSpawnRadius);
        Level1Synthesizer level1Synth = new Level1Synthesizer(
                structures,
                carrierRegistry,
                worldSeed,
                exitSpawnRadius,
                worldCfg.level324().enableLevel1Entrance()
        );
        Level2Synthesizer level2Synth = new Level2Synthesizer(structures, carrierRegistry, worldSeed);
        PoolroomsSynthesizer poolroomsSynth = new PoolroomsSynthesizer(
                structures,
                carrierRegistry,
                worldSeed,
                exitSpawnRadius
        );

        MacroCellCache sharedCache = new MacroCellCache(
                worldCfg.macroCacheMaxSize(),
                worldCfg.macroCacheExpireMinutes(),
                key -> switch (key.levelId()) {
                    case Level0Synthesizer.LEVEL_ID -> level0Synth.synthesize(key.mx(), key.mz());
                    case Level1Synthesizer.LEVEL_ID -> level1Synth.synthesize(key.mx(), key.mz());
                    case Level2Synthesizer.LEVEL_ID -> level2Synth.synthesizeStrip(key.mz());
                    case PoolroomsSynthesizer.LEVEL_ID -> poolroomsSynth.synthesize(key.mx(), key.mz());
                    default -> throw new IllegalArgumentException("Unknown macro cell levelId: " + key.levelId());
                }
        );

        this.level0Generator = new Level0ChunkGenerator(level0Synth, carrierRegistry, sharedCache);
        this.level1Generator = new Level1ChunkGenerator(level1Synth, carrierRegistry, sharedCache);
        this.level2Generator = new Level2ChunkGenerator(level2Synth, carrierRegistry, sharedCache);
        this.poolroomsGenerator = new PoolroomsChunkGenerator(poolroomsSynth, carrierRegistry, sharedCache);
        this.infGrassGenerator = new InfGrassChunkGenerator(structures, carrierRegistry, worldSeed, exitSpawnRadius);
        this.level324Generator = new Level324ChunkGenerator(
                structures,
                carrierRegistry,
                worldSeed,
                worldCfg.level324().fixRoadAlignment()
        );

        this.levelManager = new LevelManager(this, config);
        this.lightLeaseRegistry = new LightLeaseRegistry();
        this.noteBlockProtectionListener = new NoteBlockProtectionListener(
                this,
                carrierRegistry,
                BackroomsLevelId::isBackroomsWorld
        );
        this.noteBlockCarrierGuard = new NoteBlockCarrierGuard(
                this,
                carrierRegistry,
                BackroomsLevelId::isBackroomsWorld,
                config.overworld().noteBlockCarrierGuard()
        );
        this.displayChunkIndex = new DisplayChunkIndex(
                carrierRegistry,
                BackroomsLevelId::isBackroomsWorld,
                this::propsForChunk
        );
        this.narrowPoleCollisionListener = new NarrowPoleCollisionListener(
                displayChunkIndex,
                BackroomsLevelId::isBackroomsWorld
        );
        this.worldDayShaderChannel = new WorldDayShaderChannel(
                this,
                WorldDayShaderChannel.MODE_NATIVE_WORLDDAY
        );
        this.multiPackDeliveryListener = new MultiPackDeliveryListener(
                this,
                config.resourcePack()
        );
        Path sessionsDir = getDataFolder().toPath().resolve("sessions");
        this.sessionStore = new SessionStore(sessionsDir, getLogger());
        Path playerdataDir = getServer().getWorldContainer().toPath().resolve(levelName).resolve("playerdata");
        PlayerDataDurabilityVerifier durabilityVerifier = new PlayerDataDurabilityVerifier(playerdataDir, getLogger());
        this.sessionLifecycleManager = new SessionLifecycleManager(
                this,
                sessionStore,
                durabilityVerifier,
                levelManager
        );
        AtomicReference<CutsceneManager> cutsceneManagerRef = new AtomicReference<>();
        this.flashlightManager = new FlashlightManager(
                lightLeaseRegistry,
                worldDayShaderChannel,
                uuid -> {
                    CutsceneManager cm = cutsceneManagerRef.get();
                    if (cm != null && cm.isInCutscene(uuid)) {
                        return true;
                    }
                    if (sessionLifecycleManager.isEnteringFall(uuid)) {
                        return true;
                    }
                    Player player = Bukkit.getPlayer(uuid);
                    boolean inBackroomsWorld = player != null && BackroomsLevelId.isBackroomsWorld(player.getWorld());
                    return sessionLifecycleManager.isQuarantined(uuid, inBackroomsWorld);
                },
                config.mechanics().flashlightSwapOffhandToggle()
        );
        this.cutsceneManager = new CutsceneManager(
                this,
                sessionLifecycleManager,
                sessionStore,
                durabilityVerifier,
                worldDayShaderChannel,
                flashlightManager,
                levelManager
        );
        cutsceneManagerRef.set(this.cutsceneManager);
        this.flickerEngine = new FlickerEngine(
                carrierRegistry,
                lightLeaseRegistry,
                worldDayShaderChannel,
                config
        );
        this.paperSelfTest = new PaperSelfTest(this, levelManager, lightLeaseRegistry);

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(levelManager, this);
        pm.registerEvents(lightLeaseRegistry, this);
        pm.registerEvents(noteBlockProtectionListener, this);
        pm.registerEvents(noteBlockCarrierGuard, this);
        pm.registerEvents(displayChunkIndex, this);
        pm.registerEvents(narrowPoleCollisionListener, this);
        pm.registerEvents(worldDayShaderChannel, this);
        pm.registerEvents(multiPackDeliveryListener, this);
        pm.registerEvents(sessionLifecycleManager, this);
        pm.registerEvents(cutsceneManager, this);
        pm.registerEvents(flashlightManager, this);
        pm.registerEvents(flickerEngine, this);

        levelManager.configureLoadedWorlds();

        worldDayShaderChannel.startHeartbeat(this);
        flashlightManager.startTask(this);
        cutsceneManager.startTask(this);
        flickerEngine.startTask(this);

        SpbCommand spbCommand = new SpbCommand(
                version,
                levelManager,
                lightLeaseRegistry,
                () -> activeConfig,
                this::reloadActiveConfig,
                paperSelfTest::runInteractive,
                player -> {
                    if (sessionLifecycleManager.hasSession(player.getUniqueId())) {
                        return sessionLifecycleManager.escapeToOverworld(player, levelManager.isStuckInTheBackrooms());
                    }
                    World overworld = levelManager.getWorld(BackroomsLevelId.OVERWORLD);
                    return overworld != null && player.teleport(overworld.getSpawnLocation());
                },
                player -> cutsceneManager.isInCutscene(player.getUniqueId())
                        || sessionLifecycleManager.isEnteringFall(player.getUniqueId())
        );
        registerCommand("spb", "TheBack administrative and utility command", spbCommand);
        registerCommand("level", "Teleport to a Backrooms level spawn", new LevelCommand(levelManager));
        registerCommand(
                GimmeMyInventoryBackCommand.COMMAND_NAME,
                "Restore Backrooms stashed player inventories",
                new GimmeMyInventoryBackCommand(sessionLifecycleManager, cutsceneManager::cancelForAdminRestore)
        );
        registerCommand(
                CastToTheBackroomsCommand.COMMAND_NAME,
                "Cast player(s) into the Backrooms cutscene",
                new CastToTheBackroomsCommand(cutsceneManager)
        );

        if (config.diagnostics().selfTestOnStartup()) {
            pm.registerEvents(new Listener() {
                @EventHandler(priority = EventPriority.MONITOR)
                public void onServerLoad(ServerLoadEvent event) {
                    paperSelfTest.runOnStartup();
                }
            }, this);
        }

        getLogger().info("TheBack v" + version + " enabled (seed=" + worldSeed
                + ", rngMode=" + worldCfg.rngMode()
                + ", carriers=" + carrierRegistry.runtimeStateCount()
                + ") — GPL-3.0 port of SP-Backrooms Revamped (credits: SpacePotato/SpacePotatoee, Herr Chaos, MetaOne).");
    }

    @Override
    public void onDisable() {
        if (worldDayShaderChannel != null) {
            worldDayShaderChannel.stopHeartbeat();
        }
        if (cutsceneManager != null) {
            cutsceneManager.cancelAndCleanupAll();
        }
        if (flashlightManager != null) {
            flashlightManager.stopTask();
        }
        if (flickerEngine != null) {
            flickerEngine.stopTask();
        }
        if (sessionStore != null) {
            sessionStore.flushAll();
        }
        if (lightLeaseRegistry != null) {
            lightLeaseRegistry.clearAll();
        }
        String version = getPluginMeta().getVersion();
        getLogger().info("TheBack v" + version + " disabled.");
    }

    @Override
    public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) {
        ChunkGenerator byId = matchGenerator(id);
        if (byId != null) {
            return byId;
        }
        return matchGenerator(worldName);
    }

    private ChunkGenerator matchGenerator(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("theback:")) {
            normalized = normalized.substring("theback:".length());
        }
        return switch (normalized) {
            case "level0", "world_theback_level0" -> level0Generator;
            case "level1", "world_theback_level1" -> level1Generator;
            case "level2", "world_theback_level2" -> level2Generator;
            case "poolrooms", "world_theback_poolrooms" -> poolroomsGenerator;
            case "inf_grass", "infinite_field", "world_theback_infinite_field" -> infGrassGenerator;
            case "level324", "world_theback_level324" -> level324Generator;
            default -> null;
        };
    }

    private List<PropEntry> propsForChunk(World world, DisplayChunkIndex.ChunkPos pos) {
        Optional<BackroomsLevelId> opt = BackroomsLevelId.byWorld(world);
        if (opt.isEmpty()) {
            return List.of();
        }
        int cx = pos.chunkX();
        int cz = pos.chunkZ();
        return switch (opt.get()) {
            case LEVEL0 -> level0Generator.propsForChunk(cx, cz);
            case LEVEL1 -> level1Generator.propsForChunk(cx, cz);
            case LEVEL2 -> level2Generator.propsForChunk(cx, cz);
            case POOLROOMS -> poolroomsGenerator.propsForChunk(cx, cz);
            case INFINITE_FIELD -> infGrassGenerator.propsForChunk(cx, cz);
            case LEVEL324 -> level324Generator.propsForChunk(cx, cz);
            case OVERWORLD -> List.of();
        };
    }

    static void validateRuntimeRngMode(String rngMode) {
        if ("source-replay".equals(rngMode)) {
            throw new IllegalStateException(
                    "world.rng-mode: source-replay is supported only by ParitySnapshotTest; "
                            + "live Paper servers must use parallel-deterministic");
        }
    }

    private TheBackConfig.ReloadResult reloadActiveConfig() {
        reloadConfig();
        TheBackConfig.ReloadResult result = activeConfig.reload(getConfig());
        this.activeConfig = result.config();
        noteBlockCarrierGuard.setEnabled(activeConfig.overworld().noteBlockCarrierGuard());
        levelManager.applyConfig(activeConfig);
        multiPackDeliveryListener.applyConfig(activeConfig.resourcePack());
        flashlightManager.applyConfig(activeConfig.mechanics());
        flickerEngine.applyConfig(activeConfig);
        return result;
    }

    private void installBundledDatapack(String levelName) {
        Path worldContainer = getServer().getWorldContainer().toPath();
        Path datapacksDir = worldContainer.resolve(levelName).resolve("datapacks");
        try {
            boolean installed = DatapackInstaller.ensureInstalled(datapacksDir);
            if (installed) {
                getLogger().info("Installed/updated bundled datapack at "
                        + datapacksDir.resolve(DatapackInstaller.DATAPACK_FOLDER_NAME));
            }
        } catch (IOException ex) {
            getLogger().log(Level.SEVERE, "Failed to install bundled datapack into " + datapacksDir, ex);
        }
    }

    private long readConfiguredWorldSeed() {
        String raw = readServerProperty("level-seed", "");
        if (raw == null || raw.isBlank()) {
            return DEFAULT_WORLD_SEED;
        }
        String trimmed = raw.trim();
        try {
            long parsed = Long.parseLong(trimmed);
            return parsed != 0L ? parsed : DEFAULT_WORLD_SEED;
        } catch (NumberFormatException ignored) {
            return trimmed.hashCode();
        }
    }

    private String readServerProperty(String key, String fallback) {
        Path propsPath = Path.of("server.properties");
        if (!Files.isRegularFile(propsPath)) {
            return fallback;
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(propsPath)) {
            props.load(in);
            String value = props.getProperty(key);
            return (value == null || value.isBlank()) ? fallback : value.trim();
        } catch (IOException ignored) {
            return fallback;
        }
    }
}
