package com.theback.entity.skinwalker;

import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import com.theback.audio.AmbienceScheduler;
import com.theback.compat.svc.SvcBridge;
import com.theback.config.TheBackConfig;
import com.theback.events.WorldEventScheduler;
import com.theback.flashlight.FlashlightManager;
import com.theback.flicker.FlickerEngine;
import com.theback.flicker.LightState;
import com.theback.level.BackroomsLevelId;
import com.theback.mechanics.VisibilityTracker;
import com.theback.shader.WorldDayShaderChannel;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.util.Ticks;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * Orchestrates the SkinWalker capture scanner, suspicion &amp; reveal timeline, release timeline,
 * jumpscare overlay, chat/command/spectator locks, and safe cleanup.
 *
 * <p>Zero direct BetterModel or Simple Voice Chat imports; BetterModel is isolated inside
 * {@link SkinWalkerBetterModelRig} and SVC is accessed strictly through {@link SvcBridge}.
 */
public final class SkinWalkerManager implements Listener {
    public static final String BETTER_MODEL_PLUGIN = "BetterModel";
    public static final NamespacedKey PREV_GAMEMODE_KEY = new NamespacedKey("theback", "skinwalker_prev_gamemode");

    private static final Key OVERLAYS_FONT = Key.key("theback", "overlays");
    private static final Component JUMPSCARE_BLACK_TITLE = Component.text("\uE000").font(OVERLAYS_FONT);
    private static final Component CREEPY_FACE_1_TITLE = Component.text("\uE002").font(OVERLAYS_FONT);
    private static final Component CREEPY_FACE_2_TITLE = Component.text("\uE003").font(OVERLAYS_FONT);
    private static final Title.Times JUMPSCARE_TITLE_TIMES = Title.Times.times(
            Duration.ZERO,
            Ticks.duration(SkinWalkerState.JUMPSCARE_END_MS / 50L + 40L),
            Duration.ZERO
    );

    private final Logger logger;
    private final WorldEventScheduler eventScheduler;
    private final FlickerEngine flickerEngine;
    private final FlashlightManager flashlightManager;
    private final WorldDayShaderChannel shaderChannel;
    private final VisibilityTracker visibilityTracker;
    private final SvcBridge svcBridge;
    private final Supplier<TheBackConfig> configSupplier;
    private final RandomGenerator random;

    private final SkinWalkerState state = new SkinWalkerState();
    private final SkinWalkerState.CapturedPlayerState capturedState = new SkinWalkerState.CapturedPlayerState();

    private volatile UUID capturedPlayerUuid;
    private GameMode prevGameMode = GameMode.SURVIVAL;
    private Husk activeEntity;
    private SkinWalkerAi activeAi;
    private UUID prevRevealTargetUuid;
    private boolean done;
    private boolean releaseDispatched;
    private boolean restoringCamera;
    private BackroomsLevelId alteredLightLevel;
    private LightState alteredLightState;
    private int lastPushedOverlay = SkinWalkerState.OVERLAY_NONE;

    private BukkitTask tickTask;
    private boolean registered;

