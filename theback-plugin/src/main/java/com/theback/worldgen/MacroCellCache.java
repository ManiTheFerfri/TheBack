package com.theback.worldgen;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Scheduler;
import com.github.benmanes.caffeine.cache.Ticker;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;

/**
 * Single-flight Caffeine cache of generated {@link VirtualStructureWorld} macro cells.
 * Concurrent callers requesting the same {@link MacroCellKey} share a single computation.
 * Uses {@link Scheduler#systemScheduler()} by default so expired cells are evicted proactively
 * even when no chunks are being generated.
 */
public final class MacroCellCache {
    private final LoadingCache<MacroCellKey, VirtualStructureWorld> cache;

    public MacroCellCache(
            int maxSize,
            int expireMinutes,
            Function<MacroCellKey, VirtualStructureWorld> loader
    ) {
        this(maxSize, expireMinutes, loader, Ticker.systemTicker(), defaultScheduler());
    }

    public static Scheduler defaultScheduler() {
        return Scheduler.systemScheduler();
    }

    public MacroCellCache(
            int maxSize,
            int expireMinutes,
            Function<MacroCellKey, VirtualStructureWorld> loader,
            Ticker ticker,
            Scheduler scheduler
    ) {
        if (maxSize <= 0) {
            throw new IllegalArgumentException("maxSize must be > 0, got " + maxSize);
        }
        if (expireMinutes <= 0) {
            throw new IllegalArgumentException("expireMinutes must be > 0, got " + expireMinutes);
        }
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(scheduler, "scheduler");

        this.cache = Caffeine.newBuilder()
                .maximumSize(maxSize)
                .expireAfterAccess(Duration.ofMinutes(expireMinutes))
                .ticker(ticker)
                .scheduler(scheduler)
                .build(loader::apply);
    }

    public VirtualStructureWorld get(MacroCellKey key) {
        Objects.requireNonNull(key, "key");
        return cache.get(key);
    }

    public VirtualStructureWorld get(String levelId, int mx, int mz) {
        return get(new MacroCellKey(levelId, mx, mz));
    }

    public VirtualStructureWorld getIfPresent(MacroCellKey key) {
        Objects.requireNonNull(key, "key");
        return cache.getIfPresent(key);
    }

    public void invalidate(MacroCellKey key) {
        Objects.requireNonNull(key, "key");
        cache.invalidate(key);
    }

    public void invalidateAll() {
        cache.invalidateAll();
    }

    public void cleanUp() {
        cache.cleanUp();
    }

    public long estimatedSize() {
        return cache.estimatedSize();
    }
}
