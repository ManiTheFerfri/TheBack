import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';
import { execFileSync, spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, '..');
const preamblePath = path.join(__dirname, 'glsl-iris-preamble.glsl');
const sourceShadersDir = path.join(repoRoot, 'shaderpack', 'shaders');
const buildDir = path.join(repoRoot, 'shaderpack', 'build');

const STAGE_BY_EXT = new Map([
  ['.vsh', 'vert'],
  ['.fsh', 'frag'],
  ['.csh', 'comp'],
]);

const OPTION_VALUES = new Map([
  ['SHOW_HANDS', ['0', '1']],
  ['USE_WORLDTIME_FALLBACK', ['0', '1']],
  ['POM_STEPS', ['0', '32', '75']],
  ['CRATE_FALLBACK', ['0', '1']],
  ['FLASHLIGHT_ENHANCEMENTS', ['0', '1']],
  ['SSR_STEPS', ['48', '90', '100', '175']],
  ['SSAO_SAMPLES', ['0', '10', '16', '25']],
  ['PUDDLES', ['0', '1']],
  ['VOLUMETRIC_LIGHT', ['0', '1']],
  ['LEVEL1_FOG', ['0', '1']],
  ['GRASS_SHELLS', ['8', '16', '32']],
  ['L324_ALIGNED_ROAD', ['0', '1']],
  ['BLOOM_FALLOFF_TUNE', ['0.0', '1.0']],
  ['MOTION_BLUR_SAMPLES', ['0', '16', '25', '51']],
  ['OPTIONAL_SCANLINES', ['0', '1']],
  ['OPTIONAL_VIGNETTE', ['0', '1']],
]);

const REQUIRED_PROFILES = ['CINEMA', 'HIGH', 'MEDIUM', 'PERFORMANCE'];

const EDGE_TOGGLE_OPTIONS = [
  'CRATE_FALLBACK',
  'FLASHLIGHT_ENHANCEMENTS',
  'BLOOM_FALLOFF_TUNE',
  'SHOW_HANDS',
  'OPTIONAL_SCANLINES',
  'OPTIONAL_VIGNETTE',
  'USE_WORLDTIME_FALLBACK',
  'L324_ALIGNED_ROAD',
];

const EXTRA_COMBOS = [
  { label: 'custom:POM32+CRATE_FALLBACK1', overrides: { POM_STEPS: '32', CRATE_FALLBACK: '1' } },
];

const COMPAT_FORBIDDEN_PATTERNS = [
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

const COMPAT_FORBIDDEN_CODE_PATTERNS = [
  ['std430', /\bstd430\b/],
  ['r32ui', /\br32ui\b/],
  ['bufferObject.', /\bbufferObject\./],
  ['image.', /\bimage\./],
  ['CUSTOM_IMAGES', /\bCUSTOM_IMAGES\b/],
  ['SSBO', /\bSSBO\b/],
  ['COMPUTE_SHADERS', /\bCOMPUTE_SHADERS\b/],
];

const TEXT_EXTENSIONS = new Set(['.glsl', '.vsh', '.fsh', '.csh', '.gsh', '.properties', '.lang', '.txt', '.md']);

function stripComments(text) {
  return text
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/.*$/gm, '');
}

function collectAllFiles(dir, baseDir = dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectAllFiles(full, baseDir));
    } else if (entry.isFile()) {
      results.push({
        fullPath: full,
        relPath: path.relative(baseDir, full).replaceAll(path.sep, '/'),
      });
    }
  }
  return results;
}

function parsePropertiesFile(propPath) {
  const text = fs.readFileSync(propPath, 'utf8');
  const map = new Map();
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#')) continue;
    const eq = line.indexOf('=');
    if (eq === -1) continue;
    map.set(line.slice(0, eq).trim(), line.slice(eq + 1).trim());
  }
  return map;
}

function parseAndValidateProfiles(propPath, label) {
  if (!fs.existsSync(propPath)) {
    throw new Error(`Missing shaders.properties in ${label}: ${propPath}`);
  }
  const props = parsePropertiesFile(propPath);
  const profiles = new Map();
  for (const name of REQUIRED_PROFILES) {
    const key = `profile.${name}`;
    const raw = props.get(key);
    if (!raw) {
      throw new Error(`Missing ${key} in ${label}/shaders.properties`);
    }
    const overrides = {};
    for (const token of raw.split(/\s+/).filter(Boolean)) {
      const eq = token.indexOf('=');
      if (eq === -1) {
        throw new Error(`Invalid profile assignment '${token}' in ${label}/shaders.properties ${key}`);
      }
      overrides[token.slice(0, eq)] = token.slice(eq + 1);
    }
    profiles.set(name, overrides);
  }
  const screen = props.get('screen') ?? '';
  if (!/(^|\s)<profile>(\s|$)/.test(screen)) {
    throw new Error(`Missing '<profile>' token in 'screen' directive of ${label}/shaders.properties`);
  }
  return profiles;
}

