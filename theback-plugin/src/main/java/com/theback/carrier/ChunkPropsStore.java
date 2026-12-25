package com.theback.carrier;

import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Compact binary persistence for chunk-scoped {@code ItemDisplay} props and narrow poles.
 * Stored under chunk PDC key {@code theback:props_v1}:
 * {@code [int count] + count * [byte relX, short y, byte relZ, int stateId]} (big-endian).
 * Must only be written on the main server thread.
 */
public final class ChunkPropsStore {
    public static final NamespacedKey PROPS_KEY = new NamespacedKey("theback", "props_v1");
    private static final int RECORD_BYTES = 8; // byte(1) + short(2) + byte(1) + int(4)

    private ChunkPropsStore() {}

    public record PropEntry(int relX, int y, int relZ, int stateId) {
        public PropEntry {
            if (relX < 0 || relX > 15) {
                throw new IllegalArgumentException("relX out of [0..15]: " + relX);
            }
            if (relZ < 0 || relZ > 15) {
                throw new IllegalArgumentException("relZ out of [0..15]: " + relZ);
            }
            if (y < Short.MIN_VALUE || y > Short.MAX_VALUE) {
                throw new IllegalArgumentException("y out of short range: " + y);
            }
            if (stateId <= 0) {
                throw new IllegalArgumentException("stateId must be > 0: " + stateId);
            }
        }
    }

    public static byte[] encode(List<PropEntry> entries) {
        Objects.requireNonNull(entries, "entries");
        int capacity = Math.addExact(4, Math.multiplyExact(entries.size(), RECORD_BYTES));
        ByteBuffer buf = ByteBuffer.allocate(capacity).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(entries.size());
        for (PropEntry entry : entries) {
            buf.put((byte) entry.relX());
            buf.putShort((short) entry.y());
            buf.put((byte) entry.relZ());
            buf.putInt(entry.stateId());
        }
        return buf.array();
    }

    public static List<PropEntry> decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return List.of();
        }
        if (bytes.length < 4) {
            throw new IllegalArgumentException("Corrupt props_v1 buffer: length " + bytes.length + " < 4");
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int count = buf.getInt();
        if (count < 0) {
            throw new IllegalArgumentException("Corrupt props_v1 buffer: negative count " + count);
        }
        long expected = 4L + (long) count * RECORD_BYTES;
        if (bytes.length != expected) {
            throw new IllegalArgumentException(
                    "Corrupt props_v1 buffer: expected " + expected + " bytes for count " + count + ", got " + bytes.length);
        }
        List<PropEntry> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int relX = buf.get() & 0xFF;
            int y = buf.getShort();
            int relZ = buf.get() & 0xFF;
            int stateId = buf.getInt();
            result.add(new PropEntry(relX, y, relZ, stateId));
        }
        return List.copyOf(result);
    }

    public static Optional<List<PropEntry>> read(Chunk chunk) {
        Objects.requireNonNull(chunk, "chunk");
        PersistentDataContainer pdc = chunk.getPersistentDataContainer();
        byte[] raw = pdc.get(PROPS_KEY, PersistentDataType.BYTE_ARRAY);
        if (raw == null) {
            return Optional.empty();
        }
        return Optional.of(decode(raw));
    }

    public static void write(Chunk chunk, List<PropEntry> entries) {
        Objects.requireNonNull(chunk, "chunk");
        Objects.requireNonNull(entries, "entries");
        PersistentDataContainer pdc = chunk.getPersistentDataContainer();
        pdc.set(PROPS_KEY, PersistentDataType.BYTE_ARRAY, encode(entries));
    }
}
