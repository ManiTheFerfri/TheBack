import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const shaderpackRoot = path.resolve(__dirname, '..');
const repoRoot = path.resolve(shaderpackRoot, '..');
const shadersDir = path.join(shaderpackRoot, 'shaders');

function readShader(relPath) {
  return fs.readFileSync(path.join(shadersDir, relPath), 'utf8');
}

function readBuiltShader(variant, relPath) {
  return fs.readFileSync(path.join(shaderpackRoot, 'build', variant, 'shaders', relPath), 'utf8');
}

function parseProps(text) {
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

test('C2: Cinema GL43 restricts Poolrooms sun getShadow() and shadow distortion to levelId == 4', () => {
  const deferred1Src = readShader('program/deferred1.fsh.glsl');
  const cinemaDeferred1 = readBuiltShader('Cinema-GL43', 'program/deferred1.fsh.glsl');
  const compatDeferred1 = readBuiltShader('Compat-GL41', 'program/deferred1.fsh.glsl');

  assert.match(deferred1Src, /#ifdef GL43_CINEMA[\s\S]*?levelId == 4[\s\S]*?getShadow\(/);
  assert.doesNotMatch(
    deferred1Src,
    /#ifdef GL43_CINEMA\s+lit = getShadow\(/,
    'Cinema GL43 must not unconditionally call Poolrooms getShadow() on Level 0'
  );
  assert.match(
    cinemaDeferred1,
    /if\s*\(!lightningBypass && levelId == 4\)[\s\S]*?getShadow\(/,
    'Built Cinema deferred1 must guard getShadow() strictly on levelId == 4'
  );
  assert.match(
    compatDeferred1,
    /getShadow1Tap\(/,
    'Built Compat deferred1 must preserve getShadow1Tap() for Level 0 fallback'
  );

  const shadowVshSrc = readShader('program/shadow.vsh.glsl');
  assert.match(
    shadowVshSrc,
    /#ifdef GL43_CINEMA\s+if\s*\(shadowLevelId == 4\)\s*\{\s*gl_Position\.xyz = distortShadowPos/,
    'Cinema GL43 shadow.vsh must distort only Poolrooms (shadowLevelId == 4)'
  );
  const compatShadowVsh = readBuiltShader('Compat-GL41', 'program/shadow.vsh.glsl');
  assert.match(
    compatShadowVsh,
    /shadowLevelId == 4 \|\| \(shadowLevelId == 1 && USE_WORLDTIME_FALLBACK == 0\)/,
    'Compat GL41 shadow.vsh must preserve L0 distortion for getShadow1Tap()'
  );
});

test('C3: deferred1 computes matId == 250 distance fog from depthtex0 instead of hardcoded 1000.0', () => {
  const deferred1 = readShader('program/deferred1.fsh.glsl');
  const match = deferred1.match(/if\s*\(matId == 250\)\s*\{([\s\S]*?)\n    \}/);
  assert.ok(match, 'Missing matId == 250 branch in deferred1.fsh.glsl');
  const block = match[1];
  assert.match(block, /texture\(depthtex0,\s*vUV\)\.r/, 'matId == 250 must sample depthtex0');
  assert.match(block, /viewPosFromDepth\(passDepth,\s*vUV\)/, 'matId == 250 must compute view distance from depth');
  assert.match(block, /applyDistanceFog\(passOut,\s*passDist,/, 'matId == 250 must pass computed passDist');
  assert.doesNotMatch(block, /applyDistanceFog\(passOut,\s*1000\.0,/, 'matId == 250 must not hardcode 1000.0');
});

test('C4: Poolrooms terrain and entities apply pow(lmColor, vec3(3.0)) gamma', () => {
  const terrainFsh = readShader('program/gbuffers_terrain.fsh.glsl');
  assert.match(
    terrainFsh,
    /if\s*\(levelId == 4\)\s*\{\s*lmColor = pow\(max\(lmColor,\s*vec3\(0\.0\)\),\s*vec3\(3\.0\)\);/,
    'gbuffers_terrain must apply pow(lmColor, 3.0) when levelId == 4'
  );

  const entitiesFsh = readShader('program/gbuffers_entities.fsh.glsl');
  assert.match(
    entitiesFsh,
    /#ifdef GL43_CINEMA\s+lmColor = pow\(max\(lmColor,\s*vec3\(0\.0\)\),\s*vec3\(3\.0\)\);/,
    'gbuffers_entities Cinema must apply pow(lmColor, 3.0)'
  );
  const compatEntitiesFsh = readBuiltShader('Compat-GL41', 'program/gbuffers_entities.fsh.glsl');
  assert.match(
    compatEntitiesFsh,
    /if\s*\(levelId == 4\)\s*\{\s*lmColor = pow\(max\(lmColor,\s*vec3\(0\.0\)\),\s*vec3\(3\.0\)\);/,
    'gbuffers_entities Compat must apply pow(lmColor, 3.0) in Poolrooms without crushing L0..L324 fallback'
  );
});

test('C5: gbuffers_hand multiplies albedo by sampled lightmap color', () => {
  const handFsh = readShader('program/gbuffers_hand.fsh.glsl');
  assert.match(
    handFsh,
    /fragColortex0\s*=\s*vec4\(tex\.rgb \* lmColor,\s*tex\.a\);/,
    'gbuffers_hand must multiply tex.rgb by lmColor'
  );
});

test('C6: gbuffers_water passes vaUV2 and multiplies translucent output by lightmap', () => {
  const waterVsh = readShader('program/gbuffers_water.vsh.glsl');
  assert.match(waterVsh, /\bin\s+ivec2\s+vaUV2;/);
  assert.match(waterVsh, /\bout\s+vec2\s+vLmCoord;/);
  assert.match(waterVsh, /vLmCoord\s*=\s*\(lightLevels\s*\+\s*0\.5\)\s*\/\s*16\.0;/);

  const waterFsh = readShader('program/gbuffers_water.fsh.glsl');
  assert.match(waterFsh, /\buniform\s+sampler2D\s+lightmap;/);
  assert.match(waterFsh, /\bin\s+vec2\s+vLmCoord;/);
  assert.match(waterFsh, /vanillaWater\.rgb\s*\*=\s*texture\(lightmap,\s*vLmCoord\)\.rgb;/);
});

test('C7: composite1 preserves HDR values into composite2 and bloom extract removes upper 1.0 clamp', () => {
  const comp1 = readShader('program/composite1.fsh.glsl');
  assert.match(comp1, /fragColortex0\s*=\s*vec4\(max\(color\.rgb,\s*0\.0\),\s*1\.0\);/);
  assert.doesNotMatch(comp1, /fragColortex0\s*=\s*vec4\(clamp\(color\.rgb,\s*0\.0,\s*1\.0\),\s*1\.0\);/);

  const comp2 = readShader('program/composite2.fsh.glsl');
  assert.match(comp2, /fragColortex0\s*=\s*vec4\(clamp\(color\.rgb,\s*0\.0,\s*1\.0\),\s*1\.0\);/);

  const bloom = readShader('lib/bloom.glsl');
  assert.match(bloom, /sum\s*\+=\s*max\(texture\(colorTex,\s*octUv\)\.rgb,\s*vec3\(0\.0\)\);/);
  assert.doesNotMatch(bloom, /sum\s*\+=\s*clamp\(texture\(colorTex,\s*octUv\)\.rgb,\s*0\.0,\s*1\.0\);/);
});

test('C8: emergency-light lens boost and L1 mist exclusion use LabPBR emissive channel', () => {
  const comp1 = readShader('program/composite1.fsh.glsl');
  assert.match(comp1, /bool\s+isEmergencyLens\s*=\s*isEmergencyMat\s*&&\s*\(emissive\s*>\s*0\.5\);/);
  assert.match(comp1, /bool\s+isPureRedLens\s*=\s*isEmergencyLens\s*&&\s*\(c2\.g\s*\+\s*c2\.b\s*<\s*0\.05\);/);
  assert.match(comp1, /bool\s+isPureWhiteLens\s*=\s*isEmergencyLens\s*&&\s*!isPureRedLens;/);
  assert.match(comp1, /if\s*\(isPureWhiteLens\)\s*\{\s*color\s*=\s*vec4\(1\.0\);/);
  assert.doesNotMatch(comp1, /c2\.r\s*\+\s*c2\.g\s*\+\s*c2\.b\s*>=\s*3\.0/);

  const comp2 = readShader('program/composite2.fsh.glsl');
  assert.match(comp2, /\buniform\s+sampler2D\s+colortex3;/);
  assert.match(comp2, /float\s+emissive\s*=\s*texture\(colortex3,\s*vUV\)\.b;/);
  assert.match(comp2, /bool\s+preserveLens\s*=\s*isEmergencyMat\s*&&\s*\(emissive\s*>\s*0\.5\);/);
  assert.doesNotMatch(comp2, /c2\.r\s*\+\s*c2\.g\s*\+\s*c2\.b\s*>=\s*3\.0/);
});

test('C9: gbuffers_particles routes to colortex7 and never corrupts colortex2.a matId', () => {
  const particlesFsh = readShader('gbuffers_particles.fsh');
  assert.match(particlesFsh, /^#define\s+PASSTHROUGH_WEATHER_ONLY\s+1$/m);

  const builtCompatParticles = readBuiltShader('Compat-GL41', 'gbuffers_particles.fsh');
  assert.match(builtCompatParticles, /^#define\s+PASSTHROUGH_WEATHER_ONLY\s+1$/m);

  const props = parseProps(readShader('shaders.properties'));
  assert.equal(
    props.get('blend.gbuffers_particles.colortex7'),
    'SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA'
  );
});

test('M1: lang/en_US.lang defines labels for all profiles and screen options in both built packs', () => {
  const props = parseProps(readShader('shaders.properties'));
  const langSrc = readShader('lang/en_US.lang');
  const langProps = parseProps(langSrc);

  for (const profile of ['CINEMA', 'HIGH', 'MEDIUM', 'PERFORMANCE']) {
    assert.ok(langProps.get(`profile.${profile}`), `Missing profile.${profile} in en_US.lang`);
    assert.ok(langProps.get(`profile.${profile}.comment`), `Missing profile.${profile}.comment in en_US.lang`);
  }

  const screenTokens = (props.get('screen') ?? '')
    .split(/\s+/)
    .filter((tok) => tok && tok !== '<profile>');
  assert.ok(screenTokens.length >= 15, `Expected >= 15 screen options, got ${screenTokens.length}`);
  for (const opt of screenTokens) {
    assert.ok(langProps.get(`option.${opt}`), `Missing option.${opt} in en_US.lang`);
    assert.ok(langProps.get(`option.${opt}.comment`), `Missing option.${opt}.comment in en_US.lang`);
  }

  for (const variant of ['Cinema-GL43', 'Compat-GL41']) {
    const builtLang = readBuiltShader(variant, 'lang/en_US.lang');
    assert.equal(builtLang, langSrc, `${variant} must include identical lang/en_US.lang`);
  }
});

test('M3: glsl-iris-preamble defines IS_IRIS empty macro matching Iris 1.10.8 StandardMacros', () => {
  const preamble = fs.readFileSync(path.join(repoRoot, 'tools', 'glsl-iris-preamble.glsl'), 'utf8');
  assert.match(preamble, /^#define IS_IRIS[ \t]*$/m);
  assert.doesNotMatch(preamble, /^#define IS_IRIS\s+1$/m);
});

test('M6: SkinWalker head skips pre-lighting fog in L5/L6 and biases vertex specular UV inward', () => {
  const entitiesFsh = readShader('program/gbuffers_entities.fsh.glsl');
  assert.match(entitiesFsh, /if\s*\(isSkinWalkerHead\s*&&\s*levelId\s*!=\s*5\s*&&\s*levelId\s*!=\s*6\)/);

  const entitiesVsh = readShader('program/gbuffers_entities.vsh.glsl');
  assert.match(entitiesVsh, /\bin\s+vec2\s+mc_midTexCoord;/);
  assert.match(entitiesVsh, /mix\(vUV0,\s*midUV,\s*0\.01\)/);
});
