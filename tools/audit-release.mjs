#!/usr/bin/env node
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");

const MAX_PLUGIN_BYTES = 5 * 1024 * 1024;       // strictly < 5 MB
const MAX_RP_BYTES = 150 * 1024 * 1024;         // <= 150 MB
const MAX_SHADER_BYTES = 15 * 1024 * 1024;      // strictly < 15 MB

const CORE_RP_FILES = [
  "TheBack-RP-v1_21_9_plus.zip",
  "TheBack-RP-v1_21_4_to_8.zip",
  "TheBack-RP-Legacy.zip",
];
const BM_SOURCES_FILE = "TheBack-BetterModel-Sources.zip";
const BM_PACK_FILE = "TheBack-BetterModel-Pack.zip";
const BM_LEGACY_FILE = "TheBack-BetterModel-Legacy.zip";
const REQUIRED_BBMODELS = [
  "walker.bbmodel",
  "skin_walker_disguise.bbmodel",
  "skin_walker_final.bbmodel",
];
const SHADER_FILES = [
  "TheBack-Shaders-Cinema-GL43.zip",
  "TheBack-Shaders-Compat-GL41.zip",
];

const RP_SHA1_TARGETS = [
  ["v1_21_9_plus", "TheBack-RP-v1_21_9_plus.zip"],
  ["v1_21_4_to_8", "TheBack-RP-v1_21_4_to_8.zip"],
  ["legacy", "TheBack-RP-Legacy.zip"],
  ["bettermodel", BM_PACK_FILE],
  ["bettermodel_legacy", BM_LEGACY_FILE],
];

