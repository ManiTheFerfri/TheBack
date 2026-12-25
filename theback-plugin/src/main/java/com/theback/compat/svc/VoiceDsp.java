package com.theback.compat.svc;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Pure Java DSP and voice clip ring buffer helpers matching upstream
 * SP-Backrooms Revamped voice processing with zero Bukkit or voicechat-api imports.
 */
public final class VoiceDsp {
    public static final int DEFAULT_STUTTER_SIZE = 500;
    public static final int DEFAULT_STUTTER_INTERVAL = 1000;
    public static final int MAX_CLIPS_PER_PLAYER = 20;
    public static final int MIN_CLIP_FRAMES = 40;
    public static final int MAX_CLIP_FRAMES = 200;
    public static final double LOUD_THRESHOLD_PERC = 0.8;
    public static final int MAX_DEMONIZE_DEPTH = 16;

    private static final int RMS_WINDOW_SIZE = 100;
    private static final double MIN_DB = -127.0;
    private static final double MIN_RMS = 1e-7;
    private static final double PCM_SCALE = 32768.0;
    private static final int BIT_CRUSH_8_MASK = -256; // 0xFFFF_FF00

    private VoiceDsp() {
    }

    /**
     * Computes the highest RMS audio level in dBFS across 100-sample windows.
     *
     * @param pcm 16-bit signed PCM samples
     * @return peak window RMS level in {@code [-127.0, 0.0]} dB
     */
    public static double highestAudioLevelDb(short[] pcm) {
        if (pcm == null || pcm.length == 0) {
            return MIN_DB;
        }

        double maxRms = 0.0;
        for (int start = 0; start < pcm.length; start += RMS_WINDOW_SIZE) {
            int end = Math.min(start + RMS_WINDOW_SIZE, pcm.length);
            int count = end - start;
            double sumSquares = 0.0;
            for (int i = start; i < end; i++) {
                double normalized = pcm[i] / PCM_SCALE;
                sumSquares += normalized * normalized;
            }
            double rms = Math.sqrt(sumSquares / count);
            if (rms > maxRms) {
                maxRms = rms;
            }
        }

        if (maxRms <= MIN_RMS) {
            return MIN_DB;
        }
        return Math.max(MIN_DB, 20.0 * Math.log10(maxRms));
    }

    /**
     * Converts a decibel level in {@code [-127, 0]} to a clamped linear percentage in {@code [0, 1]}.
     */
    public static double dbToPerc(double db) {
        if (Double.isNaN(db)) {
            return 0.0;
        }
        return Math.clamp((db + 127.0) / 127.0, 0.0, 1.0);
    }

    /**
     * Returns {@code true} when the peak 100-sample RMS level meets or exceeds {@link #LOUD_THRESHOLD_PERC}.
     */
    public static boolean isTalkingTooLoud(short[] pcm) {
        return dbToPerc(highestAudioLevelDb(pcm)) >= LOUD_THRESHOLD_PERC;
    }

    /**
     * Holds {@code pcm[start]} across {@code [start .. start + stutterSize - 1]} at every
     * {@code stutterInterval} step, leaving intervening samples unchanged.
     */
    public static short[] applyStutter(short[] pcm, int stutterSize, int stutterInterval) {
        Objects.requireNonNull(pcm, "pcm");
        short[] out = pcm.clone();
        if (pcm.length == 0 || stutterSize <= 0 || stutterInterval <= 0) {
            return out;
        }

        for (int start = 0; start < pcm.length; start += stutterInterval) {
            short held = pcm[start];
            int end = Math.min(start + stutterSize, pcm.length);
            for (int i = start; i < end; i++) {
                out[i] = held;
            }
        }
        return out;
    }

    /**
     * Returns a new array containing the samples of {@code pcm} in reverse order.
     */
    public static short[] reverse(short[] pcm) {
        Objects.requireNonNull(pcm, "pcm");
        short[] out = new short[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            out[i] = pcm[pcm.length - 1 - i];
        }
        return out;
    }

    /**
     * Quantizes PCM samples to 8-bit resolution by clearing the lower 8 bits ({@code s & -256}).
     */
    public static short[] bitCrush8(short[] pcm) {
        Objects.requireNonNull(pcm, "pcm");
        short[] out = new short[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            out[i] = (short) (pcm[i] & BIT_CRUSH_8_MASK);
        }
        return out;
    }

    /**
     * Applies one or more random distortion passes (stutter, reverse, or 8-bit crush).
     * Recurses while {@code rng.nextInt(4) < 2}, capped at {@link #MAX_DEMONIZE_DEPTH} passes
     * so a pathological RNG cannot cause a {@link StackOverflowError}.
     */
    public static short[] demonizeVoice(short[] pcm, RandomGenerator rng) {
        Objects.requireNonNull(pcm, "pcm");
        Objects.requireNonNull(rng, "rng");
        if (pcm.length == 0) {
            return new short[0];
        }
        short[] working = pcm.clone();
        for (int depth = 0; depth < MAX_DEMONIZE_DEPTH; depth++) {
            switch (rng.nextInt(4)) {
                case 0 -> applyStutterInPlace(working, DEFAULT_STUTTER_SIZE, DEFAULT_STUTTER_INTERVAL);
                case 1 -> reverseInPlace(working);
                default -> bitCrush8InPlace(working);
            }
            if (depth + 1 >= MAX_DEMONIZE_DEPTH || rng.nextInt(4) >= 2) {
                break;
            }
        }
        return working;
    }

