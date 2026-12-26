package com.theback.compat.svc;

import com.theback.mechanics.VisibilityTracker;
import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.ServerLevel;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.audiochannel.LocationalAudioChannel;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import de.maxhenkel.voicechat.api.opus.OpusDecoder;
import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Optional Simple Voice Chat integration isolated behind {@link SvcBridge}.
 * All {@code de.maxhenkel.voicechat.*} imports are confined to this class and {@link SvcBootstrap}.
 */
public final class SimpleVoiceChatPlugin implements VoicechatPlugin, SvcBridge, Listener {
    public static final String PLUGIN_ID = "theback";
    private static final double SPEAKING_TIME_INCREMENT = 0.0001;
    public static final long SPEAKING_TIMEOUT_MS = SvcBridge.SPEAKING_TIMEOUT_MS;
    private static final float TRUE_FORM_PITCH_RATIO = 0.8f;
    private static final long FLAG_REFRESH_PERIOD_TICKS = 5L;

    private final Plugin plugin;
    private final VisibilityTracker visibilityTracker;

    private volatile VoicechatServerApi serverApi;
    private volatile BukkitTask flagRefreshTask;
    private volatile boolean listenerRegistered;
    private volatile boolean shuttingDown;

    private final ConcurrentHashMap<UUID, OpusDecoder> decoders = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, FrameAccumulator> accumulators = new ConcurrentHashMap<>();
    private final VoiceDsp.ClipRingBuffer clipBuffer = new VoiceDsp.ClipRingBuffer();

    private final ConcurrentHashMap<UUID, Boolean> mutedFlags = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, EnumSet<MuteReason>> muteReasons = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> allowCaptureFlags = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Double> speakingTimeMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> lastSpokeMsMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ActivePlayback> activePlaybacks = new ConcurrentHashMap<>();

