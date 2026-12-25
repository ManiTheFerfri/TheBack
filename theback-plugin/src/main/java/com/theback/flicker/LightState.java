package com.theback.flicker;

/**
 * Per-level lighting state mirrored into Iris {@code worldDay} bits {@code 16..17}.
 */
public enum LightState {
    ON(0),
    FLICKER(1),
    OFF(2),
    BLACKOUT(3);

    private final int code;

    LightState(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static LightState fromCode(int code) {
        return switch (code & 0x03) {
            case 0 -> ON;
            case 1 -> FLICKER;
            case 2 -> OFF;
            case 3 -> BLACKOUT;
            default -> throw new AssertionError("unreachable");
        };
    }
}
