package com.theback.mechanics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.theback.carrier.CarrierDefinition.BlockDefinition;
import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.level.BackroomsLevelId;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractCow;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.Allay;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Bat;
import org.bukkit.entity.Bee;
import org.bukkit.entity.Blaze;
import org.bukkit.entity.Breeze;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Ghast;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Shulker;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Spider;
import org.bukkit.entity.Vex;
import org.bukkit.entity.WaterMob;
import org.bukkit.entity.Wither;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Handles Backrooms custom footsteps/swim audio and exact Overworld-safe replay of the two
 * globally muted vanilla step events ({@code minecraft:block.wood.step} and
 * {@code minecraft:block.copper.step}) using the bundled {@code /step-sound-mute-map.json}.
 *
 * <p>No material-family heuristics are used: a block in a non-Backrooms world is replayed if and
 * only if its exact entry in {@code /step-sound-mute-map.json} is {@code minecraft:block.wood.step}
 * or {@code minecraft:block.copper.step} (with {@link AbstractHorse} explicitly excluded on both
 * wood and copper because vanilla plays {@code entity.horse.step_wood}, {@code entity.horse.step},
 * or {@code entity.horse.gallop}).
 *
 * <p>Mobs verified via {@code javap -c} against MC 1.21.11 to override {@code playStepSound} with
 * entity-specific step events ({@link Pig}, {@link AbstractCow}, {@link Chicken}, {@link Sheep},
 * {@link Wolf}, {@link Spider}, {@link IronGolem}, {@link Zombie}, {@link AbstractSkeleton}) are
 * excluded from non-player replay tracking.
 */
public final class FootstepManager implements Listener {
    public static final String BUNDLED_STEP_MAP_PATH = "/step-sound-mute-map.json";
    public static final String UPSTREAM_NAMESPACE = "spb-revamped:";

    public static final String MUTED_WOOD_STEP = "minecraft:block.wood.step";
    public static final String MUTED_COPPER_STEP = "minecraft:block.copper.step";

    public static final String REPLAY_WOOD_STEP = "theback:vanilla_wood_step";
    public static final String REPLAY_COPPER_STEP = "theback:vanilla_copper_step";
    public static final String REPLAY_STONE_STEP = "theback:vanilla_stone_step";
    public static final String VANILLA_STONE_STEP = "minecraft:block.stone.step";
    public static final String VANILLA_GLASS_STEP = "minecraft:block.glass.step";
    public static final String VANILLA_SHROOMLIGHT_STEP = "minecraft:block.shroomlight.step";
    public static final String VANILLA_METAL_STEP = "minecraft:block.metal.step";
    public static final String SWIM_SOUND = "theback:swim";

    public static final float WALK_VOLUME = 0.15f;
    public static final float SPRINT_VOLUME = 1.0f;
    public static final float DEFAULT_PITCH = 1.0f;
    public static final float SWIM_VOLUME_BOOST = 0.1f;

    public static final double BROADCAST_RADIUS = 16.0;
    public static final long TICK_PERIOD = 2L;

    private static final double MOVE_DIST_SCALE = 0.6;
    private static final double STEP_THRESHOLD = 1.0;
    private static final double MIN_MOVE_SQ = 1.0E-6;
    private static final double MAX_TELEPORT_DIST_SQ = 16.0 * 16.0;

    private static final Key VANILLA_PLAYER_SWIM_KEY = Key.key("minecraft", "entity.player.swim");
    private static final Key VANILLA_GENERIC_SWIM_KEY = Key.key("minecraft", "entity.generic.swim");
    private static final Key VANILLA_STONE_STEP_KEY = Key.key("minecraft", "block.stone.step");
    private static final SoundStop STOP_PLAYER_SWIM = SoundStop.named(VANILLA_PLAYER_SWIM_KEY);
    private static final SoundStop STOP_GENERIC_SWIM = SoundStop.named(VANILLA_GENERIC_SWIM_KEY);
    // MC 1.21.11 bytecode (Entity.playStepSound -> Player.playSound -> Player.getSoundSource() = bdb.h PLAYERS)
    // plays a player's local BARRIER step on Sound.Source.PLAYER (NOT BLOCK). Scope to PLAYER and send only
    // to the stepping player so neighbors' active local or server-replayed stone steps are never interrupted.
    static final SoundStop STOP_STONE_STEP = SoundStop.namedOnSource(VANILLA_STONE_STEP_KEY, Sound.Source.PLAYER);

