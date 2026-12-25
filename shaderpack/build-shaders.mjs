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

const COMPAT_STRIPPED_LIBS = new Set([
  'lib/voxel_lights.glsl',
  'lib/dda_voxel.glsl',
]);

const COMPAT_STRIPPED_INCLUDES = new Set([
  '/lib/voxel_lights.glsl',
  '/lib/dda_voxel.glsl',
]);

const COMPAT_MEDIUM_DEFAULTS = new Map([
  ['POM_STEPS', '0'],
  ['SSR_STEPS', '90'],
  ['SSAO_SAMPLES', '10'],
  ['GRASS_SHELLS', '16'],
  ['MOTION_BLUR_SAMPLES', '16'],
  ['VOLUMETRIC_LIGHT', '1'],
  ['PUDDLES', '1'],
  ['LEVEL1_FOG', '1'],
]);

const FORBIDDEN_COMPAT_PATTERNS = [
  ['GL43_CINEMA', /\bGL43_CINEMA\b/],
  ['imageAtomicOr', /\bimageAtomicOr\b/],
  ['atomicAdd', /\batomicAdd\b/],
  ['imageStore', /\bimageStore\b/],
  ['layout(r32ui)', /layout\s*\(\s*r32ui\b/],
  ['layout(r8)', /layout\s*\(\s*r8\b/],
  ['layout(std430)', /layout\s*\(\s*std430\b/],
  ['uimage3D', /\buimage3D\b/],
  ['image2D', /\bimage2D\b/],
  ['usampler3D', /\busampler3D\b/],
  ['voxelizeLightBlocks', /\bvoxelizeLightBlocks\b/],
  ['shadow.culling = reversed', /\bshadow\.culling\s*=\s*reversed\b/],
  ['REVERSED_CULLING', /\bREVERSED_CULLING\b/],
  ['#version 430', /#version\s+430\b/],
];

const FORBIDDEN_COMPAT_CODE_PATTERNS = [
  ['std430', /\bstd430\b/],
  ['r32ui', /\br32ui\b/],
  ['bufferObject.', /\bbufferObject\./],
  ['image.', /\bimage\./],
  ['CUSTOM_IMAGES', /\bCUSTOM_IMAGES\b/],
  ['SSBO', /\bSSBO\b/],
  ['COMPUTE_SHADERS', /\bCOMPUTE_SHADERS\b/],
];

const TEXT_EXTENSIONS = new Set(['.glsl', '.vsh', '.fsh', '.csh', '.gsh', '.properties', '.lang', '.txt', '.md']);

function stripLineAndBlockComments(text) {
  return text
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/.*$/gm, '');
}

function evalGl43Guard(directive, expr) {
  const c = expr.replace(/\s+/g, ' ').trim();
  if (directive === 'ifdef') {
    if (c === 'GL43_CINEMA') return false;
    if (c === 'GL41_COMPAT') return true;
    return null;
  }
  if (directive === 'ifndef') {
    if (c === 'GL43_CINEMA') return true;
    if (c === 'GL41_COMPAT') return false;
    return null;
  }
  if (directive === 'if' || directive === 'elif') {
    if (/^defined\s*\(\s*GL43_CINEMA\s*\)$/.test(c) || /^defined\s+GL43_CINEMA$/.test(c)) return false;
    if (/^!\s*defined\s*\(\s*GL43_CINEMA\s*\)$/.test(c) || /^!\s*defined\s+GL43_CINEMA$/.test(c)) return true;
    if (/^defined\s*\(\s*GL41_COMPAT\s*\)$/.test(c) || /^defined\s+GL41_COMPAT$/.test(c)) return true;
    if (/^!\s*defined\s*\(\s*GL41_COMPAT\s*\)$/.test(c) || /^!\s*defined\s+GL41_COMPAT$/.test(c)) return false;
    return null;
  }
  return null;
}

function stripGl43CinemaBlocks(source, fileLabel) {
  const lines = source.replace(/\r\n/g, '\n').split('\n');
  const out = [];
  // Each frame: { parentActive, managed, seenElse, taken, active }
  const stack = [];
  const isParentActive = () => (stack.length === 0 ? true : stack[stack.length - 1].active);
  let inBlockComment = false;

  for (let idx = 0; idx < lines.length; idx++) {
    const line = lines[idx];
    let codePart = '';
    let j = 0;
    while (j < line.length) {
      if (inBlockComment) {
        const end = line.indexOf('*/', j);
        if (end === -1) {
          j = line.length;
        } else {
          inBlockComment = false;
          j = end + 2;
          codePart += ' ';
        }
      } else if (line[j] === '/' && line[j + 1] === '/') {
        break;
      } else if (line[j] === '/' && line[j + 1] === '*') {
        inBlockComment = true;
        j += 2;
        codePart += ' ';
      } else {
        codePart += line[j];
        j++;
      }
    }

    const dirMatch = codePart.match(/^\s*#\s*(ifdef|ifndef|if|elif|else|endif)\b(.*)$/);

    if (dirMatch) {
      const directive = dirMatch[1];
      const rest = dirMatch[2].trim();

      if (directive === 'ifdef' || directive === 'ifndef' || directive === 'if') {
        const parentActive = isParentActive();
        if (!parentActive) {
          stack.push({ parentActive: false, managed: false, seenElse: false, taken: false, active: false });
          continue;
        }
        const evalResult = evalGl43Guard(directive, rest);
        if (evalResult !== null) {
          stack.push({
            parentActive: true,
            managed: true,
            seenElse: false,
            taken: evalResult,
            active: evalResult,
          });
          continue;
        }
        if (/\b(GL43_CINEMA|GL41_COMPAT)\b/.test(rest)) {
          throw new Error(`Unsupported compound GL43/GL41 preprocessor guard in ${fileLabel}:${idx + 1}: ${line}`);
        }
        stack.push({ parentActive: true, managed: false, seenElse: false, taken: false, active: true });
        out.push(line);
        continue;
      }

      if (directive === 'elif') {
        if (stack.length === 0) {
          throw new Error(`Unmatched #elif in ${fileLabel}:${idx + 1}`);
        }
        const frame = stack[stack.length - 1];
        if (!frame.parentActive) {
          continue;
        }
        if (frame.seenElse) {
          throw new Error(`#elif after #else in ${fileLabel}:${idx + 1}`);
        }
        if (frame.managed) {
          if (frame.taken) {
            frame.active = false;
          } else {
            const evalResult = evalGl43Guard('elif', rest);
            if (evalResult === null) {
              throw new Error(`Unsupported #elif guard following GL43/GL41 branch in ${fileLabel}:${idx + 1}: ${line}`);
            }
            frame.active = evalResult;
            frame.taken = evalResult;
          }
          continue;
        }
        if (/\b(GL43_CINEMA|GL41_COMPAT)\b/.test(rest)) {
          throw new Error(`Unsupported #elif GL43/GL41 guard inside unmanaged #if in ${fileLabel}:${idx + 1}: ${line}`);
        }
        frame.active = true;
        out.push(line);
        continue;
      }

      if (directive === 'else') {
        if (stack.length === 0) {
          throw new Error(`Unmatched #else in ${fileLabel}:${idx + 1}`);
        }
        const frame = stack[stack.length - 1];
        if (!frame.parentActive) {
          continue;
        }
        if (frame.seenElse) {
          throw new Error(`Duplicate #else in ${fileLabel}:${idx + 1}`);
        }
        frame.seenElse = true;
        if (frame.managed) {
          frame.active = !frame.taken;
          frame.taken = true;
          continue;
        }
        frame.active = true;
        out.push(line);
        continue;
      }

      if (directive === 'endif') {
        if (stack.length === 0) {
          throw new Error(`Unmatched #endif in ${fileLabel}:${idx + 1}`);
        }
        const frame = stack.pop();
        if (frame.parentActive && !frame.managed) {
          out.push(line);
        }
        continue;
      }
    }

    if (!isParentActive()) {
      continue;
    }

    const incMatch = codePart.trim().match(/^#include\s+"(\/[^"]+)"\s*$/);
    if (incMatch && COMPAT_STRIPPED_INCLUDES.has(incMatch[1])) {
      continue;
    }

    out.push(line);
  }

  if (stack.length !== 0) {
    throw new Error(`Unclosed preprocessor conditional(s) (${stack.length}) at EOF in ${fileLabel}`);
  }

  return out.join('\n');
}

function applyCompatMediumDefaults(source) {
  let out = source;
  for (const [optName, value] of COMPAT_MEDIUM_DEFAULTS) {
    const re = new RegExp(`^(\\s*#define\\s+${optName}\\s+)(\\S+)(.*)$`, 'gm');
    out = out.replace(re, `$1${value}$3`);
  }
  return out;
}

function transformCompatProperties(content) {
  const out = [];
  for (const rawLine of content.replace(/\r\n/g, '\n').split('\n')) {
    const trimmed = rawLine.trim();
    if (/^# TheBack Iris Shader Pack.*$/.test(rawLine)) {
      out.push('# TheBack Iris Shader Pack — Compat GL 4.1');
      continue;
    }
    if (
      trimmed.startsWith('image.') ||
      trimmed.startsWith('bufferObject.') ||
      /^voxelizeLightBlocks\b/.test(trimmed) ||
      /^shadow\.culling\s*=\s*reversed\b/.test(trimmed)
    ) {
      continue;
    }
    if (trimmed.startsWith('iris.features.required')) {
      const eq = rawLine.indexOf('=');
      const feats = rawLine
        .slice(eq + 1)
        .trim()
        .split(/\s+/)
        .filter((f) => f && f !== 'CUSTOM_IMAGES' && f !== 'SSBO' && f !== 'COMPUTE_SHADERS' && f !== 'REVERSED_CULLING');
      out.push(`iris.features.required = ${feats.join(' ')}`);
      continue;
    }
    out.push(rawLine);
  }
  return out.join('\n');
}

function assertCompatClean(outShaders) {
  const files = collectFiles(outShaders);
  const errors = [];
  let sawEvalProceduralBirds = false;
  let sawGetShadow1Tap = false;
  let sawPrevModelViewFallback = false;

  for (const file of files) {
    const lowerRel = file.relPath.toLowerCase();
    const ext = path.extname(lowerRel);

    if (ext === '.csh' || ext === '.gsh' || lowerRel.endsWith('.csh.glsl')) {
      errors.push(`Forbidden compute/geometry shader in Compat-GL41: ${file.relPath}`);
      continue;
    }
    if (COMPAT_STRIPPED_LIBS.has(file.relPath)) {
      errors.push(`Forbidden GL43-only lib in Compat-GL41: ${file.relPath}`);
      continue;
    }
    if (!TEXT_EXTENSIONS.has(ext)) continue;

    const text = fs.readFileSync(file.fullPath, 'utf8');
    if (file.relPath === 'lib/birds.glsl' && text.includes('evalProceduralBirds')) {
      sawEvalProceduralBirds = true;
    }
    if (file.relPath === 'lib/shadows.glsl' && text.includes('getShadow1Tap')) {
      sawGetShadow1Tap = true;
    }
    if (file.relPath === 'lib/flashlight.glsl' && text.includes('gbufferPreviousModelView')) {
      sawPrevModelViewFallback = true;
    }

    for (const [label, re] of FORBIDDEN_COMPAT_PATTERNS) {
      if (re.test(text)) {
        errors.push(`Forbidden GL43 token '${label}' found in Compat-GL41/${file.relPath}`);
      }
    }

    const codeOnly = file.relPath === 'shaders.properties' ? text : stripLineAndBlockComments(text);
    for (const [label, re] of FORBIDDEN_COMPAT_CODE_PATTERNS) {
      if (re.test(codeOnly)) {
        errors.push(`Forbidden GL43 directive/code token '${label}' found in Compat-GL41/${file.relPath}`);
      }
    }
  }

  if (!sawEvalProceduralBirds) {
    errors.push('Compat-GL41 self-assertion failed: evalProceduralBirds missing from lib/birds.glsl');
  }
  if (!sawGetShadow1Tap) {
    errors.push('Compat-GL41 self-assertion failed: getShadow1Tap missing from lib/shadows.glsl');
  }
  if (!sawPrevModelViewFallback) {
    errors.push('Compat-GL41 self-assertion failed: gbufferPreviousModelView fallback missing from lib/flashlight.glsl');
  }

  if (errors.length > 0) {
    throw new Error(`Compat-GL41 self-assertions failed:\n- ${errors.join('\n- ')}`);
  }
}

function stageVariant(variantDirName, profile) {
  const outRoot = path.join(buildDir, variantDirName);
  const outShaders = path.join(outRoot, 'shaders');
  fs.rmSync(outRoot, { recursive: true, force: true });
  fs.mkdirSync(outShaders, { recursive: true });

  const files = collectFiles(shadersDir);
  for (const file of files) {
    const lowerRel = file.relPath.toLowerCase();
    const ext = path.extname(lowerRel);
    const isComputeOrGeom = ext === '.csh' || ext === '.gsh' || lowerRel.endsWith('.csh.glsl');
    const isEntryStub = ext === '.vsh' || ext === '.fsh' || ext === '.csh';
    const isGlslSource = ext === '.glsl' || ext === '.vsh' || ext === '.fsh';

    if (profile === 'GL41_COMPAT') {
      if (isComputeOrGeom || COMPAT_STRIPPED_LIBS.has(file.relPath)) {
        continue;
      }
    }

    const dst = path.join(outShaders, file.relPath);
    fs.mkdirSync(path.dirname(dst), { recursive: true });

    if (isEntryStub) {
      let src = fs.readFileSync(file.fullPath, 'utf8');
      if (profile === 'GL41_COMPAT') {
        src = applyCompatMediumDefaults(stripGl43CinemaBlocks(src, file.relPath));
      }
      fs.writeFileSync(dst, stampEntryStub(src, profile), 'utf8');
    } else if (profile === 'GL41_COMPAT' && file.relPath === 'shaders.properties') {
      const src = fs.readFileSync(file.fullPath, 'utf8');
      fs.writeFileSync(dst, transformCompatProperties(src), 'utf8');
    } else if (profile === 'GL41_COMPAT' && isGlslSource) {
      const src = fs.readFileSync(file.fullPath, 'utf8');
      const stripped = applyCompatMediumDefaults(stripGl43CinemaBlocks(src, file.relPath));
      fs.writeFileSync(dst, stripped, 'utf8');
    } else {
      fs.copyFileSync(file.fullPath, dst);
    }
  }

  if (profile === 'GL41_COMPAT') {
    assertCompatClean(outShaders);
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
