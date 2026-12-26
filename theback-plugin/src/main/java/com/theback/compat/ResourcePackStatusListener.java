package com.theback.compat;

import com.theback.config.TheBackConfig;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Tracks per-pack resource-pack delivery status across TheBack's 5 deterministic pack slots and
 * handles all five Paper 1.21+ failure statuses ({@code DECLINED}, {@code FAILED_DOWNLOAD},
 * {@code INVALID_URL}, {@code FAILED_RELOAD}, {@code DISCARDED}) without leaving players on
 * untextured {@code note_block} carriers when {@code require-pack} is enabled.
 */
public final class ResourcePackStatusListener implements Listener {
    private static final Map<UUID, String> KNOWN_PACK_SLOTS = Map.of(
            MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, "core-v1_21_9_plus",
            MultiPackDeliveryListener.UUID_CORE_V1_21_4_TO_8, "core-v1_21_4_to_8",
            MultiPackDeliveryListener.UUID_CORE_LEGACY, "core-legacy",
            MultiPackDeliveryListener.UUID_BETTERMODEL, "bettermodel",
            MultiPackDeliveryListener.UUID_BETTERMODEL_LEGACY, "bettermodel-legacy"
    );

    private final Logger logger;
    private volatile TheBackConfig.ResourcePackConfig config;
    private final Map<UUID, Map<UUID, Status>> playerPackStatuses = new ConcurrentHashMap<>();
    private final Set<UUID> kickedPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Boolean> offeredRequirePack = new ConcurrentHashMap<>();

    public enum StatusOutcome {
        IGNORED_DISABLED,
        IGNORED_UNKNOWN_PACK,
        RECORDED,
        WARNED,
        KICKED,
        KICK_CANCELLED
    }

    public ResourcePackStatusListener(Plugin plugin, TheBackConfig.ResourcePackConfig initialConfig) {
        this(Objects.requireNonNull(plugin, "plugin").getLogger(), initialConfig);
    }

