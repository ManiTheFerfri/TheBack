import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");
const DECISIONS_PATH = path.join(REPO_ROOT, "docs", "phase-0-decisions.json");
const RES_BLOCKSTATES_DIR = path.join(REPO_ROOT, "upstream", "src", "main", "resources", "assets", "spb-revamped", "blockstates");
const GEN_BLOCKSTATES_DIR = path.join(REPO_ROOT, "upstream", "src", "main", "generated", "assets", "spb-revamped", "blockstates");
const OUT_MANIFEST = path.join(__dirname, "carrier-manifest.json");
const OUT_FIDELITY_MD = path.join(REPO_ROOT, "docs", "carrier-fidelity.md");

const ORPHAN_BLOCKSTATES = new Set([
  "poolrooms_window.json",
  "wallpaper_bottom_block.json"
]);

const MOB_HEAD_INSTRUMENTS = [
  "custom_head",
  "wither_skeleton",
  "dragon",
  "piglin",
  "creeper"
];

const OPPOSITE_FACING = {
  north: "south",
  south: "north",
  east: "west",
  west: "east"
};

const CAT_A_FULL_CUBES = new Set([
  "void_block", "wall_block", "wall_block_2", "carpet_block", "ceiling_tile", "bricks",
  "concrete1", "concrete2", "concrete5", "concrete6", "concrete7", "concrete9",
  "concrete10", "concrete11", "concrete12", "pool_tiles", "dirt", "road",
  "red_dirt", "plastic", "none_reflective_plastic", "floor_tiling", "pavement"
]);

const CAT_D_LIGHT_DISP = new Set([
  "emergency_light", "ceiling_light", "thin_fluorescent_light", "tiny_fluorescent_light"
]);

const CAT_F_NARROW_POLES = {
  power_pole: 0.1875,     // 6x16x6 px (UtilityPole size=5)
  power_pole_top: 0.1875, // 6x16x6 px (UtilityPole size=5)
  pole: 0.125             // 4x16x4 px (UtilityPole size=6)
};

const CAT_F_DISPLAY_COLL = new Set([
  "chain_fence", "pipe", "pipe_middle", "big_pipe", "big_pipe_middle", "pipe_corner",
  "pool_tile_wall", "red_metal_casing", "pillar", "lamp", "window",
  "double_sided_shelf", "one_sided_shelf"
]);

const PIPE_DEDUP_BLOCKS = new Set([
  "pipe", "pipe_middle", "big_pipe", "big_pipe_middle",
  "pipe_corner", "thin_pipe", "thin_pipe_corner", "small_pipe_set"
]);

// Exact sound groups verified from upstream/src/main/java/com/sp/init/ModBlocks.java
const SOUND_GROUPS = {
  // SprintBlockSoundGroup.SILENT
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
  // SprintBlockSoundGroup.WALL
  wall_block: "wall", wall_block_2: "wall",
  // SprintBlockSoundGroup.CARPET
  carpet_block: "carpet",
  // SprintBlockSoundGroup.CEILING_TILE
  ceiling_tile: "ceiling_tile",
  // SprintBlockSoundGroup.CONCRETE
  new_stairs: "concrete", concrete6: "concrete", pool_tiles: "concrete",
  slope: "concrete", road: "concrete", floor_tiling: "concrete",
  double_sided_shelf: "concrete", pavement: "concrete",
  // SprintBlockSoundGroup.GRASS2
  dirt: "grass2", red_dirt: "grass2",
  // SoundGroup.SHROOMLIGHT
  plastic: "shroomlight", none_reflective_plastic: "shroomlight",
  pillar: "shroomlight", pole: "shroomlight",
  // SoundGroup.METAL
  red_metal_casing: "metal", lamp: "metal",
  // copyOf(Blocks.GLASS)
  fluorescent_light: "glass", thin_fluorescent_light: "glass",
  emergency_light: "glass", ceiling_light: "glass",
  window: "glass", tiny_fluorescent_light: "glass",
  // SoundGroup.WOOD
  one_sided_shelf: "wood",
  // copyOf(Blocks.IRON_BLOCK)
  chain_fence: "iron_block",
  // copyOf(Blocks.OAK_PLANKS)
  ghost_ceiling_tile: "oak_planks", wooden_crate: "oak_planks",
  power_pole_top: "oak_planks", power_pole: "oak_planks",
  // copyOf(Blocks.STONE)
  void_block: "stone", drawing_marker: "stone", bricks: "stone",
  concrete1: "stone", concrete2: "stone", concrete5: "stone",
  concrete7: "stone", concrete9: "stone", concrete9slab: "stone",
  concrete10: "stone", concrete11: "stone", concrete12: "stone",
  pool_tile_wall: "stone"
};

