import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const shaderpackRoot = path.resolve(__dirname, '..');
const repoRoot = path.resolve(shaderpackRoot, '..');
const shadersDir = path.join(shaderpackRoot, 'shaders');
const manifestPath = path.join(repoRoot, 'resourcepack', 'carrier-manifest.json');

const EXPECTED_CUSTOM_TEXTURES = [
  ['rnoiseDirTex', 'textures/rnoisedir.png'],
  ['rnoiseTex', 'textures/rnoise.png'],
  ['puddleNoiseTex', 'textures/puddle_noise.png'],
  ['puddleNoise2Tex', 'textures/puddle_noise2.png'],
  ['waterNormalTex', 'textures/water_normal.png'],
  ['waterNoiseTex', 'textures/water_noise.png'],
  ['causticsTex', 'textures/caustics3.png'],
  ['superNoiseTex', 'textures/super_noise.png'],
  ['clouds2Tex', 'textures/clouds2.png'],
  ['starsTex', 'textures/stars.png'],
  ['vhsNoiseTex', 'textures/vhs_noise.png'],
  ['youCantEscapeTex', 'textures/you_cant_escape.png'],
  ['creepyFace1Tex', 'textures/creepy_face1.png'],
  ['creepyFace2Tex', 'textures/creepy_face2.png'],
];

const EXPECTED_MCMETAS = [
  'puddle_noise.png.mcmeta',
  'water_noise.png.mcmeta',
  'water_normal.png.mcmeta',
];

function parseProperties(text) {
  const entries = new Map();
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#')) continue;
    const eq = line.indexOf('=');
    if (eq === -1) continue;
    const key = line.slice(0, eq).trim();
    const value = line.slice(eq + 1).trim();
    entries.set(key, value);
  }
  return entries;
}

function readText(relPath) {
  const full = path.join(shadersDir, relPath);
  assert.ok(fs.existsSync(full), `Missing file: ${full}`);
  return fs.readFileSync(full, 'utf8');
}

test('shaders.properties satisfies Iris GL43 contracts, resource limits, and credits', () => {
  const text = readText('shaders.properties');
  const lines = text.split(/\r?\n/);

  // GPL-3.0 header crediting SpacePotato / SpacePotatoee, Herr Chaos, MetaOne
  const headerLines = [];
  for (const line of lines) {
    if (line.startsWith('#')) headerLines.push(line);
    else if (line.trim() !== '') break;
  }
  const header = headerLines.join('\n');
  assert.match(header, /GPL-3\.0/);
  assert.match(header, /SpacePotato/);
  assert.match(header, /SpacePotatoee/);
  assert.match(header, /Herr Chaos/);
  assert.match(header, /MetaOne/);

  const props = parseProperties(text);

  // Required Iris features
  const reqFeatures = (props.get('iris.features.required') ?? '').split(/\s+/).filter(Boolean);
  for (const feat of [
    'CUSTOM_IMAGES',
    'SSBO',
    'COMPUTE_SHADERS',
    'REVERSED_CULLING',
    'BLOCK_EMISSION_ATTRIBUTE',
    'PER_BUFFER_BLENDING',
  ]) {
    assert.ok(reqFeatures.includes(feat), `Missing iris.features.required feature: ${feat}`);
  }

  // Custom images (<= 16)
  assert.equal(
    props.get('image.voxelImg'),
    'voxelSampler RED_INTEGER r32ui unsigned_int true false 128 64 128'
  );
  assert.equal(
    props.get('image.birdMaskImg'),
    'birdMaskSampler RED_INTEGER r32ui unsigned_int true true 0.5 0.5'
  );
  const imageKeys = [...props.keys()].filter((k) => k.startsWith('image.'));
  assert.equal(imageKeys.length, 2);
  assert.ok(imageKeys.length <= 16);

  // Buffer objects (0 <= N <= 12)
  assert.equal(props.get('bufferObject.0'), '16384');
  assert.equal(props.get('bufferObject.1'), '262144');
  const boKeys = [...props.keys()].filter((k) => k.startsWith('bufferObject.'));
  for (const k of boKeys) {
    const idx = Number(k.split('.')[1]);
    assert.ok(Number.isInteger(idx) && idx >= 0 && idx <= 12, `Out-of-range bufferObject index: ${k}`);
  }

  // Per-buffer blending
  for (const buf of [1, 2, 3, 4, 5]) {
    assert.equal(props.get(`blend.gbuffers_entities.colortex${buf}`), 'off');
    assert.equal(props.get(`blend.gbuffers_hand.colortex${buf}`), 'off');
  }
  for (const buf of [1, 2, 3, 5]) {
    assert.equal(props.get(`blend.gbuffers_beaconbeam.colortex${buf}`), 'off');
  }
  assert.equal(
    props.get('blend.gbuffers_water.colortex6'),
    'SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA'
  );
  assert.equal(
    props.get('blend.gbuffers_water.colortex7'),
    'SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA'
  );
  assert.equal(
    props.get('blend.gbuffers_weather.colortex7'),
    'SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA'
  );
  assert.equal(
    props.get('blend.gbuffers_particles.colortex7'),
    'SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA'
  );
  for (const prog of [
    'gbuffers_item',
    'gbuffers_line',
    'gbuffers_basic',
    'gbuffers_textured',
    'gbuffers_textured_lit',
    'gbuffers_spidereyes',
    'gbuffers_skytextured',
  ]) {
    for (const buf of [1, 2, 3, 5]) {
      assert.equal(props.get(`blend.${prog}.colortex${buf}`), 'off', `Missing blend off for ${prog}.colortex${buf}`);
    }
  }

  // Buffer format / clear contract includes colortex7
  const buffersText = readText('lib/buffers.glsl');
  assert.match(buffersText, /const int colortex7Format = RGBA16F;/);
  assert.match(buffersText, /const bool colortex7Clear = true;/);

  // Scalar flags
  assert.equal(props.get('shadow.culling'), 'reversed');
  assert.equal(props.get('voxelizeLightBlocks'), 'true');
  assert.equal(props.get('oldHandLight'), 'false');
  assert.equal(props.get('oldLighting'), 'false');
  assert.equal(props.get('separateAo'), 'true');

  // Zero texture.<stage>.* or customTexture.final.* lines
  for (const key of props.keys()) {
    assert.ok(!/^texture\.[^.]+\./.test(key), `Forbidden texture.<stage>.* binding: ${key}`);
    assert.ok(!/^customTexture\.final\./.test(key), `Forbidden customTexture.final.* binding: ${key}`);
  }

  // All 14 global customTexture.* bindings
  const customTexKeys = [...props.keys()].filter((k) => k.startsWith('customTexture.'));
  assert.equal(customTexKeys.length, 14);
  for (const [samplerName, relTex] of EXPECTED_CUSTOM_TEXTURES) {
    assert.equal(props.get(`customTexture.${samplerName}`), relTex);
  }
});

