package com.theback.shader;

import java.util.Objects;

/**
 * Pure bit-packing codec for the 23-bit {@code worldDay} Iris shader signaling channel and the
 * symmetric {@code worldTime} fallback used when {@code FALLBACK_WORLDTIME_NON_SUNLIT} is active.
 */
public final class WorldDayCodec {
    public static final int TICKS_PER_DAY = 24_000;
    public static final int MAX_WORLD_DAY = 8_388_607;
    public static final float MAX_WARP_ANGLE = 0.03141592f;

    private WorldDayCodec() {
    }

    public record DecodedWorldDay(
            float warpAngle,
            float staticProgress,
            float cutsceneRollDeg,
            float glitchTimer,
            int overlayState,
            int lightState,
            boolean flashlightOn,
            boolean isCutscene,
            int levelId,
            float poolroomsTimeOfDay
    ) {
    }

    /**
     * Encodes all shader fields into a 23-bit non-negative integer ({@code 0..8_388_607}).
     *
     * <p>Bits {@code 0..7} follow strict arbitration: {@code isCutscene} &gt;
     * {@code overlayState == 6} &gt; {@code warpAngle}.
     */
    public static int encodeWorldDay(PlayerShaderState s) {
        Objects.requireNonNull(s, "state");
        int b07;
        if (s.isCutscene()) {
            b07 = Math.clamp(Math.round(((s.cutsceneRollDeg() + 180.0f) / 360.0f) * 255.0f), 0, 255);
        } else if (s.overlayState() == 6) {
            b07 = Math.clamp(Math.round(Math.clamp(s.staticProgress(), 0f, 1f) * 255.0f), 0, 255);
        } else {
            b07 = Math.clamp(Math.round((Math.clamp(s.warpAngle(), 0f, MAX_WARP_ANGLE) / MAX_WARP_ANGLE) * 255.0f), 0, 255);
        }
        int glitchQ = (s.glitchTimer() <= 1.0f)
                ? Math.clamp(Math.round(Math.max(0f, s.glitchTimer()) * 24.0f), 0, 24)
                : 24 + Math.clamp(Math.round(((Math.min(4.0f, s.glitchTimer()) - 1.0f) / 3.0f) * 7.0f), 1, 7);
        return (b07 & 0xFF)
                | ((glitchQ & 0x1F) << 8)
                | ((s.overlayState() & 0x07) << 13)
                | ((s.lightState() & 0x03) << 16)
                | ((s.flashlightOn() ? 1 : 0) << 18)
                | ((s.isCutscene() ? 1 : 0) << 19)
                | ((s.levelId() & 0x07) << 20);
    }

    /**
     * Decodes a 23-bit {@code worldDay} integer produced by {@link #encodeWorldDay(PlayerShaderState)}.
     */
    public static DecodedWorldDay decodeWorldDay(int worldDay) {
        int b07 = worldDay & 0xFF;
        int glitchQ = (worldDay >>> 8) & 0x1F;
        int overlayState = (worldDay >>> 13) & 0x07;
        int lightState = (worldDay >>> 16) & 0x03;
        boolean flashlightOn = ((worldDay >>> 18) & 1) != 0;
        boolean isCutscene = ((worldDay >>> 19) & 1) != 0;
        int levelId = (worldDay >>> 20) & 0x07;

        float warpAngle = 0.0f;
        float staticProgress = 0.0f;
        float cutsceneRollDeg = 0.0f;
        if (isCutscene) {
            cutsceneRollDeg = (b07 / 255.0f) * 360.0f - 180.0f;
        } else if (overlayState == 6) {
            staticProgress = b07 / 255.0f;
        } else {
            warpAngle = (b07 / 255.0f) * MAX_WARP_ANGLE;
        }

        float glitchTimer = (glitchQ <= 24)
                ? glitchQ / 24.0f
                : 1.0f + ((glitchQ - 24) / 7.0f) * 3.0f;

        return new DecodedWorldDay(
                warpAngle,
                staticProgress,
                cutsceneRollDeg,
                glitchTimer,
                overlayState,
                lightState,
                flashlightOn,
                isCutscene,
                levelId,
                0.0f
        );
    }

