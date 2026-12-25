package com.theback.entity.skinwalker;

import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.animation.AnimationModifier;
import kr.toxicity.model.api.bone.RenderedBone;
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter;
import kr.toxicity.model.api.data.renderer.ModelRenderer;
import kr.toxicity.model.api.player.PlayerLimb;
import kr.toxicity.model.api.profile.ModelProfile;
import kr.toxicity.model.api.tracker.EntityTracker;
import kr.toxicity.model.api.tracker.TrackerModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Isolated BetterModel {@code 3.9.0} adapter for the SkinWalker disguise, reveal, and true-form
 * rigs.
 *
 * <p>All {@code kr.toxicity.model.api.*} references in the SkinWalker subsystem are strictly
 * confined to this class, which {@link SkinWalkerManager} loads only when BetterModel is enabled.
 *
 * <p>Because BetterModel chains {@code addLocalRotModifier} and {@code addPositionModifier} via
 * {@code Function.andThen}, every bone modifier is registered exactly ONCE per tracker creation
 * and reads lock-free {@link AtomicReference} slots updated on each tick.
 */
public final class SkinWalkerBetterModelRig implements SkinWalkerRig {
    public static final String DISGUISE_MODEL_NAME = "skin_walker_disguise";
    public static final String FINAL_MODEL_NAME = "skin_walker_final";
    public static final String FALLBACK_LIMB_NAME = "steve";
    public static final String TRANSITION_ANIMATION = "transition";

    public static final String BODY_BONE = "body";
    public static final String HEAD_BONE = "head";
    public static final String EYES_BONE = "headwear";

    public static final int LEG_COUNT = 4;
    public static final int SEGMENTS_PER_LEG = 4;

    private static final int FULL_BRIGHT_BLOCK = 15;
    private static final int FULL_BRIGHT_SKY = 15;
    private static final float MAX_HEAD_YAW_OFFSET_DEG = 50.0f;
    private static final float LOOK_SMOOTH_FACTOR = 0.28f;

    private static final Map<String, PlayerLimb> DISGUISE_LIMB_MAPPERS = Map.of(
            "head", PlayerLimb.HEAD,
            "right_arm", PlayerLimb.RIGHT_ARM,
            "left_arm", PlayerLimb.LEFT_ARM,
            "body", PlayerLimb.CHEST,
            "right_leg", PlayerLimb.RIGHT_LEG,
            "left_leg", PlayerLimb.LEFT_LEG
    );

    // Do NOT bind HEAD or headwear on true form: those use custom final_form_head_texture.png & skinwalker_eyes.png.
    private static final Map<String, PlayerLimb> TRUE_FORM_LIMB_MAPPERS = Map.of(
            "right_arm", PlayerLimb.RIGHT_ARM,
            "left_arm", PlayerLimb.LEFT_ARM,
            "body", PlayerLimb.CHEST,
            "right_leg", PlayerLimb.RIGHT_LEG,
            "left_leg", PlayerLimb.LEFT_LEG
    );

    private final AtomicReference<EntityTracker> activeTracker = new AtomicReference<>();
    private final AtomicReference<ModelProfile.Uncompleted> profileRef;
    private final AtomicBoolean trueForm = new AtomicBoolean(false);
    private final AtomicBoolean usingLimbFallback = new AtomicBoolean(false);
    private final AtomicBoolean transitionAnimActive = new AtomicBoolean(false);
    private final AtomicBoolean transitionFallbackActive = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    // Lock-free modifier slots registered ONCE per tracker.
    private final AtomicReference<Vector3f> bodyPosRef = new AtomicReference<>(new Vector3f());
    private final AtomicReference<Quaternionf> bodyRotRef = new AtomicReference<>(new Quaternionf());
    private final AtomicReference<Quaternionf> headRotRef = new AtomicReference<>(new Quaternionf());
    private final SegmentState[][] legs = new SegmentState[LEG_COUNT][SEGMENTS_PER_LEG];

    private float smoothedHeadYawOffsetDeg;
    private float smoothedHeadPitchDeg;
    private float fallbackTransitionTicks;
    private float trueFormHeadPitchOffsetDeg;

    private static final class SegmentState {
        final AtomicReference<Vector3f> pos = new AtomicReference<>(new Vector3f());
        final AtomicReference<Quaternionf> rot = new AtomicReference<>(new Quaternionf());
    }