function scanCompatZipSafety(shadersRoot) {
  const files = collectAllFiles(shadersRoot);
  const errors = [];
  for (const file of files) {
    const lower = file.relPath.toLowerCase();
    const ext = path.extname(lower);
    if (ext === '.csh' || ext === '.gsh' || lower.endsWith('.csh.glsl')) {
      errors.push(`Compat-GL41 zip contains forbidden shader file: ${file.relPath}`);
      continue;
    }
    if (!TEXT_EXTENSIONS.has(ext)) continue;
    const text = fs.readFileSync(file.fullPath, 'utf8');
    for (const [label, re] of COMPAT_FORBIDDEN_PATTERNS) {
      if (re.test(text)) {
        errors.push(`Compat-GL41 zip contains forbidden GL43 token '${label}' in ${file.relPath}`);
      }
    }
    const codeOnly = file.relPath === 'shaders.properties' ? text : stripComments(text);
    for (const [label, re] of COMPAT_FORBIDDEN_CODE_PATTERNS) {
      if (re.test(codeOnly)) {
        errors.push(`Compat-GL41 zip contains forbidden GL43 directive/code token '${label}' in ${file.relPath}`);
      }
    }
  }
  if (errors.length > 0) {
    throw new Error(`Compat-GL41 zip validation failed:\n- ${errors.join('\n- ')}`);
  }
}

function buildProfileAndEdgeCombos(options, profiles) {
  const presentNames = new Set(options.map((o) => o.name));
  const combos = [];
  const seen = new Set();

  const pushUnique = (label, overrides) => {
    const filtered = {};
    for (const opt of options) {
      if (Object.prototype.hasOwnProperty.call(overrides, opt.name)) {
        filtered[opt.name] = overrides[opt.name];
      }
    }
    const key = options.map((o) => `${o.name}=${filtered[o.name] ?? '<default>'}`).join(',');
    if (!seen.has(key)) {
      seen.add(key);
      combos.push({ label, overrides: filtered });
    }
  };

  for (const profileName of REQUIRED_PROFILES) {
    pushUnique(`profile:${profileName}`, profiles.get(profileName) ?? {});
  }

  for (const optName of EDGE_TOGGLE_OPTIONS) {
    if (!presentNames.has(optName)) continue;
    const values = OPTION_VALUES.get(optName) ?? [];
    for (const val of values) {
      pushUnique(`${optName}=${val}`, { [optName]: val });
    }
  }

  for (const extra of EXTRA_COMBOS) {
    if (Object.keys(extra.overrides).every((k) => presentNames.has(k))) {
      pushUnique(extra.label, extra.overrides);
    }
  }

  if (combos.length === 0) {
    combos.push({ label: 'default', overrides: {} });
  }
  return combos;
}

function findGlslangValidator() {
  const candidates = [
    path.join(repoRoot, '.tools', 'glslangValidator.exe'),
    path.join(repoRoot, '.tools', 'glslangValidator'),
    'glslangValidator',
  ];
  for (const bin of candidates) {
    if (bin !== 'glslangValidator' && !fs.existsSync(bin)) continue;
    try {
      execFileSync(bin, ['--version'], { stdio: 'ignore' });
      return bin;
    } catch {
      // try next
    }
  }
  throw new Error('Could not find glslangValidator (checked .tools/ and PATH)');
}

