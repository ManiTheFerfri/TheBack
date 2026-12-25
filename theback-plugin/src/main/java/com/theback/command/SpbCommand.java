package com.theback.command;

import com.theback.config.TheBackConfig;
import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.light.LightLeaseRegistry;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@code /spb} administrative and player utility command.
 */
public final class SpbCommand implements BasicCommand {
    public static final String ADMIN_PERMISSION = "theback.admin";
    private static final List<String> ADMIN_SUBCOMMANDS = List.of("info", "reload", "selftest", "reset", "leave", "gamerule", "summon");
    private static final List<String> PLAYER_SUBCOMMANDS = List.of("leave");

    private final String version;
    private final LevelManager levelManager;
    private final Function<BackroomsLevelId, World> worldLookup;
    private final LightLeaseRegistry lightLeaseRegistry;
    private final Supplier<TheBackConfig> configSupplier;
    private final Supplier<TheBackConfig.ReloadResult> reloadHandler;
    private final Consumer<CommandSender> selfTestRunner;
    private final Function<Player, Boolean> leaveHandler;
    private final java.util.function.Predicate<Player> leaveBlocked;
    private final BiFunction<Player, String, Boolean> summonHandler;

    public SpbCommand(
            String version,
            LevelManager levelManager,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner
    ) {
        this(
                version,
                levelManager,
                Objects.requireNonNull(levelManager, "levelManager")::getWorld,
                lightLeaseRegistry,
                configSupplier,
                reloadHandler,
                selfTestRunner,
                null
        );
    }

    public SpbCommand(
            String version,
            LevelManager levelManager,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner,
            Function<Player, Boolean> leaveHandler
    ) {
        this(version, levelManager, lightLeaseRegistry, configSupplier, reloadHandler, selfTestRunner, leaveHandler, p -> false);
    }

    public SpbCommand(
            String version,
            LevelManager levelManager,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner,
            Function<Player, Boolean> leaveHandler,
            java.util.function.Predicate<Player> leaveBlocked
    ) {
        this(
                version,
                levelManager,
                Objects.requireNonNull(levelManager, "levelManager")::getWorld,
                lightLeaseRegistry,
                configSupplier,
                reloadHandler,
                selfTestRunner,
                leaveHandler,
                leaveBlocked,
                null
        );
    }

    public SpbCommand(
            String version,
            LevelManager levelManager,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner,
            Function<Player, Boolean> leaveHandler,
            java.util.function.Predicate<Player> leaveBlocked,
            BiFunction<Player, String, Boolean> summonHandler
    ) {
        this(
                version,
                levelManager,
                Objects.requireNonNull(levelManager, "levelManager")::getWorld,
                lightLeaseRegistry,
                configSupplier,
                reloadHandler,
                selfTestRunner,
                leaveHandler,
                leaveBlocked,
                summonHandler
        );
    }

    SpbCommand(
            String version,
            LevelManager levelManager,
            Function<BackroomsLevelId, World> worldLookup,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner
    ) {
        this(version, levelManager, worldLookup, lightLeaseRegistry, configSupplier, reloadHandler, selfTestRunner, null, p -> false);
    }

    SpbCommand(
            String version,
            LevelManager levelManager,
            Function<BackroomsLevelId, World> worldLookup,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner,
            Function<Player, Boolean> leaveHandler
    ) {
        this(version, levelManager, worldLookup, lightLeaseRegistry, configSupplier, reloadHandler, selfTestRunner, leaveHandler, p -> false);
    }

    SpbCommand(
            String version,
            LevelManager levelManager,
            Function<BackroomsLevelId, World> worldLookup,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner,
            Function<Player, Boolean> leaveHandler,
            java.util.function.Predicate<Player> leaveBlocked
    ) {
        this(version, levelManager, worldLookup, lightLeaseRegistry, configSupplier, reloadHandler, selfTestRunner, leaveHandler, leaveBlocked, null);
    }

