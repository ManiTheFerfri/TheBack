import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import crypto from "node:crypto";
import zlib from "node:zlib";
import { spawnSync } from "node:child_process";
import { fileURLToPath, pathToFileURL } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const MODELS_DIR = path.resolve(__dirname, "..", "..");
const REPO_ROOT = path.resolve(MODELS_DIR, "..");
const AUDITOR_PATH = path.join(REPO_ROOT, "tools", "audit-release.mjs");
const DEPS_PATH = path.join(REPO_ROOT, "tools", "exporter-deps.json");
const BM_PACK_PATH = path.join(MODELS_DIR, "build", "TheBack-BetterModel-Pack.zip");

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
function writeZip(outPath, entriesMap) {
  const names = [...entriesMap.keys()].sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
  const localParts = [];
  const centralParts = [];
  let offset = 0;
  for (const name of names) {
    const nameBuf = Buffer.from(name, "utf8");
    const raw = Buffer.isBuffer(entriesMap.get(name))
      ? entriesMap.get(name)
      : Buffer.from(entriesMap.get(name), "utf8");
    const comp = zlib.deflateRawSync(raw, { level: 6 });
    const useStore = comp.length >= raw.length;
    const payload = useStore ? raw : comp;
    const method = useStore ? 0 : 8;
    const sum = crc32(raw);

    const lh = Buffer.alloc(30);
    lh.writeUInt32LE(0x04034b50, 0);
    lh.writeUInt16LE(20, 4);
    lh.writeUInt16LE(0x0800, 6);
    lh.writeUInt16LE(method, 8);
    lh.writeUInt32LE(sum, 14);
    lh.writeUInt32LE(payload.length, 18);
    lh.writeUInt32LE(raw.length, 22);
    lh.writeUInt16LE(nameBuf.length, 26);
    localParts.push(lh, nameBuf, payload);

    const ch = Buffer.alloc(46);
    ch.writeUInt32LE(0x02014b50, 0);
    ch.writeUInt16LE(20, 4);
    ch.writeUInt16LE(20, 6);
    ch.writeUInt16LE(0x0800, 8);
    ch.writeUInt16LE(method, 10);
    ch.writeUInt32LE(sum, 16);
    ch.writeUInt32LE(payload.length, 20);
    ch.writeUInt32LE(raw.length, 24);
    ch.writeUInt16LE(nameBuf.length, 28);
    ch.writeUInt32LE(offset, 42);
    centralParts.push(ch, nameBuf);
    offset += lh.length + nameBuf.length + payload.length;
  }
  const cBuf = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(names.length, 8);
  eocd.writeUInt16LE(names.length, 10);
  eocd.writeUInt32LE(cBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, Buffer.concat([...localParts, cBuf, eocd]));
}

function sha(filePath, algo) {
  return crypto.createHash(algo).update(fs.readFileSync(filePath)).digest("hex");
}

function makeTinyPngBlue254() {
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const chunk = (type, data) => {
    const typeBuf = Buffer.from(type, "ascii");
    const lenBuf = Buffer.alloc(4);
    lenBuf.writeUInt32BE(data.length, 0);
    const crcBuf = Buffer.alloc(4);
    crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0);
    return Buffer.concat([lenBuf, typeBuf, data, crcBuf]);
  };
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(1, 0);
  ihdr.writeUInt32BE(1, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  const raw = Buffer.from([0, 0, 0, 254, 255]);
  const idat = zlib.deflateSync(raw);
  return Buffer.concat([sig, chunk("IHDR", ihdr), chunk("IDAT", idat), chunk("IEND", Buffer.alloc(0))]);
}

const ATTRIB = "GPL-3.0 | Credits: SpacePotato (SpacePotatoee), Herr Chaos, MetaOne";