function extractZip(zipPath, destDir) {
  const buf = fs.readFileSync(zipPath);
  // Locate End of Central Directory (search backwards for 0x06054b50)
  let eocdOffset = -1;
  const minOffset = Math.max(0, buf.length - 65557);
  for (let i = buf.length - 22; i >= minOffset; i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) {
      eocdOffset = i;
      break;
    }
  }
  if (eocdOffset === -1) {
    throw new Error(`Invalid ZIP (missing EOCD): ${zipPath}`);
  }
  const cdCount = buf.readUInt16LE(eocdOffset + 10);
  let cdOffset = buf.readUInt32LE(eocdOffset + 16);

  fs.mkdirSync(destDir, { recursive: true });
  for (let i = 0; i < cdCount; i++) {
    if (buf.readUInt32LE(cdOffset) !== 0x02014b50) {
      throw new Error(`Corrupt central directory entry in ${zipPath}`);
    }
    const method = buf.readUInt16LE(cdOffset + 10);
    const compSize = buf.readUInt32LE(cdOffset + 20);
    const nameLen = buf.readUInt16LE(cdOffset + 28);
    const extraLen = buf.readUInt16LE(cdOffset + 30);
    const commentLen = buf.readUInt16LE(cdOffset + 32);
    const localOffset = buf.readUInt32LE(cdOffset + 42);
    const entryName = buf.subarray(cdOffset + 46, cdOffset + 46 + nameLen).toString('utf8');
    cdOffset += 46 + nameLen + extraLen + commentLen;

    if (entryName.endsWith('/')) continue;
    if (entryName.includes('..') || path.isAbsolute(entryName)) {
      throw new Error(`Unsafe ZIP entry path: ${entryName}`);
    }

    const localNameLen = buf.readUInt16LE(localOffset + 26);
    const localExtraLen = buf.readUInt16LE(localOffset + 28);
    const dataStart = localOffset + 30 + localNameLen + localExtraLen;
    const compData = buf.subarray(dataStart, dataStart + compSize);

    let data;
    if (method === 0) data = compData;
    else if (method === 8) data = zlib.inflateRawSync(compData);
    else throw new Error(`Unsupported ZIP compression method ${method} for ${entryName}`);

    const outPath = path.join(destDir, entryName);
    fs.mkdirSync(path.dirname(outPath), { recursive: true });
    fs.writeFileSync(outPath, data);
  }
}

function collectEntryShaders(dir, baseDir = dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectEntryShaders(full, baseDir));
    } else if (entry.isFile()) {
      const ext = path.extname(entry.name).toLowerCase();
      if (STAGE_BY_EXT.has(ext)) {
        results.push({
          fullPath: full,
          relPath: path.relative(baseDir, full).replaceAll(path.sep, '/'),
          ext,
          stage: STAGE_BY_EXT.get(ext),
        });
      }
    }
  }
  return results;
}

