package com.theback.entity.walker;

import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.animation.AnimationIterator;
import kr.toxicity.model.api.animation.AnimationModifier;
import kr.toxicity.model.api.bone.RenderedBone;
import kr.toxicity.model.api.data.renderer.ModelRenderer;
import kr.toxicity.model.api.tracker.EntityTracker;
import kr.toxicity.model.api.tracker.TrackerModifier;
import org.bukkit.entity.Entity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Isolated BetterModel {@code 3.9.0} adapter for the Walker rig.
 *
 * <p>All {@code kr.toxicity.model.api.*} references in the Walker subsystem are strictly
 * confined to this class, which {@link WalkerController} loads only when BetterModel is enabled.
 */
public final class WalkerBetterModelRig implements WalkerRig {
    public static final String MODEL_NAME = "walker";
    public static final String IDLE_ANIMATION = "idle";
    public static final String ROOT_BONE = "root";
    public static final String EYES_BONE = "eyes";

    // Use AnimationModifier.Builder's default startTicks=1 (never .start(0)) so tick 1 runs with
    // interpolationDuration() >= 1 and BetterModel 3.9.0 invokes position/localRot modifiers.
    private static final AnimationModifier IDLE_MODIFIER = AnimationModifier.builder()
            .type(AnimationIterator.Type.LOOP)
            .build();

    private static final int FULL_BRIGHT_BLOCK = 15;
    private static final int FULL_BRIGHT_SKY = 15;

    private final EntityTracker tracker;
    private final AtomicReference<Quaternionf> rootRot = new AtomicReference<>(new Quaternionf());
    private final SegmentState[][] legs;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private static final class SegmentState {
        final AtomicReference<Vector3f> pos = new AtomicReference<>(new Vector3f());
        final AtomicReference<Quaternionf> rot = new AtomicReference<>(new Quaternionf());
    }

    private WalkerBetterModelRig(EntityTracker tracker) {
        this.tracker = tracker;
        this.legs = new SegmentState[WalkerPhysics.LEG_COUNT][];

        // Lock EntityBodyRotator so BetterModel never applies a second, lagged yaw rotation on top of
        // WalkerPhysics.computeRootBoneQuaternion (anchor stays at yaw=0, pitch=0).
        this.tracker.bodyRotator().lockRotation(true);

        // Register each bone modifier exactly once because BetterModel chains modifiers via Function.andThen.
        RenderedBone rootBone = tracker.bone(ROOT_BONE);
        if (rootBone != null) {
            rootBone.addLocalRotModifier(bone -> true, existing -> new Quaternionf(this.rootRot.get()));
        }

        // Apply fullbright (15, 15) on the "eyes" bone display (and any child display nodes).
        RenderedBone eyesBone = tracker.bone(EYES_BONE);
        if (eyesBone != null) {
            eyesBone.flatten().forEach(b ->
                    b.applyAtDisplay(bone -> true, display -> display.brightness(FULL_BRIGHT_BLOCK, FULL_BRIGHT_SKY))
            );
        }

        for (int legIdx = 0; legIdx < WalkerPhysics.LEG_COUNT; legIdx++) {
            int segCount = WalkerPhysics.getLegSegmentLengths(legIdx).length;
            SegmentState[] segments = new SegmentState[segCount];
            int legNum = legIdx + 1;
            for (int segIdx = 0; segIdx < segCount; segIdx++) {
                SegmentState state = new SegmentState();
                segments[segIdx] = state;
                String boneName = "segment" + (segIdx + 1) + "_leg" + legNum;
                RenderedBone segmentBone = tracker.bone(boneName);
                if (segmentBone != null) {
                    // BetterModel 3.9.0 computes child bone display position as bone.group.getPosition() + modifierOutput
                    // (since defaultFrame = bone - parent telescopes with parent.after and root.group.getPosition(), and
                    // legN parents are unrotated/unscaled with no position modifier). Subtract the baked model-space
                    // pivot (origin.invertXZ() / 16) to convert BoneTransformMath's absolute entity-local position to an offset.
                    Vector3f bakedRestPos = new Vector3f(segmentBone.getGroup().getPosition());
                    state.pos.set(new Vector3f(bakedRestPos));
                    segmentBone.addPositionModifier(
                            bone -> true,
                            existing -> new Vector3f(existing).add(state.pos.get()).sub(bakedRestPos)
                    );
                    segmentBone.addLocalRotModifier(bone -> true, existing -> new Quaternionf(state.rot.get()));
                }
            }
            this.legs[legIdx] = segments;
        }

        // Start looping 1-tick ladder "idle" animation (default startTicks=1) so BetterModel 3.9.0
        // invokes position & localRot modifiers on root and all 34 leg segments from tick 1.
        this.tracker.animate(IDLE_ANIMATION, IDLE_MODIFIER);
    }

    /**
     * Attaches the {@code walker} BetterModel rig to {@code carrier}.
     * Returns {@link WalkerRig#NOOP} if the model blueprint is not loaded or tracker creation fails.
     */
    public static WalkerRig create(Entity carrier) {
        Objects.requireNonNull(carrier, "carrier");
        Optional<ModelRenderer> rendererOpt = BetterModel.model(MODEL_NAME);
        if (rendererOpt.isEmpty()) {
            return WalkerRig.NOOP;
        }
        EntityTracker tracker = rendererOpt.get().create(
                kr.toxicity.model.api.bukkit.platform.BukkitAdapter.adapt(carrier),
                TrackerModifier.DEFAULT
        );
        if (tracker == null) {
            return WalkerRig.NOOP;
        }
        return new WalkerBetterModelRig(tracker);
    }

    @Override
    public void updateRoot(Quaternionf rootRot) {
        if (this.closed.get() || rootRot == null) {
            return;
        }
        this.rootRot.set(new Quaternionf(rootRot));
    }

    @Override
    public void updateLegSegment(int legIndex1Based, int segmentIndex1Based, Vector3f localPos, Quaternionf localRot) {
        if (this.closed.get()) {
            return;
        }
        int legIdx = legIndex1Based - 1;
        int segIdx = segmentIndex1Based - 1;
        if (legIdx < 0 || legIdx >= this.legs.length) {
            return;
        }
        SegmentState[] segments = this.legs[legIdx];
        if (segIdx < 0 || segIdx >= segments.length) {
            return;
        }
        SegmentState state = segments[segIdx];
        if (localPos != null) {
            state.pos.set(new Vector3f(localPos));
        }
        if (localRot != null) {
            state.rot.set(new Quaternionf(localRot));
        }
    }

    @Override
    public void close() {
        if (this.closed.compareAndSet(false, true)) {
            this.tracker.close();
        }
    }
}
