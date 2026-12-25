package com.theback.command;

import com.theback.level.BackroomsLevelId;
import com.theback.level.LevelManager;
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

/**
 * {@code /level <levelId>} teleport command matching upstream {@code LevelCommand}
 * (spawn coordinates with yaw {@code 0f}, pitch {@code 90f}).
 */
public final class LevelCommand implements BasicCommand {
    public static final String ADMIN_PERMISSION = SpbCommand.ADMIN_PERMISSION;
    private static final float SPAWN_YAW = 0.0f;
    private static final float SPAWN_PITCH = 90.0f;

    private final LevelManager levelManager;

    public LevelCommand(LevelManager levelManager) {
        this.levelManager = Objects.requireNonNull(levelManager, "levelManager");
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
        World target = levelManager.getWorld(level);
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
