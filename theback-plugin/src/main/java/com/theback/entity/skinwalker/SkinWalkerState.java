package com.theback.entity.skinwalker;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Pure-Java state machine and capture/reveal/release/jumpscare/taunt logic for SkinWalker.
 *
 * <p>Intentionally free of Bukkit, Paper, BetterModel, and Simple Voice Chat imports so every
 * transition and precondition can be verified deterministically in headless unit tests.
 */
public final class SkinWalkerState {
    // Exact upstream en_us.json strings.
    public static final String FLAVOR_MOVE1 = "You can't move anything. ";
    public static final String FLAVOR_MOVE2 = "This isn't your body anymore";
    public static final String FLAVOR_INVENTORY = "That isn't your inventory anymore";
    public static final String FLAVOR_LEAVE = "There Is No Escape";
    public static final String FLAVOR_CHAT = "No one can hear you scream";
    public static final String TAUNT_1 = "Go ahead";
    public static final String TAUNT_2 = "Try to call out to your friends (T)";
    public static final String TAUNT_3 = "If it isn't already obvious your skin has been stolen. ";
    public static final String TAUNT_4 = "Don't be a jerk. Don't DM any of the other players";

    // Capture preconditions and FOV checks.
    public static final int MIN_INTERCOM_COUNT = 2;
    public static final double CAPTURE_VIEW_DISTANCE = 50.0;
    public static final double CAPTURE_VIEW_FOV_DEG = 70.0;

    // Suspicion and reveal thresholds.
    public static final int BASE_MAX_SUSPICION = 1800;
    public static final int PER_EXTRA_PLAYER_SUSPICION = 900;
    public static final int LOOK_DELAY_TICKS = 60;
    public static final double LOOK_BOX_HALF_EXTENT = 7.5;
    public static final double LOOK_CROSSHAIR_RANGE = 6.0;
    public static final int HIT_SUSPICION_GAIN = 100;
    public static final int REVEAL_AGE_TICKS = 2400;
    public static final int TRUE_FORM_RELEASE_AGE_TICKS = 1200;

    // Reveal timeline (ticks 0..220).
    public static final int REVEAL_BONE_CRACK_TICK = 9;
    public static final int REVEAL_BONE_CRACK_LONG_TICK = 39;
    public static final int REVEAL_SCREAM_TICK = 99;
    public static final int REVEAL_FLICKER_TICK = 110;
    public static final int REVEAL_LIGHTS_OFF_TICK = 195;
    public static final int REVEAL_COMPLETE_TICK = 220;

    // Release timeline (ticks 1..105).
    public static final int RELEASE_FLICKER_TICK = 1;
    public static final int RELEASE_EXECUTE_TICK = 80;
    public static final int RELEASE_COMPLETE_TICK = 105;

    // Jumpscare & release overlay timeline (milliseconds 0..14000).
    public static final int OVERLAY_NONE = 0;
    public static final int OVERLAY_BLACK_SCREEN = 1;
    public static final int OVERLAY_JUMPSCARE_BLACK = 3;
    public static final int OVERLAY_CREEPY_FACE_1 = 4;
    public static final int OVERLAY_CREEPY_FACE_2 = 5;
    public static final long JUMPSCARE_BLACK_END_MS = 2000L;
    public static final long JUMPSCARE_FACE1_END_MS = 12000L;
    public static final long JUMPSCARE_END_MS = 14000L;

    // Post-capture taunt schedule (ticks after textCount >= 2).
    public static final int TAUNT_TRIGGER_COUNT = 2;
    public static final int TAUNT_1_TICK = 100;
    public static final int TAUNT_2_TICK = 135;
    public static final int TAUNT_3_TICK = 300;

