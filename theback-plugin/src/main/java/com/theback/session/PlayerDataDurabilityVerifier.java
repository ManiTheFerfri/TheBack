package com.theback.session;

import com.theback.nbt.NbtReader;
import com.theback.nbt.NbtReader.CompoundTag;
import com.theback.nbt.NbtReader.ListTag;
import com.theback.nbt.NbtReader.Tag;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Verifies on-disk {@code <playerdataDir>/<uuid>.dat} durability using Phase 2's pure-Java
 * {@link NbtReader}, because Paper's {@code Player#saveData()} returns {@code void} and silently
 * swallows write errors or disabled player-data saving.
 *
 * <p>All methods fail closed ({@code return false}) when the file is missing, unreadable,
 * malformed, or missing expected tags.
 */
public class PlayerDataDurabilityVerifier {
    public static final String OVERWORLD_DIMENSION = "minecraft:overworld";
    public static final String LEVEL0_DIMENSION = "theback:level0";
    public static final String BUKKIT_VALUES_TAG = "BukkitValues";
    public static final String RESTORED_SESSION_ID_KEY = "theback:restored_session_id";
    public static final String PENDING_OVERFLOW_KEY = "theback:pending_overflow";

    private static final String[] EQUIPMENT_SLOTS = {"head", "chest", "legs", "feet", "offhand"};

    private final Path playerdataDir;
    private final Logger logger;

    public PlayerDataDurabilityVerifier(Path playerdataDir) {
        this(playerdataDir, Logger.getLogger(PlayerDataDurabilityVerifier.class.getName()));
    }

    public PlayerDataDurabilityVerifier(Path playerdataDir, Logger logger) {
        this.playerdataDir = Objects.requireNonNull(playerdataDir, "playerdataDir");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public static PlayerDataDurabilityVerifier forDefaultOverworld(Logger logger) {
        return new PlayerDataDurabilityVerifier(resolveDefaultPlayerdataDir(), logger);
    }

    private static Path resolveDefaultPlayerdataDir() {
        List<World> worlds = Bukkit.getWorlds();
        if (!worlds.isEmpty()) {
            World main = worlds.get(0);
            if (main != null && main.getWorldFolder() != null) {
                return main.getWorldFolder().toPath().resolve("playerdata");
            }
        }
        return Bukkit.getWorldContainer().toPath().resolve("world").resolve("playerdata");
    }

    public Path playerdataDir() {
        return playerdataDir;
    }

    /**
     * Confirms {@code <uuid>.dat} durably records both
     * {@code BukkitValues."theback:restored_session_id" == sessionId} and
     * {@code Dimension == "minecraft:overworld"}.
     */
    public boolean isRestoredDurablyOnDisk(UUID playerId, UUID sessionId) {
        if (playerId == null || sessionId == null) {
            return false;
        }
        CompoundTag root = readPlayerData(playerId);
        if (root == null) {
            return false;
        }
        if (!OVERWORLD_DIMENSION.equals(root.getString("Dimension"))) {
            return false;
        }
        CompoundTag bukkitValues = root.getCompound(BUKKIT_VALUES_TAG);
        if (bukkitValues == null) {
            return false;
        }
        return sessionId.toString().equals(bukkitValues.getString(RESTORED_SESSION_ID_KEY));
    }

    /**
     * Confirms {@code <uuid>.dat} durably records {@code Dimension == "minecraft:overworld"} and
     * {@code BukkitValues."theback:pending_overflow"} matches {@code expectedPendingOverflowOrNull}
     * byte-for-byte (or is absent when {@code expectedPendingOverflowOrNull == null}).
     */
    public boolean isOverflowDrainDurableOnDisk(UUID playerId, byte[] expectedPendingOverflowOrNull) {
        if (playerId == null) {
            return false;
        }
        CompoundTag root = readPlayerData(playerId);
        if (root == null) {
            return false;
        }
        if (!OVERWORLD_DIMENSION.equals(root.getString("Dimension"))) {
            return false;
        }
        CompoundTag bukkitValues = root.getCompound(BUKKIT_VALUES_TAG);
        if (expectedPendingOverflowOrNull == null) {
            return bukkitValues == null || !bukkitValues.contains(PENDING_OVERFLOW_KEY);
        }
        if (bukkitValues == null) {
            return false;
        }
        byte[] actual = bukkitValues.getByteArray(PENDING_OVERFLOW_KEY);
        return actual != null && Arrays.equals(expectedPendingOverflowOrNull, actual);
    }

    /**
     * Confirms {@code <uuid>.dat} durably records {@code Dimension == "theback:level0"}, an empty
     * {@code Inventory} list (no non-empty stacks in main slots 0-35), and an empty or absent
     * {@code equipment} compound ({@code head}/{@code chest}/{@code legs}/{@code feet}/{@code offhand}
     * per Phase 0 {@code playerEquipmentSchema: "EQUIPMENT_TAG"}).
     */
    public boolean isClearedBackroomsStateDurable(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        CompoundTag root = readPlayerData(playerId);
        if (root == null) {
            return false;
        }
        if (!LEVEL0_DIMENSION.equals(root.getString("Dimension"))) {
            return false;
        }

        if (root.contains("Inventory")) {
            ListTag inventory = root.getList("Inventory");
            if (inventory == null) {
                return false;
            }
            for (Tag element : inventory.elements()) {
                if (!(element instanceof CompoundTag item)) {
                    return false;
                }
                if (isNonEmptyStack(item)) {
                    return false;
                }
            }
        }

        if (root.contains("equipment")) {
            CompoundTag equipment = root.getCompound("equipment");
            if (equipment == null) {
                return false;
            }
            for (String slot : EQUIPMENT_SLOTS) {
                Tag slotTag = equipment.get(slot);
                if (slotTag == null) {
                    continue;
                }
                if (!(slotTag instanceof CompoundTag item)) {
                    return false;
                }
                if (isNonEmptyStack(item)) {
                    return false;
                }
            }
            for (Map.Entry<String, Tag> entry : equipment.entries().entrySet()) {
                if (entry.getValue() instanceof CompoundTag item && isNonEmptyStack(item)) {
                    return false;
                }
            }
        }

        return true;
    }

    private CompoundTag readPlayerData(UUID playerId) {
        Path datFile = playerdataDir.resolve(playerId + ".dat");
        if (!Files.isRegularFile(datFile)) {
            return null;
        }
        try {
            return NbtReader.read(datFile);
        } catch (IOException | RuntimeException ex) {
            logger.log(Level.WARNING, "Failed to read playerdata NBT for " + playerId + " from " + datFile, ex);
            return null;
        }
    }

    private static boolean isNonEmptyStack(CompoundTag item) {
        if (item.isEmpty()) {
            return false;
        }
        Integer countInt = item.getInt("count");
        if (countInt != null && countInt <= 0) {
            return false;
        }
        Byte countByte = item.getByte("Count");
        if (countByte != null && countByte <= 0) {
            return false;
        }
        String id = item.getString("id");
        if (id == null || id.isBlank() || "minecraft:air".equals(id)) {
            return false;
        }
        return true;
    }
}
