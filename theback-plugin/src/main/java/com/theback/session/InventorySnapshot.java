package com.theback.session;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable, versioned binary-serializable snapshot of a player's Overworld inventory and vitals.
 *
 * <p>Uses a pure Java {@link DataOutputStream}/{@link DataInputStream} format with zero CraftBukkit
 * dependency in {@link #encode()}/{@link #decode(byte[])} and overflow-list codecs so unit tests
 * run headlessly.
 *
 * <p>{@code armor} (4 slots), {@code offhand} (1 nullable slot), and {@code overflow} (cursor and
 * transient open-menu input slots) are stored separately — {@code getExtraContents()} is never
 * serialized separately because in Bukkit it is {@code [offhand]}.
 */
public final class InventorySnapshot {
    public static final int MAIN_SIZE = 36;
    public static final int ARMOR_SIZE = 4;

    private static final int SNAPSHOT_MAGIC = 0x54424953; // "TBIS"
    private static final int SNAPSHOT_VERSION = 1;

    private static final int OVERFLOW_MAGIC = 0x54424F56; // "TBOV"
    private static final int OVERFLOW_VERSION = 1;

    private static final int MAX_ITEM_BYTES = 16 * 1024 * 1024;
    private static final int MAX_OVERFLOW_ITEMS = 4096;

    private static final int[] EMPTY_SLOTS = new int[0];
    private static final int[] CRAFTING_SLOTS = {1, 2, 3, 4};
    private static final int[] WORKBENCH_SLOTS = {1, 2, 3, 4, 5, 6, 7, 8, 9};
    private static final int[] ANVIL_SLOTS = {0, 1};
    private static final int[] ENCHANTING_SLOTS = {0, 1};
    private static final int[] GRINDSTONE_SLOTS = {0, 1};
    private static final int[] SMITHING_SLOTS = {0, 1, 2};
    private static final int[] STONECUTTER_SLOTS = {0};
    private static final int[] LOOM_SLOTS = {0, 1, 2};
    private static final int[] CARTOGRAPHY_SLOTS = {0, 1};
    private static final int[] BEACON_SLOTS = {0};
    private static final int[] MERCHANT_SLOTS = {0, 1};

    private final byte[][] main;
    private final byte[][] armor;
    private final byte[] offhand;
    private final List<byte[]> overflow;
    private final int level;
    private final float exp;
    private final double health;
    private final int foodLevel;
    private final float saturation;

    public InventorySnapshot(
            byte[][] main,
            byte[][] armor,
            byte[] offhand,
            List<byte[]> overflow,
            int level,
            float exp,
            double health,
            int foodLevel,
            float saturation
    ) {
        Objects.requireNonNull(main, "main");
        Objects.requireNonNull(armor, "armor");
        Objects.requireNonNull(overflow, "overflow");
        if (main.length != MAIN_SIZE) {
            throw new IllegalArgumentException("main must have length " + MAIN_SIZE + ", got " + main.length);
        }
        if (armor.length != ARMOR_SIZE) {
            throw new IllegalArgumentException("armor must have length " + ARMOR_SIZE + ", got " + armor.length);
        }
        if (overflow.size() > MAX_OVERFLOW_ITEMS) {
            throw new IllegalArgumentException("overflow exceeds max item count " + MAX_OVERFLOW_ITEMS);
        }

        this.main = cloneSlotArray(main, "main");
        this.armor = cloneSlotArray(armor, "armor");
        this.offhand = cloneNullable(offhand, "offhand");

        List<byte[]> overflowCopy = new ArrayList<>(overflow.size());
        for (int i = 0; i < overflow.size(); i++) {
            byte[] entry = overflow.get(i);
            if (entry == null) {
                throw new IllegalArgumentException("overflow entry at index " + i + " must not be null");
            }
            if (entry.length > MAX_ITEM_BYTES) {
                throw new IllegalArgumentException("overflow entry at index " + i + " exceeds max byte size");
            }
            overflowCopy.add(entry.clone());
        }
        this.overflow = Collections.unmodifiableList(overflowCopy);

        this.level = level;
        this.exp = exp;
        this.health = health;
        this.foodLevel = foodLevel;
        this.saturation = saturation;
    }

    public static InventorySnapshot empty() {
        return new InventorySnapshot(
                new byte[MAIN_SIZE][],
                new byte[ARMOR_SIZE][],
                null,
                List.of(),
                0,
                0.0f,
                20.0,
                20,
                5.0f
        );
    }

    /**
     * Returns input-only slot indices for transient open menus whose contents would otherwise be
     * returned or dropped by {@code AbstractContainerMenu#removed} / {@code clearContainer} on close.
     *
     * <p>Output/result slots and persistent block containers (chests, furnaces, barrels, etc.)
     * are strictly excluded.
     */
    public static int[] transientMenuInputSlots(InventoryType type) {
        return type == null ? EMPTY_SLOTS.clone() : transientMenuInputSlots(type.name());
    }

    /**
     * String-keyed overload so headless unit tests can verify slot mappings without triggering
     * Paper's {@code InventoryType.<clinit>} registry bootstrap.
     */
    public static int[] transientMenuInputSlots(String inventoryTypeName) {
        if (inventoryTypeName == null) {
            return EMPTY_SLOTS.clone();
        }
        int[] slots = switch (inventoryTypeName) {
            case "CRAFTING" -> CRAFTING_SLOTS;
            case "WORKBENCH" -> WORKBENCH_SLOTS;
            case "ANVIL" -> ANVIL_SLOTS;
            case "ENCHANTING" -> ENCHANTING_SLOTS;
            case "GRINDSTONE" -> GRINDSTONE_SLOTS;
            case "SMITHING", "SMITHING_NEW" -> SMITHING_SLOTS;
            case "STONECUTTER" -> STONECUTTER_SLOTS;
            case "LOOM" -> LOOM_SLOTS;
            case "CARTOGRAPHY" -> CARTOGRAPHY_SLOTS;
            case "BEACON" -> BEACON_SLOTS;
            case "MERCHANT" -> MERCHANT_SLOTS;
            default -> EMPTY_SLOTS;
        };
        return slots.clone();
    }

    /**
     * Captures a player's inventory, cursor, transient open-menu input slots, and vitals
     * strictly read-only (never calls {@code addItem}, {@code clear}, or {@code closeInventory}).
     */
    public static InventorySnapshot captureFromPlayer(Player player) {
        Objects.requireNonNull(player, "player");
        PlayerInventory inv = player.getInventory();

        byte[][] main = new byte[MAIN_SIZE][];
        ItemStack[] storage = inv.getStorageContents();
        for (int i = 0; i < Math.min(MAIN_SIZE, storage.length); i++) {
            main[i] = serializeOrNull(storage[i]);
        }

        byte[][] armor = new byte[ARMOR_SIZE][];
        ItemStack[] armorContents = inv.getArmorContents();
        for (int i = 0; i < Math.min(ARMOR_SIZE, armorContents.length); i++) {
            armor[i] = serializeOrNull(armorContents[i]);
        }

        byte[] offhand = serializeOrNull(inv.getItemInOffHand());

        List<byte[]> overflow = new ArrayList<>();
        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && !cursor.isEmpty()) {
            overflow.add(cursor.serializeAsBytes());
        }

        InventoryView openView = player.getOpenInventory();
        if (openView != null) {
            Inventory top = openView.getTopInventory();
            if (top != null) {
                int[] inputSlots = transientMenuInputSlots(top.getType());
                for (int slot : inputSlots) {
                    if (slot >= 0 && slot < top.getSize()) {
                        ItemStack item = top.getItem(slot);
                        if (item != null && !item.isEmpty()) {
                            overflow.add(item.serializeAsBytes());
                        }
                    }
                }
            }
        }

        return new InventorySnapshot(
                main,
                armor,
                offhand,
                overflow,
                player.getLevel(),
                player.getExp(),
                player.getHealth(),
                player.getFoodLevel(),
                player.getSaturation()
        );
    }

    private static byte[] serializeOrNull(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return stack.serializeAsBytes();
    }

    public byte[][] main() {
        return cloneSlotArray(main, "main");
    }

    public byte[][] armor() {
        return cloneSlotArray(armor, "armor");
    }

    public byte[] offhand() {
        return offhand == null ? null : offhand.clone();
    }

    public List<byte[]> overflow() {
        List<byte[]> copy = new ArrayList<>(overflow.size());
        for (byte[] entry : overflow) {
            copy.add(entry.clone());
        }
        return Collections.unmodifiableList(copy);
    }

    public int level() {
        return level;
    }

    public float exp() {
        return exp;
    }

    public double health() {
        return health;
    }

    public int foodLevel() {
        return foodLevel;
    }

    public float saturation() {
        return saturation;
    }

    public byte[] encode() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeInt(SNAPSHOT_MAGIC);
            dos.writeInt(SNAPSHOT_VERSION);

            dos.writeInt(MAIN_SIZE);
            for (byte[] slot : main) {
                writeNullableBytes(dos, slot);
            }

            dos.writeInt(ARMOR_SIZE);
            for (byte[] slot : armor) {
                writeNullableBytes(dos, slot);
            }

            writeNullableBytes(dos, offhand);

            dos.writeInt(overflow.size());
            for (byte[] entry : overflow) {
                dos.writeInt(entry.length);
                dos.write(entry);
            }

            dos.writeInt(level);
            dos.writeFloat(exp);
            dos.writeDouble(health);
            dos.writeInt(foodLevel);
            dos.writeFloat(saturation);
        }
        return baos.toByteArray();
    }

    public static InventorySnapshot decode(byte[] encoded) throws IOException {
        Objects.requireNonNull(encoded, "encoded");
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(encoded))) {
            int magic = dis.readInt();
            if (magic != SNAPSHOT_MAGIC) {
                throw new IOException("Invalid InventorySnapshot magic: 0x" + Integer.toHexString(magic));
            }
            int version = dis.readInt();
            if (version != SNAPSHOT_VERSION) {
                throw new IOException("Unsupported InventorySnapshot version: " + version);
            }

            int mainLen = dis.readInt();
            if (mainLen != MAIN_SIZE) {
                throw new IOException("Invalid main slot count: " + mainLen);
            }
            byte[][] main = new byte[MAIN_SIZE][];
            for (int i = 0; i < MAIN_SIZE; i++) {
                main[i] = readNullableBytes(dis, "main[" + i + "]");
            }

            int armorLen = dis.readInt();
            if (armorLen != ARMOR_SIZE) {
                throw new IOException("Invalid armor slot count: " + armorLen);
            }
            byte[][] armor = new byte[ARMOR_SIZE][];
            for (int i = 0; i < ARMOR_SIZE; i++) {
                armor[i] = readNullableBytes(dis, "armor[" + i + "]");
            }

            byte[] offhand = readNullableBytes(dis, "offhand");

            int overflowCount = dis.readInt();
            if (overflowCount < 0 || overflowCount > MAX_OVERFLOW_ITEMS) {
                throw new IOException("Invalid overflow item count: " + overflowCount);
            }
            List<byte[]> overflow = new ArrayList<>(overflowCount);
            for (int i = 0; i < overflowCount; i++) {
                int len = dis.readInt();
                if (len < 0 || len > MAX_ITEM_BYTES) {
                    throw new IOException("Invalid overflow[" + i + "] length: " + len);
                }
                byte[] bytes = new byte[len];
                dis.readFully(bytes);
                overflow.add(bytes);
            }

            int level = dis.readInt();
            float exp = dis.readFloat();
            double health = dis.readDouble();
            int foodLevel = dis.readInt();
            float saturation = dis.readFloat();

            if (dis.read() != -1) {
                throw new IOException("Unexpected trailing bytes in InventorySnapshot");
            }

            return new InventorySnapshot(main, armor, offhand, overflow, level, exp, health, foodLevel, saturation);
        }
    }

    /**
     * Encodes a list of serialized {@code ItemStack} byte arrays for {@code theback:pending_overflow} PDC.
     */
    public static byte[] encodeOverflowList(List<byte[]> items) throws IOException {
        Objects.requireNonNull(items, "items");
        if (items.size() > MAX_OVERFLOW_ITEMS) {
            throw new IllegalArgumentException("overflow list exceeds max count " + MAX_OVERFLOW_ITEMS);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeInt(OVERFLOW_MAGIC);
            dos.writeInt(OVERFLOW_VERSION);
            dos.writeInt(items.size());
            for (int i = 0; i < items.size(); i++) {
                byte[] item = items.get(i);
                if (item == null) {
                    throw new IllegalArgumentException("overflow list entry at " + i + " must not be null");
                }
                if (item.length > MAX_ITEM_BYTES) {
                    throw new IllegalArgumentException("overflow list entry at " + i + " exceeds max byte size");
                }
                dos.writeInt(item.length);
                dos.write(item);
            }
        }
        return baos.toByteArray();
    }

    /**
     * Decodes a {@code theback:pending_overflow} PDC byte array back into individual item byte arrays.
     */
    public static List<byte[]> decodeOverflowList(byte[] encoded) throws IOException {
        Objects.requireNonNull(encoded, "encoded");
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(encoded))) {
            int magic = dis.readInt();
            if (magic != OVERFLOW_MAGIC) {
                throw new IOException("Invalid overflow list magic: 0x" + Integer.toHexString(magic));
            }
            int version = dis.readInt();
            if (version != OVERFLOW_VERSION) {
                throw new IOException("Unsupported overflow list version: " + version);
            }
            int count = dis.readInt();
            if (count < 0 || count > MAX_OVERFLOW_ITEMS) {
                throw new IOException("Invalid overflow list count: " + count);
            }
            List<byte[]> items = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int len = dis.readInt();
                if (len < 0 || len > MAX_ITEM_BYTES) {
                    throw new IOException("Invalid overflow list entry[" + i + "] length: " + len);
                }
                byte[] bytes = new byte[len];
                dis.readFully(bytes);
                items.add(bytes);
            }
            if (dis.read() != -1) {
                throw new IOException("Unexpected trailing bytes in overflow list");
            }
            return Collections.unmodifiableList(items);
        }
    }

    private static void writeNullableBytes(DataOutputStream dos, byte[] data) throws IOException {
        if (data == null) {
            dos.writeInt(-1);
            return;
        }
        dos.writeInt(data.length);
        dos.write(data);
    }

    private static byte[] readNullableBytes(DataInputStream dis, String label) throws IOException {
        int len = dis.readInt();
        if (len == -1) {
            return null;
        }
        if (len < 0 || len > MAX_ITEM_BYTES) {
            throw new IOException("Invalid " + label + " byte length: " + len);
        }
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return bytes;
    }

    private static byte[][] cloneSlotArray(byte[][] src, String label) {
        byte[][] out = new byte[src.length][];
        for (int i = 0; i < src.length; i++) {
            out[i] = cloneNullable(src[i], label + "[" + i + "]");
        }
        return out;
    }

    private static byte[] cloneNullable(byte[] data, String label) {
        if (data == null) {
            return null;
        }
        if (data.length > MAX_ITEM_BYTES) {
            throw new IllegalArgumentException(label + " exceeds max byte size " + MAX_ITEM_BYTES);
        }
        return data.clone();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof InventorySnapshot other)) return false;
        if (level != other.level
                || Float.compare(exp, other.exp) != 0
                || Double.compare(health, other.health) != 0
                || foodLevel != other.foodLevel
                || Float.compare(saturation, other.saturation) != 0) {
            return false;
        }
        if (!Arrays.deepEquals(main, other.main)
                || !Arrays.deepEquals(armor, other.armor)
                || !Arrays.equals(offhand, other.offhand)) {
            return false;
        }
        if (overflow.size() != other.overflow.size()) {
            return false;
        }
        for (int i = 0; i < overflow.size(); i++) {
            if (!Arrays.equals(overflow.get(i), other.overflow.get(i))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(level, exp, health, foodLevel, saturation);
        result = 31 * result + Arrays.deepHashCode(main);
        result = 31 * result + Arrays.deepHashCode(armor);
        result = 31 * result + Arrays.hashCode(offhand);
        for (byte[] entry : overflow) {
            result = 31 * result + Arrays.hashCode(entry);
        }
        return result;
    }

    @Override
    public String toString() {
        return "InventorySnapshot[mainNonNull=" + countNonNull(main)
                + ", armorNonNull=" + countNonNull(armor)
                + ", hasOffhand=" + (offhand != null)
                + ", overflowCount=" + overflow.size()
                + ", level=" + level
                + ", exp=" + exp
                + ", health=" + health
                + ", foodLevel=" + foodLevel
                + ", saturation=" + saturation + "]";
    }

    private static int countNonNull(byte[][] arr) {
        int count = 0;
        for (byte[] b : arr) {
            if (b != null) count++;
        }
        return count;
    }
}