    // Sound event keys (namespace: theback).
    public static final String SOUND_BONE_CRACK = "theback:skinwalker_bone_crack";
    public static final String SOUND_BONE_CRACK_LONG = "theback:skinwalker_bone_crack_long";
    public static final String SOUND_REVEAL = "theback:skinwalker_reveal";
    public static final String SOUND_RELEASE = "theback:skinwalker_release";
    public static final String SOUND_JUMPSCARE = "theback:jumpscare";
    public static final String SOUND_NOTICE = "theback:skinwalker_notice";
    public static final String SOUND_AMBIENCE = "theback:skinwalker_ambience";
    public static final String SOUND_SNIFF = "theback:skinwalker_sniff";
    public static final String SOUND_FOOTSTEP = "theback:skinwalker_footstep";

    public enum LightDirective {
        NONE,
        FLICKER,
        OFF,
        ON
    }

    public enum AttemptType {
        MOVE,
        INVENTORY,
        LEAVE,
        CHAT
    }

    public enum TextColor {
        WHITE,
        RED,
        GOLD
    }

    @FunctionalInterface
    public interface LosChecker {
        boolean hasLineOfSight(double ax, double ay, double az, double bx, double by, double bz);
    }

    public record CaptureCandidate(
            UUID playerId,
            double x,
            double y,
            double z,
            double eyeX,
            double eyeY,
            double eyeZ,
            double lookX,
            double lookY,
            double lookZ,
            boolean spectatorOrCreative,
            boolean alive,
            boolean speaking,
            double speakingTime
    ) {
        public CaptureCandidate {
            Objects.requireNonNull(playerId, "playerId");
        }
    }

    public record RevealStep(
            int tick,
            boolean playTransition,
            String soundKey,
            float soundVolume,
            float soundPitch,
            LightDirective lightDirective,
            boolean turnOffFlashlights,
            boolean completeReveal
    ) {}

    public record ReleaseStep(
            int tick,
            LightDirective lightDirective,
            boolean executeRelease,
            boolean turnOffFlashlights,
            boolean completeRelease
    ) {}

    public record JumpscareStep(
            long elapsedMs,
            int overlayState,
            boolean playJumpscareSound,
            boolean stopOtherSounds,
            boolean finished
    ) {}

    public record FlavorMessage(
            String primaryText,
            TextColor primaryColor,
            String secondaryText,
            TextColor secondaryColor
    ) {
        public FlavorMessage {
            Objects.requireNonNull(primaryText, "primaryText");
            Objects.requireNonNull(primaryColor, "primaryColor");
        }

        public String plainText() {
            return secondaryText == null ? primaryText : primaryText + secondaryText;
        }
    }

    /**
     * Per-captured-player jumpscare, lock, and flavor/taunt state.
     */
    public static final class CapturedPlayerState {
        private UUID playerId;
        private boolean beingCaptured;
        private boolean hasBeenCaptured;
        private boolean beingReleased;
        private boolean jumpscareStarted;
        private long jumpscareStartMs;
        private int overlayState = OVERLAY_NONE;

        private boolean shownMove;
        private boolean shownInventory;
        private boolean shownLeave;
        private boolean shownChat;
        private int textCount;
        private boolean shownTextTaunt;
        private int tauntTick;

        public void beginCapture(UUID playerId, long nowMs) {
            this.playerId = Objects.requireNonNull(playerId, "playerId");
            this.beingCaptured = true;
            this.hasBeenCaptured = true;
            this.beingReleased = false;
            this.jumpscareStarted = false;
            this.jumpscareStartMs = nowMs;
            this.overlayState = OVERLAY_JUMPSCARE_BLACK;
            this.shownMove = false;
            this.shownInventory = false;
            this.shownLeave = false;
            this.shownChat = false;
            this.textCount = 0;
            this.shownTextTaunt = false;
            this.tauntTick = 0;
        }

