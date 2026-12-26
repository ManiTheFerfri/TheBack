package com.theback.compat;

import com.theback.compat.MultiPackDeliveryListener.PackSpec;
import com.theback.compat.ResourcePackStatusListener.StatusOutcome;
import com.theback.config.TheBackConfig;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtocolPackSelectorTest {
    private static final String SHA_V1219 = "111111111111111111111111111111111111111A";
    private static final String SHA_V1214 = "222222222222222222222222222222222222222B";
    private static final String SHA_LEGACY = "333333333333333333333333333333333333333C";
    private static final String SHA_BM = "444444444444444444444444444444444444444D";
    private static final String SHA_BM_LEGACY = "555555555555555555555555555555555555555E";

    private static final String URL_V1219 = "https://cdn.example.invalid/TheBack-RP-v1_21_9_plus.zip";
    private static final String URL_V1214 = "https://cdn.example.invalid/TheBack-RP-v1_21_4_to_8.zip";
    private static final String URL_LEGACY = "https://cdn.example.invalid/TheBack-RP-Legacy.zip";
    private static final String URL_BM = "https://cdn.example.invalid/BetterModel.zip";
    private static final String URL_BM_LEGACY = "https://cdn.example.invalid/BetterModel-Legacy.zip";

    private static final List<UUID> ALL_KNOWN_PACK_IDS = List.of(
            MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS,
            MultiPackDeliveryListener.UUID_CORE_V1_21_4_TO_8,
            MultiPackDeliveryListener.UUID_CORE_LEGACY,
            MultiPackDeliveryListener.UUID_BETTERMODEL,
            MultiPackDeliveryListener.UUID_BETTERMODEL_LEGACY
    );

    private static TheBackConfig.ResourcePackConfig fullConfig(boolean enabled, boolean requirePack, String bmLegacyUrl, String bmLegacySha1) {
        return new TheBackConfig.ResourcePackConfig(
                enabled,
                requirePack,
                URL_V1219,
                SHA_V1219,
                URL_V1214,
                SHA_V1214,
                URL_LEGACY,
                SHA_LEGACY,
                URL_BM,
                SHA_BM,
                bmLegacyUrl,
                bmLegacySha1
        );
    }

    private static CapturingLogger newCapturingLogger() {
        Logger logger = Logger.getLogger("ProtocolPackSelectorTest-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        CapturingHandler handler = new CapturingHandler();
        logger.addHandler(handler);
        return new CapturingLogger(logger, handler);
    }

    @ParameterizedTest
    @ValueSource(ints = {767, 768})
    void legacyProtocolsSelectLegacyCoreAndBetterModelLegacy(int protocol) {
        TheBackConfig.ResourcePackConfig cfg = fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY);
        List<PackSpec> packs = MultiPackDeliveryListener.selectPacks(protocol, cfg);

        assertEquals(2, packs.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_LEGACY, packs.get(0).id());
        assertEquals(URL_LEGACY, packs.get(0).url());
        assertEquals(SHA_LEGACY.toLowerCase(), packs.get(0).sha1Lower());
        assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL_LEGACY, packs.get(1).id());
        assertEquals(URL_BM_LEGACY, packs.get(1).url());
        assertEquals(SHA_BM_LEGACY.toLowerCase(), packs.get(1).sha1Lower());
    }

    @ParameterizedTest
    @ValueSource(ints = {767, 768})
    void legacyProtocolsDoNotFallBackToIncompatibleStandardBetterModelWhenLegacyUnconfigured(int protocol) {
        // Blank legacy URL + SHA-1 must omit BetterModel (never push min_format 46 standard pack to 1.21.0-1.21.3).
        CapturingLogger capBlank = newCapturingLogger();
        TheBackConfig.ResourcePackConfig cfgBlank = fullConfig(true, true, "   ", "");
        List<PackSpec> packsBlank = MultiPackDeliveryListener.selectPacks(protocol, cfgBlank, capBlank.logger());

        assertEquals(1, packsBlank.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_LEGACY, packsBlank.get(0).id());
        assertEquals(URL_LEGACY, packsBlank.get(0).url());
        assertTrue(capBlank.handler().messages.stream().anyMatch(m -> m.contains("min_format 46")),
                "Expected warning explaining legacy omission: " + capBlank.handler().messages);

        // Half-configured legacy URL (URL set, SHA-1 blank) must also omit BetterModel instead of falling back.
        CapturingLogger capHalf = newCapturingLogger();
        TheBackConfig.ResourcePackConfig cfgHalf = fullConfig(true, true, URL_BM_LEGACY, "");
        List<PackSpec> packsHalf = MultiPackDeliveryListener.selectPacks(protocol, cfgHalf, capHalf.logger());

        assertEquals(1, packsHalf.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_LEGACY, packsHalf.get(0).id());
        assertFalse(capHalf.handler().messages.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, -42})
    void nonPositiveProtocolsRouteToNativeModernPackInsteadOfLegacy(int protocol) {
        CapturingLogger cap = newCapturingLogger();
        TheBackConfig.ResourcePackConfig cfg = fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY);

        assertEquals(MultiPackDeliveryListener.NATIVE_PROTOCOL_VERSION,
                MultiPackDeliveryListener.normalizeProtocolVersion(protocol, cap.logger()));
        assertTrue(cap.handler().messages.stream().anyMatch(m -> m.contains("defaulting to native protocol 774")));

        List<PackSpec> packs = MultiPackDeliveryListener.selectPacks(protocol, cfg, cap.logger());
        assertEquals(2, packs.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, packs.get(0).id());
        assertEquals(URL_V1219, packs.get(0).url());
        assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL, packs.get(1).id());

        MultiPackDeliveryListener.JoinPlan plan = MultiPackDeliveryListener.planJoinDelivery(protocol, cfg, cap.logger());
        assertNull(plan.kickReason());
        assertEquals(2, plan.validPacks().size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, plan.validPacks().get(0).id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not-a-url", "ftp://cdn.example.invalid/pack.zip", "https://", "http:///missing-host.zip"})
    void planJoinDeliveryFailsClosedWhenRequiredCoreUrlMissingOrInvalid(String badUrl) {
        CapturingLogger capReq = newCapturingLogger();
        TheBackConfig.ResourcePackConfig requiredCfg = new TheBackConfig.ResourcePackConfig(
                true, true, badUrl, SHA_V1219, URL_V1214, SHA_V1214, URL_LEGACY, SHA_LEGACY, URL_BM, SHA_BM, URL_BM_LEGACY, SHA_BM_LEGACY
        );
        MultiPackDeliveryListener.JoinPlan reqPlan = MultiPackDeliveryListener.planJoinDelivery(774, requiredCfg, capReq.logger());
        assertTrue(reqPlan.validPacks().isEmpty(), "Must not send partial/raw packs when required core fails");
        assertTrue(reqPlan.kickReason() != null && reqPlan.kickReason().contains("core-v1_21_9_plus"),
                "Expected actionable kick reason for bad core URL '" + badUrl + "': " + reqPlan.kickReason());
        assertTrue(capReq.handler().levels.contains(Level.SEVERE),
                "Expected SEVERE log when required core pack cannot be delivered");

        // When require-pack is false, do not kick.
        CapturingLogger capOpt = newCapturingLogger();
        TheBackConfig.ResourcePackConfig optionalCfg = new TheBackConfig.ResourcePackConfig(
                true, false, badUrl, SHA_V1219, URL_V1214, SHA_V1214, URL_LEGACY, SHA_LEGACY, URL_BM, SHA_BM, URL_BM_LEGACY, SHA_BM_LEGACY
        );
        MultiPackDeliveryListener.JoinPlan optPlan = MultiPackDeliveryListener.planJoinDelivery(774, optionalCfg, capOpt.logger());
        assertNull(optPlan.kickReason());
        assertFalse(optPlan.warnings().isEmpty());
    }

    @Test
    void planJoinDeliveryKeepsValidCoreWhenBetterModelUrlInvalidAndValidateConfigFlagsHalfPairs() {
        CapturingLogger cap = newCapturingLogger();
        TheBackConfig.ResourcePackConfig cfg = new TheBackConfig.ResourcePackConfig(
                true, true,
                URL_V1219, SHA_V1219,
                "", SHA_V1214,                    // half-configured (sha1 without url)
                URL_LEGACY, "",                   // half-configured (url without sha1)
                "ftp://bad.example/bm.zip", SHA_BM,
                "", ""
        );
        List<String> warnings = MultiPackDeliveryListener.validateConfig(cfg);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("core-v1-21-4-to-8") && w.contains("half-configured")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("core-legacy") && w.contains("half-configured")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("bettermodel") && w.contains("invalid HTTP(S) URL")));
        assertFalse(warnings.stream().anyMatch(w -> w.contains("bettermodel-legacy")),
                "Blank optional bettermodel-legacy slot must not emit false warnings: " + warnings);

        // Constructing listener emits config warnings once.
        new MultiPackDeliveryListener(cap.logger(), cfg);
        assertTrue(cap.handler().messages.stream().anyMatch(m -> m.contains("half-configured")));

        // Valid core still delivers while invalid BetterModel URL is skipped with a warning.
        CapturingLogger joinCap = newCapturingLogger();
        MultiPackDeliveryListener.JoinPlan plan = MultiPackDeliveryListener.planJoinDelivery(774, cfg, joinCap.logger());
        assertNull(plan.kickReason());
        assertEquals(1, plan.validPacks().size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, plan.validPacks().get(0).id());
        assertTrue(joinCap.handler().messages.stream().anyMatch(m -> m.contains("invalid HTTP(S) URL")));
    }

    @Test
    void validateConfigSuppressesBlankUnusedTiersAndWarnsWhenAllCoreTiersBlank() {
        // Valid 1.21.11-only deployment with BetterModel: zero warnings.
        TheBackConfig.ResourcePackConfig nativeWithBm = new TheBackConfig.ResourcePackConfig(
                true, true,
                URL_V1219, SHA_V1219,
                "", "",
                "", "",
                URL_BM, SHA_BM,
                "", ""
        );
        assertTrue(MultiPackDeliveryListener.validateConfig(nativeWithBm).isEmpty(),
                "Expected zero warnings for valid 1.21.11-only deployment: "
                        + MultiPackDeliveryListener.validateConfig(nativeWithBm));

        // Valid 1.21.11-only deployment without BetterModel: zero warnings.
        TheBackConfig.ResourcePackConfig nativeOnly = new TheBackConfig.ResourcePackConfig(
                true, true,
                URL_V1219, SHA_V1219,
                "", "",
                "", "",
                "", "",
                "", ""
        );
        assertTrue(MultiPackDeliveryListener.validateConfig(nativeOnly).isEmpty());

        // Enabled with all three core tiers blank: emits exactly one warning.
        TheBackConfig.ResourcePackConfig allBlankEnabled = new TheBackConfig.ResourcePackConfig(
                true, true,
                "", "",
                "", "",
                "", "",
                "", "",
                "", ""
        );
        List<String> allBlankWarnings = MultiPackDeliveryListener.validateConfig(allBlankEnabled);
        assertEquals(1, allBlankWarnings.size(), "Expected single warning when all core tiers are blank: " + allBlankWarnings);
        assertTrue(allBlankWarnings.get(0).contains("core-v1-21-9-plus")
                && allBlankWarnings.get(0).contains("core-v1-21-4-to-8")
                && allBlankWarnings.get(0).contains("core-legacy"));

        // Disabled with all tiers blank: zero warnings.
        TheBackConfig.ResourcePackConfig allBlankDisabled = new TheBackConfig.ResourcePackConfig(
                false, true,
                "", "",
                "", "",
                "", "",
                "", "",
                "", ""
        );
        assertTrue(MultiPackDeliveryListener.validateConfig(allBlankDisabled).isEmpty());
    }

    @Test
    void isValidHttpUrlEdgeCases() {
        // IPv6 loopback literal
        assertTrue(MultiPackDeliveryListener.isValidHttpUrl("https://[::1]/pack.zip"));
        assertTrue(MultiPackDeliveryListener.isValidHttpUrl("http://[::1]:8080/pack.zip"));

        // Underscores in hostname are rejected by java.net.URI (getHost() == null)
        assertFalse(MultiPackDeliveryListener.isValidHttpUrl("https://my_host.example/pack.zip"));

        // Embedded whitespace is rejected
        assertFalse(MultiPackDeliveryListener.isValidHttpUrl("https://cdn.example.invalid/my pack.zip"));
        assertFalse(MultiPackDeliveryListener.isValidHttpUrl("https://cdn.example.invalid /pack.zip"));

        // Leading/trailing whitespace is trimmed and accepted
        assertTrue(MultiPackDeliveryListener.isValidHttpUrl("  https://cdn.example.invalid/pack.zip  "));
        assertTrue(MultiPackDeliveryListener.isValidHttpUrl("\thttp://cdn.example.invalid/pack.zip\n"));

        // HTTP(S) URL with user:pass userinfo is accepted by URI host/scheme validation
        assertTrue(MultiPackDeliveryListener.isValidHttpUrl("https://user:pass@cdn.example.invalid/pack.zip"));
    }

    @Test
    void multiPackJoinHandlerUsesHighestPriorityNotMonitorSoFailClosedKickIsSafe() throws NoSuchMethodException {
        EventHandler handler = MultiPackDeliveryListener.class
                .getMethod("onPlayerJoin", PlayerJoinEvent.class)
                .getAnnotation(EventHandler.class);
        assertEquals(EventPriority.HIGHEST, handler.priority(),
                "MultiPackDeliveryListener.onPlayerJoin may kick on missing/invalid required pack and must not use MONITOR");
    }

    @Test
    void invalidUrlWarningsDoNotLeakCredentialsOrSignedQueryStrings() {
        String secretUrl = "ftp://alice:SuperSecretPass@cdn.example.invalid/pack.zip?sig=TopSecretToken";
        TheBackConfig.ResourcePackConfig cfg = new TheBackConfig.ResourcePackConfig(
                true, true,
                secretUrl, SHA_V1219,
                "", "",
                "", "",
                secretUrl, SHA_BM,
                "", ""
        );
        List<String> configWarnings = MultiPackDeliveryListener.validateConfig(cfg);
        assertFalse(configWarnings.isEmpty());
        for (String w : configWarnings) {
            assertFalse(w.contains("SuperSecretPass"), "Config warning leaked URL password: " + w);
            assertFalse(w.contains("TopSecretToken"), "Config warning leaked signed query param: " + w);
        }

        CapturingLogger cap = newCapturingLogger();
        MultiPackDeliveryListener.JoinPlan plan = MultiPackDeliveryListener.planJoinDelivery(774, cfg, cap.logger());
        assertTrue(plan.kickReason() != null);
        for (String msg : plan.warnings()) {
            assertFalse(msg.contains("SuperSecretPass"), "JoinPlan warning leaked URL password: " + msg);
            assertFalse(msg.contains("TopSecretToken"), "JoinPlan warning leaked signed query param: " + msg);
        }
        for (String msg : cap.handler().messages) {
            assertFalse(msg.contains("SuperSecretPass"), "Logged warning leaked URL password: " + msg);
            assertFalse(msg.contains("TopSecretToken"), "Logged warning leaked signed query param: " + msg);
        }
    }

    @Test
    void performRequiredKickLogsSevereWhenPlayerKickEventIsCancelled() {
        UUID playerId = UUID.randomUUID();
        CapturingLogger cancelledCap = newCapturingLogger();
        boolean cancelledDisconnected = MultiPackDeliveryListener.performRequiredKick(
                playerId,
                "missing required core pack",
                reason -> false,
                cancelledCap.logger()
        );
        assertFalse(cancelledDisconnected);
        assertTrue(cancelledCap.handler().levels.contains(Level.SEVERE),
                "Cancelled required-pack kick must log SEVERE");
        assertTrue(cancelledCap.handler().messages.stream().anyMatch(m -> m.contains(playerId.toString()) && m.contains("cancelled")),
                "Cancelled required-pack kick log must mention player and cancellation: " + cancelledCap.handler().messages);

        CapturingLogger okCap = newCapturingLogger();
        boolean okDisconnected = MultiPackDeliveryListener.performRequiredKick(
                playerId,
                "missing required core pack",
                reason -> true,
                okCap.logger()
        );
        assertTrue(okDisconnected);
        assertTrue(okCap.handler().messages.isEmpty(),
                "Successful required-pack kick should not log cancellation SEVERE");
    }

    @ParameterizedTest
    @ValueSource(ints = {769, 772})
    void midProtocolsSelectV1214To8AndStandardBetterModel(int protocol) {
        TheBackConfig.ResourcePackConfig cfg = fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY);
        List<PackSpec> packs = MultiPackDeliveryListener.selectPacks(protocol, cfg);

        assertEquals(2, packs.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_V1_21_4_TO_8, packs.get(0).id());
        assertEquals(URL_V1214, packs.get(0).url());
        assertEquals(SHA_V1214.toLowerCase(), packs.get(0).sha1Lower());
        assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL, packs.get(1).id());
        assertEquals(URL_BM, packs.get(1).url());
        assertEquals(SHA_BM.toLowerCase(), packs.get(1).sha1Lower());
    }

    @ParameterizedTest
    @ValueSource(ints = {773, 774, 775, 776, 777, 778, 779})
    void modernAnd26xProtocolsSelectV1219PlusAndStandardBetterModel(int protocol) {
        TheBackConfig.ResourcePackConfig cfg = fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY);
        List<PackSpec> packs = MultiPackDeliveryListener.selectPacks(protocol, cfg);

        assertEquals(2, packs.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, packs.get(0).id());
        assertEquals(URL_V1219, packs.get(0).url());
        assertEquals(SHA_V1219.toLowerCase(), packs.get(0).sha1Lower());
        assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL, packs.get(1).id());
        assertEquals(URL_BM, packs.get(1).url());
        assertEquals(SHA_BM.toLowerCase(), packs.get(1).sha1Lower());
    }

    @Test
    void disabledConfigSelectsNoPacks() {
        TheBackConfig.ResourcePackConfig cfg = fullConfig(false, true, URL_BM_LEGACY, SHA_BM_LEGACY);
        assertTrue(MultiPackDeliveryListener.selectPacks(774, cfg).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "abc123",                                       // too short
            "0123456789abcdef0123456789abcdef0123456",      // 39 chars
            "0123456789abcdef0123456789abcdef012345678",    // 41 chars
            "0123456789abcdef0123456789abcdef0123456g",     // non-hex char
            " 0123456789abcdef0123456789abcdef01234567",    // leading space
            "0123456789abcdef0123456789abcdef01234567 ",    // trailing space
            "   "                                           // blank whitespace-only
    })
    void invalidSha1FailsClosedForEveryPackSlot(String badSha1) {
        assertThrows(IllegalArgumentException.class, () ->
                new TheBackConfig.ResourcePackConfig(true, true, URL_V1219, badSha1, "", "", "", "", "", "", "", ""));
        assertThrows(IllegalArgumentException.class, () ->
                new TheBackConfig.ResourcePackConfig(true, true, "", "", URL_V1214, badSha1, "", "", "", "", "", ""));
        assertThrows(IllegalArgumentException.class, () ->
                new TheBackConfig.ResourcePackConfig(true, true, "", "", "", "", URL_LEGACY, badSha1, "", "", "", ""));
        assertThrows(IllegalArgumentException.class, () ->
                new TheBackConfig.ResourcePackConfig(true, true, "", "", "", "", "", "", URL_BM, badSha1, "", ""));
        assertThrows(IllegalArgumentException.class, () ->
                new TheBackConfig.ResourcePackConfig(true, true, "", "", "", "", "", "", "", "", URL_BM_LEGACY, badSha1));
    }

    @Test
    void configAcceptsEmptyAndUppercaseSha1AndSelectorNormalizesLowercase() {
        String upper = "ABCDEF0123456789ABCDEF0123456789ABCDEF01";
        TheBackConfig.ResourcePackConfig cfg = new TheBackConfig.ResourcePackConfig(
                true, true, URL_V1219, upper, "", "", "", "", "", "", "", ""
        );
        // Existing TheBackConfig contract preserves valid 40-char hex casing; MultiPackDeliveryListener lowercases.
        assertEquals(upper, cfg.coreV1219PlusSha1());
        assertEquals("", cfg.betterModelSha1());

        List<PackSpec> selected = MultiPackDeliveryListener.selectPacks(774, cfg);
        assertEquals(1, selected.size());
        assertEquals(upper.toLowerCase(), selected.get(0).sha1Lower());
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {
            "DECLINED", "FAILED_DOWNLOAD", "INVALID_URL", "FAILED_RELOAD", "DISCARDED"
    })
    void requiredPackFailureKicksWithActionableMessageForAllFiveSlots(Status failureStatus) {
        for (UUID packId : ALL_KNOWN_PACK_IDS) {
            CapturingLogger cap = newCapturingLogger();
            ResourcePackStatusListener listener = new ResourcePackStatusListener(
                    cap.logger(),
                    fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY)
            );
            UUID playerId = UUID.randomUUID();
            List<String> kicks = new ArrayList<>();
            List<String> warnings = new ArrayList<>();

            StatusOutcome outcome = listener.handleStatus(playerId, packId, failureStatus, (Predicate<String>) kicks::add, warnings::add);

            assertEquals(StatusOutcome.KICKED, outcome);
            assertEquals(1, kicks.size());
            assertTrue(warnings.isEmpty());
            assertEquals(1, listener.trackedPlayerCount());
            assertEquals(failureStatus, listener.statusFor(playerId, packId));

            String slot = ResourcePackStatusListener.slotLabel(packId);
            String kickMsg = kicks.get(0);
            assertTrue(kickMsg.contains(slot), "Kick message should name slot " + slot + ": " + kickMsg);
            assertTrue(kickMsg.contains(failureStatus.name()), "Kick message should name status: " + kickMsg);
            if (failureStatus == Status.DECLINED) {
                assertTrue(kickMsg.contains("Enabled"), "Decline kick should explain how to enable packs: " + kickMsg);
            } else {
                assertTrue(kickMsg.contains("operator"), "Error kick should instruct contacting operator: " + kickMsg);
            }

            assertFalse(cap.handler().messages.isEmpty());
            String logMsg = cap.handler().messages.get(0);
            assertTrue(logMsg.contains(packId.toString()));
            assertTrue(logMsg.contains(slot));
            assertTrue(logMsg.contains(failureStatus.name()));
        }
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {
            "DECLINED", "FAILED_DOWNLOAD", "INVALID_URL", "FAILED_RELOAD", "DISCARDED"
    })
    void optionalPackFailureWarnsAndLogsDiagnosticsWithoutKicking(Status failureStatus) {
        for (UUID packId : ALL_KNOWN_PACK_IDS) {
            CapturingLogger cap = newCapturingLogger();
            ResourcePackStatusListener listener = new ResourcePackStatusListener(
                    cap.logger(),
                    fullConfig(true, false, URL_BM_LEGACY, SHA_BM_LEGACY)
            );
            UUID playerId = UUID.randomUUID();
            List<String> kicks = new ArrayList<>();
            List<String> warnings = new ArrayList<>();

            StatusOutcome outcome = listener.handleStatus(playerId, packId, failureStatus, (Predicate<String>) kicks::add, warnings::add);

            assertEquals(StatusOutcome.WARNED, outcome);
            assertTrue(kicks.isEmpty());
            assertEquals(1, warnings.size());
            assertEquals(failureStatus, listener.statusFor(playerId, packId));

            String slot = ResourcePackStatusListener.slotLabel(packId);
            String warnMsg = warnings.get(0);
            assertTrue(warnMsg.contains(slot));
            assertTrue(warnMsg.contains(failureStatus.name()));

            assertEquals(1, cap.handler().messages.size());
            String logMsg = cap.handler().messages.get(0);
            assertTrue(logMsg.contains(packId.toString()));
            assertTrue(logMsg.contains(slot));
            assertTrue(logMsg.contains(failureStatus.name()));
            assertTrue(logMsg.contains("hint="));
        }
    }

    @Test
    void backToBackRequiredPackFailuresKickOnlyOnceUntilClearPlayer() {
        CapturingLogger cap = newCapturingLogger();
        ResourcePackStatusListener listener = new ResourcePackStatusListener(
                cap.logger(),
                fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY)
        );
        UUID playerId = UUID.randomUUID();
        List<String> kicks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        StatusOutcome first = listener.handleStatus(
                playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, Status.FAILED_DOWNLOAD, (Predicate<String>) kicks::add, warnings::add
        );
        StatusOutcome second = listener.handleStatus(
                playerId, MultiPackDeliveryListener.UUID_BETTERMODEL, Status.DECLINED, (Predicate<String>) kicks::add, warnings::add
        );

        assertEquals(StatusOutcome.KICKED, first);
        assertEquals(StatusOutcome.RECORDED, second);
        assertEquals(1, kicks.size());
        assertTrue(warnings.isEmpty());
        assertEquals(Status.FAILED_DOWNLOAD, listener.statusFor(playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS));
        assertEquals(Status.DECLINED, listener.statusFor(playerId, MultiPackDeliveryListener.UUID_BETTERMODEL));
        assertEquals(2, cap.handler().messages.size());

        listener.clearPlayer(playerId);
        assertTrue(listener.statusesFor(playerId).isEmpty());

        StatusOutcome afterClear = listener.handleStatus(
                playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, Status.INVALID_URL, (Consumer<String>) kicks::add, warnings::add
        );
        assertEquals(StatusOutcome.KICKED, afterClear);
        assertEquals(2, kicks.size());
        assertEquals(Status.INVALID_URL, listener.statusFor(playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS));
        assertEquals(3, cap.handler().messages.size());
    }

    @Test
    void tracksSuccessAndIgnoresUnrelatedPacksAndDisabledConfigAndCleansUpOnQuit() {
        CapturingLogger cap = newCapturingLogger();
        ResourcePackStatusListener listener = new ResourcePackStatusListener(
                cap.logger(),
                fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY)
        );
        UUID playerId = UUID.randomUUID();
        UUID otherPlayerId = UUID.randomUUID();
        UUID unrelatedPackId = UUID.randomUUID();
        List<String> kicks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        assertEquals(
                StatusOutcome.IGNORED_UNKNOWN_PACK,
                listener.handleStatus(playerId, unrelatedPackId, Status.DECLINED, (Predicate<String>) kicks::add, warnings::add)
        );
        assertEquals(0, listener.trackedPlayerCount());
        assertTrue(kicks.isEmpty());
        assertTrue(warnings.isEmpty());

        assertEquals(
                StatusOutcome.RECORDED,
                listener.handleStatus(playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, Status.SUCCESSFULLY_LOADED, (Predicate<String>) kicks::add, warnings::add)
        );
        assertEquals(
                StatusOutcome.RECORDED,
                listener.handleStatus(playerId, MultiPackDeliveryListener.UUID_BETTERMODEL, Status.ACCEPTED, (Predicate<String>) kicks::add, warnings::add)
        );
        assertEquals(
                StatusOutcome.RECORDED,
                listener.handleStatus(otherPlayerId, MultiPackDeliveryListener.UUID_CORE_LEGACY, Status.DOWNLOADED, (Predicate<String>) kicks::add, warnings::add)
        );
        assertEquals(2, listener.trackedPlayerCount());
        assertEquals(Status.SUCCESSFULLY_LOADED, listener.statusFor(playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS));
        assertEquals(Status.ACCEPTED, listener.statusFor(playerId, MultiPackDeliveryListener.UUID_BETTERMODEL));
        assertTrue(cap.handler().messages.isEmpty());

        listener.applyConfig(fullConfig(false, true, URL_BM_LEGACY, SHA_BM_LEGACY));
        assertEquals(
                StatusOutcome.IGNORED_DISABLED,
                listener.handleStatus(playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS, Status.FAILED_DOWNLOAD, (Predicate<String>) kicks::add, warnings::add)
        );
        assertTrue(kicks.isEmpty());
        assertTrue(warnings.isEmpty());
        assertEquals(Status.SUCCESSFULLY_LOADED, listener.statusFor(playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS));

        listener.clearPlayer(playerId);
        assertEquals(1, listener.trackedPlayerCount());
        assertNull(listener.statusFor(playerId, MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS));
        assertTrue(listener.statusesFor(playerId).isEmpty());
        listener.clearPlayer(UUID.randomUUID()); // no-op
        assertEquals(1, listener.trackedPlayerCount());
    }

    @Test
    void cancelledOrThrowingKickRemovesMarkerAndAllowsRetry() {
        CapturingLogger cap = newCapturingLogger();
        ResourcePackStatusListener listener = new ResourcePackStatusListener(
                cap.logger(),
                fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY)
        );
        UUID playerId = UUID.randomUUID();
        List<String> attempts = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        StatusOutcome cancelled = listener.handleStatus(
                playerId,
                MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS,
                Status.FAILED_DOWNLOAD,
                msg -> {
                    attempts.add("cancelled:" + msg);
                    return false;
                },
                warnings::add
        );
        assertEquals(StatusOutcome.KICK_CANCELLED, cancelled);
        assertEquals(1, attempts.size());
        assertTrue(warnings.isEmpty());

        assertThrows(IllegalStateException.class, () -> listener.handleStatus(
                playerId,
                MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS,
                Status.INVALID_URL,
                (Predicate<String>) msg -> {
                    attempts.add("thrown:" + msg);
                    throw new IllegalStateException("kick hook failed");
                },
                warnings::add
        ));
        assertEquals(2, attempts.size());

        StatusOutcome retried = listener.handleStatus(
                playerId,
                MultiPackDeliveryListener.UUID_BETTERMODEL,
                Status.DECLINED,
                msg -> {
                    attempts.add("kicked:" + msg);
                    return true;
                },
                warnings::add
        );
        assertEquals(StatusOutcome.KICKED, retried);
        assertEquals(3, attempts.size());
        assertTrue(warnings.isEmpty());

        // Once disconnected, subsequent failures stay deduplicated.
        StatusOutcome duplicate = listener.handleStatus(
                playerId,
                MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS,
                Status.DISCARDED,
                msg -> {
                    attempts.add("unexpected:" + msg);
                    return true;
                },
                warnings::add
        );
        assertEquals(StatusOutcome.RECORDED, duplicate);
        assertEquals(3, attempts.size());
    }

    @Test
    void recordedOfferPolicyOverridesReloadedConfigUntilCleared() {
        CapturingLogger cap = newCapturingLogger();
        ResourcePackStatusListener listener = new ResourcePackStatusListener(
                cap.logger(),
                fullConfig(true, false, URL_BM_LEGACY, SHA_BM_LEGACY)
        );
        UUID optionalOfferPlayer = UUID.randomUUID();
        UUID requiredOfferPlayer = UUID.randomUUID();
        List<String> kicks = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        listener.recordOfferPolicy(null, true); // no-op
        listener.recordOfferPolicy(optionalOfferPlayer, false);
        listener.recordOfferPolicy(requiredOfferPlayer, true);

        // Reload to requirePack = true: player who received an optional offer is still only warned.
        listener.applyConfig(fullConfig(true, true, URL_BM_LEGACY, SHA_BM_LEGACY));
        StatusOutcome optionalOutcome = listener.handleStatus(
                optionalOfferPlayer,
                MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS,
                Status.DECLINED,
                (Predicate<String>) kicks::add,
                warnings::add
        );
        assertEquals(StatusOutcome.WARNED, optionalOutcome);
        assertTrue(kicks.isEmpty());
        assertEquals(1, warnings.size());
        assertTrue(cap.handler().messages.get(0).contains("requirePack=false"));

        // After clearPlayer, the recorded policy is reset and falls back to the current config (true).
        listener.clearPlayer(optionalOfferPlayer);
        StatusOutcome optionalAfterClear = listener.handleStatus(
                optionalOfferPlayer,
                MultiPackDeliveryListener.UUID_CORE_V1_21_9_PLUS,
                Status.DECLINED,
                (Predicate<String>) kicks::add,
                warnings::add
        );
        assertEquals(StatusOutcome.KICKED, optionalAfterClear);
        assertEquals(1, kicks.size());
        assertTrue(cap.handler().messages.get(1).contains("requirePack=true"));

        // Reload to requirePack = false: player who received a required offer is still kicked.
        listener.applyConfig(fullConfig(true, false, URL_BM_LEGACY, SHA_BM_LEGACY));
        StatusOutcome requiredOutcome = listener.handleStatus(
                requiredOfferPlayer,
                MultiPackDeliveryListener.UUID_BETTERMODEL,
                Status.FAILED_DOWNLOAD,
                (Predicate<String>) kicks::add,
                warnings::add
        );
        assertEquals(StatusOutcome.KICKED, requiredOutcome);
        assertEquals(2, kicks.size());
        assertTrue(cap.handler().messages.get(2).contains("requirePack=true"));

        // After clearPlayer, the recorded policy is reset and falls back to the current config (false).
        listener.clearPlayer(requiredOfferPlayer);
        StatusOutcome requiredAfterClear = listener.handleStatus(
                requiredOfferPlayer,
                MultiPackDeliveryListener.UUID_BETTERMODEL,
                Status.FAILED_DOWNLOAD,
                (Predicate<String>) kicks::add,
                warnings::add
        );
        assertEquals(StatusOutcome.WARNED, requiredAfterClear);
        assertEquals(2, kicks.size());
        assertEquals(2, warnings.size());
        assertTrue(cap.handler().messages.get(3).contains("requirePack=false"));
    }

    private record CapturingLogger(Logger logger, CapturingHandler handler) {}

    private static final class CapturingHandler extends Handler {
        final List<String> messages = new ArrayList<>();
        final List<Level> levels = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            if (record != null && record.getMessage() != null) {
                messages.add(record.getMessage());
                levels.add(record.getLevel());
            }
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }
}
