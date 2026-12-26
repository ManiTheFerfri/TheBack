package com.theback.compat;

import com.theback.compat.MultiPackDeliveryListener.PackSpec;
import com.theback.compat.ResourcePackStatusListener.StatusOutcome;
import com.theback.config.TheBackConfig;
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
    void legacyProtocolsFallbackToStandardBetterModelWhenLegacyUrlBlank(int protocol) {
        TheBackConfig.ResourcePackConfig cfg = fullConfig(true, true, "   ", "");
        List<PackSpec> packs = MultiPackDeliveryListener.selectPacks(protocol, cfg);

        assertEquals(2, packs.size());
        assertEquals(MultiPackDeliveryListener.UUID_CORE_LEGACY, packs.get(0).id());
        assertEquals(MultiPackDeliveryListener.UUID_BETTERMODEL, packs.get(1).id());
        assertEquals(URL_BM, packs.get(1).url());
        assertEquals(SHA_BM.toLowerCase(), packs.get(1).sha1Lower());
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
    @ValueSource(ints = {773, 774, 775, 776})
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

        @Override
        public void publish(LogRecord record) {
            if (record != null && record.getMessage() != null) {
                messages.add(record.getMessage());
            }
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }
}
