import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const shaderpackRoot = __dirname;
const repoRoot = path.resolve(shaderpackRoot, '..');
const shadersDir = path.join(shaderpackRoot, 'shaders');
const texturesOutDir = path.join(shadersDir, 'textures');
const upstreamTexDir = path.join(
  repoRoot,
  'upstream',
  'src',
  'main',
  'resources',
  'assets',
  'spb-revamped',
  'textures',
  'shaders'
);
const manifestPath = path.join(repoRoot, 'resourcepack', 'carrier-manifest.json');
const decisionsPath = path.join(repoRoot, 'docs', 'phase-0-decisions.json');
const buildDir = path.join(shaderpackRoot, 'build');

const SHADER_PNGS = [
  'rnoisedir.png',
  'rnoise.png',
  'puddle_noise.png',
  'puddle_noise2.png',
  'water_normal.png',
  'water_noise.png',
  'caustics3.png',
  'super_noise.png',
  'clouds2.png',
  'stars.png',
  'vhs_noise.png',
  'you_cant_escape.png',
  'creepy_face1.png',
  'creepy_face2.png',
];

const SHADER_MCMETAS = [
  'puddle_noise.png.mcmeta',
  'water_noise.png.mcmeta',
  'water_normal.png.mcmeta',
];

const FIXED_BLOCK_ENTRIES = new Map([
  [16, 'minecraft:light:level=10'],
  [19, 'minecraft:light:level=3'],
  [20, 'minecraft:light:level=9'],
  [27, 'minecraft:light:level=4'],
  [28, 'minecraft:light:level=5'],
  [29, 'minecraft:light:level=6'],
  [30, 'minecraft:light:level=7'],
  [31, 'minecraft:light:level=8'],
  [102, 'minecraft:light:level=14 minecraft:light:level=12'],
  [103, 'minecraft:light:level=13'],
  [104, 'minecraft:light:level=15 minecraft:light:level=11 minecraft:tripwire'],
  [207, 'minecraft:water'],
]);

const MAX_ZIP_BYTES = 15 * 1024 * 1024;

// Precomputed CRC32 lookup table for deterministic pure-Node ZIP creation
const CRC32_TABLE = new Uint32Array(256);
for (let i = 0; i < 256; i++) {
  let c = i;
  for (let k = 0; k < 8; k++) {
    c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
  }
  CRC32_TABLE[i] = c >>> 0;
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c = CRC32_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

function collectFiles(dir, baseDir = dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectFiles(full, baseDir));
    } else if (entry.isFile()) {
      results.push({
        fullPath: full,
        relPath: path.relative(baseDir, full).replaceAll(path.sep, '/'),
      });
    }
  }
  return results;
}