    public SimpleVoiceChatPlugin(Plugin plugin, VisibilityTracker visibilityTracker) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.visibilityTracker = visibilityTracker;
    }

    @Override
    public String getPluginId() {
        return PLUGIN_ID;
    }

    @Override
    public void initialize(VoicechatApi api) {
        // State maps are initialized eagerly so bridge queries are safe before server start.
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, this::onServerStart);
        registration.registerEvent(VoicechatServerStoppedEvent.class, this::onServerStop);
        registration.registerEvent(MicrophonePacketEvent.class, this::onMicrophonePacket);
        registration.registerEvent(PlayerDisconnectedEvent.class, this::onPlayerDisconnect);
    }

    public void startFlagRefreshTask() {
        stopFlagRefreshTask();
        if (!plugin.isEnabled()) {
            return;
        }
        if (!listenerRegistered) {
            Bukkit.getPluginManager().registerEvents(this, plugin);
            listenerRegistered = true;
        }
        refreshOnlinePlayerFlags();
        this.flagRefreshTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::refreshOnlinePlayerFlags,
                1L,
                FLAG_REFRESH_PERIOD_TICKS
        );
    }

    public void stopFlagRefreshTask() {
        if (listenerRegistered) {
            listenerRegistered = false;
            HandlerList.unregisterAll(this);
        }
        BukkitTask task = this.flagRefreshTask;
        if (task != null) {
            this.flagRefreshTask = null;
            task.cancel();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        refreshPlayerFlags(event.getPlayer());
    }

    /**
     * Refreshes thread-safe cached flags for a player from the Paper main thread.
     * Preserves any explicit mute flag set via {@link #setMuted(UUID, boolean)}.
     */
    public void refreshPlayerFlags(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        GameMode mode = player.getGameMode();
        boolean allowCapture = mode != GameMode.CREATIVE && mode != GameMode.SPECTATOR;
        allowCaptureFlags.put(uuid, allowCapture);
        mutedFlags.putIfAbsent(uuid, Boolean.FALSE);
        if (!allowCapture) {
            speakingTimeMap.remove(uuid);
            accumulators.remove(uuid);
        }
    }

    private void refreshOnlinePlayerFlags() {
        Set<UUID> onlineIds = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            onlineIds.add(player.getUniqueId());
            refreshPlayerFlags(player);
        }
        allowCaptureFlags.keySet().retainAll(onlineIds);
        speakingTimeMap.keySet().retainAll(onlineIds);
        lastSpokeMsMap.keySet().retainAll(onlineIds);
        accumulators.keySet().retainAll(onlineIds);
        mutedFlags.keySet().retainAll(onlineIds);
        muteReasons.keySet().retainAll(onlineIds);
        for (UUID key : decoders.keySet()) {
            if (!onlineIds.contains(key)) {
                removePlayerDecoder(key);
            }
        }
    }

    private void onServerStart(VoicechatServerStartedEvent event) {
        this.shuttingDown = false;
        this.serverApi = event.getVoicechat();
        if (this.flagRefreshTask == null && plugin.isEnabled()) {
            if (Bukkit.isPrimaryThread()) {
                startFlagRefreshTask();
            } else {
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (!shuttingDown && this.flagRefreshTask == null && plugin.isEnabled()) {
                            startFlagRefreshTask();
                        }
                    });
                } catch (IllegalPluginAccessException ignored) {
                    // Plugin disabled concurrently between check and schedule.
                }
            }
        }
    }

    private void onServerStop(VoicechatServerStoppedEvent event) {
        this.shuttingDown = true;
        this.serverApi = null;
        stopFlagRefreshTask();
        closeAll(false);
    }

    private void onPlayerDisconnect(PlayerDisconnectedEvent event) {
        UUID uuid = event.getPlayerUuid();
        if (uuid == null) {
            return;
        }
        stopChannel(uuid);
        removePlayerDecoder(uuid);
        accumulators.remove(uuid);
        clipBuffer.removePlayer(uuid);
        allowCaptureFlags.remove(uuid);
        speakingTimeMap.remove(uuid);
        lastSpokeMsMap.remove(uuid);
    }

    private void onMicrophonePacket(MicrophonePacketEvent event) {
        VoicechatServerApi api = this.serverApi;
        if (shuttingDown || api == null) {
            return;
        }

        VoicechatConnection senderConnection = event.getSenderConnection();
        if (senderConnection == null || senderConnection.getPlayer() == null) {
            return;
        }

        UUID uuid = senderConnection.getPlayer().getUuid();
        if (uuid == null) {
            return;
        }

        if (mutedFlags.getOrDefault(uuid, Boolean.FALSE)) {
            event.cancel();
            resetDecoder(uuid);
            accumulators.remove(uuid);
            return;
        }

        if (!allowCaptureFlags.getOrDefault(uuid, Boolean.FALSE)) {
            return;
        }

        byte[] encoded = event.getPacket().getOpusEncodedData();
        if (encoded == null || encoded.length == 0) {
            resetDecoder(uuid);
            flushAccumulator(uuid);
            lastSpokeMsMap.remove(uuid);
            return;
        }

        VoicechatServerApi packetApi = event.getVoicechat() != null ? event.getVoicechat() : api;
        OpusDecoder decoder = getOrCreateDecoder(uuid, packetApi);
        if (decoder == null) {
            return;
        }

        lastSpokeMsMap.put(uuid, System.currentTimeMillis());

        short[] pcm;
        synchronized (decoder) {
            if (decoder.isClosed()) {
                return;
            }
            pcm = decoder.decode(encoded);
        }
        if (pcm == null || pcm.length == 0) {
            return;
        }

        boolean allowCapture = allowCaptureFlags.getOrDefault(uuid, Boolean.FALSE);
        if (allowCapture && !shuttingDown) {
            speakingTimeMap.merge(uuid, SPEAKING_TIME_INCREMENT, Double::sum);
            if (!shuttingDown && VoiceDsp.isTalkingTooLoud(pcm) && visibilityTracker != null && plugin.isEnabled()) {
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> visibilityTracker.markTalkingTooLoud(uuid));
                } catch (IllegalPluginAccessException ignored) {
                    // Plugin disabled concurrently between check and schedule.
                }
            }
            FrameAccumulator accumulator = accumulators.computeIfAbsent(uuid, ignored -> new FrameAccumulator());
            accumulator.append(pcm);
        }
    }

    private OpusDecoder getOrCreateDecoder(UUID uuid, VoicechatServerApi api) {
        return decoders.compute(uuid, (ignored, existing) -> {
            if (shuttingDown || (!allowCaptureFlags.containsKey(uuid) && !mutedFlags.containsKey(uuid))) {
                if (existing != null && !existing.isClosed()) {
                    existing.close();
                }
                return null;
            }
            if (existing != null && !existing.isClosed()) {
                return existing;
            }
            return api.createDecoder();
        });
    }

    private void resetDecoder(UUID uuid) {
        OpusDecoder decoder = decoders.get(uuid);
        if (decoder == null) {
            return;
        }
        synchronized (decoder) {
            if (!decoder.isClosed()) {
                decoder.resetState();
            }
        }
    }

    private void removePlayerDecoder(UUID uuid) {
        OpusDecoder decoder = decoders.remove(uuid);
        if (decoder == null) {
            return;
        }
        synchronized (decoder) {
            if (!decoder.isClosed()) {
                decoder.close();
            }
        }
    }

    private void flushAccumulator(UUID uuid) {
        FrameAccumulator accumulator = accumulators.remove(uuid);
        if (accumulator == null) {
            return;
        }
        accumulator.flushInto(uuid, clipBuffer);
    }

    @Override
    public boolean isAvailable() {
        return this.serverApi != null;
    }

    @Override
    public double getSpeakingTime(UUID playerId) {
        if (playerId == null) {
            return 0.0;
        }
        return speakingTimeMap.getOrDefault(playerId, 0.0);
    }

    @Override
    public boolean isSpeaking(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        Long lastSpokeMs = lastSpokeMsMap.get(playerId);
        return lastSpokeMs != null && (System.currentTimeMillis() - lastSpokeMs) < SPEAKING_TIMEOUT_MS;
    }

    @Override
    public boolean supportsMuteReasons() {
        return true;
    }

    @Override
    public void setMuted(UUID playerId, boolean muted) {
        setMuted(playerId, MuteReason.LEGACY, muted);
    }

    @Override
    public void setMuted(UUID playerId, MuteReason reason, boolean muted) {
        if (playerId == null) {
            return;
        }
        MuteReason effectiveReason = reason != null ? reason : MuteReason.LEGACY;
        boolean[] nowMuted = {false};
        muteReasons.compute(playerId, (id, existing) -> {
            if (muted) {
                EnumSet<MuteReason> updated = existing != null ? existing : EnumSet.noneOf(MuteReason.class);
                updated.add(effectiveReason);
                nowMuted[0] = true;
                mutedFlags.put(id, Boolean.TRUE);
                return updated;
            }
            if (existing == null) {
                nowMuted[0] = false;
                mutedFlags.put(id, Boolean.FALSE);
                return null;
            }
            existing.remove(effectiveReason);
            if (existing.isEmpty()) {
                nowMuted[0] = false;
                mutedFlags.put(id, Boolean.FALSE);
                return null;
            }
            nowMuted[0] = true;
            mutedFlags.put(id, Boolean.TRUE);
            return existing;
        });
        if (nowMuted[0]) {
            lastSpokeMsMap.remove(playerId);
        }
    }

    @Override
    public void playClipAt(UUID capturedPlayer, Location pos, boolean trueForm) {
        playClipAt(capturedPlayer, capturedPlayer, pos, trueForm);
    }

    @Override
    public void playClipAt(UUID entityId, UUID capturedPlayer, Location pos, boolean trueForm) {
        VoicechatServerApi api = this.serverApi;
        if (shuttingDown || api == null || entityId == null || capturedPlayer == null || pos == null || pos.getWorld() == null) {
            return;
        }

        short[] clip = clipBuffer.getRandomClip(capturedPlayer, ThreadLocalRandom.current());
        if (clip == null || clip.length == 0) {
            return;
        }

        if (trueForm) {
            short[] demonized = VoiceDsp.demonizeVoice(clip, ThreadLocalRandom.current());
            clip = VoiceDsp.resamplePitch(demonized, TRUE_FORM_PITCH_RATIO);
            if (clip.length == 0) {
                return;
            }
        }

        ServerLevel serverLevel = api.fromServerLevel(pos.getWorld());
        if (serverLevel == null) {
            return;
        }
        Position vcPosition = api.createPosition(pos.getX(), pos.getY(), pos.getZ());

        // Match upstream SpeakGoal.java:120: do not truncate an active clip mid-sentence.
        ActivePlayback existing = activePlaybacks.get(entityId);
        if (existing != null && !existing.stopped && existing.audioPlayer.isPlaying()) {
            existing.updateLocation(vcPosition);
            return;
        }

        stopChannel(entityId);

        LocationalAudioChannel channel = api.createLocationalAudioChannel(entityId, serverLevel, vcPosition);
        if (channel == null) {
            return;
        }

        OpusEncoder encoder = api.createEncoder();
        if (encoder == null) {
            return;
        }

        AudioPlayer audioPlayer;
        try {
            audioPlayer = api.createAudioPlayer(channel, encoder, clip);
        } catch (RuntimeException ex) {
            closeEncoderQuietly(encoder);
            plugin.getLogger().log(Level.WARNING, "Failed to create Simple Voice Chat AudioPlayer for " + entityId, ex);
            return;
        }
        if (audioPlayer == null) {
            closeEncoderQuietly(encoder);
            return;
        }

        ActivePlayback playback = new ActivePlayback(channel, encoder, audioPlayer);
        activePlaybacks.put(entityId, playback);
        try {
            audioPlayer.setOnStopped(() -> {
                activePlaybacks.remove(entityId, playback);
                playback.closeEncoder();
            });
            synchronized (playback) {
                if (playback.stopped || shuttingDown) {
                    playback.stopped = true;
                    activePlaybacks.remove(entityId, playback);
                    playback.closeEncoder();
                    return;
                }
                audioPlayer.startPlaying();
            }
        } catch (RuntimeException ex) {
            activePlaybacks.remove(entityId, playback);
            playback.stop();
            plugin.getLogger().log(Level.WARNING, "Failed to start Simple Voice Chat AudioPlayer for " + entityId, ex);
        }
    }

    private static void closeEncoderQuietly(OpusEncoder encoder) {
        if (encoder != null && !encoder.isClosed()) {
            encoder.close();
        }
    }

    @Override
    public void updateChannelLocation(UUID entityId, Location pos) {
        VoicechatServerApi api = this.serverApi;
        if (shuttingDown || api == null || entityId == null || pos == null) {
            return;
        }
        ActivePlayback playback = activePlaybacks.get(entityId);
        if (playback == null || playback.stopped) {
            return;
        }
        playback.updateLocation(api.createPosition(pos.getX(), pos.getY(), pos.getZ()));
    }

    @Override
    public void stopChannel(UUID entityId) {
        if (entityId == null) {
            return;
        }
        ActivePlayback playback = activePlaybacks.remove(entityId);
        if (playback != null) {
            playback.stop();
        }
    }

    /**
     * Stops all active audio players, closes all Opus codecs, and clears transient voice state.
     */
    public void closeAll() {
        closeAll(true);
    }

    private void closeAll(boolean clearMutes) {
        for (UUID key : activePlaybacks.keySet()) {
            stopChannel(key);
        }
        for (UUID key : decoders.keySet()) {
            removePlayerDecoder(key);
        }
        accumulators.clear();
        clipBuffer.clear();
        speakingTimeMap.clear();
        lastSpokeMsMap.clear();
        if (clearMutes) {
            mutedFlags.clear();
            muteReasons.clear();
        }
        allowCaptureFlags.clear();
    }

    @Override
    public void shutdown() {
        this.shuttingDown = true;
        stopFlagRefreshTask();
        this.serverApi = null;
        closeAll();
    }

    private static final class FrameAccumulator {
        private int frameCount;
        private short[] samples = new short[0];
        private int length;
        private boolean overflowed;

        synchronized void append(short[] frame) {
            frameCount++;
            if (frameCount >= VoiceDsp.MAX_CLIP_FRAMES) {
                overflowed = true;
                samples = new short[0];
                length = 0;
                return;
            }
            if (overflowed) {
                return;
            }

            int needed = length + frame.length;
            if (needed > samples.length) {
                int newCap = Math.max(needed, samples.length == 0 ? 1920 : samples.length * 2);
                samples = Arrays.copyOf(samples, newCap);
            }
            System.arraycopy(frame, 0, samples, length, frame.length);
            length = needed;
        }

        synchronized void flushInto(UUID playerId, VoiceDsp.ClipRingBuffer ringBuffer) {
            if (!overflowed && length > 0 && frameCount > VoiceDsp.MIN_CLIP_FRAMES && frameCount < VoiceDsp.MAX_CLIP_FRAMES) {
                short[] clip = Arrays.copyOf(samples, length);
                ringBuffer.addClip(playerId, frameCount, clip);
            }
            frameCount = 0;
            samples = new short[0];
            length = 0;
            overflowed = false;
        }
    }

    private static final class ActivePlayback {
        private final LocationalAudioChannel channel;
        private final OpusEncoder encoder;
        private final AudioPlayer audioPlayer;
        private final AtomicBoolean encoderClosed = new AtomicBoolean(false);
        private volatile boolean stopped;

        ActivePlayback(LocationalAudioChannel channel, OpusEncoder encoder, AudioPlayer audioPlayer) {
            this.channel = channel;
            this.encoder = encoder;
            this.audioPlayer = audioPlayer;
        }

        void updateLocation(Position position) {
            if (stopped || channel == null || position == null) {
                return;
            }
            channel.updateLocation(position);
        }

        void stop() {
            synchronized (this) {
                if (stopped) {
                    closeEncoder();
                    return;
                }
                stopped = true;
            }
            try {
                if (!audioPlayer.isStopped()) {
                    audioPlayer.stopPlaying();
                }
            } finally {
                closeEncoder();
            }
        }

        void closeEncoder() {
            if (encoderClosed.compareAndSet(false, true) && encoder != null && !encoder.isClosed()) {
                encoder.close();
            }
        }
    }
}