const CREDIT_TOKENS = ["SpacePotato", "SpacePotatoee", "Herr Chaos", "MetaOne"];
const FORBIDDEN_TERMS = ["LiteBedrock", "LiteBackrooms"];
const SCAN_DIRS = ["theback-plugin", "resourcepack", "shaderpack", "datapack", "models"];
const SKIP_DIR_NAMES = new Set(["node_modules", "build", ".gradle", ".git", "run", ".tools", "dist"]);
const BINARY_EXTS = new Set([
  ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ogg", ".wav", ".mp3",
  ".jar", ".zip", ".nbt", ".gz", ".class", ".ico", ".ttf", ".otf",
  ".woff", ".woff2", ".bin", ".dat", ".mca", ".exe", ".dll", ".so", ".dylib",
]);
const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
const VALID_LEGACY_ROTATION_ANGLES = new Set([-45, -22.5, 0, 22.5, 45]);
const VALID_ROTATION_AXES = new Set(["x", "y", "z"]);
const CRC32_TABLE = new Uint32Array(256);
for (let i = 0; i < 256; i++) {
  let c = i;
  for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
  CRC32_TABLE[i] = c >>> 0;
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = CRC32_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function parseFormatMajor(val) {
  if (typeof val === "number" && Number.isInteger(val)) return val;
  if (
    Array.isArray(val) &&
    val.length === 2 &&
    Number.isInteger(val[0]) &&
    Number.isInteger(val[1])
  ) {
    return val[0];
  }
  return null;
}

function parseSupportedRange(val) {
  if (typeof val === "number" && Number.isInteger(val)) return [val, val];
  if (Array.isArray(val) && val.length === 2) {
    const lo = parseFormatMajor(val[0]);
    const hi = parseFormatMajor(val[1]);
    if (lo !== null && hi !== null) return [lo, hi];
  } else if (val && typeof val === "object") {
    const lo = parseFormatMajor(val.min_inclusive);
    const hi = parseFormatMajor(val.max_inclusive);
    if (lo !== null && hi !== null) return [lo, hi];
  }
  return null;
}

function hashFile(filePath, algo) {
  const h = crypto.createHash(algo);
  h.update(fs.readFileSync(filePath));
  return h.digest("hex");
}

/**
 * Pure-Node ZIP central directory parser (method 0 & 8).
 * Returns Map<entryName, () => Buffer> for lazy extraction.
 */
function openZip(zipPath) {
  const buf = fs.readFileSync(zipPath);
  const minOff = Math.max(0, buf.length - 65557);
  let eocdOffset = -1;
  for (let i = buf.length - 22; i >= minOff; i--) {
    if (
      buf.readUInt32LE(i) === 0x06054b50 &&
      i + 22 + buf.readUInt16LE(i + 20) === buf.length
    ) {
      eocdOffset = i;
      break;
    }
  }
  if (eocdOffset === -1) {
    throw new Error(`Invalid ZIP (missing EOCD signature): ${zipPath}`);
  }
  const totalEntries = buf.readUInt16LE(eocdOffset + 10);
  const cdOffset = buf.readUInt32LE(eocdOffset + 16);
  if (totalEntries === 0xffff || cdOffset === 0xffffffff) {
    throw new Error(`ZIP64 archives are not supported: ${zipPath}`);
  }

  const entries = new Map();
  let ptr = cdOffset;
  for (let i = 0; i < totalEntries; i++) {
    if (ptr + 46 > buf.length || buf.readUInt32LE(ptr) !== 0x02014b50) {
      throw new Error(`Corrupt ZIP central directory at offset ${ptr} in ${zipPath}`);
    }
    const method = buf.readUInt16LE(ptr + 10);
    const expectedCrc = buf.readUInt32LE(ptr + 16);
    const compSize = buf.readUInt32LE(ptr + 20);
    const uncompSize = buf.readUInt32LE(ptr + 24);
    const nameLen = buf.readUInt16LE(ptr + 28);
    const extraLen = buf.readUInt16LE(ptr + 30);
    const commentLen = buf.readUInt16LE(ptr + 32);
    const localOffset = buf.readUInt32LE(ptr + 42);
    const name = buf.toString("utf8", ptr + 46, ptr + 46 + nameLen).replaceAll("\\", "/");
    ptr += 46 + nameLen + extraLen + commentLen;

    if (name.endsWith("/")) continue;

    const readEntry = () => {
      if (localOffset + 30 > buf.length || buf.readUInt32LE(localOffset) !== 0x04034b50) {
        throw new Error(`Corrupt ZIP local header for ${name} in ${zipPath}`);
      }
      const lNameLen = buf.readUInt16LE(localOffset + 26);
      const lExtraLen = buf.readUInt16LE(localOffset + 28);
      const dataStart = localOffset + 30 + lNameLen + lExtraLen;
      if (dataStart + compSize > buf.length) {
        throw new Error(`Truncated ZIP entry ${name} in ${zipPath}`);
      }
      const compData = buf.subarray(dataStart, dataStart + compSize);
      let raw;
      if (method === 0) {
        raw = Buffer.from(compData);
      } else if (method === 8) {
        raw = zlib.inflateRawSync(compData);
      } else {
        throw new Error(`Unsupported ZIP method ${method} for ${name} in ${zipPath}`);
      }
      if (raw.length !== uncompSize) {
        throw new Error(`ZIP size mismatch for ${name} in ${zipPath}: got ${raw.length}, expected ${uncompSize}`);
      }
      const actualCrc = crc32(raw);
      if (actualCrc !== expectedCrc) {
        throw new Error(
          `ZIP CRC-32 mismatch for ${name} in ${zipPath}: got 0x${actualCrc.toString(16)}, expected 0x${expectedCrc.toString(16)}`
        );
      }
      return raw;
    };
    // Verify local header, decompression, size, and CRC-32 eagerly for every entry
    // without retaining all decompressed buffers in memory.
    readEntry();
    entries.set(name, readEntry);
  }
  return entries;
}

/**
 * Decode an 8-bit RGB or RGBA PNG buffer and count pixels with blue channel == 254.
 */
function countBlue254Pixels(pngBuf, label) {
  if (pngBuf.length < 33 || !pngBuf.subarray(0, 8).equals(PNG_SIGNATURE)) {
    throw new Error(`Invalid PNG signature in ${label}`);
  }
  let off = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = 0;
  let interlace = 0;
  const idats = [];

  while (off + 8 <= pngBuf.length) {
    const len = pngBuf.readUInt32BE(off);
    const type = pngBuf.toString("ascii", off + 4, off + 8);
    const dataStart = off + 8;
    const dataEnd = dataStart + len;
    if (dataEnd + 4 > pngBuf.length) {
      throw new Error(`Truncated PNG chunk ${type} in ${label}`);
    }
    const data = pngBuf.subarray(dataStart, dataEnd);
    if (type === "IHDR") {
      width = data.readUInt32BE(0);
      height = data.readUInt32BE(4);
      bitDepth = data[8];
      colorType = data[9];
      interlace = data[12];
    } else if (type === "IDAT") {
      idats.push(data);
    } else if (type === "IEND") {
      break;
    }
    off = dataEnd + 4;
  }

  if (width <= 0 || height <= 0) {
    throw new Error(`Missing IHDR in ${label}`);
  }
  if (bitDepth !== 8 || (colorType !== 2 && colorType !== 6) || interlace !== 0) {
    throw new Error(
      `Unsupported PNG format in ${label} (bitDepth=${bitDepth}, colorType=${colorType}, interlace=${interlace})`
    );
  }

  const bpp = colorType === 6 ? 4 : 3;
  const stride = width * bpp;
  const raw = zlib.inflateSync(Buffer.concat(idats));
  const expectedRaw = height * (stride + 1);
  if (raw.length < expectedRaw) {
    throw new Error(`Truncated PNG IDAT payload in ${label}`);
  }

  const out = Buffer.alloc(height * stride);
  for (let y = 0; y < height; y++) {
    const filter = raw[y * (stride + 1)];
    const rowIn = y * (stride + 1) + 1;
    const rowOut = y * stride;
    for (let x = 0; x < stride; x++) {
      let v = raw[rowIn + x];
      const a = x >= bpp ? out[rowOut + x - bpp] : 0;
      const b = y > 0 ? out[rowOut - stride + x] : 0;
      const c = x >= bpp && y > 0 ? out[rowOut - stride + x - bpp] : 0;
      if (filter === 1) v = (v + a) & 0xff;
      else if (filter === 2) v = (v + b) & 0xff;
      else if (filter === 3) v = (v + ((a + b) >> 1)) & 0xff;
      else if (filter === 4) {
        const p = a + b - c;
        const pa = Math.abs(p - a);
        const pb = Math.abs(p - b);
        const pc = Math.abs(p - c);
        const pr = pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
        v = (v + pr) & 0xff;
      } else if (filter !== 0) {
        throw new Error(`Invalid PNG filter ${filter} in ${label}`);
      }
      out[rowOut + x] = v;
    }
  }

  let blue254 = 0;
  const totalPixels = width * height;
  for (let i = 0; i < totalPixels; i++) {
    if (out[i * bpp + 2] === 254) blue254++;
  }
  return { width, height, blue254, totalPixels };
}

function checkAttribution(label, text, errors, { requireGpl30 = true } = {}) {
  if (requireGpl30 && !text.includes("GPL-3.0")) {
    errors.push(`[GPL] ${label}: missing "GPL-3.0"`);
  }
  for (const token of CREDIT_TOKENS) {
    if (!text.includes(token)) {
      errors.push(`[GPL] ${label}: missing credit "${token}"`);
    }
  }
}

function checkPackMcmetaInZip(zipLabel, entries, errors, formatPolicy = null) {
  if (!entries.has("pack.mcmeta")) {
    errors.push(`[GPL] ${zipLabel}: missing pack.mcmeta`);
    return;
  }
  let parsed;
  try {
    parsed = JSON.parse(entries.get("pack.mcmeta")().toString("utf8"));
  } catch (err) {
    errors.push(`[ZIP] ${zipLabel}: invalid pack.mcmeta JSON (${err.message})`);
    return;
  }
  const pack = parsed?.pack;
  const desc = pack?.description;
  const descText = typeof desc === "string" ? desc : JSON.stringify(desc ?? "");
  checkAttribution(`${zipLabel}:pack.mcmeta`, descText, errors);

  if (!formatPolicy) return;
  if (!pack || typeof pack !== "object") {
    errors.push(`[FORMAT] ${zipLabel}:pack.mcmeta missing "pack" object`);
    return;
  }
  if (formatPolicy.exactPackFormat !== undefined) {
    if (pack.pack_format !== formatPolicy.exactPackFormat) {
      errors.push(
        `[FORMAT] ${zipLabel}:pack.mcmeta pack_format must be ${formatPolicy.exactPackFormat}, got ${JSON.stringify(pack.pack_format)}`
      );
    }
  }
  if (formatPolicy.packFormatRange) {
    const [lo, hi] = formatPolicy.packFormatRange;
    if (typeof pack.pack_format !== "number" || pack.pack_format < lo || pack.pack_format > hi) {
      errors.push(
        `[FORMAT] ${zipLabel}:pack.mcmeta pack_format must be in [${lo}, ${hi}], got ${JSON.stringify(pack.pack_format)}`
      );
    }
  }
  if (formatPolicy.maxMinFormat !== undefined) {
    const minFmt = parseFormatMajor(pack.min_format);
    if (minFmt === null || minFmt > formatPolicy.maxMinFormat) {
      errors.push(
        `[FORMAT] ${zipLabel}:pack.mcmeta min_format must be <= ${formatPolicy.maxMinFormat}, got ${JSON.stringify(pack.min_format)}`
      );
    }
  }
  if (formatPolicy.minMaxFormat !== undefined) {
    const maxFmt = parseFormatMajor(pack.max_format);
    if (maxFmt === null || maxFmt < formatPolicy.minMaxFormat) {
      errors.push(
        `[FORMAT] ${zipLabel}:pack.mcmeta max_format must be >= ${formatPolicy.minMaxFormat}, got ${JSON.stringify(pack.max_format)}`
      );
    }
  }
  if (formatPolicy.supportedMustCover) {
    const [needLo, needHi] = formatPolicy.supportedMustCover;
    const range = parseSupportedRange(pack.supported_formats);
    if (!range || range[0] > needLo || range[1] < needHi) {
      errors.push(
        `[FORMAT] ${zipLabel}:pack.mcmeta supported_formats must cover [${needLo}, ${needHi}], got ${JSON.stringify(pack.supported_formats)}`
      );
    }
  }
}

function checkModelJsonInZip(zipLabel, entries, errors, { rejectLightEmission = false } = {}) {
  for (const [name, readEntry] of entries.entries()) {
    if (!/(?:^|\/)assets\/[^/]+\/models\/.+\.json$/.test(name)) continue;
    let obj;
    try {
      obj = JSON.parse(readEntry().toString("utf8"));
    } catch (err) {
      errors.push(`[MODEL] ${zipLabel}:${name} invalid JSON (${err.message})`);
      continue;
    }
    if (!Array.isArray(obj?.elements)) continue;
    for (let i = 0; i < obj.elements.length; i++) {
      const el = obj.elements[i];
      if (!el || typeof el !== "object") continue;
      if (rejectLightEmission && Object.prototype.hasOwnProperty.call(el, "light_emission")) {
        errors.push(`[MODEL] ${zipLabel}:${name} element[${i}] contains forbidden light_emission`);
      }
      if (el.rotation && typeof el.rotation === "object") {
        if ("x" in el.rotation || "y" in el.rotation || "z" in el.rotation) {
          errors.push(`[MODEL] ${zipLabel}:${name} element[${i}] uses 1.21.11-only Euler rotation {x,y,z}`);
        } else {
          if (!VALID_ROTATION_AXES.has(el.rotation.axis)) {
            errors.push(
              `[MODEL] ${zipLabel}:${name} element[${i}] uses invalid rotation axis ${JSON.stringify(el.rotation.axis)}`
            );
          }
          if (
            el.rotation.angle !== undefined &&
            !VALID_LEGACY_ROTATION_ANGLES.has(el.rotation.angle)
          ) {
            errors.push(
              `[MODEL] ${zipLabel}:${name} element[${i}] uses non-legacy rotation angle ${JSON.stringify(el.rotation.angle)}`
            );
          }
        }
      }
      if (el.faces && typeof el.faces === "object") {
        for (const [faceName, face] of Object.entries(el.faces)) {
          if (!face || typeof face !== "object" || face.uv === undefined) continue;
          if (
            !Array.isArray(face.uv) ||
            face.uv.length !== 4 ||
            face.uv.some((u) => typeof u !== "number" || !Number.isFinite(u) || u < 0 || u > 16)
          ) {
            errors.push(
              `[MODEL] ${zipLabel}:${name} element[${i}].faces.${faceName}.uv invalid (must be 4 finite numbers in [0, 16]): ${JSON.stringify(face.uv)}`
            );
          }
        }
      }
    }
  }
}

function checkBbmodelIdleAnimations(zipLabel, entries, errors) {
  for (const name of REQUIRED_BBMODELS) {
    if (!entries.has(name)) {
      errors.push(`[BM] ${zipLabel}: missing required ${name}`);
      continue;
    }
    let parsed;
    try {
      parsed = JSON.parse(entries.get(name)().toString("utf8"));
    } catch (err) {
      errors.push(`[BM] ${zipLabel}:${name} invalid JSON (${err.message})`);
      continue;
    }
    const anims = Array.isArray(parsed?.animations) ? parsed.animations : [];
    const hasLoopingIdle = anims.some(
      (a) =>
        a &&
        typeof a === "object" &&
        a.name === "idle" &&
        a.loop === "loop" &&
        typeof a.length === "number" &&
        Number.isFinite(a.length) &&
        a.length >= 1.0
    );
    if (!hasLoopingIdle) {
      errors.push(
        `[BM] ${zipLabel}:${name} missing looping "idle" animation with length >= 1.0`
      );
    }
  }
}

function checkSkinWalkerSpecular(zipLabel, entries, errors) {
  const names = [...entries.keys()];
  const hasBmNamespace = names.some((n) => n.startsWith("assets/theback_models/"));
  if (!hasBmNamespace) {
    errors.push(`[BM] ${zipLabel}: missing assets/theback_models/ entries`);
  }

  const headDiffuseCandidates = names.filter(
    (n) =>
      n.startsWith("assets/") &&
      n.includes("final_form_head") &&
      n.endsWith(".png") &&
      !n.endsWith("_s.png") &&
      !n.endsWith("_n.png")
  );

  if (headDiffuseCandidates.length === 0) {
    errors.push(`[LabPBR] ${zipLabel}: missing emitted SkinWalker head diffuse PNG (*final_form_head*.png)`);
    return;
  }

  for (const diffusePath of headDiffuseCandidates) {
    const specPath = diffusePath.replace(/\.png$/, "_s.png");
    if (!entries.has(specPath)) {
      errors.push(`[LabPBR] ${zipLabel}: missing sibling specular map ${specPath} for ${diffusePath}`);
      continue;
    }
    try {
      const info = countBlue254Pixels(entries.get(specPath)(), `${zipLabel}:${specPath}`);
      if (info.blue254 === 0) {
        errors.push(`[LabPBR] ${zipLabel}:${specPath} contains zero pixels with B == 254 sentinel`);
      }
    } catch (err) {
      errors.push(`[LabPBR] ${err.message}`);
    }
  }
}

function scanDirectoryForForbiddenTerms(dirPath, errors) {
  if (!fs.existsSync(dirPath)) return;
  for (const entry of fs.readdirSync(dirPath, { withFileTypes: true })) {
    if (SKIP_DIR_NAMES.has(entry.name)) continue;
    const full = path.join(dirPath, entry.name);
    if (entry.isDirectory()) {
      scanDirectoryForForbiddenTerms(full, errors);
    } else if (entry.isFile()) {
      const ext = path.extname(entry.name).toLowerCase();
      if (BINARY_EXTS.has(ext)) continue;
      const buf = fs.readFileSync(full);
      if (buf.includes(0)) continue; // skip binary files
      const text = buf.toString("utf8");
      const lower = text.toLowerCase();
      for (const term of FORBIDDEN_TERMS) {
        if (lower.includes(term.toLowerCase())) {
          const rel = path.relative(REPO_ROOT, full).replaceAll(path.sep, "/");
          errors.push(`[HYGIENE] Forbidden term "${term}" found in ${rel}`);
        }
      }
    }
  }
}

function checkNoteBlockJsonForTrumpet(zipLabel, entries, errors) {
  const nbEntries = [...entries.keys()].filter((n) =>
    /^assets\/minecraft\/blockstates\/note_block\.json$/.test(n) ||
    /^[^/]+\/assets\/minecraft\/blockstates\/note_block\.json$/.test(n)
  );
  for (const nbPath of nbEntries) {
    let json;
    try {
      json = JSON.parse(entries.get(nbPath)().toString("utf8"));
    } catch (err) {
      errors.push(`[TRUMPET] ${zipLabel}:${nbPath} invalid JSON (${err.message})`);
      continue;
    }
    const checkModels = (val, keyCtx) => {
      if (Array.isArray(val)) {
        for (const item of val) checkModels(item, keyCtx);
      } else if (val && typeof val === "object" && typeof val.model === "string") {
        if (val.model.startsWith("theback:")) {
          errors.push(`[TRUMPET] ${zipLabel}:${nbPath} maps trumpet state (${keyCtx}) to ${val.model}`);
        }
      }
    };
    if (json.variants && typeof json.variants === "object") {
      for (const [k, v] of Object.entries(json.variants)) {
        if (k.toLowerCase().includes("trumpet")) checkModels(v, k);
      }
    }
    if (Array.isArray(json.multipart)) {
      for (const part of json.multipart) {
        const whenStr = JSON.stringify(part.when ?? "").toLowerCase();
        if (whenStr.includes("trumpet")) checkModels(part.apply, whenStr);
      }
    }
  }
}

function parseArgs(argv) {
  let distDir = path.join(REPO_ROOT, "dist");
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--dist") {
      const val = argv[++i];
      if (!val || val.startsWith("--")) {
        throw new Error("Missing value for --dist (expected --dist <dir>)");
      }
      distDir = path.isAbsolute(val) ? val : path.resolve(REPO_ROOT, val);
    } else if (arg.startsWith("--dist=")) {
      const val = arg.slice("--dist=".length);
      if (!val) {
        throw new Error("Missing value for --dist= (expected --dist=<dir>)");
      }
      distDir = path.isAbsolute(val) ? val : path.resolve(REPO_ROOT, val);
    } else {
      throw new Error(`Unknown argument: ${arg}`);
    }
  }
  return { distDir };
}

