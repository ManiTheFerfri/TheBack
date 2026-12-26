package com.theback.entity.skinwalker;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.MobGoals;
import com.theback.compat.svc.SvcBridge;
import com.theback.entity.ik.BoneTransformMath;
import com.theback.entity.ik.ServerLimb;
import com.theback.entity.ik.TargetReachingIKChain;
import com.theback.mechanics.VisibilityTracker;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Paper {@link MobGoals} AI + 4-leg {@link TargetReachingIKChain} procedural animation controller
 * for the invisible, silent, no-burn {@link Husk} SkinWalker carrier.
 *
 * <p>Zero BetterModel or Simple Voice Chat imports; talks strictly to {@link SkinWalkerRig} and
 * {@link SvcBridge}.
 */
public final class SkinWalkerAi {
    public static final double REQUESTED_MAX_HEALTH = 10000.0;
    public static final double FOLLOW_RANGE = 1000.0;
    public static final double MOVEMENT_SPEED = 0.32;
    public static final double ATTACK_DAMAGE = 12.0;

    public static final double FINAL_TARGET_RANGE = 100.0;
    public static final int MAX_TIME_WITHOUT_VISIBILITY_TICKS = 100;
    public static final double DISGUISE_TARGET_RANGE = 1000.0;
    public static final double FOLLOW_RANGE_MAX = 200.0;
    public static final double FOLLOW_MIN_DIST = 5.0;
    public static final double FOLLOW_SPRINT_DIST = 15.0;
    public static final double ATTACK_SPEED = 1.15;
    public static final double LAST_KNOWN_SPEED = 1.0;
    public static final double WANDER_SPEED = 1.0;
    public static final double FOLLOW_SPEED = 1.0;
    public static final int NOTICE_DELAY_TICKS = 86; // 4300 ms
    public static final int IDLE_SOUND_CHANCE_DENOMINATOR = 30; // 1/30 per goal-tick
    public static final int IDLE_SOUND_COOLDOWN_TICKS = 60;

    public static final int LEG_COUNT = 4;
    public static final double[] LEG_SEGMENT_LENGTHS = {0.65, 0.9, 1.1, 0.9};
    public static final double IK_MAX_DIST = 1.5;
    public static final double IK_STEP_IN_FRONT = 1.0;
    public static final double IK_MAX_STANDING_STILL_DIST = 0.1;
    public static final int IK_STAND_STILL_COUNTER_MAX = 20;
    public static final double IK_RAY_UP = 3.0;
    public static final double IK_RAY_DOWN = 10.0;
    public static final double IK_SCALE = 1.0;
    public static final float TORSO_BOB_FACTOR = 0.2f;
    public static final float TRUE_FORM_HEAD_PITCH_OFFSET_DEG = 35.0f;

    private static final double[][] LEG_REST_OFFSETS = {
            {1.5, 0.0, 2.0},
            {-1.5, 0.0, 2.0},
            {1.5, 0.0, -2.0},
            {-1.5, 0.0, -2.0}
    };

    // Exact base_leg1..base_leg4 sockets from skin_walker_final.bbmodel rotated by body's -50 deg X
    // lean around [0, 22.7, -4] and converted via invertXZ() / 16.0 into BetterModel entity-local coords
    // (+X left, +Y up, +Z forward).
    private static final double[][] LEG_HIP_OFFSETS = {
            {0.125, 1.35381, -0.02186},
            {-0.125, 1.35381, -0.02186},
            {0.125, 1.15294, -0.26125},
            {-0.125, 1.15294, -0.26125}
    };

    private static final double ATTACK_RANGE_SQ = 2.6 * 2.6;
    private static final double RAYCAST_EPSILON = 1.0e-6;
    private static final double SVC_LOC_UPDATE_EPSILON_SQ = 1.0e-4;

    private final Husk carrier;
    private final SkinWalkerState state;
    private final SkinWalkerRig rig;
    private final VisibilityTracker visibilityTracker;
    private final SvcBridge svcBridge;
    private final RandomGenerator random;

    private final List<ServerLimb> limbs = new ArrayList<>(LEG_COUNT);
    private final List<TargetReachingIKChain> chains = new ArrayList<>(LEG_COUNT);
    private final boolean[] limbInitialized = new boolean[LEG_COUNT];
    private final Vector3d lastEntityPos = new Vector3d();
    private final Vector3d lastTorsoOffset = new Vector3d();
    private int standStillCounter;
    private boolean hasLastPos;

    private Location lastKnownTargetLocation;
    private Player followTarget;
    private Player pendingNoticeTarget;
    private int noticeCountdownTicks;
    private float bodyYawDeg;
    private boolean hasLastSvcLocation;
    private World lastSvcWorld;
    private double lastSvcX;
    private double lastSvcY;
    private double lastSvcZ;

    public SkinWalkerAi(
            Husk carrier,
            SkinWalkerState state,
            SkinWalkerRig rig,
            VisibilityTracker visibilityTracker,
            SvcBridge svcBridge,
            RandomGenerator random
    ) {
        this.carrier = Objects.requireNonNull(carrier, "carrier");
        this.state = Objects.requireNonNull(state, "state");
        this.rig = Objects.requireNonNull(rig, "rig");
        this.visibilityTracker = visibilityTracker;
        this.svcBridge = svcBridge != null ? svcBridge : SvcBridge.NOOP;
        this.random = Objects.requireNonNull(random, "random");

        configureCarrier(carrier);
        initIkChains();
        registerGoals();
        this.bodyYawDeg = carrier.getLocation().getYaw();
    }

