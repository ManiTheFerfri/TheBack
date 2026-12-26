import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";
import { PNG } from "pngjs";
import { decodePng, packPbr } from "../pack-pbr.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const RP_DIR = path.resolve(__dirname, "..");
const REPO_ROOT = path.resolve(RP_DIR, "..");
const BUILD_TEXTURES_DIR = path.join(RP_DIR, "build", "textures");
const BUILD_BLOCK_DIR = path.join(BUILD_TEXTURES_DIR, "theback", "block");
const BUILD_ENTITY_DIR = path.join(BUILD_TEXTURES_DIR, "theback", "entity");
const UPSTREAM_TEXTURES_DIR = path.join(
  REPO_ROOT,
  "upstream",
  "src",
  "main",
  "resources",
  "assets",
  "spb-revamped",
  "textures"
);
const DECISIONS_PATH = path.join(REPO_ROOT, "docs", "phase-0-decisions.json");

const PBR_SETS = [
  "bricks",
  "carpet",
  "ceiling_tile",
  "ceiling_tile_glitched",
  "chain_fence",
  "concrete",
  "crate",
  "floor_tiling",
  "pavement",
  "road"
];

const HEIGHT_ENABLED_SETS = [
  "bricks",
  "chain_fence",
  "concrete",
  "crate",
  "floor_tiling",
  "pavement",
  "road"
];

const SENTINEL_SPECULAR_FILES = new Map([
  ["theback/block/pillar_s.png", { sentinel: 250, r: 230, g: 120, emissive: false }],
  ["theback/block/red_metal_casing_s.png", { sentinel: 251, r: 190, g: 235, emissive: false }],
  ["theback/block/window_s.png", { sentinel: 252, r: 245, g: 100, emissive: false }],
  ["theback/block/emergency_light_red_s.png", { sentinel: 253, emissive: true }],
  ["theback/block/emergency_light_white_s.png", { sentinel: 253, emissive: true }],
  ["theback/entity/skinwalker/final_form_head_texture_s.png", { sentinel: 254, emissive: false }]
]);

function paethPredictor(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  if (pb <= pc) return b;
  return c;
}

/**
 * Independent strict pure-Node PNG decoder for validating upstream 1/2/4/8/16-bit
 * Gray/RGB/Indexed/GA/RGBA + tRNS inputs in tests.
 */