function expandIncludes(filePath, shadersRoot, stack = []) {
  const normalized = path.resolve(filePath);
  if (stack.includes(normalized)) {
    throw new Error(`Cyclic #include detected: ${[...stack, normalized].join(' -> ')}`);
  }
  const text = fs.readFileSync(normalized, 'utf8').replace(/\r\n/g, '\n');
  const lines = text.split('\n');
  const out = [];
  const nextStack = [...stack, normalized];
  const isIncluded = stack.length > 0;

  for (const line of lines) {
    const trimmed = line.trim();
    if (isIncluded && /^#version\b/.test(trimmed)) {
      throw new Error(`Forbidden #version directive inside included file: ${normalized}`);
    }
    const incMatch = trimmed.match(/^#include\s+"(\/[^"]+)"\s*$/);
    if (incMatch) {
      const target = path.join(shadersRoot, incMatch[1].slice(1));
      if (!fs.existsSync(target)) {
        throw new Error(`Missing #include "${incMatch[1]}" referenced from ${normalized}`);
      }
      out.push(`// >>> begin include ${incMatch[1]}`);
      out.push(expandIncludes(target, shadersRoot, nextStack));
      out.push(`// <<< end include ${incMatch[1]}`);
      continue;
    }
    out.push(line);
  }
  return out.join('\n');
}

function detectOptions(source) {
  const found = [];
  for (const [optName, values] of OPTION_VALUES) {
    const re = new RegExp(`^\\s*#define\\s+${optName}\\s+\\S+`, 'm');
    if (re.test(source)) {
      found.push({ name: optName, values });
    }
  }
  return found;
}

function applyOptionOverrides(source, overrides) {
  let out = source;
  for (const [optName, value] of Object.entries(overrides)) {
    const re = new RegExp(`^(\\s*#define\\s+${optName}\\s+)(\\S+)(.*)$`, 'gm');
    out = out.replace(re, `$1${value}$3`);
  }
  return out;
}

function cartesianOptions(options) {
  if (options.length === 0) return [{}];
  let combos = [{}];
  for (const opt of options) {
    const next = [];
    for (const combo of combos) {
      for (const val of opt.values) {
        next.push({ ...combo, [opt.name]: val });
      }
    }
    combos = next;
  }
  return combos;
}

function baselinePlusSingleOverrides(options) {
  if (options.length === 0) return [{}];
  const baseline = {};
  const highest = {};
  for (const opt of options) {
    baseline[opt.name] = opt.values[0];
    highest[opt.name] = opt.values[opt.values.length - 1];
  }
  const combos = [];
  const seen = new Set();
  const pushUnique = (combo) => {
    const key = options.map((opt) => `${opt.name}=${combo[opt.name]}`).join(',');
    if (!seen.has(key)) {
      seen.add(key);
      combos.push(combo);
    }
  };
  pushUnique(baseline);
  pushUnique(highest);
  for (const opt of options) {
    for (let i = 1; i < opt.values.length; i++) {
      pushUnique({ ...baseline, [opt.name]: opt.values[i] });
    }
  }
  return combos;
}

function estimateCartesianCount(options) {
  let total = 1;
  for (const opt of options) {
    total *= opt.values.length;
  }
  return total;
}

function runGlslang(glslangBin, stage, tempFile) {
  const res = spawnSync(glslangBin, ['-S', stage, tempFile], {
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  const combined = `${res.stdout ?? ''}\n${res.stderr ?? ''}`;
  const hasDiag = /(^|\r?\n)\s*(ERROR|WARNING):/i.test(combined);
  if (res.error || res.status !== 0 || hasDiag) {
    const fallback = res.error ? String(res.error) : `exit code ${res.status}`;
    return { ok: false, output: combined.trim() || fallback };
  }
  return { ok: true, output: combined.trim() };
}

function checkTarget({ label, shadersRoot, profile, useOwnHeader, glslangBin, preamble, tempDir, profiles }) {
  const entries = collectEntryShaders(shadersRoot);
  if (entries.length === 0) {
    throw new Error(`No entry shaders found under ${shadersRoot}`);
  }
  if (profile === 'GL41_COMPAT') {
    const bad = entries.filter((e) => e.ext === '.csh' || e.ext === '.gsh' || e.relPath.toLowerCase().endsWith('.csh.glsl'));
    if (useOwnHeader && bad.length > 0) {
      throw new Error(`Compat-GL41 package must not contain compute/geometry shaders: ${bad.map((e) => e.relPath).join(', ')}`);
    }
  }

  const expectedVersion = profile === 'GL41_COMPAT' ? '#version 410 core' : '#version 430 core';
  const expectedMacro = `#define ${profile}`;
  let compiled = 0;
  const failures = [];
  fs.mkdirSync(tempDir, { recursive: true });

  for (const entry of entries) {
    if (profile === 'GL41_COMPAT' && entry.ext === '.csh') {
      continue;
    }

    const expanded = expandIncludes(entry.fullPath, shadersRoot);
    const lines = expanded.split('\n');

    let headerVersion = expectedVersion;
    let headerMacro = expectedMacro;
    const bodyLines = [];

    if (useOwnHeader) {
      const verIndices = [];
      for (let i = 0; i < lines.length; i++) {
        if (/^\s*#version\b/.test(lines[i])) {
          verIndices.push(i);
        }
      }
      if (verIndices.length === 0 || lines[verIndices[0]].trim() !== expectedVersion) {
        failures.push(`${label}/${entry.relPath}: expected '${expectedVersion}' header`);
        continue;
      }
      if (verIndices.length > 1) {
        failures.push(`${label}/${entry.relPath}: duplicate #version directive(s) at line(s) ${verIndices.map((i) => i + 1).join(', ')}`);
        continue;
      }
      const verIdx = verIndices[0];
      let inBlockComment = false;
      let badPreambleLine = -1;
      for (let i = 0; i < verIdx; i++) {
        const s = lines[i];
        let j = 0;
        let hasCode = false;
        while (j < s.length) {
          if (inBlockComment) {
            const end = s.indexOf('*/', j);
            if (end === -1) {
              j = s.length;
            } else {
              inBlockComment = false;
              j = end + 2;
            }
          } else {
            if (s[j] === ' ' || s[j] === '\t') {
              j++;
            } else if (s.startsWith('//', j)) {
              break;
            } else if (s.startsWith('/*', j)) {
              inBlockComment = true;
              j += 2;
            } else {
              hasCode = true;
              break;
            }
          }
        }
        if (hasCode) {
          badPreambleLine = i;
          break;
        }
      }
      if (badPreambleLine !== -1 || inBlockComment) {
        failures.push(`${label}/${entry.relPath}: only blank or comment lines may precede #version (line ${badPreambleLine === -1 ? verIdx + 1 : badPreambleLine + 1})`);
        continue;
      }
      const macroIdx = lines.findIndex((l) => new RegExp(`^#define\\s+${profile}\\b`).test(l.trim()));
      if (macroIdx === -1) {
        failures.push(`${label}/${entry.relPath}: missing '${expectedMacro}' header`);
        continue;
      }
      headerVersion = lines[verIdx].trim();
      headerMacro = lines[macroIdx].trim();
      for (let i = 0; i < lines.length; i++) {
        if (i === verIdx || i === macroIdx) continue;
        bodyLines.push(lines[i]);
      }
    } else {
      for (const line of lines) {
        const trimmed = line.trim();
        if (/^#version\b/.test(trimmed)) continue;
        if (/^#define\s+(GL43_CINEMA|GL41_COMPAT)\b/.test(trimmed)) continue;
        bodyLines.push(line);
      }
    }

    const body = bodyLines.join('\n');
    const options = detectOptions(body);
    const combos = buildProfileAndEdgeCombos(options, profiles);

    for (const combo of combos) {
      const variantBody = applyOptionOverrides(body, combo.overrides);
      const stageMacro = entry.ext === '.vsh'
        ? '#define THEBACK_STAGE_VERT'
        : entry.ext === '.fsh'
          ? '#define THEBACK_STAGE_FRAG'
          : '#define THEBACK_STAGE_COMP';
      const assembled = [
        headerVersion,
        headerMacro,
        ...(stageMacro ? [stageMacro] : []),
        preamble,
        variantBody,
        '',
      ].join('\n');

      const optSuffix = combo.label === 'default' ? '' : combo.label;
      const safeName = `${label}_${entry.relPath}_${optSuffix || 'default'}`.replace(/[^a-zA-Z0-9._-]/g, '_');
      const tempFile = path.join(tempDir, `${safeName}.${entry.stage}`);
      fs.writeFileSync(tempFile, assembled, 'utf8');

      const res = runGlslang(glslangBin, entry.stage, tempFile);
      compiled++;
      if (!res.ok) {
        failures.push(`${label}/${entry.relPath}${optSuffix ? ` [${optSuffix}]` : ''}:\n${res.output}`);
      }
    }
  }

  return { compiled, failures };
}

function main() {
  const glslangBin = findGlslangValidator();
  const preamble = fs.readFileSync(preamblePath, 'utf8').replace(/\r\n/g, '\n');
  const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'theback-glsl-matrix-'));

  try {
    const cinemaZip = path.join(buildDir, 'TheBack-Shaders-Cinema-GL43.zip');
    const compatZip = path.join(buildDir, 'TheBack-Shaders-Compat-GL41.zip');
    if (!fs.existsSync(cinemaZip) || !fs.existsSync(compatZip)) {
      throw new Error('Missing packaged zips in shaderpack/build/. Run `node shaderpack/build-shaders.mjs` first.');
    }

    const cinemaExtract = path.join(tempRoot, 'zip-cinema');
    const compatExtract = path.join(tempRoot, 'zip-compat');
    extractZip(cinemaZip, cinemaExtract);
    extractZip(compatZip, compatExtract);

    const cinemaShadersRoot = path.join(cinemaExtract, 'shaders');
    const compatShadersRoot = path.join(compatExtract, 'shaders');

    scanCompatZipSafety(compatShadersRoot);

    const targets = [
      { label: 'src-GL43', shadersRoot: sourceShadersDir, profile: 'GL43_CINEMA', useOwnHeader: false },
      { label: 'src-GL41', shadersRoot: sourceShadersDir, profile: 'GL41_COMPAT', useOwnHeader: false },
      { label: 'zip-Cinema-GL43', shadersRoot: cinemaShadersRoot, profile: 'GL43_CINEMA', useOwnHeader: true },
      { label: 'zip-Compat-GL41', shadersRoot: compatShadersRoot, profile: 'GL41_COMPAT', useOwnHeader: true },
    ];

    const profilesByTarget = new Map();
    for (const t of targets) {
      profilesByTarget.set(
        t.label,
        parseAndValidateProfiles(path.join(t.shadersRoot, 'shaders.properties'), t.label)
      );
    }

    console.log(`GLSL_MATRIX_MODE: profiles(${REQUIRED_PROFILES.join(',')})+edge-toggles(${EDGE_TOGGLE_OPTIONS.join(',')})`);

    let totalCompiled = 0;
    const allFailures = [];
    for (const t of targets) {
      const { compiled, failures } = checkTarget({
        ...t,
        glslangBin,
        preamble,
        tempDir: path.join(tempRoot, t.label),
        profiles: profilesByTarget.get(t.label),
      });
      totalCompiled += compiled;
      allFailures.push(...failures);
    }

    if (allFailures.length > 0) {
      console.error(`GLSL_MATRIX_FAIL: ${allFailures.length} failure(s):\n`);
      for (const f of allFailures) {
        console.error(f);
        console.error('---');
      }
      process.exitCode = 1;
      return;
    }

    console.log(`GLSL_MATRIX_PASS: ${totalCompiled} shader variants compiled with 0 errors, 0 warnings`);
  } finally {
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
}

main();
