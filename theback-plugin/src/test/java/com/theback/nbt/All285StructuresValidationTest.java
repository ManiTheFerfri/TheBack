package com.theback.nbt;

import com.theback.carrier.CarrierRegistry;
import com.theback.nbt.NbtReader.ByteArrayTag;
import com.theback.nbt.NbtReader.ByteTag;
import com.theback.nbt.NbtReader.CompoundTag;
import com.theback.nbt.NbtReader.DoubleTag;
import com.theback.nbt.NbtReader.EndTag;
import com.theback.nbt.NbtReader.FloatTag;
import com.theback.nbt.NbtReader.IntArrayTag;
import com.theback.nbt.NbtReader.IntTag;
import com.theback.nbt.NbtReader.ListTag;
import com.theback.nbt.NbtReader.LongArrayTag;
import com.theback.nbt.NbtReader.LongTag;
import com.theback.nbt.NbtReader.ShortTag;
import com.theback.nbt.NbtReader.StringTag;
import com.theback.nbt.StructureTemplate.EntryKind;
import com.theback.nbt.StructureTemplate.MarkerEntry;
import com.theback.nbt.StructureTemplate.MarkerType;
import com.theback.nbt.StructureTemplate.PaletteEntry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class All285StructuresValidationTest {
    private static final String STRUCTURES_PREFIX = "data/spb-revamped/structures";

    private static CarrierRegistry registry;
    private static StructureRepository repository;
    private static List<String> allStructurePaths;
    private static List<StructureTemplate> allTemplates;

    @BeforeAll
    static void loadAllStructuresFromClasspath() throws Exception {
        registry = CarrierRegistry.loadBundled();
        repository = new StructureRepository(registry);

        URL rootUrl = All285StructuresValidationTest.class.getClassLoader().getResource(STRUCTURES_PREFIX);
        assertNotNull(rootUrl, "Bundled classpath directory missing: " + STRUCTURES_PREFIX);

        URI uri = rootUrl.toURI();
        List<String> paths = new ArrayList<>();
        if ("jar".equals(uri.getScheme())) {
            try (FileSystem fs = FileSystems.newFileSystem(uri, Map.of())) {
                Path rootPath = fs.getPath("/" + STRUCTURES_PREFIX);
                collectNbtPaths(rootPath, paths);
            }
        } else {
            collectNbtPaths(Path.of(uri), paths);
        }
        Collections.sort(paths);
        allStructurePaths = List.copyOf(paths);

        List<StructureTemplate> loaded = new ArrayList<>(allStructurePaths.size());
        for (String rel : allStructurePaths) {
            Optional<StructureTemplate> tpl = repository.find(rel);
            assertTrue(tpl.isPresent(), "Classpath structure failed to load via StructureRepository: " + rel);
            loaded.add(tpl.get());
        }
        allTemplates = List.copyOf(loaded);
    }

    private static void collectNbtPaths(Path rootPath, List<String> out) throws IOException {
        try (Stream<Path> walk = Files.walk(rootPath)) {
            walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".nbt"))
                    .forEach(p -> out.add(rootPath.relativize(p).toString().replace('\\', '/')));
        }
    }

    @Test
    void loadsAll285BundledStructuresWithZeroErrorsAndValidRotations() {
        assertEquals(285, allStructurePaths.size(), "Expected exactly 285 bundled .nbt files");
        assertEquals(285, allTemplates.size());

        // Path normalization: with and without .nbt suffix return the same cached instance
        StructureTemplate withExt = repository.find("level0/megaroom1.nbt").orElseThrow();
        StructureTemplate withoutExt = repository.find("level0/megaroom1").orElseThrow();
        assertSame(withExt, withoutExt);

        for (StructureTemplate tpl : allTemplates) {
            assertTrue(tpl.sizeX() > 0 && tpl.sizeY() > 0 && tpl.sizeZ() > 0,
                    "Template has zero dimension: " + tpl.name());
            assertTrue(tpl.blockCount() > 0, "Template has zero blocks: " + tpl.name());

            for (PaletteEntry entry : tpl.palette()) {
                assertNotNull(entry.blockId());
                if (entry.isCarrier()) {
                    assertTrue(entry.resolvedId() > 0,
                            "Carrier entry missing positive stateId in " + tpl.name() + ": " + entry);
                } else if (entry.isSkipOnPlace()) {
                    assertEquals(StructureTemplate.SENTINEL_SKIP_ON_PLACE, entry.resolvedId());
                } else if (entry.isAir()) {
                    assertEquals(StructureTemplate.SENTINEL_VANILLA_AIR, entry.resolvedId());
                } else if (entry.isWorldgenMarker()) {
                    assertEquals(StructureTemplate.SENTINEL_WORLDGEN_MARKER, entry.resolvedId());
                } else {
                    assertEquals(StructureTemplate.SENTINEL_VANILLA_BLOCK, entry.resolvedId());
                    assertTrue(StructureTemplate.KNOWN_VANILLA_BLOCKS.contains(entry.blockId()),
                            "Unexpected vanilla block in " + tpl.name() + ": " + entry.blockId());
                }

                // Every palette entry must rotate cleanly under all 4 rotations
                for (BlockRotation rot : BlockRotation.values()) {
                    PaletteEntry rotated = tpl.rotateState(entry, rot);
                    assertNotNull(rotated);
                    assertEquals(entry.blockId(), rotated.blockId());
                    assertEquals(entry.kind(), rotated.kind());
                    if (entry.isCarrier()) {
                        assertTrue(rotated.resolvedId() > 0);
                    }
                }
            }
        }
    }

    @Test
    void auditsExact54WoodenCratesAcross14Structures() {
        Map<String, Integer> expectedCrates = new TreeMap<>(Map.ofEntries(
                Map.entry("level0/aroom_5", 4),
                Map.entry("level0/aroom_8", 3),
                Map.entry("level0/broom_3", 4),
                Map.entry("level0/eroom_1", 2),
                Map.entry("level0/eroom_3", 4),
                Map.entry("level0/eroom_8", 2),
                Map.entry("level1/croom_6", 3),
                Map.entry("level1/croom_12", 2),
                Map.entry("level1/croom_23", 2),
                Map.entry("level1/droom_9", 1),
                Map.entry("level1/eroom_3", 4),
                Map.entry("level1/eroom_13", 4),
                Map.entry("level1/eroom_20", 2),
                Map.entry("level1/storage", 17)
        ));

        Map<String, Integer> actualCrates = new TreeMap<>();
        int totalCrates = 0;
        for (StructureTemplate tpl : allTemplates) {
            List<MarkerEntry> crates = tpl.markersOfType(MarkerType.WOODEN_CRATE);
            if (!crates.isEmpty()) {
                actualCrates.put(tpl.name(), crates.size());
                totalCrates += crates.size();
                for (MarkerEntry crate : crates) {
                    assertNotNull(crate.blockEntityNbt(),
                            "wooden_crate missing block entity NBT in " + tpl.name());
                    assertEquals("spb-revamped:crate_loot_table", crate.lootTable(),
                            "Unexpected LootTable on wooden_crate in " + tpl.name());
                }
            }
        }

        assertEquals(54, totalCrates);
        assertEquals(14, actualCrates.size());
        assertEquals(expectedCrates, actualCrates);
    }

    @Test
    void auditsExact28DrawingMarkersAcross22Level0Structures() {
        Map<String, Integer> actualDrawings = new TreeMap<>();
        int totalDrawings = 0;
        for (StructureTemplate tpl : allTemplates) {
            List<MarkerEntry> drawings = tpl.markersOfType(MarkerType.DRAWING_MARKER);
            if (!drawings.isEmpty()) {
                assertTrue(tpl.name().startsWith("level0/"),
                        "drawing_marker found outside level0: " + tpl.name());
                actualDrawings.put(tpl.name(), drawings.size());
                totalDrawings += drawings.size();
                for (MarkerEntry m : drawings) {
                    assertTrue(m.props().containsKey("facing"),
                            "drawing_marker missing facing prop in " + tpl.name());
                    assertTrue(m.props().containsKey("type"),
                            "drawing_marker missing type prop in " + tpl.name());
                }
            }
        }

        assertEquals(28, totalDrawings);
        assertEquals(22, actualDrawings.size());
    }

    @Test
    void missingPoolroomsDarkTemplatesReturnEmptyAndCorruptOrTraversalFailClosed() throws Exception {
        assertTrue(repository.find("poolrooms/dark/megaroom_16x16_1").isEmpty());
        assertTrue(repository.find("poolrooms/dark/megaroom_16x16_1.nbt").isEmpty());
        assertTrue(repository.find("poolrooms/dark/megaroom_16x24_3").isEmpty());
        assertTrue(repository.find("poolrooms/dark/megaroom_16x24_3.nbt").isEmpty());
        assertTrue(repository.find("level0/does_not_exist").isEmpty());

        assertThrows(IllegalStateException.class, () -> repository.require("poolrooms/dark/megaroom_16x16_1"));
        assertThrows(IllegalArgumentException.class, () -> repository.find("../secret"));
        assertThrows(IllegalArgumentException.class, () -> repository.find("level0/../level1/megaroom1"));
        assertThrows(IllegalArgumentException.class, () -> repository.find(""));
        assertThrows(IllegalArgumentException.class, () -> repository.find(null));

        // Corrupt .nbt and unknown palette block must throw (never silently return empty)
        Path tmpDir = Files.createTempDirectory("theback-nbt-repo-test");
        try {
            Path structDir = tmpDir.resolve(STRUCTURES_PREFIX);
            Files.createDirectories(structDir);
            Files.write(structDir.resolve("corrupt.nbt"), new byte[]{0x1F, (byte) 0x8B, 0x00, 0x00});
            Files.write(structDir.resolve("unknown_block.nbt"), gzipBytes(buildStructureNbt(
                    new int[]{1, 1, 1},
                    List.of(Map.of("Name", "minecraft:totally_unknown_block_xyz")),
                    List.of(new int[]{0, 0, 0, 0})
            )));

            try (URLClassLoader loader = new URLClassLoader(new URL[]{tmpDir.toUri().toURL()}, null)) {
                StructureRepository isolated = new StructureRepository(registry, loader, "/" + STRUCTURES_PREFIX + "/");
                assertThrows(UncheckedIOException.class, () -> isolated.find("corrupt"));
                assertThrows(IllegalArgumentException.class, () -> isolated.find("unknown_block"));
            }
        } finally {
            try (Stream<Path> walk = Files.walk(tmpDir)) {
                walk.sorted(Collections.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }

    @Test
    void blockRotationMatchesVanillaMathAndBounds() {
        // Basic origin-pivoted vector math
        assertArrayEquals(new int[]{3, 5, 7}, StructureTemplate.rotatePos(3, 5, 7, BlockRotation.NONE));
        assertArrayEquals(new int[]{-7, 5, 3}, StructureTemplate.rotatePos(3, 5, 7, BlockRotation.CLOCKWISE_90));
        assertArrayEquals(new int[]{-3, 5, -7}, StructureTemplate.rotatePos(3, 5, 7, BlockRotation.CLOCKWISE_180));
        assertArrayEquals(new int[]{7, 5, -3}, StructureTemplate.rotatePos(3, 5, 7, BlockRotation.COUNTERCLOCKWISE_90));

        // 16x16 CW_90 anchored at (wx+15, 20, wz) spans [wx..wx+15] x [wz..wz+15]
        int wx = 128;
        int wz = -64;
        int anchorX16 = wx + 15;
        int anchorY16 = 20;
        int anchorZ16 = wz;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int[] r = BlockRotation.CLOCKWISE_90.rotatePos(lx, 0, lz);
                int tx = anchorX16 + r[0];
                int ty = anchorY16 + r[1];
                int tz = anchorZ16 + r[2];
                assertEquals(20, ty);
                minX = Math.min(minX, tx);
                maxX = Math.max(maxX, tx);
                minZ = Math.min(minZ, tz);
                maxZ = Math.max(maxZ, tz);
            }
        }
        assertEquals(wx, minX);
        assertEquals(wx + 15, maxX);
        assertEquals(wz, minZ);
        assertEquals(wz + 15, maxZ);

        // 16x24 CCW_90 anchored at (X, 18, Z+15) spans [X..X+23] x [Z..Z+15]
        int X = 320;
        int Z = 48;
        int anchorX24 = X;
        int anchorY24 = 18;
        int anchorZ24 = Z + 15;
        minX = Integer.MAX_VALUE;
        maxX = Integer.MIN_VALUE;
        minZ = Integer.MAX_VALUE;
        maxZ = Integer.MIN_VALUE;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 24; lz++) {
                int[] r = BlockRotation.COUNTERCLOCKWISE_90.rotatePos(lx, 0, lz);
                int tx = anchorX24 + r[0];
                int ty = anchorY24 + r[1];
                int tz = anchorZ24 + r[2];
                assertEquals(18, ty);
                minX = Math.min(minX, tx);
                maxX = Math.max(maxX, tx);
                minZ = Math.min(minZ, tz);
                maxZ = Math.max(maxZ, tz);
            }
        }
        assertEquals(X, minX);
        assertEquals(X + 23, maxX);
        assertEquals(Z, minZ);
        assertEquals(Z + 15, maxZ);

        // Facing rotation
        assertEquals("north", BlockRotation.NONE.rotateFacing("north"));
        assertEquals("east", BlockRotation.CLOCKWISE_90.rotateFacing("north"));
        assertEquals("south", BlockRotation.CLOCKWISE_90.rotateFacing("east"));
        assertEquals("west", BlockRotation.CLOCKWISE_90.rotateFacing("south"));
        assertEquals("north", BlockRotation.CLOCKWISE_90.rotateFacing("west"));
        assertEquals("south", BlockRotation.CLOCKWISE_180.rotateFacing("north"));
        assertEquals("west", BlockRotation.CLOCKWISE_180.rotateFacing("east"));
        assertEquals("west", BlockRotation.COUNTERCLOCKWISE_90.rotateFacing("north"));
        assertEquals("north", BlockRotation.COUNTERCLOCKWISE_90.rotateFacing("east"));
        assertEquals("up", BlockRotation.CLOCKWISE_90.rotateFacing("up"));
        assertEquals("down", BlockRotation.CLOCKWISE_180.rotateFacing("down"));
        assertThrows(IllegalArgumentException.class, () -> BlockRotation.CLOCKWISE_90.rotateFacing("diagonal"));

        // Axis rotation
        assertEquals("x", BlockRotation.NONE.rotateAxis("x"));
        assertEquals("z", BlockRotation.CLOCKWISE_90.rotateAxis("x"));
        assertEquals("x", BlockRotation.CLOCKWISE_90.rotateAxis("z"));
        assertEquals("y", BlockRotation.CLOCKWISE_90.rotateAxis("y"));
        assertEquals("x", BlockRotation.CLOCKWISE_180.rotateAxis("x"));
        assertEquals("z", BlockRotation.CLOCKWISE_180.rotateAxis("z"));
        assertEquals("z", BlockRotation.COUNTERCLOCKWISE_90.rotateAxis("x"));
        assertEquals("x", BlockRotation.COUNTERCLOCKWISE_90.rotateAxis("z"));
        assertThrows(IllegalArgumentException.class, () -> BlockRotation.CLOCKWISE_90.rotateAxis("w"));

        // Rotation 0..15 mod 16
        assertEquals(0, BlockRotation.NONE.rotateRotation(0));
        assertEquals(4, BlockRotation.CLOCKWISE_90.rotateRotation(0));
        assertEquals(1, BlockRotation.CLOCKWISE_90.rotateRotation(13));
        assertEquals(8, BlockRotation.CLOCKWISE_180.rotateRotation(0));
        assertEquals(12, BlockRotation.COUNTERCLOCKWISE_90.rotateRotation(0));
        assertEquals(3, BlockRotation.COUNTERCLOCKWISE_90.rotateRotation(7));
        assertThrows(IllegalArgumentException.class, () -> BlockRotation.CLOCKWISE_90.rotateRotation(-1));
        assertThrows(IllegalArgumentException.class, () -> BlockRotation.CLOCKWISE_90.rotateRotation(16));

        // Combined rotateProps
        Map<String, String> rotatedProps = BlockRotation.CLOCKWISE_90.rotateProps(
                Map.of("facing", "north", "axis", "x", "rotation", "14", "waterlogged", "false"));
        assertEquals("east", rotatedProps.get("facing"));
        assertEquals("z", rotatedProps.get("axis"));
        assertEquals("2", rotatedProps.get("rotation"));
        assertEquals("false", rotatedProps.get("waterlogged"));
    }

    @Test
    void nbtReaderSupportsAll12TagTypesAndRejectsMalformedStreams() throws Exception {
        byte[] uncompressed = buildAll12TagsNbt();
        byte[] gzipped = gzipBytes(uncompressed);

        CompoundTag fromRaw = NbtReader.read(uncompressed);
        CompoundTag fromGzip = NbtReader.read(gzipped);
        CompoundTag fromGzipExplicit = NbtReader.readGzip(new ByteArrayInputStream(gzipped));
        assertEquals(fromRaw, fromGzip);
        assertEquals(fromRaw, fromGzipExplicit);

        assertEquals(EndTag.INSTANCE.typeId(), NbtReader.TAG_END);
        assertEquals((byte) -42, fromRaw.getByte("byte"));
        assertEquals((short) -12345, fromRaw.getShort("short"));
        assertEquals(123456789, fromRaw.getInt("int"));
        assertEquals(-9876543210123L, fromRaw.getLong("long"));
        assertEquals(3.25f, fromRaw.getFloat("float"));
        assertEquals(-2.718281828d, fromRaw.getDouble("double"), 1e-12);
        assertArrayEquals(new byte[]{1, -2, 127}, fromRaw.getByteArray("bytes"));
        assertEquals("hello backrooms", fromRaw.getString("string"));

        ListTag list = fromRaw.getList("list");
        assertNotNull(list);
        assertEquals(NbtReader.TAG_INT, list.elementType());
        assertEquals(2, list.size());
        assertEquals(10, list.getInt(0));
        assertEquals(20, list.getInt(1));

        ListTag emptyEndList = fromRaw.getList("emptyList");
        assertNotNull(emptyEndList);
        assertEquals(NbtReader.TAG_END, emptyEndList.elementType());
        assertTrue(emptyEndList.isEmpty());

        CompoundTag nested = fromRaw.getCompound("compound");
        assertNotNull(nested);
        assertEquals("ok", nested.getString("inner"));

        assertArrayEquals(new int[]{7, -8, 9}, fromRaw.getIntArray("ints"));
        assertArrayEquals(new long[]{100L, -200L}, fromRaw.getLongArray("longs"));

        // Verify defensive copies on array tags
        byte[] bCopy = fromRaw.getByteArray("bytes");
        bCopy[0] = 99;
        assertEquals(1, fromRaw.getByteArray("bytes")[0]);
        int[] iCopy = fromRaw.getIntArray("ints");
        iCopy[0] = 99;
        assertEquals(7, fromRaw.getIntArray("ints")[0]);
        long[] lCopy = fromRaw.getLongArray("longs");
        lCopy[0] = 99;
        assertEquals(100L, fromRaw.getLongArray("longs")[0]);

        // Tag type IDs sanity check across all 12 concrete tags
        assertEquals(NbtReader.TAG_BYTE, new ByteTag((byte) 0).typeId());
        assertEquals(NbtReader.TAG_SHORT, new ShortTag((short) 0).typeId());
        assertEquals(NbtReader.TAG_INT, new IntTag(0).typeId());
        assertEquals(NbtReader.TAG_LONG, new LongTag(0L).typeId());
        assertEquals(NbtReader.TAG_FLOAT, new FloatTag(0f).typeId());
        assertEquals(NbtReader.TAG_DOUBLE, new DoubleTag(0d).typeId());
        assertEquals(NbtReader.TAG_BYTE_ARRAY, new ByteArrayTag(new byte[0]).typeId());
        assertEquals(NbtReader.TAG_STRING, new StringTag("").typeId());
        assertEquals(NbtReader.TAG_LIST, list.typeId());
        assertEquals(NbtReader.TAG_COMPOUND, nested.typeId());
        assertEquals(NbtReader.TAG_INT_ARRAY, new IntArrayTag(new int[0]).typeId());
        assertEquals(NbtReader.TAG_LONG_ARRAY, new LongArrayTag(new long[0]).typeId());

        // Malformed inputs fail closed
        assertThrows(IOException.class, () -> NbtReader.read(new byte[0]));
        assertThrows(IOException.class, () -> NbtReader.read(new byte[]{10}));
        assertThrows(IOException.class, () -> NbtReader.read(new byte[]{3, 0, 0, 0, 0, 0, 0})); // root not compound
        assertThrows(IOException.class, () -> NbtReader.read(negativeLengthTag(NbtReader.TAG_BYTE_ARRAY)));
        assertThrows(IOException.class, () -> NbtReader.read(negativeLengthTag(NbtReader.TAG_INT_ARRAY)));
        assertThrows(IOException.class, () -> NbtReader.read(negativeLengthTag(NbtReader.TAG_LONG_ARRAY)));
        assertThrows(IOException.class, () -> NbtReader.read(negativeListLengthTag()));
        assertThrows(IOException.class, () -> NbtReader.read(hugeLengthTag(NbtReader.TAG_BYTE_ARRAY, Integer.MAX_VALUE)));
        assertThrows(IOException.class, () -> NbtReader.read(unknownTagInsideCompound()));
        assertThrows(IOException.class, () -> NbtReader.read(nonEmptyEndListTag()));

        // Trailing garbage after root compound fails closed
        ByteArrayOutputStream withTrailing = new ByteArrayOutputStream();
        withTrailing.write(uncompressed);
        withTrailing.write(0x42);
        assertThrows(IOException.class, () -> NbtReader.read(withTrailing.toByteArray()));
    }

    @Test
    void structureTemplateDistinguishesStructureVoidFromAir() throws Exception {
        byte[] nbtBytes = buildStructureNbt(
                new int[]{2, 1, 1},
                List.of(
                        Map.of("Name", "minecraft:structure_void"),
                        Map.of("Name", "minecraft:air")
                ),
                List.of(
                        new int[]{0, 0, 0, 0},
                        new int[]{1, 0, 0, 1}
                )
        );
        CompoundTag root = NbtReader.read(nbtBytes);
        StructureTemplate tpl = StructureTemplate.fromNbt("test/void_vs_air", root, registry);

        assertEquals(2, tpl.blockCount());
        PaletteEntry voidEntry = tpl.blockPaletteEntry(0);
        PaletteEntry airEntry = tpl.blockPaletteEntry(1);

        assertEquals(EntryKind.SKIP_ON_PLACE, voidEntry.kind());
        assertEquals(StructureTemplate.SENTINEL_SKIP_ON_PLACE, voidEntry.resolvedId());
        assertTrue(voidEntry.isSkipOnPlace());
        assertFalse(voidEntry.isAir());

        assertEquals(EntryKind.VANILLA_AIR, airEntry.kind());
        assertEquals(StructureTemplate.SENTINEL_VANILLA_AIR, airEntry.resolvedId());
        assertTrue(airEntry.isAir());
        assertFalse(airEntry.isSkipOnPlace());

        assertNotEquals(voidEntry.resolvedId(), airEntry.resolvedId());
    }

    // --- Test NBT encoding helpers ---

    private static byte[] buildAll12TagsNbt() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeUTF("");

            dos.writeByte(NbtReader.TAG_BYTE);
            dos.writeUTF("byte");
            dos.writeByte(-42);

            dos.writeByte(NbtReader.TAG_SHORT);
            dos.writeUTF("short");
            dos.writeShort(-12345);

            dos.writeByte(NbtReader.TAG_INT);
            dos.writeUTF("int");
            dos.writeInt(123456789);

            dos.writeByte(NbtReader.TAG_LONG);
            dos.writeUTF("long");
            dos.writeLong(-9876543210123L);

            dos.writeByte(NbtReader.TAG_FLOAT);
            dos.writeUTF("float");
            dos.writeFloat(3.25f);

            dos.writeByte(NbtReader.TAG_DOUBLE);
            dos.writeUTF("double");
            dos.writeDouble(-2.718281828d);

            dos.writeByte(NbtReader.TAG_BYTE_ARRAY);
            dos.writeUTF("bytes");
            dos.writeInt(3);
            dos.write(new byte[]{1, -2, 127});

            dos.writeByte(NbtReader.TAG_STRING);
            dos.writeUTF("string");
            dos.writeUTF("hello backrooms");

            dos.writeByte(NbtReader.TAG_LIST);
            dos.writeUTF("list");
            dos.writeByte(NbtReader.TAG_INT);
            dos.writeInt(2);
            dos.writeInt(10);
            dos.writeInt(20);

            dos.writeByte(NbtReader.TAG_LIST);
            dos.writeUTF("emptyList");
            dos.writeByte(NbtReader.TAG_END);
            dos.writeInt(0);

            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeUTF("compound");
            dos.writeByte(NbtReader.TAG_STRING);
            dos.writeUTF("inner");
            dos.writeUTF("ok");
            dos.writeByte(NbtReader.TAG_END);

            dos.writeByte(NbtReader.TAG_INT_ARRAY);
            dos.writeUTF("ints");
            dos.writeInt(3);
            dos.writeInt(7);
            dos.writeInt(-8);
            dos.writeInt(9);

            dos.writeByte(NbtReader.TAG_LONG_ARRAY);
            dos.writeUTF("longs");
            dos.writeInt(2);
            dos.writeLong(100L);
            dos.writeLong(-200L);

            dos.writeByte(NbtReader.TAG_END);
        }
        return baos.toByteArray();
    }

    private static byte[] buildStructureNbt(
            int[] size,
            List<Map<String, String>> palette,
            List<int[]> blocks
    ) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeUTF("");

            dos.writeByte(NbtReader.TAG_LIST);
            dos.writeUTF("size");
            dos.writeByte(NbtReader.TAG_INT);
            dos.writeInt(3);
            dos.writeInt(size[0]);
            dos.writeInt(size[1]);
            dos.writeInt(size[2]);

            dos.writeByte(NbtReader.TAG_LIST);
            dos.writeUTF("palette");
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeInt(palette.size());
            for (Map<String, String> entry : palette) {
                dos.writeByte(NbtReader.TAG_STRING);
                dos.writeUTF("Name");
                dos.writeUTF(entry.get("Name"));
                dos.writeByte(NbtReader.TAG_END);
            }

            dos.writeByte(NbtReader.TAG_LIST);
            dos.writeUTF("blocks");
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeInt(blocks.size());
            for (int[] b : blocks) {
                dos.writeByte(NbtReader.TAG_LIST);
                dos.writeUTF("pos");
                dos.writeByte(NbtReader.TAG_INT);
                dos.writeInt(3);
                dos.writeInt(b[0]);
                dos.writeInt(b[1]);
                dos.writeInt(b[2]);
                dos.writeByte(NbtReader.TAG_INT);
                dos.writeUTF("state");
                dos.writeInt(b[3]);
                dos.writeByte(NbtReader.TAG_END);
            }

            dos.writeByte(NbtReader.TAG_END);
        }
        return baos.toByteArray();
    }

    private static byte[] negativeLengthTag(byte tagType) throws IOException {
        return hugeLengthTag(tagType, -1);
    }

    private static byte[] hugeLengthTag(byte tagType, int length) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeUTF("");
            dos.writeByte(tagType);
            dos.writeUTF("bad");
            dos.writeInt(length);
            dos.writeByte(NbtReader.TAG_END);
        }
        return baos.toByteArray();
    }

    private static byte[] negativeListLengthTag() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeUTF("");
            dos.writeByte(NbtReader.TAG_LIST);
            dos.writeUTF("bad");
            dos.writeByte(NbtReader.TAG_INT);
            dos.writeInt(-5);
            dos.writeByte(NbtReader.TAG_END);
        }
        return baos.toByteArray();
    }

    private static byte[] nonEmptyEndListTag() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeUTF("");
            dos.writeByte(NbtReader.TAG_LIST);
            dos.writeUTF("bad");
            dos.writeByte(NbtReader.TAG_END);
            dos.writeInt(1);
            dos.writeByte(NbtReader.TAG_END);
        }
        return baos.toByteArray();
    }

    private static byte[] unknownTagInsideCompound() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeByte(NbtReader.TAG_COMPOUND);
            dos.writeUTF("");
            dos.writeByte(99);
            dos.writeUTF("bad");
            dos.writeByte(NbtReader.TAG_END);
        }
        return baos.toByteArray();
    }

    private static byte[] gzipBytes(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            gzip.write(raw);
        }
        return baos.toByteArray();
    }
}
