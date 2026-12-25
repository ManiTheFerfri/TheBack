package com.theback.mechanics;

import com.theback.config.TheBackConfig;
import com.theback.level.BackroomsLevelId;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Upstream-parity stamina ({@code 0..300}), tired exhaustion latch ({@code > 200} to clear),
 * {@code ContinuedSprintFix}, slow walk speed modifier ({@code -0.2} {@code MULTIPLY_SCALAR_1}),
 * and {@code theback:overlays} ActionBar stamina gauge ({@code \uE010..\uE020}).
 */
public final class StaminaController implements Listener {
    public static final int MAX_STAMINA = PlayerMechanicsState.MAX_STAMINA;
    public static final int MIN_STAMINA = 0;
    public static final int TIRED_CLEAR_THRESHOLD = 200;
    public static final float TIRED_EXHAUSTION_PER_TICK = 0.05f;

    public static final UUID SLOW_SPEED_MODIFIER_UUID = UUID.fromString("6a11099c-c3b8-4eba-9dad-f0c0bb997d35");
    public static final NamespacedKey SLOW_SPEED_MODIFIER_KEY = new NamespacedKey("theback", "slow_walk");
    public static final double SLOW_SPEED_AMOUNT = -0.2;
    public static final AttributeModifier.Operation SLOW_SPEED_OPERATION =
            AttributeModifier.Operation.MULTIPLY_SCALAR_1;

    public static final Key OVERLAYS_FONT = Key.key("theback", "overlays");
    public static final int STAMINA_GLYPH_EMPTY = 0xE010;
    public static final int STAMINA_FRAME_COUNT = 17; // 0..16 => \uE010..\uE020
    public static final int STAMINA_GLYPH_FULL = STAMINA_GLYPH_EMPTY + STAMINA_FRAME_COUNT - 1; // 0xE020
    public static final long FADE_DURATION_MS = 1000L;

    private final Map<UUID, PlayerMechanicsState> states;
    private final Predicate<UUID> actionBarBlocked;
    private final Set<UUID> programmaticSprintUpdate = ConcurrentHashMap.newKeySet();
    private final Set<UUID> activeInTrackedWorld = ConcurrentHashMap.newKeySet();
    private volatile boolean staminaBackroomsOnly;
    private BukkitTask tickTask;

    public record StaminaTickResult(
            int prevStamina,
            int stamina,
            boolean tired,
            boolean forceStopSprint,
            boolean shouldResumeSprint,
            float exhaustionToAdd,
            boolean slowModifierActive,
            int glyphFrame,
            boolean showActionBar,
            // Normalized fade luminance in [0..1] over FADE_DURATION_MS after reaching MAX_STAMINA.
            float fadeAlpha
    ) {
        public char glyphChar() {
            return (char) (STAMINA_GLYPH_EMPTY + glyphFrame);
        }
    }

    public StaminaController(TheBackConfig config, Predicate<UUID> actionBarBlocked) {
        this(
                new ConcurrentHashMap<>(),
                Objects.requireNonNull(config, "config").mechanics().staminaBackroomsOnly(),
                actionBarBlocked
        );
    }

    public StaminaController(
            Map<UUID, PlayerMechanicsState> states,
            TheBackConfig config,
            Predicate<UUID> actionBarBlocked
    ) {
        this(
                states,
                Objects.requireNonNull(config, "config").mechanics().staminaBackroomsOnly(),
                actionBarBlocked
        );
    }

    public StaminaController(
            Map<UUID, PlayerMechanicsState> states,
            boolean staminaBackroomsOnly,
            Predicate<UUID> actionBarBlocked
    ) {
        this.states = Objects.requireNonNull(states, "states");
        this.staminaBackroomsOnly = staminaBackroomsOnly;
        this.actionBarBlocked = actionBarBlocked != null ? actionBarBlocked : id -> false;
    }

    public void applyConfig(TheBackConfig config) {
        Objects.requireNonNull(config, "config");
        this.staminaBackroomsOnly = config.mechanics().staminaBackroomsOnly();
    }

