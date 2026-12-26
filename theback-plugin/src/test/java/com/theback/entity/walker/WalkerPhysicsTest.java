package com.theback.entity.walker;

import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalkerPhysicsTest {
    private static final double EPS = 1.0e-6;

    @Test
    void all26RayDirectionsAreDistinctAndUnitLength() {
        List<Vector3d> rays = WalkerPhysics.getRayDirections();
        assertEquals(26, rays.size());

        Set<String> seen = new HashSet<>();
        for (Vector3d ray : rays) {
            assertEquals(1.0, ray.length(), EPS, "Ray must be unit length: " + ray);
            String key = String.format("%.6f,%.6f,%.6f", ray.x, ray.y, ray.z);
            assertTrue(seen.add(key), "Duplicate ray direction detected: " + ray);
        }
    }

    @Test
    void obstacleDirectlyInFrontRepelsFacingTargetAwayFromWall() {
        WalkerPhysics physics = new WalkerPhysics();
        Vector3d pos = new Vector3d(0.0, 0.0, 0.0);
        Vector3d target = new Vector3d(0.0, 0.0, 10.0);

        // Plane wall at z = 1.0 across the front.
        WalkerPhysics.RaycastProbe frontWallProbe = (start, end) -> {
            if (end.z > 1.0 && start.z < 1.0) {
                double t = (1.0 - start.z) / (end.z - start.z);
                return Optional.of(new Vector3d(
                        start.x + (end.x - start.x) * t,
                        start.y + (end.y - start.y) * t,
                        1.0
                ));
            }
            return Optional.empty();
        };

        Vector3d facing = physics.computeFacingTarget(pos, target, frontWallProbe);
        assertEquals(1.0, facing.length(), EPS);
        assertTrue(facing.z < 0.0, "Expected facing target to repel away from +Z wall, got " + facing);
    }

    @Test
    void wallToRightTiltsUpDirectionSmoothlyViaNlerp06() {
        WalkerPhysics physics = new WalkerPhysics();
        Vector3d initialUp = physics.getUpDirection();
        Quaterniond initialOrientation = physics.getUpOrientation().normalize();

        // Vertical wall at x = 2.0 (within TILTING_TEST_RANGE = 5.0).
        WalkerPhysics.RaycastProbe rightWallProbe = (start, end) -> {
            if (end.x > 2.0 && start.x < 2.0) {
                double t = (2.0 - start.x) / (end.x - start.x);
                return Optional.of(new Vector3d(
                        2.0,
                        start.y + (end.y - start.y) * t,
                        start.z + (end.z - start.z) * t
                ));
            }
            return Optional.empty();
        };

        Vector3d pos = new Vector3d(0.0, 0.0, 0.0);
        physics.updateUpDirection(pos, rightWallProbe);

        Vector3d afterFirst = physics.getUpDirection();
        // Expected target orientation points toward +X so negated up direction tilts toward -X.
        Quaterniond targetOrientation = new Quaterniond().identity().rotateY(Math.PI * 0.5).normalize();
        Quaterniond expectedOrientation = new Quaterniond(initialOrientation).nlerp(targetOrientation, 0.6).normalize();
        Vector3d expectedUp = expectedOrientation.transform(new Vector3d(0.0, 0.0, 1.0)).negate().normalize();

        assertEquals(expectedUp.x, afterFirst.x, EPS);
        assertEquals(expectedUp.y, afterFirst.y, EPS);
        assertEquals(expectedUp.z, afterFirst.z, EPS);
        assertTrue(afterFirst.x < initialUp.x, "Expected up vector to tilt left (-X) away from +X wall");
        assertTrue(afterFirst.x > -1.0 + 1.0e-3, "Expected smooth partial tilt (nlerp 0.6), not instant snap");
    }

    @Test
    void groundFanUsesExact8TransformedVectorsPlusBaseRay() {
        WalkerPhysics physics = new WalkerPhysics();
        // Non-trivial orientation so transformation is actually exercised.
        physics.setUpOrientation(new Quaterniond().rotateY(0.35).rotateX(-0.4).normalize());

        List<Vector3d> expectedLocal = List.of(
                new Vector3d(0.0, 1.0, -2.0).normalize(),
                new Vector3d(0.0, -1.0, -2.0).normalize(),
                new Vector3d(1.0, 0.0, -2.0).normalize(),
                new Vector3d(-1.0, 0.0, -2.0).normalize(),
                new Vector3d(-0.5, 0.5, -2.0).normalize(),
                new Vector3d(0.5, 0.5, -2.0).normalize(),
                new Vector3d(-0.5, -0.5, -2.0).normalize(),
                new Vector3d(0.5, -0.5, -2.0).normalize()
        );

        Vector3d limbOffset = new Vector3d(3.0, 5.0, -2.0);
        Vector3d upDir = physics.getUpDirection();
        Quaterniond upOri = physics.getUpOrientation().normalize();
        Vector3d expectedUpPoint = new Vector3d(limbOffset).fma(1.0, upDir);
        Vector3d expectedBaseEnd = new Vector3d(limbOffset).fma(-10.0, upDir);

        List<Vector3d> recordedStarts = new ArrayList<>();
        List<Vector3d> recordedEnds = new ArrayList<>();
        WalkerPhysics.RaycastProbe recordingProbe = (start, end) -> {
            recordedStarts.add(new Vector3d(start));
            recordedEnds.add(new Vector3d(end));
            return Optional.empty();
        };

        physics.findBestGroundHit(limbOffset, recordingProbe);

        assertEquals(9, recordedEnds.size(), "Expected exactly 1 base ray + 8 fan rays");
        assertVectorEquals(expectedUpPoint, recordedStarts.get(0));
        assertVectorEquals(expectedBaseEnd, recordedEnds.get(0));

        for (int i = 0; i < 8; i++) {
            Vector3d expectedDir = upOri.transform(new Vector3d(expectedLocal.get(i)));
            Vector3d expectedFanEnd = new Vector3d(expectedUpPoint).fma(-10.0, expectedDir);
            assertVectorEquals(expectedUpPoint, recordedStarts.get(i + 1));
            assertVectorEquals(expectedFanEnd, recordedEnds.get(i + 1));
        }
    }

    @Test
    void velocityScalesByDistTimes001AndClampsStrictlyBelow4() {
        WalkerPhysics physics = new WalkerPhysics();
        WalkerPhysics.RaycastProbe emptyProbe = (start, end) -> Optional.empty();
        Vector3d origin = new Vector3d(0.0, 0.0, 0.0);

        Vector3d nearTarget = new Vector3d(0.0, 0.0, 50.0);
        Vector3d nearVel = physics.stepToward(origin, nearTarget, emptyProbe);
        assertEquals(0.5, nearVel.length(), EPS, "50 * 0.01 must equal 0.5");
        assertTrue(nearVel.lengthSquared() < WalkerPhysics.SQUARED_MAX_VELOCITY);

        Vector3d farTarget = new Vector3d(0.0, 0.0, 1000.0);
        Vector3d farVel = physics.stepToward(origin, farTarget, emptyProbe);
        assertTrue(farVel.length() < WalkerPhysics.MAX_SPEED, "Velocity must stay strictly < 4.0, got " + farVel.length());
        assertTrue(farVel.lengthSquared() < WalkerPhysics.SQUARED_MAX_VELOCITY,
                "Velocity lengthSquared must stay strictly < 16.0, got " + farVel.lengthSquared());
    }

    @Test
    void restOffsetsSegmentLengthsRootQuaternionAndRollNeverNaN() {
        List<Vector3d> offsets = WalkerPhysics.getLegRestOffsets();
        assertEquals(6, offsets.size());
        assertVectorEquals(new Vector3d(2.984375, 0.0, 1.21875), offsets.get(0));
        assertVectorEquals(new Vector3d(-2.984375, 0.0, 1.21875), offsets.get(1));
        assertVectorEquals(new Vector3d(5.1875, 0.0, -1.25), offsets.get(2));
        assertVectorEquals(new Vector3d(-5.1875, 0.0, -1.25), offsets.get(3));
        assertVectorEquals(new Vector3d(3.875, 0.0, -3.875), offsets.get(4));
        assertVectorEquals(new Vector3d(-3.875, 0.0, -3.875), offsets.get(5));

        double[] frontSegs = {0.7, 0.93, 1.98, 1.92, 2.0};
        double[] backSegs = {0.7, 1.3, 2.1, 2.1, 1.98, 2.3};
        for (int i = 0; i < 2; i++) {
            assertArrayEquals(frontSegs, WalkerPhysics.getLegSegmentLengths(i), EPS);
            assertEquals(7.53, WalkerPhysics.getLegMaxLength(i), EPS);
        }
        for (int i = 2; i < 6; i++) {
            assertArrayEquals(backSegs, WalkerPhysics.getLegSegmentLengths(i), EPS);
            assertEquals(10.48, WalkerPhysics.getLegMaxLength(i), EPS);
        }

        float yawDeg = 37.5f;
        float pitchDeg = -18.25f;
        float rollDeg = 42.0f;
        Quaternionf actual = WalkerPhysics.computeRootBoneQuaternion(yawDeg, pitchDeg, rollDeg);
        Quaternionf expected = new Quaternionf()
                .rotateYXZ((float) -Math.toRadians(yawDeg), (float) -Math.toRadians(pitchDeg + 90.0), 0.0f)
                .rotateZ((float) -Math.toRadians(rollDeg));
        assertEquals(expected.x, actual.x, 1.0e-6f);
        assertEquals(expected.y, actual.y, 1.0e-6f);
        assertEquals(expected.z, actual.z, 1.0e-6f);
        assertEquals(expected.w, actual.w, 1.0e-6f);

        // Exercise extreme / parallel / antiparallel / unnormalized orientations for roll NaN safety.
        WalkerPhysics physics = new WalkerPhysics();
        Quaterniond[] extremes = {
                new Quaterniond(0.0, 0.0, 0.0, 1.0),
                new Quaterniond(1.0, 0.0, 0.0, 1.0),
                new Quaterniond(100.0, 0.0, 0.0, 0.0),
                new Quaterniond(0.0, 1.0, 0.0, 0.0),
                new Quaterniond(0.0, 0.0, 1.0, 0.0),
                new Quaterniond(0.7071067811865476, 0.0, 0.0, 0.7071067811865476),
                new Quaterniond(-0.7071067811865476, 0.0, 0.0, 0.7071067811865476),
                new Quaterniond(0.0, 0.0, 0.0, 0.0)
        };
        for (Quaterniond rot : extremes) {
            for (Quaterniond up : extremes) {
                physics.setRotation(rot);
                physics.setUpOrientation(up);
                double roll = physics.computeRollDeg();
                assertFalse(Double.isNaN(roll), "Roll must never be NaN for rot=" + rot + " up=" + up);
                assertTrue(Double.isFinite(roll), "Roll must be finite for rot=" + rot + " up=" + up);
            }
        }
    }

    @Test
    void findBestGroundHitPrefersCloserFanHitAndFallsBackWhenBaseMisses() {
        WalkerPhysics physics = new WalkerPhysics();
        Vector3d limbOffset = new Vector3d(0.0, 5.0, 0.0);
        Vector3d upDir = physics.getUpDirection();
        Vector3d baseEnd = new Vector3d(limbOffset).fma(-WalkerPhysics.GROUND_RAY_LENGTH, upDir);
        Vector3d baseHit = new Vector3d(limbOffset).fma(-2.0, upDir);
        Vector3d closeFanHit = new Vector3d(baseHit).add(0.2, 0.0, 0.0); // distSq = 0.04 < 0.5
        Vector3d farFanHit = new Vector3d(baseHit).add(2.0, 0.0, 0.0);   // distSq = 4.0 >= 0.5

        // Case 1: base hits, fan ray #1 hits closer than INITIAL_BASE_HIT_DISTANCE (0.5) -> selects fan hit
        int[] callIdx = {0};
        WalkerPhysics.RaycastProbe closerFanProbe = (start, end) -> {
            int idx = callIdx[0]++;
            if (idx == 0) {
                return Optional.of(new Vector3d(baseHit));
            }
            if (idx == 1) {
                return Optional.of(new Vector3d(closeFanHit));
            }
            if (idx == 2) {
                return Optional.of(new Vector3d(farFanHit));
            }
            return Optional.empty();
        };
        assertVectorEquals(closeFanHit, physics.findBestGroundHit(limbOffset, closerFanProbe));

        // Case 2: base misses, a fan ray hits -> falls back to fan hit instead of baseEnd
        Vector3d fallbackFanHit = new Vector3d(1.0, 0.0, 1.0);
        int[] missBaseIdx = {0};
        WalkerPhysics.RaycastProbe baseMissFanHitProbe = (start, end) -> {
            int idx = missBaseIdx[0]++;
            return idx == 3 ? Optional.of(new Vector3d(fallbackFanHit)) : Optional.empty();
        };
        assertVectorEquals(fallbackFanHit, physics.findBestGroundHit(limbOffset, baseMissFanHitProbe));

        // Case 3: all 9 rays miss -> falls back to baseEnd
        assertVectorEquals(baseEnd, physics.findBestGroundHit(limbOffset, (s, e) -> Optional.empty()));
    }

    @Test
    void updateUpDirectionSkipsWhenNoHitsOrOpposingHitsCancel() {
        WalkerPhysics physics = new WalkerPhysics();
        Quaterniond expectedInitial = physics.getUpOrientation();
        Vector3d pos = new Vector3d(0.0, 0.0, 0.0);

        // hitAmount == 0
        physics.updateUpDirection(pos, (start, end) -> Optional.empty());
        assertQuaternionEquals(expectedInitial, physics.getUpOrientation());

        // Symmetric room walls hit all 26 rays -> opposing directions cancel to ~0 (< 0.01)
        physics.updateUpDirection(pos, (start, end) -> Optional.of(new Vector3d(end)));
        assertQuaternionEquals(expectedInitial, physics.getUpOrientation());
    }

    @Test
    void computeRotatedLimbOffsetAddsStepInFrontWhenWalking() {
        WalkerPhysics physics = new WalkerPhysics();
        Vector3d entityPos = new Vector3d(10.0, 2.0, -5.0);
        Vector3d restOffset = WalkerPhysics.getLegRestOffset(0);
        double scale = 1.5;

        Vector3d idle = physics.computeRotatedLimbOffset(entityPos, restOffset, scale, false);
        Vector3d walking = physics.computeRotatedLimbOffset(entityPos, restOffset, scale, true);

        assertEquals(idle.x, walking.x, EPS);
        assertEquals(idle.y, walking.y, EPS);
        assertEquals(idle.z + WalkerPhysics.STEP_IN_FRONT * scale, walking.z, EPS);
    }

    @Test
    void initialPitchMatchesIdentityRotationAndHipOffsetsDifferFromRestOffsets() {
        WalkerPhysics physics = new WalkerPhysics();
        assertEquals(0.0, physics.getYawDeg(), EPS);
        assertEquals(-90.0, physics.getPitchDeg(), EPS);
        assertEquals(0.0, physics.getRollDeg(), EPS);

        Quaternionf initialRoot = WalkerPhysics.computeRootBoneQuaternion(
                (float) physics.getYawDeg(),
                (float) physics.getPitchDeg(),
                (float) physics.getRollDeg()
        );
        assertEquals(0.0f, initialRoot.x, 1.0e-6f);
        assertEquals(0.0f, initialRoot.y, 1.0e-6f);
        assertEquals(0.0f, initialRoot.z, 1.0e-6f);
        assertEquals(1.0f, initialRoot.w, 1.0e-6f);

        List<Vector3d> hips = WalkerPhysics.getLegHipOffsets();
        assertEquals(6, hips.size());
        assertVectorEquals(new Vector3d(0.15625, 0.4375, 0.296875), hips.get(0));
        assertVectorEquals(new Vector3d(-0.15625, 0.4375, 0.296875), hips.get(1));
        assertVectorEquals(new Vector3d(0.21875, 0.4375, 0.046875), hips.get(2));
        assertVectorEquals(new Vector3d(-0.21875, 0.4375, 0.046875), hips.get(3));
        assertVectorEquals(new Vector3d(0.15625, 0.4375, -0.265625), hips.get(4));
        assertVectorEquals(new Vector3d(-0.15625, 0.4375, -0.265625), hips.get(5));

        for (int i = 0; i < WalkerPhysics.LEG_COUNT; i++) {
            Vector3d hip = WalkerPhysics.getLegHipOffset(i);
            Vector3d rest = WalkerPhysics.getLegRestOffset(i);
            assertTrue(hip.distanceSquared(rest) > 1.0,
                    "Expected hip offset " + hip + " to be distinct from foot rest offset " + rest);
        }
    }

    @Test
    void walkerControllerLocksLegYawFrameAndSettlesFeetWhenStandingStill() {
        // C-4 regression: anchor & leg transforms stay locked at 0.0f so root does not double-rotate yaw.
        assertEquals(0.0f, WalkerController.ANCHOR_YAW, 1.0e-6f);
        assertEquals(0.0f, WalkerController.ANCHOR_PITCH, 1.0e-6f);
        assertEquals(0.0f, WalkerController.legTransformYawDeg(), 1.0e-6f);

        // Minor #1 regression: foot-step threshold tightens from 2.0 to 0.2 after 20 ticks standing still.
        assertEquals(WalkerPhysics.MAX_STEP_DISTANCE, WalkerController.maxStepDistance(0), EPS);
        assertEquals(WalkerPhysics.MAX_STEP_DISTANCE, WalkerController.maxStepDistance(WalkerPhysics.STAND_STILL_COUNTER - 1), EPS);
        assertEquals(WalkerPhysics.MAX_STANDING_STILL_DISTANCE, WalkerController.maxStepDistance(WalkerPhysics.STAND_STILL_COUNTER), EPS);
        assertEquals(WalkerPhysics.MAX_STANDING_STILL_DISTANCE, WalkerController.maxStepDistance(100), EPS);
    }

    private static void assertVectorEquals(Vector3d expected, Vector3d actual) {
        assertEquals(expected.x, actual.x, EPS, "x mismatch: expected " + expected + " actual " + actual);
        assertEquals(expected.y, actual.y, EPS, "y mismatch: expected " + expected + " actual " + actual);
        assertEquals(expected.z, actual.z, EPS, "z mismatch: expected " + expected + " actual " + actual);
    }

    private static void assertQuaternionEquals(Quaterniond expected, Quaterniond actual) {
        assertEquals(expected.x, actual.x, EPS, "qx mismatch: expected " + expected + " actual " + actual);
        assertEquals(expected.y, actual.y, EPS, "qy mismatch: expected " + expected + " actual " + actual);
        assertEquals(expected.z, actual.z, EPS, "qz mismatch: expected " + expected + " actual " + actual);
        assertEquals(expected.w, actual.w, EPS, "qw mismatch: expected " + expected + " actual " + actual);
    }
}