    /**
     * Configures the invisible, silent, no-burn Husk carrier without calling {@code setAI(false)}.
     * Reads back the clamped {@link Attribute#MAX_HEALTH} value before {@code setHealth} so
     * Paper's {@code spigot.yml} {@code maxHealth} cap (default {@code 2048.0}) never throws.
     */
    public static void configureCarrier(Husk husk) {
        Objects.requireNonNull(husk, "husk");
        husk.setSilent(true);
        husk.setInvisible(true);
        husk.setPersistent(false);
        husk.setShouldBurnInDay(false);
        husk.setBaby(false);
        husk.setRemoveWhenFarAway(false);

        AttributeInstance maxHealth = husk.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(REQUESTED_MAX_HEALTH);
            husk.setHealth(maxHealth.getValue());
        }
        AttributeInstance followRange = husk.getAttribute(Attribute.FOLLOW_RANGE);
        if (followRange != null) {
            followRange.setBaseValue(FOLLOW_RANGE);
        }
        AttributeInstance moveSpeed = husk.getAttribute(Attribute.MOVEMENT_SPEED);
        if (moveSpeed != null) {
            moveSpeed.setBaseValue(MOVEMENT_SPEED);
        }
        AttributeInstance attackDamage = husk.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attackDamage != null) {
            attackDamage.setBaseValue(ATTACK_DAMAGE);
        }

        MobGoals goals = Bukkit.getMobGoals();
        if (goals != null) {
            goals.removeAllGoals(husk);
        }
    }

    private void initIkChains() {
        for (int i = 0; i < LEG_COUNT; i++) {
            double[] rest = LEG_REST_OFFSETS[i];
            TargetReachingIKChain chain = new TargetReachingIKChain(LEG_SEGMENT_LENGTHS.clone());
            ServerLimb limb = new ServerLimb(rest[0], rest[1], rest[2], null);
            limb.setOnStep(() -> {
                World world = this.carrier.getWorld();
                if (world == null) {
                    return;
                }
                Vector3d foot = limb.getPos();
                world.playSound(
                        new Location(world, foot.x, foot.y, foot.z),
                        SkinWalkerState.SOUND_FOOTSTEP,
                        SoundCategory.HOSTILE,
                        10.0f,
                        1.0f
                );
            });
            this.chains.add(chain);
            this.limbs.add(limb);
        }
    }

    private void registerGoals() {
        MobGoals goals = Bukkit.getMobGoals();
        if (goals == null) {
            return;
        }
        // Target selectors (priorities 1 & 2).
        goals.addGoal(this.carrier, 1, new FinalFormActiveTargetGoal());
        goals.addGoal(this.carrier, 2, new SkinWalkerActiveTargetGoal());

        // Behavior goals (priorities 1..5).
        goals.addGoal(this.carrier, 1, new FinalFormAttackGoal());
        goals.addGoal(this.carrier, 2, new FinalFormIdleGoal());
        goals.addGoal(this.carrier, 3, new FollowClosestPlayerGoal());
        goals.addGoal(this.carrier, 3, new ActNaturalGoal());
        goals.addGoal(this.carrier, 4, new SpeakGoal());
        goals.addGoal(this.carrier, 5, new FinalFormWanderGoal());
    }

    public void tick() {
        if (!this.carrier.isValid() || this.carrier.isDead()) {
            return;
        }

        // Update chasing flag.
        LivingEntity target = this.carrier.getTarget();
        this.state.setChasing(target != null && target.isValid() && !target.isDead());

        // Tick 86-tick (4300ms) notice delay in true form.
        if (this.pendingNoticeTarget != null && this.state.isNoticing()) {
            if (!this.pendingNoticeTarget.isOnline() || this.pendingNoticeTarget.isDead()) {
                this.pendingNoticeTarget = null;
                this.noticeCountdownTicks = 0;
                this.state.setNoticing(false);
            } else {
                lookAtEntity(this.pendingNoticeTarget);
                this.noticeCountdownTicks--;
                if (this.noticeCountdownTicks <= 0) {
                    Player toChase = this.pendingNoticeTarget;
                    this.pendingNoticeTarget = null;
                    this.state.setNoticing(false);
                    beginTargeting(toChase);
                }
            }
        }

        // Update live SVC locational channel only when the SkinWalker moved (avoids idle UDP spam).
        Location loc = this.carrier.getLocation();
        if (this.svcBridge.isAvailable() && shouldUpdateSvcLocation(loc)) {
            this.svcBridge.updateChannelLocation(this.carrier.getUniqueId(), loc);
            this.lastSvcWorld = loc.getWorld();
            this.lastSvcX = loc.getX();
            this.lastSvcY = loc.getY();
            this.lastSvcZ = loc.getZ();
            this.hasLastSvcLocation = true;
        }

        // Smooth body yaw toward entity yaw.
        float headYaw = loc.getYaw();
        float yawDiff = wrapDegrees(headYaw - this.bodyYawDeg);
        this.bodyYawDeg += yawDiff * 0.3f;
        float clampedDiff = wrapDegrees(headYaw - this.bodyYawDeg);
        if (Math.abs(clampedDiff) > 50.0f) {
            this.bodyYawDeg += clampedDiff - Math.signum(clampedDiff) * 50.0f;
        }

        // Update disguise look tracking or true-form 4-leg IK.
        if (this.state.isTrueForm()) {
            this.carrier.setInvulnerable(true);
            this.carrier.setSneaking(false);
            this.rig.updateHeadLook(headYaw, this.bodyYawDeg, loc.getPitch());
            tickTrueFormIk(loc);
        } else {
            this.carrier.setInvulnerable(false);
            this.carrier.setSneaking(this.state.isSneaking());
            if (target != null && this.state.shouldLookAtTarget() && !this.state.isBeginReveal()) {
                lookAtEntity(target);
                loc = this.carrier.getLocation();
            }
            this.rig.updateHeadLook(loc.getYaw(), this.bodyYawDeg, loc.getPitch());
        }
    }

    private void tickTrueFormIk(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        Vector3d pos = new Vector3d(loc.getX(), loc.getY(), loc.getZ());
        Vector3d vel = new Vector3d();
        if (this.hasLastPos) {
            vel.set(pos).sub(this.lastEntityPos);
        } else {
            this.hasLastPos = true;
        }
        this.lastEntityPos.set(pos);

        double horizMove = Math.hypot(vel.x, vel.z);
        boolean moving = horizMove > IK_MAX_STANDING_STILL_DIST;
        if (moving) {
            this.standStillCounter = 0;
        } else if (this.standStillCounter < IK_STAND_STILL_COUNTER_MAX) {
            this.standStillCounter++;
        }

        double fwdX = -Math.sin(Math.toRadians(this.bodyYawDeg));
        double fwdZ = Math.cos(Math.toRadians(this.bodyYawDeg));
        double maxStepDist = maxFootStepDistance(this.standStillCounter);
        double maxStepDistSq = maxStepDist * maxStepDist;

        Vector3d avgFoot = new Vector3d();
        // Pass 1: advance all feet and accumulate their current world positions so torso bob is
        // computed for the current tick before solving any leg chain.
        for (int i = 0; i < LEG_COUNT; i++) {
            ServerLimb limb = this.limbs.get(i);
            TargetReachingIKChain chain = this.chains.get(i);

            limb.tick(this.limbs, i, IK_SCALE, chain.getMaxLength());

            Vector3d restWorld = computeRestOffsetWorld(pos, limb.getBaseOffset(), this.bodyYawDeg, IK_SCALE);
            Vector3d stepCandidate = new Vector3d(restWorld);
            if (moving && this.standStillCounter < IK_STAND_STILL_COUNTER_MAX) {
                stepCandidate.add(fwdX * IK_STEP_IN_FRONT, 0.0, fwdZ * IK_STEP_IN_FRONT);
            }

            Vector3d groundHit = findGroundHit(world, stepCandidate);
            if (!this.limbInitialized[i]) {
                limb.set(groundHit);
                this.limbInitialized[i] = true;
            } else if (groundHit.distanceSquared(limb.getTarget()) > maxStepDistSq) {
                limb.setTarget(groundHit);
            }
            avgFoot.add(limb.getPos());
        }

        Vector3d currentTorsoBob = computeTorsoBobWorld(avgFoot, pos);
        this.lastTorsoOffset.set(currentTorsoBob);

        // Pass 2: solve all leg chains using the current tick's torso bob and convert joints in
        // the exact same entity-local yaw frame as worldBobToEntityLocal().
        solveLegsWithTorsoBob(this.limbs, this.chains, pos, this.bodyYawDeg, IK_SCALE, currentTorsoBob, this.rig);

        Vector3f torsoOffset = worldBobToEntityLocal(
                currentTorsoBob.x, currentTorsoBob.y, currentTorsoBob.z, this.bodyYawDeg
        );
        this.rig.updateTrueFormTorso(torsoOffset, TRUE_FORM_HEAD_PITCH_OFFSET_DEG);
    }

    static Vector3d computeTorsoBobWorld(Vector3d sumFootPos, Vector3d entityPos) {
        double invCount = 1.0 / LEG_COUNT;
        double avgX = sumFootPos.x * invCount;
        double avgY = sumFootPos.y * invCount;
        double avgZ = sumFootPos.z * invCount;
        return new Vector3d(
                (avgX - entityPos.x) * TORSO_BOB_FACTOR,
                (avgY - entityPos.y) * TORSO_BOB_FACTOR,
                (avgZ - entityPos.z) * TORSO_BOB_FACTOR
        );
    }

    static void solveLegsWithTorsoBob(
            List<ServerLimb> limbs,
            List<TargetReachingIKChain> chains,
            Vector3d entityPos,
            float bodyYawDeg,
            double scale,
            Vector3d currentTorsoBobWorld,
            SkinWalkerRig rig
    ) {
        for (int i = 0; i < LEG_COUNT; i++) {
            ServerLimb limb = limbs.get(i);
            TargetReachingIKChain chain = chains.get(i);
            Vector3d hipBaseWorld = computeHipBaseWorld(
                    entityPos,
                    getLegHipOffset(i),
                    bodyYawDeg,
                    scale,
                    currentTorsoBobWorld
            );
            chain.solve(limb.getPos(), hipBaseWorld);
            List<Vector3d> joints = chain.getJoints();
            for (int k = 0; k < joints.size() - 1; k++) {
                BoneTransformMath.BoneTransform tf = computeLegBoneTransform(
                        joints.get(k),
                        joints.get(k + 1),
                        entityPos,
                        bodyYawDeg
                );
                rig.updateLegSegment(i + 1, k + 1, tf.localPos(), tf.localRot());
            }
        }
    }

    /**
     * Converts a world-space point into SkinWalker entity-local space by rotating
     * {@code (worldPos - entityPos)} by {@code +bodyYawDeg} around {@code +Y} — the exact same
     * frame as {@link #worldBobToEntityLocal} and the exact inverse of
     * {@link #computeRestOffsetWorld} and {@link #computeHipBaseWorld}.
     */
    static Vector3d worldToEntityLocal(Vector3d worldPos, Vector3d entityPos, float bodyYawDeg) {
        Vector3d offset = new Vector3d(worldPos).sub(entityPos);
        return new Quaterniond().rotateY(Math.toRadians(bodyYawDeg)).transform(offset);
    }

    static BoneTransformMath.BoneTransform computeLegBoneTransform(
            Vector3d worldPos,
            Vector3d facingWorldPos,
            Vector3d entityPos,
            float bodyYawDeg
    ) {
        Vector3d localPosD = worldToEntityLocal(worldPos, entityPos, bodyYawDeg);
        Vector3f localPos = new Vector3f((float) localPosD.x, (float) localPosD.y, (float) localPosD.z);
        Quaternionf localRot = facingWorldPos == null
                ? new Quaternionf()
                : BoneTransformMath.rotationBetweenZAndDir(
                        localPosD,
                        worldToEntityLocal(facingWorldPos, entityPos, bodyYawDeg)
                );
        return new BoneTransformMath.BoneTransform(localPos, localRot);
    }

    /**
     * Rotates a world-space torso bob delta into BetterModel entity-local coordinates
     * ({@code +X} left, {@code +Y} up, {@code +Z} forward), the exact inverse of
     * {@link #computeRestOffsetWorld} and {@link #computeHipBaseWorld}.
     */
    static Vector3f worldBobToEntityLocal(double bobX, double bobY, double bobZ, float bodyYawDeg) {
        Quaterniond invYawRot = new Quaterniond().rotateY(Math.toRadians(bodyYawDeg));
        Vector3d local = invYawRot.transform(new Vector3d(bobX, bobY, bobZ));
        return new Vector3f((float) local.x, (float) local.y, (float) local.z);
    }

    private boolean shouldUpdateSvcLocation(Location loc) {
        if (!this.hasLastSvcLocation || !Objects.equals(this.lastSvcWorld, loc.getWorld())) {
            return true;
        }
        return hasMovedBeyondEpsilon(
                this.lastSvcX, this.lastSvcY, this.lastSvcZ,
                loc.getX(), loc.getY(), loc.getZ(),
                SVC_LOC_UPDATE_EPSILON_SQ
        );
    }

    static boolean hasMovedBeyondEpsilon(
            double oldX, double oldY, double oldZ,
            double newX, double newY, double newZ,
            double epsilonSq
    ) {
        double dx = newX - oldX;
        double dy = newY - oldY;
        double dz = newZ - oldZ;
        return (dx * dx + dy * dy + dz * dz) > epsilonSq;
    }

    static Vector3d getLegHipOffset(int legIndex0Based) {
        double[] off = LEG_HIP_OFFSETS[legIndex0Based];
        return new Vector3d(off[0], off[1], off[2]);
    }

    /**
     * Rotates a floor rest offset by {@code -bodyYawDeg} around Y (matching upstream
     * {@code IKLegComponent.java:162} with NO {@code +180°} flip) and adds {@code entityPos}.
     */
    static Vector3d computeRestOffsetWorld(Vector3d entityPos, Vector3d restOffset, float bodyYawDeg, double scale) {
        Quaterniond yawRot = new Quaterniond().rotateY(Math.toRadians(-bodyYawDeg));
        Vector3d rotated = yawRot.transform(new Vector3d(restOffset)).mul(scale);
        return new Vector3d(entityPos).add(rotated);
    }

    /**
     * Computes the world-space hip socket attached to the SkinWalker's torso back
     * ({@code base_leg1..4}) including body yaw and torso bob offset.
     */
    static Vector3d computeHipBaseWorld(
            Vector3d entityPos,
            Vector3d hipOffset,
            float bodyYawDeg,
            double scale,
            Vector3d torsoBobOffset
    ) {
        Quaterniond yawRot = new Quaterniond().rotateY(Math.toRadians(-bodyYawDeg));
        Vector3d rotated = yawRot.transform(new Vector3d(hipOffset)).mul(scale);
        Vector3d result = new Vector3d(entityPos).add(rotated);
        if (torsoBobOffset != null) {
            result.add(torsoBobOffset);
        }
        return result;
    }

    static double maxFootStepDistance(int standStillCounter) {
        return standStillCounter >= IK_STAND_STILL_COUNTER_MAX
                ? IK_MAX_STANDING_STILL_DIST
                : IK_MAX_DIST;
    }

    /**
     * Matches upstream {@code FinalFormActiveTargetGoal} ({@code TrackTargetGoal} with
     * {@code maxTimeWithoutVisibility = 100} and {@code 100m} tracking cap).
     */
    static boolean shouldDropFinalFormTarget(
            boolean sameWorld,
            boolean targetable,
            double distSq,
            double maxRangeSq,
            int ticksWithoutVisibility
    ) {
        return !sameWorld
                || !targetable
                || distSq > maxRangeSq
                || ticksWithoutVisibility > MAX_TIME_WITHOUT_VISIBILITY_TICKS;
    }

    private static Vector3d findGroundHit(World world, Vector3d columnPos) {
        Location start = new Location(world, columnPos.x, columnPos.y + IK_RAY_UP, columnPos.z);
        double maxDist = IK_RAY_UP + IK_RAY_DOWN;
        RayTraceResult hit = world.rayTraceBlocks(start, new Vector(0.0, -1.0, 0.0), maxDist, FluidCollisionMode.NEVER, true);
        if (hit != null && hit.getHitPosition() != null) {
            Vector hp = hit.getHitPosition();
            return new Vector3d(hp.getX(), hp.getY(), hp.getZ());
        }
        return new Vector3d(columnPos);
    }

    public void beginTargeting(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        this.carrier.setTarget(player);
        this.lastKnownTargetLocation = player.getLocation().clone();
        lookAtEntity(player);
    }

    public void noticePlayer(Player player) {
        if (player == null || !player.isOnline() || this.state.isNoticing()) {
            return;
        }
        this.state.setNoticing(true);
        this.pendingNoticeTarget = player;
        this.noticeCountdownTicks = NOTICE_DELAY_TICKS;
        this.carrier.getWorld().playSound(
                this.carrier.getLocation(),
                SkinWalkerState.SOUND_NOTICE,
                SoundCategory.HOSTILE,
                10.0f,
                1.0f
        );
        lookAtEntity(player);
    }

    public void stopNavigation() {
        Pathfinder pathfinder = this.carrier.getPathfinder();
        if (pathfinder != null) {
            pathfinder.stopPathfinding();
        }
    }

    public void close() {
        stopNavigation();
        this.svcBridge.stopChannel(this.carrier.getUniqueId());
        this.rig.close();
    }

    public Husk getCarrier() {
        return this.carrier;
    }

    public SkinWalkerState getState() {
        return this.state;
    }

    public SkinWalkerRig getRig() {
        return this.rig;
    }

    public Location getLastKnownTargetLocation() {
        return this.lastKnownTargetLocation;
    }

    private void lookAtEntity(Entity entity) {
        Location from = this.carrier.getEyeLocation();
        Location to = entity instanceof LivingEntity living ? living.getEyeLocation() : entity.getLocation();
        lookAtPoint(from, to);
    }

    private void lookAtPoint(Location from, Location to) {
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        double horiz = Math.hypot(dx, dz);
        if (horiz < RAYCAST_EPSILON && Math.abs(dy) < RAYCAST_EPSILON) {
            return;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.max(RAYCAST_EPSILON, horiz)));
        this.carrier.setRotation(yaw, pitch);
    }

    private static boolean isTargetable(Player player) {
        if (player == null || !player.isOnline() || player.isDead()) {
            return false;
        }
        GameMode mode = player.getGameMode();
        return mode != GameMode.CREATIVE && mode != GameMode.SPECTATOR;
    }

    private boolean isSameWorld(Entity entity) {
        World carrierWorld = this.carrier.getWorld();
        return entity != null && carrierWorld != null && carrierWorld.equals(entity.getWorld());
    }

    private boolean isSameWorld(Location location) {
        World carrierWorld = this.carrier.getWorld();
        return location != null && carrierWorld != null && carrierWorld.equals(location.getWorld());
    }

    private List<Player> getPlayersWithin(double maxDist) {
        World world = this.carrier.getWorld();
        Location origin = this.carrier.getLocation();
        double maxDistSq = maxDist * maxDist;
        List<Player> out = new ArrayList<>();
        for (Player player : world.getPlayers()) {
            if (!isTargetable(player)) {
                continue;
            }
            if (player.getLocation().distanceSquared(origin) <= maxDistSq) {
                out.add(player);
            }
        }
        return out;
    }

    private Player getClosestTargetablePlayer(double maxDist) {
        World world = this.carrier.getWorld();
        Location origin = this.carrier.getLocation();
        double bestDistSq = maxDist * maxDist;
        Player best = null;
        for (Player player : world.getPlayers()) {
            if (!isTargetable(player)) {
                continue;
            }
            double distSq = player.getLocation().distanceSquared(origin);
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                best = player;
            }
        }
        return best;
    }

    private static float wrapDegrees(float deg) {
        float wrapped = deg % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        } else if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    private static GoalKey<Husk> key(String name) {
        return GoalKey.of(Husk.class, new NamespacedKey("theback", "skinwalker_" + name));
    }

    // ---- Target Selector 1: FinalFormActiveTargetGoal (100m, farthest visible first, 100t LOS drop) ----
    private final class FinalFormActiveTargetGoal implements Goal<Husk> {
        private static final double MAX_RANGE_SQ = FINAL_TARGET_RANGE * FINAL_TARGET_RANGE;
        private final GoalKey<Husk> key = key("final_target");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.TARGET);
        private int timeWithoutVisibility;

        @Override
        public boolean shouldActivate() {
            if (!state.isTrueForm() || state.isBeginReveal() || state.isNoticing()) {
                return false;
            }
            LivingEntity current = carrier.getTarget();
            if (current instanceof Player p && isTargetable(p) && isSameWorld(p)) {
                double distSq = carrier.getLocation().distanceSquared(p.getLocation());
                if (distSq <= MAX_RANGE_SQ) {
                    lastKnownTargetLocation = p.getLocation().clone();
                    timeWithoutVisibility = 0;
                    return true;
                }
            }
            Location origin = carrier.getLocation();
            List<Player> candidates = getPlayersWithin(FINAL_TARGET_RANGE);
            candidates.sort(Comparator.comparingDouble(p -> -origin.distanceSquared(p.getLocation())));
            for (Player player : candidates) {
                if (carrier.hasLineOfSight(player)) {
                    timeWithoutVisibility = 0;
                    beginTargeting(player);
                    return true;
                }
            }
            return false;
        }

        @Override
        public void start() {
            timeWithoutVisibility = 0;
        }

        @Override
        public boolean shouldStayActive() {
            if (!state.isTrueForm() || state.isBeginReveal()) {
                return false;
            }
            LivingEntity current = carrier.getTarget();
            if (!(current instanceof Player p)) {
                return false;
            }
            boolean sameWorld = isSameWorld(p);
            boolean targetable = isTargetable(p);
            double distSq = sameWorld ? carrier.getLocation().distanceSquared(p.getLocation()) : Double.POSITIVE_INFINITY;
            if (sameWorld && targetable && distSq <= MAX_RANGE_SQ && carrier.hasLineOfSight(p)) {
                timeWithoutVisibility = 0;
            } else {
                timeWithoutVisibility++;
            }
            return !shouldDropFinalFormTarget(sameWorld, targetable, distSq, MAX_RANGE_SQ, timeWithoutVisibility);
        }

        @Override
        public void stop() {
            timeWithoutVisibility = 0;
            // Clear target so FinalFormAttackGoal moves to lastKnownTargetLocation then hands off to FinalFormIdleGoal.
            carrier.setTarget(null);
        }

        @Override
        public void tick() {
            LivingEntity current = carrier.getTarget();
            if (current != null && current.isValid() && isSameWorld(current)) {
                lastKnownTargetLocation = current.getLocation().clone();
            }
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }

    // ---- Target Selector 2: SkinWalkerActiveTarget (disguised 1000m) ----
    private final class SkinWalkerActiveTargetGoal implements Goal<Husk> {
        private final GoalKey<Husk> key = key("disguise_target");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.TARGET);

        @Override
        public boolean shouldActivate() {
            if (state.isTrueForm() || state.isBeginReveal()) {
                return false;
            }
            Player closest = getClosestTargetablePlayer(DISGUISE_TARGET_RANGE);
            if (closest != null) {
                carrier.setTarget(closest);
                return true;
            }
            return false;
        }

        @Override
        public boolean shouldStayActive() {
            return !state.isTrueForm() && !state.isBeginReveal()
                    && carrier.getTarget() instanceof Player p && isTargetable(p) && isSameWorld(p);
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }

    // ---- Goal 1: FinalFormAttackGoal (speed 1.15, fallback lastKnown 1.0, 12.0 dmg) ----
    private final class FinalFormAttackGoal implements Goal<Husk> {
        private final GoalKey<Husk> key = key("final_attack");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.MOVE, GoalType.LOOK);
        private int attackCooldown;

        @Override
        public boolean shouldActivate() {
            if (!state.isTrueForm() || state.isBeginReveal()) {
                return false;
            }
            LivingEntity target = carrier.getTarget();
            if (target instanceof Player p && isTargetable(p) && isSameWorld(p)) {
                return true;
            }
            return lastKnownTargetLocation != null && isSameWorld(lastKnownTargetLocation);
        }

        @Override
        public boolean shouldStayActive() {
            return shouldActivate();
        }

        @Override
        public void tick() {
            if (attackCooldown > 0) {
                attackCooldown--;
            }
            LivingEntity target = carrier.getTarget();
            Pathfinder pathfinder = carrier.getPathfinder();
            if (target instanceof Player p && isTargetable(p) && isSameWorld(p)) {
                lastKnownTargetLocation = p.getLocation().clone();
                lookAtEntity(p);
                boolean moving = pathfinder != null && pathfinder.moveTo(p, ATTACK_SPEED);
                double distSq = carrier.getLocation().distanceSquared(p.getLocation());
                if (!moving && carrier.hasLineOfSight(p) && distSq > ATTACK_RANGE_SQ) {
                    // Direct-LOS bypass when Paper pathfinder declines a path.
                    Vector dir = p.getLocation().toVector().subtract(carrier.getLocation().toVector());
                    dir.setY(0.0);
                    if (dir.lengthSquared() > RAYCAST_EPSILON) {
                        dir.normalize().multiply(MOVEMENT_SPEED * ATTACK_SPEED * 0.9);
                        Vector currentVel = carrier.getVelocity();
                        carrier.setVelocity(new Vector(dir.getX(), currentVel.getY(), dir.getZ()));
                    }
                }
                if (distSq <= ATTACK_RANGE_SQ && attackCooldown <= 0 && carrier.hasLineOfSight(p)) {
                    carrier.swingMainHand();
                    carrier.attack(p);
                    attackCooldown = 20;
                }
            } else if (lastKnownTargetLocation != null) {
                if (!isSameWorld(lastKnownTargetLocation)) {
                    lastKnownTargetLocation = null;
                    return;
                }
                if (pathfinder != null) {
                    pathfinder.moveTo(lastKnownTargetLocation, LAST_KNOWN_SPEED);
                }
                if (carrier.getLocation().distanceSquared(lastKnownTargetLocation) <= 4.0) {
                    lastKnownTargetLocation = null;
                }
            }
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }

    // ---- Goal 2: FinalFormIdleGoal (visibility notice 86t + 1/30 ambience/sniff) ----
    private final class FinalFormIdleGoal implements Goal<Husk> {
        private final GoalKey<Husk> key = key("final_idle");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.UNKNOWN_BEHAVIOR);
        private int idleSoundCooldown;

        @Override
        public boolean shouldActivate() {
            return state.isTrueForm() && !state.isNoticing() && carrier.getTarget() == null;
        }

        @Override
        public boolean shouldStayActive() {
            return shouldActivate();
        }

        @Override
        public void start() {
            state.setIdle(true);
        }

        @Override
        public void stop() {
            state.setIdle(false);
        }

        @Override
        public void tick() {
            if (visibilityTracker != null) {
                for (Player player : getPlayersWithin(FINAL_TARGET_RANGE)) {
                    if (visibilityTracker.isVisibleToEntity(player.getUniqueId())) {
                        noticePlayer(player);
                        return;
                    }
                }
            }
            if (idleSoundCooldown > 0) {
                idleSoundCooldown--;
            } else if (random.nextInt(IDLE_SOUND_CHANCE_DENOMINATOR) == 0) {
                String sound = random.nextBoolean() ? SkinWalkerState.SOUND_AMBIENCE : SkinWalkerState.SOUND_SNIFF;
                carrier.getWorld().playSound(carrier.getLocation(), sound, SoundCategory.HOSTILE, 10.0f, 1.0f);
                idleSoundCooldown = IDLE_SOUND_COOLDOWN_TICKS;
            }
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }

    // ---- Goal 3a: FollowClosestPlayerGoal (5..15m, range 200m, sprint > 15m) ----
    private final class FollowClosestPlayerGoal implements Goal<Husk> {
        private final GoalKey<Husk> key = key("follow_closest");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.MOVE);
        private Player target;

        @Override
        public boolean shouldActivate() {
            if (state.isTrueForm() || state.isBeginReveal() || state.isCurrentlyActingNatural()) {
                return false;
            }
            Player closest = getClosestTargetablePlayer(FOLLOW_RANGE_MAX);
            if (closest == null) {
                return false;
            }
            double distSq = carrier.getLocation().distanceSquared(closest.getLocation());
            if (distSq < FOLLOW_MIN_DIST * FOLLOW_MIN_DIST) {
                followTarget = closest;
                state.setShouldActNatural(true);
                return false;
            }
            this.target = closest;
            return true;
        }

        @Override
        public boolean shouldStayActive() {
            if (state.isTrueForm() || state.isBeginReveal() || target == null || !isTargetable(target)
                    || !isSameWorld(target)) {
                return false;
            }
            return carrier.getLocation().distanceSquared(target.getLocation()) >= FOLLOW_MIN_DIST * FOLLOW_MIN_DIST;
        }

        @Override
        public void start() {
            followTarget = this.target;
            state.setShouldActNatural(false);
        }

        @Override
        public void stop() {
            this.target = null;
            state.setShouldActNatural(true);
            stopNavigation();
        }

        @Override
        public void tick() {
            if (this.target == null || !isSameWorld(this.target)) {
                stopNavigation();
                return;
            }
            double distSq = carrier.getLocation().distanceSquared(this.target.getLocation());
            boolean sprint = distSq > FOLLOW_SPRINT_DIST * FOLLOW_SPRINT_DIST;
            Pathfinder pathfinder = carrier.getPathfinder();
            if (pathfinder != null) {
                pathfinder.moveTo(this.target, sprint ? FOLLOW_SPEED * 1.3 : FOLLOW_SPEED);
            }
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }

    // ---- Goal 3b: ActNaturalGoal (4 behaviors < 5m: sneak, strafe ±0.2 8x, look+punch 4x, lookMult 5x) ----
    private final class ActNaturalGoal implements Goal<Husk> {
        private final GoalKey<Husk> key = key("act_natural");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.LOOK);

        private int actionType;
        private int actCooldown = 40;
        private int actionCount;
        private int actionCooldown;
        private boolean strafeFlip;
        private Location randLookPoint;

        @Override
        public boolean shouldActivate() {
            return state.shouldActNatural() && !state.isTrueForm() && !state.isBeginReveal();
        }

        @Override
        public boolean shouldStayActive() {
            return shouldActivate();
        }

        @Override
        public void start() {
            actCooldown = 40;
            actionType = 0;
            actionCount = 0;
            actionCooldown = 0;
            strafeFlip = false;
            randLookPoint = null;
        }

        @Override
        public void stop() {
            state.setSneaking(false);
            state.setCurrentlyActingNatural(false);
            state.setShouldLookAtTarget(true);
            actionType = 0;
            actionCount = 0;
            actionCooldown = 0;
            randLookPoint = null;
        }

        @Override
        public void tick() {
            if (actCooldown > 0) {
                actCooldown--;
                return;
            }
            if (actionType == 0) {
                actionType = 1 + random.nextInt(4);
            }
            state.setCurrentlyActingNatural(true);
            switch (actionType) {
                case 1 -> tickSneak();
                case 2 -> tickStrafe();
                case 3 -> tickLookAndPunch();
                case 4 -> tickLookMult();
                default -> finishAction();
            }
        }

        private void tickSneak() {
            if (actionCooldown > 0) {
                actionCooldown--;
                return;
            }
            if (actionCount < 2 && !state.isSneaking()) {
                state.setSneaking(true);
                actionCount++;
                actionCooldown = 0;
            } else if (state.isSneaking()) {
                state.setSneaking(false);
                actionCooldown = 0;
            } else {
                finishAction();
            }
        }

        private void tickStrafe() {
            if (actionCooldown > 0) {
                actionCooldown--;
                return;
            }
            if (actionCount < 8) {
                double mag = strafeFlip ? -0.2 : 0.2;
                strafeFlip = !strafeFlip;
                double yawRad = Math.toRadians(carrier.getLocation().getYaw());
                double sx = Math.cos(yawRad) * mag;
                double sz = Math.sin(yawRad) * mag;
                Vector vel = carrier.getVelocity();
                carrier.setVelocity(new Vector(sx, vel.getY(), sz));
                actionCount++;
                actionCooldown = 2;
            } else {
                finishAction();
            }
        }

        private void tickLookAndPunch() {
            state.setShouldLookAtTarget(false);
            if (randLookPoint == null) {
                randLookPoint = pickRandomLookPoint();
                lookAtPoint(carrier.getEyeLocation(), randLookPoint);
            }
            if (actionCooldown > 0) {
                actionCooldown--;
                return;
            }
            if (actionCount < 4) {
                carrier.swingMainHand();
                actionCount++;
                actionCooldown = 2;
            } else {
                randLookPoint = null;
                finishAction();
            }
        }

        private void tickLookMult() {
            state.setShouldLookAtTarget(false);
            if (actionCooldown > 0) {
                actionCooldown--;
                return;
            }
            if (actionCount < 5) {
                lookAtPoint(carrier.getEyeLocation(), pickRandomLookPoint());
                if (random.nextInt(3) == 0) {
                    carrier.swingMainHand();
                }
                actionCount++;
                actionCooldown = 6 + random.nextInt(7);
            } else {
                finishAction();
            }
        }

        private Location pickRandomLookPoint() {
            Location eye = carrier.getEyeLocation();
            double pitchRad = Math.toRadians(random.nextDouble(-45.0, 45.0));
            double yawRad = Math.toRadians(random.nextDouble(-180.0, 180.0));
            double cosP = Math.cos(pitchRad);
            return eye.clone().add(
                    Math.cos(yawRad) * cosP * 10.0,
                    Math.sin(pitchRad) * 10.0,
                    Math.sin(yawRad) * cosP * 10.0
            );
        }

        private void finishAction() {
            state.setCurrentlyActingNatural(false);
            state.setShouldLookAtTarget(true);
            actionType = 0;
            actionCount = 0;
            actionCooldown = 0;
            actCooldown = 60 + random.nextInt(91);
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }

    // ---- Goal 4: SpeakGoal (pauses during reveal; SvcBridge.playClipAt) ----
    private final class SpeakGoal implements Goal<Husk> {
        private final GoalKey<Husk> key = key("speak");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.UNKNOWN_BEHAVIOR);
        private int actCooldown = 40;

        @Override
        public boolean shouldActivate() {
            return carrier.isValid() && !carrier.isDead();
        }

        @Override
        public boolean shouldStayActive() {
            return shouldActivate();
        }

        @Override
        public void start() {
            actCooldown = 40;
        }

        @Override
        public void stop() {
            svcBridge.stopChannel(carrier.getUniqueId());
        }

        @Override
        public void tick() {
            if (state.isBeginReveal()) {
                svcBridge.stopChannel(carrier.getUniqueId());
                return;
            }
            if (actCooldown > 0) {
                actCooldown--;
                return;
            }
            UUID captured = state.getTargetPlayerUuid();
            if (captured != null && svcBridge.isAvailable()) {
                svcBridge.playClipAt(carrier.getUniqueId(), captured, carrier.getLocation(), state.isTrueForm());
            }
            actCooldown = 60 + random.nextInt(91);
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }

    // ---- Goal 5: FinalFormWanderGoal (speed 1.0) ----
    private final class FinalFormWanderGoal implements Goal<Husk> {
        private final GoalKey<Husk> key = key("final_wander");
        private final EnumSet<GoalType> types = EnumSet.of(GoalType.MOVE);
        private int repathCooldown;

        @Override
        public boolean shouldActivate() {
            return state.isTrueForm() && !state.isBeginReveal() && !state.isNoticing()
                    && carrier.getTarget() == null && lastKnownTargetLocation == null;
        }

        @Override
        public boolean shouldStayActive() {
            return shouldActivate();
        }

        @Override
        public void tick() {
            if (repathCooldown > 0) {
                repathCooldown--;
                return;
            }
            Pathfinder pathfinder = carrier.getPathfinder();
            if (pathfinder != null && !pathfinder.hasPath()) {
                Location origin = carrier.getLocation();
                double angle = random.nextDouble() * Math.PI * 2.0;
                double dist = 8.0 + random.nextDouble() * 14.0;
                Location dest = origin.clone().add(Math.cos(angle) * dist, 0.0, Math.sin(angle) * dist);
                pathfinder.moveTo(dest, WANDER_SPEED);
                repathCooldown = 60 + random.nextInt(80);
            }
        }

        @Override
        public GoalKey<Husk> getKey() {
            return key;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return types;
        }
    }
}
