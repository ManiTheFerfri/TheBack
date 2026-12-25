#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const repoRoot = path.resolve(__dirname, '..');

const REQUIRED_FIXTURES = 120;
const REFS_DIR = path.join(repoRoot, 'tools', 'parity-refs');
const GOLDEN_DIR = path.join(repoRoot, 'tools', 'parity-golden');
const REPLAY_ACTUAL_DIR = path.join(repoRoot, 'theback-plugin', 'build', 'parity-replay-actual');
const GOLDEN_ACTUAL_DIR = path.join(repoRoot, 'theback-plugin', 'build', 'parity-actual');

function failClosed(message) {
  console.error(`FAIL_CLOSED: ${message}`);
  process.exit(1);
}

function listJsonFiles(dir, { allowVisitOrder = false } = {}) {
  if (!fs.existsSync(dir)) {
    return { exists: false, fixtureFiles: [], unexpectedFiles: [] };
  }
  const entries = fs.readdirSync(dir, { withFileTypes: true });
  const fixtureFiles = [];
  const unexpectedFiles = [];
  for (const entry of entries) {
    if (!entry.isFile()) {
      continue;
    }
    const name = entry.name;
    if (!name.endsWith('.json')) {
      continue;
    }
    if (allowVisitOrder && name === 'visit-order.json') {
      continue;
    }
    fixtureFiles.push(name);
  }
  fixtureFiles.sort();
  return { exists: true, fixtureFiles, unexpectedFiles };
}

function loadAndValidateFixture(filePath, gateLabel, fileName) {
  let parsed;
  try {
    const raw = fs.readFileSync(filePath, 'utf8');
    parsed = JSON.parse(raw);
  } catch (err) {
    failClosed(`[${gateLabel}] malformed JSON in ${filePath}: ${err.message}`);
  }

  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    failClosed(`[${gateLabel}] fixture root must be a JSON object in ${fileName}`);
  }

  for (const key of ['level', 'cx', 'cz', 'minY', 'maxY']) {
    if (parsed[key] === undefined) {
      failClosed(`[${gateLabel}] missing required metadata field '${key}' in ${fileName}`);
    }
  }
  if (typeof parsed.level !== 'string') {
    failClosed(`[${gateLabel}] invalid 'level' metadata in ${fileName}`);
  }
  for (const key of ['cx', 'cz', 'minY', 'maxY']) {
    if (typeof parsed[key] !== 'number' || !Number.isInteger(parsed[key])) {
      failClosed(`[${gateLabel}] invalid integer metadata '${key}' in ${fileName}`);
    }
  }
  if (!Array.isArray(parsed.palette) || !Array.isArray(parsed.blocks)) {
    failClosed(`[${gateLabel}] 'palette' and 'blocks' must be arrays in ${fileName}`);
  }

  const map = new Map();
  const palette = parsed.palette;
  const blocks = parsed.blocks;

  for (let i = 0; i < blocks.length; i++) {
    const row = blocks[i];
    if (!Array.isArray(row) || row.length !== 4) {
      failClosed(`[${gateLabel}] malformed block entry at index ${i} in ${fileName}`);
    }
    const [lx, y, lz, idx] = row;
    if (
      !Number.isInteger(lx) ||
      !Number.isInteger(y) ||
      !Number.isInteger(lz) ||
      !Number.isInteger(idx)
    ) {
      failClosed(`[${gateLabel}] non-integer block tuple at index ${i} in ${fileName}`);
    }
    if (lx < 0 || lx > 15 || lz < 0 || lz > 15) {
      failClosed(`[${gateLabel}] out-of-range local coordinate (${lx},${y},${lz}) in ${fileName}`);
    }
    if (idx < 0 || idx >= palette.length || typeof palette[idx] !== 'string') {
      failClosed(`[${gateLabel}] invalid palette index ${idx} in ${fileName} (palette length=${palette.length})`);
    }

    const state = palette[idx];
    const coordKey = `${y}|${lz}|${lx}`;
    if (map.has(coordKey)) {
      const worldX = parsed.cx * 16 + lx;
      const worldZ = parsed.cz * 16 + lz;
      failClosed(
        `[${gateLabel}] duplicate coordinate in ${fileName}: (level=${parsed.level}, cx=${parsed.cx}, cz=${parsed.cz}, x=${worldX}, y=${y}, z=${worldZ})`
      );
    }
    if (state === 'minecraft:air') {
      failClosed(
        `[${gateLabel}] unexpected minecraft:air entry in ${fileName} at (${lx},${y},${lz})`
      );
    }
    map.set(coordKey, state);
  }

  return { meta: parsed, blockMap: map };
}

function parseCoordKey(key) {
  const [yStr, lzStr, lxStr] = key.split('|');
  return { lx: Number(lxStr), y: Number(yStr), lz: Number(lzStr) };
}

function compareCoords(a, b) {
  const ca = parseCoordKey(a);
  const cb = parseCoordKey(b);
  if (ca.y !== cb.y) return ca.y - cb.y;
  if (ca.lz !== cb.lz) return ca.lz - cb.lz;
  return ca.lx - cb.lx;
}

