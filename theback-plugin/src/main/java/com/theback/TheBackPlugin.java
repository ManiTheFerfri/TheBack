package com.theback;

import com.theback.audio.AmbienceScheduler;
import com.theback.audio.SoundCatalog;
import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import com.theback.carrier.DisplayChunkIndex;
import com.theback.carrier.NarrowPoleCollisionListener;
import com.theback.carrier.NoteBlockCarrierGuard;
import com.theback.carrier.NoteBlockProtectionListener;
import com.theback.command.BackroomsEventCommand;
import com.theback.command.CastToTheBackroomsCommand;
import com.theback.command.GimmeMyInventoryBackCommand;
import com.theback.command.LevelCommand;
import com.theback.command.SkinwalkerCommand;
import com.theback.command.SpbCommand;
import com.theback.compat.MultiPackDeliveryListener;
import com.theback.compat.ResourcePackStatusListener;
import com.theback.compat.svc.SvcBootstrap;
import com.theback.compat.svc.SvcBridge;
import com.theback.config.TheBackConfig;
import com.theback.cutscene.CutsceneManager;
import com.theback.datapack.DatapackInstaller;
import com.theback.diagnostics.PaperSelfTest;
import com.theback.entity.skinwalker.SkinWalkerManager;
import com.theback.entity.smiler.SmilerManager;
import com.theback.entity.walker.WalkerController;
import com.theback.events.WorldEventScheduler;
import com.theback.flashlight.FlashlightManager;
import com.theback.flicker.FlickerEngine;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.light.LightLeaseRegistry;
import com.theback.mechanics.BackroomsItems;
import com.theback.mechanics.CrateLootTable;
import com.theback.mechanics.CrateStore;
import com.theback.mechanics.FootstepManager;
import com.theback.mechanics.MovementAndHazardListener;
import com.theback.mechanics.PlayerMechanicsState;
import com.theback.mechanics.StaminaController;
import com.theback.mechanics.VisibilityTracker;
import com.theback.nbt.StructureRepository;
import com.theback.session.PlayerDataDurabilityVerifier;
import com.theback.session.SessionLifecycleManager;
import com.theback.session.SessionStore;
import com.theback.shader.PlayerShaderState;
import com.theback.shader.WorldDayShaderChannel;
import com.theback.transitions.DeathAndVoidListener;
import com.theback.transitions.TransitionService;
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
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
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
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

public final class TheBackPlugin extends JavaPlugin {
    public static final long DEFAULT_WORLD_SEED = 0x5B2026L;

    private volatile TheBackConfig activeConfig;
    private MacroCellCache macroCellCache;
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
    private ResourcePackStatusListener resourcePackStatusListener;
    private SessionStore sessionStore;
    private SessionLifecycleManager sessionLifecycleManager;
    private FlashlightManager flashlightManager;
    private CutsceneManager cutsceneManager;
    private FlickerEngine flickerEngine;
    private WorldEventScheduler worldEventScheduler;
    private StaminaController staminaController;
    private MovementAndHazardListener movementAndHazardListener;
    private VisibilityTracker visibilityTracker;
    private FootstepManager footstepManager;
    private BackroomsItems backroomsItems;
    private CrateStore crateStore;
    private AmbienceScheduler ambienceScheduler;
    private TransitionService transitionService;
    private DeathAndVoidListener deathAndVoidListener;
    private SvcBridge.DelegatingSvcBridge svcBridge;
    private SmilerManager smilerManager;
    private SkinWalkerManager skinWalkerManager;
    private WalkerController walkerController;
    private PaperSelfTest paperSelfTest;

