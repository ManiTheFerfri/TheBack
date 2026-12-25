package com.theback.command;

import com.theback.events.AllEvents;
import com.theback.events.BackroomsEvent;
import com.theback.events.WorldEventScheduler;
import com.theback.level.BackroomsLevelId;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * {@code /backroomsevent <flicker|blackout|intercom|music|ambience|warp|sunset>} administrative
 * command matching upstream {@code EventCommand}, with two fixes:
 * <ul>
 *     <li>Level 2 {@code ambience} dispatches {@code Level2Ambience} (not upstream's mistaken
 *         {@code Level1Ambience}).</li>
 *     <li>Level 324 {@code ambience} dispatches {@code ScreechSoundEvent} so all 12 active events
 *         are manually triggerable.</li>
 * </ul>
 */
public final class BackroomsEventCommand implements BasicCommand {
    public static final String COMMAND_NAME = "backroomsevent";
    public static final String ADMIN_PERMISSION = SpbCommand.ADMIN_PERMISSION;
    private static final List<String> SUBCOMMANDS = List.of(
            "flicker", "blackout", "intercom", "music", "ambience", "warp", "sunset"
    );

    private final WorldEventScheduler scheduler;
    private final Function<CommandSourceStack, Optional<BackroomsLevelId>> levelResolver;
    private final Predicate<CommandSender> permissionCheck;

    public BackroomsEventCommand(WorldEventScheduler scheduler) {
        this(
                scheduler,
                BackroomsEventCommand::resolveLevelFromSource,
                SpbCommand::hasAdminPermission
        );
    }

    public BackroomsEventCommand(
            WorldEventScheduler scheduler,
            Function<CommandSourceStack, Optional<BackroomsLevelId>> levelResolver,
            Predicate<CommandSender> permissionCheck
    ) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.levelResolver = Objects.requireNonNull(levelResolver, "levelResolver");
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
            sender.sendMessage("Usage: /" + COMMAND_NAME + " <" + String.join("|", SUBCOMMANDS) + ">");
            return;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!SUBCOMMANDS.contains(sub)) {
            sender.sendMessage("Unknown event: " + args[0]
                    + ". Valid events: " + String.join(", ", SUBCOMMANDS));
            return;
        }

        Optional<BackroomsLevelId> levelOpt = levelResolver.apply(source);
        if (levelOpt.isEmpty() || !levelOpt.get().isBackrooms()) {
            sender.sendMessage("You must execute /" + COMMAND_NAME + " inside a Backrooms dimension"
                    + " (or use /execute in <dimension> at <target> run /" + COMMAND_NAME + " " + sub + ").");
            return;
        }

        BackroomsLevelId level = levelOpt.get();
        Optional<BackroomsEvent> valid = AllEvents.createForLevel(level, sub);
        if (valid.isEmpty()) {
            sender.sendMessage(invalidLevelMessage(sub));
            return;
        }

        BackroomsEvent started = scheduler.triggerEvent(level, valid.get());
        sender.sendMessage("Triggered " + started.getClass().getSimpleName()
                + " in " + level.levelId() + " (" + level.worldKey() + ").");
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!permissionCheck.test(source.getSender()) || args.length > 1) {
            return List.of();
        }
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String sub : SUBCOMMANDS) {
            if (prefix.isEmpty() || sub.startsWith(prefix)) {
                out.add(sub);
            }
        }
        return out;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return permissionCheck.test(sender);
    }

    /**
     * Resolves the target Backrooms level from Paper's {@link CommandSourceStack} (respecting
     * {@code /execute in <dim> at <target>}), falling back to sender world for players and command
     * blocks.
     */
    public static Optional<BackroomsLevelId> resolveLevelFromSource(CommandSourceStack source) {
        if (source == null) {
            return Optional.empty();
        }
        Location loc = source.getLocation();
        if (loc != null && loc.getWorld() != null) {
            return BackroomsLevelId.byWorld(loc.getWorld());
        }
        CommandSender sender = source.getSender();
        World senderWorld = null;
        if (sender instanceof Player player) {
            senderWorld = player.getWorld();
        } else if (sender instanceof BlockCommandSender blockSender) {
            senderWorld = blockSender.getBlock().getWorld();
        }
        return senderWorld != null ? BackroomsLevelId.byWorld(senderWorld) : Optional.empty();
    }

    private static String invalidLevelMessage(String sub) {
        return switch (sub) {
            case "flicker" -> "Event 'flicker' only occurs in Level 0, Level 1, and Level 324.";
            case "blackout" -> "Event 'blackout' only occurs in Level 0 and Level 1.";
            case "intercom", "music" -> "Event '" + sub + "' only occurs in Level 0.";
            case "ambience" -> "Event 'ambience' only occurs in Level 1, Level 2, The Poolrooms, Infinite Field, or Level 324.";
            case "warp" -> "Event 'warp' only occurs in Level 2.";
            case "sunset" -> "Event 'sunset' only occurs in The Poolrooms.";
            default -> "Unknown event: " + sub;
        };
    }
}
