package com.theback.events;

import com.theback.cutscene.CutsceneEasing;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import com.theback.shader.WorldDayCodec;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * All 12 active Backrooms world events ported with exact upstream durations, sound cues, light
 * transitions, Level 2 warp unwinding, and Poolrooms sunset interpolation.
 */
public final class AllEvents {
    private AllEvents() {
    }

    public static Optional<BackroomsEvent> createForLevel(BackroomsLevelId level, String eventName) {
        if (level == null || eventName == null || eventName.isBlank()) {
            return Optional.empty();
        }
        String key = eventName.trim().toLowerCase(Locale.ROOT);
        return switch (level) {
            case LEVEL0 -> switch (key) {
                case "flicker" -> Optional.of(new LightLevelFlicker());
                case "blackout" -> Optional.of(new LightLevelBlackout());
                case "intercom" -> Optional.of(new Level0IntercomBasic());
                case "music" -> Optional.of(new Level0Music());
                default -> Optional.empty();
            };
            case LEVEL1 -> switch (key) {
                case "flicker" -> Optional.of(new LightLevelFlicker());
                case "blackout" -> Optional.of(new Level1Blackout());
                case "ambience" -> Optional.of(new Level1Ambience());
                default -> Optional.empty();
            };
            case LEVEL2 -> switch (key) {
                case "warp" -> Optional.of(new Level2Warp());
                case "ambience" -> Optional.of(new Level2Ambience());
                default -> Optional.empty();
            };
            case POOLROOMS -> switch (key) {
                case "sunset" -> Optional.of(new PoolroomsSunset());
                case "ambience" -> Optional.of(new PoolroomsAmbience());
                default -> Optional.empty();
            };
            case INFINITE_FIELD -> switch (key) {
                case "ambience" -> Optional.of(new InfiniteGrassAmbience());
                default -> Optional.empty();
            };
            case LEVEL324 -> switch (key) {
                case "flicker" -> Optional.of(new LightLevelFlicker());
                case "ambience" -> Optional.of(new ScreechSoundEvent());
                default -> Optional.empty();
            };
            case OVERWORLD -> Optional.empty();
        };
    }

    public static List<String> eventNamesForLevel(BackroomsLevelId level) {
        if (level == null) {
            return List.of();
        }
        return switch (level) {
            case LEVEL0 -> List.of("flicker", "blackout", "intercom", "music");
            case LEVEL1 -> List.of("flicker", "blackout", "ambience");
            case LEVEL2 -> List.of("warp", "ambience");
            case POOLROOMS -> List.of("sunset", "ambience");
            case INFINITE_FIELD -> List.of("ambience");
            case LEVEL324 -> List.of("flicker", "ambience");
            case OVERWORLD -> List.of();
        };
    }

    private static boolean hasLights(BackroomsLevelId level) {
        return level == BackroomsLevelId.LEVEL0
                || level == BackroomsLevelId.LEVEL1
                || level == BackroomsLevelId.LEVEL324;
    }

    /**
     * Event 1: {@code LightLevelFlicker} (L0, L1, L324) — {@code 200t}.
     */
    public static final class LightLevelFlicker extends BackroomsEvent {
        public static final int DURATION_TICKS = 200;

        @Override
        public void init(EventHost host) {
            if (!hasLights(host.levelId())) {
                return;
            }
            host.setLightState(LightState.FLICKER);
        }

        @Override
        public void finish(EventHost host) {
            super.finish(host);
            if (!hasLights(host.levelId())) {
                return;
            }
            host.setLightState(LightState.ON);
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }
    }

    /**
     * Event 2: {@code LightLevelBlackout} (L0) — {@code 20t} when permanent blackout latch is
     * enabled, or {@code 600t} timed blackout restoring lights with {@link EventSounds#LIGHTS_ON}
     * when disabled.
     */
    public static final class LightLevelBlackout extends BackroomsEvent {
        public static final int DURATION_TICKS = 20;
        public static final int TIMED_DURATION_TICKS = 600;

        private boolean permanentLatch = true;

        @Override
        public void init(EventHost host) {
            if (!hasLights(host.levelId())) {
                return;
            }
            this.permanentLatch = host.isLevel0PermanentBlackoutLatch();
            if (host.getLightState() != LightState.BLACKOUT) {
                host.setLightState(LightState.BLACKOUT);
                host.playSound(EventSounds.LIGHTS_OUT);
            }
        }

