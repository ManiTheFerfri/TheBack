package com.theback.worldgen;

import java.util.Objects;

/**
 * Deterministic MC 1.20.1 {@code CheckedRandom}/{@code LocalRandom} (48-bit LCG) RNG wrapper
 * with explicit inclusive/exclusive range methods, macro-cell seeding, and a SplitMix64 replay stream.
 *
 * <p>Verified against MC 1.20.1 bytecode: both {@code net.minecraft.util.math.random.Random.create(long)}
 * ({@code CheckedRandom}) and {@code Random.createLocal()} ({@code LocalRandom}) use the exact 48-bit LCG
 * {@code state = (state * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1)} seeded via
 * {@code (seed ^ 0x5DEECE66DL) & ((1L << 48) - 1)}.
 */
public final class RngSource {
    private static final long MULTIPLIER = 0x5DEECE66DL;
    private static final long ADDEND = 0xBL;
    private static final long MASK = (1L << 48) - 1L;
    private static final float FLOAT_MULTIPLIER = 5.9604645E-8F; // 1.0F / (1 << 24)
    private static final double DOUBLE_MULTIPLIER = 1.1102230246251565E-16D; // 1.0D / (1L << 53)

    /** SplitMix64 golden-ratio increment constant. */
    public static final long GOLDEN_GAMMA = 0x9E3779B97F4A7C15L;

    private long seed;

    public RngSource(long seed) {
        setSeed(seed);
    }

    /**
     * Creates an {@code RngSource} matching MC 1.20.1 {@code Random.create(long)}.
     */
    public static RngSource create(long seed) {
        return new RngSource(seed);
    }

    /**
     * Applies the standard SplitMix64 finalizer ({@code staffordMix13}).
     */
    public static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Derives a deterministic independent RNG for a macro cell in {@code parallel-deterministic} mode.
     */
    public static RngSource forMacroCell(long worldSeed, int mx, int mz, long salt) {
        long h = mix64(worldSeed ^ (salt * GOLDEN_GAMMA));
        h = mix64(h + ((long) mx * 0x9E3779B97F4A7C15L));
        h = mix64(h + ((long) mz * 0xBF58476D1CE4E5B9L));
        return new RngSource(h);
    }

    public void setSeed(long seed) {
        this.seed = (seed ^ MULTIPLIER) & MASK;
    }

    public RngSource fork() {
        return new RngSource(nextLong());
    }

    private int next(int bits) {
        long nextSeed = (this.seed * MULTIPLIER + ADDEND) & MASK;
        this.seed = nextSeed;
        return (int) (nextSeed >> (48 - bits));
    }

    public int nextInt() {
        return next(32);
    }

    /**
     * Returns an integer in {@code [0, bound)} (0 inclusive, {@code bound} exclusive),
     * matching MC 1.20.1 {@code BaseRandom.nextInt(int)}.
     */
    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("Bound must be positive");
        }
        if ((bound & (bound - 1)) == 0) {
            return (int) (((long) bound * (long) next(31)) >> 31);
        }
        int bits;
        int value;
        do {
            bits = next(31);
            value = bits % bound;
        } while (bits - value + (bound - 1) < 0);
        return value;
    }

    /**
     * Returns an integer in {@code [min, max]} (inclusive on both ends),
     * matching MC 1.20.1 {@code Random.nextBetween(int, int)}.
     * When {@code min == max}, returns {@code min}.
     */
    public int nextBetweenInclusive(int min, int max) {
        if (min > max) {
            throw new IllegalArgumentException("min (" + min + ") must be <= max (" + max + ")");
        }
        return nextInt(max - min + 1) + min;
    }

    /**
     * Returns an integer in {@code [origin, bound)} ({@code origin} inclusive, {@code bound} exclusive),
     * matching {@code java.util.Random.nextInt(int, int)} and MC 1.20.1 {@code Random.nextBetweenExclusive(int, int)}.
     */
    public int nextIntExclusive(int origin, int bound) {
        if (origin >= bound) {
            throw new IllegalArgumentException("bound - origin is non positive");
        }
        return origin + nextInt(bound - origin);
    }

    public long nextLong() {
        int hi = next(32);
        int lo = next(32);
        return ((long) hi << 32) + (long) lo;
    }

    public boolean nextBoolean() {
        return next(1) != 0;
    }

    public float nextFloat() {
        return next(24) * FLOAT_MULTIPLIER;
    }

    public double nextDouble() {
        int hi = next(26);
        int lo = next(27);
        long combined = ((long) hi << 27) + (long) lo;
        return combined * DOUBLE_MULTIPLIER;
    }

    /**
     * Thread-safe advancing SplitMix64 child-seed stream implementing {@code splitmix64-stream-v1}
     * rooted at {@code 0x5B2026L}, matching {@code tools/fabric-parity-dumper/ParityRng}.
     */
    public static final class ReplayStream {
        public static final long DEFAULT_ROOT_SEED = 0x5B2026L;
        public static final String ALGORITHM = "splitmix64-stream-v1";

        private final Object lock = new Object();
        private long seedState;
        private long draws;

        public ReplayStream() {
            this(DEFAULT_ROOT_SEED);
        }

        public ReplayStream(long rootSeed) {
            this.seedState = rootSeed;
            this.draws = 0L;
        }

        public long nextChildSeed() {
            synchronized (lock) {
                long z = (seedState += GOLDEN_GAMMA);
                draws++;
                return mix64(z);
            }
        }

        public RngSource nextRandom() {
            return new RngSource(nextChildSeed());
        }

        public long drawCount() {
            synchronized (lock) {
                return draws;
            }
        }

        public void reset(long rootSeed) {
            synchronized (lock) {
                this.seedState = rootSeed;
                this.draws = 0L;
            }
        }
    }

    @Override
    public String toString() {
        return "RngSource[seed=" + seed + "]";
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof RngSource other && seed == other.seed);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(seed);
    }
}
