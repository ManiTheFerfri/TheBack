package com.theback.nbt;

import com.theback.carrier.CarrierDefinition.BlockDefinition;
import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.NbtReader.CompoundTag;
import com.theback.nbt.NbtReader.ListTag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Immutable parsed Minecraft structure template ({@code .nbt}) with resolved carrier state IDs,
 * explicit vanilla / skip-on-place / marker sentinels, packed block arrays, and extracted markers.
 */
public final class StructureTemplate {
    /** Sentinel for {@code minecraft:structure_void}: leave existing world block untouched. */
    public static final int SENTINEL_SKIP_ON_PLACE = 0;
    /** Sentinel for {@code minecraft:air}: overwrite world block with air. */
    public static final int SENTINEL_VANILLA_AIR = -1;
    /** Sentinel for explicitly supported non-air {@code minecraft:*} blocks. */
    public static final int SENTINEL_VANILLA_BLOCK = -2;
    /** Sentinel for {@code spb-revamped:*} worldgen markers with no runtime carrier state. */
    public static final int SENTINEL_WORLDGEN_MARKER = -3;

    public static final String STRUCTURE_VOID_ID = "minecraft:structure_void";
    public static final String AIR_ID = "minecraft:air";
    public static final String LEVER_ID = "minecraft:lever";
    public static final String WOODEN_CRATE_ID = "spb-revamped:wooden_crate";
    public static final String DRAWING_MARKER_ID = "spb-revamped:drawing_marker";

    private static final Set<String> FLUORESCENT_LIGHT_IDS = Set.of(
            "spb-revamped:fluorescent_light",
            "spb-revamped:tiny_fluorescent_light",
            "spb-revamped:thin_fluorescent_light"
    );

    private static final Set<String> WOOL_MARKER_IDS = Set.of(
            "minecraft:blue_wool",
            "minecraft:cyan_wool",
            "minecraft:green_wool",
            "minecraft:lime_wool",
            "minecraft:orange_wool",
            "minecraft:pink_wool",
            "minecraft:purple_wool",
            "minecraft:red_wool",
            "minecraft:yellow_wool"
    );

    /**
     * Explicit table of all {@code minecraft:*} block IDs allowed in structure NBTs
     * (all 14 verified across the 285 upstream NBTs plus {@code structure_void} and common vanilla blocks).
     */
    public static final Set<String> KNOWN_VANILLA_BLOCKS = Set.of(
            // 14 verified minecraft:* blocks across all 285 upstream NBTs
            "minecraft:air",
            "minecraft:blue_concrete",
            "minecraft:blue_wool",
            "minecraft:cyan_wool",
            "minecraft:green_wool",
            "minecraft:lever",
            "minecraft:lime_wool",
            "minecraft:orange_wool",
            "minecraft:pink_wool",
            "minecraft:purple_wool",
            "minecraft:red_concrete",
            "minecraft:red_wool",
            "minecraft:water",
            "minecraft:yellow_wool",
            // Skip-on-place + common vanilla blocks
            "minecraft:structure_void",
            "minecraft:cave_air",
            "minecraft:void_air",
            "minecraft:barrier",
            "minecraft:light",
            "minecraft:stone",
            "minecraft:dirt",
            "minecraft:grass_block",
            "minecraft:cobblestone",
            "minecraft:oak_planks"
    );

    public enum EntryKind {
        CARRIER,
        SKIP_ON_PLACE,
        VANILLA_AIR,
        VANILLA_BLOCK,
        WORLDGEN_MARKER
    }

    public enum MarkerType {
        WOOL,
        WOODEN_CRATE,
        DRAWING_MARKER,
        FLUORESCENT_LIGHT,
        LEVER
    }

    public record PaletteEntry(
            String blockId,
            Map<String, String> props,
            EntryKind kind,
            int resolvedId
    ) {
        public PaletteEntry {
            Objects.requireNonNull(blockId, "blockId");
            props = props == null || props.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(new TreeMap<>(props));
            Objects.requireNonNull(kind, "kind");
        }

        public boolean isSkipOnPlace() {
            return kind == EntryKind.SKIP_ON_PLACE;
        }

        public boolean isAir() {
            return kind == EntryKind.VANILLA_AIR;
        }

        public boolean isCarrier() {
            return kind == EntryKind.CARRIER;
        }

        public boolean isVanillaBlock() {
            return kind == EntryKind.VANILLA_BLOCK;
        }

        public boolean isWorldgenMarker() {
            return kind == EntryKind.WORLDGEN_MARKER;
        }
    }

