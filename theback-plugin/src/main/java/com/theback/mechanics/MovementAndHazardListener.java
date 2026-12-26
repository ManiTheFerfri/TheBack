package com.theback.mechanics;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import com.theback.carrier.CarrierDefinition;
import com.theback.carrier.CarrierRegistry;
import com.theback.level.BackroomsLevelId;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.BoundingBox;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Handles Backrooms movement constraints and environmental hazards:
 * <ul>
 *     <li>No-jump via transient {@code Attribute.JUMP_STRENGTH} modifier ({@code -1.0} {@code MULTIPLY_SCALAR_1})</li>
 *     <li>Carpet zero fall damage ({@code spb-revamped:carpet_block})</li>
 *     <li>Poolrooms acid water ({@code 1.0f/t} {@code theback:acid_water} when {@code !isNoon()})</li>
 *     <li>Nametag hiding via scoreboard team {@code theback_hidden}</li>
 * </ul>
 */
public final class MovementAndHazardListener implements Listener {
    public static final String CARPET_BLOCK_ID = "spb-revamped:carpet_block";
    public static final NamespacedKey NO_JUMP_MODIFIER_KEY = new NamespacedKey("theback", "no_jump");
    public static final double NO_JUMP_AMOUNT = -1.0;
    public static final AttributeModifier.Operation NO_JUMP_OPERATION =
            AttributeModifier.Operation.MULTIPLY_SCALAR_1;

    public static final NamespacedKey ACID_WATER_DAMAGE_TYPE_KEY = new NamespacedKey("theback", "acid_water");
    public static final double ACID_WATER_DAMAGE = 1.0;

    public static final String HIDDEN_NAMETAG_TEAM_NAME = "theback_hidden";

    private final CarrierRegistry carrierRegistry;
    private final Supplier<Boolean> poolroomsNoonSupplier;
    private final Logger logger;
    private final Map<UUID, String> previousTeamName = new ConcurrentHashMap<>();

    private BukkitTask tickTask;
    private volatile DamageSource cachedAcidWaterDamageSource;
    private volatile boolean loggedMissingAcidDamageType;

    public MovementAndHazardListener(CarrierRegistry carrierRegistry) {
        this(carrierRegistry, () -> true, null);
    }

    public MovementAndHazardListener(
            CarrierRegistry carrierRegistry,
            Supplier<Boolean> poolroomsNoonSupplier
    ) {
        this(carrierRegistry, poolroomsNoonSupplier, null);
    }

    public MovementAndHazardListener(
            CarrierRegistry carrierRegistry,
            Supplier<Boolean> poolroomsNoonSupplier,
            Logger logger
    ) {
        this.carrierRegistry = Objects.requireNonNull(carrierRegistry, "carrierRegistry");
        this.poolroomsNoonSupplier = poolroomsNoonSupplier != null ? poolroomsNoonSupplier : () -> true;
        this.logger = logger;
    }

    /**
     * Pure predicate matching upstream {@code DisableJumpMixin}:
     * blocks jumping in Backrooms unless touching water, Creative, or Spectator.
     */
    public static boolean shouldBlockJump(boolean isBackroomsWorld, boolean inWater, boolean creativeOrSpectator) {
        return isBackroomsWorld && !inWater && !creativeOrSpectator;
    }

    /**
     * Pure predicate matching upstream {@code PoolroomsBackroomsLevel.isNoon()}:
     * noon is {@code true} at {@code 0.0} and {@code 0.5} (midnight), {@code false} at {@code 0.25} and {@code 0.75}.
     */
    public static boolean isPoolroomsNoon(float timeOfDay) {
        return timeOfDay != 0.25f && timeOfDay != 0.75f;
    }

