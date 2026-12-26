import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const RP_DIR = path.resolve(__dirname, "..");
const REPO_ROOT = path.resolve(RP_DIR, "..");
const MANIFEST_PATH = path.join(RP_DIR, "carrier-manifest.json");
const FIDELITY_MD_PATH = path.join(REPO_ROOT, "docs", "carrier-fidelity.md");

const EXPECTED_74_BLOCKS = [
  // Category A (23 blocks, 25 states)
  "void_block", "wall_block", "wall_block_2", "carpet_block", "ceiling_tile", "bricks",
  "concrete1", "concrete2", "concrete5", "concrete6", "concrete7", "concrete9",
  "concrete10", "concrete11", "concrete12", "pool_tiles", "dirt", "road",
  "red_dirt", "plastic", "none_reflective_plastic", "floor_tiling", "pavement",
  // Category B (1 block, 1 state)
  "wooden_crate",
  // Category C (1 block, 1 state)
  "pool_sky",
  // Category D_LIGHT_NB (1 block, 2 states)
  "fluorescent_light",
  // Category D_LIGHT_DISP (4 blocks, 51 states)
  "emergency_light", "ceiling_light", "thin_fluorescent_light", "tiny_fluorescent_light",
  // Category E (2 blocks, 11 states)
  "concrete9slab", "slope",
  // Category F_STAIRS (1 block, 4 states)
  "new_stairs",
  // Category F_NARROW_POLE (3 blocks, 3 states)
  "power_pole", "power_pole_top", "pole",
  // Category F_DISPLAY_COLL (13 blocks, 100 states)
  "chain_fence", "pipe", "pipe_middle", "big_pipe", "big_pipe_middle", "pipe_corner",
  "pool_tile_wall", "red_metal_casing", "pillar", "lamp", "window",
  "double_sided_shelf", "one_sided_shelf",
  // Category G (24 blocks, 135 states)
  "arrow1", "arrow2", "arrow3", "arrow4",
  "wall_small_1", "wall_small_2", "wall_drawing_door", "wall_drawing_window",
  "rug1", "rug2", "bottom_trim", "ghost_ceiling_tile",
  "thin_pipe", "thin_pipe_corner", "small_pipe_set",
  "wall_text_1", "wall_text_2", "wall_text_3", "wall_text_4", "wall_text_5",
  "wall_text_6", "wall_text_7", "wall_text_8", "wall_text_99",
  // Category H (1 block, 0 states)
  "drawing_marker"
];

const EXPECTED_SOUND_GROUPS = {
  // SILENT
  arrow1: "silent", arrow2: "silent", arrow3: "silent", arrow4: "silent",
  wall_small_1: "silent", wall_small_2: "silent",
  wall_drawing_door: "silent", wall_drawing_window: "silent",
  rug1: "silent", rug2: "silent", bottom_trim: "silent",
  thin_pipe: "silent", thin_pipe_corner: "silent",
  pipe: "silent", pipe_middle: "silent", pipe_corner: "silent",
  big_pipe: "silent", big_pipe_middle: "silent", small_pipe_set: "silent",
  wall_text_1: "silent", wall_text_2: "silent", wall_text_3: "silent",
  wall_text_4: "silent", wall_text_5: "silent", wall_text_6: "silent",
  wall_text_7: "silent", wall_text_8: "silent", wall_text_99: "silent",
  pool_sky: "silent",
  // WALL
  wall_block: "wall", wall_block_2: "wall",
  // CARPET
  carpet_block: "carpet",
  // CEILING_TILE
  ceiling_tile: "ceiling_tile",
  // CONCRETE
  new_stairs: "concrete", concrete6: "concrete", pool_tiles: "concrete",
  slope: "concrete", road: "concrete", floor_tiling: "concrete",
  double_sided_shelf: "concrete", pavement: "concrete",
  // GRASS2
  dirt: "grass2", red_dirt: "grass2",
  // SHROOMLIGHT
  plastic: "shroomlight", none_reflective_plastic: "shroomlight",
  pillar: "shroomlight", pole: "shroomlight",
  // METAL
  red_metal_casing: "metal", lamp: "metal",
  // GLASS (copyOf(Blocks.GLASS))
  fluorescent_light: "glass", thin_fluorescent_light: "glass",
  emergency_light: "glass", ceiling_light: "glass",
  window: "glass", tiny_fluorescent_light: "glass",
  // WOOD
  one_sided_shelf: "wood",
  // IRON_BLOCK (copyOf(Blocks.IRON_BLOCK))
  chain_fence: "iron_block",
  // OAK_PLANKS (copyOf(Blocks.OAK_PLANKS))
  ghost_ceiling_tile: "oak_planks", wooden_crate: "oak_planks",
  power_pole_top: "oak_planks", power_pole: "oak_planks",
  // STONE (copyOf(Blocks.STONE))
  void_block: "stone", drawing_marker: "stone", bricks: "stone",
  concrete1: "stone", concrete2: "stone", concrete5: "stone",
  concrete7: "stone", concrete9: "stone", concrete9slab: "stone",
  concrete10: "stone", concrete11: "stone", concrete12: "stone",
  pool_tile_wall: "stone"
};

