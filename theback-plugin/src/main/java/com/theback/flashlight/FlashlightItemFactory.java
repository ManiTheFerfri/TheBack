package com.theback.flashlight;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * Factory and predicate helpers for the Backrooms flashlight item pair.
 *
 * <p>Uses distinct base materials ({@link Material#CARROT_ON_A_STICK} for OFF and
 * {@link Material#WARPED_FUNGUS_ON_A_STICK} for ON) so Iris shaders can distinguish held state via
 * {@code heldItemId}.
 */
public final class FlashlightItemFactory {
    public static final NamespacedKey FLASHLIGHT_PDC_KEY = new NamespacedKey("theback", "flashlight");
    public static final NamespacedKey MODEL_OFF = new NamespacedKey("theback", "flashlight_off");
    public static final NamespacedKey MODEL_ON = new NamespacedKey("theback", "flashlight_on");
    public static final int CUSTOM_MODEL_DATA_OFF = 1001;
    public static final int CUSTOM_MODEL_DATA_ON = 1002;

    private static final Component DISPLAY_NAME = Component.text("Flashlight", NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false);

    private FlashlightItemFactory() {
    }

    public static ItemStack createFlashlightOff() {
        return createFlashlight(Material.CARROT_ON_A_STICK, MODEL_OFF, CUSTOM_MODEL_DATA_OFF);
    }

    public static ItemStack createFlashlightOn() {
        return createFlashlight(Material.WARPED_FUNGUS_ON_A_STICK, MODEL_ON, CUSTOM_MODEL_DATA_ON);
    }

    public static boolean isFlashlight(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        Byte marker = meta.getPersistentDataContainer().get(FLASHLIGHT_PDC_KEY, PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    public static boolean isFlashlightOn(ItemStack item) {
        return isFlashlight(item) && item.getType() == Material.WARPED_FUNGUS_ON_A_STICK;
    }

    public static boolean isFlashlightOff(ItemStack item) {
        return isFlashlight(item) && item.getType() == Material.CARROT_ON_A_STICK;
    }

    private static ItemStack createFlashlight(Material material, NamespacedKey itemModel, int legacyCmd) {
        ItemStack stack = new ItemStack(material, 1);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(DISPLAY_NAME);
            meta.setItemModel(itemModel);
            meta.setCustomModelData(legacyCmd);
            meta.getPersistentDataContainer().set(FLASHLIGHT_PDC_KEY, PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
