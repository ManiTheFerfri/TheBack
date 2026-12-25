package com.theback.entity.ik;

import org.joml.Vector3d;

import java.util.Objects;

/**
 * Single segment of a FABRIK inverse-kinematics chain, storing its mutable
 * world-space start joint and fixed unscaled segment length.
 */
public class IKSegment {
    public Vector3d pos;
    public final double length;

    public IKSegment(double length) {
        this(new Vector3d(), length);
    }

    public IKSegment(Vector3d pos, double length) {
        this.pos = new Vector3d(Objects.requireNonNull(pos, "pos"));
        if (!Double.isFinite(length) || length < 0.0) {
            throw new IllegalArgumentException("Segment length must be finite and >= 0, got " + length);
        }
        this.length = length;
    }

    public Vector3d getPosition() {
        return this.pos;
    }

    public double getLength() {
        return this.length;
    }

    public void move(Vector3d target) {
        Objects.requireNonNull(target, "target");
        this.pos.set(target);
    }

    public IKSegment copy() {
        return new IKSegment(new Vector3d(this.pos), this.length);
    }
}
