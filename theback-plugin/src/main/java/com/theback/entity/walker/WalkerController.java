package com.theback.entity.walker;

import com.theback.entity.ik.BendReachingIKChain;
import com.theback.entity.ik.BoneTransformMath;
import com.theback.entity.ik.ServerLimb;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Server-side lifecycle and 20 TPS procedural animation controller for Walker entities.
 *
 * <p>Uses a lightweight invisible, non-persistent, marker {@link ArmorStand} anchor (never a
 * {@code Mob}) and drives 6 {@link BendReachingIKChain}s + 6 {@link ServerLimb}s via
 * {@link WalkerPhysics}. BetterModel is accessed strictly through {@link WalkerBetterModelRig}
 * when {@code Bukkit.getPluginManager().isPluginEnabled("BetterModel")} returns {@code true}.
 */
public final class WalkerController implements Listener {
    public static final String BETTER_MODEL_PLUGIN = "BetterModel";
    public static final String FOOTSTEP_SOUND = "theback:walker_footstep";
    public static final float FOOTSTEP_VOLUME = 10.0f;
    public static final float FOOTSTEP_PITCH = 1.0f;
    public static final float ANCHOR_YAW = 0.0f;
    public static final float ANCHOR_PITCH = 0.0f;

    private static final double FOLLOW_DISTANCE_SQ = WalkerPhysics.FOLLOW_DISTANCE * WalkerPhysics.FOLLOW_DISTANCE;
    private static final double RAYCAST_EPSILON = 1.0e-6;
    private static final double SCALE = 1.0;

    private final Logger logger;
    private final Map<UUID, ActiveWalker> walkers = new ConcurrentHashMap<>();
    private BukkitTask tickTask;
    private boolean registered;

    private static final class ActiveWalker {
        final UUID id;
        final ArmorStand anchor;
        final WalkerPhysics physics;
        final WalkerRig rig;
        final List<ServerLimb> limbs;
        final List<BendReachingIKChain> chains;
        final boolean[] limbInitialized;
        final Vector3d lastEntityPos = new Vector3d();
        boolean hasLastPos;
        int standStillCounter;
        boolean walking;

        ActiveWalker(UUID id, ArmorStand anchor, WalkerPhysics physics, WalkerRig rig) {
            this.id = id;
            this.anchor = anchor;
            this.physics = physics;
            this.rig = rig;
            this.limbs = new ArrayList<>(WalkerPhysics.LEG_COUNT);
            this.chains = new ArrayList<>(WalkerPhysics.LEG_COUNT);
            this.limbInitialized = new boolean[WalkerPhysics.LEG_COUNT];

            for (int i = 0; i < WalkerPhysics.LEG_COUNT; i++) {
                Vector3d restOffset = WalkerPhysics.getLegRestOffset(i);
                double[] segLengths = WalkerPhysics.getLegSegmentLengths(i);
                BendReachingIKChain chain = new BendReachingIKChain(segLengths);
                ServerLimb limb = new ServerLimb(restOffset, null);
                limb.setOnStep(() -> {
                    World world = anchor.getWorld();
                    if (world == null) {
                        return;
                    }
                    Vector3d footPos = limb.getPos();
                    Location soundLoc = new Location(world, footPos.x, footPos.y, footPos.z);
                    world.playSound(soundLoc, FOOTSTEP_SOUND, SoundCategory.HOSTILE, FOOTSTEP_VOLUME, FOOTSTEP_PITCH);
                });
                this.chains.add(chain);
                this.limbs.add(limb);
            }
        }

        void closeAndRemove() {
            try {
                this.rig.close();
            } finally {
                if (this.anchor.isValid()) {
                    this.anchor.remove();
                }
            }
        }
    }

