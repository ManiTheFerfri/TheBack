import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");

const UPSTREAM_RES = path.join(REPO_ROOT, "upstream", "src", "main", "resources", "assets", "spb-revamped");
const GEO_DIR = path.join(UPSTREAM_RES, "geo", "entity");
const ANIM_DIR = path.join(UPSTREAM_RES, "animations", "entity");
const TEX_DIR = path.join(UPSTREAM_RES, "textures", "entity");
const BUILD_DIR = path.join(__dirname, "build");
const SOURCES_ZIP = path.join(BUILD_DIR, "TheBack-BetterModel-Sources.zip");

const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);

const SPIDER_LEG_BONES = new Set(
  Array.from({ length: 4 }, (_, l) =>
    Array.from({ length: 4 }, (_, s) => `seg${s + 1}_leg${l + 1}`)
  ).flat()
);

function deterministicUuid(seed) {
  const hex = crypto.createHash("sha256").update(seed).digest("hex");
  const variant = ((parseInt(hex[16], 16) & 0x3) | 0x8).toString(16);
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-4${hex.slice(13, 16)}-${variant}${hex.slice(17, 20)}-${hex.slice(20, 32)}`;
}

function hashSeed32(str) {
  return crypto.createHash("sha256").update(str).digest().readUInt32LE(0);
}

function createSeededRng(seedStr) {
  let state = hashSeed32(seedStr);
  return () => {
    state = (state + 0x6d2b79f5) >>> 0;
    let t = Math.imul(state ^ (state >>> 15), 1 | state);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function normZero(n) {
  return n === 0 ? 0 : n;
}

function roundNum(n, digits = 5) {
  const factor = 10 ** digits;
  const val = Math.round(n * factor) / factor;
  return Object.is(val, -0) ? 0 : val;
}

function clamp(v, min, max) {
  return Math.max(min, Math.min(max, v));
}

function readPngInfo(filePath) {
  const buf = fs.readFileSync(filePath);
  if (buf.length < 24 || !buf.subarray(0, 8).equals(PNG_SIGNATURE)) {
    throw new Error(`Invalid PNG file: ${filePath}`);
  }
  const ihdrType = buf.toString("ascii", 12, 16);
  if (ihdrType !== "IHDR") {
    throw new Error(`Missing IHDR chunk in PNG: ${filePath}`);
  }
  const width = buf.readUInt32BE(16);
  const height = buf.readUInt32BE(20);
  return { buf, width, height };
}

function makeTextureEntry({
  id,
  name,
  filePath,
  expectedWidth,
  expectedHeight,
  renderMode = "default",
  extraMeta = {}
}) {
  const { buf, width, height } = readPngInfo(filePath);
  if (width !== expectedWidth || height !== expectedHeight) {
    throw new Error(
      `Texture ${name} dimensions mismatch: got ${width}x${height}, expected ${expectedWidth}x${expectedHeight}`
    );
  }
  return {
    path: path.relative(REPO_ROOT, filePath).replace(/\\/g, "/"),
    name,
    folder: "",
    namespace: "theback_models",
    id: String(id),
    width,
    height,
    uv_width: width,
    uv_height: height,
    particle: false,
    layers_enabled: false,
    sync_to_project: "",
    render_mode: renderMode,
    "render-mode": renderMode,
    render_sides: "auto",
    frame_time: 1,
    frame_order_type: "loop",
    frame_order: "",
    frame_interpolate: false,
    visible: true,
    internal: true,
    saved: true,
    uuid: deterministicUuid(`tex:${name}`),
    source: `data:image/png;base64,${buf.toString("base64")}`,
    ...extraMeta
  };
}

function convertPerFaceUvs(uvObj, texIndex, texW, texH) {
  const faces = {};
  for (const faceName of ["north", "east", "south", "west", "up", "down"]) {
    const src = uvObj[faceName];
    if (!src) {
      faces[faceName] = { uv: [0, 0, 0, 0], texture: texIndex };
      continue;
    }
    const [u, v] = src.uv;
    const [uw, vh] = src.uv_size;
    const u1 = roundNum(clamp(u, 0, texW), 4);
    const v1 = roundNum(clamp(v, 0, texH), 4);
    const u2 = roundNum(clamp(u + uw, 0, texW), 4);
    const v2 = roundNum(clamp(v + vh, 0, texH), 4);
    // Blockbench v4.10.0 reverses up/down UV endpoints relative to Bedrock (bedrock.js:550-571).
    faces[faceName] = {
      uv: faceName === "up" || faceName === "down" ? [u2, v2, u1, v1] : [u1, v1, u2, v2],
      texture: texIndex
    };
  }
  return faces;
}

function convertBoxUvs(uvOrigin, size, mirror, texIndex, texW, texH) {
  const [u, v] = uvOrigin;
  const w = Math.floor(size[0]);
  const h = Math.floor(size[1]);
  const d = Math.floor(size[2]);

  const raw = {
    east: [u, v + d, u + d, v + d + h],
    north: [u + d, v + d, u + d + w, v + d + h],
    west: [u + d + w, v + d, u + d + w + d, v + d + h],
    south: [u + d + w + d, v + d, u + d + w + d + w, v + d + h],
    up: [u + d + w, v + d, u + d, v],
    down: [u + d + w + w, v, u + d + w, v + d]
  };

  if (mirror) {
    const oldEast = raw.east;
    raw.east = raw.west;
    raw.west = oldEast;
    for (const faceName of Object.keys(raw)) {
      const [u1, v1, u2, v2] = raw[faceName];
      raw[faceName] = [u2, v1, u1, v2];
    }
  }

  const faces = {};
  for (const faceName of ["north", "east", "south", "west", "up", "down"]) {
    const [u1, v1, u2, v2] = raw[faceName];
    faces[faceName] = {
      uv: [
        roundNum(clamp(u1, 0, texW), 4),
        roundNum(clamp(v1, 0, texH), 4),
        roundNum(clamp(u2, 0, texW), 4),
        roundNum(clamp(v2, 0, texH), 4)
      ],
      texture: texIndex
    };
  }
  return faces;
}

/**
 * Bake exact ±90° Y-axis cube rotations into mathematically identical axis-aligned cubes
 * with rotation [0, 0, 0] so BetterModel exports universally valid JSON for MC 1.21.0–26.x.
 */
function bakeExactQuarterTurnY(element) {
  const [rx, ry, rz] = element.rotation;
  if (rx !== 0 || rz !== 0 || (ry !== 90 && ry !== -90)) {
    return element;
  }
  const [ox, , oz] = element.origin;
  const sin = ry === 90 ? 1 : -1;
  // Blockbench/Minecraft right-handed Y-axis rotation: x' = dx*cos + dz*sin, z' = -dx*sin + dz*cos
  const rotateXZ = (x, z) => {
    const dx = x - ox;
    const dz = z - oz;
    return [ox + dz * sin, oz - dx * sin];
  };
  const corners = [
    rotateXZ(element.from[0], element.from[2]),
    rotateXZ(element.from[0], element.to[2]),
    rotateXZ(element.to[0], element.from[2]),
    rotateXZ(element.to[0], element.to[2])
  ];
  const xs = corners.map((c) => c[0]);
  const zs = corners.map((c) => c[1]);
  const newFrom = [roundNum(normZero(Math.min(...xs))), element.from[1], roundNum(normZero(Math.min(...zs)))];
  const newTo = [roundNum(normZero(Math.max(...xs))), element.to[1], roundNum(normZero(Math.max(...zs)))];

  const oldFaces = element.faces;
  const cloneFace = (f, rotDelta = 0) => {
    const next = { uv: [...f.uv], texture: f.texture };
    const baseRot = f.rotation ?? 0;
    const finalRot = (baseRot + rotDelta + 360) % 360;
    if (finalRot !== 0) next.rotation = finalRot;
    return next;
  };
  // rotY = +90°: (x,z) -> (z,-x) maps east->north, south->east, west->south, north->west
  //              up rotates 270° CW (90° CCW), down rotates 90° CW
  // rotY = -90°: inverse permutation and opposite up/down UV rotations
  const newFaces =
    ry === 90
      ? {
          north: cloneFace(oldFaces.east),
          east: cloneFace(oldFaces.south),
          south: cloneFace(oldFaces.west),
          west: cloneFace(oldFaces.north),
          up: cloneFace(oldFaces.up, 270),
          down: cloneFace(oldFaces.down, 90)
        }
      : {
          north: cloneFace(oldFaces.west),
          east: cloneFace(oldFaces.north),
          south: cloneFace(oldFaces.east),
          west: cloneFace(oldFaces.south),
          up: cloneFace(oldFaces.up, 90),
          down: cloneFace(oldFaces.down, 270)
        };

  const baked = {
    ...element,
    box_uv: false,
    from: newFrom,
    to: newTo,
    rotation: [0, 0, 0],
    faces: newFaces
  };
  delete baked.uv_offset;
  return baked;
}

function buildFromGeo({
  modelName,
  geoPath,
  textures,
  selectTextureForBone,
  emissiveBones = new Set(),
  animations = [],
  bakeQuarterTurnsY = false,
  metaExtra = {}
}) {
  const geoJson = JSON.parse(fs.readFileSync(geoPath, "utf8"));
  const geo = geoJson["minecraft:geometry"][0];
  const geoBones = geo.bones;

  const elements = [];
  const boneNodes = new Map();
  const boneUuidByName = new Map();

  for (const bone of geoBones) {
    const boneUuid = deterministicUuid(`${modelName}:bone:${bone.name}`);
    boneUuidByName.set(bone.name, boneUuid);
    const isEmissive = emissiveBones.has(bone.name);
    const bonePivot = bone.pivot ?? [0, 0, 0];
    const boneRot = bone.rotation ?? [0, 0, 0];
    const node = {
      name: bone.name,
      origin: [roundNum(normZero(-bonePivot[0])), roundNum(bonePivot[1]), roundNum(bonePivot[2])],
      rotation: [roundNum(normZero(-boneRot[0])), roundNum(normZero(-boneRot[1])), roundNum(normZero(boneRot[2]))],
      color: isEmissive ? 1 : 0,
      uuid: boneUuid,
      export: true,
      mirror_uv: false,
      isOpen: true,
      locked: false,
      visibility: true,
      autouv: 0,
      ...(isEmissive ? { emissive: true, fullbright: true, brightness: [15, 15] } : {}),
      children: []
    };
    boneNodes.set(bone.name, node);

    const texIndex = selectTextureForBone(bone.name);
    const tex = textures[texIndex];

    const cubes = bone.cubes ?? [];
    cubes.forEach((cube, idx) => {
      const [ox, oy, oz] = cube.origin;
      const [sx, sy, sz] = cube.size;
      const cubePivot = cube.pivot ? [...cube.pivot] : bone.pivot ? [...bone.pivot] : [0, 0, 0];
      const cubeRot = cube.rotation ? [...cube.rotation] : [0, 0, 0];
      const mirror = Boolean(cube.mirror);
      const isBoxUv = Array.isArray(cube.uv);
      const elUuid = deterministicUuid(`${modelName}:cube:${bone.name}:${idx}`);

      const faces = isBoxUv
        ? convertBoxUvs(cube.uv, cube.size, mirror, texIndex, tex.uv_width, tex.uv_height)
        : convertPerFaceUvs(cube.uv, texIndex, tex.uv_width, tex.uv_height);

      const element = {
        name: cubes.length === 1 ? bone.name : `${bone.name}_${idx}`,
        box_uv: isBoxUv,
        rescale: false,
        locked: false,
        light_emission: isEmissive ? 15 : 0,
        render_order: "default",
        allow_mirror_modeling: true,
        from: [roundNum(normZero(-(ox + sx))), roundNum(oy), roundNum(oz)],
        to: [roundNum(normZero(-ox)), roundNum(oy + sy), roundNum(oz + sz)],
        autouv: 0,
        color: isEmissive ? 1 : 0,
        inflate: cube.inflate ?? 0,
        origin: [roundNum(normZero(-cubePivot[0])), roundNum(cubePivot[1]), roundNum(cubePivot[2])],
        rotation: [roundNum(normZero(-cubeRot[0])), roundNum(normZero(-cubeRot[1])), roundNum(normZero(cubeRot[2]))],
        ...(isBoxUv ? { uv_offset: [...cube.uv] } : {}),
        ...(mirror ? { mirror_uv: true } : {}),
        ...(isEmissive ? { emissive: true, fullbright: true, brightness: [15, 15] } : {}),
        faces,
        type: "cube",
        uuid: elUuid
      };
      elements.push(bakeQuarterTurnsY ? bakeExactQuarterTurnY(element) : element);
      node.children.push(elUuid);
    });
  }

  const outliner = [];
  for (const bone of geoBones) {
    const node = boneNodes.get(bone.name);
    if (bone.parent && boneNodes.has(bone.parent)) {
      boneNodes.get(bone.parent).children.push(node);
    } else {
      outliner.push(node);
    }
  }

  // Max resolution reported as project default; each texture keeps its own exact uv_width/uv_height.
  const maxW = Math.max(...textures.map((t) => t.uv_width));
  const maxH = Math.max(...textures.map((t) => t.uv_height));

  return {
    meta: {
      format_version: "4.10",
      model_format: "free",
      box_uv: false,
      ...metaExtra
    },
    name: modelName,
    model_identifier: modelName,
    visible_box: [
      geo.description.visible_bounds_width ?? 4,
      geo.description.visible_bounds_height ?? 4,
      (geo.description.visible_bounds_offset ?? [0, 0, 0])[1] ?? 0
    ],
    variable_placeholders: "",
    variable_placeholder_buttons: [],
    timeline_setups: [],
    unhandled_root_fields: {},
    resolution: {
      width: maxW,
      height: maxH
    },
    elements,
    outliner,
    textures,
    animations: animations.map((fn) => fn(boneUuidByName)),
    boneCount: geoBones.length
  };
}

function makeKeyframe(seed, channel, time, vec) {
  return {
    channel,
    data_points: [
      {
        x: roundNum(vec[0], 5),
        y: roundNum(vec[1], 5),
        z: roundNum(vec[2], 5)
      }
    ],
    uuid: deterministicUuid(`${seed}:${channel}:${time.toFixed(4)}`),
    time: roundNum(time, 4),
    color: -1,
    interpolation: "linear"
  };
}

/**
 * Bake upstream skinwalker.animation.json "transition" (0..11.0s = 220 ticks)
 * into pure numeric linear keyframes:
 * - Expands GeckoLib step easing (easingArgs: [N]) into explicit linear hold+jump pairs.
 * - Replaces Molang variable.random at 5.5..10.99s with deterministic seeded PRNG jitter (0.05s = 20Hz),
 *   returning cleanly to [0, 0, 0] at 11.0s.
 * - Zero Molang strings and zero step interpolation anywhere.
 */
function bakeTransitionAnimation(modelName, animJsonPath) {
  return (boneUuidByName) => {
    const animData = JSON.parse(fs.readFileSync(animJsonPath, "utf8"));
    const src = animData.animations.transition;
    const DURATION = 11.0;
    const JITTER_START = 5.5;
    const JITTER_STEP = 0.05; // 20 Hz exact Minecraft tick rate
    const JITTER_AMP = 0.45; // pixels (subtle creepy twitch)
    const EPS = 0.005;

    const animators = {};

    for (const [boneName, channels] of Object.entries(src.bones ?? {})) {
      const boneUuid = boneUuidByName.get(boneName);
      if (!boneUuid) continue;
      const keyframes = [];

      // Rotation channel (bake step easing into explicit linear hold+jump keyframes)
      if (channels.rotation) {
        const entries = Object.entries(channels.rotation)
          .map(([t, val]) => ({ time: Number(t), val }))
          .filter((e) => e.time <= DURATION)
          .sort((a, b) => a.time - b.time);

        for (let i = 0; i < entries.length; i++) {
          const cur = entries[i];
          const curRaw = cur.val.vector.map(Number);
          // Convert Bedrock rotation [rx, ry, rz] to Blockbench native [-rx, -ry, rz].
          const curVec = [normZero(-curRaw[0]), normZero(-curRaw[1]), normZero(curRaw[2])];

          if (i > 0) {
            const prev = entries[i - 1];
            const prevRaw = prev.val.vector.map(Number);
            const prevVec = [normZero(-prevRaw[0]), normZero(-prevRaw[1]), normZero(prevRaw[2])];
            const hasStep = cur.val.easing === "step";
            const changed =
              curVec[0] !== prevVec[0] ||
              curVec[1] !== prevVec[1] ||
              curVec[2] !== prevVec[2];

            if (hasStep && changed) {
              const steps = Math.max(1, Number(cur.val.easingArgs?.[0] ?? 3));
              const span = cur.time - prev.time;
              for (let s = 1; s < steps; s++) {
                const stepTime = prev.time + (span * s) / steps;
                const holdTime = stepTime - EPS;
                const prevFrac = (s - 1) / steps;
                const nextFrac = s / steps;
                const holdVec = [
                  prevVec[0] + (curVec[0] - prevVec[0]) * prevFrac,
                  prevVec[1] + (curVec[1] - prevVec[1]) * prevFrac,
                  prevVec[2] + (curVec[2] - prevVec[2]) * prevFrac
                ];
                const jumpVec = [
                  prevVec[0] + (curVec[0] - prevVec[0]) * nextFrac,
                  prevVec[1] + (curVec[1] - prevVec[1]) * nextFrac,
                  prevVec[2] + (curVec[2] - prevVec[2]) * nextFrac
                ];
                if (holdTime > prev.time + 0.001) {
                  keyframes.push(makeKeyframe(`${modelName}:${boneName}:rot:stepHold${s}`, "rotation", holdTime, holdVec));
                }
                keyframes.push(makeKeyframe(`${modelName}:${boneName}:rot:stepJump${s}`, "rotation", stepTime, jumpVec));
              }
              const finalHoldTime = cur.time - EPS;
              if (finalHoldTime > prev.time + (span * (steps - 1)) / steps + 0.001) {
                const prevFrac = (steps - 1) / steps;
                const preFinalVec = [
                  prevVec[0] + (curVec[0] - prevVec[0]) * prevFrac,
                  prevVec[1] + (curVec[1] - prevVec[1]) * prevFrac,
                  prevVec[2] + (curVec[2] - prevVec[2]) * prevFrac
                ];
                keyframes.push(makeKeyframe(`${modelName}:${boneName}:rot:preFinal`, "rotation", finalHoldTime, preFinalVec));
              }
            }
          }

          keyframes.push(makeKeyframe(`${modelName}:${boneName}:rot`, "rotation", cur.time, curVec));
        }
      }

      // Position channel (replace variable.random with deterministic seeded PRNG jitter)
      if (channels.position) {
        const rng = createSeededRng(`skinwalker_transition_jitter:${boneName}`);
        keyframes.push(makeKeyframe(`${modelName}:${boneName}:pos`, "position", 0.0, [0, 0, 0]));
        keyframes.push(makeKeyframe(`${modelName}:${boneName}:pos`, "position", 5.49, [0, 0, 0]));

        for (let stepIdx = 0; ; stepIdx++) {
          const t = roundNum(JITTER_START + stepIdx * JITTER_STEP, 4);
          if (t >= DURATION - 0.001) break;
          // Ramp jitter intensity slightly as the reveal peaks around t=9.75s
          const progress = clamp((t - JITTER_START) / (DURATION - JITTER_START), 0, 1);
          const scale = JITTER_AMP * (0.4 + 0.6 * progress);
          const vec = [
            (rng() * 2 - 1) * scale,
            (rng() * 2 - 1) * scale,
            (rng() * 2 - 1) * scale
          ];
          keyframes.push(makeKeyframe(`${modelName}:${boneName}:pos:jit${stepIdx}`, "position", t, vec));
        }

        keyframes.push(makeKeyframe(`${modelName}:${boneName}:pos`, "position", DURATION, [0, 0, 0]));
      }

      keyframes.sort((a, b) => a.time - b.time);
      animators[boneUuid] = {
        name: boneName,
        type: "bone",
        keyframes
      };
    }

    // Preserve sound_effects cue timings in Blockbench effects timeline
    const soundEffects = src.sound_effects ?? {};
    const effectKeyframes = Object.entries(soundEffects)
      .map(([t, info]) => ({
        channel: "sound",
        data_points: [{ effect: info.effect }],
        uuid: deterministicUuid(`${modelName}:sfx:${t}:${info.effect}`),
        time: roundNum(Number(t), 4),
        color: -1,
        interpolation: "linear"
      }))
      .sort((a, b) => a.time - b.time);

    if (effectKeyframes.length > 0) {
      animators.effects = {
        name: "Effects",
        type: "effect",
        keyframes: effectKeyframes
      };
    }

    return {
      uuid: deterministicUuid(`${modelName}:anim:transition`),
      name: "transition",
      loop: "once",
      override: false,
      length: DURATION,
      snapping: 20,
      selected: true,
      anim_time_update: "",
      blend_weight: "",
      start_delay: "",
      loop_delay: "",
      animators
    };
  };
}

// Pure-Node CRC32 + deflated ZIP writer (zero external dependency)
const CRC32_TABLE = (() => {
  const tbl = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let c = i;
    for (let k = 0; k < 8; k++) {
      c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    tbl[i] = c >>> 0;
  }
  return tbl;
})();

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c = CRC32_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

function writeZipArchive(outPath, files) {
  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const { name, data } of files) {
    const nameBuf = Buffer.from(name, "utf8");
    const rawBuf = Buffer.isBuffer(data) ? data : Buffer.from(data, "utf8");
    const compressed = zlib.deflateRawSync(rawBuf, { level: 6 });
    const checksum = crc32(rawBuf);

    // Local file header (30 bytes + name)
    const localHeader = Buffer.alloc(30);
    localHeader.writeUInt32LE(0x04034b50, 0);
    localHeader.writeUInt16LE(20, 4); // version needed
    localHeader.writeUInt16LE(0x0800, 6); // UTF-8 flag
    localHeader.writeUInt16LE(8, 8); // deflate
    localHeader.writeUInt16LE(0, 10); // mod time
    localHeader.writeUInt16LE(0, 12); // mod date
    localHeader.writeUInt32LE(checksum, 14);
    localHeader.writeUInt32LE(compressed.length, 18);
    localHeader.writeUInt32LE(rawBuf.length, 22);
    localHeader.writeUInt16LE(nameBuf.length, 26);
    localHeader.writeUInt16LE(0, 28); // extra len

    localParts.push(localHeader, nameBuf, compressed);

    // Central directory header (46 bytes + name)
    const centralHeader = Buffer.alloc(46);
    centralHeader.writeUInt32LE(0x02014b50, 0);
    centralHeader.writeUInt16LE(20, 4); // version made by
    centralHeader.writeUInt16LE(20, 6); // version needed
    centralHeader.writeUInt16LE(0x0800, 8); // UTF-8 flag
    centralHeader.writeUInt16LE(8, 10); // deflate
    centralHeader.writeUInt16LE(0, 12); // mod time
    centralHeader.writeUInt16LE(0, 14); // mod date
    centralHeader.writeUInt32LE(checksum, 16);
    centralHeader.writeUInt32LE(compressed.length, 20);
    centralHeader.writeUInt32LE(rawBuf.length, 24);
    centralHeader.writeUInt16LE(nameBuf.length, 28);
    centralHeader.writeUInt16LE(0, 30); // extra len
    centralHeader.writeUInt16LE(0, 32); // comment len
    centralHeader.writeUInt16LE(0, 34); // disk start
    centralHeader.writeUInt16LE(0, 36); // internal attrs
    centralHeader.writeUInt32LE(0, 38); // external attrs
    centralHeader.writeUInt32LE(offset, 42); // relative offset

    centralParts.push(centralHeader, nameBuf);
    offset += localHeader.length + nameBuf.length + compressed.length;
  }

  const centralBuf = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(files.length, 8);
  eocd.writeUInt16LE(files.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20);

  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, Buffer.concat([...localParts, centralBuf, eocd]));
}

export function buildAllBbmodels() {
  const animPath = path.join(ANIM_DIR, "skinwalker.animation.json");

  // 1. skin_walker_final.bbmodel (4 embedded textures, 37 bones, 28 cubes, baked transition)
  const finalTextures = [
    makeTextureEntry({
      id: 0,
      name: "player_placeholder.png",
      filePath: path.join(TEX_DIR, "skinwalker", "placeholder.png"),
      expectedWidth: 64,
      expectedHeight: 64
    }),
    makeTextureEntry({
      id: 1,
      name: "skinwalker_legs_texture.png",
      filePath: path.join(TEX_DIR, "skinwalker", "skinwalker_legs_texture.png"),
      expectedWidth: 64,
      expectedHeight: 64
    }),
    makeTextureEntry({
      id: 2,
      name: "final_form_head_texture.png",
      filePath: path.join(TEX_DIR, "skinwalker", "final_form_head_texture.png"),
      expectedWidth: 512,
      expectedHeight: 512,
      extraMeta: { distortion_sentinel_blue: 254 }
    }),
    makeTextureEntry({
      id: 3,
      name: "skinwalker_eyes.png",
      filePath: path.join(TEX_DIR, "skinwalker", "skinwalker_eyes.png"),
      expectedWidth: 512,
      expectedHeight: 512,
      renderMode: "emissive",
      extraMeta: { emissive: true, fullbright: true, brightness: [15, 15] }
    })
  ];

  const finalModel = buildFromGeo({
    modelName: "skin_walker_final",
    geoPath: path.join(GEO_DIR, "skin_walker_final_default.geo.json"),
    textures: finalTextures,
    selectTextureForBone: (boneName) => {
      if (SPIDER_LEG_BONES.has(boneName)) return 1;
      if (boneName === "head") return 2;
      if (boneName === "headwear") return 3;
      return 0;
    },
    emissiveBones: new Set(["headwear"]),
    animations: [bakeTransitionAnimation("skin_walker_final", animPath)],
    metaExtra: {
      theback_notes: "4-texture split-UV SkinWalker final form. headwear renders fullbright Brightness(15,15) with skinwalker_eyes.png; head uses final_form_head_texture.png (B=254 distortion sentinel)."
    }
  });
  const finalBoneCount = finalModel.boneCount;
  delete finalModel.boneCount;

  // 2. skin_walker_disguise.bbmodel (1 texture, 13 bones, 12 cubes, baked transition)
  const disguiseTextures = [
    makeTextureEntry({
      id: 0,
      name: "player_placeholder.png",
      filePath: path.join(TEX_DIR, "skinwalker", "placeholder.png"),
      expectedWidth: 64,
      expectedHeight: 64
    })
  ];

  const disguiseModel = buildFromGeo({
    modelName: "skin_walker_disguise",
    geoPath: path.join(GEO_DIR, "skin_walker_default.geo.json"),
    textures: disguiseTextures,
    selectTextureForBone: () => 0,
    animations: [bakeTransitionAnimation("skin_walker_disguise", animPath)],
    metaExtra: {
      theback_notes: "SkinWalker disguised player rig with baked 11.0s (220-tick) transition reveal animation."
    }
  });
  const disguiseBoneCount = disguiseModel.boneCount;
  delete disguiseModel.boneCount;

  // 3. walker.bbmodel (single walker.png 256x256, 52 bones, 47 cubes, ±90° legs, fullbright eyes)
  const walkerTextures = [
    makeTextureEntry({
      id: 0,
      name: "walker.png",
      filePath: path.join(TEX_DIR, "walker", "walker.png"),
      expectedWidth: 256,
      expectedHeight: 256
    })
  ];

  const walkerModel = buildFromGeo({
    modelName: "walker",
    geoPath: path.join(GEO_DIR, "walker.geo.json"),
    textures: walkerTextures,
    selectTextureForBone: () => 0,
    emissiveBones: new Set(["eyes"]),
    bakeQuarterTurnsY: true,
    metaExtra: {
      theback_notes: "52-bone Walker IK rig. ±90° leg rotations baked into axis-aligned [0,0,0] cubes (mirror_uv=true preserved on odd legs) for universal MC 1.21.0–26.x compatibility. eyes bone uses walker.png UVs with fullbright Brightness(15,15)."
    }
  });
  const walkerBoneCount = walkerModel.boneCount;
  delete walkerModel.boneCount;

  const outputs = [
    { name: "skin_walker_disguise.bbmodel", data: JSON.stringify(disguiseModel, null, 2), bones: disguiseBoneCount, model: disguiseModel },
    { name: "skin_walker_final.bbmodel", data: JSON.stringify(finalModel, null, 2), bones: finalBoneCount, model: finalModel },
    { name: "walker.bbmodel", data: JSON.stringify(walkerModel, null, 2), bones: walkerBoneCount, model: walkerModel }
  ];

  for (const out of outputs) {
    fs.writeFileSync(path.join(__dirname, out.name), out.data, "utf8");
  }

  const licenseText = fs.readFileSync(path.join(REPO_ROOT, "LICENSE"), "utf8");
  const creditsText = [
    "TheBack — BetterModel Blockbench Source Rigs",
    "License: GNU General Public License v3.0 (GPL-3.0) — see LICENSE in this archive.",
    "",
    "This source pack is part of TheBack, a derivative Paper 1.21.11 port of",
    "SP-Backrooms Revamped (https://github.com/SpacePotatoee/MinecraftFoundFootage).",
    "",
    "Upstream Attribution:",
    "  - SpacePotato (SpacePotatoee) — Original creator & lead author of SP-Backrooms Revamped",
    "  - Herr Chaos — Original upstream contributor",
    "  - MetaOne — Original upstream contributor",
    ""
  ].join("\n");

  writeZipArchive(SOURCES_ZIP, [
    { name: "CREDITS.txt", data: creditsText },
    { name: "LICENSE", data: licenseText },
    ...outputs.map((o) => ({ name: o.name, data: o.data }))
  ]);
  const zipStat = fs.statSync(SOURCES_ZIP);

  return {
    models: outputs.map((o) => ({
      file: o.name,
      bones: o.bones,
      elements: o.model.elements.length,
      textures: o.model.textures.length,
      animations: o.model.animations.length,
      bytes: Buffer.byteLength(o.data, "utf8")
    })),
    zipPath: SOURCES_ZIP,
    zipBytes: zipStat.size
  };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const result = buildAllBbmodels();
  console.log("Built Blockbench v4.10 rigs:");
  for (const m of result.models) {
    console.log(
      `  ${m.file.padEnd(30)} bones=${m.bones} cubes=${m.elements} textures=${m.textures} anims=${m.animations} (${m.bytes} bytes)`
    );
  }
  console.log(`Archived -> ${result.zipPath} (${result.zipBytes} bytes)`);
}