    private SkinWalkerBetterModelRig(ModelProfile.Uncompleted profile) {
        this.profileRef = new AtomicReference<>(profile);
        for (int legIdx = 0; legIdx < LEG_COUNT; legIdx++) {
            for (int segIdx = 0; segIdx < SEGMENTS_PER_LEG; segIdx++) {
                this.legs[legIdx][segIdx] = new SegmentState();
            }
        }
    }

    /**
     * Creates and attaches the SkinWalker disguise rig (primary {@code skin_walker_disguise},
     * fallback {@code limb("steve")}) to {@code carrier}. Returns {@link SkinWalkerRig#NOOP} if
     * neither blueprint is available or tracker creation fails.
     */
    public static SkinWalkerRig create(Entity carrier, Player capturedPlayer, UUID capturedUuid) {
        Objects.requireNonNull(carrier, "carrier");
        try {
            ModelProfile.Uncompleted profile = resolveProfile(capturedPlayer, capturedUuid);
            SkinWalkerBetterModelRig rig = new SkinWalkerBetterModelRig(profile);
            if (!rig.attachDisguiseTracker(carrier, profile)) {
                return SkinWalkerRig.NOOP;
            }
            return rig;
        } catch (LinkageError | RuntimeException ex) {
            return SkinWalkerRig.NOOP;
        }
    }

    private static ModelProfile.Uncompleted resolveProfile(Player capturedPlayer, UUID capturedUuid) {
        if (capturedPlayer != null) {
            return ModelProfile.of(BukkitAdapter.adapt(capturedPlayer)).asUncompleted();
        }
        if (capturedUuid != null) {
            return ModelProfile.of(capturedUuid);
        }
        return ModelProfile.UNKNOWN.asUncompleted();
    }

    private boolean attachDisguiseTracker(Entity carrier, ModelProfile.Uncompleted profile) {
        Optional<ModelRenderer> disguiseOpt = BetterModel.model(DISGUISE_MODEL_NAME);
        if (disguiseOpt.isPresent()) {
            try {
                EntityTracker tracker = disguiseOpt.get().create(
                        BukkitAdapter.adapt(carrier),
                        profile,
                        TrackerModifier.DEFAULT
                );
                if (tracker != null) {
                    bindLimbMappers(tracker, DISGUISE_LIMB_MAPPERS);
                    bindSharedBodyAndHeadModifiers(tracker);
                    this.usingLimbFallback.set(false);
                    replaceTracker(tracker);
                    return true;
                }
            } catch (RuntimeException ignored) {
                // Fall back to BetterModel.limb("steve") below.
            }
        }

        Optional<ModelRenderer> limbOpt = BetterModel.limb(FALLBACK_LIMB_NAME);
        if (limbOpt.isEmpty()) {
            return false;
        }
        EntityTracker fallbackTracker = limbOpt.get().create(
                BukkitAdapter.adapt(carrier),
                profile,
                TrackerModifier.DEFAULT
        );
        if (fallbackTracker == null) {
            return false;
        }
        bindSharedBodyAndHeadModifiers(fallbackTracker);
        this.usingLimbFallback.set(true);
        replaceTracker(fallbackTracker);
        return true;
    }

    private static void bindLimbMappers(EntityTracker tracker, Map<String, PlayerLimb> mappers) {
        for (Map.Entry<String, PlayerLimb> entry : mappers.entrySet()) {
            RenderedBone bone = tracker.bone(entry.getKey());
            if (bone != null) {
                try {
                    bone.setItemMapper(entry.getValue());
                } catch (RuntimeException ignored) {
                    // Leave bone with blueprint mapper if limb binding is rejected.
                }
            }
        }
    }

    private void bindSharedBodyAndHeadModifiers(EntityTracker tracker) {
        RenderedBone bodyBone = tracker.bone(BODY_BONE);
        if (bodyBone != null) {
            bodyBone.addPositionModifier(bone -> true, existing -> new Vector3f(existing).add(this.bodyPosRef.get()));
            bodyBone.addLocalRotModifier(bone -> true, existing -> new Quaternionf(existing).mul(this.bodyRotRef.get()));
        }
        RenderedBone headBone = tracker.bone(HEAD_BONE);
        if (headBone != null) {
            headBone.addLocalRotModifier(bone -> true, existing ->
                    this.transitionAnimActive.get() ? existing : new Quaternionf(existing).mul(this.headRotRef.get()));
        }
    }