function main() {
  let distDir;
  try {
    ({ distDir } = parseArgs(process.argv.slice(2)));
  } catch (err) {
    console.error(`RELEASE_AUDIT_FAIL: ${err.message}`);
    process.exit(1);
  }

  const errors = [];

  if (!fs.existsSync(distDir)) {
    console.error(`RELEASE_AUDIT_FAIL: Missing dist/ directory at ${distDir}`);
    process.exit(1);
  }

  const distEntries = fs.readdirSync(distDir, { withFileTypes: true });
  const distFiles = distEntries.filter((e) => e.isFile()).map((e) => e.name);
  const nonFileEntries = distEntries.filter((e) => !e.isFile()).map((e) => e.name);
  for (const name of nonFileEntries) {
    errors.push(`[DIST] Unexpected non-file entry in dist/: ${name}`);
  }
  const pluginJars = distFiles.filter((f) => /^TheBack-plugin-.+\.jar$/.test(f) && !f.endsWith("-thin.jar"));
  const thinJars = distFiles.filter((f) => f.endsWith("-thin.jar"));

  if (thinJars.length > 0) {
    errors.push(`[DIST] Forbidden thin jar(s) found in dist/: ${thinJars.join(", ")}`);
  }
  if (pluginJars.length !== 1) {
    errors.push(`[DIST] Expected exactly 1 TheBack-plugin-*.jar in dist/, found ${pluginJars.length}: ${pluginJars.join(", ")}`);
  }

  const pluginJarName = pluginJars[0] ?? null;
  const requiredArchives = [
    ...(pluginJarName ? [pluginJarName] : []),
    ...CORE_RP_FILES,
    BM_SOURCES_FILE,
    BM_PACK_FILE,
    BM_LEGACY_FILE,
    ...SHADER_FILES,
  ];
  const requiredMeta = ["SHA256SUMS.txt", "RP-SHA1SUMS.json"];

  for (const name of [...requiredArchives, ...requiredMeta]) {
    if (!fs.existsSync(path.join(distDir, name))) {
      errors.push(`[DIST] Missing required dist file: ${name}`);
    }
  }

  const allowedFiles = new Set([...requiredArchives, ...requiredMeta]);
  for (const file of distFiles) {
    if (!allowedFiles.has(file) && !thinJars.includes(file)) {
      errors.push(`[DIST] Unexpected extra file in dist/: ${file}`);
    }
  }

  // 1. RP-SHA1SUMS.json check (5 lowercase keys, 40-char lowercase hex matching disk byte-for-byte)
  const rpSha1Path = path.join(distDir, "RP-SHA1SUMS.json");
  if (fs.existsSync(rpSha1Path)) {
    let rpSha1;
    try {
      rpSha1 = JSON.parse(fs.readFileSync(rpSha1Path, "utf8"));
      const expectedKeys = RP_SHA1_TARGETS.map(([k]) => k).sort();
      const actualKeys = Object.keys(rpSha1).sort();
      if (JSON.stringify(actualKeys) !== JSON.stringify(expectedKeys)) {
        errors.push(`[SHA1] RP-SHA1SUMS.json keys mismatch: expected [${expectedKeys.join(", ")}], got [${actualKeys.join(", ")}]`);
      }
      for (const [key, filename] of RP_SHA1_TARGETS) {
        const val = rpSha1[key];
        if (typeof val !== "string" || !/^[0-9a-f]{40}$/.test(val)) {
          errors.push(`[SHA1] RP-SHA1SUMS.json.${key} must be 40-char lowercase hex, got: ${JSON.stringify(val)}`);
          continue;
        }
        const fp = path.join(distDir, filename);
        if (fs.existsSync(fp)) {
          const actual = hashFile(fp, "sha1");
          if (actual !== val) {
            errors.push(`[SHA1] RP-SHA1SUMS.json.${key} mismatch for ${filename}: recorded=${val}, actual=${actual}`);
          }
        }
      }
    } catch (err) {
      errors.push(`[SHA1] Invalid RP-SHA1SUMS.json: ${err.message}`);
    }
  }

  // 2. SHA256SUMS.txt check
  const sha256Path = path.join(distDir, "SHA256SUMS.txt");
  if (fs.existsSync(sha256Path)) {
    const lines = fs.readFileSync(sha256Path, "utf8").split(/\r?\n/).filter((l) => l.trim().length > 0);
    const seen = new Set();
    for (const line of lines) {
      const m = line.match(/^([0-9a-f]{64})\s+\*?(.+)$/);
      if (!m) {
        errors.push(`[SHA256] Malformed line in SHA256SUMS.txt: "${line}"`);
        continue;
      }
      const [, expectedHash, filename] = m;
      if (seen.has(filename)) {
        errors.push(`[SHA256] Duplicate entry in SHA256SUMS.txt: ${filename}`);
        continue;
      }
      seen.add(filename);
      const fp = path.join(distDir, filename);
      if (!fs.existsSync(fp)) {
        errors.push(`[SHA256] File listed in SHA256SUMS.txt missing from dist/: ${filename}`);
        continue;
      }
      const actual = hashFile(fp, "sha256");
      if (actual !== expectedHash) {
        errors.push(`[SHA256] Hash mismatch for ${filename}: recorded=${expectedHash}, actual=${actual}`);
      }
    }
    for (const arch of requiredArchives) {
      if (!seen.has(arch)) {
        errors.push(`[SHA256] Archive missing from SHA256SUMS.txt: ${arch}`);
      }
    }
  }

  // 3. Budgets & zip inspections
  const sizes = [];
  if (pluginJarName && fs.existsSync(path.join(distDir, pluginJarName))) {
    const fp = path.join(distDir, pluginJarName);
    const bytes = fs.statSync(fp).size;
    sizes.push([pluginJarName, bytes, "< 5 MB"]);
    if (bytes >= MAX_PLUGIN_BYTES) {
      errors.push(`[BUDGET] ${pluginJarName} is ${bytes} bytes (must be < ${MAX_PLUGIN_BYTES})`);
    }
    try {
      const entries = openZip(fp);
      const media = [...entries.keys()].filter((n) => /\.(png|ogg)$/i.test(n));
      if (media.length > 0) {
        errors.push(`[BUDGET] ${pluginJarName} contains forbidden .png/.ogg entries: ${media.slice(0, 10).join(", ")}`);
      }
      if (!entries.has("LICENSE")) {
        errors.push(`[GPL] ${pluginJarName}: missing LICENSE`);
      } else {
        const jarLic = entries.get("LICENSE")().toString("utf8");
        if (!jarLic.includes("GNU GENERAL PUBLIC LICENSE")) {
          errors.push(`[GPL] ${pluginJarName}:LICENSE missing "GNU GENERAL PUBLIC LICENSE"`);
        }
        if (!jarLic.includes("Version 3")) {
          errors.push(`[GPL] ${pluginJarName}:LICENSE missing "Version 3"`);
        }
        if (jarLic.includes("TheBack Copyright")) {
          errors.push(`[GPL] ${pluginJarName}:LICENSE must be verbatim GPL-3.0 (move attribution to NOTICE)`);
        }
      }
      if (!entries.has("NOTICE")) {
        errors.push(`[GPL] ${pluginJarName}: missing NOTICE`);
      } else {
        checkAttribution(
          `${pluginJarName}:NOTICE`,
          entries.get("NOTICE")().toString("utf8"),
          errors,
          { requireGpl30: false }
        );
      }
      if (!entries.has("paper-plugin.yml")) {
        errors.push(`[GPL] ${pluginJarName}: missing paper-plugin.yml`);
      } else {
        checkAttribution(
          `${pluginJarName}:paper-plugin.yml`,
          entries.get("paper-plugin.yml")().toString("utf8"),
          errors
        );
      }
      if (!entries.has("datapack/pack.mcmeta")) {
        errors.push(`[GPL] ${pluginJarName}: missing datapack/pack.mcmeta`);
      } else {
        try {
          const dpJson = JSON.parse(entries.get("datapack/pack.mcmeta")().toString("utf8"));
          const desc = typeof dpJson?.pack?.description === "string"
            ? dpJson.pack.description
            : JSON.stringify(dpJson?.pack?.description ?? "");
          checkAttribution(`${pluginJarName}:datapack/pack.mcmeta`, desc, errors);
        } catch (err) {
          errors.push(`[GPL] ${pluginJarName}: invalid datapack/pack.mcmeta JSON (${err.message})`);
        }
      }
    } catch (err) {
      errors.push(`[ZIP] ${err.message}`);
    }
  }

  const rpFormatPolicies = {
    "TheBack-RP-v1_21_9_plus.zip": { maxMinFormat: 69, minMaxFormat: 104 },
    "TheBack-RP-v1_21_4_to_8.zip": { packFormatRange: [46, 64], supportedMustCover: [46, 64] },
    "TheBack-RP-Legacy.zip": { exactPackFormat: 34, supportedMustCover: [34, 42] },
  };

  for (const rpFile of CORE_RP_FILES) {
    const fp = path.join(distDir, rpFile);
    if (!fs.existsSync(fp)) continue;
    const bytes = fs.statSync(fp).size;
    sizes.push([rpFile, bytes, "<= 150 MB"]);
    if (bytes > MAX_RP_BYTES) {
      errors.push(`[BUDGET] ${rpFile} is ${bytes} bytes (must be <= ${MAX_RP_BYTES})`);
    }
    try {
      const entries = openZip(fp);
      checkPackMcmetaInZip(rpFile, entries, errors, rpFormatPolicies[rpFile]);
      checkModelJsonInZip(rpFile, entries, errors, {
        rejectLightEmission: rpFile === "TheBack-RP-Legacy.zip",
      });
      checkNoteBlockJsonForTrumpet(rpFile, entries, errors);
    } catch (err) {
      errors.push(`[ZIP] ${err.message}`);
    }
  }

  for (const bmFile of [BM_SOURCES_FILE, BM_PACK_FILE, BM_LEGACY_FILE]) {
    const fp = path.join(distDir, bmFile);
    if (!fs.existsSync(fp)) continue;
    const bytes = fs.statSync(fp).size;
    const isPackZip = bmFile === BM_PACK_FILE || bmFile === BM_LEGACY_FILE;
    sizes.push([bmFile, bytes, isPackZip ? "<= 150 MB" : "zip"]);
    if (isPackZip && bytes > MAX_RP_BYTES) {
      errors.push(`[BUDGET] ${bmFile} is ${bytes} bytes (must be <= ${MAX_RP_BYTES})`);
    }
    try {
      const entries = openZip(fp);
      if (isPackZip) {
        const bmPolicy = bmFile === BM_PACK_FILE
          ? { maxMinFormat: 46, minMaxFormat: 104, supportedMustCover: [46, 104] }
          : { exactPackFormat: 34, supportedMustCover: [34, 42] };
        checkPackMcmetaInZip(bmFile, entries, errors, bmPolicy);
        checkModelJsonInZip(bmFile, entries, errors, {
          rejectLightEmission: bmFile === BM_LEGACY_FILE,
        });
        checkSkinWalkerSpecular(bmFile, entries, errors);
        if (bmFile === BM_PACK_FILE) {
          const hasPlayerLimb = [...entries.keys()].some((n) =>
            n.startsWith("assets/theback_models/items/player_limb/")
          );
          if (!hasPlayerLimb) {
            errors.push(
              `[BM] ${bmFile}: missing assets/theback_models/items/player_limb/ entries (ensure module.player-animation is true)`
            );
          }
        }
      } else {
        const bbmodels = [...entries.keys()].filter((n) => n.endsWith(".bbmodel"));
        if (bbmodels.length === 0) {
          errors.push(`[BM] ${bmFile} contains zero .bbmodel files`);
        }
        checkBbmodelIdleAnimations(bmFile, entries, errors);
        if (!entries.has("LICENSE")) {
          errors.push(`[GPL] ${bmFile}: missing LICENSE`);
        } else {
          const lic = entries.get("LICENSE")().toString("utf8");
          if (!lic.includes("GNU GENERAL PUBLIC LICENSE")) {
            errors.push(`[GPL] ${bmFile}:LICENSE missing "GNU GENERAL PUBLIC LICENSE"`);
          }
          if (!lic.includes("Version 3")) {
            errors.push(`[GPL] ${bmFile}:LICENSE missing "Version 3"`);
          }
        }
        if (!entries.has("CREDITS.txt")) {
          errors.push(`[GPL] ${bmFile}: missing CREDITS.txt`);
        } else {
          checkAttribution(
            `${bmFile}:CREDITS.txt`,
            entries.get("CREDITS.txt")().toString("utf8"),
            errors
          );
        }
      }
    } catch (err) {
      errors.push(`[ZIP] ${err.message}`);
    }
  }

  for (const shaderFile of SHADER_FILES) {
    const fp = path.join(distDir, shaderFile);
    if (!fs.existsSync(fp)) continue;
    const bytes = fs.statSync(fp).size;
    sizes.push([shaderFile, bytes, "< 15 MB"]);
    if (bytes >= MAX_SHADER_BYTES) {
      errors.push(`[BUDGET] ${shaderFile} is ${bytes} bytes (must be < ${MAX_SHADER_BYTES})`);
    }
    try {
      const entries = openZip(fp);
      const propsKey = "shaders/shaders.properties";
      if (!entries.has(propsKey)) {
        errors.push(`[GPL] ${shaderFile}: missing ${propsKey}`);
      } else {
        checkAttribution(`${shaderFile}:${propsKey}`, entries.get(propsKey)().toString("utf8"), errors);
      }
      const blockPropsKey = "shaders/block.properties";
      if (!entries.has(blockPropsKey)) {
        errors.push(`[TRUMPET] ${shaderFile}: missing ${blockPropsKey}`);
      } else if (entries.get(blockPropsKey)().toString("utf8").toLowerCase().includes("trumpet")) {
        errors.push(`[TRUMPET] Forbidden "trumpet" occurrence found in ${shaderFile}:${blockPropsKey}`);
      }
    } catch (err) {
      errors.push(`[ZIP] ${err.message}`);
    }
  }

  // 4. Repository GPL-3.0 + credits checks
  const licensePath = path.join(REPO_ROOT, "LICENSE");
  if (!fs.existsSync(licensePath)) {
    errors.push("[GPL] Missing LICENSE");
  } else {
    const lic = fs.readFileSync(licensePath, "utf8");
    if (!lic.includes("GNU GENERAL PUBLIC LICENSE")) {
      errors.push('[GPL] LICENSE missing "GNU GENERAL PUBLIC LICENSE"');
    }
    if (!lic.includes("Version 3")) {
      errors.push('[GPL] LICENSE missing "Version 3"');
    }
    if (lic.includes("TheBack Copyright")) {
      errors.push('[GPL] LICENSE must be verbatim GPL-3.0 (move attribution to NOTICE)');
    }
  }

  const noticePath = path.join(REPO_ROOT, "NOTICE");
  if (!fs.existsSync(noticePath)) {
    errors.push("[GPL] Missing NOTICE");
  } else {
    const notice = fs.readFileSync(noticePath, "utf8");
    checkAttribution("NOTICE", notice, errors, { requireGpl30: false });
  }

  const paperPluginYml = path.join(REPO_ROOT, "theback-plugin", "src", "main", "resources", "paper-plugin.yml");
  if (!fs.existsSync(paperPluginYml)) {
    errors.push("[GPL] Missing theback-plugin/src/main/resources/paper-plugin.yml");
  } else {
    checkAttribution("paper-plugin.yml", fs.readFileSync(paperPluginYml, "utf8"), errors);
  }

  const datapackMcmeta = path.join(REPO_ROOT, "datapack", "pack.mcmeta");
  if (!fs.existsSync(datapackMcmeta)) {
    errors.push("[GPL] Missing datapack/pack.mcmeta");
  } else {
    try {
      const dpJson = JSON.parse(fs.readFileSync(datapackMcmeta, "utf8"));
      const desc = typeof dpJson?.pack?.description === "string"
        ? dpJson.pack.description
        : JSON.stringify(dpJson?.pack?.description ?? "");
      checkAttribution("datapack/pack.mcmeta", desc, errors);
    } catch (err) {
      errors.push(`[GPL] Invalid datapack/pack.mcmeta JSON: ${err.message}`);
    }
  }

  const readmePath = path.join(REPO_ROOT, "README.md");
  if (!fs.existsSync(readmePath)) {
    errors.push("[GPL] Missing README.md");
  } else {
    checkAttribution("README.md", fs.readFileSync(readmePath, "utf8"), errors);
  }

  // 5. Hygiene: forbidden LiteBedrock / LiteBackrooms
  for (const dir of SCAN_DIRS) {
    scanDirectoryForForbiddenTerms(path.join(REPO_ROOT, dir), errors);
  }

  // 6. Trumpet guard in carrier-manifest.json and block.properties
  const carrierManifestPath = path.join(REPO_ROOT, "resourcepack", "carrier-manifest.json");
  if (fs.existsSync(carrierManifestPath)) {
    const raw = fs.readFileSync(carrierManifestPath, "utf8");
    if (raw.toLowerCase().includes("trumpet")) {
      errors.push('[TRUMPET] Forbidden "trumpet" occurrence found in resourcepack/carrier-manifest.json');
    }
  } else {
    errors.push("[TRUMPET] Missing resourcepack/carrier-manifest.json");
  }

  const blockPropsPath = path.join(REPO_ROOT, "shaderpack", "shaders", "block.properties");
  if (fs.existsSync(blockPropsPath)) {
    const raw = fs.readFileSync(blockPropsPath, "utf8");
    if (raw.toLowerCase().includes("trumpet")) {
      errors.push('[TRUMPET] Forbidden "trumpet" occurrence found in shaderpack/shaders/block.properties');
    }
  } else {
    errors.push("[TRUMPET] Missing shaderpack/shaders/block.properties");
  }

  if (errors.length > 0) {
    console.error(`RELEASE_AUDIT_FAIL (${errors.length} issue${errors.length === 1 ? "" : "s"}):`);
    for (const e of errors) console.error(`  - ${e}`);
    process.exit(1);
  }

  console.log("RELEASE_AUDIT_PASS");
  console.log(`Artifacts verified in ${distDir}:`);
  for (const [name, bytes, budget] of sizes) {
    const mb = (bytes / (1024 * 1024)).toFixed(2);
    console.log(`  ${name.padEnd(36)} ${String(bytes).padStart(10)} B (${mb} MB) [${budget}]`);
  }
}

main();
