import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import { fileURLToPath } from "node:url";
import archiver from "archiver";
import { packPbr, decodePng, encodeRgbaPng } from "./pack-pbr.mjs";
import { getOggDuration } from "./ogg-duration.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");

const UPSTREAM_RES = path.join(REPO_ROOT, "upstream", "src", "main", "resources", "assets", "spb-revamped");
const UPSTREAM_GEN = path.join(REPO_ROOT, "upstream", "src", "main", "generated", "assets", "spb-revamped");
const BUILD_DIR = path.join(__dirname, "build");
const BUILT_TEXTURES_DIR = path.join(BUILD_DIR, "textures", "theback");
const MANIFEST_PATH = path.join(__dirname, "carrier-manifest.json");
const SOUND_DURATIONS_PATH = path.join(__dirname, "sound-durations.json");
const CHECKSUMS_PATH = path.join(BUILD_DIR, "checksums.json");
const STEP_MUTE_MAP_PATH = path.join(REPO_ROOT, "docs", "step-sound-mute-map.json");

const MAX_ZIP_BYTES = 150 * 1024 * 1024;

const PBR_REWRITE_MAP = new Map([
  ["spb-revamped:block/pbr/bricks/bricks_color", "theback:block/bricks"],
  ["spb-revamped:block/pbr/carpet/carpet_color", "theback:block/carpet"],
  ["spb-revamped:block/pbr/ceiling_tile/ceiling_tile_color", "theback:block/ceiling_tile"],
  ["spb-revamped:block/pbr/ceiling_tile_glitched/ceiling_tile_glitched_color", "theback:block/ceiling_tile_glitched"],
  ["spb-revamped:block/pbr/chain_fence/chain_fence_color", "theback:block/chain_fence"],
  ["spb-revamped:block/pbr/concrete/concrete_color", "theback:block/concrete"],
  ["spb-revamped:block/pbr/crate/crate_color", "theback:block/crate"],
  ["spb-revamped:block/pbr/floor_tiling/floor_tiling_color", "theback:block/floor_tiling"],
  ["spb-revamped:block/pbr/pavement/pavement_color", "theback:block/pavement"],
  ["spb-revamped:block/pbr/road/road_color", "theback:block/road"],
  ["spb-revamped:block/dirt_color", "theback:block/dirt"]
]);

const STANDARD_INSTRUMENTS_1_21 = [
  "harp",
  "basedrum",
  "snare",
  "hat",
  "bass",
  "flute",
  "bell",
  "guitar",
  "chime",
  "xylophone",
  "iron_xylophone",
  "cow_bell",
  "didgeridoo",
  "bit",
  "banjo",
  "pling",
  "zombie",
  "skeleton",
  "creeper",
  "dragon",
  "wither_skeleton",
  "piglin",
  "custom_head"
];

const TRUMPET_INSTRUMENTS_26_1 = [
  "trumpet",
  "trumpet_exposed",
  "trumpet_weathered",
  "trumpet_oxidized"
];

const STAIR_SHAPES = ["straight", "inner_left", "inner_right", "outer_left", "outer_right"];

const LEGACY_ITEM_META = {
  CARROT_ON_A_STICK: {
    file: "carrot_on_a_stick",
    parent: "minecraft:item/handheld_rod",
    texture: "minecraft:item/carrot_on_a_stick"
  },
  WARPED_FUNGUS_ON_A_STICK: {
    file: "warped_fungus_on_a_stick",
    parent: "minecraft:item/handheld_rod",
    texture: "minecraft:item/warped_fungus_on_a_stick"
  },
  PAPER: {
    file: "paper",
    parent: "minecraft:item/generated",
    texture: "minecraft:item/paper"
  },
  MUSHROOM_STEW: {
    file: "mushroom_stew",
    parent: "minecraft:item/generated",
    texture: "minecraft:item/mushroom_stew"
  },
  COOKED_BEEF: {
    file: "cooked_beef",
    parent: "minecraft:item/generated",
    texture: "minecraft:item/cooked_beef"
  }
};

function walkFiles(dir, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walkFiles(full, out);
    else out.push(full);
  }
  return out;
}

