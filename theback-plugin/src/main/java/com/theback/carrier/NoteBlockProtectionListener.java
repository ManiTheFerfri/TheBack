package com.theback.carrier;

import com.theback.carrier.CarrierDefinition.CarrierState;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.NotePlayEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.Plugin;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Protects managed {@code note_block} carriers strictly inside Backrooms worlds.
 * Every handler checks {@code isBackroomsWorld} FIRST so Overworld note blocks are never touched.
 */
public final class NoteBlockProtectionListener implements Listener {
    public static final String WOODEN_CRATE_ID = "spb-revamped:wooden_crate";

    private final CarrierRegistry registry;
    private final Predicate<World> isBackroomsWorld;
    private final Consumer<Runnable> nextTickScheduler;

    public NoteBlockProtectionListener(
            Plugin plugin,
            CarrierRegistry registry,
            Predicate<World> isBackroomsWorld
    ) {
        this(
                registry,
                isBackroomsWorld,
                task -> Bukkit.getScheduler().runTask(Objects.requireNonNull(plugin, "plugin"), task)
        );
    }

    public NoteBlockProtectionListener(
            CarrierRegistry registry,
            Predicate<World> isBackroomsWorld,
            Consumer<Runnable> nextTickScheduler
    ) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.isBackroomsWorld = Objects.requireNonNull(isBackroomsWorld, "isBackroomsWorld");
        this.nextTickScheduler = Objects.requireNonNull(nextTickScheduler, "nextTickScheduler");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNotePlay(NotePlayEvent event) {
        Block block = event.getBlock();
        if (!isBackroomsWorld.test(block.getWorld())) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPhysics(BlockPhysicsEvent event) {
        Block block = event.getBlock();
        if (!isBackroomsWorld.test(block.getWorld())) {
            return;
        }
        if (registry.isManagedNoteBlock(block.getBlockData())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !isBackroomsWorld.test(block.getWorld())) {
            return;
        }
        BlockData data = block.getBlockData();
        CarrierState state = registry.byBlockData(data);
        if (state == null || !"minecraft:note_block".equals(state.carrierBlock())) {
            return;
        }
        if (WOODEN_CRATE_ID.equals(state.upstreamBlockId())) {
            return; // Preserved for Phase 4 CrateStore interaction
        }
        event.setCancelled(true);

        Player player = event.getPlayer();
        Location loc = block.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        nextTickScheduler.accept(() -> {
            if (player.isOnline() && world.equals(player.getWorld())) {
                Block current = loc.getBlock();
                player.sendBlockChange(loc, (current != null ? current : block).getBlockData());
            }
        });
    }
}