function writeZip(sourceDir, zipPath) {
  const files = collectFiles(sourceDir);
  const localParts = [];
  const centralParts = [];
  let offset = 0;

  // Deterministic DOS timestamp: 2026-01-01 00:00:00
  const dosTime = 0x0000;
  const dosDate = ((2026 - 1980) << 9) | (1 << 5) | 1;

  for (const file of files) {
    const nameBuf = Buffer.from(file.relPath, 'utf8');
    const raw = fs.readFileSync(file.fullPath);
    const compressed = zlib.deflateRawSync(raw, { level: 9 });
    const useStore = compressed.length >= raw.length;
    const payload = useStore ? raw : compressed;
    const method = useStore ? 0 : 8;
    const checksum = crc32(raw);

    const localHeader = Buffer.alloc(30);
    localHeader.writeUInt32LE(0x04034b50, 0); // signature
    localHeader.writeUInt16LE(20, 4);         // version needed
    localHeader.writeUInt16LE(0x0800, 6);     // UTF-8 flag
    localHeader.writeUInt16LE(method, 8);     // compression method
    localHeader.writeUInt16LE(dosTime, 10);
    localHeader.writeUInt16LE(dosDate, 12);
    localHeader.writeUInt32LE(checksum, 14);
    localHeader.writeUInt32LE(payload.length, 18);
    localHeader.writeUInt32LE(raw.length, 22);
    localHeader.writeUInt16LE(nameBuf.length, 26);
    localHeader.writeUInt16LE(0, 28);         // extra length

    localParts.push(localHeader, nameBuf, payload);

    const centralHeader = Buffer.alloc(46);
    centralHeader.writeUInt32LE(0x02014b50, 0); // signature
    centralHeader.writeUInt16LE(20, 4);         // version made by
    centralHeader.writeUInt16LE(20, 6);         // version needed
    centralHeader.writeUInt16LE(0x0800, 8);     // UTF-8 flag
    centralHeader.writeUInt16LE(method, 10);
    centralHeader.writeUInt16LE(dosTime, 12);
    centralHeader.writeUInt16LE(dosDate, 14);
    centralHeader.writeUInt32LE(checksum, 16);
    centralHeader.writeUInt32LE(payload.length, 20);
    centralHeader.writeUInt32LE(raw.length, 24);
    centralHeader.writeUInt16LE(nameBuf.length, 28);
    centralHeader.writeUInt16LE(0, 30);         // extra length
    centralHeader.writeUInt16LE(0, 32);         // comment length
    centralHeader.writeUInt16LE(0, 34);         // disk number
    centralHeader.writeUInt16LE(0, 36);         // internal attr
    centralHeader.writeUInt32LE(0, 38);         // external attr
    centralHeader.writeUInt32LE(offset, 42);    // local header offset

    centralParts.push(centralHeader, nameBuf);
    offset += localHeader.length + nameBuf.length + payload.length;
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

  const out = Buffer.concat([...localParts, centralBuf, eocd]);
  fs.writeFileSync(zipPath, out);
  return out.length;
}

function copyShaderTextures() {
  fs.mkdirSync(texturesOutDir, { recursive: true });
  for (const name of [...SHADER_PNGS, ...SHADER_MCMETAS]) {
    const src = path.join(upstreamTexDir, name);
    if (!fs.existsSync(src)) {
      throw new Error(`Missing upstream shader texture asset: ${src}`);
    }
    const dst = path.join(texturesOutDir, name);
    fs.copyFileSync(src, dst);
  }
}

function generateBlockProperties() {
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  const byId = new Map();
  const seenTokens = new Map();

  for (const [id, val] of FIXED_BLOCK_ENTRIES) {
    byId.set(id, val.split(/\s+/).filter(Boolean));
    for (const tok of byId.get(id)) {
      if (seenTokens.has(tok)) {
        throw new Error(`Duplicate fixed blockstate token ${tok}`);
      }
      seenTokens.set(tok, id);
    }
  }

  for (const [blockName, info] of Object.entries(manifest.blocks)) {
    for (const state of info.states) {
      const instrument = state.carrierProps?.instrument;
      if (instrument && instrument.startsWith('trumpet')) {
        throw new Error(`Forbidden trumpet* instrument on ${blockName}: ${instrument}`);
      }
      if (!state.mcEntity || state.mcEntity === 0) continue;
      if (state.carrierBlock !== 'minecraft:note_block' && state.carrierBlock !== 'minecraft:tinted_glass') {
        throw new Error(`Unexpected carrierBlock ${state.carrierBlock} for ${blockName} mcEntity=${state.mcEntity}`);
      }
      if (FIXED_BLOCK_ENTRIES.has(state.mcEntity)) {
        throw new Error(`Manifest mcEntity ${state.mcEntity} (${blockName}) collides with fixed block ID`);
      }

      const propParts = Object.entries(state.carrierProps ?? {})
        .sort(([a], [b]) => a.localeCompare(b))
        .map(([k, v]) => `${k}=${v}`);
      const token = [state.carrierBlock, ...propParts].join(':');
      if (seenTokens.has(token)) {
        throw new Error(`Duplicate blockstate token ${token} (mcEntity ${seenTokens.get(token)} vs ${state.mcEntity})`);
      }
      seenTokens.set(token, state.mcEntity);
      if (!byId.has(state.mcEntity)) byId.set(state.mcEntity, []);
      byId.get(state.mcEntity).push(token);
    }
  }

  const lines = [
    '# Auto-generated by shaderpack/build-shaders.mjs from resourcepack/carrier-manifest.json',
    '# Do not edit manually.',
    '',
  ];
  const sortedIds = [...byId.keys()].sort((a, b) => a - b);
  for (const id of sortedIds) {
    lines.push(`block.${id} = ${byId.get(id).join(' ')}`);
  }
  lines.push('');
  lines.push('layer.solid = minecraft:tinted_glass');
  lines.push('');

  fs.mkdirSync(shadersDir, { recursive: true });
  fs.writeFileSync(path.join(shadersDir, 'block.properties'), lines.join('\n'), 'utf8');
}

function generateConfigGlsl() {
  const decisions = JSON.parse(fs.readFileSync(decisionsPath, 'utf8'));
  let useFallback;
  if (decisions.worldDayCrossVersion === 'NATIVE_WORLDDAY') {
    useFallback = 0;
  } else if (decisions.worldDayCrossVersion === 'FALLBACK_WORLDTIME_NON_SUNLIT') {
    useFallback = 1;
  } else {
    throw new Error(`Unsupported worldDayCrossVersion: ${decisions.worldDayCrossVersion}`);
  }

  const libDir = path.join(shadersDir, 'lib');
  fs.mkdirSync(libDir, { recursive: true });
  const content = [
    '// Auto-generated by shaderpack/build-shaders.mjs from docs/phase-0-decisions.json',
    `#define USE_WORLDTIME_FALLBACK ${useFallback}`,
    '',
  ].join('\n');
  fs.writeFileSync(path.join(libDir, 'config_generated.glsl'), content, 'utf8');
}

function stampEntryStub(content, profile) {
  const targetVersion = profile === 'GL41_COMPAT' ? '#version 410 core' : '#version 430 core';
  const targetMacro = `#define ${profile}`;
  const lines = content.replace(/\r\n/g, '\n').split('\n');
  const filtered = lines.filter((line) => {
    const trimmed = line.trim();
    if (/^#version\b/.test(trimmed)) return false;
    if (/^#define\s+(GL43_CINEMA|GL41_COMPAT)\b/.test(trimmed)) return false;
    return true;
  });
  return [targetVersion, targetMacro, ...filtered].join('\n');
}

function transformCompatProperties(content) {
  const out = [];
  for (const rawLine of content.replace(/\r\n/g, '\n').split('\n')) {
    const trimmed = rawLine.trim();
    if (out.length === 0 && rawLine.includes('Cinema GL 4.3')) {
      out.push(rawLine.replace('Cinema GL 4.3', 'Compat GL 4.1'));
      continue;
    }
    if (trimmed.startsWith('image.') || trimmed.startsWith('bufferObject.')) {
      continue;
    }
    if (trimmed.startsWith('iris.features.required')) {
      const eq = rawLine.indexOf('=');
      const feats = rawLine
        .slice(eq + 1)
        .trim()
        .split(/\s+/)
        .filter((f) => f && f !== 'CUSTOM_IMAGES' && f !== 'SSBO' && f !== 'COMPUTE_SHADERS');
      out.push(`iris.features.required = ${feats.join(' ')}`);
      continue;
    }
    out.push(rawLine);
  }
  return out.join('\n');
}

function stageVariant(variantDirName, profile) {
  const outRoot = path.join(buildDir, variantDirName);
  const outShaders = path.join(outRoot, 'shaders');
  fs.rmSync(outRoot, { recursive: true, force: true });
  fs.mkdirSync(outShaders, { recursive: true });

  const files = collectFiles(shadersDir);
  for (const file of files) {
    const ext = path.extname(file.relPath).toLowerCase();
    const isCompute = ext === '.csh';
    const isEntryStub = ext === '.vsh' || ext === '.fsh' || ext === '.csh';

    if (profile === 'GL41_COMPAT' && isCompute) {
      continue;
    }

    const dst = path.join(outShaders, file.relPath);
    fs.mkdirSync(path.dirname(dst), { recursive: true });

    if (isEntryStub) {
      const src = fs.readFileSync(file.fullPath, 'utf8');
      fs.writeFileSync(dst, stampEntryStub(src, profile), 'utf8');
    } else if (profile === 'GL41_COMPAT' && file.relPath === 'shaders.properties') {
      const src = fs.readFileSync(file.fullPath, 'utf8');
      fs.writeFileSync(dst, transformCompatProperties(src), 'utf8');
    } else {
      fs.copyFileSync(file.fullPath, dst);
    }
  }

  return outRoot;
}

function main() {
  copyShaderTextures();
  generateBlockProperties();
  generateConfigGlsl();

  fs.mkdirSync(buildDir, { recursive: true });

  const cinemaDir = stageVariant('Cinema-GL43', 'GL43_CINEMA');
  const compatDir = stageVariant('Compat-GL41', 'GL41_COMPAT');

  const cinemaZip = path.join(buildDir, 'TheBack-Shaders-Cinema-GL43.zip');
  const compatZip = path.join(buildDir, 'TheBack-Shaders-Compat-GL41.zip');

  const cinemaSize = writeZip(cinemaDir, cinemaZip);
  const compatSize = writeZip(compatDir, compatZip);

  for (const [label, size] of [
    ['TheBack-Shaders-Cinema-GL43.zip', cinemaSize],
    ['TheBack-Shaders-Compat-GL41.zip', compatSize],
  ]) {
    if (size >= MAX_ZIP_BYTES) {
      throw new Error(`${label} exceeds 15 MB limit: ${size} bytes`);
    }
  }

  console.log(
    `SHADERS_BUILT: Cinema-GL43=${cinemaSize} B | Compat-GL41=${compatSize} B`
  );
}

main();
