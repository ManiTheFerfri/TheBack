package com.theback.flashlight;

import com.theback.light.LightLeaseRegistry;
import com.theback.mechanics.CrateStore;
import com.theback.shader.WorldDayShaderChannel;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Light;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class FlashlightManagerRegressionTest {

    private static WorldDayShaderChannel newShaderChannel() {
        return new WorldDayShaderChannel(Logger.getLogger("FlashlightManagerRegressionTest"),
                WorldDayShaderChannel.MODE_NATIVE_WORLDDAY);
    }

    private static ItemStack newFakeItem() {
        return new ItemStack() {
            @Override
            public ItemStack clone() {
                return this;
            }
        };
    }

    @Test
    void holdingFlashlightDoesNotBlockWoodenCrateOnHandOrOffhandOrSneaking() {
        ItemStack fakeFlashlight = newFakeItem();
        FlashlightManager manager = new FlashlightManager(
                new LightLeaseRegistry(new NoOpLightAdapter()),
                newShaderChannel(),
                id -> false,
                true,
                Runnable::run,
                id -> null,
                wl -> fakeLightData(FlashlightManager.LEVEL_NEAR, wl),
                item -> item == fakeFlashlight,
                item -> false,
                item -> item
        );
        World level0 = fakeWorld("theback:level0");
        Block crateBlock = fakeNoteBlock(level0, "wither_skeleton", 2, true);
        Player player = fakePlayerWithHands(UUID.randomUUID(), level0, false, fakeFlashlight, fakeFlashlight);
        Player sneakingPlayer = fakePlayerWithHands(UUID.randomUUID(), level0, true, fakeFlashlight, fakeFlashlight);

        assertTrue(FlashlightManager.isWoodenCrateBlock(crateBlock));
        assertTrue(FlashlightManager.shouldYieldBlockInteract(crateBlock, false));
        assertTrue(FlashlightManager.shouldYieldBlockInteract(crateBlock, true));

        for (EquipmentSlot hand : List.of(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
            PlayerInteractEvent normalClick = new PlayerInteractEvent(
                    player, Action.RIGHT_CLICK_BLOCK, fakeFlashlight, crateBlock, BlockFace.NORTH, hand);
            manager.onPlayerInteract(normalClick);
            assertNotEquals(Event.Result.DENY, normalClick.useItemInHand(),
                    "FlashlightManager must not cancel wooden_crate click on " + hand);
            assertNotEquals(Event.Result.DENY, normalClick.useInteractedBlock(),
                    "FlashlightManager must not deny wooden_crate interaction on " + hand);

            PlayerInteractEvent sneakClick = new PlayerInteractEvent(
                    sneakingPlayer, Action.RIGHT_CLICK_BLOCK, fakeFlashlight, crateBlock, BlockFace.NORTH, hand);
            manager.onPlayerInteract(sneakClick);
            assertNotEquals(Event.Result.DENY, sneakClick.useItemInHand(),
                    "FlashlightManager must not cancel sneaking wooden_crate click on " + hand);
        }
    }

    @Test
    void crateStoreRunsBeforeFlashlightManagerAndAlreadyCancelledInteractIsIgnored() throws Exception {
        Method crateMethod = CrateStore.class.getMethod("onPlayerInteract", PlayerInteractEvent.class);
        Method flashMethod = FlashlightManager.class.getMethod("onPlayerInteract", PlayerInteractEvent.class);
        EventHandler crateHandler = crateMethod.getAnnotation(EventHandler.class);
        EventHandler flashHandler = flashMethod.getAnnotation(EventHandler.class);

        assertNotNull(crateHandler);
        assertNotNull(flashHandler);
        assertTrue(crateHandler.priority().getSlot() < flashHandler.priority().getSlot(),
                "CrateStore.onPlayerInteract (" + crateHandler.priority()
                        + ") must run BEFORE FlashlightManager.onPlayerInteract (" + flashHandler.priority() + ")");

        ItemStack fakeFlashlight = newFakeItem();
        FlashlightManager manager = new FlashlightManager(
                new LightLeaseRegistry(new NoOpLightAdapter()),
                newShaderChannel(),
                id -> false,
                true,
                Runnable::run,
                id -> null,
                wl -> fakeLightData(FlashlightManager.LEVEL_NEAR, wl),
                item -> item == fakeFlashlight,
                item -> false,
                item -> item
        );
        World level0 = fakeWorld("theback:level0");
        Block wallBlock = fakeNoteBlock(level0, "harp", 1, false);
        Player player = fakePlayerWithHands(UUID.randomUUID(), level0, false, fakeFlashlight, null);

        PlayerInteractEvent alreadyCancelled = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, fakeFlashlight, wallBlock, BlockFace.NORTH, EquipmentSlot.HAND);
        alreadyCancelled.setCancelled(true);
        // Should return before inspecting inventory/items (would throw in attemptToggle if useItemInHand == DENY check were removed).
        assertDoesNotThrow(() -> manager.onPlayerInteract(alreadyCancelled));
    }

    @Test
    void holdingFlashlightDoesNotBlockFlippingLeverOrOverworldNoteBlockAndDoesNotYieldOnBackroomsNoteBlockWall() {
        ItemStack fakeFlashlight = newFakeItem();
        FlashlightManager manager = new FlashlightManager(
                new LightLeaseRegistry(new NoOpLightAdapter()),
                newShaderChannel(),
                id -> false,
                true,
                Runnable::run,
                id -> null,
                wl -> fakeLightData(FlashlightManager.LEVEL_NEAR, wl),
                item -> item == fakeFlashlight,
                item -> false,
                item -> item
        );
        World level0 = fakeWorld("theback:level0");
        World overworld = fakeWorld("minecraft:overworld");
        Block leverBlock = fakeBlock(level0, Material.LEVER, fakeBlockData(Material.LEVER));
        Block regularWall = fakeNoteBlock(level0, "harp", 1, false);
        Block overworldNoteBlock = fakeNoteBlock(overworld, "harp", 1, false);
        Player player = fakePlayerWithHands(UUID.randomUUID(), level0, false, fakeFlashlight, null);
        Player overworldPlayer = fakePlayerWithHands(UUID.randomUUID(), overworld, false, fakeFlashlight, null);

        assertTrue(FlashlightManager.isInteractiveBlockType(Material.LEVER));
        assertTrue(FlashlightManager.shouldYieldBlockInteract(leverBlock, false));
        assertFalse(FlashlightManager.shouldYieldBlockInteract(leverBlock, true));
        assertFalse(FlashlightManager.isInteractiveBlockType(Material.NOTE_BLOCK));
        assertFalse(FlashlightManager.shouldYieldBlockInteract(regularWall, false));
        assertTrue(FlashlightManager.shouldYieldBlockInteract(overworldNoteBlock, false),
                "Overworld NOTE_BLOCK must yield when not sneaking");
        assertFalse(FlashlightManager.shouldYieldBlockInteract(overworldNoteBlock, true),
                "Overworld NOTE_BLOCK should allow flashlight toggle when sneaking");
        assertFalse(FlashlightManager.isInteractiveBlockType(Material.STONE));

        PlayerInteractEvent leverClick = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, fakeFlashlight, leverBlock, BlockFace.NORTH, EquipmentSlot.HAND);
        manager.onPlayerInteract(leverClick);
        assertNotEquals(Event.Result.DENY, leverClick.useItemInHand(),
                "FlashlightManager must yield when right-clicking a LEVER");
        assertNotEquals(Event.Result.DENY, leverClick.useInteractedBlock(),
                "FlashlightManager must not block LEVER interaction");

        PlayerInteractEvent noteClick = new PlayerInteractEvent(
                overworldPlayer, Action.RIGHT_CLICK_BLOCK, fakeFlashlight, overworldNoteBlock, BlockFace.NORTH, EquipmentSlot.HAND);
        manager.onPlayerInteract(noteClick);
        assertNotEquals(Event.Result.DENY, noteClick.useItemInHand(),
                "FlashlightManager must yield when right-clicking an Overworld NOTE_BLOCK");
    }

    @Test
    void swapHandItemsLeavesEventUncancelledWhenBlockedForSkinWalkerTaunts() {
        UUID capturedId = UUID.randomUUID();
        ItemStack fakeFlashlight = newFakeItem();
        FlashlightManager manager = new FlashlightManager(
                new LightLeaseRegistry(new NoOpLightAdapter()),
                newShaderChannel(),
                id -> id.equals(capturedId),
                true,
                Runnable::run,
                id -> null,
                wl -> fakeLightData(FlashlightManager.LEVEL_NEAR, wl),
                item -> item == fakeFlashlight,
                item -> false,
                item -> item
        );
        World level0 = fakeWorld("theback:level0");
        Player capturedPlayer = fakePlayerWithHands(capturedId, level0, false, fakeFlashlight, null);

        // Pass a real flashlight item in pre-swap main hand (exposed as offHandItem): removing blockedPredicate would cancel!
        PlayerSwapHandItemsEvent event = new PlayerSwapHandItemsEvent(capturedPlayer, null, fakeFlashlight);
        manager.onSwapHandItems(event);
        assertFalse(event.isCancelled(),
                "FlashlightManager must NOT cancel PlayerSwapHandItemsEvent when blockedPredicate is true (e.g. SkinWalker capture), so SkinWalkerManager can fire INVENTORY taunt");
    }

    @Test
    void maskResendSchedulesNextTickAndSelectsWaterloggedLightVariant() {
        UUID playerId = UUID.randomUUID();
        String worldKey = "theback:level0";
        LightLeaseRegistry.BlockKey impactKey = new LightLeaseRegistry.BlockKey(worldKey, 4, 22, 5);

        List<Runnable> scheduledTasks = new ArrayList<>();
        List<SentLight> sentLights = new ArrayList<>();
        AtomicReference<BlockData> liveBlockData = new AtomicReference<>(fakeLightData(13, false));
        AtomicReference<Player> playerRef = new AtomicReference<>();

        World world = fakeWorldWithBlockData(worldKey, liveBlockData);
        Player player = fakePlayerCapturingBlockChanges(playerId, world, sentLights);
        playerRef.set(player);

        LightLeaseRegistry leases = new LightLeaseRegistry(new InMemoryLightAdapter());
        leases.acquire(impactKey, FlashlightManager.ownerKey(playerId), FlashlightManager.LEVEL_IMPACT);

        FlashlightManager manager = new FlashlightManager(
                leases,
                newShaderChannel(),
                id -> false,
                true,
                scheduledTasks::add,
                id -> id.equals(playerId) ? playerRef.get() : null,
                wl -> fakeLightData(FlashlightManager.LEVEL_NEAR, wl)
        );

        manager.recordImpactKeyForTest(playerId, impactKey);
        manager.syncMaskForPlayer(playerId, player);

        assertEquals(1, sentLights.size(), "Initial owner mask must be sent immediately");
        assertEquals(4, sentLights.getFirst().x());
        assertEquals(FlashlightManager.LEVEL_NEAR, sentLights.getFirst().level());
        assertFalse(sentLights.getFirst().waterlogged(), "Dry impact cell must send dry LIGHT[level=11]");
        assertEquals(1, scheduledTasks.size(),
                "Newly masked impact cell must schedule a next-tick resend to defeat end-of-tick ChunkHolder#broadcastChanges");

        // Simulate next tick AFTER end-of-tick chunk delta flush: resend fires and restores level=11.
        scheduledTasks.removeFirst().run();
        assertEquals(2, sentLights.size());
        assertEquals(4, sentLights.getLast().x());
        assertEquals(FlashlightManager.LEVEL_NEAR, sentLights.getLast().level());
        assertFalse(sentLights.getLast().waterlogged());

        // Steady beam on same cell does not re-queue a resend every tick.
        manager.syncMaskForPlayer(playerId, player);
        assertTrue(scheduledTasks.isEmpty());

        // Waterlogged impact cell restores old cell (4,22,5) and masks new cell (8,20,8) with waterlogged=true LIGHT[level=11].
        sentLights.clear();
        liveBlockData.set(fakeLightData(13, true));
        LightLeaseRegistry.BlockKey waterKey = new LightLeaseRegistry.BlockKey(worldKey, 8, 20, 8);
        leases.acquire(waterKey, FlashlightManager.ownerKey(playerId), FlashlightManager.LEVEL_IMPACT);
        manager.recordImpactKeyForTest(playerId, waterKey);
        manager.syncMaskForPlayer(playerId, player);

        assertEquals(2, sentLights.size(), "Expected restore for old impact cell plus mask for new waterlogged cell");
        assertEquals(4, sentLights.getFirst().x());
        assertEquals(8, sentLights.getLast().x());
        assertEquals(FlashlightManager.LEVEL_NEAR, sentLights.getLast().level());
        assertTrue(sentLights.getLast().waterlogged(),
                "Waterlogged impact cell must send waterlogged=true LIGHT[level=11]");
        assertEquals(1, scheduledTasks.size());
        assertTrue(FlashlightManager.isWaterloggedLight(fakeLightData(13, true)));
        assertFalse(FlashlightManager.isWaterloggedLight(fakeLightData(13, false)));
        assertFalse(FlashlightManager.isWaterloggedLight(fakeBlockData(Material.AIR)));
    }

    @Test
    void flashlightOnNormalizationHandlersAreRegistered() throws Exception {
        assertEquals(EventPriority.MONITOR,
                FlashlightManager.class.getMethod("onPlayerJoin", PlayerJoinEvent.class)
                        .getAnnotation(EventHandler.class).priority());
        assertEquals(EventPriority.HIGH,
                FlashlightManager.class.getMethod("onEntityPickupItem", EntityPickupItemEvent.class)
                        .getAnnotation(EventHandler.class).priority());
        assertEquals(EventPriority.HIGH,
                FlashlightManager.class.getMethod("onInventoryClick", InventoryClickEvent.class)
                        .getAnnotation(EventHandler.class).priority());
        assertEquals(EventPriority.HIGH,
                FlashlightManager.class.getMethod("onInventoryDrag", InventoryDragEvent.class)
                        .getAnnotation(EventHandler.class).priority());

        ItemStack fakeOn = newFakeItem();
        ItemStack fakeOff = newFakeItem();

        UUID playerId = UUID.randomUUID();
        AtomicReference<ItemStack> slot0 = new AtomicReference<>(fakeOn);
        AtomicReference<ItemStack> offHand = new AtomicReference<>(fakeOn);
        AtomicReference<ItemStack> playerCursor = new AtomicReference<>(fakeOn);
        AtomicReference<ItemStack> viewCursor = new AtomicReference<>(null);
        AtomicInteger viewSetCursorCalls = new AtomicInteger();
        List<Runnable> scheduledTasks = new ArrayList<>();
        AtomicReference<Player> playerRef = new AtomicReference<>();
        AtomicBoolean containerOpen = new AtomicBoolean(false);

        WorldDayShaderChannel shaderChannel = newShaderChannel();
        FlashlightManager manager = new FlashlightManager(
                new LightLeaseRegistry(new NoOpLightAdapter()),
                shaderChannel,
                id -> false,
                true,
                scheduledTasks::add,
                id -> id.equals(playerId) ? playerRef.get() : null,
                wl -> fakeLightData(FlashlightManager.LEVEL_NEAR, wl),
                item -> item == fakeOn || item == fakeOff,
                item -> item == fakeOn,
                item -> fakeOff,
                inv -> inv != null && containerOpen.get()
        );

        PlayerInventory inv = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[]{PlayerInventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getSize" -> 36;
                    case "getItem" -> ((int) args[0] == 0) ? slot0.get() : null;
                    case "setItem" -> {
                        if ((int) args[0] == 0) {
                            slot0.set((ItemStack) args[1]);
                        }
                        yield null;
                    }
                    case "getItemInOffHand" -> offHand.get();
                    case "setItemInOffHand" -> {
                        offHand.set((ItemStack) args[0]);
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                }
        );
        Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> playerId;
                    case "getInventory" -> inv;
                    case "getItemOnCursor" -> playerCursor.get();
                    case "setItemOnCursor" -> {
                        playerCursor.set((ItemStack) args[0]);
                        yield null;
                    }
                    case "isOnline" -> true;
                    default -> defaultValue(method.getReturnType());
                }
        );
        playerRef.set(player);
        AtomicReference<InventoryType> topType = new AtomicReference<>(null);
        Inventory topInv = (Inventory) Proxy.newProxyInstance(
                Inventory.class.getClassLoader(),
                new Class<?>[]{Inventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getType" -> topType.get();
                    case "getSize" -> 27;
                    default -> defaultValue(method.getReturnType());
                }
        );
        InventoryView view = (InventoryView) Proxy.newProxyInstance(
                InventoryView.class.getClassLoader(),
                new Class<?>[]{InventoryView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getPlayer" -> player;
                    case "getTopInventory" -> topInv;
                    case "getBottomInventory" -> inv;
                    case "getInventory" -> topInv;
                    case "getSlotType" -> InventoryType.SlotType.CONTAINER;
                    case "getCursor" -> viewCursor.get();
                    case "setCursor" -> {
                        viewSetCursorCalls.incrementAndGet();
                        viewCursor.set((ItemStack) args[0]);
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                }
        );

        // 1. Behavioral test for !isLit SWAP_OFFHAND normalization in onInventoryClick
        InventoryClickEvent swapClick = new InventoryClickEvent(
                view, InventoryType.SlotType.CONTAINER, 0, ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP);
        manager.onInventoryClick(swapClick);
        assertSame(fakeOff, offHand.get(),
                "onInventoryClick must normalize offhand flashlight_on to flashlight_off on SWAP_OFFHAND when !isLit");

        // 2. Behavioral test for !isLit DOUBLE_CLICK scheduling next-tick inventory/cursor sweep
        offHand.set(fakeOn);
        slot0.set(fakeOn);
        playerCursor.set(fakeOn);
        InventoryClickEvent doubleClick = new InventoryClickEvent(
                view, InventoryType.SlotType.CONTAINER, 0, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR);
        manager.onInventoryClick(doubleClick);
        assertEquals(1, scheduledTasks.size(), "DOUBLE_CLICK while !isLit must schedule next-tick cleanup");
        scheduledTasks.removeFirst().run();
        assertSame(fakeOff, slot0.get(), "DOUBLE_CLICK cleanup must normalize slot 0");
        assertSame(fakeOff, offHand.get(), "DOUBLE_CLICK cleanup must normalize offhand");
        assertSame(fakeOff, playerCursor.get(), "DOUBLE_CLICK cleanup must normalize cursor");

        // 3. Behavioral test for onPlayerJoin normalizing leftover flashlight_on and clearing stale shader bit
        slot0.set(fakeOn);
        offHand.set(fakeOn);
        playerCursor.set(fakeOn);
        shaderChannel.update(player, s -> s.flashlightOn(true));
        manager.onPlayerJoin(new PlayerJoinEvent(player, net.kyori.adventure.text.Component.empty()));
        assertSame(fakeOff, slot0.get(), "onPlayerJoin must normalize slot 0 flashlight_on");
        assertSame(fakeOff, offHand.get(), "onPlayerJoin must normalize offhand flashlight_on");
        assertSame(fakeOff, playerCursor.get(), "onPlayerJoin must normalize cursor flashlight_on");
        assertFalse(shaderChannel.stateFor(playerId).flashlightOn(), "onPlayerJoin must clear stale flashlightOn shader flag");

        // 4. Behavioral test for onEntityPickupItem normalizing dropped flashlight_on
        AtomicReference<ItemStack> pickedStack = new AtomicReference<>(fakeOn);
        Item itemEntity = (Item) Proxy.newProxyInstance(
                Item.class.getClassLoader(),
                new Class<?>[]{Item.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getItemStack" -> pickedStack.get();
                    case "setItemStack" -> {
                        pickedStack.set((ItemStack) args[0]);
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                }
        );
        manager.onEntityPickupItem(new EntityPickupItemEvent(player, itemEntity, 0));
        assertSame(fakeOff, pickedStack.get(), "onEntityPickupItem must normalize picked-up flashlight_on to flashlight_off");

        // 5. Behavioral test for onInventoryDrag calling event.setCursor(...) (not view.setCursor(...))
        // and scheduling a next-tick cursor normalization in case CraftBukkit restores carried item on cancel
        playerCursor.set(fakeOn);
        scheduledTasks.clear();
        InventoryDragEvent dragEvent = new InventoryDragEvent(
                view, null, fakeOn, false, Map.of(0, fakeOn));
        manager.onInventoryDrag(dragEvent);
        assertTrue(dragEvent.isCancelled(), "onInventoryDrag must cancel dragging flashlight_on into a container or while !isLit");
        assertSame(fakeOff, dragEvent.getCursor(),
                "onInventoryDrag must normalize event.getCursor() via event.setCursor(...) so CraftBukkit does not overwrite it on cancel");
        assertEquals(0, viewSetCursorCalls.get(),
                "onInventoryDrag must NOT call event.getView().setCursor(...) instead of event.setCursor(...)");
        assertEquals(1, scheduledTasks.size(), "onInventoryDrag must schedule next-tick cursor normalization");
        scheduledTasks.removeFirst().run();
        assertSame(fakeOff, playerCursor.get(), "Next-tick drag cleanup must normalize player cursor flashlight_on to flashlight_off");

        // 6. Behavioral test for isContainerTopInventory + dragsIntoContainer calling forceOff when player IS lit
        // (Avoid referencing Paper 1.21.11 InventoryType.CHEST directly in headless JUnit because MenuType <clinit> requires RegistryAccess.)
        assertFalse(FlashlightManager.isContainerTopInventory(null));
        assertFalse(FlashlightManager.isContainerTopInventory(topInv));
        containerOpen.set(true);
        slot0.set(fakeOn);
        offHand.set(fakeOn);
        playerCursor.set(fakeOn);
        scheduledTasks.clear();
        manager.markLitForTest(playerId);
        shaderChannel.update(player, s -> s.flashlightOn(true));
        assertTrue(manager.isOn(playerId));

        InventoryDragEvent containerDrag = new InventoryDragEvent(
                view, null, fakeOn, false, Map.of(0, fakeOn));
        manager.onInventoryDrag(containerDrag);
        assertTrue(containerDrag.isCancelled(), "onInventoryDrag must cancel dragging flashlight_on into a container");
        assertSame(fakeOff, containerDrag.getCursor());
        assertFalse(manager.isOn(playerId), "Dragging flashlight_on into a container while lit must invoke forceOff(player)");
        assertFalse(shaderChannel.stateFor(playerId).flashlightOn(), "forceOff must clear flashlightOn shader flag");
        assertSame(fakeOff, slot0.get(), "forceOff must normalize slot 0 flashlight_on");
        assertSame(fakeOff, offHand.get(), "forceOff must normalize offhand flashlight_on");
        assertSame(fakeOff, playerCursor.get(), "forceOff must normalize cursor flashlight_on");
        // Even if CraftBukkit restores the carried item after the cancelled drag, next-tick cleanup normalizes it again.
        playerCursor.set(fakeOn);
        assertEquals(1, scheduledTasks.size(), "Container drag must schedule next-tick cursor normalization");
        scheduledTasks.removeFirst().run();
        assertSame(fakeOff, playerCursor.get(), "Next-tick container drag cleanup must normalize restored cursor");
    }

    private static final class NoOpLightAdapter implements LightLeaseRegistry.LightWorldAdapter {
        @Override
        public LightLeaseRegistry.BlockSnapshot readBlock(LightLeaseRegistry.BlockKey key) {
            return LightLeaseRegistry.BlockSnapshot.air();
        }

        @Override
        public void setLightBlock(LightLeaseRegistry.BlockKey key, int level, boolean waterlogged) {
        }

        @Override
        public void restoreBlock(LightLeaseRegistry.BlockKey key, LightLeaseRegistry.BlockSnapshot original) {
        }
    }

    private static final class InMemoryLightAdapter implements LightLeaseRegistry.LightWorldAdapter {
        @Override
        public LightLeaseRegistry.BlockSnapshot readBlock(LightLeaseRegistry.BlockKey key) {
            return LightLeaseRegistry.BlockSnapshot.air();
        }

        @Override
        public void setLightBlock(LightLeaseRegistry.BlockKey key, int level, boolean waterlogged) {
        }

        @Override
        public void restoreBlock(LightLeaseRegistry.BlockKey key, LightLeaseRegistry.BlockSnapshot original) {
        }
    }

    private static World fakeWorld(String worldKey) {
        NamespacedKey key = NamespacedKey.fromString(worldKey);
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getKey" -> key;
                    case "getName" -> worldKey;
                    case "isChunkLoaded" -> true;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static World fakeWorldWithBlockData(String worldKey, AtomicReference<BlockData> dataRef) {
        NamespacedKey key = NamespacedKey.fromString(worldKey);
        Block[] blockHolder = new Block[1];
        World world = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getKey" -> key;
                    case "getName" -> worldKey;
                    case "isChunkLoaded" -> true;
                    case "getBlockAt" -> blockHolder[0];
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                }
        );
        blockHolder[0] = (Block) Proxy.newProxyInstance(
                Block.class.getClassLoader(),
                new Class<?>[]{Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getWorld" -> world;
                    case "getBlockData" -> dataRef.get();
                    case "getType" -> dataRef.get().getMaterial();
                    default -> defaultValue(method.getReturnType());
                }
        );
        return world;
    }

    private record SentLight(int x, int y, int z, int level, boolean waterlogged) {}

    private static Block fakeNoteBlock(World world, String instrument, int noteId, boolean powered) {
        String blockDataStr = "minecraft:note_block[instrument=" + instrument
                + ",note=" + noteId + ",powered=" + powered + "]";
        NoteBlock data = (NoteBlock) Proxy.newProxyInstance(
                NoteBlock.class.getClassLoader(),
                new Class<?>[]{NoteBlock.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMaterial" -> Material.NOTE_BLOCK;
                    case "getAsString" -> blockDataStr;
                    case "isPowered" -> powered;
                    default -> defaultValue(method.getReturnType());
                }
        );
        return fakeBlock(world, Material.NOTE_BLOCK, data);
    }

    private static Block fakeBlock(World world, Material material, BlockData data) {
        return (Block) Proxy.newProxyInstance(
                Block.class.getClassLoader(),
                new Class<?>[]{Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getWorld" -> world;
                    case "getType" -> material;
                    case "getBlockData" -> data;
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static BlockData fakeBlockData(Material material) {
        return (BlockData) Proxy.newProxyInstance(
                BlockData.class.getClassLoader(),
                new Class<?>[]{BlockData.class},
                (proxy, method, args) -> "getMaterial".equals(method.getName()) ? material : defaultValue(method.getReturnType())
        );
    }

    private static Light fakeLightData(int level, boolean waterlogged) {
        return (Light) Proxy.newProxyInstance(
                Light.class.getClassLoader(),
                new Class<?>[]{Light.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMaterial" -> Material.LIGHT;
                    case "getLevel" -> level;
                    case "isWaterlogged" -> waterlogged;
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Player fakePlayerWithHands(UUID uuid, World world, boolean sneaking, ItemStack mainHand, ItemStack offHand) {
        PlayerInventory inv = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[]{PlayerInventory.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getItemInMainHand" -> mainHand;
                    case "getItemInOffHand" -> offHand;
                    default -> defaultValue(method.getReturnType());
                }
        );
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getWorld" -> world;
                    case "isOnline" -> true;
                    case "isSneaking" -> sneaking;
                    case "getInventory" -> inv;
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Player fakePlayerCapturingBlockChanges(UUID uuid, World world, List<SentLight> sentLights) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getWorld" -> world;
                    case "isOnline" -> true;
                    case "sendBlockChange" -> {
                        if (args != null && args.length == 2
                                && args[0] instanceof Location loc
                                && args[1] instanceof Light light) {
                            sentLights.add(new SentLight(
                                    loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(),
                                    light.getLevel(), light.isWaterlogged()));
                        }
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
