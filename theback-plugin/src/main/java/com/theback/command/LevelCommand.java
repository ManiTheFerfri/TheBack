package com.theback.command;

import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
import com.theback.session.SessionLifecycleManager;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * {@code /level <levelId>} teleport command matching upstream {@code LevelCommand}
 * (spawn coordinates with yaw {@code 0f}, pitch {@code 90f}).
 */
public final class LevelCommand implements BasicCommand {
    public static final String ADMIN_PERMISSION = SpbCommand.ADMIN_PERMISSION;
    private static final float SPAWN_YAW = 0.0f;
    private static final float SPAWN_PITCH = 90.0f;

    private final Function<BackroomsLevelId, World> worldResolver;
    private final Predicate<UUID> hasSessionPredicate;
    private final Predicate<Player> overworldEscapeHandler;
    private final Consumer<Player> onEscapeSucceeded;

    public LevelCommand(LevelManager levelManager) {
        this(levelManager, (SessionLifecycleManager) null, p -> {});
    }

    public LevelCommand(LevelManager levelManager, SessionLifecycleManager sessionLifecycleManager) {
        this(levelManager, sessionLifecycleManager, p -> {});
    }

    public LevelCommand(
            LevelManager levelManager,
            SessionLifecycleManager sessionLifecycleManager,
            Consumer<Player> onEscapeSucceeded
    ) {
        this(
                Objects.requireNonNull(levelManager, "levelManager")::getWorld,
                sessionLifecycleManager != null ? sessionLifecycleManager::hasSession : id -> false,
                sessionLifecycleManager != null ? p -> sessionLifecycleManager.escapeToOverworld(p, false) : p -> false,
                onEscapeSucceeded
        );
    }

    LevelCommand(
            Function<BackroomsLevelId, World> worldResolver,
            Predicate<UUID> hasSessionPredicate,
            Predicate<Player> overworldEscapeHandler
    ) {
        this(worldResolver, hasSessionPredicate, overworldEscapeHandler, p -> {});
    }

    LevelCommand(
            Function<BackroomsLevelId, World> worldResolver,
            Predicate<UUID> hasSessionPredicate,
            Predicate<Player> overworldEscapeHandler,
            Consumer<Player> onEscapeSucceeded
    ) {
        this.worldResolver = Objects.requireNonNull(worldResolver, "worldResolver");
        this.hasSessionPredicate = Objects.requireNonNull(hasSessionPredicate, "hasSessionPredicate");
        this.overworldEscapeHandler = Objects.requireNonNull(overworldEscapeHandler, "overworldEscapeHandler");
        this.onEscapeSucceeded = Objects.requireNonNull(onEscapeSucceeded, "onEscapeSucceeded");
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (!SpbCommand.hasAdminPermission(sender)) {
            sender.sendMessage("You do not have permission to use /level.");
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use /level.");
            return;
        }
        if (args.length < 1) {
            sender.sendMessage("Usage: /level <levelId>");
            return;
        }

        Optional<BackroomsLevelId> opt = BackroomsLevelId.byLevelId(args[0]);
        if (opt.isEmpty()) {
            sender.sendMessage("Unknown level: " + args[0]);
            return;
        }

        BackroomsLevelId level = opt.get();
        if (level == BackroomsLevelId.OVERWORLD && hasSessionPredicate.test(player.getUniqueId())) {
            boolean escaped = overworldEscapeHandler.test(player);
            if (escaped) {
                onEscapeSucceeded.accept(player);
                sender.sendMessage("Returned to the Overworld and restored your inventory.");
            } else {
                sender.sendMessage("Could not restore your Backrooms session automatically; run /gimmmiemyinventoryback or check server logs.");
            }
            return;
        }
        World target = worldResolver.apply(level);
        if (target == null) {
            sender.sendMessage("World not loaded for level " + level.levelId() + " (" + level.worldKey() + ").");
            return;
        }

        Location dest = level.spawnPos().toLocation(target, SPAWN_YAW, SPAWN_PITCH);
        player.teleport(dest);
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!SpbCommand.hasAdminPermission(source.getSender())) {
            return List.of();
        }
        if (args.length > 1) {
            return List.of();
        }
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (BackroomsLevelId level : BackroomsLevelId.values()) {
            if (prefix.isEmpty() || level.levelId().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(level.levelId());
            }
        }
        return out;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return SpbCommand.hasAdminPermission(sender);
    }
}
