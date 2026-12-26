package com.theback.carrier;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierDefinition.ItemEntry;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * Main-thread lifecycle index for chunk-managed {@link ItemDisplay} props and {@code NARROW_AABB} poles.
 * Props are spawned with {@code persistent = false} and backed strictly by chunk PDC {@code theback:props_v1}.
 */
public final class DisplayChunkIndex implements Listener {
    public static final NamespacedKey MANAGED_PROP_KEY = new NamespacedKey("theback", "managed_prop");

    public record ChunkPos(int chunkX, int chunkZ) {}

    public record PoleEntry(int x, int y, int z, double halfWidth) {}

    private final CarrierRegistry registry;
    private final Predicate<World> isBackroomsWorld;
    private final BiFunction<World, ChunkPos, List<PropEntry>> missingPropsSupplier;
    private final Map<UUID, Map<ChunkPos, List<PoleEntry>>> polesByWorldChunk = new ConcurrentHashMap<>();
    private final Map<UUID, Map<ChunkPos, List<UUID>>> displaysByWorldChunk = new ConcurrentHashMap<>();
    private final Map<UUID, Map<ChunkPos, Map<Long, String>>> blockIdsByWorldChunk = new ConcurrentHashMap<>();

    public DisplayChunkIndex(
            CarrierRegistry registry,
            Predicate<World> isBackroomsWorld,
            BiFunction<World, ChunkPos, List<PropEntry>> missingPropsSupplier
    ) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.isBackroomsWorld = Objects.requireNonNull(isBackroomsWorld, "isBackroomsWorld");
        this.missingPropsSupplier = missingPropsSupplier;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onChunkLoad(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        World world = chunk.getWorld();
        if (!isBackroomsWorld.test(world)) {
            return;
        }
        loadChunk(chunk);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        World world = chunk.getWorld();
        if (!isBackroomsWorld.test(world)) {
            return;
        }
        unloadChunk(chunk);
    }

