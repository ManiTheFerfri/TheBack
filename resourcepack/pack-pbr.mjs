import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";
import { PNG } from "pngjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");

export const DEFAULT_UPSTREAM_TEXTURES_DIR = path.join(
  REPO_ROOT,
  "upstream",
  "src",
  "main",
  "resources",
  "assets",
  "spb-revamped",
  "textures"
);
export const DEFAULT_DECISIONS_PATH = path.join(REPO_ROOT, "docs", "phase-0-decisions.json");
export const DEFAULT_OUTPUT_DIR = path.join(__dirname, "build", "textures");

const STANDARD_TEXTURE_SUBDIRS = ["block", "item", "entity", "gui"];

const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
const CHANNELS_BY_COLOR_TYPE = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 };

export const PBR_PRESETS = Object.freeze({
  bricks: { smoothness: 35, f0: 15, porosity: 120 },
  carpet: { smoothness: 20, f0: 10, porosity: 160 },
  ceiling_tile: { smoothness: 25, f0: 12, porosity: 140 },
  ceiling_tile_glitched: { smoothness: 25, f0: 12, porosity: 140 },
  chain_fence: { smoothness: 180, f0: 235, porosity: 0 },
  concrete: { smoothness: 45, f0: 15, porosity: 100 },
  crate: { smoothness: 50, f0: 12, porosity: 90 },
  floor_tiling: { smoothness: 210, f0: 25, porosity: 0 },
  pavement: { smoothness: 40, f0: 15, porosity: 90 },
  road: { smoothness: 90, f0: 20, porosity: 40 }
});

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
 * Strict pure-Node PNG decoder supporting 1/2/4/8/16-bit Gray, RGB, Indexed,
 * Gray+Alpha, and RGBA + tRNS + all 5 scanline filters (non-interlaced).
 * Always returns 8-bit RGBA Buffer (`uint16 >> 8` for 16-bit inputs).
 */
