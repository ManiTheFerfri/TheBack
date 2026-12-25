package com.theback.entity.skinwalker;

import org.bukkit.entity.Entity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * BetterModel-free rig abstraction for SkinWalker disguise, reveal, and true-form rendering.
 *
 * <p>All {@code kr.toxicity.model.api.*} references live strictly inside
 * {@link SkinWalkerBetterModelRig} so the plugin runs cleanly without BetterModel installed.
 */
public interface SkinWalkerRig extends AutoCloseable {
    SkinWalkerRig NOOP = new SkinWalkerRig() {
        @Override
        public void switchToTrueForm(Entity carrier) {
        }

        @Override
        public void playTransitionAnimation() {
        }

        @Override
        public void updateHeadLook(float headYawDeg, float bodyYawDeg, float pitchDeg) {
        }

        @Override
        public void updateTrueFormTorso(Vector3f torsoOffset, float headPitchOffsetDeg) {
        }

        @Override
        public void updateLegSegment(int leg1Based, int seg1Based, Vector3f localPos, Quaternionf localRot) {
        }

        @Override
        public void close() {
        }
    };

    void switchToTrueForm(Entity carrier);

    void playTransitionAnimation();

    void updateHeadLook(float headYawDeg, float bodyYawDeg, float pitchDeg);

    void updateTrueFormTorso(Vector3f torsoOffset, float headPitchOffsetDeg);

    void updateLegSegment(int leg1Based, int seg1Based, Vector3f localPos, Quaternionf localRot);

    @Override
    void close();
}
