package com.theback.worldgen.maze;

/**
 * Bit-manipulation utilities ported verbatim from upstream {@code com.sp.util.MathStuff}.
 */
public final class MathStuff {
    private MathStuff() {}

    /**
     * Rotates the lowest 4 bits right by {@code distance} positions, wrapping around modulo 4.
     * Matches upstream {@code MathStuff.rotateBits(int, int)} verbatim.
     */
    public static int rotateBits(int byteIn, int distance) {
        int repeatingByte = 0;
        for (int i = 0; i < 8; i++) {
            int temp = byteIn << i * 4;
            repeatingByte |= temp;
        }
        return Integer.rotateRight(repeatingByte, distance) & 15;
    }
}