function deterministicUuid(seed) {
  const hash = crypto.createHash("sha1").update(seed).digest();
  hash[6] = (hash[6] & 0x0f) | 0x50;
  hash[8] = (hash[8] & 0x3f) | 0x80;
  const hex = hash.subarray(0, 16).toString("hex");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`;
}

function jsonBuf(obj) {
  return Buffer.from(JSON.stringify(obj, null, 2) + "\n", "utf8");
}

function normalizeUvPair(a, b, { preserveSpanShift = false } = {}) {
  const min = Math.min(a, b);
  const max = Math.max(a, b);
  if (min >= 0 && max <= 16) return [a, b];
  const span = max - min;
  if (preserveSpanShift && span <= 16) {
    // Uniform tiling texture (metal3 on pipes): shift strictly into [0, 16] preserving exact texel span and flip orientation
    const shift = min < 0 ? -min : 16 - max;
    return [+(a + shift).toFixed(5), +(b + shift).toFixed(5)];
  }
  let x = a;
  let y = b;
  if (min >= 16 || max <= 0) {
    // Whole-tile overflow (e.g. slope_texture): wrap by whole 16-unit tiles so faces land on exact tiled texels
    const shift = -16 * Math.floor(min / 16);
    x += shift;
    y += shift;
  }
  // Clamp boundary-straddling UVs (e.g. stuff1 sprite atlas, thin_pipe_corner) strictly into [0, 16]
  x = Math.max(0, Math.min(16, x));
  y = Math.max(0, Math.min(16, y));
  return [+x.toFixed(5), +y.toFixed(5)];
}

function rewriteModelObject(obj, relPath) {
  const clone = structuredClone(obj);
  if (typeof clone.parent === "string") {
    clone.parent = clone.parent.replace(/^spb-revamped:/, "theback:");
  }
  if (clone.textures && typeof clone.textures === "object") {
    if (relPath === "block/pillar.json") {
      for (const k of Object.keys(clone.textures)) {
        clone.textures[k] = "theback:block/pillar";
      }
    } else if (relPath === "block/emergency_light.json") {
      for (const k of Object.keys(clone.textures)) {
        clone.textures[k] = "theback:block/emergency_light_red";
      }
    } else if (relPath === "block/emergency_light_white.json") {
      for (const k of Object.keys(clone.textures)) {
        clone.textures[k] = "theback:block/emergency_light_white";
      }
    } else {
      for (const [k, v] of Object.entries(clone.textures)) {
        if (typeof v !== "string") continue;
        const pbrMapped = PBR_REWRITE_MAP.get(v) ?? v;
        clone.textures[k] = pbrMapped.replace(/^spb-revamped:/, "theback:");
      }
    }
  }
  if (Array.isArray(clone.elements)) {
    for (const el of clone.elements) {
      if (!el?.faces || typeof el.faces !== "object") continue;
      for (const face of Object.values(el.faces)) {
        if (!Array.isArray(face?.uv) || face.uv.length !== 4) continue;
        const texKey = typeof face.texture === "string" ? face.texture.replace(/^#/, "") : "";
        const resolvedTex = clone.textures?.[texKey] ?? "";
        const preserveSpanShift = resolvedTex === "theback:block/metal3";
        const [u1, u2] = normalizeUvPair(face.uv[0], face.uv[2], { preserveSpanShift });
        const [v1, v2] = normalizeUvPair(face.uv[1], face.uv[3], { preserveSpanShift });
        face.uv = [u1, v1, u2, v2];
      }
    }
  }
  return clone;
}

/**
 * Smooth 16-face regular hexadecagon cylinder (6px diameter, centered at x=8, z=8, y=0..16)
 * using ONLY Legacy-safe element rotation angles {-45, -22.5, 0, 22.5, 45} on axis "y".
 * Compatible with every Minecraft client from 1.21.0 through 26.x.
 */
function buildPowerPoleCylinderModel() {
  const radius = 3.0;
  const apothem = radius * Math.cos(Math.PI / 16); // ~2.9424
  const halfChord = radius * Math.tan(Math.PI / 16); // ~0.5968 (watertight corners)
  const elements = [];

  const nsAngles = [-45, -22.5, 0, 22.5, 45];
  nsAngles.forEach((angle, idx) => {
    const u0 = +(idx * (16 / 8)).toFixed(3);
    const u1 = +((idx + 1) * (16 / 8)).toFixed(3);
    const x0 = +(8 - halfChord).toFixed(4);
    const x1 = +(8 + halfChord).toFixed(4);
    const z0 = +(8 - apothem).toFixed(4);
    const z1 = +(8 + apothem).toFixed(4);
    elements.push({
      from: [x0, 0, z0],
      to: [x1, 16, z1],
      rotation: { angle, axis: "y", origin: [8, 8, 8] },
      faces: {
        north: { uv: [u0, 0, u1, 16], texture: "#0" },
        south: { uv: [u0, 0, u1, 16], texture: "#0" },
        up: { uv: [x0, z0, x1, z1], texture: "#0", cullface: "up" },
        down: { uv: [x0, z0, x1, z1], texture: "#0", cullface: "down" }
      }
    });
  });

  const ewAngles = [-22.5, 0, 22.5];
  ewAngles.forEach((angle, idx) => {
    const u0 = +((idx + 5) * (16 / 8)).toFixed(3);
    const u1 = +((idx + 6) * (16 / 8)).toFixed(3);
    const x0 = +(8 - apothem).toFixed(4);
    const x1 = +(8 + apothem).toFixed(4);
    const z0 = +(8 - halfChord).toFixed(4);
    const z1 = +(8 + halfChord).toFixed(4);
    elements.push({
      from: [x0, 0, z0],
      to: [x1, 16, z1],
      rotation: { angle, axis: "y", origin: [8, 8, 8] },
      faces: {
        east: { uv: [u0, 0, u1, 16], texture: "#0" },
        west: { uv: [u0, 0, u1, 16], texture: "#0" },
        up: { uv: [x0, z0, x1, z1], texture: "#0", cullface: "up" },
        down: { uv: [x0, z0, x1, z1], texture: "#0", cullface: "down" }
      }
    });
  });

  return {
    credit: "TheBack procedural 16-face Legacy-safe power pole cylinder",
    textures: {
      "0": "theback:block/power_pole_texture",
      particle: "theback:block/power_pole_texture"
    },
    elements
  };
}

function makeSolidPng(w, h, r, g, b, a) {
  const data = Buffer.alloc(w * h * 4);
  for (let i = 0; i < w * h; i++) {
    data[i * 4] = r;
    data[i * 4 + 1] = g;
    data[i * 4 + 2] = b;
    data[i * 4 + 3] = a;
  }
  return encodeRgbaPng(w, h, data);
}

/**
 * Generates crisp 16x16 pixel-art flashlight item icon.
 */
function makeFlashlightPng(isOn) {
  const size = 16;
  const data = Buffer.alloc(size * size * 4);
  const setPx = (x, y, r, g, b, a = 255) => {
    if (x < 0 || x >= size || y < 0 || y >= size) return;
    const i = (y * size + x) * 4;
    data[i] = r;
    data[i + 1] = g;
    data[i + 2] = b;
    data[i + 3] = a;
  };
  // Diagonal dark-metal flashlight body from bottom-left to top-right
  for (let t = 2; t <= 11; t++) {
    const x = t;
    const y = 15 - t;
    const isHead = t >= 9;
    if (isHead) {
      for (let dx = -1; dx <= 1; dx++) {
        for (let dy = -1; dy <= 1; dy++) {
          if (Math.abs(dx) + Math.abs(dy) <= 1) {
            setPx(x + dx, y + dy, 92, 98, 108);
          }
        }
      }
      setPx(x, y, 128, 134, 145);
    } else {
      setPx(x, y, 52, 56, 62);
      setPx(x - 1, y, 36, 40, 46);
      setPx(x, y + 1, 78, 84, 92);
    }
  }
  // Power switch accent
  setPx(7, 8, isOn ? 235 : 140, isOn ? 195 : 55, isOn ? 65 : 55);
  // Lens pixels
  if (isOn) {
    setPx(11, 3, 255, 252, 220);
    setPx(12, 4, 255, 248, 200);
    setPx(12, 3, 255, 255, 240);
    setPx(13, 2, 255, 245, 190, 180);
    setPx(13, 3, 255, 245, 190, 140);
    setPx(12, 2, 255, 245, 190, 140);
  } else {
    setPx(11, 3, 125, 135, 150);
    setPx(12, 4, 105, 115, 130);
    setPx(12, 3, 145, 155, 170);
  }
  return encodeRgbaPng(size, size, data);
}

/**
 * Crops [srcX..srcX+srcW, srcY..srcY+srcH] from RGBA image and bilinearly resizes to dstSize x dstSize.
 */
function cropAndResizeRgba(src, srcX, srcY, srcW, srcH, dstSize) {
  const out = Buffer.alloc(dstSize * dstSize * 4);
  for (let dy = 0; dy < dstSize; dy++) {
    const sy = srcY + ((dy + 0.5) * srcH) / dstSize - 0.5;
    const y0 = Math.max(srcY, Math.min(srcY + srcH - 1, Math.floor(sy)));
    const y1 = Math.max(srcY, Math.min(srcY + srcH - 1, y0 + 1));
    const fy = Math.max(0, Math.min(1, sy - y0));

    for (let dx = 0; dx < dstSize; dx++) {
      const sx = srcX + ((dx + 0.5) * srcW) / dstSize - 0.5;
      const x0 = Math.max(srcX, Math.min(srcX + srcW - 1, Math.floor(sx)));
      const x1 = Math.max(srcX, Math.min(srcX + srcW - 1, x0 + 1));
      const fx = Math.max(0, Math.min(1, sx - x0));

      const i00 = (y0 * src.width + x0) * 4;
      const i10 = (y0 * src.width + x1) * 4;
      const i01 = (y1 * src.width + x0) * 4;
      const i11 = (y1 * src.width + x1) * 4;

      const w00 = (1 - fx) * (1 - fy);
      const w10 = fx * (1 - fy);
      const w01 = (1 - fx) * fy;
      const w11 = fx * fy;

      const di = (dy * dstSize + dx) * 4;
      for (let c = 0; c < 4; c++) {
        out[di + c] = Math.round(
          src.data[i00 + c] * w00 +
            src.data[i10 + c] * w10 +
            src.data[i01 + c] * w01 +
            src.data[i11 + c] * w11
        );
      }
    }
  }
  return out;
}

function buildSmilerAssets(commonBuffers) {
  const variantFiles = [
    { v: 1, file: "smiler1.png" },
    { v: 2, file: "smiler2.png" },
    { v: 3, file: "smiler.png" }
  ];
  const dstSize = 256;

  for (const { v, file } of variantFiles) {
    const srcPath = path.join(BUILT_TEXTURES_DIR, "entity", "smiler", file);
    const decoded = decodePng(fs.readFileSync(srcPath), srcPath);
    // Exact SmilerModel.java:22 crop: uv(1,0) size (44,44) on 96x96 sheet -> x=16..720, y=0..704 on 1536x1536
    const cropX = Math.round((1 / 96) * decoded.width);
    const cropY = 0;
    const cropW = Math.round((44 / 96) * decoded.width);
    const cropH = Math.round((44 / 96) * decoded.height);
    const base = cropAndResizeRgba(decoded, cropX, cropY, cropW, cropH, dstSize);

    for (let f = 1; f <= 10; f++) {
      const ff = String(f).padStart(2, "0");
      const alphaFactor = f / 10;
      const diff = Buffer.alloc(dstSize * dstSize * 4);
      const spec = Buffer.alloc(dstSize * dstSize * 4);

      for (let i = 0; i < dstSize * dstSize; i++) {
        const idx = i * 4;
        const a = Math.round(base[idx + 3] * alphaFactor);
        diff[idx] = base[idx];
        diff[idx + 1] = base[idx + 1];
        diff[idx + 2] = base[idx + 2];
        diff[idx + 3] = a;

        // LabPBR 1.3 emissive: A=254 on visible smile pixels, A=255 (disabled) on transparent pixels
        spec[idx] = 0;
        spec[idx + 1] = 0;
        spec[idx + 2] = 0;
        spec[idx + 3] = a > 0 ? 254 : 255;
      }

      commonBuffers.set(`assets/theback/textures/item/smiler_${v}_a${ff}.png`, encodeRgbaPng(dstSize, dstSize, diff));
      commonBuffers.set(`assets/theback/textures/item/smiler_${v}_a${ff}_s.png`, encodeRgbaPng(dstSize, dstSize, spec));
      commonBuffers.set(
        `assets/theback/models/item/smiler_${v}_a${ff}.json`,
        jsonBuf({
          parent: "minecraft:item/generated",
          textures: {
            layer0: `theback:item/smiler_${v}_a${ff}`
          }
        })
      );
    }
  }
}

function buildFontAssets(commonBuffers, commonFiles) {
  // Opaque 64x16 (4:1 wide) black screen overlay (\uE000) to cover 16:9 and 21:9 screens edge-to-edge
  commonBuffers.set("assets/theback/textures/font/black_screen.png", makeSolidPng(64, 16, 0, 0, 0, 255));

  // Shader overlay textures (\uE001..\uE003)
  for (const name of ["you_cant_escape.png", "creepy_face1.png", "creepy_face2.png"]) {
    const src = path.join(UPSTREAM_RES, "textures", "shaders", name);
    commonFiles.set(`assets/theback/textures/font/${name}`, src);
  }

  // Composite 17 stamina gauge frames (stamina_00..stamina_16, 11x16 px each)
  const staminaPath = path.join(UPSTREAM_RES, "textures", "gui", "stamina.png");
  const stamina = decodePng(fs.readFileSync(staminaPath), staminaPath);
  const w = 11;
  const h = 16;

  for (let f = 0; f <= 16; f++) {
    const ff = String(f).padStart(2, "0");
    const frame = Buffer.alloc(w * h * 4);
    for (let y = 0; y < h; y++) {
      const srcOffsetX = y >= h - f ? 0 : 12; // left full bolt x=0..10, right empty bolt x=12..22
      for (let x = 0; x < w; x++) {
        const si = (y * stamina.width + (srcOffsetX + x)) * 4;
        const di = (y * w + x) * 4;
        frame[di] = stamina.data[si];
        frame[di + 1] = stamina.data[si + 1];
        frame[di + 2] = stamina.data[si + 2];
        frame[di + 3] = stamina.data[si + 3];
      }
    }
    commonBuffers.set(`assets/theback/textures/font/stamina_${ff}.png`, encodeRgbaPng(w, h, frame));
  }

  const providers = [
    { type: "bitmap", file: "theback:font/black_screen.png", ascent: 120, height: 256, chars: ["\uE000"] },
    { type: "bitmap", file: "theback:font/you_cant_escape.png", ascent: 120, height: 256, chars: ["\uE001"] },
    { type: "bitmap", file: "theback:font/creepy_face1.png", ascent: 120, height: 256, chars: ["\uE002"] },
    { type: "bitmap", file: "theback:font/creepy_face2.png", ascent: 120, height: 256, chars: ["\uE003"] }
  ];
  for (let f = 0; f <= 16; f++) {
    const ff = String(f).padStart(2, "0");
    providers.push({
      type: "bitmap",
      file: `theback:font/stamina_${ff}.png`,
      ascent: 12,
      height: 16,
      chars: [String.fromCodePoint(0xe010 + f)]
    });
  }
  commonBuffers.set("assets/theback/font/overlays.json", jsonBuf({ providers }));
}

function buildNoteBlockState(allocatedMap, instruments) {
  const variants = {};
  for (const inst of instruments) {
    for (let note = 0; note <= 24; note++) {
      for (const powered of ["false", "true"]) {
        const key = `instrument=${inst},note=${note},powered=${powered}`;
        variants[key] = { model: allocatedMap.get(key) ?? "minecraft:block/note_block" };
      }
    }
  }
  return { variants };
}

function buildBlockstates(manifest) {
  const allocated = new Map();
  for (const blk of Object.values(manifest.blocks)) {
    for (const st of blk.states) {
      if (st.carrierBlock === "minecraft:note_block") {
        const key = `instrument=${st.carrierProps.instrument},note=${st.carrierProps.note},powered=${st.carrierProps.powered}`;
        allocated.set(key, st.model);
      }
    }
  }
  if (allocated.size !== 28) {
    throw new Error(`Expected exactly 28 note_block allocations, got ${allocated.size}`);
  }

  const noteBlock121 = buildNoteBlockState(allocated, STANDARD_INSTRUMENTS_1_21);
  const noteBlock261 = buildNoteBlockState(allocated, [...STANDARD_INSTRUMENTS_1_21, ...TRUMPET_INSTRUMENTS_26_1]);

  const tintedGlass = {
    variants: {
      "": { model: "theback:block/pool_sky" }
    }
  };

  const slabVariants = {};
  for (const st of manifest.blocks["spb-revamped:concrete9slab"].states) {
    slabVariants[`type=${st.carrierProps.type}`] = { model: st.model };
  }
  const slab = { variants: slabVariants };

  const slopeVariants = {};
  for (const st of manifest.blocks["spb-revamped:slope"].states) {
    for (const shape of STAIR_SHAPES) {
      const key = `facing=${st.carrierProps.facing},half=${st.carrierProps.half},shape=${shape}`;
      const entry = { model: st.model };
      if (st.xRot) entry.x = st.xRot;
      if (st.yRot) entry.y = st.yRot;
      slopeVariants[key] = entry;
    }
  }

  const newStairsVariants = {};
  for (const st of manifest.blocks["spb-revamped:new_stairs"].states) {
    for (const half of ["bottom", "top"]) {
      for (const shape of STAIR_SHAPES) {
        const key = `facing=${st.carrierProps.facing},half=${half},shape=${shape}`;
        const entry = { model: st.model };
        if (st.xRot) entry.x = st.xRot;
        if (st.yRot) entry.y = st.yRot;
        newStairsVariants[key] = entry;
      }
    }
  }

  return {
    noteBlock121,
    noteBlock261,
    tintedGlass,
    slab,
    slope: { variants: slopeVariants },
    newStairs: { variants: newStairsVariants }
  };
}

function buildAudio(commonBuffers, commonFiles) {
  const upstreamSoundsPath = path.join(UPSTREAM_RES, "sounds.json");
  const upstreamSounds = JSON.parse(fs.readFileSync(upstreamSoundsPath, "utf8"));
  const stepMuteMap = JSON.parse(fs.readFileSync(STEP_MUTE_MAP_PATH, "utf8"));

  // Validate mute/replay invariants against docs/step-sound-mute-map.json
  const distinctEvents = new Set(Object.values(stepMuteMap));
  const stepEvents = [...distinctEvents].filter((e) => e.startsWith("minecraft:block.") && e.endsWith(".step"));
  if (stepEvents.length !== 109) {
    throw new Error(`Expected 109 block.*.step events in step-sound-mute-map.json, got ${stepEvents.length}`);
  }

  const soundsDir = path.join(UPSTREAM_RES, "sounds");
  const allOggRel = walkFiles(soundsDir)
    .filter((f) => f.endsWith(".ogg"))
    .map((f) => path.relative(soundsDir, f).replace(/\\/g, "/").replace(/\.ogg$/, ""))
    .sort();

  const referencedOggs = new Set();
  const rewrittenSounds = {};
  const eventDurations = {};
  const soundDurations = {};

  for (const [key, def] of Object.entries(upstreamSounds)) {
    const counts = new Map();
    const order = [];
    for (const raw of def.sounds) {
      const name = (typeof raw === "string" ? raw : raw.name).replace(/^spb-revamped:/, "");
      referencedOggs.add(name);
      if (!counts.has(name)) {
        counts.set(name, 0);
        order.push(name);
      }
      counts.set(name, counts.get(name) + 1);
    }

    // Deduplicate repeated entries cleanly using weight (light_blink8 x3 -> weight: 3)
    const entries = order.map((name) => {
      const weight = counts.get(name);
      const target = `theback:${name}`;
      return weight > 1 ? { name: target, weight } : target;
    });
    rewrittenSounds[key] = { ...def, sounds: entries };
  }

  const unreferencedFiles = allOggRel.filter((rel) => !referencedOggs.has(rel));

  for (const rel of [...referencedOggs].sort()) {
    const fullPath = path.join(soundsDir, `${rel}.ogg`);
    if (!fs.existsSync(fullPath)) {
      throw new Error(`Missing referenced Ogg file: ${fullPath}`);
    }
    commonFiles.set(`assets/theback/sounds/${rel}.ogg`, fullPath);
    soundDurations[rel] = getOggDuration(fullPath);
  }

  for (const [key, def] of Object.entries(upstreamSounds)) {
    const uniqueNames = [
      ...new Set(def.sounds.map((s) => (typeof s === "string" ? s : s.name).replace(/^spb-revamped:/, "")))
    ];
    const durs = uniqueNames.map((n) => soundDurations[n].durationMs);
    eventDurations[key] = {
      durationMs: Math.max(...durs),
      minDurationMs: Math.min(...durs),
      maxDurationMs: Math.max(...durs),
      sounds: uniqueNames
    };
  }

  // Add unmuted non-Backrooms replay events matching exact vanilla 1.21.11 files
  rewrittenSounds.vanilla_wood_step = {
    sounds: [
      "minecraft:step/wood1",
      "minecraft:step/wood2",
      "minecraft:step/wood3",
      "minecraft:step/wood4",
      "minecraft:step/wood5",
      "minecraft:step/wood6"
    ]
  };
  rewrittenSounds.vanilla_copper_step = {
    sounds: [
      "minecraft:block/copper/step1",
      "minecraft:block/copper/step2",
      "minecraft:block/copper/step3",
      "minecraft:block/copper/step4",
      "minecraft:block/copper/step5",
      "minecraft:block/copper/step6"
    ]
  };
  rewrittenSounds.vanilla_stone_step = {
    sounds: [
      "minecraft:step/stone1",
      "minecraft:step/stone2",
      "minecraft:step/stone3",
      "minecraft:step/stone4",
      "minecraft:step/stone5",
      "minecraft:step/stone6"
    ]
  };

  commonBuffers.set("assets/theback/sounds.json", jsonBuf(rewrittenSounds));

  // Mute EXACTLY AND ONLY block.wood.step and block.copper.step
  commonBuffers.set(
    "assets/minecraft/sounds.json",
    jsonBuf({
      "block.wood.step": {
        replace: true,
        sounds: [{ name: "theback:silence", volume: 0.0 }]
      },
      "block.copper.step": {
        replace: true,
        sounds: [{ name: "theback:silence", volume: 0.0 }]
      }
    })
  );

  const durationsDoc = {
    schemaVersion: 1,
    totalUpstreamOggFiles: allOggRel.length,
    referencedOggFiles: referencedOggs.size,
    unreferencedFiles,
    events: eventDurations,
    sounds: soundDurations
  };
  fs.writeFileSync(SOUND_DURATIONS_PATH, JSON.stringify(durationsDoc, null, 2) + "\n", "utf8");
  return durationsDoc;
}

function buildLang(commonBuffers) {
  const raw = JSON.parse(fs.readFileSync(path.join(UPSTREAM_RES, "lang", "en_us.json"), "utf8"));
  const remapped = {};
  for (const [k, v] of Object.entries(raw)) {
    const nk = k.replaceAll("spb-revamped", "theback").replaceAll("spbrevamped", "theback");
    remapped[nk] = v;
  }
  commonBuffers.set("assets/theback/lang/en_us.json", jsonBuf(remapped));
}

function buildModels(manifest, commonBuffers) {
  const referencedItemModels = new Set(
    Object.values(manifest.items)
      .map((entry) => entry.model)
      .filter((m) => typeof m === "string" && m.startsWith("theback:item/"))
      .map((m) => `${m.slice("theback:".length)}.json`)
  );

  const models = new Map();
  const loadDir = (baseDir) => {
    const modelsRoot = path.join(baseDir, "models");
    for (const full of walkFiles(modelsRoot)) {
      if (!full.endsWith(".json")) continue;
      const rel = path.relative(modelsRoot, full).replace(/\\/g, "/");
      if (rel === "block/pallet.json") continue; // Skip broken unreferenced orphan
      if (rel.startsWith("item/") && !referencedItemModels.has(rel)) continue; // Skip broken/orphan/unused upstream item wrappers
      models.set(rel, JSON.parse(fs.readFileSync(full, "utf8")));
    }
  };
  // Generated first, hand-authored resources override if both exist
  loadDir(UPSTREAM_GEN);
  loadDir(UPSTREAM_RES);

  const rewrittenModels = new Map();
  for (const [rel, rawObj] of models.entries()) {
    rewrittenModels.set(rel, rewriteModelObject(rawObj, rel));
  }

  // Replace power_pole with smooth Legacy-safe 16-face cylinder
  rewrittenModels.set("block/power_pole.json", buildPowerPoleCylinderModel());

  // Fix tiny_fluorescent_light vertical bounds to ceiling mount (y=14..16),
  // matching TinyFluorescentLightBlock.java:24 and TinyFluorescentLightBlockEntityRenderer.java:60-65
  const tinyFluorModel = rewrittenModels.get("block/tiny_fluorescent_light.json");
  if (tinyFluorModel?.elements?.[0]) {
    tinyFluorModel.elements[0].from = [6, 14, 6];
    tinyFluorModel.elements[0].to = [10, 16, 10];
  }

  // pool_sky inherits fluorescent_light
  rewrittenModels.set("block/pool_sky.json", {
    parent: "theback:block/fluorescent_light"
  });

  // Lit fluorescent variants referenced by carrier-manifest.json
  rewrittenModels.set("block/fluorescent_light_on.json", {
    parent: "minecraft:block/cube_all",
    textures: { all: "theback:block/fluorescent_light_on" }
  });
  for (const variant of ["thin_fluorescent_light", "tiny_fluorescent_light"]) {
    const base = structuredClone(rewrittenModels.get(`block/${variant}.json`));
    for (const k of Object.keys(base.textures || {})) {
      base.textures[k] = `theback:block/${variant}_on`;
    }
    rewrittenModels.set(`block/${variant}_on.json`, base);
  }

  // Custom handheld flashlight textures (missing in upstream) & item models
  commonBuffers.set("assets/theback/textures/item/flashlight_off.png", makeFlashlightPng(false));
  commonBuffers.set("assets/theback/textures/item/flashlight_on.png", makeFlashlightPng(true));

  rewrittenModels.set("item/flashlight_off.json", {
    parent: "minecraft:item/handheld",
    textures: { layer0: "theback:item/flashlight_off" }
  });
  rewrittenModels.set("item/flashlight_on.json", {
    parent: "minecraft:item/handheld",
    textures: { layer0: "theback:item/flashlight_on" }
  });

  // Emit all 67 theback:prop/<id> models inheriting their exact block model
  const propToBlockModel = new Map();
  for (const blk of Object.values(manifest.blocks)) {
    for (const st of blk.states) {
      if (st.itemModel) {
        propToBlockModel.set(st.itemModel, st.model);
      }
    }
  }
  for (const [itemId, entry] of Object.entries(manifest.items)) {
    if (!itemId.startsWith("theback:prop/")) continue;
    const parent = propToBlockModel.get(entry.model);
    if (!parent) {
      throw new Error(`No block model mapping found for prop item '${itemId}'`);
    }
    const shortName = itemId.replace(/^theback:prop\//, "");
    rewrittenModels.set(`prop/${shortName}.json`, { parent });
  }

  // Validate zero leftover PBR/spb-revamped references
  for (const [rel, obj] of rewrittenModels.entries()) {
    if (typeof obj.parent === "string" && obj.parent.includes("spb-revamped:")) {
      throw new Error(`Unrewritten parent in model ${rel}: ${obj.parent}`);
    }
    for (const [k, v] of Object.entries(obj.textures || {})) {
      if (typeof v !== "string") continue;
      if (v.includes("block/pbr/") || v.includes("_color") || v.includes("spb-revamped:")) {
        throw new Error(`Forbidden texture ref in model ${rel} (${k}): ${v}`);
      }
    }
    commonBuffers.set(`assets/theback/models/${rel}`, jsonBuf(obj));
  }
}

export function writeZip(outPath, bufferEntries, fileEntries) {
  return new Promise((resolve, reject) => {
    const output = fs.createWriteStream(outPath);
    const archive = archiver("zip", { zlib: { level: 6 } });
    let failed = false;
    const fail = (err) => {
      if (failed) return;
      failed = true;
      archive.abort();
      output.destroy();
      reject(err);
    };

    output.on("close", () => {
      if (!failed) resolve(archive.pointer());
    });
    output.on("error", fail);
    archive.on("error", fail);
    archive.on("warning", fail);
    archive.pipe(output);

    for (const [name, buf] of [...bufferEntries.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
      archive.append(buf, { name });
    }
    for (const [name, filePath] of [...fileEntries.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
      archive.file(filePath, { name });
    }
    archive.finalize();
  });
}

function isBuiltTexturesStale() {
  if (!fs.existsSync(BUILT_TEXTURES_DIR)) return true;
  const outFiles = walkFiles(BUILT_TEXTURES_DIR);
  if (outFiles.length === 0) return true;
  let oldestOutMtime = Infinity;
  for (const f of outFiles) {
    const mtime = fs.statSync(f).mtimeMs;
    if (mtime < oldestOutMtime) oldestOutMtime = mtime;
  }
  const inputs = [
    path.join(__dirname, "pack-pbr.mjs"),
    path.join(REPO_ROOT, "docs", "phase-0-decisions.json"),
    ...walkFiles(path.join(UPSTREAM_RES, "textures"))
  ];
  for (const f of inputs) {
    if (fs.existsSync(f) && fs.statSync(f).mtimeMs > oldestOutMtime) {
      return true;
    }
  }
  return false;
}

async function main() {
  const skipPbr = process.argv.includes("--skip-pbr");
  if (!skipPbr && isBuiltTexturesStale()) {
    console.log("Built textures missing or stale; running pack-pbr.mjs...");
    packPbr({});
  }
  fs.mkdirSync(BUILD_DIR, { recursive: true });

  const manifest = JSON.parse(fs.readFileSync(MANIFEST_PATH, "utf8"));
  const commonBuffers = new Map();
  const commonFiles = new Map();

  // Copy all pre-packed PBR + standard textures from resourcepack/build/textures/theback/
  for (const full of walkFiles(BUILT_TEXTURES_DIR)) {
    const rel = path.relative(BUILT_TEXTURES_DIR, full).replace(/\\/g, "/");
    commonFiles.set(`assets/theback/textures/${rel}`, full);
  }

  // LabPBR 1.3 flag in ALL 3 zips (required by Iris 1.21.1 - 1.21.11+!)
  commonBuffers.set("assets/minecraft/optifine/texture.properties", Buffer.from("format=lab-pbr/1.3\n", "utf8"));

  // Build models, smiler billboards, font overlays, audio, lang, blockstates
  buildModels(manifest, commonBuffers);
  buildSmilerAssets(commonBuffers);
  buildFontAssets(commonBuffers, commonFiles);
  const durationsDoc = buildAudio(commonBuffers, commonFiles);
  buildLang(commonBuffers);

  const bs = buildBlockstates(manifest);
  commonBuffers.set("assets/minecraft/blockstates/note_block.json", jsonBuf(bs.noteBlock121));
  commonBuffers.set("assets/minecraft/blockstates/tinted_glass.json", jsonBuf(bs.tintedGlass));
  commonBuffers.set("assets/minecraft/blockstates/waxed_oxidized_cut_copper_slab.json", jsonBuf(bs.slab));
  commonBuffers.set("assets/minecraft/blockstates/waxed_weathered_cut_copper_stairs.json", jsonBuf(bs.slope));
  commonBuffers.set("assets/minecraft/blockstates/waxed_exposed_cut_copper_stairs.json", jsonBuf(bs.newStairs));

  // Modern 1.21.4+ item model definitions (zero collision with vanilla assets/minecraft/items/*)
  const modernItemDefs = new Map();
  for (const [itemId, entry] of Object.entries(manifest.items)) {
    const shortName = itemId.replace(/^theback:/, "");
    modernItemDefs.set(
      `assets/theback/items/${shortName}.json`,
      jsonBuf({
        model: {
          type: "minecraft:model",
          model: entry.model
        }
      })
    );
  }

  // Legacy 1.21.0-1.21.3 custom_model_data overrides (ascending, strictly < 50000)
  const legacyOverrides = new Map();
  for (const [mat, meta] of Object.entries(LEGACY_ITEM_META)) {
    const items = Object.values(manifest.items)
      .filter((it) => it.baseMaterial === mat)
      .sort((a, b) => a.legacyCmd - b.legacyCmd);
    const overrides = items.map((it) => {
      if (it.legacyCmd >= 50000) {
        throw new Error(`Legacy CMD ${it.legacyCmd} must be < 50000`);
      }
      return {
        predicate: { custom_model_data: it.legacyCmd },
        model: it.model
      };
    });
    legacyOverrides.set(
      `assets/minecraft/models/item/${meta.file}.json`,
      jsonBuf({
        parent: meta.parent,
        textures: { layer0: meta.texture },
        overrides
      })
    );
  }

  const attribution =
    "TheBack (GPL-3.0) | Assets adapted from SPB-Revamped by SpacePotato (SpacePotatoee), Herr Chaos, and MetaOne";

  const variants = [
    {
      key: "v1_21_9_plus",
      file: "TheBack-RP-v1_21_9_plus.zip",
      mcmeta: {
        pack: {
          description: attribution,
          min_format: [69, 0],
          max_format: [120, 0]
        },
        overlays: {
          entries: [
            {
              directory: "v26_1_plus",
              min_format: [84, 0],
              max_format: [120, 0]
            }
          ]
        }
      },
      extraBuffers: new Map([
        ...modernItemDefs,
        ["v26_1_plus/assets/minecraft/blockstates/note_block.json", jsonBuf(bs.noteBlock261)]
      ])
    },
    {
      key: "v1_21_4_to_8",
      file: "TheBack-RP-v1_21_4_to_8.zip",
      mcmeta: {
        pack: {
          description: attribution,
          pack_format: 64,
          supported_formats: [46, 64]
        }
      },
      extraBuffers: modernItemDefs
    },
    {
      key: "Legacy",
      file: "TheBack-RP-Legacy.zip",
      mcmeta: {
        pack: {
          description: attribution,
          pack_format: 34,
          supported_formats: [34, 42]
        }
      },
      extraBuffers: legacyOverrides
    }
  ];

  const checksums = {};
  for (const variant of variants) {
    const outPath = path.join(BUILD_DIR, variant.file);
    const buffers = new Map(commonBuffers);
    buffers.set("pack.mcmeta", jsonBuf(variant.mcmeta));
    for (const [k, v] of variant.extraBuffers.entries()) {
      buffers.set(k, v);
    }

    await writeZip(outPath, buffers, commonFiles);
    const raw = fs.readFileSync(outPath);
    if (raw.length > MAX_ZIP_BYTES) {
      throw new Error(`${variant.file} exceeds 150 MB budget: ${raw.length} bytes`);
    }
    const sha1 = crypto.createHash("sha1").update(raw).digest("hex");
    checksums[variant.key] = {
      file: variant.file,
      sizeBytes: raw.length,
      sizeMB: +(raw.length / (1024 * 1024)).toFixed(2),
      sha1,
      uuid: deterministicUuid(`theback-rp:${variant.key}`)
    };
    console.log(
      `BUILT ${variant.key}: ${variant.file} (${raw.length} bytes / ${checksums[variant.key].sizeMB} MB) sha1=${sha1}`
    );
  }

  fs.writeFileSync(CHECKSUMS_PATH, JSON.stringify(checksums, null, 2) + "\n", "utf8");
  console.log(
    `AUDIO: ${durationsDoc.referencedOggFiles}/${durationsDoc.totalUpstreamOggFiles} referenced Oggs (${durationsDoc.unreferencedFiles.length} unreferenced skipped: ${durationsDoc.unreferencedFiles.join(", ")})`
  );
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().catch((err) => {
    console.error(err);
    process.exit(1);
  });
}