        public JumpscareStep evaluateJumpscare(long nowMs) {
            if (!beingCaptured || beingReleased) {
                overlayState = OVERLAY_NONE;
                return new JumpscareStep(0L, OVERLAY_NONE, false, false, true);
            }
            boolean firstFrame = false;
            if (!jumpscareStarted) {
                jumpscareStarted = true;
                jumpscareStartMs = nowMs;
                firstFrame = true;
            }
            long elapsed = Math.max(0L, nowMs - jumpscareStartMs);
            if (elapsed < JUMPSCARE_BLACK_END_MS) {
                overlayState = OVERLAY_JUMPSCARE_BLACK;
                return new JumpscareStep(elapsed, OVERLAY_JUMPSCARE_BLACK, firstFrame, true, false);
            }
            if (elapsed < JUMPSCARE_FACE1_END_MS) {
                overlayState = OVERLAY_CREEPY_FACE_1;
                return new JumpscareStep(elapsed, OVERLAY_CREEPY_FACE_1, false, true, false);
            }
            if (elapsed < JUMPSCARE_END_MS) {
                overlayState = OVERLAY_CREEPY_FACE_2;
                return new JumpscareStep(elapsed, OVERLAY_CREEPY_FACE_2, false, true, false);
            }
            beingCaptured = false;
            overlayState = OVERLAY_NONE;
            return new JumpscareStep(elapsed, OVERLAY_NONE, false, false, true);
        }

        public Optional<FlavorMessage> recordAttempt(AttemptType type) {
            Objects.requireNonNull(type, "type");
            if (!hasBeenCaptured || beingCaptured || beingReleased) {
                return Optional.empty();
            }
            return switch (type) {
                case MOVE -> {
                    if (shownMove) {
                        yield Optional.empty();
                    }
                    shownMove = true;
                    textCount++;
                    yield Optional.of(new FlavorMessage(FLAVOR_MOVE1, TextColor.WHITE, FLAVOR_MOVE2, TextColor.RED));
                }
                case INVENTORY -> {
                    if (shownInventory) {
                        yield Optional.empty();
                    }
                    shownInventory = true;
                    textCount++;
                    yield Optional.of(new FlavorMessage(FLAVOR_INVENTORY, TextColor.RED, null, null));
                }
                case LEAVE -> {
                    if (shownLeave) {
                        yield Optional.empty();
                    }
                    shownLeave = true;
                    textCount++;
                    yield Optional.of(new FlavorMessage(FLAVOR_LEAVE, TextColor.RED, null, null));
                }
                case CHAT -> {
                    if (shownChat) {
                        yield Optional.empty();
                    }
                    shownChat = true;
                    textCount++;
                    yield Optional.of(new FlavorMessage(FLAVOR_CHAT, TextColor.RED, null, null));
                }
            };
        }

        public Optional<FlavorMessage> tickTaunt() {
            if (!hasBeenCaptured || beingCaptured || beingReleased || shownTextTaunt || shownChat || textCount < TAUNT_TRIGGER_COUNT) {
                return Optional.empty();
            }
            tauntTick++;
            if (tauntTick == TAUNT_1_TICK) {
                return Optional.of(new FlavorMessage(TAUNT_1, TextColor.RED, null, null));
            }
            if (tauntTick == TAUNT_2_TICK) {
                return Optional.of(new FlavorMessage(TAUNT_2, TextColor.GOLD, null, null));
            }
            if (tauntTick == TAUNT_3_TICK) {
                shownTextTaunt = true;
                return Optional.of(new FlavorMessage(TAUNT_3, TextColor.RED, TAUNT_4, TextColor.RED));
            }
            return Optional.empty();
        }

        public void markBeingReleased(boolean releasing) {
            this.beingReleased = releasing;
        }

        public void clear() {
            this.playerId = null;
            this.beingCaptured = false;
            this.hasBeenCaptured = false;
            this.beingReleased = false;
            this.jumpscareStarted = false;
            this.jumpscareStartMs = 0L;
            this.overlayState = OVERLAY_NONE;
            this.shownMove = false;
            this.shownInventory = false;
            this.shownLeave = false;
            this.shownChat = false;
            this.textCount = 0;
            this.shownTextTaunt = false;
            this.tauntTick = 0;
        }

        public UUID getPlayerId() {
            return playerId;
        }

        public boolean isBeingCaptured() {
            return beingCaptured;
        }

