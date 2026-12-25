package com.theback.mechanics;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.FoodProperties;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * Factory and consumption listener for Backrooms custom food items ({@code theback:backshroom} and
 * {@code theback:canned_food}), matching upstream {@code ModFoodComponents}, {@code Backshroom},
 * and {@code CannedFood}.
 *
 * <p>Probabilistic status effects ({@code 10%} Nausea III / {@code 5%} Poison III) are applied in
 * {@link #onConsumeEffects(PlayerItemConsumeEvent)} at {@link EventPriority#MONITOR} rather than in
 * {@link DataComponentTypes#CONSUMABLE} to guarantee each uncancelled bite rolls exactly once.
 */
public final class BackroomsItems implements Listener {
    public static final NamespacedKey ITEM_ID_KEY = new NamespacedKey("theback", "item_id");

    public static final String BACKSHROOM_ID = "theback:backshroom";
    public static final String CANNED_FOOD_ID = "theback:canned_food";

    public static final NamespacedKey BACKSHROOM_MODEL = new NamespacedKey("theback", "backshroom");
    public static final NamespacedKey CANNED_FOOD_MODEL = new NamespacedKey("theback", "canned_food");

    public static final int BACKSHROOM_CMD = 1003;
    public static final int CANNED_FOOD_CMD = 1004;

    public static final int BACKSHROOM_MAX_STACK = 64;
    public static final int BACKSHROOM_NUTRITION = 3;
    public static final float BACKSHROOM_SATURATION = 2.4f;
    public static final float BACKSHROOM_EFFECT_CHANCE = 0.10f;
    public static final int BACKSHROOM_EFFECT_DURATION_TICKS = 200;
    public static final int BACKSHROOM_EFFECT_AMPLIFIER = 2;

    public static final int CANNED_FOOD_NUTRITION = 5;
    public static final float CANNED_FOOD_SATURATION = 8.0f;
    public static final float CANNED_FOOD_EFFECT_CHANCE = 0.05f;
    public static final int CANNED_FOOD_EFFECT_DURATION_TICKS = 200;
    public static final int CANNED_FOOD_EFFECT_AMPLIFIER = 2;

    public static final float DEFAULT_CONSUME_SECONDS = 1.6f;

    private static final Component BACKSHROOM_NAME = Component.text("Backshrooms")
            .decoration(TextDecoration.ITALIC, false);
    private static final List<Component> BACKSHROOM_LORE = List.of(
            Component.text("If you've got nothing else to eat", NamedTextColor.DARK_PURPLE)
                    .decoration(TextDecoration.ITALIC, true)
    );

    private static final Component CANNED_FOOD_NAME = Component.text("Canned Food")
            .decoration(TextDecoration.ITALIC, false);
    private static final List<Component> CANNED_FOOD_LORE = List.of(
            Component.text("Could be rotten", NamedTextColor.DARK_PURPLE)
                    .decoration(TextDecoration.ITALIC, true)
    );

    private final Random random;

    public record FoodEffectSpec(
            String itemId,
            int nutrition,
            float saturation,
            float effectChance,
            String effectName,
            int durationTicks,
            int amplifier
    ) {}

    private static final FoodEffectSpec BACKSHROOM_SPEC = new FoodEffectSpec(
            BACKSHROOM_ID,
            BACKSHROOM_NUTRITION,
            BACKSHROOM_SATURATION,
            BACKSHROOM_EFFECT_CHANCE,
            "nausea",
            BACKSHROOM_EFFECT_DURATION_TICKS,
            BACKSHROOM_EFFECT_AMPLIFIER
    );

    private static final FoodEffectSpec CANNED_FOOD_SPEC = new FoodEffectSpec(
            CANNED_FOOD_ID,
            CANNED_FOOD_NUTRITION,
            CANNED_FOOD_SATURATION,
            CANNED_FOOD_EFFECT_CHANCE,
            "poison",
            CANNED_FOOD_EFFECT_DURATION_TICKS,
            CANNED_FOOD_EFFECT_AMPLIFIER
    );

    public BackroomsItems() {
        this(new Random());
    }

    public BackroomsItems(Random random) {
        this.random = Objects.requireNonNull(random, "random");
    }

    public static FoodEffectSpec specFor(String itemId) {
        if (BACKSHROOM_ID.equals(itemId)) {
            return BACKSHROOM_SPEC;
        }
        if (CANNED_FOOD_ID.equals(itemId)) {
            return CANNED_FOOD_SPEC;
        }
        throw new IllegalArgumentException("Unknown Backrooms food item ID: " + itemId);
    }

    public static ItemStack createBackshroom(int count) {
        if (count < 1 || count > BACKSHROOM_MAX_STACK) {
            throw new IllegalArgumentException("Backshroom count out of [1.." + BACKSHROOM_MAX_STACK + "]: " + count);
        }
        ItemStack stack = new ItemStack(Material.MUSHROOM_STEW, count);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(BACKSHROOM_NAME);
            meta.lore(BACKSHROOM_LORE);
            meta.setItemModel(BACKSHROOM_MODEL);
            meta.setCustomModelData(BACKSHROOM_CMD);
            meta.getPersistentDataContainer().set(ITEM_ID_KEY, PersistentDataType.STRING, BACKSHROOM_ID);
            stack.setItemMeta(meta);
        }
        // Apply DataComponents after setItemMeta so meta never reverts them.
        stack.setData(DataComponentTypes.MAX_STACK_SIZE, BACKSHROOM_MAX_STACK);
        stack.unsetData(DataComponentTypes.USE_REMAINDER);
        stack.setData(
                DataComponentTypes.FOOD,
                FoodProperties.food()
                        .nutrition(BACKSHROOM_NUTRITION)
                        .saturation(BACKSHROOM_SATURATION)
                        .canAlwaysEat(false)
                        .build()
        );
        stack.setData(
                DataComponentTypes.CONSUMABLE,
                Consumable.consumable()
                        .consumeSeconds(DEFAULT_CONSUME_SECONDS)
                        .animation(ItemUseAnimation.EAT)
                        .hasConsumeParticles(true)
                        .build()
        );
        return stack;
    }

    public static ItemStack createCannedFood(int count) {
        if (count < 1 || count > 64) {
            throw new IllegalArgumentException("Canned food count out of [1..64]: " + count);
        }
        ItemStack stack = new ItemStack(Material.COOKED_BEEF, count);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(CANNED_FOOD_NAME);
            meta.lore(CANNED_FOOD_LORE);
            meta.setItemModel(CANNED_FOOD_MODEL);
            meta.setCustomModelData(CANNED_FOOD_CMD);
            meta.getPersistentDataContainer().set(ITEM_ID_KEY, PersistentDataType.STRING, CANNED_FOOD_ID);
            stack.setItemMeta(meta);
        }
        stack.setData(
                DataComponentTypes.FOOD,
                FoodProperties.food()
                        .nutrition(CANNED_FOOD_NUTRITION)
                        .saturation(CANNED_FOOD_SATURATION)
                        .canAlwaysEat(false)
                        .build()
        );
        stack.setData(
                DataComponentTypes.CONSUMABLE,
                Consumable.consumable()
                        .consumeSeconds(DEFAULT_CONSUME_SECONDS)
                        .animation(ItemUseAnimation.EAT)
                        .hasConsumeParticles(true)
                        .build()
        );
        return stack;
    }

    public static Optional<String> getItemId(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return Optional.empty();
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(meta.getPersistentDataContainer().get(ITEM_ID_KEY, PersistentDataType.STRING));
    }

    public static boolean isBackshroom(ItemStack item) {
        return BACKSHROOM_ID.equals(getItemId(item).orElse(null));
    }

    public static boolean isCannedFood(ItemStack item) {
        return CANNED_FOOD_ID.equals(getItemId(item).orElse(null));
    }

    public static boolean shouldTriggerEffect(float roll, float chance) {
        return roll < chance;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (!isBackshroom(event.getItem())) {
            return;
        }
        // Defense-in-depth alongside unset USE_REMAINDER: never return a wooden bowl.
        ItemStack replacement = event.getReplacement();
        if (replacement != null && replacement.getType() == Material.BOWL) {
            event.setReplacement(ItemStack.empty());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsumeEffects(PlayerItemConsumeEvent event) {
        Optional<String> itemId = getItemId(event.getItem());
        if (itemId.isEmpty()) {
            return;
        }
        String id = itemId.get();
        if (BACKSHROOM_ID.equals(id)) {
            if (shouldTriggerEffect(random.nextFloat(), BACKSHROOM_EFFECT_CHANCE)) {
                event.getPlayer().addPotionEffect(new PotionEffect(
                        PotionEffectType.NAUSEA,
                        BACKSHROOM_EFFECT_DURATION_TICKS,
                        BACKSHROOM_EFFECT_AMPLIFIER
                ));
            }
        } else if (CANNED_FOOD_ID.equals(id)) {
            if (shouldTriggerEffect(random.nextFloat(), CANNED_FOOD_EFFECT_CHANCE)) {
                event.getPlayer().addPotionEffect(new PotionEffect(
                        PotionEffectType.POISON,
                        CANNED_FOOD_EFFECT_DURATION_TICKS,
                        CANNED_FOOD_EFFECT_AMPLIFIER
                ));
            }
        }
    }
}
