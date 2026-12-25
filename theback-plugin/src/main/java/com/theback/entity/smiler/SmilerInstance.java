package com.theback.entity.smiler;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Locale;

/**
 * Runtime state and pure-Java math/model helpers for a single Smiler {@link ItemDisplay} entity.
 *
 * <p>Uses a {@code 2.75m} vertical-billboard paper quad centered at {@code floorY + 1.375}
 * so the rendered sprite spans {@code [floorY, floorY + 2.75]} with full emissive brightness
 * ({@code 15, 15}) and 10 quantized alpha frames ({@code a01..a10}, legacy CMD {@code 1101..1130}).
 */
public final class SmilerInstance {
    public static final int MIN_VARIANT = 1;
    public static final int MAX_VARIANT = 3;
    public static final int ALPHA_FRAME_COUNT = 10;
    public static final int BASE_LEGACY_CMD = 1100;

    public static final int INITIAL_LIVE_TIME = 100;
    public static final int INITIAL_FINAL_TICKS = 20;
    public static final int FADE_IN_TICKS = 30;
    public static final float FADE_DENOMINATOR = 30.0f;
    public static final float OPACITY_EMPTY_THRESHOLD = 0.01f;

    public static final float DISPLAY_SCALE = 2.75f;
    public static final double DISPLAY_CENTER_Y_OFFSET = 1.375;
    public static final double EYE_HEIGHT_OFFSET = 1.7;

    public static final double ACTIVE_RANGE_HORIZONTAL = 15.0;
    public static final double ACTIVE_RANGE_VERTICAL = 1.0;
    public static final double ACTIVE_RANGE_SQ = ACTIVE_RANGE_HORIZONTAL * ACTIVE_RANGE_HORIZONTAL;
    public static final double STARE_THRESHOLD_FACTOR = 0.35;

    private static final double EPSILON = 1e-6;

    private final int variant;
    private final String worldKey;
    private final double x;
    private final double y;
    private final double z;
    private ItemDisplay display;

    private int age = 0;
    private int liveTime = INITIAL_LIVE_TIME;
    private int finalTicks = INITIAL_FINAL_TICKS;
    private boolean disappearing = false;
    private boolean discarded = false;
    private float opacity = 0.0f;
    private float maxOpacity = 0.0f;
    private int lastAppliedFrame = -1;

    public SmilerInstance(int variant, String worldKey, double x, double y, double z, ItemDisplay display) {
        validateVariant(variant);
        this.variant = variant;
        this.worldKey = worldKey;
        this.x = x;
        this.y = y;
        this.z = z;
        this.display = display;
    }

    /**
     * Pure-Java constructor for headless unit testing without a Bukkit {@link ItemDisplay}.
     */
    public SmilerInstance(int variant, double x, double y, double z) {
        this(variant, null, x, y, z, null);
    }

    public static void validateVariant(int variant) {
        if (variant < MIN_VARIANT || variant > MAX_VARIANT) {
            throw new IllegalArgumentException(
                    "Smiler variant must be in [" + MIN_VARIANT + ", " + MAX_VARIANT + "], got " + variant);
        }
    }

    public static void validateAlphaFrame(int alphaFrame) {
        if (alphaFrame < 1 || alphaFrame > ALPHA_FRAME_COUNT) {
            throw new IllegalArgumentException(
                    "Smiler alphaFrame must be in [1, " + ALPHA_FRAME_COUNT + "], got " + alphaFrame);
        }
    }

    /**
     * Maps {@code opacity} to a quantized alpha frame {@code 1..10}, or {@code 0} (empty item)
     * when {@code opacity <= 0.01f} or non-finite.
     */
    public static int opacityToAlphaFrame(float opacity) {
        if (!Float.isFinite(opacity) || opacity <= OPACITY_EMPTY_THRESHOLD) {
            return 0;
        }
        return Math.clamp((int) Math.ceil(opacity * 10.0f), 1, ALPHA_FRAME_COUNT);
    }