        public boolean hasBeenCaptured() {
            return hasBeenCaptured;
        }

        public boolean isBeingReleased() {
            return beingReleased;
        }

        public int getOverlayState() {
            return overlayState;
        }

        public int getTextCount() {
            return textCount;
        }

        public int getTauntTick() {
            return tauntTick;
        }

        public boolean isShownTextTaunt() {
            return shownTextTaunt;
        }

        public boolean isShownChat() {
            return shownChat;
        }
    }

    private final Map<UUID, Integer> lookDelays = new HashMap<>();

    private UUID targetPlayerUuid;
    private int age;
    private int suspicion;
    private int maxSuspicion;
    private boolean trueForm;
    private boolean beginReveal;
    private boolean beginRelease;
    private boolean transitionAnimationStarted;
    private int revealTick;
    private int releaseTick;
    private int trueFormTime;

    private boolean chasing;
    private boolean idle;
    private boolean noticing;
    private boolean shouldLookAtTarget = true;
    private boolean shouldActNatural;
    private boolean currentlyActingNatural;
    private boolean sneaking;

    public SkinWalkerState() {
        this(BASE_MAX_SUSPICION);
    }

    public SkinWalkerState(int initialPlayerCount) {
        this.maxSuspicion = maxSuspicion(initialPlayerCount);
    }

    public static int maxSuspicion(int playerCount) {
        return BASE_MAX_SUSPICION + PER_EXTRA_PLAYER_SUSPICION * (playerCount - 1);
    }

    /**
     * Returns {@code true} when {@code rawCommand} is permitted while the player is captured
     * (only commands containing {@code "release"}, case-insensitively).
     */
    public static boolean isCommandAllowedWhileCaptured(String rawCommand) {
        return rawCommand != null && rawCommand.toLowerCase(Locale.ROOT).contains("release");
    }

    /**
     * Evaluates whether an observer at {@code (eyeX, eyeY, eyeZ)} looking along
     * {@code (lookX, lookY, lookZ)} has {@code (targetX, targetY, targetZ)} within
     * {@code maxDistance} blocks and {@code maxHalfFovDeg} degrees of the look vector.
     */
    public static boolean isWithinFov(
            double eyeX, double eyeY, double eyeZ,
            double lookX, double lookY, double lookZ,
            double targetX, double targetY, double targetZ,
            double maxDistance,
            double maxHalfFovDeg
    ) {
        double dx = targetX - eyeX;
        double dy = targetY - eyeY;
        double dz = targetZ - eyeZ;
        double distSq = dx * dx + dy * dy + dz * dz;
        if (distSq > maxDistance * maxDistance) {
            return false;
        }
        if (distSq < 1.0e-12) {
            return true;
        }
        double lookLenSq = lookX * lookX + lookY * lookY + lookZ * lookZ;
        if (lookLenSq < 1.0e-12 || !Double.isFinite(lookLenSq)) {
            return false;
        }
        double dot = (dx * lookX + dy * lookY + dz * lookZ) / Math.sqrt(distSq * lookLenSq);
        double minCos = Math.cos(Math.toRadians(maxHalfFovDeg));
        return dot >= minCos;
    }

