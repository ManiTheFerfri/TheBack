package com.theback.cutscene;

/**
 * Pure math helpers for the 4-phase Level 0 Fall Cutscene.
 *
 * <p>Zero CraftBukkit dependency so camera easing and upstream matrix decomposition can be tested
 * deterministically in plain JUnit.
 *
 * <p>Upstream ({@code GameRendererMixin.java:58-73}) left-multiplies the view rotation as
 * {@code M = R_y(rad(cameraRotZ)) * R_x(rad(rotX)) * R_y(rad(rotY + 180))}. Decomposing {@code M}
 * into vanilla camera orientation + screen-space roll {@code R_z(rad(roll)) * R_x(rad(pitch)) * R_y(rad(yaw + 180))}
 * maps upstream's sideways-roll illusion onto Paper's entity yaw/pitch plus Iris {@code composite7.fsh} UV roll.
 */
public final class CutsceneEasing {
    public static final int FALL_MAX_TICK = 140;
    public static final int FALL_HALF_TICK = 70;

    public static final double FALL_START_X = 0.5;
    public static final double FALL_START_Y = 220.0;
    public static final double FALL_END_Y = 27.0;
    public static final double FALL_START_Z = 0.5;

    private static final double EPSILON = 1.0e-6;

    private CutsceneEasing() {
    }

    /**
     * Decomposed vanilla camera pose plus Iris 2D screen-space roll in degrees.
     */
    public record CameraPose(float yaw, float pitch, float rollDeg) {
    }

    /**
     * Sampled Fall cutscene frame at {@code tick ∈ [0..140]}.
     */
    public record CutsceneFrame(int tick, double x, double y, double z, float yaw, float pitch, float rollDeg) {
    }

    public static double easeInSine(double t) {
        double c = Math.clamp(t, 0.0, 1.0);
        return 1.0 - Math.cos((c * Math.PI) / 2.0);
    }

    public static double easeInOutSine(double t) {
        double c = Math.clamp(t, 0.0, 1.0);
        return -(Math.cos(Math.PI * c) - 1.0) / 2.0;
    }

    public static double easeInOutQuad(double t) {
        double c = Math.clamp(t, 0.0, 1.0);
        return (c < 0.5)
                ? 2.0 * c * c
                : 1.0 - Math.pow(-2.0 * c + 2.0, 2.0) / 2.0;
    }

    /**
     * Composes upstream's left-multiplied camera matrix
     * {@code M = R_y(rad(cameraRotZDeg)) * R_x(rad(rotXDeg)) * R_y(rad(rotYDeg + 180))}
     * and decomposes it into {@code R_z(rad(rollDeg)) * R_x(rad(pitch)) * R_y(rad(yaw + 180))}.
     */
    public static CameraPose composeUpstreamCamera(float rotXDeg, float rotYDeg, float cameraRotZDeg) {
        double az = Math.toRadians(cameraRotZDeg);
        double ax = Math.toRadians(rotXDeg);
        double ay = Math.toRadians(rotYDeg + 180.0);

        double cz = Math.cos(az), sz = Math.sin(az);
        double cx = Math.cos(ax), sx = Math.sin(ax);
        double cy = Math.cos(ay), sy = Math.sin(ay);

        // R_x(ax) * R_y(ay)
        double a00 = cy,       a01 = 0.0, a02 = sy;
        double a10 = sx * sy,  a11 = cx,  a12 = -sx * cy;
        double a20 = -cx * sy, a21 = sx,  a22 = cx * cy;

        // M = R_y(az) * (R_x(ax) * R_y(ay))
        double m00 = cz * a00 + sz * a20;
        double m01 = cz * a01 + sz * a21;
        double m02 = cz * a02 + sz * a22;
        double m11 = a11;
        double m20 = -sz * a00 + cz * a20;
        double m21 = -sz * a01 + cz * a21;
        double m22 = -sz * a02 + cz * a22;

        // Extract (roll, pitch, yaw+180) from R_z(r) * R_x(p) * R_y(y):
        //   row 0: [cr*cy + sr*sp*sy, -sr*cp, cr*sy - sr*sp*cy]
        //   row 1: [sr*cy - cr*sp*sy,  cr*cp, sr*sy + cr*sp*cy]
        //   row 2: [-cp*sy,            sp,    cp*cy]
        double pRad = Math.asin(Math.clamp(m21, -1.0, 1.0));
        double cp = Math.cos(pRad);

        double yRad;
        double rRad;
        if (Math.abs(cp) > EPSILON) {
            yRad = Math.atan2(-m20, m22);
            rRad = Math.atan2(-m01, m11);
        } else {
            // Gimbal lock (pitch = +/-90 deg): absorb twist into yaw, keep roll = 0.
            yRad = Math.atan2(m02, m00);
            rRad = 0.0;
        }

        double effYaw = wrapDegrees180(Math.toDegrees(yRad) - 180.0);
        double effPitch = Math.clamp(Math.toDegrees(pRad), -90.0, 90.0);
        double effRoll = wrapDegrees180(Math.toDegrees(rRad));

        return new CameraPose(cleanZero((float) effYaw), cleanZero((float) effPitch), cleanZero((float) effRoll));
    }

    /**
     * Samples the Fall phase (Phase 2) cutscene frame for {@code tick ∈ [0..140]}.
     *
     * <p>Raw {@code rotX} is clamped to {@code [-90°, 90°]} before matrix composition (matching
     * MC 1.20.1 {@code Entity.setPitch} in upstream {@code CutsceneManager.java:132}) so tick
     * {@code 140} ({@code raw rotX = 110°}) clamps to straight down {@code 90°} without a 180° flip.
     */
    public static CutsceneFrame sampleFrame(int tick) {
        int clampedTick = Math.clamp(tick, 0, FALL_MAX_TICK);
        double yProgress = clampedTick / (double) FALL_MAX_TICK;
        double y = lerp(FALL_START_Y, FALL_END_Y, easeInSine(yProgress));

        double rawRotX;
        double rawCameraRotZ;
        if (clampedTick <= FALL_HALF_TICK) {
            double halfT = easeInOutSine(clampedTick / (double) FALL_HALF_TICK);
            rawRotX = lerp(80.0, 60.0, halfT);
            rawCameraRotZ = lerp(20.0, -20.0, halfT);
        } else {
            double halfT = easeInOutSine((clampedTick - FALL_HALF_TICK) / (double) FALL_HALF_TICK);
            rawRotX = lerp(60.0, 110.0, halfT);
            rawCameraRotZ = lerp(-20.0, 0.0, halfT);
        }

        float clampedRotX = (float) Math.clamp(rawRotX, -90.0, 90.0);
        float rawRotY = (float) lerp(0.0, 120.0, yProgress);

        CameraPose pose = composeUpstreamCamera(clampedRotX, rawRotY, (float) rawCameraRotZ);
        return new CutsceneFrame(
                clampedTick,
                FALL_START_X,
                y,
                FALL_START_Z,
                pose.yaw(),
                pose.pitch(),
                pose.rollDeg()
        );
    }

    private static double lerp(double start, double end, double t) {
        return start + (end - start) * t;
    }

    private static double wrapDegrees180(double deg) {
        double wrapped = (deg + 180.0) % 360.0;
        if (wrapped < 0.0) {
            wrapped += 360.0;
        }
        return wrapped - 180.0;
    }

    private static float cleanZero(float value) {
        return value == 0.0f ? 0.0f : value;
    }
}
