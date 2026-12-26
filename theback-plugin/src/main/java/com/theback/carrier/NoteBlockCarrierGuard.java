package com.theback.carrier;

import com.theback.carrier.CarrierDefinition.NoteBlockKey;
import com.theback.carrier.CarrierRegistry.NoteBlockProps;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Skull;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Overworld half of the dimension-global {@code note_block} carrier contract (PLAN.md §D, Strategy A).
 * Guards ONLY the exact manifest-allocated pairs (28 pairs) outside Backrooms worlds so
 * Overworld note blocks keep the vanilla model AND vanilla redstone mob-head note sounds.
 * Never calls {@code getNewData()} or {@code getChangedBlockData()}. Never alters {@code note}.
 */
public final class NoteBlockCarrierGuard implements Listener {
    public record BlockKey(UUID worldId, int x, int y, int z) {
        static BlockKey of(Block block) {
            return new BlockKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    private final Set<NoteBlockKey> allocatedPairs;
    private final Predicate<World> isBackroomsWorld;
    private volatile boolean enabled;
    private final Consumer<Runnable> nextTickScheduler;
    private final Set<BlockKey> wasPowered = ConcurrentHashMap.newKeySet();

    public NoteBlockCarrierGuard(
            Plugin plugin,
            CarrierRegistry registry,
            Predicate<World> isBackroomsWorld,
            boolean enabled
    ) {
        this(
                registry,
                isBackroomsWorld,
                enabled,
                task -> Bukkit.getScheduler().runTask(Objects.requireNonNull(plugin, "plugin"), task)
        );
    }

    public NoteBlockCarrierGuard(
            CarrierRegistry registry,
            Predicate<World> isBackroomsWorld,
            boolean enabled,
            Consumer<Runnable> nextTickScheduler
    ) {
        Objects.requireNonNull(registry, "registry");
        this.allocatedPairs = Set.copyOf(registry.allocatedNoteBlockPairs());
        this.isBackroomsWorld = Objects.requireNonNull(isBackroomsWorld, "isBackroomsWorld");
        this.enabled = enabled;
        this.nextTickScheduler = Objects.requireNonNull(nextTickScheduler, "nextTickScheduler");
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            wasPowered.clear();
        }
    }

    public boolean isAllocatedCarrierPair(String instrument, int note) {
        if (instrument == null) {
            return false;
        }
        return allocatedPairs.contains(new NoteBlockKey(instrument.toLowerCase(Locale.ROOT), note));
    }

