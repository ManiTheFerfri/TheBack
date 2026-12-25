package com.theback.worldgen;

import java.util.Objects;

/**
 * Cache key uniquely identifying a macro cell within a backrooms level.
 */
public record MacroCellKey(String levelId, int mx, int mz) {
    public MacroCellKey {
        Objects.requireNonNull(levelId, "levelId");
    }
}