    @Override
    public void onEnable() {
        String version = getPluginMeta().getVersion();

        saveDefaultConfig();
        TheBackConfig config = TheBackConfig.load(getConfig(), getLogger());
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

        this.macroCellCache = new MacroCellCache(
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

        this.level0Generator = new Level0ChunkGenerator(level0Synth, carrierRegistry, this.macroCellCache);
        this.level1Generator = new Level1ChunkGenerator(level1Synth, carrierRegistry, this.macroCellCache);
        this.level2Generator = new Level2ChunkGenerator(level2Synth, carrierRegistry, this.macroCellCache);
        this.poolroomsGenerator = new PoolroomsChunkGenerator(poolroomsSynth, carrierRegistry, this.macroCellCache);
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
                config.shader().worldDayCrossVersion()
        );
        this.multiPackDeliveryListener = new MultiPackDeliveryListener(
                this,
                config.resourcePack()
        );
        this.resourcePackStatusListener = new ResourcePackStatusListener(
                this,
                config.resourcePack()
        );
        this.multiPackDeliveryListener.setOfferPolicyListener(this.resourcePackStatusListener::recordOfferPolicy);
        Path sessionsDir = getDataFolder().toPath().resolve("sessions");
        this.sessionStore = new SessionStore(sessionsDir, getLogger());
        Path playerdataDir = resolvePlayerdataDir(
                getServer().getWorldContainer().toPath(),
                levelName,
                levelManager.getWorld(BackroomsLevelId.OVERWORLD)
        );
        PlayerDataDurabilityVerifier durabilityVerifier = new PlayerDataDurabilityVerifier(playerdataDir, getLogger());
        this.sessionLifecycleManager = new SessionLifecycleManager(
                this,
                sessionStore,
                durabilityVerifier,
                levelManager
        );
        AtomicReference<CutsceneManager> cutsceneManagerRef = new AtomicReference<>();
        AtomicReference<SkinWalkerManager> skinWalkerManagerRef = new AtomicReference<>();
        this.flashlightManager = new FlashlightManager(
                lightLeaseRegistry,
                worldDayShaderChannel,
                uuid -> {
                    CutsceneManager cm = cutsceneManagerRef.get();
                    if (cm != null && cm.isInCutscene(uuid)) {
                        return true;
                    }
                    SkinWalkerManager sw = skinWalkerManagerRef.get();
                    if (sw != null && sw.isPlayerCaptured(uuid)) {
                        return true;
                    }
                    DeathAndVoidListener dv = this.deathAndVoidListener;
                    if (dv != null && dv.isInNoEscapeSequence(uuid)) {
                        return true;
                    }
                    PlayerShaderState shaderState = worldDayShaderChannel.stateFor(uuid);
                    if (shaderState != null && shaderState.overlayState() != 0 && shaderState.overlayState() != 6) {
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

        SoundCatalog soundCatalog = SoundCatalog.loadBundled();
        Map<UUID, PlayerMechanicsState> mechanicsStates = new ConcurrentHashMap<>();
        AtomicReference<DeathAndVoidListener> deathAndVoidListenerRef = new AtomicReference<>();

        this.worldEventScheduler = new WorldEventScheduler(
                levelManager,
                flickerEngine,
                worldDayShaderChannel,
                config.events().initialDelayTicks(),
                config.events().level0PermanentBlackoutLatch()
        );
        this.worldEventScheduler.applyConfig(config);
        worldDayShaderChannel.setPoolroomsTimeSupplier(worldEventScheduler::getPoolroomsVisualTimeOfDay);

        this.staminaController = new StaminaController(
                mechanicsStates,
                config,
                uuid -> {
                    CutsceneManager cm = cutsceneManagerRef.get();
                    DeathAndVoidListener dv = deathAndVoidListenerRef.get();
                    SkinWalkerManager sw = skinWalkerManagerRef.get();
                    return (cm != null && cm.isInCutscene(uuid))
                            || sessionLifecycleManager.isEnteringFall(uuid)
                            || flashlightManager.isWetMessageActive(uuid)
                            || (dv != null && dv.isInNoEscapeSequence(uuid))
                            || (sw != null && sw.isPlayerCaptured(uuid));
                }
        );
        this.movementAndHazardListener = new MovementAndHazardListener(
                carrierRegistry,
                worldEventScheduler::isPoolroomsNoon,
                getLogger()
        );
        this.visibilityTracker = new VisibilityTracker(mechanicsStates);
        this.footstepManager = FootstepManager.loadBundled(carrierRegistry, displayChunkIndex::getUpstreamBlockId);
        this.backroomsItems = new BackroomsItems();
        CrateLootTable crateLootTable = CrateLootTable.loadBundled();
        this.crateStore = new CrateStore(this, carrierRegistry, crateLootTable);

        AmbienceScheduler.AmbienceContext ambienceContext = new AmbienceScheduler.AmbienceContext() {
            @Override
            public boolean isInCutscene(UUID playerId) {
                CutsceneManager cm = cutsceneManagerRef.get();
                return cm != null && cm.isInCutscene(playerId);
            }

            @Override
            public int overlayState(UUID playerId) {
                PlayerShaderState state = worldDayShaderChannel.stateFor(playerId);
                return state != null ? state.overlayState() : 0;
            }

            @Override
            public LightState lightState(BackroomsLevelId level) {
                return flickerEngine.getLightState(level);
            }

            @Override
            public boolean isLevel2Warping() {
                return worldEventScheduler.isLevel2Warping();
            }

            @Override
            public float warpAngle(UUID playerId) {
                PlayerShaderState state = worldDayShaderChannel.stateFor(playerId);
                return state != null ? state.warpAngle() : 0.0f;
            }

            @Override
            public boolean isPoolroomsNoon() {
                return worldEventScheduler.isPoolroomsNoon();
            }

            @Override
            public float glitchTimer(UUID playerId) {
                PlayerShaderState state = worldDayShaderChannel.stateFor(playerId);
                return state != null ? state.glitchTimer() : 0.0f;
            }

            @Override
            public AmbienceScheduler.Vec3 nearestFluorescentCenter(
                    BackroomsLevelId level, double px, double py, double pz, double maxDist) {
                return AmbienceScheduler.findNearestFluorescentCenter(flickerEngine, level, px, py, pz, maxDist);
            }

            @Override
            public AmbienceScheduler.Vec3 nearestFluorescent2Center(
                    BackroomsLevelId level, double px, double py, double pz, double maxDist) {
                return AmbienceScheduler.findNearestFluorescent2Center(flickerEngine, level, px, py, pz, maxDist);
            }

            @Override
            public AmbienceScheduler.Vec3 nearestEmergencyAlarmCenter(
                    BackroomsLevelId level, double px, double py, double pz, double maxDist) {
                return AmbienceScheduler.findNearestEmergencyAlarmCenter(flickerEngine, level, px, py, pz, maxDist);
            }

            @Override
            public AmbienceScheduler.Vec3 activeSkinwalkerChasePos(
                    BackroomsLevelId level, double px, double py, double pz) {
                SkinWalkerManager sw = skinWalkerManagerRef.get();
                return sw != null ? sw.getActiveChasePosition(level) : null;
            }
        };
        this.ambienceScheduler = new AmbienceScheduler(soundCatalog, ambienceContext);

        this.transitionService = new TransitionService(
                this,
                levelManager,
                sessionLifecycleManager,
                worldDayShaderChannel,
                carrierRegistry,
                () -> activeConfig,
                uuid -> {
                    CutsceneManager cm = cutsceneManagerRef.get();
                    DeathAndVoidListener dv = deathAndVoidListenerRef.get();
                    SkinWalkerManager sw = skinWalkerManagerRef.get();
                    return (cm != null && cm.isInCutscene(uuid))
                            || sessionLifecycleManager.isEnteringFall(uuid)
                            || (dv != null && dv.isInNoEscapeSequence(uuid))
                            || (sw != null && sw.isPlayerCaptured(uuid));
                }
        );
        this.deathAndVoidListener = new DeathAndVoidListener(
                this,
                levelManager,
                worldDayShaderChannel,
                () -> activeConfig
        );
        deathAndVoidListenerRef.set(this.deathAndVoidListener);

        PluginManager pm = getServer().getPluginManager();
        this.svcBridge = new SvcBridge.DelegatingSvcBridge();
        this.cutsceneManager.setSvcBridge(this.svcBridge);
        if (pm.isPluginEnabled("voicechat")) {
            attachSvcBridge();
        }
        pm.registerEvents(new Listener() {
            @EventHandler
            public void onPluginEnable(PluginEnableEvent event) {
                if ("voicechat".equals(event.getPlugin().getName())
                        && svcBridge.getDelegate() == SvcBridge.NOOP) {
                    attachSvcBridge();
                }
            }

            @EventHandler
            public void onPluginDisable(PluginDisableEvent event) {
                if ("voicechat".equals(event.getPlugin().getName())) {
                    svcBridge.shutdown();
                    svcBridge.clearDelegate();
                }
            }
        }, this);

        this.smilerManager = new SmilerManager(
                flashlightManager,
                flickerEngine,
                worldDayShaderChannel,
                getLogger()
        );
        this.worldEventScheduler.setSmilerSpawner(smilerManager::tickLevel1Blackout);

        this.skinWalkerManager = new SkinWalkerManager(
                getLogger(),
                worldEventScheduler,
                flickerEngine,
                flashlightManager,
                worldDayShaderChannel,
                visibilityTracker,
                svcBridge,
                () -> activeConfig
        );
        skinWalkerManagerRef.set(this.skinWalkerManager);

        this.walkerController = new WalkerController(getLogger());

        this.paperSelfTest = new PaperSelfTest(this, levelManager, lightLeaseRegistry);

        pm.registerEvents(levelManager, this);
        pm.registerEvents(lightLeaseRegistry, this);
        pm.registerEvents(noteBlockProtectionListener, this);
        pm.registerEvents(noteBlockCarrierGuard, this);
        pm.registerEvents(displayChunkIndex, this);
        pm.registerEvents(narrowPoleCollisionListener, this);
        pm.registerEvents(worldDayShaderChannel, this);
        pm.registerEvents(multiPackDeliveryListener, this);
        pm.registerEvents(resourcePackStatusListener, this);
        pm.registerEvents(sessionLifecycleManager, this);
        pm.registerEvents(cutsceneManager, this);
        pm.registerEvents(flashlightManager, this);
        pm.registerEvents(flickerEngine, this);
        pm.registerEvents(staminaController, this);
        pm.registerEvents(movementAndHazardListener, this);
        pm.registerEvents(visibilityTracker, this);
        pm.registerEvents(footstepManager, this);
        pm.registerEvents(backroomsItems, this);
        pm.registerEvents(crateStore, this);
        pm.registerEvents(ambienceScheduler, this);
        pm.registerEvents(transitionService, this);
        pm.registerEvents(deathAndVoidListener, this);
        pm.registerEvents(smilerManager, this);

        levelManager.configureLoadedWorlds();

        worldDayShaderChannel.startHeartbeat(this);
        flashlightManager.startTask(this);
        cutsceneManager.startTask(this);
        flickerEngine.startTask(this);
        staminaController.start(this);
        movementAndHazardListener.start(this);
        visibilityTracker.start(this);
        footstepManager.start(this);
        ambienceScheduler.start(this);
        worldEventScheduler.start(this);
        transitionService.start(this);
        deathAndVoidListener.start(this);
        smilerManager.start(this);
        skinWalkerManager.start(this);
        walkerController.start(this);

        SpbCommand spbCommand = new SpbCommand(
                version,
                levelManager,
                lightLeaseRegistry,
                () -> activeConfig,
                this::reloadActiveConfig,
                paperSelfTest::runInteractive,
                transitionService::escapeToOverworld,
                player -> {
                    SkinWalkerManager sw = skinWalkerManagerRef.get();
                    return cutsceneManager.isInCutscene(player.getUniqueId())
                            || sessionLifecycleManager.isEnteringFall(player.getUniqueId())
                            || (deathAndVoidListenerRef.get() != null
                                    && deathAndVoidListenerRef.get().isInNoEscapeSequence(player.getUniqueId()))
                            || (sw != null && sw.isPlayerCaptured(player.getUniqueId()));
                },
                (player, kind) -> switch (kind) {
                    case "walker" -> walkerController.summon(player.getLocation()) != null;
                    case "smiler" -> smilerManager.spawn(player.getLocation()) != null;
                    default -> false;
                }
        );
        registerCommand("spb", "TheBack administrative and utility command", spbCommand);
        registerCommand("level", "Teleport to a Backrooms level spawn", new LevelCommand(levelManager, sessionLifecycleManager, cutsceneManager::cancelForAdminRestore));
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
        registerCommand(
                BackroomsEventCommand.COMMAND_NAME,
                "Trigger a Backrooms world event in the current dimension",
                new BackroomsEventCommand(worldEventScheduler)
        );
        SkinwalkerCommand skinwalkerCommand = new SkinwalkerCommand(skinWalkerManager);
        registerCommand("skinwalker", "Force-capture a player as a SkinWalker", skinwalkerCommand);
        registerCommand("release", "Release a captured SkinWalker player", skinwalkerCommand.releaseCommand());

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
        if (skinWalkerManager != null) {
            skinWalkerManager.stop();
        }
        if (smilerManager != null) {
            smilerManager.cleanupAll();
        }
        if (walkerController != null) {
            walkerController.stop();
        }
        if (svcBridge != null) {
            svcBridge.shutdown();
            svcBridge.clearDesiredMutes();
        }
        if (deathAndVoidListener != null) {
            deathAndVoidListener.cleanupAll();
        }
        if (transitionService != null) {
            transitionService.cleanupAll();
        }
        if (worldEventScheduler != null) {
            worldEventScheduler.stop();
        }
        if (ambienceScheduler != null) {
            ambienceScheduler.stop();
        }
        if (footstepManager != null) {
            footstepManager.stop();
        }
        if (crateStore != null) {
            crateStore.flushAll();
        }
        if (staminaController != null) {
            staminaController.cleanupAll();
        }
        if (movementAndHazardListener != null) {
            movementAndHazardListener.cleanupAll();
        }
        if (visibilityTracker != null) {
            visibilityTracker.cleanupAll();
        }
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
        if (displayChunkIndex != null) {
            displayChunkIndex.cleanupAll();
        }
        if (macroCellCache != null) {
            macroCellCache.invalidateAll();
            macroCellCache.cleanUp();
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

    static Path resolvePlayerdataDir(Path worldContainer, String levelName, World overworld) {
        if (overworld != null && overworld.getWorldFolder() != null) {
            return overworld.getWorldFolder().toPath().resolve("playerdata");
        }
        return worldContainer.resolve(levelName).resolve("playerdata");
    }

    static String resolveGeneratorKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("theback:")) {
            normalized = normalized.substring("theback:".length());
        }
        return switch (normalized) {
            case "level0", "world_theback_level0" -> "level0";
            case "level1", "world_theback_level1" -> "level1";
            case "level2", "world_theback_level2" -> "level2";
            case "poolrooms", "world_theback_poolrooms" -> "poolrooms";
            case "inf_grass", "infinite_field", "world_theback_infinite_field" -> "infinite_field";
            case "level324", "world_theback_level324" -> "level324";
            default -> {
                if (normalized.endsWith("_theback_level0")) yield "level0";
                if (normalized.endsWith("_theback_level1")) yield "level1";
                if (normalized.endsWith("_theback_level2")) yield "level2";
                if (normalized.endsWith("_theback_poolrooms")) yield "poolrooms";
                if (normalized.endsWith("_theback_infinite_field")) yield "infinite_field";
                if (normalized.endsWith("_theback_level324")) yield "level324";
                yield null;
            }
        };
    }

    private ChunkGenerator matchGenerator(String raw) {
        String key = resolveGeneratorKey(raw);
        if (key == null) {
            return null;
        }
        return switch (key) {
            case "level0" -> level0Generator;
            case "level1" -> level1Generator;
            case "level2" -> level2Generator;
            case "poolrooms" -> poolroomsGenerator;
            case "infinite_field" -> infGrassGenerator;
            case "level324" -> level324Generator;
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
        TheBackConfig.ReloadResult result = activeConfig.reload(getConfig(), getLogger());
        this.activeConfig = result.config();
        noteBlockCarrierGuard.setEnabled(activeConfig.overworld().noteBlockCarrierGuard());
        levelManager.applyConfig(activeConfig);
        multiPackDeliveryListener.applyConfig(activeConfig.resourcePack());
        resourcePackStatusListener.applyConfig(activeConfig.resourcePack());
        if (worldDayShaderChannel != null) {
            worldDayShaderChannel.setCrossVersionMode(activeConfig.shader().worldDayCrossVersion());
        }
        flashlightManager.applyConfig(activeConfig.mechanics());
        flickerEngine.applyConfig(activeConfig);
        staminaController.applyConfig(activeConfig);
        worldEventScheduler.applyConfig(activeConfig);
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

    private void attachSvcBridge() {
        try {
            SvcBridge registered = SvcBootstrap.register(this, visibilityTracker);
            if (registered != null && registered != SvcBridge.NOOP) {
                this.svcBridge.setDelegate(registered);
            }
        } catch (LinkageError | RuntimeException ex) {
            getLogger().log(Level.WARNING, "Failed to hook Simple Voice Chat soft-dependency; continuing without SVC.", ex);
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
