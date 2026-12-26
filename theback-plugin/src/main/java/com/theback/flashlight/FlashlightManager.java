package com.theback.flashlight;

import com.theback.carrier.CarrierRegistry;
import com.theback.config.TheBackConfig;
import com.theback.level.BackroomsLevelId;
import com.theback.light.LightLeaseRegistry;
import com.theback.shader.PlayerShaderState;
import com.theback.shader.WorldDayShaderChannel;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Light;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Server-authoritative flashlight controller using a 2-tick NaN-free 3D DDA raycast,
 * {@link LightLeaseRegistry} fixture-precedence stepping, owner-aware client packet masking,
 * and {@link WorldDayShaderChannel} bit {@code 18} synchronization.
 */
public final class FlashlightManager implements Listener {
    public static final int LEVEL_NEAR = 11;
    public static final int LEVEL_IMPACT = 13;
    public static final double MAX_RAY_DISTANCE = FlashlightDda.DEFAULT_MAX_DISTANCE;
    public static final long BEAM_UPDATE_PERIOD_TICKS = 2L;

    public static final Key CLICK_SOUND_KEY = Key.key("theback", "flashlight_click");
    public static final float CLICK_VOLUME = 0.5f;
    public static final float CLICK_PITCH = 1.0f;

    public static final Component WET_FLASHLIGHT_MESSAGE = Component.text("Your flashlight got wet. ", NamedTextColor.WHITE)
            .append(Component.text("It no longer works", NamedTextColor.RED));
    public static final long WET_MESSAGE_DURATION_MS = 2500L;

    private final LightLeaseRegistry lightLeaseRegistry;
    private final WorldDayShaderChannel shaderChannel;
    private final Predicate<UUID> blockedPredicate;
    private final Consumer<Runnable> nextTickScheduler;
    private final Function<UUID, Player> playerLookup;
    private final Function<Boolean, BlockData> maskedLightFactory;
    private final Predicate<ItemStack> isFlashlightCheck;
    private final Predicate<ItemStack> isFlashlightOnCheck;
    private final Function<ItemStack, ItemStack> flashlightOffConverter;
    private final Predicate<Inventory> containerTopCheck;
    private volatile boolean swapOffhandToggle;

    private final Set<UUID> litPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Set<LightLeaseRegistry.BlockKey>> activeLeases = new ConcurrentHashMap<>();
    private final Map<UUID, LightLeaseRegistry.BlockKey> lastMaskedImpact = new ConcurrentHashMap<>();
    private final Map<UUID, LightLeaseRegistry.BlockKey> currentImpactKeys = new ConcurrentHashMap<>();
    private final Map<UUID, Long> wetMessageUntilMs = new ConcurrentHashMap<>();

    private volatile Plugin plugin;
    private BukkitTask beamTask;
    private BlockData maskedLightDry;
    private BlockData maskedLightWaterlogged;

    public FlashlightManager(
            LightLeaseRegistry lightLeaseRegistry,
            WorldDayShaderChannel shaderChannel,
            Predicate<UUID> blockedPredicate
    ) {
        this(lightLeaseRegistry, shaderChannel, blockedPredicate, true);
    }

    public FlashlightManager(
            LightLeaseRegistry lightLeaseRegistry,
            WorldDayShaderChannel shaderChannel,
            Predicate<UUID> blockedPredicate,
            boolean swapOffhandToggle
    ) {
        this(lightLeaseRegistry, shaderChannel, blockedPredicate, swapOffhandToggle, null, null, null, null, null);
    }

    FlashlightManager(
            LightLeaseRegistry lightLeaseRegistry,
            WorldDayShaderChannel shaderChannel,
            Predicate<UUID> blockedPredicate,
            boolean swapOffhandToggle,
            Consumer<Runnable> nextTickScheduler,
            Function<UUID, Player> playerLookup,
            Function<Boolean, BlockData> maskedLightFactory
    ) {
        this(lightLeaseRegistry, shaderChannel, blockedPredicate, swapOffhandToggle,
                nextTickScheduler, playerLookup, maskedLightFactory, null, null);
    }

