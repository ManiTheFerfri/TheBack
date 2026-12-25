package com.theback.nbt;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Pure-Java NBT reader supporting all 12 standard tags ({@code TAG_End} through {@code TAG_Long_Array})
 * with zero NMS dependency.
 *
 * <p>Handles both gzip-compressed and uncompressed streams via magic-byte detection in {@link #read(InputStream)}.
 * Fails closed on malformed streams, negative or excessive lengths, excessive nesting depth, unknown tag IDs,
 * and non-compound root tags.
 */
public final class NbtReader {
    public static final byte TAG_END = 0;
    public static final byte TAG_BYTE = 1;
    public static final byte TAG_SHORT = 2;
    public static final byte TAG_INT = 3;
    public static final byte TAG_LONG = 4;
    public static final byte TAG_FLOAT = 5;
    public static final byte TAG_DOUBLE = 6;
    public static final byte TAG_BYTE_ARRAY = 7;
    public static final byte TAG_STRING = 8;
    public static final byte TAG_LIST = 9;
    public static final byte TAG_COMPOUND = 10;
    public static final byte TAG_INT_ARRAY = 11;
    public static final byte TAG_LONG_ARRAY = 12;

    static final int MAX_DEPTH = 512;
    static final int MAX_BYTE_ARRAY_LENGTH = 64 * 1024 * 1024;
    static final int MAX_INT_ARRAY_LENGTH = 16 * 1024 * 1024;
    static final int MAX_LONG_ARRAY_LENGTH = 8 * 1024 * 1024;
    static final int MAX_LIST_LENGTH = 16 * 1024 * 1024;

    private static final int GZIP_MAGIC_0 = 0x1F;
    private static final int GZIP_MAGIC_1 = 0x8B;

    private NbtReader() {}

    /**
     * Reads a gzip-compressed or uncompressed NBT stream by inspecting the first two magic bytes.
     */
    public static CompoundTag read(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        BufferedInputStream buffered = in instanceof BufferedInputStream bis ? bis : new BufferedInputStream(in);
        buffered.mark(2);
        int b0 = buffered.read();
        if (b0 < 0) {
            throw new EOFException("Unexpected EOF while reading NBT stream header");
        }
        int b1 = buffered.read();
        if (b1 < 0) {
            throw new EOFException("Unexpected EOF while reading NBT stream header");
        }
        buffered.reset();
        if (b0 == GZIP_MAGIC_0 && b1 == GZIP_MAGIC_1) {
            try (GZIPInputStream gzip = new GZIPInputStream(buffered)) {
                return readUncompressed(gzip);
            }
        }
        return readUncompressed(buffered);
    }

    /**
     * Reads a gzip-compressed NBT stream.
     */
    public static CompoundTag readGzip(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        try (GZIPInputStream gzip = new GZIPInputStream(in)) {
            return readUncompressed(gzip);
        }
    }

    /**
     * Reads an uncompressed NBT stream whose root tag must be {@code TAG_Compound}.
     */
    public static CompoundTag readUncompressed(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        return readNamedUncompressed(in).tag();
    }

    /**
     * Reads a gzip-compressed or uncompressed NBT stream and returns both the root name and compound tag.
     */
    public static NamedTag readNamed(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        BufferedInputStream buffered = in instanceof BufferedInputStream bis ? bis : new BufferedInputStream(in);
        buffered.mark(2);
        int b0 = buffered.read();
        if (b0 < 0) {
            throw new EOFException("Unexpected EOF while reading NBT stream header");
        }
        int b1 = buffered.read();
        if (b1 < 0) {
            throw new EOFException("Unexpected EOF while reading NBT stream header");
        }
        buffered.reset();
        if (b0 == GZIP_MAGIC_0 && b1 == GZIP_MAGIC_1) {
            try (GZIPInputStream gzip = new GZIPInputStream(buffered)) {
                return readNamedUncompressed(gzip);
            }
        }
        return readNamedUncompressed(buffered);
    }

    /**
     * Reads an uncompressed NBT stream and returns both the root name and compound tag.
     */
    public static NamedTag readNamedUncompressed(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        DataInputStream dis = new DataInputStream(in);
        int rootType = dis.readUnsignedByte();
        if (rootType != TAG_COMPOUND) {
            throw new IOException("Expected root TAG_Compound (10), got tag type " + rootType);
        }
        String rootName = dis.readUTF();
        CompoundTag compound = readCompoundPayload(dis, 0);
        if (in.read() != -1) {
            throw new IOException("Unexpected trailing bytes after root NBT compound");
        }
        return new NamedTag(rootName, compound);
    }

    /**
     * Reads an NBT file (gzip-compressed or uncompressed) from disk.
     */
    public static CompoundTag read(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (InputStream in = Files.newInputStream(path)) {
            return read(in);
        }
    }

    /**
     * Reads an NBT byte array (gzip-compressed or uncompressed).
     */
    public static CompoundTag read(byte[] bytes) throws IOException {
        Objects.requireNonNull(bytes, "bytes");
        return read(new ByteArrayInputStream(bytes));
    }

    private static Tag readPayload(DataInputStream dis, byte tagType, int depth) throws IOException {
        return switch (tagType) {
            case TAG_BYTE -> new ByteTag(dis.readByte());
            case TAG_SHORT -> new ShortTag(dis.readShort());
            case TAG_INT -> new IntTag(dis.readInt());
            case TAG_LONG -> new LongTag(dis.readLong());
            case TAG_FLOAT -> new FloatTag(dis.readFloat());
            case TAG_DOUBLE -> new DoubleTag(dis.readDouble());
            case TAG_BYTE_ARRAY -> readByteArrayPayload(dis);
            case TAG_STRING -> new StringTag(dis.readUTF());
            case TAG_LIST -> readListPayload(dis, depth);
            case TAG_COMPOUND -> readCompoundPayload(dis, depth);
            case TAG_INT_ARRAY -> readIntArrayPayload(dis);
            case TAG_LONG_ARRAY -> readLongArrayPayload(dis);
            default -> throw new IOException("Unknown NBT tag type: " + (tagType & 0xFF));
        };
    }

    private static ByteArrayTag readByteArrayPayload(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        if (len < 0) {
            throw new IOException("Negative TAG_Byte_Array length: " + len);
        }
        if (len > MAX_BYTE_ARRAY_LENGTH) {
            throw new IOException("TAG_Byte_Array length exceeds limit: " + len);
        }
        byte[] arr = new byte[len];
        dis.readFully(arr);
        return new ByteArrayTag(arr, false);
    }

    private static IntArrayTag readIntArrayPayload(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        if (len < 0) {
            throw new IOException("Negative TAG_Int_Array length: " + len);
        }
        if (len > MAX_INT_ARRAY_LENGTH) {
            throw new IOException("TAG_Int_Array length exceeds limit: " + len);
        }
        int[] arr = new int[len];
        for (int i = 0; i < len; i++) {
            arr[i] = dis.readInt();
        }
        return new IntArrayTag(arr, false);
    }

    private static LongArrayTag readLongArrayPayload(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        if (len < 0) {
            throw new IOException("Negative TAG_Long_Array length: " + len);
        }
        if (len > MAX_LONG_ARRAY_LENGTH) {
            throw new IOException("TAG_Long_Array length exceeds limit: " + len);
        }
        long[] arr = new long[len];
        for (int i = 0; i < len; i++) {
            arr[i] = dis.readLong();
        }
        return new LongArrayTag(arr, false);
    }

    private static ListTag readListPayload(DataInputStream dis, int depth) throws IOException {
        if (depth >= MAX_DEPTH) {
            throw new IOException("NBT nesting depth exceeds maximum: " + MAX_DEPTH);
        }
        int elemTypeUnsigned = dis.readUnsignedByte();
        if (elemTypeUnsigned > TAG_LONG_ARRAY) {
            throw new IOException("Unknown TAG_List element type: " + elemTypeUnsigned);
        }
        byte elemType = (byte) elemTypeUnsigned;
        int len = dis.readInt();
        if (len < 0) {
            throw new IOException("Negative TAG_List length: " + len);
        }
        if (len > MAX_LIST_LENGTH) {
            throw new IOException("TAG_List length exceeds limit: " + len);
        }
        if (len == 0) {
            return new ListTag(elemType, List.of());
        }
        if (elemType == TAG_END) {
            throw new IOException("Non-empty TAG_List cannot have TAG_End element type (length=" + len + ")");
        }
        List<Tag> elements = new ArrayList<>(Math.min(len, 1024));
        int nextDepth = depth + 1;
        for (int i = 0; i < len; i++) {
            elements.add(readPayload(dis, elemType, nextDepth));
        }
        return new ListTag(elemType, Collections.unmodifiableList(elements), false);
    }

    private static CompoundTag readCompoundPayload(DataInputStream dis, int depth) throws IOException {
        if (depth >= MAX_DEPTH) {
            throw new IOException("NBT nesting depth exceeds maximum: " + MAX_DEPTH);
        }
        Map<String, Tag> map = new LinkedHashMap<>();
        int nextDepth = depth + 1;
        while (true) {
            int typeUnsigned = dis.readUnsignedByte();
            if (typeUnsigned == TAG_END) {
                return new CompoundTag(Collections.unmodifiableMap(map), false);
            }
            if (typeUnsigned > TAG_LONG_ARRAY) {
                throw new IOException("Unknown NBT tag type inside compound: " + typeUnsigned);
            }
            String name = dis.readUTF();
            Tag value = readPayload(dis, (byte) typeUnsigned, nextDepth);
            map.put(name, value);
        }
    }

    public record NamedTag(String name, CompoundTag tag) {
        public NamedTag {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(tag, "tag");
        }
    }

    public sealed interface Tag permits
            EndTag, ByteTag, ShortTag, IntTag, LongTag, FloatTag, DoubleTag,
            ByteArrayTag, StringTag, ListTag, CompoundTag, IntArrayTag, LongArrayTag {
        byte typeId();
    }

    public enum EndTag implements Tag {
        INSTANCE;

        @Override
        public byte typeId() {
            return TAG_END;
        }
    }

    public record ByteTag(byte value) implements Tag {
        @Override
        public byte typeId() {
            return TAG_BYTE;
        }
    }

    public record ShortTag(short value) implements Tag {
        @Override
        public byte typeId() {
            return TAG_SHORT;
        }
    }

    public record IntTag(int value) implements Tag {
        @Override
        public byte typeId() {
            return TAG_INT;
        }
    }

    public record LongTag(long value) implements Tag {
        @Override
        public byte typeId() {
            return TAG_LONG;
        }
    }

    public record FloatTag(float value) implements Tag {
        @Override
        public byte typeId() {
            return TAG_FLOAT;
        }
    }

    public record DoubleTag(double value) implements Tag {
        @Override
        public byte typeId() {
            return TAG_DOUBLE;
        }
    }

    public static final class ByteArrayTag implements Tag {
        private final byte[] value;

        public ByteArrayTag(byte[] value) {
            this(Objects.requireNonNull(value, "value").clone(), false);
        }

        private ByteArrayTag(byte[] value, boolean unused) {
            this.value = value;
        }

        @Override
        public byte typeId() {
            return TAG_BYTE_ARRAY;
        }

        public byte[] value() {
            return value.clone();
        }

        public int length() {
            return value.length;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof ByteArrayTag other && java.util.Arrays.equals(this.value, other.value);
        }

        @Override
        public int hashCode() {
            return java.util.Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "ByteArrayTag[length=" + value.length + "]";
        }
    }

    public record StringTag(String value) implements Tag {
        public StringTag {
            Objects.requireNonNull(value, "value");
        }

        @Override
        public byte typeId() {
            return TAG_STRING;
        }
    }

    public static final class ListTag implements Tag {
        private final byte elementType;
        private final List<Tag> elements;

        public ListTag(byte elementType, List<Tag> elements) {
            Objects.requireNonNull(elements, "elements");
            if (elementType < TAG_END || elementType > TAG_LONG_ARRAY) {
                throw new IllegalArgumentException("Unknown TAG_List element type: " + elementType);
            }
            if (!elements.isEmpty() && elementType == TAG_END) {
                throw new IllegalArgumentException("Non-empty TAG_List cannot have TAG_End element type");
            }
            List<Tag> copy = List.copyOf(elements);
            for (Tag t : copy) {
                if (t.typeId() != elementType) {
                    throw new IllegalArgumentException(
                            "List element type mismatch: expected " + elementType + ", got " + t.typeId());
                }
            }
            this.elementType = elementType;
            this.elements = copy;
        }

        private ListTag(byte elementType, List<Tag> elements, boolean unused) {
            this.elementType = elementType;
            this.elements = elements;
        }

        @Override
        public byte typeId() {
            return TAG_LIST;
        }

        public byte elementType() {
            return elementType;
        }

        public List<Tag> elements() {
            return elements;
        }

        public int size() {
            return elements.size();
        }

        public boolean isEmpty() {
            return elements.isEmpty();
        }

        public Tag get(int index) {
            return elements.get(index);
        }

        public CompoundTag getCompound(int index) {
            return (CompoundTag) elements.get(index);
        }

        public int getInt(int index) {
            return ((IntTag) elements.get(index)).value();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof ListTag other
                    && this.elementType == other.elementType
                    && this.elements.equals(other.elements);
        }

        @Override
        public int hashCode() {
            return Objects.hash(elementType, elements);
        }

        @Override
        public String toString() {
            return "ListTag[elementType=" + elementType + ", size=" + elements.size() + "]";
        }
    }

    public static final class CompoundTag implements Tag {
        private final Map<String, Tag> entries;

        public CompoundTag(Map<String, Tag> entries) {
            Objects.requireNonNull(entries, "entries");
            Map<String, Tag> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Tag> e : entries.entrySet()) {
                Objects.requireNonNull(e.getKey(), "key");
                Objects.requireNonNull(e.getValue(), "value for key '" + e.getKey() + "'");
                copy.put(e.getKey(), e.getValue());
            }
            this.entries = Collections.unmodifiableMap(copy);
        }

        private CompoundTag(Map<String, Tag> entries, boolean unused) {
            this.entries = entries;
        }

        @Override
        public byte typeId() {
            return TAG_COMPOUND;
        }

        public Map<String, Tag> entries() {
            return entries;
        }

        public boolean contains(String key) {
            return entries.containsKey(key);
        }

        public Set<String> keySet() {
            return entries.keySet();
        }

        public int size() {
            return entries.size();
        }

        public boolean isEmpty() {
            return entries.isEmpty();
        }

        public Tag get(String key) {
            return entries.get(key);
        }

        public Byte getByte(String key) {
            return entries.get(key) instanceof ByteTag t ? t.value() : null;
        }

        public Short getShort(String key) {
            return entries.get(key) instanceof ShortTag t ? t.value() : null;
        }

        public Integer getInt(String key) {
            return entries.get(key) instanceof IntTag t ? t.value() : null;
        }

        public Long getLong(String key) {
            return entries.get(key) instanceof LongTag t ? t.value() : null;
        }

        public Float getFloat(String key) {
            return entries.get(key) instanceof FloatTag t ? t.value() : null;
        }

        public Double getDouble(String key) {
            return entries.get(key) instanceof DoubleTag t ? t.value() : null;
        }

        public String getString(String key) {
            return entries.get(key) instanceof StringTag t ? t.value() : null;
        }

        public String getString(String key, String defaultValue) {
            String v = getString(key);
            return v != null ? v : defaultValue;
        }

        public byte[] getByteArray(String key) {
            return entries.get(key) instanceof ByteArrayTag t ? t.value() : null;
        }

        public int[] getIntArray(String key) {
            return entries.get(key) instanceof IntArrayTag t ? t.value() : null;
        }

        public long[] getLongArray(String key) {
            return entries.get(key) instanceof LongArrayTag t ? t.value() : null;
        }

        public ListTag getList(String key) {
            return entries.get(key) instanceof ListTag t ? t : null;
        }

        public CompoundTag getCompound(String key) {
            return entries.get(key) instanceof CompoundTag t ? t : null;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof CompoundTag other && this.entries.equals(other.entries);
        }

        @Override
        public int hashCode() {
            return entries.hashCode();
        }

        @Override
        public String toString() {
            return "CompoundTag" + entries;
        }
    }

    public static final class IntArrayTag implements Tag {
        private final int[] value;

        public IntArrayTag(int[] value) {
            this(Objects.requireNonNull(value, "value").clone(), false);
        }

        private IntArrayTag(int[] value, boolean unused) {
            this.value = value;
        }

        @Override
        public byte typeId() {
            return TAG_INT_ARRAY;
        }

        public int[] value() {
            return value.clone();
        }

        public int length() {
            return value.length;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof IntArrayTag other && java.util.Arrays.equals(this.value, other.value);
        }

        @Override
        public int hashCode() {
            return java.util.Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "IntArrayTag[length=" + value.length + "]";
        }
    }

    public static final class LongArrayTag implements Tag {
        private final long[] value;

        public LongArrayTag(long[] value) {
            this(Objects.requireNonNull(value, "value").clone(), false);
        }

        private LongArrayTag(long[] value, boolean unused) {
            this.value = value;
        }

        @Override
        public byte typeId() {
            return TAG_LONG_ARRAY;
        }

        public long[] value() {
            return value.clone();
        }

        public int length() {
            return value.length;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof LongArrayTag other && java.util.Arrays.equals(this.value, other.value);
        }

        @Override
        public int hashCode() {
            return java.util.Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "LongArrayTag[length=" + value.length + "]";
        }
    }
}
