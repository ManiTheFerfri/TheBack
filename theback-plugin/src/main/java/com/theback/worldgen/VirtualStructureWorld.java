package com.theback.worldgen;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.BlockRotation;
import com.theback.nbt.StructureTemplate;
import com.theback.nbt.StructureTemplate.EntryKind;
import com.theback.nbt.StructureTemplate.MarkerEntry;
import com.theback.nbt.StructureTemplate.MarkerType;
import com.theback.nbt.StructureTemplate.PaletteEntry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Compact headless {@code short[]}-backed block buffer for a macro-cell region with a local
 * lossless blockstate palette (preserving carriers, vanilla blocks with exact rotated properties,
 * and worldgen markers such as {@code spb-revamped:drawing_marker}).
 *
 * <p>Per-level macro-cell Y bounds:
 * <ul>
 *   <li>Level 0: {@code y ∈ [0..63]} (80×64×80×2B = 800 KB)</li>
 *   <li>Level 1: {@code y ∈ [0..47]} (80×48×80×2B = 600 KB)</li>
 *   <li>Poolrooms: {@code y ∈ [0..119]} (80×120×80×2B = 1.5 MB)</li>
 * </ul>
 */
public final class VirtualStructureWorld {
    public static final int MACRO_CELL_BLOCKS = 80;

    public static final int LEVEL0_MIN_Y = 0;
    public static final int LEVEL0_MAX_Y = 63;
    public static final int LEVEL1_MIN_Y = 0;
    public static final int LEVEL1_MAX_Y = 47;
    public static final int POOLROOMS_MIN_Y = 0;
    public static final int POOLROOMS_MAX_Y = 119;

    private static final int MAX_PALETTE_SIZE = Short.MAX_VALUE; // 32,767 unique blockstates
    private static final short AIR_PALETTE_INDEX = 0;

    public static final BlockEntry AIR_ENTRY = new BlockEntry(
            StructureTemplate.AIR_ID,
            Map.of(),
            EntryKind.VANILLA_AIR,
            StructureTemplate.SENTINEL_VANILLA_AIR
    );

