package com.theback.carrier;

import com.theback.carrier.CarrierDefinition.CarrierState;
import com.theback.carrier.CarrierDefinition.NoteBlockKey;
import com.theback.carrier.ChunkPropsStore.PropEntry;
import com.theback.config.TheBackConfig;
import com.theback.config.TheBackConfig.ReloadResult;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.NotePlayEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class CarrierRegistryTest {
    private static final UUID OVERWORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID LEVEL0_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private static final Set<String> FORBIDDEN_INSTRUMENTS = Set.of(
            "harp", "basedrum", "snare", "hat", "bass", "flute", "bell", "guitar",
            "chime", "xylophone", "iron_xylophone", "cow_bell", "didgeridoo", "bit",
            "banjo", "pling"
    );

    private static CarrierRegistry registry;

    @BeforeAll
    static void loadRegistry() {
        registry = CarrierRegistry.loadBundled();
    }

    @Test
    void loadsAll74Blocks333States101ItemsAnd28Pairs() {
        assertEquals(74, registry.blockCount());
        assertEquals(333, registry.runtimeStateCount());
        assertEquals(101, registry.items().size());
        assertEquals(28, registry.allocatedNoteBlockPairs().size());
    }

    @Test
    void resolvesWallBlockToTwoDistinctNoteBlockCarriers() {
        int idFalse = registry.resolveStateId("spb-revamped:wall_block", Map.of("bottom_wall", "false"));
        int idTrue = registry.resolveStateId("spb-revamped:wall_block", Map.of("bottom_wall", "true"));
        assertNotEquals(idFalse, idTrue);

        CarrierState sFalse = registry.byStateId(idFalse);
        CarrierState sTrue = registry.byStateId(idTrue);
        assertEquals("minecraft:note_block", sFalse.carrierBlock());
        assertEquals("minecraft:note_block", sTrue.carrierBlock());
        assertNotEquals(sFalse.carrierProps(), sTrue.carrierProps());
    }

    @Test
    void resolvesFluorescentLightsAliasesAndWaterlogged() {
        int lit = registry.resolveStateId("spb-revamped:fluorescent_light",
                Map.of("on", "true", "copy", "false", "blackout", "false"));
        int litCopy = registry.resolveStateId("spb-revamped:fluorescent_light",
                Map.of("on", "true", "copy", "true", "blackout", "false"));
        int unlitBlackout = registry.resolveStateId("spb-revamped:fluorescent_light",
                Map.of("on", "true", "copy", "false", "blackout", "true"));
        int unlitOff = registry.resolveStateId("spb-revamped:fluorescent_light",
                Map.of("on", "false", "copy", "true", "blackout", "false"));

        assertEquals(lit, litCopy);
        assertEquals(unlitBlackout, unlitOff);
        assertNotEquals(lit, unlitBlackout);
        assertEquals(100, registry.byStateId(lit).mcEntity());
        assertEquals(101, registry.byStateId(unlitBlackout).mcEntity());

        // tiny_fluorescent_light
        int tinyLit = registry.resolveStateId("spb-revamped:tiny_fluorescent_light",
                Map.of("on", "true", "copy", "false", "blackout", "false"));
        int tinyUnlit = registry.resolveStateId("spb-revamped:tiny_fluorescent_light",
                Map.of("on", "true", "copy", "false", "blackout", "true"));
        assertNotEquals(tinyLit, tinyUnlit);
        assertEquals(12, registry.byStateId(tinyLit).lightLeaseLevel());

        // thin_fluorescent_light normal + unreachable facing=up|down alias
        int thinEastLit = registry.resolveStateId("spb-revamped:thin_fluorescent_light",
                Map.of("face", "ceiling", "facing", "east", "on", "true", "copy", "false", "blackout", "false"));
        assertEquals(14, registry.byStateId(thinEastLit).lightLeaseLevel());
        int thinUpAlias = registry.resolveStateId("spb-revamped:thin_fluorescent_light",
                Map.of("face", "ceiling", "facing", "up", "on", "true", "copy", "false", "blackout", "false"));
        assertEquals(14, registry.byStateId(thinUpAlias).lightLeaseLevel());

        // per-state pipe alias facing=up -> facing=down
        assertEquals(
                registry.resolveStateId("spb-revamped:big_pipe", Map.of("facing", "down")),
                registry.resolveStateId("spb-revamped:big_pipe", Map.of("facing", "up"))
        );

        // omitted on/copy/blackout default to upstream on=true, copy=false, blackout=false
        assertEquals(lit, registry.resolveStateId("spb-revamped:fluorescent_light", Map.of()));
        assertEquals(tinyLit, registry.resolveStateId("spb-revamped:tiny_fluorescent_light", Map.of()));
        assertEquals(thinEastLit, registry.resolveStateId("spb-revamped:thin_fluorescent_light",
                Map.of("face", "ceiling", "facing", "east")));
        assertEquals(thinUpAlias, registry.resolveStateId("spb-revamped:thin_fluorescent_light",
                Map.of("face", "ceiling", "facing", "up")));

        // emergency_light defaults red_light=false when omitted (face/facing still required)
        int emergWhite = registry.resolveStateId("spb-revamped:emergency_light",
                Map.of("face", "wall", "facing", "north", "red_light", "false"));
        assertEquals(emergWhite, registry.resolveStateId("spb-revamped:emergency_light",
                Map.of("face", "wall", "facing", "north")));
        assertThrows(IllegalArgumentException.class,
                () -> registry.resolveStateId("spb-revamped:emergency_light", Map.of()));

        // waterlogged ignored for visual stateId resolution
        assertEquals(
                registry.resolveStateId("spb-revamped:concrete9slab", Map.of("type", "bottom")),
                registry.resolveStateId("spb-revamped:concrete9slab", Map.of("type", "bottom", "waterlogged", "true"))
        );
        assertEquals(
                registry.resolveStateId("spb-revamped:slope", Map.of("facing", "north", "half", "bottom")),
                registry.resolveStateId("spb-revamped:slope", Map.of("facing", "north", "half", "bottom", "waterlogged", "true"))
        );
    }

    @Test
    void swapsNewStairsFacingCardinalDirections() {
        CarrierState north = registry.byStateId(
                registry.resolveStateId("spb-revamped:new_stairs", Map.of("facing", "north")));
        CarrierState south = registry.byStateId(
                registry.resolveStateId("spb-revamped:new_stairs", Map.of("facing", "south")));
        CarrierState east = registry.byStateId(
                registry.resolveStateId("spb-revamped:new_stairs", Map.of("facing", "east")));
        CarrierState west = registry.byStateId(
                registry.resolveStateId("spb-revamped:new_stairs", Map.of("facing", "west")));

        assertEquals("minecraft:waxed_exposed_cut_copper_stairs", north.carrierBlock());
        assertEquals("south", north.carrierProps().get("facing"));
        assertEquals("north", south.carrierProps().get("facing"));
        assertEquals("west", east.carrierProps().get("facing"));
        assertEquals("east", west.carrierProps().get("facing"));
    }

    @Test
    void failsClosedOnUnknownBlockOrPropertyCombo() {
        assertThrows(IllegalArgumentException.class,
                () -> registry.resolveStateId("spb-revamped:does_not_exist", Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> registry.resolveStateId("spb-revamped:wall_block", Map.of("bottom_wall", "invalid")));
        assertThrows(IllegalArgumentException.class,
                () -> registry.resolveStateId("spb-revamped:fluorescent_light", Map.of("on", "maybe")));
        assertThrows(IllegalArgumentException.class,
                () -> registry.resolveStateId("spb-revamped:drawing_marker", Map.of("facing", "north", "type", "false")));
    }

    @Test
    void allocatesNoForbiddenNoteBlockStates() {
        for (int id = 1; id <= registry.runtimeStateCount(); id++) {
            CarrierState s = registry.byStateId(id);
            if ("minecraft:note_block".equals(s.carrierBlock())) {
                String inst = s.carrierProps().get("instrument");
                String note = s.carrierProps().get("note");
                String powered = s.carrierProps().get("powered");

                assertNotNull(inst);
                assertFalse(inst.contains("trumpet"), "Forbidden trumpet instrument on " + s.upstreamBlockId());
                assertFalse(FORBIDDEN_INSTRUMENTS.contains(inst), "Forbidden melodic instrument " + inst);
                assertEquals("true", powered, "Note block carrier must be powered=true");
                assertNotEquals("0", note, "Note block carrier must not use note=0");
            }
        }
        for (NoteBlockKey key : registry.allocatedNoteBlockPairs()) {
            assertFalse(key.instrument().contains("trumpet"));
            assertFalse(FORBIDDEN_INSTRUMENTS.contains(key.instrument()));
            assertTrue(key.note() >= 1 && key.note() <= 24);
        }
    }

    @Test
    void narrowPoleCollisionPassesBesideAndPushesOnOverlap() {
        double poleX = 10.0;
        double poleCenterX = poleX + 0.5;
        double poleCenterZ = 20.5;
        double halfWidth = 0.1875; // power_pole: 6x16x6 px
        double playerHalf = NarrowPoleCollisionListener.DEFAULT_PLAYER_HALF_WIDTH; // 0.3

        // Player at x - 0.05 => distance 0.55 > 0.4875 -> no pushback
        assertNull(NarrowPoleCollisionListener.resolveHorizontalPushback(
                poleX - 0.05, poleCenterZ, playerHalf, poleCenterX, poleCenterZ, halfWidth));

        // Overlapping on X (smaller penetration) pushes along X
        double[] pushedX = NarrowPoleCollisionListener.resolveHorizontalPushback(
                poleX + 0.2, poleCenterZ - 0.05, playerHalf, poleCenterX, poleCenterZ, halfWidth);
        assertNotNull(pushedX);
        assertEquals(poleCenterX - (playerHalf + halfWidth), pushedX[0], 1e-9);
        assertEquals(poleCenterZ - 0.05, pushedX[1], 1e-9);

        // Overlapping on Z (smaller penetration) pushes along Z
        double[] pushedZ = NarrowPoleCollisionListener.resolveHorizontalPushback(
                poleCenterX + 0.05, poleCenterZ + 0.3, playerHalf, poleCenterX, poleCenterZ, halfWidth);
        assertNotNull(pushedZ);
        assertEquals(poleCenterX + 0.05, pushedZ[0], 1e-9);
        assertEquals(poleCenterZ + (playerHalf + halfWidth), pushedZ[1], 1e-9);
    }

    @Test
    void noteBlockProtectionListenerScopesStrictlyToBackroomsAndPreservesWoodenCrate() {
        List<Runnable> scheduled = new ArrayList<>();
        NoteBlockProtectionListener listener = new NoteBlockProtectionListener(
                registry,
                w -> LEVEL0_ID.equals(w.getUID()),
                scheduled::add
        );

        CarrierState wallState = registry.byStateId(
                registry.resolveStateId("spb-revamped:wall_block", Map.of("bottom_wall", "false")));
        String wallInst = wallState.carrierProps().get("instrument");
        int wallNote = Integer.parseInt(wallState.carrierProps().get("note"));

        // Overworld: NEVER cancelled even if BlockData matches an allocated state
        FakeWorld overworld = new FakeWorld(OVERWORLD_ID);
        FakeNoteBlockState owData = new FakeNoteBlockState(wallInst, wallNote, true);
        Block owBlock = overworld.blockAt(0, 64, 0, Material.NOTE_BLOCK, owData);
        Player owPlayer = fakePlayer(overworld, false, null, null);

        NotePlayEvent owNotePlay = new NotePlayEvent(owBlock, null, null);
        listener.onNotePlay(owNotePlay);
        assertFalse(owNotePlay.isCancelled());

        BlockPhysicsEvent owPhysics = new BlockPhysicsEvent(owBlock, owBlock.getBlockData());
        listener.onBlockPhysics(owPhysics);
        assertFalse(owPhysics.isCancelled());

        PlayerInteractEvent owInteract = new PlayerInteractEvent(
                owPlayer, Action.RIGHT_CLICK_BLOCK, null, owBlock, BlockFace.UP, EquipmentSlot.HAND);
        listener.onPlayerInteract(owInteract);
        assertFalse(owInteract.isCancelled());
        assertTrue(scheduled.isEmpty());

        // Backrooms: cancels NotePlay, Physics, and non-crate Interact (+ schedules block resend)
        FakeWorld level0 = new FakeWorld(LEVEL0_ID);
        FakeNoteBlockState l0WallData = new FakeNoteBlockState(wallInst, wallNote, true);
        Block l0WallBlock = level0.blockAt(1, 20, 1, Material.NOTE_BLOCK, l0WallData);
        AtomicInteger blockChangesSent = new AtomicInteger();
        Player l0Player = fakePlayer(level0, false, null, null, blockChangesSent);

        NotePlayEvent l0NotePlay = new NotePlayEvent(l0WallBlock, null, null);
        listener.onNotePlay(l0NotePlay);
        assertTrue(l0NotePlay.isCancelled());

        BlockPhysicsEvent l0Physics = new BlockPhysicsEvent(l0WallBlock, l0WallBlock.getBlockData());
        listener.onBlockPhysics(l0Physics);
        assertTrue(l0Physics.isCancelled());

        PlayerInteractEvent l0Interact = new PlayerInteractEvent(
                l0Player, Action.RIGHT_CLICK_BLOCK, null, l0WallBlock, BlockFace.UP, EquipmentSlot.HAND);
        listener.onPlayerInteract(l0Interact);
        assertTrue(l0Interact.isCancelled());
        assertEquals(1, scheduled.size());
        scheduled.remove(0).run();
        assertEquals(1, blockChangesSent.get());

        // Backrooms wooden_crate: right-click NOT cancelled (handled by Phase 4 CrateStore)
        CarrierState crateState = registry.byStateId(
                registry.resolveStateId("spb-revamped:wooden_crate", Map.of()));
        String crateInst = crateState.carrierProps().get("instrument");
        int crateNote = Integer.parseInt(crateState.carrierProps().get("note"));
        FakeNoteBlockState crateData = new FakeNoteBlockState(crateInst, crateNote, true);
        Block crateBlock = level0.blockAt(2, 20, 2, Material.NOTE_BLOCK, crateData);
        PlayerInteractEvent crateInteract = new PlayerInteractEvent(
                l0Player, Action.RIGHT_CLICK_BLOCK, null, crateBlock, BlockFace.UP, EquipmentSlot.HAND);
        listener.onPlayerInteract(crateInteract);
        assertFalse(crateInteract.isCancelled());
    }

    @Test
    void noteBlockCarrierGuardMatchesAllContractAssertions() {
        List<Runnable> nextTick = new ArrayList<>();
        NoteBlockCarrierGuard guard = new NoteBlockCarrierGuard(
                registry,
                w -> LEVEL0_ID.equals(w.getUID()),
                true,
                nextTick::add
        );

        // (a) Exact 28 manifest-allocated pairs only
        assertTrue(guard.isAllocatedCarrierPair("custom_head", 1));
        assertTrue(guard.isAllocatedCarrierPair("wither_skeleton", 1));
        assertFalse(guard.isAllocatedCarrierPair("creeper", 1));
        assertFalse(guard.isAllocatedCarrierPair("wither_skeleton", 24));
        assertFalse(guard.isAllocatedCarrierPair("custom_head", 0));
        assertFalse(guard.isAllocatedCarrierPair("harp", 1));

        // (b) Allocated pair in Overworld: cancelled, powered kept false, rising-edge sound played
        FakeWorld overworld = new FakeWorld(OVERWORLD_ID);
        FakeNoteBlockState ws1 = new FakeNoteBlockState("wither_skeleton", 1, false);
        Block ws1Block = overworld.blockAt(10, 64, 10, Material.NOTE_BLOCK, ws1);
        overworld.setIndirectlyPowered(10, 64, 10, true);

        BlockPhysicsEvent allocPhysics = new BlockPhysicsEvent(ws1Block, ws1Block.getBlockData());
        guard.onBlockPhysics(allocPhysics);
        assertTrue(allocPhysics.isCancelled());
        assertFalse(((NoteBlock) ws1Block.getBlockData()).isPowered());
        assertEquals(1, overworld.soundsPlayed.get());
        assertEquals(1, overworld.particlesPlayed.get());

        // (b2) Skull placement ordering (MINOR-8): BlockPhysicsEvent fires BEFORE BlockPlaceEvent
        // on an already-powered note block (powered=true) -> clears powered=false, latches wasPowered,
        // and emits ZERO spurious rising-edge sounds; subsequent unpower->repower plays normally.
        FakeNoteBlockState wsSkull = new FakeNoteBlockState("wither_skeleton", 1, true);
        Block wsSkullBlock = overworld.blockAt(10, 65, 10, Material.NOTE_BLOCK, wsSkull);
        overworld.setIndirectlyPowered(10, 65, 10, true);
        int soundsBeforeSkull = overworld.soundsPlayed.get();
        int particlesBeforeSkull = overworld.particlesPlayed.get();
        BlockPhysicsEvent skullPrePlacePhysics = new BlockPhysicsEvent(wsSkullBlock, wsSkullBlock.getBlockData());
        guard.onBlockPhysics(skullPrePlacePhysics);
        assertTrue(skullPrePlacePhysics.isCancelled());
        assertFalse(((NoteBlock) wsSkullBlock.getBlockData()).isPowered());
        assertTrue(guard.isLatchedPowered(wsSkullBlock));
        assertEquals(soundsBeforeSkull, overworld.soundsPlayed.get());
        assertEquals(particlesBeforeSkull, overworld.particlesPlayed.get());
        // Unpower then repower emits rising-edge sound
        overworld.setIndirectlyPowered(10, 65, 10, false);
        guard.onBlockPhysics(new BlockPhysicsEvent(wsSkullBlock, wsSkullBlock.getBlockData()));
        assertFalse(guard.isLatchedPowered(wsSkullBlock));
        overworld.setIndirectlyPowered(10, 65, 10, true);
        guard.onBlockPhysics(new BlockPhysicsEvent(wsSkullBlock, wsSkullBlock.getBlockData()));
        assertEquals(soundsBeforeSkull + 1, overworld.soundsPlayed.get());

        // Mutating a detached BlockData clone must not affect the stored fake world state
        NoteBlock detached = (NoteBlock) ws1Block.getBlockData();
        detached.setPowered(true);
        assertFalse(((NoteBlock) ws1Block.getBlockData()).isPowered());

        // Second physics update while still powered does NOT replay rising-edge sound
        int soundsBeforeRepeat = overworld.soundsPlayed.get();
        BlockPhysicsEvent repeatPhysics = new BlockPhysicsEvent(ws1Block, ws1Block.getBlockData());
        guard.onBlockPhysics(repeatPhysics);
        assertTrue(repeatPhysics.isCancelled());
        assertEquals(soundsBeforeRepeat, overworld.soundsPlayed.get());

        // Same allocated pair inside Backrooms world is NOT cancelled by guard
        FakeWorld level0 = new FakeWorld(LEVEL0_ID);
        FakeNoteBlockState l0Data = new FakeNoteBlockState("wither_skeleton", 1, true);
        Block l0Block = level0.blockAt(10, 20, 10, Material.NOTE_BLOCK, l0Data);
        BlockPhysicsEvent l0Physics = new BlockPhysicsEvent(l0Block, l0Block.getBlockData());
        guard.onBlockPhysics(l0Physics);
        assertFalse(l0Physics.isCancelled());

        // (c) Unallocated mob-head pair and melodic instrument in Overworld are NOT cancelled
        FakeNoteBlockState creeper1 = new FakeNoteBlockState("creeper", 1, false);
        Block creeperBlock = overworld.blockAt(11, 64, 10, Material.NOTE_BLOCK, creeper1);
        BlockPhysicsEvent creeperPhysics = new BlockPhysicsEvent(creeperBlock, creeperBlock.getBlockData());
        guard.onBlockPhysics(creeperPhysics);
        assertFalse(creeperPhysics.isCancelled());

        FakeNoteBlockState ws24 = new FakeNoteBlockState("wither_skeleton", 24, false);
        Block ws24Block = overworld.blockAt(12, 64, 10, Material.NOTE_BLOCK, ws24);
        BlockPhysicsEvent ws24Physics = new BlockPhysicsEvent(ws24Block, ws24Block.getBlockData());
        guard.onBlockPhysics(ws24Physics);
        assertFalse(ws24Physics.isCancelled());

        FakeNoteBlockState bass1 = new FakeNoteBlockState("bass", 1, false);
        Block bassBlock = overworld.blockAt(13, 64, 10, Material.NOTE_BLOCK, bass1);
        BlockPhysicsEvent bassPhysics = new BlockPhysicsEvent(bassBlock, bassBlock.getBlockData());
        guard.onBlockPhysics(bassPhysics);
        assertFalse(bassPhysics.isCancelled());

        // (d) Overworld right-click tune INTO allocated (custom_head, 1) from powered note=0
        FakeNoteBlockState ch0 = new FakeNoteBlockState("custom_head", 0, true);
        Block ch0Block = overworld.blockAt(20, 64, 20, Material.NOTE_BLOCK, ch0);
        overworld.setIndirectlyPowered(20, 64, 20, true);
        Player player = fakePlayer(overworld, false, null, null);

        PlayerInteractEvent tuneInto = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, ch0Block, BlockFace.UP, EquipmentSlot.HAND);
        guard.onPlayerInteract(tuneInto);
        assertFalse(tuneInto.isCancelled());
        assertFalse(((NoteBlock) ch0Block.getBlockData()).isPowered());
        assertTrue(guard.isLatchedPowered(ch0Block));

        // (e) Skull placed at y+1 above powered note_block[note=1] clears powered=false & seeds latch
        FakeNoteBlockState belowData = new FakeNoteBlockState("harp", 1, true);
        Block belowBlock = overworld.blockAt(30, 64, 30, Material.NOTE_BLOCK, belowData);
        overworld.setIndirectlyPowered(30, 64, 30, true);
        Block skullBlock = overworld.blockAt(30, 65, 30, Material.WITHER_SKELETON_SKULL, null);
        BlockPlaceEvent placeEvent = new BlockPlaceEvent(
                skullBlock, null, belowBlock, null, player, true, EquipmentSlot.HAND);
        guard.onBlockPlace(placeEvent);
        assertFalse(((NoteBlock) belowBlock.getBlockData()).isPowered());
        assertTrue(guard.isLatchedPowered(belowBlock));

        // (f) Tuning AWAY from allocated (wither_skeleton, 4) -> unallocated (wither_skeleton, 5) while powered
        nextTick.clear();
        FakeNoteBlockState ws4 = new FakeNoteBlockState("wither_skeleton", 4, false);
        Block ws4Block = overworld.blockAt(40, 64, 40, Material.NOTE_BLOCK, ws4);
        overworld.setIndirectlyPowered(40, 64, 40, true);
        guard.onBlockPhysics(new BlockPhysicsEvent(ws4Block, ws4Block.getBlockData()));
        assertTrue(guard.isLatchedPowered(ws4Block));

        PlayerInteractEvent tuneAway = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, ws4Block, BlockFace.UP, EquipmentSlot.HAND);
        guard.onPlayerInteract(tuneAway);
        // Must NOT set powered=true synchronously while note is still allocated!
        assertFalse(((NoteBlock) ws4Block.getBlockData()).isPowered());
        assertEquals(1, nextTick.size());
        // Simulate vanilla advancing note to 5 before next tick
        ws4Block.setBlockData(new FakeNoteBlockState(
                "wither_skeleton", 5, ((NoteBlock) ws4Block.getBlockData()).isPowered()).toProxy());
        nextTick.remove(0).run();
        assertTrue(((NoteBlock) ws4Block.getBlockData()).isPowered());
        assertFalse(guard.isLatchedPowered(ws4Block));

        // (g) Stale wasPowered latch eviction sequence:
        // power (ws,1) -> retune to note=0 -> unpower (physics at note=0 evicts latch) -> retune to 1 -> repower plays sound
        overworld.soundsPlayed.set(0);
        FakeNoteBlockState latchData = new FakeNoteBlockState("wither_skeleton", 1, false);
        Block latchBlock = overworld.blockAt(50, 64, 50, Material.NOTE_BLOCK, latchData);
        overworld.setIndirectlyPowered(50, 64, 50, true);
        guard.onBlockPhysics(new BlockPhysicsEvent(latchBlock, latchBlock.getBlockData()));
        assertEquals(1, overworld.soundsPlayed.get());

        latchBlock.setBlockData(new FakeNoteBlockState(
                "wither_skeleton", 0, ((NoteBlock) latchBlock.getBlockData()).isPowered()).toProxy());
        overworld.setIndirectlyPowered(50, 64, 50, false);
        guard.onBlockPhysics(new BlockPhysicsEvent(latchBlock, latchBlock.getBlockData()));
        assertFalse(guard.isLatchedPowered(latchBlock));

        latchBlock.setBlockData(new FakeNoteBlockState(
                "wither_skeleton", 1, ((NoteBlock) latchBlock.getBlockData()).isPowered()).toProxy());
        overworld.setIndirectlyPowered(50, 64, 50, true);
        guard.onBlockPhysics(new BlockPhysicsEvent(latchBlock, latchBlock.getBlockData()));
        assertEquals(2, overworld.soundsPlayed.get());

        // BlockBreakEvent & ChunkUnloadEvent also evict latches
        guard.onBlockBreak(new BlockBreakEvent(latchBlock, player));
        assertFalse(guard.isLatchedPowered(latchBlock));

        FakeNoteBlockState chunkData = new FakeNoteBlockState("wither_skeleton", 1, false);
        Block chunkBlock = overworld.blockAt(64, 64, 64, Material.NOTE_BLOCK, chunkData);
        overworld.setIndirectlyPowered(64, 64, 64, true);
        guard.onBlockPhysics(new BlockPhysicsEvent(chunkBlock, chunkBlock.getBlockData()));
        assertTrue(guard.isLatchedPowered(chunkBlock));
        Chunk fakeChunk = fakeChunk(overworld.proxy, 4, 4);
        guard.onChunkUnload(new ChunkUnloadEvent(fakeChunk, false));
        assertFalse(guard.isLatchedPowered(chunkBlock));

        // (h) Guard disabled escape hatch: event is NOT cancelled
        NoteBlockCarrierGuard disabledGuard = new NoteBlockCarrierGuard(
                registry,
                w -> LEVEL0_ID.equals(w.getUID()),
                false,
                nextTick::add
        );
        BlockPhysicsEvent unguarded = new BlockPhysicsEvent(ws1Block, ws1Block.getBlockData());
        disabledGuard.onBlockPhysics(unguarded);
        assertFalse(unguarded.isCancelled());

        // setEnabled(false) clears latched wasPowered entries
        assertTrue(guard.isLatchedPowered(ws4Block) || guard.isLatchedPowered(ch0Block));
        guard.setEnabled(false);
        assertFalse(guard.isLatchedPowered(ch0Block));
        assertFalse(guard.isLatchedPowered(belowBlock));

        // (i) Verify MONITOR + ignoreCancelled = true on onPlayerInteract and onBlockPlace
        try {
            var interactHandler = NoteBlockCarrierGuard.class
                    .getMethod("onPlayerInteract", PlayerInteractEvent.class)
                    .getAnnotation(org.bukkit.event.EventHandler.class);
            assertNotNull(interactHandler);
            assertEquals(org.bukkit.event.EventPriority.MONITOR, interactHandler.priority());
            assertTrue(interactHandler.ignoreCancelled());

            var placeHandler = NoteBlockCarrierGuard.class
                    .getMethod("onBlockPlace", BlockPlaceEvent.class)
                    .getAnnotation(org.bukkit.event.EventHandler.class);
            assertNotNull(placeHandler);
            assertEquals(org.bukkit.event.EventPriority.MONITOR, placeHandler.priority());
            assertTrue(placeHandler.ignoreCancelled());
        } catch (NoSuchMethodException e) {
            fail("Missing expected event handler method", e);
        }
    }

    @Test
    void configLoadsValidatesAndPreservesBootOnlyWorldKeysOnReload() throws Exception {
        YamlConfiguration baseYaml;
        try (InputStream in = getClass().getResourceAsStream("/config.yml")) {
            assertNotNull(in);
            baseYaml = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }

        TheBackConfig cfg = TheBackConfig.load(baseYaml);
        assertEquals(300, cfg.world().exitSpawnRadius());
        assertEquals("parallel-deterministic", cfg.world().rngMode());
        assertEquals(256, cfg.world().macroCacheMaxSize());
        assertEquals(10, cfg.world().macroCacheExpireMinutes());
        assertTrue(cfg.world().level324().fixRoadAlignment());
        assertFalse(cfg.world().level324().enableLevel1Entrance());
        assertFalse(cfg.gameplay().stuckInTheBackrooms());
        assertTrue(cfg.overworld().noteBlockCarrierGuard());
        assertEquals(2, cfg.entities().skinWalker().requireMinPlayers());
        assertEquals("NATIVE_WORLDDAY", cfg.shader().worldDayCrossVersion());

        // Invalid enum / range fails closed
        YamlConfiguration badRng = YamlConfiguration.loadConfiguration(
                new java.io.StringReader(baseYaml.saveToString()));
        badRng.set("world.rng-mode", "bogus");
        assertThrows(IllegalArgumentException.class, () -> TheBackConfig.load(badRng));

        YamlConfiguration badRadius = YamlConfiguration.loadConfiguration(
                new java.io.StringReader(baseYaml.saveToString()));
        badRadius.set("world.exit-spawn-radius", 0);
        assertThrows(IllegalArgumentException.class, () -> TheBackConfig.load(badRadius));

        YamlConfiguration badFlicker = YamlConfiguration.loadConfiguration(
                new java.io.StringReader(baseYaml.saveToString()));
        badFlicker.set("mechanics.flicker-active-radius-chunks", 0);
        assertThrows(IllegalArgumentException.class, () -> TheBackConfig.load(badFlicker));

        YamlConfiguration badSha1 = YamlConfiguration.loadConfiguration(
                new java.io.StringReader(baseYaml.saveToString()));
        badSha1.set("resource-pack.core-v1-21-9-plus-sha1", "not-a-sha1");
        assertThrows(IllegalArgumentException.class, () -> TheBackConfig.load(badSha1));

        YamlConfiguration goodSha1 = YamlConfiguration.loadConfiguration(
                new java.io.StringReader(baseYaml.saveToString()));
        goodSha1.set("resource-pack.core-v1-21-9-plus-sha1", "0123456789abcdef0123456789abcdef01234567");
        assertEquals("0123456789abcdef0123456789abcdef01234567",
                TheBackConfig.load(goodSha1).resourcePack().coreV1219PlusSha1());

        // Reload preserves boot-only world.* and applies hot-reloadable sections immediately
        YamlConfiguration modified = YamlConfiguration.loadConfiguration(
                new java.io.StringReader(baseYaml.saveToString()));
        modified.set("world.exit-spawn-radius", 999);
        modified.set("world.rng-mode", "source-replay");
        modified.set("gameplay.stuck-in-the-backrooms", true);
        modified.set("overworld.note-block-carrier-guard", false);
        modified.set("mechanics.death-auto-respawn-ticks", 40);

        ReloadResult result = cfg.reload(modified);
        assertEquals(300, result.config().world().exitSpawnRadius());
        assertEquals("parallel-deterministic", result.config().world().rngMode());
        assertTrue(result.config().gameplay().stuckInTheBackrooms());
        assertFalse(result.config().overworld().noteBlockCarrierGuard());
        assertEquals(40, result.config().mechanics().deathAutoRespawnTicks());
        assertEquals(2, result.restartRequiredWarnings().size());
        assertTrue(result.restartRequiredWarnings().stream().anyMatch(w -> w.contains("world.exit-spawn-radius")));
        assertTrue(result.restartRequiredWarnings().stream().anyMatch(w -> w.contains("world.rng-mode")));
    }

    @Test
    void shaderWorldDayCrossVersionLoadsReloadsAndFallsBackWithWarning() throws Exception {
        YamlConfiguration baseYaml;
        try (InputStream in = getClass().getResourceAsStream("/config.yml")) {
            assertNotNull(in);
            baseYaml = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }

        List<String> warnings = new java.util.ArrayList<>();
        java.util.logging.Logger testLogger = java.util.logging.Logger.getLogger("theback.test.shaderConfig");
        testLogger.setUseParentHandlers(false);
        java.util.logging.Handler capture = new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()) {
                    warnings.add(record.getMessage());
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        testLogger.addHandler(capture);
        try {
            // Default config loads NATIVE_WORLDDAY with no warnings
            TheBackConfig defaultCfg = TheBackConfig.load(baseYaml, testLogger);
            assertEquals("NATIVE_WORLDDAY", defaultCfg.shader().worldDayCrossVersion());
            assertTrue(warnings.isEmpty(), "Expected no warnings for default config, got: " + warnings);

            // Explicit FALLBACK_WORLDTIME_NON_SUNLIT loads and persists across reload (hot-reloadable)
            YamlConfiguration fallbackYaml = YamlConfiguration.loadConfiguration(
                    new java.io.StringReader(baseYaml.saveToString()));
            fallbackYaml.set("shader.world-day-cross-version", "  fallback_worldtime_non_sunlit  ");
            TheBackConfig fallbackCfg = TheBackConfig.load(fallbackYaml, testLogger);
            assertEquals("FALLBACK_WORLDTIME_NON_SUNLIT", fallbackCfg.shader().worldDayCrossVersion());
            assertTrue(warnings.isEmpty(), "Expected no warnings for valid normalized mode, got: " + warnings);

            ReloadResult reloadFallback = defaultCfg.reload(fallbackYaml, testLogger);
            assertEquals("FALLBACK_WORLDTIME_NON_SUNLIT", reloadFallback.config().shader().worldDayCrossVersion());
            assertTrue(reloadFallback.restartRequiredWarnings().isEmpty());
            assertTrue(warnings.isEmpty());

            // Persists across subsequent reload when unchanged
            ReloadResult reloadAgain = reloadFallback.config().reload(fallbackYaml, testLogger);
            assertEquals("FALLBACK_WORLDTIME_NON_SUNLIT", reloadAgain.config().shader().worldDayCrossVersion());
            assertTrue(reloadAgain.restartRequiredWarnings().isEmpty());

            // Invalid value warns and defaults safely to NATIVE_WORLDDAY on load and reload
            YamlConfiguration invalidYaml = YamlConfiguration.loadConfiguration(
                    new java.io.StringReader(baseYaml.saveToString()));
            invalidYaml.set("shader.world-day-cross-version", "BOGUS_MODE");
            TheBackConfig invalidLoaded = TheBackConfig.load(invalidYaml, testLogger);
            assertEquals("NATIVE_WORLDDAY", invalidLoaded.shader().worldDayCrossVersion());
            assertEquals(1, warnings.size());
            assertTrue(warnings.get(0).contains("BOGUS_MODE"));
            assertTrue(warnings.get(0).contains("NATIVE_WORLDDAY"));

            warnings.clear();
            invalidYaml.set("shader.world-day-cross-version", "   ");
            ReloadResult invalidReloaded = fallbackCfg.reload(invalidYaml, testLogger);
            assertEquals("NATIVE_WORLDDAY", invalidReloaded.config().shader().worldDayCrossVersion());
            assertTrue(invalidReloaded.restartRequiredWarnings().isEmpty());
            assertEquals(1, warnings.size());
            assertTrue(warnings.get(0).contains("shader.world-day-cross-version"));
        } finally {
            testLogger.removeHandler(capture);
        }
    }

    @Test
    void chunkPropsStoreRoundTripsBinaryAndRejectsCorruptBuffers() {
        List<PropEntry> entries = List.of(
                new PropEntry(0, -64, 15, 1),
                new PropEntry(7, 25, 8, 226),
                new PropEntry(15, 320, 0, 333)
        );
        byte[] encoded = ChunkPropsStore.encode(entries);
        assertEquals(4 + entries.size() * 8, encoded.length);
        assertEquals(entries, ChunkPropsStore.decode(encoded));
        assertEquals(List.of(), ChunkPropsStore.decode(new byte[0]));
        assertEquals(List.of(), ChunkPropsStore.decode(ChunkPropsStore.encode(List.of())));
        assertThrows(IllegalArgumentException.class, () -> ChunkPropsStore.decode(new byte[]{1, 2, 3}));
        assertThrows(IllegalArgumentException.class, () -> ChunkPropsStore.decode(new byte[]{0, 0, 0, 2, 0, 0, 0, 0}));

        // Negative count
        java.nio.ByteBuffer neg = java.nio.ByteBuffer.allocate(4);
        neg.putInt(-1);
        assertThrows(IllegalArgumentException.class, () -> ChunkPropsStore.decode(neg.array()));

        // Integer.MAX_VALUE count (must fail cleanly without int overflow)
        java.nio.ByteBuffer max = java.nio.ByteBuffer.allocate(4);
        max.putInt(Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> ChunkPropsStore.decode(max.array()));

        // Out-of-range relX / relZ / stateId on PropEntry and decode
        assertThrows(IllegalArgumentException.class, () -> new PropEntry(-1, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new PropEntry(16, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new PropEntry(0, 0, 16, 1));
        assertThrows(IllegalArgumentException.class, () -> new PropEntry(0, 0, 0, 0));

        java.nio.ByteBuffer badRelX = java.nio.ByteBuffer.allocate(12);
        badRelX.putInt(1).put((byte) 20).putShort((short) 10).put((byte) 0).putInt(1);
        assertThrows(IllegalArgumentException.class, () -> ChunkPropsStore.decode(badRelX.array()));
    }

    @Test
    void byBlockDataMatchesFullLivePaperBlockDataStrings() {
        // new_stairs includes half=bottom, shape=straight, waterlogged=false in live Paper output
        CarrierState newStairs = registry.byBlockData(fakeBlockData(
                Material.WAXED_EXPOSED_CUT_COPPER_STAIRS,
                "minecraft:waxed_exposed_cut_copper_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]"
        ));
        assertNotNull(newStairs);
        assertEquals("spb-revamped:new_stairs", newStairs.upstreamBlockId());
        assertEquals("north", newStairs.when().get("facing"));

        // slope distinguishes half=bottom and half=top while ignoring waterlogged/shape
        CarrierState slopeBottom = registry.byBlockData(fakeBlockData(
                Material.WAXED_WEATHERED_CUT_COPPER_STAIRS,
                "minecraft:waxed_weathered_cut_copper_stairs[facing=west,half=bottom,shape=outer_left,waterlogged=true]"
        ));
        assertNotNull(slopeBottom);
        assertEquals("spb-revamped:slope", slopeBottom.upstreamBlockId());
        assertEquals("east", slopeBottom.when().get("facing"));
        assertEquals("bottom", slopeBottom.when().get("half"));

        CarrierState slopeTop = registry.byBlockData(fakeBlockData(
                Material.WAXED_WEATHERED_CUT_COPPER_STAIRS,
                "minecraft:waxed_weathered_cut_copper_stairs[facing=west,half=top,shape=straight,waterlogged=false]"
        ));
        assertNotNull(slopeTop);
        assertEquals("spb-revamped:slope", slopeTop.upstreamBlockId());
        assertEquals("east", slopeTop.when().get("facing"));
        assertEquals("top", slopeTop.when().get("half"));

        // concrete9slab ignores waterlogged
        CarrierState slab = registry.byBlockData(fakeBlockData(
                Material.WAXED_OXIDIZED_CUT_COPPER_SLAB,
                "minecraft:waxed_oxidized_cut_copper_slab[type=top,waterlogged=true]"
        ));
        assertNotNull(slab);
        assertEquals("spb-revamped:concrete9slab", slab.upstreamBlockId());
        assertEquals("top", slab.when().get("type"));

        // pool_sky (tinted_glass)
        CarrierState sky = registry.byBlockData(fakeBlockData(
                Material.TINTED_GLASS,
                "minecraft:tinted_glass"
        ));
        assertNotNull(sky);
        assertEquals("spb-revamped:pool_sky", sky.upstreamBlockId());
        assertEquals(15, sky.mcEntity());
    }

    @Test
    void displayChunkIndexRotationPreservesFull180And270Pitch() {
        org.joml.Vector3f up180 = DisplayChunkIndex.buildBlockstateRotation(180, 0)
                .transform(new org.joml.Vector3f(0f, 1f, 0f));
        assertEquals(0f, up180.x, 1e-5f);
        assertEquals(-1f, up180.y, 1e-5f);
        assertEquals(0f, up180.z, 1e-5f);

        org.joml.Vector3f up270 = DisplayChunkIndex.buildBlockstateRotation(270, 0)
                .transform(new org.joml.Vector3f(0f, 1f, 0f));
        assertEquals(0f, up270.x, 1e-5f);
        assertEquals(0f, up270.y, 1e-5f);
        assertEquals(1f, up270.z, 1e-5f);

        org.joml.Vector3f up90 = DisplayChunkIndex.buildBlockstateRotation(90, 0)
                .transform(new org.joml.Vector3f(0f, 1f, 0f));
        assertEquals(0f, up90.x, 1e-5f);
        assertEquals(0f, up90.y, 1e-5f);
        assertEquals(-1f, up90.z, 1e-5f);
    }

    @Test
    void displayChunkIndexPropTransformationCancelsItemDisplayEntityRendererYFlipForAll16Rotations() {
        int[] angles = {0, 90, 180, 270};
        Quaternionf rendererFlip = new Quaternionf().rotateY((float) Math.PI);
        Vector3f[] basis = {
                new Vector3f(1f, 0f, 0f),
                new Vector3f(0f, 1f, 0f),
                new Vector3f(0f, 0f, 1f)
        };

        for (int xRot : angles) {
            for (int yRot : angles) {
                Transformation t = DisplayChunkIndex.buildPropTransformation(xRot, yRot);
                // Match AffineTransformation.method_22934 (T * left * S * right) followed by
                // ItemDisplayEntityRenderer's unconditional RotationAxis.POSITIVE_Y.rotation(PI).
                Matrix4f actual = new Matrix4f()
                        .translation(t.getTranslation())
                        .rotate(t.getLeftRotation())
                        .scale(t.getScale())
                        .rotate(t.getRightRotation())
                        .rotate(rendererFlip);
                Matrix4f expected = new Matrix4f()
                        .rotateY((float) Math.toRadians(-yRot))
                        .rotateX((float) Math.toRadians(-xRot));

                for (Vector3f v : basis) {
                    Vector3f gotV = actual.transformPosition(new Vector3f(v));
                    Vector3f expV = expected.transformPosition(new Vector3f(v));
                    assertEquals(expV.x, gotV.x, 1e-4f, "xRot=" + xRot + " yRot=" + yRot + " v=" + v);
                    assertEquals(expV.y, gotV.y, 1e-4f, "xRot=" + xRot + " yRot=" + yRot + " v=" + v);
                    assertEquals(expV.z, gotV.z, 1e-4f, "xRot=" + xRot + " yRot=" + yRot + " v=" + v);
                }
            }
        }
    }

    @Test
    void narrowPoleCollisionSkipsSpectatorsAndUsesLivePlayerHeight() {
        World level0 = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getUID" -> LEVEL0_ID;
                    case "getName" -> LEVEL0_ID.toString();
                    case "hashCode" -> LEVEL0_ID.hashCode();
                    case "equals" -> p == a[0];
                    default -> defaultValue(m.getReturnType());
                }
        );
        DisplayChunkIndex index = new DisplayChunkIndex(
                registry,
                w -> LEVEL0_ID.equals(w.getUID()),
                null
        );
        index.putPolesForChunk(
                LEVEL0_ID,
                new DisplayChunkIndex.ChunkPos(0, 0),
                List.of(new DisplayChunkIndex.PoleEntry(4, 21, 4, 0.125))
        );
        assertEquals(1, index.getPolesNear(level0, 4.5, 4.5).size());

        NarrowPoleCollisionListener listener = new NarrowPoleCollisionListener(
                index, w -> LEVEL0_ID.equals(w.getUID()));
        Location from = new Location(level0, 4.0, 19.6, 4.5);
        Location into = new Location(level0, 4.45, 19.6, 4.5);

        // 1. Spectator passes straight through the pole
        Player spectator = fakeMovePlayer(level0, GameMode.SPECTATOR, 1.8);
        PlayerMoveEvent specMove = new PlayerMoveEvent(spectator, from.clone(), into.clone());
        listener.onPlayerMove(specMove);
        assertEquals(4.45, specMove.getTo().getX(), 1e-6);

        // 2. Sneaking/crawling player (height 1.2 -> top=20.8 < poleMinY=21.0) clears overhead pole
        Player crawling = fakeMovePlayer(level0, GameMode.SURVIVAL, 1.2);
        PlayerMoveEvent crawlMove = new PlayerMoveEvent(crawling, from.clone(), into.clone());
        listener.onPlayerMove(crawlMove);
        assertEquals(4.45, crawlMove.getTo().getX(), 1e-6);

        // 3. Standing player (height 1.8 -> top=21.4 > poleMinY=21.0) is pushed back horizontally
        Player standing = fakeMovePlayer(level0, GameMode.SURVIVAL, 1.8);
        PlayerMoveEvent standMove = new PlayerMoveEvent(standing, from.clone(), into.clone());
        listener.onPlayerMove(standMove);
        assertTrue(standMove.getTo().getX() < 4.45, "Expected horizontal pushback for standing player");
        assertEquals(4.5 - (0.3 + 0.125), standMove.getTo().getX(), 1e-6);
    }

    @Test
    void displayChunkIndexCleanupAllClearsMapsAndRemovesOnlyNonPersistentManagedDisplays() {
        DisplayChunkIndex index = new DisplayChunkIndex(
                registry,
                w -> LEVEL0_ID.equals(w.getUID()),
                null
        );
        DisplayChunkIndex.ChunkPos pos = new DisplayChunkIndex.ChunkPos(0, 0);

        // 1. Headless cleanupAll() and cleanupAll(null) clear tracking maps without NPE
        FakeEntityState trackedHeadless = new FakeEntityState(UUID.randomUUID(), true, false, (byte) 1);
        World headlessWorld = fakeCleanupWorld(LEVEL0_ID, Map.of(), new Chunk[0]);
        index.putPolesForChunk(LEVEL0_ID, pos, List.of(new DisplayChunkIndex.PoleEntry(4, 21, 4, 0.125)));
        index.putDisplaysForChunk(LEVEL0_ID, pos, List.of(trackedHeadless.id));
        index.putBlockIdsForChunk(LEVEL0_ID, pos, Map.of((20L << 8) | (4L << 4) | 4L, "spb-revamped:wall_block"));

        assertEquals(1, index.getPolesNear(headlessWorld, 4.5, 4.5).size());
        assertEquals("spb-revamped:wall_block", index.getUpstreamBlockId(new Location(headlessWorld, 4, 20, 4)));

        assertDoesNotThrow(() -> index.cleanupAll());
        assertTrue(index.getPolesNear(headlessWorld, 4.5, 4.5).isEmpty());
        assertNull(index.getUpstreamBlockId(new Location(headlessWorld, 4, 20, 4)));

        index.putPolesForChunk(LEVEL0_ID, pos, List.of(new DisplayChunkIndex.PoleEntry(4, 21, 4, 0.125)));
        assertDoesNotThrow(() -> index.cleanupAll(null));
        assertTrue(index.getPolesNear(headlessWorld, 4.5, 4.5).isEmpty());

        // 2. World cleanup removes tracked valid non-persistent displays and orphaned non-persistent managed displays
        FakeEntityState trackedValid = new FakeEntityState(UUID.randomUUID(), true, false, (byte) 1);
        FakeEntityState trackedPersistent = new FakeEntityState(UUID.randomUUID(), true, true, (byte) 1);
        FakeEntityState trackedInvalid = new FakeEntityState(UUID.randomUUID(), false, false, (byte) 1);

        FakeEntityState orphanManaged = new FakeEntityState(UUID.randomUUID(), true, false, (byte) 1);
        FakeEntityState orphanPersistent = new FakeEntityState(UUID.randomUUID(), true, true, (byte) 1);
        FakeEntityState unmanagedDisplay = new FakeEntityState(UUID.randomUUID(), true, false, null);
        FakeEntityState nonDisplayWithFlag = new FakeEntityState(UUID.randomUUID(), true, false, (byte) 1);
        FakeEntityState overworldManaged = new FakeEntityState(UUID.randomUUID(), true, false, (byte) 1);

        ItemDisplay orphanManagedProxy = orphanManaged.toItemDisplayProxy();
        ItemDisplay orphanPersistentProxy = orphanPersistent.toItemDisplayProxy();
        ItemDisplay unmanagedDisplayProxy = unmanagedDisplay.toItemDisplayProxy();
        Entity nonDisplayProxy = nonDisplayWithFlag.toPlainEntityProxy();
        ItemDisplay overworldManagedProxy = overworldManaged.toItemDisplayProxy();

        Map<UUID, Entity> level0Entities = Map.of(
                trackedValid.id, trackedValid.toItemDisplayProxy(),
                trackedPersistent.id, trackedPersistent.toItemDisplayProxy(),
                trackedInvalid.id, trackedInvalid.toItemDisplayProxy()
        );
        final World[] level0Holder = new World[1];
        Chunk level0Chunk = fakeEntityChunk(
                () -> level0Holder[0], 0, 0,
                new Entity[]{orphanManagedProxy, orphanPersistentProxy, unmanagedDisplayProxy, nonDisplayProxy, null}
        );
        World level0 = fakeCleanupWorld(LEVEL0_ID, level0Entities, new Chunk[]{level0Chunk, null});
        level0Holder[0] = level0;

        final World[] overworldHolder = new World[1];
        Chunk overworldChunk = fakeEntityChunk(
                () -> overworldHolder[0], 0, 0,
                new Entity[]{overworldManagedProxy}
        );
        World overworld = fakeCleanupWorld(OVERWORLD_ID, Map.of(), new Chunk[]{overworldChunk});
        overworldHolder[0] = overworld;

        index.putPolesForChunk(LEVEL0_ID, pos, List.of(new DisplayChunkIndex.PoleEntry(1, 20, 1, 0.125)));
        index.putDisplaysForChunk(LEVEL0_ID, pos, List.of(trackedValid.id, trackedPersistent.id, trackedInvalid.id));
        index.putBlockIdsForChunk(LEVEL0_ID, pos, Map.of((20L << 8) | (1L << 4) | 1L, "spb-revamped:wall_block"));

        index.cleanupAll(List.of(level0, overworld));

        assertTrue(index.getPolesNear(level0, 1.5, 1.5).isEmpty());
        assertNull(index.getUpstreamBlockId(new Location(level0, 1, 20, 1)));

        assertEquals(1, trackedValid.removedCount.get(), "Tracked valid non-persistent display must be removed");
        assertEquals(0, trackedPersistent.removedCount.get(), "Tracked persistent display must not be removed");
        assertEquals(0, trackedInvalid.removedCount.get(), "Tracked invalid display must not be removed");

        assertEquals(1, orphanManaged.removedCount.get(), "Orphaned non-persistent managed ItemDisplay must be removed");
        assertEquals(0, orphanPersistent.removedCount.get(), "Persistent managed ItemDisplay must not be removed");
        assertEquals(0, unmanagedDisplay.removedCount.get(), "Unmanaged ItemDisplay must not be removed");
        assertEquals(0, nonDisplayWithFlag.removedCount.get(), "Non-ItemDisplay entity must not be removed");
        assertEquals(0, overworldManaged.removedCount.get(), "Non-Backrooms world entities must not be removed");
    }

    private static final class FakeEntityState {
        final UUID id;
        boolean valid;
        final boolean persistent;
        final Byte managedFlag;
        final AtomicInteger removedCount = new AtomicInteger();

        FakeEntityState(UUID id, boolean valid, boolean persistent, Byte managedFlag) {
            this.id = id;
            this.valid = valid;
            this.persistent = persistent;
            this.managedFlag = managedFlag;
        }

        private PersistentDataContainer pdc() {
            return (PersistentDataContainer) Proxy.newProxyInstance(
                    PersistentDataContainer.class.getClassLoader(),
                    new Class<?>[]{PersistentDataContainer.class},
                    (p, m, a) -> {
                        if ("get".equals(m.getName())
                                && DisplayChunkIndex.MANAGED_PROP_KEY.equals(a[0])
                                && PersistentDataType.BYTE.equals(a[1])) {
                            return managedFlag;
                        }
                        return defaultValue(m.getReturnType());
                    }
            );
        }

        ItemDisplay toItemDisplayProxy() {
            return (ItemDisplay) toProxy(ItemDisplay.class);
        }

        Entity toPlainEntityProxy() {
            return (Entity) toProxy(Entity.class);
        }

        private Object toProxy(Class<?> iface) {
            return Proxy.newProxyInstance(
                    iface.getClassLoader(),
                    new Class<?>[]{iface},
                    (p, m, a) -> switch (m.getName()) {
                        case "getUniqueId" -> id;
                        case "isValid" -> valid;
                        case "isPersistent" -> persistent;
                        case "remove" -> {
                            valid = false;
                            removedCount.incrementAndGet();
                            yield null;
                        }
                        case "getPersistentDataContainer" -> pdc();
                        case "hashCode" -> id.hashCode();
                        case "equals" -> p == a[0];
                        default -> defaultValue(m.getReturnType());
                    }
            );
        }
    }

    private static World fakeCleanupWorld(UUID uid, Map<UUID, Entity> entitiesById, Chunk[] loadedChunks) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getUID" -> uid;
                    case "getName" -> uid.toString();
                    case "getEntity" -> entitiesById.get(a[0]);
                    case "getLoadedChunks" -> loadedChunks;
                    case "hashCode" -> uid.hashCode();
                    case "equals" -> p == a[0];
                    default -> defaultValue(m.getReturnType());
                }
        );
    }

    private static Chunk fakeEntityChunk(
            java.util.function.Supplier<World> worldSupplier,
            int cx,
            int cz,
            Entity[] entities
    ) {
        return (Chunk) Proxy.newProxyInstance(
                Chunk.class.getClassLoader(),
                new Class<?>[]{Chunk.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getWorld" -> worldSupplier.get();
                    case "getX" -> cx;
                    case "getZ" -> cz;
                    case "getEntities" -> entities;
                    case "hashCode" -> java.util.Objects.hash(worldSupplier.get().getUID(), cx, cz);
                    case "equals" -> p == a[0];
                    default -> defaultValue(m.getReturnType());
                }
        );
    }

    private static Player fakeMovePlayer(World world, GameMode mode, double height) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getWorld" -> world;
                    case "getGameMode" -> mode;
                    case "getHeight" -> height;
                    case "hashCode" -> System.identityHashCode(p);
                    case "equals" -> p == a[0];
                    default -> defaultValue(m.getReturnType());
                }
        );
    }

    // --- Lightweight java.lang.reflect.Proxy stubs (zero Mockito dependency) ---

    private static final class FakeNoteBlockState {
        String instrument;
        int note;
        boolean powered;

        FakeNoteBlockState(String instrument, int note, boolean powered) {
            this.instrument = instrument;
            this.note = note;
            this.powered = powered;
        }

        NoteBlock toProxy() {
            return (NoteBlock) Proxy.newProxyInstance(
                    NoteBlock.class.getClassLoader(),
                    new Class<?>[]{NoteBlock.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getMaterial" -> Material.NOTE_BLOCK;
                        case "isPowered" -> powered;
                        case "setPowered" -> {
                            powered = (Boolean) args[0];
                            yield null;
                        }
                        case "getAsString" -> "minecraft:note_block[instrument="
                                + instrument
                                + ",note=" + note
                                + ",powered=" + powered + "]";
                        case "clone" -> new FakeNoteBlockState(instrument, note, powered).toProxy();
                        case "toString" -> "FakeNoteBlock[" + instrument + ":" + note + ":" + powered + "]";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> defaultValue(method.getReturnType());
                    }
            );
        }
    }

    private static final class FakeWorld {
        final UUID uid;
        final World proxy;
        final AtomicInteger soundsPlayed = new AtomicInteger();
        final AtomicInteger particlesPlayed = new AtomicInteger();
        final java.util.Map<String, Boolean> poweredMap = new java.util.HashMap<>();
        final java.util.Map<String, Block> blocks = new java.util.HashMap<>();

        FakeWorld(UUID uid) {
            this.uid = uid;
            this.proxy = (World) Proxy.newProxyInstance(
                    World.class.getClassLoader(),
                    new Class<?>[]{World.class},
                    (p, method, args) -> switch (method.getName()) {
                        case "getUID" -> uid;
                        case "getName" -> uid.toString();
                        case "playSound" -> {
                            soundsPlayed.incrementAndGet();
                            yield null;
                        }
                        case "spawnParticle" -> {
                            particlesPlayed.incrementAndGet();
                            yield null;
                        }
                        case "hashCode" -> uid.hashCode();
                        case "equals" -> p == args[0];
                        case "toString" -> "FakeWorld[" + uid + "]";
                        default -> defaultValue(method.getReturnType());
                    }
            );
        }

        void setIndirectlyPowered(int x, int y, int z, boolean powered) {
            poweredMap.put(x + "," + y + "," + z, powered);
        }

        Block blockAt(int x, int y, int z, Material initialType, FakeNoteBlockState nbState) {
            AtomicReference<Material> typeRef = new AtomicReference<>(initialType);
            AtomicReference<BlockData> dataRef = new AtomicReference<>(
                    nbState != null ? nbState.toProxy().clone() : null);
            Block block = (Block) Proxy.newProxyInstance(
                    Block.class.getClassLoader(),
                    new Class<?>[]{Block.class},
                    (p, method, args) -> switch (method.getName()) {
                        case "getWorld" -> proxy;
                        case "getX" -> x;
                        case "getY" -> y;
                        case "getZ" -> z;
                        case "getLocation" -> new Location(proxy, x, y, z);
                        case "getType" -> typeRef.get();
                        case "setType" -> {
                            typeRef.set((Material) args[0]);
                            yield null;
                        }
                        case "getBlockData" -> {
                            BlockData current = dataRef.get();
                            yield current != null ? current.clone() : null;
                        }
                        case "setBlockData" -> {
                            BlockData next = (BlockData) args[0];
                            dataRef.set(next != null ? next.clone() : null);
                            yield null;
                        }
                        case "isBlockIndirectlyPowered" -> poweredMap.getOrDefault(x + "," + y + "," + z, false);
                        case "getRelative" -> {
                            BlockFace face = (BlockFace) args[0];
                            int rx = x + face.getModX();
                            int ry = y + face.getModY();
                            int rz = z + face.getModZ();
                            yield blocks.get(rx + "," + ry + "," + rz);
                        }
                        case "hashCode" -> java.util.Objects.hash(uid, x, y, z);
                        case "equals" -> p == args[0];
                        case "toString" -> "FakeBlock[" + x + "," + y + "," + z + "]";
                        default -> defaultValue(method.getReturnType());
                    }
            );
            blocks.put(x + "," + y + "," + z, block);
            return block;
        }
    }

    private static Chunk fakeChunk(World world, int cx, int cz) {
        return (Chunk) Proxy.newProxyInstance(
                Chunk.class.getClassLoader(),
                new Class<?>[]{Chunk.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getWorld" -> world;
                    case "getX" -> cx;
                    case "getZ" -> cz;
                    case "hashCode" -> java.util.Objects.hash(world.getUID(), cx, cz);
                    case "equals" -> p == args[0];
                    default -> defaultValue(method.getReturnType());
                }
        );
    }

    private static Player fakePlayer(FakeWorld world, boolean sneaking, ItemStack mainHand, ItemStack offHand) {
        return fakePlayer(world, sneaking, mainHand, offHand, new AtomicInteger());
    }

    private static Player fakePlayer(
            FakeWorld world,
            boolean sneaking,
            ItemStack mainHand,
            ItemStack offHand,
            AtomicInteger blockChangesSent
    ) {
        PlayerInventory inv = (PlayerInventory) Proxy.newProxyInstance(
                PlayerInventory.class.getClassLoader(),
                new Class<?>[]{PlayerInventory.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getItemInMainHand" -> mainHand;
                    case "getItemInOffHand" -> offHand;
                    default -> defaultValue(method.getReturnType());
                }
        );
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (p, method, args) -> switch (method.getName()) {
                    case "getWorld" -> world.proxy;
                    case "isOnline" -> true;
                    case "isSneaking" -> sneaking;
                    case "getInventory" -> inv;
                    case "sendBlockChange" -> {
                        blockChangesSent.incrementAndGet();
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(p);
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
        if (!returnType.isPrimitive()) {
            return null;
        }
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