const ALLOWED_MOB_HEAD_INSTRUMENTS = new Set([
  "custom_head", "wither_skeleton", "dragon", "piglin", "creeper"
]);

const FORBIDDEN_CARRIERS = new Set([
  "minecraft:barrel", "minecraft:diorite_stairs", "minecraft:iron_bars",
  "minecraft:sea_lantern", "minecraft:white_concrete", "minecraft:red_carpet",
  "minecraft:green_carpet", "minecraft:oak_planks", "minecraft:stone",
  "minecraft:dirt", "minecraft:glass"
]);

const ALLOWED_GLOBAL_CARRIERS = new Set([
  "minecraft:note_block",
  "minecraft:tinted_glass",
  "minecraft:waxed_exposed_cut_copper_stairs",
  "minecraft:waxed_oxidized_cut_copper_slab",
  "minecraft:waxed_weathered_cut_copper_stairs"
]);

const EXPECTED_PBR = {
  carpet_block:       { enabled: true, enableHeight: false, depthMult: 0.0,  zoom: 1.25, resolution: 1024 },
  ceiling_tile:       { enabled: true, enableHeight: false, depthMult: 0.0,  zoom: 1.0,  resolution: 512  },
  ghost_ceiling_tile: { enabled: true, enableHeight: false, depthMult: 0.0,  zoom: 1.0,  resolution: 512  },
  concrete11:         { enabled: true, enableHeight: true,  depthMult: 0.4,  zoom: 8.0,  resolution: 1024 },
  bricks:             { enabled: true, enableHeight: true,  depthMult: 0.45, zoom: 5.0,  resolution: 2048 },
  chain_fence:        { enabled: true, enableHeight: true,  depthMult: 0.21, zoom: 2.8,  resolution: 1024 },
  wooden_crate:       { enabled: true, enableHeight: true,  depthMult: 0.9,  zoom: 1.0,  resolution: 1024 },
  road:               { enabled: true, enableHeight: true,  depthMult: 0.37, zoom: 8.0,  resolution: 1024 },
  floor_tiling:       { enabled: true, enableHeight: true,  depthMult: 0.37, zoom: 8.0,  resolution: 1024 },
  pavement:           { enabled: true, enableHeight: true,  depthMult: 0.37, zoom: 8.0,  resolution: 1024 }
};

const EXPECTED_MC_ENTITY = {
  pool_sky: 15,
  pool_tiles: 18,
  plastic: 22,
  floor_tiling: 26,
  carpet_block: 200,
  ceiling_tile: 201,
  concrete11: 202,
  bricks: 203,
  wooden_crate: 204,
  road: 205,
  pavement: 206
};

const OPPOSITE_FACING = { north: "south", south: "north", east: "west", west: "east" };

function loadManifest() {
  assert.ok(fs.existsSync(MANIFEST_PATH), `Missing ${MANIFEST_PATH}`);
  return JSON.parse(fs.readFileSync(MANIFEST_PATH, "utf8"));
}

test("1. frozen schema v1 and exact 74 registered blocks (excluding orphans)", () => {
  const m = loadManifest();
  assert.equal(m.schemaVersion, 1);
  assert.ok(m.blocks && typeof m.blocks === "object");
  assert.ok(m.items && typeof m.items === "object");
  assert.ok(Array.isArray(m.noteBlockAllocatedPairs));
  assert.ok(m.meta && typeof m.meta === "object");

  const actualKeys = Object.keys(m.blocks).sort();
  const expectedKeys = EXPECTED_74_BLOCKS.map((id) => `spb-revamped:${id}`).sort();
  assert.equal(actualKeys.length, 74);
  assert.deepEqual(actualKeys, expectedKeys);
  assert.equal(m.blocks["spb-revamped:poolrooms_window"], undefined);
  assert.equal(m.blocks["spb-revamped:wallpaper_bottom_block"], undefined);
});