    SpbCommand(
            String version,
            LevelManager levelManager,
            Function<BackroomsLevelId, World> worldLookup,
            LightLeaseRegistry lightLeaseRegistry,
            Supplier<TheBackConfig> configSupplier,
            Supplier<TheBackConfig.ReloadResult> reloadHandler,
            Consumer<CommandSender> selfTestRunner,
            Function<Player, Boolean> leaveHandler,
            java.util.function.Predicate<Player> leaveBlocked,
            BiFunction<Player, String, Boolean> summonHandler
    ) {
        this.version = Objects.requireNonNull(version, "version");
        this.levelManager = Objects.requireNonNull(levelManager, "levelManager");
        this.worldLookup = Objects.requireNonNull(worldLookup, "worldLookup");
        this.lightLeaseRegistry = Objects.requireNonNull(lightLeaseRegistry, "lightLeaseRegistry");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.reloadHandler = Objects.requireNonNull(reloadHandler, "reloadHandler");
        this.selfTestRunner = Objects.requireNonNull(selfTestRunner, "selfTestRunner");
        this.leaveHandler = leaveHandler;
        this.leaveBlocked = Objects.requireNonNull(leaveBlocked, "leaveBlocked");
        this.summonHandler = summonHandler;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (args.length == 0) {
            if (hasAdminPermission(sender)) {
                sendUsage(sender);
            } else {
                sender.sendMessage("Usage: /spb leave");
            }
            return;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if ("leave".equals(sub)) {
            handleLeave(sender);
            return;
        }

        if (!hasAdminPermission(sender)) {
            sender.sendMessage("You do not have permission to run /spb " + sub + ".");
            return;
        }

        switch (sub) {
            case "info" -> handleInfo(sender);
            case "reload" -> handleReload(sender);
            case "selftest" -> handleSelfTest(sender);
            case "reset" -> handleReset(sender, args);
            case "gamerule" -> handleGameRule(sender, args);
            case "summon" -> handleSummon(sender, args);
            default -> sendUsage(sender);
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        boolean admin = hasAdminPermission(sender);

        if (args.length == 0 || args.length == 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            List<String> pool = admin ? ADMIN_SUBCOMMANDS : PLAYER_SUBCOMMANDS;
            return filterPrefix(pool, prefix);
        }
        if (!admin) {
            return List.of();
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if ("reset".equals(sub) && args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> ids = new ArrayList<>();
            for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
                ids.add(level.levelId());
            }
            return filterPrefix(ids, prefix);
        }
        if ("gamerule".equals(sub)) {
            if (args.length == 2) {
                return filterPrefix(List.of("stuck_in_the_backrooms"), args[1].toLowerCase(Locale.ROOT));
            }
            if (args.length == 3 && "stuck_in_the_backrooms".equalsIgnoreCase(args[1])) {
                return filterPrefix(List.of("true", "false"), args[2].toLowerCase(Locale.ROOT));
            }
        }
        if ("summon".equals(sub) && args.length == 2) {
            return filterPrefix(List.of("walker", "smiler"), args[1].toLowerCase(Locale.ROOT));
        }
        return List.of();
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return true; // /spb leave is available to players; admin subcommands enforce ADMIN_PERMISSION
    }

    private void handleInfo(CommandSender sender) {
        TheBackConfig cfg = configSupplier.get();
        sender.sendMessage("=== TheBack v" + version + " ===");
        sender.sendMessage("rng-mode=" + cfg.world().rngMode()
                + ", exit-spawn-radius=" + cfg.world().exitSpawnRadius()
                + ", stuck_in_the_backrooms=" + levelManager.isStuckInTheBackrooms()
                + ", activeLightLeases=" + lightLeaseRegistry.activeLeaseCount());
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            World world = worldLookup.apply(level);
            if (world == null) {
                sender.sendMessage(" - " + level.levelId() + " (" + level.worldKey() + "): NOT LOADED");
            } else {
                sender.sendMessage(" - " + level.levelId() + " (" + world.getName()
                        + "): minY=" + world.getMinHeight()
                        + ", skylight=" + world.hasSkyLight()
                        + ", fullTime=" + world.getFullTime()
                        + ", players=" + world.getPlayers().size());
            }
        }
    }

    private void handleReload(CommandSender sender) {
        TheBackConfig.ReloadResult result;
        try {
            result = reloadHandler.get();
        } catch (RuntimeException ex) {
            sender.sendMessage("Reload failed: " + ex.getMessage());
            return;
        }
        sender.sendMessage("TheBack config reloaded.");
        if (!result.restartRequiredWarnings().isEmpty()) {
            sender.sendMessage("Restart required for boot-only keys:");
            for (String warning : result.restartRequiredWarnings()) {
                sender.sendMessage(" - " + warning);
            }
        }
    }

    private void handleSelfTest(CommandSender sender) {
        sender.sendMessage("Running TheBack self-test...");
        selfTestRunner.accept(sender);
    }

    private void handleReset(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("Usage: /spb reset <level>");
            return;
        }
        Optional<BackroomsLevelId> opt = BackroomsLevelId.byLevelId(args[1]);
        if (opt.isEmpty() || !opt.get().isBackrooms()) {
            sender.sendMessage("Unknown Backrooms level: " + args[1]);
            return;
        }
        BackroomsLevelId level = opt.get();
        World world = worldLookup.apply(level);
        if (world != null && !world.getPlayers().isEmpty()) {
            sender.sendMessage("Cannot reset " + level.levelId() + ": " + world.getPlayers().size()
                    + " player(s) are currently inside.");
            return;
        }
        String folderName = world != null && world.getWorldFolder() != null
                ? world.getWorldFolder().getName()
                : level.bukkitWorldName();
        sender.sendMessage("Live disk reset for " + level.levelId()
                + " is not supported while the server is running. Stop the server and remove '"
                + folderName + "' to regenerate cleanly.");
    }