    /**
     * Returns the zero-padded resourcepack item model ID, e.g. {@code "theback:smiler_1_a01"}.
     */
    public static String modelId(int variant, int alphaFrame) {
        validateVariant(variant);
        validateAlphaFrame(alphaFrame);
        return String.format(Locale.ROOT, "theback:smiler_%d_a%02d", variant, alphaFrame);
    }

    /**
     * Returns the {@link NamespacedKey} for {@code theback:smiler_<variant>_a<01..10>}.
     */
    public static NamespacedKey modelKey(int variant, int alphaFrame) {
        validateVariant(variant);
        validateAlphaFrame(alphaFrame);
        return new NamespacedKey("theback", String.format(Locale.ROOT, "smiler_%d_a%02d", variant, alphaFrame));
    }

    /**
     * Returns the legacy {@code CustomModelData} integer ({@code 1101..1130}) matching
     * {@code resourcepack/carrier-manifest.json}.
     */
    public static int legacyCustomModelData(int variant, int alphaFrame) {
        validateVariant(variant);
        validateAlphaFrame(alphaFrame);
        return BASE_LEGACY_CMD + (variant - 1) * ALPHA_FRAME_COUNT + alphaFrame;
    }

    /**
     * Builds the {@link Material#PAPER} display stack for the given variant/frame, or returns
     * {@code null} when {@code alphaFrame <= 0}.
     */
    public static ItemStack createDisplayItem(int variant, int alphaFrame) {
        if (alphaFrame <= 0) {
            return null;
        }
        ItemStack item = new ItemStack(Material.PAPER, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setItemModel(modelKey(variant, alphaFrame));
            meta.setCustomModelData(legacyCustomModelData(variant, alphaFrame));
            item.setItemMeta(meta);
        }
        return item;
    }

    public static double displayCenterY(double floorY) {
        return floorY + DISPLAY_CENTER_Y_OFFSET;
    }

    public static double eyeY(double floorY) {
        return floorY + EYE_HEIGHT_OFFSET;
    }

    /**
     * Checks whether a player position lies within the active {@code 15m} range and {@code 1m}
     * vertical band around a Smiler at {@code (smilerX, smilerY, smilerZ)} (matching upstream
     * {@code expand(15, 1, 15)} for stare/LOS checks).
     */
    public static boolean isInActiveRange(
            double playerX, double playerY, double playerZ,
            double smilerX, double smilerY, double smilerZ
    ) {
        double dx = playerX - smilerX;
        double dy = playerY - smilerY;
        double dz = playerZ - smilerZ;
        if (Math.abs(dy) > ACTIVE_RANGE_VERTICAL) {
            return false;
        }
        return (dx * dx + dy * dy + dz * dz) <= ACTIVE_RANGE_SQ;
    }

    /**
     * Checks whether a player position lies within the {@code 15m} spherical keep-alive range
     * around a Smiler (matching upstream {@code getClosestPlayer(this, 15)} so jumping vertically
     * does not permanently dispel a Smiler).
     */
    public static boolean isInKeepAliveRange(
            double playerX, double playerY, double playerZ,
            double smilerX, double smilerY, double smilerZ
    ) {
        double dx = playerX - smilerX;
        double dy = playerY - smilerY;
        double dz = playerZ - smilerZ;
        return (dx * dx + dy * dy + dz * dz) <= ACTIVE_RANGE_SQ;
    }

