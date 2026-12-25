package com.theback.entity.ik;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Pure-math FABRIK (Forward And Backward Reaching Inverse Kinematics) chain solver.
 * Guards degenerate zero-length vectors so {@code NaN} never propagates.
 */
public class IKChain {
    public static final int MAX_ITERATIONS = 10;
    public static final double TOLERANCE = 0.01;
    protected static final double EPSILON_SQ = 1.0e-12;
    private static final double COLLINEAR_EPS = 1.0e-4;
    private static final double COLLINEAR_BEND_FACTOR = 0.25;
    private static final Vector3d FALLBACK_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3d FALLBACK_ALT_AXIS = new Vector3d(1.0, 0.0, 0.0);

    protected final List<IKSegment> segments;
    protected Vector3d endJoint = new Vector3d();
    protected final double maxLength;
    protected double scale = 1.0;
    private int lastIterationCount;

    public IKChain(double... lengths) {
        if (lengths == null || lengths.length == 0) {
            throw new IllegalArgumentException("IKChain requires at least one segment length");
        }
        this.segments = new ArrayList<>(lengths.length);
        double total = 0.0;
        for (double length : lengths) {
            this.segments.add(new IKSegment(length));
            total += length;
        }
        this.maxLength = total;
    }

    public IKChain(IKSegment... segments) {
        if (segments == null || segments.length == 0) {
            throw new IllegalArgumentException("IKChain requires at least one segment");
        }
        this.segments = new ArrayList<>(segments.length);
        double total = 0.0;
        for (IKSegment segment : segments) {
            Objects.requireNonNull(segment, "segment");
            this.segments.add(segment);
            total += segment.length;
        }
        this.maxLength = total;
    }

    public IKChain(List<IKSegment> segments) {
        if (segments == null || segments.isEmpty()) {
            throw new IllegalArgumentException("IKChain requires at least one segment");
        }
        this.segments = new ArrayList<>(segments.size());
        double total = 0.0;
        for (IKSegment segment : segments) {
            Objects.requireNonNull(segment, "segment");
            this.segments.add(segment);
            total += segment.length;
        }
        this.maxLength = total;
    }

    public void solve(Vector3d target, Vector3d base) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(base, "base");

        this.getFirst().move(base);
        this.lastIterationCount = 0;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
            this.lastIterationCount++;
            if (this.isTargetTooFar(target)) {
                this.extendFully(target, base);
                break;
            }

            if (iteration == 0) {
                this.perturbIfCollinear(target, base);
            }
            this.iterate(target, base);

