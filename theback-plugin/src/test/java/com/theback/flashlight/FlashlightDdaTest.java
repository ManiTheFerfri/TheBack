package com.theback.flashlight;

import com.theback.flashlight.FlashlightDda.BlockCoord;
import com.theback.flashlight.FlashlightDda.RayResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FlashlightDdaTest {

    @Test
    void axisAlignedRaysProduceZeroNanAndStopBeforeOpaqueWallAtX10() {
        // +X ray stops cleanly at x=9 before opaque wall at x=10
        RayResult plusX = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                1.0, 0.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> c.x() == 10,
                c -> true
        );
        assertTrue(plusX.hitOpaque());
        assertFalse(plusX.isEmpty());
        assertEquals(new BlockCoord(9, 22, 0), plusX.impactPos());
        assertEquals(new BlockCoord(4, 22, 0), plusX.nearPos());
        assertTrue(plusX.airCells().stream().noneMatch(c -> c.x() >= 10));

        // -Y ray stops cleanly above floor at y=15
        RayResult minusY = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                0.0, -1.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> c.y() == 15,
                c -> true
        );
        assertTrue(minusY.hitOpaque());
        assertEquals(new BlockCoord(0, 16, 0), minusY.impactPos());
        assertEquals(new BlockCoord(0, 18, 0), minusY.nearPos());
        assertTrue(minusY.airCells().stream().noneMatch(c -> c.y() <= 15));

        // +Z ray stops cleanly before wall at z=8
        RayResult plusZ = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                0.0, 0.0, 1.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> c.z() == 8,
                c -> true
        );
        assertTrue(plusZ.hitOpaque());
        assertEquals(new BlockCoord(0, 22, 7), plusZ.impactPos());
        assertEquals(new BlockCoord(0, 22, 4), plusZ.nearPos());
        assertTrue(plusZ.airCells().stream().noneMatch(c -> c.z() >= 8));

        // Open-space +X ray places near ~4m and impact ~12m
        RayResult openX = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                1.0, 0.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> false,
                c -> true
        );
        assertFalse(openX.hitOpaque());
        assertEquals(new BlockCoord(4, 22, 0), openX.nearPos());
        assertEquals(new BlockCoord(12, 22, 0), openX.impactPos());
    }

    @Test
    void exactIntegerEyeCoordsLookingMinusXNeverStallOrStepBackwards() {
        RayResult ray = FlashlightDda.trace(
                5.0, 22.0, 5.0,
                -1.0, 0.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> c.x() == -5,
                c -> true
        );
        assertTrue(ray.hitOpaque());
        assertFalse(ray.isEmpty());
        assertEquals(new BlockCoord(5, 22, 5), ray.airCells().getFirst());
        assertEquals(new BlockCoord(-4, 22, 5), ray.impactPos());
        // Strictly monotonically decreasing X (never stalls, never steps backwards).
        for (int i = 1; i < ray.airCells().size(); i++) {
            BlockCoord prev = ray.airCells().get(i - 1);
            BlockCoord curr = ray.airCells().get(i);
            assertTrue(curr.x() < prev.x(),
                    "Ray stalled or stepped backwards: " + prev + " -> " + curr);
            assertEquals(22, curr.y());
            assertEquals(5, curr.z());
        }
    }

    @Test
    void unloadedChunkBoundaryTerminatesCleanlyWithoutEnteringUnloadedCell() {
        RayResult ray = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                1.0, 0.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> false,
                c -> c.x() < 16
        );
        assertFalse(ray.hitOpaque());
        assertFalse(ray.isEmpty());
        assertTrue(ray.airCells().stream().allMatch(c -> c.x() < 16));
        assertEquals(new BlockCoord(15, 22, 0), ray.airCells().getLast());
        assertEquals(new BlockCoord(12, 22, 0), ray.impactPos());

        // Short unloaded boundary clamps impact inside loaded area
        RayResult shortBoundary = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                1.0, 0.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> false,
                c -> c.x() < 7
        );
        assertFalse(shortBoundary.hitOpaque());
        assertEquals(new BlockCoord(6, 22, 0), shortBoundary.impactPos());

        // Starting inside an unloaded chunk returns empty without querying isOpaque
        RayResult startUnloaded = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                1.0, 0.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> {
                    throw new AssertionError("isOpaque must not be called for unloaded cell " + c);
                },
                c -> false
        );
        assertTrue(startUnloaded.isEmpty());
        assertFalse(startUnloaded.hitOpaque());
    }

    @Test
    void zeroLengthDirectionReturnsEmptyWithoutThrowing() {
        RayResult zero = FlashlightDda.trace(
                5.0, 22.0, 5.0,
                0.0, 0.0, 0.0,
                FlashlightDda.DEFAULT_MAX_DISTANCE,
                c -> false,
                c -> true
        );
        assertTrue(zero.isEmpty());
        assertNull(zero.nearPos());
        assertNull(zero.impactPos());
        assertFalse(zero.hitOpaque());
    }

    @Test
    void maxDistanceNeverReturnsPositionsBeyond25Blocks() {
        double maxDist = 25.0;
        double[][] directions = {
                {1.0, 0.0, 0.0},
                {-1.0, 0.0, 0.0},
                {0.0, 1.0, 0.0},
                {0.0, -1.0, 0.0},
                {0.0, 0.0, 1.0},
                {0.0, 0.0, -1.0},
                {1.0, 1.0, 1.0},
                {-3.0, 2.0, 4.0},
                {100.0, 0.0, 0.0}
        };
        double eyeX = 5.0;
        double eyeY = 22.0;
        double eyeZ = 5.0;

        for (double[] d : directions) {
            RayResult ray = FlashlightDda.trace(
                    eyeX, eyeY, eyeZ,
                    d[0], d[1], d[2],
                    maxDist,
                    c -> false,
                    c -> true
            );
            assertFalse(ray.isEmpty());
            for (BlockCoord c : ray.airCells()) {
                double dist = Math.sqrt(
                        Math.pow(c.x() - eyeX, 2)
                                + Math.pow(c.y() - eyeY, 2)
                                + Math.pow(c.z() - eyeZ, 2)
                );
                assertTrue(dist <= maxDist + 1e-6,
                        "Cell " + c + " exceeded maxDist=" + maxDist + " (dist=" + dist + ") for dir=("
                                + d[0] + "," + d[1] + "," + d[2] + ")");
            }
        }
    }

    @Test
    void selectImpactCellStepsBackOverFixtureLeasesAndReturnsNullWhenAllLeased() {
        BlockCoord c0 = new BlockCoord(0, 22, 0);
        BlockCoord c1 = new BlockCoord(1, 22, 0);
        BlockCoord c2 = new BlockCoord(2, 22, 0);
        RayResult ray = new RayResult(List.of(c0, c1, c2), c1, c2, true);

        // No fixture lease -> keeps preferred impact cell
        assertEquals(c2, FlashlightManager.selectImpactCell(ray, c -> false));

        // Preferred impact leased by fixture -> steps back to c1
        assertEquals(c1, FlashlightManager.selectImpactCell(ray, Set.of(c2)::contains));

        // Last two cells leased -> steps back to c0
        assertEquals(c0, FlashlightManager.selectImpactCell(ray, Set.of(c2, c1)::contains));

        // All cells leased -> returns null
        assertNull(FlashlightManager.selectImpactCell(ray, c -> true));

        // Empty ray -> returns null
        assertNull(FlashlightManager.selectImpactCell(RayResult.EMPTY, c -> false));
    }

    @Test
    void negativeAxisReachesWallAtDistance25SymmetricallyWithPositiveAxis() {
        double maxDist = 25.0;

        RayResult plusX = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                1.0, 0.0, 0.0,
                maxDist,
                c -> c.x() == 25,
                c -> true
        );
        assertTrue(plusX.hitOpaque());
        assertEquals(new BlockCoord(24, 22, 0), plusX.impactPos());

        RayResult minusX = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                -1.0, 0.0, 0.0,
                maxDist,
                c -> c.x() == -25,
                c -> true
        );
        assertTrue(minusX.hitOpaque());
        assertEquals(new BlockCoord(-24, 22, 0), minusX.impactPos());

        RayResult plusY = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                0.0, 1.0, 0.0,
                maxDist,
                c -> c.y() == 47,
                c -> true
        );
        assertTrue(plusY.hitOpaque());
        assertEquals(new BlockCoord(0, 46, 0), plusY.impactPos());

        RayResult minusY = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                0.0, -1.0, 0.0,
                maxDist,
                c -> c.y() == -3,
                c -> true
        );
        assertTrue(minusY.hitOpaque());
        assertEquals(new BlockCoord(0, -2, 0), minusY.impactPos());

        RayResult plusZ = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                0.0, 0.0, 1.0,
                maxDist,
                c -> c.z() == 25,
                c -> true
        );
        assertTrue(plusZ.hitOpaque());
        assertEquals(new BlockCoord(0, 22, 24), plusZ.impactPos());

        RayResult minusZ = FlashlightDda.trace(
                0.5, 22.5, 0.5,
                0.0, 0.0, -1.0,
                maxDist,
                c -> c.z() == -25,
                c -> true
        );
        assertTrue(minusZ.hitOpaque());
        assertEquals(new BlockCoord(0, 22, -24), minusZ.impactPos());
    }

    @Test
    void shouldMaskSelfImpactOnlyWhenSingleFlashlightOwnerWinsAtLevel13() {
        assertTrue(FlashlightManager.shouldMaskSelfImpact(1, 13));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(2, 13));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(0, 13));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(1, 3));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(1, 11));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(1, 14));
        assertFalse(FlashlightManager.shouldMaskSelfImpact(1, 15));
    }
}
