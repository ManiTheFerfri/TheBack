package com.theback.events;

import com.theback.command.BackroomsEventCommand;
import com.theback.config.TheBackConfig;
import com.theback.cutscene.CutsceneEasing;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.sound.Sound;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldEventSchedulerTest {

    private record SoundCall(String kind, BackroomsLevelId level, String key, int yLevel, int range) {
    }

    private record LightChange(BackroomsLevelId level, LightState state, int tick) {
    }

    private static final class FakeSchedulerAdapter implements WorldEventScheduler.SchedulerAdapter {
        final Map<BackroomsLevelId, Integer> playerCounts = new EnumMap<>(BackroomsLevelId.class);
        final Map<BackroomsLevelId, List<Double>> playerYs = new EnumMap<>(BackroomsLevelId.class);
        final Map<BackroomsLevelId, LightState> lightStates = new EnumMap<>(BackroomsLevelId.class);
        final List<SoundCall> sounds = new ArrayList<>();
        final List<LightChange> lightChanges = new ArrayList<>();
        final List<Float> warpSyncs = new ArrayList<>();
        final List<Float> poolroomsTimeSyncs = new ArrayList<>();
        final Map<BackroomsLevelId, World> worlds = new EnumMap<>(BackroomsLevelId.class);
        int currentTick;

        FakeSchedulerAdapter() {
            for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
                playerCounts.put(level, 0);
                playerYs.put(level, List.of());
                lightStates.put(level, LightState.ON);
            }
        }

        void setPlayers(BackroomsLevelId level, double... yPositions) {
            playerCounts.put(level, yPositions.length);
            List<Double> list = new ArrayList<>(yPositions.length);
            for (double y : yPositions) {
                list.add(y);
            }
            playerYs.put(level, list);
        }

        @Override
        public int playerCount(BackroomsLevelId level) {
            return playerCounts.getOrDefault(level, 0);
        }

        @Override
        public List<Double> playerYPositions(BackroomsLevelId level) {
            return playerYs.getOrDefault(level, List.of());
        }

        @Override
        public void setLightState(BackroomsLevelId level, LightState state) {
            lightStates.put(level, state);
            lightChanges.add(new LightChange(level, state, currentTick));
        }

        @Override
        public LightState getLightState(BackroomsLevelId level) {
            return lightStates.getOrDefault(level, LightState.ON);
        }

        @Override
        public void playSound(BackroomsLevelId level, String soundKey) {
            sounds.add(new SoundCall("play", level, soundKey, 0, 0));
        }

        @Override
        public void playSoundWithRandLocation(BackroomsLevelId level, String soundKey, int yLevel, int range) {
            sounds.add(new SoundCall("rand", level, soundKey, yLevel, range));
        }

        @Override
        public void playDistantSound(BackroomsLevelId level, String soundKey) {
            sounds.add(new SoundCall("distant", level, soundKey, 0, 0));
        }

        @Override
        public void playLevel2Sound(BackroomsLevelId level, String soundKey) {
            sounds.add(new SoundCall("level2", level, soundKey, 0, 0));
        }

        @Override
        public void syncWarpAngle(BackroomsLevelId level, float warpAngle) {
            warpSyncs.add(warpAngle);
        }

        @Override
        public void syncPoolroomsTimeOfDay(BackroomsLevelId level, float visualTimeOfDay) {
            poolroomsTimeSyncs.add(visualTimeOfDay);
        }

        @Override
        public World bukkitWorld(BackroomsLevelId level) {
            return worlds.get(level);
        }
    }

    @Test
    void initialDelayIs1800AndZeroPlayersPauseScheduler() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(42L));

        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            WorldEventState state = scheduler.getState(level);
            assertEquals(1800, state.getDelay(), "Initial delay for " + level);
            assertEquals(0, state.getTicks());
            assertNull(state.getActiveEvent());
        }

        // Zero players in all levels -> nothing ticks
        for (int i = 0; i < 2000; i++) {
            scheduler.tickAll();
        }
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            WorldEventState state = scheduler.getState(level);
            assertEquals(1800, state.getDelay(), "Delay must stay 1800 when empty for " + level);
            assertEquals(0, state.getTicks());
            assertNull(state.getActiveEvent());
        }
        assertTrue(adapter.sounds.isEmpty());

        // Add 1 player to Level 0 -> delay counts down from 1800 to trigger on tick 1800
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);
        for (int i = 0; i < 1799; i++) {
            scheduler.tickLevel(BackroomsLevelId.LEVEL0);
            assertNull(scheduler.getState(BackroomsLevelId.LEVEL0).getActiveEvent(),
                    "Should not trigger before tick 1800 (tick " + (i + 1) + ")");
        }
        assertEquals(1, scheduler.getState(BackroomsLevelId.LEVEL0).getDelay());

        scheduler.tickLevel(BackroomsLevelId.LEVEL0);
        assertNotNull(scheduler.getState(BackroomsLevelId.LEVEL0).getActiveEvent(),
                "Event should trigger on tick 1800");
        assertEquals(0, scheduler.getState(BackroomsLevelId.LEVEL0).getTicks());
    }

    @Test
    void activeEventTicksFrom1ToDurationMinus1AndFinishesAtDuration() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(7L));

        List<Integer> seenTicks = new ArrayList<>();
        AtomicInteger finishCount = new AtomicInteger();
        BackroomsEvent probe = new BackroomsEvent() {
            @Override
            public void init(EventHost host) {
            }

            @Override
            public void tick(int ticks, EventHost host) {
                seenTicks.add(ticks);
            }

            @Override
            public void finish(EventHost host) {
                super.finish(host);
                finishCount.incrementAndGet();
            }

            @Override
            public int duration() {
                return 5;
            }
        };

        WorldEventState state = scheduler.getState(BackroomsLevelId.LEVEL0);
        state.setActiveEvent(probe);
        state.setTicks(0);

        for (int i = 0; i < 5; i++) {
            scheduler.tickLevel(BackroomsLevelId.LEVEL0);
        }

        assertEquals(List.of(1, 2, 3, 4), seenTicks);
        assertEquals(1, finishCount.get());
        assertTrue(probe.isDone());
        assertNull(state.getActiveEvent());
    }

    @Test
    void perLevelEventDelayRangesAreExclusiveUpperBound() {
        Random rng = new Random(12345L);
        Map<BackroomsLevelId, int[]> expected = Map.of(
                BackroomsLevelId.LEVEL0, new int[]{1000, 1500},
                BackroomsLevelId.LEVEL1, new int[]{1000, 1600},
                BackroomsLevelId.LEVEL2, new int[]{500, 800},
                BackroomsLevelId.POOLROOMS, new int[]{800, 1000},
                BackroomsLevelId.INFINITE_FIELD, new int[]{1000, 1200},
                BackroomsLevelId.LEVEL324, new int[]{1000, 1200}
        );

        for (Map.Entry<BackroomsLevelId, int[]> entry : expected.entrySet()) {
            BackroomsLevelId level = entry.getKey();
            int min = entry.getValue()[0];
            int maxExclusive = entry.getValue()[1];
            assertEquals(min, level.eventDelayMinInclusive(), level + " min");
            assertEquals(maxExclusive, level.eventDelayMaxExclusive(), level + " maxExclusive");
            for (int i = 0; i < 500; i++) {
                int delay = level.nextEventDelay(rng);
                assertTrue(delay >= min && delay < maxExclusive,
                        level + " delay out of [" + min + ", " + maxExclusive + "): " + delay);
            }
        }
    }

    @Test
    void level0RerollsBlackoutAfterBlackoutCountExceedsTwo() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);

        // Deterministic Random sequence for pool index (size 4):
        // 1st trigger -> 1 (blackout), 2nd -> 1 (blackout), 3rd -> 1 (blackout, >2!) -> reroll 0 (flicker)
        Random scriptedRandom = new Random() {
            private final int[] seq = {1, 1, 1, 0};
            private int calls;

            @Override
            public int nextInt(int bound) {
                if (bound == 4 && calls < seq.length) {
                    return seq[calls++];
                }
                return 0;
            }

            @Override
            public int nextInt(int origin, int bound) {
                return origin;
            }
        };

        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, scriptedRandom);
        WorldEventState state = scheduler.getState(BackroomsLevelId.LEVEL0);

        // 1st trigger: blackout allowed (blackoutCount -> 1)
        state.setDelay(1);
        scheduler.tickLevel(BackroomsLevelId.LEVEL0);
        assertInstanceOf(AllEvents.LightLevelBlackout.class, state.getActiveEvent());
        assertEquals(1, state.getBlackoutCount());
        state.setActiveEvent(null);

        // 2nd trigger: blackout allowed (blackoutCount -> 2)
        state.setDelay(1);
        scheduler.tickLevel(BackroomsLevelId.LEVEL0);
        assertInstanceOf(AllEvents.LightLevelBlackout.class, state.getActiveEvent());
        assertEquals(2, state.getBlackoutCount());
        state.setActiveEvent(null);

        // 3rd trigger: blackout rolls (blackoutCount -> 3 > 2), MUST reroll to LightLevelFlicker
        state.setDelay(1);
        scheduler.tickLevel(BackroomsLevelId.LEVEL0);
        assertNotEquals(AllEvents.LightLevelBlackout.class, state.getActiveEvent().getClass());
        assertInstanceOf(AllEvents.LightLevelFlicker.class, state.getActiveEvent());
        assertEquals(3, state.getBlackoutCount());
    }

    @Test
    void level0IntercomProgressionAndFriendChoreography() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(99L));
        WorldEventState state = scheduler.getState(BackroomsLevelId.LEVEL0);

        // count=0 -> basic1/2 (200t)
        BackroomsEvent e0 = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
        assertEquals(200, e0.duration());
        assertEquals(1, state.getIntercomCount());
        assertTrue(adapter.sounds.get(0).key().equals(EventSounds.INTERCOM_BASIC1)
                || adapter.sounds.get(0).key().equals(EventSounds.INTERCOM_BASIC2));
        assertEquals(25, adapter.sounds.get(0).yLevel());
        assertEquals(20, adapter.sounds.get(0).range());

        // count=1 -> basic1/2 (200t)
        BackroomsEvent e1 = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
        assertEquals(200, e1.duration());
        assertEquals(2, state.getIntercomCount());
        assertTrue(adapter.sounds.get(1).key().equals(EventSounds.INTERCOM_BASIC1)
                || adapter.sounds.get(1).key().equals(EventSounds.INTERCOM_BASIC2));

        // count=2 -> reversed (200t)
        BackroomsEvent e2 = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
        assertEquals(200, e2.duration());
        assertEquals(3, state.getIntercomCount());
        assertEquals(EventSounds.INTERCOM_REVERSED, adapter.sounds.get(2).key());

        // count>=3 -> friend (800t) with 460 FLICKER, 528 OFF + lights_out, 656 ON
        adapter.lightChanges.clear();
        adapter.sounds.clear();
        BackroomsEvent e3 = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
        assertEquals(800, e3.duration());
        assertEquals(4, scheduler.getIntercomCount());
        assertEquals(EventSounds.INTERCOM_FRIEND, adapter.sounds.get(0).key());
        assertTrue(((AllEvents.Level0IntercomBasic) e3).isFriend());

        for (int t = 1; t <= 800; t++) {
            adapter.currentTick = t;
            scheduler.tickLevel(BackroomsLevelId.LEVEL0);
        }

        assertEquals(3, adapter.lightChanges.size());
        assertEquals(LightState.FLICKER, adapter.lightChanges.get(0).state());
        assertEquals(460, adapter.lightChanges.get(0).tick());
        assertEquals(LightState.OFF, adapter.lightChanges.get(1).state());
        assertEquals(528, adapter.lightChanges.get(1).tick());
        assertEquals(LightState.ON, adapter.lightChanges.get(2).state());
        assertEquals(656, adapter.lightChanges.get(2).tick());
        assertEquals(EventSounds.LIGHTS_OUT, adapter.sounds.get(1).key());
        assertNull(state.getActiveEvent());
    }

    @Test
    void level0MusicFallsBackWhenIntercomCountAtMostTwo() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(17L));
        WorldEventState state = scheduler.getState(BackroomsLevelId.LEVEL0);

        // intercomCount=0 -> fallback basic (200t), increments to 1
        BackroomsEvent m0 = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "music");
        assertEquals(200, m0.duration());
        assertEquals(1, state.getIntercomCount());
        assertTrue(adapter.sounds.get(0).key().equals(EventSounds.INTERCOM_BASIC1)
                || adapter.sounds.get(0).key().equals(EventSounds.INTERCOM_BASIC2));

        // intercomCount=2 -> fallback reversed (200t), increments to 3
        state.setIntercomCount(2);
        BackroomsEvent m2 = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "music");
        assertEquals(200, m2.duration());
        assertEquals(3, state.getIntercomCount());
        assertEquals(EventSounds.INTERCOM_REVERSED, adapter.sounds.get(1).key());

        // intercomCount=3 -> music (980t), does NOT increment intercomCount
        BackroomsEvent m3 = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "music");
        assertEquals(980, m3.duration());
        assertEquals(3, state.getIntercomCount());
        String key = adapter.sounds.get(2).key();
        assertTrue(key.equals(EventSounds.CREEPY_MUSIC1)
                || key.equals(EventSounds.CREEPY_MUSIC2)
                || key.equals(EventSounds.FAR_CROWD));
    }

    @Test
    void level2WarpAdvancesFor1200TicksAndUnwindsUntilTick1250() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL2, 20.0);
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(5L));
        WorldEventState state = scheduler.getState(BackroomsLevelId.LEVEL2);

        BackroomsEvent warp = scheduler.triggerEvent(BackroomsLevelId.LEVEL2, "warp");
        assertEquals(1200, warp.duration());
        assertTrue(scheduler.isLevel2Warping());

        // Run ticks 1..1199 (still warping)
        for (int t = 1; t < 1200; t++) {
            scheduler.tickLevel(BackroomsLevelId.LEVEL2);
        }
        assertTrue(scheduler.isLevel2Warping());
        assertEquals(1199, state.getWarpTick());
        assertTrue(scheduler.getLevel2WarpAngle() > 0.0f);

        // Tick 1200: finish() clears isWarping, but warpAngle continues unwinding (warpTick = 1200)
        scheduler.tickLevel(BackroomsLevelId.LEVEL2);
        assertFalse(scheduler.isLevel2Warping());
        assertNull(state.getActiveEvent());
        assertEquals(1200, state.getWarpTick());
        assertTrue(scheduler.getLevel2WarpAngle() > 0.0f);

        // Ticks 1201..1249: still unwinding
        for (int t = 1201; t < 1250; t++) {
            scheduler.tickLevel(BackroomsLevelId.LEVEL2);
            assertEquals(t, state.getWarpTick(), "Unwinding tick " + t);
            assertTrue(scheduler.getLevel2WarpAngle() > 0.0f);
        }

        // Tick 1250: hits WARP_PERIOD * 0.5f within 1e-5f -> resets warpTick=0, warpAngle=0.0f
        scheduler.tickLevel(BackroomsLevelId.LEVEL2);
        assertEquals(0, state.getWarpTick());
        assertEquals(0.0f, scheduler.getLevel2WarpAngle());
        assertEquals(0.0f, adapter.warpSyncs.get(adapter.warpSyncs.size() - 1));
    }

    @Test
    void poolroomsSunsetAdvancesUnwrappedInterpolates160TicksPlaysExactCuesAndWrapsOnlyInFinish() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.POOLROOMS, 106.0);
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(11L));
        WorldEventState state = scheduler.getState(BackroomsLevelId.POOLROOMS);

        // Quarter 1: 0.0 -> 0.25 (sunset_transition)
        scheduler.triggerEvent(BackroomsLevelId.POOLROOMS, "sunset");
        assertEquals(EventSounds.SUNSET_TRANSITION, adapter.sounds.get(0).key());
        assertEquals(0.25f, state.getPoolroomsTimeOfDay(), 1e-6f);
        for (int t = 1; t <= 200; t++) {
            scheduler.tickLevel(BackroomsLevelId.POOLROOMS);
        }
        assertEquals(0.25f, state.getPoolroomsTimeOfDay(), 1e-6f);
        assertFalse(scheduler.isPoolroomsNoon());

        // Quarter 2: 0.25 -> 0.5 (midnight_transition)
        scheduler.triggerEvent(BackroomsLevelId.POOLROOMS, "sunset");
        assertEquals(EventSounds.MIDNIGHT_TRANSITION, adapter.sounds.get(1).key());
        for (int t = 1; t <= 200; t++) {
            scheduler.tickLevel(BackroomsLevelId.POOLROOMS);
        }
        assertEquals(0.5f, state.getPoolroomsTimeOfDay(), 1e-6f);
        assertTrue(scheduler.isPoolroomsNoon()); // exact upstream parity: != 0.25 && != 0.75

        // Quarter 3: 0.5 -> 0.75 (midnight_transition)
        scheduler.triggerEvent(BackroomsLevelId.POOLROOMS, "sunset");
        assertEquals(EventSounds.MIDNIGHT_TRANSITION, adapter.sounds.get(2).key());
        for (int t = 1; t <= 200; t++) {
            scheduler.tickLevel(BackroomsLevelId.POOLROOMS);
        }
        assertEquals(0.75f, state.getPoolroomsTimeOfDay(), 1e-6f);
        assertFalse(scheduler.isPoolroomsNoon());

        // Quarter 4: 0.75 -> 1.0 (sunset_transition_end), unwrapped until finish()
        adapter.poolroomsTimeSyncs.clear();
        scheduler.triggerEvent(BackroomsLevelId.POOLROOMS, "sunset");
        assertEquals(EventSounds.SUNSET_TRANSITION_END, adapter.sounds.get(3).key());
        assertEquals(1.0f, state.getPoolroomsTimeOfDay(), 1e-6f, "Must remain unwrapped 1.0 during transition");
        assertTrue(state.isPoolroomsSunsetTransitioning());

        // Check easeInOutQuad forward progression (NO rewind toward 0.0!)
        float prevVisual = 0.75f;
        for (int t = 1; t <= 159; t++) {
            scheduler.tickLevel(BackroomsLevelId.POOLROOMS);
            float visual = state.getPoolroomsVisualTimeOfDay();
            double expected = 0.75 + 0.25 * CutsceneEasing.easeInOutQuad(t / 160.0);
            assertEquals(expected, visual, 1e-5, "easeInOutQuad mismatch at tick " + t);
            assertTrue(visual >= prevVisual, "Visual time must advance monotonically forward at tick " + t);
            prevVisual = visual;
        }
        assertEquals(1.0f, state.getPoolroomsTimeOfDay(), 1e-6f, "Must not wrap before finish()");

        // Tick 160: transition completes visually (wraps synced visual to 0.0), logical stays 1.0 until tick 200
        scheduler.tickLevel(BackroomsLevelId.POOLROOMS);
        assertEquals(0.0f, state.getPoolroomsVisualTimeOfDay(), 1e-6f);
        assertEquals(0.0f, scheduler.getPoolroomsVisualTimeOfDay(), 1e-6f);
        assertEquals(1.0f, state.getPoolroomsTimeOfDay(), 1e-6f);
        assertTrue(state.isPoolroomsSunsetTransitioning());

        // Ticks 161..199: still active
        for (int t = 161; t < 200; t++) {
            scheduler.tickLevel(BackroomsLevelId.POOLROOMS);
        }
        assertEquals(1.0f, state.getPoolroomsTimeOfDay(), 1e-6f);
        assertTrue(state.isPoolroomsSunsetTransitioning());

        // Tick 200: finish() wraps logical timeOfDay 1.0 -> 0.0 and clears transitioning flag
        scheduler.tickLevel(BackroomsLevelId.POOLROOMS);
        assertEquals(0.0f, state.getPoolroomsTimeOfDay(), 1e-6f);
        assertEquals(0.0f, state.getPoolroomsVisualTimeOfDay(), 1e-6f);
        assertFalse(state.isPoolroomsSunsetTransitioning());
    }

    @Test
    void screechSoundEventPlaysOnlyWhenZeroPlayersAboveY60() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(3L));

        // Player above y=60 -> muted
        adapter.setPlayers(BackroomsLevelId.LEVEL324, 65.0);
        scheduler.triggerEvent(BackroomsLevelId.LEVEL324, "ambience");
        assertTrue(adapter.sounds.isEmpty());

        // Exactly y=60 is NOT > 60 -> plays walker_screech
        adapter.setPlayers(BackroomsLevelId.LEVEL324, 60.0);
        scheduler.triggerEvent(BackroomsLevelId.LEVEL324, "ambience");
        assertEquals(1, adapter.sounds.size());
        assertEquals("distant", adapter.sounds.get(0).kind());
        assertEquals(EventSounds.SCREECH_SOUNDEVENT_FAR, adapter.sounds.get(0).key());
        assertEquals("walker_screech", EventSounds.SCREECH_SOUNDEVENT_FAR);

        // One underground + one overland -> muted
        adapter.sounds.clear();
        adapter.setPlayers(BackroomsLevelId.LEVEL324, 20.0, 60.1);
        scheduler.triggerEvent(BackroomsLevelId.LEVEL324, "ambience");
        assertTrue(adapter.sounds.isEmpty());
    }

    @Test
    void backroomsEventCommandFixesLevel2AmbienceAndSupportsLevel324Ambience() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL2, 20.0);
        adapter.setPlayers(BackroomsLevelId.LEVEL324, 20.0);
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(21L));

        List<String> messages = new ArrayList<>();
        CommandSender admin = fakeAdmin(messages);

        // Level 2 ambience MUST start Level2Ambience (not Level1Ambience!)
        BackroomsEventCommand l2Cmd = new BackroomsEventCommand(
                scheduler, src -> Optional.of(BackroomsLevelId.LEVEL2), s -> true);
        l2Cmd.execute(sourceFor(admin), new String[]{"ambience"});
        BackroomsEvent l2Active = scheduler.getState(BackroomsLevelId.LEVEL2).getActiveEvent();
        assertInstanceOf(AllEvents.Level2Ambience.class, l2Active);
        assertEquals("level2", adapter.sounds.get(0).kind());

        // Level 324 ambience MUST start ScreechSoundEvent
        BackroomsEventCommand l324Cmd = new BackroomsEventCommand(
                scheduler, src -> Optional.of(BackroomsLevelId.LEVEL324), s -> true);
        l324Cmd.execute(sourceFor(admin), new String[]{"ambience"});
        BackroomsEvent l324Active = scheduler.getState(BackroomsLevelId.LEVEL324).getActiveEvent();
        assertInstanceOf(AllEvents.ScreechSoundEvent.class, l324Active);
        assertEquals(EventSounds.SCREECH_SOUNDEVENT_FAR, adapter.sounds.get(1).key());

        // Verify all 12 active events are constructible via AllEvents
        Set<Class<?>> eventClasses = new HashSet<>();
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            for (String name : AllEvents.eventNamesForLevel(level)) {
                BackroomsEvent ev = AllEvents.createForLevel(level, name).orElseThrow();
                eventClasses.add(ev.getClass());
            }
        }
        assertEquals(12, eventClasses.size());
    }

    @Test
    void level1BlackoutEmitsLightsOutTriggersSmilerCallbackAndRestoresLightsOn() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL1, 22.0);
        adapter.worlds.put(BackroomsLevelId.LEVEL1, fakeWorld("theback", "level1", "world_theback_level1"));
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(13L));
        AtomicInteger smilerCalls = new AtomicInteger();
        scheduler.setSmilerSpawner(world -> {
            smilerCalls.incrementAndGet();
            return true;
        });

        BackroomsEvent event = scheduler.triggerEvent(BackroomsLevelId.LEVEL1, "blackout");
        assertEquals(600, event.duration());
        assertEquals(LightState.BLACKOUT, adapter.getLightState(BackroomsLevelId.LEVEL1));
        assertEquals(EventSounds.LIGHTS_OUT, adapter.sounds.get(0).key());

        for (int t = 1; t <= 600; t++) {
            scheduler.tickLevel(BackroomsLevelId.LEVEL1);
        }

        assertEquals(7, smilerCalls.get(), "600 ticks / 81-tick cadence = 7 triggers (81..567)");
        assertEquals(LightState.ON, adapter.getLightState(BackroomsLevelId.LEVEL1));
        assertEquals(EventSounds.LIGHTS_ON, adapter.sounds.get(1).key());
    }

    @Test
    void level1BlackoutRetriesSmilerSpawnWhenPredicateReturnsFalseAndHandlesNullWorld() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL1, 22.0);
        adapter.worlds.put(BackroomsLevelId.LEVEL1, fakeWorld("theback", "level1", "world_theback_level1"));
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(29L));

        List<Integer> attemptTicks = new ArrayList<>();
        int[] currentTick = {0};
        scheduler.setSmilerSpawner(world -> {
            attemptTicks.add(currentTick[0]);
            // Miss ticks 81 and 82, succeed on tick 83 -> resets delay to 80 (next attempt at 83 + 81 = 164).
            return currentTick[0] == 83 || currentTick[0] == 164;
        });

        scheduler.triggerEvent(BackroomsLevelId.LEVEL1, "blackout");
        for (int t = 1; t <= 200; t++) {
            currentTick[0] = t;
            scheduler.tickLevel(BackroomsLevelId.LEVEL1);
        }
        assertEquals(List.of(81, 82, 83, 164), attemptTicks);

        // Null world must NOT invoke the spawner predicate.
        adapter.worlds.remove(BackroomsLevelId.LEVEL1);
        AtomicInteger nullWorldCalls = new AtomicInteger();
        scheduler.setSmilerSpawner(world -> {
            nullWorldCalls.incrementAndGet();
            return true;
        });
        scheduler.triggerEvent(BackroomsLevelId.LEVEL1, "blackout");
        for (int t = 1; t <= 120; t++) {
            scheduler.tickLevel(BackroomsLevelId.LEVEL1);
        }
        assertEquals(0, nullWorldCalls.get());
    }

    @Test
    void resolveLevelFromSourceRejectsNonBackroomsLocationWorldWithoutFallingBack() {
        World level0 = fakeWorld("theback", "level0", "world_theback_level0");
        World nether = fakeWorld("minecraft", "the_nether", "world_nether");
        Player playerInLevel0 = fakePlayerInWorld(level0);

        // execute in minecraft:the_nether run backroomsevent ... MUST NOT fall back to sender's LEVEL0 world.
        CommandSourceStack inNether = sourceWithLocationAndSender(new Location(nether, 0, 64, 0), playerInLevel0);
        assertEquals(Optional.empty(), BackroomsEventCommand.resolveLevelFromSource(inNether));

        // When source location or location world is null, fall back to sender world.
        CommandSourceStack nullLoc = sourceWithLocationAndSender(null, playerInLevel0);
        assertEquals(Optional.of(BackroomsLevelId.LEVEL0), BackroomsEventCommand.resolveLevelFromSource(nullLoc));

        CommandSourceStack nullWorld = sourceWithLocationAndSender(new Location(null, 0, 64, 0), playerInLevel0);
        assertEquals(Optional.of(BackroomsLevelId.LEVEL0), BackroomsEventCommand.resolveLevelFromSource(nullWorld));
    }

    @Test
    void eventSoundsDispatchExactVolumesPositionsAndAmbientSource() {
        List<EventSounds.PlayerCoords> players = List.of(
                new EventSounds.PlayerCoords(10, 21, -5),
                new EventSounds.PlayerCoords(100, 21, 50)
        );
        RandomGenerator rng = new Random(77L);

        // 5x random location at y=25, range=20, vol=100f, AMBIENT, pitch=1.0f
        List<EventSounds.SoundDispatch> randOut = new ArrayList<>();
        EventSounds.dispatchRandomLocation(players, EventSounds.INTERCOM_BASIC1, 25, 20, rng,
                (idx, d) -> randOut.add(d));
        assertEquals(10, randOut.size());
        for (EventSounds.SoundDispatch d : randOut) {
            assertEquals(Sound.Source.AMBIENT, d.source());
            assertEquals(100.0f, d.volume());
            assertEquals(1.0f, d.pitch());
            assertEquals(25.0, d.y());
            assertEquals("theback:intercom_basic1", d.key().asString());
        }

        // Distant: shared offset in [-300, 300], vol=1000f
        List<EventSounds.SoundDispatch> distOut = new ArrayList<>();
        EventSounds.dispatchDistant(players, EventSounds.LEVEL1_AMBIENCE1, rng,
                (idx, d) -> distOut.add(d));
        assertEquals(2, distOut.size());
        double dx0 = distOut.get(0).x() - players.get(0).blockX();
        double dz0 = distOut.get(0).z() - players.get(0).blockZ();
        double dx1 = distOut.get(1).x() - players.get(1).blockX();
        double dz1 = distOut.get(1).z() - players.get(1).blockZ();
        assertEquals(dx0, dx1);
        assertEquals(dz0, dz1);
        assertTrue(Math.abs(dx0) <= 300 && Math.abs(dz0) <= 300);
        assertEquals(1000.0f, distOut.get(0).volume());
        assertEquals(Sound.Source.AMBIENT, distOut.get(0).source());

        // Level 2: shared Z +/- 200, vol=1000f
        List<EventSounds.SoundDispatch> l2Out = new ArrayList<>();
        EventSounds.dispatchLevel2(players, EventSounds.CREAKING1, rng,
                (idx, d) -> l2Out.add(d));
        assertEquals(2, l2Out.size());
        double l2dz0 = l2Out.get(0).z() - players.get(0).blockZ();
        double l2dz1 = l2Out.get(1).z() - players.get(1).blockZ();
        assertEquals(l2dz0, l2dz1);
        assertTrue(l2dz0 == 200.0 || l2dz0 == -200.0);
        assertEquals(1000.0f, l2Out.get(0).volume());
        assertEquals(Sound.Source.AMBIENT, l2Out.get(0).source());

        // Negative range must throw IllegalArgumentException.
        assertThrows(IllegalArgumentException.class, () ->
                EventSounds.dispatchRandomLocation(players, EventSounds.INTERCOM_BASIC1, 25, -1, rng,
                        (idx, d) -> {}));
    }

    @Test
    void customInitialDelayTicksAndApplyConfigClampOnlyIdleFreshLevels() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        WorldEventScheduler custom = new WorldEventScheduler(adapter, new Random(1L), 2400);
        assertEquals(2400, custom.getInitialDelayTicks());
        for (BackroomsLevelId level : BackroomsLevelId.allBackroomsLevels()) {
            assertEquals(2400, custom.getState(level).getDelay());
        }

        // Advance Level 0 by 1 tick so ticks > 0 (no longer fresh), and set Level 1 to active event.
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);
        custom.tickLevel(BackroomsLevelId.LEVEL0);
        assertEquals(1, custom.getState(BackroomsLevelId.LEVEL0).getTicks());
        assertEquals(2399, custom.getState(BackroomsLevelId.LEVEL0).getDelay());

        custom.triggerEvent(BackroomsLevelId.LEVEL1, "blackout");
        custom.getState(BackroomsLevelId.LEVEL1).setDelay(2400);

        // Apply config lowering initialDelayTicks to 600:
        // fresh idle levels (ticks == 0 && activeEvent == null) clamp to 600;
        // Level 0 (ticks == 1) and Level 1 (active event) stay untouched.
        TheBackConfig cfg = new TheBackConfig(
                new TheBackConfig.WorldConfig(300, "parallel-deterministic", 256, 10,
                        new TheBackConfig.Level324Config(true, false)),
                new TheBackConfig.GameplayConfig(false),
                new TheBackConfig.ResourcePackConfig(false, false, "", "", "", "", "", "", "", "", "", ""),
                new TheBackConfig.TransitionsConfig(false, false, false),
                new TheBackConfig.EventsConfig(600, true),
                new TheBackConfig.OverworldConfig(true),
                new TheBackConfig.MechanicsConfig(true, true, 80, 6),
                new TheBackConfig.EntitiesConfig(new TheBackConfig.SkinWalkerConfig(true, 2)),
                new TheBackConfig.DiagnosticsConfig(false)
        );
        custom.applyConfig(cfg);
        assertEquals(600, custom.getInitialDelayTicks());
        assertEquals(2399, custom.getState(BackroomsLevelId.LEVEL0).getDelay());
        assertEquals(2400, custom.getState(BackroomsLevelId.LEVEL1).getDelay());
        assertEquals(600, custom.getState(BackroomsLevelId.LEVEL2).getDelay());
        assertEquals(600, custom.getState(BackroomsLevelId.POOLROOMS).getDelay());
        assertEquals(600, custom.getState(BackroomsLevelId.INFINITE_FIELD).getDelay());
        assertEquals(600, custom.getState(BackroomsLevelId.LEVEL324).getDelay());

        // Raising initialDelayTicks to 1200 does not bump already-lower delays upward.
        TheBackConfig higherCfg = new TheBackConfig(
                cfg.world(), cfg.gameplay(), cfg.resourcePack(), cfg.transitions(),
                new TheBackConfig.EventsConfig(1200, true),
                cfg.overworld(), cfg.mechanics(), cfg.entities(), cfg.diagnostics()
        );
        custom.applyConfig(higherCfg);
        assertEquals(1200, custom.getInitialDelayTicks());
        assertEquals(600, custom.getState(BackroomsLevelId.LEVEL2).getDelay());

        // Negative initialDelayTicks must be rejected.
        assertThrows(IllegalArgumentException.class, () -> new WorldEventState(-1));
        assertThrows(IllegalArgumentException.class, () -> new WorldEventScheduler(adapter, new Random(1L), -1));
    }

    @Test
    void level0BlackoutRespectsPermanentLatchConfig() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);

        // permanentLatch = true (default): 20t duration, restores ON without LIGHTS_ON.
        WorldEventScheduler latched = new WorldEventScheduler(adapter, new Random(1L), 1800, true);
        try {
            assertTrue(latched.isLevel0PermanentBlackoutLatch());
            BackroomsEvent ev = latched.triggerEvent(BackroomsLevelId.LEVEL0, "blackout");
            assertEquals(20, ev.duration());
            assertEquals(LightState.BLACKOUT, adapter.getLightState(BackroomsLevelId.LEVEL0));
            assertEquals(List.of(EventSounds.LIGHTS_OUT), adapter.sounds.stream().map(SoundCall::key).toList());

            for (int t = 1; t <= 20; t++) {
                latched.tickLevel(BackroomsLevelId.LEVEL0);
            }
            assertEquals(LightState.ON, adapter.getLightState(BackroomsLevelId.LEVEL0));
            assertNull(latched.getState(BackroomsLevelId.LEVEL0).getActiveEvent());
            assertEquals(List.of(EventSounds.LIGHTS_OUT), adapter.sounds.stream().map(SoundCall::key).toList());

            // Switching via applyConfig to permanentLatch = false enables 600t timed blackout with LIGHTS_ON.
            adapter.sounds.clear();
            TheBackConfig timedCfg = new TheBackConfig(
                    new TheBackConfig.WorldConfig(300, "parallel-deterministic", 256, 10,
                            new TheBackConfig.Level324Config(true, false)),
                    new TheBackConfig.GameplayConfig(false),
                    new TheBackConfig.ResourcePackConfig(false, false, "", "", "", "", "", "", "", "", "", ""),
                    new TheBackConfig.TransitionsConfig(false, false, false),
                    new TheBackConfig.EventsConfig(1800, false),
                    new TheBackConfig.OverworldConfig(true),
                    new TheBackConfig.MechanicsConfig(true, true, 80, 6),
                    new TheBackConfig.EntitiesConfig(new TheBackConfig.SkinWalkerConfig(true, 2)),
                    new TheBackConfig.DiagnosticsConfig(false)
            );
            latched.applyConfig(timedCfg);
            assertFalse(latched.isLevel0PermanentBlackoutLatch());

            BackroomsEvent timedEv = latched.triggerEvent(BackroomsLevelId.LEVEL0, "blackout");
            assertEquals(600, timedEv.duration());
            assertEquals(LightState.BLACKOUT, adapter.getLightState(BackroomsLevelId.LEVEL0));
            for (int t = 1; t < 600; t++) {
                latched.tickLevel(BackroomsLevelId.LEVEL0);
            }
            assertEquals(LightState.BLACKOUT, adapter.getLightState(BackroomsLevelId.LEVEL0));
            assertNotNull(latched.getState(BackroomsLevelId.LEVEL0).getActiveEvent());

            latched.tickLevel(BackroomsLevelId.LEVEL0);
            assertEquals(LightState.ON, adapter.getLightState(BackroomsLevelId.LEVEL0));
            assertNull(latched.getState(BackroomsLevelId.LEVEL0).getActiveEvent());
            assertEquals(List.of(EventSounds.LIGHTS_OUT, EventSounds.LIGHTS_ON),
                    adapter.sounds.stream().map(SoundCall::key).toList());
        } finally {
            latched.stop();
        }
    }

    @Test
    void level0IntercomFriendRestoresLightsOnlyWhenAlteredAndNotYetRestored() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(31L));
        try {
            WorldEventState state = scheduler.getState(BackroomsLevelId.LEVEL0);

            // Non-friend intercom (count=0): early replacement must NOT write LightState.ON.
            scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
            scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "flicker");
            assertEquals(1, adapter.lightChanges.size());
            assertEquals(LightState.FLICKER, adapter.lightChanges.get(0).state());

            // Set intercomCount >= 3 so friend intercom runs.
            state.setIntercomCount(3);

            // Early replacement at tick 400 (before tick 460 FLICKER) -> no extra ON write.
            BackroomsEvent beforeAlter = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
            assertInstanceOf(AllEvents.Level0IntercomBasic.class, beforeAlter);
            // Clear after replacing flicker (whose finish() restores LightState.ON).
            adapter.lightChanges.clear();
            for (int t = 1; t <= 400; t++) {
                scheduler.tickLevel(BackroomsLevelId.LEVEL0);
            }
            scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "music");
            assertTrue(adapter.lightChanges.isEmpty());

            // Early replacement at tick 480 (after tick 460 FLICKER) -> finish restores ON once.
            adapter.lightChanges.clear();
            BackroomsEvent duringFlicker = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
            for (int t = 1; t <= 480; t++) {
                adapter.currentTick = t;
                scheduler.tickLevel(BackroomsLevelId.LEVEL0);
            }
            assertEquals(1, adapter.lightChanges.size());
            assertEquals(LightState.FLICKER, adapter.lightChanges.get(0).state());
            scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "music");
            assertEquals(2, adapter.lightChanges.size());
            assertEquals(LightState.ON, adapter.lightChanges.get(1).state());
            // Calling finish again must not emit a duplicate ON write.
            duringFlicker.finish(fakeWorld("theback", "level0", "world_theback_level0"));
            assertEquals(2, adapter.lightChanges.size());

            // Early replacement at tick 550 (after tick 528 OFF) -> finish restores ON once.
            adapter.lightChanges.clear();
            BackroomsEvent duringOff = scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
            for (int t = 1; t <= 550; t++) {
                adapter.currentTick = t;
                scheduler.tickLevel(BackroomsLevelId.LEVEL0);
            }
            assertEquals(2, adapter.lightChanges.size());
            assertEquals(LightState.OFF, adapter.lightChanges.get(1).state());
            scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "music");
            assertEquals(3, adapter.lightChanges.size());
            assertEquals(LightState.ON, adapter.lightChanges.get(2).state());
            duringOff.finish(fakeWorld("theback", "level0", "world_theback_level0"));
            assertEquals(3, adapter.lightChanges.size());

            // Normal completion at tick 800 -> tick 656 restores ON; finish at 800 emits NO extra ON write.
            adapter.lightChanges.clear();
            scheduler.triggerEvent(BackroomsLevelId.LEVEL0, "intercom");
            for (int t = 1; t <= 800; t++) {
                adapter.currentTick = t;
                scheduler.tickLevel(BackroomsLevelId.LEVEL0);
            }
            assertEquals(3, adapter.lightChanges.size());
            assertEquals(LightState.FLICKER, adapter.lightChanges.get(0).state());
            assertEquals(LightState.OFF, adapter.lightChanges.get(1).state());
            assertEquals(LightState.ON, adapter.lightChanges.get(2).state());
            assertEquals(656, adapter.lightChanges.get(2).tick());
        } finally {
            scheduler.stop();
        }
    }

    @Test
    void backroomsEventWorldOverloadsUseLiveSchedulerHostAndFallbackStandalone() {
        FakeSchedulerAdapter adapter = new FakeSchedulerAdapter();
        adapter.setPlayers(BackroomsLevelId.LEVEL0, 21.0);
        World level0 = fakeWorld("theback", "level0", "world_theback_level0");
        WorldEventScheduler scheduler = new WorldEventScheduler(adapter, new Random(43L));
        try {
            WorldEventState state = scheduler.getState(BackroomsLevelId.LEVEL0);
            state.setIntercomCount(3);

            // While live scheduler is registered, init/tick/finish(World) use the persistent live EventHost.
            AllEvents.Level0IntercomBasic liveEvent = new AllEvents.Level0IntercomBasic();
            liveEvent.init(level0);
            assertTrue(liveEvent.isFriend());
            assertEquals(4, state.getIntercomCount());
            assertEquals(1, adapter.sounds.size());
            assertEquals(EventSounds.INTERCOM_FRIEND, adapter.sounds.get(0).key());

            liveEvent.tick(AllEvents.Level0IntercomBasic.FRIEND_FLICKER_TICK, level0);
            assertEquals(LightState.FLICKER, adapter.getLightState(BackroomsLevelId.LEVEL0));

            liveEvent.finish(level0);
            assertEquals(LightState.ON, adapter.getLightState(BackroomsLevelId.LEVEL0));
            assertTrue(liveEvent.isDone());
        } finally {
            scheduler.stop();
        }

        // After stop(), no live resolver is registered -> standalone event caches its own fallback host.
        int intercomAfterStop = scheduler.getIntercomCount();
        int lightChangesAfterStop = adapter.lightChanges.size();
        int soundsAfterStop = adapter.sounds.size();

        List<Integer> fallbackCounts = new ArrayList<>();
        BackroomsEvent standaloneProbe = new BackroomsEvent() {
            @Override
            public void init(EventHost host) {
                host.state().incrementIntercomCount();
                fallbackCounts.add(host.state().getIntercomCount());
            }

            @Override
            public void tick(int ticks, EventHost host) {
                fallbackCounts.add(host.state().getIntercomCount());
            }

            @Override
            public void finish(EventHost host) {
                super.finish(host);
                fallbackCounts.add(host.state().getIntercomCount());
            }

            @Override
            public int duration() {
                return 10;
            }
        };
        standaloneProbe.init(level0);
        standaloneProbe.tick(1, level0);
        standaloneProbe.finish(level0);
        assertEquals(List.of(1, 1, 1), fallbackCounts);
        assertTrue(standaloneProbe.isDone());

        // Stopped scheduler must not have been mutated by standalone calls.
        assertEquals(intercomAfterStop, scheduler.getIntercomCount());
        assertEquals(lightChangesAfterStop, adapter.lightChanges.size());
        assertEquals(soundsAfterStop, adapter.sounds.size());
    }

    private static World fakeWorld(String namespace, String key, String name) {
        NamespacedKey namespacedKey = new NamespacedKey(namespace, key);
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getKey" -> namespacedKey;
                    case "getName" -> name;
                    case "getPlayers" -> List.of();
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Player fakePlayerInWorld(World world) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (p, method, args) -> "getWorld".equals(method.getName()) ? world : defaultValue(method.getReturnType())
        );
    }

    private static CommandSourceStack sourceWithLocationAndSender(Location location, CommandSender sender) {
        return (CommandSourceStack) Proxy.newProxyInstance(
                CommandSourceStack.class.getClassLoader(),
                new Class<?>[]{CommandSourceStack.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getLocation" -> location;
                    case "getSender" -> sender;
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static CommandSourceStack sourceFor(CommandSender sender) {
        return (CommandSourceStack) Proxy.newProxyInstance(
                CommandSourceStack.class.getClassLoader(),
                new Class<?>[]{CommandSourceStack.class},
                (p, method, args) -> "getSender".equals(method.getName()) ? sender : defaultValue(method.getReturnType())
        );
    }

    private static CommandSender fakeAdmin(List<String> messages) {
        return (CommandSender) Proxy.newProxyInstance(
                CommandSender.class.getClassLoader(),
                new Class<?>[]{CommandSender.class},
                (p, method, args) -> switch (method.getName()) {
                    case "isOp" -> true;
                    case "hasPermission" -> true;
                    case "sendMessage" -> {
                        if (args != null && args.length > 0 && args[0] instanceof String s) {
                            messages.add(s);
                        }
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == char.class) return '\0';
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0.0f;
        if (returnType == double.class) return 0.0d;
        return null;
    }
}