    public record MarkerEntry(
            MarkerType type,
            int x,
            int y,
            int z,
            String blockId,
            Map<String, String> props,
            CompoundTag blockEntityNbt
    ) {
        public MarkerEntry {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(blockId, "blockId");
            props = props == null || props.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(new TreeMap<>(props));
        }

        public String lootTable() {
            return blockEntityNbt != null ? blockEntityNbt.getString("LootTable", null) : null;
        }
    }

    private final String name;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final int dataVersion;
    private final List<PaletteEntry> palette;
    private final int[] blockX;
    private final int[] blockY;
    private final int[] blockZ;
    private final int[] blockPaletteIndices;
    private final List<MarkerEntry> markers;
    private final CarrierRegistry carrierRegistry;

    private StructureTemplate(
            String name,
            int sizeX,
            int sizeY,
            int sizeZ,
            int dataVersion,
            List<PaletteEntry> palette,
            int[] blockX,
            int[] blockY,
            int[] blockZ,
            int[] blockPaletteIndices,
            List<MarkerEntry> markers,
            CarrierRegistry carrierRegistry
    ) {
        this.name = name;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.dataVersion = dataVersion;
        this.palette = palette;
        this.blockX = blockX;
        this.blockY = blockY;
        this.blockZ = blockZ;
        this.blockPaletteIndices = blockPaletteIndices;
        this.markers = markers;
        this.carrierRegistry = carrierRegistry;
    }

    /**
     * Parses a structure NBT root compound into an immutable {@link StructureTemplate},
     * resolving every palette entry against {@code carrierRegistry} or {@link #KNOWN_VANILLA_BLOCKS}.
     */
    public static StructureTemplate fromNbt(String name, CompoundTag root, CarrierRegistry carrierRegistry) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(carrierRegistry, "carrierRegistry");

        if (root.contains("palettes")) {
            throw new IllegalArgumentException("Multi-palette structure NBT is not supported: " + name);
        }

        ListTag sizeTag = root.getList("size");
        if (sizeTag == null || sizeTag.size() != 3 || sizeTag.elementType() != NbtReader.TAG_INT) {
            throw new IllegalArgumentException("Structure NBT missing valid 3-int 'size' list: " + name);
        }
        int sizeX = sizeTag.getInt(0);
        int sizeY = sizeTag.getInt(1);
        int sizeZ = sizeTag.getInt(2);
        if (sizeX < 0 || sizeY < 0 || sizeZ < 0) {
            throw new IllegalArgumentException(
                    "Structure NBT has negative size (" + sizeX + "," + sizeY + "," + sizeZ + "): " + name);
        }

        Integer dataVersionObj = root.getInt("DataVersion");
        int dataVersion = dataVersionObj != null ? dataVersionObj : -1;

        ListTag paletteTag = root.getList("palette");
        if (paletteTag == null) {
            throw new IllegalArgumentException("Structure NBT missing 'palette' list: " + name);
        }
        if (!paletteTag.isEmpty() && paletteTag.elementType() != NbtReader.TAG_COMPOUND) {
            throw new IllegalArgumentException("Structure NBT 'palette' must contain compounds: " + name);
        }

        List<PaletteEntry> palette = new ArrayList<>(paletteTag.size());
        for (int i = 0; i < paletteTag.size(); i++) {
            CompoundTag pTag = paletteTag.getCompound(i);
            String blockId = pTag.getString("Name");
            if (blockId == null || blockId.isEmpty()) {
                throw new IllegalArgumentException("Palette entry " + i + " missing 'Name' in " + name);
            }
            Map<String, String> props = readProperties(pTag.getCompound("Properties"), name, i);
            palette.add(resolvePaletteEntry(blockId, props, carrierRegistry, name));
        }
        List<PaletteEntry> immutablePalette = List.copyOf(palette);

        ListTag blocksTag = root.getList("blocks");
        if (blocksTag == null) {
            throw new IllegalArgumentException("Structure NBT missing 'blocks' list: " + name);
        }
        if (!blocksTag.isEmpty() && blocksTag.elementType() != NbtReader.TAG_COMPOUND) {
            throw new IllegalArgumentException("Structure NBT 'blocks' must contain compounds: " + name);
        }

