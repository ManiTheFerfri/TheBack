package com.theback.audio;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.kyori.adventure.key.Key;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable catalog of all 65 {@code theback:*} sound events loaded from the bundled
 * {@code /sound-durations.json} manifest.
 *
 * <p>Loading is strictly fail-closed: missing resources, malformed JSON, non-positive durations,
 * or any missing required event key throws {@link IllegalStateException}.
 *
 * <p>Note: {@code vanilla_wood_step} and {@code vanilla_copper_step} are Overworld replay events
 * managed by {@link com.theback.mechanics.FootstepManager} and are intentionally excluded from
 * the 65 upstream event keys in {@code sound-durations.json}.
 */
public final class SoundCatalog {
    public static final String NAMESPACE = "theback";
    public static final String BUNDLED_RESOURCE_PATH = "/sound-durations.json";
    public static final int EXPECTED_EVENT_COUNT = 65;

    /**
     * Exact set of 14 server-emulated looping ambience tracks managed by {@link AmbienceScheduler}.
     */
    public static final Set<String> LOOPING_TRACKS = Set.of(
            "ambience",
            "water_pipe",
            "gas_pipe",
            "level2_warp_creaking_loop",
            "poolrooms_ambience_noon",
            "poolrooms_ambience_sunset",
            "smiler_laugh",
            "smiler_glitch",
            "infinite_grass_ambience",
            "wind_tunnel_ambience",
            "fluorescent_light",
            "fluorescent_light2",
            "emergency_light_alarm",
            "skinwalker_chase"
    );

    /**
     * Exact set of 65 upstream {@code theback:*} event keys required in {@code sound-durations.json}.
     */
    public static final Set<String> REQUIRED_EVENT_KEYS = Set.of(
            "silence",
            "zoomin",
            "zoomout",
            "flashlight_click",
            "fluorescent_light",
            "fluorescent_light2",
            "lights_out",
            "lights_on",
            "ambience",
            "light_blink",
            "intercom_basic1",
            "intercom_basic2",
            "intercom_friend",
            "intercom_reversed",
            "creepy_music1",
            "creepy_music2",
            "far_crowd",
            "level1_ambience1",
            "level1_ambience2",
            "level1_ambience3",
            "level1_ambience4",
            "water_pipe",
            "gas_pipe",
            "creaking1",
            "creaking2",
            "level2_ambience",
            "level2_warp_creaking_loop",
            "sunset_transition",
            "midnight_transition",
            "sunset_transition_end",
            "swim",
            "poolrooms_ambience_noon",
            "poolrooms_ambience_sunset",
            "poolrooms_splash1",
            "poolrooms_splash2",
            "poolrooms_drip1",
            "poolrooms_drip2",
            "falling",
            "glitch",
            "noescape",
            "skinwalker_ambience",
            "skinwalker_sniff",
            "skinwalker_footstep",
            "skinwalker_chase",
            "skinwalker_notice",
            "skinwalker_bone_crack",
            "skinwalker_bone_crack_long",
            "skinwalker_reveal",
            "jumpscare",
            "skinwalker_release",
            "smiler_laugh",
            "smiler_glitch",
            "carpet_run",
            "carpet_walk",
            "concrete_run",
            "concrete_walk",
            "grass_run",
            "grass_walk",
            "infinite_grass_ambience",
            "wind_tunnel_ambience",
            "infinite_grass_soundevent",
            "infinite_grass_soundevent_far",
            "emergency_light_alarm",
            "walker_footstep",
            "walker_screech"
    );

    private static final String NAMESPACE_PREFIX = NAMESPACE + ":";

    private record Entry(String name, Key key, long durationMs, int durationTicks) {
    }

    private final Map<String, Entry> entries;
    private final Set<String> unmodifiableKeys;

    private SoundCatalog(Map<String, Entry> entries) {
        this.entries = Collections.unmodifiableMap(entries);
        this.unmodifiableKeys = Collections.unmodifiableSet(entries.keySet());
    }

