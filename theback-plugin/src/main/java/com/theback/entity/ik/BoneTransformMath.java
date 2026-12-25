package com.theback.entity.ik;

import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.Objects;

/**
 * Pure JOML port of {@code MowzieGeoBone.moveTo} coordinate and orientation math
 * with zero-length and antiparallel guards so {@code NaN} never occurs.
 */
public final class BoneTransformMath {
    private static final double EPSILON_SQ = 1.0e-12;
    private static final double PARALLEL_DOT = 0.9999999;

    public record BoneTransform(Vector3f localPos, Quaternionf localRot) {
    }

    private BoneTransformMath() {
    }

    /**
     * Converts a world-space point into entity-local space by rotating
     * {@code (worldPos - entityPos)} around {@code +Y} by {@code -180 + bodyYawDeg} degrees.
     */
    public static Vector3d worldToLocal(Vector3d worldPos, Vector3d entityPos, float bodyYawDeg) {
        Objects.requireNonNull(worldPos, "worldPos");
        Objects.requireNonNull(entityPos, "entityPos");
        Vector3d offset = new Vector3d(worldPos).sub(entityPos);
        double angleRad = Math.toRadians(-180.0 + bodyYawDeg);
        return new Quaterniond().rotateAxis(angleRad, 0.0, 1.0, 0.0).transform(offset);
    }

    /**
     * Computes the unit quaternion rotating {@code +Z (0, 0, 1)} onto {@code normalize(to - from)}.
     * Returns identity for zero-length or parallel vectors, and a clean {@code 180°} rotation
     * around {@code +Y} for antiparallel vectors.
     */
    public static Quaternionf rotationBetweenZAndDir(Vector3d from, Vector3d to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");

        Vector3d delta = new Vector3d(to).sub(from);
        double lenSq = delta.lengthSquared();
        if (lenSq < EPSILON_SQ || !Double.isFinite(lenSq)) {
            return new Quaternionf();
        }

        double invLen = 1.0 / Math.sqrt(lenSq);
        double dx = delta.x * invLen;
        double dy = delta.y * invLen;
        double dz = delta.z * invLen;

        double dot = dz; // dot((dx, dy, dz), (0, 0, 1))
        if (dot > PARALLEL_DOT) {
            return new Quaternionf();
        }
        if (dot < -PARALLEL_DOT) {
            return new Quaternionf().rotateAxis((float) Math.PI, 0.0f, 1.0f, 0.0f);
        }

        return new Quaternionf()
                .rotateTo(0.0f, 0.0f, 1.0f, (float) dx, (float) dy, (float) dz)
                .normalize();
    }

    /**
     * Computes the local position and orientation for a bone at {@code worldPos}
     * optionally facing {@code facingWorldPos}, relative to an entity at {@code entityPos}
     * with yaw {@code bodyYawDeg}.
     */
    public static BoneTransform computeBoneTransform(
            Vector3d worldPos,
            Vector3d facingWorldPos,
            Vector3d entityPos,
            float bodyYawDeg
    ) {
        Vector3d localPosD = worldToLocal(worldPos, entityPos, bodyYawDeg);
        Vector3f localPos = new Vector3f((float) localPosD.x, (float) localPosD.y, (float) localPosD.z);

        Quaternionf localRot;
        if (facingWorldPos == null) {
            localRot = new Quaternionf();
        } else {
            Vector3d localFacingD = worldToLocal(facingWorldPos, entityPos, bodyYawDeg);
            localRot = rotationBetweenZAndDir(localPosD, localFacingD);
        }

        return new BoneTransform(localPos, localRot);
    }
}