    /**
     * Exact upstream Enderman-derived stare check targeting Smiler eye height {@code smilerY + 1.7}.
     */
    public static boolean isPlayerStaring(
            double lookX, double lookY, double lookZ,
            double playerEyeX, double playerEyeY, double playerEyeZ,
            double smilerX, double smilerY, double smilerZ,
            boolean canSee
    ) {
        if (!canSee) {
            return false;
        }
        double toX = smilerX - playerEyeX;
        double toY = eyeY(smilerY) - playerEyeY;
        double toZ = smilerZ - playerEyeZ;
        double dist = Math.sqrt(toX * toX + toY * toY + toZ * toZ);
        double lookLen = Math.sqrt(lookX * lookX + lookY * lookY + lookZ * lookZ);
        if (dist <= EPSILON || lookLen <= EPSILON) {
            return false;
        }
        double dot = (lookX / lookLen) * (toX / dist)
                + (lookY / lookLen) * (toY / dist)
                + (lookZ / lookLen) * (toZ / dist);
        return dot > 1.0 - (STARE_THRESHOLD_FACTOR / dist);
    }

    /**
     * Returns {@code true} when a player with an active flashlight is staring directly at the
     * Smiler with unobstructed line of sight.
     */
    public static boolean shouldDispel(
            double lookX, double lookY, double lookZ,
            double playerEyeX, double playerEyeY, double playerEyeZ,
            double smilerX, double smilerY, double smilerZ,
            boolean canSee,
            boolean flashlightOn
    ) {
        return flashlightOn && isPlayerStaring(
                lookX, lookY, lookZ,
                playerEyeX, playerEyeY, playerEyeZ,
                smilerX, smilerY, smilerZ,
                canSee
        );
    }

    /**
     * Advances this Smiler's lifetime, fade-in, and fade-out state by one server tick.
     */
    public void tickLifecycle(boolean hasPlayerInRange, boolean dispelledByPlayer) {
        if (discarded) {
            return;
        }
        age++;
        if (!disappearing) {
            if (age <= FADE_IN_TICKS) {
                opacity = Math.min((float) age / FADE_DENOMINATOR, 1.0f);
                maxOpacity = opacity;
            }
            if (!hasPlayerInRange || dispelledByPlayer) {
                disappearing = true;
            }
            if (liveTime > 0) {
                liveTime--;
            } else {
                disappearing = true;
            }
        }
        if (disappearing) {
            finalTicks--;
            opacity = ((float) Math.max(0, finalTicks) / FADE_DENOMINATOR) * maxOpacity;
            if (finalTicks <= 0) {
                discard();
            }
        }
    }

    /**
     * Pushes the current quantized alpha frame item stack to the backing {@link ItemDisplay}
     * whenever the frame changes.
     */
    public void syncDisplayFrame() {
        ItemDisplay entity = this.display;
        if (entity == null || discarded) {
            return;
        }
        if (!entity.isValid()) {
            discarded = true;
            this.display = null;
            return;
        }
        int frame = getAlphaFrame();
        if (frame == lastAppliedFrame) {
            return;
        }
        lastAppliedFrame = frame;
        entity.setItemStack(createDisplayItem(variant, frame));
    }

    public void startDisappearing() {
        if (!discarded) {
            this.disappearing = true;
        }
    }

    public void discard() {
        if (discarded) {
            return;
        }
        discarded = true;
        opacity = 0.0f;
        ItemDisplay entity = this.display;
        this.display = null;
        if (entity != null) {
            entity.remove();
        }
    }

    public int getVariant() {
        return variant;
    }

    public String getWorldKey() {
        return worldKey;
    }

    public double getX() {
        return x;
    }

    public double getY() {
        return y;
    }

    public double getZ() {
        return z;
    }

    public double getDisplayCenterY() {
        return displayCenterY(y);
    }

    public double getEyeY() {
        return eyeY(y);
    }

    public ItemDisplay getDisplay() {
        return display;
    }

    public int getAge() {
        return age;
    }

    public int getLiveTime() {
        return liveTime;
    }

    public int getFinalTicks() {
        return finalTicks;
    }

    public boolean isDisappearing() {
        return disappearing;
    }

    public boolean isDiscarded() {
        return discarded;
    }

    public float getOpacity() {
        return opacity;
    }

    public float getMaxOpacity() {
        return maxOpacity;
    }

    public int getAlphaFrame() {
        return opacityToAlphaFrame(opacity);
    }
}