    private final CarrierRegistry carrierRegistry;
    private final Map<String, String> stepSoundMuteMap;
    private final Set<String> replayedWoodBlocks;
    private final Set<String> replayedCopperBlocks;
    private final Random random;
    private final Function<Location, String> barrierBlockIdResolver;

    private final Map<UUID, MotionState> trackedStates = new HashMap<>();
    private BukkitTask tickTask;

    public record FootstepSound(String soundKey, float volume, float pitch) {
        public FootstepSound {
            Objects.requireNonNull(soundKey, "soundKey");
        }
    }

    private static final class MotionState {
        String worldName;
        double lastX;
        double lastY;
        double lastZ;
        double walkDist;
        double swimDist;
        long lastSeenTick;

        MotionState(String worldName, double x, double y, double z, long tick) {
            this.worldName = worldName;
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
            this.lastSeenTick = tick;
        }

        void resetPosition(String worldName, double x, double y, double z, long tick) {
            this.worldName = worldName;
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
            this.walkDist = 0.0;
            this.swimDist = 0.0;
            this.lastSeenTick = tick;
        }
    }

    private long tickCounter;

    public FootstepManager(CarrierRegistry carrierRegistry, Map<String, String> stepSoundMuteMap) {
        this(carrierRegistry, stepSoundMuteMap, new Random(), null);
    }

    public FootstepManager(CarrierRegistry carrierRegistry, Map<String, String> stepSoundMuteMap, Random random) {
        this(carrierRegistry, stepSoundMuteMap, random, null);
    }

    public FootstepManager(
            CarrierRegistry carrierRegistry,
            Map<String, String> stepSoundMuteMap,
            Random random,
            Function<Location, String> barrierBlockIdResolver
    ) {
        this.carrierRegistry = Objects.requireNonNull(carrierRegistry, "carrierRegistry");
        Objects.requireNonNull(stepSoundMuteMap, "stepSoundMuteMap");
        this.random = Objects.requireNonNull(random, "random");
        this.barrierBlockIdResolver = barrierBlockIdResolver;

        Map<String, String> normalized = new LinkedHashMap<>(stepSoundMuteMap.size());
        Set<String> wood = new LinkedHashSet<>();
        Set<String> copper = new LinkedHashSet<>();
        for (Map.Entry<String, String> e : stepSoundMuteMap.entrySet()) {
            String key = normalizeMinecraftKey(e.getKey());
            String val = e.getValue();
            normalized.put(key, val);
            if (MUTED_WOOD_STEP.equals(val)) {
                wood.add(key);
            } else if (MUTED_COPPER_STEP.equals(val)) {
                copper.add(key);
            }
        }
        this.stepSoundMuteMap = Collections.unmodifiableMap(normalized);
        this.replayedWoodBlocks = Collections.unmodifiableSet(wood);
        this.replayedCopperBlocks = Collections.unmodifiableSet(copper);
    }

    public static FootstepManager loadBundled(CarrierRegistry carrierRegistry) {
        return new FootstepManager(carrierRegistry, loadBundledStepSoundMap());
    }

    public static FootstepManager loadBundled(
            CarrierRegistry carrierRegistry,
            Function<Location, String> barrierBlockIdResolver
    ) {
        return new FootstepManager(carrierRegistry, loadBundledStepSoundMap(), new Random(), barrierBlockIdResolver);
    }