export function decodePng(buf, label = "<buffer>") {
  if (!Buffer.isBuffer(buf) || buf.length < 33 || !buf.subarray(0, 8).equals(PNG_SIGNATURE)) {
    throw new Error(`Invalid PNG signature in ${label}`);
  }

  let offset = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = -1;
  let compression = 0;
  let filterMethod = 0;
  let interlace = 0;
  let palette = null;
  let trns = null;
  let sawIhdr = false;
  let sawIend = false;
  const idatParts = [];

  while (offset + 8 <= buf.length) {
    const length = buf.readUInt32BE(offset);
    const type = buf.toString("ascii", offset + 4, offset + 8);
    const dataStart = offset + 8;
    const dataEnd = dataStart + length;
    if (dataEnd + 4 > buf.length) {
      throw new Error(`Truncated PNG chunk ${type} in ${label}`);
    }
    const chunkData = buf.subarray(dataStart, dataEnd);
    offset = dataEnd + 4;

    if (type === "IHDR") {
      if (length !== 13) throw new Error(`Invalid IHDR length ${length} in ${label}`);
      width = chunkData.readUInt32BE(0);
      height = chunkData.readUInt32BE(4);
      bitDepth = chunkData[8];
      colorType = chunkData[9];
      compression = chunkData[10];
      filterMethod = chunkData[11];
      interlace = chunkData[12];
      sawIhdr = true;
    } else if (type === "PLTE") {
      palette = chunkData;
    } else if (type === "tRNS") {
      trns = chunkData;
    } else if (type === "IDAT") {
      idatParts.push(chunkData);
    } else if (type === "IEND") {
      sawIend = true;
      break;
    }
  }

  if (!sawIhdr || !sawIend) {
    throw new Error(`Malformed PNG (missing IHDR/IEND) in ${label}`);
  }
  if (compression !== 0 || filterMethod !== 0) {
    throw new Error(`Unsupported PNG compression/filter method in ${label}`);
  }
  if (interlace !== 0) {
    throw new Error(`Unsupported interlaced PNG in ${label}`);
  }
  if (![1, 2, 4, 8, 16].includes(bitDepth)) {
    throw new Error(`Unsupported PNG bitDepth=${bitDepth} in ${label}`);
  }
  const channels = CHANNELS_BY_COLOR_TYPE[colorType];
  if (!channels) {
    throw new Error(`Unsupported PNG colorType=${colorType} in ${label}`);
  }
  if (colorType === 3 && !palette) {
    throw new Error(`Indexed PNG missing PLTE chunk in ${label}`);
  }

  const bitsPerPixel = channels * bitDepth;
  const stride = Math.ceil((width * bitsPerPixel) / 8);
  const bpp = Math.max(1, Math.ceil(bitsPerPixel / 8));
  const raw = zlib.inflateSync(Buffer.concat(idatParts));
  const expectedRawLen = height * (stride + 1);
  if (raw.length < expectedRawLen) {
    throw new Error(`Inflated PNG data too short in ${label}: ${raw.length} < ${expectedRawLen}`);
  }

  const unfilt = Buffer.allocUnsafe(height * stride);
  for (let y = 0; y < height; y++) {
    const filter = raw[y * (stride + 1)];
    const rowIn = y * (stride + 1) + 1;
    const rowOut = y * stride;
    for (let x = 0; x < stride; x++) {
      const val = raw[rowIn + x];
      const a = x >= bpp ? unfilt[rowOut + x - bpp] : 0;
      const b = y > 0 ? unfilt[rowOut - stride + x] : 0;
      const c = y > 0 && x >= bpp ? unfilt[rowOut - stride + x - bpp] : 0;
      let out;
      if (filter === 0) out = val;
      else if (filter === 1) out = (val + a) & 0xff;
      else if (filter === 2) out = (val + b) & 0xff;
      else if (filter === 3) out = (val + ((a + b) >> 1)) & 0xff;
      else if (filter === 4) out = (val + paethPredictor(a, b, c)) & 0xff;
      else throw new Error(`Unknown PNG scanline filter ${filter} at row ${y} in ${label}`);
      unfilt[rowOut + x] = out;
    }
  }

  const sampleMask = bitDepth < 8 ? (1 << bitDepth) - 1 : 0;
  const readSample8 = (rowStart, sampleIdx) => {
    if (bitDepth === 16) return unfilt[rowStart + sampleIdx * 2]; // uint16 >> 8
    if (bitDepth === 8) return unfilt[rowStart + sampleIdx];
    const bitPos = sampleIdx * bitDepth;
    const byte = unfilt[rowStart + (bitPos >> 3)];
    const shift = 8 - bitDepth - (bitPos & 7);
    const v = (byte >> shift) & sampleMask;
    if (colorType === 3) return v;
    if (bitDepth === 4) return v * 17;
    if (bitDepth === 2) return v * 85;
    return v * 255;
  };

  const readRawSample = (rowStart, sampleIdx) => {
    if (bitDepth === 16) return unfilt.readUInt16BE(rowStart + sampleIdx * 2);
    if (bitDepth === 8) return unfilt[rowStart + sampleIdx];
    const bitPos = sampleIdx * bitDepth;
    const byte = unfilt[rowStart + (bitPos >> 3)];
    const shift = 8 - bitDepth - (bitPos & 7);
    return (byte >> shift) & sampleMask;
  };

  const rgba = Buffer.allocUnsafe(width * height * 4);
  const trnsGray = colorType === 0 && trns && trns.length >= 2 ? trns.readUInt16BE(0) : -1;
  const trnsR = colorType === 2 && trns && trns.length >= 6 ? trns.readUInt16BE(0) : -1;
  const trnsG = colorType === 2 && trns && trns.length >= 6 ? trns.readUInt16BE(2) : -1;
  const trnsB = colorType === 2 && trns && trns.length >= 6 ? trns.readUInt16BE(4) : -1;

  for (let y = 0; y < height; y++) {
    const rowStart = y * stride;
    for (let x = 0; x < width; x++) {
      const di = (y * width + x) * 4;
      if (colorType === 0) {
        const g = readSample8(rowStart, x);
        const a = trnsGray >= 0 && readRawSample(rowStart, x) === trnsGray ? 0 : 255;
        rgba[di] = g;
        rgba[di + 1] = g;
        rgba[di + 2] = g;
        rgba[di + 3] = a;
      } else if (colorType === 2) {
        const r = readSample8(rowStart, x * 3);
        const g = readSample8(rowStart, x * 3 + 1);
        const b = readSample8(rowStart, x * 3 + 2);
        let a = 255;
        if (
          trnsR >= 0 &&
          readRawSample(rowStart, x * 3) === trnsR &&
          readRawSample(rowStart, x * 3 + 1) === trnsG &&
          readRawSample(rowStart, x * 3 + 2) === trnsB
        ) {
          a = 0;
        }
        rgba[di] = r;
        rgba[di + 1] = g;
        rgba[di + 2] = b;
        rgba[di + 3] = a;
      } else if (colorType === 3) {
        const idx = readSample8(rowStart, x);
        const pi = idx * 3;
        if (pi + 2 >= palette.length) {
          throw new Error(`Palette index ${idx} out of range in ${label}`);
        }
        rgba[di] = palette[pi];
        rgba[di + 1] = palette[pi + 1];
        rgba[di + 2] = palette[pi + 2];
        rgba[di + 3] = trns && idx < trns.length ? trns[idx] : 255;
      } else if (colorType === 4) {
        const g = readSample8(rowStart, x * 2);
        const a = readSample8(rowStart, x * 2 + 1);
        rgba[di] = g;
        rgba[di + 1] = g;
        rgba[di + 2] = g;
        rgba[di + 3] = a;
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

export function encodeRgbaPng(width, height, rgbaData) {
  const png = new PNG({
    width,
    height,
    colorType: 6,
    bitDepth: 8,
    inputColorType: 6,
    inputHasAlpha: true
  });
  rgbaData.copy(png.data);
  return PNG.sync.write(png, { colorType: 6, bitDepth: 8, deflateLevel: 6 });
}

export function writeRgbaPng(outPath, width, height, rgbaData) {
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, encodeRgbaPng(width, height, rgbaData));
}

function readDecoded(filePath) {
  return decodePng(fs.readFileSync(filePath), filePath);
}

function createUniformSpecular(width, height, r, g, b, a = 255) {
  const data = Buffer.allocUnsafe(width * height * 4);
  for (let i = 0; i < data.length; i += 4) {
    data[i] = r;
    data[i + 1] = g;
    data[i + 2] = b;
    data[i + 3] = a;
  }
  return data;
}

function createMappedSpecular(diffuse, pixelFn) {
  const data = Buffer.allocUnsafe(diffuse.width * diffuse.height * 4);
  for (let i = 0; i < diffuse.data.length; i += 4) {
    const r = diffuse.data[i];
    const g = diffuse.data[i + 1];
    const b = diffuse.data[i + 2];
    const a = diffuse.data[i + 3];
    const [sr, sg, sb, sa] = pixelFn(r, g, b, a);
    data[i] = sr;
    data[i + 1] = sg;
    data[i + 2] = sb;
    data[i + 3] = sa;
  }
  return data;
}

function copyStandardTextures(upstreamDir, outThebackDir) {
  let copiedCount = 0;
  let renamedDirt = false;

  const visit = (absDir, relPrefix) => {
    for (const entry of fs.readdirSync(absDir, { withFileTypes: true })) {
      const absPath = path.join(absDir, entry.name);
      const relPath = `${relPrefix}/${entry.name}`;
      if (entry.isDirectory()) {
        if (relPath === "block/pbr") continue;
        visit(absPath, relPath);
        continue;
      }

      let destRel = relPath;
      if (relPath === "block/dirt_color.png") {
        destRel = "block/dirt.png";
        renamedDirt = true;
      } else if (/_(color|normal|height)\.png$/i.test(entry.name)) {
        throw new Error(`Unexpected raw PBR-suffixed texture outside block/pbr: ${relPath}`);
      }

      const destPath = path.join(outThebackDir, destRel);
      fs.mkdirSync(path.dirname(destPath), { recursive: true });
      fs.copyFileSync(absPath, destPath);
      copiedCount++;
    }
  };

  for (const subdir of STANDARD_TEXTURE_SUBDIRS) {
    const absSubdir = path.join(upstreamDir, subdir);
    if (fs.existsSync(absSubdir)) {
      visit(absSubdir, subdir);
    }
  }

  return { copiedCount, renamedDirt };
}

function collectFilesRecursive(dir, baseDir = dir) {
  const out = [];
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...collectFilesRecursive(full, baseDir));
    else out.push(path.relative(baseDir, full).replace(/\\/g, "/"));
  }
  return out;
}

export function packPbr({
  upstreamTexturesDir = DEFAULT_UPSTREAM_TEXTURES_DIR,
  decisionsPath = DEFAULT_DECISIONS_PATH,
  outputDir = DEFAULT_OUTPUT_DIR
} = {}) {
  const decisions = JSON.parse(fs.readFileSync(decisionsPath, "utf8"));
  const overrides = new Set(decisions.normalFlipOverrides ?? []);
  const globalFlip = decisions.upstreamNormalHandedness === "DIRECTX_MINUS_Y";

  const outParent = path.dirname(outputDir);
  fs.mkdirSync(outParent, { recursive: true });
  const suffix = `${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2, 8)}`;
  const stagingDir = path.join(outParent, `.${path.basename(outputDir)}.staging-${suffix}`);
  const backupDir = path.join(outParent, `.${path.basename(outputDir)}.backup-${suffix}`);
  const outThebackDir = path.join(stagingDir, "theback");
  const outBlockDir = path.join(outThebackDir, "block");
  const outEntityDir = path.join(outThebackDir, "entity");

  let copiedCount = 0;
  let renamedDirt = false;
  let totalOutputFiles = 0;
  const pbrSummary = [];
  const sentinelFiles = [];
  const emissiveFiles = [];

  try {
    fs.mkdirSync(outBlockDir, { recursive: true });

    // 1. Copy all standard non-PBR textures (skipping block/pbr/ and textures/shaders/)
    const copyStats = copyStandardTextures(upstreamTexturesDir, outThebackDir);
    copiedCount = copyStats.copiedCount;
    renamedDirt = copyStats.renamedDirt;

    // 2. Pack all 10 PBR sets into strict 8-bit LabPBR 1.3 textures
    for (const [setName, preset] of Object.entries(PBR_PRESETS)) {
      if (preset.porosity >= 250) {
        throw new Error(`PBR preset ${setName} porosity must be < 250 (got ${preset.porosity})`);
      }
      const setDir = path.join(upstreamTexturesDir, "block", "pbr", setName);
      const colorPng = readDecoded(path.join(setDir, `${setName}_color.png`));
      const normalPng = readDecoded(path.join(setDir, `${setName}_normal.png`));
      const heightPng = readDecoded(path.join(setDir, `${setName}_height.png`));

      if (
        colorPng.width !== normalPng.width ||
        colorPng.height !== normalPng.height ||
        colorPng.width !== heightPng.width ||
        colorPng.height !== heightPng.height
      ) {
        throw new Error(
          `Dimension mismatch in PBR set ${setName}: ` +
            `color=${colorPng.width}x${colorPng.height}, ` +
            `normal=${normalPng.width}x${normalPng.height}, ` +
            `height=${heightPng.width}x${heightPng.height}`
        );
      }

      const { width, height } = colorPng;
      const flipGreen = overrides.has(setName) ? !globalFlip : globalFlip;
      const outN = Buffer.allocUnsafe(width * height * 4);
      const outS = Buffer.allocUnsafe(width * height * 4);
      let minH = 255;
      let maxH = 0;

      for (let i = 0; i < width * height * 4; i += 4) {
        const heightVal = Math.max(1, heightPng.data[i]);
        if (heightVal < minH) minH = heightVal;
        if (heightVal > maxH) maxH = heightVal;

        let nx;
        let ny;
        if (colorPng.data[i + 3] === 0) {
          // Neutral normal on transparent texels (e.g. chain_fence holes) to prevent dark (-1,-1) edge bleed
          nx = 128;
          ny = 128;
        } else {
          const rawNx = normalPng.data[i];
          const rawNy = flipGreen ? 255 - normalPng.data[i + 1] : normalPng.data[i + 1];
          const rawNz = normalPng.data[i + 2];
          const fx = (rawNx - 127.5) / 127.5;
          const fy = (rawNy - 127.5) / 127.5;
          const fz = (rawNz - 127.5) / 127.5;
          const len = Math.hypot(fx, fy, fz);
          if (len > 1e-4 && len < 0.98) {
            // LabPBR 1.3 discards _n.b and reconstructs Z=sqrt(1-x^2-y^2), so unit-renormalize short vectors (e.g. pavement)
            nx = Math.max(0, Math.min(255, Math.round((fx / len) * 127.5 + 127.5)));
            ny = Math.max(0, Math.min(255, Math.round((fy / len) * 127.5 + 127.5)));
          } else {
            nx = rawNx;
            ny = rawNy;
          }
        }

        outN[i] = nx;
        outN[i + 1] = ny;
        outN[i + 2] = 255; // baked AO
        outN[i + 3] = heightVal; // LabPBR 1.3 height in _n.a (>= 1)

        outS[i] = preset.smoothness;
        outS[i + 1] = preset.f0;
        outS[i + 2] = preset.porosity; // strictly < 250
        outS[i + 3] = 255; // strict LabPBR 1.3: 255 = NO emission
      }

      writeRgbaPng(path.join(outBlockDir, `${setName}.png`), width, height, colorPng.data);
      writeRgbaPng(path.join(outBlockDir, `${setName}_n.png`), width, height, outN);
      writeRgbaPng(path.join(outBlockDir, `${setName}_s.png`), width, height, outS);

      pbrSummary.push({
        set: setName,
        size: `${width}x${height}`,
        flipGreen,
        heightRange: [minH, maxH],
        inputBitDepths: {
          color: colorPng.bitDepth,
          normal: normalPng.bitDepth,
          height: heightPng.bitDepth
        }
      });
    }

    // 3. Cloned base diffuse textures + glossy/sentinel + emissive _s.png maps

    // pillar (cloned from plastic.png) -> sentinel 250 (Mat 22)
    const plastic = readDecoded(path.join(upstreamTexturesDir, "block", "plastic.png"));
    writeRgbaPng(path.join(outBlockDir, "pillar.png"), plastic.width, plastic.height, plastic.data);
    writeRgbaPng(
      path.join(outBlockDir, "pillar_s.png"),
      plastic.width,
      plastic.height,
      createUniformSpecular(plastic.width, plastic.height, 230, 120, 250, 255)
    );
    sentinelFiles.push("theback/block/pillar_s.png");

    // red_metal_casing -> sentinel 251 (Mat 23)
    const redMetal = readDecoded(path.join(upstreamTexturesDir, "block", "red_metal_casing.png"));
    writeRgbaPng(
      path.join(outBlockDir, "red_metal_casing_s.png"),
      redMetal.width,
      redMetal.height,
      createUniformSpecular(redMetal.width, redMetal.height, 190, 235, 251, 255)
    );
    sentinelFiles.push("theback/block/red_metal_casing_s.png");

    // window -> sentinel 252 (Mat 25)
    const windowTex = readDecoded(path.join(upstreamTexturesDir, "block", "window.png"));
    writeRgbaPng(
      path.join(outBlockDir, "window_s.png"),
      windowTex.width,
      windowTex.height,
      createUniformSpecular(windowTex.width, windowTex.height, 245, 100, 252, 255)
    );
    sentinelFiles.push("theback/block/window_s.png");

    // emergency_light_red (from emergency_light.png) -> sentinel 253 (Mat 19) + A=250 on lit lens
    const emergencyRed = readDecoded(path.join(upstreamTexturesDir, "block", "emergency_light.png"));
    writeRgbaPng(
      path.join(outBlockDir, "emergency_light_red.png"),
      emergencyRed.width,
      emergencyRed.height,
      emergencyRed.data
    );
    let emergencyRedLensCount = 0;
    writeRgbaPng(
      path.join(outBlockDir, "emergency_light_red_s.png"),
      emergencyRed.width,
      emergencyRed.height,
      createMappedSpecular(emergencyRed, (r, _g, _b, a) => {
        const isLens = a > 0 && r > 200;
        if (isLens) emergencyRedLensCount++;
        return isLens ? [230, 20, 253, 250] : [160, 235, 253, 255];
      })
    );
    sentinelFiles.push("theback/block/emergency_light_red_s.png");
    emissiveFiles.push({ file: "theback/block/emergency_light_red_s.png", emissivePixels: emergencyRedLensCount, emissiveAlpha: 250 });

    // emergency_light_white (preserve white lens RGB!) -> sentinel 253 (Mat 19) + A=250 on lit lens
    const emergencyWhite = readDecoded(
      path.join(upstreamTexturesDir, "block", "emergency_light_white.png")
    );
    writeRgbaPng(
      path.join(outBlockDir, "emergency_light_white.png"),
      emergencyWhite.width,
      emergencyWhite.height,
      emergencyWhite.data
    );
    let emergencyWhiteLensCount = 0;
    writeRgbaPng(
      path.join(outBlockDir, "emergency_light_white_s.png"),
      emergencyWhite.width,
      emergencyWhite.height,
      createMappedSpecular(emergencyWhite, (r, _g, _b, a) => {
        const isLens = a > 0 && r > 200;
        if (isLens) emergencyWhiteLensCount++;
        return isLens ? [230, 20, 253, 250] : [160, 235, 253, 255];
      })
    );
    sentinelFiles.push("theback/block/emergency_light_white_s.png");
    emissiveFiles.push({ file: "theback/block/emergency_light_white_s.png", emissivePixels: emergencyWhiteLensCount, emissiveAlpha: 250 });

    // fluorescent_light_on -> B=0, A=250 on lit pixels
    const fluor = readDecoded(path.join(upstreamTexturesDir, "block", "fluorescent_light.png"));
    writeRgbaPng(
      path.join(outBlockDir, "fluorescent_light_on.png"),
      fluor.width,
      fluor.height,
      fluor.data
    );
    let fluorLitCount = 0;
    writeRgbaPng(
      path.join(outBlockDir, "fluorescent_light_on_s.png"),
      fluor.width,
      fluor.height,
      createMappedSpecular(fluor, (r, g, b, a) => {
        const isLit = a > 0 && r > 200 && g > 200 && b > 200;
        if (isLit) fluorLitCount++;
        return [200, 15, 0, isLit ? 250 : 255];
      })
    );
    emissiveFiles.push({ file: "theback/block/fluorescent_light_on_s.png", emissivePixels: fluorLitCount, emissiveAlpha: 250 });

    // thin_fluorescent_light_on & tiny_fluorescent_light_on -> B=0, A=250 on opaque white pixels
    const thinFluor = readDecoded(
      path.join(upstreamTexturesDir, "block", "thin_fluorescent_light_texture.png")
    );
    for (const name of ["thin_fluorescent_light_on", "tiny_fluorescent_light_on"]) {
      writeRgbaPng(path.join(outBlockDir, `${name}.png`), thinFluor.width, thinFluor.height, thinFluor.data);
      let litCount = 0;
      writeRgbaPng(
        path.join(outBlockDir, `${name}_s.png`),
        thinFluor.width,
        thinFluor.height,
        createMappedSpecular(thinFluor, (_r, _g, _b, a) => {
          const isLit = a > 0;
          if (isLit) litCount++;
          return [200, 15, 0, isLit ? 250 : 255];
        })
      );
      emissiveFiles.push({ file: `theback/block/${name}_s.png`, emissivePixels: litCount, emissiveAlpha: 250 });
    }

    // SkinWalker distorted head -> sentinel 254 (distorted_entity)
    const skinHead = readDecoded(
      path.join(upstreamTexturesDir, "entity", "skinwalker", "final_form_head_texture.png")
    );
    writeRgbaPng(
      path.join(outEntityDir, "skinwalker", "final_form_head_texture_s.png"),
      skinHead.width,
      skinHead.height,
      createUniformSpecular(skinHead.width, skinHead.height, 40, 10, 254, 255)
    );
    sentinelFiles.push("theback/entity/skinwalker/final_form_head_texture_s.png");

    // Smiler eyes fullbright -> B=0, A=254 on visible pixels (a > 0), A=255 on transparent
    for (const smiler of ["smiler", "smiler1", "smiler2"]) {
      const src = readDecoded(path.join(upstreamTexturesDir, "entity", "smiler", `${smiler}.png`));
      let emissiveCount = 0;
      writeRgbaPng(
        path.join(outEntityDir, "smiler", `${smiler}_s.png`),
        src.width,
        src.height,
        createMappedSpecular(src, (_r, _g, _b, a) => {
          const isVisible = a > 0;
          if (isVisible) emissiveCount++;
          return [0, 0, 0, isVisible ? 254 : 255];
        })
      );
      emissiveFiles.push({ file: `theback/entity/smiler/${smiler}_s.png`, emissivePixels: emissiveCount, emissiveAlpha: 254 });
    }

    // 4. Final guardrail check: zero raw *_color.png / *_normal.png / *_height.png files
    const allOutputFiles = collectFilesRecursive(stagingDir);
    const forbidden = allOutputFiles.filter((rel) => /_(color|normal|height)\.png$/i.test(rel));
    if (forbidden.length > 0) {
      throw new Error(`Forbidden raw PBR files in output: ${forbidden.join(", ")}`);
    }
    totalOutputFiles = allOutputFiles.length;

    // Atomically promote stagingDir -> outputDir with backup/rollback
    const hadExisting = fs.existsSync(outputDir);
    if (hadExisting) {
      fs.renameSync(outputDir, backupDir);
    }
    try {
      fs.renameSync(stagingDir, outputDir);
    } catch (swapErr) {
      if (hadExisting && fs.existsSync(backupDir) && !fs.existsSync(outputDir)) {
        fs.renameSync(backupDir, outputDir);
      }
      throw swapErr;
    }
    if (hadExisting) {
      fs.rmSync(backupDir, { recursive: true, force: true });
    }
  } catch (err) {
    fs.rmSync(stagingDir, { recursive: true, force: true });
    throw err;
  }

  return {
    outputDir,
    copiedStandardCount: copiedCount,
    renamedDirt,
    pbrSets: pbrSummary,
    emissiveFiles,
    sentinelFiles,
    totalOutputFiles
  };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const result = packPbr();
  console.log(
    `Packed ${result.pbrSets.length} LabPBR 1.3 sets (${result.pbrSets.length * 3} files), ` +
      `${result.copiedStandardCount} standard textures (dirt renamed=${result.renamedDirt}), ` +
      `${result.emissiveFiles.length} emissive _s maps, ${result.sentinelFiles.length} sentinel _s maps ` +
      `-> ${result.totalOutputFiles} total files in ${result.outputDir}`
  );
  for (const s of result.pbrSets) {
    console.log(
      `  [PBR] ${s.set.padEnd(22)} ${s.size.padEnd(9)} flipG=${String(s.flipGreen).padEnd(5)} ` +
        `h=[${s.heightRange[0]}..${s.heightRange[1]}] inBits=(c:${s.inputBitDepths.color},n:${s.inputBitDepths.normal},h:${s.inputBitDepths.height})`
    );
  }
  for (const e of result.emissiveFiles) {
    console.log(`  [EMISSIVE] ${e.file} alpha=${e.emissiveAlpha} pixels=${e.emissivePixels}`);
  }
  console.log(`  [SENTINELS] ${result.sentinelFiles.join(", ")}`);
}