test('dimension.properties routes vanilla dimensions to overworld passthrough', () => {
  const props = parseProperties(readText('dimension.properties'));
  assert.equal(
    props.get('dimension.overworld'),
    'minecraft:overworld minecraft:the_nether minecraft:the_end'
  );
  assert.equal(props.size, 1);
});

test('block.properties matches carrier-manifest.json with fixed light/water lines and zero collisions', () => {
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  const text = readText('block.properties');
  assert.doesNotMatch(text, /trumpet/i, 'block.properties must contain zero trumpet* instruments');

  const props = parseProperties(text);

  // Check fixed non-carrier lines
  const expectedFixed = new Map([
    ['16', 'minecraft:light:level=10'],
    ['19', 'minecraft:light:level=3'],
    ['20', 'minecraft:light:level=9'],
    ['27', 'minecraft:light:level=4'],
    ['28', 'minecraft:light:level=5'],
    ['29', 'minecraft:light:level=6'],
    ['30', 'minecraft:light:level=7'],
    ['31', 'minecraft:light:level=8'],
    ['102', 'minecraft:light:level=14 minecraft:light:level=12'],
    ['103', 'minecraft:light:level=13'],
    ['104', 'minecraft:light:level=15 minecraft:light:level=11 minecraft:tripwire'],
    ['207', 'minecraft:water'],
  ]);
  for (const [id, expectedVal] of expectedFixed) {
    assert.equal(props.get(`block.${id}`), expectedVal, `Mismatch for block.${id}`);
  }
  assert.equal(props.get('layer.solid'), 'minecraft:tinted_glass');

  // Verify every note_block / tinted_glass carrier with mcEntity > 0 is mapped cleanly
  const expectedCarrierTokens = new Map();
  const seenStates = new Map();
  for (const [blockName, info] of Object.entries(manifest.blocks)) {
    for (const s of info.states) {
      if (!s.mcEntity || s.mcEntity === 0) continue;
      assert.ok(
        s.carrierBlock === 'minecraft:note_block' || s.carrierBlock === 'minecraft:tinted_glass',
        `Unexpected carrier ${s.carrierBlock} for ${blockName} mcEntity=${s.mcEntity}`
      );
      const propParts = Object.entries(s.carrierProps ?? {})
        .sort(([a], [b]) => a.localeCompare(b))
        .map(([k, v]) => `${k}=${v}`);
      const token = [s.carrierBlock, ...propParts].join(':');
      assert.ok(!seenStates.has(token), `Duplicate carrier state ${token}`);
      seenStates.set(token, s.mcEntity);
      assert.ok(!expectedFixed.has(String(s.mcEntity)), `Collision with fixed ID ${s.mcEntity}`);
      if (!expectedCarrierTokens.has(s.mcEntity)) expectedCarrierTokens.set(s.mcEntity, []);
      expectedCarrierTokens.get(s.mcEntity).push(token);
    }
  }

  for (const [id, tokens] of expectedCarrierTokens) {
    const actual = (props.get(`block.${id}`) ?? '').split(/\s+/).filter(Boolean).sort();
    assert.deepEqual(actual, tokens.sort(), `Mismatch for manifest carrier block.${id}`);
  }

  // Distinct pool_sky vs ceiling_light
  assert.notEqual(props.get('block.15'), props.get('block.16'));

  // Zero waxed copper entries in block.properties
  assert.doesNotMatch(text, /waxed_/);

  // Zero duplicate blockstate tokens across all block.<id> lines
  const allTokens = new Map();
  for (const [k, v] of props) {
    if (!k.startsWith('block.')) continue;
    for (const tok of v.split(/\s+/).filter(Boolean)) {
      assert.ok(!allTokens.has(tok), `Collision on token ${tok} between ${allTokens.get(tok)} and ${k}`);
      allTokens.set(tok, k);
    }
  }
});