    public boolean isStaminaBackroomsOnly() {
        return staminaBackroomsOnly;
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
        long nowMs = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            tick(player, nowMs);
        }
    }

    public void tick(Player player) {
        tick(player, System.currentTimeMillis());
    }

    public void tick(Player player, long nowMs) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID id = player.getUniqueId();
        boolean inBackrooms = BackroomsLevelId.isBackroomsWorld(player.getWorld());
        if (staminaBackroomsOnly && !inBackrooms) {
            activeInTrackedWorld.remove(id);
            PlayerMechanicsState state = states.get(id);
            if (state != null) {
                clearActionBarIfShown(player, state);
                state.resetStamina();
            }
            removeSlowModifier(player);
            return;
        }

        boolean wasOutside = activeInTrackedWorld.add(id);
        PlayerMechanicsState state = states.computeIfAbsent(id, ignored -> new PlayerMechanicsState());
        seedSprintOnEntry(state, wasOutside, player.isSprinting());
        GameMode mode = player.getGameMode();
        boolean creativeOrSpectator = mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR;

        StaminaTickResult result = tickState(
                state,
                creativeOrSpectator,
                player.isSprinting(),
                player.isSneaking(),
                nowMs
        );

        if (result.exhaustionToAdd() > 0.0f) {
            player.setExhaustion(Math.min(40.0f, player.getExhaustion() + result.exhaustionToAdd()));
        }

        if (result.forceStopSprint() && player.isSprinting()) {
            setSprintingProgrammatically(player, false);
        } else if (result.shouldResumeSprint() && !player.isSprinting()) {
            setSprintingProgrammatically(player, true);
        }

        updateSlowModifier(player, result.slowModifierActive());
        updateActionBar(player, state, result);
    }

    /**
     * Pure headless stamina tick matching upstream {@code PlayerComponent.updateStamina()},
     * {@code ContinuedSprintFix}, and {@code StaminaBar} fade timing.
     */
    public static StaminaTickResult tickState(
            PlayerMechanicsState state,
            boolean creativeOrSpectator,
            boolean sprinting,
            boolean sneaking,
            long nowMs
    ) {
        Objects.requireNonNull(state, "state");
        int prevStamina = state.getStamina();
        int stamina = prevStamina;

        if (!creativeOrSpectator) {
            if (sprinting) {
                stamina--;
            } else {
                stamina = Math.min(stamina + 1, MAX_STAMINA);
            }
        } else {
            stamina = MAX_STAMINA;
        }

        if (stamina <= MIN_STAMINA) {
            stamina = MIN_STAMINA;
            state.setTired(true);
        }
        state.setStamina(stamina);

        boolean forceStopSprint = false;
        boolean shouldResumeSprint = false;
        float exhaustionToAdd = 0.0f;
        boolean effectiveSprinting = sprinting;

        if (state.isTired()) {
            exhaustionToAdd = TIRED_EXHAUSTION_PER_TICK;
            if (stamina > TIRED_CLEAR_THRESHOLD) {
                state.setTired(false);
            } else {
                forceStopSprint = true;
                effectiveSprinting = false;
            }
        }

        if (!state.isTired() && !state.shouldStopSprinting()) {
            shouldResumeSprint = true;
            effectiveSprinting = true;
        }

        boolean slowModifierActive = (!sneaking && !effectiveSprinting) || state.isTired();

        boolean showActionBar;
        float fadeAlpha;
        if (stamina < MAX_STAMINA) {
            state.setFullStaminaSinceMs(null);
            showActionBar = true;
            fadeAlpha = 1.0f;
        } else {
            if (prevStamina < MAX_STAMINA) {
                state.setFullStaminaSinceMs(nowMs);
            }
            Long fullSince = state.getFullStaminaSinceMs();
            if (fullSince == null) {
                showActionBar = false;
                fadeAlpha = 0.0f;
            } else {
                long elapsed = Math.max(0L, nowMs - fullSince);
                if (elapsed < FADE_DURATION_MS) {
                    showActionBar = true;
                    fadeAlpha = 1.0f - (elapsed / (float) FADE_DURATION_MS);
                } else {
                    state.setFullStaminaSinceMs(null);
                    showActionBar = false;
                    fadeAlpha = 0.0f;
                }
            }
        }

        int frame = glyphFrame(stamina);
        return new StaminaTickResult(
                prevStamina,
                stamina,
                state.isTired(),
                forceStopSprint,
                shouldResumeSprint,
                exhaustionToAdd,
                slowModifierActive,
                frame,
                showActionBar,
                fadeAlpha
        );
    }

    /**
     * Maps {@code stamina} in {@code [0..300]} to one of the 17 glyph frames {@code [0..16]}.
     */
    public static int glyphFrame(int stamina) {
        int clamped = Math.clamp(stamina, MIN_STAMINA, MAX_STAMINA);
        return Math.clamp(Math.round((clamped / (float) MAX_STAMINA) * (STAMINA_FRAME_COUNT - 1)), 0, STAMINA_FRAME_COUNT - 1);
    }

    /**
     * Seeds {@code wantsSprint} on the first tick after entering a tracked Backrooms world when the
     * player is already sprinting and not tired, without keeping it sticky on subsequent ticks.
     */
    static void seedSprintOnEntry(PlayerMechanicsState state, boolean wasOutside, boolean sprinting) {
        if (wasOutside && sprinting && !state.isTired()) {
            state.setWantsSprint(true);
        }
    }

    /**
     * Builds the Adventure ActionBar component for the given stamina value using {@code theback:overlays}
     * at full luminance ({@code fadeAlpha = 1.0f}).
     */
    public static Component staminaGlyph(int stamina) {
        return staminaGlyph(stamina, 1.0f);
    }

    /**
     * Builds the Adventure ActionBar component for the given stamina value using {@code theback:overlays},
     * dimming luminance linearly via {@link TextColor} when {@code fadeAlpha < 0.999f}.
     */
    public static Component staminaGlyph(int stamina, float fadeAlpha) {
        char glyph = (char) (STAMINA_GLYPH_EMPTY + glyphFrame(stamina));
        Component component = Component.text(String.valueOf(glyph)).font(OVERLAYS_FONT);
        if (fadeAlpha < 0.999f) {
            int ch = Math.clamp(Math.round(255.0f * fadeAlpha), 0, 255);
            component = component.color(TextColor.color(ch, ch, ch));
        }
        return component;
    }

    public static boolean shouldApplySlowModifier(boolean sneaking, boolean sprinting, boolean tired) {
        return (!sneaking && !sprinting) || tired;
    }

    public PlayerMechanicsState getState(UUID playerId) {
        return playerId == null ? null : states.get(playerId);
    }

    public PlayerMechanicsState getOrCreateState(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return states.computeIfAbsent(playerId, ignored -> new PlayerMechanicsState());
    }

    public int getStamina(UUID playerId) {
        PlayerMechanicsState state = getState(playerId);
        return state != null ? state.getStamina() : MAX_STAMINA;
    }

    public boolean isTired(UUID playerId) {
        PlayerMechanicsState state = getState(playerId);
        return state != null && state.isTired();
    }

    public void restorePlayer(Player player) {
        if (player == null) {
            return;
        }
        activeInTrackedWorld.remove(player.getUniqueId());
        removeSlowModifier(player);
        PlayerMechanicsState state = states.get(player.getUniqueId());
        if (state != null) {
            clearActionBarIfShown(player, state);
            state.resetStamina();
        }
    }

    public void restoreAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            removeSlowModifier(player);
            PlayerMechanicsState state = states.get(player.getUniqueId());
            if (state != null) {
                clearActionBarIfShown(player, state);
                state.resetStamina();
            }
        }
        programmaticSprintUpdate.clear();
        activeInTrackedWorld.clear();
        states.clear();
    }

    public void cleanupAll() {
        stop();
        restoreAll();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerToggleSprint(PlayerToggleSprintEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (programmaticSprintUpdate.contains(id)) {
            return;
        }
        PlayerMechanicsState state = states.computeIfAbsent(id, ignored -> new PlayerMechanicsState());
        state.setShouldStopSprinting(!event.isSprinting());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (staminaBackroomsOnly && !BackroomsLevelId.isBackroomsWorld(player.getWorld())) {
            restorePlayer(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        PlayerMechanicsState state = states.get(player.getUniqueId());
        if (state != null) {
            clearActionBarIfShown(player, state);
            state.resetStamina();
        }
        removeSlowModifier(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        programmaticSprintUpdate.remove(id);
        activeInTrackedWorld.remove(id);
        removeSlowModifier(player);
        states.remove(id);
    }

    private void setSprintingProgrammatically(Player player, boolean sprinting) {
        UUID id = player.getUniqueId();
        programmaticSprintUpdate.add(id);
        try {
            player.setSprinting(sprinting);
        } finally {
            programmaticSprintUpdate.remove(id);
        }
    }

    private void updateSlowModifier(Player player, boolean active) {
        AttributeInstance attr = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attr == null) {
            return;
        }
        AttributeModifier existing = attr.getModifier(SLOW_SPEED_MODIFIER_KEY);
        if (active) {
            if (existing == null) {
                attr.addTransientModifier(new AttributeModifier(
                        SLOW_SPEED_MODIFIER_KEY,
                        SLOW_SPEED_AMOUNT,
                        SLOW_SPEED_OPERATION
                ));
            }
        } else if (existing != null) {
            attr.removeModifier(SLOW_SPEED_MODIFIER_KEY);
        }
    }

    private void removeSlowModifier(Player player) {
        AttributeInstance attr = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attr == null) {
            return;
        }
        if (attr.getModifier(SLOW_SPEED_MODIFIER_KEY) != null) {
            attr.removeModifier(SLOW_SPEED_MODIFIER_KEY);
        }
    }

    private void clearActionBarIfShown(Player player, PlayerMechanicsState state) {
        if (state.isActionBarShown() && !actionBarBlocked.test(player.getUniqueId())) {
            player.sendActionBar(Component.empty());
        }
    }

    private void updateActionBar(Player player, PlayerMechanicsState state, StaminaTickResult result) {
        if (actionBarBlocked.test(player.getUniqueId())) {
            state.setActionBarShown(false);
            return;
        }
        if (result.showActionBar()) {
            player.sendActionBar(staminaGlyph(result.stamina(), result.fadeAlpha()));
            state.setActionBarShown(true);
        } else if (state.isActionBarShown()) {
            player.sendActionBar(Component.empty());
            state.setActionBarShown(false);
        }
    }
}