    public SkinWalkerManager(
            Logger logger,
            WorldEventScheduler eventScheduler,
            FlickerEngine flickerEngine,
            FlashlightManager flashlightManager,
            WorldDayShaderChannel shaderChannel,
            VisibilityTracker visibilityTracker,
            SvcBridge svcBridge,
            Supplier<TheBackConfig> configSupplier
    ) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.eventScheduler = eventScheduler;
        this.flickerEngine = flickerEngine;
        this.flashlightManager = flashlightManager;
        this.shaderChannel = shaderChannel;
        this.visibilityTracker = visibilityTracker;
        this.svcBridge = svcBridge != null ? svcBridge : SvcBridge.NOOP;
        this.configSupplier = configSupplier;
        this.random = ThreadLocalRandom.current();
    }

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        if (!this.registered) {
            Bukkit.getPluginManager().registerEvents(this, plugin);
            this.registered = true;
        }
        if (this.tickTask == null) {
            this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
        }
    }

    public void stop() {
        if (this.tickTask != null) {
            this.tickTask.cancel();
            this.tickTask = null;
        }
        if (this.registered) {
            HandlerList.unregisterAll(this);
            this.registered = false;
        }
        cleanupAll();
    }

    /**
     * Null-safe shutdown &amp; cleanup restoring any captured player, unmuting SVC, closing rigs,
     * and discarding the active entity.
     */
    public void cleanupAll() {
        UUID captured = this.capturedPlayerUuid;
        if (captured != null) {
            Player player = Bukkit.getPlayer(captured);
            restoreCapturedPlayer(player, captured, false, false);
        }
        discardActiveEntity();
        restoreAlteredLights();
        synchronized (this.capturedState) {
            this.capturedState.clear();
        }
        this.capturedPlayerUuid = null;
        this.prevRevealTargetUuid = null;
        this.releaseDispatched = false;
        this.lastPushedOverlay = SkinWalkerState.OVERLAY_NONE;
        this.state.reset();
    }

    /**
     * Forces a SkinWalker capture on {@code target} (used by {@code /skinwalker <target>}).
     */
    public boolean forceCapture(Player target) {
        if (target == null || !target.isOnline()) {
            return false;
        }
        World world = target.getWorld();
        if (world == null) {
            return false;
        }
        Location loc = target.getLocation();
        if (!world.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
            return false;
        }
        // Clean up any previous active capture so repeated /skinwalker calls always work cleanly.
        if (this.activeEntity != null || this.capturedPlayerUuid != null) {
            cleanupAll();
        }
        return beginCapture(target, world, false);
    }

    /**
     * Immediately releases {@code target} (or the currently captured player when {@code target} is
     * {@code null}). Null-safe when no SkinWalker entity is active.
     */
    public boolean forceRelease(Player target) {
        return forceRelease(target, true);
    }

    private boolean forceRelease(Player target, boolean playReleaseSound) {
        UUID targetUuid = target != null ? target.getUniqueId() : this.capturedPlayerUuid;
        if (targetUuid == null) {
            if (this.activeEntity != null) {
                discardActiveEntity();
            }
            restoreAlteredLights();
            this.prevRevealTargetUuid = null;
            return false;
        }

        boolean wasCaptured = isPlayerCaptured(targetUuid) || targetUuid.equals(this.capturedPlayerUuid);
        Player resolved = target != null ? target : Bukkit.getPlayer(targetUuid);
        if (!wasCaptured) {
            return false;
        }

        boolean shouldRestore;
        synchronized (this.capturedState) {
            shouldRestore = this.capturedState.hasBeenCaptured() && !this.releaseDispatched;
        }
        if (shouldRestore) {
            restoreCapturedPlayer(resolved, targetUuid, playReleaseSound, false);
        } else if (resolved != null && resolved.isOnline()) {
            pushOverlay(resolved, SkinWalkerState.OVERLAY_NONE);
        }
        discardActiveEntity();
        restoreAlteredLights();
        synchronized (this.capturedState) {
            this.capturedState.clear();
        }
        this.capturedPlayerUuid = null;
        this.prevRevealTargetUuid = null;
        this.releaseDispatched = false;
        this.lastPushedOverlay = SkinWalkerState.OVERLAY_NONE;
        this.state.reset();
        return true;
    }

    public boolean isPlayerCaptured(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        UUID current = this.capturedPlayerUuid;
        if (!playerId.equals(current)) {
            return false;
        }
        synchronized (this.capturedState) {
            return this.capturedState.hasBeenCaptured();
        }
    }

    /**
     * Returns the live SkinWalker world position while actively chasing in true form on
     * {@code level}, for {@link AmbienceScheduler#TRACK_SKINWALKER_CHASE}.
     */
    public AmbienceScheduler.Vec3 getActiveChasePosition(BackroomsLevelId level) {
        if (level != BackroomsLevelId.LEVEL0) {
            return null;
        }
        Husk entity = this.activeEntity;
        if (entity == null || !entity.isValid() || entity.isDead()) {
            return null;
        }
        if (!this.state.isTrueForm() || !this.state.isChasing()) {
            return null;
        }
        Location loc = entity.getLocation();
        return new AmbienceScheduler.Vec3(loc.getX(), loc.getY(), loc.getZ());
    }

    public boolean isDone() {
        return this.done;
    }

    public void setDone(boolean done) {
        this.done = done;
    }

    public Husk getActiveEntity() {
        return this.activeEntity;
    }

    public SkinWalkerState getState() {
        return this.state;
    }

    public void tickAll() {
        // 1. Automatic Level 0 capture scanner when idle.
        if (this.activeEntity == null && !this.state.isBeginRelease()) {
            tickCaptureScanner();
            return;
        }

        UUID capturedUuid = this.capturedPlayerUuid;
        Player capturedPlayer = capturedUuid != null ? Bukkit.getPlayer(capturedUuid) : null;

        // 2. Jumpscare overlay & taunt ticks for captured player.
        if (capturedPlayer != null && capturedPlayer.isOnline()
                && !(this.state.isBeginRelease() && this.releaseDispatched)) {
            tickCapturedPlayer(capturedPlayer);
        }

        // 3. Keep spectator camera locked on the entity until release executes.
        Husk entity = this.activeEntity;
        if (entity != null && entity.isValid() && !entity.isDead()) {
            if (!this.state.isBeginRelease() && capturedPlayer != null
                    && capturedPlayer.isOnline() && !capturedPlayer.isDead()) {
                if (capturedPlayer.getGameMode() != GameMode.SPECTATOR) {
                    capturedPlayer.setGameMode(GameMode.SPECTATOR);
                }
                if (capturedPlayer.getSpectatorTarget() != entity) {
                    capturedPlayer.setSpectatorTarget(entity);
                }
            }
        } else if (!this.state.isBeginRelease() && entity != null) {
            // Active entity disappeared unexpectedly — trigger clean release immediately.
            forceRelease(capturedPlayer);
            return;
        }

        // 4. Advance release timeline if active.
        if (this.state.isBeginRelease()) {
            tickRelease(entity, capturedPlayer, capturedUuid);
            return;
        }

        if (entity == null || !entity.isValid() || entity.isDead()) {
            return;
        }

        // 5. Disguise phase: age, look suspicion, reveal trigger.
        if (!this.state.isTrueForm() && !this.state.isBeginReveal()) {
            this.state.tickDisguiseAge();
            updateLookAtSuspicion(entity);
        }

        // 6. Reveal sequence (t=0..220).
        boolean revealedThisTick = false;
        if (this.state.isBeginReveal()) {
            revealedThisTick = tickReveal(entity);
        }

        // 7. True-form auto-release timer (1200t); skip the exact t=220 transition tick.
        if (!revealedThisTick && this.state.isTrueForm() && !this.state.isBeginRelease()) {
            this.state.tickTrueFormAge();
        }

        // 8. Tick Paper AI & 4-leg IK controller.
        if (this.activeAi != null && entity.isValid() && !entity.isDead()) {
            this.activeAi.tick();
        }
    }

    private void tickCaptureScanner() {
        if (this.done) {
            return;
        }
        World level0 = resolveLevelWorld(BackroomsLevelId.LEVEL0);
        if (level0 == null) {
            return;
        }
        List<Player> players = level0.getPlayers();
        if (players.isEmpty()) {
            return;
        }

        int intercomCount = this.eventScheduler != null ? this.eventScheduler.getIntercomCount() : 0;
        TheBackConfig cfg = this.configSupplier != null ? this.configSupplier.get() : null;
        int requireMinPlayers = cfg != null ? cfg.entities().skinWalker().requireMinPlayers() : 2;
        boolean captureWithoutSvc = cfg == null || cfg.entities().skinWalker().captureWithoutSvc();
        boolean svcAvailable = this.svcBridge.isAvailable();

        List<SkinWalkerState.CaptureCandidate> candidates = new ArrayList<>(players.size());
        for (Player player : players) {
            Location loc = player.getLocation();
            Location eye = player.getEyeLocation();
            Vector dir = eye.getDirection();
            GameMode mode = player.getGameMode();
            boolean spectOrCreative = mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR;
            UUID uuid = player.getUniqueId();
            boolean speaking = svcAvailable && this.svcBridge.isSpeaking(uuid);
            double speakingTime = svcAvailable ? this.svcBridge.getSpeakingTime(uuid) : 0.0;
            candidates.add(new SkinWalkerState.CaptureCandidate(
                    uuid,
                    loc.getX(), loc.getY(), loc.getZ(),
                    eye.getX(), eye.getY(), eye.getZ(),
                    dir.getX(), dir.getY(), dir.getZ(),
                    spectOrCreative,
                    !player.isDead() && player.isOnline(),
                    speaking,
                    speakingTime
            ));
        }

        SkinWalkerState.LosChecker losChecker = (ax, ay, az, bx, by, bz) -> hasBlockLos(level0, ax, ay, az, bx, by, bz);
        Optional<UUID> picked = SkinWalkerState.selectCaptureTarget(
                candidates,
                intercomCount,
                players.size(),
                requireMinPlayers,
                this.done,
                svcAvailable,
                captureWithoutSvc,
                losChecker,
                this.random
        );
        if (picked.isEmpty()) {
            return;
        }
        Player target = Bukkit.getPlayer(picked.get());
        if (target != null && target.isOnline()) {
            beginCapture(target, level0, true);
        }
    }

    private boolean beginCapture(Player target, World world, boolean markDone) {
        Location spawnLoc = target.getLocation().clone();
        int chunkX = spawnLoc.getBlockX() >> 4;
        int chunkZ = spawnLoc.getBlockZ() >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return false;
        }

        Husk husk = world.spawn(spawnLoc, Husk.class);
        husk.setVelocity(target.getVelocity());

        UUID targetUuid = target.getUniqueId();
        SkinWalkerRig rig = createRig(husk, target, targetUuid);
        if (rig == SkinWalkerRig.NOOP) {
            if (husk.isValid()) {
                husk.remove();
            }
            this.logger.warning("BetterModel unavailable or SkinWalker rig failed to attach; capture aborted");
            return false;
        }
        this.state.resetForNewCapture(targetUuid, Math.max(1, world.getPlayers().size()));
        this.activeEntity = husk;
        this.activeAi = new SkinWalkerAi(husk, this.state, rig, this.visibilityTracker, this.svcBridge, this.random);
        this.capturedPlayerUuid = targetUuid;
        this.prevRevealTargetUuid = null;
        this.prevGameMode = target.getGameMode();
        this.releaseDispatched = false;
        if (markDone) {
            this.done = true;
        }

        synchronized (this.capturedState) {
            this.capturedState.beginCapture(targetUuid, System.currentTimeMillis());
        }
        pushOverlay(target, SkinWalkerState.OVERLAY_JUMPSCARE_BLACK);

        this.svcBridge.setMuted(targetUuid, SvcBridge.MuteReason.SKINWALKER, true);
        target.getPersistentDataContainer().set(PREV_GAMEMODE_KEY, PersistentDataType.STRING, this.prevGameMode.name());
        target.setGameMode(GameMode.SPECTATOR);
        target.setSpectatorTarget(husk);
        return true;
    }

    private void tickCapturedPlayer(Player player) {
        SkinWalkerState.JumpscareStep js;
        Optional<SkinWalkerState.FlavorMessage> taunt;
        synchronized (this.capturedState) {
            js = this.capturedState.evaluateJumpscare(System.currentTimeMillis());
            taunt = this.capturedState.tickTaunt();
        }

        if (js.playJumpscareSound()) {
            player.stopAllSounds();
            player.playSound(player.getLocation(), SkinWalkerState.SOUND_JUMPSCARE, SoundCategory.MASTER, 1.0f, 1.0f);
        }
        if (js.overlayState() != this.lastPushedOverlay) {
            pushOverlay(player, js.overlayState());
        }
        taunt.ifPresent(msg -> sendFlavorMessage(player, msg));
    }

    private void updateLookAtSuspicion(Husk entity) {
        World world = entity.getWorld();
        Location origin = entity.getLocation();
        BoundingBox box = new BoundingBox(
                origin.getX() - SkinWalkerState.LOOK_BOX_HALF_EXTENT,
                origin.getY() - SkinWalkerState.LOOK_BOX_HALF_EXTENT,
                origin.getZ() - SkinWalkerState.LOOK_BOX_HALF_EXTENT,
                origin.getX() + SkinWalkerState.LOOK_BOX_HALF_EXTENT,
                origin.getY() + SkinWalkerState.LOOK_BOX_HALF_EXTENT,
                origin.getZ() + SkinWalkerState.LOOK_BOX_HALF_EXTENT
        );

        UUID captured = this.capturedPlayerUuid;
        for (Player player : world.getPlayers()) {
            UUID uuid = player.getUniqueId();
            if (uuid.equals(captured) || player.isDead()) {
                this.state.resetLookDelay(uuid);
                continue;
            }
            if (!box.contains(player.getLocation().toVector())) {
                this.state.resetLookDelay(uuid);
                continue;
            }
            boolean targetingEntity = isLookingAtEntity(world, player, entity, SkinWalkerState.LOOK_CROSSHAIR_RANGE);
            this.state.tickLookSuspicion(uuid, targetingEntity);
        }
    }

    private static boolean isLookingAtEntity(World world, Player player, Entity target, double maxDist) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        if (dir.lengthSquared() < 1.0e-8) {
            return false;
        }
        RayTraceResult hit = world.rayTrace(
                eye,
                dir,
                maxDist,
                FluidCollisionMode.NEVER,
                true,
                0.15,
                e -> e.getUniqueId().equals(target.getUniqueId())
        );
        return hit != null && hit.getHitEntity() != null
                && hit.getHitEntity().getUniqueId().equals(target.getUniqueId());
    }

    private boolean tickReveal(Husk entity) {
        if (this.prevRevealTargetUuid == null && entity.getTarget() instanceof Player prevTarget) {
            this.prevRevealTargetUuid = prevTarget.getUniqueId();
        }
        SkinWalkerState.RevealStep step = this.state.stepReveal();
        if (this.activeAi != null) {
            this.activeAi.stopNavigation();
        }
        entity.setTarget(null);

        if (step.playTransition() && this.activeAi != null) {
            this.activeAi.getRig().playTransitionAnimation();
        }
        if (step.soundKey() != null) {
            entity.getWorld().playSound(
                    entity.getLocation(),
                    step.soundKey(),
                    SoundCategory.HOSTILE,
                    step.soundVolume(),
                    step.soundPitch()
            );
        }
        applyLightDirective(entity.getWorld(), step.lightDirective());
        if (step.turnOffFlashlights()) {
            turnOffAllFlashlights(entity.getWorld());
        }
        if (step.completeReveal()) {
            if (this.activeAi != null) {
                this.activeAi.getRig().switchToTrueForm(entity);
                Player chaseTarget = resolvePrevRevealTarget(entity);
                if (chaseTarget == null) {
                    chaseTarget = findFarthestVisibleChaseTarget(entity);
                }
                if (chaseTarget != null) {
                    this.activeAi.beginTargeting(chaseTarget);
                }
            }
            return true;
        }
        return false;
    }

    private Player resolvePrevRevealTarget(Husk entity) {
        UUID saved = this.prevRevealTargetUuid;
        this.prevRevealTargetUuid = null;
        if (saved == null || saved.equals(this.capturedPlayerUuid)) {
            return null;
        }
        Player prev = Bukkit.getPlayer(saved);
        if (prev == null || !prev.isOnline() || prev.isDead()) {
            return null;
        }
        GameMode mode = prev.getGameMode();
        boolean targetable = mode != GameMode.CREATIVE && mode != GameMode.SPECTATOR;
        boolean sameWorld = entity.getWorld().equals(prev.getWorld());
        double distSq = sameWorld ? entity.getLocation().distanceSquared(prev.getLocation()) : Double.POSITIVE_INFINITY;
        if (!isSavedRevealTargetValid(sameWorld, targetable, false, distSq)) {
            return null;
        }
        return prev;
    }

    static boolean isSavedRevealTargetValid(
            boolean sameWorld,
            boolean targetable,
            boolean isCapturedPlayer,
            double distSq
    ) {
        double maxDistSq = SkinWalkerAi.FINAL_TARGET_RANGE * SkinWalkerAi.FINAL_TARGET_RANGE;
        return sameWorld && targetable && !isCapturedPlayer && Double.isFinite(distSq) && distSq <= maxDistSq;
    }

    private void tickRelease(Husk entity, Player capturedPlayer, UUID capturedUuid) {
        SkinWalkerState.ReleaseStep step = this.state.stepRelease();
        World entityWorld = entity != null ? entity.getWorld() : null;
        applyLightDirective(entityWorld, step.lightDirective());

        if (step.executeRelease() && !this.releaseDispatched) {
            this.releaseDispatched = true;
            synchronized (this.capturedState) {
                this.capturedState.markBeingReleased(true);
            }
            if (capturedUuid != null) {
                // Keep blackScreen overlay (overlayState=1) active through t=80..104 matching upstream WorldEvents.
                restoreCapturedPlayer(capturedPlayer, capturedUuid, true, true);
            }
            World world = entityWorld != null ? entityWorld : resolveLevelWorld(BackroomsLevelId.LEVEL0);
            if (world != null) {
                turnOffAllFlashlights(world);
            }
            discardActiveEntity();
        }

        if (step.completeRelease()) {
            if (capturedPlayer != null && capturedPlayer.isOnline()) {
                pushOverlay(capturedPlayer, SkinWalkerState.OVERLAY_NONE);
            }
            restoreAlteredLights();
            synchronized (this.capturedState) {
                this.capturedState.clear();
            }
            this.capturedPlayerUuid = null;
            this.prevRevealTargetUuid = null;
            this.releaseDispatched = false;
            this.lastPushedOverlay = SkinWalkerState.OVERLAY_NONE;
        }
    }

    private void applyLightDirective(World entityWorld, SkinWalkerState.LightDirective directive) {
        if (this.flickerEngine == null || directive == SkinWalkerState.LightDirective.NONE) {
            return;
        }
        if (directive == SkinWalkerState.LightDirective.ON) {
            restoreAlteredLights();
            return;
        }
        BackroomsLevelId level = this.alteredLightLevel != null
                ? this.alteredLightLevel
                : BackroomsLevelId.byWorld(entityWorld).orElse(null);
        if (!isLitBackroomsLevel(level)) {
            return;
        }
        LightState current = this.flickerEngine.getLightState(level);
        LightState next = computeDirectiveLightState(current, directive, this.alteredLightState);
        if (next != null) {
            this.flickerEngine.setLightState(level, next);
            this.alteredLightLevel = level;
            this.alteredLightState = next;
        }
    }

    private void restoreAlteredLights() {
        BackroomsLevelId level = this.alteredLightLevel;
        LightState written = this.alteredLightState;
        this.alteredLightLevel = null;
        this.alteredLightState = null;
        if (level != null && this.flickerEngine != null) {
            LightState current = this.flickerEngine.getLightState(level);
            if (shouldRestoreAlteredLight(current, written)) {
                this.flickerEngine.setLightState(level, LightState.ON);
            }
        }
    }

    /**
     * Computes the new {@link LightState} for a SkinWalker lighting directive without overwriting
     * an independent {@link LightState#BLACKOUT} event or resetting a level SkinWalker does not
     * currently own. Returns {@code null} when no write should be performed.
     */
    static LightState computeDirectiveLightState(
            LightState currentState,
            SkinWalkerState.LightDirective directive,
            LightState lastWrittenBySkinWalker
    ) {
        if (directive == null || directive == SkinWalkerState.LightDirective.NONE) {
            return null;
        }
        if (currentState == LightState.BLACKOUT) {
            return null;
        }
        return switch (directive) {
            case FLICKER -> LightState.FLICKER;
            case OFF -> LightState.OFF;
            case ON -> shouldRestoreAlteredLight(currentState, lastWrittenBySkinWalker) ? LightState.ON : null;
            default -> null;
        };
    }

    static boolean shouldRestoreAlteredLight(LightState currentState, LightState lastWrittenBySkinWalker) {
        return lastWrittenBySkinWalker != null && currentState == lastWrittenBySkinWalker;
    }

    private static boolean isLitBackroomsLevel(BackroomsLevelId level) {
        return level != null && level.isBackrooms() && !level.hasVanillaLighting();
    }

    static World resolveLevelWorld(BackroomsLevelId level) {
        if (level == null) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(level.worldKey());
        if (key != null) {
            World byKey = Bukkit.getWorld(key);
            if (byKey != null) {
                return byKey;
            }
        }
        return Bukkit.getWorld(level.bukkitWorldName());
    }

    private void turnOffAllFlashlights(World world) {
        if (this.flashlightManager != null && world != null) {
            this.flashlightManager.forceAllOff(world);
        }
    }

    private void restoreCapturedPlayer(Player player, UUID uuid, boolean playReleaseSound, boolean keepBlackScreen) {
        this.svcBridge.setMuted(uuid, SvcBridge.MuteReason.SKINWALKER, false);
        if (player == null || !player.isOnline()) {
            return;
        }
        pushOverlay(player, keepBlackScreen ? SkinWalkerState.OVERLAY_BLACK_SCREEN : SkinWalkerState.OVERLAY_NONE);
        if (player.getSpectatorTarget() != null) {
            this.restoringCamera = true;
            try {
                player.setSpectatorTarget(null);
            } finally {
                this.restoringCamera = false;
            }
        }
        GameMode restoreMode = this.prevGameMode != null ? this.prevGameMode : GameMode.SURVIVAL;
        player.getPersistentDataContainer().remove(PREV_GAMEMODE_KEY);
        player.setGameMode(restoreMode);
        if (playReleaseSound) {
            player.playSound(player.getLocation(), SkinWalkerState.SOUND_RELEASE, SoundCategory.MASTER, 1.0f, 1.0f);
        }
    }

    private void discardActiveEntity() {
        SkinWalkerAi ai = this.activeAi;
        this.activeAi = null;
        if (ai != null) {
            try {
                ai.close();
            } catch (RuntimeException ex) {
                this.logger.log(Level.WARNING, "Failed to close SkinWalker AI/rig cleanly.", ex);
            }
        }
        Husk entity = this.activeEntity;
        this.activeEntity = null;
        if (entity != null) {
            this.svcBridge.stopChannel(entity.getUniqueId());
            if (entity.isValid()) {
                entity.remove();
            }
        }
    }

    private void pushOverlay(Player player, int overlayState) {
        this.lastPushedOverlay = overlayState;
        if (player == null || !player.isOnline()) {
            return;
        }
        if (this.shaderChannel != null) {
            this.shaderChannel.update(player, s -> s.overlayState(overlayState));
        }
        switch (overlayState) {
            case SkinWalkerState.OVERLAY_BLACK_SCREEN, SkinWalkerState.OVERLAY_JUMPSCARE_BLACK -> player.showTitle(
                    Title.title(JUMPSCARE_BLACK_TITLE, Component.empty(), JUMPSCARE_TITLE_TIMES));
            case SkinWalkerState.OVERLAY_CREEPY_FACE_1 -> player.showTitle(
                    Title.title(CREEPY_FACE_1_TITLE, Component.empty(), JUMPSCARE_TITLE_TIMES));
            case SkinWalkerState.OVERLAY_CREEPY_FACE_2 -> player.showTitle(
                    Title.title(CREEPY_FACE_2_TITLE, Component.empty(), JUMPSCARE_TITLE_TIMES));
            default -> player.clearTitle();
        }
    }

    private Player findFarthestVisibleChaseTarget(Husk entity) {
        Location origin = entity.getLocation();
        double maxDistSq = SkinWalkerAi.FINAL_TARGET_RANGE * SkinWalkerAi.FINAL_TARGET_RANGE;
        double bestDistSq = -1.0;
        Player best = null;
        for (Player player : entity.getWorld().getPlayers()) {
            if (player.isDead() || player.getUniqueId().equals(this.capturedPlayerUuid)) {
                continue;
            }
            GameMode mode = player.getGameMode();
            if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) {
                continue;
            }
            double distSq = player.getLocation().distanceSquared(origin);
            if (distSq <= maxDistSq && distSq > bestDistSq && entity.hasLineOfSight(player)) {
                bestDistSq = distSq;
                best = player;
            }
        }
        return best;
    }

    private SkinWalkerRig createRig(Entity carrier, Player capturedPlayer, UUID capturedUuid) {
        if (!Bukkit.getPluginManager().isPluginEnabled(BETTER_MODEL_PLUGIN)) {
            return SkinWalkerRig.NOOP;
        }
        try {
            return SkinWalkerBetterModelRig.create(carrier, capturedPlayer, capturedUuid);
        } catch (LinkageError | RuntimeException ex) {
            this.logger.log(Level.WARNING, "Failed to bind BetterModel rig for SkinWalker; continuing with NOOP rig.", ex);
            return SkinWalkerRig.NOOP;
        }
    }

    private static boolean hasBlockLos(World world, double ax, double ay, double az, double bx, double by, double bz) {
        double dx = bx - ax;
        double dy = by - ay;
        double dz = bz - az;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 1.0e-5) {
            return true;
        }
        RayTraceResult hit = world.rayTraceBlocks(
                new Location(world, ax, ay, az),
                new Vector(dx / dist, dy / dist, dz / dist),
                dist,
                FluidCollisionMode.NEVER,
                true
        );
        return hit == null;
    }

    private static void sendFlavorMessage(Player player, SkinWalkerState.FlavorMessage msg) {
        Component component = Component.text(msg.primaryText(), toNamedColor(msg.primaryColor()));
        if (msg.secondaryText() != null && msg.secondaryColor() != null) {
            component = component.append(Component.text(msg.secondaryText(), toNamedColor(msg.secondaryColor())));
        }
        player.sendMessage(component);
    }

    private static NamedTextColor toNamedColor(SkinWalkerState.TextColor color) {
        return switch (color) {
            case WHITE -> NamedTextColor.WHITE;
            case RED -> NamedTextColor.RED;
            case GOLD -> NamedTextColor.GOLD;
        };
    }

    private boolean isActiveCarrier(Entity entity) {
        Husk current = this.activeEntity;
        return current != null && entity != null && current.getUniqueId().equals(entity.getUniqueId());
    }

    private void recordAttemptAndSend(Player player, SkinWalkerState.AttemptType type) {
        UUID playerId = player.getUniqueId();
        Optional<SkinWalkerState.FlavorMessage> msg;
        synchronized (this.capturedState) {
            if (!playerId.equals(this.capturedState.getPlayerId()) || !this.capturedState.hasBeenCaptured()) {
                return;
            }
            msg = this.capturedState.recordAttempt(type);
        }
        msg.ifPresent(m -> sendFlavorMessage(player, m));
    }

    // ---- Events ----

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!isActiveCarrier(event.getEntity())) {
            return;
        }
        if (this.state.isTrueForm() || this.state.isBeginReveal()) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof Husk husk && husk.getHealth() - event.getFinalDamage() < 1.0) {
            event.setDamage(0.0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!isActiveCarrier(event.getEntity())) {
            return;
        }
        if (!this.state.isTrueForm() && !this.state.isBeginReveal() && event.getDamager() instanceof Player) {
            this.state.addHitSuspicion();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityDeath(EntityDeathEvent event) {
        Entity dead = event.getEntity();
        if (isActiveCarrier(dead)) {
            if (!this.state.isBeginRelease()) {
                this.state.setBeginRelease(true);
            }
            return;
        }
        if (dead instanceof Player victim) {
            if (victim.getUniqueId().equals(this.capturedPlayerUuid)) {
                forceRelease(victim, false);
                return;
            }
            if (this.activeEntity != null && this.state.isTrueForm()) {
                Player killer = victim.getKiller();
                if (killer == null && victim.getLastDamageCause() instanceof EntityDamageByEntityEvent byEntity
                        && isActiveCarrier(byEntity.getDamager())) {
                    this.state.setBeginRelease(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        Optional<SkinWalkerState.FlavorMessage> msg;
        synchronized (this.capturedState) {
            if (!playerId.equals(this.capturedState.getPlayerId()) || !this.capturedState.hasBeenCaptured()) {
                return;
            }
            event.setCancelled(true);
            msg = this.capturedState.recordAttempt(SkinWalkerState.AttemptType.CHAT);
        }
        msg.ifPresent(m -> sendFlavorMessage(player, m));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!isPlayerCaptured(player.getUniqueId())) {
            return;
        }
        if (SkinWalkerState.isCommandAllowedWhileCaptured(event.getMessage())) {
            return;
        }
        event.setCancelled(true);
        recordAttemptAndSend(player, SkinWalkerState.AttemptType.LEAVE);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStopSpectating(PlayerStopSpectatingEntityEvent event) {
        if (this.restoringCamera) {
            return;
        }
        Player player = event.getPlayer();
        if (!isPlayerCaptured(player.getUniqueId()) || this.state.isBeginRelease() || player.isDead()) {
            return;
        }
        event.setCancelled(true);
        Husk entity = this.activeEntity;
        if (entity != null && entity.isValid() && !entity.isDead()) {
            player.setSpectatorTarget(entity);
        }
        recordAttemptAndSend(player, SkinWalkerState.AttemptType.LEAVE);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerInput(PlayerInputEvent event) {
        Player player = event.getPlayer();
        if (!isPlayerCaptured(player.getUniqueId())) {
            return;
        }
        Input input = event.getInput();
        if (input != null && (input.isForward() || input.isBackward() || input.isLeft()
                || input.isRight() || input.isJump() || input.isSneak())) {
            recordAttemptAndSend(player, SkinWalkerState.AttemptType.MOVE);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHandItems(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (!isPlayerCaptured(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        recordAttemptAndSend(player, SkinWalkerState.AttemptType.INVENTORY);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (!isPlayerCaptured(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        recordAttemptAndSend(player, SkinWalkerState.AttemptType.INVENTORY);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemHeld(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        if (!isPlayerCaptured(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        recordAttemptAndSend(player, SkinWalkerState.AttemptType.INVENTORY);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.getUniqueId().equals(this.capturedPlayerUuid)) {
            return;
        }
        PersistentDataContainer pdc = player.getPersistentDataContainer();
        String savedModeName = pdc.get(PREV_GAMEMODE_KEY, PersistentDataType.STRING);
        if (savedModeName == null) {
            return;
        }
        GameMode restoreMode;
        try {
            restoreMode = GameMode.valueOf(savedModeName);
        } catch (IllegalArgumentException ex) {
            restoreMode = GameMode.SURVIVAL;
        }
        if (player.getSpectatorTarget() != null) {
            this.restoringCamera = true;
            try {
                player.setSpectatorTarget(null);
            } finally {
                this.restoringCamera = false;
            }
        }
        player.setGameMode(restoreMode);
        pdc.remove(PREV_GAMEMODE_KEY);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player.getUniqueId().equals(this.capturedPlayerUuid)) {
            forceRelease(player, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldUnload(WorldUnloadEvent event) {
        Husk entity = this.activeEntity;
        if (entity != null && event.getWorld().equals(entity.getWorld())) {
            cleanupAll();
        }
    }
}
