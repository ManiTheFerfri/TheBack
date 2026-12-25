package com.theback.parity;

import net.minecraft.util.math.random.Random;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deterministic advancing SplitMix64 child-seed stream rooted at 0x5B2026L,
 * plus thread-safe, lock-free-during-generate visit-order and draw attribution
 * instrumentation for BackroomsChunkGenerator subclasses and DrawingMarkerBlockEntity.
 */
public final class ParityRng {
    public static final long ROOT_SEED = 0x5B2026L;
    public static final String RNG_ALGORITHM = "splitmix64-stream-v1";

    private static final Object LOCK = new Object();
    private static long seedState = ROOT_SEED;
    private static long totalRngDraws = 0L;
    private static boolean captureEnabled = true;
    private static long nextSeq = 0L;

    private static final List<String> INIT_DRAWS = new ArrayList<>();
    private static final List<long[]> INIT_DRAW_INDICES = new ArrayList<>();
    private static final List<int[]> MARKER_INIT_DRAWS = new ArrayList<>();
    private static final List<VisitEntry> VISITS = new ArrayList<>();
    private static final Map<VisitEntry, Boolean> ACTIVE_SET = new IdentityHashMap<>();
    private static final List<String> OVERLAPS = new ArrayList<>();
    private static final ThreadLocal<Deque<VisitEntry>> ACTIVE_VISITS = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Long> PENDING_MARKER_RNG_INDEX = new ThreadLocal<>();

    private ParityRng() {
    }