function compareGate(gateLabel, expectedDir, actualDir, expectedFiles) {
  const actualListing = listJsonFiles(actualDir, { allowVisitOrder: false });
  if (!actualListing.exists) {
    failClosed(`[${gateLabel}] missing actual directory ${actualDir}`);
  }

  const expectedSet = new Set(expectedFiles);
  const extraActual = actualListing.fixtureFiles.filter((f) => !expectedSet.has(f));
  if (extraActual.length > 0) {
    failClosed(
      `[${gateLabel}] unexpected extra JSON file(s) in ${actualDir}: ${extraActual.slice(0, 5).join(', ')} (${extraActual.length} total)`
    );
  }

  for (const file of expectedFiles) {
    const expectedPath = path.join(expectedDir, file);
    const actualPath = path.join(actualDir, file);
    if (!fs.existsSync(actualPath)) {
      console.error(`MISMATCH [${gateLabel}]: missing actual fixture ${file}`);
      return false;
    }

    const expected = loadAndValidateFixture(expectedPath, `${gateLabel} expected`, file);
    const actual = loadAndValidateFixture(actualPath, `${gateLabel} actual`, file);

    const em = expected.meta;
    const am = actual.meta;
    if (
      em.level !== am.level ||
      em.cx !== am.cx ||
      em.cz !== am.cz ||
      em.minY !== am.minY ||
      em.maxY !== am.maxY
    ) {
      console.error(
        `MISMATCH [${gateLabel}]: metadata mismatch in ${file} expected=(level=${em.level}, cx=${em.cx}, cz=${em.cz}, minY=${em.minY}, maxY=${em.maxY}) actual=(level=${am.level}, cx=${am.cx}, cz=${am.cz}, minY=${am.minY}, maxY=${am.maxY})`
      );
      return false;
    }

    const expectedBlocks = expected.blockMap;
    const actualBlocks = actual.blockMap;

    const diffKeys = [];
    for (const [key, expState] of expectedBlocks.entries()) {
      const actState = actualBlocks.get(key) ?? 'minecraft:air';
      if (expState !== actState) {
        diffKeys.push(key);
      }
    }
    for (const [key] of actualBlocks.entries()) {
      if (!expectedBlocks.has(key)) {
        diffKeys.push(key);
      }
    }

    if (diffKeys.length > 0) {
      diffKeys.sort(compareCoords);
      const firstKey = diffKeys[0];
      const { lx, y, lz } = parseCoordKey(firstKey);
      const worldX = em.cx * 16 + lx;
      const worldZ = em.cz * 16 + lz;
      const expState = expectedBlocks.get(firstKey) ?? 'minecraft:air';
      const actState = actualBlocks.get(firstKey) ?? 'minecraft:air';
      console.error(
        `MISMATCH [${gateLabel}]: (level=${em.level}, cx=${em.cx}, cz=${em.cz}, x=${worldX}, y=${y}, z=${worldZ}, expected=${expState}, actual=${actState}) [${diffKeys.length} differing blocks in ${file}]`
      );
      return false;
    }
  }

  return true;
}

function main() {
  const refListing = listJsonFiles(REFS_DIR, { allowVisitOrder: true });
  if (refListing.fixtureFiles.length < REQUIRED_FIXTURES) {
    failClosed(
      `missing Fabric reference fixtures (found ${refListing.fixtureFiles.length}/${REQUIRED_FIXTURES} in ${REFS_DIR})`
    );
  }
  if (refListing.fixtureFiles.length > REQUIRED_FIXTURES) {
    failClosed(
      `unexpected extra Fabric reference JSON files (found ${refListing.fixtureFiles.length}/${REQUIRED_FIXTURES} in ${REFS_DIR})`
    );
  }

  const goldenListing = listJsonFiles(GOLDEN_DIR, { allowVisitOrder: false });
  if (goldenListing.fixtureFiles.length < REQUIRED_FIXTURES) {
    failClosed(
      `missing golden snapshots (found ${goldenListing.fixtureFiles.length}/${REQUIRED_FIXTURES} in ${GOLDEN_DIR})`
    );
  }
  if (goldenListing.fixtureFiles.length > REQUIRED_FIXTURES) {
    failClosed(
      `unexpected extra golden snapshot JSON files (found ${goldenListing.fixtureFiles.length}/${REQUIRED_FIXTURES} in ${GOLDEN_DIR})`
    );
  }

  const refSet = new Set(refListing.fixtureFiles);
  const unexpectedGolden = goldenListing.fixtureFiles.filter((f) => !refSet.has(f));
  if (unexpectedGolden.length > 0) {
    failClosed(
      `unexpected golden snapshot filename(s) not present in parity-refs: ${unexpectedGolden.slice(0, 5).join(', ')} (${unexpectedGolden.length} total)`
    );
  }

  const gateAOk = compareGate('Gate A / Fabric reference', REFS_DIR, REPLAY_ACTUAL_DIR, refListing.fixtureFiles);
  if (!gateAOk) {
    process.exit(1);
  }

  const gateBOk = compareGate('Gate B / deterministic golden', GOLDEN_DIR, GOLDEN_ACTUAL_DIR, goldenListing.fixtureFiles);
  if (!gateBOk) {
    process.exit(1);
  }

  console.log(
    `PARITY_GATE_PASS: ${refListing.fixtureFiles.length}/${REQUIRED_FIXTURES} Fabric reference + ${goldenListing.fixtureFiles.length}/${REQUIRED_FIXTURES} deterministic golden matched 100%`
  );
}

main();
