package com.theback.session;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Atomic, crash-safe binary session store persisted under {@code sessions/<uuid>.bin}.
 *
 * <p>Every write goes to {@code sessions/<uuid>.bin.tmp}, calls {@link FileChannel#force(boolean)},
 * and moves atomically to {@code sessions/<uuid>.bin} (falling back to {@code REPLACE_EXISTING}
 * only when the filesystem throws {@link AtomicMoveNotSupportedException}).
 */
public final class SessionStore {
    private static final String BIN_SUFFIX = ".bin";
    private static final String TMP_SUFFIX = ".bin.tmp";

    /**
     * Seam for atomic persistence and deletion so tests can deterministically inject {@link IOException}s.
     */
    public interface FileOps {
        void atomicWrite(Path tmpPath, Path targetPath, byte[] bytes) throws IOException;

        boolean deleteIfExists(Path path) throws IOException;
    }

    public static final FileOps DEFAULT_FILE_OPS = new FileOps() {
        @Override
        public void atomicWrite(Path tmpPath, Path targetPath, byte[] bytes) throws IOException {
            Path parent = targetPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (FileChannel channel = FileChannel.open(
                    tmpPath,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING
            )) {
                ByteBuffer buf = ByteBuffer.wrap(bytes);
                while (buf.hasRemaining()) {
                    channel.write(buf);
                }
                channel.force(true);
            }
            try {
                Files.move(tmpPath, targetPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }
        }

        @Override
        public boolean deleteIfExists(Path path) throws IOException {
            return Files.deleteIfExists(path);
        }
    };

    private final Path sessionsDir;
    private final Logger logger;
    private final FileOps fileOps;
    private final Map<UUID, PlayerSession> sessions = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final Set<UUID> unresolvedBackups = ConcurrentHashMap.newKeySet();

    public SessionStore(Path sessionsDir) {
        this(sessionsDir, Logger.getLogger(SessionStore.class.getName()), DEFAULT_FILE_OPS);
    }

    public SessionStore(Path sessionsDir, Logger logger) {
        this(sessionsDir, logger, DEFAULT_FILE_OPS);
    }

    public SessionStore(Path sessionsDir, Logger logger, FileOps fileOps) {
        this.sessionsDir = Objects.requireNonNull(sessionsDir, "sessionsDir");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.fileOps = Objects.requireNonNull(fileOps, "fileOps");
        hydrate();
    }

    public Path sessionsDir() {
        return sessionsDir;
    }

    public Path binPath(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return sessionsDir.resolve(playerId + BIN_SUFFIX);
    }

    public Path tmpPath(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return sessionsDir.resolve(playerId + TMP_SUFFIX);
    }

    public boolean hasUnresolvedBackup(UUID playerId) {
        return playerId != null && unresolvedBackups.contains(playerId);
    }

    /**
     * Atomically stashes a new Overworld backup if no {@code ACTIVE}, {@code ENTERING_FALL}, or
     * {@code RESTORING} session already exists for {@code playerId}, and no unresolved backup file
     * exists on disk for {@code playerId}.
     *
     * @return {@code true} only if a new session was durably written to disk
     */
    public synchronized boolean stashIfAbsent(UUID playerId, InventorySnapshot snapshot, SessionState initialState) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(initialState, "initialState");

        if (unresolvedBackups.contains(playerId)) {
            logger.severe("Refusing to stash new session for " + playerId
                    + ": an unresolved backup file exists on disk.");
            return false;
        }
        PlayerSession existing = sessions.get(playerId);
        if (existing != null && existing.state() != SessionState.ESCAPED) {
            return false;
        }
        Path path = binPath(playerId);
        if (existing == null && Files.exists(path)) {
            unresolvedBackups.add(playerId);
            logger.severe("Refusing to stash new session for " + playerId
                    + ": an unhydrated backup file already exists at " + path);
            return false;
        }

        PlayerSession created = new PlayerSession(playerId, UUID.randomUUID(), initialState, snapshot, null);
        try {
            persist(created);
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Failed to persist session backup for " + playerId, ex);
            return false;
        }
        sessions.put(playerId, created);
        dirty.remove(playerId);
        return true;
    }

    public Optional<PlayerSession> get(UUID playerId) {
        if (playerId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(sessions.get(playerId));
    }

    /**
     * Updates the persisted state of an existing session. Keeps the previous in-memory state and
     * marks the session dirty for {@link #flushAll()} if disk persistence fails.
     */
    public synchronized void markState(UUID playerId, SessionState state) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(state, "state");

        PlayerSession existing = sessions.get(playerId);
        if (existing == null || existing.state() == state) {
            return;
        }
        PlayerSession updated = existing.withState(state);
        try {
            persist(updated);
            sessions.put(playerId, updated);
            dirty.remove(playerId);
        } catch (IOException ex) {
            dirty.add(playerId);
            logger.log(Level.SEVERE, "Failed to persist state transition " + existing.state() + " -> " + state
                    + " for " + playerId, ex);
        }
    }

    /**
     * Atomically transitions an {@code ACTIVE} or {@code ENTERING_FALL} session to {@code RESTORING}
     * with the given Overworld destination while retaining {@code sessions/<uuid>.bin} on disk.
     *
     * <p>Blocks concurrent second {@code beginRestore} attempts by returning {@link Optional#empty()}.
     */
    public synchronized Optional<PlayerSession> beginRestore(UUID playerId, PlayerSession.EscapeTarget overworldDest) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(overworldDest, "overworldDest");

        PlayerSession existing = sessions.get(playerId);
        if (existing == null) {
            return Optional.empty();
        }
        if (existing.state() != SessionState.ACTIVE && existing.state() != SessionState.ENTERING_FALL) {
            return Optional.empty();
        }
        PlayerSession updated = existing.withStateAndTarget(SessionState.RESTORING, overworldDest);
        try {
            persist(updated);
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Failed to persist RESTORING transition for " + playerId, ex);
            return Optional.empty();
        }
        sessions.put(playerId, updated);
        dirty.remove(playerId);
        return Optional.of(updated);
    }

    /**
     * Deletes {@code sessions/<uuid>.bin} if and only if the session is in {@code RESTORING},
     * matches {@code sessionId}, and {@code verifier.isRestoredDurablyOnDisk(playerId, sessionId)}
     * returns {@code true}.
     *
     * <p>Retains {@code .bin} and the in-memory {@code RESTORING} session if durability verification
     * fails or deletion throws {@link IOException}.
     */
    public synchronized boolean completeRestoreIfDurable(
            UUID playerId,
            UUID sessionId,
            PlayerDataDurabilityVerifier verifier
    ) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(verifier, "verifier");

        PlayerSession existing = sessions.get(playerId);
        if (existing == null
                || existing.state() != SessionState.RESTORING
                || !existing.sessionId().equals(sessionId)) {
            return false;
        }
        if (!verifier.isRestoredDurablyOnDisk(playerId, sessionId)) {
            return false;
        }
        try {
            fileOps.deleteIfExists(binPath(playerId));
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Failed to delete verified session backup for " + playerId
                    + "; keeping RESTORING quarantine active until retry succeeds.", ex);
            return false;
        }
        sessions.remove(playerId);
        dirty.remove(playerId);
        return true;
    }

    /**
     * Flushes all dirty sessions atomically to disk (invoked on plugin disable).
     */
    public synchronized void flushAll() {
        for (UUID id : Set.copyOf(dirty)) {
            PlayerSession session = sessions.get(id);
            if (session == null) {
                dirty.remove(id);
                continue;
            }
            try {
                persist(session);
                dirty.remove(id);
            } catch (IOException ex) {
                logger.log(Level.SEVERE, "Failed to flush session for " + id, ex);
            }
        }
    }

    private void persist(PlayerSession session) throws IOException {
        byte[] encoded = session.encode();
        fileOps.atomicWrite(tmpPath(session.playerId()), binPath(session.playerId()), encoded);
    }

    private void hydrate() {
        if (!Files.exists(sessionsDir)) {
            try {
                Files.createDirectories(sessionsDir);
            } catch (IOException ex) {
                logger.log(Level.SEVERE, "Failed to create sessions directory " + sessionsDir, ex);
            }
            return;
        }
        if (!Files.isDirectory(sessionsDir)) {
            logger.log(Level.SEVERE, "Sessions path is not a directory: " + sessionsDir);
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(sessionsDir, "*" + BIN_SUFFIX)) {
            for (Path file : stream) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                try {
                    byte[] bytes = Files.readAllBytes(file);
                    PlayerSession session = PlayerSession.decode(bytes);
                    sessions.put(session.playerId(), session);
                } catch (IOException | RuntimeException ex) {
                    String fileName = file.getFileName().toString();
                    if (fileName.endsWith(BIN_SUFFIX)) {
                        String rawUuid = fileName.substring(0, fileName.length() - BIN_SUFFIX.length());
                        try {
                            unresolvedBackups.add(UUID.fromString(rawUuid));
                        } catch (IllegalArgumentException ignored) {
                            // Non-UUID filename; still retained for inspection below.
                        }
                    }
                    logger.log(Level.SEVERE, "Corrupt session file retained for inspection: " + file, ex);
                }
            }
        } catch (IOException ex) {
            logger.log(Level.SEVERE, "Failed to scan sessions directory " + sessionsDir, ex);
        }
    }
}
