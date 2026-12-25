package com.theback.carrier;

import com.theback.carrier.CarrierDefinition.CarrierState;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoteBlockProtectionListenerRegressionTest {
    private static final UUID LEVEL0_ID = UUID.fromString("00000000-0000-0000-0000-000000000100");
    private static final UUID OTHER_WORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000200");

    @Test
    void nextTickSendsFreshBlockDataFromLocationAndGuardsOnlineAndSameWorld() {
        CarrierRegistry registry = CarrierRegistry.loadBundled();
        CarrierState wallState = registry.byStateId(
                registry.resolveStateId("spb-revamped:wall_block", Map.of("bottom_wall", "false")));
        String wallInst = wallState.carrierProps().get("instrument");
        int wallNote = Integer.parseInt(wallState.carrierProps().get("note"));

        List<Runnable> scheduled = new ArrayList<>();
        NoteBlockProtectionListener listener = new NoteBlockProtectionListener(
                registry,
                w -> LEVEL0_ID.equals(w.getUID()),
                scheduled::add
        );

        MutableWorld level0 = new MutableWorld(LEVEL0_ID);
        MutableWorld otherWorld = new MutableWorld(OTHER_WORLD_ID);

        BlockData initialData = fakeNoteBlock(wallInst, wallNote, true);
        BlockData updatedData = fakeBlockData(Material.STONE, "minecraft:stone");
        Block block = level0.putBlock(1, 20, 1, Material.NOTE_BLOCK, initialData);

        AtomicBoolean online = new AtomicBoolean(true);
        AtomicReference<World> playerWorld = new AtomicReference<>(level0.proxy);
        AtomicReference<BlockData> sentData = new AtomicReference<>();
        Player player = fakePlayer(online, playerWorld, sentData);

        // 1. Fresh read after block changes between interact and next tick
        PlayerInteractEvent interact = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP, EquipmentSlot.HAND);
        listener.onPlayerInteract(interact);
        assertTrue(interact.isCancelled());
        assertEquals(1, scheduled.size());

        level0.putBlock(1, 20, 1, Material.STONE, updatedData);
        scheduled.remove(0).run();
        assertNotNull(sentData.get());
        assertEquals("minecraft:stone", sentData.get().getAsString());

        // 2. Player offline when callback fires -> no sendBlockChange
        level0.putBlock(1, 20, 1, Material.NOTE_BLOCK, initialData);
        sentData.set(null);
        listener.onPlayerInteract(new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, level0.getBlock(1, 20, 1), BlockFace.UP, EquipmentSlot.HAND));
        online.set(false);
        scheduled.remove(0).run();
        assertNull(sentData.get());

        // 3. Player switched worlds when callback fires -> no sendBlockChange
        online.set(true);
        sentData.set(null);
        listener.onPlayerInteract(new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, level0.getBlock(1, 20, 1), BlockFace.UP, EquipmentSlot.HAND));
        playerWorld.set(otherWorld.proxy);
        scheduled.remove(0).run();
        assertNull(sentData.get());
    }

    private static final class MutableWorld {
        final UUID uid;
        final World proxy;
        final Map<String, Block> blocks = new HashMap<>();

        MutableWorld(UUID uid) {
            this.uid = uid;
            this.proxy = (World) Proxy.newProxyInstance(
                    World.class.getClassLoader(),
                    new Class<?>[]{World.class},
                    (p, method, args) -> switch (method.getName()) {
                        case "getUID" -> uid;
                        case "getName" -> uid.toString();
                        case "getBlockAt" -> {
                            if (args.length == 3) {
                                yield blocks.get(args[0] + "," + args[1] + "," + args[2]);
                            }
                            Location loc = (Location) args[0];
                            yield blocks.get(loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ());
                        }
                        case "hashCode" -> uid.hashCode();
                        case "equals" -> p == args[0];
                        default -> defaultValue(method.getReturnType());
                    }
            );
        }

        Block putBlock(int x, int y, int z, Material type, BlockData data) {
            Block b = (Block) Proxy.newProxyInstance(
                    Block.class.getClassLoader(),
                    new Class<?>[]{Block.class},
                    (p, method, args) -> switch (method.getName()) {
                        case "getWorld" -> proxy;
                        case "getX" -> x;
                        case "getY" -> y;
                        case "getZ" -> z;
                        case "getLocation" -> new Location(proxy, x, y, z);
                        case "getType" -> type;
                        case "getBlockData" -> data;
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> p == args[0];
                        default -> defaultValue(method.getReturnType());
                    }
            );
            blocks.put(x + "," + y + "," + z, b);
            return b;
        }

        Block getBlock(int x, int y, int z) {
            return blocks.get(x + "," + y + "," + z);
        }
    }

    private static Player fakePlayer(
            AtomicBoolean online,
            AtomicReference<World> worldRef,
            AtomicReference<BlockData> sentData
    ) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (p, method, args) -> switch (method.getName()) {
                    case "isOnline" -> online.get();
                    case "getWorld" -> worldRef.get();
                    case "sendBlockChange" -> {
                        sentData.set((BlockData) args[1]);
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(p);
                    case "equals" -> p == args[0];
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static NoteBlock fakeNoteBlock(String instrument, int note, boolean powered) {
        String asString = "minecraft:note_block[instrument=" + instrument + ",note=" + note + ",powered=" + powered + "]";
        return (NoteBlock) Proxy.newProxyInstance(
                NoteBlock.class.getClassLoader(),
                new Class<?>[]{NoteBlock.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getMaterial" -> Material.NOTE_BLOCK;
                    case "isPowered" -> powered;
                    case "getAsString" -> asString;
                    case "clone" -> fakeNoteBlock(instrument, note, powered);
                    case "hashCode" -> asString.hashCode();
                    case "equals" -> p == args[0];
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static BlockData fakeBlockData(Material material, String asString) {
        return (BlockData) Proxy.newProxyInstance(
                BlockData.class.getClassLoader(),
                new Class<?>[]{BlockData.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getMaterial" -> material;
                    case "getAsString" -> asString;
                    case "clone" -> fakeBlockData(material, asString);
                    case "hashCode" -> asString.hashCode();
                    case "equals" -> p == args[0];
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == char.class) return '\0';
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0.0f;
        if (returnType == double.class) return 0.0d;
        return null;
    }
}