test('item.properties and entity.properties match exact Iris contracts', () => {
  const itemProps = parseProperties(readText('item.properties'));
  assert.equal(
    itemProps.get('item.10001'),
    'minecraft:carrot_on_a_stick theback:flashlight_off'
  );
  assert.equal(
    itemProps.get('item.10002'),
    'minecraft:warped_fungus_on_a_stick theback:flashlight_on'
  );

  const entityText = readText('entity.properties');
  const entityProps = parseProperties(entityText);
  assert.equal(entityProps.get('entity.1001'), 'minecraft:current_player');
  assert.doesNotMatch(entityText, /item_display/);
  assert.ok(!entityProps.has('entity.1002'));
});

test('all 14 shader PNGs and 3 blur .mcmeta files exist with valid metadata', () => {
  const texDir = path.join(shadersDir, 'textures');
  const entries = fs.readdirSync(texDir).sort();
  const pngs = entries.filter((f) => f.endsWith('.png'));
  assert.equal(pngs.length, 14, `Expected exactly 14 PNGs, got ${pngs.length}: ${pngs.join(', ')}`);
  for (const [, relTex] of EXPECTED_CUSTOM_TEXTURES) {
    const filePath = path.join(shadersDir, relTex);
    assert.ok(fs.existsSync(filePath), `Missing shader texture: ${filePath}`);
    assert.ok(fs.statSync(filePath).size > 0, `Empty shader texture: ${filePath}`);
  }

  for (const mcmeta of EXPECTED_MCMETAS) {
    const filePath = path.join(texDir, mcmeta);
    assert.ok(fs.existsSync(filePath), `Missing .mcmeta file: ${filePath}`);
    const data = JSON.parse(fs.readFileSync(filePath, 'utf8'));
    assert.equal(data?.texture?.blur, true, `${mcmeta} must set texture.blur = true`);
  }
});

test('packaged Cinema-GL43 and Compat-GL41 builds and zips exist and are under 15 MB', () => {
  const buildDir = path.join(shaderpackRoot, 'build');
  for (const name of ['TheBack-Shaders-Cinema-GL43.zip', 'TheBack-Shaders-Compat-GL41.zip']) {
    const zipPath = path.join(buildDir, name);
    assert.ok(fs.existsSync(zipPath), `Missing zip: ${zipPath}`);
    const size = fs.statSync(zipPath).size;
    assert.ok(size > 1024, `Zip suspiciously small: ${zipPath} (${size} B)`);
    assert.ok(size < 15 * 1024 * 1024, `Zip exceeds 15 MB: ${zipPath} (${size} B)`);
  }

  const cinemaStub = fs.readFileSync(
    path.join(buildDir, 'Cinema-GL43', 'shaders', 'gbuffers_terrain.fsh'),
    'utf8'
  );
  assert.match(cinemaStub, /^#version 430 core/m);
  assert.match(cinemaStub, /^#define GL43_CINEMA/m);

  const compatStub = fs.readFileSync(
    path.join(buildDir, 'Compat-GL41', 'shaders', 'gbuffers_terrain.fsh'),
    'utf8'
  );
  assert.match(compatStub, /^#version 410 core/m);
  assert.match(compatStub, /^#define GL41_COMPAT/m);

  const compatProps = parseProperties(
    fs.readFileSync(path.join(buildDir, 'Compat-GL41', 'shaders', 'shaders.properties'), 'utf8')
  );
  const compatFeats = (compatProps.get('iris.features.required') ?? '').split(/\s+/).filter(Boolean);
  for (const gl43Only of ['CUSTOM_IMAGES', 'SSBO', 'COMPUTE_SHADERS']) {
    assert.ok(!compatFeats.includes(gl43Only), `Compat-GL41 must not require ${gl43Only}`);
  }
  for (const k of compatProps.keys()) {
    assert.ok(!k.startsWith('image.'), `Compat-GL41 must not declare ${k}`);
    assert.ok(!k.startsWith('bufferObject.'), `Compat-GL41 must not declare ${k}`);
  }
});
