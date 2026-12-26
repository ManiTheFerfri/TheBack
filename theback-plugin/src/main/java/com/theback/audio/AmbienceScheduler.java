package com.theback.audio;

import com.theback.flicker.FixtureIndex.FixtureRecord;
import com.theback.flicker.FixtureType;
import com.theback.flicker.FlickerEngine;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-emulated scheduler for all 14 continuous Backrooms ambience and fixture loops.
 *
 * <p>Paper/vanilla Minecraft has no server-side {@code MovingSoundInstance} packet to mutate the
 * volume or coordinates of an already-playing sound on the client. To preserve seamless looping
 * without click artifacts:
 * <ul>
 *     <li>Each active track is re-triggered {@value #RETRIGGER_LEAD_TICKS} ticks before its
 *         {@link SoundCatalog#durationTicks(String)} expires.</li>
 *     <li>Updated volume/position (such as {@code level2_warp_creaking_loop} unwind fade,
 *         {@code smiler_glitch} intensity, moving pipes, fixtures, or SkinWalker position) are
 *         tracked per tick and applied on initial play and on re-trigger — never by restarting the
 *         sound every tick.</li>
 *     <li>Conditions becoming false, {@code BLACKOUT} muting, dimension changes, cutscene/overlay
 *         muting ({@code inCutscene || overlayState ∈ {1, 3, 4, 5}}), fade completion, or
 *         {@link #stopAllForPlayer(Player)} immediately send {@link SoundStop#named}.</li>
 * </ul>
 */
public final class AmbienceScheduler implements Listener {
    public static final String TRACK_AMBIENCE = "ambience";
    public static final String TRACK_WATER_PIPE = "water_pipe";
    public static final String TRACK_GAS_PIPE = "gas_pipe";
    public static final String TRACK_LEVEL2_WARP_CREAKING = "level2_warp_creaking_loop";
    public static final String TRACK_POOLROOMS_NOON = "poolrooms_ambience_noon";
    public static final String TRACK_POOLROOMS_SUNSET = "poolrooms_ambience_sunset";
    public static final String TRACK_SMILER_LAUGH = "smiler_laugh";
    public static final String TRACK_SMILER_GLITCH = "smiler_glitch";
    public static final String TRACK_INFINITE_GRASS = "infinite_grass_ambience";
    public static final String TRACK_WIND_TUNNEL = "wind_tunnel_ambience";
    public static final String TRACK_FLUORESCENT_LIGHT = "fluorescent_light";
    public static final String TRACK_FLUORESCENT_LIGHT2 = "fluorescent_light2";
    public static final String TRACK_EMERGENCY_ALARM = "emergency_light_alarm";
    public static final String TRACK_SKINWALKER_CHASE = "skinwalker_chase";

    public static final int RETRIGGER_LEAD_TICKS = 2;

    public static final float AMBIENCE_VOLUME = 0.5f;
    public static final float WATER_PIPE_VOLUME = 0.3f;
    public static final float GAS_PIPE_VOLUME = 0.1f;
    public static final float CREAKING_BASE_VOLUME = 0.9f;
    public static final float CREAKING_FADE_PER_TICK = 0.01f;
    public static final float SMILER_GLITCH_VOLUME_STEP = 0.25f;
    public static final float CREAKING_FADE_VOLUME_STEP = 0.25f;
    public static final float POOLROOMS_AMBIENCE_VOLUME = 0.5f;
    public static final float SMILER_LAUGH_VOLUME = 0.5f;
    public static final float INFINITE_GRASS_VOLUME = 0.85f;
    public static final float WIND_TUNNEL_VOLUME = 0.85f;
    public static final float FLUORESCENT_VOLUME = 0.4f;
    public static final float FLUORESCENT2_VOLUME = 0.2f;
    public static final float EMERGENCY_ALARM_VOLUME = 10.0f;
    public static final float SKINWALKER_CHASE_VOLUME = 100.0f;

    public static final double WATER_PIPE_X = 1.5;
    public static final double WATER_PIPE_Y = 20.5;
    public static final double GAS_PIPE_X = 1.5;
    public static final double GAS_PIPE_Y = 22.5;

    public static final double LEVEL324_TUNNEL_Y_THRESHOLD = 20.0;
    public static final double FLUORESCENT_MAX_DIST = 16.0;
    public static final double FLUORESCENT2_MAX_DIST = 15.0;
    public static final double EMERGENCY_ALARM_MAX_DIST = 80.0;

    public static final Set<Integer> MUTE_OVERLAY_STATES = Set.of(1, 3, 4, 5);

    public record Vec3(double x, double y, double z) {
        public double distanceSquared(double ox, double oy, double oz) {
            double dx = x - ox;
            double dy = y - oy;
            double dz = z - oz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    /**
     * Injectable state provider decoupling {@link AmbienceScheduler} from cutscenes, shaders,
     * world events, flickering lights, and SkinWalker AI.
     */
    public interface AmbienceContext {
        AmbienceContext EMPTY = new AmbienceContext() {};

        default boolean isInCutscene(UUID playerId) {
            return false;
        }

        default int overlayState(UUID playerId) {
            return 0;
        }

        default LightState lightState(BackroomsLevelId level) {
            return LightState.ON;
        }

        default boolean isLevel2Warping() {
            return false;
        }

        default float warpAngle(UUID playerId) {
            return 0.0f;
        }

        default boolean isPoolroomsNoon() {
            return true;
        }

        default float glitchTimer(UUID playerId) {
            return 0.0f;
        }

        /**
         * Returns the block-center position {@code (x+0.5, y+0.5, z+0.5)} of the nearest lit
         * non-copy {@link FixtureType#FLUORESCENT} within {@code maxDist} (strictly {@code < maxDist}),
         * or {@code null}.
         */
        default Vec3 nearestFluorescentCenter(
                BackroomsLevelId level, double px, double py, double pz, double maxDist) {
            return null;
        }

        /**
         * Returns the block-center position of the nearest lit non-copy
         * {@link FixtureType#THIN_FLUORESCENT} or {@link FixtureType#TINY_FLUORESCENT} within
         * {@code maxDist} (strictly {@code < maxDist}), or {@code null}.
         */
        default Vec3 nearestFluorescent2Center(
                BackroomsLevelId level, double px, double py, double pz, double maxDist) {
            return null;
        }

        /**
         * Returns the block-center position of the nearest red {@link FixtureType#EMERGENCY_LIGHT}
         * within {@code maxDist} (strictly {@code < maxDist}), or {@code null}.
         */
        default Vec3 nearestEmergencyAlarmCenter(
                BackroomsLevelId level, double px, double py, double pz, double maxDist) {
            return null;
        }

        /**
         * Returns the world position of an active true-form SkinWalker chasing in
         * {@link BackroomsLevelId#LEVEL0}, or {@code null}.
         */
        default Vec3 activeSkinwalkerChasePos(
                BackroomsLevelId level, double px, double py, double pz) {
            return null;
        }
    }

    /**
     * Pure snapshot of all inputs needed to evaluate one player's ambience loops for a single tick.
     */
    public record PlayerSnapshot(
            UUID playerId,
            BackroomsLevelId level,
            double x,
            double y,
            double z,
            boolean inCutscene,
            int overlayState,
            LightState lightState,
            boolean level2Warping,
            float warpAngle,
            boolean poolroomsNoon,
            float glitchTimer,
            Vec3 nearestFluorescentCenter,
            Vec3 nearestFluorescent2Center,
            Vec3 nearestEmergencyAlarmCenter,
            Vec3 skinwalkerChasePos
    ) {
        public PlayerSnapshot {
            Objects.requireNonNull(playerId, "playerId");
            if (lightState == null) {
                lightState = LightState.ON;
            }
        }
    }

    /**
     * Desired state for a single active looping track.
     */
    public record LoopSpec(
            String track,
            Sound.Source source,
            double x,
            double y,
            double z,
            float volume,
            boolean playerRelative,
            boolean fadingOut
    ) {
        public LoopSpec {
            Objects.requireNonNull(track, "track");
            Objects.requireNonNull(source, "source");
        }
    }

    /**
     * Pure command emitted by {@link #stepPlayer(PlayerSnapshot)} for downstream dispatch.
     */
    public record LoopCommand(
            Action action,
            String track,
            Sound.Source source,
            double x,
            double y,
            double z,
            float volume,
            boolean playerRelative
    ) {
        public enum Action {
            PLAY,
            STOP
        }

        static LoopCommand play(LoopSpec spec) {
            return new LoopCommand(
                    Action.PLAY,
                    spec.track(),
                    spec.source(),
                    spec.x(),
                    spec.y(),
                    spec.z(),
                    spec.volume(),
                    spec.playerRelative()
            );
        }

        static LoopCommand stop(String track) {
            return new LoopCommand(Action.STOP, track, null, 0.0, 0.0, 0.0, 0.0f, false);
        }
    }

    /**
     * Runtime tracking state for one active player loop.
     */
    public static final class ActiveLoop {
        private final String track;
        private Sound.Source source;
        private double x;
        private double y;
        private double z;
        private float volume;
        private float playingVolume;
        private boolean playerRelative;
        private boolean fadingOut;
        private int remainingTicks;

        ActiveLoop(LoopSpec spec, int durationTicks) {
            this.track = spec.track();
            this.remainingTicks = durationTicks;
            this.playingVolume = spec.volume();
            updateFrom(spec);
        }

        void updateFrom(LoopSpec spec) {
            this.source = spec.source();
            this.x = spec.x();
            this.y = spec.y();
            this.z = spec.z();
            this.volume = spec.volume();
            this.playerRelative = spec.playerRelative();
            this.fadingOut = spec.fadingOut();
        }

        public String track() {
            return track;
        }

        public Sound.Source source() {
            return source;
        }

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public double z() {
            return z;
        }

        public float volume() {
            return volume;
        }

        public float playingVolume() {
            return playingVolume;
        }

        public boolean playerRelative() {
            return playerRelative;
        }

        public boolean fadingOut() {
            return fadingOut;
        }

        public int remainingTicks() {
            return remainingTicks;
        }
    }

    /**
     * Platform sound dispatcher (defaults to Adventure {@code player.playSound}/{@code player.stopSound}).
     */
    public interface SoundEmitter {
        void dispatch(Player player, LoopCommand command, SoundCatalog catalog);
    }

    private static final SoundEmitter ADVENTURE_EMITTER = (player, cmd, catalog) -> {
        if (cmd.action() == LoopCommand.Action.STOP) {
            player.stopSound(SoundStop.named(catalog.key(cmd.track())));
            return;
        }
        Sound sound = Sound.sound(catalog.key(cmd.track()), cmd.source(), cmd.volume(), 1.0f);
        if (cmd.playerRelative()) {
            player.playSound(sound, Sound.Emitter.self());
        } else {
            player.playSound(sound, cmd.x(), cmd.y(), cmd.z());
        }
    };

    private final SoundCatalog catalog;
    private final AmbienceContext context;
    private final SoundEmitter emitter;
    private final Map<UUID, Map<String, ActiveLoop>> activeLoops = new ConcurrentHashMap<>();
    private final Map<UUID, BackroomsLevelId> lastLevelByPlayer = new ConcurrentHashMap<>();
    private final Set<UUID> creakingFadeCompleted = ConcurrentHashMap.newKeySet();
    private BukkitTask tickTask;

    public AmbienceScheduler(SoundCatalog catalog, AmbienceContext context) {
        this(catalog, context, ADVENTURE_EMITTER);
    }

    public AmbienceScheduler(SoundCatalog catalog, AmbienceContext context, SoundEmitter emitter) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.context = Objects.requireNonNull(context, "context");
        this.emitter = Objects.requireNonNull(emitter, "emitter");
    }

    /**
     * Helper querying {@link FlickerEngine} for the nearest lit non-copy
     * {@link FixtureType#FLUORESCENT} block center strictly within {@code maxDist}.
     */
    public static Vec3 findNearestFluorescentCenter(
            FlickerEngine flickerEngine,
            BackroomsLevelId level,
            double px,
            double py,
            double pz,
            double maxDist
    ) {
        return findNearestFixtureCenter(flickerEngine, level, px, py, pz, FixtureType.FLUORESCENT, maxDist);
    }

    /**
     * Helper querying {@link FlickerEngine} for the nearest lit non-copy
     * {@link FixtureType#THIN_FLUORESCENT} or {@link FixtureType#TINY_FLUORESCENT} block center
     * strictly within {@code maxDist}.
     */
    public static Vec3 findNearestFluorescent2Center(
            FlickerEngine flickerEngine,
            BackroomsLevelId level,
            double px,
            double py,
            double pz,
            double maxDist
    ) {
        if (flickerEngine == null || level == null || !level.isBackrooms() || maxDist <= 0.0) {
            return null;
        }
        String worldKey = level.worldKey();
        Vec3 best = null;
        double bestDistSq = maxDist * maxDist;

        Optional<FixtureRecord> thin = flickerEngine.getNearestLitFixture(
                worldKey, px, py, pz, FixtureType.THIN_FLUORESCENT, maxDist);
        if (thin.isPresent()) {
            FixtureRecord rec = thin.get();
            Vec3 center = fixtureCenter(rec);
            double dSq = center.distanceSquared(px, py, pz);
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = center;
            }
        }

        Optional<FixtureRecord> tiny = flickerEngine.getNearestLitFixture(
                worldKey, px, py, pz, FixtureType.TINY_FLUORESCENT, maxDist);
        if (tiny.isPresent()) {
            FixtureRecord rec = tiny.get();
            Vec3 center = fixtureCenter(rec);
            double dSq = center.distanceSquared(px, py, pz);
            if (dSq < bestDistSq) {
                best = center;
            }
        }

        return best;
    }

    /**
     * Helper querying {@link FlickerEngine} for the nearest red {@link FixtureType#EMERGENCY_LIGHT}
     * block center strictly within {@code maxDist}.
     */
    public static Vec3 findNearestEmergencyAlarmCenter(
            FlickerEngine flickerEngine,
            BackroomsLevelId level,
            double px,
            double py,
            double pz,
            double maxDist
    ) {
        return findNearestFixtureCenter(flickerEngine, level, px, py, pz, FixtureType.EMERGENCY_LIGHT, maxDist);
    }

    private static Vec3 findNearestFixtureCenter(
            FlickerEngine flickerEngine,
            BackroomsLevelId level,
            double px,
            double py,
            double pz,
            FixtureType type,
            double maxDist
    ) {
        if (flickerEngine == null || level == null || !level.isBackrooms() || maxDist <= 0.0) {
            return null;
        }
        Optional<FixtureRecord> opt = flickerEngine.getNearestLitFixture(
                level.worldKey(), px, py, pz, type, maxDist);
        if (opt.isEmpty()) {
            return null;
        }
        Vec3 center = fixtureCenter(opt.get());
        return center.distanceSquared(px, py, pz) < maxDist * maxDist ? center : null;
    }

    private static Vec3 fixtureCenter(FixtureRecord rec) {
        return new Vec3(rec.x + 0.5, rec.y + 0.5, rec.z + 0.5);
    }

    /**
     * Returns {@code true} when all 14 ambience loops must be muted for the player.
     */
    public static boolean shouldMuteAll(BackroomsLevelId level, boolean inCutscene, int overlayState) {
        if (level == null || !level.isBackrooms()) {
            return true;
        }
        return inCutscene || MUTE_OVERLAY_STATES.contains(overlayState);
    }

    /**
     * Pure evaluation of all 14 looping tracks for the given {@link PlayerSnapshot}.
     * Returns an empty map when muted or outside the Backrooms.
     */
    public static Map<String, LoopSpec> evaluateDesiredLoops(
            PlayerSnapshot snapshot,
            Map<String, ActiveLoop> currentActiveLoops
    ) {
        return evaluateDesiredLoops(snapshot, currentActiveLoops, false);
    }

    static Map<String, LoopSpec> evaluateDesiredLoops(
            PlayerSnapshot snapshot,
            Map<String, ActiveLoop> currentActiveLoops,
            boolean creakingFadeDone
    ) {
        Objects.requireNonNull(snapshot, "snapshot");
        BackroomsLevelId level = snapshot.level();
        if (shouldMuteAll(level, snapshot.inCutscene(), snapshot.overlayState())) {
            return Map.of();
        }

        Map<String, LoopSpec> desired = new LinkedHashMap<>();
        double px = snapshot.x();
        double py = snapshot.y();
        double pz = snapshot.z();
        LightState lightState = snapshot.lightState();
        boolean isBlackout = (lightState == LightState.BLACKOUT);

        // 1. ambience (AMBIENT): LEVEL1 || LEVEL2, player-relative, 0.5f
        if (level == BackroomsLevelId.LEVEL1 || level == BackroomsLevelId.LEVEL2) {
            desired.put(TRACK_AMBIENCE, new LoopSpec(
                    TRACK_AMBIENCE, Sound.Source.AMBIENT, px, py, pz, AMBIENCE_VOLUME, true, false));
        }

        // 2. water_pipe (AMBIENT): LEVEL2, pos=(1.5, 20.5, pz), 0.3f
        // 3. gas_pipe (AMBIENT): LEVEL2, pos=(1.5, 22.5, pz), 0.1f
        if (level == BackroomsLevelId.LEVEL2) {
            desired.put(TRACK_WATER_PIPE, new LoopSpec(
                    TRACK_WATER_PIPE, Sound.Source.AMBIENT, WATER_PIPE_X, WATER_PIPE_Y, pz,
                    WATER_PIPE_VOLUME, false, false));
            desired.put(TRACK_GAS_PIPE, new LoopSpec(
                    TRACK_GAS_PIPE, Sound.Source.AMBIENT, GAS_PIPE_X, GAS_PIPE_Y, pz,
                    GAS_PIPE_VOLUME, false, false));
        }

        // 4. level2_warp_creaking_loop (AMBIENT): LEVEL2 && (isWarping || warpAngle > 0.0f)
        // Continues during t=1200..1250 unwind after isWarping clears, fading -0.01f/tick.
        if (level == BackroomsLevelId.LEVEL2) {
            if (snapshot.level2Warping()) {
                desired.put(TRACK_LEVEL2_WARP_CREAKING, new LoopSpec(
                        TRACK_LEVEL2_WARP_CREAKING, Sound.Source.AMBIENT, px, py, pz,
                        CREAKING_BASE_VOLUME, true, false));
            } else if (Float.isFinite(snapshot.warpAngle()) && snapshot.warpAngle() > 0.0f) {
                if (!creakingFadeDone) {
                    ActiveLoop existing = currentActiveLoops != null
                            ? currentActiveLoops.get(TRACK_LEVEL2_WARP_CREAKING)
                            : null;
                    float prevVol = (existing != null) ? existing.volume() : CREAKING_BASE_VOLUME;
                    float nextVol = prevVol - CREAKING_FADE_PER_TICK;
                    if (nextVol > 0.0f) {
                        desired.put(TRACK_LEVEL2_WARP_CREAKING, new LoopSpec(
                                TRACK_LEVEL2_WARP_CREAKING, Sound.Source.AMBIENT, px, py, pz,
                                nextVol, true, true));
                    }
                }
            }
        }

        // 5. poolrooms_ambience_noon (AMBIENT): POOLROOMS && isNoon, 0.5f
        // 6. poolrooms_ambience_sunset (AMBIENT): POOLROOMS && !isNoon, 0.5f
        if (level == BackroomsLevelId.POOLROOMS) {
            if (snapshot.poolroomsNoon()) {
                desired.put(TRACK_POOLROOMS_NOON, new LoopSpec(
                        TRACK_POOLROOMS_NOON, Sound.Source.AMBIENT, px, py, pz,
                        POOLROOMS_AMBIENCE_VOLUME, true, false));
            } else {
                desired.put(TRACK_POOLROOMS_SUNSET, new LoopSpec(
                        TRACK_POOLROOMS_SUNSET, Sound.Source.AMBIENT, px, py, pz,
                        POOLROOMS_AMBIENCE_VOLUME, true, false));
            }
        }

        // 7. smiler_laugh (AMBIENT): LEVEL1 && lightState == BLACKOUT, 0.5f
        if (level == BackroomsLevelId.LEVEL1 && isBlackout) {
            desired.put(TRACK_SMILER_LAUGH, new LoopSpec(
                    TRACK_SMILER_LAUGH, Sound.Source.AMBIENT, px, py, pz,
                    SMILER_LAUGH_VOLUME, true, false));
        }

        // 8. smiler_glitch (AMBIENT): glitchTimer > 0.0f, vol = glitchTimer + 0.1f (uncapped)
        float glitchTimer = snapshot.glitchTimer();
        if (Float.isFinite(glitchTimer) && glitchTimer > 0.0f) {
            desired.put(TRACK_SMILER_GLITCH, new LoopSpec(
                    TRACK_SMILER_GLITCH, Sound.Source.AMBIENT, px, py, pz,
                    glitchTimer + 0.1f, true, false));
        }

        // 9. infinite_grass_ambience (AMBIENT): INFINITE_FIELD || (LEVEL324 && py >= 20), 0.85f
        // 10. wind_tunnel_ambience (AMBIENT): LEVEL324 && py < 20, 0.85f
        if (level == BackroomsLevelId.INFINITE_FIELD
                || (level == BackroomsLevelId.LEVEL324 && py >= LEVEL324_TUNNEL_Y_THRESHOLD)) {
            desired.put(TRACK_INFINITE_GRASS, new LoopSpec(
                    TRACK_INFINITE_GRASS, Sound.Source.AMBIENT, px, py, pz,
                    INFINITE_GRASS_VOLUME, true, false));
        } else if (level == BackroomsLevelId.LEVEL324 && py < LEVEL324_TUNNEL_Y_THRESHOLD) {
            desired.put(TRACK_WIND_TUNNEL, new LoopSpec(
                    TRACK_WIND_TUNNEL, Sound.Source.AMBIENT, px, py, pz,
                    WIND_TUNNEL_VOLUME, true, false));
        }

        // 11. fluorescent_light (BLOCK): nearest lit non-copy FLUORESCENT < 16m, pos=(cx, cy-0.5, cz), 0.4f
        Vec3 fluor = snapshot.nearestFluorescentCenter();
        if (!isBlackout && fluor != null
                && fluor.distanceSquared(px, py, pz) < FLUORESCENT_MAX_DIST * FLUORESCENT_MAX_DIST) {
            desired.put(TRACK_FLUORESCENT_LIGHT, new LoopSpec(
                    TRACK_FLUORESCENT_LIGHT, Sound.Source.BLOCK,
                    fluor.x(), fluor.y() - 0.5, fluor.z(),
                    FLUORESCENT_VOLUME, false, false));
        }

        // 12. fluorescent_light2 (BLOCK): nearest lit non-copy THIN/TINY < 15m && !BLACKOUT, 0.2f
        Vec3 fluor2 = snapshot.nearestFluorescent2Center();
        if (!isBlackout && fluor2 != null
                && fluor2.distanceSquared(px, py, pz) < FLUORESCENT2_MAX_DIST * FLUORESCENT2_MAX_DIST) {
            desired.put(TRACK_FLUORESCENT_LIGHT2, new LoopSpec(
                    TRACK_FLUORESCENT_LIGHT2, Sound.Source.BLOCK,
                    fluor2.x(), fluor2.y(), fluor2.z(),
                    FLUORESCENT2_VOLUME, false, false));
        }

        // 13. emergency_light_alarm (BLOCK): nearest red EMERGENCY_LIGHT < 80m && !BLACKOUT, 10.0f
        Vec3 alarm = snapshot.nearestEmergencyAlarmCenter();
        if (!isBlackout && alarm != null
                && alarm.distanceSquared(px, py, pz) < EMERGENCY_ALARM_MAX_DIST * EMERGENCY_ALARM_MAX_DIST) {
            desired.put(TRACK_EMERGENCY_ALARM, new LoopSpec(
                    TRACK_EMERGENCY_ALARM, Sound.Source.BLOCK,
                    alarm.x(), alarm.y(), alarm.z(),
                    EMERGENCY_ALARM_VOLUME, false, false));
        }

        // 14. skinwalker_chase (HOSTILE): active true-form SkinWalker chasing in LEVEL0, 100.0f
        Vec3 swPos = snapshot.skinwalkerChasePos();
        if (level == BackroomsLevelId.LEVEL0 && swPos != null) {
            desired.put(TRACK_SKINWALKER_CHASE, new LoopSpec(
                    TRACK_SKINWALKER_CHASE, Sound.Source.HOSTILE,
                    swPos.x(), swPos.y(), swPos.z(),
                    SKINWALKER_CHASE_VOLUME, false, false));
        }

        return desired;
    }

    /**
     * Advances a single player's loop state by one tick and returns the exact {@link LoopCommand}s
     * to emit. Pure and Bukkit-free for unit testing.
     */
    public List<LoopCommand> stepPlayer(PlayerSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        UUID playerId = snapshot.playerId();
        BackroomsLevelId level = snapshot.level();
        BackroomsLevelId prevLevel = lastLevelByPlayer.get(playerId);
        Map<String, ActiveLoop> current = activeLoops.get(playerId);
        List<LoopCommand> commands = new ArrayList<>();

        // Changing dimensions immediately stops all tracks from the previous level.
        if (prevLevel != null && prevLevel != level) {
            creakingFadeCompleted.remove(playerId);
            if (current != null && !current.isEmpty()) {
                for (String track : current.keySet()) {
                    commands.add(LoopCommand.stop(track));
                }
                current.clear();
            }
        }

        if (level != BackroomsLevelId.LEVEL2
                || snapshot.level2Warping()
                || !Float.isFinite(snapshot.warpAngle())
                || snapshot.warpAngle() <= 0.0f) {
            creakingFadeCompleted.remove(playerId);
        }

        if (shouldMuteAll(level, snapshot.inCutscene(), snapshot.overlayState())) {
            if (current != null && !current.isEmpty()) {
                for (String track : current.keySet()) {
                    commands.add(LoopCommand.stop(track));
                }
            }
            activeLoops.remove(playerId);
            if (level == null || !level.isBackrooms()) {
                lastLevelByPlayer.remove(playerId);
            } else {
                lastLevelByPlayer.put(playerId, level);
            }
            return commands;
        }

        lastLevelByPlayer.put(playerId, level);

        if (current != null) {
            for (ActiveLoop loop : current.values()) {
                loop.remainingTicks--;
            }
        }

        boolean creakingFadeDone = creakingFadeCompleted.contains(playerId);
        Map<String, LoopSpec> desired = evaluateDesiredLoops(snapshot, current, creakingFadeDone);

        // Stop tracks whose activation condition became false (or fade ended).
        if (current != null && !current.isEmpty()) {
            Iterator<Map.Entry<String, ActiveLoop>> it = current.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, ActiveLoop> entry = it.next();
                String track = entry.getKey();
                if (!desired.containsKey(track)) {
                    commands.add(LoopCommand.stop(track));
                    it.remove();
                    if (TRACK_LEVEL2_WARP_CREAKING.equals(track)
                            && level == BackroomsLevelId.LEVEL2
                            && !snapshot.level2Warping()
                            && Float.isFinite(snapshot.warpAngle())
                            && snapshot.warpAngle() > 0.0f) {
                        creakingFadeCompleted.add(playerId);
                    }
                }
            }
        }

        if (!desired.isEmpty()) {
            if (current == null) {
                current = new HashMap<>(desired.size());
                activeLoops.put(playerId, current);
            }
            for (LoopSpec spec : desired.values()) {
                ActiveLoop existing = current.get(spec.track());
                if (existing == null) {
                    int durationTicks = catalog.durationTicks(spec.track());
                    current.put(spec.track(), new ActiveLoop(spec, durationTicks));
                    commands.add(LoopCommand.play(spec));
                } else {
                    boolean fixtureMoved = isPositionalFixtureTrack(spec.track())
                            && (existing.x() != spec.x()
                                    || existing.y() != spec.y()
                                    || existing.z() != spec.z());
                    boolean volumeStepped = shouldRetriggerForVolumeChange(spec, existing.playingVolume());
                    existing.updateFrom(spec);
                    if (fixtureMoved || volumeStepped) {
                        commands.add(LoopCommand.stop(spec.track()));
                        existing.remainingTicks = catalog.durationTicks(spec.track());
                        existing.playingVolume = spec.volume();
                        commands.add(LoopCommand.play(spec));
                    } else if (existing.remainingTicks <= RETRIGGER_LEAD_TICKS) {
                        existing.remainingTicks = catalog.durationTicks(spec.track());
                        existing.playingVolume = spec.volume();
                        commands.add(LoopCommand.play(spec));
                    }
                }
            }
        } else if (current != null && current.isEmpty()) {
            activeLoops.remove(playerId);
        }

        return commands;
    }

    private static boolean isPositionalFixtureTrack(String track) {
        return TRACK_FLUORESCENT_LIGHT.equals(track)
                || TRACK_FLUORESCENT_LIGHT2.equals(track)
                || TRACK_EMERGENCY_ALARM.equals(track);
    }

    static boolean shouldRetriggerForVolumeChange(LoopSpec spec, float playingVolume) {
        String track = spec.track();
        if (TRACK_SMILER_GLITCH.equals(track)) {
            return Math.abs(spec.volume() - playingVolume) >= SMILER_GLITCH_VOLUME_STEP;
        }
        if (TRACK_LEVEL2_WARP_CREAKING.equals(track) && spec.fadingOut()) {
            return Math.abs(spec.volume() - playingVolume) >= CREAKING_FADE_VOLUME_STEP;
        }
        return false;
    }

    static boolean shouldQueryFluorescent2(BackroomsLevelId level) {
        return level != null && level.isBackrooms();
    }

    static Vec3 resolveFluorescent2Center(
            AmbienceContext context,
            BackroomsLevelId level,
            double px,
            double py,
            double pz,
            LightState lightState
    ) {
        if (lightState == LightState.BLACKOUT || !shouldQueryFluorescent2(level)) {
            return null;
        }
        return context.nearestFluorescent2Center(level, px, py, pz, FLUORESCENT2_MAX_DIST);
    }

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stop();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        BukkitTask task = this.tickTask;
        if (task != null) {
            task.cancel();
            this.tickTask = null;
        }
        cleanupAll();
    }

    public void tickAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            tick(player);
        }
    }

    public void tick(Player player) {
        Objects.requireNonNull(player, "player");
        UUID playerId = player.getUniqueId();
        BackroomsLevelId level = BackroomsLevelId.byWorld(player.getWorld()).orElse(BackroomsLevelId.OVERWORLD);
        Location loc = player.getLocation();
        double px = loc.getX();
        double py = loc.getY();
        double pz = loc.getZ();

        boolean inCutscene = context.isInCutscene(playerId);
        int overlayState = context.overlayState(playerId);

        LightState lightState = LightState.ON;
        boolean level2Warping = false;
        float warpAngle = 0.0f;
        boolean poolroomsNoon = true;
        float glitchTimer = 0.0f;
        Vec3 fluor = null;
        Vec3 fluor2 = null;
        Vec3 alarm = null;
        Vec3 swPos = null;

        if (!shouldMuteAll(level, inCutscene, overlayState)) {
            lightState = context.lightState(level);
            if (lightState == null) {
                lightState = LightState.ON;
            }
            if (level == BackroomsLevelId.LEVEL2) {
                level2Warping = context.isLevel2Warping();
                warpAngle = context.warpAngle(playerId);
            }
            if (level == BackroomsLevelId.POOLROOMS) {
                poolroomsNoon = context.isPoolroomsNoon();
            }
            glitchTimer = context.glitchTimer(playerId);
            if (lightState != LightState.BLACKOUT) {
                if (level == BackroomsLevelId.LEVEL0) {
                    fluor = context.nearestFluorescentCenter(level, px, py, pz, FLUORESCENT_MAX_DIST);
                    alarm = context.nearestEmergencyAlarmCenter(level, px, py, pz, EMERGENCY_ALARM_MAX_DIST);
                }
                fluor2 = resolveFluorescent2Center(context, level, px, py, pz, lightState);
            }
            if (level == BackroomsLevelId.LEVEL0) {
                swPos = context.activeSkinwalkerChasePos(level, px, py, pz);
            }
        }

        PlayerSnapshot snapshot = new PlayerSnapshot(
                playerId,
                level,
                px,
                py,
                pz,
                inCutscene,
                overlayState,
                lightState,
                level2Warping,
                warpAngle,
                poolroomsNoon,
                glitchTimer,
                fluor,
                fluor2,
                alarm,
                swPos
        );

        List<LoopCommand> commands = stepPlayer(snapshot);
        for (int i = 0; i < commands.size(); i++) {
            emitter.dispatch(player, commands.get(i), catalog);
        }
    }

    /**
     * Immediately stops all active ambience loops for {@code player} (for Cutscene / Jumpscare /
     * dimension exit) and clears tracked state.
     */
    public void stopAllForPlayer(Player player) {
        if (player == null) {
            return;
        }
        UUID playerId = player.getUniqueId();
        lastLevelByPlayer.remove(playerId);
        creakingFadeCompleted.remove(playerId);
        Map<String, ActiveLoop> current = activeLoops.remove(playerId);
        if (current == null || current.isEmpty()) {
            return;
        }
        for (String track : current.keySet()) {
            emitter.dispatch(player, LoopCommand.stop(track), catalog);
        }
    }

    /**
     * Stops all active loops for every currently online tracked player and clears all maps.
     */
    public void cleanupAll() {
        if (Bukkit.getServer() != null) {
            for (UUID playerId : new ArrayList<>(activeLoops.keySet())) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null) {
                    stopAllForPlayer(player);
                }
            }
        }
        activeLoops.clear();
        lastLevelByPlayer.clear();
        creakingFadeCompleted.clear();
    }

    public Map<String, ActiveLoop> activeLoopsFor(UUID playerId) {
        if (playerId == null) {
            return Map.of();
        }
        Map<String, ActiveLoop> current = activeLoops.get(playerId);
        if (current == null || current.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new HashMap<>(current));
    }

    public int trackedPlayerCount() {
        return activeLoops.size();
    }

    public int trackedLevelCount() {
        return lastLevelByPlayer.size();
    }

    public SoundCatalog catalog() {
        return catalog;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        stopAllForPlayer(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        activeLoops.remove(playerId);
        lastLevelByPlayer.remove(playerId);
        creakingFadeCompleted.remove(playerId);
    }
}