function decodePngStrict(buf) {
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  assert.ok(buf.subarray(0, 8).equals(sig), "Invalid PNG signature");

  let offset = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = 0;
  let interlace = 0;
  let palette = null;
  let trns = null;
  const idatParts = [];

  while (offset < buf.length) {
    const length = buf.readUInt32BE(offset);
    const type = buf.toString("ascii", offset + 4, offset + 8);
    const chunkData = buf.subarray(offset + 8, offset + 8 + length);
    offset += 12 + length;

    if (type === "IHDR") {
      width = chunkData.readUInt32BE(0);
      height = chunkData.readUInt32BE(4);
      bitDepth = chunkData[8];
      colorType = chunkData[9];
      interlace = chunkData[12];
    } else if (type === "PLTE") {
      palette = chunkData;
    } else if (type === "tRNS") {
      trns = chunkData;
    } else if (type === "IDAT") {
      idatParts.push(chunkData);
    } else if (type === "IEND") {
      break;
    }
  }

  assert.equal(interlace, 0, "Expected non-interlaced PNG");

  const channelsByType = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 };
  const channels = channelsByType[colorType];
  const bitsPerPixel = channels * bitDepth;
  const stride = Math.ceil((width * bitsPerPixel) / 8);
  const bpp = Math.max(1, Math.ceil(bitsPerPixel / 8));
  const raw = zlib.inflateSync(Buffer.concat(idatParts));
  const unfilt = Buffer.alloc(height * stride);

  for (let y = 0; y < height; y++) {
    const filter = raw[y * (stride + 1)];
    const rowIn = y * (stride + 1) + 1;
    const rowOut = y * stride;
    for (let x = 0; x < stride; x++) {
      const val = raw[rowIn + x];
      const a = x >= bpp ? unfilt[rowOut + x - bpp] : 0;
      const b = y > 0 ? unfilt[rowOut - stride + x] : 0;
      const c = y > 0 && x >= bpp ? unfilt[rowOut - stride + x - bpp] : 0;
      let out = val;
      if (filter === 1) out = (val + a) & 0xff;
      else if (filter === 2) out = (val + b) & 0xff;
      else if (filter === 3) out = (val + ((a + b) >> 1)) & 0xff;
      else if (filter === 4) out = (val + paethPredictor(a, b, c)) & 0xff;
      unfilt[rowOut + x] = out;
    }
  }

  const readSample8 = (rowStart, sampleIdx) => {
    if (bitDepth === 16) return unfilt[rowStart + sampleIdx * 2];
    if (bitDepth === 8) return unfilt[rowStart + sampleIdx];
    const mask = (1 << bitDepth) - 1;
    const bitPos = sampleIdx * bitDepth;
    const byte = unfilt[rowStart + (bitPos >> 3)];
    const shift = 8 - bitDepth - (bitPos & 7);
    const v = (byte >> shift) & mask;
    if (colorType === 3) return v;
    if (bitDepth === 4) return v * 17;
    if (bitDepth === 2) return v * 85;
    return v * 255;
  };

  const readRawSample = (rowStart, sampleIdx) => {
    if (bitDepth === 16) return unfilt.readUInt16BE(rowStart + sampleIdx * 2);
    if (bitDepth === 8) return unfilt[rowStart + sampleIdx];
    const mask = (1 << bitDepth) - 1;
    const bitPos = sampleIdx * bitDepth;
    const byte = unfilt[rowStart + (bitPos >> 3)];
    const shift = 8 - bitDepth - (bitPos & 7);
    return (byte >> shift) & mask;
  };

  const rgba = Buffer.alloc(width * height * 4);
  for (let y = 0; y < height; y++) {
    const rowStart = y * stride;
    for (let x = 0; x < width; x++) {
      const di = (y * width + x) * 4;
      if (colorType === 0) {
        const g = readSample8(rowStart, x);
        let a = 255;
        if (trns && trns.length >= 2) {
          if (readRawSample(rowStart, x) === trns.readUInt16BE(0)) a = 0;
        }
        rgba[di] = g; rgba[di + 1] = g; rgba[di + 2] = g; rgba[di + 3] = a;
      } else if (colorType === 2) {
        const r = readSample8(rowStart, x * 3);
        const g = readSample8(rowStart, x * 3 + 1);
        const b = readSample8(rowStart, x * 3 + 2);
        let a = 255;
        if (trns && trns.length >= 6) {
          const tr = trns.readUInt16BE(0);
          const tg = trns.readUInt16BE(2);
          const tb = trns.readUInt16BE(4);
          const rr = readRawSample(rowStart, x * 3);
          const rg = readRawSample(rowStart, x * 3 + 1);
          const rb = readRawSample(rowStart, x * 3 + 2);
          if (rr === tr && rg === tg && rb === tb) a = 0;
        }
        rgba[di] = r; rgba[di + 1] = g; rgba[di + 2] = b; rgba[di + 3] = a;
      } else if (colorType === 3) {
        const idx = readSample8(rowStart, x);
        rgba[di] = palette[idx * 3];
        rgba[di + 1] = palette[idx * 3 + 1];
        rgba[di + 2] = palette[idx * 3 + 2];
        rgba[di + 3] = trns && idx < trns.length ? trns[idx] : 255;
      } else if (colorType === 4) {
        const g = readSample8(rowStart, x * 2);
        const a = readSample8(rowStart, x * 2 + 1);
        rgba[di] = g; rgba[di + 1] = g; rgba[di + 2] = g; rgba[di + 3] = a;
      } else if (colorType === 6) {
        rgba[di] = readSample8(rowStart, x * 4);
        rgba[di + 1] = readSample8(rowStart, x * 4 + 1);
        rgba[di + 2] = readSample8(rowStart, x * 4 + 2);
        rgba[di + 3] = readSample8(rowStart, x * 4 + 3);
      }
    }
  }

  return { width, height, bitDepth, colorType, data: rgba };
}

