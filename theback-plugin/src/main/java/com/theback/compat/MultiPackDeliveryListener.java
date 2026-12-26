package com.theback.compat;

import com.theback.config.TheBackConfig;
import com.viaversion.viaversion.api.Via;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.plugin.Plugin;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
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

    private final Plugin plugin;
    private final Logger logger;
    private volatile TheBackConfig.ResourcePackConfig config;
    private volatile BiConsumer<UUID, Boolean> offerPolicyListener;

    public MultiPackDeliveryListener(Plugin plugin, TheBackConfig.ResourcePackConfig initialConfig) {
        this(Objects.requireNonNull(plugin, "plugin"), plugin.getLogger(), initialConfig);
    }

    public MultiPackDeliveryListener(Logger logger, TheBackConfig.ResourcePackConfig initialConfig) {
        this(null, Objects.requireNonNull(logger, "logger"), initialConfig);
    }

    private MultiPackDeliveryListener(Plugin plugin, Logger logger, TheBackConfig.ResourcePackConfig initialConfig) {
        this.plugin = plugin;
        this.logger = Objects.requireNonNull(logger, "logger");
        this.config = Objects.requireNonNull(initialConfig, "initialConfig");
        logConfigWarnings(this.config, this.logger);
    }

    public record PackSpec(UUID id, String url, String sha1Lower) {
        public PackSpec {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(sha1Lower, "sha1Lower");
        }
    }

    /**
     * Join-time delivery plan produced from protocol routing and URL validation.
     * When {@code kickReason} is non-null, the server requests a fail-closed disconnect instead of
     * offering untextured {@code note_block} carriers. Note that Bukkit's {@link PlayerKickEvent}
     * remains cancellable by other plugins; cancellation overrides rejection and is logged at
     * {@code SEVERE} level.
     */
    public record JoinPlan(List<PackSpec> validPacks, String kickReason, List<String> warnings) {
        public JoinPlan {
            validPacks = List.copyOf(Objects.requireNonNull(validPacks, "validPacks"));
            warnings = List.copyOf(Objects.requireNonNull(warnings, "warnings"));
        }
    }

    public void applyConfig(TheBackConfig.ResourcePackConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        logConfigWarnings(this.config, this.logger);
    }

    public TheBackConfig.ResourcePackConfig getConfig() {
        return this.config;
    }

    public void setOfferPolicyListener(BiConsumer<UUID, Boolean> listener) {
        this.offerPolicyListener = listener;
    }

    /**
     * Validates a configured resource-pack URL as an absolute {@code http://} or {@code https://}
     * URI with a non-blank host.
     */
    public static boolean isValidHttpUrl(String url) {
        if (isBlank(url)) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null
                    && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && host != null
                    && !host.isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /**
     * Guards against ViaVersion returning {@code -1} ({@code ProtocolVersion.unknown}) or any
     * non-positive protocol integer, routing unknown/unmapped clients to the server's native
     * protocol instead of misrouting them to the legacy {@code 1.21.0–1.21.3} pack.
     */
    public static int normalizeProtocolVersion(int protocolVersion, Logger logger) {
        if (protocolVersion <= 0) {
            if (logger != null) {
                logger.warning("Unknown/invalid client protocol version " + protocolVersion
                        + "; defaulting to native protocol " + NATIVE_PROTOCOL_VERSION + ".");
            }
            return NATIVE_PROTOCOL_VERSION;
        }
        return protocolVersion;
    }

    /**
     * Returns operator-facing configuration warnings for enabled resource-pack configs:
     * half-configured URL/SHA-1 pairs, invalid HTTP(S) URLs, and configs where all three
     * primary Core tiers are blank while {@code enabled: true}.
     * Intentionally unconfigured optional or unused version tiers do not emit warnings.
     */
    public static List<String> validateConfig(TheBackConfig.ResourcePackConfig cfg) {
        if (cfg == null || !cfg.enabled()) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>();
        checkSlotConfig(warnings, "core-v1-21-9-plus", cfg.coreV1219PlusUrl(), cfg.coreV1219PlusSha1());
        checkSlotConfig(warnings, "core-v1-21-4-to-8", cfg.coreV1214To8Url(), cfg.coreV1214To8Sha1());
        checkSlotConfig(warnings, "core-legacy", cfg.coreLegacyUrl(), cfg.coreLegacySha1());
        checkSlotConfig(warnings, "bettermodel", cfg.betterModelUrl(), cfg.betterModelSha1());
        checkSlotConfig(warnings, "bettermodel-legacy", cfg.betterModelLegacyUrl(), cfg.betterModelLegacySha1());

        boolean allCoreBlank = isBlank(cfg.coreV1219PlusUrl()) && isBlank(cfg.coreV1219PlusSha1())
                && isBlank(cfg.coreV1214To8Url()) && isBlank(cfg.coreV1214To8Sha1())
                && isBlank(cfg.coreLegacyUrl()) && isBlank(cfg.coreLegacySha1());
        if (allCoreBlank) {
            warnings.add("All core resource pack tiers (core-v1-21-9-plus, core-v1-21-4-to-8, core-legacy) "
                    + "are unconfigured while resource-pack.enabled=true.");
        }
        return List.copyOf(warnings);
    }

    /**
     * Selects the ordered {@code [CorePack, BetterModelPack]} stack matching the client's protocol
     * version, skipping any slot with a blank URL or SHA-1 and normalizing SHA-1 hashes to
     * lowercase. Non-positive protocol versions fall back to {@link #NATIVE_PROTOCOL_VERSION}.
     * Legacy clients ({@code <= 768}) never fall back to the incompatible {@code 1.21.4+}
     * {@link #UUID_BETTERMODEL} pack.
     */
    public static List<PackSpec> selectPacks(int protocolVersion, TheBackConfig.ResourcePackConfig cfg) {
        return selectPacks(protocolVersion, cfg, null);
    }

    public static List<PackSpec> selectPacks(int protocolVersion, TheBackConfig.ResourcePackConfig cfg, Logger logger) {
        if (cfg == null || !cfg.enabled()) {
            return List.of();
        }
        int effectiveProtocol = normalizeProtocolVersion(protocolVersion, logger);
        List<PackSpec> result = new ArrayList<>(2);
        if (effectiveProtocol >= PROTOCOL_V1_21_9) {
            addIfConfigured(result, UUID_CORE_V1_21_9_PLUS, cfg.coreV1219PlusUrl(), cfg.coreV1219PlusSha1());
            addIfConfigured(result, UUID_BETTERMODEL, cfg.betterModelUrl(), cfg.betterModelSha1());
        } else if (effectiveProtocol >= PROTOCOL_V1_21_4) {
            addIfConfigured(result, UUID_CORE_V1_21_4_TO_8, cfg.coreV1214To8Url(), cfg.coreV1214To8Sha1());
            addIfConfigured(result, UUID_BETTERMODEL, cfg.betterModelUrl(), cfg.betterModelSha1());
        } else {
            addIfConfigured(result, UUID_CORE_LEGACY, cfg.coreLegacyUrl(), cfg.coreLegacySha1());
            if (!isBlank(cfg.betterModelLegacyUrl()) && !isBlank(cfg.betterModelLegacySha1())) {
                addIfConfigured(result, UUID_BETTERMODEL_LEGACY, cfg.betterModelLegacyUrl(), cfg.betterModelLegacySha1());
            } else if (logger != null) {
                logger.warning("Omitting BetterModel pack for legacy protocol " + effectiveProtocol
                        + ": bettermodel-legacy-url/sha1 not both configured. "
                        + "Refusing to fall back to incompatible 1.21.4+ BetterModel pack (min_format 46).");
            }
        }
        return List.copyOf(result);
    }

    /**
     * Resolves protocol routing, validates pack URLs as HTTP(S), and determines whether entry
     * must fail closed when {@code require-pack: true} and the tier's Core pack is missing or invalid.
     */
    public static JoinPlan planJoinDelivery(int protocolVersion, TheBackConfig.ResourcePackConfig cfg, Logger logger) {
        if (cfg == null || !cfg.enabled()) {
            return new JoinPlan(List.of(), null, List.of());
        }
        int effectiveProtocol = normalizeProtocolVersion(protocolVersion, logger);
        UUID expectedCoreId = expectedCoreSlotFor(effectiveProtocol);
        String expectedCoreLabel = coreSlotLabel(expectedCoreId);

        List<PackSpec> specs = selectPacks(effectiveProtocol, cfg, logger);
        List<PackSpec> valid = new ArrayList<>(specs.size());
        List<String> warnings = new ArrayList<>();
        boolean hasValidCore = false;

        for (PackSpec spec : specs) {
            if (!isValidHttpUrl(spec.url())) {
                String msg = "Skipping resource pack " + spec.id()
                        + " due to invalid HTTP(S) URL (must be an absolute http:// or https:// URL with a non-blank host).";
                warnings.add(msg);
                if (logger != null) {
                    logger.warning(msg);
                }
                continue;
            }
            valid.add(spec);
            if (spec.id().equals(expectedCoreId)) {
                hasValidCore = true;
            }
        }

        if (!hasValidCore) {
            String missingMsg = "Required core resource pack slot '" + expectedCoreLabel
                    + "' is missing or invalid for protocol " + effectiveProtocol + ".";
            if (cfg.requirePack()) {
                if (logger != null) {
                    logger.severe(missingMsg + " Refusing player entry because resource-pack.require-pack=true. "
                            + "Configure valid HTTP(S) URL + 40-char SHA-1 in config.yml, or set resource-pack.enabled=false / require-pack=false.");
                }
                String kickReason = "TheBack could not deliver required resource pack slot '" + expectedCoreLabel
                        + "' (server configuration error: missing or invalid URL/SHA-1). Contact the server operator.";
                warnings.add(missingMsg);
                return new JoinPlan(List.of(), kickReason, warnings);
            }
            warnings.add(missingMsg);
            if (logger != null) {
                logger.warning(missingMsg + " Continuing without core pack because resource-pack.require-pack=false.");
            }
        }

        return new JoinPlan(valid, null, warnings);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        TheBackConfig.ResourcePackConfig cfg = this.config;
        if (!cfg.enabled()) {
            return;
        }
        Player player = event.getPlayer();
        int protocolVersion = resolveProtocolVersion(player.getUniqueId());
        JoinPlan plan = planJoinDelivery(protocolVersion, cfg, logger);
        if (plan.kickReason() != null) {
            String kickReason = plan.kickReason();
            Runnable kickTask = () -> {
                if (!player.isOnline()) {
                    return;
                }
                performRequiredKick(
                        player.getUniqueId(),
                        kickReason,
                        reason -> {
                            player.kick(Component.text(reason), PlayerKickEvent.Cause.RESOURCE_PACK_REJECTION);
                            return !player.isOnline();
                        },
                        logger
                );
            };
            // Defer kick until PlayerJoinEvent dispatch completes so MONITOR join handlers finish
            // before any disconnect/quit cleanup runs.
            if (plugin != null) {
                Bukkit.getScheduler().runTask(plugin, kickTask);
            } else {
                kickTask.run();
            }
            return;
        }
        if (plan.validPacks().isEmpty()) {
            return;
        }
        List<ResourcePackInfo> infos = new ArrayList<>(plan.validPacks().size());
        for (PackSpec spec : plan.validPacks()) {
            infos.add(ResourcePackInfo.resourcePackInfo(spec.id(), URI.create(spec.url()), spec.sha1Lower()));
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
            return normalizeProtocolVersion(ViaVersionBridge.getPlayerVersion(playerId), logger);
        } catch (LinkageError | RuntimeException ex) {
            logger.warning("ViaVersion protocol lookup failed for " + playerId + "; falling back to protocol "
                    + NATIVE_PROTOCOL_VERSION + ": " + ex.getMessage());
            return NATIVE_PROTOCOL_VERSION;
        }
    }

    private static void logConfigWarnings(TheBackConfig.ResourcePackConfig cfg, Logger logger) {
        for (String warning : validateConfig(cfg)) {
            logger.warning("[ResourcePack] " + warning);
        }
    }

    private static void checkSlotConfig(List<String> warnings, String slotName, String url, String sha1) {
        boolean blankUrl = isBlank(url);
        boolean blankSha1 = isBlank(sha1);
        if (blankUrl && blankSha1) {
            return;
        }
        if (blankUrl != blankSha1) {
            warnings.add("Slot '" + slotName + "' is half-configured (url=" + (blankUrl ? "empty" : "set")
                    + ", sha1=" + (blankSha1 ? "empty" : "set") + "); both URL and 40-char SHA-1 are required.");
            return;
        }
        if (!isValidHttpUrl(url)) {
            warnings.add("Slot '" + slotName
                    + "' has an invalid HTTP(S) URL (must be an absolute http:// or https:// URL with a non-blank host).");
        }
    }

    static boolean performRequiredKick(UUID playerId, String kickReason, Predicate<String> kickAction, Logger logger) {
        boolean disconnected = kickAction.test(kickReason);
        if (!disconnected && logger != null) {
            logger.severe("Required resource-pack kick for player " + playerId
                    + " was cancelled by another plugin (PlayerKickEvent); player remains connected without required core pack.");
        }
        return disconnected;
    }

    private static UUID expectedCoreSlotFor(int effectiveProtocol) {
        if (effectiveProtocol >= PROTOCOL_V1_21_9) {
            return UUID_CORE_V1_21_9_PLUS;
        }
        if (effectiveProtocol >= PROTOCOL_V1_21_4) {
            return UUID_CORE_V1_21_4_TO_8;
        }
        return UUID_CORE_LEGACY;
    }

    private static String coreSlotLabel(UUID slotId) {
        if (UUID_CORE_V1_21_9_PLUS.equals(slotId)) {
            return "core-v1_21_9_plus";
        }
        if (UUID_CORE_V1_21_4_TO_8.equals(slotId)) {
            return "core-v1_21_4_to_8";
        }
        return "core-legacy";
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