function writeSyntheticDist(dir, { bmMaxFormat = 120, bmEuler = false, legacyLightEmission = false, extraFile = false, extraDir = false, duplicateSha256 = false, omitShaderBlockProps = false } = {}) {
  fs.mkdirSync(dir, { recursive: true });
  const lic = "GNU GENERAL PUBLIC LICENSE\nVersion 3\n";
  const png = makeTinyPngBlue254();

  const files = {};
  const addZip = (name, entries) => {
    const p = path.join(dir, name);
    writeZip(p, new Map(Object.entries(entries)));
    files[name] = p;
  };

  addZip("TheBack-plugin-0.1.0.jar", {
    "LICENSE": lic,
    "NOTICE": "Credits: SpacePotato (SpacePotatoee), Herr Chaos, MetaOne\n",
    "paper-plugin.yml": `name: TheBack\n# ${ATTRIB}\n`,
    "datapack/pack.mcmeta": JSON.stringify({ pack: { pack_format: 94, description: ATTRIB } }),
  });

  addZip("TheBack-RP-v1_21_9_plus.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { min_format: [69, 0], max_format: [120, 0], description: ATTRIB } }),
    "assets/theback/models/block/test.json": JSON.stringify({ elements: [{ faces: { up: { uv: [0, 0, 16, 16] } } }] }),
  });
  addZip("TheBack-RP-v1_21_4_to_8.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { pack_format: 64, supported_formats: [46, 64], description: ATTRIB } }),
  });
  addZip("TheBack-RP-Legacy.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { pack_format: 34, supported_formats: [34, 42], description: ATTRIB } }),
  });
  addZip("TheBack-BetterModel-Sources.zip", {
    "LICENSE": lic,
    "CREDITS.txt": ATTRIB,
    "walker.bbmodel": JSON.stringify({ name: "walker" }),
  });

  const bmModelEl = bmEuler
    ? { rotation: { x: 12.5, y: 0, z: 0 }, faces: { up: { uv: [0, 0, 16, 16] } } }
    : { rotation: { origin: [0, 0, 0], axis: "x", angle: 22.5 }, faces: { up: { uv: [0, 0, 16, 16] } } };
  addZip("TheBack-BetterModel-Pack.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { pack_format: 75, min_format: 46, max_format: bmMaxFormat, supported_formats: [46, bmMaxFormat], description: ATTRIB } }),
    "assets/theback_models/items/player_limb/head.json": JSON.stringify({ model: { type: "minecraft:model", model: "theback_models:player_limb/head" } }),
    "assets/theback_models/models/model/walker_head.json": JSON.stringify({ elements: [bmModelEl] }),
    "assets/theback_models/textures/model/final_form_head.png": png,
    "assets/theback_models/textures/model/final_form_head_s.png": png,
  });

  const legModelEl = legacyLightEmission
    ? { light_emission: 15, faces: { up: { uv: [0, 0, 16, 16] } } }
    : { faces: { up: { uv: [0, 0, 16, 16] } } };
  addZip("TheBack-BetterModel-Legacy.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { pack_format: 34, supported_formats: [34, 42], description: ATTRIB } }),
    "assets/theback_models/models/model/walker_head.json": JSON.stringify({ elements: [legModelEl] }),
    "assets/theback_models/textures/model/final_form_head.png": png,
    "assets/theback_models/textures/model/final_form_head_s.png": png,
  });

  const shaderEntries = {
    "shaders/shaders.properties": `# ${ATTRIB}\n`,
  };
  if (!omitShaderBlockProps) shaderEntries["shaders/block.properties"] = "block.100=minecraft:note_block\n";
  addZip("TheBack-Shaders-Cinema-GL43.zip", shaderEntries);
  addZip("TheBack-Shaders-Compat-GL41.zip", {
    "shaders/shaders.properties": `# ${ATTRIB}\n`,
    "shaders/block.properties": "block.100=minecraft:note_block\n",
  });

  if (extraFile) {
    fs.writeFileSync(path.join(dir, "stray.tmp"), "oops");
  }
  if (extraDir) {
    fs.mkdirSync(path.join(dir, "stray-dir"), { recursive: true });
  }

  const lines = Object.keys(files).sort().map((n) => `${sha(files[n], "sha256")}  ${n}`);
  if (duplicateSha256) lines.push(lines[0]);
  fs.writeFileSync(path.join(dir, "SHA256SUMS.txt"), lines.join("\n") + "\n", "utf8");

  const rpSha1 = {
    v1_21_9_plus: sha(files["TheBack-RP-v1_21_9_plus.zip"], "sha1"),
    v1_21_4_to_8: sha(files["TheBack-RP-v1_21_4_to_8.zip"], "sha1"),
    legacy: sha(files["TheBack-RP-Legacy.zip"], "sha1"),
    bettermodel: sha(files["TheBack-BetterModel-Pack.zip"], "sha1"),
    bettermodel_legacy: sha(files["TheBack-BetterModel-Legacy.zip"], "sha1"),
  };
  fs.writeFileSync(path.join(dir, "RP-SHA1SUMS.json"), JSON.stringify(rpSha1, null, 2) + "\n", "utf8");
}