    /**
     * Pure predicate matching upstream {@code EntityMixin.acidWater()}.
     */
    public static boolean shouldApplyAcidWater(BackroomsLevelId level, boolean poolroomsNoon, boolean inWater) {
        return level == BackroomsLevelId.POOLROOMS && !poolroomsNoon && inWater;
    }

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stop();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
    }

    public void tickAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            syncPlayer(player);
        }
        tickAcidWater();
    }

    public void syncPlayer(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        syncJumpStrength(player, player.getGameMode());
        syncNametagVisibility(player);
    }

    public void tickAcidWater() {
        if (Boolean.TRUE.equals(poolroomsNoonSupplier.get())) {
            return;
        }
        DamageSource acidSource = null;
        for (World world : Bukkit.getWorlds()) {
            BackroomsLevelId level = BackroomsLevelId.byWorld(world).orElse(null);
            if (level != BackroomsLevelId.POOLROOMS) {
                continue;
            }
            for (LivingEntity entity : world.getLivingEntities()) {
                if (!entity.isValid() || entity.isDead()) {
                    continue;
                }
                if (shouldApplyAcidWater(level, false, entity.isInWater())) {
                    if (acidSource == null) {
                        acidSource = resolveAcidWaterDamageSource();
                    }
                    entity.damage(ACID_WATER_DAMAGE, acidSource);
                }
            }
        }
    }

    public void restoreJumpStrength(Player player) {
        if (player == null) {
            return;
        }
        AttributeInstance attr = player.getAttribute(Attribute.JUMP_STRENGTH);
        if (attr != null && attr.getModifier(NO_JUMP_MODIFIER_KEY) != null) {
            attr.removeModifier(NO_JUMP_MODIFIER_KEY);
        }
    }

    public void restoreAllJumpStrength() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            restoreJumpStrength(player);
        }
    }

    public void cleanupAll() {
        stop();
        restoreAllJumpStrength();
        for (Player player : Bukkit.getOnlinePlayers()) {
            removeFromHiddenTeam(player);
        }
        previousTeamName.clear();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerJump(PlayerJumpEvent event) {
        Player player = event.getPlayer();
        boolean inBackrooms = BackroomsLevelId.isBackroomsWorld(player.getWorld());
        GameMode mode = player.getGameMode();
        boolean creativeOrSpectator = mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR;
        if (shouldBlockJump(inBackrooms, player.isInWater(), creativeOrSpectator)) {
            event.setCancelled(true);
        }
    }

    public static final double DEFAULT_FOOTPRINT_HALF_WIDTH = 0.3;
    private static final double FOOTPRINT_EDGE_EPS = 1.0E-6;

    /**
     * Returns {@code true} if any block overlapped by the horizontal footprint
     * {@code [minX, maxX] x [minZ, maxZ]} satisfies {@code isCarpetXZ}.
     * Slightly insets non-degenerate bounds so grazing an exact block boundary plane does not
     * count as standing on the adjacent block.
     */
    static boolean isFootprintOnCarpet(
            double minX,
            double maxX,
            double minZ,
            double maxZ,
            BiPredicate<Integer, Integer> isCarpetXZ
    ) {
        double qMinX = (maxX - minX > 2.0 * FOOTPRINT_EDGE_EPS) ? minX + FOOTPRINT_EDGE_EPS : minX;
        double qMaxX = (maxX - minX > 2.0 * FOOTPRINT_EDGE_EPS) ? maxX - FOOTPRINT_EDGE_EPS : maxX;
        double qMinZ = (maxZ - minZ > 2.0 * FOOTPRINT_EDGE_EPS) ? minZ + FOOTPRINT_EDGE_EPS : minZ;
        double qMaxZ = (maxZ - minZ > 2.0 * FOOTPRINT_EDGE_EPS) ? maxZ - FOOTPRINT_EDGE_EPS : maxZ;

        int x0 = Location.locToBlock(qMinX);
        int x1 = Location.locToBlock(qMaxX);
        int z0 = Location.locToBlock(qMinZ);
        int z1 = Location.locToBlock(qMaxZ);
        for (int bx = x0; bx <= x1; bx++) {
            for (int bz = z0; bz <= z1; bz++) {
                if (isCarpetXZ.test(bx, bz)) {
                    return true;
                }
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) {
            return;
        }
        Entity entity = event.getEntity();
        Location loc = entity.getLocation();
        World world = loc.getWorld();
        if (world == null || !BackroomsLevelId.isBackroomsWorld(world)) {
            return;
        }
        BoundingBox box = entity.getBoundingBox();
        double minX = box != null ? box.getMinX() : loc.getX() - DEFAULT_FOOTPRINT_HALF_WIDTH;
        double maxX = box != null ? box.getMaxX() : loc.getX() + DEFAULT_FOOTPRINT_HALF_WIDTH;
        double minZ = box != null ? box.getMinZ() : loc.getZ() - DEFAULT_FOOTPRINT_HALF_WIDTH;
        double maxZ = box != null ? box.getMaxZ() : loc.getZ() + DEFAULT_FOOTPRINT_HALF_WIDTH;
        int sampleY = Location.locToBlock(loc.getY() - 0.05);
        if (isFootprintOnCarpet(minX, maxX, minZ, maxZ, (bx, bz) -> {
            Block blockBelow = world.getBlockAt(bx, sampleY, bz);
            CarrierDefinition.CarrierState state = carrierRegistry.byBlockData(blockBelow.getBlockData());
            return state != null && CARPET_BLOCK_ID.equals(state.upstreamBlockId());
        })) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        syncPlayer(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        syncPlayer(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerGameModeChange(PlayerGameModeChangeEvent event) {
        syncJumpStrength(event.getPlayer(), event.getNewGameMode());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        World targetWorld = event.getRespawnLocation().getWorld();
        if (targetWorld == null) {
            targetWorld = player.getWorld();
        }
        syncJumpStrength(player, targetWorld, player.getGameMode());
        syncNametagVisibility(player, targetWorld);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        restoreJumpStrength(player);
        removeFromHiddenTeam(player);
    }

    private void syncJumpStrength(Player player, GameMode gameMode) {
        syncJumpStrength(player, player.getWorld(), gameMode);
    }

    private void syncJumpStrength(Player player, World world, GameMode gameMode) {
        boolean inBackrooms = BackroomsLevelId.isBackroomsWorld(world);
        boolean creativeOrSpectator = gameMode == GameMode.CREATIVE || gameMode == GameMode.SPECTATOR;
        boolean block = shouldBlockJump(inBackrooms, player.isInWater(), creativeOrSpectator);

        AttributeInstance attr = player.getAttribute(Attribute.JUMP_STRENGTH);
        if (attr == null) {
            return;
        }
        AttributeModifier existing = attr.getModifier(NO_JUMP_MODIFIER_KEY);
        if (block) {
            if (existing == null) {
                attr.addTransientModifier(new AttributeModifier(
                        NO_JUMP_MODIFIER_KEY,
                        NO_JUMP_AMOUNT,
                        NO_JUMP_OPERATION
                ));
            }
        } else if (existing != null) {
            attr.removeModifier(NO_JUMP_MODIFIER_KEY);
        }
    }

    private void syncNametagVisibility(Player player) {
        syncNametagVisibility(player, player.getWorld());
    }

    private void syncNametagVisibility(Player player, World world) {
        if (BackroomsLevelId.isBackroomsWorld(world)) {
            Team team = getOrCreateHiddenTeam();
            if (team != null && !team.hasEntry(player.getName())) {
                Scoreboard main = team.getScoreboard();
                if (main != null) {
                    Team current = main.getEntryTeam(player.getName());
                    if (current != null && !HIDDEN_NAMETAG_TEAM_NAME.equals(current.getName())) {
                        previousTeamName.put(player.getUniqueId(), current.getName());
                    } else {
                        previousTeamName.remove(player.getUniqueId());
                    }
                }
                team.addEntry(player.getName());
            }
        } else {
            removeFromHiddenTeam(player);
        }
    }

    private Team getOrCreateHiddenTeam() {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            return null;
        }
        Scoreboard main = manager.getMainScoreboard();
        Team team = main.getTeam(HIDDEN_NAMETAG_TEAM_NAME);
        if (team == null) {
            team = main.registerNewTeam(HIDDEN_NAMETAG_TEAM_NAME);
        }
        if (team.getOption(Team.Option.NAME_TAG_VISIBILITY) != Team.OptionStatus.NEVER) {
            team.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
        }
        return team;
    }

    private Team getHiddenTeamIfExists() {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            return null;
        }
        return manager.getMainScoreboard().getTeam(HIDDEN_NAMETAG_TEAM_NAME);
    }

    private void removeFromHiddenTeam(Player player) {
        Team team = getHiddenTeamIfExists();
        if (team != null && team.hasEntry(player.getName())) {
            team.removeEntry(player.getName());
        }
        String prevName = previousTeamName.remove(player.getUniqueId());
        if (prevName != null) {
            ScoreboardManager manager = Bukkit.getScoreboardManager();
            if (manager != null) {
                Team prev = manager.getMainScoreboard().getTeam(prevName);
                if (prev != null) {
                    prev.addEntry(player.getName());
                }
            }
        }
    }

    private DamageSource resolveAcidWaterDamageSource() {
        DamageSource cached = cachedAcidWaterDamageSource;
        if (cached != null) {
            return cached;
        }
        DamageType type = null;
        try {
            Registry<DamageType> registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.DAMAGE_TYPE);
            if (registry != null) {
                type = registry.get(ACID_WATER_DAMAGE_TYPE_KEY);
            }
        } catch (RuntimeException ignored) {
            // Registry lookup unavailable; fall back below.
        }
        if (type != null) {
            DamageSource built = DamageSource.builder(type).build();
            cachedAcidWaterDamageSource = built;
            return built;
        }
        if (!loggedMissingAcidDamageType) {
            loggedMissingAcidDamageType = true;
            if (logger != null) {
                logger.warning("DamageType " + ACID_WATER_DAMAGE_TYPE_KEY
                        + " is unavailable; falling back to DamageType.MAGIC for Poolrooms acid water.");
            }
        }
        return DamageSource.builder(DamageType.MAGIC).build();
    }
}
