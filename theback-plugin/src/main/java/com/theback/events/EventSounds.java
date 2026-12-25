package com.theback.events;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Spatial sound dispatch helpers matching upstream {@code com.sp.world.events.EventSounds}.
 *
 * <p>All sounds play on {@link Sound.Source#AMBIENT} (wire {@code SoundCategory.AMBIENT}) at pitch
 * {@code 1.0f} under the {@code theback} namespace. Every key matches
 * {@code resourcepack/sound-durations.json}.
 */
public final class EventSounds {
    public static final String NAMESPACE = "theback";
    public static final float PITCH = 1.0f;
    public static final float STANDARD_VOLUME = 100.0f;
    public static final float DISTANT_VOLUME = 1000.0f;
    public static final int RANDOM_LOCATION_REPEAT_COUNT = 5;
    public static final int DISTANT_RANGE = 300;
    public static final int LEVEL2_Z_OFFSET = 200;

    // Exact sound event keys verified against resourcepack/sound-durations.json & upstream ModSounds.
    public static final String LIGHTS_OUT = "lights_out";
    public static final String LIGHTS_ON = "lights_on";

    public static final String INTERCOM_BASIC1 = "intercom_basic1";
    public static final String INTERCOM_BASIC2 = "intercom_basic2";
    public static final String INTERCOM_REVERSED = "intercom_reversed";
    public static final String INTERCOM_FRIEND = "intercom_friend";

    public static final String CREEPY_MUSIC1 = "creepy_music1";
    public static final String CREEPY_MUSIC2 = "creepy_music2";
    public static final String FAR_CROWD = "far_crowd";

    public static final String LEVEL1_AMBIENCE1 = "level1_ambience1";
    public static final String LEVEL1_AMBIENCE2 = "level1_ambience2";
    public static final String LEVEL1_AMBIENCE3 = "level1_ambience3";
    public static final String LEVEL1_AMBIENCE4 = "level1_ambience4";

    public static final String CREAKING1 = "creaking1";
    public static final String CREAKING2 = "creaking2";
    public static final String LEVEL2_AMBIENCE = "level2_ambience";

    public static final String POOLROOMS_SPLASH1 = "poolrooms_splash1";
    public static final String POOLROOMS_SPLASH2 = "poolrooms_splash2";
    public static final String POOLROOMS_DRIP1 = "poolrooms_drip1";
    public static final String POOLROOMS_DRIP2 = "poolrooms_drip2";

    public static final String SUNSET_TRANSITION = "sunset_transition";
    public static final String MIDNIGHT_TRANSITION = "midnight_transition";
    public static final String SUNSET_TRANSITION_END = "sunset_transition_end";

    public static final String INFINITE_GRASS_SOUNDEVENT = "infinite_grass_soundevent";
    public static final String INFINITE_GRASS_SOUNDEVENT_FAR = "infinite_grass_soundevent_far";

    // Upstream ModSounds.SCREECH_SOUNDEVENT_FAR registers as "walker_screech".
    public static final String SCREECH_SOUNDEVENT_FAR = "walker_screech";

    public record SoundDispatch(
            Key key,
            Sound.Source source,
            double x,
            double y,
            double z,
            float volume,
            float pitch
    ) {
    }

    @FunctionalInterface
    public interface SoundSink {
        void emit(int playerIndex, SoundDispatch dispatch);
    }

    public record PlayerCoords(int blockX, int blockY, int blockZ) {
    }

    private EventSounds() {
    }

    public static Key soundKey(String rawKey) {
        Objects.requireNonNull(rawKey, "soundKey");
        String stripped = rawKey.startsWith(NAMESPACE + ":")
                ? rawKey.substring(NAMESPACE.length() + 1)
                : rawKey;
        return Key.key(NAMESPACE, stripped);
    }

    public static void playSound(World world, String soundKey) {
        if (world == null) {
            return;
        }
        List<Player> players = world.getPlayers();
        if (players.isEmpty()) {
            return;
        }
        Key key = soundKey(soundKey);
        Sound sound = Sound.sound(key, Sound.Source.AMBIENT, STANDARD_VOLUME, PITCH);
        for (Player player : players) {
            Location loc = player.getLocation();
            player.playSound(sound, loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        }
    }

    public static void playSoundWithRandLocation(World world, String soundKey, int yLevel, int range) {
        if (range < 0) {
            throw new IllegalArgumentException("range must be >= 0, got " + range);
        }
        if (world == null) {
            return;
        }
        List<Player> players = world.getPlayers();
        if (players.isEmpty()) {
            return;
        }
        List<PlayerCoords> coords = extractCoords(players);
        Sound sound = Sound.sound(soundKey(soundKey), Sound.Source.AMBIENT, STANDARD_VOLUME, PITCH);
        dispatchRandomLocation(coords, soundKey, yLevel, range, ThreadLocalRandom.current(),
                (idx, d) -> players.get(idx).playSound(sound, d.x(), d.y(), d.z()));
    }

    public static void playDistantSound(World world, String soundKey) {
        if (world == null) {
            return;
        }
        List<Player> players = world.getPlayers();
        if (players.isEmpty()) {
            return;
        }
        List<PlayerCoords> coords = extractCoords(players);
        Sound sound = Sound.sound(soundKey(soundKey), Sound.Source.AMBIENT, DISTANT_VOLUME, PITCH);
        dispatchDistant(coords, soundKey, ThreadLocalRandom.current(),
                (idx, d) -> players.get(idx).playSound(sound, d.x(), d.y(), d.z()));
    }

    public static void playLevel2Sound(World world, String soundKey) {
        if (world == null) {
            return;
        }
        List<Player> players = world.getPlayers();
        if (players.isEmpty()) {
            return;
        }
        List<PlayerCoords> coords = extractCoords(players);
        Sound sound = Sound.sound(soundKey(soundKey), Sound.Source.AMBIENT, DISTANT_VOLUME, PITCH);
        dispatchLevel2(coords, soundKey, ThreadLocalRandom.current(),
                (idx, d) -> players.get(idx).playSound(sound, d.x(), d.y(), d.z()));
    }

    public static void dispatchPlaySound(List<PlayerCoords> players, String soundKey, SoundSink sink) {
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(sink, "sink");
        Key key = soundKey(soundKey);
        for (int i = 0; i < players.size(); i++) {
            PlayerCoords p = players.get(i);
            sink.emit(i, new SoundDispatch(key, Sound.Source.AMBIENT, p.blockX(), p.blockY(), p.blockZ(),
                    STANDARD_VOLUME, PITCH));
        }
    }

    public static void dispatchRandomLocation(
            List<PlayerCoords> players,
            String soundKey,
            int yLevel,
            int range,
            RandomGenerator rng,
            SoundSink sink
    ) {
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(rng, "rng");
        Objects.requireNonNull(sink, "sink");
        if (range < 0) {
            throw new IllegalArgumentException("range must be >= 0, got " + range);
        }
        Key key = soundKey(soundKey);
        for (int i = 0; i < players.size(); i++) {
            PlayerCoords p = players.get(i);
            for (int r = 0; r < RANDOM_LOCATION_REPEAT_COUNT; r++) {
                int dx = rng.nextInt(-range, range + 1);
                int dz = rng.nextInt(-range, range + 1);
                sink.emit(i, new SoundDispatch(key, Sound.Source.AMBIENT, p.blockX() + dx, yLevel, p.blockZ() + dz,
                        STANDARD_VOLUME, PITCH));
            }
        }
    }

    public static void dispatchDistant(
            List<PlayerCoords> players,
            String soundKey,
            RandomGenerator rng,
            SoundSink sink
    ) {
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(rng, "rng");
        Objects.requireNonNull(sink, "sink");
        Key key = soundKey(soundKey);
        int sharedDx = rng.nextInt(-DISTANT_RANGE, DISTANT_RANGE + 1);
        int sharedDz = rng.nextInt(-DISTANT_RANGE, DISTANT_RANGE + 1);
        for (int i = 0; i < players.size(); i++) {
            PlayerCoords p = players.get(i);
            sink.emit(i, new SoundDispatch(key, Sound.Source.AMBIENT, p.blockX() + sharedDx, p.blockY(),
                    p.blockZ() + sharedDz, DISTANT_VOLUME, PITCH));
        }
    }

    public static void dispatchLevel2(
            List<PlayerCoords> players,
            String soundKey,
            RandomGenerator rng,
            SoundSink sink
    ) {
        Objects.requireNonNull(players, "players");
        Objects.requireNonNull(rng, "rng");
        Objects.requireNonNull(sink, "sink");
        Key key = soundKey(soundKey);
        int sharedDz = rng.nextBoolean() ? LEVEL2_Z_OFFSET : -LEVEL2_Z_OFFSET;
        for (int i = 0; i < players.size(); i++) {
            PlayerCoords p = players.get(i);
            sink.emit(i, new SoundDispatch(key, Sound.Source.AMBIENT, p.blockX(), p.blockY(), p.blockZ() + sharedDz,
                    DISTANT_VOLUME, PITCH));
        }
    }

    private static List<PlayerCoords> extractCoords(List<Player> players) {
        List<PlayerCoords> out = new ArrayList<>(players.size());
        for (Player player : players) {
            Location loc = player.getLocation();
            out.add(new PlayerCoords(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()));
        }
        return out;
    }
}