function readPngWithHeader(filePath) {
  assert.ok(fs.existsSync(filePath), `Missing PNG file: ${filePath}`);
  const buf = fs.readFileSync(filePath);
  const bitDepth = buf[24];
  const colorType = buf[25];
  const png = PNG.sync.read(buf);
  return { ...png, bitDepth, colorType };
}

function walkFiles(dir, baseDir = dir) {
  const results = [];
  if (!fs.existsSync(dir)) return results;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...walkFiles(full, baseDir));
    } else {
      results.push({
        full,
        rel: path.relative(baseDir, full).replace(/\\/g, "/")
      });
    }
  }
  return results;
}

test("all 10 PBR sets exist with matching dimensions and strict 8-bit PNG output", () => {
  for (const setName of PBR_SETS) {
    const base = readPngWithHeader(path.join(BUILD_BLOCK_DIR, `${setName}.png`));
    const norm = readPngWithHeader(path.join(BUILD_BLOCK_DIR, `${setName}_n.png`));
    const spec = readPngWithHeader(path.join(BUILD_BLOCK_DIR, `${setName}_s.png`));

    assert.equal(base.bitDepth, 8, `${setName}.png must be 8-bit`);
    assert.equal(norm.bitDepth, 8, `${setName}_n.png must be 8-bit`);
    assert.equal(spec.bitDepth, 8, `${setName}_s.png must be 8-bit`);

    assert.equal(norm.width, base.width, `${setName}_n.png width mismatch`);
    assert.equal(norm.height, base.height, `${setName}_n.png height mismatch`);
    assert.equal(spec.width, base.width, `${setName}_s.png width mismatch`);
    assert.equal(spec.height, base.height, `${setName}_s.png height mismatch`);

    // Baked AO in _n.b must be 255 everywhere and _n.a must be >= 1
    for (let i = 0; i < norm.data.length; i += 4) {
      assert.equal(norm.data[i + 2], 255, `${setName}_n.png blue (AO) must be 255`);
      assert.ok(norm.data[i + 3] >= 1, `${setName}_n.png alpha (height) must be >= 1`);
    }

    // Strict LabPBR 1.3: _s.a === 255 everywhere on all 10 non-emissive PBR sets
    for (let i = 0; i < spec.data.length; i += 4) {
      assert.equal(spec.data[i + 3], 255, `${setName}_s.png alpha must be 255 (no emission)`);
      assert.ok(spec.data[i + 2] < 250, `${setName}_s.png blue (porosity) must be < 250`);
    }
  }
});

test("height-enabled PBR sets carry height variance in _n.png alpha", () => {
  for (const setName of HEIGHT_ENABLED_SETS) {
    const norm = readPngWithHeader(path.join(BUILD_BLOCK_DIR, `${setName}_n.png`));
    let minA = 255;
    let maxA = 0;
    for (let i = 3; i < norm.data.length; i += 4) {
      const a = norm.data[i];
      if (a < minA) minA = a;
      if (a > maxA) maxA = a;
    }
    assert.ok(minA < maxA, `${setName}_n.png alpha must vary (got min=${minA}, max=${maxA})`);
  }
});

test("normal handedness obeys phase-0-decisions.json (only floor_tiling flips green)", () => {
  const decisions = JSON.parse(fs.readFileSync(DECISIONS_PATH, "utf8"));
  assert.equal(decisions.upstreamNormalHandedness, "OPENGL_PLUS_Y");
  assert.deepEqual(decisions.normalFlipOverrides, ["floor_tiling"]);

  const checkPolarity = (setName, expectFlipped) => {
    const upBuf = fs.readFileSync(
      path.join(UPSTREAM_TEXTURES_DIR, "block", "pbr", setName, `${setName}_normal.png`)
    );
    const upstream = decodePngStrict(upBuf);
    const packed = readPngWithHeader(path.join(BUILD_BLOCK_DIR, `${setName}_n.png`));
    assert.equal(packed.width, upstream.width);
    assert.equal(packed.height, upstream.height);

    for (let i = 0; i < upstream.data.length; i += 4) {
      const expectedR = upstream.data[i];
      const expectedG = expectFlipped ? 255 - upstream.data[i + 1] : upstream.data[i + 1];
      assert.equal(packed.data[i], expectedR, `${setName}_n.png R mismatch at byte ${i}`);
      assert.equal(packed.data[i + 1], expectedG, `${setName}_n.png G mismatch at byte ${i}`);
    }
  };

  checkPolarity("floor_tiling", true);
  checkPolarity("bricks", false);
  checkPolarity("concrete", false);
});