test("2. drawing_marker is WORLDGEN_MARKER with 0 runtime states", () => {
  const m = loadManifest();
  const dm = m.blocks["spb-revamped:drawing_marker"];
  assert.equal(dm.category, "H_MARKER");
  assert.equal(dm.carrierType, "WORLDGEN_MARKER");
  assert.equal(dm.collider, "NONE");
  assert.equal(dm.runtimeStateCount, 0);
  assert.equal(dm.states.length, 0);
});

test("3. exact 333 runtime visual states and category partition", () => {
  const m = loadManifest();
  const expectedPartition = {
    A_FULL_CUBE:      { blocks: 23, states: 25  },
    B_INTERACT_CRATE: { blocks: 1,  states: 1   },
    C_SKY:            { blocks: 1,  states: 1   },
    D_LIGHT_NB:       { blocks: 1,  states: 2   },
    D_LIGHT_DISP:     { blocks: 4,  states: 51  },
    E_SLAB_SLOPE:     { blocks: 2,  states: 11  },
    F_STAIRS:         { blocks: 1,  states: 4   },
    F_NARROW_POLE:    { blocks: 3,  states: 3   },
    F_DISPLAY_COLL:   { blocks: 13, states: 100 },
    G_NONCOLL:        { blocks: 24, states: 135 },
    H_MARKER:         { blocks: 1,  states: 0   }
  };

  const actual = {};
  let totalRuntime = 0;
  const seenStateIds = new Set();

  for (const [fqId, blk] of Object.entries(m.blocks)) {
    for (const key of ["category", "carrierType", "collider", "narrowHalfWidth", "soundGroup", "pbr", "runtimeStateCount", "states"]) {
      assert.ok(Object.prototype.hasOwnProperty.call(blk, key), `${fqId} missing key ${key}`);
    }
    assert.equal(blk.runtimeStateCount, blk.states.length, `${fqId} runtimeStateCount mismatch`);
    actual[blk.category] ??= { blocks: 0, states: 0 };
    actual[blk.category].blocks += 1;
    actual[blk.category].states += blk.runtimeStateCount;
    totalRuntime += blk.runtimeStateCount;

    for (const st of blk.states) {
      assert.ok(Number.isInteger(st.stateId) && st.stateId > 0);
      assert.ok(!seenStateIds.has(st.stateId), `Duplicate stateId ${st.stateId}`);
      seenStateIds.add(st.stateId);
      for (const k of ["stateId", "when", "carrierBlock", "carrierProps", "model", "itemModel", "legacyCmd", "mcEntity", "yRot", "xRot"]) {
        assert.ok(Object.prototype.hasOwnProperty.call(st, k), `${fqId} state ${st.stateId} missing ${k}`);
      }
    }
  }

  assert.equal(totalRuntime, 333);
  assert.deepEqual(actual, expectedPartition);

  // Specific state assertions
  const fl = m.blocks["spb-revamped:fluorescent_light"];
  assert.equal(fl.runtimeStateCount, 2);
  assert.equal(m.blocks["spb-revamped:tiny_fluorescent_light"].runtimeStateCount, 2);
  assert.equal(m.blocks["spb-revamped:thin_fluorescent_light"].runtimeStateCount, 24);
  const shelf = m.blocks["spb-revamped:one_sided_shelf"];
  assert.equal(shelf.runtimeStateCount, 20);
  for (const st of shelf.states) {
    assert.notEqual(st.when.stuff, "5", "one_sided_shelf stuff=5 is unreachable upstream");
  }
});