    public ResourcePackStatusListener(Logger logger, TheBackConfig.ResourcePackConfig initialConfig) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.config = Objects.requireNonNull(initialConfig, "initialConfig");
    }

    public void applyConfig(TheBackConfig.ResourcePackConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public TheBackConfig.ResourcePackConfig getConfig() {
        return this.config;
    }

    public static String slotLabel(UUID packId) {
        return packId == null ? null : KNOWN_PACK_SLOTS.get(packId);
    }

    public static boolean isFailureStatus(Status status) {
        return switch (status) {
            case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED -> true;
            case ACCEPTED, DOWNLOADED, SUCCESSFULLY_LOADED -> false;
        };
    }

    public int trackedPlayerCount() {
        return playerPackStatuses.size();
    }

    public Status statusFor(UUID playerId, UUID packId) {
        Map<UUID, Status> perPack = playerPackStatuses.get(playerId);
        return perPack == null ? null : perPack.get(packId);
    }

    public Map<UUID, Status> statusesFor(UUID playerId) {
        Map<UUID, Status> perPack = playerPackStatuses.get(playerId);
        if (perPack == null || perPack.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(Map.copyOf(perPack));
    }

    public void recordOfferPolicy(UUID playerId, boolean required) {
        if (playerId != null) {
            offeredRequirePack.put(playerId, required);
        }
    }

    public void clearPlayer(UUID playerId) {
        if (playerId != null) {
            playerPackStatuses.remove(playerId);
            kickedPlayers.remove(playerId);
            offeredRequirePack.remove(playerId);
        }
    }

    /**
     * Records a resource-pack status update for a known TheBack pack slot and executes the
     * configured failure UX action without requiring CraftBukkit runtime state.
     */
    public StatusOutcome handleStatus(
            UUID playerId,
            UUID packId,
            Status status,
            Consumer<String> kickAction,
            Consumer<String> warnAction
    ) {
        return handleStatus(
                playerId,
                packId,
                status,
                kickAction == null ? null : reason -> {
                    kickAction.accept(reason);
                    return true;
                },
                warnAction
        );
    }

    /**
     * Records a resource-pack status update for a known TheBack pack slot and executes the
     * configured failure UX action without requiring CraftBukkit runtime state.
     *
     * @param kickAction returns {@code true} if the player was disconnected, or {@code false} if
     *                   the disconnect was cancelled by another plugin so a later failure can retry
     */
    public StatusOutcome handleStatus(
            UUID playerId,
            UUID packId,
            Status status,
            Predicate<String> kickAction,
            Consumer<String> warnAction
    ) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(status, "status");

        TheBackConfig.ResourcePackConfig cfg = this.config;
        if (!cfg.enabled()) {
            return StatusOutcome.IGNORED_DISABLED;
        }
        String slot = slotLabel(packId);
        if (slot == null) {
            return StatusOutcome.IGNORED_UNKNOWN_PACK;
        }

        playerPackStatuses
                .computeIfAbsent(playerId, ignored -> new ConcurrentHashMap<>())
                .put(packId, status);

        if (!isFailureStatus(status)) {
            return StatusOutcome.RECORDED;
        }

        boolean required = offeredRequirePack.getOrDefault(playerId, cfg.requirePack());
        String hint = troubleshootingHint(status);
        logger.warning("TheBack resource pack failure: player=" + playerId
                + " slot=" + slot
                + " packUuid=" + packId
                + " status=" + status
                + " requirePack=" + required
                + " hint=" + hint);

        if (required) {
            if (kickedPlayers.add(playerId)) {
                String kickMessage = formatKickMessage(slot, status);
                if (kickAction != null) {
                    boolean disconnected = false;
                    try {
                        disconnected = kickAction.test(kickMessage);
                    } finally {
                        if (!disconnected) {
                            kickedPlayers.remove(playerId);
                        }
                    }
                    if (!disconnected) {
                        return StatusOutcome.KICK_CANCELLED;
                    }
                }
                return StatusOutcome.KICKED;
            }
            return StatusOutcome.RECORDED;
        }

        String warnMessage = formatWarningMessage(slot, status);
        if (warnAction != null) {
            warnAction.accept(warnMessage);
        }
        return StatusOutcome.WARNED;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        clearPlayer(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        Player player = event.getPlayer();
        if (!player.isOnline()) {
            return;
        }
        handleStatus(
                player.getUniqueId(),
                event.getID(),
                event.getStatus(),
                message -> {
                    player.kick(Component.text(message), PlayerKickEvent.Cause.RESOURCE_PACK_REJECTION);
                    return !player.isOnline();
                },
                message -> player.sendMessage(Component.text(message))
        );
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        clearPlayer(event.getPlayer().getUniqueId());
    }

    private static String formatKickMessage(String slot, Status status) {
        if (status == Status.DECLINED) {
            return "TheBack requires its server resource packs (missing slot: " + slot
                    + ", status: " + status
                    + "). Edit this server entry, set Server Resource Packs to Enabled, and rejoin.";
        }
        return "TheBack could not load required resource pack slot '" + slot
                + "' (status: " + status
                + "). Check your connection or contact the server operator to verify the pack URL, SHA-1 hash, and archive format.";
    }

    private static String formatWarningMessage(String slot, Status status) {
        if (status == Status.DECLINED) {
            return "[TheBack] Resource pack slot '" + slot + "' was declined (status: " + status
                    + "). Custom blocks and models may appear untextured; set Server Resource Packs to Enabled and rejoin.";
        }
        return "[TheBack] Resource pack slot '" + slot + "' failed to load (status: " + status
                + "). Custom blocks and models may appear untextured; contact the server operator if this persists.";
    }

    private static String troubleshootingHint(Status status) {
        return switch (status) {
            case DECLINED -> "Player declined the pack prompt; advise enabling Server Resource Packs on the server list entry.";
            case FAILED_DOWNLOAD -> "Check pack URL reachability, TLS certificate, and matching 40-char lowercase SHA-1 hash.";
            case INVALID_URL -> "Configured URL is invalid or rejected by client; verify an absolute HTTP(S) URL in config.yml.";
            case FAILED_RELOAD -> "Client failed to reload pack archive; verify zip integrity, JSON syntax, and texture paths.";
            case DISCARDED -> "Client discarded pack (incompatible pack_format or invalid archive); check protocol routing and pack metadata.";
            case ACCEPTED, DOWNLOADED, SUCCESSFULLY_LOADED -> "";
        };
    }
}
