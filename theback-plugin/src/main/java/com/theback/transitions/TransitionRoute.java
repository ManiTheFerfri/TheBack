package com.theback.transitions;

import com.theback.level.BackroomsLevelId;

import java.util.List;
import java.util.Objects;

/**
 * Canonical definitions of all 9 Backrooms cross-dimension transition routes, the 16 Level 324
 * Poolrooms puddle coordinates, and Level 324 wool teleporter actions.
 *
 * <p>All coordinates, delays, and thresholds match upstream {@code Level0..324BackroomsLevel},
 * {@code PlayerComponent}, and {@code ClientWrapper}.
 */
public enum TransitionRoute {
    L0_TO_L1(
            BackroomsLevelId.LEVEL0,
            BackroomsLevelId.LEVEL1,
            30,
            BackroomsLevelId.LEVEL1.spawnPos(),
            0.0f,
            false
    ),
    L1_TO_L2(
            BackroomsLevelId.LEVEL1,
            BackroomsLevelId.LEVEL2,
            30,
            BackroomsLevelId.LEVEL2.spawnPos(),
            0.0f,
            false
    ),
    L1_TO_L324(
            BackroomsLevelId.LEVEL1,
            BackroomsLevelId.LEVEL324,
            30,
            new BackroomsLevelId.SpawnPos(53.0, 65.0, 21.0),
            -90.0f,
            false
    ),
    L2_TO_POOLROOMS(
            BackroomsLevelId.LEVEL2,
            BackroomsLevelId.POOLROOMS,
            110,
            BackroomsLevelId.POOLROOMS.spawnPos(),
            0.0f,
            false
    ),
    POOLROOMS_TO_INFGRASS(
            BackroomsLevelId.POOLROOMS,
            BackroomsLevelId.INFINITE_FIELD,
            1,
            BackroomsLevelId.INFINITE_FIELD.spawnPos(),
            0.0f,
            true
    ),
    INFGRASS_TO_OVERWORLD(
            BackroomsLevelId.INFINITE_FIELD,
            BackroomsLevelId.OVERWORLD,
            1,
            BackroomsLevelId.OVERWORLD.spawnPos(),
            0.0f,
            true
    ),
    INFGRASS_TO_LEVEL0_STUCK(
            BackroomsLevelId.INFINITE_FIELD,
            BackroomsLevelId.LEVEL0,
            1,
            BackroomsLevelId.LEVEL0.spawnPos(),
            0.0f,
            true
    ),
    L324_TO_INFGRASS(
            BackroomsLevelId.LEVEL324,
            BackroomsLevelId.INFINITE_FIELD,
            40,
            BackroomsLevelId.INFINITE_FIELD.spawnPos(),
            0.0f,
            false
    ),
    L324_TO_POOLROOMS(
            BackroomsLevelId.LEVEL324,
            BackroomsLevelId.POOLROOMS,
            10,
            BackroomsLevelId.POOLROOMS.spawnPos(),
            0.0f,
            false
    );

    public static final String RED_DIRT_BLOCK_ID = "spb-revamped:red_dirt";
    public static final double PUDDLE_DISTANCE_SQ_EXCLUSIVE = 4.0;
    public static final double LEVEL324_POOL_MAX_Y = 20.0;
    public static final double LEVEL0_TO_1_MAX_Y = 11.0;
    public static final double LEVEL1_TO_2_MAX_Y = 12.0;
    public static final double LEVEL1_TO_324_MIN_Y = 26.0;
    public static final double POOLROOMS_EXIT_MIN_Y_EXCLUSIVE = 52.0;
    public static final double POOLROOMS_EXIT_MAX_Y_EXCLUSIVE = 60.0;
    public static final double INFGRASS_EXIT_MIN_Y_EXCLUSIVE = 57.5;
    public static final double LEVEL324_INFGRASS_ORIGIN_X = 0.0;
    public static final double LEVEL324_INFGRASS_ORIGIN_Y = 65.0;
    public static final double LEVEL324_INFGRASS_ORIGIN_Z = 0.0;