    boolean isLatchedPowered(Block block) {
        return wasPowered.contains(BlockKey.of(block));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPhysics(BlockPhysicsEvent event) {
        if (!enabled) {
            return;
        }
        Block block = event.getBlock();
        World world = block.getWorld();
        if (isBackroomsWorld.test(world)) {
            return;
        }

        BlockKey key = BlockKey.of(block);
        // Evict stale latch BEFORE checking isAllocatedCarrierPair
        if (wasPowered.contains(key) && (block.getType() != Material.NOTE_BLOCK || !block.isBlockIndirectlyPowered())) {
            wasPowered.remove(key);
        }

        if (block.getType() != Material.NOTE_BLOCK) {
            return;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof NoteBlock nb)) {
            return;
        }
        NoteBlockProps props = CarrierRegistry.readNoteBlockProps(nb);
        if (props == null) {
            return;
        }
        String inst = props.instrument();
        int note = props.note();
        if (!isAllocatedCarrierPair(inst, note)) {
            return;
        }

        // Belt-and-suspenders: keep powered=false on allocated pairs outside Backrooms.
        // If the block was already powered (e.g. a skull placed at y+1 above an already-powered
        // note block where Paper fires BlockPhysicsEvent before BlockPlaceEvent), seed the latch
        // without emitting a spurious rising-edge sound (matching vanilla NoteBlock#neighborChanged).
        boolean wasAlreadyPowered = props.powered();
        if (wasAlreadyPowered) {
            nb.setPowered(false);
            block.setBlockData(nb, false);
        }
        event.setCancelled(true);

        if (block.isBlockIndirectlyPowered() && wasPowered.add(key) && !wasAlreadyPowered) {
            playVanillaMobHeadNote(block, inst, note);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (!enabled) {
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || isBackroomsWorld.test(block.getWorld())) {
            return;
        }
        if (block.getType() != Material.NOTE_BLOCK) {
            return;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof NoteBlock nb)) {
            return;
        }
        Player player = event.getPlayer();
        if (player != null && player.isSneaking()) {
            PlayerInventory inv = player.getInventory();
            if (inv != null && (!isHandEmpty(inv.getItemInMainHand()) || !isHandEmpty(inv.getItemInOffHand()))) {
                return; // Sneaking with item in hand does not tune a note block
            }
        }

        NoteBlockProps props = CarrierRegistry.readNoteBlockProps(nb);
        if (props == null) {
            return;
        }
        String inst = props.instrument();
        int note = props.note();
        int nextNote = (note + 1) % 25;
        boolean curAllocated = isAllocatedCarrierPair(inst, note);
        boolean nextAllocated = isAllocatedCarrierPair(inst, nextNote);
        BlockKey key = BlockKey.of(block);

        // Tuning INTO an allocated pair: clear powered=false without cancelling
        if (nextAllocated) {
            if (props.powered()) {
                nb.setPowered(false);
                block.setBlockData(nb, false);
            }
            if (block.isBlockIndirectlyPowered()) {
                wasPowered.add(key);
            }
            return;
        }

        // Tuning AWAY from an allocated pair into an unallocated pair while continuously powered:
        // NEVER set powered=true synchronously while note is still allocated — schedule 1-tick sync.
        if (curAllocated && !nextAllocated && block.isBlockIndirectlyPowered()) {
            nextTickScheduler.accept(() -> {
                if (block.getType() != Material.NOTE_BLOCK) {
                    wasPowered.remove(key);
                    return;
                }
                if (!(block.getBlockData() instanceof NoteBlock curNb)) {
                    wasPowered.remove(key);
                    return;
                }
                NoteBlockProps curProps = CarrierRegistry.readNoteBlockProps(curNb);
                if (curProps == null) {
                    wasPowered.remove(key);
                    return;
                }
                if (!block.isBlockIndirectlyPowered()) {
                    wasPowered.remove(key);
                    return;
                }
                if (!isAllocatedCarrierPair(curProps.instrument(), curProps.note()) && !curProps.powered()) {
                    curNb.setPowered(true);
                    block.setBlockData(curNb, false);
                    wasPowered.remove(key);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!enabled) {
            return;
        }
        Block placed = event.getBlockPlaced();
        if (isBackroomsWorld.test(placed.getWorld())) {
            return;
        }
        String headInstrument = headInstrumentForMaterial(placed.getType());
        if (headInstrument == null) {
            return;
        }
        Block below = placed.getRelative(BlockFace.DOWN);
        if (below == null || below.getType() != Material.NOTE_BLOCK) {
            return;
        }
        BlockData data = below.getBlockData();
        if (!(data instanceof NoteBlock nb)) {
            return;
        }
        NoteBlockProps props = CarrierRegistry.readNoteBlockProps(nb);
        if (props == null) {
            return;
        }
        int note = props.note();
        if (!isAllocatedCarrierPair(headInstrument, note)) {
            return;
        }
        if (props.powered()) {
            nb.setPowered(false);
            below.setBlockData(nb, false);
        }
        if (below.isBlockIndirectlyPowered()) {
            wasPowered.add(BlockKey.of(below));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        wasPowered.remove(BlockKey.of(event.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        UUID worldId = chunk.getWorld().getUID();
        int chunkX = chunk.getX();
        int chunkZ = chunk.getZ();
        wasPowered.removeIf(key -> key.worldId().equals(worldId)
                && (key.x() >> 4) == chunkX
                && (key.z() >> 4) == chunkZ);
    }

    static String headInstrumentForMaterial(Material type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case PLAYER_HEAD, PLAYER_WALL_HEAD -> "custom_head";
            case WITHER_SKELETON_SKULL, WITHER_SKELETON_WALL_SKULL -> "wither_skeleton";
            case DRAGON_HEAD, DRAGON_WALL_HEAD -> "dragon";
            case PIGLIN_HEAD, PIGLIN_WALL_HEAD -> "piglin";
            case CREEPER_HEAD, CREEPER_WALL_HEAD -> "creeper";
            case ZOMBIE_HEAD, ZOMBIE_WALL_HEAD -> "zombie";
            case SKELETON_SKULL, SKELETON_WALL_SKULL -> "skeleton";
            default -> null;
        };
    }

    private static boolean isHandEmpty(ItemStack item) {
        return item == null || item.getType() == Material.AIR || item.getAmount() <= 0;
    }

    private static void playVanillaMobHeadNote(Block block, String instrument, int note) {
        World world = block.getWorld();
        Location base = block.getLocation();
        if (base == null) {
            return;
        }
        Location soundLoc = base.clone().add(0.5, 0.5, 0.5);
        String soundKey = mobHeadSoundKey(instrument);
        if (soundKey != null) {
            world.playSound(soundLoc, soundKey, SoundCategory.RECORDS, 3.0f, 1.0f);
        } else if ("custom_head".equals(instrument)) {
            NamespacedKey customKey = readCustomHeadSound(block);
            if (customKey != null) {
                world.playSound(soundLoc, customKey.toString(), SoundCategory.RECORDS, 3.0f, 1.0f);
            }
        }
        Location particleLoc = base.clone().add(0.5, 1.2, 0.5);
        world.spawnParticle(Particle.NOTE, particleLoc, 0, note / 24.0, 0.0, 0.0, 1.0);
    }

    private static NamespacedKey readCustomHeadSound(Block noteBlock) {
        Block above = noteBlock.getRelative(BlockFace.UP);
        if (above == null) {
            return null;
        }
        BlockState state = above.getState();
        if (state instanceof Skull skull) {
            return skull.getNoteBlockSound();
        }
        return null;
    }

    private static String mobHeadSoundKey(String instrument) {
        return switch (instrument) {
            case "wither_skeleton" -> "minecraft:block.note_block.imitate.wither_skeleton";
            case "dragon" -> "minecraft:block.note_block.imitate.ender_dragon";
            case "piglin" -> "minecraft:block.note_block.imitate.piglin";
            case "creeper" -> "minecraft:block.note_block.imitate.creeper";
            case "zombie" -> "minecraft:block.note_block.imitate.zombie";
            case "skeleton" -> "minecraft:block.note_block.imitate.skeleton";
            default -> null;
        };
    }
}