test("cloned base diffuse PNGs exist and preserve emergency_light_white lens RGB", () => {
  const requiredDiffuse = [
    "pillar.png",
    "red_metal_casing.png",
    "window.png",
    "fluorescent_light_on.png",
    "thin_fluorescent_light_on.png",
    "tiny_fluorescent_light_on.png",
    "emergency_light_red.png",
    "emergency_light_white.png",
    "dirt.png"
  ];
  for (const file of requiredDiffuse) {
    const png = readPngWithHeader(path.join(BUILD_BLOCK_DIR, file));
    assert.equal(png.bitDepth, 8, `${file} must be 8-bit`);
  }

  const whiteLight = readPngWithHeader(path.join(BUILD_BLOCK_DIR, "emergency_light_white.png"));
  let whiteLensPixels = 0;
  for (let i = 0; i < whiteLight.data.length; i += 4) {
    const [r, g, b, a] = [
      whiteLight.data[i],
      whiteLight.data[i + 1],
      whiteLight.data[i + 2],
      whiteLight.data[i + 3]
    ];
    if (a > 0 && r > 200) {
      assert.ok(g > 200 && b > 200, `emergency_light_white.png lens pixel must stay white, got [${r},${g},${b},${a}]`);
      whiteLensPixels++;
    }
  }
  assert.equal(whiteLensPixels, 192, "emergency_light_white.png must retain 192 white lens pixels");
});

test("emissive _s.png textures encode exact LabPBR emissive alpha (250 lights, 254 smilers)", () => {
  const lightChecks = [
    { file: "emergency_light_red_s.png", diffuse: "emergency_light_red.png", expectedEmissive: 192 },
    { file: "emergency_light_white_s.png", diffuse: "emergency_light_white.png", expectedEmissive: 192 },
    { file: "fluorescent_light_on_s.png", diffuse: "fluorescent_light_on.png", expectedEmissive: 256 },
    { file: "thin_fluorescent_light_on_s.png", diffuse: "thin_fluorescent_light_on.png", expectedEmissive: 208 },
    { file: "tiny_fluorescent_light_on_s.png", diffuse: "tiny_fluorescent_light_on.png", expectedEmissive: 208 }
  ];

  for (const check of lightChecks) {
    const spec = readPngWithHeader(path.join(BUILD_BLOCK_DIR, check.file));
    const diff = readPngWithHeader(path.join(BUILD_BLOCK_DIR, check.diffuse));
    assert.equal(spec.bitDepth, 8);
    assert.equal(spec.width, diff.width);
    assert.equal(spec.height, diff.height);

    let emissiveCount = 0;
    let nonEmissiveCount = 0;
    for (let i = 0; i < spec.data.length; i += 4) {
      const a = spec.data[i + 3];
      if (a === 250) emissiveCount++;
      else if (a === 255) nonEmissiveCount++;
      else assert.fail(`${check.file} unexpected _s.a=${a}`);
    }
    assert.equal(emissiveCount, check.expectedEmissive, `${check.file} emissive pixel count`);
    assert.equal(emissiveCount + nonEmissiveCount, spec.width * spec.height);
  }

  for (const smiler of ["smiler", "smiler1", "smiler2"]) {
    const diff = readPngWithHeader(path.join(BUILD_ENTITY_DIR, "smiler", `${smiler}.png`));
    const spec = readPngWithHeader(path.join(BUILD_ENTITY_DIR, "smiler", `${smiler}_s.png`));
    assert.equal(spec.bitDepth, 8);
    assert.equal(spec.width, diff.width);
    assert.equal(spec.height, diff.height);

    let emissive254 = 0;
    for (let i = 0; i < spec.data.length; i += 4) {
      const diffA = diff.data[i + 3];
      const specA = spec.data[i + 3];
      const specB = spec.data[i + 2];
      assert.equal(specB, 0, `${smiler}_s.png B must be 0`);
      if (diffA > 0) {
        assert.equal(specA, 254, `${smiler}_s.png visible pixel must have A=254`);
        emissive254++;
      } else {
        assert.equal(specA, 255, `${smiler}_s.png transparent pixel must have A=255`);
      }
    }
    assert.ok(emissive254 > 0, `${smiler}_s.png must have emissive pixels`);
  }
});

