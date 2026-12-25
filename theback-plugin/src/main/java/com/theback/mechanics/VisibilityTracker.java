package com.theback.mechanics;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks per-player entity visibility matching upstream {@code PlayerComponent.updateEntityVisibility()}.
 * Flashlight state intentionally does not affect {@code visibleToEntity}.
 */
public final class VisibilityTracker implements Listener {
    public static final int DEFAULT_VISIBILITY_TIMER = PlayerMechanicsState.DEFAULT_VISIBILITY_TIMER; // 15
    public static final int DEFAULT_VISIBILITY_COOLDOWN = PlayerMechanicsState.DEFAULT_VISIBILITY_COOLDOWN; // 20
    public static final int DEFAULT_TALKING_TOO_LOUD_TIMER = PlayerMechanicsState.DEFAULT_TALKING_TOO_LOUD_TIMER; // 20

    private final Map<UUID, PlayerMechanicsState> states;
    private BukkitTask tickTask;

    public VisibilityTracker() {
        this(new ConcurrentHashMap<>());
    }

    public VisibilityTracker(Map<UUID, PlayerMechanicsState> states) {
        this.states = Objects.requireNonNull(states, "states");
    }

    public void start(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stop();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
    }

    public void tickAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            tick(player);
        }
    }

    public void tick(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        PlayerMechanicsState state = states.computeIfAbsent(player.getUniqueId(), ignored -> new PlayerMechanicsState());
        Location loc = player.getLocation();
        double horizontalSpeed = state.updateHorizontalSpeed(loc.getX(), loc.getZ());
        tickState(state, player.isSneaking(), player.isSprinting(), horizontalSpeed);
    }

    /**
     * Pure headless tick matching upstream {@code PlayerComponent.updateEntityVisibility()}:
     * <ul>
     *     <li>Moving unsneaked: {@code -1/t} (visible in 15 ticks)</li>
     *     <li>Unsneaked sprinting: {@code -2/t} (visible in 8 ticks)</li>
     *     <li>Stopping ({@code horizontalSpeed == 0}): resets timer to {@code 15}</li>
     *     <li>On {@code <= 0}: sets {@code visibleToEntity=true} and {@code visibilityTimerCooldown=20}</li>
     *     <li>While {@code talkingTooLoud}: keeps {@code visibleToEntity=true} for 21 ticks ({@code 20..0})</li>
     * </ul>
     */
    public static boolean tickState(
            PlayerMechanicsState state,
            boolean sneaking,
            boolean sprinting,
            double horizontalSpeed
    ) {
        Objects.requireNonNull(state, "state");

        if (state.isTalkingTooLoud() && state.getTalkingTooLoudTimer() >= 0) {
            state.setVisibleToEntity(true);
            state.setTalkingTooLoudTimer(state.getTalkingTooLoudTimer() - 1);
        } else if (state.getTalkingTooLoudTimer() <= 0) {
            state.setVisibleToEntity(false);
            state.setTalkingTooLoud(false);
            state.resetTalkingTooLoudTimer();
        }

        if (!state.isVisibleToEntity()) {
            if (!sneaking && horizontalSpeed != 0.0) {
                state.setVisibilityTimer(state.getVisibilityTimer() - 1);
            }
            if (sprinting) {
                state.setVisibilityTimer(state.getVisibilityTimer() - 1);
            }

            if (horizontalSpeed == 0.0) {
                state.setVisibilityTimer(DEFAULT_VISIBILITY_TIMER);
            }

            if (state.getVisibilityTimer() <= 0) {
                state.setVisibilityTimerCooldown(DEFAULT_VISIBILITY_COOLDOWN);
                state.setVisibleToEntity(true);
            }
        } else {
            if (state.getVisibilityTimerCooldown() > 0) {
                state.setVisibilityTimerCooldown(state.getVisibilityTimerCooldown() - 1);
            } else {
                state.setVisibilityTimer(DEFAULT_VISIBILITY_TIMER);
                if (!state.isTalkingTooLoud()) {
                    state.setVisibleToEntity(false);
                }
            }
        }

        return state.isVisibleToEntity();
    }

    public boolean isVisibleToEntity(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        PlayerMechanicsState state = states.get(playerId);
        return state != null && state.isVisibleToEntity();
    }

    public void markTalkingTooLoud(UUID playerId) {
        if (playerId == null) {
            return;
        }
        PlayerMechanicsState state = states.computeIfAbsent(playerId, ignored -> new PlayerMechanicsState());
        state.setTalkingTooLoud(true);
        state.setTalkingTooLoudTimer(DEFAULT_TALKING_TOO_LOUD_TIMER);
        state.setVisibleToEntity(true);
    }

    public PlayerMechanicsState getState(UUID playerId) {
        return playerId == null ? null : states.get(playerId);
    }

    public void cleanupAll() {
        stop();
        states.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        PlayerMechanicsState state = states.get(event.getPlayer().getUniqueId());
        if (state != null) {
            state.resetVisibility();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        PlayerMechanicsState state = states.get(event.getPlayer().getUniqueId());
        if (state != null) {
            state.resetVisibility();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }
}
