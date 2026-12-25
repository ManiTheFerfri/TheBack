package com.theback.entity.walker;

import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Pure-Java 26-ray physics, wall-tilting orientation, 9-ray ground fan probing,
 * and leg geometry constants for the Walker entity (port of upstream
 * {@code WalkerEntity} and {@code IKWalkerComponent} server math).
 *
 * <p>Has zero Bukkit or BetterModel dependencies so it can be unit-tested headlessly.
 */
public final class WalkerPhysics {
    public static final double SPEED_MULTIPLIER = 0.01;
    public static final double MAX_SPEED = 4.0;
    public static final double SQUARED_MAX_VELOCITY = 16.0;
    public static final double TILTING_TEST_RANGE = 5.0;
    public static final double COLLISION_TEST_RANGE = 3.0;
    public static final double FOLLOW_DISTANCE = 100.0;
    public static final double MAX_STEP_DISTANCE = 2.0;
    public static final double STEP_IN_FRONT = 1.0;
    public static final double MOVEMENT_SPEED = 0.2;
    public static final double MAX_STANDING_STILL_DISTANCE = 0.2;
    public static final int STAND_STILL_COUNTER = 20;

    public static final double GROUND_RAY_LENGTH = 10.0;
    public static final double UP_RAY_OFFSET = 1.0;
    public static final double INITIAL_BASE_HIT_DISTANCE = 0.5;
    public static final double MIN_TILT_AVG_LENGTH_SQ = 0.01;
    public static final double ROTATION_LERP_ALPHA = 0.1;
    public static final double UP_ORIENTATION_LERP_ALPHA = 0.6;
    public static final int LEG_COUNT = 6;

    private static final double EPSILON_SQ = 1.0e-12;
    private static final double STRICT_MAX_SPEED = Math.nextDown(MAX_SPEED);
    private static final Vector3d DEFAULT_FORWARD = new Vector3d(0.0, 0.0, 1.0);
    private static final Vector3d DEFAULT_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3d DEFAULT_RIGHT = new Vector3d(1.0, 0.0, 0.0);

    private static final List<Vector3d> RAY_DIRECTIONS = buildRayDirections();
    private static final List<Vector3d> GROUND_FAN_LOCAL_DIRECTIONS = buildGroundFanLocalDirections();

    private static final List<Vector3d> LEG_REST_OFFSETS = List.of(
            new Vector3d(2.984375, 0.0, 1.21875),
            new Vector3d(-2.984375, 0.0, 1.21875),
            new Vector3d(5.1875, 0.0, -1.25),
            new Vector3d(-5.1875, 0.0, -1.25),
            new Vector3d(3.875, 0.0, -3.875),
            new Vector3d(-3.875, 0.0, -3.875)
    );

    // Exact base_leg1..base_leg6 pivots from models/walker.bbmodel converted via invertXZ() / 16.0
    // into entity-local coords (+Z forward, +X left — matching LEG_REST_OFFSETS and BetterModel).
    private static final List<Vector3d> LEG_HIP_OFFSETS = List.of(
            new Vector3d(0.15625, 0.4375, 0.296875),   // base_leg1: [-2.5, 7, -4.75]
            new Vector3d(-0.15625, 0.4375, 0.296875),  // base_leg2: [2.5, 7, -4.75]
            new Vector3d(0.21875, 0.4375, 0.046875),   // base_leg3: [-3.5, 7, -0.75]
            new Vector3d(-0.21875, 0.4375, 0.046875),  // base_leg4: [3.5, 7, -0.75]
            new Vector3d(0.15625, 0.4375, -0.265625),  // base_leg5: [-2.5, 7, 4.25]
            new Vector3d(-0.15625, 0.4375, -0.265625)  // base_leg6: [2.5, 7, 4.25]
    );

    private static final double[][] LEG_SEGMENT_LENGTHS = {
            {0.7, 0.93, 1.98, 1.92, 2.0},
            {0.7, 0.93, 1.98, 1.92, 2.0},
            {0.7, 1.3, 2.1, 2.1, 1.98, 2.3},
            {0.7, 1.3, 2.1, 2.1, 1.98, 2.3},
            {0.7, 1.3, 2.1, 2.1, 1.98, 2.3},
            {0.7, 1.3, 2.1, 2.1, 1.98, 2.3}
    };

    private final Quaterniond rotation = new Quaterniond(0.0, 0.0, 0.0, 1.0);
    private final Quaterniond upOrientation = new Quaterniond(1.0, 0.0, 0.0, 1.0);
    private double yawDeg;
    private double pitchDeg;
    private double rollDeg;

