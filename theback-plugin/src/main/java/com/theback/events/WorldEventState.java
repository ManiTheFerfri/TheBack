package com.theback.events;

/**
 * Per-level mutable state owned by {@link WorldEventScheduler}.
 *
 * <p>Stores an <strong>unwrapped</strong> {@link #getPoolroomsTimeOfDay()} (advancing
 * {@code 0.0 -> 0.25 -> 0.5 -> 0.75 -> 1.0}) so {@code PoolroomsSunset} interpolates forward across
 * {@code 0.75 -> 1.0} rather than rewinding through {@code 0.0} (unlike
 * {@code PlayerShaderState.poolroomsTimeOfDay}, which auto-wraps {@code 1.0 -> 0.0}).
 */
public final class WorldEventState {
    public static final int INITIAL_DELAY_TICKS = 1800;

    private int blackoutCount;
    private int intercomCount;
    private boolean isWarping;
    private int warpTick;
    private float warpAngle;

    private float poolroomsTimeOfDay;
    private boolean poolroomsSunsetTransitioning;
    private float poolroomsVisualTimeOfDay;

    private int delay = INITIAL_DELAY_TICKS;
    private int ticks;
    private BackroomsEvent activeEvent;

    public WorldEventState() {
        this(INITIAL_DELAY_TICKS);
    }

    public WorldEventState(int initialDelayTicks) {
        if (initialDelayTicks < 0) {
            throw new IllegalArgumentException("initialDelayTicks must be >= 0, got " + initialDelayTicks);
        }
        this.delay = initialDelayTicks;
    }

    public int getBlackoutCount() {
        return blackoutCount;
    }

    public void setBlackoutCount(int blackoutCount) {
        this.blackoutCount = blackoutCount;
    }

    public void incrementBlackoutCount() {
        this.blackoutCount++;
    }

    public int getIntercomCount() {
        return intercomCount;
    }

    public void setIntercomCount(int intercomCount) {
        this.intercomCount = intercomCount;
    }

    public void incrementIntercomCount() {
        this.intercomCount++;
    }

    public boolean isWarping() {
        return isWarping;
    }

    public void setWarping(boolean warping) {
        this.isWarping = warping;
    }

    public int getWarpTick() {
        return warpTick;
    }

    public void setWarpTick(int warpTick) {
        this.warpTick = warpTick;
    }

    public float getWarpAngle() {
        return warpAngle;
    }

    public void setWarpAngle(float warpAngle) {
        this.warpAngle = warpAngle;
    }

    /**
     * Unwrapped Poolrooms logical time-of-day ({@code 0.0, 0.25, 0.5, 0.75, 1.0}); wraps
     * {@code 1.0 -> 0.0} strictly inside {@link AllEvents.PoolroomsSunset#finish}.
     */
    public float getPoolroomsTimeOfDay() {
        return poolroomsTimeOfDay;
    }

    public void setPoolroomsTimeOfDay(float poolroomsTimeOfDay) {
        this.poolroomsTimeOfDay = poolroomsTimeOfDay;
    }

    public boolean isPoolroomsSunsetTransitioning() {
        return poolroomsSunsetTransitioning;
    }

    public void setPoolroomsSunsetTransitioning(boolean poolroomsSunsetTransitioning) {
        this.poolroomsSunsetTransitioning = poolroomsSunsetTransitioning;
    }

    /**
     * Smoothly interpolated visual Poolrooms time-of-day synced to {@code WorldDayShaderChannel}.
     */
    public float getPoolroomsVisualTimeOfDay() {
        return poolroomsVisualTimeOfDay;
    }

    public void setPoolroomsVisualTimeOfDay(float poolroomsVisualTimeOfDay) {
        this.poolroomsVisualTimeOfDay = poolroomsVisualTimeOfDay;
    }

    /**
     * Matches upstream {@code PoolroomsBackroomsLevel.isNoon()}: {@code true} except at
     * {@code 0.25} and {@code 0.75}.
     */
    public boolean isPoolroomsNoon() {
        return poolroomsTimeOfDay != 0.25f && poolroomsTimeOfDay != 0.75f;
    }

    public int getDelay() {
        return delay;
    }

    public void setDelay(int delay) {
        this.delay = delay;
    }

    public int getTicks() {
        return ticks;
    }

    public void setTicks(int ticks) {
        this.ticks = ticks;
    }

    public void incrementTicks() {
        this.ticks++;
    }

    public BackroomsEvent getActiveEvent() {
        return activeEvent;
    }

    public void setActiveEvent(BackroomsEvent activeEvent) {
        this.activeEvent = activeEvent;
    }
}