test("LabPBR _s.b porosity sentinels match exact contract and zero non-sentinel _s.png uses B >= 250", () => {
  for (const [rel, expected] of SENTINEL_SPECULAR_FILES.entries()) {
    const spec = readPngWithHeader(path.join(BUILD_TEXTURES_DIR, rel));
    assert.equal(spec.bitDepth, 8, `${rel} must be 8-bit`);
    for (let i = 0; i < spec.data.length; i += 4) {
      assert.equal(spec.data[i + 2], expected.sentinel, `${rel} B sentinel mismatch at byte ${i}`);
      if (expected.r !== undefined) assert.equal(spec.data[i], expected.r, `${rel} R mismatch`);
      if (expected.g !== undefined) assert.equal(spec.data[i + 1], expected.g, `${rel} G mismatch`);
      if (!expected.emissive) {
        assert.equal(spec.data[i + 3], 255, `${rel} A must be 255`);
      }
    }
  }

  const allFiles = walkFiles(BUILD_TEXTURES_DIR);
  const specFiles = allFiles.filter((f) => f.rel.endsWith("_s.png"));
  assert.ok(specFiles.length >= 19, `Expected >= 19 _s.png files, got ${specFiles.length}`);

  for (const f of specFiles) {
    if (SENTINEL_SPECULAR_FILES.has(f.rel)) continue;
    const spec = readPngWithHeader(f.full);
    for (let i = 2; i < spec.data.length; i += 4) {
      assert.ok(spec.data[i] < 250, `Non-sentinel ${f.rel} has forbidden _s.b=${spec.data[i]}`);
    }
  }
});

test("no raw *_color.png, *_normal.png, or *_height.png files remain in build/textures", () => {
  const allFiles = walkFiles(BUILD_TEXTURES_DIR);
  assert.ok(allFiles.length > 0, "build/textures must be populated");
  const forbidden = allFiles.filter((f) => /_(color|normal|height)\.png$/i.test(f.rel));
  assert.deepEqual(forbidden.map((f) => f.rel), [], "Found raw PBR suffix files in output");

  // Also ensure shaders/ was not copied into resourcepack/build/textures
  const shaderFiles = allFiles.filter((f) => f.rel.includes("/shaders/") || f.rel.startsWith("shaders/"));
  assert.deepEqual(shaderFiles.map((f) => f.rel), [], "Shader textures must not be in resourcepack textures");
});

function makePngChunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const typeBuf = Buffer.from(type, "ascii");
  const crc = zlib.crc32(Buffer.concat([typeBuf, data])) >>> 0;
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc, 0);
  return Buffer.concat([len, typeBuf, data, crcBuf]);
}

test("decodePng and decodePngStrict match unscaled tRNS for 2-bit grayscale PNG", () => {
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(4, 0); // width = 4
  ihdr.writeUInt32BE(1, 4); // height = 1
  ihdr[8] = 2; // bitDepth = 2
  ihdr[9] = 0; // colorType = 0 (grayscale)
  const trns = Buffer.from([0x00, 0x01]); // transparent sample value = 1
  // Row filter 0 + 4 packed 2-bit pixels [0, 1, 2, 3] => 0b00_01_10_11 = 0x1b
  const idat = zlib.deflateSync(Buffer.from([0x00, 0x1b]));

  const pngBuf = Buffer.concat([
    sig,
    makePngChunk("IHDR", ihdr),
    makePngChunk("tRNS", trns),
    makePngChunk("IDAT", idat),
    makePngChunk("IEND", Buffer.alloc(0))
  ]);

  for (const [label, fn] of [
    ["pack-pbr decodePng", decodePng],
    ["test decodePngStrict", decodePngStrict]
  ]) {
    const out = fn(pngBuf);
    assert.equal(out.width, 4, label);
    assert.equal(out.height, 1, label);
    assert.deepEqual([...out.data.subarray(0, 4)], [0, 0, 0, 255], `${label}: pixel 0`);
    assert.deepEqual([...out.data.subarray(4, 8)], [85, 85, 85, 0], `${label}: pixel 1 must be transparent`);
    assert.deepEqual([...out.data.subarray(8, 12)], [170, 170, 170, 255], `${label}: pixel 2 must be opaque`);
    assert.deepEqual([...out.data.subarray(12, 16)], [255, 255, 255, 255], `${label}: pixel 3`);
  }
});