        @Override
        public void finish(EventHost host) {
            super.finish(host);
            if (!hasLights(host.levelId())) {
                return;
            }
            host.setLightState(LightState.ON);
            if (!this.permanentLatch) {
                host.playSound(EventSounds.LIGHTS_ON);
            }
        }

        @Override
        public int duration() {
            return this.permanentLatch ? DURATION_TICKS : TIMED_DURATION_TICKS;
        }
    }

    /**
     * Event 3: {@code Level0IntercomBasic} (L0) — {@code 200t} (basic/reversed) or {@code 800t}
     * (friend, with light choreography at ticks {@code 460}, {@code 528}, {@code 656}).
     */
    public static final class Level0IntercomBasic extends BackroomsEvent {
        public static final int DEFAULT_DURATION_TICKS = 200;
        public static final int FRIEND_DURATION_TICKS = 800;
        public static final int FRIEND_FLICKER_TICK = 460;
        public static final int FRIEND_LIGHTS_OUT_TICK = 528;
        public static final int FRIEND_LIGHTS_ON_TICK = 656;
        public static final int INTERCOM_Y_LEVEL = 25;
        public static final int INTERCOM_RANGE = 20;

        private boolean friend;
        private boolean lightsAltered;
        private int duration = DEFAULT_DURATION_TICKS;

        @Override
        public void init(EventHost host) {
            if (host.levelId() != BackroomsLevelId.LEVEL0) {
                return;
            }
            WorldEventState state = host.state();
            RandomGenerator rng = host.random();
            int intercomCount = state.getIntercomCount();

            if (intercomCount <= 1) {
                String sound = rng.nextBoolean() ? EventSounds.INTERCOM_BASIC1 : EventSounds.INTERCOM_BASIC2;
                host.playSoundWithRandLocation(sound, INTERCOM_Y_LEVEL, INTERCOM_RANGE);
            } else if (intercomCount == 2) {
                host.playSoundWithRandLocation(EventSounds.INTERCOM_REVERSED, INTERCOM_Y_LEVEL, INTERCOM_RANGE);
            } else {
                // Upstream nextBetween(1, 1) -> always 100% friend.
                host.playSoundWithRandLocation(EventSounds.INTERCOM_FRIEND, INTERCOM_Y_LEVEL, INTERCOM_RANGE);
                this.friend = true;
                this.duration = FRIEND_DURATION_TICKS;
            }

            state.incrementIntercomCount();
        }

        @Override
        public void tick(int ticks, EventHost host) {
            if (host.levelId() != BackroomsLevelId.LEVEL0 || !this.friend) {
                return;
            }
            if (ticks == FRIEND_FLICKER_TICK) {
                host.setLightState(LightState.FLICKER);
                this.lightsAltered = true;
            } else if (ticks == FRIEND_LIGHTS_OUT_TICK) {
                host.setLightState(LightState.OFF);
                this.lightsAltered = true;
                host.playSound(EventSounds.LIGHTS_OUT);
            } else if (ticks == FRIEND_LIGHTS_ON_TICK) {
                host.setLightState(LightState.ON);
                this.lightsAltered = false;
            }
        }

        @Override
        public void finish(EventHost host) {
            super.finish(host);
            if (host.levelId() == BackroomsLevelId.LEVEL0 && this.lightsAltered) {
                host.setLightState(LightState.ON);
                this.lightsAltered = false;
            }
        }

        @Override
        public int duration() {
            return this.duration;
        }

        public boolean isFriend() {
            return this.friend;
        }
    }

    /**
     * Event 4: {@code Level0Music} (L0) — {@code 980t} when {@code intercomCount > 2}, otherwise
     * falls back to intercom cues ({@code 200t}) and increments {@code intercomCount}.
     */
    public static final class Level0Music extends BackroomsEvent {
        public static final int MUSIC_DURATION_TICKS = 980;
        public static final int FALLBACK_DURATION_TICKS = 200;

        private int duration = MUSIC_DURATION_TICKS;

