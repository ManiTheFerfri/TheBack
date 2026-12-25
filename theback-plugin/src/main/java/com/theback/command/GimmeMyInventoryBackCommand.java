package com.theback.command;

import com.theback.session.SessionLifecycleManager;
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
 * {@code /gimmmiemyinventoryback <targets>} (exact upstream triple-{@code m} literal).
 *
 * <p>Fixes upstream's early-{@code return} bug so ALL target players matched by the selector are
 * processed. Routes every target with a stashed session through {@link SessionLifecycleManager#restoreForAdmin(Player)}
 * and drains {@code theback:pending_overflow} once {@code .bin} is deleted and unquarantined.
 */
public final class GimmeMyInventoryBackCommand implements BasicCommand {
    public static final String COMMAND_NAME = "gimmmiemyinventoryback";
    private static final List<String> SELECTORS = List.of("@a", "@p", "@s", "@r");

    private final BiFunction<CommandSender, String, List<Player>> selectorResolver;
    private final Predicate<Player> hasSession;
    private final Predicate<Player> restoreForAdmin;
    private final Predicate<Player> drainPendingOverflow;
    private final Predicate<CommandSender> permissionCheck;
    private final Consumer<Player> beforeRestore;

    public GimmeMyInventoryBackCommand(SessionLifecycleManager lifecycleManager) {
        this(lifecycleManager, p -> {});
    }

    public GimmeMyInventoryBackCommand(SessionLifecycleManager lifecycleManager, Consumer<Player> beforeRestore) {
        this(
                GimmeMyInventoryBackCommand::resolvePlayersWithBukkit,
                p -> lifecycleManager.hasSession(p.getUniqueId()),
                lifecycleManager::restoreForAdmin,
                lifecycleManager::drainPendingOverflow,
                SpbCommand::hasAdminPermission,
                beforeRestore
        );
        Objects.requireNonNull(lifecycleManager, "lifecycleManager");
    }

    public GimmeMyInventoryBackCommand(
            BiFunction<CommandSender, String, List<Player>> selectorResolver,
            Predicate<Player> hasSession,
            Predicate<Player> restoreForAdmin,
            Predicate<Player> drainPendingOverflow,
            Predicate<CommandSender> permissionCheck
    ) {
        this(selectorResolver, hasSession, restoreForAdmin, drainPendingOverflow, permissionCheck, p -> {});
    }

    public GimmeMyInventoryBackCommand(
            BiFunction<CommandSender, String, List<Player>> selectorResolver,
            Predicate<Player> hasSession,
            Predicate<Player> restoreForAdmin,
            Predicate<Player> drainPendingOverflow,
            Predicate<CommandSender> permissionCheck,
            Consumer<Player> beforeRestore
    ) {
        this.selectorResolver = Objects.requireNonNull(selectorResolver, "selectorResolver");
        this.hasSession = Objects.requireNonNull(hasSession, "hasSession");
        this.restoreForAdmin = Objects.requireNonNull(restoreForAdmin, "restoreForAdmin");
        this.drainPendingOverflow = Objects.requireNonNull(drainPendingOverflow, "drainPendingOverflow");
        this.permissionCheck = Objects.requireNonNull(permissionCheck, "permissionCheck");
        this.beforeRestore = Objects.requireNonNull(beforeRestore, "beforeRestore");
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

        int restoredCount = 0;
        int drainedCount = 0;
        int pendingCount = 0;

        for (Player target : targets) {
            if (hasSession.test(target)) {
                beforeRestore.accept(target);
                boolean restored = restoreForAdmin.test(target);
                if (restored) {
                    restoredCount++;
                    // Drain pending overflow only after .bin is deleted and Restore Quarantine lifts.
                    if (!drainPendingOverflow.test(target)) {
                        pendingCount++;
                    }
                } else {
                    pendingCount++;
                }
            } else {
                if (drainPendingOverflow.test(target)) {
                    drainedCount++;
                } else {
                    pendingCount++;
                }
            }
        }

        sender.sendMessage("Processed " + targets.size() + " player(s): "
                + restoredCount + " restored, "
                + drainedCount + " overflow drained, "
                + pendingCount + " pending/quarantined.");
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
