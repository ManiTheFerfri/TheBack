package com.theback.carrier;

import com.theback.carrier.DisplayChunkIndex.PoleEntry;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Enforces exact narrow horizontal AABB pushback for {@code power_pole}/{@code power_pole_top}
 * ({@code halfWidth = 0.1875}, 6×16×6 px) and {@code pole} ({@code halfWidth = 0.125}, 4×16×4 px)
 * against {@code AIR} blocks indexed by {@link DisplayChunkIndex}.
 */
public final class NarrowPoleCollisionListener implements Listener {
    public static final double DEFAULT_PLAYER_HALF_WIDTH = 0.3;
    public static final double DEFAULT_PLAYER_HEIGHT = 1.8;

    private final DisplayChunkIndex displayChunkIndex;
    private final Predicate<World> isBackroomsWorld;

    public NarrowPoleCollisionListener(
            DisplayChunkIndex displayChunkIndex,
            Predicate<World> isBackroomsWorld
    ) {
        this.displayChunkIndex = Objects.requireNonNull(displayChunkIndex, "displayChunkIndex");
        this.isBackroomsWorld = Objects.requireNonNull(isBackroomsWorld, "isBackroomsWorld");
    }

    /**
     * Computes minimum-penetration horizontal pushback for a player AABB against a centered pole AABB.
     *
     * @return {@code double[]{correctedX, correctedZ}} if overlapping, or {@code null} if clear.
     */
    public static double[] resolveHorizontalPushback(
            double px,
            double pz,
            double playerHalfWidth,
            double poleCenterX,
            double poleCenterZ,
            double poleHalfWidth
    ) {
        double minDist = playerHalfWidth + poleHalfWidth;
        double dx = px - poleCenterX;
        double dz = pz - poleCenterZ;
        double overlapX = minDist - Math.abs(dx);
        double overlapZ = minDist - Math.abs(dz);
        if (overlapX <= 0.0 || overlapZ <= 0.0) {
            return null;
        }
        if (overlapX <= overlapZ) {
            double pushedX = dx >= 0.0 ? poleCenterX + minDist : poleCenterX - minDist;
            return new double[]{pushedX, pz};
        } else {
            double pushedZ = dz >= 0.0 ? poleCenterZ + minDist : poleCenterZ - minDist;
            return new double[]{px, pushedZ};
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        World world = to.getWorld();
        if (world == null || !isBackroomsWorld.test(world)) {
            return;
        }
        Player player = event.getPlayer();
        if (player != null && player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        Location from = event.getFrom();
        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) {
            return;
        }

        List<PoleEntry> poles = displayChunkIndex.getPolesNear(world, to.getX(), to.getZ());
        if (poles.isEmpty()) {
            return;
        }

        double nx = to.getX();
        double ny = to.getY();
        double nz = to.getZ();
        double playerHeight = player != null && player.getHeight() > 0.0
                ? player.getHeight()
                : DEFAULT_PLAYER_HEIGHT;
        double playerTop = ny + playerHeight;
        boolean adjusted = false;

        for (PoleEntry pole : poles) {
            double poleMinY = pole.y();
            double poleMaxY = poleMinY + 1.0;
            if (poleMaxY <= ny || poleMinY >= playerTop) {
                continue;
            }
            double[] pushed = resolveHorizontalPushback(
                    nx,
                    nz,
                    DEFAULT_PLAYER_HALF_WIDTH,
                    pole.x() + 0.5,
                    pole.z() + 0.5,
                    pole.halfWidth()
            );
            if (pushed != null) {
                nx = pushed[0];
                nz = pushed[1];
                adjusted = true;
            }
        }

        if (adjusted) {
            Location corrected = to.clone();
            corrected.setX(nx);
            corrected.setZ(nz);
            event.setTo(corrected);
        }
    }
}