test("packPbr uses atomic staging and leaves no partial outputDir on failure", () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "theback-pbr-atomic-"));
  try {
    const bogusUpstream = path.join(tmpDir, "does-not-exist-upstream");
    const outDir = path.join(tmpDir, "textures");
    assert.throws(() =>
      packPbr({
        upstreamTexturesDir: bogusUpstream,
        decisionsPath: DECISIONS_PATH,
        outputDir: outDir
      })
    );
    assert.equal(fs.existsSync(outDir), false, "failed packPbr must not leave partial outputDir behind");
    assert.deepEqual(
      fs.readdirSync(tmpDir),
      [],
      "failed packPbr must clean up any staging directories"
    );
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("chain_fence_n.png neutralizes transparent texels and pavement_n.png renormalizes short normals", () => {
  // m-2: chain_fence transparent pixels must be neutral (128, 128), never (-1,-1) = (0, 0)
  const cfColor = decodePngStrict(
    fs.readFileSync(path.join(UPSTREAM_TEXTURES_DIR, "block", "pbr", "chain_fence", "chain_fence_color.png"))
  );
  const cfNorm = readPngWithHeader(path.join(BUILD_BLOCK_DIR, "chain_fence_n.png"));
  assert.equal(cfNorm.width, cfColor.width);
  assert.equal(cfNorm.height, cfColor.height);
  let transparentChecked = 0;
  for (let i = 0; i < cfColor.data.length; i += 4) {
    if (cfColor.data[i + 3] === 0) {
      assert.equal(cfNorm.data[i], 128, `chain_fence_n.png transparent pixel R must be 128 at byte ${i}`);
      assert.equal(cfNorm.data[i + 1], 128, `chain_fence_n.png transparent pixel G must be 128 at byte ${i}`);
      transparentChecked++;
    }
  }
  assert.ok(transparentChecked > 0, "Expected transparent pixels in chain_fence");

  // m-3: pavement_n.png must renormalize short upstream vectors (mean|N| ~= 0.8345) before discarding B
  const pvUp = decodePngStrict(
    fs.readFileSync(path.join(UPSTREAM_TEXTURES_DIR, "block", "pbr", "pavement", "pavement_normal.png"))
  );
  const pvNorm = readPngWithHeader(path.join(BUILD_BLOCK_DIR, "pavement_n.png"));
  assert.equal(pvNorm.width, pvUp.width);
  assert.equal(pvNorm.height, pvUp.height);
  let renormChecked = 0;
  for (let i = 0; i < pvUp.data.length; i += 4) {
    const fx = (pvUp.data[i] - 127.5) / 127.5;
    const fy = (pvUp.data[i + 1] - 127.5) / 127.5;
    const fz = (pvUp.data[i + 2] - 127.5) / 127.5;
    const len = Math.hypot(fx, fy, fz);
    if (len < 0.98) {
      const expR = Math.max(0, Math.min(255, Math.round((fx / len) * 127.5 + 127.5)));
      const expG = Math.max(0, Math.min(255, Math.round((fy / len) * 127.5 + 127.5)));
      assert.equal(pvNorm.data[i], expR, `pavement_n.png R not renormalized at byte ${i}`);
      assert.equal(pvNorm.data[i + 1], expG, `pavement_n.png G not renormalized at byte ${i}`);
      renormChecked++;
    }
  }
  assert.ok(renormChecked > 0, "Expected non-unit normals in pavement_normal.png");
});
