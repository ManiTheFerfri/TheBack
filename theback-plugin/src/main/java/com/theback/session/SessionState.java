package com.theback.session;

/**
 * Lifecycle states for a player's Backrooms session.
 *
 * <ul>
 *   <li>{@link #ENTERING_FALL}: Overworld inventory has been durably stashed and the player is entering
 *       the Level 0 fall cutscene; cleared Backrooms inventory has not yet been verified on disk.</li>
 *   <li>{@link #ACTIVE}: Player is inside the Backrooms with a verified cleared Backrooms state.</li>
 *   <li>{@link #RESTORING}: Player is returning to {@code minecraft:overworld}; backup {@code .bin}
 *       is retained until {@code <uuid>.dat} durably confirms restore completion.</li>
 *   <li>{@link #ESCAPED}: Restore completed (normally {@code .bin} is deleted once durable).</li>
 * </ul>
 */
public enum SessionState {
    ENTERING_FALL,
    ACTIVE,
    RESTORING,
    ESCAPED
}
