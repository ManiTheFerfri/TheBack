package com.theback.session;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

/**
 * Durable per-player Backrooms session persisted to {@code sessions/<uuid>.bin}.
 */
public record PlayerSession(
        UUID playerId,
        UUID sessionId,
        SessionState state,
        InventorySnapshot snapshot,
        EscapeTarget escapeTarget
) {
    private static final int SESSION_MAGIC = 0x54425053; // "TBPS"
    private static final int SESSION_VERSION = 1;
    private static final int MAX_SNAPSHOT_BYTES = 64 * 1024 * 1024;

    public PlayerSession {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(snapshot, "snapshot");
    }

    public record EscapeTarget(
            String worldKey,
            double x,
            double y,
            double z,
            float yaw,
            float pitch
    ) {
        public EscapeTarget {
            Objects.requireNonNull(worldKey, "worldKey");
        }
    }

    public PlayerSession withState(SessionState newState) {
        return new PlayerSession(playerId, sessionId, newState, snapshot, escapeTarget);
    }

    public PlayerSession withStateAndTarget(SessionState newState, EscapeTarget newTarget) {
        return new PlayerSession(playerId, sessionId, newState, snapshot, newTarget);
    }

    public byte[] encode() throws IOException {
        byte[] snapshotBytes = snapshot.encode();
        ByteArrayOutputStream baos = new ByteArrayOutputStream(snapshotBytes.length + 128);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeInt(SESSION_MAGIC);
            dos.writeInt(SESSION_VERSION);

            dos.writeLong(playerId.getMostSignificantBits());
            dos.writeLong(playerId.getLeastSignificantBits());
            dos.writeLong(sessionId.getMostSignificantBits());
            dos.writeLong(sessionId.getLeastSignificantBits());
            dos.writeUTF(state.name());

            dos.writeInt(snapshotBytes.length);
            dos.write(snapshotBytes);

            if (escapeTarget == null) {
                dos.writeBoolean(false);
            } else {
                dos.writeBoolean(true);
                dos.writeUTF(escapeTarget.worldKey());
                dos.writeDouble(escapeTarget.x());
                dos.writeDouble(escapeTarget.y());
                dos.writeDouble(escapeTarget.z());
                dos.writeFloat(escapeTarget.yaw());
                dos.writeFloat(escapeTarget.pitch());
            }
        }
        return baos.toByteArray();
    }

    public static PlayerSession decode(byte[] encoded) throws IOException {
        Objects.requireNonNull(encoded, "encoded");
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(encoded))) {
            int magic = dis.readInt();
            if (magic != SESSION_MAGIC) {
                throw new IOException("Invalid PlayerSession magic: 0x" + Integer.toHexString(magic));
            }
            int version = dis.readInt();
            if (version != SESSION_VERSION) {
                throw new IOException("Unsupported PlayerSession version: " + version);
            }

            UUID playerId = new UUID(dis.readLong(), dis.readLong());
            UUID sessionId = new UUID(dis.readLong(), dis.readLong());
            String stateName = dis.readUTF();
            SessionState state;
            try {
                state = SessionState.valueOf(stateName);
            } catch (IllegalArgumentException ex) {
                throw new IOException("Unknown SessionState: " + stateName, ex);
            }

            int snapshotLen = dis.readInt();
            if (snapshotLen < 0 || snapshotLen > MAX_SNAPSHOT_BYTES) {
                throw new IOException("Invalid snapshot byte length: " + snapshotLen);
            }
            byte[] snapshotBytes = new byte[snapshotLen];
            dis.readFully(snapshotBytes);
            InventorySnapshot snapshot = InventorySnapshot.decode(snapshotBytes);

            EscapeTarget escapeTarget = null;
            if (dis.readBoolean()) {
                String worldKey = dis.readUTF();
                double x = dis.readDouble();
                double y = dis.readDouble();
                double z = dis.readDouble();
                float yaw = dis.readFloat();
                float pitch = dis.readFloat();
                escapeTarget = new EscapeTarget(worldKey, x, y, z, yaw, pitch);
            }

            if (dis.read() != -1) {
                throw new IOException("Unexpected trailing bytes in PlayerSession");
            }

            return new PlayerSession(playerId, sessionId, state, snapshot, escapeTarget);
        }
    }
}