    /**
     * Symmetric fallback encoder packing level ID and shader payload into {@code worldTime}
     * ({@code 0..23981 < 24000}) with {@code (worldTime & 7) == levelId}.
     */
    public static int encodeFallbackWorldTime(PlayerShaderState s) {
        Objects.requireNonNull(s, "state");
        int lvl = s.levelId() & 0x07;
        if (lvl == 4 || lvl == 5) {
            // Sunlit levels: `worldTime` is BOTH the level id AND the sky's sun input (`x & 2` mode marker).
            // x & 2 == 0 -> NORMAL  : x = (k << 2) | flashlightOn, k ∈ [0..749] (circular wrap mod 750)
            // x & 2 == 2 -> PAYLOAD : x = (oIdx << 2) | 2, oIdx ∈ [0..5] for full-screen overlays 1,2,3,4,5,7
            // overlayState == 6 stays in NORMAL mode so the visible sky/sun is never disturbed.
            int solar = (lvl == 4)
                    ? Math.floorMod(Math.round(s.poolroomsTimeOfDay() * 24000f) + 6000, TICKS_PER_DAY)
                    : 6000;
            int x;
            int ov = s.overlayState() & 0x07;
            if (ov == 0 || ov == 6) {
                int fl = s.flashlightOn() ? 1 : 0;
                int k = Math.floorMod(Math.round((solar - 8 * fl - lvl) / 32.0f), 750);
                x = (k << 2) | fl;
            } else {
                int oIdx = switch (ov) {
                    case 1 -> 0;
                    case 2 -> 1;
                    case 3 -> 2;
                    case 4 -> 3;
                    case 5 -> 4;
                    default -> 5;
                };
                x = (oIdx << 2) | 2;
            }
            return (x << 3) | lvl;
        }
        if (lvl == 3) {
            // Level 2: dedicated layout carrying BOTH warpAngle & glitchTimer independently.
            int l2ov = switch (s.overlayState()) {
                case 1 -> 1;
                case 2 -> 2;
                case 6 -> 3;
                default -> 0;
            };
            int v;
            if (l2ov == 3) {
                v = Math.clamp(Math.round(Math.clamp(s.staticProgress(), 0f, 1f) * 255.0f), 0, 255);
            } else {
                int warpQ5 = Math.clamp(Math.round((Math.clamp(s.warpAngle(), 0f, MAX_WARP_ANGLE) / MAX_WARP_ANGLE) * 31.0f), 0, 31);
                int glitchQ = Math.clamp(Math.round(Math.clamp(s.glitchTimer(), 0f, 1f) * 10.0f), 0, 10);
                v = (glitchQ << 5) | warpQ5;
            }
            int payload = (s.flashlightOn() ? 1 : 0) | (l2ov << 1) | (v << 3);
            return (payload << 3) | 3;
        }
        // Non-sunlit levels L0 (1), L1 (2), L324 (6): 10-bit base + aux in [0..22]
        int packed10 = lvl
                | ((s.lightState() & 0x03) << 3)
                | ((s.flashlightOn() ? 1 : 0) << 5)
                | ((s.isCutscene() ? 1 : 0) << 6)
                | ((s.overlayState() & 0x07) << 7);
        int aux;
        if (s.isCutscene()) {
            aux = Math.clamp(Math.round(((s.cutsceneRollDeg() + 180.0f) / 360.0f) * 22.0f), 0, 22);
        } else if (s.overlayState() == 6) {
            aux = Math.clamp(Math.round(Math.clamp(s.staticProgress(), 0f, 1f) * 22.0f), 0, 22);
        } else if (s.glitchTimer() <= 1.0f) {
            aux = Math.clamp(Math.round(Math.max(0f, s.glitchTimer()) * 15.0f), 0, 15);
        } else {
            aux = 15 + Math.clamp(Math.round(((Math.min(4.0f, s.glitchTimer()) - 1.0f) / 3.0f) * 7.0f), 1, 7);
        }
        return (aux << 10) | packed10;
    }