        @Override
        public void init(EventHost host) {
            if (host.levelId() != BackroomsLevelId.LEVEL0) {
                return;
            }
            WorldEventState state = host.state();
            RandomGenerator rng = host.random();
            int intercomCount = state.getIntercomCount();

            if (intercomCount > 2) {
                int choice = rng.nextInt(1, 4);
                String sound = switch (choice) {
                    case 1 -> EventSounds.CREEPY_MUSIC1;
                    case 2 -> EventSounds.CREEPY_MUSIC2;
                    default -> EventSounds.FAR_CROWD;
                };
                host.playSoundWithRandLocation(sound, Level0IntercomBasic.INTERCOM_Y_LEVEL,
                        Level0IntercomBasic.INTERCOM_RANGE);
            } else {
                if (intercomCount == 2) {
                    host.playSoundWithRandLocation(EventSounds.INTERCOM_REVERSED,
                            Level0IntercomBasic.INTERCOM_Y_LEVEL, Level0IntercomBasic.INTERCOM_RANGE);
                } else {
                    String sound = rng.nextBoolean() ? EventSounds.INTERCOM_BASIC1 : EventSounds.INTERCOM_BASIC2;
                    host.playSoundWithRandLocation(sound,
                            Level0IntercomBasic.INTERCOM_Y_LEVEL, Level0IntercomBasic.INTERCOM_RANGE);
                }
                this.duration = FALLBACK_DURATION_TICKS;
                state.incrementIntercomCount();
            }
        }

        @Override
        public int duration() {
            return this.duration;
        }
    }

    /**
     * Event 5: {@code Level1Ambience} (L1) — {@code 1200t}.
     */
    public static final class Level1Ambience extends BackroomsEvent {
        public static final int DURATION_TICKS = 1200;

        @Override
        public void init(EventHost host) {
            int choice = host.random().nextInt(1, 5);
            String sound = switch (choice) {
                case 1 -> EventSounds.LEVEL1_AMBIENCE1;
                case 2 -> EventSounds.LEVEL1_AMBIENCE2;
                case 3 -> EventSounds.LEVEL1_AMBIENCE3;
                default -> EventSounds.LEVEL1_AMBIENCE4;
            };
            host.playDistantSound(sound);
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }
    }

    /**
     * Event 6: {@code Level1Blackout} (L1) — {@code 600t} with Smiler spawn cadence ({@code 80t}
     * delay countdown matching upstream).
     */
    public static final class Level1Blackout extends BackroomsEvent {
        public static final int DURATION_TICKS = 600;
        public static final int SMILER_SPAWN_DELAY_TICKS = 80;

        private int smilerSpawnDelay = SMILER_SPAWN_DELAY_TICKS;

        @Override
        public void init(EventHost host) {
            if (host.levelId() != BackroomsLevelId.LEVEL1) {
                return;
            }
            if (host.getLightState() != LightState.BLACKOUT) {
                host.setLightState(LightState.BLACKOUT);
                host.playSound(EventSounds.LIGHTS_OUT);
            }
        }

        @Override
        public void tick(int ticks, EventHost host) {
            if (host.levelId() != BackroomsLevelId.LEVEL1) {
                return;
            }
            this.smilerSpawnDelay--;
            if (this.smilerSpawnDelay >= 0) {
                return;
            }
            if (host.attemptSmilerSpawn()) {
                this.smilerSpawnDelay = SMILER_SPAWN_DELAY_TICKS;
            }
        }

        @Override
        public void finish(EventHost host) {
            super.finish(host);
            if (host.levelId() != BackroomsLevelId.LEVEL1) {
                return;
            }
            host.setLightState(LightState.ON);
            host.playSound(EventSounds.LIGHTS_ON);
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }
    }

    /**
     * Event 7: {@code Level2Ambience} (L2) — {@code 200t} (creaking1/2) or {@code 720t}
     * (level2_ambience).
     */
    public static final class Level2Ambience extends BackroomsEvent {
        public static final int CREAKING_DURATION_TICKS = 200;
        public static final int AMBIENCE_DURATION_TICKS = 720;

        private int duration = CREAKING_DURATION_TICKS;

        @Override
        public void init(EventHost host) {
            int choice = host.random().nextInt(1, 4);
            String sound;
            switch (choice) {
                case 1 -> sound = EventSounds.CREAKING1;
                case 2 -> sound = EventSounds.CREAKING2;
                default -> {
                    sound = EventSounds.LEVEL2_AMBIENCE;
                    this.duration = AMBIENCE_DURATION_TICKS;
                }
            }
            host.playLevel2Sound(sound);
        }

