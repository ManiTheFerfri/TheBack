package com.theback.entity.ik;

import org.joml.Vector3d;

import java.util.List;
import java.util.Objects;

/**
 * FABRIK chain with a configurable {@code upDirection} that pre-bends the first
 * joint outward and upper joints toward the local up vector (e.g. Walker legs
 * including upside-down ceiling walking).
 */
public class BendReachingIKChain extends IKChain {
    private static final Vector3d DEFAULT_UP = new Vector3d(0.0, 1.0, 0.0);

    private final Vector3d upDirection = new Vector3d(DEFAULT_UP);

    public BendReachingIKChain(double... lengths) {
        super(lengths);
    }

    public BendReachingIKChain(Vector3d upDirection, double... lengths) {
        super(lengths);
        this.setUpDirection(upDirection);
    }

    public BendReachingIKChain(IKSegment... segments) {
        super(segments);
    }

    public BendReachingIKChain(Vector3d upDirection, IKSegment... segments) {
        super(segments);
        this.setUpDirection(upDirection);
    }

    public BendReachingIKChain(List<IKSegment> segments) {
        super(segments);
    }

    public Vector3d getUpDirection() {
        return new Vector3d(this.upDirection);
    }

    public void setUpDirection(Vector3d upDirection) {
        Objects.requireNonNull(upDirection, "upDirection");
        this.upDirection.set(safeNormalize(upDirection, DEFAULT_UP));
    }

    @Override
    public void solve(Vector3d target, Vector3d base) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(base, "base");

        this.stretch(target, base);
        super.solve(target, base);
    }

    protected void stretch(Vector3d target, Vector3d base) {
        Vector3d up = this.upDirection;
        Vector3d flatTargetDir = safeNormalize(
                (target.x - base.x) + up.x * 3.0,
                (target.y - base.y) + up.y * 3.0,
                (target.z - base.z) + up.z * 3.0,
                up
        );

        this.getFirst().move(base);

        double scaledMax = this.getMaxLength() * this.getScale();
        Vector3d newPos = new Vector3d(base)
                .fma(2.0, flatTargetDir)
                .fma(scaledMax, up);

        Vector3d dirOfTarget = safeNormalize(
                newPos.x - base.x,
                newPos.y - base.y,
                newPos.z - base.z,
                up
        );

        for (int i = 1; i < this.segments.size(); i++) {
            IKSegment prev = this.segments.get(i - 1);
            IKSegment current = this.segments.get(i);
            Vector3d dir = (i == 1) ? flatTargetDir : dirOfTarget;
            current.move(new Vector3d(prev.pos).fma(prev.length * this.scale, dir));
        }

        IKSegment last = this.getLast();
        this.endJoint.set(last.pos).fma(last.length * this.scale, dirOfTarget);
    }
}
