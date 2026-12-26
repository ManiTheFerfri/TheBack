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

function corruptEntryCrc32(zipPath, targetEntryName) {
  const buf = Buffer.from(fs.readFileSync(zipPath));
  const minOff = Math.max(0, buf.length - 65557);
  let eocdOffset = -1;
  for (let i = buf.length - 22; i >= minOff; i--) {
    if (buf.readUInt32LE(i) === 0x06054b50 && i + 22 + buf.readUInt16LE(i + 20) === buf.length) {
      eocdOffset = i;
      break;
    }
  }
  assert.notEqual(eocdOffset, -1, `missing EOCD in ${zipPath}`);
  const count = buf.readUInt16LE(eocdOffset + 10);
  let ptr = buf.readUInt32LE(eocdOffset + 16);
  let found = false;
  for (let i = 0; i < count; i++) {
    const nameLen = buf.readUInt16LE(ptr + 28);
    const extraLen = buf.readUInt16LE(ptr + 30);
    const commentLen = buf.readUInt16LE(ptr + 32);
    const name = buf.toString("utf8", ptr + 46, ptr + 46 + nameLen).replaceAll("\\", "/");
    if (name === targetEntryName) {
      buf.writeUInt32LE((buf.readUInt32LE(ptr + 16) ^ 0xffffffff) >>> 0, ptr + 16);
      found = true;
      break;
    }
    ptr += 46 + nameLen + extraLen + commentLen;
  }
  assert.ok(found, `entry ${targetEntryName} not found in ${zipPath}`);
  fs.writeFileSync(zipPath, buf);
}

