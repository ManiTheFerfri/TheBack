package com.theback.entity.ik;

import com.theback.compat.svc.SvcBridge;
import org.bukkit.Location;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FabrikIkTest {
    private static final double LEN_TOLERANCE = 1.0e-5;

    private static void assertFinite(Vector3d v) {
        assertTrue(Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z),
                () -> "Expected finite vector, got " + v);
    }

    private static void assertFinite(Quaternionf q) {
        assertTrue(Float.isFinite(q.x) && Float.isFinite(q.y) && Float.isFinite(q.z) && Float.isFinite(q.w),
                () -> "Expected finite quaternion, got " + q);
    }

    private static void assertSegmentLengths(IKChain chain) {
        List<IKSegment> segments = chain.getSegments();
        for (int i = 0; i < segments.size(); i++) {
            IKSegment seg = segments.get(i);
            Vector3d next = (i + 1 < segments.size()) ? segments.get(i + 1).pos : chain.getEndJoint();
            assertFinite(seg.pos);
            assertFinite(next);
            double expected = seg.length * chain.getScale();
            double actual = seg.pos.distance(next);
            assertEquals(expected, actual, LEN_TOLERANCE,
                    "Segment " + i + " length mismatch");
        }
    }

    @Test
    void skinWalkerTargetReachingReachableConvergesWithUpwardKnee() {
        TargetReachingIKChain chain = new TargetReachingIKChain(0.65, 0.9, 1.1, 0.9);
        assertEquals(3.55, chain.getMaxLength(), 1.0e-9);

        Vector3d base = new Vector3d(0.0, 0.0, 0.0);
        Vector3d target = new Vector3d(2.0, -1.0, 1.5);

        chain.solve(target, base);

        assertTrue(chain.getLastIterationCount() <= IKChain.MAX_ITERATIONS);
        assertTrue(chain.getEndJoint().distance(target) < IKChain.TOLERANCE,
                () -> "End joint distance " + chain.getEndJoint().distance(target));
        assertEquals(0.0, chain.getFirst().pos.distance(base), LEN_TOLERANCE);
        assertTrue(chain.get(1).pos.y > base.y,
                () -> "Expected knee joint seg[1].y > base.y, got " + chain.get(1).pos.y);
        assertSegmentLengths(chain);
    }

    @Test
    void skinWalkerTargetReachingUnreachableStopsAfterOneIterationAndExtends() {
        TargetReachingIKChain chain = new TargetReachingIKChain(0.65, 0.9, 1.1, 0.9);
        Vector3d base = new Vector3d(0.0, 0.0, 0.0);
        Vector3d target = new Vector3d(10.0, 0.0, 0.0);

        chain.solve(target, base);

        assertEquals(1, chain.getLastIterationCount());
        assertFinite(chain.getEndJoint());
        assertEquals(3.55, chain.getEndJoint().distance(base), 0.02);
        assertSegmentLengths(chain);
    }

    @Test
    void skinWalkerTargetReachingZeroLengthTargetHasNoNaN() {
        TargetReachingIKChain chain = new TargetReachingIKChain(0.65, 0.9, 1.1, 0.9);
        Vector3d base = new Vector3d(1.0, 2.0, 3.0);

        chain.solve(new Vector3d(base), base);

        assertFinite(chain.getEndJoint());
        assertSegmentLengths(chain);
    }

    @Test
    void walkerBendReachingFrontAndRearUprightAndCeiling() {
        double[] frontLengths = {0.7, 0.93, 1.98, 1.92, 2.0};
        double[] rearLengths = {0.7, 1.3, 2.1, 2.1, 1.98, 2.3};

        // Upright front
        BendReachingIKChain frontUp = new BendReachingIKChain(frontLengths);
        assertEquals(7.53, frontUp.getMaxLength(), 1.0e-9);
        Vector3d base = new Vector3d(0.0, 0.0, 0.0);
        Vector3d frontTarget = new Vector3d(3.5, -2.0, 2.0);
        frontUp.solve(frontTarget, base);
        assertTrue(frontUp.getLastIterationCount() <= IKChain.MAX_ITERATIONS);
        assertTrue(frontUp.getEndJoint().distance(frontTarget) < IKChain.TOLERANCE);
        assertTrue(frontUp.get(1).pos.y > base.y);
        assertSegmentLengths(frontUp);

        // Upright rear at y = -3.0: matches upstream BendReachingIKChain formula verbatim
        // ((target - base) + up * 3.0 is flat in y, so seg[1] pulls slightly below base while
        // upper joint seg[2] bends upward toward upDirection).
        BendReachingIKChain rearUp = new BendReachingIKChain(rearLengths);
        assertEquals(10.48, rearUp.getMaxLength(), 1.0e-9);
        Vector3d rearTarget = new Vector3d(-4.0, -3.0, -3.5);
        rearUp.solve(rearTarget, base);
        assertTrue(rearUp.getLastIterationCount() <= IKChain.MAX_ITERATIONS);
        assertTrue(rearUp.getEndJoint().distance(rearTarget) < IKChain.TOLERANCE);
        assertTrue(rearUp.get(1).pos.y < base.y,
                () -> "Expected upstream flat-bias rear seg[1].y < base.y at y=-3.0, got " + rearUp.get(1).pos.y);
        assertTrue(rearUp.get(2).pos.y > base.y,
                () -> "Expected rear upper knee seg[2].y > base.y, got " + rearUp.get(2).pos.y);
        assertSegmentLengths(rearUp);

        // Upright rear at y = -2.0: converges with upward arch at seg[2] (seg[1] remains slightly below base).
        BendReachingIKChain rearUpMid = new BendReachingIKChain(rearLengths);
        Vector3d rearTargetMid = new Vector3d(-4.0, -2.0, -3.5);
        rearUpMid.solve(rearTargetMid, base);
        assertTrue(rearUpMid.getLastIterationCount() <= IKChain.MAX_ITERATIONS);
        assertTrue(rearUpMid.getEndJoint().distance(rearTargetMid) < IKChain.TOLERANCE);
        assertTrue(rearUpMid.get(2).pos.y > base.y,
                () -> "Expected rear upper knee seg[2].y > base.y at y=-2.0, got " + rearUpMid.get(2).pos.y);
        assertSegmentLengths(rearUpMid);

        // Upside-down ceiling front
        BendReachingIKChain frontCeiling = new BendReachingIKChain(new Vector3d(0.0, -1.0, 0.0), frontLengths);
        Vector3d ceilingFrontTarget = new Vector3d(3.5, 2.0, 2.0);
        frontCeiling.solve(ceilingFrontTarget, base);
        assertTrue(frontCeiling.getLastIterationCount() <= IKChain.MAX_ITERATIONS);
        assertTrue(frontCeiling.getEndJoint().distance(ceilingFrontTarget) < IKChain.TOLERANCE);
        assertTrue(frontCeiling.get(1).pos.y < base.y,
                () -> "Expected ceiling knee seg[1].y < base.y, got " + frontCeiling.get(1).pos.y);
        assertSegmentLengths(frontCeiling);

        // Upside-down ceiling rear (mirror of upright rear: seg[2].y < base.y)
        BendReachingIKChain rearCeiling = new BendReachingIKChain(new Vector3d(0.0, -1.0, 0.0), rearLengths);
        Vector3d ceilingRearTarget = new Vector3d(-4.0, 3.0, -3.5);
        rearCeiling.solve(ceilingRearTarget, base);
        assertTrue(rearCeiling.getLastIterationCount() <= IKChain.MAX_ITERATIONS);
        assertTrue(rearCeiling.getEndJoint().distance(ceilingRearTarget) < IKChain.TOLERANCE);
        assertTrue(rearCeiling.get(2).pos.y < base.y,
                () -> "Expected ceiling rear upper knee seg[2].y < base.y, got " + rearCeiling.get(2).pos.y);
        assertSegmentLengths(rearCeiling);
    }

    @Test
    void ikChainValidationStaleBaseScaleAndDegenerateBend() {
        // Segment length and scale validation (L2)
        assertThrows(IllegalArgumentException.class, () -> new IKSegment(-0.1));
        assertThrows(IllegalArgumentException.class, () -> new IKSegment(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new IKSegment(Double.POSITIVE_INFINITY));

        IKChain plain = new IKChain(1.0, 1.0);
        assertThrows(IllegalArgumentException.class, () -> plain.setScale(0.0));
        assertThrows(IllegalArgumentException.class, () -> plain.setScale(-1.0));
        assertThrows(IllegalArgumentException.class, () -> plain.setScale(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> plain.setScale(Double.POSITIVE_INFINITY));

        // Plain IKChain.solve must not use stale segments[0].pos for isTargetTooFar (L1)
        // Seed segment[1] off-axis so 2-segment FABRIK is not in a 1D collinear singularity.
        plain.getFirst().move(new Vector3d(100.0, 0.0, 0.0));
        plain.get(1).move(new Vector3d(0.0, 1.0, 0.0));
        Vector3d base = new Vector3d(0.0, 0.0, 0.0);
        Vector3d reachable = new Vector3d(1.5, 0.5, 0.0);
        plain.solve(reachable, base);
        assertTrue(plain.getEndJoint().distance(reachable) < IKChain.TOLERANCE);
        assertEquals(0.0, plain.getFirst().pos.distance(base), LEN_TOLERANCE);
        assertSegmentLengths(plain);

        // Non-unit scales (0.5 and 2.0) on TargetReachingIKChain and BendReachingIKChain
        for (double scale : new double[]{0.5, 2.0}) {
            TargetReachingIKChain targetChain = new TargetReachingIKChain(0.65, 0.9, 1.1, 0.9);
            targetChain.setScale(scale);
            Vector3d scaledTarget = new Vector3d(2.0 * scale, -1.0 * scale, 1.5 * scale);
            targetChain.solve(scaledTarget, base);
            assertTrue(targetChain.getEndJoint().distance(scaledTarget) < IKChain.TOLERANCE);
            assertSegmentLengths(targetChain);

            BendReachingIKChain bendChain = new BendReachingIKChain(0.7, 0.93, 1.98, 1.92, 2.0);
            bendChain.setScale(scale);
            Vector3d scaledBendTarget = new Vector3d(3.5 * scale, -2.0 * scale, 2.0 * scale);
            bendChain.solve(scaledBendTarget, base);
            assertTrue(bendChain.getEndJoint().distance(scaledBendTarget) < IKChain.TOLERANCE);
            assertSegmentLengths(bendChain);
        }

        // BendReachingIKChain coincident target == base and zero-length upDirection
        BendReachingIKChain degenerate = new BendReachingIKChain(new Vector3d(0.0, 0.0, 0.0), 0.7, 0.93, 1.98);
        assertEquals(new Vector3d(0.0, 1.0, 0.0), degenerate.getUpDirection());
        Vector3d origin = new Vector3d(2.0, 3.0, -1.0);
        degenerate.solve(new Vector3d(origin), origin);
        assertFinite(degenerate.getEndJoint());
        assertSegmentLengths(degenerate);
    }

    @Test
    void collinearReachableTargetsConvergeForBendAndTargetReachingChains() {
        Vector3d base = new Vector3d(0.0, 0.0, 0.0);

        BendReachingIKChain bendChain = new BendReachingIKChain(0.7, 0.93, 1.98, 1.92, 2.0);
        Vector3d bendTarget = new Vector3d(0.0, -1.0, 0.0);
        bendChain.solve(bendTarget, base);
        assertTrue(bendChain.getEndJoint().distance(bendTarget) <= IKChain.TOLERANCE,
                () -> "BendReachingIKChain collinear distance " + bendChain.getEndJoint().distance(bendTarget));
        assertSegmentLengths(bendChain);

        TargetReachingIKChain targetChain = new TargetReachingIKChain(0.65, 0.9, 1.1, 0.9);
        Vector3d target = new Vector3d(0.0, 1.0, 1.0);
        targetChain.solve(target, base);
        assertTrue(targetChain.getEndJoint().distance(target) <= IKChain.TOLERANCE,
                () -> "TargetReachingIKChain collinear distance " + targetChain.getEndJoint().distance(target));
        assertSegmentLengths(targetChain);
    }

    @Test
    void serverLimbParabolaTimingOnStepAdjacentLockAndTeleportSnap() {
        // Pure parabola sampling
        Vector3d oldTarget = new Vector3d(0.0, 1.0, 0.0);
        Vector3d newTarget = new Vector3d(2.0, 2.0, 4.0);
        Vector3d atZero = ServerLimb.sampleStepPosition(oldTarget, newTarget, 0.0, ServerLimb.DEFAULT_PARABOLA_STRENGTH);
        assertEquals(0.0, atZero.distance(oldTarget), 1.0e-9);

        Vector3d atHalf = ServerLimb.sampleStepPosition(oldTarget, newTarget, 0.5, ServerLimb.DEFAULT_PARABOLA_STRENGTH);
        double yOff = newTarget.y - oldTarget.y;
        assertEquals(1.0, atHalf.x, 1.0e-9);
        assertEquals(oldTarget.y + yOff * 0.5 + 0.5, atHalf.y, 1.0e-9);
        assertEquals(2.0, atHalf.z, 1.0e-9);

        Vector3d atOne = ServerLimb.sampleStepPosition(oldTarget, newTarget, 1.0, ServerLimb.DEFAULT_PARABOLA_STRENGTH);
        assertEquals(0.0, atOne.distance(newTarget), 1.0e-9);

        // Adjacent indices check for quadruped, hexapod, and invalid inputs
        assertArrayEquals(new int[]{2, 1}, ServerLimb.adjacentIndices(0, 4));
        assertArrayEquals(new int[]{3, 0}, ServerLimb.adjacentIndices(1, 4));
        assertArrayEquals(new int[]{0, 3}, ServerLimb.adjacentIndices(2, 4));
        assertArrayEquals(new int[]{1, 2}, ServerLimb.adjacentIndices(3, 4));
        assertArrayEquals(new int[]{0, 4, 3}, ServerLimb.adjacentIndices(2, 6));
        assertArrayEquals(new int[]{3, 4}, ServerLimb.adjacentIndices(5, 6));
        assertArrayEquals(new int[0], ServerLimb.adjacentIndices(-1, 4));
        assertArrayEquals(new int[0], ServerLimb.adjacentIndices(4, 4));
        assertArrayEquals(new int[0], ServerLimb.adjacentIndices(0, 0));

        // 4-tick completion + adjacent lock
        AtomicInteger leg0Steps = new AtomicInteger();
        AtomicInteger leg1Steps = new AtomicInteger();
        AtomicInteger leg2Steps = new AtomicInteger();
        AtomicInteger leg3Steps = new AtomicInteger();

        ServerLimb leg0 = new ServerLimb(new Vector3d(-1, 0, 1), leg0Steps::incrementAndGet);
        ServerLimb leg1 = new ServerLimb(new Vector3d(1, 0, 1), leg1Steps::incrementAndGet);
        ServerLimb leg2 = new ServerLimb(new Vector3d(-1, 0, -1), leg2Steps::incrementAndGet);
        ServerLimb leg3 = new ServerLimb(new Vector3d(1, 0, -1), leg3Steps::incrementAndGet);

        List<ServerLimb> limbs = List.of(leg0, leg1, leg2, leg3);
        for (ServerLimb limb : limbs) {
            limb.set(new Vector3d(0, 0, 0));
            limb.setTarget(new Vector3d(1, 0, 0));
        }

        double maxLength = 3.55;
        // Tick 1: leg0 starts (t=0.0->0.3), blocks leg1 and leg2, allows leg3 (t=0.0->0.3)
        leg0.tick(limbs, 0, 1.0, maxLength);
        assertTrue(leg0.isStepping());
        assertFalse(leg0.isGrounded());

        leg1.tick(limbs, 1, 1.0, maxLength);
        leg2.tick(limbs, 2, 1.0, maxLength);
        leg3.tick(limbs, 3, 1.0, maxLength);

        assertFalse(leg1.isStepping(), "leg1 must be blocked while adjacent leg0 steps");
        assertFalse(leg2.isStepping(), "leg2 must be blocked while adjacent leg0 steps");
        assertTrue(leg3.isStepping(), "diagonal leg3 must be allowed while leg0 steps");

        // Ticks 2, 3, 4: complete in 4 total ticks (0.3, 0.6, 0.9, 1.2 >= 1.0)
        for (int tick = 2; tick <= 3; tick++) {
            leg0.tick(limbs, 0, 1.0, maxLength);
            leg3.tick(limbs, 3, 1.0, maxLength);
            assertEquals(0, leg0Steps.get(), "onStep must not fire before tick 4");
            assertEquals(0, leg3Steps.get(), "onStep must not fire before tick 4");
        }
        leg0.tick(limbs, 0, 1.0, maxLength);
        leg3.tick(limbs, 3, 1.0, maxLength);

        assertTrue(leg0.isGrounded());
        assertTrue(leg3.isGrounded());
        assertEquals(0.0, leg0.getPos().distance(new Vector3d(1, 0, 0)), 1.0e-9);
        assertEquals(1, leg0Steps.get());
        assertEquals(1, leg3Steps.get());

        // Extra tick must not re-fire onStep
        leg0.tick(limbs, 0, 1.0, maxLength);
        assertEquals(1, leg0Steps.get());

        // Teleport snap when distance >= 5 * scale * maxLength (must not fire onStep)
        AtomicInteger snapSteps = new AtomicInteger();
        ServerLimb snapLimb = new ServerLimb(new Vector3d(), snapSteps::incrementAndGet);
        snapLimb.set(new Vector3d(0, 0, 0));
        double snapScale = 0.5;
        Vector3d belowSnapTarget = new Vector3d(5.0 * snapScale * maxLength - 0.5, 0, 0);
        snapLimb.setTarget(belowSnapTarget);
        snapLimb.tick(null, 0, snapScale, maxLength);
        assertTrue(snapLimb.isStepping(), "allLimbs == null must allow stepping below scaled snap threshold");

        snapLimb.set(new Vector3d(0, 0, 0));
        Vector3d farTarget = new Vector3d(5.0 * snapScale * maxLength, 0, 0);
        snapLimb.setTarget(farTarget);
        snapLimb.tick(List.of(snapLimb), 0, snapScale, maxLength);
        assertTrue(snapLimb.isGrounded());
        assertEquals(0.0, snapLimb.getPos().distance(farTarget), 1.0e-9);
        assertEquals(0, snapSteps.get(), "teleport snap must not fire onStep");

        // Scaled 2.0 snap threshold check: distance 5 * 1.0 * maxLength does not snap at scale 2.0
        snapLimb.set(new Vector3d(0, 0, 0));
        Vector3d midTarget = new Vector3d(5.0 * maxLength, 0, 0);
        snapLimb.setTarget(midTarget);
        snapLimb.tick(List.of(snapLimb), 0, 2.0, maxLength);
        assertTrue(snapLimb.isStepping(), "scale 2.0 doubles snap threshold");

        // Micro-jitter < ARRIVAL_EPSILON snaps cleanly without firing onStep
        AtomicInteger jitterSteps = new AtomicInteger();
        ServerLimb jitterLimb = new ServerLimb(new Vector3d(), jitterSteps::incrementAndGet);
        jitterLimb.set(new Vector3d(0, 0, 0));
        Vector3d jitterTarget = new Vector3d(ServerLimb.ARRIVAL_EPSILON * 0.5, 0, 0);
        jitterLimb.setTarget(jitterTarget);
        jitterLimb.tick(List.of(jitterLimb), 0, 1.0, maxLength);
        assertTrue(jitterLimb.isGrounded());
        assertEquals(0.0, jitterLimb.getPos().distance(jitterTarget), 1.0e-9);
        assertEquals(0, jitterSteps.get(), "micro-jitter < 0.01 must not fire onStep");
    }

    @Test
    void boneTransformMathGuardsAndRotations() {
        // Antiparallel (0, 0, -1) -> clean 180 deg around +Y, zero NaN
        Quaternionf anti = BoneTransformMath.rotationBetweenZAndDir(
                new Vector3d(0, 0, 0),
                new Vector3d(0, 0, -1)
        );
        assertFinite(anti);
        assertEquals(1.0f, (float) Math.sqrt(anti.lengthSquared()), 1.0e-5f);
        Vector3f rotated = anti.transform(new Vector3f(0, 0, 1));
        assertEquals(0.0f, rotated.x, 1.0e-5f);
        assertEquals(0.0f, rotated.y, 1.0e-5f);
        assertEquals(-1.0f, rotated.z, 1.0e-5f);

        // Identity (0, 0, 1)
        Quaternionf ident = BoneTransformMath.rotationBetweenZAndDir(
                new Vector3d(0, 0, 0),
                new Vector3d(0, 0, 1)
        );
        assertFinite(ident);
        assertEquals(0.0f, ident.x, 1.0e-6f);
        assertEquals(0.0f, ident.y, 1.0e-6f);
        assertEquals(0.0f, ident.z, 1.0e-6f);
        assertEquals(1.0f, ident.w, 1.0e-6f);

        // Zero-length (0, 0, 0)
        Quaternionf zero = BoneTransformMath.rotationBetweenZAndDir(
                new Vector3d(5, 5, 5),
                new Vector3d(5, 5, 5)
        );
        assertFinite(zero);
        assertEquals(1.0f, zero.w, 1.0e-6f);

        // Near-antiparallel inside and just outside PARALLEL_DOT threshold
        Vector3d nearAntiInside = new Vector3d(0.0, 1.0e-4, -1.0);
        Quaternionf nearAntiQ1 = BoneTransformMath.rotationBetweenZAndDir(new Vector3d(), nearAntiInside);
        assertFinite(nearAntiQ1);
        assertEquals(1.0f, (float) Math.sqrt(nearAntiQ1.lengthSquared()), 1.0e-5f);
        Vector3f rot1 = nearAntiQ1.transform(new Vector3f(0, 0, 1));
        assertEquals(-1.0f, rot1.z, 1.0e-3f);

        Vector3d nearAntiOutside = new Vector3d(0.0, 1.0e-3, -1.0);
        Quaternionf nearAntiQ2 = BoneTransformMath.rotationBetweenZAndDir(new Vector3d(), nearAntiOutside);
        assertFinite(nearAntiQ2);
        assertEquals(1.0f, (float) Math.sqrt(nearAntiQ2.lengthSquared()), 1.0e-5f);
        Vector3f rot2 = nearAntiQ2.transform(new Vector3f(0, 0, 1));
        assertEquals(-1.0f, rot2.z, 1.0e-3f);

        // worldToLocal: yaw 180 -> angle 0 (pure translation)
        Vector3d localNoRot = BoneTransformMath.worldToLocal(
                new Vector3d(12, 5, 13),
                new Vector3d(10, 5, 10),
                180.0f
        );
        assertEquals(2.0, localNoRot.x, 1.0e-6);
        assertEquals(0.0, localNoRot.y, 1.0e-6);
        assertEquals(3.0, localNoRot.z, 1.0e-6);

        // worldToLocal: yaw 0 -> angle -180 (negates X and Z)
        Vector3d localFlip = BoneTransformMath.worldToLocal(
                new Vector3d(12, 5, 13),
                new Vector3d(10, 5, 10),
                0.0f
        );
        assertEquals(-2.0, localFlip.x, 1.0e-6);
        assertEquals(0.0, localFlip.y, 1.0e-6);
        assertEquals(-3.0, localFlip.z, 1.0e-6);

        // worldToLocal: non-cardinal yaw 90 -> angle -90: (x, y, z) -> (-z, y, x)
        Vector3d local90 = BoneTransformMath.worldToLocal(
                new Vector3d(12, 5, 13),
                new Vector3d(10, 5, 10),
                90.0f
        );
        assertEquals(-3.0, local90.x, 1.0e-6);
        assertEquals(0.0, local90.y, 1.0e-6);
        assertEquals(2.0, local90.z, 1.0e-6);

        // worldToLocal: non-cardinal yaw -45 -> angle -225 (+135): (1, 0, 0) -> (-sqrt(2)/2, 0, -sqrt(2)/2)
        Vector3d localNeg45 = BoneTransformMath.worldToLocal(
                new Vector3d(1, 0, 0),
                new Vector3d(0, 0, 0),
                -45.0f
        );
        double invSqrt2 = Math.sqrt(0.5);
        assertEquals(-invSqrt2, localNeg45.x, 1.0e-6);
        assertEquals(0.0, localNeg45.y, 1.0e-6);
        assertEquals(-invSqrt2, localNeg45.z, 1.0e-6);

        // computeBoneTransform without and with facing
        BoneTransformMath.BoneTransform noFacing = BoneTransformMath.computeBoneTransform(
                new Vector3d(12, 5, 13),
                null,
                new Vector3d(10, 5, 10),
                180.0f
        );
        assertEquals(2.0f, noFacing.localPos().x, 1.0e-5f);
        assertEquals(1.0f, noFacing.localRot().w, 1.0e-5f);

        BoneTransformMath.BoneTransform facingBack = BoneTransformMath.computeBoneTransform(
                new Vector3d(0, 0, 0),
                new Vector3d(0, 0, -1),
                new Vector3d(0, 0, 0),
                180.0f
        );
        assertFinite(facingBack.localRot());
        Vector3f backDir = facingBack.localRot().transform(new Vector3f(0, 0, 1));
        assertEquals(-1.0f, backDir.z, 1.0e-5f);
    }

    @Test
    void svcBridgeNoopAndDelegatingHotSwap() {
        UUID playerId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();

        SvcBridge.NoopSvcBridge noop = new SvcBridge.NoopSvcBridge();
        assertFalse(noop.isAvailable());
        assertEquals(0.0, noop.getSpeakingTime(playerId));
        assertFalse(noop.isSpeaking(playerId));
        noop.setMuted(playerId, true);
        noop.playClipAt(playerId, null, true);
        noop.stopChannel(entityId);

        SvcBridge.DelegatingSvcBridge delegating = new SvcBridge.DelegatingSvcBridge();
        assertSame(SvcBridge.NOOP, delegating.getDelegate());
        assertInstanceOf(SvcBridge.NoopSvcBridge.class, delegating.getDelegate());
        assertFalse(delegating.isAvailable());

        AtomicReference<String> lastCall = new AtomicReference<>();
        SvcBridge fake = new SvcBridge() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double getSpeakingTime(UUID id) {
                return 1.25;
            }

            @Override
            public boolean isSpeaking(UUID id) {
                return true;
            }

            @Override
            public void setMuted(UUID id, boolean muted) {
                lastCall.set("mute:" + id + ":" + muted);
            }

            @Override
            public void playClipAt(UUID capturedPlayer, Location pos, boolean trueForm) {
                lastCall.set("play:" + capturedPlayer + ":" + trueForm);
            }

            @Override
            public void stopChannel(UUID id) {
                lastCall.set("stop:" + id);
            }
        };

        delegating.setDelegate(fake);
        assertTrue(delegating.isAvailable());
        assertEquals(1.25, delegating.getSpeakingTime(playerId));
        assertTrue(delegating.isSpeaking(playerId));
        delegating.setMuted(playerId, true);
        assertEquals("mute:" + playerId + ":true", lastCall.get());
        delegating.playClipAt(playerId, null, true);
        assertEquals("play:" + playerId + ":true", lastCall.get());
        delegating.stopChannel(entityId);
        assertEquals("stop:" + entityId, lastCall.get());

        // Reject null and self-delegation; clearDelegate resets safely to shared NOOP singleton
        assertThrows(NullPointerException.class, () -> delegating.setDelegate(null));
        assertThrows(IllegalArgumentException.class, () -> delegating.setDelegate(delegating));
        assertTrue(delegating.isAvailable());

        delegating.clearDelegate();
        assertSame(SvcBridge.NOOP, delegating.getDelegate());
        assertFalse(delegating.isAvailable());
        assertEquals(0.0, delegating.getSpeakingTime(playerId));
    }
}
