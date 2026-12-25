package com.theback.command;

import com.theback.entity.skinwalker.SkinWalkerManager;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Administrative commands {@code /skinwalker <target>} and {@code /release <target>}.
 *
 * <p>Register both {@code new SkinwalkerCommand(manager)} as {@code "skinwalker"} and
 * {@code new SkinwalkerCommand.ReleaseCommand(manager)} as {@code "release"} in
 * {@code TheBackPlugin}.
 */
public final class SkinwalkerCommand implements BasicCommand {
    private final SkinWalkerManager skinWalkerManager;

    public SkinwalkerCommand(SkinWalkerManager skinWalkerManager) {
        this.skinWalkerManager = Objects.requireNonNull(skinWalkerManager, "skinWalkerManager");
    }

    public ReleaseCommand releaseCommand() {
        return new ReleaseCommand(this.skinWalkerManager);
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (!SpbCommand.hasAdminPermission(sender)) {
            sender.sendMessage("You do not have permission to run /skinwalker.");
            return;
        }
        if (args.length != 1) {
            sender.sendMessage("Usage: /skinwalker <target>");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null || !target.isOnline()) {
            sender.sendMessage("Player not found or offline: " + args[0]);
            return;
        }
        if (this.skinWalkerManager.forceCapture(target)) {
            sender.sendMessage("Captured " + target.getName() + " with a SkinWalker.");
        } else {
            sender.sendMessage("Could not capture " + target.getName() + " right now.");
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!SpbCommand.hasAdminPermission(source.getSender()) || args.length > 1) {
            return List.of();
        }
        return suggestOnlinePlayers(args.length == 0 ? "" : args[0]);
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return SpbCommand.hasAdminPermission(sender);
    }

    /**
     * Companion {@code /release <target>} Paper {@link BasicCommand}. Null-safe when no active
     * SkinWalker entity exists.
     */
    public static final class ReleaseCommand implements BasicCommand {
        private final SkinWalkerManager skinWalkerManager;

        public ReleaseCommand(SkinWalkerManager skinWalkerManager) {
            this.skinWalkerManager = Objects.requireNonNull(skinWalkerManager, "skinWalkerManager");
        }

        @Override
        public void execute(CommandSourceStack source, String[] args) {
            CommandSender sender = source.getSender();
            if (!SpbCommand.hasAdminPermission(sender)) {
                sender.sendMessage("You do not have permission to run /release.");
                return;
            }
            if (args.length != 1) {
                sender.sendMessage("Usage: /release <target>");
                return;
            }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                sender.sendMessage("Player not found or offline: " + args[0]);
                return;
            }
            if (this.skinWalkerManager.forceRelease(target)) {
                sender.sendMessage("Released " + target.getName() + " from the SkinWalker.");
            } else {
                sender.sendMessage(target.getName() + " is not currently captured by a SkinWalker.");
            }
        }

        @Override
        public Collection<String> suggest(CommandSourceStack source, String[] args) {
            if (!SpbCommand.hasAdminPermission(source.getSender()) || args.length > 1) {
                return List.of();
            }
            return suggestOnlinePlayers(args.length == 0 ? "" : args[0]);
        }

        @Override
        public boolean canUse(CommandSender sender) {
            return SpbCommand.hasAdminPermission(sender);
        }
    }

    private static List<String> suggestOnlinePlayers(String rawPrefix) {
        String prefix = rawPrefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            String name = player.getName();
            if (prefix.isEmpty() || name.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(name);
            }
        }
        return out;
    }
}
