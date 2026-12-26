package com.theback.mechanics;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierRegistry;
import com.theback.carrier.NoteBlockProtectionListener;
import com.theback.level.BackroomsLevelId;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldSaveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Virtual 27-slot {@code "Wooden Crate"} inventories backed by chunk PDC ({@code theback:crates_v1})
 * using binary {@link ItemStack#serializeAsBytes()} / {@link ItemStack#deserializeBytes(byte[])}.
 *
 * <p>Avoids mutating the underlying {@code note_block} carrier and prevents Overworld {@code barrel}
 * hijacking. Loot is generated lazily once on first open via {@link CrateLootTable}.
 */
public final class CrateStore implements Listener {
    public static final NamespacedKey CRATES_PDC_KEY = new NamespacedKey("theback", "crates_v1");
    public static final NamespacedKey CORRUPT_CRATES_PDC_KEY = new NamespacedKey("theback", "crates_v1_corrupt");
    public static final int CRATE_SIZE = 27;
    public static final int WOODEN_CRATE_STATE_ID = 333;
    public static final Component CRATE_TITLE = Component.text("Wooden Crate");
    public static final float BARREL_SOUND_VOLUME = 0.5f;

    private static final int FORMAT_VERSION = 1;

    private final CarrierRegistry carrierRegistry;
    private final CrateLootTable lootTable;
    private final Consumer<Runnable> nextTickScheduler;
    private final Random random;
    private final Logger logger;

    private final Map<ChunkKey, ChunkCrateCache> loadedChunks = new HashMap<>();

    public record CrateKey(String worldName, int x, int y, int z) {
        public CrateKey {
            Objects.requireNonNull(worldName, "worldName");
        }

        public ChunkKey chunkKey() {
            return new ChunkKey(worldName, x >> 4, z >> 4);
        }

        public LocalCratePos localPos() {
            return new LocalCratePos(x & 15, y, z & 15);
        }
    }

    public record ChunkKey(String worldName, int chunkX, int chunkZ) {
        public ChunkKey {
            Objects.requireNonNull(worldName, "worldName");
        }
    }

    public record LocalCratePos(int relX, int y, int relZ) {
        public LocalCratePos {
            if (relX < 0 || relX > 15) {
                throw new IllegalArgumentException("relX out of [0..15]: " + relX);
            }
            if (relZ < 0 || relZ > 15) {
                throw new IllegalArgumentException("relZ out of [0..15]: " + relZ);
            }
            if (y < Short.MIN_VALUE || y > Short.MAX_VALUE) {
                throw new IllegalArgumentException("y out of short range: " + y);
            }
        }
    }

    public static final class CrateInventoryHolder implements InventoryHolder {
        private final CrateKey key;
        private Inventory inventory;
        private final Set<UUID> openNonSpectatorViewers = new HashSet<>();

        CrateInventoryHolder(CrateKey key) {
            this.key = key;
        }

        public CrateKey key() {
            return key;
        }

        public int viewerCount() {
            return openNonSpectatorViewers.size();
        }

        boolean addViewer(UUID playerId) {
            return openNonSpectatorViewers.add(playerId);
        }

        boolean removeViewer(UUID playerId) {
            return openNonSpectatorViewers.remove(playerId);
        }

        boolean hasViewers() {
            return !openNonSpectatorViewers.isEmpty();
        }

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class ChunkCrateCache {
        final Map<LocalCratePos, Map<Integer, byte[]>> serializedCrates;
        final Map<LocalCratePos, CrateInventoryHolder> activeHolders = new HashMap<>();
        byte[] originalRawBytes;
        boolean dirty;

        ChunkCrateCache(Map<LocalCratePos, Map<Integer, byte[]>> serializedCrates, byte[] originalRawBytes) {
            this.serializedCrates = serializedCrates;
            this.originalRawBytes = originalRawBytes;
        }

        boolean hasOpenViewers() {
            for (CrateInventoryHolder holder : activeHolders.values()) {
                if (holder.hasViewers()) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Result of hydrating a crate's serialized slot map into live items.
     */
    public record HydrationResult<T>(
            Map<Integer, T> items,
            Map<Integer, byte[]> healthySlots,
            List<Integer> droppedSlots,
            boolean modified
    ) {
    }

    public CrateStore(Plugin plugin, CarrierRegistry carrierRegistry, CrateLootTable lootTable) {
        this(
                carrierRegistry,
                lootTable,
                task -> Bukkit.getScheduler().runTask(Objects.requireNonNull(plugin, "plugin"), task),
                new Random(),
                plugin.getLogger()
        );
    }

    public CrateStore(
            CarrierRegistry carrierRegistry,
            CrateLootTable lootTable,
            Consumer<Runnable> nextTickScheduler,
            Random random
    ) {
        this(carrierRegistry, lootTable, nextTickScheduler, random, Logger.getLogger(CrateStore.class.getName()));
    }

    public CrateStore(
            CarrierRegistry carrierRegistry,
            CrateLootTable lootTable,
            Consumer<Runnable> nextTickScheduler,
            Random random,
            Logger logger
    ) {
        this.carrierRegistry = Objects.requireNonNull(carrierRegistry, "carrierRegistry");
        this.lootTable = Objects.requireNonNull(lootTable, "lootTable");
        this.nextTickScheduler = Objects.requireNonNull(nextTickScheduler, "nextTickScheduler");
        this.random = Objects.requireNonNull(random, "random");
        this.logger = logger != null ? logger : Logger.getLogger(CrateStore.class.getName());
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !BackroomsLevelId.isBackroomsWorld(block.getWorld())) {
            return;
        }
        CarrierState state = carrierRegistry.byBlockData(block.getBlockData());
        if (state == null || (!NoteBlockProtectionListener.WOODEN_CRATE_ID.equals(state.upstreamBlockId())
                && state.stateId() != WOODEN_CRATE_STATE_ID)) {
            return;
        }

        // Prevent note_block tuning and harp sound, and restore client visual state next tick.
        event.setCancelled(true);
        Player player = event.getPlayer();
        Location loc = block.getLocation();
        World world = block.getWorld();
        nextTickScheduler.accept(() -> {
            if (player.isOnline() && world.equals(player.getWorld())) {
                Block current = loc.getBlock();
                player.sendBlockChange(loc, current.getBlockData());
            }
        });

        CrateKey key = new CrateKey(world.getName(), block.getX(), block.getY(), block.getZ());
        double luck = readLuck(player);
        CrateInventoryHolder holder = getOrCreateCrate(world, block.getChunk(), key, luck);
        player.openInventory(holder.getInventory());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getInventory().getHolder() instanceof CrateInventoryHolder holder)) {
            return;
        }
        if (event.getPlayer().getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        boolean wasEmpty = !holder.hasViewers();
        if (holder.addViewer(event.getPlayer().getUniqueId()) && wasEmpty) {
            playBarrelSound(holder.key(), Sound.BLOCK_BARREL_OPEN);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof CrateInventoryHolder holder)) {
            return;
        }
        ChunkKey chunkKey = holder.key().chunkKey();
        ChunkCrateCache cache = loadedChunks.get(chunkKey);
        if (cache != null) {
            snapshotHolder(cache, holder);
            cache.dirty = true;
            World world = Bukkit.getWorld(chunkKey.worldName());
            if (world != null && world.isChunkLoaded(chunkKey.chunkX(), chunkKey.chunkZ())) {
                flushChunk(cache, world.getChunkAt(chunkKey.chunkX(), chunkKey.chunkZ()));
            }
        }
        if (holder.removeViewer(event.getPlayer().getUniqueId()) && !holder.hasViewers()) {
            playBarrelSound(holder.key(), Sound.BLOCK_BARREL_CLOSE);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        ChunkKey chunkKey = new ChunkKey(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());
        ChunkCrateCache cache = loadedChunks.get(chunkKey);
        if (cache == null) {
            return;
        }
        for (CrateInventoryHolder holder : new ArrayList<>(cache.activeHolders.values())) {
            Inventory inv = holder.getInventory();
            if (inv != null) {
                new ArrayList<>(inv.getViewers()).forEach(HumanEntity::closeInventory);
            }
        }
        for (CrateInventoryHolder holder : cache.activeHolders.values()) {
            snapshotHolder(cache, holder);
        }
        if (cache.dirty) {
            flushChunk(cache, chunk);
        }
        loadedChunks.remove(chunkKey);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldSave(WorldSaveEvent event) {
        World world = event.getWorld();
        String worldName = world.getName();
        for (Map.Entry<ChunkKey, ChunkCrateCache> entry : loadedChunks.entrySet()) {
            ChunkKey chunkKey = entry.getKey();
            if (!worldName.equals(chunkKey.worldName())) {
                continue;
            }
            ChunkCrateCache cache = entry.getValue();
            if (!cache.dirty && !cache.hasOpenViewers()) {
                continue;
            }
            if (!world.isChunkLoaded(chunkKey.chunkX(), chunkKey.chunkZ())) {
                continue;
            }
            for (CrateInventoryHolder holder : cache.activeHolders.values()) {
                snapshotHolder(cache, holder);
            }
            if (cache.dirty) {
                flushChunk(cache, world.getChunkAt(chunkKey.chunkX(), chunkKey.chunkZ()));
            }
        }
    }

    /**
     * Persists all dirty cached crates whose chunks are currently loaded.
     * Intended to be called from {@code TheBackPlugin.onDisable()}.
     */
    public void flushAll() {
        for (Map.Entry<ChunkKey, ChunkCrateCache> entry : loadedChunks.entrySet()) {
            ChunkKey chunkKey = entry.getKey();
            ChunkCrateCache cache = entry.getValue();
            for (CrateInventoryHolder holder : new ArrayList<>(cache.activeHolders.values())) {
                Inventory inv = holder.getInventory();
                if (inv != null) {
                    new ArrayList<>(inv.getViewers()).forEach(HumanEntity::closeInventory);
                }
            }
            for (CrateInventoryHolder holder : cache.activeHolders.values()) {
                snapshotHolder(cache, holder);
            }
            if (!cache.dirty) {
                continue;
            }
            World world = Bukkit.getWorld(chunkKey.worldName());
            if (world != null && world.isChunkLoaded(chunkKey.chunkX(), chunkKey.chunkZ())) {
                flushChunk(cache, world.getChunkAt(chunkKey.chunkX(), chunkKey.chunkZ()));
            } else {
                logger.warning("Cannot flush dirty crate cache for unloaded chunk "
                        + chunkKey.worldName() + " (" + chunkKey.chunkX() + ", " + chunkKey.chunkZ() + ").");
            }
        }
    }

    private CrateInventoryHolder getOrCreateCrate(World world, Chunk chunk, CrateKey key, double luck) {
        ChunkKey chunkKey = key.chunkKey();
        ChunkCrateCache cache = loadedChunks.computeIfAbsent(chunkKey, ignored -> loadChunkCache(chunk));
        LocalCratePos local = key.localPos();

        CrateInventoryHolder existing = cache.activeHolders.get(local);
        if (existing != null) {
            return existing;
        }

        CrateInventoryHolder holder = new CrateInventoryHolder(key);
        Inventory inv = Bukkit.createInventory(holder, CRATE_SIZE, CRATE_TITLE);
        holder.setInventory(inv);

        Map<Integer, byte[]> saved = cache.serializedCrates.get(local);
        if (saved != null) {
            HydrationResult<ItemStack> hydrated = hydrateCrateSlots(
                    saved,
                    ItemStack::deserializeBytes,
                    (slot, ex) -> logger.warning("Corrupt item bytes in chunk "
                            + chunkKey.worldName() + " (" + chunkKey.chunkX() + ", " + chunkKey.chunkZ()
                            + ") crate (" + key.x() + ", " + key.y() + ", " + key.z()
                            + ") slot " + slot + ": " + ex.getMessage() + "; dropping malformed slot")
            );
            for (Map.Entry<Integer, ItemStack> itemEntry : hydrated.items().entrySet()) {
                inv.setItem(itemEntry.getKey(), itemEntry.getValue());
            }
            if (hydrated.modified()) {
                quarantineRawBytesIfAbsent(chunk.getPersistentDataContainer(), cache.originalRawBytes);
                cache.serializedCrates.put(local, hydrated.healthySlots());
                cache.dirty = true;
                flushChunk(cache, chunk);
            }
        } else {
            // Generate loot lazily once on first open and persist immediately.
            List<ItemStack> loot = lootTable.rollItemStacks(random, luck);
            CrateLootTable.populateInventory(inv, loot, random);
            snapshotHolder(cache, holder);
            cache.dirty = true;
            flushChunk(cache, chunk);
        }

        cache.activeHolders.put(local, holder);
        return holder;
    }

    /**
     * Pure helper that deserializes crate slots while isolating corrupt entries.
     * Healthy sibling slots are preserved intact; invalid slot indices or entries whose
     * deserializer throws {@link RuntimeException} are dropped and reported to {@code onSlotError}.
     */
    static <T> HydrationResult<T> hydrateCrateSlots(
            Map<Integer, byte[]> savedSlots,
            Function<byte[], T> deserializer,
            BiConsumer<Integer, RuntimeException> onSlotError
    ) {
        Objects.requireNonNull(savedSlots, "savedSlots");
        Objects.requireNonNull(deserializer, "deserializer");
        Map<Integer, T> items = new LinkedHashMap<>();
        Map<Integer, byte[]> healthySlots = new LinkedHashMap<>();
        List<Integer> droppedSlots = new ArrayList<>();
        boolean modified = false;

        for (Map.Entry<Integer, byte[]> slotEntry : savedSlots.entrySet()) {
            Integer slotObj = slotEntry.getKey();
            int slot = slotObj != null ? slotObj : -1;
            byte[] bytes = slotEntry.getValue();
            if (slot < 0 || slot >= CRATE_SIZE || bytes == null) {
                droppedSlots.add(slot);
                modified = true;
                if (onSlotError != null) {
                    onSlotError.accept(slot, new IllegalArgumentException(
                            "Invalid crate slot entry: slot=" + slot + " bytes=" + (bytes == null ? "null" : bytes.length)));
                }
                continue;
            }
            try {
                T item = deserializer.apply(bytes);
                items.put(slot, item);
                healthySlots.put(slot, bytes);
            } catch (RuntimeException ex) {
                droppedSlots.add(slot);
                modified = true;
                if (onSlotError != null) {
                    onSlotError.accept(slot, ex);
                }
            }
        }
        return new HydrationResult<>(items, healthySlots, droppedSlots, modified);
    }

    private ChunkCrateCache loadChunkCache(Chunk chunk) {
        PersistentDataContainer pdc = chunk.getPersistentDataContainer();
        byte[] raw = pdc.get(CRATES_PDC_KEY, PersistentDataType.BYTE_ARRAY);
        if (raw == null || raw.length == 0) {
            return new ChunkCrateCache(new LinkedHashMap<>(), null);
        }
        try {
            return new ChunkCrateCache(new LinkedHashMap<>(decodeChunkData(raw)), raw);
        } catch (IllegalArgumentException ex) {
            logger.warning("Corrupt " + CRATES_PDC_KEY + " data in chunk "
                    + chunk.getWorld().getName() + " (" + chunk.getX() + ", " + chunk.getZ()
                    + "): " + ex.getMessage() + "; quarantining raw bytes to " + CORRUPT_CRATES_PDC_KEY);
            quarantineRawBytesIfAbsent(pdc, raw);
            pdc.remove(CRATES_PDC_KEY);
            return new ChunkCrateCache(new LinkedHashMap<>(), null);
        }
    }

    private static void quarantineRawBytesIfAbsent(PersistentDataContainer pdc, byte[] raw) {
        if (raw != null && raw.length > 0 && !pdc.has(CORRUPT_CRATES_PDC_KEY, PersistentDataType.BYTE_ARRAY)) {
            pdc.set(CORRUPT_CRATES_PDC_KEY, PersistentDataType.BYTE_ARRAY, raw);
        }
    }

    private static void snapshotHolder(ChunkCrateCache cache, CrateInventoryHolder holder) {
        Inventory inv = holder.getInventory();
        if (inv == null) {
            return;
        }
        Map<Integer, byte[]> slots = new LinkedHashMap<>();
        for (int i = 0; i < CRATE_SIZE; i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && !item.isEmpty()) {
                slots.put(i, item.serializeAsBytes());
            }
        }
        cache.serializedCrates.put(holder.key().localPos(), slots);
        cache.dirty = true;
    }

    private static void flushChunk(ChunkCrateCache cache, Chunk chunk) {
        byte[] encoded = encodeChunkData(cache.serializedCrates);
        chunk.getPersistentDataContainer().set(CRATES_PDC_KEY, PersistentDataType.BYTE_ARRAY, encoded);
        cache.dirty = false;
    }

    private void playBarrelSound(CrateKey key, Sound sound) {
        World world = Bukkit.getWorld(key.worldName());
        if (world == null) {
            return;
        }
        Location center = new Location(world, key.x() + 0.5, key.y() + 0.5, key.z() + 0.5);
        float pitch = random.nextFloat() * 0.1f + 0.9f;
        world.playSound(center, sound, SoundCategory.BLOCKS, BARREL_SOUND_VOLUME, pitch);
    }

    private static double readLuck(Player player) {
        AttributeInstance luckAttr = player.getAttribute(Attribute.LUCK);
        return luckAttr != null ? luckAttr.getValue() : 0.0;
    }

    /**
     * Pure binary encoder for chunk PDC ({@code theback:crates_v1}).
     * Format (big-endian): {@code int version, int crateCount, [byte relX, short y, byte relZ,
     * byte slotCount, [byte slot, int len, byte[len]]*]*}.
     */
    public static byte[] encodeChunkData(Map<LocalCratePos, Map<Integer, byte[]>> crates) {
        Objects.requireNonNull(crates, "crates");
        int totalBytes = 8; // version + crateCount
        for (Map<Integer, byte[]> slots : crates.values()) {
            totalBytes = Math.addExact(totalBytes, 5); // relX(1) + y(2) + relZ(1) + slotCount(1)
            for (byte[] data : slots.values()) {
                totalBytes = Math.addExact(totalBytes, Math.addExact(5, data.length)); // slot(1) + len(4) + data
            }
        }
        ByteBuffer buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(FORMAT_VERSION);
        buf.putInt(crates.size());
        for (Map.Entry<LocalCratePos, Map<Integer, byte[]>> crateEntry : crates.entrySet()) {
            LocalCratePos pos = crateEntry.getKey();
            Map<Integer, byte[]> slots = crateEntry.getValue();
            if (slots.size() > CRATE_SIZE) {
                throw new IllegalArgumentException("Too many crate slots: " + slots.size());
            }
            buf.put((byte) pos.relX());
            buf.putShort((short) pos.y());
            buf.put((byte) pos.relZ());
            buf.put((byte) slots.size());
            for (Map.Entry<Integer, byte[]> slotEntry : slots.entrySet()) {
                int slot = slotEntry.getKey();
                byte[] data = slotEntry.getValue();
                if (slot < 0 || slot >= CRATE_SIZE) {
                    throw new IllegalArgumentException("Crate slot out of [0.." + (CRATE_SIZE - 1) + "]: " + slot);
                }
                buf.put((byte) slot);
                buf.putInt(data.length);
                buf.put(data);
            }
        }
        return buf.array();
    }

    /**
     * Pure binary decoder for chunk PDC ({@code theback:crates_v1}).
     */
    public static Map<LocalCratePos, Map<Integer, byte[]>> decodeChunkData(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return Map.of();
        }
        if (raw.length < 8) {
            throw new IllegalArgumentException("Corrupt crates_v1 buffer: length " + raw.length + " < 8");
        }
        ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        int version = buf.getInt();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported crates_v1 version: " + version);
        }
        int crateCount = buf.getInt();
        if (crateCount < 0 || crateCount > buf.remaining() / 5) {
            throw new IllegalArgumentException(
                    "Corrupt crates_v1 buffer: invalid crateCount " + crateCount + " for remaining " + buf.remaining());
        }
        Map<LocalCratePos, Map<Integer, byte[]>> result = new LinkedHashMap<>(crateCount);
        for (int c = 0; c < crateCount; c++) {
            if (buf.remaining() < 5) {
                throw new IllegalArgumentException("Corrupt crates_v1 buffer: truncated crate header");
            }
            int relX = buf.get() & 0xFF;
            int y = buf.getShort();
            int relZ = buf.get() & 0xFF;
            int slotCount = buf.get() & 0xFF;
            if (slotCount < 0 || slotCount > CRATE_SIZE || slotCount * 5 > buf.remaining()) {
                throw new IllegalArgumentException(
                        "Corrupt crates_v1 buffer: invalid slotCount " + slotCount + " for remaining " + buf.remaining());
            }
            Map<Integer, byte[]> slots = new LinkedHashMap<>(slotCount);
            for (int s = 0; s < slotCount; s++) {
                if (buf.remaining() < 5) {
                    throw new IllegalArgumentException("Corrupt crates_v1 buffer: truncated slot header");
                }
                int slot = buf.get() & 0xFF;
                int len = buf.getInt();
                if (slot >= CRATE_SIZE || len < 0 || buf.remaining() < len) {
                    throw new IllegalArgumentException(
                            "Corrupt crates_v1 buffer: invalid slot=" + slot + " len=" + len + " remaining=" + buf.remaining());
                }
                byte[] data = new byte[len];
                buf.get(data);
                slots.put(slot, data);
            }
            result.put(new LocalCratePos(relX, y, relZ), slots);
        }
        if (buf.hasRemaining()) {
            throw new IllegalArgumentException("Corrupt crates_v1 buffer: " + buf.remaining() + " trailing bytes");
        }
        return result;
    }
}