test("4. zero duplicate carrier states across note_block and waxed copper allocations", () => {
  const m = loadManifest();
  const seen = new Set();
  for (const [fqId, blk] of Object.entries(m.blocks)) {
    for (const st of blk.states) {
      if (st.carrierBlock === "minecraft:note_block" || st.carrierBlock?.startsWith("minecraft:waxed_")) {
        const propsKey = Object.entries(st.carrierProps)
          .sort(([a], [b]) => a.localeCompare(b))
          .map(([k, v]) => `${k}=${v}`)
          .join(",");
        const sig = `${st.carrierBlock}[${propsKey}]`;
        assert.ok(!seen.has(sig), `Duplicate carrier state ${sig} on ${fqId}`);
        seen.add(sig);
      }
    }
  }
  assert.equal(seen.size, 28 + 3 + 8 + 4, "Expected 28 note_block + 3 slab + 8 slope + 4 stairs = 43 physical blockstate allocations");
});

test("5. note_block allocations strictly use 28 powered mob-head states (note 1..24, zero trumpet*)", () => {
  const m = loadManifest();
  const nbStates = [];
  for (const [fqId, blk] of Object.entries(m.blocks)) {
    for (const st of blk.states) {
      if (st.carrierBlock === "minecraft:note_block") {
        nbStates.push({ fqId, ...st });
      }
    }
  }
  assert.equal(nbStates.length, 28);
  assert.equal(m.noteBlockAllocatedPairs.length, 28);

  const pairSet = new Set();
  for (const st of nbStates) {
    const { instrument, note, powered } = st.carrierProps;
    assert.ok(!String(instrument).includes("trumpet"), `Forbidden trumpet instrument: ${instrument}`);
    assert.ok(ALLOWED_MOB_HEAD_INSTRUMENTS.has(instrument), `Disallowed instrument ${instrument} on ${st.fqId}`);
    assert.equal(powered, "true", `${st.fqId} must have powered="true"`);
    const noteNum = Number(note);
    assert.ok(Number.isInteger(noteNum) && noteNum >= 1 && noteNum <= 24, `note out of [1..24]: ${note} on ${st.fqId}`);
    const pairKey = `${instrument}:${note}`;
    assert.ok(!pairSet.has(pairKey), `Duplicate note_block pair ${pairKey}`);
    pairSet.add(pairKey);
  }

  const manifestPairSet = new Set(m.noteBlockAllocatedPairs.map((p) => `${p.instrument}:${p.note}`));
  assert.deepEqual(manifestPairSet, pairSet);
});

test("6. zero Overworld carrier pollution and exact narrow pole / non-opaque light config", () => {
  const m = loadManifest();
  for (const [fqId, blk] of Object.entries(m.blocks)) {
    for (const st of blk.states) {
      if (st.carrierBlock !== null) {
        assert.ok(!FORBIDDEN_CARRIERS.has(st.carrierBlock), `Forbidden carrier ${st.carrierBlock} on ${fqId}`);
        assert.ok(ALLOWED_GLOBAL_CARRIERS.has(st.carrierBlock), `Unexpected global carrier ${st.carrierBlock} on ${fqId}`);
      }
    }
  }

  // Narrow poles
  for (const [id, hw] of [["power_pole", 0.1875], ["power_pole_top", 0.1875], ["pole", 0.125]]) {
    const blk = m.blocks[`spb-revamped:${id}`];
    assert.equal(blk.carrierType, "DISPLAY_WITH_COLLIDER");
    assert.equal(blk.collider, "NARROW_AABB");
    assert.equal(blk.narrowHalfWidth, hw);
  }

  // Non-opaque lights
  for (const [id, count] of [["emergency_light", 24], ["ceiling_light", 1], ["thin_fluorescent_light", 24], ["tiny_fluorescent_light", 2]]) {
    const blk = m.blocks[`spb-revamped:${id}`];
    assert.equal(blk.carrierType, "DISPLAY_NONCOLLIDING");
    assert.equal(blk.collider, "NONE");
    assert.equal(blk.runtimeStateCount, count);
  }

  // pool_sky
  assert.equal(m.blocks["spb-revamped:pool_sky"].carrierType, "TINTED_GLASS");
  assert.equal(m.blocks["spb-revamped:pool_sky"].states[0].carrierBlock, "minecraft:tinted_glass");
});

test("7. exact PBR parameters for all 10 PBR blocks (dirt remains disabled)", () => {
  const m = loadManifest();
  let enabledCount = 0;
  for (const [fqId, blk] of Object.entries(m.blocks)) {
    const id = fqId.slice("spb-revamped:".length);
    if (EXPECTED_PBR[id]) {
      assert.deepEqual(blk.pbr, EXPECTED_PBR[id], `PBR mismatch for ${id}`);
      enabledCount++;
    } else {
      assert.equal(blk.pbr.enabled, false, `Unexpected PBR enabled for ${id}`);
    }
  }
  assert.equal(enabledCount, 10);
  assert.equal(m.blocks["spb-revamped:dirt"].pbr.enabled, false);
});