    public WalkerController(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Registers event listeners and starts the 20 TPS Walker update loop.
     */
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

    /**
     * Stops ticking, unregisters event listeners, and removes all active Walkers.
     */
    public void stop() {
        if (this.tickTask != null) {
            this.tickTask.cancel();
            this.tickTask = null;
        }
        if (this.registered) {
            HandlerList.unregisterAll(this);
            this.registered = false;
        }
        this.cleanupAll();
    }

    /**
     * Summons a new Walker at {@code location}.
     *
     * @return the anchor entity UUID, or {@code null} if {@code location} has no world or its chunk is unloaded
     */
    public UUID summon(Location location) {
        if (location == null) {
            return null;
        }
        World world = location.getWorld();
        if (world == null) {
            return null;
        }
        int chunkX = location.getBlockX() >> 4;
        int chunkZ = location.getBlockZ() >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return null;
        }

        Location spawnLoc = new Location(world, location.getX(), location.getY(), location.getZ(), ANCHOR_YAW, ANCHOR_PITCH);
        ArmorStand anchor = world.spawn(spawnLoc, ArmorStand.class, stand -> {
            stand.setGravity(false);
            stand.setMarker(true);
            stand.setCollidable(false);
            stand.setInvulnerable(true);
            stand.setVisible(false);
            stand.setSilent(true);
            stand.setPersistent(false);
        });

        WalkerRig rig = createRig(anchor);
        WalkerPhysics physics = new WalkerPhysics();
        UUID id = anchor.getUniqueId();
        this.walkers.put(id, new ActiveWalker(id, anchor, physics, rig));
        return id;
    }

    /**
     * Advances all active Walkers by one server tick.
     */
    public void tickAll() {
        Iterator<Map.Entry<UUID, ActiveWalker>> it = this.walkers.entrySet().iterator();
        while (it.hasNext()) {
            ActiveWalker walker = it.next().getValue();
            if (!walker.anchor.isValid() || walker.anchor.isDead()) {
                it.remove();
                walker.rig.close();
                continue;
            }
            World world = walker.anchor.getWorld();
            Location loc = walker.anchor.getLocation();
            int chunkX = loc.getBlockX() >> 4;
            int chunkZ = loc.getBlockZ() >> 4;
            if (world == null || !world.isChunkLoaded(chunkX, chunkZ)) {
                it.remove();
                walker.closeAndRemove();
                continue;
            }
            this.tickWalker(walker, world, loc);
        }
    }

    private void tickWalker(ActiveWalker walker, World world, Location loc) {
        Vector3d pos = new Vector3d(loc.getX(), loc.getY(), loc.getZ());
        WalkerPhysics.RaycastProbe probe = (start, end) -> raycastWorld(world, start, end);

        Player target = findClosestBoneHolder(world, loc);
        walker.walking = false;
        if (target != null) {
            walker.walking = true;
            Location targetLoc = target.getLocation();
            Vector3d targetPos = new Vector3d(targetLoc.getX(), targetLoc.getY(), targetLoc.getZ());
            Vector3d velocity = walker.physics.stepToward(pos, targetPos, probe);
            pos.add(velocity);

            if (Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z)) {
                int nextBlockX = (int) Math.floor(pos.x);
                int nextBlockZ = (int) Math.floor(pos.z);
                if (world.isChunkLoaded(nextBlockX >> 4, nextBlockZ >> 4)) {
                    // Keep anchor locked at yaw=0, pitch=0 so root and leg1..6 share a single
                    // unrotated entity frame with zero double-rotation or EntityBodyRotator lag.
                    Location nextLoc = new Location(world, pos.x, pos.y, pos.z, ANCHOR_YAW, ANCHOR_PITCH);
                    if (!walker.anchor.teleport(nextLoc)) {
                        pos.set(loc.getX(), loc.getY(), loc.getZ());
                    }
                } else {
                    pos.set(loc.getX(), loc.getY(), loc.getZ());
                }
            } else {
                pos.set(loc.getX(), loc.getY(), loc.getZ());
            }
        }