// Exact PBR registry values from upstream SPBRevampedClient.java:181-192 (dirt stays disabled)
const PBR_CONFIG = {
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

const DEFAULT_PBR = { enabled: false, enableHeight: false, depthMult: 0.0, zoom: 1.0, resolution: 16 };

// Exact mc_Entity IDs from docs/plans/PLAN.md §Shared Contracts (B)
const MC_ENTITY_IDS = {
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

// Optional LabPBR/shader reflection hints for Display entity blocks (PLAN.md §B)
const GLOSSY_DISPLAY_NOTES = {
  pillar: "glossy=1 (_s.b=250/255, matId=22)",
  red_metal_casing: "glossy=10 (_s.b=251/255, matId=23)",
  window: "glossy=1 (_s.b=252/255, matId=25)",
  emergency_light: "lens_boost (_s.b=253/255, matId=19)",
  chain_fence: "standard LabPBR _n/_s (ItemDisplay, no multi-block terrain POM)"
};

// Exact VoxelShape metadata from upstream block classes (16px units)
const VOXEL_SHAPES = {
  chain_fence: "1px thick centered fence (north/south z=7.5..8.5, east/west x=7.5..8.5)",
  window: "1.6px thick vertical pane (0.4..0.5 along facing axis)",
  red_metal_casing: "1.6px thick frame with 0.15 overhang along facing",
  pillar: "12x16x14px pillar (x=2..14, z=2..16 for north)",
  lamp: "16x8x16px ceiling fixture (y=-0.1..0.4)",
  pool_tile_wall: "6.4px wall (type=0) or L-corner (type=1)",
  double_sided_shelf: "14x16x14px shelf (0.125..1.0 on facing/x)",
  one_sided_shelf: "14x16x14px shelf (0.125..1.0; stuff=0..4 only)",
  pipe: "12x12x16px centered pipe",
  pipe_middle: "12x12x16px centered pipe",
  big_pipe: "12x12x16px centered pipe",
  big_pipe_middle: "12x12x16px centered pipe",
  pipe_corner: "pipe bend/turn",
  power_pole: "6x16x6px cylinder (narrowHalfWidth=0.1875)",
  power_pole_top: "6x16x6px cylinder (narrowHalfWidth=0.1875)",
  pole: "4x16x4px cylinder (narrowHalfWidth=0.125)",
  thin_fluorescent_light: "2px thick strip (non-opaque light lease override)",
  tiny_fluorescent_light: "4x2x4px ceiling fixture (non-opaque light lease override)",
  emergency_light: "6x5x6px beacon (non-opaque light lease override)",
  ceiling_light: "non-opaque ceiling light (light lease override)"
};

function parseVariantKey(key) {
  if (!key) return {};
  const props = {};
  for (const part of key.split(",")) {
    const eq = part.indexOf("=");
    if (eq === -1) throw new Error(`Invalid variant key segment: "${part}" in "${key}"`);
    props[part.slice(0, eq)] = part.slice(eq + 1);
  }
  return props;
}

function normalizeModelId(upstreamModel) {
  if (!upstreamModel.startsWith("spb-revamped:")) {
    throw new Error(`Unexpected upstream model namespace: ${upstreamModel}`);
  }
  return "theback:" + upstreamModel.slice("spb-revamped:".length);
}

function variantToPropId(modelId) {
  if (!modelId.startsWith("theback:block/")) {
    throw new Error(`Expected theback:block/ model, got ${modelId}`);
  }
  return modelId.slice("theback:block/".length);
}

function createNoteBlockAllocator() {
  const pairs = [];
  for (const instrument of MOB_HEAD_INSTRUMENTS) {
    for (let note = 1; note <= 24; note++) {
      pairs.push({ instrument, note: String(note), powered: "true" });
    }
  }
  let idx = 0;
  const allocated = [];
  return {
    next(label) {
      if (idx >= pairs.length) {
        throw new Error(`Exhausted 120-state mob-head note_block pool at ${label}`);
      }
      const p = pairs[idx++];
      allocated.push({ instrument: p.instrument, note: Number(p.note) });
      return { ...p };
    },
    getAllocated() {
      return allocated;
    }
  };
}

function classifyBlock(id) {
  if (CAT_A_FULL_CUBES.has(id)) return { category: "A_FULL_CUBE", carrierType: "NOTE_BLOCK", collider: "SOLID", narrowHalfWidth: null };
  if (id === "wooden_crate") return { category: "B_INTERACT_CRATE", carrierType: "NOTE_BLOCK", collider: "SOLID", narrowHalfWidth: null };
  if (id === "pool_sky") return { category: "C_SKY", carrierType: "TINTED_GLASS", collider: "SOLID", narrowHalfWidth: null };
  if (id === "fluorescent_light") return { category: "D_LIGHT_NB", carrierType: "NOTE_BLOCK", collider: "SOLID", narrowHalfWidth: null };
  if (CAT_D_LIGHT_DISP.has(id)) return { category: "D_LIGHT_DISP", carrierType: "DISPLAY_NONCOLLIDING", collider: "NONE", narrowHalfWidth: null };
  if (id === "concrete9slab" || id === "slope") return { category: "E_SLAB_SLOPE", carrierType: "WAXED_COPPER", collider: "SOLID", narrowHalfWidth: null };
  if (id === "new_stairs") return { category: "F_STAIRS", carrierType: "WAXED_COPPER", collider: "SOLID", narrowHalfWidth: null };
  if (Object.prototype.hasOwnProperty.call(CAT_F_NARROW_POLES, id)) {
    return { category: "F_NARROW_POLE", carrierType: "DISPLAY_WITH_COLLIDER", collider: "NARROW_AABB", narrowHalfWidth: CAT_F_NARROW_POLES[id] };
  }
  if (CAT_F_DISPLAY_COLL.has(id)) return { category: "F_DISPLAY_COLL", carrierType: "DISPLAY_WITH_COLLIDER", collider: "BARRIER", narrowHalfWidth: null };
  if (id === "drawing_marker") return { category: "H_MARKER", carrierType: "WORLDGEN_MARKER", collider: "NONE", narrowHalfWidth: null };
  return { category: "G_NONCOLL", carrierType: "DISPLAY_NONCOLLIDING", collider: "NONE", narrowHalfWidth: null };
}

const EMERGENCY_RED_LEASE_BY_FACE = {
  ceiling: 8,
  floor: 7
};

const EMERGENCY_RED_LEASE_BY_WALL_FACING = {
  east: 3,
  west: 4,
  north: 5,
  south: 6
};

function resolveEmergencyLightLease(when) {
  if (when.red_light !== "true") return 9;
  if (when.face === "wall") {
    return EMERGENCY_RED_LEASE_BY_WALL_FACING[when.facing] ?? 5;
  }
  return EMERGENCY_RED_LEASE_BY_FACE[when.face] ?? 7;
}

function resolveLightLeaseLevel(id, when) {
  if (id === "ceiling_light") return 10;
  if (id === "emergency_light") return resolveEmergencyLightLease(when);
  return undefined;
}

function buildLightNbtRules(isLitModel, isUnlitModel) {
  const rules = [];
  for (const on of ["false", "true"]) {
    for (const copy of ["false", "true"]) {
      for (const blackout of ["false", "true"]) {
        const lit = on === "true" && blackout === "false";
        rules.push({
          match: { on, copy, blackout },
          targetVisual: lit ? "lit" : "unlit",
          model: lit ? isLitModel : isUnlitModel
        });
      }
    }
  }
  return rules;
}

function main() {
  const decisions = JSON.parse(fs.readFileSync(DECISIONS_PATH, "utf8"));
  if (decisions.poleColliderStrategy !== "NARROW_AABB_PUSHBACK") {
    throw new Error(`Expected poleColliderStrategy=NARROW_AABB_PUSHBACK, got ${decisions.poleColliderStrategy}`);
  }

  // Load 59 registered + 15 generated blockstates
  const rawBlocks = new Map();
  const excludedOrphans = [];
  for (const [source, dir] of [["resources", RES_BLOCKSTATES_DIR], ["generated", GEN_BLOCKSTATES_DIR]]) {
    for (const file of fs.readdirSync(dir).sort()) {
      if (!file.endsWith(".json")) continue;
      if (ORPHAN_BLOCKSTATES.has(file)) {
        excludedOrphans.push(file.slice(0, -5));
        continue;
      }
      const id = file.slice(0, -5);
      if (rawBlocks.has(id)) {
        throw new Error(`Duplicate blockstate definition across resources/generated: ${id}`);
      }
      const json = JSON.parse(fs.readFileSync(path.join(dir, file), "utf8"));
      if (!json.variants || typeof json.variants !== "object") {
        throw new Error(`Expected variants map in ${source}/${file}`);
      }
      rawBlocks.set(id, { id, source, variants: json.variants });
    }
  }

  if (rawBlocks.size !== 74) {
    throw new Error(`Expected exactly 74 registered blocks, found ${rawBlocks.size}`);
  }

  const sortedIds = [...rawBlocks.keys()].sort();
  const nbAllocator = createNoteBlockAllocator();

  // Order note_block allocations deterministically: Cat A -> Cat B -> Cat D_LIGHT_NB
  const nbOrder = [
    ...sortedIds.filter((id) => CAT_A_FULL_CUBES.has(id)),
    "wooden_crate",
    "fluorescent_light"
  ];
  const nbPrealloc = new Map();
  for (const id of nbOrder) {
    const info = rawBlocks.get(id);
    if (id === "fluorescent_light") {
      nbPrealloc.set(`${id}|lit`, nbAllocator.next(`${id}:lit`));
      nbPrealloc.set(`${id}|unlit`, nbAllocator.next(`${id}:unlit`));
    } else {
      for (const variantKey of Object.keys(info.variants).sort()) {
        nbPrealloc.set(`${id}|${variantKey}`, nbAllocator.next(`${id}[${variantKey}]`));
      }
    }
  }

  let nextStateId = 1;
  const blocksOut = {};
  const uniquePropIds = new Set();
  const discrepancies = [];

  for (const id of sortedIds) {
    const info = rawBlocks.get(id);
    const cls = classifyBlock(id);
    const soundGroup = SOUND_GROUPS[id];
    if (!soundGroup) throw new Error(`Missing verified soundGroup for block ${id}`);
    const pbr = PBR_CONFIG[id] ? { ...PBR_CONFIG[id] } : { ...DEFAULT_PBR };
    const mcBase = MC_ENTITY_IDS[id] ?? 0;
    const states = [];
    const blockEntry = {
      category: cls.category,
      carrierType: cls.carrierType,
      collider: cls.collider,
      narrowHalfWidth: cls.narrowHalfWidth,
      soundGroup,
      pbr,
      runtimeStateCount: 0,
      states
    };

    if (GLOSSY_DISPLAY_NOTES[id]) {
      blockEntry.shaderNote = GLOSSY_DISPLAY_NOTES[id];
    }
    if (VOXEL_SHAPES[id]) {
      blockEntry.voxelShape = VOXEL_SHAPES[id];
    }

    if (id === "drawing_marker") {
      blockEntry.aliases = Object.keys(info.variants).sort();
      discrepancies.push(`\`drawing_marker\`: ${blockEntry.aliases.length} upstream blockstate variants collapse to 0 runtime states (\`WORLDGEN_MARKER\`).`);
    } else if (id === "fluorescent_light") {
      const litModel = "theback:block/fluorescent_light_on";
      const unlitModel = "theback:block/fluorescent_light";
      states.push({
        stateId: nextStateId++,
        when: { on: "true", blackout: "false" },
        carrierBlock: "minecraft:note_block",
        carrierProps: nbPrealloc.get(`${id}|lit`),
        model: litModel,
        itemModel: null,
        legacyCmd: null,
        mcEntity: 100,
        yRot: 0,
        xRot: 0,
        aliases: ["on=true,copy=false,blackout=false", "on=true,copy=true,blackout=false"]
      });
      states.push({
        stateId: nextStateId++,
        when: { on: "false", blackout: "false" },
        carrierBlock: "minecraft:note_block",
        carrierProps: nbPrealloc.get(`${id}|unlit`),
        model: unlitModel,
        itemModel: null,
        legacyCmd: null,
        mcEntity: 101,
        yRot: 0,
        xRot: 0,
        aliases: [
          "on=false,copy=false,blackout=false", "on=false,copy=true,blackout=false",
          "on=false,copy=false,blackout=true",  "on=false,copy=true,blackout=true",
          "on=true,copy=false,blackout=true",   "on=true,copy=true,blackout=true"
        ]
      });
      blockEntry.nbtRules = buildLightNbtRules(litModel, unlitModel);
      discrepancies.push("`fluorescent_light`: single upstream `\"\"` variant expanded to 2 runtime states (`lit` `mcEntity=100`, `unlit` `mcEntity=101`) covering all 8 `(on, copy, blackout)` NBT combos.");
    } else if (id === "tiny_fluorescent_light") {
      const litModel = "theback:block/tiny_fluorescent_light_on";
      const unlitModel = "theback:block/tiny_fluorescent_light";
      for (const [isLit, when, model, aliases] of [
        [true,  { on: "true",  blackout: "false" }, litModel,   ["on=true,copy=false,blackout=false", "on=true,copy=true,blackout=false"]],
        [false, { on: "false", blackout: "false" }, unlitModel, [
          "on=false,copy=false,blackout=false", "on=false,copy=true,blackout=false",
          "on=false,copy=false,blackout=true",  "on=false,copy=true,blackout=true",
          "on=true,copy=false,blackout=true",   "on=true,copy=true,blackout=true"
        ]]
      ]) {
        const propId = variantToPropId(model);
        uniquePropIds.add(propId);
        states.push({
          stateId: nextStateId++,
          when,
          carrierBlock: null,
          carrierProps: {},
          model,
          itemModel: `theback:prop/${propId}`,
          legacyCmd: null, // populated below after alphabetical prop sort
          mcEntity: 0,
          yRot: 0,
          xRot: 0,
          aliases,
          lightLeaseLevel: isLit ? 12 : 0
        });
      }
      blockEntry.nbtRules = buildLightNbtRules(litModel, unlitModel);
      discrepancies.push("`tiny_fluorescent_light`: single upstream `\"\"` variant expanded to 2 runtime states (`lit`/`unlit`, `DISPLAY_NONCOLLIDING` + `minecraft:light[level=12]`); upstream 2px VoxelShape traded for non-blocking light lease.");
    } else if (id === "thin_fluorescent_light") {
      const horizEntries = [];
      const bogusAliases = [];
      for (const [vk, rawVal] of Object.entries(info.variants).sort(([a], [b]) => a.localeCompare(b))) {
        const when = parseVariantKey(vk);
        if (when.facing === "up" || when.facing === "down" || vk.includes("blackout=")) {
          bogusAliases.push(vk);
          continue;
        }
        const vv = Array.isArray(rawVal) ? rawVal[0] : rawVal;
        horizEntries.push({ vk, when, vv });
      }
      if (horizEntries.length !== 12) {
        throw new Error(`Expected 12 horizontal orientations for thin_fluorescent_light, got ${horizEntries.length}`);
      }
      const litModel = "theback:block/thin_fluorescent_light_on";
      const unlitModel = "theback:block/thin_fluorescent_light";
      uniquePropIds.add(variantToPropId(litModel));
      uniquePropIds.add(variantToPropId(unlitModel));
      for (const { when, vv } of horizEntries) {
        for (const isLit of [true, false]) {
          const model = isLit ? litModel : unlitModel;
          const propId = variantToPropId(model);
          states.push({
            stateId: nextStateId++,
            when: { ...when, on: isLit ? "true" : "false", blackout: "false" },
            carrierBlock: null,
            carrierProps: {},
            model,
            itemModel: `theback:prop/${propId}`,
            legacyCmd: null,
            mcEntity: 0,
            yRot: vv.y ?? 0,
            xRot: vv.x ?? 0,
            lightLeaseLevel: isLit ? 14 : 0
          });
        }
      }
      blockEntry.aliases = bogusAliases;
      blockEntry.nbtRules = buildLightNbtRules(litModel, unlitModel);
      discrepancies.push(`\`thin_fluorescent_light\`: 60 upstream entries contain ${bogusAliases.length} unreachable \`facing=up|down\` variants (stored in \`aliases\`); 12 valid horizontal orientations × 2 \`lit\`/\`unlit\` = 24 runtime states.`);
    } else if (id === "one_sided_shelf") {
      const unreachable = [];
      for (const [vk, rawVal] of Object.entries(info.variants).sort(([a], [b]) => a.localeCompare(b))) {
        const when = parseVariantKey(vk);
        if (when.stuff === "5") {
          unreachable.push(vk);
          continue;
        }
        const vv = Array.isArray(rawVal) ? rawVal[0] : rawVal;
        const model = normalizeModelId(vv.model);
        const propId = variantToPropId(model);
        uniquePropIds.add(propId);
        states.push({
          stateId: nextStateId++,
          when,
          carrierBlock: null,
          carrierProps: {},
          model,
          itemModel: `theback:prop/${propId}`,
          legacyCmd: null,
          mcEntity: 0,
          yRot: vv.y ?? 0,
          xRot: vv.x ?? 0
        });
      }
      blockEntry.excludedVariants = unreachable;
      discrepancies.push(`\`one_sided_shelf\`: blockstate declares \`stuff=0..5\` (24 entries), but \`ModBlocks.ONE_SIDED_SHELF\` uses \`DoubleSidedShelfBlock\` (\`STUFF = 0..4\`), so ${unreachable.length} \`stuff=5\` variants (\`shelf_stuff6\`) are excluded.`);
    } else if (PIPE_DEDUP_BLOCKS.has(id)) {
      const groups = new Map();
      for (const [vk, rawVal] of Object.entries(info.variants).sort(([a], [b]) => a.localeCompare(b))) {
        const vv = Array.isArray(rawVal) ? rawVal[0] : rawVal;
        const model = normalizeModelId(vv.model);
        const xRot = vv.x ?? 0;
        const yRot = vv.y ?? 0;
        const uvlock = !!vv.uvlock;
        const sig = `${model}|${xRot}|${yRot}|${uvlock}`;
        if (!groups.has(sig)) {
          groups.set(sig, { model, xRot, yRot, uvlock, keys: [], firstWhen: parseVariantKey(vk) });
        }
        groups.get(sig).keys.push(vk);
      }
      let dedupCount = 0;
      for (const g of groups.values()) {
        const propId = variantToPropId(g.model);
        uniquePropIds.add(propId);
        const entry = {
          stateId: nextStateId++,
          when: g.firstWhen,
          carrierBlock: null,
          carrierProps: {},
          model: g.model,
          itemModel: `theback:prop/${propId}`,
          legacyCmd: null,
          mcEntity: 0,
          yRot: g.yRot,
          xRot: g.xRot
        };
        if (g.uvlock) entry.uvlock = true;
        if (g.keys.length > 1) {
          entry.aliases = g.keys.slice(1);
          dedupCount += g.keys.length - 1;
        }
        states.push(entry);
      }
      if (dedupCount > 0) {
        discrepancies.push(`\`${id}\`: deduplicated ${dedupCount} redundant \`(model, x, y, uvlock)\` variants (${Object.keys(info.variants).length} raw → ${states.length} unique, preserved in \`aliases\`).`);
      }
    } else {
      for (const [vk, rawVal] of Object.entries(info.variants).sort(([a], [b]) => a.localeCompare(b))) {
        const when = parseVariantKey(vk);
        const vv = Array.isArray(rawVal) ? rawVal[0] : rawVal;
        const model = normalizeModelId(vv.model);
        const yRot = vv.y ?? 0;
        const xRot = vv.x ?? 0;
        let carrierBlock = null;
        let carrierProps = {};
        let itemModel = null;

        if (cls.carrierType === "NOTE_BLOCK") {
          carrierBlock = "minecraft:note_block";
          carrierProps = nbPrealloc.get(`${id}|${vk}`);
        } else if (cls.carrierType === "TINTED_GLASS") {
          carrierBlock = "minecraft:tinted_glass";
          carrierProps = {};
        } else if (id === "concrete9slab") {
          carrierBlock = "minecraft:waxed_oxidized_cut_copper_slab";
          carrierProps = { type: when.type };
        } else if (id === "slope") {
          carrierBlock = "minecraft:waxed_weathered_cut_copper_stairs";
          carrierProps = {
            facing: OPPOSITE_FACING[when.facing],
            half: when.half
          };
        } else if (id === "new_stairs") {
          carrierBlock = "minecraft:waxed_exposed_cut_copper_stairs";
          carrierProps = {
            facing: OPPOSITE_FACING[when.facing]
          };
        } else if (cls.carrierType.startsWith("DISPLAY_")) {
          const propId = variantToPropId(model);
          uniquePropIds.add(propId);
          itemModel = `theback:prop/${propId}`;
        }

        const st = {
          stateId: nextStateId++,
          when,
          carrierBlock,
          carrierProps,
          model: id === "pool_sky" ? "theback:block/pool_sky" : model,
          itemModel,
          legacyCmd: null,
          mcEntity: mcBase,
          yRot,
          xRot
        };
        const leaseLevel = resolveLightLeaseLevel(id, when);
        if (leaseLevel !== undefined) st.lightLeaseLevel = leaseLevel;
        if (vv.uvlock) st.uvlock = true;
        states.push(st);
      }
    }

    blockEntry.runtimeStateCount = states.length;
    blocksOut[`spb-revamped:${id}`] = blockEntry;
  }

  // Build frozen items section (PLAN.md §B2)
  const items = {
    "theback:flashlight_off": { baseMaterial: "CARROT_ON_A_STICK",        legacyCmd: 1001, model: "theback:item/flashlight_off" },
    "theback:flashlight_on":  { baseMaterial: "WARPED_FUNGUS_ON_A_STICK", legacyCmd: 1002, model: "theback:item/flashlight_on" },
    "theback:backshroom":     { baseMaterial: "MUSHROOM_STEW",            legacyCmd: 1003, model: "theback:item/backshroom" },
    "theback:canned_food":    { baseMaterial: "COOKED_BEEF",              legacyCmd: 1004, model: "theback:item/canned_food" }
  };

  let smilerCmd = 1101;
  for (let v = 1; v <= 3; v++) {
    for (let f = 1; f <= 10; f++) {
      const ff = String(f).padStart(2, "0");
      const key = `theback:smiler_${v}_a${ff}`;
      items[key] = { baseMaterial: "PAPER", legacyCmd: smilerCmd++, model: `theback:item/smiler_${v}_a${ff}` };
    }
  }

  const propCmdMap = new Map();
  let propCmd = 1200;
  for (const propId of [...uniquePropIds].sort()) {
    if (propCmd > 1999) {
      throw new Error(`Exceeded legacy prop CMD budget (<= 1999) at ${propId}`);
    }
    const key = `theback:prop/${propId}`;
    items[key] = { baseMaterial: "PAPER", legacyCmd: propCmd, model: key };
    propCmdMap.set(key, propCmd);
    propCmd++;
  }

  // Backfill legacyCmd on every DISPLAY_* state
  for (const blk of Object.values(blocksOut)) {
    for (const st of blk.states) {
      if (st.itemModel) {
        const cmd = propCmdMap.get(st.itemModel);
        if (cmd === undefined) throw new Error(`Missing prop CMD for ${st.itemModel}`);
        st.legacyCmd = cmd;
      }
    }
  }

  const noteBlockAllocatedPairs = nbAllocator.getAllocated();
  if (noteBlockAllocatedPairs.length !== 28) {
    throw new Error(`Expected exactly 28 note_block pairs, got ${noteBlockAllocatedPairs.length}`);
  }

  // Verify zero duplicate carrier blockstates
  const seenCarrier = new Set();
  let totalStates = 0;
  const categoryStats = {};
  for (const [fqId, blk] of Object.entries(blocksOut)) {
    totalStates += blk.runtimeStateCount;
    categoryStats[blk.category] ??= { blocks: 0, states: 0 };
    categoryStats[blk.category].blocks++;
    categoryStats[blk.category].states += blk.runtimeStateCount;
    for (const st of blk.states) {
      if (st.carrierBlock === "minecraft:note_block" || st.carrierBlock?.startsWith("minecraft:waxed_")) {
        const pk = Object.entries(st.carrierProps).sort(([a], [b]) => a.localeCompare(b)).map(([k, v]) => `${k}=${v}`).join(",");
        const sig = `${st.carrierBlock}[${pk}]`;
        if (seenCarrier.has(sig)) throw new Error(`Duplicate carrier state: ${sig} on ${fqId}`);
        seenCarrier.add(sig);
      }
    }
  }

  const manifest = {
    schemaVersion: 1,
    blocks: blocksOut,
    items,
    noteBlockAllocatedPairs,
    meta: {
      blockCount: Object.keys(blocksOut).length,
      runtimeStateCount: totalStates,
      noteBlockStateCount: noteBlockAllocatedPairs.length,
      itemEntryCount: Object.keys(items).length,
      propModelCount: uniquePropIds.size,
      excludedOrphans,
      mobHeadInstruments: MOB_HEAD_INSTRUMENTS,
      poleColliderStrategy: decisions.poleColliderStrategy,
      thinColliderBlock: decisions.thinColliderBlock,
      decalTripwireThresholdPerChunk: decisions.decalTripwireThresholdPerChunk,
      facingSwapBlocks: ["spb-revamped:new_stairs", "spb-revamped:slope"],
      categorySummary: categoryStats,
      upstreamDiscrepancies: discrepancies
    }
  };

  fs.writeFileSync(OUT_MANIFEST, JSON.stringify(manifest, null, 2) + "\n", "utf8");

  // Generate docs/carrier-fidelity.md
  const mdLines = [
    "# TheBack Carrier Fidelity Matrix",
    "",
    "> Auto-generated by `resourcepack/build-manifest.mjs` from `upstream/` (`SpacePotatoee/MinecraftFoundFootage`). Do not edit manually.",
    "",
    "## Summary",
    "",
    `- **Registered blocks:** \`${manifest.meta.blockCount}\` (59 \`resources\` + 15 \`generated\`; excluded orphans: ${excludedOrphans.map((o) => `\`${o}\``).join(", ")})`,
    `- **Runtime visual states:** \`${manifest.meta.runtimeStateCount}\``,
    `- **\`note_block\` allocations:** \`${manifest.meta.noteBlockStateCount}\` / 120 mob-head states (\`powered="true"\`, \`note ∈ [1..24]\`, instruments: \`custom_head:1..24\`, \`wither_skeleton:1..4\`)`,
    `- **Custom item entries:** \`${manifest.meta.itemEntryCount}\` (4 handheld + 30 Smiler frames + ${manifest.meta.propModelCount} unique \`DISPLAY_*\` prop models; CMD \`1001..${1199 + manifest.meta.propModelCount}\`)`,
    `- **Pole collider strategy:** \`${decisions.poleColliderStrategy}\` (\`power_pole\`/\`power_pole_top\`: \`0.1875\`, \`pole\`: \`0.125\`)`,
    "",
    "## Category Breakdown",
    "",
    "| Category | Blocks | Runtime States |",
    "|---|---:|---:|"
  ];

  const catOrder = [
    "A_FULL_CUBE", "B_INTERACT_CRATE", "C_SKY", "D_LIGHT_NB", "D_LIGHT_DISP",
    "E_SLAB_SLOPE", "F_STAIRS", "F_NARROW_POLE", "F_DISPLAY_COLL", "G_NONCOLL", "H_MARKER"
  ];
  for (const cat of catOrder) {
    const s = categoryStats[cat] ?? { blocks: 0, states: 0 };
    mdLines.push(`| \`${cat}\` | ${s.blocks} | ${s.states} |`);
  }
  mdLines.push(`| **Total** | **${manifest.meta.blockCount}** | **${manifest.meta.runtimeStateCount}** |`);
  mdLines.push("");
  mdLines.push("## All 74 Registered Blocks");
  mdLines.push("");
  mdLines.push("| Block ID | Category | Carrier Type | Collider | States | Sound Group | `mc_Entity` | PBR | Notes |");
  mdLines.push("|---|---|---|---|---:|---|---:|---|---|");

  for (const id of sortedIds) {
    const b = blocksOut[`spb-revamped:${id}`];
    const mcVals = [...new Set(b.states.map((s) => s.mcEntity))];
    const mcStr = mcVals.length === 0 ? "—" : mcVals.join("/");
    const pbrStr = b.pbr.enabled
      ? `H:${b.pbr.enableHeight ? b.pbr.depthMult : "off"} z:${b.pbr.zoom} ${b.pbr.resolution}px`
      : "—";
    const notes = [];
    if (b.narrowHalfWidth !== null) notes.push(`halfW=${b.narrowHalfWidth}`);
    if (id === "new_stairs" || id === "slope") notes.push("N↔S E↔W facing swap");
    if (b.shaderNote) notes.push(b.shaderNote);
    if (b.category === "D_LIGHT_DISP") notes.push("`LightLeaseRegistry`");
    if (id === "one_sided_shelf") notes.push("excludes `stuff=5`");
    if (id === "thin_fluorescent_light") notes.push("12 horiz × lit/unlit");
    if (id === "drawing_marker") notes.push("worldgen only");
    mdLines.push(`| \`${id}\` | \`${b.category}\` | \`${b.carrierType}\` | \`${b.collider}\` | ${b.runtimeStateCount} | \`${b.soundGroup}\` | ${mcStr} | ${pbrStr} | ${notes.join("; ")} |`);
  }

  mdLines.push("");
  mdLines.push("## Upstream Discrepancies & Notes");
  mdLines.push("");
  for (const d of discrepancies) {
    mdLines.push(`- ${d}`);
  }
  mdLines.push("- `dirt`: PBR registration is commented out in `SPBRevampedClient.java:187`; kept disabled.");
  mdLines.push("- `new_stairs` (`NewStairs.java:56-68`) & `slope` (`PoolTileSlopeBlock.java:29-116`): `carrierProps.facing` applies exact N↔S and E↔W swap while preserving upstream `yRot`/`xRot` from the original facing.");
  mdLines.push(`- Excluded orphan blockstates (not registered in \`ModBlocks.java\`): ${excludedOrphans.map((o) => `\`${o}.json\``).join(", ")}.`);
  mdLines.push("");

  fs.mkdirSync(path.dirname(OUT_FIDELITY_MD), { recursive: true });
  fs.writeFileSync(OUT_FIDELITY_MD, mdLines.join("\n"), "utf8");

  console.log(
    `Generated carrier-manifest.json & docs/carrier-fidelity.md: ` +
    `${manifest.meta.blockCount} blocks, ${manifest.meta.runtimeStateCount} runtime states, ` +
    `${manifest.meta.noteBlockStateCount} note_block states (0 forbidden instruments), ` +
    `${manifest.meta.itemEntryCount} items (4 handheld + 30 smiler + ${manifest.meta.propModelCount} prop models, max CMD ${1199 + manifest.meta.propModelCount}).`
  );
}

main();
