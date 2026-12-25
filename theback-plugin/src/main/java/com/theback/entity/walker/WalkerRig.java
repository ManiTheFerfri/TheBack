package com.theback.entity.walker;

import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * BetterModel-free rig abstraction driven by {@link WalkerController}.
 * Concrete BetterModel bindings live exclusively in {@link WalkerBetterModelRig}
 * so the plugin runs cleanly when BetterModel is not installed.
 */
public interface WalkerRig extends AutoCloseable {
    WalkerRig NOOP = new WalkerRig() {
        @Override
        public void updateRoot(Quaternionf rootRot) {
        }

        @Override
        public void updateLegSegment(int legIndex1Based, int segmentIndex1Based, Vector3f localPos, Quaternionf localRot) {
        }

        @Override
        public void close() {
        }
    };

    void updateRoot(Quaternionf rootRot);

    void updateLegSegment(int legIndex1Based, int segmentIndex1Based, Vector3f localPos, Quaternionf localRot);

    @Override
    void close();
}