    FlashlightManager(
            LightLeaseRegistry lightLeaseRegistry,
            WorldDayShaderChannel shaderChannel,
            Predicate<UUID> blockedPredicate,
            boolean swapOffhandToggle,
            Consumer<Runnable> nextTickScheduler,
            Function<UUID, Player> playerLookup,
            Function<Boolean, BlockData> maskedLightFactory,
            Predicate<ItemStack> isFlashlightOnCheck,
            Function<ItemStack, ItemStack> flashlightOffConverter
    ) {
        this(lightLeaseRegistry, shaderChannel, blockedPredicate, swapOffhandToggle,
                nextTickScheduler, playerLookup, maskedLightFactory, null, isFlashlightOnCheck, flashlightOffConverter);
    }

    FlashlightManager(
            LightLeaseRegistry lightLeaseRegistry,
            WorldDayShaderChannel shaderChannel,
            Predicate<UUID> blockedPredicate,
            boolean swapOffhandToggle,
            Consumer<Runnable> nextTickScheduler,
            Function<UUID, Player> playerLookup,
            Function<Boolean, BlockData> maskedLightFactory,
            Predicate<ItemStack> isFlashlightCheck,
            Predicate<ItemStack> isFlashlightOnCheck,
            Function<ItemStack, ItemStack> flashlightOffConverter
    ) {
        this(lightLeaseRegistry, shaderChannel, blockedPredicate, swapOffhandToggle,
                nextTickScheduler, playerLookup, maskedLightFactory, isFlashlightCheck,
                isFlashlightOnCheck, flashlightOffConverter, null);
    }

    FlashlightManager(
            LightLeaseRegistry lightLeaseRegistry,
            WorldDayShaderChannel shaderChannel,
            Predicate<UUID> blockedPredicate,
            boolean swapOffhandToggle,
            Consumer<Runnable> nextTickScheduler,
            Function<UUID, Player> playerLookup,
            Function<Boolean, BlockData> maskedLightFactory,
            Predicate<ItemStack> isFlashlightCheck,
            Predicate<ItemStack> isFlashlightOnCheck,
            Function<ItemStack, ItemStack> flashlightOffConverter,
            Predicate<Inventory> containerTopCheck
    ) {
        this.lightLeaseRegistry = Objects.requireNonNull(lightLeaseRegistry, "lightLeaseRegistry");
        this.shaderChannel = Objects.requireNonNull(shaderChannel, "shaderChannel");
        this.blockedPredicate = Objects.requireNonNull(blockedPredicate, "blockedPredicate");
        this.swapOffhandToggle = swapOffhandToggle;
        this.nextTickScheduler = nextTickScheduler != null ? nextTickScheduler : task -> {
            Plugin p = this.plugin;
            if (p != null && p.isEnabled()) {
                Bukkit.getScheduler().runTask(p, task);
            }
        };
        this.playerLookup = playerLookup != null ? playerLookup : Bukkit::getPlayer;
        this.maskedLightFactory = maskedLightFactory != null ? maskedLightFactory : FlashlightManager::createDefaultMaskedLightData;
        this.isFlashlightCheck = isFlashlightCheck != null ? isFlashlightCheck : FlashlightItemFactory::isFlashlight;
        this.isFlashlightOnCheck = isFlashlightOnCheck != null ? isFlashlightOnCheck : FlashlightItemFactory::isFlashlightOn;
        this.flashlightOffConverter = flashlightOffConverter != null ? flashlightOffConverter : FlashlightManager::toFlashlightOffPreservingAmount;
        this.containerTopCheck = containerTopCheck != null ? containerTopCheck : FlashlightManager::isContainerTopInventory;
    }

    public static String ownerKey(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return LightLeaseRegistry.FLASHLIGHT_OWNER_PREFIX + playerId;
    }