    public static final int LIGHTS_OUT_STAY_TICKS = 80;
    public static final int L2_POOL_BLACKSCREEN_STAY_TICKS = 20;
    public static final int POOL_INFGRASS_BLACKSCREEN_STAY_TICKS = 60;
    public static final int L324_INFGRASS_BLACKSCREEN_STAY_TICKS = 20;
    public static final int L324_POOL_BLACKSCREEN_STAY_TICKS = 20;

    public static final double WOOL_YELLOW_DELTA_Y = 64.0;
    public static final double WOOL_RED_DELTA_Y = -64.0;
    public static final double WOOL_GREEN_RAMP_DELTA_Y = -65.0;
    public static final int GREEN_WOOL_TICK_STEP = 4;
    public static final int GREEN_WOOL_MAX_TICK = 120;
    public static final float GREEN_WOOL_TIMER_DIVISOR = 30.0f;
    public static final float GREEN_WOOL_TRIGGER_THRESHOLD = 3.0f;
    public static final float TRANSITION_GLITCH_DIVISOR = 120.0f;

    /**
     * All 16 puddle center coordinates in Level 324 matching upstream {@code Level324Backroomslevel}.
     */
    public record PuddleCoord(float x, float z) {
        public double distanceSquared(double px, double pz) {
            double dx = px - x;
            double dz = pz - z;
            return dx * dx + dz * dz;
        }
    }

    public static final List<PuddleCoord> PUDDLE_COORDS = List.of(
            new PuddleCoord(300.0f, 0.0f),
            new PuddleCoord(-300.0f, 0.0f),
            new PuddleCoord(0.0f, 300.0f),
            new PuddleCoord(0.0f, -300.0f),
            new PuddleCoord(150.0f, 150.0f),
            new PuddleCoord(150.0f, -150.0f),
            new PuddleCoord(-150.0f, 150.0f),
            new PuddleCoord(-150.0f, -150.0f),
            new PuddleCoord(100.0f, 200.0f),
            new PuddleCoord(100.0f, -200.0f),
            new PuddleCoord(-100.0f, 200.0f),
            new PuddleCoord(-100.0f, -200.0f),
            new PuddleCoord(200.0f, 100.0f),
            new PuddleCoord(-200.0f, 100.0f),
            new PuddleCoord(200.0f, -100.0f),
            new PuddleCoord(-200.0f, -100.0f)
    );

    /**
     * Outcome of evaluating Level 324 wool teleporters for one player tick.
     */
    public enum WoolAction {
        NONE,
        YELLOW_UP_64,
        RED_DOWN_64,
        GREEN_RAMPING,
        GREEN_RAMP_DOWN_65,
        GLITCH_DECAY
    }

    public record WoolTickResult(
            WoolAction action,
            double deltaY,
            int nextGlitchTick,
            float nextGlitchTimer,
            boolean resetGlitch
    ) {
        public WoolTickResult {
            Objects.requireNonNull(action, "action");
        }
    }

    private final BackroomsLevelId from;
    private final BackroomsLevelId to;
    private final int delayTicks;
    private final BackroomsLevelId.SpawnPos defaultDestination;
    private final float yawDelta;
    private final boolean resetFallDistance;

    TransitionRoute(
            BackroomsLevelId from,
            BackroomsLevelId to,
            int delayTicks,
            BackroomsLevelId.SpawnPos defaultDestination,
            float yawDelta,
            boolean resetFallDistance
    ) {
        this.from = Objects.requireNonNull(from, "from");
        this.to = Objects.requireNonNull(to, "to");
        this.delayTicks = delayTicks;
        this.defaultDestination = Objects.requireNonNull(defaultDestination, "defaultDestination");
        this.yawDelta = yawDelta;
        this.resetFallDistance = resetFallDistance;
    }

    public BackroomsLevelId from() {
        return from;
    }

    public BackroomsLevelId to() {
        return to;
    }

    public int delayTicks() {
        return delayTicks;
    }

    public BackroomsLevelId.SpawnPos defaultDestination() {
        return defaultDestination;
    }

    public float yawDelta() {
        return yawDelta;
    }

    public boolean resetFallDistance() {
        return resetFallDistance;
    }
}
