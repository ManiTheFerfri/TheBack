package com.theback.flashlight;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Pure-math, NaN-free 3D Amanatides-Woo DDA voxel raycaster with zero CraftBukkit dependencies.
 *
 * <p>Traces from an eye position along a normalized direction vector up to {@code maxDist} blocks,
 * stopping cleanly before the first opaque block or unloaded chunk boundary.
 */
public final class FlashlightDda {
    public static final double DEFAULT_MAX_DISTANCE = 25.0;
    public static final double NEAR_DISTANCE = 4.0;
    public static final double OPEN_IMPACT_DISTANCE = 12.0;

    private static final double EPSILON = 1e-7;

    private FlashlightDda() {
    }

    public record BlockCoord(int x, int y, int z) {
    }

    public record RayResult(
            List<BlockCoord> airCells,
            BlockCoord nearPos,
            BlockCoord impactPos,
            boolean hitOpaque
    ) {
        public static final RayResult EMPTY = new RayResult(List.of(), null, null, false);

        public RayResult {
            airCells = List.copyOf(Objects.requireNonNull(airCells, "airCells"));
        }

        public boolean isEmpty() {
            return airCells.isEmpty();
        }
    }

    /**
     * Traces a 3D ray through integer block coordinates using Amanatides-Woo DDA.
     *
     * @param eyeX          ray origin X
     * @param eyeY          ray origin Y
     * @param eyeZ          ray origin Z
     * @param dirX          unnormalized direction X
     * @param dirY          unnormalized direction Y
     * @param dirZ          unnormalized direction Z
     * @param maxDist       maximum ray distance in blocks
     * @param isOpaque      predicate returning {@code true} for solid occluding blocks
     * @param isChunkLoaded predicate returning {@code true} when the block's chunk is loaded
     * @return immutable {@link RayResult} containing traversed air cells, near/impact cells, and hit flag
     */
    public static RayResult trace(
            double eyeX,
            double eyeY,
            double eyeZ,
            double dirX,
            double dirY,
            double dirZ,
            double maxDist,
            Predicate<BlockCoord> isOpaque,
            Predicate<BlockCoord> isChunkLoaded
    ) {
        Objects.requireNonNull(isOpaque, "isOpaque");
        Objects.requireNonNull(isChunkLoaded, "isChunkLoaded");

        if (!Double.isFinite(eyeX) || !Double.isFinite(eyeY) || !Double.isFinite(eyeZ)
                || !Double.isFinite(dirX) || !Double.isFinite(dirY) || !Double.isFinite(dirZ)
                || !Double.isFinite(maxDist) || maxDist <= 0.0) {
            return RayResult.EMPTY;
        }

        double len = Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
        if (!Double.isFinite(len) || len < EPSILON) {
            return RayResult.EMPTY;
        }

        double dx = dirX / len;
        double dy = dirY / len;
        double dz = dirZ / len;

        int bx = (int) Math.floor(eyeX);
        int by = (int) Math.floor(eyeY);
        int bz = (int) Math.floor(eyeZ);

        double stepDistX = (Math.abs(dx) < EPSILON) ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double stepDistY = (Math.abs(dy) < EPSILON) ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double stepDistZ = (Math.abs(dz) < EPSILON) ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);

        int stepX = (dx >= 0.0) ? 1 : -1;
        int stepY = (dy >= 0.0) ? 1 : -1;
        int stepZ = (dz >= 0.0) ? 1 : -1;

        double tMaxX = (Math.abs(dx) < EPSILON) ? Double.POSITIVE_INFINITY
                : ((dx > 0.0) ? ((bx + 1.0 - eyeX) * stepDistX) : ((eyeX - bx) * stepDistX));
        double tMaxY = (Math.abs(dy) < EPSILON) ? Double.POSITIVE_INFINITY
                : ((dy > 0.0) ? ((by + 1.0 - eyeY) * stepDistY) : ((eyeY - by) * stepDistY));
        double tMaxZ = (Math.abs(dz) < EPSILON) ? Double.POSITIVE_INFINITY
                : ((dz > 0.0) ? ((bz + 1.0 - eyeZ) * stepDistZ) : ((eyeZ - bz) * stepDistZ));

        List<BlockCoord> airCells = new ArrayList<>();
        BlockCoord nearPos = null;
        BlockCoord openImpactPos = null;
        boolean hitOpaque = false;

        double maxDistSq = maxDist * maxDist;
        double currentDist = 0.0;
        int maxSteps = (int) Math.min(Integer.MAX_VALUE - 1, Math.ceil(maxDist * 3.0) + 4);
        for (int step = 0; step < maxSteps; step++) {
            double distSq = (bx - eyeX) * (bx - eyeX)
                    + (by - eyeY) * (by - eyeY)
                    + (bz - eyeZ) * (bz - eyeZ);
            if (currentDist >= maxDist || distSq > maxDistSq) {
                break;
            }
            BlockCoord cell = new BlockCoord(bx, by, bz);
            if (!isChunkLoaded.test(cell)) {
                break;
            }
            if (isOpaque.test(cell)) {
                hitOpaque = true;
                break;
            }
            airCells.add(cell);

            if (currentDist <= NEAR_DISTANCE) {
                nearPos = cell;
            }
            if (currentDist <= OPEN_IMPACT_DISTANCE) {
                openImpactPos = cell;
            }

            double nextT;
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                nextT = tMaxX;
                bx += stepX;
                tMaxX += stepDistX;
            } else if (tMaxY <= tMaxZ) {
                nextT = tMaxY;
                by += stepY;
                tMaxY += stepDistY;
            } else {
                nextT = tMaxZ;
                bz += stepZ;
                tMaxZ += stepDistZ;
            }
            if (!Double.isFinite(nextT)) {
                break;
            }
            currentDist = nextT;
        }

        if (airCells.isEmpty()) {
            return hitOpaque ? new RayResult(List.of(), null, null, true) : RayResult.EMPTY;
        }

        BlockCoord finalNear = (nearPos != null) ? nearPos : airCells.getFirst();
        BlockCoord finalImpact = hitOpaque
                ? airCells.getLast()
                : (openImpactPos != null ? openImpactPos : airCells.getLast());

        return new RayResult(airCells, finalNear, finalImpact, hitOpaque);
    }
}
