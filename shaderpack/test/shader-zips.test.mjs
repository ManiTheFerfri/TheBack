import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const shaderpackRoot = path.resolve(__dirname, '..');
const buildDir = path.join(shaderpackRoot, 'build');
const cinemaZipPath = path.join(buildDir, 'TheBack-Shaders-Cinema-GL43.zip');
const compatZipPath = path.join(buildDir, 'TheBack-Shaders-Compat-GL41.zip');

const MAX_ZIP_BYTES = 15 * 1024 * 1024;
const LEGACY_GLSL_RE = /\b(gl_Vertex|gl_ModelViewMatrix|gl_MultiTexCoord0|ftransform|gl_FragColor)\b/;
const TEXT_EXTS = new Set(['.glsl', '.vsh', '.fsh', '.csh', '.gsh', '.properties', '.lang', '.txt', '.md']);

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

function stripComments(text) {
  return text
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/\/\/.*$/gm, '');
}

function readZipEntries(zipPath) {
  const buf = fs.readFileSync(zipPath);
  let eocdOffset = -1;
  const minOffset = Math.max(0, buf.length - 65557);
  for (let i = buf.length - 22; i >= minOffset; i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) {
      eocdOffset = i;
      break;
    }
  }
  assert.notEqual(eocdOffset, -1, `Invalid ZIP (missing EOCD): ${zipPath}`);
  const cdCount = buf.readUInt16LE(eocdOffset + 10);
  let cdOffset = buf.readUInt32LE(eocdOffset + 16);

  const entries = new Map();
  for (let i = 0; i < cdCount; i++) {
    assert.equal(buf.readUInt32LE(cdOffset), 0x02014b50, `Corrupt central directory in ${zipPath}`);
    const method = buf.readUInt16LE(cdOffset + 10);
    const compSize = buf.readUInt32LE(cdOffset + 20);
    const nameLen = buf.readUInt16LE(cdOffset + 28);
    const extraLen = buf.readUInt16LE(cdOffset + 30);
    const commentLen = buf.readUInt16LE(cdOffset + 32);
    const localOffset = buf.readUInt32LE(cdOffset + 42);
    const entryName = buf.subarray(cdOffset + 46, cdOffset + 46 + nameLen).toString('utf8');
    cdOffset += 46 + nameLen + extraLen + commentLen;

    if (entryName.endsWith('/')) continue;
    const localNameLen = buf.readUInt16LE(localOffset + 26);
    const localExtraLen = buf.readUInt16LE(localOffset + 28);
    const dataStart = localOffset + 30 + localNameLen + localExtraLen;
    const compData = buf.subarray(dataStart, dataStart + compSize);

    let data;
    if (method === 0) data = compData;
    else if (method === 8) data = zlib.inflateRawSync(compData);
    else assert.fail(`Unsupported ZIP compression method ${method} for ${entryName}`);

    entries.set(entryName, data);
  }
  return entries;
}