    public static Map<String, String> loadBundledStepSoundMap() {
        try (InputStream in = FootstepManager.class.getResourceAsStream(BUNDLED_STEP_MAP_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + BUNDLED_STEP_MAP_PATH);
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return loadStepSoundMap(reader);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + BUNDLED_STEP_MAP_PATH, e);
        }
    }

    public static Map<String, String> loadStepSoundMap(Reader reader) {
        Objects.requireNonNull(reader, "reader");
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        Map<String, String> map = new LinkedHashMap<>(root.size());
        for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
            map.put(normalizeMinecraftKey(entry.getKey()), entry.getValue().getAsString());
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * Selects the Backrooms custom footstep sound for a carrier block ID and sprint state using
     * {@link CarrierRegistry}'s {@code soundGroup}. Accepts either bare ({@code "carpet_block"})
     * or namespaced ({@code "spb-revamped:carpet_block"}) upstream block IDs.
     */
    public Optional<FootstepSound> selectFootstep(String carrierBlockId, boolean sprinting) {
        if (carrierBlockId == null || carrierBlockId.isEmpty()) {
            return Optional.empty();
        }
        String fullId = carrierBlockId.indexOf(':') >= 0
                ? carrierBlockId
                : UPSTREAM_NAMESPACE + carrierBlockId;
        BlockDefinition def = carrierRegistry.block(fullId);
        if (def == null) {
            return Optional.empty();
        }
        return selectBySoundGroup(def.soundGroup(), sprinting);
    }

    /**
     * Selects the Backrooms custom footstep sound directly from a carrier {@code soundGroup},
     * matching upstream {@code SprintBlockSoundGroup} and {@code PlaySprintSoundMixin}.
     */
    public static Optional<FootstepSound> selectBySoundGroup(String soundGroup, boolean sprinting) {
        if (soundGroup == null) {
            return Optional.empty();
        }
        float volume = sprinting ? SPRINT_VOLUME : WALK_VOLUME;
        return switch (soundGroup) {
            case "carpet" -> Optional.of(new FootstepSound(
                    sprinting ? "theback:carpet_run" : "theback:carpet_walk",
                    volume,
                    DEFAULT_PITCH
            ));
            case "concrete" -> Optional.of(new FootstepSound(
                    sprinting ? "theback:concrete_run" : "theback:concrete_walk",
                    volume,
                    DEFAULT_PITCH
            ));
            case "grass2" -> Optional.of(new FootstepSound(
                    sprinting ? "theback:grass_run" : "theback:grass_walk",
                    volume,
                    DEFAULT_PITCH
            ));
            case "oak_planks", "wall", "ceiling_tile", "wood" -> Optional.of(new FootstepSound(
                    REPLAY_WOOD_STEP,
                    WALK_VOLUME,
                    DEFAULT_PITCH
            ));
            case "stone" -> Optional.of(new FootstepSound(
                    REPLAY_STONE_STEP,
                    WALK_VOLUME,
                    DEFAULT_PITCH
            ));
            case "glass" -> Optional.of(new FootstepSound(
                    VANILLA_GLASS_STEP,
                    WALK_VOLUME,
                    DEFAULT_PITCH
            ));
            case "shroomlight" -> Optional.of(new FootstepSound(
                    VANILLA_SHROOMLIGHT_STEP,
                    WALK_VOLUME,
                    DEFAULT_PITCH
            ));
            case "metal", "iron_block" -> Optional.of(new FootstepSound(
                    VANILLA_METAL_STEP,
                    WALK_VOLUME,
                    DEFAULT_PITCH
            ));
            default -> Optional.empty();
        };
    }

    /**
     * Resolves the upstream Backrooms block ID for a stepped block, consulting the optional
     * {@code BARRIER} collider resolver first when {@code isBarrier} is {@code true}.
     */
    public String resolveBackroomsBlockId(
            boolean isBarrier,
            Location blockLocation,
            String fallbackBlockId
    ) {
        if (isBarrier && barrierBlockIdResolver != null && blockLocation != null) {
            String resolved = barrierBlockIdResolver.apply(blockLocation);
            if (resolved != null && !resolved.isEmpty()) {
                return resolved;
            }
        }
        return fallbackBlockId;
    }

    /**
     * Resolves a Backrooms footstep sound when stepping on a {@code BARRIER} collider by consulting
     * the optional barrier block-ID resolver, falling back to {@code fallbackBlockId} if unresolved.
     *
     * <p>On {@code BARRIER} colliders, {@code "stone"} returns empty because the vanilla client
     * already plays {@code minecraft:block.stone.step} locally (preventing double-play).
     */
    public Optional<FootstepSound> selectBackroomsFootstep(
            boolean isBarrier,
            Location blockLocation,
            String fallbackBlockId,
            boolean sprinting
    ) {
        String upstreamBlockId = resolveBackroomsBlockId(isBarrier, blockLocation, fallbackBlockId);
        return selectBackroomsFootstepForResolvedId(isBarrier, upstreamBlockId, sprinting);
    }

    /**
     * Selects the Backrooms footstep sound for an already-resolved upstream block ID, skipping
     * server replay of {@code "stone"} on {@code BARRIER} colliders where the client already plays
     * {@code minecraft:block.stone.step}.
     */
    public Optional<FootstepSound> selectBackroomsFootstepForResolvedId(
            boolean isBarrier,
            String upstreamBlockId,
            boolean sprinting
    ) {
        BlockDefinition def = lookupBlockDefinition(upstreamBlockId);
        if (def == null) {
            return Optional.empty();
        }
        if (isBarrier && "stone".equals(def.soundGroup())) {
            return Optional.empty();
        }
        return selectBySoundGroup(def.soundGroup(), sprinting);
    }

    /**
     * Returns {@code true} when stepping on a {@code BARRIER} collider whose resolved upstream
     * block is non-{@code stone} (including {@code "silent"} pipes and custom props), so the
     * server should suppress the client's leaked {@code minecraft:block.stone.step}.
     */
    public boolean shouldStopBarrierStoneStep(boolean isBarrier, String upstreamBlockId) {
        if (!isBarrier) {
            return false;
        }
        BlockDefinition def = lookupBlockDefinition(upstreamBlockId);
        return def != null && !"stone".equals(def.soundGroup());
    }

    private BlockDefinition lookupBlockDefinition(String carrierBlockId) {
        if (carrierBlockId == null || carrierBlockId.isEmpty()) {
            return null;
        }
        String fullId = carrierBlockId.indexOf(':') >= 0
                ? carrierBlockId
                : UPSTREAM_NAMESPACE + carrierBlockId;
        return carrierRegistry.block(fullId);
    }

    /**
     * Selects the unmuted replay sound for a non-Backrooms block key ({@code minecraft:oak_planks},
     * etc.) strictly from {@code /step-sound-mute-map.json}.
     *
     * <p>Returns empty for all 107 non-muted step events, {@code minecraft:intentionally_empty},
     * unknown blocks, and for {@link AbstractHorse} entities walking on wood or copper (vanilla
     * plays unmuted {@code entity.horse.step_wood} / {@code entity.horse.step} /
     * {@code entity.horse.gallop}).
     */
    public Optional<FootstepSound> selectNonBackroomsReplay(String blockKey, boolean isAbstractHorse) {
        if (blockKey == null || blockKey.isEmpty()) {
            return Optional.empty();
        }
        String stepEvent = stepSoundMuteMap.get(normalizeMinecraftKey(blockKey));
        if (MUTED_WOOD_STEP.equals(stepEvent)) {
            if (isAbstractHorse) {
                return Optional.empty();
            }
            return Optional.of(new FootstepSound(REPLAY_WOOD_STEP, WALK_VOLUME, DEFAULT_PITCH));
        }
        if (MUTED_COPPER_STEP.equals(stepEvent)) {
            if (isAbstractHorse) {
                return Optional.empty();
            }
            return Optional.of(new FootstepSound(REPLAY_COPPER_STEP, WALK_VOLUME, DEFAULT_PITCH));
        }
        return Optional.empty();
    }

    public Optional<FootstepSound> selectNonBackroomsReplay(Material material, boolean isAbstractHorse) {
        if (material == null) {
            return Optional.empty();
        }
        return selectNonBackroomsReplay(material.getKey().asString(), isAbstractHorse);
    }

    /**
     * Computes the Backrooms swim volume matching upstream {@code EntityMixin.sfxLouder}
     * ({@code baseVolume + 0.1f}, clamped to {@code [0.0f, 1.0f]}).
     */
    public static float computeSwimVolume(float baseVolume) {
        return Math.min(1.0f, Math.max(0.0f, baseVolume) + SWIM_VOLUME_BOOST);
    }

    public Map<String, String> stepSoundMuteMap() {
        return stepSoundMuteMap;
    }

    public Set<String> replayedWoodBlocks() {
        return replayedWoodBlocks;
    }

    public Set<String> replayedCopperBlocks() {
        return replayedCopperBlocks;
    }

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stop();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, TICK_PERIOD, TICK_PERIOD);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        trackedStates.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        trackedStates.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        Location loc = player.getLocation();
        World world = loc.getWorld();
        String worldName = world != null ? world.getName() : "";
        trackedStates.put(player.getUniqueId(), new MotionState(worldName, loc.getX(), loc.getY(), loc.getZ(), tickCounter));
    }

    private void tickAll() {
        tickCounter++;
        Set<UUID> visitedNonPlayers = new HashSet<>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isDead()) {
                continue;
            }
            World world = player.getWorld();
            if (BackroomsLevelId.isBackroomsWorld(world)) {
                tickBackroomsPlayer(player, world);
            } else {
                tickNonBackroomsPlayer(player, world);
                tickNearbyNonPlayers(player, world, visitedNonPlayers);
            }
        }

        // Prune entities no longer near any online player or disconnected
        if ((tickCounter & 31L) == 0L) {
            long cutoff = tickCounter - 20L;
            trackedStates.entrySet().removeIf(entry -> entry.getValue().lastSeenTick < cutoff);
        }
    }

    private void tickBackroomsPlayer(Player player, World world) {
        Location loc = player.getLocation();
        MotionState state = updateState(player.getUniqueId(), world.getName(), loc);
        if (state == null) {
            return;
        }

        boolean inWater = player.isSwimming() || player.isInWater();
        if (inWater) {
            double distSq = distSq3D(state, loc);
            updateLastPos(state, loc);
            if (distSq < MIN_MOVE_SQ || distSq > MAX_TELEPORT_DIST_SQ) {
                return;
            }
            double dist = Math.sqrt(distSq);
            state.swimDist += dist * MOVE_DIST_SCALE;
            if (state.swimDist >= STEP_THRESHOLD) {
                state.swimDist -= STEP_THRESHOLD;
                double swimSpeed = dist / TICK_PERIOD;
                float baseVol = Math.min(1.0f, (float) swimSpeed * 0.35f);
                float volume = computeSwimVolume(Math.max(0.05f, baseVol));
                float pitch = 1.0f + (random.nextFloat() - random.nextFloat()) * 0.4f;
                broadcastSwimWithStop(world, loc, volume, pitch);
            }
            return;
        }

        double hDistSq = distSqHorizontal(state, loc);
        updateLastPos(state, loc);
        if (!player.isOnGround() || player.isSneaking() || player.isInsideVehicle()
                || hDistSq < MIN_MOVE_SQ || hDistSq > MAX_TELEPORT_DIST_SQ) {
            return;
        }
        state.walkDist += Math.sqrt(hDistSq) * MOVE_DIST_SCALE;
        if (state.walkDist >= STEP_THRESHOLD) {
            state.walkDist -= STEP_THRESHOLD;
            Block stepped = findSteppedBlock(world, loc);
            if (stepped == null) {
                return;
            }
            boolean isBarrier = stepped.getType() == Material.BARRIER;
            CarrierState carrier = carrierRegistry.byBlockData(stepped.getBlockData());
            String fallbackBlockId = carrier != null ? carrier.upstreamBlockId() : null;
            String resolvedBlockId = resolveBackroomsBlockId(isBarrier, stepped.getLocation(), fallbackBlockId);
            if (shouldStopBarrierStoneStep(isBarrier, resolvedBlockId)) {
                stopBarrierStoneStepForPlayer(player);
            }
            Optional<FootstepSound> sound = selectBackroomsFootstepForResolvedId(
                    isBarrier,
                    resolvedBlockId,
                    player.isSprinting()
            );
            sound.ifPresent(s -> broadcastSound(world, loc, s, SoundCategory.PLAYERS));
        }
    }

    private void tickNonBackroomsPlayer(Player player, World world) {
        Location loc = player.getLocation();
        MotionState state = updateState(player.getUniqueId(), world.getName(), loc);
        if (state == null) {
            return;
        }
        double hDistSq = distSqHorizontal(state, loc);
        updateLastPos(state, loc);
        if (!player.isOnGround() || player.isSneaking() || player.isInWater() || player.isInsideVehicle()
                || hDistSq < MIN_MOVE_SQ || hDistSq > MAX_TELEPORT_DIST_SQ) {
            return;
        }
        state.walkDist += Math.sqrt(hDistSq) * MOVE_DIST_SCALE;
        if (state.walkDist >= STEP_THRESHOLD) {
            state.walkDist -= STEP_THRESHOLD;
            Block stepped = findSteppedBlock(world, loc);
            if (stepped == null) {
                return;
            }
            Optional<FootstepSound> replay = selectNonBackroomsReplay(stepped.getType(), false);
            replay.ifPresent(s -> broadcastSound(world, loc, s, SoundCategory.PLAYERS));
        }
    }

    private void tickNearbyNonPlayers(Player anchor, World world, Set<UUID> visitedNonPlayers) {
        for (Entity entity : world.getNearbyEntities(anchor.getLocation(), BROADCAST_RADIUS, BROADCAST_RADIUS, BROADCAST_RADIUS)) {
            if (!(entity instanceof LivingEntity living) || entity instanceof Player) {
                continue;
            }
            if (!visitedNonPlayers.add(living.getUniqueId())) {
                continue;
            }
            if (!shouldTrackNonPlayer(living)) {
                continue;
            }
            Location loc = living.getLocation();
            MotionState state = updateState(living.getUniqueId(), world.getName(), loc);
            if (state == null) {
                continue;
            }
            double hDistSq = distSqHorizontal(state, loc);
            updateLastPos(state, loc);
            if (!living.isOnGround() || living.isInWater() || living.isInsideVehicle()
                    || hDistSq < MIN_MOVE_SQ || hDistSq > MAX_TELEPORT_DIST_SQ) {
                continue;
            }
            state.walkDist += Math.sqrt(hDistSq) * MOVE_DIST_SCALE;
            if (state.walkDist >= STEP_THRESHOLD) {
                state.walkDist -= STEP_THRESHOLD;
                Block stepped = findSteppedBlock(world, loc);
                if (stepped == null) {
                    continue;
                }
                boolean isHorse = living instanceof AbstractHorse;
                Optional<FootstepSound> replay = selectNonBackroomsReplay(stepped.getType(), isHorse);
                replay.ifPresent(s -> broadcastSound(world, loc, s, SoundCategory.NEUTRAL));
            }
        }
    }

    static boolean shouldTrackNonPlayer(LivingEntity entity) {
        if (entity.isDead() || entity.isSilent() || entity.isGliding()) {
            return false;
        }
        return !hasVerifiedEntityStepOverride(entity.getClass())
                && !(entity instanceof ArmorStand
                || entity instanceof Ghast
                || entity instanceof HappyGhast
                || entity instanceof Bat
                || entity instanceof Phantom
                || entity instanceof Allay
                || entity instanceof Bee
                || entity instanceof Parrot
                || entity instanceof Vex
                || entity instanceof WaterMob
                || entity instanceof Slime
                || entity instanceof Shulker
                || entity instanceof Wither
                || entity instanceof EnderDragon
                || entity instanceof Blaze
                || entity instanceof Breeze);
    }

    /**
     * Returns {@code true} for entity types empirically verified via {@code javap -c} on MC 1.21.11
     * ({@code client-intermediary.jar}) to override {@code playStepSound} ({@code method_5712}) with
     * entity-specific events that never emit {@code block.wood.step} or {@code block.copper.step}.
     */
    static boolean hasVerifiedEntityStepOverride(Class<? extends Entity> entityClass) {
        return Pig.class.isAssignableFrom(entityClass)
                || AbstractCow.class.isAssignableFrom(entityClass)
                || Chicken.class.isAssignableFrom(entityClass)
                || Sheep.class.isAssignableFrom(entityClass)
                || Wolf.class.isAssignableFrom(entityClass)
                || Spider.class.isAssignableFrom(entityClass)
                || IronGolem.class.isAssignableFrom(entityClass)
                || Zombie.class.isAssignableFrom(entityClass)
                || AbstractSkeleton.class.isAssignableFrom(entityClass);
    }

    private MotionState updateState(UUID id, String worldName, Location loc) {
        MotionState state = trackedStates.get(id);
        if (state == null || !worldName.equals(state.worldName)) {
            trackedStates.put(id, new MotionState(worldName, loc.getX(), loc.getY(), loc.getZ(), tickCounter));
            return null;
        }
        state.lastSeenTick = tickCounter;
        return state;
    }

    private static void updateLastPos(MotionState state, Location loc) {
        state.lastX = loc.getX();
        state.lastY = loc.getY();
        state.lastZ = loc.getZ();
    }

    private static double distSqHorizontal(MotionState state, Location loc) {
        double dx = loc.getX() - state.lastX;
        double dz = loc.getZ() - state.lastZ;
        return dx * dx + dz * dz;
    }

    private static double distSq3D(MotionState state, Location loc) {
        double dx = loc.getX() - state.lastX;
        double dy = loc.getY() - state.lastY;
        double dz = loc.getZ() - state.lastZ;
        return dx * dx + dy * dy + dz * dz;
    }

    private static Block findSteppedBlock(World world, Location loc) {
        int bx = loc.getBlockX();
        int by = (int) Math.floor(loc.getY() - 0.2);
        int bz = loc.getBlockZ();
        Block below = world.getBlockAt(bx, by, bz);
        if (!below.getType().isAir()) {
            return below;
        }
        Block under = world.getBlockAt(bx, by - 1, bz);
        return under.getType().isAir() ? null : under;
    }

    private static void broadcastSound(World world, Location loc, FootstepSound sound, SoundCategory category) {
        double radiusSq = BROADCAST_RADIUS * BROADCAST_RADIUS;
        for (Player viewer : world.getPlayers()) {
            if (viewer.getLocation().distanceSquared(loc) <= radiusSq) {
                viewer.playSound(loc, sound.soundKey(), category, sound.volume(), sound.pitch());
            }
        }
    }

    static void stopBarrierStoneStepForPlayer(Player player) {
        if (player != null) {
            player.stopSound(STOP_STONE_STEP);
        }
    }

    private static void broadcastSwimWithStop(World world, Location loc, float volume, float pitch) {
        double radiusSq = BROADCAST_RADIUS * BROADCAST_RADIUS;
        for (Player viewer : world.getPlayers()) {
            if (viewer.getLocation().distanceSquared(loc) <= radiusSq) {
                viewer.stopSound(STOP_PLAYER_SWIM);
                viewer.stopSound(STOP_GENERIC_SWIM);
                viewer.playSound(loc, SWIM_SOUND, SoundCategory.PLAYERS, volume, pitch);
            }
        }
    }

    private static String normalizeMinecraftKey(String raw) {
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        return lower.indexOf(':') >= 0 ? lower : "minecraft:" + lower;
    }
}