    /**
     * Lossless blockstate entry stored in the per-world local palette.
     */
    public record BlockEntry(
            String blockId,
            Map<String, String> props,
            EntryKind kind,
            int carrierStateId
    ) {
        public BlockEntry {
            Objects.requireNonNull(blockId, "blockId");
            props = props == null || props.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(new TreeMap<>(props));
            Objects.requireNonNull(kind, "kind");
        }

        public static BlockEntry fromPaletteEntry(PaletteEntry entry) {
            Objects.requireNonNull(entry, "entry");
            return new BlockEntry(entry.blockId(), entry.props(), entry.kind(), entry.resolvedId());
        }

        public boolean isAir() {
            return kind == EntryKind.VANILLA_AIR;
        }

        public boolean isSkipOnPlace() {
            return kind == EntryKind.SKIP_ON_PLACE;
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

        /**
         * Formats the exact canonical blockstate string (e.g. {@code minecraft:lever[face=wall,facing=east,powered=false]}).
         */
        public String toCanonicalString() {
            if (props.isEmpty()) {
                return blockId;
            }
            StringBuilder sb = new StringBuilder(blockId).append('[');
            boolean first = true;
            for (Map.Entry<String, String> e : props.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            return sb.append(']').toString();
        }
    }

    public record CrateRecord(int x, int y, int z, String lootTable, String facing) {}

    public record PropRecord(int x, int y, int z, int carrierStateId) {}

    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;
    private final int width;
    private final int height;
    private final int depth;

    private final short[] blocks;
    private final boolean paged;
    private final Map<Long, short[]> chunkPages;
    private final int pageStrideY;
    private final List<BlockEntry> palette = new ArrayList<>();
    private final Map<BlockEntry, Short> paletteIndex = new HashMap<>();

    private final Map<Long, CrateRecord> crates = new LinkedHashMap<>();
    private final Map<Long, PropRecord> props = new LinkedHashMap<>();

    public VirtualStructureWorld(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (maxX < minX || maxY < minY || maxZ < minZ) {
            throw new IllegalArgumentException(
                    "Invalid bounds (" + minX + "," + minY + "," + minZ + ")..("
                            + maxX + "," + maxY + "," + maxZ + ")");
        }
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.width = Math.addExact(Math.subtractExact(maxX, minX), 1);
        this.height = Math.addExact(Math.subtractExact(maxY, minY), 1);
        this.depth = Math.addExact(Math.subtractExact(maxZ, minZ), 1);

        int volume = Math.multiplyExact(Math.multiplyExact(width, height), depth);
        this.blocks = new short[volume];
        this.paged = false;
        this.chunkPages = null;
        this.pageStrideY = 0;

        // Slot 0 is always minecraft:air
        this.palette.add(AIR_ENTRY);
        this.paletteIndex.put(AIR_ENTRY, AIR_PALETTE_INDEX);
    }

    private VirtualStructureWorld(int minY, int maxY) {
        if (maxY < minY) {
            throw new IllegalArgumentException("Invalid Y bounds " + minY + ".." + maxY);
        }
        this.minX = Integer.MIN_VALUE;
        this.minY = minY;
        this.minZ = Integer.MIN_VALUE;
        this.maxX = Integer.MAX_VALUE;
        this.maxY = maxY;
        this.maxZ = Integer.MAX_VALUE;
        this.width = 0;
        this.height = Math.addExact(Math.subtractExact(maxY, minY), 1);
        this.depth = 0;

        this.blocks = null;
        this.paged = true;
        this.chunkPages = new HashMap<>();
        this.pageStrideY = Math.multiplyExact(this.height, 256);

        // Slot 0 is always minecraft:air
        this.palette.add(AIR_ENTRY);
        this.paletteIndex.put(AIR_ENTRY, AIR_PALETTE_INDEX);
    }

    /**
     * Creates a chunk-paged sparse world ({@code 16×H×16} {@code short[]} pages keyed by
     * {@code (cx, cz)}) with unbounded XZ and fixed {@code [minY..maxY]}. Intended for
     * {@code source-replay} verification without allocating huge contiguous arrays.
     */
    public static VirtualStructureWorld createPagedSparse(int minY, int maxY) {
        return new VirtualStructureWorld(minY, maxY);
    }

    /**
     * Returns the configured minimum Y bound for a macro-cell level ID.
     */
    public static int minYForLevel(String levelId) {
        Objects.requireNonNull(levelId, "levelId");
        return switch (levelId) {
            case "level0" -> LEVEL0_MIN_Y;
            case "level1" -> LEVEL1_MIN_Y;
            case "poolrooms" -> POOLROOMS_MIN_Y;
            default -> throw new IllegalArgumentException("Unknown macro-cell levelId: " + levelId);
        };
    }

    /**
     * Returns the configured maximum Y bound (inclusive) for a macro-cell level ID.
     */
    public static int maxYForLevel(String levelId) {
        Objects.requireNonNull(levelId, "levelId");
        return switch (levelId) {
            case "level0" -> LEVEL0_MAX_Y;
            case "level1" -> LEVEL1_MAX_Y;
            case "poolrooms" -> POOLROOMS_MAX_Y;
            default -> throw new IllegalArgumentException("Unknown macro-cell levelId: " + levelId);
        };
    }

    /**
     * Creates a buffer sized to the exact Y bounds of {@code levelId} for the given XZ footprint.
     */
    public static VirtualStructureWorld forLevel(String levelId, int minX, int minZ, int maxX, int maxZ) {
        return new VirtualStructureWorld(minX, minYForLevel(levelId), minZ, maxX, maxYForLevel(levelId), maxZ);
    }

    /**
     * Creates an 80×H×80 buffer for macro cell {@code (mx, mz)} using the level's exact Y bounds.
     */
    public static VirtualStructureWorld forMacroCell(String levelId, int mx, int mz) {
        int minX = mx * MACRO_CELL_BLOCKS;
        int minZ = mz * MACRO_CELL_BLOCKS;
        return forLevel(levelId, minX, minZ, minX + MACRO_CELL_BLOCKS - 1, minZ + MACRO_CELL_BLOCKS - 1);
    }

    public int minX() {
        return minX;
    }

    public int minY() {
        return minY;
    }

    public int minZ() {
        return minZ;
    }

    public int maxX() {
        return maxX;
    }

    public int maxY() {
        return maxY;
    }

    public int maxZ() {
        return maxZ;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public int depth() {
        return depth;
    }

    public int byteSize() {
        if (!paged) {
            return blocks.length * Short.BYTES;
        }
        return Math.multiplyExact(chunkPages.size(), pageStrideY * Short.BYTES);
    }

    public int paletteSize() {
        return palette.size();
    }

    public boolean isPaged() {
        return paged;
    }

    public int allocatedPageCount() {
        return paged ? chunkPages.size() : 1;
    }

    public boolean isInBounds(int x, int y, int z) {
        if (paged) {
            return y >= minY && y <= maxY;
        }
        return x >= minX && x <= maxX
                && y >= minY && y <= maxY
                && z >= minZ && z <= maxZ;
    }

    private int index(int x, int y, int z) {
        return ((y - minY) * depth + (z - minZ)) * width + (x - minX);
    }

    private int pageIndex(int x, int y, int z) {
        return (((y - minY) << 4) | (z & 15)) << 4 | (x & 15);
    }

    private static long packChunk(int cx, int cz) {
        return ((long) cx << 32) | ((long) cz & 0xFFFFFFFFL);
    }

    private short readSlot(int x, int y, int z) {
        if (!paged) {
            return blocks[index(x, y, z)];
        }
        short[] page = chunkPages.get(packChunk(x >> 4, z >> 4));
        return page == null ? AIR_PALETTE_INDEX : page[pageIndex(x, y, z)];
    }

    private void writeSlot(int x, int y, int z, short val) {
        if (!paged) {
            blocks[index(x, y, z)] = val;
            return;
        }
        long key = packChunk(x >> 4, z >> 4);
        short[] page = chunkPages.get(key);
        if (page == null) {
            if (val == AIR_PALETTE_INDEX) {
                return;
            }
            page = new short[pageStrideY];
            chunkPages.put(key, page);
        }
        page[pageIndex(x, y, z)] = val;
    }

    private static long packPos(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
    }

    private short internPalette(BlockEntry entry) {
        if (entry.isAir()) {
            return AIR_PALETTE_INDEX;
        }
        Short existing = paletteIndex.get(entry);
        if (existing != null) {
            return existing;
        }
        int nextIdx = palette.size();
        if (nextIdx >= MAX_PALETTE_SIZE) {
            throw new IllegalStateException(
                    "VirtualStructureWorld palette overflow (exceeds " + MAX_PALETTE_SIZE + " unique states)");
        }
        short id = (short) nextIdx;
        palette.add(entry);
        paletteIndex.put(entry, id);
        return id;
    }

    /**
     * Reads the block entry at {@code (x, y, z)}. Out-of-bounds reads return {@link #AIR_ENTRY}.
     */
    public BlockEntry getBlock(int x, int y, int z) {
        if (!isInBounds(x, y, z)) {
            return AIR_ENTRY;
        }
        return palette.get(readSlot(x, y, z) & 0xFFFF);
    }

    /**
     * Returns the canonical blockstate string at {@code (x, y, z)}. Out-of-bounds reads return {@code "minecraft:air"}.
     */
    public String getCanonicalState(int x, int y, int z) {
        return getBlock(x, y, z).toCanonicalString();
    }

    /**
     * Returns the carrier state ID ({@code 1..333}) or negative sentinel at {@code (x, y, z)}.
     * Out-of-bounds reads return {@link StructureTemplate#SENTINEL_VANILLA_AIR}.
     */
    public int getCarrierStateId(int x, int y, int z) {
        return getBlock(x, y, z).carrierStateId();
    }

    /**
     * Writes {@code entry} at {@code (x, y, z)}. Out-of-bounds writes are safely clipped.
     * {@link EntryKind#SKIP_ON_PLACE} entries are ignored. Overwriting a coordinate clears any stale
     * crate/prop record at that position.
     */
    public void setBlock(int x, int y, int z, BlockEntry entry) {
        Objects.requireNonNull(entry, "entry");
        if (entry.isSkipOnPlace() || !isInBounds(x, y, z)) {
            return;
        }
        writeSlot(x, y, z, internPalette(entry));
        long packed = packPos(x, y, z);
        crates.remove(packed);
        props.remove(packed);
    }

    public void setAir(int x, int y, int z) {
        setBlock(x, y, z, AIR_ENTRY);
    }

    public void setVanillaBlock(int x, int y, int z, String blockId, Map<String, String> blockProps) {
        setBlock(x, y, z, new BlockEntry(blockId, blockProps, EntryKind.VANILLA_BLOCK,
                StructureTemplate.SENTINEL_VANILLA_BLOCK));
    }

    public void setCarrier(int x, int y, int z, int carrierStateId, CarrierRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        if (!isInBounds(x, y, z)) {
            return;
        }
        CarrierState state = registry.byStateId(carrierStateId);
        BlockEntry entry = new BlockEntry(state.upstreamBlockId(), state.when(), EntryKind.CARRIER, carrierStateId);
        setBlock(x, y, z, entry);
        if (state.carrierType().startsWith("DISPLAY_")) {
            props.put(packPos(x, y, z), new PropRecord(x, y, z, carrierStateId));
        }
    }

    public void recordCrate(CrateRecord crate) {
        Objects.requireNonNull(crate, "crate");
        if (isInBounds(crate.x(), crate.y(), crate.z())) {
            crates.put(packPos(crate.x(), crate.y(), crate.z()), crate);
        }
    }

    public void recordProp(PropRecord prop) {
        Objects.requireNonNull(prop, "prop");
        if (isInBounds(prop.x(), prop.y(), prop.z())) {
            props.put(packPos(prop.x(), prop.y(), prop.z()), prop);
        }
    }

    /**
     * Places {@code tpl} at anchor {@code (posX, posY, posZ)} rotated around local origin {@code (0, 0, 0)}
     * by {@code rot}. {@code minecraft:structure_void} is skipped; {@code minecraft:air} overwrites;
     * out-of-bounds blocks are safely clipped. Records placed crates and {@code DISPLAY_*} carrier props.
     */
    public void placeTemplate(
            StructureTemplate tpl,
            int posX,
            int posY,
            int posZ,
            BlockRotation rot,
            CarrierRegistry registry
    ) {
        Objects.requireNonNull(tpl, "tpl");
        Objects.requireNonNull(rot, "rot");
        Objects.requireNonNull(registry, "registry");

        List<PaletteEntry> tplPalette = tpl.palette();
        int palLen = tplPalette.size();
        PaletteEntry[] rotatedPalette = new PaletteEntry[palLen];
        short[] remap = new short[palLen];
        boolean[] isDisplay = new boolean[palLen];
        boolean[] isCrate = new boolean[palLen];

        for (int p = 0; p < palLen; p++) {
            PaletteEntry raw = tplPalette.get(p);
            if (raw.isSkipOnPlace()) {
                remap[p] = -1;
                continue;
            }
            PaletteEntry rotated = tpl.rotateState(raw, rot);
            rotatedPalette[p] = rotated;
            BlockEntry entry = BlockEntry.fromPaletteEntry(rotated);
            remap[p] = internPalette(entry);
            if (rotated.isCarrier()) {
                CarrierState state = registry.byStateId(rotated.resolvedId());
                if (state.carrierType().startsWith("DISPLAY_")) {
                    isDisplay[p] = true;
                }
                if (StructureTemplate.WOODEN_CRATE_ID.equals(rotated.blockId())) {
                    isCrate[p] = true;
                }
            }
        }

        Map<Long, String> crateLootByLocalPos = null;
        List<MarkerEntry> crateMarkers = tpl.markersOfType(MarkerType.WOODEN_CRATE);
        if (!crateMarkers.isEmpty()) {
            crateLootByLocalPos = new HashMap<>(crateMarkers.size() * 2);
            for (MarkerEntry m : crateMarkers) {
                crateLootByLocalPos.put(packPos(m.x(), m.y(), m.z()), m.lootTable());
            }
        }

        int count = tpl.blockCount();
        for (int i = 0; i < count; i++) {
            int pIdx = tpl.blockPaletteIndex(i);
            short localId = remap[pIdx];
            if (localId < 0) {
                continue; // minecraft:structure_void
            }

            int lx = tpl.blockX(i);
            int ly = tpl.blockY(i);
            int lz = tpl.blockZ(i);

            int wx = posX + rot.rotateX(lx, ly, lz);
            int wy = posY + rot.rotateY(lx, ly, lz);
            int wz = posZ + rot.rotateZ(lx, ly, lz);
            if (!isInBounds(wx, wy, wz)) {
                continue;
            }

            writeSlot(wx, wy, wz, localId);
            long packedWorld = packPos(wx, wy, wz);
            crates.remove(packedWorld);
            props.remove(packedWorld);

            if (isDisplay[pIdx]) {
                props.put(packedWorld, new PropRecord(wx, wy, wz, rotatedPalette[pIdx].resolvedId()));
            }
            if (isCrate[pIdx]) {
                String loot = crateLootByLocalPos != null
                        ? crateLootByLocalPos.get(packPos(lx, ly, lz))
                        : null;
                String facing = rotatedPalette[pIdx].props().getOrDefault("facing", "north");
                crates.put(packedWorld, new CrateRecord(wx, wy, wz, loot, facing));
            }
        }
    }

    public List<CrateRecord> crates() {
        return List.copyOf(crates.values());
    }

    public List<PropRecord> props() {
        return List.copyOf(props.values());
    }

    /**
     * Returns all {@link PropRecord}s falling inside chunk {@code (cx, cz)}.
     */
    public List<PropRecord> slicePropsForChunk(int cx, int cz) {
        if (props.isEmpty()) {
            return List.of();
        }
        List<PropRecord> out = null;
        for (PropRecord p : props.values()) {
            if ((p.x() >> 4) == cx && (p.z() >> 4) == cz) {
                if (out == null) {
                    out = new ArrayList<>();
                }
                out.add(p);
            }
        }
        return out == null ? List.of() : Collections.unmodifiableList(out);
    }

    /**
     * Returns all {@link CrateRecord}s falling inside chunk {@code (cx, cz)}.
     */
    public List<CrateRecord> sliceCratesForChunk(int cx, int cz) {
        if (crates.isEmpty()) {
            return List.of();
        }
        List<CrateRecord> out = null;
        for (CrateRecord c : crates.values()) {
            if ((c.x() >> 4) == cx && (c.z() >> 4) == cz) {
                if (out == null) {
                    out = new ArrayList<>();
                }
                out.add(c);
            }
        }
        return out == null ? List.of() : Collections.unmodifiableList(out);
    }
}
