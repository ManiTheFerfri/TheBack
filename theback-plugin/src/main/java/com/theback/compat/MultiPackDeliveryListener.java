package com.theback.compat;

import com.theback.config.TheBackConfig;
import com.viaversion.viaversion.api.Via;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

/**
 * Pushes stacked {@code [CorePack, BetterModelPack]} resource packs on player join using
 * {@code replace(false)}, distinct deterministic slot UUIDs, lowercase SHA-1 hashes, and optional
 * ViaVersion protocol detection.
 */
public final class MultiPackDeliveryListener implements Listener {
    public static final int NATIVE_PROTOCOL_VERSION = 774; // 1.21.11
    public static final int PROTOCOL_V1_21_9 = 773;
    public static final int PROTOCOL_V1_21_4 = 769;

    public static final UUID UUID_CORE_V1_21_9_PLUS = slotUuid("core-v1_21_9_plus");
    public static final UUID UUID_CORE_V1_21_4_TO_8 = slotUuid("core-v1_21_4_to_8");
    public static final UUID UUID_CORE_LEGACY = slotUuid("core-legacy");
    public static final UUID UUID_BETTERMODEL = slotUuid("bettermodel");
    public static final UUID UUID_BETTERMODEL_LEGACY = slotUuid("bettermodel-legacy");

    private final Logger logger;
    private volatile TheBackConfig.ResourcePackConfig config;
    private volatile BiConsumer<UUID, Boolean> offerPolicyListener;

    public MultiPackDeliveryListener(Plugin plugin, TheBackConfig.ResourcePackConfig initialConfig) {
        this(Objects.requireNonNull(plugin, "plugin").getLogger(), initialConfig);
    }

    public MultiPackDeliveryListener(Logger logger, TheBackConfig.ResourcePackConfig initialConfig) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.config = Objects.requireNonNull(initialConfig, "initialConfig");
    }

    public record PackSpec(UUID id, String url, String sha1Lower) {
        public PackSpec {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(sha1Lower, "sha1Lower");
        }
    }

    public void applyConfig(TheBackConfig.ResourcePackConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public TheBackConfig.ResourcePackConfig getConfig() {
        return this.config;
    }

    public void setOfferPolicyListener(BiConsumer<UUID, Boolean> listener) {
        this.offerPolicyListener = listener;
    }

    /**
     * Selects the ordered {@code [CorePack, BetterModelPack]} stack matching the client's protocol
     * version, skipping any slot with a blank URL or SHA-1 and normalizing SHA-1 hashes to
     * lowercase.
     */
    public static List<PackSpec> selectPacks(int protocolVersion, TheBackConfig.ResourcePackConfig cfg) {
        if (cfg == null || !cfg.enabled()) {
            return List.of();
        }
        List<PackSpec> result = new ArrayList<>(2);
        if (protocolVersion >= PROTOCOL_V1_21_9) {
            addIfConfigured(result, UUID_CORE_V1_21_9_PLUS, cfg.coreV1219PlusUrl(), cfg.coreV1219PlusSha1());
            addIfConfigured(result, UUID_BETTERMODEL, cfg.betterModelUrl(), cfg.betterModelSha1());
        } else if (protocolVersion >= PROTOCOL_V1_21_4) {
            addIfConfigured(result, UUID_CORE_V1_21_4_TO_8, cfg.coreV1214To8Url(), cfg.coreV1214To8Sha1());
            addIfConfigured(result, UUID_BETTERMODEL, cfg.betterModelUrl(), cfg.betterModelSha1());
        } else {
            addIfConfigured(result, UUID_CORE_LEGACY, cfg.coreLegacyUrl(), cfg.coreLegacySha1());
            if (!isBlank(cfg.betterModelLegacyUrl())) {
                addIfConfigured(result, UUID_BETTERMODEL_LEGACY, cfg.betterModelLegacyUrl(), cfg.betterModelLegacySha1());
            } else {
                addIfConfigured(result, UUID_BETTERMODEL, cfg.betterModelUrl(), cfg.betterModelSha1());
            }
        }
        return List.copyOf(result);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        TheBackConfig.ResourcePackConfig cfg = this.config;
        if (!cfg.enabled()) {
            return;
        }
        Player player = event.getPlayer();
        int protocolVersion = resolveProtocolVersion(player.getUniqueId());
        List<PackSpec> specs = selectPacks(protocolVersion, cfg);
        if (specs.isEmpty()) {
            return;
        }
        List<ResourcePackInfo> infos = new ArrayList<>(specs.size());
        for (PackSpec spec : specs) {
            try {
                infos.add(ResourcePackInfo.resourcePackInfo(spec.id(), URI.create(spec.url()), spec.sha1Lower()));
            } catch (IllegalArgumentException ex) {
                logger.warning("Skipping resource pack " + spec.id() + " due to invalid URL '" + spec.url() + "': " + ex.getMessage());
            }
        }
        if (infos.isEmpty()) {
            return;
        }
        BiConsumer<UUID, Boolean> listener = this.offerPolicyListener;
        if (listener != null) {
            listener.accept(player.getUniqueId(), cfg.requirePack());
        }
        player.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(infos)
                .replace(false)
                .required(cfg.requirePack())
                .build());
    }

    private int resolveProtocolVersion(UUID playerId) {
        if (!Bukkit.getPluginManager().isPluginEnabled("ViaVersion")) {
            return NATIVE_PROTOCOL_VERSION;
        }
        try {
            return ViaVersionBridge.getPlayerVersion(playerId);
        } catch (LinkageError | RuntimeException ex) {
            logger.warning("ViaVersion protocol lookup failed for " + playerId + "; falling back to protocol "
                    + NATIVE_PROTOCOL_VERSION + ": " + ex.getMessage());
            return NATIVE_PROTOCOL_VERSION;
        }
    }

    private static void addIfConfigured(List<PackSpec> target, UUID slotId, String url, String sha1) {
        if (isBlank(url) || isBlank(sha1)) {
            return;
        }
        target.add(new PackSpec(slotId, url.trim(), sha1.trim().toLowerCase(Locale.ROOT)));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static UUID slotUuid(String slotName) {
        return UUID.nameUUIDFromBytes(slotName.getBytes(StandardCharsets.UTF_8));
    }

    private static final class ViaVersionBridge {
        private ViaVersionBridge() {
        }

        static int getPlayerVersion(UUID playerId) {
            return Via.getAPI().getPlayerVersion(playerId);
        }
    }
}