        int blockCount = blocksTag.size();
        int[] xs = new int[blockCount];
        int[] ys = new int[blockCount];
        int[] zs = new int[blockCount];
        int[] palIdx = new int[blockCount];
        List<MarkerEntry> markers = new ArrayList<>();

        for (int i = 0; i < blockCount; i++) {
            CompoundTag bTag = blocksTag.getCompound(i);
            ListTag posTag = bTag.getList("pos");
            if (posTag == null || posTag.size() != 3 || posTag.elementType() != NbtReader.TAG_INT) {
                throw new IllegalArgumentException("Block " + i + " missing valid 3-int 'pos' in " + name);
            }
            int lx = posTag.getInt(0);
            int ly = posTag.getInt(1);
            int lz = posTag.getInt(2);
            if (lx < 0 || lx >= sizeX || ly < 0 || ly >= sizeY || lz < 0 || lz >= sizeZ) {
                throw new IllegalArgumentException(
                        "Block " + i + " pos (" + lx + "," + ly + "," + lz + ") out of bounds ("
                                + sizeX + "," + sizeY + "," + sizeZ + ") in " + name);
            }
            Integer stateObj = bTag.getInt("state");
            if (stateObj == null || stateObj < 0 || stateObj >= immutablePalette.size()) {
                throw new IllegalArgumentException(
                        "Block " + i + " has invalid palette state index " + stateObj + " in " + name);
            }
            int state = stateObj;
            xs[i] = lx;
            ys[i] = ly;
            zs[i] = lz;
            palIdx[i] = state;

            PaletteEntry entry = immutablePalette.get(state);
            MarkerType markerType = classifyMarker(entry.blockId());
            if (markerType != null) {
                CompoundTag beNbt = bTag.getCompound("nbt");
                markers.add(new MarkerEntry(markerType, lx, ly, lz, entry.blockId(), entry.props(), beNbt));
            }
        }

