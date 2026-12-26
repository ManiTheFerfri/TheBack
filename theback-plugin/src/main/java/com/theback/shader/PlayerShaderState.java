package com.theback.shader;

/**
 * Mutable per-player shader signaling state carried over the 23-bit {@code worldDay} channel.
 *
 * <p>Keeps three independent fields for bits {@code 0..7} ({@link #warpAngle()},
 * {@link #staticProgress()}, and {@link #cutsceneRollDeg()}) so overlapping effects never clobber
 * one another when {@link WorldDayCodec#encodeWorldDay(PlayerShaderState)} arbitrates the slot.
 */
public final class PlayerShaderState {
    private float warpAngle;
    private float staticProgress;
    private float cutsceneRollDeg;
    private float glitchTimer;
    private int overlayState;
    private long overlayGeneration;
    private int lightState;
    private boolean flashlightOn;
    private boolean isCutscene;
    private int levelId;
    private float poolroomsTimeOfDay;

    public PlayerShaderState() {
    }

    public PlayerShaderState(PlayerShaderState other) {
        this.warpAngle = other.warpAngle;
        this.staticProgress = other.staticProgress;
        this.cutsceneRollDeg = other.cutsceneRollDeg;
        this.glitchTimer = other.glitchTimer;
        this.overlayState = other.overlayState;
        this.overlayGeneration = other.overlayGeneration;
        this.lightState = other.lightState;
        this.flashlightOn = other.flashlightOn;
        this.isCutscene = other.isCutscene;
        this.levelId = other.levelId;
        this.poolroomsTimeOfDay = other.poolroomsTimeOfDay;
    }

    public float warpAngle() {
        return warpAngle;
    }

    public PlayerShaderState warpAngle(float warpAngle) {
        if (!Float.isFinite(warpAngle)) warpAngle = 0.0f;
        this.warpAngle = Math.clamp(warpAngle, 0.0f, WorldDayCodec.MAX_WARP_ANGLE);
        return this;
    }

    public float staticProgress() {
        return staticProgress;
    }

    public PlayerShaderState staticProgress(float staticProgress) {
        if (!Float.isFinite(staticProgress)) staticProgress = 0.0f;
        this.staticProgress = Math.clamp(staticProgress, 0.0f, 1.0f);
        return this;
    }

    public float cutsceneRollDeg() {
        return cutsceneRollDeg;
    }

    public PlayerShaderState cutsceneRollDeg(float cutsceneRollDeg) {
        if (!Float.isFinite(cutsceneRollDeg)) cutsceneRollDeg = 0.0f;
        this.cutsceneRollDeg = Math.clamp(cutsceneRollDeg, -180.0f, 180.0f);
        return this;
    }

    public float glitchTimer() {
        return glitchTimer;
    }

    public PlayerShaderState glitchTimer(float glitchTimer) {
        if (!Float.isFinite(glitchTimer)) glitchTimer = 0.0f;
        this.glitchTimer = Math.clamp(glitchTimer, 0.0f, 4.0f);
        return this;
    }

    public int overlayState() {
        return overlayState;
    }

    public PlayerShaderState overlayState(int overlayState) {
        this.overlayState = Math.clamp(overlayState, 0, 7);
        this.overlayGeneration++;
        return this;
    }

    public long overlayGeneration() {
        return overlayGeneration;
    }

    public int lightState() {
        return lightState;
    }

    public PlayerShaderState lightState(int lightState) {
        this.lightState = Math.clamp(lightState, 0, 3);
        return this;
    }

    public boolean flashlightOn() {
        return flashlightOn;
    }

    public PlayerShaderState flashlightOn(boolean flashlightOn) {
        this.flashlightOn = flashlightOn;
        return this;
    }

    public boolean isCutscene() {
        return isCutscene;
    }

    public PlayerShaderState isCutscene(boolean isCutscene) {
        this.isCutscene = isCutscene;
        return this;
    }

    public int levelId() {
        return levelId;
    }

    public PlayerShaderState levelId(int levelId) {
        this.levelId = Math.clamp(levelId, 0, 6);
        return this;
    }

    public float poolroomsTimeOfDay() {
        return poolroomsTimeOfDay;
    }

    public PlayerShaderState poolroomsTimeOfDay(float poolroomsTimeOfDay) {
        if (!Float.isFinite(poolroomsTimeOfDay)) poolroomsTimeOfDay = 0.0f;
        float wrapped = poolroomsTimeOfDay - (float) Math.floor(poolroomsTimeOfDay);
        this.poolroomsTimeOfDay = (wrapped >= 1.0f || wrapped < 0.0f) ? 0.0f : wrapped;
        return this;
    }

    public PlayerShaderState copy() {
        return new PlayerShaderState(this);
    }
}
