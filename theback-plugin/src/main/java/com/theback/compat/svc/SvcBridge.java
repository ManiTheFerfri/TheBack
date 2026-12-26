package com.theback.compat.svc;

import org.bukkit.Location;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Optional Simple Voice Chat bridge with zero direct voicechat-api imports so the
 * plugin loads cleanly when Simple Voice Chat is absent.
 */
public interface SvcBridge {
    NoopSvcBridge NOOP = new NoopSvcBridge();
    // Matches upstream PlayerComponent.speakingBuffer = 80 ticks (4000 ms).
    long SPEAKING_TIMEOUT_MS = 4000L;

    /**
     * Independent owners that can request a player's microphone be muted.
     * A player remains muted until every active reason is released.
     */
    enum MuteReason {
        LEGACY,
        CUTSCENE,
        SKINWALKER
    }

    boolean isAvailable();

    double getSpeakingTime(UUID playerId);

    boolean isSpeaking(UUID playerId);

    void setMuted(UUID playerId, boolean muted);

    default boolean supportsMuteReasons() {
        return false;
    }

    default void setMuted(UUID playerId, MuteReason reason, boolean muted) {
        setMuted(playerId, muted);
    }

    void playClipAt(UUID capturedPlayer, Location pos, boolean trueForm);

    default void playClipAt(UUID entityId, UUID capturedPlayer, Location pos, boolean trueForm) {
        playClipAt(capturedPlayer, pos, trueForm);
    }

    default void updateChannelLocation(UUID entityId, Location pos) {
        // no-op
    }

    void stopChannel(UUID entityId);

    default void shutdown() {
        // no-op
    }

    final class NoopSvcBridge implements SvcBridge {
        @Override
        public boolean isAvailable() {
            return false;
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
            // no-op
        }

        @Override
        public void playClipAt(UUID capturedPlayer, Location pos, boolean trueForm) {
            // no-op
        }

        @Override
        public void updateChannelLocation(UUID entityId, Location pos) {
            // no-op
        }

        @Override
        public void stopChannel(UUID entityId) {
            // no-op
        }
    }

    final class DelegatingSvcBridge implements SvcBridge {
        private final AtomicReference<SvcBridge> delegate = new AtomicReference<>(NOOP);
        private final ConcurrentHashMap<UUID, EnumSet<MuteReason>> desiredMutes = new ConcurrentHashMap<>();
        private final Object muteLock = new Object();

        public void setDelegate(SvcBridge delegate) {
            Objects.requireNonNull(delegate, "delegate");
            if (delegate == this) {
                throw new IllegalArgumentException("DelegatingSvcBridge cannot delegate to itself");
            }
            synchronized (muteLock) {
                this.delegate.set(delegate);
                if (delegate != NOOP) {
                    boolean reasonAware = delegate.supportsMuteReasons();
                    desiredMutes.forEach((playerId, reasons) -> {
                        if (!reasons.isEmpty()) {
                            if (reasonAware) {
                                for (MuteReason reason : reasons) {
                                    delegate.setMuted(playerId, reason, true);
                                }
                            } else {
                                delegate.setMuted(playerId, true);
                            }
                        }
                    });
                }
            }
        }

        public void clearDelegate() {
            synchronized (muteLock) {
                this.delegate.set(NOOP);
            }
        }

        public void clearDesiredMutes() {
            synchronized (muteLock) {
                this.desiredMutes.clear();
            }
        }

        public SvcBridge getDelegate() {
            return this.delegate.get();
        }

        @Override
        public boolean isAvailable() {
            return this.delegate.get().isAvailable();
        }

        @Override
        public double getSpeakingTime(UUID playerId) {
            return this.delegate.get().getSpeakingTime(playerId);
        }

        @Override
        public boolean isSpeaking(UUID playerId) {
            return this.delegate.get().isSpeaking(playerId);
        }

        @Override
        public boolean supportsMuteReasons() {
            return true;
        }

        @Override
        public void setMuted(UUID playerId, boolean muted) {
            setMuted(playerId, MuteReason.LEGACY, muted);
        }

        @Override
        public void setMuted(UUID playerId, MuteReason reason, boolean muted) {
            MuteReason effectiveReason = reason != null ? reason : MuteReason.LEGACY;
            synchronized (muteLock) {
                boolean effectiveMuted = muted;
                if (playerId != null) {
                    if (muted) {
                        desiredMutes.computeIfAbsent(playerId, ignored -> EnumSet.noneOf(MuteReason.class))
                                .add(effectiveReason);
                        effectiveMuted = true;
                    } else {
                        Set<MuteReason> reasons = desiredMutes.get(playerId);
                        if (reasons != null) {
                            reasons.remove(effectiveReason);
                            if (reasons.isEmpty()) {
                                desiredMutes.remove(playerId);
                                effectiveMuted = false;
                            } else {
                                effectiveMuted = true;
                            }
                        } else {
                            effectiveMuted = false;
                        }
                    }
                }
                SvcBridge current = this.delegate.get();
                if (current.supportsMuteReasons()) {
                    current.setMuted(playerId, effectiveReason, muted);
                } else {
                    current.setMuted(playerId, effectiveMuted);
                }
            }
        }

        @Override
        public void playClipAt(UUID capturedPlayer, Location pos, boolean trueForm) {
            this.delegate.get().playClipAt(capturedPlayer, pos, trueForm);
        }

        @Override
        public void playClipAt(UUID entityId, UUID capturedPlayer, Location pos, boolean trueForm) {
            this.delegate.get().playClipAt(entityId, capturedPlayer, pos, trueForm);
        }

        @Override
        public void updateChannelLocation(UUID entityId, Location pos) {
            this.delegate.get().updateChannelLocation(entityId, pos);
        }

        @Override
        public void stopChannel(UUID entityId) {
            this.delegate.get().stopChannel(entityId);
        }

        @Override
        public void shutdown() {
            this.delegate.get().shutdown();
        }
    }
}