    public void loadChunk(Chunk chunk) {
        Objects.requireNonNull(chunk, "chunk");
        World world = chunk.getWorld();
        ChunkPos pos = new ChunkPos(chunk.getX(), chunk.getZ());

        List<PropEntry> props;
        Optional<List<PropEntry>> stored = ChunkPropsStore.read(chunk);
        if (stored.isPresent()) {
            props = stored.get();
        } else {
            props = missingPropsSupplier != null ? missingPropsSupplier.apply(world, pos) : List.of();
            if (props == null) {
                props = List.of();
            }
            // Persist strictly on main thread during ChunkLoadEvent
            ChunkPropsStore.write(chunk, props);
        }

        // Remove any orphan managed ItemDisplays before spawning fresh non-persistent ones
        removeManagedDisplays(chunk);

        if (props.isEmpty()) {
            polesByWorldChunk.computeIfPresent(world.getUID(), (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
            displaysByWorldChunk.computeIfPresent(world.getUID(), (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
            blockIdsByWorldChunk.computeIfPresent(world.getUID(), (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
            return;
        }

        int baseX = pos.chunkX() << 4;
        int baseZ = pos.chunkZ() << 4;
        List<PoleEntry> poles = new ArrayList<>();
        List<UUID> spawnedIds = new ArrayList<>();
        Map<Long, String> blockIds = new ConcurrentHashMap<>(props.size());

        for (PropEntry entry : props) {
            CarrierState state = registry.byStateId(entry.stateId());
            int wx = baseX + entry.relX();
            int wy = entry.y();
            int wz = baseZ + entry.relZ();
            blockIds.put(packLocalPos(entry.relX(), wy, entry.relZ()), state.upstreamBlockId());

            if ("NARROW_AABB".equals(state.collider()) && state.narrowHalfWidth() != null) {
                poles.add(new PoleEntry(wx, wy, wz, state.narrowHalfWidth()));
            }
            if (state.itemModel() != null) {
                ItemDisplay display = spawnManagedDisplay(world, wx, wy, wz, state);
                spawnedIds.add(display.getUniqueId());
            }
        }

        UUID worldId = world.getUID();
        if (!poles.isEmpty()) {
            polesByWorldChunk.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>())
                    .put(pos, List.copyOf(poles));
        } else {
            polesByWorldChunk.computeIfPresent(worldId, (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
        }
        if (!spawnedIds.isEmpty()) {
            displaysByWorldChunk.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>())
                    .put(pos, List.copyOf(spawnedIds));
        } else {
            displaysByWorldChunk.computeIfPresent(worldId, (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
        }
        if (!blockIds.isEmpty()) {
            blockIdsByWorldChunk.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>())
                    .put(pos, Map.copyOf(blockIds));
        } else {
            blockIdsByWorldChunk.computeIfPresent(worldId, (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
        }
    }

    public void unloadChunk(Chunk chunk) {
        Objects.requireNonNull(chunk, "chunk");
        World world = chunk.getWorld();
        UUID worldId = world.getUID();
        ChunkPos pos = new ChunkPos(chunk.getX(), chunk.getZ());

        polesByWorldChunk.computeIfPresent(worldId, (id, map) -> {
            map.remove(pos);
            return map.isEmpty() ? null : map;
        });
        blockIdsByWorldChunk.computeIfPresent(worldId, (id, map) -> {
            map.remove(pos);
            return map.isEmpty() ? null : map;
        });

        List<UUID> tracked = null;
        Map<ChunkPos, List<UUID>> worldDisplays = displaysByWorldChunk.get(worldId);
        if (worldDisplays != null) {
            tracked = worldDisplays.remove(pos);
            if (worldDisplays.isEmpty()) {
                displaysByWorldChunk.remove(worldId);
            }
        }
        if (tracked != null) {
            for (UUID entityId : tracked) {
                Entity entity = world.getEntity(entityId);
                if (entity != null && entity.isValid()) {
                    entity.remove();
                }
            }
        }
        removeManagedDisplays(chunk);
    }

    /**
     * Returns all indexed narrow poles in the player's chunk and its 8 immediate neighbors.
     */
    public List<PoleEntry> getPolesNear(World world, double px, double pz) {
        if (world == null) {
            return List.of();
        }
        Map<ChunkPos, List<PoleEntry>> worldMap = polesByWorldChunk.get(world.getUID());
        if (worldMap == null || worldMap.isEmpty()) {
            return List.of();
        }
        int cx = ((int) Math.floor(px)) >> 4;
        int cz = ((int) Math.floor(pz)) >> 4;
        List<PoleEntry> result = null;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                List<PoleEntry> list = worldMap.get(new ChunkPos(cx + dx, cz + dz));
                if (list != null && !list.isEmpty()) {
                    if (result == null) {
                        result = new ArrayList<>();
                    }
                    result.addAll(list);
                }
            }
        }
        return result == null ? List.of() : result;
    }

    /**
     * Returns the indexed upstream block ID at {@code location} from loaded chunk props,
     * or {@code null} if the location/world/chunk is missing or not tracked.
     */
    public String getUpstreamBlockId(Location location) {
        if (location == null || location.getWorld() == null) {
            return null;
        }
        Map<ChunkPos, Map<Long, String>> worldMap = blockIdsByWorldChunk.get(location.getWorld().getUID());
        if (worldMap == null || worldMap.isEmpty()) {
            return null;
        }
        int bx = location.getBlockX();
        int by = location.getBlockY();
        int bz = location.getBlockZ();
        Map<Long, String> chunkMap = worldMap.get(new ChunkPos(bx >> 4, bz >> 4));
        if (chunkMap == null || chunkMap.isEmpty()) {
            return null;
        }
        return chunkMap.get(packLocalPos(bx & 15, by, bz & 15));
    }

    /**
     * Populates the narrow-pole spatial index for a chunk (used by headless unit tests where
     * {@code ItemStack}/{@code Bukkit.getItemFactory()} is unavailable).
     */
    void putPolesForChunk(UUID worldId, ChunkPos pos, List<PoleEntry> poles) {
        if (poles == null || poles.isEmpty()) {
            polesByWorldChunk.computeIfPresent(worldId, (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
            return;
        }
        polesByWorldChunk.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>())
                .put(pos, List.copyOf(poles));
    }

    /**
     * Populates tracked display UUIDs for a chunk (used by headless unit tests).
     */
    void putDisplaysForChunk(UUID worldId, ChunkPos pos, List<UUID> displayIds) {
        if (displayIds == null || displayIds.isEmpty()) {
            displaysByWorldChunk.computeIfPresent(worldId, (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
            return;
        }
        displaysByWorldChunk.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>())
                .put(pos, List.copyOf(displayIds));
    }

    /**
     * Populates tracked upstream block IDs for a chunk (used by headless unit tests).
     */
    void putBlockIdsForChunk(UUID worldId, ChunkPos pos, Map<Long, String> blockIds) {
        if (blockIds == null || blockIds.isEmpty()) {
            blockIdsByWorldChunk.computeIfPresent(worldId, (id, map) -> {
                map.remove(pos);
                return map.isEmpty() ? null : map;
            });
            return;
        }
        blockIdsByWorldChunk.computeIfAbsent(worldId, k -> new ConcurrentHashMap<>())
                .put(pos, Map.copyOf(blockIds));
    }

    public void clearWorld(UUID worldId) {
        polesByWorldChunk.remove(worldId);
        displaysByWorldChunk.remove(worldId);
        blockIdsByWorldChunk.remove(worldId);
    }

    /**
     * Clears all chunk tracking maps and removes orphaned non-persistent managed displays
     * across currently loaded Backrooms worlds. Null-safe when {@code Bukkit.getServer()} is
     * absent (headless tests) or worlds have no loaded chunks.
     */
    public void cleanupAll() {
        cleanupAll(Bukkit.getServer() != null ? Bukkit.getWorlds() : List.of());
    }

    void cleanupAll(Iterable<? extends World> worlds) {
        List<Map.Entry<UUID, List<UUID>>> trackedByWorld = new ArrayList<>();
        for (Map.Entry<UUID, Map<ChunkPos, List<UUID>>> worldEntry : displaysByWorldChunk.entrySet()) {
            Map<ChunkPos, List<UUID>> chunkMap = worldEntry.getValue();
            if (chunkMap == null || chunkMap.isEmpty()) {
                continue;
            }
            List<UUID> ids = new ArrayList<>();
            for (List<UUID> chunkIds : chunkMap.values()) {
                if (chunkIds != null) {
                    ids.addAll(chunkIds);
                }
            }
            if (!ids.isEmpty()) {
                trackedByWorld.add(Map.entry(worldEntry.getKey(), ids));
            }
        }
        polesByWorldChunk.clear();
        displaysByWorldChunk.clear();
        blockIdsByWorldChunk.clear();

        if (worlds == null) {
            return;
        }
        Map<UUID, World> worldsById = new HashMap<>();
        for (World world : worlds) {
            if (world != null) {
                worldsById.put(world.getUID(), world);
            }
        }
        for (Map.Entry<UUID, List<UUID>> entry : trackedByWorld) {
            World world = worldsById.get(entry.getKey());
            if (world == null) {
                continue;
            }
            for (UUID entityId : entry.getValue()) {
                if (entityId == null) {
                    continue;
                }
                Entity entity = world.getEntity(entityId);
                if (entity != null && entity.isValid() && !entity.isPersistent()) {
                    entity.remove();
                }
            }
        }
        for (World world : worldsById.values()) {
            if (!isBackroomsWorld.test(world)) {
                continue;
            }
            Chunk[] loadedChunks = world.getLoadedChunks();
            if (loadedChunks == null) {
                continue;
            }
            for (Chunk chunk : loadedChunks) {
                if (chunk != null) {
                    removeManagedDisplays(chunk, true);
                }
            }
        }
    }

    private static long packLocalPos(int relX, int y, int relZ) {
        return (((long) y) << 8) | ((relX & 0xF) << 4) | (relZ & 0xF);
    }

    private void removeManagedDisplays(Chunk chunk) {
        removeManagedDisplays(chunk, false);
    }

    private void removeManagedDisplays(Chunk chunk, boolean nonPersistentOnly) {
        Entity[] entities = chunk.getEntities();
        if (entities == null) {
            return;
        }
        for (Entity entity : entities) {
            if (entity instanceof ItemDisplay) {
                if (nonPersistentOnly && entity.isPersistent()) {
                    continue;
                }
                PersistentDataContainer pdc = entity.getPersistentDataContainer();
                if (pdc == null) {
                    continue;
                }
                Byte flag = pdc.get(MANAGED_PROP_KEY, PersistentDataType.BYTE);
                if (flag != null && flag == (byte) 1) {
                    entity.remove();
                }
            }
        }
    }

    /**
     * Compensates for Minecraft's {@code ItemDisplayEntityRenderer}, which unconditionally
     * post-multiplies {@code RotationAxis.POSITIVE_Y.rotation(PI)} before rendering the item.
     * Placed in {@code rightRotation} so the net model rotation equals exact vanilla
     * {@code ModelRotation}: {@code R_y(-yRot) * R_x(-xRot) * R_y(PI) * R_y(PI) = R_y(-yRot) * R_x(-xRot)}.
     */
    static final Quaternionf ITEM_DISPLAY_Y_COMPENSATION =
            new Quaternionf().rotateY((float) Math.PI);

    /**
     * Builds the exact Minecraft blockstate rotation quaternion for an {@link ItemDisplay}
     * without pitch clamping (supporting full {@code 0/90/180/270} rotations).
     */
    static Quaternionf buildBlockstateRotation(int xRot, int yRot) {
        return new Quaternionf()
                .rotateY((float) Math.toRadians(-yRot))
                .rotateX((float) Math.toRadians(-xRot));
    }

    /**
     * Builds the {@link Transformation} for a managed {@link ItemDisplay} prop, including
     * the 180° Y compensation for {@code ItemDisplayEntityRenderer}.
     */
    static Transformation buildPropTransformation(int xRot, int yRot) {
        return new Transformation(
                new Vector3f(0f, 0f, 0f),
                buildBlockstateRotation(xRot, yRot),
                new Vector3f(1f, 1f, 1f),
                new Quaternionf(ITEM_DISPLAY_Y_COMPENSATION)
        );
    }

    private ItemDisplay spawnManagedDisplay(World world, int wx, int wy, int wz, CarrierState state) {
        Location loc = new Location(world, wx + 0.5, wy + 0.5, wz + 0.5, 0f, 0f);
        ItemStack stack = createPropItemStack(state);
        Transformation transformation = buildPropTransformation(state.xRot(), state.yRot());
        return world.spawn(loc, ItemDisplay.class, display -> {
            display.setPersistent(false);
            display.setItemStack(stack);
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            display.setTransformation(transformation);
            display.getPersistentDataContainer().set(MANAGED_PROP_KEY, PersistentDataType.BYTE, (byte) 1);
        });
    }

    private ItemStack createPropItemStack(CarrierState state) {
        ItemEntry itemEntry = registry.item(state.itemModel());
        Material baseMaterial = Material.PAPER;
        if (itemEntry != null) {
            Material resolved = Material.matchMaterial(itemEntry.baseMaterial());
            if (resolved != null) {
                baseMaterial = resolved;
            }
        }
        ItemStack stack = new ItemStack(baseMaterial);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            NamespacedKey modelKey = NamespacedKey.fromString(state.itemModel());
            if (modelKey != null) {
                meta.setItemModel(modelKey);
            }
            if (state.legacyCmd() != null) {
                meta.setCustomModelData(state.legacyCmd());
            } else if (itemEntry != null) {
                meta.setCustomModelData(itemEntry.legacyCmd());
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