        return new StructureTemplate(
                name,
                sizeX,
                sizeY,
                sizeZ,
                dataVersion,
                immutablePalette,
                xs,
                ys,
                zs,
                palIdx,
                List.copyOf(markers),
                carrierRegistry
        );
    }

    public static PaletteEntry resolvePaletteEntry(
            String blockId,
            Map<String, String> props,
            CarrierRegistry carrierRegistry,
            String structureName
    ) {
        if (STRUCTURE_VOID_ID.equals(blockId)) {
            return new PaletteEntry(blockId, props, EntryKind.SKIP_ON_PLACE, SENTINEL_SKIP_ON_PLACE);
        }
        if (AIR_ID.equals(blockId) || "minecraft:cave_air".equals(blockId) || "minecraft:void_air".equals(blockId)) {
            return new PaletteEntry(blockId, props, EntryKind.VANILLA_AIR, SENTINEL_VANILLA_AIR);
        }
        if (blockId.startsWith("minecraft:")) {
            if (!KNOWN_VANILLA_BLOCKS.contains(blockId)) {
                throw new IllegalArgumentException(
                        "Unknown vanilla palette block '" + blockId + "' in structure " + structureName);
            }
            return new PaletteEntry(blockId, props, EntryKind.VANILLA_BLOCK, SENTINEL_VANILLA_BLOCK);
        }
        if (blockId.startsWith("spb-revamped:")) {
            BlockDefinition def = carrierRegistry.block(blockId);
            if (def == null) {
                throw new IllegalArgumentException(
                        "Unknown spb-revamped palette block '" + blockId + "' in structure " + structureName);
            }
            if ("WORLDGEN_MARKER".equals(def.carrierType())) {
                return new PaletteEntry(blockId, props, EntryKind.WORLDGEN_MARKER, SENTINEL_WORLDGEN_MARKER);
            }
            Map<String, String> normalizedProps = props;
            if (FLUORESCENT_LIGHT_IDS.contains(blockId)
                    && (!props.containsKey("blackout") || !props.containsKey("copy") || !props.containsKey("on"))) {
                Map<String, String> withDefaults = new TreeMap<>(props);
                withDefaults.putIfAbsent("blackout", "false");
                withDefaults.putIfAbsent("copy", "false");
                withDefaults.putIfAbsent("on", "true");
                normalizedProps = Collections.unmodifiableMap(withDefaults);
            }
            int stateId = carrierRegistry.resolveStateId(blockId, normalizedProps);
            return new PaletteEntry(blockId, normalizedProps, EntryKind.CARRIER, stateId);
        }
        throw new IllegalArgumentException(
                "Unknown palette block namespace '" + blockId + "' in structure " + structureName);
    }

    private static MarkerType classifyMarker(String blockId) {
        if (WOODEN_CRATE_ID.equals(blockId)) {
            return MarkerType.WOODEN_CRATE;
        }
        if (DRAWING_MARKER_ID.equals(blockId)) {
            return MarkerType.DRAWING_MARKER;
        }
        if (FLUORESCENT_LIGHT_IDS.contains(blockId)) {
            return MarkerType.FLUORESCENT_LIGHT;
        }
        if (LEVER_ID.equals(blockId)) {
            return MarkerType.LEVER;
        }
        if (WOOL_MARKER_IDS.contains(blockId)) {
            return MarkerType.WOOL;
        }
        return null;
    }

    private static Map<String, String> readProperties(CompoundTag propsTag, String name, int paletteIndex) {
        if (propsTag == null || propsTag.isEmpty()) {
            return Map.of();
        }
        Map<String, String> map = new TreeMap<>();
        for (Map.Entry<String, NbtReader.Tag> e : propsTag.entries().entrySet()) {
            if (!(e.getValue() instanceof NbtReader.StringTag st)) {
                throw new IllegalArgumentException(
                        "Palette entry " + paletteIndex + " property '" + e.getKey()
                                + "' must be TAG_String in " + name);
            }
            map.put(e.getKey(), st.value());
        }
        return Collections.unmodifiableMap(map);
    }

    public static int[] rotatePos(int lx, int ly, int lz, BlockRotation rot) {
        Objects.requireNonNull(rot, "rot");
        return rot.rotatePos(lx, ly, lz);
    }

    public static Map<String, String> rotateProps(Map<String, String> props, BlockRotation rot) {
        Objects.requireNonNull(rot, "rot");
        return rot.rotateProps(props);
    }

    /**
     * Rotates a {@link PaletteEntry}'s block properties and re-resolves carrier state IDs when applicable.
     */
    public PaletteEntry rotateState(PaletteEntry entry, BlockRotation rot) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(rot, "rot");
        if (rot == BlockRotation.NONE || entry.props().isEmpty()) {
            return entry;
        }
        Map<String, String> rotatedProps = rot.rotateProps(entry.props());
        if (rotatedProps.equals(entry.props())) {
            return entry;
        }
        if (entry.isCarrier()) {
            int newStateId = carrierRegistry.resolveStateId(entry.blockId(), rotatedProps);
            return new PaletteEntry(entry.blockId(), rotatedProps, EntryKind.CARRIER, newStateId);
        }
        return new PaletteEntry(entry.blockId(), rotatedProps, entry.kind(), entry.resolvedId());
    }

    public PaletteEntry rotateState(int paletteIndex, BlockRotation rot) {
        return rotateState(palette.get(paletteIndex), rot);
    }

    public String name() {
        return name;
    }

    public int sizeX() {
        return sizeX;
    }

    public int sizeY() {
        return sizeY;
    }

    public int sizeZ() {
        return sizeZ;
    }

    public int dataVersion() {
        return dataVersion;
    }

    public List<PaletteEntry> palette() {
        return palette;
    }

    public int blockCount() {
        return blockPaletteIndices.length;
    }

    public int blockX(int index) {
        return blockX[index];
    }

    public int blockY(int index) {
        return blockY[index];
    }

    public int blockZ(int index) {
        return blockZ[index];
    }

    public int blockPaletteIndex(int index) {
        return blockPaletteIndices[index];
    }

    public PaletteEntry blockPaletteEntry(int index) {
        return palette.get(blockPaletteIndices[index]);
    }

    public List<MarkerEntry> markers() {
        return markers;
    }

    public List<MarkerEntry> markersOfType(MarkerType type) {
        Objects.requireNonNull(type, "type");
        List<MarkerEntry> result = new ArrayList<>();
        for (MarkerEntry m : markers) {
            if (m.type() == type) {
                result.add(m);
            }
        }
        return Collections.unmodifiableList(result);
    }
}