    private static long nextChildSeedLocked() {
        long z = (seedState += 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        totalRngDraws++;
        return z ^ (z >>> 31);
    }

    public static long nextChildSeed() {
        synchronized (LOCK) {
            return nextChildSeedLocked();
        }
    }

    public static Random nextRandom() {
        return Random.create(nextChildSeed());
    }

    public static Random nextInitRandom(String callerClassName) {
        long seed;
        synchronized (LOCK) {
            long rngIdx = totalRngDraws;
            seed = nextChildSeedLocked();
            INIT_DRAWS.add(callerClassName);
            INIT_DRAW_INDICES.add(new long[]{rngIdx});
        }
        return Random.create(seed);
    }

    public static Random nextPendingMarkerRandom() {
        long rngIdx;
        long seed;
        synchronized (LOCK) {
            rngIdx = totalRngDraws;
            seed = nextChildSeedLocked();
        }
        if (PENDING_MARKER_RNG_INDEX.get() != null) {
            throw new IllegalStateException("Pending DrawingMarkerBlockEntity RNG index was not committed before next draw");
        }
        PENDING_MARKER_RNG_INDEX.set(rngIdx);
        return Random.create(seed);
    }

    public static void commitPendingMarkerRandom(int x, int y, int z) {
        Long rngIdx = PENDING_MARKER_RNG_INDEX.get();
        if (rngIdx == null) {
            throw new IllegalStateException("No pending DrawingMarkerBlockEntity RNG index to commit for (" + x + "," + y + "," + z + ")");
        }
        PENDING_MARKER_RNG_INDEX.remove();
        synchronized (LOCK) {
            MARKER_INIT_DRAWS.add(new int[]{x, y, z, Math.toIntExact(rngIdx)});
        }
    }

    public static long getTotalRngDraws() {
        synchronized (LOCK) {
            return totalRngDraws;
        }
    }

    public static void setCaptureEnabled(boolean enabled) {
        synchronized (LOCK) {
            captureEnabled = enabled;
        }
    }

    public static void enterGenerate(String levelId, int cx, int cz) {
        long threadId = Thread.currentThread().getId();
        VisitEntry entry;
        synchronized (LOCK) {
            if (!captureEnabled) {
                ACTIVE_VISITS.get().push(null);
                return;
            }
            if (!ACTIVE_SET.isEmpty()) {
                StringBuilder activeDesc = new StringBuilder();
                for (VisitEntry active : ACTIVE_SET.keySet()) {
                    if (activeDesc.length() > 0) {
                        activeDesc.append(", ");
                    }
                    activeDesc.append(active.level)
                            .append('(').append(active.cx).append(',').append(active.cz)
                            .append(")[seq=").append(active.seq)
                            .append(",tid=").append(active.threadId).append(']');
                }
                OVERLAPS.add(levelId + "(" + cx + "," + cz + ")[seq=" + nextSeq + ",tid=" + threadId
                        + "] overlapped active: " + activeDesc);
            }
            entry = new VisitEntry(VISITS.size(), nextSeq++, threadId, levelId, cx, cz, totalRngDraws);
            VISITS.add(entry);
            ACTIVE_SET.put(entry, Boolean.TRUE);
        }
        ACTIVE_VISITS.get().push(entry);
    }

    public static void exitGenerate() {
        Deque<VisitEntry> stack = ACTIVE_VISITS.get();
        if (stack.isEmpty()) {
            return;
        }
        VisitEntry entry = stack.pop();
        if (entry == null) {
            return;
        }
        synchronized (LOCK) {
            entry.rngCallsAfter = totalRngDraws;
            ACTIVE_SET.remove(entry);
        }
    }

    public static List<String> snapshotInitDraws() {
        synchronized (LOCK) {
            return new ArrayList<>(INIT_DRAWS);
        }
    }

    public static List<long[]> snapshotInitDrawIndices() {
        synchronized (LOCK) {
            return new ArrayList<>(INIT_DRAW_INDICES);
        }
    }

    public static List<int[]> snapshotMarkerInitDraws() {
        synchronized (LOCK) {
            return new ArrayList<>(MARKER_INIT_DRAWS);
        }
    }

    public static List<VisitEntry> snapshotVisits() {
        synchronized (LOCK) {
            return new ArrayList<>(VISITS);
        }
    }

    public static void assertNoOverlappingGenerates() {
        synchronized (LOCK) {
            if (!ACTIVE_SET.isEmpty()) {
                throw new IllegalStateException("Active generate() calls still open at dump finalization: " + ACTIVE_SET.size());
            }
            if (!OVERLAPS.isEmpty()) {
                throw new IllegalStateException("Detected " + OVERLAPS.size() + " overlapping generate() window(s); first: " + OVERLAPS.get(0));
            }
            for (int i = 0; i < VISITS.size(); i++) {
                VisitEntry cur = VISITS.get(i);
                if (cur.rngCallsAfter < cur.rngCallsBefore) {
                    throw new IllegalStateException("Negative RNG draw delta in visit seq=" + cur.seq
                            + " (" + cur.level + " " + cur.cx + "," + cur.cz + ")");
                }
                if (i + 1 < VISITS.size()) {
                    VisitEntry next = VISITS.get(i + 1);
                    if (cur.rngCallsAfter > next.rngCallsBefore) {
                        throw new IllegalStateException("Overlapping RNG range between visit seq=" + cur.seq
                                + " [" + cur.rngCallsBefore + ".." + cur.rngCallsAfter + "] and seq=" + next.seq
                                + " [" + next.rngCallsBefore + ".." + next.rngCallsAfter + "]");
                    }
                }
            }
        }
    }

    public static final class VisitEntry {
        public final int order;
        public final long seq;
        public final long threadId;
        public final String level;
        public final int cx;
        public final int cz;
        public final long rngCallsBefore;
        public long rngCallsAfter;

        public VisitEntry(int order, long seq, long threadId, String level, int cx, int cz, long rngCallsBefore) {
            this.order = order;
            this.seq = seq;
            this.threadId = threadId;
            this.level = level;
            this.cx = cx;
            this.cz = cz;
            this.rngCallsBefore = rngCallsBefore;
            this.rngCallsAfter = rngCallsBefore;
        }
    }
}