        @Override
        public int duration() {
            return this.duration;
        }
    }

    /**
     * Event 8: {@code Level2Warp} (L2) — {@code 1200t} warping plus smooth unwinding to
     * {@code warpAngle == 0 || |warpAngle - WARP_PERIOD * 0.5f| < 1e-5f} (tick {@code 1250}),
     * matching {@code SPBRevampedClient.java:598-605}.
     */
    public static final class Level2Warp extends BackroomsEvent {
        public static final int DURATION_TICKS = 1200;
        public static final float WARP_PERIOD = WorldDayCodec.MAX_WARP_ANGLE; // 0.03141592f
        public static final float WARP_RATE = 0.002f;
        public static final float UNWIND_EPSILON = 1e-5f;

        @Override
        public void init(EventHost host) {
            if (host.levelId() != BackroomsLevelId.LEVEL2) {
                return;
            }
            host.state().setWarping(true);
        }

        @Override
        public void finish(EventHost host) {
            super.finish(host);
            if (host.levelId() != BackroomsLevelId.LEVEL2) {
                return;
            }
            host.state().setWarping(false);
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }

        /**
         * Advances the Level 2 warp phase by 1 tick and pushes the resulting angle to
         * {@code WorldDayShaderChannel}. Continues unwinding after {@code isWarping} clears until
         * the wave hits {@code 0} or {@code WARP_PERIOD * 0.5f} (within {@code 1e-5f}).
         */
        public static void advanceWarpTick(WorldEventState state, EventHost host) {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(host, "host");
            if (!state.isWarping() && state.getWarpTick() == 0) {
                if (state.getWarpAngle() != 0.0f) {
                    state.setWarpAngle(0.0f);
                    host.syncWarpAngle(0.0f);
                }
                return;
            }
            int nextTick = state.getWarpTick() + 1;
            float angle = computeWarpAngle(nextTick);
            boolean reachedRest = !state.isWarping()
                    && (angle == 0.0f || Math.abs(angle - (WARP_PERIOD * 0.5f)) < UNWIND_EPSILON);
            if (reachedRest) {
                state.setWarpTick(0);
                state.setWarpAngle(0.0f);
                host.syncWarpAngle(0.0f);
            } else {
                state.setWarpTick(nextTick);
                state.setWarpAngle(angle);
                host.syncWarpAngle(angle);
            }
        }

        public static float computeWarpAngle(int tick) {
            float raw = (tick * WARP_PERIOD) * WARP_RATE;
            float mod = raw % WARP_PERIOD;
            return mod < 0.0f ? mod + WARP_PERIOD : mod;
        }
    }

    /**
     * Event 9: {@code PoolroomsAmbience} (Poolrooms) — {@code 200t}.
     */
    public static final class PoolroomsAmbience extends BackroomsEvent {
        public static final int DURATION_TICKS = 200;

        @Override
        public void init(EventHost host) {
            int choice = host.random().nextInt(1, 5);
            String sound = switch (choice) {
                case 1 -> EventSounds.POOLROOMS_SPLASH1;
                case 2 -> EventSounds.POOLROOMS_SPLASH2;
                case 3 -> EventSounds.POOLROOMS_DRIP1;
                default -> EventSounds.POOLROOMS_DRIP2;
            };
            host.playDistantSound(sound);
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }
    }

    /**
     * Event 10: {@code PoolroomsSunset} (Poolrooms) — {@code 200t} event with {@code 160t}
     * ({@code 8000ms}) {@code easeInOutQuad} visual interpolation.
     *
     * <p>Advances the unwrapped {@link WorldEventState#getPoolroomsTimeOfDay()} by {@code +0.25f}
     * ({@code 0.0 -> 0.25 -> 0.5 -> 0.75 -> 1.0}) and wraps {@code 1.0 -> 0.0} strictly in
     * {@link #finish(EventHost)}.
     */
    public static final class PoolroomsSunset extends BackroomsEvent {
        public static final int DURATION_TICKS = 200;
        public static final int TRANSITION_TICKS = 160;
        public static final float QUARTER_DAY = 0.25f;
        private static final float FLOAT_EPS = 1e-4f;

