package com.theback.mechanics;

import com.theback.carrier.CarrierRegistry;
import com.theback.mechanics.CrateLootTable.LootRoll;
import com.theback.mechanics.CrateStore.ChunkKey;
import com.theback.mechanics.CrateStore.CrateKey;
import com.theback.mechanics.CrateStore.LocalCratePos;
import com.theback.mechanics.FootstepManager.FootstepSound;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import org.bukkit.Location;
import org.bukkit.entity.CaveSpider;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Drowned;
import org.bukkit.entity.Husk;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.MushroomCow;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Spider;
import org.bukkit.entity.Stray;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WitherSkeleton;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.ZombieVillager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrateLootAndFootstepTest {
    private static CarrierRegistry carrierRegistry;
    private static FootstepManager footstepManager;
    private static CrateLootTable lootTable;

    @BeforeAll
    static void setUp() {
        carrierRegistry = CarrierRegistry.loadBundled();
        footstepManager = FootstepManager.loadBundled(carrierRegistry);
        lootTable = CrateLootTable.loadBundled();
    }

    @Test
    void crateLootTableMatchesVanillaLuckAndCountDistribution() {
        Random rng = new Random(42L);
        int backshroomRolls = 0;
        int cannedFoodRolls = 0;
        Set<Integer> seenBackshroomCounts = new HashSet<>();

        for (int i = 0; i < 10_000; i++) {
            List<LootRoll> rolls = lootTable.roll(rng, 0.0);
            assertTrue(rolls.size() >= 1 && rolls.size() <= 2,
                    "At luck=0.0, roll count must be in [1, 2], got " + rolls.size());
            for (LootRoll roll : rolls) {
                if (BackroomsItems.BACKSHROOM_ID.equals(roll.itemId())) {
                    assertTrue(roll.count() >= 1 && roll.count() <= 3,
                            "Backshroom count must be in [1, 3], got " + roll.count());
                    seenBackshroomCounts.add(roll.count());
                    backshroomRolls++;
                } else if (BackroomsItems.CANNED_FOOD_ID.equals(roll.itemId())) {
                    assertEquals(1, roll.count(), "Canned food count must always be 1");
                    cannedFoodRolls++;
                } else {
                    throw new AssertionError("Unexpected item ID: " + roll.itemId());
                }
            }
        }

        assertEquals(Set.of(1, 2, 3), seenBackshroomCounts, "All backshroom counts 1, 2, 3 must occur");
        double ratio = (double) backshroomRolls / cannedFoodRolls;
        assertTrue(ratio > 1.85 && ratio < 2.15,
                "Expected ~2:1 backshroom:canned_food ratio (weight 10:5), got " + ratio);

        Random luckRng = new Random(99L);
        Set<Integer> luckRollCounts = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            List<LootRoll> rolls = lootTable.roll(luckRng, 1.0);
            assertTrue(rolls.size() >= 2 && rolls.size() <= 3,
                    "At luck=1.0, roll count must be in [2, 3], got " + rolls.size());
            luckRollCounts.add(rolls.size());
        }
        assertEquals(Set.of(2, 3), luckRollCounts);

        Random negLuckRng = new Random(123L);
        Set<Integer> negLuckRollCounts = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            List<LootRoll> rolls = lootTable.roll(negLuckRng, -1.0);
            assertTrue(rolls.size() <= 1,
                    "At luck=-1.0, roll count must be in [0, 1], got " + rolls.size());
            negLuckRollCounts.add(rolls.size());
        }
        assertEquals(Set.of(0, 1), negLuckRollCounts);
    }

    @Test
    void backroomsFootstepsMatchCarrierSoundGroupsAndVolumes() {
        assertEquals(
                Optional.of(new FootstepSound("theback:carpet_walk", 0.15f, 1.0f)),
                footstepManager.selectFootstep("carpet_block", false)
        );
        assertEquals(
                Optional.of(new FootstepSound("theback:carpet_run", 1.0f, 1.0f)),
                footstepManager.selectFootstep("spb-revamped:carpet_block", true)
        );

        List<String> concreteBlocks = List.of(
                "concrete6",
                "pool_tiles",
                "road",
                "floor_tiling",
                "pavement",
                "slope",
                "new_stairs",
                "double_sided_shelf"
        );
        for (String blockId : concreteBlocks) {
            assertEquals(
                    Optional.of(new FootstepSound("theback:concrete_walk", 0.15f, 1.0f)),
                    footstepManager.selectFootstep(blockId, false),
                    "Unexpected walk sound for " + blockId
            );
            assertEquals(
                    Optional.of(new FootstepSound("theback:concrete_run", 1.0f, 1.0f)),
                    footstepManager.selectFootstep(blockId, true),
                    "Unexpected run sound for " + blockId
            );
        }

        for (String blockId : List.of("dirt", "red_dirt")) {
            assertEquals(
                    Optional.of(new FootstepSound("theback:grass_walk", 0.15f, 1.0f)),
                    footstepManager.selectFootstep(blockId, false)
            );
            assertEquals(
                    Optional.of(new FootstepSound("theback:grass_run", 1.0f, 1.0f)),
                    footstepManager.selectFootstep(blockId, true)
            );
        }

        for (String woodGroupBlock : List.of("wall_block", "ceiling_tile", "wooden_crate")) {
            assertEquals(
                    Optional.of(new FootstepSound(FootstepManager.REPLAY_WOOD_STEP, FootstepManager.WALK_VOLUME, FootstepManager.DEFAULT_PITCH)),
                    footstepManager.selectFootstep(woodGroupBlock, false),
                    "Expected wood step replay for " + woodGroupBlock + " walking"
            );
            assertEquals(
                    Optional.of(new FootstepSound(FootstepManager.REPLAY_WOOD_STEP, FootstepManager.WALK_VOLUME, FootstepManager.DEFAULT_PITCH)),
                    footstepManager.selectFootstep(woodGroupBlock, true),
                    "Expected wood step replay for " + woodGroupBlock + " sprinting"
            );
        }

        // M-1: All 14 previously silent NOTE_BLOCK/WAXED_COPPER stone/glass/shroomlight blocks replay upstream events
        List<String> stoneCarriers = List.of(
                "bricks", "concrete1", "concrete2", "concrete5", "concrete7",
                "concrete9", "concrete10", "concrete11", "concrete12", "void_block", "concrete9slab"
        );
        for (String stoneBlock : stoneCarriers) {
            assertEquals(
                    Optional.of(new FootstepSound(FootstepManager.REPLAY_STONE_STEP, FootstepManager.WALK_VOLUME, FootstepManager.DEFAULT_PITCH)),
                    footstepManager.selectFootstep(stoneBlock, false),
                    "Expected stone step replay for muted carrier " + stoneBlock + " walking"
            );
            assertEquals(
                    Optional.of(new FootstepSound(FootstepManager.REPLAY_STONE_STEP, FootstepManager.WALK_VOLUME, FootstepManager.DEFAULT_PITCH)),
                    footstepManager.selectFootstep(stoneBlock, true),
                    "Expected stone step replay for muted carrier " + stoneBlock + " sprinting"
            );
        }

        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.VANILLA_GLASS_STEP, FootstepManager.WALK_VOLUME, FootstepManager.DEFAULT_PITCH)),
                footstepManager.selectFootstep("fluorescent_light", false)
        );
        for (String shroomlightBlock : List.of("plastic", "none_reflective_plastic")) {
            assertEquals(
                    Optional.of(new FootstepSound(FootstepManager.VANILLA_SHROOMLIGHT_STEP, FootstepManager.WALK_VOLUME, FootstepManager.DEFAULT_PITCH)),
                    footstepManager.selectFootstep(shroomlightBlock, false),
                    "Expected shroomlight step replay for " + shroomlightBlock
            );
        }

        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.REPLAY_WOOD_STEP, FootstepManager.WALK_VOLUME, FootstepManager.DEFAULT_PITCH)),
                footstepManager.selectFootstep("one_sided_shelf", false)
        );

        for (String silentPipe : List.of("pipe", "pipe_middle", "pipe_corner", "big_pipe", "big_pipe_middle")) {
            assertTrue(footstepManager.selectFootstep(silentPipe, false).isEmpty(),
                    "Expected no step sound for silent block " + silentPipe);
            assertTrue(footstepManager.selectFootstep(silentPipe, true).isEmpty(),
                    "Expected no step sound for silent block " + silentPipe);
        }
    }

    @Test
    void barrierResolverMapsPropsWithoutDoublePlayingStoneOrLeakingSilentPipes() {
        Location shelfLoc = new Location(null, 4, 20, 8);
        Location woodShelfLoc = new Location(null, 5, 20, 8);
        Location poolWallLoc = new Location(null, 6, 20, 8);
        Location pipeLoc = new Location(null, 7, 20, 8);
        Location poleLoc = new Location(null, 8, 20, 8);
        Location windowLoc = new Location(null, 9, 20, 8);
        Location pillarLoc = new Location(null, 10, 20, 8);
        Location fenceLoc = new Location(null, 11, 20, 8);
        Map<Location, String> props = Map.of(
                shelfLoc, "spb-revamped:double_sided_shelf",
                woodShelfLoc, "spb-revamped:one_sided_shelf",
                poolWallLoc, "spb-revamped:pool_tile_wall",
                pipeLoc, "spb-revamped:pipe",
                poleLoc, "spb-revamped:power_pole",
                windowLoc, "spb-revamped:window",
                pillarLoc, "spb-revamped:pillar",
                fenceLoc, "spb-revamped:chain_fence"
        );
        FootstepManager withResolver = new FootstepManager(
                carrierRegistry,
                footstepManager.stepSoundMuteMap(),
                new Random(1L),
                props::get
        );

        // Non-stone props play their upstream sound and request stopping leaked BARRIER stone step.
        assertEquals(
                Optional.of(new FootstepSound("theback:concrete_walk", 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(true, shelfLoc, null, false)
        );
        assertEquals(
                Optional.of(new FootstepSound("theback:concrete_run", 1.0f, 1.0f)),
                withResolver.selectBackroomsFootstep(true, shelfLoc, null, true)
        );
        assertTrue(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:double_sided_shelf"));

        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.REPLAY_WOOD_STEP, 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(true, woodShelfLoc, null, false)
        );
        assertTrue(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:one_sided_shelf"));

        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.REPLAY_WOOD_STEP, 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(true, poleLoc, null, false)
        );
        assertTrue(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:power_pole"));

        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.VANILLA_GLASS_STEP, 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(true, windowLoc, null, false)
        );
        assertTrue(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:window"));

        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.VANILLA_SHROOMLIGHT_STEP, 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(true, pillarLoc, null, false)
        );
        assertTrue(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:pillar"));

        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.VANILLA_METAL_STEP, 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(true, fenceLoc, null, false)
        );
        assertTrue(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:chain_fence"));

        // BARRIER stone prop (pool_tile_wall) relies on client-side stone step: NO server replay and NO stop!
        assertTrue(withResolver.selectBackroomsFootstep(true, poolWallLoc, null, false).isEmpty());
        assertFalse(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:pool_tile_wall"));

        // Silent pipe prop plays nothing AND suppresses leaked BARRIER stone step.
        assertTrue(withResolver.selectBackroomsFootstep(true, pipeLoc, null, false).isEmpty());
        assertTrue(withResolver.shouldStopBarrierStoneStep(true, "spb-revamped:pipe"));

        // NOTE_BLOCK stone carrier MUST replay stone step and MUST NOT stop it!
        assertEquals(
                Optional.of(new FootstepSound(FootstepManager.REPLAY_STONE_STEP, 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(false, poolWallLoc, "spb-revamped:bricks", false)
        );
        assertFalse(withResolver.shouldStopBarrierStoneStep(false, "spb-revamped:bricks"));

        // Unresolved barrier returns empty and does not blindly stop stone step.
        assertTrue(withResolver.selectBackroomsFootstep(true, new Location(null, 99, 20, 99), null, false).isEmpty());
        assertFalse(withResolver.shouldStopBarrierStoneStep(true, null));

        assertEquals(
                Optional.of(new FootstepSound("theback:carpet_walk", 0.15f, 1.0f)),
                withResolver.selectBackroomsFootstep(false, shelfLoc, "spb-revamped:carpet_block", false)
        );
    }

    @Test
    void swimVolumeAppliesPlusPointOneBoostClamped() {
        assertEquals(0.10f, FootstepManager.computeSwimVolume(0.0f), 1e-6f);
        assertEquals(0.35f, FootstepManager.computeSwimVolume(0.25f), 1e-6f);
        assertEquals(1.0f, FootstepManager.computeSwimVolume(0.95f), 1e-6f);
        assertEquals(1.0f, FootstepManager.computeSwimVolume(1.5f), 1e-6f);
    }

    @Test
    void nonBackroomsReplayMatchesStepSoundMuteMapExactly() {
        Map<String, String> map = footstepManager.stepSoundMuteMap();
        assertEquals(1_166, map.size(), "Expected 1,166 block keys in step-sound-mute-map.json");
        assertEquals(110, new HashSet<>(map.values()).size(), "Expected 110 distinct step events");
        assertEquals(210, footstepManager.replayedWoodBlocks().size(), "Expected 210 block.wood.step keys");
        assertEquals(80, footstepManager.replayedCopperBlocks().size(), "Expected 80 block.copper.step keys");

        for (Map.Entry<String, String> entry : map.entrySet()) {
            String blockKey = entry.getKey();
            String stepEvent = entry.getValue();
            Optional<FootstepSound> normalReplay = footstepManager.selectNonBackroomsReplay(blockKey, false);
            Optional<FootstepSound> horseReplay = footstepManager.selectNonBackroomsReplay(blockKey, true);

            if (FootstepManager.MUTED_WOOD_STEP.equals(stepEvent)) {
                assertEquals(
                        Optional.of(new FootstepSound("theback:vanilla_wood_step", 0.15f, 1.0f)),
                        normalReplay,
                        "Wood block must replay: " + blockKey
                );
                assertTrue(horseReplay.isEmpty(),
                        "Horses on wood play unmuted entity.horse.step_wood and must NOT replay: " + blockKey);
            } else if (FootstepManager.MUTED_COPPER_STEP.equals(stepEvent)) {
                assertEquals(
                        Optional.of(new FootstepSound("theback:vanilla_copper_step", 0.15f, 1.0f)),
                        normalReplay,
                        "Copper block must replay: " + blockKey
                );
                assertTrue(horseReplay.isEmpty(),
                        "Horses on copper play unmuted entity.horse.step and must NOT replay: " + blockKey);
            } else {
                assertTrue(normalReplay.isEmpty(),
                        "Non-muted block must NEVER replay: " + blockKey + " -> " + stepEvent);
                assertTrue(horseReplay.isEmpty(),
                        "Non-muted block must NEVER replay for horses: " + blockKey + " -> " + stepEvent);
            }
        }

        // Explicitly verify tricky non-muted wood/copper-family blocks never replay.
        List<String> mustNotReplay = List.of(
                "minecraft:crimson_planks",
                "minecraft:warped_planks",
                "minecraft:bamboo_planks",
                "minecraft:cherry_planks",
                "minecraft:bamboo",
                "minecraft:azalea",
                "minecraft:azalea_leaves",
                "minecraft:flowering_azalea",
                "minecraft:cherry_leaves",
                "minecraft:cherry_sapling",
                "minecraft:mangrove_roots",
                "minecraft:muddy_mangrove_roots",
                "minecraft:nether_sprouts",
                "minecraft:hanging_roots",
                "minecraft:roots",
                "minecraft:moss_block",
                "minecraft:moss_carpet",
                "minecraft:chiseled_bookshelf",
                "minecraft:oak_hanging_sign",
                "minecraft:copper_bulb",
                "minecraft:copper_grate",
                "minecraft:copper_golem_statue",
                "minecraft:oak_shelf"
        );
        for (String blockKey : mustNotReplay) {
            assertFalse(footstepManager.selectNonBackroomsReplay(blockKey, false).isPresent(),
                    "Must NOT replay unmuted step event for " + blockKey);
        }

        assertEquals(
                Optional.of(new FootstepSound("theback:vanilla_wood_step", 0.15f, 1.0f)),
                footstepManager.selectNonBackroomsReplay("minecraft:oak_planks", false)
        );
        assertEquals(
                Optional.of(new FootstepSound("theback:vanilla_copper_step", 0.15f, 1.0f)),
                footstepManager.selectNonBackroomsReplay("minecraft:copper_block", false)
        );
    }

    @Test
    void foodEffectSpecsMatchUpstream() {
        BackroomsItems.FoodEffectSpec backshroom = BackroomsItems.specFor(BackroomsItems.BACKSHROOM_ID);
        assertEquals(3, backshroom.nutrition());
        assertEquals(2.4f, backshroom.saturation(), 1e-6f);
        assertEquals(0.10f, backshroom.effectChance(), 1e-6f);
        assertEquals("nausea", backshroom.effectName());
        assertEquals(200, backshroom.durationTicks());
        assertEquals(2, backshroom.amplifier());

        BackroomsItems.FoodEffectSpec cannedFood = BackroomsItems.specFor(BackroomsItems.CANNED_FOOD_ID);
        assertEquals(5, cannedFood.nutrition());
        assertEquals(8.0f, cannedFood.saturation(), 1e-6f);
        assertEquals(0.05f, cannedFood.effectChance(), 1e-6f);
        assertEquals("poison", cannedFood.effectName());
        assertEquals(200, cannedFood.durationTicks());
        assertEquals(2, cannedFood.amplifier());

        assertTrue(BackroomsItems.shouldTriggerEffect(0.0f, BackroomsItems.BACKSHROOM_EFFECT_CHANCE));
        assertTrue(BackroomsItems.shouldTriggerEffect(Math.nextDown(0.10f), BackroomsItems.BACKSHROOM_EFFECT_CHANCE));
        assertFalse(BackroomsItems.shouldTriggerEffect(0.10f, BackroomsItems.BACKSHROOM_EFFECT_CHANCE));

        assertTrue(BackroomsItems.shouldTriggerEffect(0.0f, BackroomsItems.CANNED_FOOD_EFFECT_CHANCE));
        assertTrue(BackroomsItems.shouldTriggerEffect(Math.nextDown(0.05f), BackroomsItems.CANNED_FOOD_EFFECT_CHANCE));
        assertFalse(BackroomsItems.shouldTriggerEffect(0.05f, BackroomsItems.CANNED_FOOD_EFFECT_CHANCE));
    }

    @Test
    void crateChunkBinaryEncodingRoundtripsAndRejectsCorruption() {
        Map<LocalCratePos, Map<Integer, byte[]>> original = new LinkedHashMap<>();
        Map<Integer, byte[]> crate1Slots = new LinkedHashMap<>();
        crate1Slots.put(0, new byte[]{1, 2, 3, 4});
        crate1Slots.put(26, new byte[]{9, 8, 7});
        original.put(new LocalCratePos(3, 20, 15), crate1Slots);
        original.put(new LocalCratePos(0, -16, 0), Map.of());

        byte[] encoded = CrateStore.encodeChunkData(original);
        Map<LocalCratePos, Map<Integer, byte[]>> decoded = CrateStore.decodeChunkData(encoded);

        assertEquals(original.keySet(), decoded.keySet());
        assertArrayEquals(new byte[]{1, 2, 3, 4}, decoded.get(new LocalCratePos(3, 20, 15)).get(0));
        assertArrayEquals(new byte[]{9, 8, 7}, decoded.get(new LocalCratePos(3, 20, 15)).get(26));
        assertTrue(decoded.get(new LocalCratePos(0, -16, 0)).isEmpty());

        assertTrue(CrateStore.decodeChunkData(new byte[0]).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> CrateStore.decodeChunkData(new byte[]{1, 2, 3}));
        byte[] badVersion = encoded.clone();
        badVersion[3] = 99;
        assertThrows(IllegalArgumentException.class, () -> CrateStore.decodeChunkData(badVersion));

        // slotCount > 27
        byte[] tooManySlots = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
                .putInt(1) // version
                .putInt(1) // crateCount
                .put((byte) 0).putShort((short) 20).put((byte) 0)
                .put((byte) 28) // slotCount > CRATE_SIZE
                .array();
        assertThrows(IllegalArgumentException.class, () -> CrateStore.decodeChunkData(tooManySlots));

        // truncated slot payload
        byte[] truncatedPayload = ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN)
                .putInt(1)
                .putInt(1)
                .put((byte) 0).putShort((short) 20).put((byte) 0)
                .put((byte) 1) // slotCount
                .put((byte) 0) // slot
                .putInt(10) // claims 10 bytes, only 2 follow
                .put(new byte[]{1, 2})
                .array();
        assertThrows(IllegalArgumentException.class, () -> CrateStore.decodeChunkData(truncatedPayload));

        // trailing bytes
        byte[] trailing = new byte[encoded.length + 1];
        System.arraycopy(encoded, 0, trailing, 0, encoded.length);
        trailing[trailing.length - 1] = 0x7F;
        assertThrows(IllegalArgumentException.class, () -> CrateStore.decodeChunkData(trailing));

        // Regression (PR #8 Inline #8): crafted 13-byte buffer claiming 1073741824 crates must reject without OOM
        byte[] bombCrateCount = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
                .putInt(1) // version
                .putInt(1_073_741_824) // crateCount
                .put(new byte[5])
                .array();
        assertThrows(IllegalArgumentException.class, () -> CrateStore.decodeChunkData(bombCrateCount));

        // slotCount * 5 > remaining
        byte[] bombSlotCount = ByteBuffer.allocate(18).order(ByteOrder.BIG_ENDIAN)
                .putInt(1) // version
                .putInt(1) // crateCount
                .put((byte) 0).putShort((short) 20).put((byte) 0)
                .put((byte) 2) // claims 2 slots (>= 10 bytes), only 5 bytes remain
                .put(new byte[5])
                .array();
        assertThrows(IllegalArgumentException.class, () -> CrateStore.decodeChunkData(bombSlotCount));
    }

    @Test
    void hydrateCrateSlotsIsolatesCorruptEntriesAndPreservesHealthySiblings() {
        Map<Integer, byte[]> saved = new LinkedHashMap<>();
        saved.put(0, new byte[]{1, 2});
        saved.put(4, new byte[]{9, 9});
        saved.put(12, new byte[]{3, 4, 5});

        List<Integer> erroredSlots = new java.util.ArrayList<>();
        CrateStore.HydrationResult<String> result = CrateStore.hydrateCrateSlots(
                saved,
                bytes -> {
                    if (bytes[0] == 9) {
                        throw new IllegalArgumentException("corrupt item NBT");
                    }
                    return "item:" + bytes[0];
                },
                (slot, ex) -> erroredSlots.add(slot)
        );

        assertTrue(result.modified());
        assertEquals(List.of(4), result.droppedSlots());
        assertEquals(List.of(4), erroredSlots);
        assertEquals(Map.of(0, "item:1", 12, "item:3"), result.items());
        assertEquals(Set.of(0, 12), result.healthySlots().keySet());
        assertArrayEquals(new byte[]{1, 2}, result.healthySlots().get(0));
        assertArrayEquals(new byte[]{3, 4, 5}, result.healthySlots().get(12));

        // Healthy-only map reports modified=false
        Map<Integer, byte[]> healthyOnly = new LinkedHashMap<>();
        healthyOnly.put(1, new byte[]{7});
        CrateStore.HydrationResult<String> clean = CrateStore.hydrateCrateSlots(
                healthyOnly,
                bytes -> "ok:" + bytes[0],
                (slot, ex) -> {
                    throw new AssertionError("Should not error on healthy slot " + slot);
                }
        );
        assertFalse(clean.modified());
        assertTrue(clean.droppedSlots().isEmpty());
        assertEquals(Map.of(1, "ok:7"), clean.items());
    }

    @Test
    void verifiedEntityStepOverridesAreExcludedFromBlockStepReplay() {
        for (Class<? extends org.bukkit.entity.Entity> cls : List.of(
                Pig.class, Cow.class, MushroomCow.class, Chicken.class, Sheep.class,
                Wolf.class, Spider.class, CaveSpider.class, IronGolem.class,
                Zombie.class, Drowned.class, Husk.class, ZombieVillager.class,
                Skeleton.class, Stray.class, WitherSkeleton.class
        )) {
            assertTrue(FootstepManager.hasVerifiedEntityStepOverride(cls),
                    "Expected verified entity step override for " + cls.getSimpleName());
        }
        for (Class<? extends org.bukkit.entity.Entity> cls : List.of(
                Player.class, Villager.class, Creeper.class
        )) {
            assertFalse(FootstepManager.hasVerifiedEntityStepOverride(cls),
                    "Did not expect entity step override exclusion for " + cls.getSimpleName());
        }
    }

    @Test
    void stopStoneStepTargetsOnlyPlayerSourceAndSteppingPlayer() {
        assertEquals(Key.key("minecraft", "block.stone.step"), FootstepManager.STOP_STONE_STEP.sound());
        assertEquals(Sound.Source.PLAYER, FootstepManager.STOP_STONE_STEP.source());
        assertEquals("theback:vanilla_stone_step", FootstepManager.REPLAY_STONE_STEP);
        assertNotEquals(
                FootstepManager.STOP_STONE_STEP.sound(),
                Key.key(FootstepManager.REPLAY_STONE_STEP),
                "Stone replay event must stay distinct from STOP_STONE_STEP so barrier stops never kill neighbor replays"
        );

        List<SoundStop> steppingStops = new java.util.ArrayList<>();
        List<SoundStop> neighborStops = new java.util.ArrayList<>();

        Player stepping = (Player) java.lang.reflect.Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    if ("stopSound".equals(method.getName()) && args != null && args.length == 1 && args[0] instanceof SoundStop stop) {
                        steppingStops.add(stop);
                    }
                    return null;
                }
        );
        Player neighbor = (Player) java.lang.reflect.Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    if ("stopSound".equals(method.getName()) && args != null && args.length == 1 && args[0] instanceof SoundStop stop) {
                        neighborStops.add(stop);
                    }
                    return null;
                }
        );

        FootstepManager.stopBarrierStoneStepForPlayer(stepping);
        assertEquals(List.of(FootstepManager.STOP_STONE_STEP), steppingStops);
        assertTrue(neighborStops.isEmpty(), "Neighbor must not receive stone step stop packet");
    }

    @Test
    void crateKeyHandlesNegativeCoordinates() {
        CrateKey key = new CrateKey("backrooms_level0", -1, 20, -17);
        assertEquals(new ChunkKey("backrooms_level0", -1, -2), key.chunkKey());
        assertEquals(new LocalCratePos(15, 20, 15), key.localPos());
    }
}
