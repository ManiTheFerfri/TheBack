package com.theback.shader;

import com.theback.level.BackroomsLevelId;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Manages per-player {@link PlayerShaderState} and pushes encoded {@code worldDay} (and optional
 * symmetric {@code worldTime} fallback) to clients via {@link Player#setPlayerTime(long, boolean)}.
 *
 * <p>Intercepts vanilla {@code /time} commands targeting any {@code theback:*} world via
 * {@link PlayerCommandPreprocessEvent} and {@link ServerCommandEvent}. World-level
 * {@code TimeSkipEvent} guarding remains owned by {@link com.theback.level.LevelManager} so its
 * re-entrant {@code resettingWorldTime} self-exemption is never bypassed or duplicated.
 */
public final class WorldDayShaderChannel implements Listener {
    public static final String MODE_NATIVE_WORLDDAY = "NATIVE_WORLDDAY";
    public static final String MODE_FALLBACK_WORLDTIME_NON_SUNLIT = "FALLBACK_WORLDTIME_NON_SUNLIT";

    private static final long HEARTBEAT_PERIOD_TICKS = 20L;
    private static final Component TIME_BLOCKED_MSG =
            Component.text("Vanilla /time is disabled inside the Backrooms.", NamedTextColor.RED);
    private static final Function<String, String> BUKKIT_PLAYER_WORLD_RESOLVER = name -> {
        if (Bukkit.getServer() == null) {
            return null;
        }
        Player target = Bukkit.getPlayerExact(name);
        if (target == null || target.getWorld() == null || target.getWorld().getKey() == null) {
            return null;
        }
        return target.getWorld().getKey().asString();
    };

    private final Logger logger;
    private final Map<UUID, PlayerShaderState> states = new ConcurrentHashMap<>();
    private final Set<UUID> warnedNonZeroWorldTime = ConcurrentHashMap.newKeySet();
    private volatile String crossVersionMode;
    private volatile Supplier<Float> poolroomsTimeSupplier;
    private BukkitTask heartbeatTask;

    public WorldDayShaderChannel(Plugin plugin) {
        this(plugin, MODE_NATIVE_WORLDDAY);
    }

    public WorldDayShaderChannel(Plugin plugin, String crossVersionMode) {
        this(Objects.requireNonNull(plugin, "plugin").getLogger(), crossVersionMode);
    }

    public WorldDayShaderChannel(Logger logger, String crossVersionMode) {
        this.logger = Objects.requireNonNull(logger, "logger");
        setCrossVersionMode(crossVersionMode);
    }

    public String getCrossVersionMode() {
        return crossVersionMode;
    }

    public void setCrossVersionMode(String mode) {
        Objects.requireNonNull(mode, "crossVersionMode");
        if (!MODE_NATIVE_WORLDDAY.equals(mode) && !MODE_FALLBACK_WORLDTIME_NON_SUNLIT.equals(mode)) {
            throw new IllegalArgumentException(
                    "Unsupported worldDayCrossVersion mode '" + mode + "'; expected "
                            + MODE_NATIVE_WORLDDAY + " or " + MODE_FALLBACK_WORLDTIME_NON_SUNLIT);
        }
        this.crossVersionMode = mode;
    }

    public void setPoolroomsTimeSupplier(Supplier<Float> poolroomsTimeSupplier) {
        this.poolroomsTimeSupplier = poolroomsTimeSupplier;
    }

    /**
     * Mutates the player's shader state atomically and immediately pushes the encoded time to the
     * client.
     */
    public void update(Player player, Consumer<PlayerShaderState> mutator) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(mutator, "mutator");
        PlayerShaderState state = getOrCreateState(player);
        PlayerShaderState snapshot;
        synchronized (state) {
            mutator.accept(state);
            snapshot = state.copy();
        }
        applySnapshot(player, snapshot);
    }

    /**
     * Synchronizes {@code levelId} from the player's current world and immediately re-applies the
     * encoded player time (or resets player time in the Overworld).
     */
    public void forceSync(Player player) {
        Objects.requireNonNull(player, "player");
        int worldLevelId = resolveLevelId(player.getWorld());
        PlayerShaderState state = getOrCreateState(player);
        PlayerShaderState snapshot;
        synchronized (state) {
            state.levelId(worldLevelId);
            snapshot = state.copy();
        }
        applySnapshot(player, snapshot);
    }

    /**
     * Returns a defensive snapshot copy of the player's current shader state, or {@code null} if
     * the player is not currently tracked.
     */
    public PlayerShaderState stateFor(UUID playerId) {
        if (playerId == null) {
            return null;
        }
        PlayerShaderState state = states.get(playerId);
        if (state == null) {
            return null;
        }
        synchronized (state) {
            return state.copy();
        }
    }

    public void remove(UUID playerId) {
        if (playerId != null) {
            states.remove(playerId);
        }
    }

    /**
     * Starts (or restarts) the 20-tick repeating heartbeat re-syncing all online players currently
     * inside Backrooms worlds.
     */
    public void startHeartbeat(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stopHeartbeat();
        this.heartbeatTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::syncOnlineBackroomsPlayers,
                HEARTBEAT_PERIOD_TICKS,
                HEARTBEAT_PERIOD_TICKS
        );
    }

    public void stopHeartbeat() {
        BukkitTask task = this.heartbeatTask;
        if (task != null) {
            task.cancel();
            this.heartbeatTask = null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        syncOnWorldEntry(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        syncOnWorldEntry(event.getPlayer());
    }

    private void syncOnWorldEntry(Player player) {
        Objects.requireNonNull(player, "player");
        BackroomsLevelId level = BackroomsLevelId.byWorld(player.getWorld()).orElse(BackroomsLevelId.OVERWORLD);
        int worldLevelId = level.worldDayLevelId();
        Float poolroomsTime = null;
        if (level == BackroomsLevelId.POOLROOMS) {
            Supplier<Float> supplier = this.poolroomsTimeSupplier;
            if (supplier != null) {
                poolroomsTime = supplier.get();
            }
        }
        PlayerShaderState state = getOrCreateState(player);
        PlayerShaderState snapshot;
        synchronized (state) {
            state.levelId(worldLevelId);
            if (level != BackroomsLevelId.LEVEL2) {
                state.warpAngle(0.0f);
            }
            if (!level.isBackrooms()) {
                state.glitchTimer(0.0f);
            }
            if (poolroomsTime != null) {
                state.poolroomsTimeOfDay(poolroomsTime);
            }
            snapshot = state.copy();
        }
        applySnapshot(player, snapshot);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (isBlockedTimeCommand(event.getMessage(), player.getWorld())) {
            event.setCancelled(true);
            player.sendMessage(TIME_BLOCKED_MSG);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onServerCommand(ServerCommandEvent event) {
        CommandSender sender = event.getSender();
        World senderWorld = (sender instanceof BlockCommandSender blockSender)
                ? blockSender.getBlock().getWorld()
                : null;
        if (isBlockedTimeCommand("/" + event.getCommand(), senderWorld)) {
            event.setCancelled(true);
            sender.sendMessage(TIME_BLOCKED_MSG);
        }
    }

    public static boolean isBlockedTimeCommand(String rawCommand, World senderWorld) {
        String senderWorldKey = (senderWorld != null && senderWorld.getKey() != null)
                ? senderWorld.getKey().asString()
                : null;
        return isBlockedTimeCommand(rawCommand, senderWorldKey, BUKKIT_PLAYER_WORLD_RESOLVER);
    }

    /**
     * Pure helper checking whether a raw command string attempts to run vanilla {@code /time} or
     * {@code /minecraft:time} targeting any {@code theback:*} dimension, including nested
     * {@code /execute ... in theback:* ... run time ...} forms.
     */
    public static boolean isBlockedTimeCommand(String rawCommand, String senderWorldKey) {
        return isBlockedTimeCommand(rawCommand, senderWorldKey, null);
    }

    /**
     * Pure helper checking whether a raw command string attempts to run vanilla {@code /time} or
     * {@code /minecraft:time} targeting any {@code theback:*} dimension, tracking {@code in <dim>}
     * and {@code at <target>} overrides using {@code playerWorldKeyResolver} when present.
     */
    public static boolean isBlockedTimeCommand(
            String rawCommand,
            String senderWorldKey,
            Function<String, String> playerWorldKeyResolver
    ) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return false;
        }
        String normalized = rawCommand.trim();
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1).trim();
        }
        if (normalized.isEmpty()) {
            return false;
        }
        String[] tokens = normalized.split("\\s+");
        return isBlockedTimeTokens(tokens, 0, senderWorldKey, senderWorldKey, playerWorldKeyResolver);
    }

    private static boolean isBlockedTimeTokens(
            String[] tokens,
            int startIndex,
            String activeWorldKey,
            String senderWorldKey,
            Function<String, String> playerWorldKeyResolver
    ) {
        if (startIndex >= tokens.length) {
            return false;
        }
        String head = stripLeadingSlashes(tokens[startIndex]).toLowerCase(Locale.ROOT);
        if (isTimeCommandName(head)) {
            return isBackroomsWorldKey(activeWorldKey);
        }
        if (!"execute".equals(head) && !"minecraft:execute".equals(head)) {
            return false;
        }
        String currentWorldKey = activeWorldKey;
        boolean sawBackroomsIn = isBackroomsWorldKey(activeWorldKey);
        for (int i = startIndex + 1; i < tokens.length; i++) {
            String token = tokens[i].toLowerCase(Locale.ROOT);
            if ("in".equals(token) && i + 1 < tokens.length) {
                currentWorldKey = tokens[i + 1].toLowerCase(Locale.ROOT);
                if (isBackroomsWorldKey(currentWorldKey)) {
                    sawBackroomsIn = true;
                }
                i++;
            } else if ("at".equals(token) && i + 1 < tokens.length) {
                String target = tokens[i + 1];
                i++;
                String resolvedWorldKey = resolveAtTargetWorldKey(target, senderWorldKey, playerWorldKeyResolver);
                if (resolvedWorldKey != null) {
                    currentWorldKey = resolvedWorldKey.toLowerCase(Locale.ROOT);
                    if (isBackroomsWorldKey(currentWorldKey)) {
                        sawBackroomsIn = true;
                    }
                } else if (sawBackroomsIn || isBackroomsWorldKey(senderWorldKey)) {
                    currentWorldKey = "theback:unknown";
                }
            } else if ("run".equals(token)) {
                return isBlockedTimeTokens(tokens, i + 1, currentWorldKey, senderWorldKey, playerWorldKeyResolver);
            }
        }
        return false;
    }

    private static String resolveAtTargetWorldKey(
            String target,
            String senderWorldKey,
            Function<String, String> playerWorldKeyResolver
    ) {
        if (target == null || target.isBlank()) {
            return null;
        }
        if ("@s".equalsIgnoreCase(target)) {
            return senderWorldKey;
        }
        if (target.startsWith("@")) {
            return null;
        }
        return playerWorldKeyResolver != null ? playerWorldKeyResolver.apply(target) : null;
    }

    private static String stripLeadingSlashes(String token) {
        int idx = 0;
        while (idx < token.length() && token.charAt(idx) == '/') {
            idx++;
        }
        return token.substring(idx);
    }

    private static boolean isTimeCommandName(String cmd) {
        return "time".equals(cmd) || "minecraft:time".equals(cmd);
    }

    private static boolean isBackroomsWorldKey(String worldKey) {
        if (worldKey == null) {
            return false;
        }
        String lower = worldKey.toLowerCase(Locale.ROOT);
        return lower.startsWith("theback:") || BackroomsLevelId.byWorldKey(lower)
                .map(BackroomsLevelId::isBackrooms)
                .orElse(false);
    }

    private void syncOnlineBackroomsPlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (BackroomsLevelId.isBackroomsWorld(player.getWorld())) {
                forceSync(player);
            }
        }
    }

    private PlayerShaderState getOrCreateState(Player player) {
        return states.computeIfAbsent(player.getUniqueId(), ignored ->
                new PlayerShaderState().levelId(resolveLevelId(player.getWorld())));
    }

    private void applySnapshot(Player player, PlayerShaderState state) {
        int levelId = state.levelId();
        if (levelId == 0) {
            player.resetPlayerTime();
            return;
        }
        World world = player.getWorld();
        if (world != null && world.getFullTime() >= WorldDayCodec.TICKS_PER_DAY) {
            UUID worldUid = world.getUID();
            if (warnedNonZeroWorldTime.add(worldUid)) {
                logger.warning("Backrooms world " + world.getName() + " has fullTime=" + world.getFullTime()
                        + " (>= 24000); client worldDay encoding may drift until fullTime is reset to 0.");
            }
        }
        int encodedDay = WorldDayCodec.encodeWorldDay(state);
        int timeOfDay;
        if (MODE_FALLBACK_WORLDTIME_NON_SUNLIT.equals(this.crossVersionMode)) {
            timeOfDay = WorldDayCodec.encodeFallbackWorldTime(state);
        } else {
            timeOfDay = (levelId == 4)
                    ? Math.floorMod(Math.round(state.poolroomsTimeOfDay() * 24000f) + 6000, WorldDayCodec.TICKS_PER_DAY)
                    : 6000;
        }
        player.setPlayerTime(WorldDayCodec.toPlayerTimeTicks(encodedDay, timeOfDay), false);
    }

    private static int resolveLevelId(World world) {
        return BackroomsLevelId.byWorld(world)
                .map(BackroomsLevelId::worldDayLevelId)
                .orElse(0);
    }
}