function parseProperties(text) {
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

test('both shader zips exist, stay under 15 MB, and carry GPL-3.0 + author credits', () => {
  for (const [label, zipPath] of [
    ['Cinema-GL43', cinemaZipPath],
    ['Compat-GL41', compatZipPath],
  ]) {
    assert.ok(fs.existsSync(zipPath), `Missing ${label} zip: ${zipPath}`);
    const size = fs.statSync(zipPath).size;
    assert.ok(size > 1024, `${label} zip suspiciously small (${size} B)`);
    assert.ok(size < MAX_ZIP_BYTES, `${label} zip exceeds 15 MB (${size} B)`);

    const entries = readZipEntries(zipPath);
    const propsBuf = entries.get('shaders/shaders.properties');
    assert.ok(propsBuf, `${label} missing shaders/shaders.properties`);
    const propsText = propsBuf.toString('utf8');
    assert.match(propsText, /GPL-3\.0/, `${label} missing GPL-3.0`);
    assert.match(propsText, /SpacePotato/, `${label} missing SpacePotato`);
    assert.match(propsText, /SpacePotatoee/, `${label} missing SpacePotatoee`);
    assert.match(propsText, /Herr Chaos/, `${label} missing Herr Chaos`);
    assert.match(propsText, /MetaOne/, `${label} missing MetaOne`);
  }
});

test('both zips contain zero legacy GLSL tokens and zero #version in lib/ or program/', () => {
  for (const [label, zipPath] of [
    ['Cinema-GL43', cinemaZipPath],
    ['Compat-GL41', compatZipPath],
  ]) {
    const entries = readZipEntries(zipPath);
    const expectedVersion = label === 'Cinema-GL43' ? '#version 430 core' : '#version 410 core';
    const expectedMacro = label === 'Cinema-GL43' ? '#define GL43_CINEMA' : '#define GL41_COMPAT';

    for (const [name, buf] of entries) {
      const lower = name.toLowerCase();
      const ext = path.extname(lower);
      if (!['.vsh', '.fsh', '.csh', '.glsl'].includes(ext)) continue;

      const text = buf.toString('utf8');
      assert.doesNotMatch(text, LEGACY_GLSL_RE, `${label}/${name} contains legacy GLSL token`);

      const isIncludedDir = name.startsWith('shaders/lib/') || name.startsWith('shaders/program/');
      if (isIncludedDir) {
        assert.doesNotMatch(text, /^\s*#version\b/m, `${label}/${name} must not contain #version`);
      } else if (ext === '.vsh' || ext === '.fsh' || ext === '.csh') {
        const lines = text.replace(/\r\n/g, '\n').split('\n');
        assert.equal(lines[0], expectedVersion, `${label}/${name} line 1 must be '${expectedVersion}'`);
        assert.equal(lines[1], expectedMacro, `${label}/${name} line 2 must be '${expectedMacro}'`);
      }
    }
  }
});

test('Compat-GL41 zip strips all GL43-only files/tokens while keeping GL41 fallbacks alive', () => {
  const entries = readZipEntries(compatZipPath);

  for (const [name, buf] of entries) {
    const lower = name.toLowerCase();
    const ext = path.extname(lower);

    assert.ok(ext !== '.csh', `Compat-GL41 must not contain .csh: ${name}`);
    assert.ok(ext !== '.gsh', `Compat-GL41 must not contain .gsh: ${name}`);
    assert.ok(!lower.endsWith('.csh.glsl'), `Compat-GL41 must not contain .csh.glsl: ${name}`);
    assert.ok(name !== 'shaders/lib/voxel_lights.glsl', 'Compat-GL41 must strip lib/voxel_lights.glsl');
    assert.ok(name !== 'shaders/lib/dda_voxel.glsl', 'Compat-GL41 must strip lib/dda_voxel.glsl');

    if (!TEXT_EXTS.has(ext)) continue;
    const text = buf.toString('utf8');

    for (const [label, re] of FORBIDDEN_COMPAT_PATTERNS) {
      assert.doesNotMatch(text, re, `Compat-GL41/${name} contains forbidden GL43 token '${label}'`);
    }

    const codeOnly = name === 'shaders/shaders.properties' ? text : stripComments(text);
    for (const [label, re] of FORBIDDEN_COMPAT_CODE_PATTERNS) {
      assert.doesNotMatch(codeOnly, re, `Compat-GL41/${name} contains forbidden GL43 directive/code token '${label}'`);
    }
  }

  // Verify Compat fallbacks survive stripping
  assert.ok(entries.has('shaders/deferred1.fsh'), 'Compat-GL41 missing deferred1.fsh');
  const deferred1Prog = entries.get('shaders/program/deferred1.fsh.glsl')?.toString('utf8') ?? '';
  assert.match(deferred1Prog, /getShadow1Tap/, 'Compat-GL41 deferred1.fsh.glsl missing getShadow1Tap call');

  const shadowsLib = entries.get('shaders/lib/shadows.glsl')?.toString('utf8') ?? '';
  assert.match(shadowsLib, /vec3\s+getShadow1Tap\s*\(/, 'Compat-GL41 lib/shadows.glsl missing getShadow1Tap definition');

  const birdsLib = entries.get('shaders/lib/birds.glsl')?.toString('utf8') ?? '';
  assert.match(birdsLib, /vec3\s+evalProceduralBirds\s*\(/, 'Compat-GL41 lib/birds.glsl missing evalProceduralBirds');

  const flashlightLib = entries.get('shaders/lib/flashlight.glsl')?.toString('utf8') ?? '';
  assert.match(flashlightLib, /gbufferPreviousModelView/, 'Compat-GL41 lib/flashlight.glsl missing gbufferPreviousModelView fallback');
});

test('Cinema-GL43 zip ships compute passes, GL43 features, and all 4 Iris profile presets', () => {
  const entries = readZipEntries(cinemaZipPath);

  for (const requiredFile of [
    'shaders/begin.csh',
    'shaders/shadowcomp.csh',
    'shaders/composite2.csh',
    'shaders/lib/voxel_lights.glsl',
    'shaders/lib/dda_voxel.glsl',
    'shaders/lib/birds.glsl',
  ]) {
    assert.ok(entries.has(requiredFile), `Cinema-GL43 missing ${requiredFile}`);
  }

  const props = parseProperties(entries.get('shaders/shaders.properties').toString('utf8'));
  const reqFeatures = (props.get('iris.features.required') ?? '').split(/\s+/).filter(Boolean);
  for (const feat of ['PER_BUFFER_BLENDING', 'CUSTOM_IMAGES', 'SSBO', 'COMPUTE_SHADERS']) {
    assert.ok(reqFeatures.includes(feat), `Cinema-GL43 missing iris.features.required '${feat}'`);
  }

  for (const profile of ['CINEMA', 'HIGH', 'MEDIUM', 'PERFORMANCE']) {
    assert.ok(props.has(`profile.${profile}`), `Cinema-GL43 missing profile.${profile}`);
  }
  assert.match(props.get('screen') ?? '', /(^|\s)<profile>(\s|$)/, 'Cinema-GL43 screen directive missing <profile>');
});