    /**
     * Selects the next SkinWalker capture target using exact upstream preconditions:
     * <ul>
     *     <li>Blocked when {@code intercomCount < 2 || totalPlayers < requireMinPlayers || done}.</li>
     *     <li>Rejects any candidate seen by another non-creative/spectator player within
     *         {@code 50m} inside {@code <= 70°} FOV with unobstructed LOS.</li>
     *     <li>When {@code svcAvailable}: rejects speaking players and chooses the remaining
     *         candidate with the lowest {@code speakingTime}.</li>
     *     <li>When {@code !svcAvailable}: chooses a random unseen candidate if
     *         {@code captureWithoutSvc == true}; otherwise returns {@link Optional#empty()}.</li>
     * </ul>
     */
    public static Optional<UUID> selectCaptureTarget(
            List<CaptureCandidate> candidates,
            int intercomCount,
            int totalPlayers,
            int requireMinPlayers,
            boolean done,
            boolean svcAvailable,
            boolean captureWithoutSvc,
            LosChecker hasLineOfSight,
            RandomGenerator rng
    ) {
        if (done || intercomCount < MIN_INTERCOM_COUNT || totalPlayers < requireMinPlayers) {
            return Optional.empty();
        }
        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        if (!svcAvailable && !captureWithoutSvc) {
            return Optional.empty();
        }

        LosChecker los = hasLineOfSight != null ? hasLineOfSight : (ax, ay, az, bx, by, bz) -> true;
        List<CaptureCandidate> eligible = new ArrayList<>();

        for (CaptureCandidate candidate : candidates) {
            if (candidate == null || !candidate.alive() || candidate.spectatorOrCreative()) {
                continue;
            }
            if (svcAvailable && candidate.speaking()) {
                continue;
            }
            if (isSeenByOther(candidate, candidates, los)) {
                continue;
            }
            eligible.add(candidate);
        }

        if (eligible.isEmpty()) {
            return Optional.empty();
        }

        if (svcAvailable) {
            eligible.sort(Comparator.comparingDouble(CaptureCandidate::speakingTime)
                    .thenComparing(CaptureCandidate::playerId));
            return Optional.of(eligible.get(0).playerId());
        }

        if (eligible.size() == 1 || rng == null) {
            return Optional.of(eligible.get(0).playerId());
        }
        return Optional.of(eligible.get(rng.nextInt(eligible.size())).playerId());
    }

    private static boolean isSeenByOther(
            CaptureCandidate target,
            List<CaptureCandidate> allCandidates,
            LosChecker los
    ) {
        for (CaptureCandidate observer : allCandidates) {
            if (observer == null || observer.playerId().equals(target.playerId())) {
                continue;
            }
            if (!observer.alive() || observer.spectatorOrCreative()) {
                continue;
            }
            boolean inFov = isWithinFov(
                    observer.eyeX(), observer.eyeY(), observer.eyeZ(),
                    observer.lookX(), observer.lookY(), observer.lookZ(),
                    target.x(), target.y() + 1.0, target.z(),
                    CAPTURE_VIEW_DISTANCE,
                    CAPTURE_VIEW_FOV_DEG
            );
            if (inFov && los.hasLineOfSight(
                    observer.eyeX(), observer.eyeY(), observer.eyeZ(),
                    target.x(), target.y() + 1.0, target.z())) {
                return true;
            }
        }
        return false;
    }

    public void reset() {
        resetForNewCapture(null, 1);
    }

    public void resetForNewCapture(UUID targetPlayerUuid, int playerCount) {
        this.targetPlayerUuid = targetPlayerUuid;
        this.age = 0;
        this.suspicion = 0;
        this.maxSuspicion = maxSuspicion(playerCount);
        this.trueForm = false;
        this.beginReveal = false;
        this.beginRelease = false;
        this.transitionAnimationStarted = false;
        this.revealTick = 0;
        this.releaseTick = 0;
        this.trueFormTime = 0;
        this.chasing = false;
        this.idle = false;
        this.noticing = false;
        this.shouldLookAtTarget = true;
        this.shouldActNatural = false;
        this.currentlyActingNatural = false;
        this.sneaking = false;
        this.lookDelays.clear();
    }

    /**
     * Advances the disguised entity age by one tick and checks reveal trigger.
     *
     * @return {@code true} if reveal was newly triggered on this tick
     */
    public boolean tickDisguiseAge() {
        if (trueForm || beginReveal) {
            return false;
        }
        age++;
        if (shouldTriggerReveal()) {
            beginReveal = true;
            revealTick = 0;
            transitionAnimationStarted = false;
            return true;
        }
        return false;
    }