            if (this.areStoppingConditionsMet(target)) {
                break;
            }
        }
    }

    public void iterate(Vector3d target, Vector3d base) {
        this.getFirst().move(base);
        this.reachForwards(target);
        this.reachBackwards(base);
    }

    public void extendFully(Vector3d target, Vector3d base) {
        this.getFirst().move(base);

        Vector3d directionOfTarget = safeNormalize(
                target.x - base.x,
                target.y - base.y,
                target.z - base.z,
                FALLBACK_UP
        );

        for (int i = 1; i < this.segments.size(); i++) {
            IKSegment prev = this.segments.get(i - 1);
            IKSegment current = this.segments.get(i);
            double scaledLen = prev.length * this.scale;
            current.move(new Vector3d(prev.pos).fma(scaledLen, directionOfTarget));
        }

        IKSegment last = this.getLast();
        this.endJoint.set(last.pos).fma(last.length * this.scale, directionOfTarget);
    }

    public void reachForwards(Vector3d target) {
        this.endJoint.set(target);

        IKSegment last = this.getLast();
        last.move(this.moveSegment(last.pos, this.endJoint, last.length));

        for (int i = this.segments.size() - 1; i > 0; i--) {
            IKSegment current = this.segments.get(i);
            IKSegment prev = this.segments.get(i - 1);
            prev.move(this.moveSegment(prev.pos, current.pos, prev.length));
        }
    }

    public void reachBackwards(Vector3d base) {
        this.getFirst().move(base);

        for (int i = 0; i < this.segments.size() - 1; i++) {
            IKSegment current = this.segments.get(i);
            IKSegment next = this.segments.get(i + 1);
            next.move(this.moveSegment(next.pos, current.pos, current.length));
        }

        IKSegment last = this.getLast();
        this.endJoint.set(this.moveSegment(this.endJoint, last.pos, last.length));
    }

    public Vector3d moveSegment(Vector3d point, Vector3d pullTowards, double length) {
        Vector3d direction = safeNormalize(
                pullTowards.x - point.x,
                pullTowards.y - point.y,
                pullTowards.z - point.z,
                FALLBACK_UP
        );
        double scaledLen = length * this.scale;
        return new Vector3d(pullTowards).fma(-scaledLen, direction);
    }

    protected boolean isTargetTooFar(Vector3d target) {
        return !inRange(target, this.getFirst().pos, this.maxLength * this.scale);
    }

    protected boolean areStoppingConditionsMet(Vector3d target) {
        return inRange(this.endJoint, target, TOLERANCE);
    }

    public static boolean inRange(Vector3d a, Vector3d b, double radius) {
        return a.distanceSquared(b) <= radius * radius;
    }

    /**
     * Breaks 1D collinear singularities (where all joints, {@code endJoint}, and a reachable
     * {@code target} lie along the same line from {@code base}) by bending interior joints
     * off-axis along a stable perpendicular vector so FABRIK can fold and converge.
     */
    private void perturbIfCollinear(Vector3d target, Vector3d base) {
        int segCount = this.segments.size();
        if (segCount < 2) {
            return;
        }

        Vector3d axis = this.findCollinearAxis(target, base);
        if (axis == null) {
            return;
        }

        double epsSq = COLLINEAR_EPS * COLLINEAR_EPS;
        if (perpendicularDistanceSq(target, base, axis) >= epsSq) {
            return;
        }
        for (int i = 1; i < segCount; i++) {
            if (perpendicularDistanceSq(this.segments.get(i).pos, base, axis) >= epsSq) {
                return;
            }
        }
        if (perpendicularDistanceSq(this.endJoint, base, axis) >= epsSq) {
            return;
        }

        Vector3d ref = Math.abs(axis.dot(FALLBACK_UP)) > 0.99 ? FALLBACK_ALT_AXIS : FALLBACK_UP;
        Vector3d perp = safeNormalize(
                axis.y * ref.z - axis.z * ref.y,
                axis.z * ref.x - axis.x * ref.z,
                axis.x * ref.y - axis.y * ref.x,
                FALLBACK_ALT_AXIS
        );

        for (int i = 1; i < segCount; i++) {
            double arch = Math.sin(Math.PI * i / segCount);
            double offset = this.segments.get(i - 1).length * this.scale * COLLINEAR_BEND_FACTOR * arch;
            this.segments.get(i).pos.fma(offset, perp);
        }
    }

    private Vector3d findCollinearAxis(Vector3d target, Vector3d base) {
        double dx = target.x - base.x;
        double dy = target.y - base.y;
        double dz = target.z - base.z;
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (lenSq >= EPSILON_SQ && Double.isFinite(lenSq)) {
            double invLen = 1.0 / Math.sqrt(lenSq);
            return new Vector3d(dx * invLen, dy * invLen, dz * invLen);
        }
        for (int i = 1; i < this.segments.size(); i++) {
            Vector3d p = this.segments.get(i).pos;
            dx = p.x - base.x;
            dy = p.y - base.y;
            dz = p.z - base.z;
            lenSq = dx * dx + dy * dy + dz * dz;
            if (lenSq >= EPSILON_SQ && Double.isFinite(lenSq)) {
                double invLen = 1.0 / Math.sqrt(lenSq);
                return new Vector3d(dx * invLen, dy * invLen, dz * invLen);
            }
        }
        dx = this.endJoint.x - base.x;
        dy = this.endJoint.y - base.y;
        dz = this.endJoint.z - base.z;
        lenSq = dx * dx + dy * dy + dz * dz;
        if (lenSq >= EPSILON_SQ && Double.isFinite(lenSq)) {
            double invLen = 1.0 / Math.sqrt(lenSq);
            return new Vector3d(dx * invLen, dy * invLen, dz * invLen);
        }
        return null;
    }

    private static double perpendicularDistanceSq(Vector3d point, Vector3d base, Vector3d unitAxis) {
        double dx = point.x - base.x;
        double dy = point.y - base.y;
        double dz = point.z - base.z;
        double cx = dy * unitAxis.z - dz * unitAxis.y;
        double cy = dz * unitAxis.x - dx * unitAxis.z;
        double cz = dx * unitAxis.y - dy * unitAxis.x;
        return cx * cx + cy * cy + cz * cz;
    }

    public static Vector3d safeNormalize(Vector3d vec, Vector3d fallback) {
        return safeNormalize(vec.x, vec.y, vec.z, fallback);
    }

    public static Vector3d safeNormalize(double x, double y, double z, Vector3d fallback) {
        double lenSq = x * x + y * y + z * z;
        if (lenSq < EPSILON_SQ || !Double.isFinite(lenSq)) {
            double fbSq = fallback.lengthSquared();
            if (fbSq < EPSILON_SQ || !Double.isFinite(fbSq)) {
                return new Vector3d(0.0, 1.0, 0.0);
            }
            double invFb = 1.0 / Math.sqrt(fbSq);
            return new Vector3d(fallback.x * invFb, fallback.y * invFb, fallback.z * invFb);
        }
        double invLen = 1.0 / Math.sqrt(lenSq);
        return new Vector3d(x * invLen, y * invLen, z * invLen);
    }

    public List<IKSegment> getSegments() {
        return Collections.unmodifiableList(this.segments);
    }

    public Vector3d getEndJoint() {
        return this.endJoint;
    }

    public double getMaxLength() {
        return this.maxLength;
    }

    public double getScale() {
        return this.scale;
    }

    public void setScale(double scale) {
        if (!Double.isFinite(scale) || scale <= 0.0) {
            throw new IllegalArgumentException("Chain scale must be finite and > 0, got " + scale);
        }
        this.scale = scale;
    }

    public int getLastIterationCount() {
        return this.lastIterationCount;
    }

    public IKSegment getFirst() {
        return this.segments.get(0);
    }

    public IKSegment getLast() {
        return this.segments.get(this.segments.size() - 1);
    }

    public IKSegment get(int index) {
        return this.segments.get(index);
    }

    public List<Vector3d> getJoints() {
        List<Vector3d> joints = new ArrayList<>(this.segments.size() + 1);
        for (IKSegment segment : this.segments) {
            joints.add(new Vector3d(segment.pos));
        }
        joints.add(new Vector3d(this.endJoint));
        return joints;
    }
}
