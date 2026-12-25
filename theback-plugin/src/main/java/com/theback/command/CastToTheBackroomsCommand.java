package com.theback.command;

import com.theback.cutscene.CutsceneManager;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * {@code /casttothebackrooms <targets>} administrative command.
 *
 * <p>Resolves all matching players from {@code targets} (supporting player names, {@code @a},
 * {@code @p}, {@code @s}, {@code @r}) and delegates each to
 * {@link CutsceneManager#triggerCastToBackrooms(Player)}.
 */
public final class CastToTheBackroomsCommand implements BasicCommand {
    public static final String COMMAND_NAME = "casttothebackrooms";
    private static final List<String> SELECTORS = List.of("@a", "@p", "@s", "@r");

    private final BiFunction<CommandSender, String, List<Player>> selectorResolver;
    private final Consumer<Player> triggerCast;
    private final Predicate<CommandSender> permissionCheck;

    public CastToTheBackroomsCommand(CutsceneManager cutsceneManager) {
        this(
                CastToTheBackroomsCommand::resolvePlayersWithBukkit,
                Objects.requireNonNull(cutsceneManager, "cutsceneManager")::triggerCastToBackrooms,
                SpbCommand::hasAdminPermission
        );
    }

    public CastToTheBackroomsCommand(
            BiFunction<CommandSender, String, List<Player>> selectorResolver,
            Consumer<Player> triggerCast,
            Predicate<CommandSender> permissionCheck
    ) {
        this.selectorResolver = Objects.requireNonNull(selectorResolver, "selectorResolver");
        this.triggerCast = Objects.requireNonNull(triggerCast, "triggerCast");
        this.permissionCheck = Objects.requireNonNull(permissionCheck, "permissionCheck");
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (!permissionCheck.test(sender)) {
            sender.sendMessage("You do not have permission to use /" + COMMAND_NAME + ".");
            return;
        }
        if (args.length < 1 || args[0].isBlank()) {
            sender.sendMessage("Usage: /" + COMMAND_NAME + " <targets>");
            return;
        }

        List<Player> targets;
        try {
            targets = selectorResolver.apply(sender, args[0]);
        } catch (IllegalArgumentException ex) {
            sender.sendMessage("Invalid target selector: " + ex.getMessage());
            return;
        }

        if (targets.isEmpty()) {
            sender.sendMessage("No matching players found for '" + args[0] + "'.");
            return;
        }

        for (Player target : targets) {
            triggerCast.accept(target);
        }
        sender.sendMessage("Casting " + targets.size() + " player(s) to the Backrooms.");
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!permissionCheck.test(source.getSender()) || args.length > 1) {
            return List.of();
        }
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        Set<String> candidates = new LinkedHashSet<>(SELECTORS);
        for (Player online : Bukkit.getOnlinePlayers()) {
            candidates.add(online.getName());
        }
        List<String> out = new ArrayList<>();
        for (String c : candidates) {
            if (prefix.isEmpty() || c.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(c);
            }
        }
        return out;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return permissionCheck.test(sender);
    }

    private static List<Player> resolvePlayersWithBukkit(CommandSender sender, String selector) {
        List<Player> out = new ArrayList<>();
        if (selector.startsWith("@")) {
            for (Entity entity : Bukkit.selectEntities(sender, selector)) {
                if (entity instanceof Player player) {
                    out.add(player);
                }
            }
            return out;
        }
        Player exact = Bukkit.getPlayerExact(selector);
        if (exact != null) {
            out.add(exact);
            return out;
        }
        for (Entity entity : Bukkit.selectEntities(sender, selector)) {
            if (entity instanceof Player player) {
                out.add(player);
            }
        }
        return out;
    }
}