    private void handleLeave(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use /spb leave.");
            return;
        }
        if (!BackroomsLevelId.isBackroomsWorld(player.getWorld())) {
            player.sendMessage("You are not currently inside the Backrooms.");
            return;
        }
        if (levelManager.isStuckInTheBackrooms()) {
            player.sendMessage("stuck_in_the_backrooms is enabled; you cannot leave the Backrooms.");
            return;
        }
        if (leaveBlocked.test(player)) {
            player.sendMessage("You cannot leave right now.");
            return;
        }
        if (leaveHandler != null) {
            if (Boolean.TRUE.equals(leaveHandler.apply(player))) {
                player.sendMessage("Returned to the Overworld.");
            } else if (!BackroomsLevelId.isBackroomsWorld(player.getWorld())) {
                player.sendMessage("Returned to the Overworld, but your inventory restore is still pending. Please wait a moment.");
            } else {
                player.sendMessage("Could not return you to the Overworld.");
            }
            return;
        }
        World overworld = worldLookup.apply(BackroomsLevelId.OVERWORLD);
        if (overworld == null) {
            player.sendMessage("Overworld is not loaded.");
            return;
        }
        if (!player.teleport(overworld.getSpawnLocation())) {
            player.sendMessage("Could not return you to the Overworld.");
            return;
        }
        player.sendMessage("Returned to the Overworld.");
    }

    private void handleGameRule(CommandSender sender, String[] args) {
        if (args.length < 2 || !"stuck_in_the_backrooms".equalsIgnoreCase(args[1])) {
            sender.sendMessage("Usage: /spb gamerule stuck_in_the_backrooms [true|false]");
            return;
        }
        if (args.length == 2) {
            sender.sendMessage("stuck_in_the_backrooms = " + levelManager.isStuckInTheBackrooms());
            return;
        }
        String raw = args[2].toLowerCase(Locale.ROOT);
        if (!"true".equals(raw) && !"false".equals(raw)) {
            sender.sendMessage("Invalid boolean value: " + args[2] + " (expected true or false)");
            return;
        }
        boolean value = Boolean.parseBoolean(raw);
        levelManager.setStuckInTheBackrooms(value);
        sender.sendMessage("stuck_in_the_backrooms set to " + value + ".");
    }

    private void handleSummon(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use /spb summon.");
            return;
        }
        if (args.length != 2) {
            sender.sendMessage("Usage: /spb summon <walker|smiler>");
            return;
        }
        String kind = args[1].toLowerCase(Locale.ROOT);
        if (!"walker".equals(kind) && !"smiler".equals(kind)) {
            sender.sendMessage("Unknown entity type: " + args[1] + " (expected walker or smiler)");
            return;
        }
        if (summonHandler == null) {
            player.sendMessage("Entity summoning is not available.");
            return;
        }
        if (!Boolean.TRUE.equals(summonHandler.apply(player, kind))) {
            player.sendMessage("Could not summon " + kind + " at your location.");
            return;
        }
        player.sendMessage("Summoned " + kind + " at your location.");
    }

    private static void sendUsage(CommandSender sender) {
        sender.sendMessage("Usage: /spb <info|reload|selftest|reset <level>|leave|gamerule stuck_in_the_backrooms [true|false]|summon <walker|smiler>>");
    }

    static boolean hasAdminPermission(CommandSender sender) {
        return sender.isOp() || sender.hasPermission(ADMIN_PERMISSION);
    }

    private static List<String> filterPrefix(List<String> candidates, String prefix) {
        if (prefix.isEmpty()) {
            return candidates;
        }
        List<String> out = new ArrayList<>();
        for (String c : candidates) {
            if (c.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(c);
            }
        }
        return out;
    }
}