    /**
     * Updates per-player {@code lookDelay} ({@code 60 -> 0}) and adds {@code +1} suspicion per
     * tick once the delay expires while {@code lookingAtEntity} is {@code true}.
     */
    public boolean tickLookSuspicion(UUID playerId, boolean lookingAtEntity) {
        Objects.requireNonNull(playerId, "playerId");
        if (trueForm || beginReveal) {
            return false;
        }
        if (!lookingAtEntity) {
            lookDelays.put(playerId, LOOK_DELAY_TICKS);
            return false;
        }
        int delay = lookDelays.getOrDefault(playerId, LOOK_DELAY_TICKS);
        if (delay <= 0) {
            suspicion++;
            if (shouldTriggerReveal()) {
                beginReveal = true;
                revealTick = 0;
                transitionAnimationStarted = false;
                return true;
            }
            return false;
        }
        lookDelays.put(playerId, delay - 1);
        return false;
    }

    public void resetLookDelay(UUID playerId) {
        if (playerId != null) {
            lookDelays.put(playerId, LOOK_DELAY_TICKS);
        }
    }

    public int getLookDelay(UUID playerId) {
        return lookDelays.getOrDefault(playerId, LOOK_DELAY_TICKS);
    }

    public void addHitSuspicion() {
        if (!trueForm && !beginReveal) {
            suspicion += HIT_SUSPICION_GAIN;
        }
    }

    public boolean shouldTriggerReveal() {
        return !trueForm && !beginReveal && (age >= REVEAL_AGE_TICKS || suspicion > maxSuspicion);
    }

    /**
     * Advances the reveal sequence ({@code t=0..220}) by one step.
     * The first call with {@code revealTick == 0} emits {@code playTransition=true} and advances
     * to {@code t=1}, then subsequent calls emit ticks {@code 2..220}.
     */
    public RevealStep stepReveal() {
        if (!beginReveal) {
            return new RevealStep(revealTick, false, null, 0.0f, 0.0f, LightDirective.NONE, false, false);
        }
        if (!transitionAnimationStarted) {
            transitionAnimationStarted = true;
            return new RevealStep(0, true, null, 0.0f, 0.0f, LightDirective.NONE, false, false);
        }
        revealTick++;
        int t = revealTick;
        String soundKey = null;
        float volume = 0.0f;
        float pitch = 1.0f;
        LightDirective light = LightDirective.NONE;
        boolean flashlightsOff = false;
        boolean complete = false;

        if (t == REVEAL_BONE_CRACK_TICK) {
            soundKey = SOUND_BONE_CRACK;
            volume = 10.0f;
        } else if (t == REVEAL_BONE_CRACK_LONG_TICK) {
            soundKey = SOUND_BONE_CRACK_LONG;
            volume = 10.0f;
        } else if (t == REVEAL_SCREAM_TICK) {
            soundKey = SOUND_REVEAL;
            volume = 100.0f;
        } else if (t == REVEAL_FLICKER_TICK) {
            light = LightDirective.FLICKER;
        } else if (t == REVEAL_LIGHTS_OFF_TICK) {
            light = LightDirective.OFF;
            flashlightsOff = true;
        } else if (t >= REVEAL_COMPLETE_TICK) {
            light = LightDirective.ON;
            complete = true;
            beginReveal = false;
            trueForm = true;
            revealTick = 0;
            transitionAnimationStarted = false;
        }

        return new RevealStep(t, false, soundKey, volume, pitch, light, flashlightsOff, complete);
    }

    /**
     * Advances {@code trueFormTime} while in true form; triggers {@code beginRelease} at
     * {@value #TRUE_FORM_RELEASE_AGE_TICKS} ticks.
     */
    public boolean tickTrueFormAge() {
        if (!trueForm || beginRelease) {
            return false;
        }
        trueFormTime++;
        if (trueFormTime >= TRUE_FORM_RELEASE_AGE_TICKS) {
            beginRelease = true;
            releaseTick = 0;
            return true;
        }
        return false;
    }