test("8. exact mc_Entity IDs match PLAN.md §B with zero block-table collisions", () => {
  const m = loadManifest();
  for (const [fqId, blk] of Object.entries(m.blocks)) {
    const id = fqId.slice("spb-revamped:".length);
    if (id === "fluorescent_light") {
      const lit = blk.states.find((s) => s.when.on === "true" && s.when.blackout === "false");
      const unlit = blk.states.find((s) => s.when.on === "false" || s.when.blackout === "true");
      assert.equal(lit.mcEntity, 100);
      assert.equal(unlit.mcEntity, 101);
      continue;
    }
    const expected = EXPECTED_MC_ENTITY[id] ?? 0;
    for (const st of blk.states) {
      assert.equal(st.mcEntity, expected, `mcEntity mismatch on ${fqId}`);
    }
  }
});

test("9. new_stairs and slope apply exact N↔S and E↔W facing swap while preserving upstream rotations", () => {
  const m = loadManifest();
  const stairs = m.blocks["spb-revamped:new_stairs"];
  assert.equal(stairs.carrierType, "WAXED_COPPER");
  const expectedStairsRot = { north: 0, south: 180, west: 270, east: 90 };
  for (const st of stairs.states) {
    const orig = st.when.facing;
    assert.equal(st.carrierBlock, "minecraft:waxed_exposed_cut_copper_stairs");
    assert.equal(st.carrierProps.facing, OPPOSITE_FACING[orig]);
    assert.equal(st.yRot, expectedStairsRot[orig]);
    assert.equal(st.xRot, 0);
  }

  const slope = m.blocks["spb-revamped:slope"];
  assert.equal(slope.carrierType, "WAXED_COPPER");
  const expectedSlopeRot = {
    "north|bottom": [0, 0],   "south|bottom": [0, 180], "east|bottom": [0, 90],  "west|bottom": [0, 270],
    "north|top":    [180, 180], "south|top": [180, 0],  "east|top": [180, 270],  "west|top": [180, 90]
  };
  for (const st of slope.states) {
    const orig = st.when.facing;
    const half = st.when.half;
    assert.equal(st.carrierBlock, "minecraft:waxed_weathered_cut_copper_stairs");
    assert.equal(st.carrierProps.facing, OPPOSITE_FACING[orig]);
    assert.equal(st.carrierProps.half, half);
    const [ex, ey] = expectedSlopeRot[`${orig}|${half}`];
    assert.equal(st.xRot, ex);
    assert.equal(st.yRot, ey);
  }
});

test("10. exact soundGroup values verified against ModBlocks.java", () => {
  const m = loadManifest();
  for (const [id, expected] of Object.entries(EXPECTED_SOUND_GROUPS)) {
    const blk = m.blocks[`spb-revamped:${id}`];
    assert.ok(blk, `Missing ${id}`);
    assert.equal(blk.soundGroup, expected, `soundGroup mismatch on ${id}`);
  }
});

