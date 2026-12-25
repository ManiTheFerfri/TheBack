package com.theback.worldgen;

import java.util.Objects;

/**
 * Exact port of MC 1.20.1 {@code net.minecraft.util.math.noise.PerlinNoiseSampler},
 * verified against {@code minecraft-merged.jar} ({@code dwf} / {@code dwk} gradient table).
 */
public final class PerlinNoise {
    /** Exact 16-entry gradient table from MC 1.20.1 {@code SimplexNoiseSampler.GRADIENTS}. */
    private static final int[][] GRADIENTS = {
            { 1,  1,  0}, {-1,  1,  0}, { 1, -1,  0}, {-1, -1,  0},
            { 1,  0,  1}, {-1,  0,  1}, { 1,  0, -1}, {-1,  0, -1},
            { 0,  1,  1}, { 0, -1,  1}, { 0,  1, -1}, { 0, -1, -1},
            { 1,  1,  0}, { 0, -1,  1}, {-1,  1,  0}, { 0, -1, -1}
    };

    private final byte[] permutation = new byte[256];
    public final double originX;
    public final double originY;
    public final double originZ;

    public PerlinNoise(RngSource random) {
        Objects.requireNonNull(random, "random");
        this.originX = random.nextDouble() * 256.0;
        this.originY = random.nextDouble() * 256.0;
        this.originZ = random.nextDouble() * 256.0;

        for (int i = 0; i < 256; i++) {
            this.permutation[i] = (byte) i;
        }
        for (int i = 0; i < 256; i++) {
            int j = random.nextInt(256 - i);
            byte tmp = this.permutation[i];
            this.permutation[i] = this.permutation[i + j];
            this.permutation[i + j] = tmp;
        }
    }

    public double sample(double x, double y, double z) {
        return sample(x, y, z, 0.0, 0.0);
    }

    public double sample(double x, double y, double z, double yScale, double yMax) {
        double shiftedX = x + this.originX;
        double shiftedY = y + this.originY;
        double shiftedZ = z + this.originZ;

        int sectionX = floor(shiftedX);
        int sectionY = floor(shiftedY);
        int sectionZ = floor(shiftedZ);

        double localX = shiftedX - (double) sectionX;
        double localY = shiftedY - (double) sectionY;
        double localZ = shiftedZ - (double) sectionZ;

        double yShift;
        if (yScale != 0.0) {
            double clamped = (yMax >= 0.0 && yMax < localY) ? yMax : localY;
            yShift = (double) floor(clamped / yScale + 1.0000000116860974E-7) * yScale;
        } else {
            yShift = 0.0;
        }

        return sample(sectionX, sectionY, sectionZ, localX, localY - yShift, localZ, localY);
    }

    private double sample(
            int sectionX,
            int sectionY,
            int sectionZ,
            double localX,
            double localY,
            double localZ,
            double fadeLocalY
    ) {
        int a = map(sectionX);
        int b = map(sectionX + 1);
        int aa = map(a + sectionY);
        int ab = map(a + sectionY + 1);
        int ba = map(b + sectionY);
        int bb = map(b + sectionY + 1);

        double g000 = grad(map(aa + sectionZ), localX, localY, localZ);
        double g100 = grad(map(ba + sectionZ), localX - 1.0, localY, localZ);
        double g010 = grad(map(ab + sectionZ), localX, localY - 1.0, localZ);
        double g110 = grad(map(bb + sectionZ), localX - 1.0, localY - 1.0, localZ);
        double g001 = grad(map(aa + sectionZ + 1), localX, localY, localZ - 1.0);
        double g101 = grad(map(ba + sectionZ + 1), localX - 1.0, localY, localZ - 1.0);
        double g011 = grad(map(ab + sectionZ + 1), localX, localY - 1.0, localZ - 1.0);
        double g111 = grad(map(bb + sectionZ + 1), localX - 1.0, localY - 1.0, localZ - 1.0);

        double u = perlinFade(localX);
        double v = perlinFade(fadeLocalY);
        double w = perlinFade(localZ);

        return lerp3(u, v, w, g000, g100, g010, g110, g001, g101, g011, g111);
    }

    private int map(int input) {
        return this.permutation[input & 255] & 255;
    }

    private static double grad(int hash, double x, double y, double z) {
        int[] g = GRADIENTS[hash & 15];
        return g[0] * x + g[1] * y + g[2] * z;
    }

    private static int floor(double value) {
        int i = (int) value;
        return value < (double) i ? i - 1 : i;
    }

    private static double perlinFade(double t) {
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double lerp(double delta, double start, double end) {
        return start + delta * (end - start);
    }

    private static double lerp3(
            double deltaX,
            double deltaY,
            double deltaZ,
            double x0y0z0,
            double x1y0z0,
            double x0y1z0,
            double x1y1z0,
            double x0y0z1,
            double x1y0z1,
            double x0y1z1,
            double x1y1z1
    ) {
        double x0y0 = lerp(deltaX, x0y0z0, x1y0z0);
        double x0y1 = lerp(deltaX, x0y1z0, x1y1z0);
        double x1y0 = lerp(deltaX, x0y0z1, x1y0z1);
        double x1y1 = lerp(deltaX, x0y1z1, x1y1z1);
        return lerp(deltaZ, lerp(deltaY, x0y0, x0y1), lerp(deltaY, x1y0, x1y1));
    }
}
