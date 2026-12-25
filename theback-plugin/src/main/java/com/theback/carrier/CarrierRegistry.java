package com.theback.carrier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.theback.carrier.CarrierDefinition.BlockDefinition;
import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierDefinition.ItemEntry;
import com.theback.carrier.CarrierDefinition.NbtRule;
import com.theback.carrier.CarrierDefinition.NoteBlockKey;
import com.theback.carrier.CarrierDefinition.PbrConfig;
import org.bukkit.Bukkit;
import org.bukkit.Instrument;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.NoteBlock;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * O(1) registry built from the bundled {@code /carrier-manifest.json}.
 * Safe to load in unit tests without a running Paper server.
 */
public final class CarrierRegistry {
    public static final String BUNDLED_MANIFEST_PATH = "/carrier-manifest.json";

    private static final Set<String> STAIR_IGNORED_MATCH_PROPS = Set.of("waterlogged", "shape");
    private static final Set<String> NEW_STAIRS_IGNORED_MATCH_PROPS = Set.of("waterlogged", "shape", "half");
    private static final Set<String> SLAB_IGNORED_MATCH_PROPS = Set.of("waterlogged");
    private static final String NEW_STAIRS_CARRIER = "minecraft:waxed_exposed_cut_copper_stairs";
    private static final String SLOPE_CARRIER = "minecraft:waxed_weathered_cut_copper_stairs";
    private static final String CONCRETE9_SLAB_CARRIER = "minecraft:waxed_oxidized_cut_copper_slab";

    private final Map<String, BlockDefinition> blocksById;
    private final Map<String, Map<String, Integer>> propKeyToStateIdByBlock;
    private final Map<String, Map<String, String>> nbtRuleVisualByBlock;
    private final CarrierState[] statesById;
    private final Map<String, CarrierState> blockDataKeyToState;
    private final Set<NoteBlockKey> allocatedNoteBlockPairs;
    private final Map<String, ItemEntry> itemsById;
    private final int runtimeStateCount;

    private CarrierRegistry(
            Map<String, BlockDefinition> blocksById,
            Map<String, Map<String, Integer>> propKeyToStateIdByBlock,
            Map<String, Map<String, String>> nbtRuleVisualByBlock,
            CarrierState[] statesById,
            Map<String, CarrierState> blockDataKeyToState,
            Set<NoteBlockKey> allocatedNoteBlockPairs,
            Map<String, ItemEntry> itemsById,
            int runtimeStateCount
    ) {
        this.blocksById = Collections.unmodifiableMap(blocksById);
        this.propKeyToStateIdByBlock = Collections.unmodifiableMap(propKeyToStateIdByBlock);
        this.nbtRuleVisualByBlock = Collections.unmodifiableMap(nbtRuleVisualByBlock);
        this.statesById = statesById;
        this.blockDataKeyToState = Collections.unmodifiableMap(blockDataKeyToState);
        this.allocatedNoteBlockPairs = Collections.unmodifiableSet(allocatedNoteBlockPairs);
        this.itemsById = Collections.unmodifiableMap(itemsById);
        this.runtimeStateCount = runtimeStateCount;
    }