test("11. items registry covers handheld, smiler frames, and all DISPLAY_* prop models in CMD 1001..1999", () => {
  const m = loadManifest();
  assert.deepEqual(m.items["theback:flashlight_off"], { baseMaterial: "CARROT_ON_A_STICK", legacyCmd: 1001, model: "theback:item/flashlight_off" });
  assert.deepEqual(m.items["theback:flashlight_on"],  { baseMaterial: "WARPED_FUNGUS_ON_A_STICK", legacyCmd: 1002, model: "theback:item/flashlight_on" });
  assert.deepEqual(m.items["theback:backshroom"],     { baseMaterial: "MUSHROOM_STEW", legacyCmd: 1003, model: "theback:item/backshroom" });
  assert.deepEqual(m.items["theback:canned_food"],    { baseMaterial: "COOKED_BEEF", legacyCmd: 1004, model: "theback:item/canned_food" });

  let expectedSmilerCmd = 1101;
  for (let v = 1; v <= 3; v++) {
    for (let f = 1; f <= 10; f++) {
      const ff = String(f).padStart(2, "0");
      const key = `theback:smiler_${v}_a${ff}`;
      assert.deepEqual(m.items[key], { baseMaterial: "PAPER", legacyCmd: expectedSmilerCmd++, model: `theback:item/smiler_${v}_a${ff}` });
    }
  }

  // Check unique PAPER CMDs are strictly sorted, unique, and in 1001..1999 (never >= 50000)
  const paperCmds = Object.entries(m.items)
    .filter(([, e]) => e.baseMaterial === "PAPER")
    .map(([k, e]) => [k, e.legacyCmd]);
  const cmdSet = new Set();
  for (const [k, cmd] of paperCmds) {
    assert.ok(Number.isInteger(cmd) && cmd >= 1101 && cmd <= 1999, `Item ${k} CMD ${cmd} out of 1101..1999`);
    assert.ok(!cmdSet.has(cmd), `Duplicate PAPER CMD ${cmd}`);
    cmdSet.add(cmd);
  }

  // Prop CMDs start at 1200 and strictly ascend alphabetically
  const propEntries = Object.entries(m.items).filter(([k]) => k.startsWith("theback:prop/"));
  assert.ok(propEntries.length > 0);
  const propKeysSorted = propEntries.map(([k]) => k).sort();
  for (let i = 0; i < propKeysSorted.length; i++) {
    const key = propKeysSorted[i];
    assert.equal(m.items[key].legacyCmd, 1200 + i, `Prop CMD not sequential for ${key}`);
    assert.equal(m.items[key].model, key);
  }

  // Every DISPLAY_* state points to a valid items entry with matching itemModel & legacyCmd
  const referencedProps = new Set();
  for (const [fqId, blk] of Object.entries(m.blocks)) {
    if (blk.carrierType.startsWith("DISPLAY_")) {
      for (const st of blk.states) {
        assert.ok(st.itemModel?.startsWith("theback:prop/"), `${fqId} missing prop itemModel`);
        const itemEntry = m.items[st.itemModel];
        assert.ok(itemEntry, `${fqId} references missing item ${st.itemModel}`);
        assert.equal(st.legacyCmd, itemEntry.legacyCmd, `${fqId} legacyCmd mismatch`);
        referencedProps.add(st.itemModel);
      }
    } else {
      for (const st of blk.states) {
        assert.equal(st.itemModel, null, `${fqId} non-display should have null itemModel`);
        assert.equal(st.legacyCmd, null, `${fqId} non-display should have null legacyCmd`);
      }
    }
  }
  assert.equal(referencedProps.size, propEntries.length, "Every prop item should be referenced by a DISPLAY_* state");
});

test("12. docs/carrier-fidelity.md is generated and lists all 74 blocks", () => {
  assert.ok(fs.existsSync(FIDELITY_MD_PATH), `Missing ${FIDELITY_MD_PATH}`);
  const md = fs.readFileSync(FIDELITY_MD_PATH, "utf8");
  for (const id of EXPECTED_74_BLOCKS) {
    assert.ok(md.includes(`\`${id}\``), `carrier-fidelity.md missing ${id}`);
  }
});

test("13. all D_LIGHT_DISP states emit lightLeaseLevel and pool_sky uses theback:block/pool_sky", () => {
  const m = loadManifest();
  assert.equal(m.blocks["spb-revamped:ceiling_light"].states[0].lightLeaseLevel, 10);

  const expectedWall = { east: 3, west: 4, north: 5, south: 6 };
  const em = m.blocks["spb-revamped:emergency_light"];
  assert.equal(em.states.length, 24);
  for (const st of em.states) {
    if (st.when.red_light === "false") {
      assert.equal(st.lightLeaseLevel, 9, `white emergency_light lease mismatch: ${JSON.stringify(st.when)}`);
    } else if (st.when.face === "wall") {
      assert.equal(
        st.lightLeaseLevel,
        expectedWall[st.when.facing],
        `red wall emergency_light lease mismatch: ${JSON.stringify(st.when)}`
      );
    } else if (st.when.face === "floor") {
      assert.equal(st.lightLeaseLevel, 7);
    } else if (st.when.face === "ceiling") {
      assert.equal(st.lightLeaseLevel, 8);
    } else {
      assert.fail(`Unexpected emergency_light state: ${JSON.stringify(st.when)}`);
    }
  }

  assert.equal(m.blocks["spb-revamped:pool_sky"].states[0].model, "theback:block/pool_sky");
});