    /**
     * Loads and validates the bundled {@code /sound-durations.json} classpath resource.
     *
     * @throws IllegalStateException if the resource is missing, unreadable, malformed, or incomplete
     */
    public static SoundCatalog loadBundled() {
        try (InputStream in = SoundCatalog.class.getResourceAsStream(BUNDLED_RESOURCE_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + BUNDLED_RESOURCE_PATH);
            }
            return load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read bundled resource: " + BUNDLED_RESOURCE_PATH, e);
        }
    }

    /**
     * Loads and validates a {@link SoundCatalog} from an UTF-8 JSON {@link InputStream}.
     *
     * @throws IllegalStateException if reading fails or the JSON fails validation
     */
    public static SoundCatalog load(InputStream in) {
        if (in == null) {
            throw new IllegalStateException("InputStream for sound-durations.json must not be null");
        }
        try {
            byte[] bytes = in.readAllBytes();
            return loadFromJson(new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read sound-durations.json stream", e);
        }
    }

    /**
     * Parses and validates a {@link SoundCatalog} from raw JSON text.
     *
     * @throws IllegalStateException if the JSON is malformed, missing {@code events}, contains
     *                               invalid durations, or is missing any required event key
     */
    public static SoundCatalog loadFromJson(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalStateException("sound-durations.json content must not be null or blank");
        }
        final JsonElement rootElement;
        try {
            rootElement = JsonParser.parseString(json);
        } catch (JsonParseException | IllegalStateException e) {
            throw new IllegalStateException("Malformed sound-durations.json", e);
        }
        if (!rootElement.isJsonObject()) {
            throw new IllegalStateException("sound-durations.json root must be a JSON object");
        }
        JsonObject root = rootElement.getAsJsonObject();
        JsonElement eventsElement = root.get("events");
        if (eventsElement == null || !eventsElement.isJsonObject()) {
            throw new IllegalStateException("sound-durations.json must contain an 'events' object");
        }
        JsonObject events = eventsElement.getAsJsonObject();

        Map<String, Entry> parsed = new LinkedHashMap<>(events.size());
        for (Map.Entry<String, JsonElement> rawEntry : events.entrySet()) {
            String rawName = rawEntry.getKey();
            if (rawName == null || rawName.isBlank()) {
                throw new IllegalStateException("sound-durations.json contains a blank event key");
            }
            String name = normalizeKey(rawName);
            if (parsed.containsKey(name)) {
                throw new IllegalStateException("Duplicate normalized sound key: " + name);
            }
            JsonElement value = rawEntry.getValue();
            if (value == null || !value.isJsonObject()) {
                throw new IllegalStateException("Event '" + name + "' must be a JSON object");
            }
            JsonObject obj = value.getAsJsonObject();
            JsonElement durationEl = obj.get("durationMs");
            if (durationEl == null || !durationEl.isJsonPrimitive() || !durationEl.getAsJsonPrimitive().isNumber()) {
                throw new IllegalStateException("Event '" + name + "' is missing numeric 'durationMs'");
            }
            double rawDuration = durationEl.getAsDouble();
            if (!Double.isFinite(rawDuration) || rawDuration <= 0.0) {
                throw new IllegalStateException("Event '" + name + "' has invalid durationMs=" + rawDuration);
            }
            long durationMs = (long) Math.ceil(rawDuration);
            int durationTicks = msToTicks(durationMs);
            Key key;
            try {
                key = Key.key(NAMESPACE, name);
            } catch (RuntimeException e) {
                throw new IllegalStateException("Event '" + name + "' is not a valid Adventure key path", e);
            }
            parsed.put(name, new Entry(name, key, durationMs, durationTicks));
        }

        List<String> missing = new ArrayList<>();
        for (String required : REQUIRED_EVENT_KEYS) {
            if (!parsed.containsKey(required)) {
                missing.add(required);
            }
        }
        if (!missing.isEmpty()) {
            Collections.sort(missing);
            throw new IllegalStateException(
                    "sound-durations.json is missing " + missing.size() + " required event keys: " + missing);
        }
        if (parsed.size() != EXPECTED_EVENT_COUNT) {
            throw new IllegalStateException(
                    "Expected exactly " + EXPECTED_EVENT_COUNT + " event keys in sound-durations.json, found "
                            + parsed.size());
        }

        return new SoundCatalog(parsed);
    }

    /**
     * Converts a positive duration in milliseconds to server ticks using ceiling rounding
     * ({@code 1 tick = 50 ms}), clamped to at least {@code 1} tick.
     */
    public static int msToTicks(long durationMs) {
        if (durationMs <= 0L) {
            return 1;
        }
        return Math.max(1, (int) Math.ceil(durationMs / 50.0));
    }

    public int durationTicks(String key) {
        return requireEntry(key).durationTicks();
    }

    public long durationMs(String key) {
        return requireEntry(key).durationMs();
    }

    public Key key(String name) {
        return requireEntry(name).key();
    }

    public boolean hasKey(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        return entries.containsKey(normalizeKey(name));
    }

    public Set<String> keys() {
        return unmodifiableKeys;
    }

    public int size() {
        return entries.size();
    }

    private Entry requireEntry(String name) {
        Objects.requireNonNull(name, "sound key");
        String normalized = normalizeKey(name);
        Entry entry = entries.get(normalized);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown sound event key: " + name);
        }
        return entry;
    }

    private static String normalizeKey(String raw) {
        if (raw.startsWith(NAMESPACE_PREFIX)) {
            return raw.substring(NAMESPACE_PREFIX.length());
        }
        return raw;
    }
}
