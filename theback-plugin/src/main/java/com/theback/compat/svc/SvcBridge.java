package com.theback.compat.svc;

import org.bukkit.Location;

import java.util.Objects;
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

    boolean isAvailable();

    double getSpeakingTime(UUID playerId);

    boolean isSpeaking(UUID playerId);

    void setMuted(UUID playerId, boolean muted);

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
        private final ConcurrentHashMap<UUID, Boolean> desiredMutes = new ConcurrentHashMap<>();
        private final Object muteLock = new Object();

        public void setDelegate(SvcBridge delegate) {
            Objects.requireNonNull(delegate, "delegate");
            if (delegate == this) {
                throw new IllegalArgumentException("DelegatingSvcBridge cannot delegate to itself");
            }
            synchronized (muteLock) {
                this.delegate.set(delegate);
                if (delegate != NOOP) {
                    desiredMutes.forEach((playerId, muted) -> {
                        if (Boolean.TRUE.equals(muted)) {
                            delegate.setMuted(playerId, true);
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
        public void setMuted(UUID playerId, boolean muted) {
            synchronized (muteLock) {
                if (playerId != null) {
                    if (muted) {
                        desiredMutes.put(playerId, Boolean.TRUE);
                    } else {
                        desiredMutes.remove(playerId);
                    }
                }
                this.delegate.get().setMuted(playerId, muted);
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
