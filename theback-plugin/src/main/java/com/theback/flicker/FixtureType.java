package com.theback.flicker;

/**
 * Upstream light fixture categories managed by {@link FixtureIndex} and {@link FlickerEngine}.
 */
public enum FixtureType {
    FLUORESCENT,
    THIN_FLUORESCENT,
    TINY_FLUORESCENT,
    EMERGENCY_LIGHT,
    CEILING_LIGHT;

    /**
     * Maps an upstream block ID from {@code carrier-manifest.json} to its {@link FixtureType},
     * or returns {@code null} if the block is not a managed light fixture.
     */
    public static FixtureType fromUpstreamBlockId(String upstreamBlockId) {
        if (upstreamBlockId == null) {
            return null;
        }
        return switch (upstreamBlockId) {
            case "spb-revamped:fluorescent_light" -> FLUORESCENT;
            case "spb-revamped:thin_fluorescent_light" -> THIN_FLUORESCENT;
            case "spb-revamped:tiny_fluorescent_light" -> TINY_FLUORESCENT;
            case "spb-revamped:emergency_light" -> EMERGENCY_LIGHT;
            case "spb-revamped:ceiling_light" -> CEILING_LIGHT;
            default -> null;
        };
    }
}