    private static void applyStutterInPlace(short[] buf, int stutterSize, int stutterInterval) {
        if (buf.length == 0 || stutterSize <= 0 || stutterInterval <= 0) {
            return;
        }
        for (int start = 0; start < buf.length; start += stutterInterval) {
            short held = buf[start];
            int end = Math.min(start + stutterSize, buf.length);
            for (int i = start; i < end; i++) {
                buf[i] = held;
            }
        }
    }

    private static void reverseInPlace(short[] buf) {
        for (int left = 0, right = buf.length - 1; left < right; left++, right--) {
            short tmp = buf[left];
            buf[left] = buf[right];
            buf[right] = tmp;
        }
    }

    private static void bitCrush8InPlace(short[] buf) {
        for (int i = 0; i < buf.length; i++) {
            buf[i] = (short) (buf[i] & BIT_CRUSH_8_MASK);
        }
    }

    /**
     * Resamples PCM audio using linear interpolation at the given pitch ratio.
     * Values below {@code 1.0f} lower the pitch and lengthen the buffer
     * (e.g. {@code 0.8f} yields {@code 1.25x} output length).
     */
    public static short[] resamplePitch(short[] input, float pitchRatio) {
        if (input == null || input.length == 0 || pitchRatio <= 0.0f || !Float.isFinite(pitchRatio)) {
            return new short[0];
        }

        int outLen = Math.max(1, Math.round(input.length / pitchRatio));
        short[] out = new short[outLen];
        int lastIndex = input.length - 1;
        double step = pitchRatio;

        for (int i = 0; i < outLen; i++) {
            double srcPos = i * step;
            int i0 = (int) Math.floor(srcPos);
            if (i0 >= lastIndex) {
                out[i] = input[lastIndex];
            } else {
                double frac = srcPos - i0;
                double sample = input[i0] * (1.0 - frac) + input[i0 + 1] * frac;
                out[i] = (short) Math.clamp(Math.round(sample), Short.MIN_VALUE, Short.MAX_VALUE);
            }
        }
        return out;
    }

    /**
     * Thread-safe per-player bounded clip buffer storing up to {@link #MAX_CLIPS_PER_PLAYER}
     * voice clips with frame counts strictly between {@link #MIN_CLIP_FRAMES} and {@link #MAX_CLIP_FRAMES}.
     */
    public static final class ClipRingBuffer {
        private final ConcurrentHashMap<UUID, List<short[]>> clipsByPlayer = new ConcurrentHashMap<>();

        /**
         * Stores a copy of {@code pcm} if {@code MIN_CLIP_FRAMES < frameCount < MAX_CLIP_FRAMES}.
         * Uses {@link ThreadLocalRandom} when selecting an index to overwrite at capacity.
         */
        public boolean addClip(UUID playerId, int frameCount, short[] pcm) {
            return addClip(playerId, frameCount, pcm, ThreadLocalRandom.current());
        }

        /**
         * Stores a copy of {@code pcm} if {@code MIN_CLIP_FRAMES < frameCount < MAX_CLIP_FRAMES}.
         * When a player's list is full, overwrites a random valid slot in {@code [0, list.size() - 1]}.
         */
        public boolean addClip(UUID playerId, int frameCount, short[] pcm, RandomGenerator rng) {
            if (playerId == null || pcm == null || pcm.length == 0) {
                return false;
            }
            if (frameCount <= MIN_CLIP_FRAMES || frameCount >= MAX_CLIP_FRAMES) {
                return false;
            }

            RandomGenerator effectiveRng = rng != null ? rng : ThreadLocalRandom.current();
            short[] copy = pcm.clone();
            List<short[]> list = clipsByPlayer.computeIfAbsent(playerId, ignored -> new ArrayList<>(MAX_CLIPS_PER_PLAYER));
            synchronized (list) {
                if (list.size() < MAX_CLIPS_PER_PLAYER) {
                    list.add(copy);
                } else {
                    int replaceIndex = effectiveRng.nextInt(list.size());
                    list.set(replaceIndex, copy);
                }
            }
            return true;
        }

        /**
         * Returns a defensive copy of a random stored clip for {@code playerId}, or {@code null} if none exist.
         */
        public short[] getRandomClip(UUID playerId, RandomGenerator rng) {
            if (playerId == null) {
                return null;
            }
            List<short[]> list = clipsByPlayer.get(playerId);
            if (list == null) {
                return null;
            }
            RandomGenerator effectiveRng = rng != null ? rng : ThreadLocalRandom.current();
            synchronized (list) {
                if (list.isEmpty()) {
                    return null;
                }
                return list.get(effectiveRng.nextInt(list.size())).clone();
            }
        }

        /**
         * Returns the number of stored clips for {@code playerId}.
         */
        public int clipCount(UUID playerId) {
            if (playerId == null) {
                return 0;
            }
            List<short[]> list = clipsByPlayer.get(playerId);
            if (list == null) {
                return 0;
            }
            synchronized (list) {
                return list.size();
            }
        }

        public void removePlayer(UUID playerId) {
            if (playerId != null) {
                clipsByPlayer.remove(playerId);
            }
        }

        public void clear() {
            clipsByPlayer.clear();
        }
    }
}