function runAuditor(distDir) {
  return spawnSync(process.execPath, [AUDITOR_PATH, "--dist", distDir], { encoding: "utf8" });
}

test("exported TheBack-BetterModel-Pack.zip supports MC 26.4+ (max_format >= 104, supported_formats covers [46, 120])", async () => {
  const { readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  assert.ok(fs.existsSync(BM_PACK_PATH), `Missing ${BM_PACK_PATH}`);
  const entries = readZipEntries(BM_PACK_PATH);
  assert.ok(entries.has("pack.mcmeta"), "BetterModel pack must contain pack.mcmeta");
  const mcmeta = JSON.parse(entries.get("pack.mcmeta").toString("utf8"));
  assert.ok(mcmeta.pack.min_format <= 46, `min_format must be <= 46, got ${mcmeta.pack.min_format}`);
  assert.ok(mcmeta.pack.max_format >= 104, `max_format must be >= 104 for MC 26.4+, got ${mcmeta.pack.max_format}`);
  assert.deepEqual(mcmeta.pack.supported_formats, [46, 120]);
});

test("exporter-deps.json pins all 14 BetterModel Libby runtime JARs with valid HTTPS repos and SHA-256 digests", () => {
  const deps = JSON.parse(fs.readFileSync(DEPS_PATH, "utf8"));
  const libby = deps.betterModelLibbyLibraries;
  assert.ok(libby && typeof libby === "object", "missing betterModelLibbyLibraries");
  const repos = libby.repositories;
  assert.equal(repos.mavenCentral, "https://repo1.maven.org/maven2");
  assert.equal(repos.redlance, "https://repo.redlance.org/public");
  const entries = Object.entries(libby.lockedFiles);
  assert.equal(entries.length, 14, "expected 11 Paper BetterModelLibrary JARs + 3 RelocationHelper JARs");
  for (const [relPath, spec] of entries) {
    assert.ok(relPath.endsWith(".jar"), `expected .jar path: ${relPath}`);
    assert.ok(repos[spec.repo], `unknown repo ${spec.repo} for ${relPath}`);
    assert.match(spec.sha256, /^[0-9a-f]{64}$/, `invalid sha256 for ${relPath}`);
  }
});

test("audit-release.mjs enforces CRITICAL-1, MAJOR-3, legacy light_emission, stray files, duplicate checksums, and zipped block.properties", () => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "theback-audit-test-"));
  try {
    const okDir = path.join(tmpRoot, "ok");
    writeSyntheticDist(okDir);
    const okRes = runAuditor(okDir);
    assert.equal(okRes.status, 0, `expected synthetic dist pass:\n${okRes.stdout}\n${okRes.stderr}`);

    const cases = [
      ["max_format_97", { bmMaxFormat: 97 }, "max_format must be >= 104"],
      ["euler_rotation", { bmEuler: true }, "Euler rotation {x,y,z}"],
      ["legacy_light_emission", { legacyLightEmission: true }, "forbidden light_emission"],
      ["stray_file", { extraFile: true }, "Unexpected extra file in dist/: stray.tmp"],
      ["stray_dir", { extraDir: true }, "Unexpected non-file entry in dist/: stray-dir"],
      ["duplicate_sha256", { duplicateSha256: true }, "Duplicate entry in SHA256SUMS.txt"],
      ["missing_shader_block_props", { omitShaderBlockProps: true }, "missing shaders/block.properties"],
    ];

    for (const [label, opts, expectedText] of cases) {
      const caseDir = path.join(tmpRoot, label);
      writeSyntheticDist(caseDir, opts);
      const res = runAuditor(caseDir);
      assert.notEqual(res.status, 0, `${label}: expected audit-release.mjs to fail`);
      assert.ok(
        (res.stderr + res.stdout).includes(expectedText),
        `${label}: expected output containing "${expectedText}", got:\n${res.stderr}\n${res.stdout}`
      );
    }
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});