    public WalkerPhysics() {
        Vector3d initialYpr = computeYawPitchRollDeg(0.0, 0.0, 0.0);
        this.yawDeg = initialYpr.x;
        this.pitchDeg = initialYpr.y;
        this.rollDeg = initialYpr.z;
    }

    /**
     * Abstraction over world block raycasting returning the hit position if a collider was hit.
     */
    @FunctionalInterface
    public interface RaycastProbe {
        Optional<Vector3d> raycast(Vector3d start, Vector3d end);
    }

    private static List<Vector3d> buildRayDirections() {
        List<Vector3d> dirs = new ArrayList<>(26);
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (x == 0 && y == 0 && z == 0) {
                        continue;
                    }
                    dirs.add(new Vector3d(x, y, z).normalize());
                }
            }
        }
        return Collections.unmodifiableList(dirs);
    }

    private static List<Vector3d> buildGroundFanLocalDirections() {
        return List.of(
                new Vector3d(0.0, 1.0, -2.0).normalize(),
                new Vector3d(0.0, -1.0, -2.0).normalize(),
                new Vector3d(1.0, 0.0, -2.0).normalize(),
                new Vector3d(-1.0, 0.0, -2.0).normalize(),
                new Vector3d(-0.5, 0.5, -2.0).normalize(),
                new Vector3d(0.5, 0.5, -2.0).normalize(),
                new Vector3d(-0.5, -0.5, -2.0).normalize(),
                new Vector3d(0.5, -0.5, -2.0).normalize()
        );
    }

    public static List<Vector3d> getRayDirections() {
        List<Vector3d> copy = new ArrayList<>(RAY_DIRECTIONS.size());
        for (Vector3d dir : RAY_DIRECTIONS) {
            copy.add(new Vector3d(dir));
        }
        return Collections.unmodifiableList(copy);
    }

    public static List<Vector3d> getGroundFanLocalDirections() {
        List<Vector3d> copy = new ArrayList<>(GROUND_FAN_LOCAL_DIRECTIONS.size());
        for (Vector3d dir : GROUND_FAN_LOCAL_DIRECTIONS) {
            copy.add(new Vector3d(dir));
        }
        return Collections.unmodifiableList(copy);
    }

    public List<Vector3d> getTransformedGroundFanDirections() {
        Quaterniond normUp = normalizedCopy(this.upOrientation, new Quaterniond(1.0, 0.0, 0.0, 1.0).normalize());
        List<Vector3d> transformed = new ArrayList<>(GROUND_FAN_LOCAL_DIRECTIONS.size());
        for (Vector3d local : GROUND_FAN_LOCAL_DIRECTIONS) {
            transformed.add(normUp.transform(new Vector3d(local)));
        }
        return Collections.unmodifiableList(transformed);
    }

    public static List<Vector3d> getLegRestOffsets() {
        List<Vector3d> copy = new ArrayList<>(LEG_REST_OFFSETS.size());
        for (Vector3d offset : LEG_REST_OFFSETS) {
            copy.add(new Vector3d(offset));
        }
        return Collections.unmodifiableList(copy);
    }

    public static Vector3d getLegRestOffset(int legIndex0Based) {
        return new Vector3d(LEG_REST_OFFSETS.get(legIndex0Based));
    }

    public static List<Vector3d> getLegHipOffsets() {
        List<Vector3d> copy = new ArrayList<>(LEG_HIP_OFFSETS.size());
        for (Vector3d offset : LEG_HIP_OFFSETS) {
            copy.add(new Vector3d(offset));
        }
        return Collections.unmodifiableList(copy);
    }

    public static Vector3d getLegHipOffset(int legIndex0Based) {
        return new Vector3d(LEG_HIP_OFFSETS.get(legIndex0Based));
    }

    public static double[] getLegSegmentLengths(int legIndex0Based) {
        return LEG_SEGMENT_LENGTHS[legIndex0Based].clone();
    }

    public static double getLegMaxLength(int legIndex0Based) {
        double total = 0.0;
        for (double len : LEG_SEGMENT_LENGTHS[legIndex0Based]) {
            total += len;
        }
        return total;
    }

    public Quaterniond getRotation() {
        return new Quaterniond(this.rotation);
    }

    public void setRotation(Quaterniond rotation) {
        Objects.requireNonNull(rotation, "rotation");
        this.rotation.set(normalizedCopy(rotation, new Quaterniond()));
    }

    public Quaterniond getUpOrientation() {
        return new Quaterniond(this.upOrientation);
    }

    public void setUpOrientation(Quaterniond upOrientation) {
        Objects.requireNonNull(upOrientation, "upOrientation");
        this.upOrientation.set(upOrientation);
    }

    public Vector3d getRotationVector() {
        Quaterniond normRot = normalizedCopy(this.rotation, new Quaterniond());
        return safeNormalize(normRot.transform(new Vector3d(0.0, 0.0, 1.0)), DEFAULT_FORWARD);
    }

    public Vector3d getUpDirection() {
        Quaterniond normUp = normalizedCopy(this.upOrientation, new Quaterniond(1.0, 0.0, 0.0, 1.0).normalize());
        return safeNormalize(normUp.transform(new Vector3d(0.0, 0.0, 1.0)).negate(), DEFAULT_UP);
    }

    public Vector3d getUpStationaryDirection() {
        Quaterniond normRot = normalizedCopy(this.rotation, new Quaterniond());
        return safeNormalize(normRot.transform(new Vector3d(0.0, 1.0, 0.0)), DEFAULT_UP);
    }

    public Vector3d getRightDirection() {
        Quaterniond normRot = normalizedCopy(this.rotation, new Quaterniond());
        return safeNormalize(normRot.transform(new Vector3d(1.0, 0.0, 0.0)), DEFAULT_RIGHT);
    }

    public double getYawDeg() {
        return this.yawDeg;
    }

    public double getPitchDeg() {
        return this.pitchDeg;
    }

    public double getRollDeg() {
        return this.rollDeg;
    }

    /**
     * Computes the desired facing unit vector toward {@code targetPos} while summing repulsion
     * for every one of the 26 rays hitting within {@link #COLLISION_TEST_RANGE}.
     */
    public Vector3d computeFacingTarget(Vector3d pos, Vector3d targetPos, RaycastProbe probe) {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(targetPos, "targetPos");
        Objects.requireNonNull(probe, "probe");

        Vector3d averageDirection = safeNormalize(
                targetPos.x - pos.x,
                targetPos.y - pos.y,
                targetPos.z - pos.z,
                this.getRotationVector()
        );
        int directionsApplied = 1;

        for (Vector3d rayDir : RAY_DIRECTIONS) {
            Vector3d rayEnd = new Vector3d(pos).fma(COLLISION_TEST_RANGE, rayDir);
            Optional<Vector3d> hitOpt = probe.raycast(new Vector3d(pos), rayEnd);
            if (hitOpt.isPresent()) {
                Vector3d hit = hitOpt.get();
                // Matches upstream WalkerEntity.getFacingTarget() operator precedence intentionally
                // so a close frontal obstacle strongly repels the unit target direction away from the wall.
                double weight = hit.distanceSquared(rayEnd) / COLLISION_TEST_RANGE * COLLISION_TEST_RANGE;
                averageDirection.fma(-weight, rayDir);
                directionsApplied++;
            }
        }

        return safeNormalize(
                averageDirection.x / directionsApplied,
                averageDirection.y / directionsApplied,
                averageDirection.z / directionsApplied,
                this.getRotationVector()
        );
    }

    /**
     * Averages hit ray directions across the 26 rays within {@link #TILTING_TEST_RANGE} and
     * smoothly updates {@link #upOrientation} via {@code nlerp(..., 0.6)}. Skips updates when
     * no rays hit or when the average length squared is below {@code 0.01}.
     */
    public void updateUpDirection(Vector3d pos, RaycastProbe probe) {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(probe, "probe");

        int hitAmount = 0;
        Vector3d hitAverage = new Vector3d();

        for (Vector3d rayDir : RAY_DIRECTIONS) {
            Vector3d rayEnd = new Vector3d(pos).fma(TILTING_TEST_RANGE, rayDir);
            if (probe.raycast(new Vector3d(pos), rayEnd).isPresent()) {
                hitAverage.add(rayDir);
                hitAmount++;
            }
        }

        if (hitAmount == 0 || hitAverage.lengthSquared() < MIN_TILT_AVG_LENGTH_SQ) {
            return;
        }

        hitAverage.div(hitAmount);
        double yaw = Math.atan2(hitAverage.x, hitAverage.z);
        double horizontalDistance = Math.sqrt(hitAverage.x * hitAverage.x + hitAverage.z * hitAverage.z);
        double pitch = -Math.atan2(hitAverage.y, horizontalDistance);

        Quaterniond newOrientation = new Quaterniond()
                .identity()
                .rotateY(yaw)
                .rotateX(pitch)
                .normalize();

        Quaterniond current = normalizedCopy(this.upOrientation, new Quaterniond(1.0, 0.0, 0.0, 1.0).normalize());
        current.nlerp(newOrientation, UP_ORIENTATION_LERP_ALPHA).normalize();
        this.upOrientation.set(current);
    }

    /**
     * Advances orientation, euler angles, and velocity one tick toward {@code targetPos}.
     * The returned velocity equals {@code rotVec * dist * SPEED_MULTIPLIER}, clamped strictly
     * below {@link #MAX_SPEED} ({@code lengthSquared < SQUARED_MAX_VELOCITY}).
     */
    public Vector3d stepToward(Vector3d pos, Vector3d targetPos, RaycastProbe probe) {
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(targetPos, "targetPos");
        Objects.requireNonNull(probe, "probe");

        Vector3d direction = this.computeFacingTarget(pos, targetPos, probe);
        double horizontalDistance = Math.sqrt(direction.x * direction.x + direction.z * direction.z);

        double yaw = Math.atan2(direction.x, direction.z);
        double pitch = -Math.atan2(direction.y, horizontalDistance);
        double roll = this.computeRollDeg();

        Quaterniond newRotation = new Quaterniond()
                .identity()
                .rotateY(yaw)
                .rotateX(pitch)
                .normalize();

        Quaterniond currentRot = normalizedCopy(this.rotation, new Quaterniond());
        currentRot.nlerp(newRotation, ROTATION_LERP_ALPHA).normalize();
        this.rotation.set(currentRot);

        double dist = pos.distance(targetPos);
        Vector3d velocity = this.getRotationVector().mul(dist * SPEED_MULTIPLIER);
        double velSq = velocity.lengthSquared();
        if (!Double.isFinite(velSq)) {
            velocity.zero();
        } else if (velSq >= SQUARED_MAX_VELOCITY) {
            velocity.mul(STRICT_MAX_SPEED / Math.sqrt(velSq));
        }

        Vector3d ypr = computeYawPitchRollDeg(yaw, pitch, roll);
        this.yawDeg = ypr.x;
        this.pitchDeg = ypr.y;
        this.rollDeg = ypr.z;

        this.updateUpDirection(pos, probe);
        return velocity;
    }

    /**
     * Computes body roll in degrees, clamping the dot product to {@code [-1.0, 1.0]} so
     * {@code acos} never produces {@code NaN}.
     */
    public double computeRollDeg() {
        Vector3d upDirNeg = this.getUpDirection().negate();
        Vector3d upStationary = this.getUpStationaryDirection();
        Vector3d right = this.getRightDirection();

        boolean shouldBeInverted = upDirNeg.distanceSquared(right) > upStationary.distanceSquared(right);
        double rawDot = upDirNeg.dot(-upStationary.x, -upStationary.y, -upStationary.z);
        double clampedDot = Double.isFinite(rawDot) ? Math.clamp(rawDot, -1.0, 1.0) : 0.0;
        double angleDeg = Math.toDegrees(Math.acos(clampedDot));
        return shouldBeInverted ? -angleDeg : angleDeg;
    }

    /**
     * Returns the current wrapped {@code (yawDeg, pitchDeg, rollDeg)} angles.
     */
    public Vector3d computeYawPitchRollDeg() {
        return new Vector3d(this.yawDeg, this.pitchDeg, this.rollDeg);
    }

    /**
     * Converts raw radian facing angles and roll degrees to upstream wrapped Euler degrees:
     * {@code (wrapDegrees(-toDegrees(yaw)), wrapDegrees(toDegrees(pitch) + 270), wrapDegrees(roll))}.
     */
    public static Vector3d computeYawPitchRollDeg(double yawRad, double pitchRad, double rollDeg) {
        return new Vector3d(
                wrapDegrees(-Math.toDegrees(yawRad)),
                wrapDegrees(Math.toDegrees(pitchRad) + 270.0),
                wrapDegrees(rollDeg)
        );
    }

    /**
     * Computes the root bone quaternion matching upstream {@code IKWalkerComponent.tickClient}:
     * {@code rotateYXZ(-rad(yawDeg), -rad(pitchDeg + 90), 0).rotateZ(-rad(rollDeg))}.
     */
    public static Quaternionf computeRootBoneQuaternion(float yawDeg, float pitchDeg, float rollDeg) {
        return new Quaternionf()
                .rotateYXZ((float) -Math.toRadians(yawDeg), (float) -Math.toRadians(pitchDeg + 90.0), 0.0f)
                .rotateZ((float) -Math.toRadians(rollDeg));
    }

    /**
     * Computes the world-space rotated limb anchor offset relative to {@code entityPos}.
     */
    public Vector3d computeRotatedLimbOffset(Vector3d entityPos, Vector3d baseOffset, double scale, boolean walking) {
        Objects.requireNonNull(entityPos, "entityPos");
        Objects.requireNonNull(baseOffset, "baseOffset");

        Vector3d upDir = this.getUpDirection();
        Vector3d rotVec = this.getRotationVector();
        Vector3d side = new Vector3d(upDir).cross(rotVec);

        Vector3d limbOffset = new Vector3d()
                .fma(baseOffset.x * scale, side)
                .fma(baseOffset.y * scale, upDir)
                .fma(baseOffset.z * scale, rotVec);

        if (walking) {
            limbOffset.add(0.0, 0.0, STEP_IN_FRONT * scale);
        }

        return limbOffset.add(entityPos);
    }

    /**
     * Casts the 9-ray ground fan (1 base ray {@code -10 * upDirection} plus 8 fan vectors
     * transformed by {@code upOrientation}) from {@code rotatedLimbOffset + upDirection * 1.0}.
     */
    public Vector3d findBestGroundHit(Vector3d rotatedLimbOffset, RaycastProbe probe) {
        Objects.requireNonNull(rotatedLimbOffset, "rotatedLimbOffset");
        Objects.requireNonNull(probe, "probe");

        Vector3d upDir = this.getUpDirection();
        Vector3d upPoint = new Vector3d(rotatedLimbOffset).fma(UP_RAY_OFFSET, upDir);
        Vector3d baseEnd = new Vector3d(rotatedLimbOffset).fma(-GROUND_RAY_LENGTH, upDir);

        Optional<Vector3d> baseHitOpt = probe.raycast(new Vector3d(upPoint), baseEnd);
        Vector3d basePos = baseHitOpt.orElse(baseEnd);
        Vector3d bestHit = new Vector3d(basePos);
        double bestDistance = baseHitOpt.isEmpty() ? Double.MAX_VALUE : INITIAL_BASE_HIT_DISTANCE;

        Quaterniond normUp = normalizedCopy(this.upOrientation, new Quaterniond(1.0, 0.0, 0.0, 1.0).normalize());
        for (Vector3d localDir : GROUND_FAN_LOCAL_DIRECTIONS) {
            Vector3d transformedDir = normUp.transform(new Vector3d(localDir));
            Vector3d fanEnd = new Vector3d(upPoint).fma(-GROUND_RAY_LENGTH, transformedDir);
            Optional<Vector3d> fanHitOpt = probe.raycast(new Vector3d(upPoint), fanEnd);
            if (fanHitOpt.isEmpty()) {
                continue;
            }
            Vector3d fanHit = fanHitOpt.get();
            double sqDist = fanHit.distanceSquared(basePos);
            if (sqDist < bestDistance) {
                bestDistance = sqDist;
                bestHit.set(fanHit);
            }
        }

        return bestHit;
    }

    public static double wrapDegrees(double degrees) {
        if (!Double.isFinite(degrees)) {
            return 0.0;
        }
        double wrapped = degrees % 360.0;
        if (wrapped >= 180.0) {
            wrapped -= 360.0;
        }
        if (wrapped < -180.0) {
            wrapped += 360.0;
        }
        return wrapped;
    }

    private static Quaterniond normalizedCopy(Quaterniond q, Quaterniond fallback) {
        double lenSq = q.lengthSquared();
        if (lenSq < EPSILON_SQ || !Double.isFinite(lenSq)) {
            return new Quaterniond(fallback);
        }
        return new Quaterniond(q).normalize();
    }

    private static Vector3d safeNormalize(Vector3d vec, Vector3d fallback) {
        return safeNormalize(vec.x, vec.y, vec.z, fallback);
    }

    private static Vector3d safeNormalize(double x, double y, double z, Vector3d fallback) {
        double lenSq = x * x + y * y + z * z;
        if (lenSq < EPSILON_SQ || !Double.isFinite(lenSq)) {
            return new Vector3d(fallback);
        }
        double invLen = 1.0 / Math.sqrt(lenSq);
        return new Vector3d(x * invLen, y * invLen, z * invLen);
    }
}
