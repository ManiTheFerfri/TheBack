import { readFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { inflateSync } from "node:zlib";

const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

const PBR_ROOT = resolve("upstream/src/main/resources/assets/spb-revamped/textures/block/pbr");
const SETS = ["bricks", "crate", "concrete", "road", "pavement", "floor_tiling", "chain_fence"];
const ALPHA_MASKED_SETS = new Set(["chain_fence"]);
const EXPECTED_HANDEDNESS = "OPENGL_PLUS_Y";
const KNOWN_DIRECTX_OVERRIDES = new Set(["floor_tiling"]);

const COLOR_TYPE_INFO = {
  0: { name: "Gray", channels: 1 },
  2: { name: "RGB", channels: 3 },
  3: { name: "Indexed", channels: 1 },
  4: { name: "GA", channels: 2 },
  6: { name: "RGBA", channels: 4 },
};

function paethPredictor(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  if (pb <= pc) return b;
  return c;
}

function decodePng(filePath) {
  const buf = readFileSync(filePath);
  if (buf.length < 8 || !buf.subarray(0, 8).equals(PNG_SIGNATURE)) {
    throw new Error(`Invalid PNG signature: ${filePath}`);
  }

  let offset = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = -1;
  let compression = -1;
  let filterMethod = -1;
  let interlace = -1;
  let seenIhdr = false;
  let seenIend = false;
  let palette = null;
  const idatChunks = [];

  while (offset < buf.length) {
    if (offset + 8 > buf.length) {
      throw new Error(`Truncated PNG chunk header in ${filePath}`);
    }
    const length = buf.readUInt32BE(offset);
    const type = buf.toString("ascii", offset + 4, offset + 8);
    const dataStart = offset + 8;
    const dataEnd = dataStart + length;
    const crcEnd = dataEnd + 4;
    if (crcEnd > buf.length) {
      throw new Error(`Truncated PNG chunk '${type}' in ${filePath}`);
    }
    const data = buf.subarray(dataStart, dataEnd);

    if (type === "IHDR") {
      if (length !== 13) {
        throw new Error(`Invalid IHDR length ${length} in ${filePath}`);
      }
      width = data.readUInt32BE(0);
      height = data.readUInt32BE(4);
      bitDepth = data.readUInt8(8);
      colorType = data.readUInt8(9);
      compression = data.readUInt8(10);
      filterMethod = data.readUInt8(11);
      interlace = data.readUInt8(12);
      seenIhdr = true;
    } else if (type === "PLTE") {
      if (length % 3 !== 0) {
        throw new Error(`Invalid PLTE length ${length} in ${filePath}`);
      }
      palette = Buffer.from(data);
    } else if (type === "IDAT") {
      idatChunks.push(data);
    } else if (type === "IEND") {
      seenIend = true;
      break;
    }

    offset = crcEnd;
  }

  if (!seenIhdr) throw new Error(`Missing IHDR chunk: ${filePath}`);
  if (!seenIend) throw new Error(`Missing IEND chunk: ${filePath}`);
  if (width <= 0 || height <= 0) {
    throw new Error(`Invalid PNG dimensions ${width}x${height}: ${filePath}`);
  }
  if (compression !== 0) {
    throw new Error(`Unsupported PNG compression method ${compression}: ${filePath}`);
  }
  if (filterMethod !== 0) {
    throw new Error(`Unsupported PNG filter method ${filterMethod}: ${filePath}`);
  }
  if (interlace !== 0) {
    throw new Error(`Interlaced PNGs are not supported (interlace=${interlace}): ${filePath}`);
  }

  const info = COLOR_TYPE_INFO[colorType];
  if (!info) {
    throw new Error(`Unsupported PNG colorType ${colorType}: ${filePath}`);
  }
  if (bitDepth !== 8 && bitDepth !== 16) {
    throw new Error(`Unsupported PNG bitDepth ${bitDepth}: ${filePath}`);
  }
  if (colorType === 3) {
    if (bitDepth !== 8) {
      throw new Error(`Unsupported indexed PNG bitDepth ${bitDepth}: ${filePath}`);
    }
    if (!palette) {
      throw new Error(`Indexed PNG missing PLTE chunk: ${filePath}`);
    }
  }

  const channels = info.channels;
  const bpp = Math.max(1, Math.floor((channels * bitDepth) / 8));
  const rowBytes = Math.ceil((width * channels * bitDepth) / 8);
  const expectedLength = height * (1 + rowBytes);
  const inflated = inflateSync(Buffer.concat(idatChunks));

  if (inflated.length !== expectedLength) {
    throw new Error(
      `Unexpected inflated length ${inflated.length} (expected ${expectedLength}) in ${filePath}`
    );
  }

  const raw = new Uint8Array(height * rowBytes);
  for (let y = 0; y < height; y++) {
    const srcRowStart = y * (1 + rowBytes);
    const filter = inflated[srcRowStart];
    const dstRowStart = y * rowBytes;
    const prevRowStart = (y - 1) * rowBytes;

    for (let x = 0; x < rowBytes; x++) {
      const val = inflated[srcRowStart + 1 + x];
      const left = x >= bpp ? raw[dstRowStart + x - bpp] : 0;
      const up = y > 0 ? raw[prevRowStart + x] : 0;
      const upLeft = y > 0 && x >= bpp ? raw[prevRowStart + x - bpp] : 0;

      let recon;
      switch (filter) {
        case 0:
          recon = val;
          break;
        case 1:
          recon = (val + left) & 0xff;
          break;
        case 2:
          recon = (val + up) & 0xff;
          break;
        case 3:
          recon = (val + ((left + up) >> 1)) & 0xff;
          break;
        case 4:
          recon = (val + paethPredictor(left, up, upLeft)) & 0xff;
          break;
        default:
          throw new Error(`Invalid PNG scanline filter ${filter} at row ${y} in ${filePath}`);
      }
      raw[dstRowStart + x] = recon;
    }
  }

  const bytesPerSample = bitDepth / 8;
  const maxVal = bitDepth === 16 ? 65535 : 255;
  const midVal = maxVal / 2;

  const readSample = (pixelByteOffset, channelIndex) => {
    const idx = pixelByteOffset + channelIndex * bytesPerSample;
    if (bitDepth === 16) {
      return (raw[idx] << 8) | raw[idx + 1];
    }
    return raw[idx];
  };

  return {
    width,
    height,
    bitDepth,
    colorType,
    channels,
    format: `${bitDepth}b-${info.name}`,
    maxVal,
    midVal,
    getHeightAt(x, y) {
      const base = y * rowBytes + x * bpp;
      if (colorType === 3) {
        const palIdx = raw[base] * 3;
        if (palIdx + 2 >= palette.length) {
          throw new Error(`Palette index out of range in ${filePath}`);
        }
        return palette[palIdx] / 255;
      }
      // Channel 0 is gray (Gray/GA) or red (RGB/RGBA)
      return readSample(base, 0) / maxVal;
    },
    getNormalChannelAt(x, y, channelIndex) {
      const base = y * rowBytes + x * bpp;
      if (colorType === 3) {
        const palIdx = raw[base] * 3;
        if (palIdx + 2 >= palette.length) {
          throw new Error(`Palette index out of range in ${filePath}`);
        }
        return (palette[palIdx + channelIndex] - 127.5) / 127.5;
      }
      if (colorType !== 2 && colorType !== 6) {
        throw new Error(`Normal map must be RGB/RGBA/Indexed, got ${info.name}: ${filePath}`);
      }
      return (readSample(base, channelIndex) - midVal) / midVal;
    },
    getNormalRedAt(x, y) {
      return this.getNormalChannelAt(x, y, 0);
    },
    getNormalGreenAt(x, y) {
      return this.getNormalChannelAt(x, y, 1);
    },
    getAlphaAt(x, y) {
      const base = y * rowBytes + x * bpp;
      if (colorType === 6) return readSample(base, 3);
      if (colorType === 4) return readSample(base, 1);
      return 255;
    },
  };
}

function analyzeSet(setName) {
  const heightPath = join(PBR_ROOT, setName, `${setName}_height.png`);
  const normalPath = join(PBR_ROOT, setName, `${setName}_normal.png`);
  const hImg = decodePng(heightPath);
  const nImg = decodePng(normalPath);
  const cImg = ALPHA_MASKED_SETS.has(setName)
    ? decodePng(join(PBR_ROOT, setName, `${setName}_color.png`))
    : null;

  if (hImg.width !== nImg.width || hImg.height !== nImg.height) {
    throw new Error(
      `Dimension mismatch for '${setName}': height ${hImg.width}x${hImg.height} vs normal ${nImg.width}x${nImg.height}`
    );
  }
  if (cImg && (cImg.width !== hImg.width || cImg.height !== hImg.height)) {
    throw new Error(
      `Dimension mismatch for '${setName}': color ${cImg.width}x${cImg.height} vs height ${hImg.width}x${hImg.height}`
    );
  }
  if (hImg.width < 3 || hImg.height < 3) {
    throw new Error(
      `Image too small for derivatives (${hImg.width}x${hImg.height}) in '${setName}'`
    );
  }

  let samples = 0;
  let corrX = 0;
  let sumDhx2 = 0;
  let sumNx2 = 0;
  let corrY = 0;
  let sumDhy2 = 0;
  let sumNy2 = 0;

  for (let y = 1; y < hImg.height - 1; y++) {
    for (let x = 1; x < hImg.width - 1; x++) {
      if (cImg) {
        if (
          cImg.getAlphaAt(x, y) <= 128 ||
          cImg.getAlphaAt(x - 1, y) <= 128 ||
          cImg.getAlphaAt(x + 1, y) <= 128 ||
          cImg.getAlphaAt(x, y - 1) <= 128 ||
          cImg.getAlphaAt(x, y + 1) <= 128
        ) {
          continue;
        }
      }
      const dhDx = hImg.getHeightAt(x + 1, y) - hImg.getHeightAt(x - 1, y);
      const nx = nImg.getNormalRedAt(x, y);
      corrX += dhDx * nx;
      sumDhx2 += dhDx * dhDx;
      sumNx2 += nx * nx;

      const dhDy = hImg.getHeightAt(x, y + 1) - hImg.getHeightAt(x, y - 1);
      const ny = nImg.getNormalGreenAt(x, y);
      corrY += dhDy * ny;
      sumDhy2 += dhDy * dhDy;
      sumNy2 += ny * ny;

      if (Math.abs(dhDx) > 1e-4 || Math.abs(dhDy) > 1e-4) {
        samples++;
      }
    }
  }

  const expected = KNOWN_DIRECTX_OVERRIDES.has(setName)
    ? "DIRECTX_MINUS_Y"
    : EXPECTED_HANDEDNESS;

  if (sumDhx2 === 0 || sumNx2 === 0 || sumDhy2 === 0 || sumNy2 === 0) {
    return {
      set: setName,
      dims: `${hImg.width}x${hImg.height}`,
      hFmt: hImg.format,
      nFmt: nImg.format,
      samples,
      rX: NaN,
      rY: NaN,
      verdict: "ZERO_VARIANCE",
      expected,
    };
  }

  const rX = corrX / Math.sqrt(sumDhx2 * sumNx2);
  const rY = corrY / Math.sqrt(sumDhy2 * sumNy2);
  const verdict = rY > 0 ? "OPENGL_PLUS_Y" : rY < 0 ? "DIRECTX_MINUS_Y" : "ZERO_CORR";

  return {
    set: setName,
    dims: `${hImg.width}x${hImg.height}`,
    hFmt: hImg.format,
    nFmt: nImg.format,
    samples,
    rX,
    rY,
    verdict,
    expected,
  };
}

function main() {
  const results = SETS.map(analyzeSet);

  const header = [
    "set".padEnd(14),
    "dims".padEnd(11),
    "hFmt".padEnd(10),
    "nFmt".padEnd(10),
    "samples".padStart(8),
    "rX".padStart(10),
    "rY".padStart(10),
    "verdict".padEnd(16),
    "expected",
  ].join("  ");
  console.log(header);
  console.log("-".repeat(header.length + 12));

  const failures = [];
  for (const r of results) {
    const rxStr = Number.isNaN(r.rX) ? "NaN" : r.rX.toFixed(6);
    const ryStr = Number.isNaN(r.rY) ? "NaN" : r.rY.toFixed(6);
    console.log(
      [
        r.set.padEnd(14),
        r.dims.padEnd(11),
        r.hFmt.padEnd(10),
        r.nFmt.padEnd(10),
        String(r.samples).padStart(8),
        rxStr.padStart(10),
        ryStr.padStart(10),
        r.verdict.padEnd(16),
        r.expected,
      ].join("  ")
    );

    if (r.verdict === "ZERO_VARIANCE" || r.verdict === "ZERO_CORR" || Number.isNaN(r.rX) || Number.isNaN(r.rY)) {
      failures.push(`${r.set}: degenerate variance/correlation (${r.verdict})`);
    } else {
      if (!(r.rX < 0)) {
        failures.push(`${r.set}: expected rX < 0 (inverted height map?), got rX=${r.rX.toFixed(6)}`);
      }
      if (r.verdict !== r.expected) {
        failures.push(`${r.set}: verdict ${r.verdict} != expected ${r.expected}`);
      }
    }
  }

  if (failures.length > 0) {
    for (const msg of failures) {
      console.error(`ERROR: ${msg}`);
    }
    process.exit(1);
  }

  const overridesSummary = [...KNOWN_DIRECTX_OVERRIDES]
    .map((s) => `${s}=DIRECTX_MINUS_Y`)
    .join(", ");
  console.log(`\nUPSTREAM_NORMAL_HANDEDNESS=${EXPECTED_HANDEDNESS} (overrides: ${overridesSummary})`);
}

main();