    /**
     * Selects the impact air cell for the flashlight beam, walking backwards along {@code ray.airCells()}
     * if {@code hasFixtureLease} reports a fixture occupying the preferred impact cell.
     *
     * @return the nearest non-fixture air cell at or before {@code ray.impactPos()}, or {@code null} if none exists
     */
    public static FlashlightDda.BlockCoord selectImpactCell(
            FlashlightDda.RayResult ray,
            Predicate<FlashlightDda.BlockCoord> hasFixtureLease
    ) {
        if (ray == null || ray.impactPos() == null || ray.airCells().isEmpty()) {
            return null;
        }
        FlashlightDda.BlockCoord preferred = ray.impactPos();
        if (hasFixtureLease == null || !hasFixtureLease.test(preferred)) {
            return preferred;
        }
        List<FlashlightDda.BlockCoord> cells = ray.airCells();
        int startIndex = cells.indexOf(preferred);
        if (startIndex < 0) {
            startIndex = cells.size() - 1;
        }
        for (int i = startIndex; i >= 0; i--) {
            FlashlightDda.BlockCoord candidate = cells.get(i);
            if (!hasFixtureLease.test(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Determines whether the owning player should receive a client-only {@code LIGHT[level=11]}
     * packet masking their own {@code LIGHT[level=13]} impact block so Iris does not double-light
     * their own beam while leaving teammate beams and fixture lights untouched.
     */
    public static boolean shouldMaskSelfImpact(int flashlightOwnerCount, int winningLevel) {
        return flashlightOwnerCount == 1 && winningLevel == LEVEL_IMPACT;
    }

    public boolean isOn(UUID playerId) {
        return playerId != null && litPlayers.contains(playerId);
    }

    public boolean isWetMessageActive(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        Long until = wetMessageUntilMs.get(playerId);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() < until) {
            return true;
        }
        wetMessageUntilMs.remove(playerId, until);
        return false;
    }

    public void applyConfig(TheBackConfig.MechanicsConfig mechanics) {
        Objects.requireNonNull(mechanics, "mechanics");
        this.swapOffhandToggle = mechanics.flashlightSwapOffhandToggle();
    }

    public void startTask(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        stopTask();
        this.plugin = plugin;
        this.beamTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tickBeams,
                BEAM_UPDATE_PERIOD_TICKS,
                BEAM_UPDATE_PERIOD_TICKS
        );
    }

    public void stopTask() {
        BukkitTask task = this.beamTask;
        if (task != null) {
            task.cancel();
            this.beamTask = null;
        }
        this.plugin = null;
        for (UUID uuid : new HashSet<>(litPlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                forceOff(player);
            } else {
                releasePlayerLights(uuid, null);
                litPlayers.remove(uuid);
            }
        }
        for (UUID uuid : new HashSet<>(activeLeases.keySet())) {
            releasePlayerLights(uuid, Bukkit.getPlayer(uuid));
        }
        for (UUID uuid : new HashSet<>(lastMaskedImpact.keySet())) {
            restoreMaskedIfNeeded(uuid, Bukkit.getPlayer(uuid), null);
        }
        currentImpactKeys.clear();
        wetMessageUntilMs.clear();
    }

    public void giveFlashlightOff(Player player) {
        Objects.requireNonNull(player, "player");
        PlayerInventory inv = player.getInventory();
        ItemStack flashlight = FlashlightItemFactory.createFlashlightOff();
        ItemStack slotZero = inv.getItem(0);
        if (slotZero == null || slotZero.isEmpty()) {
            inv.setItem(0, flashlight);
        } else {
            inv.addItem(flashlight);
        }
    }

    public void forceOff(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean wasOn = litPlayers.remove(uuid);
        swapInventoryFlashlightsOff(player);
        releasePlayerLights(uuid, player);
        if (wasOn) {
            shaderChannel.update(player, s -> s.flashlightOn(false));
        } else {
            PlayerShaderState existing = shaderChannel.stateFor(uuid);
            if (existing != null && existing.flashlightOn()) {
                shaderChannel.update(player, s -> s.flashlightOn(false));
            }
        }
    }

    public void forceAllOff(World world) {
        if (world == null) {
            return;
        }
        for (Player player : world.getPlayers()) {
            forceOff(player);
        }
    }

    static boolean isInteractiveBlockType(Material type) {
        if (type == null || type == Material.NOTE_BLOCK) {
            return false;
        }
        if (type == Material.LEVER) {
            return true;
        }
        return Bukkit.getServer() != null && type.isInteractable();
    }

    static boolean isWoodenCrateBlock(Block block) {
        if (block == null || block.getType() != Material.NOTE_BLOCK) {
            return false;
        }
        World world = block.getWorld();
        if (world == null || !BackroomsLevelId.isBackroomsWorld(world)) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof NoteBlock nb)) {
            return false;
        }
        CarrierRegistry.NoteBlockProps props = CarrierRegistry.readNoteBlockProps(nb);
        return props.powered()
                && "wither_skeleton".equals(props.instrument())
                && props.note() == 2;
    }