        private float prevTimeOfDay;
        private float targetTimeOfDay;
        private boolean transitionDone;

        @Override
        public void init(EventHost host) {
            if (host.levelId() != BackroomsLevelId.POOLROOMS) {
                return;
            }
            WorldEventState state = host.state();
            float currentDayTime = state.isPoolroomsSunsetTransitioning()
                    ? state.getPoolroomsVisualTimeOfDay()
                    : state.getPoolroomsTimeOfDay();
            this.prevTimeOfDay = currentDayTime;
            this.targetTimeOfDay = state.getPoolroomsTimeOfDay() + QUARTER_DAY;
            this.transitionDone = false;

            state.setPoolroomsSunsetTransitioning(true);
            state.setPoolroomsVisualTimeOfDay(currentDayTime);
            state.setPoolroomsTimeOfDay(this.targetTimeOfDay);

            if (Math.abs(currentDayTime - 0.0f) < FLOAT_EPS) {
                host.playSound(EventSounds.SUNSET_TRANSITION);
            } else if (Math.abs(currentDayTime - 0.25f) < FLOAT_EPS
                    || Math.abs(currentDayTime - 0.5f) < FLOAT_EPS) {
                host.playSound(EventSounds.MIDNIGHT_TRANSITION);
            } else {
                host.playSound(EventSounds.SUNSET_TRANSITION_END);
            }
        }

        @Override
        public void tick(int ticks, EventHost host) {
            if (host.levelId() != BackroomsLevelId.POOLROOMS || this.transitionDone) {
                return;
            }
            WorldEventState state = host.state();
            double progress = Math.clamp(ticks / (double) TRANSITION_TICKS, 0.0, 1.0);
            double eased = CutsceneEasing.easeInOutQuad(progress);
            float visual = (float) (this.prevTimeOfDay + (this.targetTimeOfDay - this.prevTimeOfDay) * eased);
            if (progress >= 1.0) {
                this.transitionDone = true;
                visual = this.targetTimeOfDay >= 1.0f ? 0.0f : this.targetTimeOfDay;
            }
            state.setPoolroomsVisualTimeOfDay(visual);
            host.syncPoolroomsTimeOfDay(visual);
        }

        @Override
        public void finish(EventHost host) {
            super.finish(host);
            if (host.levelId() != BackroomsLevelId.POOLROOMS) {
                return;
            }
            WorldEventState state = host.state();
            float wrapped = state.getPoolroomsTimeOfDay() >= 1.0f ? 0.0f : state.getPoolroomsTimeOfDay();
            state.setPoolroomsTimeOfDay(wrapped);
            state.setPoolroomsVisualTimeOfDay(wrapped);
            state.setPoolroomsSunsetTransitioning(false);
            host.syncPoolroomsTimeOfDay(wrapped);
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }
    }

    /**
     * Event 11: {@code InfiniteGrassAmbience} (Infinite Field) — {@code 200t}.
     */
    public static final class InfiniteGrassAmbience extends BackroomsEvent {
        public static final int DURATION_TICKS = 200;

        @Override
        public void init(EventHost host) {
            boolean far = host.random().nextBoolean();
            if (far) {
                host.playDistantSound(EventSounds.INFINITE_GRASS_SOUNDEVENT_FAR);
            } else {
                host.playSound(EventSounds.INFINITE_GRASS_SOUNDEVENT);
            }
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }
    }

    /**
     * Event 12: {@code ScreechSoundEvent} (Level 324) — {@code 200t}, plays ONLY when zero players
     * in Level 324 are above {@code y = 60}.
     */
    public static final class ScreechSoundEvent extends BackroomsEvent {
        public static final int DURATION_TICKS = 200;
        public static final double OVERLAND_Y_THRESHOLD = 60.0;

        @Override
        public void init(EventHost host) {
            long playersOverLand = host.playerYPositions().stream()
                    .filter(y -> y > OVERLAND_Y_THRESHOLD)
                    .count();
            if (playersOverLand == 0L) {
                host.playDistantSound(EventSounds.SCREECH_SOUNDEVENT_FAR);
            }
        }

        @Override
        public int duration() {
            return DURATION_TICKS;
        }
    }
}