        boolean moved = false;
        if (walker.hasLastPos) {
            double dx = pos.x - walker.lastEntityPos.x;
            double dz = pos.z - walker.lastEntityPos.z;
            moved = Math.hypot(dx, dz) > WalkerPhysics.MAX_STANDING_STILL_DISTANCE;
        } else {
            walker.hasLastPos = true;
        }
        walker.lastEntityPos.set(pos);
        if (moved || walker.walking) {
            walker.standStillCounter = 0;
        } else if (walker.standStillCounter < WalkerPhysics.STAND_STILL_COUNTER) {
            walker.standStillCounter++;
        }
        double maxStepDist = maxStepDistance(walker.standStillCounter);
        double maxStepDistSq = maxStepDist * maxStepDist;

        Vector3d upDir = walker.physics.getUpDirection();
        float yawDeg = sanitizeFloat((float) walker.physics.getYawDeg());
        float pitchDeg = sanitizeFloat((float) walker.physics.getPitchDeg());
        float rollDeg = sanitizeFloat((float) walker.physics.getRollDeg());

        Quaternionf rootRot = WalkerPhysics.computeRootBoneQuaternion(yawDeg, pitchDeg, rollDeg);
        walker.rig.updateRoot(rootRot);

        for (int i = 0; i < WalkerPhysics.LEG_COUNT; i++) {
            ServerLimb limb = walker.limbs.get(i);
            BendReachingIKChain chain = walker.chains.get(i);

            chain.setUpDirection(upDir);
            limb.tick(walker.limbs, i, SCALE, chain.getMaxLength());

            Vector3d restOffset = limb.getBaseOffset();
            Vector3d rotatedStepOffset = walker.physics.computeRotatedLimbOffset(pos, restOffset, SCALE, walker.walking);
            Vector3d bestHit = walker.physics.findBestGroundHit(rotatedStepOffset, probe);

            if (!walker.limbInitialized[i]) {
                limb.set(bestHit);
                walker.limbInitialized[i] = true;
            } else if (bestHit.distanceSquared(limb.getTarget()) > maxStepDistSq) {
                limb.setTarget(bestHit);
            }

            Vector3d hipOffset = WalkerPhysics.getLegHipOffset(i);
            Vector3d baseWorldPos = walker.physics.computeRotatedLimbOffset(pos, hipOffset, SCALE, false);
            chain.solve(limb.getPos(), baseWorldPos);

            List<Vector3d> joints = chain.getJoints();
            for (int k = 0; k < joints.size() - 1; k++) {
                BoneTransformMath.BoneTransform transform = BoneTransformMath.computeBoneTransform(
                        joints.get(k),
                        joints.get(k + 1),
                        pos,
                        legTransformYawDeg()
                );
                walker.rig.updateLegSegment(i + 1, k + 1, transform.localPos(), transform.localRot());
            }
        }
    }

    /**
     * Returns the yaw passed to {@link BoneTransformMath#computeBoneTransform} for Walker leg
     * segments. Locked to {@link #ANCHOR_YAW} ({@code 0.0f}) because {@code EntityBodyRotator} is
     * locked at {@code 0.0f} and {@code root} carries the full 3D orientation quaternion.
     */
    static float legTransformYawDeg() {
        return ANCHOR_YAW;
    }

    /**
     * Returns the allowed foot-to-target drift before stepping: {@link WalkerPhysics#MAX_STEP_DISTANCE}
     * ({@code 2.0}) while moving, tightening to {@link WalkerPhysics#MAX_STANDING_STILL_DISTANCE}
     * ({@code 0.2}) once {@code standStillCounter >= WalkerPhysics.STAND_STILL_COUNTER} ({@code 20}).
     */
    static double maxStepDistance(int standStillCounter) {
        return standStillCounter >= WalkerPhysics.STAND_STILL_COUNTER
                ? WalkerPhysics.MAX_STANDING_STILL_DISTANCE
                : WalkerPhysics.MAX_STEP_DISTANCE;
    }

    private Player findClosestBoneHolder(World world, Location origin) {
        Player closest = null;
        double closestDistSq = FOLLOW_DISTANCE_SQ;
        for (Player player : world.getPlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR || player.isDead()) {
                continue;
            }
            if (player.getInventory().getItemInMainHand().getType() != Material.BONE) {
                continue;
            }
            double distSq = player.getLocation().distanceSquared(origin);
            if (distSq <= closestDistSq) {
                closestDistSq = distSq;
                closest = player;
            }
        }
        return closest;
    }

    private static Optional<Vector3d> raycastWorld(World world, Vector3d start, Vector3d end) {
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < RAYCAST_EPSILON || !Double.isFinite(len)) {
            return Optional.empty();
        }
        int startChunkX = ((int) Math.floor(start.x)) >> 4;
        int startChunkZ = ((int) Math.floor(start.z)) >> 4;
        int endChunkX = ((int) Math.floor(end.x)) >> 4;
        int endChunkZ = ((int) Math.floor(end.z)) >> 4;
        if (!world.isChunkLoaded(startChunkX, startChunkZ) || !world.isChunkLoaded(endChunkX, endChunkZ)) {
            return Optional.empty();
        }
        Location origin = new Location(world, start.x, start.y, start.z);
        Vector dir = new Vector(dx / len, dy / len, dz / len);
        RayTraceResult result = world.rayTraceBlocks(origin, dir, len, FluidCollisionMode.NEVER, true);
        if (result == null || result.getHitPosition() == null) {
            return Optional.empty();
        }
        Vector hit = result.getHitPosition();
        return Optional.of(new Vector3d(hit.getX(), hit.getY(), hit.getZ()));
    }

    private WalkerRig createRig(Entity carrier) {
        if (!Bukkit.getPluginManager().isPluginEnabled(BETTER_MODEL_PLUGIN)) {
            return WalkerRig.NOOP;
        }
        try {
            return WalkerBetterModelRig.create(carrier);
        } catch (LinkageError | RuntimeException ex) {
            this.logger.log(Level.WARNING, "Failed to bind BetterModel rig for Walker; continuing with NOOP rig.", ex);
            return WalkerRig.NOOP;
        }
    }

    /**
     * Closes rigs and removes all active Walkers across all worlds.
     */
    public void cleanupAll() {
        List<ActiveWalker> snapshot = new ArrayList<>(this.walkers.values());
        this.walkers.clear();
        for (ActiveWalker walker : snapshot) {
            try {
                walker.closeAndRemove();
            } catch (RuntimeException ex) {
                this.logger.log(Level.WARNING, "Failed to close Walker " + walker.id + " during cleanup.", ex);
            }
        }
    }

    /**
     * Closes rigs and removes all active Walkers belonging to {@code world}.
     */
    public void discardAllInWorld(World world) {
        if (world == null) {
            return;
        }
        UUID worldId = world.getUID();
        Iterator<Map.Entry<UUID, ActiveWalker>> it = this.walkers.entrySet().iterator();
        while (it.hasNext()) {
            ActiveWalker walker = it.next().getValue();
            World walkerWorld = walker.anchor.getWorld();
            if (walkerWorld != null && worldId.equals(walkerWorld.getUID())) {
                it.remove();
                try {
                    walker.closeAndRemove();
                } catch (RuntimeException ex) {
                    this.logger.log(Level.WARNING, "Failed to close Walker " + walker.id + " while discarding world " + world.getName(), ex);
                }
            }
        }
    }

    public int getActiveCount() {
        return this.walkers.size();
    }

    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        World world = event.getWorld();
        int chunkX = event.getChunk().getX();
        int chunkZ = event.getChunk().getZ();
        Iterator<Map.Entry<UUID, ActiveWalker>> it = this.walkers.entrySet().iterator();
        while (it.hasNext()) {
            ActiveWalker walker = it.next().getValue();
            Location loc = walker.anchor.getLocation();
            if (world.equals(loc.getWorld())
                    && (loc.getBlockX() >> 4) == chunkX
                    && (loc.getBlockZ() >> 4) == chunkZ) {
                it.remove();
                walker.closeAndRemove();
            }
        }
    }

    @EventHandler
    public void onWorldUnload(WorldUnloadEvent event) {
        this.discardAllInWorld(event.getWorld());
    }

    private static float sanitizeFloat(float value) {
        return Float.isFinite(value) ? value : 0.0f;
    }
}