    private void bindTrueFormModifiers(EntityTracker tracker) {
        bindLimbMappers(tracker, TRUE_FORM_LIMB_MAPPERS);

        RenderedBone eyesBone = tracker.bone(EYES_BONE);
        if (eyesBone != null) {
            eyesBone.flatten().forEach(b ->
                    b.applyAtDisplay(bone -> true, display -> display.brightness(FULL_BRIGHT_BLOCK, FULL_BRIGHT_SKY))
            );
        }

        bindSharedBodyAndHeadModifiers(tracker);

        for (int legIdx = 0; legIdx < LEG_COUNT; legIdx++) {
            int legNum = legIdx + 1;
            for (int segIdx = 0; segIdx < SEGMENTS_PER_LEG; segIdx++) {
                SegmentState state = this.legs[legIdx][segIdx];
                String boneName = "seg" + (segIdx + 1) + "_leg" + legNum;
                RenderedBone segmentBone = tracker.bone(boneName);
                if (segmentBone != null) {
                    // BetterModel 3.9.0 computes child bone display position as bone.group.getPosition() + modifierOutput
                    // (since defaultFrame = bone - parent telescopes with parent.after and root.group.getPosition(), and
                    // legs/legN parents are unrotated/unscaled with no position modifier). Subtract the baked model-space
                    // pivot (origin.invertXZ() / 16) to convert BoneTransformMath's absolute entity-local position to an offset.
                    Vector3f bakedRestPos = new Vector3f(segmentBone.getGroup().getPosition());
                    state.pos.set(new Vector3f(bakedRestPos));
                    segmentBone.addPositionModifier(
                            bone -> true,
                            existing -> new Vector3f(existing).add(state.pos.get()).sub(bakedRestPos)
                    );
                    segmentBone.addLocalRotModifier(bone -> true, existing -> new Quaternionf(existing).mul(state.rot.get()));
                }
            }
        }
    }

    private void replaceTracker(EntityTracker next) {
        EntityTracker previous = this.activeTracker.getAndSet(next);
        if (previous != null) {
            previous.close();
        }
    }

    @Override
    public void playTransitionAnimation() {
        if (this.closed.get() || this.trueForm.get()) {
            return;
        }
        EntityTracker tracker = this.activeTracker.get();
        if (tracker == null) {
            return;
        }
        if (this.usingLimbFallback.get()) {
            this.fallbackTransitionTicks = 0.0f;
            this.transitionFallbackActive.set(true);
            return;
        }
        try {
            this.transitionAnimActive.set(true);
            boolean started = tracker.animate(
                    TRANSITION_ANIMATION,
                    AnimationModifier.DEFAULT_WITH_PLAY_ONCE,
                    () -> this.transitionAnimActive.set(false)
            );
            if (!started) {
                this.transitionAnimActive.set(false);
                this.fallbackTransitionTicks = 0.0f;
                this.transitionFallbackActive.set(true);
            }
        } catch (RuntimeException ignored) {
            // Fall back to procedural reveal tilt/jitter if animation clip is missing.
            this.transitionAnimActive.set(false);
            this.fallbackTransitionTicks = 0.0f;
            this.transitionFallbackActive.set(true);
        }
    }

    @Override
    public void switchToTrueForm(Entity carrier) {
        if (this.closed.get() || carrier == null) {
            return;
        }
        this.trueForm.set(true);
        this.transitionAnimActive.set(false);
        this.transitionFallbackActive.set(false);
        this.bodyPosRef.set(new Vector3f());
        this.bodyRotRef.set(new Quaternionf());

        EntityTracker old = this.activeTracker.getAndSet(null);
        if (old != null) {
            old.close();
        }

        try {
            Optional<ModelRenderer> finalOpt = BetterModel.model(FINAL_MODEL_NAME);
            if (finalOpt.isEmpty()) {
                return;
            }
            ModelProfile.Uncompleted profile = this.profileRef.get();
            EntityTracker tracker = finalOpt.get().create(
                    BukkitAdapter.adapt(carrier),
                    profile,
                    TrackerModifier.DEFAULT
            );
            if (tracker == null) {
                return;
            }
            bindTrueFormModifiers(tracker);
            replaceTracker(tracker);
        } catch (LinkageError | RuntimeException ignored) {
            // Leave closed cleanly without crashing server tick.
        }
    }

