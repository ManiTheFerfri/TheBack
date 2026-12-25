package com.theback.entity.ik;

import org.joml.Vector3d;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Server-side procedural limb stepper using a parabolic arc, adjacent-leg
 * grounding lock, and teleport snapping.
 */
public class ServerLimb {
    public static final double DEFAULT_PARABOLA_STRENGTH = 2.0;
    public static final double STEP_INCREMENT = 0.3;
    public static final double ARRIVAL_EPSILON = 0.01;
    public static final double TELEPORT_SNAP_FACTOR = 5.0;
    private static final double EPSILON_SQ = 1.0e-12;

    private final Vector3d target = new Vector3d();
    private final Vector3d oldTarget = new Vector3d();
    private final Vector3d pos = new Vector3d();
    private final Vector3d baseOffset;
    private double parabolaStrength = DEFAULT_PARABOLA_STRENGTH;
    private double stepT = 0.0;
    private boolean stepping = false;
    private boolean playedStepSound = false;
    private Runnable onStep;

    public ServerLimb(Vector3d baseOffset) {
        this(baseOffset, null);
    }

    public ServerLimb(Vector3d baseOffset, Runnable onStep) {
        this.baseOffset = new Vector3d(Objects.requireNonNull(baseOffset, "baseOffset"));
        this.onStep = onStep;
    }

    public ServerLimb(double x, double y, double z, Runnable onStep) {
        this.baseOffset = new Vector3d(x, y, z);
        this.onStep = onStep;
    }

    public void set(Vector3d newPos) {
        Objects.requireNonNull(newPos, "newPos");
        this.pos.set(newPos);
        this.oldTarget.set(newPos);
        this.target.set(newPos);
        this.stepping = false;
        this.stepT = 0.0;
        this.playedStepSound = false;
    }

    /**
     * Updates the step destination in place, matching upstream {@code ServerLimb.setTarget}
     * parity: if a step is already in progress, {@code oldTarget} and {@code stepT} are kept
     * so the arc steers smoothly toward the new target.
     */
    public void setTarget(Vector3d target) {
        Objects.requireNonNull(target, "target");
        this.target.set(target);
    }

    /**
     * Directly overwrites the current foot position without updating {@code oldTarget} or
     * step state. Callers teleporting an idle limb must use {@link #set(Vector3d)} instead
     * so {@code oldTarget} stays synced with {@code pos} (otherwise {@link #isGrounded()}
     * returns {@code false}).
     */
    public void setPos(Vector3d pos) {
        Objects.requireNonNull(pos, "pos");
        this.pos.set(pos);
    }

    public void tick(List<ServerLimb> allLimbs, int selfIndex, double scale, double maxLength) {
        double snapDistance = TELEPORT_SNAP_FACTOR * scale * maxLength;
        if (this.pos.distance(this.target) >= snapDistance) {
            this.pos.set(this.target);
            this.oldTarget.set(this.target);
            this.stepping = false;
            this.stepT = 0.0;
            this.playedStepSound = false;
            return;
        }

        if (!this.stepping
                && this.pos.distanceSquared(this.target) < EPSILON_SQ
                && this.oldTarget.distanceSquared(this.target) < EPSILON_SQ) {
            return;
        }

        // Ignore idle micro-jitter smaller than ARRIVAL_EPSILON so no spurious onStep fires.
        if (!this.stepping && this.pos.distance(this.target) < ARRIVAL_EPSILON) {
            this.pos.set(this.target);
            this.oldTarget.set(this.target);
            this.stepT = 0.0;
            this.playedStepSound = false;
            return;
        }

        if (!this.stepping) {
            if (allLimbs != null) {
                for (int adjacentIndex : adjacentIndices(selfIndex, allLimbs.size())) {
                    ServerLimb adjacent = allLimbs.get(adjacentIndex);
                    if (adjacent != null && !adjacent.isGrounded()) {
                        return;
                    }
                }
            }
            this.stepping = true;
            this.stepT = 0.0;
            this.playedStepSound = false;
        }

        this.pos.set(sampleStepPosition(this.oldTarget, this.target, this.stepT, this.parabolaStrength));
        this.stepT += STEP_INCREMENT;

        if (this.pos.distance(this.target) < ARRIVAL_EPSILON || this.stepT >= 1.0) {
            this.pos.set(this.target);
            this.oldTarget.set(this.target);
            this.stepping = false;
            this.stepT = 0.0;
            if (!this.playedStepSound && this.onStep != null) {
                this.playedStepSound = true;
                this.onStep.run();
            }
        } else {
            this.playedStepSound = false;
        }
    }

    /**
     * Evaluates the parabolic step trajectory:
     * {@code h(t) = -a * t^2 + (yOff + a) * t}, where {@code yOff = target.y - oldTarget.y}.
     */
    public static Vector3d sampleStepPosition(Vector3d oldTarget, Vector3d target, double t, double a) {
        double yOff = target.y - oldTarget.y;
        double b = yOff + a;
        double height = -a * t * t + b * t;
        return new Vector3d(
                oldTarget.x + (target.x - oldTarget.x) * t,
                oldTarget.y + height,
                oldTarget.z + (target.z - oldTarget.z) * t
        );
    }

    /**
     * Returns adjacent limb indices {@code [index - 2, index + 2, horizontal]}
     * filtered to {@code [0, limbCount)}.
     */
    public static int[] adjacentIndices(int index, int limbCount) {
        if (limbCount <= 0 || index < 0 || index >= limbCount) {
            return new int[0];
        }
        int horizontal = (index % 2 == 0) ? index + 1 : index - 1;
        int[] candidates = {index - 2, index + 2, horizontal};
        int[] buffer = new int[candidates.length];
        int count = 0;
        for (int candidate : candidates) {
            if (candidate >= 0 && candidate < limbCount) {
                buffer[count++] = candidate;
            }
        }
        return Arrays.copyOf(buffer, count);
    }

    public boolean isGrounded() {
        return !this.stepping && this.pos.distanceSquared(this.oldTarget) < EPSILON_SQ;
    }

    public Vector3d getTarget() {
        return this.target;
    }

    public Vector3d getOldTarget() {
        return this.oldTarget;
    }

    public Vector3d getPos() {
        return this.pos;
    }

    public Vector3d getBaseOffset() {
        return this.baseOffset;
    }

    public double getParabolaStrength() {
        return this.parabolaStrength;
    }

    public void setParabolaStrength(double parabolaStrength) {
        this.parabolaStrength = parabolaStrength;
    }

    public double getStepT() {
        return this.stepT;
    }

    public boolean isStepping() {
        return this.stepping;
    }

    public boolean hasPlayedStepSound() {
        return this.playedStepSound;
    }

    public void setOnStep(Runnable onStep) {
        this.onStep = onStep;
    }
}