    /**
     * Advances the release sequence ({@code t=1..105}) by one tick.
     * At {@code t >= 105}, resets {@code releaseTick = 0} so subsequent captures start cleanly.
     */
    public ReleaseStep stepRelease() {
        if (!beginRelease) {
            return new ReleaseStep(releaseTick, LightDirective.NONE, false, false, false);
        }
        releaseTick++;
        int t = releaseTick;
        LightDirective light = LightDirective.NONE;
        boolean executeRelease = false;
        boolean flashlightsOff = false;
        boolean complete = false;

        if (t == RELEASE_FLICKER_TICK) {
            light = LightDirective.FLICKER;
        } else if (t == RELEASE_EXECUTE_TICK) {
            light = LightDirective.OFF;
            executeRelease = true;
            flashlightsOff = true;
        } else if (t >= RELEASE_COMPLETE_TICK) {
            light = LightDirective.ON;
            complete = true;
            beginRelease = false;
            trueForm = false;
            trueFormTime = 0;
            releaseTick = 0; // Critical fix: reset so a 2nd /skinwalker capture works cleanly.
        }

        return new ReleaseStep(t, light, executeRelease, flashlightsOff, complete);
    }

    // Getters & setters.
    public UUID getTargetPlayerUuid() {
        return targetPlayerUuid;
    }

    public void setTargetPlayerUuid(UUID targetPlayerUuid) {
        this.targetPlayerUuid = targetPlayerUuid;
    }

    public int getAge() {
        return age;
    }

    public void setAge(int age) {
        this.age = age;
    }

    public int getSuspicion() {
        return suspicion;
    }

    public void setSuspicion(int suspicion) {
        this.suspicion = suspicion;
    }

    public int getMaxSuspicion() {
        return maxSuspicion;
    }

    public void setMaxSuspicion(int maxSuspicion) {
        this.maxSuspicion = maxSuspicion;
    }

    public boolean isTrueForm() {
        return trueForm;
    }

    public void setTrueForm(boolean trueForm) {
        this.trueForm = trueForm;
    }

    public boolean isBeginReveal() {
        return beginReveal;
    }

    public void setBeginReveal(boolean beginReveal) {
        this.beginReveal = beginReveal;
        if (beginReveal) {
            this.revealTick = 0;
            this.transitionAnimationStarted = false;
        }
    }

    public boolean isBeginRelease() {
        return beginRelease;
    }

    public void setBeginRelease(boolean beginRelease) {
        this.beginRelease = beginRelease;
        if (beginRelease) {
            this.releaseTick = 0;
        }
    }

    public int getRevealTick() {
        return revealTick;
    }

    public int getReleaseTick() {
        return releaseTick;
    }

    public int getTrueFormTime() {
        return trueFormTime;
    }

    public void setTrueFormTime(int trueFormTime) {
        this.trueFormTime = trueFormTime;
    }

    public boolean isChasing() {
        return chasing;
    }

    public void setChasing(boolean chasing) {
        this.chasing = chasing;
    }

    public boolean isIdle() {
        return idle;
    }

    public void setIdle(boolean idle) {
        this.idle = idle;
    }

    public boolean isNoticing() {
        return noticing;
    }

    public void setNoticing(boolean noticing) {
        this.noticing = noticing;
    }

    public boolean shouldLookAtTarget() {
        return shouldLookAtTarget;
    }

    public void setShouldLookAtTarget(boolean shouldLookAtTarget) {
        this.shouldLookAtTarget = shouldLookAtTarget;
    }

    public boolean shouldActNatural() {
        return shouldActNatural;
    }

    public void setShouldActNatural(boolean shouldActNatural) {
        this.shouldActNatural = shouldActNatural;
    }

    public boolean isCurrentlyActingNatural() {
        return currentlyActingNatural;
    }

    public void setCurrentlyActingNatural(boolean currentlyActingNatural) {
        this.currentlyActingNatural = currentlyActingNatural;
    }

    public boolean isSneaking() {
        return sneaking;
    }

    public void setSneaking(boolean sneaking) {
        this.sneaking = sneaking;
    }
}