    public static CarrierRegistry loadBundled() {
        try (InputStream in = CarrierRegistry.class.getResourceAsStream(BUNDLED_MANIFEST_PATH)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled resource: " + BUNDLED_MANIFEST_PATH);
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return load(reader);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + BUNDLED_MANIFEST_PATH, e);
        }
    }

    public static CarrierRegistry load(Reader reader) {
        Objects.requireNonNull(reader, "reader");
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();

        JsonObject blocksJson = root.getAsJsonObject("blocks");
        Map<String, BlockDefinition> blocksById = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> propKeyToStateIdByBlock = new HashMap<>();
        Map<String, Map<String, String>> nbtRuleVisualByBlock = new HashMap<>();
        Map<String, CarrierState> blockDataKeyToState = new HashMap<>();
        List<CarrierState> allStates = new ArrayList<>();
        int maxStateId = 0;

        for (Map.Entry<String, JsonElement> entry : blocksJson.entrySet()) {
            String blockId = entry.getKey();
            JsonObject b = entry.getValue().getAsJsonObject();

            String category = b.get("category").getAsString();
            String carrierType = b.get("carrierType").getAsString();
            String collider = b.get("collider").getAsString();
            Double narrowHalfWidth = getNullableDouble(b, "narrowHalfWidth");
            String soundGroup = b.get("soundGroup").getAsString();
            PbrConfig pbr = parsePbr(b.getAsJsonObject("pbr"));

            Set<String> blockAliases = new LinkedHashSet<>();
            if (b.has("aliases") && b.get("aliases").isJsonArray()) {
                for (JsonElement aliasEl : b.getAsJsonArray("aliases")) {
                    blockAliases.add(canonicalizePropString(aliasEl.getAsString()));
                }
            }

            List<NbtRule> nbtRules = new ArrayList<>();
            Map<String, String> nbtVisualMap = new HashMap<>();
            if (b.has("nbtRules") && b.get("nbtRules").isJsonArray()) {
                for (JsonElement ruleEl : b.getAsJsonArray("nbtRules")) {
                    JsonObject r = ruleEl.getAsJsonObject();
                    Map<String, String> match = parseStringMap(r.getAsJsonObject("match"));
                    String targetVisual = r.get("targetVisual").getAsString();
                    String model = r.get("model").getAsString();
                    nbtRules.add(new NbtRule(match, targetVisual, model));
                    nbtVisualMap.put(canonicalizePropMap(match), targetVisual);
                }
            }

            List<CarrierState> blockStates = new ArrayList<>();
            Map<String, Integer> propMap = new HashMap<>();
            JsonArray statesArr = b.getAsJsonArray("states");
            for (JsonElement stateEl : statesArr) {
                JsonObject s = stateEl.getAsJsonObject();
                int stateId = s.get("stateId").getAsInt();
                if (stateId <= 0) {
                    throw new IllegalStateException("Invalid stateId " + stateId + " for block " + blockId);
                }
                Map<String, String> when = parseStringMap(s.getAsJsonObject("when"));
                String carrierBlock = getNullableString(s, "carrierBlock");
                Map<String, String> carrierProps = s.has("carrierProps") && s.get("carrierProps").isJsonObject()
                        ? parseStringMap(s.getAsJsonObject("carrierProps"))
                        : Map.of();
                String model = s.get("model").getAsString();
                String itemModel = getNullableString(s, "itemModel");
                Integer legacyCmd = getNullableInt(s, "legacyCmd");
                int mcEntity = s.get("mcEntity").getAsInt();
                int yRot = s.get("yRot").getAsInt();
                int xRot = s.get("xRot").getAsInt();
                Integer lightLeaseLevel = getNullableInt(s, "lightLeaseLevel");

                CarrierState state = new CarrierState(
                        stateId,
                        blockId,
                        when,
                        category,
                        carrierType,
                        collider,
                        narrowHalfWidth,
                        soundGroup,
                        pbr,
                        carrierBlock,
                        carrierProps,
                        model,
                        itemModel,
                        legacyCmd,
                        mcEntity,
                        yRot,
                        xRot,
                        lightLeaseLevel
                );
                blockStates.add(state);
                allStates.add(state);
                if (stateId > maxStateId) {
                    maxStateId = stateId;
                }

                propMap.put(canonicalizePropMap(when), stateId);

                if (s.has("aliases") && s.get("aliases").isJsonArray()) {
                    for (JsonElement aliasEl : s.getAsJsonArray("aliases")) {
                        propMap.put(canonicalizePropString(aliasEl.getAsString()), stateId);
                    }
                }

                if (carrierBlock != null) {
                    String bdKey = buildBlockDataKey(carrierBlock, carrierProps);
                    CarrierState prev = blockDataKeyToState.put(bdKey, state);
                    if (prev != null) {
                        throw new IllegalStateException(
                                "Duplicate carrier BlockData key '" + bdKey + "' for " + prev.upstreamBlockId() + " and " + blockId);
                    }
                }
            }

            blocksById.put(blockId, new BlockDefinition(
                    blockId, category, carrierType, collider, narrowHalfWidth, soundGroup,
                    pbr, blockStates, blockAliases, nbtRules
            ));
            propKeyToStateIdByBlock.put(blockId, Collections.unmodifiableMap(propMap));
            if (!nbtVisualMap.isEmpty()) {
                nbtRuleVisualByBlock.put(blockId, Collections.unmodifiableMap(nbtVisualMap));
            }
        }

        CarrierState[] statesById = new CarrierState[maxStateId + 1];
        for (CarrierState state : allStates) {
            if (statesById[state.stateId()] != null) {
                throw new IllegalStateException("Duplicate stateId " + state.stateId());
            }
            statesById[state.stateId()] = state;
        }

        Set<NoteBlockKey> allocatedPairs = new LinkedHashSet<>();
        if (root.has("noteBlockAllocatedPairs") && root.get("noteBlockAllocatedPairs").isJsonArray()) {
            for (JsonElement pairEl : root.getAsJsonArray("noteBlockAllocatedPairs")) {
                JsonObject p = pairEl.getAsJsonObject();
                allocatedPairs.add(new NoteBlockKey(
                        p.get("instrument").getAsString(),
                        p.get("note").getAsInt()
                ));
            }
        }

        Map<String, ItemEntry> itemsById = new LinkedHashMap<>();
        if (root.has("items") && root.get("items").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("items").entrySet()) {
                String id = entry.getKey();
                JsonObject obj = entry.getValue().getAsJsonObject();
                itemsById.put(id, new ItemEntry(
                        id,
                        obj.get("baseMaterial").getAsString(),
                        obj.get("legacyCmd").getAsInt(),
                        obj.get("model").getAsString()
                ));
            }
        }

        return new CarrierRegistry(
                blocksById,
                propKeyToStateIdByBlock,
                nbtRuleVisualByBlock,
                statesById,
                blockDataKeyToState,
                allocatedPairs,
                itemsById,
                allStates.size()
        );
    }

    /**
     * Resolves an upstream block ID + property map to its runtime {@code stateId} in O(1).
     * Handles exact {@code when} matches, per-state aliases, per-block {@code thin_fluorescent_light}
     * {@code facing=up|down} aliases, and {@code nbtRules} for fluorescent light blocks.
     * Ignores {@code waterlogged} for visual state resolution.
     * Fails closed with {@link IllegalArgumentException} on unknown block IDs or property combos.
     */
    public int resolveStateId(String upstreamBlockId, Map<String, String> props) {
        if (upstreamBlockId == null) {
            throw new IllegalArgumentException("upstreamBlockId must not be null");
        }
        BlockDefinition def = blocksById.get(upstreamBlockId);
        if (def == null) {
            throw new IllegalArgumentException("Unknown upstream block ID: " + upstreamBlockId);
        }
        Map<String, Integer> propMap = propKeyToStateIdByBlock.get(upstreamBlockId);
        if (def.states().isEmpty() || propMap == null || propMap.isEmpty()) {
            throw new IllegalArgumentException(
                    "Block '" + upstreamBlockId + "' has no runtime states (carrierType=" + def.carrierType() + ")");
        }

        Map<String, String> cleaned = new TreeMap<>();
        if (props != null) {
            for (Map.Entry<String, String> e : props.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k == null || v == null || "waterlogged".equals(k)) {
                    continue;
                }
                cleaned.put(k, v);
            }
        }

        // Fast exact match (covers exact `when` and all per-state aliases like facing=up on pipes)
        Integer exact = propMap.get(formatSortedProps(cleaned));
        if (exact != null) {
            return exact;
        }

        // Upstream EmergencyLightBlock defaults red_light=false (keep face/facing required)
        if ("spb-revamped:emergency_light".equals(upstreamBlockId) && !cleaned.containsKey("red_light")) {
            Map<String, String> withDefault = new TreeMap<>(cleaned);
            withDefault.put("red_light", "false");
            Integer resolved = propMap.get(formatSortedProps(withDefault));
            if (resolved != null) {
                return resolved;
            }
        }

        // Handle nbtRules (fluorescent_light, tiny_fluorescent_light, thin_fluorescent_light)
        Map<String, String> nbtRules = nbtRuleVisualByBlock.get(upstreamBlockId);
        if (nbtRules != null) {
            String on = cleaned.getOrDefault("on", "true");
            String copy = cleaned.getOrDefault("copy", "false");
            String blackout = cleaned.getOrDefault("blackout", "false");
            String nbtKey = "blackout=" + blackout + ",copy=" + copy + ",on=" + on;
            String visual = nbtRules.get(nbtKey);
            if (visual == null) {
                throw new IllegalArgumentException(
                        "Invalid fluorescent NBT props for " + upstreamBlockId + ": " + props);
            }

            // Check per-block unreachable alias (e.g. thin_fluorescent_light facing=up|down)
            Map<String, String> canonical = new TreeMap<>(cleaned);
            canonical.remove("copy");
            canonical.put("on", "lit".equals(visual) ? "true" : "false");
            canonical.put("blackout", "false");

            String aliasCheckKey = formatSortedProps(withFullNbt(cleaned, on, copy, blackout));
            if (def.blockAliases().contains(aliasCheckKey)) {
                String facing = canonical.get("facing");
                if ("up".equals(facing) || "down".equals(facing)) {
                    canonical.put("facing", "north");
                }
            }

            Integer resolved = propMap.get(formatSortedProps(canonical));
            if (resolved != null) {
                return resolved;
            }
        }

        throw new IllegalArgumentException(
                "Unknown property combination for " + upstreamBlockId + ": " + props);
    }

    public CarrierState byStateId(int stateId) {
        if (stateId < 1 || stateId >= statesById.length || statesById[stateId] == null) {
            throw new IllegalArgumentException("Unknown carrier stateId: " + stateId);
        }
        return statesById[stateId];
    }

    public CarrierState byBlockData(BlockData data) {
        if (data == null) {
            return null;
        }
        if (data instanceof NoteBlock nb) {
            NoteBlockProps parsed = readNoteBlockProps(nb);
            if (parsed == null) {
                return null;
            }
            String key = "minecraft:note_block[instrument=" + parsed.instrument()
                    + ",note=" + parsed.note()
                    + ",powered=" + parsed.powered() + "]";
            return blockDataKeyToState.get(key);
        }
        String raw = data.getAsString();
        if (raw == null) {
            return null;
        }
        String normalized = normalizeBlockDataString(raw, Set.of());
        CarrierState direct = blockDataKeyToState.get(normalized);
        if (direct != null) {
            return direct;
        }
        int open = raw.indexOf('[');
        String blockId = open >= 0 ? raw.substring(0, open) : raw;
        if (NEW_STAIRS_CARRIER.equals(blockId)) {
            CarrierState stairMatch = blockDataKeyToState.get(normalizeBlockDataString(raw, STAIR_IGNORED_MATCH_PROPS));
            if (stairMatch != null) {
                return stairMatch;
            }
            return blockDataKeyToState.get(normalizeBlockDataString(raw, NEW_STAIRS_IGNORED_MATCH_PROPS));
        }
        if (SLOPE_CARRIER.equals(blockId)) {
            return blockDataKeyToState.get(normalizeBlockDataString(raw, STAIR_IGNORED_MATCH_PROPS));
        }
        if (CONCRETE9_SLAB_CARRIER.equals(blockId)) {
            return blockDataKeyToState.get(normalizeBlockDataString(raw, SLAB_IGNORED_MATCH_PROPS));
        }
        return null;
    }

    public boolean isManagedNoteBlock(BlockData data) {
        if (data == null) {
            return false;
        }
        if (data instanceof NoteBlock) {
            CarrierState state = byBlockData(data);
            return state != null && "minecraft:note_block".equals(state.carrierBlock());
        }
        if (data.getMaterial() != Material.NOTE_BLOCK) {
            return false;
        }
        CarrierState state = byBlockData(data);
        return state != null && "minecraft:note_block".equals(state.carrierBlock());
    }

    public BlockData createBlockData(CarrierState state, boolean waterlogged) {
        Objects.requireNonNull(state, "state");
        if (state.carrierBlock() == null) {
            throw new IllegalArgumentException(
                    "CarrierState " + state.stateId() + " (" + state.upstreamBlockId() + ") has no carrierBlock");
        }
        String blockDataStr = buildBlockDataKey(state.carrierBlock(), state.carrierProps());
        BlockData data = Bukkit.createBlockData(blockDataStr);
        if (waterlogged && data instanceof Waterlogged wl) {
            wl.setWaterlogged(true);
        }
        return data;
    }

    public Set<NoteBlockKey> allocatedNoteBlockPairs() {
        return allocatedNoteBlockPairs;
    }

    public Map<String, BlockDefinition> blocks() {
        return blocksById;
    }

    public BlockDefinition block(String upstreamBlockId) {
        return blocksById.get(upstreamBlockId);
    }

    public Map<String, ItemEntry> items() {
        return itemsById;
    }

    public ItemEntry item(String id) {
        return itemsById.get(id);
    }

    public int blockCount() {
        return blocksById.size();
    }

    public int runtimeStateCount() {
        return runtimeStateCount;
    }

    public record NoteBlockProps(String instrument, int note, boolean powered) {}

    /**
     * Reads {@code (instrument, note, powered)} from a {@link NoteBlock} via {@link BlockData#getAsString()},
     * avoiding {@code org.bukkit.Instrument} / {@code org.bukkit.Sound} static registry initialization in
     * server-less unit tests while remaining 100% exact on live Paper servers.
     */
    public static NoteBlockProps readNoteBlockProps(NoteBlock nb) {
        if (nb == null) {
            return null;
        }
        String raw = nb.getAsString();
        if (raw != null) {
            int open = raw.indexOf('[');
            int close = raw.indexOf(']', open + 1);
            if (open >= 0 && close > open) {
                String inst = null;
                Integer note = null;
                Boolean powered = null;
                for (String pair : raw.substring(open + 1, close).split(",")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String k = pair.substring(0, eq).trim();
                    String v = pair.substring(eq + 1).trim();
                    switch (k) {
                        case "instrument" -> inst = v.toLowerCase(Locale.ROOT);
                        case "note" -> note = Integer.parseInt(v);
                        case "powered" -> powered = Boolean.parseBoolean(v);
                        default -> {}
                    }
                }
                if (inst != null && note != null && powered != null) {
                    return new NoteBlockProps(inst, note, powered);
                }
            }
        }
        return new NoteBlockProps(instrumentKey(nb.getInstrument()), nb.getNote().getId(), nb.isPowered());
    }

    public static String instrumentKey(Instrument instrument) {
        if (instrument == null) {
            return "";
        }
        return switch (instrument) {
            case PIANO -> "harp";
            case BASS_DRUM -> "basedrum";
            case SNARE_DRUM -> "snare";
            case STICKS -> "hat";
            case BASS_GUITAR -> "bass";
            default -> instrument.name().toLowerCase(Locale.ROOT);
        };
    }

    private static Map<String, String> withFullNbt(
            Map<String, String> cleaned, String on, String copy, String blackout) {
        Map<String, String> full = new TreeMap<>(cleaned);
        full.put("on", on);
        full.put("copy", copy);
        full.put("blackout", blackout);
        return full;
    }

    private static String buildBlockDataKey(String blockId, Map<String, String> props) {
        if (props == null || props.isEmpty()) {
            return blockId;
        }
        Map<String, String> sorted = new TreeMap<>(props);
        return blockId + "[" + formatSortedProps(sorted) + "]";
    }

    private static String normalizeBlockDataString(String raw, Set<String> ignoredProps) {
        int open = raw.indexOf('[');
        if (open < 0) {
            return raw;
        }
        int close = raw.indexOf(']', open + 1);
        if (close < 0) {
            return raw;
        }
        String base = raw.substring(0, open);
        String body = raw.substring(open + 1, close);
        if (body.isEmpty()) {
            return base;
        }
        Map<String, String> sorted = new TreeMap<>();
        for (String pair : body.split(",")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = pair.substring(0, eq).trim();
            String v = pair.substring(eq + 1).trim();
            if (!ignoredProps.contains(k)) {
                sorted.put(k, v);
            }
        }
        return sorted.isEmpty() ? base : base + "[" + formatSortedProps(sorted) + "]";
    }

    private static String canonicalizePropString(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        Map<String, String> sorted = new TreeMap<>();
        for (String pair : raw.split(",")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            sorted.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
        }
        return formatSortedProps(sorted);
    }

    private static String canonicalizePropMap(Map<String, String> map) {
        if (map == null || map.isEmpty()) {
            return "";
        }
        return formatSortedProps(new TreeMap<>(map));
    }

    private static String formatSortedProps(Map<String, String> sorted) {
        if (sorted.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static PbrConfig parsePbr(JsonObject obj) {
        return new PbrConfig(
                obj.get("enabled").getAsBoolean(),
                obj.get("enableHeight").getAsBoolean(),
                obj.get("depthMult").getAsDouble(),
                obj.get("zoom").getAsDouble(),
                obj.get("resolution").getAsInt()
        );
    }

    private static Map<String, String> parseStringMap(JsonObject obj) {
        if (obj == null || obj.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new TreeMap<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            map.put(e.getKey(), e.getValue().getAsString());
        }
        return map;
    }

    private static String getNullableString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsString();
    }

    private static Integer getNullableInt(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsInt();
    }

    private static Double getNullableDouble(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsDouble();
    }
}
