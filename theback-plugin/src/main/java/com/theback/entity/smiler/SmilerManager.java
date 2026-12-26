package com.theback.entity.smiler;

import com.theback.flashlight.FlashlightManager;
import com.theback.flicker.FlickerEngine;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import com.theback.shader.PlayerShaderState;
import com.theback.shader.WorldDayShaderChannel;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * Manages Smiler {@link ItemDisplay} entities, Level 1 blackout &amp; Level 324 spawners,
 * flashlight stare dispelling, and server-authoritative glitch ramp &amp; damage.
 *
 * <p>Fixes the upstream inverted hysteresis bug: {@code player.damage(1.0f, smilerDamage)} is
 * called every tick while {@code glitchTimer >= 0.25f} ({@code tick >= 20}) and stops immediately
 * once {@code glitchTimer < 0.25f} during LOS decay. Vanilla hurt invulnerability frames remain
 * intact (no {@code #minecraft:bypasses_cooldown} tag), yielding {@code 2.0 HP/s} effective DPS
 * matching upstream {@code PlayerComponent.java:409-411} and {@code theback:acid_water}.
 */
public final class SmilerManager implements Listener {
    public static final NamespacedKey SMILER_DAMAGE_TYPE_KEY = new NamespacedKey("theback", "smiler");
    public static final int MAX_GLITCH_TICKS = 80;
    public static final int GLITCH_DAMAGE_TICK_THRESHOLD = 20;
    public static final float GLITCH_DAMAGE_THRESHOLD = 0.25f;
    public static final float GLITCH_DAMAGE_AMOUNT = 1.0f;

    public static final double SPAWN_DISTANCE = 14.0;
    public static final int LEVEL1_SPAWN_CHANCE_DENOMINATOR = 10;
    public static final int LEVEL324_SPAWN_DELAY_TICKS = 80;
    public static final double LEVEL324_MIN_DIST_SQ = 10000.0;
    public static final double LEVEL324_MIN_Y = 60.0;
    public static final double LEVEL324_ORIGIN_Y = 64.0;

    private static final double EPSILON = 1e-6;
    private static final Display.Brightness FULL_BRIGHTNESS = new Display.Brightness(15, 15);
    private static final Transformation SMILER_TRANSFORMATION = new Transformation(
            new Vector3f(0.0f, 0.0f, 0.0f),
            new AxisAngle4f(0.0f, 0.0f, 1.0f, 0.0f),
            new Vector3f(SmilerInstance.DISPLAY_SCALE, SmilerInstance.DISPLAY_SCALE, SmilerInstance.DISPLAY_SCALE),
            new AxisAngle4f(0.0f, 0.0f, 1.0f, 0.0f)
    );

    /**
     * Outcome of advancing a player's server-authoritative Smiler glitch ramp by one tick.
     */
    public record GlitchStepResult(int nextTick, float glitchTimer, boolean shouldDamage) {
    }

    /**
     * Ownership decision for writing a Smiler-driven {@code glitchTimer} value without
     * clobbering changes made by other writers (such as level transition services).
     */
    public enum GlitchWriteDecision {
        ACQUIRE_AND_WRITE,
        WRITE,
        SKIP_UNCHANGED,
        RELINQUISH
    }

    /**
     * Pure-Java ownership tracker pairing {@code smilerOwnedGlitch} with
     * {@code lastWrittenGlitchTimer}. Before any Smiler write or reset, verifies
     * {@code existing != null && prev != null && Float.compare(existing, prev) == 0};
     * otherwise ownership is relinquished immediately and no write occurs.
     */
    public static final class GlitchOwnershipTracker {
        private final Set<UUID> smilerOwnedGlitch = ConcurrentHashMap.newKeySet();
        private final Map<UUID, Float> lastWrittenGlitchTimer = new ConcurrentHashMap<>();

        public static boolean matchesLastWritten(Float existing, Float prev) {
            return existing != null && prev != null && Float.compare(existing, prev) == 0;
        }

        public boolean isOwned(UUID playerId) {
            return playerId != null && smilerOwnedGlitch.contains(playerId);
        }

        public Float lastWritten(UUID playerId) {
            return playerId != null ? lastWrittenGlitchTimer.get(playerId) : null;
        }

        public GlitchWriteDecision evaluateWrite(UUID playerId, Float existingTimer, float targetTimer) {
            if (smilerOwnedGlitch.contains(playerId)) {
                Float prev = lastWrittenGlitchTimer.get(playerId);
                if (!matchesLastWritten(existingTimer, prev)) {
                    relinquish(playerId);
                    return GlitchWriteDecision.RELINQUISH;
                }
                if (Float.compare(prev, targetTimer) == 0) {
                    return GlitchWriteDecision.SKIP_UNCHANGED;
                }
                return GlitchWriteDecision.WRITE;
            }
            if (existingTimer == null || existingTimer <= 0.0f) {
                return GlitchWriteDecision.ACQUIRE_AND_WRITE;
            }
            return GlitchWriteDecision.RELINQUISH;
        }

        public void recordWrite(UUID playerId, float value) {
            smilerOwnedGlitch.add(playerId);
            lastWrittenGlitchTimer.put(playerId, value);
        }

        /**
         * Removes ownership tracking for {@code playerId} and returns {@code true} only when
         * Smiler still owned the channel with an unmodified value that should be zeroed out.
         */
        public boolean releaseForReset(UUID playerId, Float existingTimer) {
            boolean wasOwned = smilerOwnedGlitch.remove(playerId);
            Float prev = lastWrittenGlitchTimer.remove(playerId);
            if (!wasOwned) {
                return false;
            }
            return matchesLastWritten(existingTimer, prev) && Float.compare(prev, 0.0f) != 0;
        }

        public void relinquish(UUID playerId) {
            smilerOwnedGlitch.remove(playerId);
            lastWrittenGlitchTimer.remove(playerId);
        }

        public List<UUID> snapshotOwned() {
            return new ArrayList<>(smilerOwnedGlitch);
        }

        public void clear() {
            smilerOwnedGlitch.clear();
            lastWrittenGlitchTimer.clear();
        }
    }

    private final FlashlightManager flashlightManager;
    private final FlickerEngine flickerEngine;
    private final WorldDayShaderChannel shaderChannel;
    private final Logger logger;
    private final RandomGenerator random;

    private final List<SmilerInstance> activeSmilers = new ArrayList<>();
    private final Map<UUID, Integer> playerGlitchTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> level324SpawnDelays = new ConcurrentHashMap<>();
    private final GlitchOwnershipTracker glitchOwnership = new GlitchOwnershipTracker();

    private BukkitTask tickTask;
    private volatile DamageSource cachedSmilerDamageSource;
    private volatile DamageSource cachedFallbackDamageSource;
    private volatile boolean loggedMissingSmilerDamageType;

    public SmilerManager(
            FlashlightManager flashlightManager,
            FlickerEngine flickerEngine,
            WorldDayShaderChannel shaderChannel,
            Logger logger
    ) {
        this(flashlightManager, flickerEngine, shaderChannel, logger, ThreadLocalRandom.current());
    }

    public SmilerManager(
            FlashlightManager flashlightManager,
            FlickerEngine flickerEngine,
            WorldDayShaderChannel shaderChannel,
            Logger logger,
            RandomGenerator random
    ) {
        this.flashlightManager = flashlightManager;
        this.flickerEngine = flickerEngine;
        this.shaderChannel = shaderChannel;
        this.logger = logger;
        this.random = random != null ? random : ThreadLocalRandom.current();
    }

    /**
     * Advances a player's Smiler glitch tick counter by one tick.
     *
     * <p>Ramps {@code 0 <-> 80} ({@code glitchTimer = nextTick / 80.0f}). Damage triggers strictly
     * when {@code glitchTimer >= 0.25f} ({@code tick >= 20}) and stops immediately below
     * {@code 0.25f} with no inverted latch.
     */
    public static GlitchStepResult stepGlitch(int currentTick, boolean hasLineOfSight) {
        int clamped = Math.clamp(currentTick, 0, MAX_GLITCH_TICKS);
        int next = hasLineOfSight
                ? Math.min(clamped + 1, MAX_GLITCH_TICKS)
                : Math.max(clamped - 1, 0);
        float timer = next / (float) MAX_GLITCH_TICKS;
        boolean shouldDamage = timer >= GLITCH_DAMAGE_THRESHOLD;
        return new GlitchStepResult(next, timer, shouldDamage);
    }

    /**
     * Checks whether a Level 324 player position satisfies the Smiler spawn predicate:
     * {@code distSq((x, y, z), (0, 64, 0)) > 10000.0 && y > 60.0}.
     */
    public static boolean isEligibleLevel324SpawnPos(double x, double y, double z) {
        double dy = y - LEVEL324_ORIGIN_Y;
        double distSq = x * x + dy * dy + z * z;
        return distSq > LEVEL324_MIN_DIST_SQ && y > LEVEL324_MIN_Y;
    }

    /**
     * Returns {@code true} when Smilers in {@code level} must be immediately discarded for the
     * current {@link LightState}.
     */
    public static boolean shouldDiscardForLightState(BackroomsLevelId level, LightState lightState) {
        return level == BackroomsLevelId.LEVEL1 && lightState != LightState.BLACKOUT;
    }

    /**
     * Computes a block-centered spawn position {@code 14m} horizontally away from the player at
     * {@code angleRadians}, inset so worst-case diagonal block centering ({@code <= 0.7071m})
     * stays within the {@code 15m} keep-alive radius.
     */
    public static double[] computeSpawnPosition(double px, double py, double pz, double angleRadians) {
        double dx = Math.sin(angleRadians) * SPAWN_DISTANCE;
        double dz = Math.cos(angleRadians) * SPAWN_DISTANCE;
        return new double[]{
                Math.floor(px + dx) + 0.5,
                py,
                Math.floor(pz + dz) + 0.5
        };
    }

    public SmilerInstance spawn(Location pos) {
        int variant = random.nextInt(SmilerInstance.MIN_VARIANT, SmilerInstance.MAX_VARIANT + 1);
        return spawn(pos, variant);
    }

    public SmilerInstance spawn(Location pos, int variant) {
        if (pos == null || pos.getWorld() == null) {
            return null;
        }
        SmilerInstance.validateVariant(variant);
        World world = pos.getWorld();
        double floorX = pos.getX();
        double floorY = pos.getY();
        double floorZ = pos.getZ();
        if (!Double.isFinite(floorX) || !Double.isFinite(floorY) || !Double.isFinite(floorZ)) {
            return null;
        }
        int chunkX = ((int) Math.floor(floorX)) >> 4;
        int chunkZ = ((int) Math.floor(floorZ)) >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return null;
        }
        Location displayLoc = new Location(world, floorX, SmilerInstance.displayCenterY(floorY), floorZ, 0.0f, 0.0f);

        ItemDisplay display = world.spawn(displayLoc, ItemDisplay.class, entity -> {
            entity.setBillboard(Display.Billboard.VERTICAL);
            entity.setTransformation(SMILER_TRANSFORMATION);
            entity.setBrightness(FULL_BRIGHTNESS);
            entity.setShadowRadius(0.0f);
            entity.setShadowStrength(0.0f);
            entity.setPersistent(false);
            entity.setItemStack(null);
        });
        if (display == null || !display.isValid() || display.isDead()) {
            return null;
        }

        String worldKey = worldKeyOf(world);
        SmilerInstance instance = new SmilerInstance(variant, worldKey, floorX, floorY, floorZ, display);
        activeSmilers.add(instance);
        return instance;
    }

    /**
     * Hook for {@code WorldEventScheduler.setSmilerSpawner(Predicate<World>)}.
     * Attempts a {@code 1/10} Smiler spawn per player in Level 1 at a {@code 14m} non-solid offset.
     *
     * @return {@code true} if at least one Smiler spawned
     */
    public boolean tickLevel1Blackout(World world) {
        if (world == null) {
            return false;
        }
        if (flickerEngine != null && shouldDiscardForLightState(
                BackroomsLevelId.LEVEL1, flickerEngine.getLightState(BackroomsLevelId.LEVEL1))) {
            return false;
        }
        boolean spawnedAny = false;
        for (Player player : world.getPlayers()) {
            if (!isTargetablePlayer(player)) {
                continue;
            }
            if (random.nextInt(LEVEL1_SPAWN_CHANCE_DENOMINATOR) != 0) {
                continue;
            }
            if (trySpawnNearPlayer(world, player)) {
                spawnedAny = true;
            }
        }
        return spawnedAny;
    }

    /**
     * Attempts a {@code 100%} Smiler spawn for every eligible Level 324 player
     * ({@code distSq((x, y, z), (0, 64, 0)) > 10000.0 && y > 60.0}).
     *
     * @return {@code true} if at least one Smiler spawned
     */
    public boolean tickLevel324(World world) {
        if (world == null) {
            return false;
        }
        boolean spawnedAny = false;
        for (Player player : world.getPlayers()) {
            if (!isTargetablePlayer(player)) {
                continue;
            }
            Location loc = player.getLocation();
            if (!isEligibleLevel324SpawnPos(loc.getX(), loc.getY(), loc.getZ())) {
                continue;
            }
            if (trySpawnNearPlayer(world, player)) {
                spawnedAny = true;
            }
        }
        return spawnedAny;
    }

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stop();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        BukkitTask task = this.tickTask;
        if (task != null) {
            task.cancel();
            this.tickTask = null;
        }
    }

    public void tickAll() {
        if (Bukkit.getServer() == null) {
            return;
        }

        // 1. Discard Level 1 Smilers immediately if lights are no longer BLACKOUT.
        LightState level1State = flickerEngine != null
                ? flickerEngine.getLightState(BackroomsLevelId.LEVEL1)
                : LightState.BLACKOUT;
        if (shouldDiscardForLightState(BackroomsLevelId.LEVEL1, level1State)) {
            discardAllInWorldKey(BackroomsLevelId.LEVEL1.worldKey());
        }

        // 2. Level 324 periodic 80-tick spawner.
        tickLevel324Spawner();

        // 3. Advance active Smilers and collect players currently under Smiler LOS.
        Set<UUID> playersWithLos = new HashSet<>();
        Iterator<SmilerInstance> it = activeSmilers.iterator();
        while (it.hasNext()) {
            SmilerInstance smiler = it.next();
            if (smiler.isDiscarded()) {
                it.remove();
                continue;
            }
            ItemDisplay display = smiler.getDisplay();
            if (display == null || !display.isValid()) {
                smiler.discard();
                it.remove();
                continue;
            }
            World world = display.getWorld();
            BackroomsLevelId level = BackroomsLevelId.byWorld(world).orElse(null);
            if (level == BackroomsLevelId.LEVEL1 && shouldDiscardForLightState(level, level1State)) {
                smiler.discard();
                it.remove();
                continue;
            }

            boolean hasPlayerInRange = false;
            boolean dispelled = false;
            for (Player player : world.getPlayers()) {
                if (!isTargetablePlayer(player)) {
                    continue;
                }
                Location pLoc = player.getLocation();
                if (SmilerInstance.isInKeepAliveRange(
                        pLoc.getX(), pLoc.getY(), pLoc.getZ(),
                        smiler.getX(), smiler.getY(), smiler.getZ())) {
                    hasPlayerInRange = true;
                }
                if (!SmilerInstance.isInActiveRange(
                        pLoc.getX(), pLoc.getY(), pLoc.getZ(),
                        smiler.getX(), smiler.getY(), smiler.getZ())) {
                    continue;
                }
                Location eye = player.getEyeLocation();
                boolean canSee = hasLineOfSightToSmilerEye(world, eye, smiler);
                if (canSee) {
                    playersWithLos.add(player.getUniqueId());
                }
                if (!smiler.isDisappearing() && canSee) {
                    Vector dir = eye.getDirection();
                    boolean flashlightOn = flashlightManager != null && flashlightManager.isOn(player.getUniqueId());
                    if (SmilerInstance.shouldDispel(
                            dir.getX(), dir.getY(), dir.getZ(),
                            eye.getX(), eye.getY(), eye.getZ(),
                            smiler.getX(), smiler.getY(), smiler.getZ(),
                            true, flashlightOn)) {
                        dispelled = true;
                    }
                }
            }

            smiler.tickLifecycle(hasPlayerInRange, dispelled);
            if (smiler.isDiscarded()) {
                it.remove();
            } else {
                smiler.syncDisplayFrame();
            }
        }

        // 4. Advance server-authoritative glitch ramp & damage for online players.
        tickPlayerGlitchStates(playersWithLos);
    }

    public void discardAllInWorld(World world) {
        if (world == null) {
            return;
        }
        discardAllInWorldKey(worldKeyOf(world));
    }

    public void cleanupAll() {
        stop();
        for (SmilerInstance smiler : activeSmilers) {
            smiler.discard();
        }
        activeSmilers.clear();

        if (shaderChannel != null && Bukkit.getServer() != null) {
            for (UUID uuid : glitchOwnership.snapshotOwned()) {
                PlayerShaderState existing = shaderChannel.stateFor(uuid);
                Float existingTimer = existing != null ? existing.glitchTimer() : null;
                if (glitchOwnership.releaseForReset(uuid, existingTimer)) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null && player.isOnline()) {
                        shaderChannel.update(player, s -> s.glitchTimer(0.0f));
                    }
                }
            }
        }
        glitchOwnership.clear();
        playerGlitchTicks.clear();
        level324SpawnDelays.clear();
    }

    public int getActiveCount() {
        return activeSmilers.size();
    }

    public int getPlayerGlitchTick(UUID playerId) {
        return playerId != null ? playerGlitchTicks.getOrDefault(playerId, 0) : 0;
    }

    public float getPlayerGlitchTimer(UUID playerId) {
        return getPlayerGlitchTick(playerId) / (float) MAX_GLITCH_TICKS;
    }

    public boolean isSmilerOwningGlitch(UUID playerId) {
        return glitchOwnership.isOwned(playerId);
    }

    public int getLevel324SpawnDelay() {
        int minDelay = LEVEL324_SPAWN_DELAY_TICKS;
        for (int delay : level324SpawnDelays.values()) {
            if (delay < minDelay) {
                minDelay = delay;
            }
        }
        return minDelay;
    }

    public int getLevel324SpawnDelay(UUID playerId) {
        return playerId != null
                ? level324SpawnDelays.getOrDefault(playerId, LEVEL324_SPAWN_DELAY_TICKS)
                : LEVEL324_SPAWN_DELAY_TICKS;
    }

    static int stepLevel324Delay(int currentDelay) {
        return currentDelay > 0 ? currentDelay - 1 : 0;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        resetPlayerGlitch(event.getPlayer(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        resetPlayerGlitch(event.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        resetPlayerGlitch(event.getEntity(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        resetPlayerGlitch(event.getPlayer(), false);
    }

    private void resetPlayerGlitch(Player player, boolean checkStateExists) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        playerGlitchTicks.remove(uuid);
        level324SpawnDelays.remove(uuid);
        PlayerShaderState existing = shaderChannel != null ? shaderChannel.stateFor(uuid) : null;
        Float existingTimer = existing != null ? existing.glitchTimer() : null;
        if (glitchOwnership.releaseForReset(uuid, existingTimer)
                && shaderChannel != null
                && (!checkStateExists || existing != null)) {
            shaderChannel.update(player, s -> s.glitchTimer(0.0f));
        }
    }

    private void tickLevel324Spawner() {
        World level324 = resolveLevelWorld(BackroomsLevelId.LEVEL324);
        if (level324 == null) {
            level324SpawnDelays.clear();
            return;
        }
        List<Player> players = level324.getPlayers();
        if (players.isEmpty()) {
            level324SpawnDelays.clear();
            return;
        }
        Set<UUID> onlineInLevel = new HashSet<>(players.size());
        for (Player player : players) {
            UUID uuid = player.getUniqueId();
            onlineInLevel.add(uuid);
            if (!isTargetablePlayer(player)) {
                continue;
            }
            int nextDelay = stepLevel324Delay(level324SpawnDelays.getOrDefault(uuid, LEVEL324_SPAWN_DELAY_TICKS));
            if (nextDelay > 0) {
                level324SpawnDelays.put(uuid, nextDelay);
                continue;
            }
            Location loc = player.getLocation();
            if (!isEligibleLevel324SpawnPos(loc.getX(), loc.getY(), loc.getZ())) {
                level324SpawnDelays.put(uuid, 0);
                continue;
            }
            if (trySpawnNearPlayer(level324, player)) {
                level324SpawnDelays.put(uuid, LEVEL324_SPAWN_DELAY_TICKS);
            } else {
                level324SpawnDelays.put(uuid, 0);
            }
        }
        level324SpawnDelays.keySet().retainAll(onlineInLevel);
    }

    static World resolveLevelWorld(BackroomsLevelId level) {
        if (level == null) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(level.worldKey());
        if (key != null) {
            World byKey = Bukkit.getWorld(key);
            if (byKey != null) {
                return byKey;
            }
        }
        return Bukkit.getWorld(level.bukkitWorldName());
    }

    private boolean trySpawnNearPlayer(World world, Player player) {
        Location pLoc = player.getLocation();
        double angleRadians = random.nextDouble() * (Math.PI * 2.0);
        double[] coords = computeSpawnPosition(pLoc.getX(), pLoc.getY(), pLoc.getZ(), angleRadians);
        int blockX = (int) Math.floor(coords[0]);
        int blockY = (int) Math.floor(coords[1]);
        int blockZ = (int) Math.floor(coords[2]);
        if (!world.isChunkLoaded(blockX >> 4, blockZ >> 4)) {
            return false;
        }
        Block block = world.getBlockAt(blockX, blockY, blockZ);
        if (!block.isPassable()) {
            return false;
        }
        return spawn(new Location(world, coords[0], coords[1], coords[2])) != null;
    }

    private void discardAllInWorldKey(String worldKey) {
        if (worldKey == null) {
            return;
        }
        Iterator<SmilerInstance> it = activeSmilers.iterator();
        while (it.hasNext()) {
            SmilerInstance smiler = it.next();
            if (worldKey.equals(smiler.getWorldKey())) {
                smiler.discard();
                it.remove();
            }
        }
    }

    private void tickPlayerGlitchStates(Set<UUID> playersWithLos) {
        if (playersWithLos.isEmpty() && playerGlitchTicks.isEmpty()) {
            return;
        }
        Set<UUID> candidates = new HashSet<>(playersWithLos.size() + playerGlitchTicks.size());
        candidates.addAll(playersWithLos);
        candidates.addAll(playerGlitchTicks.keySet());

        DamageSource smilerDamage = null;
        for (UUID uuid : candidates) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                playerGlitchTicks.remove(uuid);
                glitchOwnership.relinquish(uuid);
                continue;
            }
            boolean targetable = isTargetablePlayer(player);
            boolean hasLos = targetable && playersWithLos.contains(uuid);
            int current = playerGlitchTicks.getOrDefault(uuid, 0);
            if (!hasLos && current == 0) {
                continue;
            }

            GlitchStepResult result = stepGlitch(current, hasLos);
            if (result.nextTick() > 0) {
                playerGlitchTicks.put(uuid, result.nextTick());
                if (shaderChannel != null) {
                    PlayerShaderState existing = shaderChannel.stateFor(uuid);
                    Float existingTimer = existing != null ? existing.glitchTimer() : null;
                    float nextTimer = result.glitchTimer();
                    GlitchWriteDecision decision = glitchOwnership.evaluateWrite(uuid, existingTimer, nextTimer);
                    if (decision == GlitchWriteDecision.ACQUIRE_AND_WRITE || decision == GlitchWriteDecision.WRITE) {
                        shaderChannel.update(player, s -> s.glitchTimer(nextTimer));
                        glitchOwnership.recordWrite(uuid, nextTimer);
                    }
                }
                if (result.shouldDamage() && targetable) {
                    if (smilerDamage == null) {
                        smilerDamage = resolveSmilerDamageSource();
                    }
                    player.damage(GLITCH_DAMAGE_AMOUNT, smilerDamage);
                }
            } else {
                playerGlitchTicks.remove(uuid);
                PlayerShaderState existing = shaderChannel != null ? shaderChannel.stateFor(uuid) : null;
                Float existingTimer = existing != null ? existing.glitchTimer() : null;
                if (glitchOwnership.releaseForReset(uuid, existingTimer) && shaderChannel != null) {
                    shaderChannel.update(player, s -> s.glitchTimer(0.0f));
                }
            }
        }
    }

    private static boolean isTargetablePlayer(Player player) {
        if (player == null || !player.isOnline() || player.isDead()) {
            return false;
        }
        GameMode mode = player.getGameMode();
        return mode != GameMode.SPECTATOR && mode != GameMode.CREATIVE;
    }

    private static boolean hasLineOfSightToSmilerEye(World world, Location playerEye, SmilerInstance smiler) {
        double dx = smiler.getX() - playerEye.getX();
        double dy = smiler.getEyeY() - playerEye.getY();
        double dz = smiler.getZ() - playerEye.getZ();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist <= EPSILON) {
            return true;
        }
        Vector dir = new Vector(dx / dist, dy / dist, dz / dist);
        RayTraceResult hit = world.rayTraceBlocks(playerEye, dir, dist, FluidCollisionMode.NEVER, true);
        return hit == null;
    }

    private DamageSource resolveSmilerDamageSource() {
        DamageSource cached = cachedSmilerDamageSource;
        if (cached != null) {
            return cached;
        }
        DamageType type = null;
        try {
            Registry<DamageType> registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.DAMAGE_TYPE);
            if (registry != null) {
                type = registry.get(SMILER_DAMAGE_TYPE_KEY);
            }
        } catch (RuntimeException ignored) {
            // Registry lookup unavailable; fall back below.
        }
        if (type != null) {
            DamageSource built = DamageSource.builder(type).build();
            cachedSmilerDamageSource = built;
            return built;
        }
        if (!loggedMissingSmilerDamageType) {
            loggedMissingSmilerDamageType = true;
            if (logger != null) {
                logger.warning("DamageType " + SMILER_DAMAGE_TYPE_KEY
                        + " is unavailable; falling back to DamageType.MAGIC for Smiler glitch damage.");
            }
        }
        DamageSource fallback = cachedFallbackDamageSource;
        if (fallback == null) {
            fallback = DamageSource.builder(DamageType.MAGIC).build();
            cachedFallbackDamageSource = fallback;
        }
        return fallback;
    }

    private static String worldKeyOf(World world) {
        NamespacedKey key = world.getKey();
        return key != null ? key.asString() : world.getName();
    }
}