    /**
     * Decodes a fallback {@code worldTime} value produced by {@link #encodeFallbackWorldTime(PlayerShaderState)}.
     */
    public static DecodedWorldDay decodeFallbackWorldTime(int worldTime) {
        int wt = Math.floorMod(worldTime, TICKS_PER_DAY);
        int lvl = wt & 0x07;
        if (lvl == 4 || lvl == 5) {
            int x = wt >>> 3;
            if ((x & 2) == 0) {
                boolean flashlightOn = (x & 1) != 0;
                float poolroomsTimeOfDay = (lvl == 4)
                        ? Math.floorMod(wt - 6000, TICKS_PER_DAY) / 24000.0f
                        : 0.0f;
                return new DecodedWorldDay(0.0f, 0.0f, 0.0f, 0.0f, 0, 0, flashlightOn, false, lvl, poolroomsTimeOfDay);
            }
            int oIdx = (x >>> 2) & 0x07;
            int overlayState = switch (oIdx) {
                case 0 -> 1;
                case 1 -> 2;
                case 2 -> 3;
                case 3 -> 4;
                case 4 -> 5;
                case 5 -> 7;
                default -> 0;
            };
            return new DecodedWorldDay(0.0f, 0.0f, 0.0f, 0.0f, overlayState, 0, false, false, lvl, 0.0f);
        }
        if (lvl == 3) {
            int payload = wt >>> 3;
            boolean flashlightOn = (payload & 1) != 0;
            int l2ov = (payload >>> 1) & 0x03;
            int v = payload >>> 3;
            int overlayState = switch (l2ov) {
                case 1 -> 1;
                case 2 -> 2;
                case 3 -> 6;
                default -> 0;
            };
            if (l2ov == 3) {
                float staticProgress = Math.min(v, 255) / 255.0f;
                return new DecodedWorldDay(0.0f, staticProgress, 0.0f, 0.0f, overlayState, 0, flashlightOn, false, 3, 0.0f);
            }
            int warpQ5 = v & 0x1F;
            int glitchQ = (v >>> 5) & 0x0F;
            float warpAngle = (warpQ5 / 31.0f) * MAX_WARP_ANGLE;
            float glitchTimer = Math.min(glitchQ, 10) / 10.0f;
            return new DecodedWorldDay(warpAngle, 0.0f, 0.0f, glitchTimer, overlayState, 0, flashlightOn, false, 3, 0.0f);
        }
        int packed10 = wt & 0x3FF;
        int aux = wt >>> 10;
        int lightState = (packed10 >>> 3) & 0x03;
        boolean flashlightOn = ((packed10 >>> 5) & 1) != 0;
        boolean isCutscene = ((packed10 >>> 6) & 1) != 0;
        int overlayState = (packed10 >>> 7) & 0x07;

        float staticProgress = 0.0f;
        float cutsceneRollDeg = 0.0f;
        float glitchTimer = 0.0f;
        if (isCutscene) {
            cutsceneRollDeg = (aux / 22.0f) * 360.0f - 180.0f;
        } else if (overlayState == 6) {
            staticProgress = aux / 22.0f;
        } else if (aux <= 15) {
            glitchTimer = aux / 15.0f;
        } else {
            glitchTimer = 1.0f + ((aux - 15) / 7.0f) * 3.0f;
        }
        return new DecodedWorldDay(
                0.0f,
                staticProgress,
                cutsceneRollDeg,
                glitchTimer,
                overlayState,
                lightState,
                flashlightOn,
                isCutscene,
                lvl,
                0.0f
        );
    }

    /**
     * Combines an encoded 23-bit {@code worldDay} and a {@code timeOfDay} tick offset into the
     * total player-time tick value expected by {@code player.setPlayerTime(ticks, false)}.
     */
    public static long toPlayerTimeTicks(int worldDay, int timeOfDay) {
        int clampedDay = Math.clamp(worldDay, 0, MAX_WORLD_DAY);
        int wrappedTime = Math.floorMod(timeOfDay, TICKS_PER_DAY);
        return (long) clampedDay * TICKS_PER_DAY + wrappedTime;
    }
}