    static boolean shouldYieldBlockInteract(Block block, boolean sneaking) {
        if (block == null) {
            return false;
        }
        if (isWoodenCrateBlock(block)) {
            return true;
        }
        if (sneaking) {
            return false;
        }
        if (block.getType() == Material.NOTE_BLOCK) {
            World world = block.getWorld();
            return world != null && !BackroomsLevelId.isBackroomsWorld(world);
        }
        return isInteractiveBlockType(block.getType());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        EquipmentSlot hand = event.getHand();
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) {
            return;
        }
        if (event.useItemInHand() == Event.Result.DENY) {
            return;
        }
        Player player = event.getPlayer();
        if (blockedPredicate.test(player.getUniqueId())) {
            return;
        }
        if (action == Action.RIGHT_CLICK_BLOCK && shouldYieldBlockInteract(event.getClickedBlock(), player.isSneaking())) {
            return;
        }
        ItemStack item = getItemInSlot(player.getInventory(), hand);
        if (!isFlashlightCheck.test(item)) {
            return;
        }
        event.setCancelled(true);
        attemptToggle(player, hand);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHandItems(PlayerSwapHandItemsEvent event) {
        if (!swapOffhandToggle) {
            return;
        }
        Player player = event.getPlayer();
        if (blockedPredicate.test(player.getUniqueId())) {
            return;
        }
        // Pre-swap items are exposed via getOffHandItem() (was main) and getMainHandItem() (was offhand).
        ItemStack mainBefore = event.getOffHandItem();
        ItemStack offBefore = event.getMainHandItem();
        EquipmentSlot targetSlot;
        if (isFlashlightCheck.test(mainBefore)) {
            targetSlot = EquipmentSlot.HAND;
        } else if (isFlashlightCheck.test(offBefore)) {
            targetSlot = EquipmentSlot.OFF_HAND;
        } else {
            return;
        }
        event.setCancelled(true);
        attemptToggle(player, targetSlot);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (!litPlayers.contains(uuid)) {
            swapInventoryFlashlightsOff(player);
            PlayerShaderState existing = shaderChannel.stateFor(uuid);
            if (existing != null && existing.flashlightOn()) {
                shaderChannel.update(player, s -> s.flashlightOn(false));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPickupItem(EntityPickupItemEvent event) {
        ItemStack item = event.getItem().getItemStack();
        if (!isFlashlightOnCheck.test(item)) {
            return;
        }
        event.getItem().setItemStack(flashlightOffConverter.apply(item));
    }

    static boolean isContainerTopInventory(Inventory top) {
        if (top == null) {
            return false;
        }
        InventoryType type = top.getType();
        return type != null && type != InventoryType.CRAFTING && type != InventoryType.PLAYER;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean isLit = litPlayers.contains(uuid);
        Inventory top = event.getView().getTopInventory();
        boolean hasContainerTop = containerTopCheck.test(top);
        Inventory clickedInv = event.getClickedInventory();

        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();

        if (!isLit) {
            if (isFlashlightOnCheck.test(current)) {
                event.setCurrentItem(flashlightOffConverter.apply(current));
            }
            if (isFlashlightOnCheck.test(cursor)) {
                event.getView().setCursor(flashlightOffConverter.apply(cursor));
            }
            if (event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
                ItemStack hotbar = player.getInventory().getItem(event.getHotbarButton());
                if (isFlashlightOnCheck.test(hotbar)) {
                    player.getInventory().setItem(event.getHotbarButton(), flashlightOffConverter.apply(hotbar));
                }
            }
            if (event.getClick() == ClickType.SWAP_OFFHAND) {
                ItemStack offHand = player.getInventory().getItemInOffHand();
                if (isFlashlightOnCheck.test(offHand)) {
                    player.getInventory().setItemInOffHand(flashlightOffConverter.apply(offHand));
                }
            }
            if (event.getClick() == ClickType.DOUBLE_CLICK) {
                nextTickScheduler.accept(() -> {
                    Player p = playerLookup.apply(uuid);
                    if (p != null && p.isOnline() && !litPlayers.contains(uuid)) {
                        swapInventoryFlashlightsOff(p);
                    }
                });
            }
            return;
        }

        if (!hasContainerTop) {
            return;
        }
        boolean depositingToTop = false;
        if (clickedInv != null && clickedInv.equals(top)) {
            if (isFlashlightOnCheck.test(cursor)) {
                event.getView().setCursor(flashlightOffConverter.apply(cursor));
                depositingToTop = true;
            }
            if (event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
                ItemStack hotbar = player.getInventory().getItem(event.getHotbarButton());
                if (isFlashlightOnCheck.test(hotbar)) {
                    player.getInventory().setItem(event.getHotbarButton(), flashlightOffConverter.apply(hotbar));
                    depositingToTop = true;
                }
            }
            if (event.getClick() == ClickType.SWAP_OFFHAND) {
                ItemStack offHand = player.getInventory().getItemInOffHand();
                if (isFlashlightOnCheck.test(offHand)) {
                    player.getInventory().setItemInOffHand(flashlightOffConverter.apply(offHand));
                    depositingToTop = true;
                }
            }
        } else if (event.isShiftClick() && isFlashlightOnCheck.test(current)) {
            event.setCurrentItem(flashlightOffConverter.apply(current));
            depositingToTop = true;
        }
        if (depositingToTop) {
            nextTickScheduler.accept(() -> {
                Player p = playerLookup.apply(uuid);
                if (p != null && p.isOnline() && litPlayers.contains(uuid) && !isHoldingFlashlightOn(p)) {
                    forceOff(p);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        ItemStack oldCursor = event.getOldCursor();
        if (!isFlashlightOnCheck.test(oldCursor)) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        boolean hasContainerTop = containerTopCheck.test(top);
        int topSize = hasContainerTop ? top.getSize() : 0;
        boolean dragsIntoContainer = hasContainerTop && event.getRawSlots().stream().anyMatch(slot -> slot < topSize);
        if (dragsIntoContainer || !litPlayers.contains(player.getUniqueId())) {
            UUID uuid = player.getUniqueId();
            event.setCancelled(true);
            event.setCursor(flashlightOffConverter.apply(oldCursor));
            if (dragsIntoContainer) {
                forceOff(player);
            }
            // Also normalize cursor on the next tick in case CraftBukkit restores pre-drag carried state on cancel.
            nextTickScheduler.accept(() -> {
                Player p = playerLookup.apply(uuid);
                if (p != null && p.isOnline() && !litPlayers.contains(uuid)) {
                    ItemStack cur = p.getItemOnCursor();
                    if (isFlashlightOnCheck.test(cur)) {
                        p.setItemOnCursor(flashlightOffConverter.apply(cur));
                    }
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        ItemStack dropped = event.getItemDrop().getItemStack();
        if (!FlashlightItemFactory.isFlashlightOn(dropped)) {
            return;
        }
        event.getItemDrop().setItemStack(toFlashlightOffPreservingAmount(dropped));
        Player player = event.getPlayer();
        if (!isHoldingFlashlightOn(player)) {
            forceOff(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        forceOff(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        List<ItemStack> drops = event.getDrops();
        for (int i = 0; i < drops.size(); i++) {
            ItemStack item = drops.get(i);
            if (FlashlightItemFactory.isFlashlightOn(item)) {
                ItemStack off = FlashlightItemFactory.createFlashlightOff();
                off.setAmount(item.getAmount());
                drops.set(i, off);
            }
        }
        forceOff(event.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        swapInventoryFlashlightsOff(player);
        litPlayers.remove(uuid);
        wetMessageUntilMs.remove(uuid);
        releasePlayerLights(uuid, player);
    }

    private void attemptToggle(Player player, EquipmentSlot slot) {
        UUID uuid = player.getUniqueId();
        if (blockedPredicate.test(uuid)) {
            return;
        }
        PlayerInventory inv = player.getInventory();
        ItemStack item = getItemInSlot(inv, slot);
        if (!FlashlightItemFactory.isFlashlight(item)) {
            return;
        }

        // Always play click sound on toggle attempt, including in Poolrooms & Infinite Field.
        player.playSound(
                Sound.sound(CLICK_SOUND_KEY, Sound.Source.PLAYER, CLICK_VOLUME, CLICK_PITCH),
                Sound.Emitter.self()
        );

        boolean allowsTorch = BackroomsLevelId.byWorld(player.getWorld())
                .map(BackroomsLevelId::allowsTorch)
                .orElse(true);
        if (!allowsTorch) {
            wetMessageUntilMs.put(uuid, System.currentTimeMillis() + WET_MESSAGE_DURATION_MS);
            player.sendActionBar(WET_FLASHLIGHT_MESSAGE);
            forceOff(player);
            return;
        }

        boolean currentlyOn = litPlayers.contains(uuid) || FlashlightItemFactory.isFlashlightOn(item);
        if (currentlyOn) {
            swapInventoryFlashlightsOff(player);
            litPlayers.remove(uuid);
            releasePlayerLights(uuid, player);
            shaderChannel.update(player, s -> s.flashlightOn(false));
        } else {
            setItemInSlot(inv, slot, FlashlightItemFactory.createFlashlightOn());
            litPlayers.add(uuid);
            shaderChannel.update(player, s -> s.flashlightOn(true));
            updatePlayerBeam(player);
            syncMaskForPlayer(uuid, player);
        }
    }

    private void tickBeams() {
        currentImpactKeys.clear();
        for (UUID uuid : new HashSet<>(litPlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                litPlayers.remove(uuid);
                releasePlayerLights(uuid, null);
                continue;
            }
            updatePlayerBeam(player);
        }
        // Second pass settles owner-aware packet masks after every active beam has updated this tick.
        for (UUID uuid : new HashSet<>(litPlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                syncMaskForPlayer(uuid, player);
            }
        }
    }

    private void updatePlayerBeam(Player player) {
        UUID uuid = player.getUniqueId();
        if (blockedPredicate.test(uuid) || !isHoldingFlashlightOn(player)) {
            forceOff(player);
            return;
        }
        World world = player.getWorld();
        if (world == null) {
            forceOff(player);
            return;
        }
        boolean allowsTorch = BackroomsLevelId.byWorld(world)
                .map(BackroomsLevelId::allowsTorch)
                .orElse(true);
        if (!allowsTorch) {
            forceOff(player);
            return;
        }

        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection();
        String worldKey = world.getKey() != null ? world.getKey().asString() : world.getName();

        FlashlightDda.RayResult ray = FlashlightDda.trace(
                eye.getX(),
                eye.getY(),
                eye.getZ(),
                dir.getX(),
                dir.getY(),
                dir.getZ(),
                MAX_RAY_DISTANCE,
                coord -> world.getBlockAt(coord.x(), coord.y(), coord.z()).getType().isOccluding(),
                coord -> world.isChunkLoaded(coord.x() >> 4, coord.z() >> 4)
        );

        String owner = ownerKey(uuid);
        Set<LightLeaseRegistry.BlockKey> newLeases = new HashSet<>(2);
        LightLeaseRegistry.BlockKey newImpactKey = null;

        if (!ray.isEmpty()) {
            FlashlightDda.BlockCoord nearCoord = ray.nearPos();
            if (nearCoord != null) {
                LightLeaseRegistry.BlockKey nearKey = new LightLeaseRegistry.BlockKey(
                        worldKey, nearCoord.x(), nearCoord.y(), nearCoord.z());
                if (lightLeaseRegistry.acquire(nearKey, owner, LEVEL_NEAR)) {
                    newLeases.add(nearKey);
                }
            }

            FlashlightDda.BlockCoord impactCoord = selectImpactCell(
                    ray,
                    coord -> lightLeaseRegistry.hasFixtureLeaseAt(
                            new LightLeaseRegistry.BlockKey(worldKey, coord.x(), coord.y(), coord.z()))
            );
            if (impactCoord != null) {
                LightLeaseRegistry.BlockKey candidateImpact = new LightLeaseRegistry.BlockKey(
                        worldKey, impactCoord.x(), impactCoord.y(), impactCoord.z());
                if (lightLeaseRegistry.acquire(candidateImpact, owner, LEVEL_IMPACT)) {
                    newLeases.add(candidateImpact);
                    newImpactKey = candidateImpact;
                }
            }
        }

        Set<LightLeaseRegistry.BlockKey> previousLeases = activeLeases.put(uuid, newLeases);
        if (previousLeases != null) {
            for (LightLeaseRegistry.BlockKey oldKey : previousLeases) {
                if (!newLeases.contains(oldKey)) {
                    lightLeaseRegistry.release(oldKey, owner);
                }
            }
        }

        if (newImpactKey != null) {
            currentImpactKeys.put(uuid, newImpactKey);
        } else {
            currentImpactKeys.remove(uuid);
        }
    }

    void syncMaskForPlayer(UUID uuid, Player player) {
        LightLeaseRegistry.BlockKey impactKey = currentImpactKeys.get(uuid);
        if (impactKey == null) {
            restoreMaskedIfNeeded(uuid, player, null);
            return;
        }
        int ownerCount = lightLeaseRegistry.countFlashlightOwnersAt(impactKey);
        int winningLevel = lightLeaseRegistry.activeLevelAt(impactKey).orElse(0);
        if (shouldMaskSelfImpact(ownerCount, winningLevel)) {
            LightLeaseRegistry.BlockKey prevMasked = lastMaskedImpact.get(uuid);
            boolean newlyMasked = !impactKey.equals(prevMasked);
            restoreMaskedIfNeeded(uuid, player, impactKey);
            sendMaskedLight(player, impactKey);
            lastMaskedImpact.put(uuid, impactKey);
            if (newlyMasked) {
                scheduleMaskResend(uuid, impactKey);
            }
        } else {
            restoreMaskedIfNeeded(uuid, player, null);
        }
    }

    private void scheduleMaskResend(UUID uuid, LightLeaseRegistry.BlockKey impactKey) {
        // Defer a resend to the next tick so it lands AFTER end-of-tick ChunkHolder#broadcastChanges
        // flushes the dirty server-side LIGHT[level=13] block delta to the owning player.
        nextTickScheduler.accept(() -> {
            Player p = playerLookup.apply(uuid);
            if (p == null || !p.isOnline()) {
                return;
            }
            if (!impactKey.equals(currentImpactKeys.get(uuid))) {
                return;
            }
            int ownerCount = lightLeaseRegistry.countFlashlightOwnersAt(impactKey);
            int winningLevel = lightLeaseRegistry.activeLevelAt(impactKey).orElse(0);
            if (shouldMaskSelfImpact(ownerCount, winningLevel)) {
                sendMaskedLight(p, impactKey);
            }
        });
    }

    private void releasePlayerLights(UUID uuid, Player player) {
        currentImpactKeys.remove(uuid);
        activeLeases.remove(uuid);
        lightLeaseRegistry.releaseAll(ownerKey(uuid));
        restoreMaskedIfNeeded(uuid, player, null);
    }

    private void restoreMaskedIfNeeded(UUID uuid, Player player, LightLeaseRegistry.BlockKey keepKey) {
        LightLeaseRegistry.BlockKey prev = lastMaskedImpact.get(uuid);
        if (prev == null || prev.equals(keepKey)) {
            return;
        }
        lastMaskedImpact.remove(uuid);
        if (player != null && player.isOnline()) {
            restoreClientBlock(player, prev);
        }
    }

    static boolean isWaterloggedLight(BlockData data) {
        return data instanceof Light light && light.isWaterlogged();
    }

    private static BlockData createDefaultMaskedLightData(boolean waterlogged) {
        BlockData created = Material.LIGHT.createBlockData();
        if (created instanceof Light light) {
            light.setLevel(LEVEL_NEAR);
            light.setWaterlogged(waterlogged);
        }
        return created;
    }

    private BlockData getMaskedLightData(boolean waterlogged) {
        BlockData cached = waterlogged ? maskedLightWaterlogged : maskedLightDry;
        if (cached != null) {
            return cached;
        }
        BlockData created = maskedLightFactory.apply(waterlogged);
        if (waterlogged) {
            maskedLightWaterlogged = created;
        } else {
            maskedLightDry = created;
        }
        return created;
    }

    void markLitForTest(UUID uuid) {
        litPlayers.add(Objects.requireNonNull(uuid, "uuid"));
    }

    void recordImpactKeyForTest(UUID uuid, LightLeaseRegistry.BlockKey key) {
        if (key == null) {
            currentImpactKeys.remove(uuid);
        } else {
            currentImpactKeys.put(uuid, key);
        }
    }

    private void sendMaskedLight(Player player, LightLeaseRegistry.BlockKey key) {
        World world = resolveMatchingLoadedWorld(player, key);
        if (world == null) {
            return;
        }
        BlockData live = world.getBlockAt(key.x(), key.y(), key.z()).getBlockData();
        BlockData data = getMaskedLightData(isWaterloggedLight(live));
        player.sendBlockChange(new Location(world, key.x(), key.y(), key.z()), data);
    }

    private static void restoreClientBlock(Player player, LightLeaseRegistry.BlockKey key) {
        World world = resolveMatchingLoadedWorld(player, key);
        if (world == null) {
            return;
        }
        BlockData actual = world.getBlockAt(key.x(), key.y(), key.z()).getBlockData();
        player.sendBlockChange(new Location(world, key.x(), key.y(), key.z()), actual);
    }

    private static World resolveMatchingLoadedWorld(Player player, LightLeaseRegistry.BlockKey key) {
        World world = player.getWorld();
        if (world == null) {
            return null;
        }
        String worldKey = world.getKey() != null ? world.getKey().asString() : world.getName();
        if (!worldKey.equals(key.worldKey())) {
            return null;
        }
        if (!world.isChunkLoaded(key.x() >> 4, key.z() >> 4)) {
            return null;
        }
        return world;
    }

    private static boolean isHoldingFlashlightOn(Player player) {
        PlayerInventory inv = player.getInventory();
        return FlashlightItemFactory.isFlashlightOn(inv.getItemInMainHand())
                || FlashlightItemFactory.isFlashlightOn(inv.getItemInOffHand());
    }

    private static ItemStack toFlashlightOffPreservingAmount(ItemStack item) {
        ItemStack off = FlashlightItemFactory.createFlashlightOff();
        if (item != null && item.getAmount() > 1) {
            off.setAmount(item.getAmount());
        }
        return off;
    }

    private void swapInventoryFlashlightsOff(Player player) {
        PlayerInventory inv = player.getInventory();
        int size = inv.getSize();
        for (int i = 0; i < size; i++) {
            ItemStack item = inv.getItem(i);
            if (isFlashlightOnCheck.test(item)) {
                inv.setItem(i, flashlightOffConverter.apply(item));
            }
        }
        if (size <= 40) {
            ItemStack offHand = inv.getItemInOffHand();
            if (isFlashlightOnCheck.test(offHand)) {
                inv.setItemInOffHand(flashlightOffConverter.apply(offHand));
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (isFlashlightOnCheck.test(cursor)) {
            player.setItemOnCursor(flashlightOffConverter.apply(cursor));
        }
    }

    private static ItemStack getItemInSlot(PlayerInventory inv, EquipmentSlot slot) {
        return slot == EquipmentSlot.OFF_HAND ? inv.getItemInOffHand() : inv.getItemInMainHand();
    }

    private static void setItemInSlot(PlayerInventory inv, EquipmentSlot slot, ItemStack item) {
        if (slot == EquipmentSlot.OFF_HAND) {
            inv.setItemInOffHand(item);
        } else {
            inv.setItemInMainHand(item);
        }
    }
}
