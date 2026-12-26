package com.theback.compat.svc;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceDspTest {

    @Test
    void applyStutterHoldsSegmentStartAndLeavesMiddleIntact() {
        short[] pcm = new short[1600];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (short) (i + 1);
        }

        short[] out = VoiceDsp.applyStutter(pcm, 500, 1000);

        assertEquals(pcm.length, out.length);
        for (int i = 0; i < 500; i++) {
            assertEquals(pcm[0], out[i], "index " + i + " should hold pcm[0]");
        }
        for (int i = 500; i < 1000; i++) {
            assertEquals(pcm[i], out[i], "index " + i + " should remain intact");
        }
        for (int i = 1000; i < 1500; i++) {
            assertEquals(pcm[1000], out[i], "index " + i + " should hold pcm[1000]");
        }
        for (int i = 1500; i < 1600; i++) {
            assertEquals(pcm[i], out[i], "index " + i + " should remain intact");
        }
    }

    @Test
    void reverseReversesSampleOrderVerbatim() {
        short[] pcm = {10, -20, 300, -4000, Short.MAX_VALUE, Short.MIN_VALUE};
        short[] out = VoiceDsp.reverse(pcm);

        assertArrayEquals(new short[]{Short.MIN_VALUE, Short.MAX_VALUE, -4000, 300, -20, 10}, out);
        assertEquals(10, pcm[0], "input must not be mutated");
    }

    @Test
    void bitCrush8ClearsLowerEightBits() {
        short[] pcm = {0, 1, 255, 256, 511, -1, -256, -257, 12345, -12345, Short.MAX_VALUE, Short.MIN_VALUE};
        short[] out = VoiceDsp.bitCrush8(pcm);

        for (int i = 0; i < pcm.length; i++) {
            short expected = (short) (pcm[i] & -256);
            assertEquals(expected, out[i], "mismatch at index " + i);
            assertEquals(0, out[i] & 0xFF, "lower 8 bits must be cleared at index " + i);
        }
    }

    @Test
    void resamplePitchProducesExpectedLengthAndInterpolatesSmoothly() {
        short[] pcm = new short[1000];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (short) (i * 20 - 10000);
        }

        short[] out = VoiceDsp.resamplePitch(pcm, 0.8f);
        assertEquals(Math.round(pcm.length / 0.8f), out.length);
        assertEquals(1250, out.length);
        assertEquals(pcm[0], out[0]);
        assertEquals(Math.round(pcm[0] * 0.2 + pcm[1] * 0.8), out[1]);
        assertEquals(pcm[pcm.length - 1], out[out.length - 1]);

        for (int i = 1; i < out.length; i++) {
            assertTrue(out[i] >= out[i - 1], "monotonic ramp should remain monotonic at index " + i);
            assertTrue(out[i] >= Short.MIN_VALUE && out[i] <= Short.MAX_VALUE);
        }

        assertEquals(0, VoiceDsp.resamplePitch(new short[0], 0.8f).length);
        assertEquals(0, VoiceDsp.resamplePitch(pcm, 0.0f).length);
        assertEquals(0, VoiceDsp.resamplePitch(pcm, -0.5f).length);
    }

    @Test
    void logarithmicDbScaleMatchesLoudnessThreshold() {
        short[] loud = new short[200];
        Arrays.fill(loud, (short) 3277);
        double loudDb = VoiceDsp.highestAudioLevelDb(loud);
        double loudPerc = VoiceDsp.dbToPerc(loudDb);
        assertEquals(-20.0, loudDb, 0.05);
        assertEquals(0.8425, loudPerc, 0.005);
        assertTrue(VoiceDsp.isTalkingTooLoud(loud));

        short[] quiet = new short[200];
        Arrays.fill(quiet, (short) 328);
        double quietDb = VoiceDsp.highestAudioLevelDb(quiet);
        double quietPerc = VoiceDsp.dbToPerc(quietDb);
        assertEquals(-40.0, quietDb, 0.05);
        assertEquals(0.685, quietPerc, 0.005);
        assertFalse(VoiceDsp.isTalkingTooLoud(quiet));

        short[] silence = new short[200];
        assertEquals(-127.0, VoiceDsp.highestAudioLevelDb(silence));
        assertEquals(0.0, VoiceDsp.dbToPerc(VoiceDsp.highestAudioLevelDb(silence)));
        assertFalse(VoiceDsp.isTalkingTooLoud(silence));
    }

    @Test
    void clipRingBufferValidatesFrameBoundsCapsAtTwentyAndOverwritesWithinPlayerList() {
        VoiceDsp.ClipRingBuffer buffer = new VoiceDsp.ClipRingBuffer();
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();
        UUID playerC = UUID.randomUUID();

        // Exclusive bounds: <= 40 and >= 200 are rejected
        assertFalse(buffer.addClip(playerA, 40, new short[]{1, 2, 3}));
        assertFalse(buffer.addClip(playerA, 0, new short[]{1, 2, 3}));
        assertFalse(buffer.addClip(playerA, 200, new short[]{1, 2, 3}));
        assertFalse(buffer.addClip(playerA, 250, new short[]{1, 2, 3}));
        assertEquals(0, buffer.clipCount(playerA));
        assertNull(buffer.getRandomClip(playerA, new Random(1L)));

        // Populate multiple players so outer map size (3) differs sharply from per-player list size (20)
        assertTrue(buffer.addClip(playerB, 50, new short[]{100}));
        assertTrue(buffer.addClip(playerC, 60, new short[]{200}));

        for (int i = 0; i < VoiceDsp.MAX_CLIPS_PER_PLAYER; i++) {
            assertTrue(buffer.addClip(playerA, 41 + i, new short[]{(short) i}));
        }
        assertEquals(VoiceDsp.MAX_CLIPS_PER_PLAYER, buffer.clipCount(playerA));

        // Force overwrite indices near the top of [0..19] to prove outer map size is NOT used
        FixedIndexRng topIndexRng = new FixedIndexRng(19);
        assertTrue(buffer.addClip(playerA, 199, new short[]{999}, topIndexRng));
        assertEquals(VoiceDsp.MAX_CLIPS_PER_PLAYER, buffer.clipCount(playerA));
        assertEquals(VoiceDsp.MAX_CLIPS_PER_PLAYER, topIndexRng.lastBound, "overwrite bound must equal player clip list size (20), not outer map size");

        short[] replaced = buffer.getRandomClip(playerA, new FixedIndexRng(19));
        assertNotNull(replaced);
        assertEquals(999, replaced[0]);

        // Defensive copy check
        replaced[0] = -777;
        short[] fetchedAgain = buffer.getRandomClip(playerA, new FixedIndexRng(19));
        assertNotNull(fetchedAgain);
        assertEquals(999, fetchedAgain[0]);
    }

    @Test
    void demonizeVoiceCapsRecursionDepthForPathologicalRng() {
        short[] pcm = new short[1200];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (short) (i * 5);
        }
        short[] original = pcm.clone();

        AlwaysZeroRng rng = new AlwaysZeroRng();
        short[] out = VoiceDsp.demonizeVoice(pcm, rng);

        assertEquals(pcm.length, out.length);
        assertArrayEquals(original, pcm, "demonizeVoice must not mutate caller buffer");
        // Each pass calls nextInt(4) once for transform; all passes except the capped last one call nextInt(4) to check recursion
        assertEquals(VoiceDsp.MAX_DEMONIZE_DEPTH * 2 - 1, rng.calls);
    }

    @Test
    void clipRingBufferRemovePlayerAndClear() {
        VoiceDsp.ClipRingBuffer buffer = new VoiceDsp.ClipRingBuffer();
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();

        assertTrue(buffer.addClip(playerA, 50, new short[]{1, 2, 3}));
        assertTrue(buffer.addClip(playerB, 50, new short[]{4, 5, 6}));
        assertEquals(1, buffer.clipCount(playerA));
        assertEquals(1, buffer.clipCount(playerB));

        buffer.removePlayer(null);
        buffer.removePlayer(playerA);
        assertEquals(0, buffer.clipCount(playerA));
        assertNull(buffer.getRandomClip(playerA, new Random(1L)));
        assertEquals(1, buffer.clipCount(playerB));

        buffer.clear();
        assertEquals(0, buffer.clipCount(playerB));
        assertNull(buffer.getRandomClip(playerB, new Random(1L)));
    }

    @Test
    void svcBridgeDefaultPlayClipAtOverloadAndShutdownDelegateCorrectly() {
        UUID entityId = UUID.randomUUID();
        UUID capturedPlayer = UUID.randomUUID();

        // Delegate implementing only the 3-arg playClipAt relies on default 4-arg forwarding.
        UUID[] threeArgCaptured = new UUID[1];
        boolean[] threeArgTrueForm = new boolean[1];
        SvcBridge legacyDelegate = new SvcBridge() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double getSpeakingTime(UUID playerId) {
                return 0.0;
            }

            @Override
            public boolean isSpeaking(UUID playerId) {
                return false;
            }

            @Override
            public void setMuted(UUID playerId, boolean muted) {
            }

            @Override
            public void playClipAt(UUID captured, org.bukkit.Location pos, boolean trueForm) {
                threeArgCaptured[0] = captured;
                threeArgTrueForm[0] = trueForm;
            }

            @Override
            public void stopChannel(UUID id) {
            }
        };

        SvcBridge.DelegatingSvcBridge bridge = new SvcBridge.DelegatingSvcBridge();
        bridge.setDelegate(legacyDelegate);
        bridge.playClipAt(entityId, capturedPlayer, null, true);
        assertEquals(capturedPlayer, threeArgCaptured[0]);
        assertTrue(threeArgTrueForm[0]);
        bridge.shutdown(); // default no-op must not throw

        // Delegate overriding both 4-arg playClipAt and shutdown receives exact entityId and shutdown signal.
        UUID[] fourArgEntity = new UUID[1];
        UUID[] fourArgCaptured = new UUID[1];
        boolean[] fourArgTrueForm = new boolean[1];
        boolean[] shutdownCalled = new boolean[1];
        SvcBridge modernDelegate = new SvcBridge() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double getSpeakingTime(UUID playerId) {
                return 0.0;
            }

            @Override
            public boolean isSpeaking(UUID playerId) {
                return false;
            }

            @Override
            public void setMuted(UUID playerId, boolean muted) {
            }

            @Override
            public void playClipAt(UUID captured, org.bukkit.Location pos, boolean trueForm) {
                throw new AssertionError("4-arg playClipAt should be delegated directly");
            }

            @Override
            public void playClipAt(UUID entId, UUID captured, org.bukkit.Location pos, boolean trueForm) {
                fourArgEntity[0] = entId;
                fourArgCaptured[0] = captured;
                fourArgTrueForm[0] = trueForm;
            }

            @Override
            public void stopChannel(UUID id) {
            }

            @Override
            public void shutdown() {
                shutdownCalled[0] = true;
            }
        };

        bridge.setDelegate(modernDelegate);
        bridge.playClipAt(entityId, capturedPlayer, null, true);
        assertEquals(entityId, fourArgEntity[0]);
        assertEquals(capturedPlayer, fourArgCaptured[0]);
        assertTrue(fourArgTrueForm[0]);

        bridge.shutdown();
        assertTrue(shutdownCalled[0]);

        SvcBridge.NOOP.playClipAt(entityId, capturedPlayer, null, false);
        SvcBridge.NOOP.shutdown();
    }

    @Test
    void delegatingSvcBridgeReplaysActiveMuteStateOnNewDelegate() {
        UUID mutedPlayer = UUID.randomUUID();
        UUID unmutedPlayer = UUID.randomUUID();
        SvcBridge.DelegatingSvcBridge bridge = new SvcBridge.DelegatingSvcBridge();

        // Record mute state while delegating to NOOP, plus a mute-then-unmute pair.
        bridge.setMuted(mutedPlayer, true);
        bridge.setMuted(unmutedPlayer, true);
        bridge.setMuted(unmutedPlayer, false);

        java.util.Map<UUID, Boolean> firstDelegateMutes = new java.util.HashMap<>();
        SvcBridge firstDelegate = new RecordingMuteBridge(firstDelegateMutes);
        bridge.setDelegate(firstDelegate);
        assertEquals(Boolean.TRUE, firstDelegateMutes.get(mutedPlayer));
        assertFalse(firstDelegateMutes.containsKey(unmutedPlayer));

        // Simulate voicechat disable + re-enable: shutdown/clearDelegate must preserve active mutes.
        bridge.shutdown();
        bridge.clearDelegate();

        java.util.Map<UUID, Boolean> reattachedDelegateMutes = new java.util.HashMap<>();
        SvcBridge reattachedDelegate = new RecordingMuteBridge(reattachedDelegateMutes);
        bridge.setDelegate(reattachedDelegate);
        assertEquals(Boolean.TRUE, reattachedDelegateMutes.get(mutedPlayer));
        assertFalse(reattachedDelegateMutes.containsKey(unmutedPlayer));

        // Releasing mute removes it from replay state for future delegates.
        bridge.setMuted(mutedPlayer, false);
        assertEquals(Boolean.FALSE, reattachedDelegateMutes.get(mutedPlayer));

        java.util.Map<UUID, Boolean> thirdDelegateMutes = new java.util.HashMap<>();
        bridge.setDelegate(new RecordingMuteBridge(thirdDelegateMutes));
        assertTrue(thirdDelegateMutes.isEmpty());
    }

    @Test
    void svcBridgeUses4000msSpeakingTimeoutAndForwardsChannelLocationUpdates() {
        // M-6.1 regression: speaking timeout matches upstream speakingBuffer = 80 ticks (4000ms).
        assertEquals(4000L, SvcBridge.SPEAKING_TIMEOUT_MS);

        // M-6.3 regression: DelegatingSvcBridge forwards updateChannelLocation cleanly.
        UUID entityId = UUID.randomUUID();
        org.bukkit.Location loc = new org.bukkit.Location(null, 12.5, 21.0, -7.25);
        UUID[] seenEntity = new UUID[1];
        org.bukkit.Location[] seenLocation = new org.bukkit.Location[1];

        SvcBridge.DelegatingSvcBridge bridge = new SvcBridge.DelegatingSvcBridge();
        bridge.updateChannelLocation(entityId, loc); // NOOP must not throw

        bridge.setDelegate(new SvcBridge() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double getSpeakingTime(UUID playerId) {
                return 0.0;
            }

            @Override
            public boolean isSpeaking(UUID playerId) {
                return false;
            }

            @Override
            public void setMuted(UUID playerId, boolean muted) {
            }

            @Override
            public void playClipAt(UUID capturedPlayer, org.bukkit.Location pos, boolean trueForm) {
            }

            @Override
            public void updateChannelLocation(UUID id, org.bukkit.Location pos) {
                seenEntity[0] = id;
                seenLocation[0] = pos;
            }

            @Override
            public void stopChannel(UUID id) {
            }
        });

        bridge.updateChannelLocation(entityId, loc);
        assertEquals(entityId, seenEntity[0]);
        assertEquals(loc, seenLocation[0]);
    }

    private static final class RecordingMuteBridge implements SvcBridge {
        private final java.util.Map<UUID, Boolean> mutes;

        RecordingMuteBridge(java.util.Map<UUID, Boolean> mutes) {
            this.mutes = mutes;
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public double getSpeakingTime(UUID playerId) {
            return 0.0;
        }

        @Override
        public boolean isSpeaking(UUID playerId) {
            return false;
        }

        @Override
        public void setMuted(UUID playerId, boolean muted) {
            mutes.put(playerId, muted);
        }

        @Override
        public void playClipAt(UUID capturedPlayer, org.bukkit.Location pos, boolean trueForm) {
        }

        @Override
        public void stopChannel(UUID entityId) {
        }
    }

    @Test
    void delegatingSvcBridgeTracksIndependentMuteReasonsForLegacyAndReasonAwareDelegates() {
        UUID player = UUID.randomUUID();
        SvcBridge.DelegatingSvcBridge bridge = new SvcBridge.DelegatingSvcBridge();
        java.util.Map<UUID, Boolean> legacyMutes = new java.util.HashMap<>();
        bridge.setDelegate(new RecordingMuteBridge(legacyMutes));

        // Cutscene then SkinWalker capture both mute the player.
        bridge.setMuted(player, SvcBridge.MuteReason.CUTSCENE, true);
        bridge.setMuted(player, SvcBridge.MuteReason.SKINWALKER, true);
        assertEquals(Boolean.TRUE, legacyMutes.get(player));

        // Cutscene finishes while SkinWalker capture is still active -> player stays muted!
        bridge.setMuted(player, SvcBridge.MuteReason.CUTSCENE, false);
        assertEquals(Boolean.TRUE, legacyMutes.get(player),
                "Releasing CUTSCENE mute must not clear active SKINWALKER mute");

        // Reattaching a delegate still replays the mute because SKINWALKER remains active.
        java.util.Map<UUID, Boolean> reattached = new java.util.HashMap<>();
        bridge.clearDelegate();
        bridge.setDelegate(new RecordingMuteBridge(reattached));
        assertEquals(Boolean.TRUE, reattached.get(player));

        // Releasing SkinWalker while no other reason remains lifts the mute.
        bridge.setMuted(player, SvcBridge.MuteReason.SKINWALKER, false);
        assertEquals(Boolean.FALSE, reattached.get(player));

        // Reverse order: SkinWalker releases before cutscene finishes.
        bridge.setMuted(player, SvcBridge.MuteReason.CUTSCENE, true);
        bridge.setMuted(player, SvcBridge.MuteReason.SKINWALKER, true);
        bridge.setMuted(player, SvcBridge.MuteReason.SKINWALKER, false);
        assertEquals(Boolean.TRUE, reattached.get(player),
                "Releasing SKINWALKER mute must not clear active CUTSCENE mute");
        bridge.setMuted(player, SvcBridge.MuteReason.CUTSCENE, false);
        assertEquals(Boolean.FALSE, reattached.get(player));

        // Reason-aware delegate preserves mute until every owner releases.
        java.util.Map<UUID, java.util.EnumSet<SvcBridge.MuteReason>> reasonMap = new java.util.HashMap<>();
        SvcBridge reasonAware = new SvcBridge() {
            @Override public boolean isAvailable() { return true; }
            @Override public double getSpeakingTime(UUID playerId) { return 0.0; }
            @Override public boolean isSpeaking(UUID playerId) { return false; }
            @Override public boolean supportsMuteReasons() { return true; }
            @Override public void setMuted(UUID playerId, boolean muted) {
                setMuted(playerId, MuteReason.LEGACY, muted);
            }
            @Override public void setMuted(UUID playerId, MuteReason reason, boolean muted) {
                if (muted) {
                    reasonMap.computeIfAbsent(playerId, k -> java.util.EnumSet.noneOf(MuteReason.class)).add(reason);
                } else {
                    java.util.EnumSet<MuteReason> set = reasonMap.get(playerId);
                    if (set != null) {
                        set.remove(reason);
                        if (set.isEmpty()) reasonMap.remove(playerId);
                    }
                }
            }
            @Override public void playClipAt(UUID capturedPlayer, org.bukkit.Location pos, boolean trueForm) {}
            @Override public void stopChannel(UUID entityId) {}
        };
        bridge.setDelegate(reasonAware);
        bridge.setMuted(player, SvcBridge.MuteReason.CUTSCENE, true);
        bridge.setMuted(player, SvcBridge.MuteReason.SKINWALKER, true);
        bridge.setMuted(player, SvcBridge.MuteReason.CUTSCENE, false);
        assertEquals(java.util.EnumSet.of(SvcBridge.MuteReason.SKINWALKER), reasonMap.get(player),
                "Reason-aware delegate must keep SKINWALKER mute after CUTSCENE releases");
        bridge.setMuted(player, SvcBridge.MuteReason.SKINWALKER, false);
        assertFalse(reasonMap.containsKey(player));

        // Reattaching a reason-aware delegate replays each active reason individually.
        bridge.setMuted(player, SvcBridge.MuteReason.CUTSCENE, true);
        bridge.setMuted(player, SvcBridge.MuteReason.SKINWALKER, true);
        reasonMap.clear();
        bridge.clearDelegate();
        bridge.setDelegate(reasonAware);
        assertEquals(
                java.util.EnumSet.of(SvcBridge.MuteReason.CUTSCENE, SvcBridge.MuteReason.SKINWALKER),
                reasonMap.get(player)
        );
    }

    private static final class FixedIndexRng implements RandomGenerator {
        private final int value;
        int lastBound = -1;

        FixedIndexRng(int value) {
            this.value = value;
        }

        @Override
        public long nextLong() {
            return value;
        }

        @Override
        public int nextInt(int bound) {
            this.lastBound = bound;
            return Math.floorMod(value, bound);
        }
    }

    private static final class AlwaysZeroRng implements RandomGenerator {
        int calls;

        @Override
        public long nextLong() {
            calls++;
            return 0L;
        }

        @Override
        public int nextInt(int bound) {
            calls++;
            return 0;
        }
    }
}
