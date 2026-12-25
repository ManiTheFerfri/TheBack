package com.theback.entity.ik;

import org.joml.Vector3d;

import java.util.List;
import java.util.Objects;

/**
 * FABRIK chain that pre-stretches upward in the horizontal target direction
 * before solving, producing natural upward-bending knees (e.g. SkinWalker legs).
 */
public class TargetReachingIKChain extends IKChain {
    private static final Vector3d DEFAULT_FLAT_DIR = new Vector3d(0.0, 0.0, 1.0);

    public TargetReachingIKChain(double... lengths) {
        super(lengths);
    }

    public TargetReachingIKChain(IKSegment... segments) {
        super(segments);
    }

    public TargetReachingIKChain(List<IKSegment> segments) {
        super(segments);
    }

    @Override
    public void solve(Vector3d target, Vector3d base) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(base, "base");

        Vector3d flatTargetDir = safeNormalize(
                target.x - base.x,
                0.0,
                target.z - base.z,
                DEFAULT_FLAT_DIR
        );

        double scaledMax = this.getMaxLength() * this.getScale();
        Vector3d stretchPos = new Vector3d(base)
                .fma(scaledMax, flatTargetDir)
                .add(0.0, scaledMax, 0.0);

        this.extendFully(stretchPos, base);
        super.solve(target, base);
    }
}