    @Override
    public void updateHeadLook(float headYawDeg, float bodyYawDeg, float pitchDeg) {
        if (this.closed.get()) {
            return;
        }
        float rawYawDiff = wrapDegrees(headYawDeg - bodyYawDeg);
        float clampedYaw = clamp(rawYawDiff, -MAX_HEAD_YAW_OFFSET_DEG, MAX_HEAD_YAW_OFFSET_DEG);
        float clampedPitch = clamp(sanitizeFloat(pitchDeg), -90.0f, 90.0f);

        float alpha = easeInOutCubic(LOOK_SMOOTH_FACTOR);
        this.smoothedHeadYawOffsetDeg += wrapDegrees(clampedYaw - this.smoothedHeadYawOffsetDeg) * alpha;
        this.smoothedHeadPitchDeg += (clampedPitch - this.smoothedHeadPitchDeg) * alpha;

        float totalPitch = this.trueForm.get()
                ? this.smoothedHeadPitchDeg + this.trueFormHeadPitchOffsetDeg
                : this.smoothedHeadPitchDeg;

        if (!this.transitionAnimActive.get() || this.trueForm.get()) {
            Quaternionf headRot = new Quaternionf()
                    .rotateY((float) Math.toRadians(-this.smoothedHeadYawOffsetDeg))
                    .rotateX((float) Math.toRadians(totalPitch));
            this.headRotRef.set(headRot);
        }

        if (this.transitionFallbackActive.get() && !this.trueForm.get()) {
            this.fallbackTransitionTicks += 1.0f;
            float progress = clamp(this.fallbackTransitionTicks / SkinWalkerState.REVEAL_COMPLETE_TICK, 0.0f, 1.0f);
            float jitter = (float) Math.sin(this.fallbackTransitionTicks * 1.9f) * (0.04f + 0.14f * progress);
            float tiltRad = (float) Math.toRadians(28.0f * progress) + jitter * 0.5f;
            this.bodyRotRef.set(new Quaternionf().rotateZ(tiltRad).rotateX(jitter * 0.35f));
            this.bodyPosRef.set(new Vector3f(jitter, -0.15f * progress, jitter * 0.5f));
        }
    }

    @Override
    public void updateTrueFormTorso(Vector3f torsoOffset, float headPitchOffsetDeg) {
        if (this.closed.get()) {
            return;
        }
        if (torsoOffset != null
                && Float.isFinite(torsoOffset.x)
                && Float.isFinite(torsoOffset.y)
                && Float.isFinite(torsoOffset.z)) {
            this.bodyPosRef.set(new Vector3f(torsoOffset));
        }
        this.trueFormHeadPitchOffsetDeg = sanitizeFloat(headPitchOffsetDeg);
        float totalPitch = this.smoothedHeadPitchDeg + this.trueFormHeadPitchOffsetDeg;
        if (!this.transitionAnimActive.get() || this.trueForm.get()) {
            Quaternionf headRot = new Quaternionf()
                    .rotateY((float) Math.toRadians(-this.smoothedHeadYawOffsetDeg))
                    .rotateX((float) Math.toRadians(totalPitch));
            this.headRotRef.set(headRot);
        }
    }

    @Override
    public void updateLegSegment(int leg1Based, int seg1Based, Vector3f localPos, Quaternionf localRot) {
        if (this.closed.get()) {
            return;
        }
        int legIdx = leg1Based - 1;
        int segIdx = seg1Based - 1;
        if (legIdx < 0 || legIdx >= LEG_COUNT || segIdx < 0 || segIdx >= SEGMENTS_PER_LEG) {
            return;
        }
        SegmentState state = this.legs[legIdx][segIdx];
        if (localPos != null
                && Float.isFinite(localPos.x)
                && Float.isFinite(localPos.y)
                && Float.isFinite(localPos.z)) {
            state.pos.set(new Vector3f(localPos));
        }
        if (localRot != null
                && Float.isFinite(localRot.x)
                && Float.isFinite(localRot.y)
                && Float.isFinite(localRot.z)
                && Float.isFinite(localRot.w)) {
            state.rot.set(new Quaternionf(localRot));
        }
    }

    @Override
    public void close() {
        if (this.closed.compareAndSet(false, true)) {
            this.transitionAnimActive.set(false);
            this.transitionFallbackActive.set(false);
            EntityTracker tracker = this.activeTracker.getAndSet(null);
            if (tracker != null) {
                tracker.close();
            }
        }
    }

    private static float easeInOutCubic(float t) {
        float x = clamp(t, 0.0f, 1.0f);
        return x < 0.5f ? 4.0f * x * x * x : 1.0f - (float) Math.pow(-2.0f * x + 2.0f, 3.0) / 2.0f;
    }

    private static float wrapDegrees(float deg) {
        float wrapped = deg % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        } else if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float sanitizeFloat(float value) {
        return Float.isFinite(value) ? value : 0.0f;
    }
}