function writeSyntheticDist(dir, {
  bmMaxFormat = 120,
  bmSupportedFormats = undefined,
  bmEuler = false,
  bmRotationAxis = "x",
  bmOmitRotationAxis = false,
  bmUv = [0, 0, 16, 16],
  overlayBadModel = false,
  corruptUnreadCrc = false,
  legacyLightEmission = false,
  extraFile = false,
  extraDir = false,
  duplicateSha256 = false,
  omitShaderBlockProps = false,
  bmSourcesIdleAnim = undefined,
  omitBbmodel = null,
} = {}) {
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

  const rp9Entries = {
    "pack.mcmeta": JSON.stringify({ pack: { min_format: [69, 0], max_format: [120, 0], description: ATTRIB } }),
    "assets/theback/models/block/test.json": JSON.stringify({ elements: [{ faces: { up: { uv: [0, 0, 16, 16] } } }] }),
    "assets/theback/textures/unread.bin": Buffer.from("unread-payload-for-crc-check"),
  };
  if (overlayBadModel) {
    rp9Entries["overlay_1_21_4/assets/theback/models/block/bad.json"] = JSON.stringify({
      elements: [{ rotation: { x: 10, y: 0, z: 0 }, faces: { up: { uv: [0, 0, 16, 16] } } }],
    });
  }
  addZip("TheBack-RP-v1_21_9_plus.zip", rp9Entries);
  if (corruptUnreadCrc) {
    corruptEntryCrc32(files["TheBack-RP-v1_21_9_plus.zip"], "assets/theback/textures/unread.bin");
  }
  addZip("TheBack-RP-v1_21_4_to_8.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { pack_format: 64, supported_formats: [46, 64], description: ATTRIB } }),
  });
  addZip("TheBack-RP-Legacy.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { pack_format: 34, supported_formats: [34, 42], description: ATTRIB } }),
  });
  const validIdleAnim = { name: "idle", loop: "loop", length: 2.0 };
  const bmSourceEntries = {
    "LICENSE": lic,
    "CREDITS.txt": ATTRIB,
  };
  for (const [bbFile, modelName] of [
    ["walker.bbmodel", "walker"],
    ["skin_walker_disguise.bbmodel", "skin_walker_disguise"],
    ["skin_walker_final.bbmodel", "skin_walker_final"],
  ]) {
    if (omitBbmodel === bbFile) continue;
    const anims = bbFile === "walker.bbmodel" && bmSourcesIdleAnim !== undefined
      ? bmSourcesIdleAnim
      : [validIdleAnim];
    bmSourceEntries[bbFile] = JSON.stringify({ name: modelName, animations: anims });
  }
  addZip("TheBack-BetterModel-Sources.zip", bmSourceEntries);

  const bmRotation = bmEuler
    ? { x: 12.5, y: 0, z: 0 }
    : bmOmitRotationAxis
      ? { origin: [0, 0, 0], angle: 22.5 }
      : { origin: [0, 0, 0], axis: bmRotationAxis, angle: 22.5 };
  const bmModelEl = { rotation: bmRotation, faces: { up: { uv: bmUv } } };
  const bmSupported = bmSupportedFormats ?? [46, typeof bmMaxFormat === "number" ? bmMaxFormat : 120];
  addZip("TheBack-BetterModel-Pack.zip", {
    "pack.mcmeta": JSON.stringify({ pack: { pack_format: 75, min_format: 46, max_format: bmMaxFormat, supported_formats: bmSupported, description: ATTRIB } }),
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
      ["max_format_float", { bmMaxFormat: 104.5, bmSupportedFormats: [46, 120] }, "max_format must be >= 104"],
      ["max_format_len1_array", { bmMaxFormat: [120], bmSupportedFormats: [46, 120] }, "max_format must be >= 104"],
      ["max_format_len3_array", { bmMaxFormat: [120, 0, 1], bmSupportedFormats: [46, 120] }, "max_format must be >= 104"],
      ["max_format_mixed_array", { bmMaxFormat: [120, "0"], bmSupportedFormats: [46, 120] }, "max_format must be >= 104"],
      ["max_format_float_array", { bmMaxFormat: [120.5, 0], bmSupportedFormats: [46, 120] }, "max_format must be >= 104"],
      ["euler_rotation", { bmEuler: true }, "Euler rotation {x,y,z}"],
      ["overlay_euler_rotation", { overlayBadModel: true }, "overlay_1_21_4/assets/theback/models/block/bad.json"],
      ["invalid_rotation_axis", { bmRotationAxis: "w" }, "invalid rotation axis"],
      ["missing_rotation_axis", { bmOmitRotationAxis: true }, "invalid rotation axis"],
      ["invalid_uv_len3", { bmUv: [0, 0, 16] }, "must be 4 finite numbers"],
      ["invalid_uv_len5", { bmUv: [0, 0, 16, 16, 1] }, "must be 4 finite numbers"],
      ["invalid_uv_null", { bmUv: [0, null, 16, 16] }, "must be 4 finite numbers"],
      ["corrupt_unread_crc", { corruptUnreadCrc: true }, "ZIP CRC-32 mismatch for assets/theback/textures/unread.bin"],
      ["legacy_light_emission", { legacyLightEmission: true }, "forbidden light_emission"],
      ["stray_file", { extraFile: true }, "Unexpected extra file in dist/: stray.tmp"],
      ["stray_dir", { extraDir: true }, "Unexpected non-file entry in dist/: stray-dir"],
      ["duplicate_sha256", { duplicateSha256: true }, "Duplicate entry in SHA256SUMS.txt"],
      ["missing_shader_block_props", { omitShaderBlockProps: true }, "missing shaders/block.properties"],
      ["bbmodel_missing_idle", { bmSourcesIdleAnim: [] }, 'walker.bbmodel missing looping "idle" animation'],
      ["bbmodel_non_looping_idle", { bmSourcesIdleAnim: [{ name: "idle", loop: "once", length: 2.0 }] }, 'walker.bbmodel missing looping "idle" animation'],
      ["bbmodel_short_idle", { bmSourcesIdleAnim: [{ name: "idle", loop: "loop", length: 0.5 }] }, 'walker.bbmodel missing looping "idle" animation'],
      ["bbmodel_missing_required", { omitBbmodel: "skin_walker_final.bbmodel" }, "missing required skin_walker_final.bbmodel"],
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

test("exported TheBack-BetterModel-Pack.zip has euler === 0 and nonLegacyAngle === 0", async () => {
  const { readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  assert.ok(fs.existsSync(BM_PACK_PATH), `Missing ${BM_PACK_PATH}`);
  const entries = readZipEntries(BM_PACK_PATH);
  const validAngles = new Set([-45, -22.5, 0, 22.5, 45]);
  let euler = 0;
  let nonLegacyAngle = 0;
  let checkedModels = 0;
  for (const [name, buf] of entries.entries()) {
    if (!/(?:^|\/)assets\/[^/]+\/models\/.+\.json$/.test(name)) continue;
    checkedModels++;
    const obj = JSON.parse(buf.toString("utf8"));
    for (const el of obj.elements ?? []) {
      if (!el || typeof el !== "object" || !el.rotation) continue;
      if ("x" in el.rotation || "y" in el.rotation || "z" in el.rotation) {
        euler++;
      } else if (el.rotation.angle !== undefined && !validAngles.has(el.rotation.angle)) {
        nonLegacyAngle++;
      }
    }
  }
  assert.ok(checkedModels > 0, "expected at least one model JSON in TheBack-BetterModel-Pack.zip");
  assert.equal(euler, 0, `expected 0 Euler rotations, got ${euler}`);
  assert.equal(nonLegacyAngle, 0, `expected 0 non-legacy angles, got ${nonLegacyAngle}`);
});

test("buildBetterModelLegacy copies assets/minecraft/optifine/texture.properties when present and skips all 13 player_limb items", async () => {
  const { buildBetterModelLegacy, readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "theback-bm-texprops-"));
  try {
    const texPropsContent = Buffer.from("format=lab-pbr/1.3\n", "utf8");
    const withPropsZip = path.join(tmpRoot, "with-props.zip");
    const withPropsEntries = new Map([
      ["pack.mcmeta", JSON.stringify({ pack: { pack_format: 75, description: ATTRIB } })],
      ["assets/minecraft/optifine/texture.properties", texPropsContent],
      ["assets/theback_models/items/model/sample.json", JSON.stringify({ model: { type: "minecraft:model", model: "theback_models:model/sample" } })],
      ["assets/theback_models/models/model/sample.json", JSON.stringify({ elements: [{ light_emission: 10, faces: { up: { uv: [0, 0, 16, 16] } } }] })],
    ]);
    writeZip(withPropsZip, withPropsEntries);

    const outWithProps = path.join(tmpRoot, "out-with-props.zip");
    await buildBetterModelLegacy({ inputZip: withPropsZip, outputZip: outWithProps });
    const outEntries = readZipEntries(outWithProps);
    assert.ok(outEntries.has("assets/minecraft/optifine/texture.properties"), "texture.properties must be copied into BetterModel-Legacy.zip");
    assert.deepEqual(outEntries.get("assets/minecraft/optifine/texture.properties"), texPropsContent);

    const withoutPropsZip = path.join(tmpRoot, "without-props.zip");
    withPropsEntries.delete("assets/minecraft/optifine/texture.properties");
    writeZip(withoutPropsZip, withPropsEntries);
    const outWithoutProps = path.join(tmpRoot, "out-without-props.zip");
    await buildBetterModelLegacy({ inputZip: withoutPropsZip, outputZip: outWithoutProps });
    const outWithoutEntries = readZipEntries(outWithoutProps);
    assert.equal(outWithoutEntries.has("assets/minecraft/optifine/texture.properties"), false);

    assert.ok(fs.existsSync(BM_PACK_PATH), `Missing ${BM_PACK_PATH}`);
    const outReal = path.join(tmpRoot, "out-real.zip");
    const res = await buildBetterModelLegacy({ inputZip: BM_PACK_PATH, outputZip: outReal });
    const realEntries = readZipEntries(outReal);
    assert.ok(realEntries.has("assets/minecraft/optifine/texture.properties"), "real legacy build must copy texture.properties");
    assert.equal(res.skippedPlayerLimbCount, 13, "all 13 player_limb entries must remain skipped");
    assert.ok(res.overrideCount > 0, `real legacy build must emit at least one override, got ${res.overrideCount}`);
    const realCmdMap = JSON.parse(realEntries.get("models-cmd-map.json").toString("utf8"));
    assert.equal(realCmdMap.override_count, res.overrideCount, "models-cmd-map.json override_count must match build result");
    assert.equal(
      realCmdMap.entries["player_limb/player/skin/cape"],
      undefined,
      "real legacy build must not ship player_limb/player/skin/cape"
    );
    for (const key of Object.keys(realCmdMap.entries)) {
      assert.ok(
        key.startsWith("model/"),
        `real legacy build cmdMap key must start with model/ (no player_limb/ leak), got: ${key}`
      );
    }
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

test("export-bettermodel-pack.{ps1,sh} buildJvmProxyArgs and root symlink checks match and handle SOCKS, default ports, IPv6, and creds", () => {
  const extractFn = (src, fnName) => {
    const start = src.indexOf(`function ${fnName}(`);
    assert.notEqual(start, -1, `missing ${fnName}`);
    let depth = 0;
    let bodyStarted = false;
    for (let i = start; i < src.length; i++) {
      if (src[i] === "{") { depth++; bodyStarted = true; }
      else if (src[i] === "}") {
        depth--;
        if (bodyStarted && depth === 0) return src.slice(start, i + 1);
      }
    }
    throw new Error(`unterminated function ${fnName}`);
  };

  const ps1Src = fs.readFileSync(path.join(MODELS_DIR, "export-bettermodel-pack.ps1"), "utf8");
  const shSrc = fs.readFileSync(path.join(MODELS_DIR, "export-bettermodel-pack.sh"), "utf8");

  const ps1ProxyFn = extractFn(ps1Src, "buildJvmProxyArgs");
  const shProxyFn = extractFn(shSrc, "buildJvmProxyArgs");
  assert.equal(ps1ProxyFn.replaceAll("\r\n", "\n"), shProxyFn.replaceAll("\r\n", "\n"), "buildJvmProxyArgs must stay in parity between .ps1 and .sh");

  const runProxy = (env) => {
    const warns = [];
    const fn = new Function("process", "console", `${shProxyFn}; return buildJvmProxyArgs();`);
    const args = fn({ env }, { warn: (m) => warns.push(String(m)) });
    return { args, warns };
  };

  // HTTPS_PROXY=http://proxy.example.com defaults to port 80
  assert.deepEqual(runProxy({ HTTPS_PROXY: "http://proxy.example.com" }).args, [
    "-Dhttps.proxyHost=proxy.example.com",
    "-Dhttps.proxyPort=80",
    "-Dhttp.proxyHost=proxy.example.com",
    "-Dhttp.proxyPort=80",
  ]);
  // https:// defaults to port 443
  assert.deepEqual(runProxy({ HTTPS_PROXY: "https://proxy.example.com" }).args, [
    "-Dhttps.proxyHost=proxy.example.com",
    "-Dhttps.proxyPort=443",
    "-Dhttp.proxyHost=proxy.example.com",
    "-Dhttp.proxyPort=443",
  ]);
  // SOCKS5 / SOCKS default to 1080 and emit once; SOCKS4 preserves -DsocksProxyVersion=4
  for (const scheme of ["socks5", "socks"]) {
    assert.deepEqual(runProxy({ HTTPS_PROXY: `${scheme}://[::1]` }).args, [
      "-DsocksProxyHost=::1",
      "-DsocksProxyPort=1080",
    ]);
  }
  assert.deepEqual(runProxy({ HTTPS_PROXY: "socks4://[::1]" }).args, [
    "-DsocksProxyHost=::1",
    "-DsocksProxyPort=1080",
    "-DsocksProxyVersion=4",
  ]);
  // IPv6 literal brackets stripped
  assert.deepEqual(runProxy({ HTTP_PROXY: "http://[::1]:8080" }).args, [
    "-Dhttps.proxyHost=::1",
    "-Dhttps.proxyPort=8080",
    "-Dhttp.proxyHost=::1",
    "-Dhttp.proxyPort=8080",
  ]);
  // user:pass warns once and never leaks password
  const creds = runProxy({ HTTPS_PROXY: "https://alice:S3cr3tPass!@proxy.example.com:8443" });
  assert.equal(creds.warns.length, 1);
  assert.ok(!creds.warns[0].includes("S3cr3tPass!"), "password must never be leaked in warning");
  assert.deepEqual(creds.args, [
    "-Dhttps.proxyHost=proxy.example.com",
    "-Dhttps.proxyPort=8443",
    "-Dhttp.proxyHost=proxy.example.com",
    "-Dhttp.proxyPort=8443",
  ]);

  // Invalid URL warns without leaking secret
  const bad = runProxy({ HTTPS_PROXY: "http://alice:S3cr3tPass!@proxy.example.com:notaport" });
  assert.ok(bad.warns.length >= 1);
  assert.ok(!bad.warns.join("\n").includes("S3cr3tPass!"), "password must never be leaked for invalid URL");
  assert.deepEqual(bad.args, []);

  // Root symlink check in both .ps1 and .sh rejects symlinked root directory
  const ps1SymlinkHelper = extractFn(ps1Src, "assertNotSymlinkDir");
  const shSymlinkHelper = extractFn(shSrc, "assertNotSymlinkDir");
  assert.equal(ps1SymlinkHelper.replaceAll("\r\n", "\n"), shSymlinkHelper.replaceAll("\r\n", "\n"), "assertNotSymlinkDir must stay in parity between .ps1 and .sh");
  const ps1AncestorFn = extractFn(ps1Src, "assertNoSymlinkAncestors");
  const shAncestorFn = extractFn(shSrc, "assertNoSymlinkAncestors");
  assert.equal(ps1AncestorFn.replaceAll("\r\n", "\n"), shAncestorFn.replaceAll("\r\n", "\n"), "assertNoSymlinkAncestors must stay in parity between .ps1 and .sh");

  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "theback-symlink-test-"));
  try {
    const realDir = path.join(tmpRoot, "real");
    const linkDir = path.join(tmpRoot, "link");
    fs.mkdirSync(realDir);
    fs.symlinkSync(realDir, linkDir, process.platform === "win32" ? "junction" : "dir");
    const assertNoSymlinkAncestors = new Function("fs", "path", `${shSymlinkHelper}\n${shAncestorFn}\nreturn assertNoSymlinkAncestors;`)(fs, path);
    assert.throws(() => assertNoSymlinkAncestors(linkDir, path.join(linkDir, "child.jar")), /Refusing symlink root directory/);
    assert.doesNotThrow(() => assertNoSymlinkAncestors(realDir, path.join(realDir, "child.jar")));
    assert.doesNotThrow(() => assertNoSymlinkAncestors(path.join(tmpRoot, "nonexistent"), path.join(tmpRoot, "nonexistent", "child.jar")));
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

test("provision-exporter-server.{ps1,sh} reject symlinked libraries and bm-libs roots before mkdirSync", () => {
  const extractFn = (src, fnName) => {
    const start = src.indexOf(`function ${fnName}(`);
    assert.notEqual(start, -1, `missing ${fnName}`);
    let depth = 0;
    let bodyStarted = false;
    for (let i = start; i < src.length; i++) {
      if (src[i] === "{") { depth++; bodyStarted = true; }
      else if (src[i] === "}") {
        depth--;
        if (bodyStarted && depth === 0) return src.slice(start, i + 1);
      }
    }
    throw new Error(`unterminated function ${fnName}`);
  };

  const ps1Prov = fs.readFileSync(path.join(REPO_ROOT, "tools", "provision-exporter-server.ps1"), "utf8").replaceAll("\r\n", "\n");
  const shProv = fs.readFileSync(path.join(REPO_ROOT, "tools", "provision-exporter-server.sh"), "utf8").replaceAll("\r\n", "\n");

  for (const [label, src] of [["ps1", ps1Prov], ["sh", shProv]]) {
    const libCheckIdx = src.indexOf('assertNotSymlinkDir(libRoot, "libraries");');
    const libMkdirIdx = src.indexOf("fs.mkdirSync(libRoot, { recursive: true });");
    assert.ok(libCheckIdx !== -1 && libMkdirIdx !== -1 && libCheckIdx < libMkdirIdx,
      `${label}: libRoot symlink check must run before fs.mkdirSync(libRoot)`);

    const bmCheckIdx = src.indexOf('assertNotSymlinkDir(bmRoot, "bm-libs");');
    const bmMkdirIdx = src.indexOf("fs.mkdirSync(bmRoot, { recursive: true });");
    assert.ok(bmCheckIdx !== -1 && bmMkdirIdx !== -1 && bmCheckIdx < bmMkdirIdx,
      `${label}: bmRoot symlink check must run before fs.mkdirSync(bmRoot)`);
  }

  const ps1Helper = extractFn(ps1Prov, "assertNotSymlinkDir");
  const shHelper = extractFn(shProv, "assertNotSymlinkDir");
  assert.equal(ps1Helper, shHelper, "provision assertNotSymlinkDir must stay in parity between .ps1 and .sh");
  const ps1Anc = extractFn(ps1Prov, "assertNoSymlinkAncestors");
  const shAnc = extractFn(shProv, "assertNoSymlinkAncestors");
  assert.equal(ps1Anc, shAnc, "provision assertNoSymlinkAncestors must stay in parity between .ps1 and .sh");

  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "theback-prov-symlink-"));
  try {
    const targetDir = path.join(tmpRoot, "shared-target");
    const bmLink = path.join(tmpRoot, "bm-libs");
    fs.mkdirSync(targetDir);
    fs.writeFileSync(path.join(targetDir, "keep.jar"), "precious");
    fs.symlinkSync(targetDir, bmLink, process.platform === "win32" ? "junction" : "dir");
    const assertNotSymlinkDir = new Function("fs", "path", `${shHelper}\nreturn assertNotSymlinkDir;`)(fs, path);
    assert.throws(() => assertNotSymlinkDir(bmLink, "bm-libs"), /Refusing symlink root directory: bm-libs/);
    assert.equal(fs.readFileSync(path.join(targetDir, "keep.jar"), "utf8"), "precious");
    assert.doesNotThrow(() => assertNotSymlinkDir(targetDir, "bm-libs"));
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});
