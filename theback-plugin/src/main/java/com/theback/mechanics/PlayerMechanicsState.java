package com.theback.mechanics;

/**
 * Per-player mechanics state shared across stamina, {@code ContinuedSprintFix},
 * and entity visibility tracking.
 */
public final class PlayerMechanicsState {
    public static final int MAX_STAMINA = 300;
    public static final int DEFAULT_VISIBILITY_TIMER = 15;
    public static final int DEFAULT_VISIBILITY_COOLDOWN = 20;
    public static final int DEFAULT_TALKING_TOO_LOUD_TIMER = 20;

    // Stamina / ContinuedSprintFix state
    private int stamina = MAX_STAMINA;
    private boolean tired = false;
    private boolean shouldStopSprinting = true;
    private Long fullStaminaSinceMs = null;
    private boolean actionBarShown = false;

    // Entity visibility state
    private int visibilityTimer = DEFAULT_VISIBILITY_TIMER;
    private int visibilityTimerCooldown = 0;
    private boolean visibleToEntity = false;
    private boolean talkingTooLoud = false;
    private int talkingTooLoudTimer = DEFAULT_TALKING_TOO_LOUD_TIMER;

    // Horizontal movement tracking for visibility speed delta
    private boolean hasPrevHorizontalPos = false;
    private double prevX = 0.0;
    private double prevZ = 0.0;

    public int getStamina() {
        return stamina;
    }

    public void setStamina(int stamina) {
        this.stamina = stamina;
    }

    public boolean isTired() {
        return tired;
    }

    public void setTired(boolean tired) {
        this.tired = tired;
    }

    /**
     * Upstream {@code ContinuedSprintFix} flag: defaults {@code true}, becomes {@code false}
     * on {@code START_SPRINTING} and {@code true} on {@code STOP_SPRINTING}.
     */
    public boolean shouldStopSprinting() {
        return shouldStopSprinting;
    }

    public void setShouldStopSprinting(boolean shouldStopSprinting) {
        this.shouldStopSprinting = shouldStopSprinting;
    }

    public boolean wantsSprint() {
        return !shouldStopSprinting;
    }

    public void setWantsSprint(boolean wantsSprint) {
        this.shouldStopSprinting = !wantsSprint;
    }

    public Long getFullStaminaSinceMs() {
        return fullStaminaSinceMs;
    }

    public void setFullStaminaSinceMs(Long fullStaminaSinceMs) {
        this.fullStaminaSinceMs = fullStaminaSinceMs;
    }

    public boolean isActionBarShown() {
        return actionBarShown;
    }

    public void setActionBarShown(boolean actionBarShown) {
        this.actionBarShown = actionBarShown;
    }

    public int getVisibilityTimer() {
        return visibilityTimer;
    }

    public void setVisibilityTimer(int visibilityTimer) {
        this.visibilityTimer = visibilityTimer;
    }

    public int getVisibilityTimerCooldown() {
        return visibilityTimerCooldown;
    }

    public void setVisibilityTimerCooldown(int visibilityTimerCooldown) {
        this.visibilityTimerCooldown = visibilityTimerCooldown;
    }

    public boolean isVisibleToEntity() {
        return visibleToEntity;
    }

    public void setVisibleToEntity(boolean visibleToEntity) {
        this.visibleToEntity = visibleToEntity;
    }

    public boolean isTalkingTooLoud() {
        return talkingTooLoud;
    }

    public void setTalkingTooLoud(boolean talkingTooLoud) {
        this.talkingTooLoud = talkingTooLoud;
    }

    public int getTalkingTooLoudTimer() {
        return talkingTooLoudTimer;
    }

    public void setTalkingTooLoudTimer(int talkingTooLoudTimer) {
        this.talkingTooLoudTimer = talkingTooLoudTimer;
    }

    public void resetTalkingTooLoudTimer() {
        this.talkingTooLoudTimer = DEFAULT_TALKING_TOO_LOUD_TIMER;
    }

    public void resetPrevHorizontalPos() {
        this.hasPrevHorizontalPos = false;
        this.prevX = 0.0;
        this.prevZ = 0.0;
    }

    /**
     * Records the player's current horizontal coordinates and returns the horizontal
     * distance moved since the previous observation ({@code 0.0} on the first call).
     */
    public double updateHorizontalSpeed(double x, double z) {
        if (!hasPrevHorizontalPos) {
            hasPrevHorizontalPos = true;
            prevX = x;
            prevZ = z;
            return 0.0;
        }
        double dx = x - prevX;
        double dz = z - prevZ;
        prevX = x;
        prevZ = z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    public void resetStamina() {
        this.stamina = MAX_STAMINA;
        this.tired = false;
        this.shouldStopSprinting = true;
        this.fullStaminaSinceMs = null;
        this.actionBarShown = false;
    }

    public void resetVisibility() {
        this.visibilityTimer = DEFAULT_VISIBILITY_TIMER;
        this.visibilityTimerCooldown = 0;
        this.visibleToEntity = false;
        this.talkingTooLoud = false;
        this.talkingTooLoudTimer = DEFAULT_TALKING_TOO_LOUD_TIMER;
        resetPrevHorizontalPos();
    }

    public void reset() {
        resetStamina();
        resetVisibility();
    }
}
