import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { createRequire } from "node:module";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..", "..");
const MODELS_DIR = path.join(REPO_ROOT, "models");
const SOURCES_ZIP = path.join(MODELS_DIR, "build", "TheBack-BetterModel-Sources.zip");

const require = createRequire(import.meta.url);
const { PNG } = require(path.join(REPO_ROOT, "resourcepack", "node_modules", "pngjs"));
const archiver = require(path.join(REPO_ROOT, "resourcepack", "node_modules", "archiver"));

function readJson(filePath) {
  return JSON.parse(fs.readFileSync(filePath, "utf8"));
}

function flattenBones(nodes, parentName = null, out = []) {
  for (const node of nodes) {
    if (typeof node === "string") continue;
    out.push({ node, parentName });
    if (Array.isArray(node.children)) {
      flattenBones(node.children, node.name, out);
    }
  }
  return out;
}

function collectElementIds(node) {
  const ids = [];
  for (const child of node.children ?? []) {
    if (typeof child === "string") ids.push(child);
  }
  return ids;
}

function assertValidBbmodelMeta(model, label) {
  assert.equal(model.meta?.format_version, "4.10", `${label}: format_version must be 4.10`);
  assert.equal(model.meta?.model_format, "free", `${label}: model_format must be free`);
  assert.ok(Array.isArray(model.elements), `${label}: elements must be array`);
  assert.ok(Array.isArray(model.outliner), `${label}: outliner must be array`);
  assert.ok(Array.isArray(model.textures), `${label}: textures must be array`);
}

function assertAllFaceUvsInBounds(model, label) {
  assert.ok(model.textures.length > 0, `${label}: must have at least 1 texture`);
  for (const el of model.elements) {
    assert.ok(el.faces, `${label}: element ${el.name} missing faces`);
    for (const [faceName, face] of Object.entries(el.faces)) {
      assert.equal(typeof face.texture, "number", `${label}: ${el.name}.${faceName} texture index must be number`);
      const tex = model.textures[face.texture];
      assert.ok(tex, `${label}: ${el.name}.${faceName} references missing texture index ${face.texture}`);
      assert.ok(Array.isArray(face.uv) && face.uv.length === 4, `${label}: ${el.name}.${faceName} uv must be [u1,v1,u2,v2]`);
      const [u1, v1, u2, v2] = face.uv;
      assert.ok(
        u1 >= 0 && u1 <= tex.uv_width && u2 >= 0 && u2 <= tex.uv_width,
        `${label}: ${el.name}.${faceName} U out of bounds [${u1}, ${u2}] for ${tex.name} (${tex.uv_width}x${tex.uv_height})`
      );
      assert.ok(
        v1 >= 0 && v1 <= tex.uv_height && v2 >= 0 && v2 <= tex.uv_height,
        `${label}: ${el.name}.${faceName} V out of bounds [${v1}, ${v2}] for ${tex.name} (${tex.uv_width}x${tex.uv_height})`
      );
    }
  }
}

function assertBakedTransitionAnimation(model, label) {
  assert.ok(Array.isArray(model.animations), `${label}: animations must be array`);
  const anim = model.animations.find((a) => a.name === "transition");
  assert.ok(anim, `${label}: missing 'transition' animation`);
  assert.equal(anim.length, 11.0, `${label}: transition animation length must be 11.0`);
  assert.equal(anim.loop, "once", `${label}: transition animation loop must be 'once'`);

  const rawAnimStr = JSON.stringify(anim);
  assert.ok(!/variable\./i.test(rawAnimStr), `${label}: transition animation must not contain variable.* Molang`);
  assert.ok(!/math\./i.test(rawAnimStr), `${label}: transition animation must not contain math.* Molang`);
  assert.ok(!/query\./i.test(rawAnimStr), `${label}: transition animation must not contain query.* Molang`);

  let totalKeyframes = 0;
  for (const [animatorId, animator] of Object.entries(anim.animators ?? {})) {
    for (const kf of animator.keyframes ?? []) {
      totalKeyframes++;
      assert.notEqual(
        kf.interpolation,
        "step",
        `${label}: animator ${animatorId} keyframe at t=${kf.time} must not use step interpolation`
      );
      for (const dp of kf.data_points ?? []) {
        if (animator.type === "bone") {
          for (const axis of ["x", "y", "z"]) {
            const val = Number(dp[axis]);
            assert.ok(Number.isFinite(val), `${label}: ${animatorId}.${kf.channel}@${kf.time}.${axis} must be finite numeric (got ${dp[axis]})`);
          }
        }
      }
    }
  }
  assert.ok(totalKeyframes > 100, `${label}: expected baked jitter keyframes (>100), got ${totalKeyframes}`);

  // Confirm bone jitter animators return to [0, 0, 0] at t=11.0
  const jitterBones = ["head", "right_leg", "left_leg", "right_arm", "left_arm", "body"];
  for (const boneName of jitterBones) {
    const animator = Object.values(anim.animators ?? {}).find(
      (a) => a.type === "bone" && a.name === boneName
    );
    assert.ok(animator, `${label}: missing transition animator for bone '${boneName}'`);
    const posKfs = animator.keyframes.filter((kf) => kf.channel === "position");
    assert.ok(posKfs.length >= 20, `${label}: expected baked position jitter keyframes on '${boneName}'`);
    const lastPos = posKfs.reduce((a, b) => (a.time >= b.time ? a : b));
    assert.equal(lastPos.time, 11.0, `${label}: '${boneName}' final position keyframe must be at 11.0`);
    assert.deepEqual(
      [Number(lastPos.data_points[0].x), Number(lastPos.data_points[0].y), Number(lastPos.data_points[0].z)],
      [0, 0, 0],
      `${label}: '${boneName}' must return to [0,0,0] at 11.0`
    );
  }
}

test("skin_walker_final.bbmodel: 4 textures, clamped UVs, 37 bones, baked 11.0s transition", () => {
  const filePath = path.join(MODELS_DIR, "skin_walker_final.bbmodel");
  assert.ok(fs.existsSync(filePath), "skin_walker_final.bbmodel must exist");
  const model = readJson(filePath);
  assertValidBbmodelMeta(model, "skin_walker_final");

  // 4 distinct embedded textures with exact dimensions
  assert.equal(model.textures.length, 4, "must have exactly 4 embedded textures");
  const expectedTextures = [
    ["player_placeholder", 64, 64],
    ["skinwalker_legs_texture", 64, 64],
    ["final_form_head_texture", 512, 512],
    ["skinwalker_eyes", 512, 512]
  ];
  for (const [namePart, w, h] of expectedTextures) {
    const tex = model.textures.find((t) => t.name.includes(namePart));
    assert.ok(tex, `missing texture matching ${namePart}`);
    assert.equal(tex.uv_width, w, `${namePart} uv_width`);
    assert.equal(tex.uv_height, h, `${namePart} uv_height`);
    assert.equal(tex.width, w, `${namePart} width`);
    assert.equal(tex.height, h, `${namePart} height`);
    assert.match(tex.source, /^data:image\/png;base64,/, `${namePart} must be embedded PNG data URI`);
    const decoded = PNG.sync.read(Buffer.from(tex.source.split(",")[1], "base64"));
    assert.equal(decoded.width, w, `${namePart} decoded PNG width`);
    assert.equal(decoded.height, h, `${namePart} decoded PNG height`);
  }

  // Exact bone & cube counts
  const bones = flattenBones(model.outliner);
  assert.equal(bones.length, 37, "must have all 37 bones");
  assert.equal(model.elements.length, 28, "must have all 28 cubes");
  const boneByName = new Map(bones.map((b) => [b.node.name, b.node]));
  for (const required of ["legs", "body", "head", "headwear", "base_leg1", "base_leg2", "base_leg3", "base_leg4"]) {
    assert.ok(boneByName.has(required), `missing bone ${required}`);
  }
  for (let l = 1; l <= 4; l++) {
    for (let s = 1; s <= 4; s++) {
      assert.ok(boneByName.has(`seg${s}_leg${l}`), `missing spider leg bone seg${s}_leg${l}`);
    }
  }

  // Verify bone -> texture routing
  const elementByUuid = new Map(model.elements.map((e) => [e.uuid, e]));
  const getTexNamesForBone = (boneName) => {
    const node = boneByName.get(boneName);
    const names = new Set();
    for (const id of collectElementIds(node)) {
      const el = elementByUuid.get(id);
      for (const face of Object.values(el.faces)) {
        names.add(model.textures[face.texture].name);
      }
    }
    return [...names];
  };

  for (const b of ["body", "jacket", "left_arm", "left_sleeve", "right_arm", "right_sleeve", "left_leg", "left_pants", "right_leg", "right_pants"]) {
    assert.ok(getTexNamesForBone(b).every((n) => n.includes("player_placeholder")), `${b} must use player_placeholder`);
  }
  for (let l = 1; l <= 4; l++) {
    for (let s = 1; s <= 4; s++) {
      assert.ok(
        getTexNamesForBone(`seg${s}_leg${l}`).every((n) => n.includes("skinwalker_legs_texture")),
        `seg${s}_leg${l} must use skinwalker_legs_texture`
      );
    }
  }
  assert.ok(getTexNamesForBone("head").every((n) => n.includes("final_form_head_texture")), "head must use final_form_head_texture");
  assert.ok(getTexNamesForBone("headwear").every((n) => n.includes("skinwalker_eyes")), "headwear must use skinwalker_eyes");

  // Confirm headwear fullbright Brightness(15, 15) metadata tag
  const headwearNode = boneByName.get("headwear");
  assert.equal(headwearNode.emissive, true, "headwear bone must be tagged emissive");
  assert.deepEqual(headwearNode.brightness, [15, 15], "headwear bone must specify brightness [15, 15]");

  assertAllFaceUvsInBounds(model, "skin_walker_final");
  assertBakedTransitionAnimation(model, "skin_walker_final");
});

test("skin_walker_disguise.bbmodel: v4.10, 13 bones, 12 cubes, baked 11.0s transition", () => {
  const filePath = path.join(MODELS_DIR, "skin_walker_disguise.bbmodel");
  assert.ok(fs.existsSync(filePath), "skin_walker_disguise.bbmodel must exist");
  const model = readJson(filePath);
  assertValidBbmodelMeta(model, "skin_walker_disguise");

  assert.equal(model.textures.length, 1, "must have 1 texture (player_placeholder)");
  assert.ok(model.textures[0].name.includes("player_placeholder"));
  assert.equal(model.textures[0].uv_width, 64);
  assert.equal(model.textures[0].uv_height, 64);

  const bones = flattenBones(model.outliner);
  assert.equal(bones.length, 13, "must have 13 bones");
  assert.equal(model.elements.length, 12, "must have 12 cubes");
  const boneNames = new Set(bones.map((b) => b.node.name));
  for (const required of [
    "body", "jacket", "left_arm", "left_sleeve", "right_arm", "right_sleeve",
    "left_leg", "left_pants", "right_leg", "right_pants", "head", "headwear", "default"
  ]) {
    assert.ok(boneNames.has(required), `missing bone ${required}`);
  }

  assertAllFaceUvsInBounds(model, "skin_walker_disguise");
  assertBakedTransitionAnimation(model, "skin_walker_disguise");

  // Fix 1: up/down per-face UVs reversed; side faces remain [u1, v1, u2, v2]
  const bodyEl = model.elements.find((e) => e.name === "body");
  assert.ok(bodyEl, "missing body element");
  assert.deepEqual(bodyEl.faces.up.uv, [28, 20, 20, 16], "body.up UV must be reversed");
  assert.deepEqual(bodyEl.faces.down.uv, [36, 16, 28, 20], "body.down UV must be reversed");
  assert.deepEqual(bodyEl.faces.north.uv, [20, 20, 28, 32], "body.north UV must remain [u1,v1,u2,v2]");
  assert.deepEqual(bodyEl.faces.east.uv, [16, 20, 20, 32], "body.east UV must remain [u1,v1,u2,v2]");
  assert.deepEqual(bodyEl.faces.south.uv, [32, 20, 40, 32], "body.south UV must remain [u1,v1,u2,v2]");
  assert.deepEqual(bodyEl.faces.west.uv, [28, 20, 32, 32], "body.west UV must remain [u1,v1,u2,v2]");

  // Fix 2: Blockbench native coordinates (negated X for bounds/pivots, negated X & Y for rotations)
  const leftArmBone = bones.find((b) => b.node.name === "left_arm").node;
  const leftArmEl = model.elements.find((e) => e.name === "left_arm");
  assert.equal(leftArmBone.origin[0], -4.6875, "left_arm bone pivot X must be negated");
  assert.equal(leftArmEl.origin[0], -4.6875, "left_arm cube pivot X must be negated");
  assert.deepEqual([leftArmEl.from[0], leftArmEl.to[0]], [-7.5, -3.75], "left_arm X bounds must be [-7.5, -3.75]");

  const transition = model.animations.find((a) => a.name === "transition");
  const headAnim = Object.values(transition.animators).find((a) => a.type === "bone" && a.name === "head");
  const kf05 = headAnim.keyframes.find((kf) => kf.channel === "rotation" && kf.time === 0.5);
  assert.ok(kf05, "missing head rotation keyframe at t=0.5");
  assert.deepEqual(
    [Number(kf05.data_points[0].x), Number(kf05.data_points[0].y), Number(kf05.data_points[0].z)],
    [11.70092, 19.3546, 32.00206],
    "head.rotation keyframe at t=0.5 must negate X and Y while preserving Z"
  );
});

test("walker.bbmodel: 52 bones, 47 cubes, baked axis-aligned legs, fullbright eyes on walker.png", () => {
  const filePath = path.join(MODELS_DIR, "walker.bbmodel");
  assert.ok(fs.existsSync(filePath), "walker.bbmodel must exist");
  const model = readJson(filePath);
  assertValidBbmodelMeta(model, "walker");

  // Single walker.png texture (256x256), NOT walker_eyes.png
  assert.equal(model.textures.length, 1, "walker must have single walker.png texture");
  assert.ok(model.textures[0].name.includes("walker.png"), "texture must be walker.png");
  assert.ok(!model.textures[0].name.includes("walker_eyes"), "must NOT use walker_eyes.png");
  assert.equal(model.textures[0].uv_width, 256);
  assert.equal(model.textures[0].uv_height, 256);
  assert.match(model.textures[0].source, /^data:image\/png;base64,/);

  // All 52 bones and 47 cubes
  const bones = flattenBones(model.outliner);
  assert.equal(bones.length, 52, "must have all 52 bones");
  assert.equal(model.elements.length, 47, "must have all 47 cubes");
  const boneByName = new Map(bones.map((b) => [b.node.name, b.node]));
  for (const required of ["root", "body", "head", "eyes", "abdomin", "bone"]) {
    assert.ok(boneByName.has(required), `missing bone ${required}`);
  }
  for (let l = 1; l <= 6; l++) {
    assert.ok(boneByName.has(`base_leg${l}`), `missing base_leg${l}`);
    const segCount = l <= 2 ? 5 : 6;
    for (let s = 1; s <= segCount; s++) {
      assert.ok(boneByName.has(`segment${s}_leg${l}`), `missing segment${s}_leg${l}`);
    }
  }

  // Baked ±90° leg cube rotations -> axis-aligned [0,0,0] extending along +Z with exact up/down UV rotations
  const elementByUuid = new Map(model.elements.map((e) => [e.uuid, e]));
  for (let l = 1; l <= 6; l++) {
    const segCount = l <= 2 ? 5 : 6;
    const isEven = l % 2 === 0;
    for (let s = 1; s <= segCount; s++) {
      const segNode = boneByName.get(`segment${s}_leg${l}`);
      const ids = collectElementIds(segNode);
      assert.equal(ids.length, 1, `segment${s}_leg${l} must have 1 cube`);
      const cube = elementByUuid.get(ids[0]);
      assert.deepEqual(cube.rotation, [0, 0, 0], `segment${s}_leg${l} cube rotation must be baked to [0,0,0]`);
      assert.equal(cube.box_uv, false, `segment${s}_leg${l} baked cube must set box_uv: false`);
      assert.equal(cube.uv_offset, undefined, `segment${s}_leg${l} baked cube must drop stale uv_offset`);
      const dx = cube.to[0] - cube.from[0];
      const dy = cube.to[1] - cube.from[1];
      const dz = cube.to[2] - cube.from[2];
      assert.equal(dx, dy, `segment${s}_leg${l} square cross-section after ±90° bake`);
      assert.ok(dz > dx, `segment${s}_leg${l} baked leg must extend along +Z (dx=${dx}, dz=${dz})`);
      assert.equal(cube.faces.up.rotation, isEven ? 90 : 270, `segment${s}_leg${l} up face UV rotation`);
      assert.equal(cube.faces.down.rotation, isEven ? 270 : 90, `segment${s}_leg${l} down face UV rotation`);
      if (!isEven) {
        assert.equal(cube.mirror_uv, true, `segment${s}_leg${l} odd leg cube must have mirror_uv: true`);
      }
      assert.notDeepEqual(
        cube.origin,
        segNode.origin,
        `segment${s}_leg${l} must preserve subtle bone-vs-cube pivot offset`
      );
    }
  }

  // Eyes bone: 6 cubes, walker.png UVs, fullbright Brightness(15, 15) tag
  const eyesNode = boneByName.get("eyes");
  assert.equal(eyesNode.emissive, true, "eyes bone must be tagged emissive");
  assert.deepEqual(eyesNode.brightness, [15, 15], "eyes bone must specify brightness [15, 15]");
  const eyeIds = collectElementIds(eyesNode);
  assert.equal(eyeIds.length, 6, "eyes bone must have 6 cubes");
  for (const id of eyeIds) {
    const cube = elementByUuid.get(id);
    assert.equal(cube.emissive, true, `eye cube ${cube.name} must be tagged emissive`);
    assert.deepEqual(cube.brightness, [15, 15], `eye cube ${cube.name} must specify brightness [15, 15]`);
    for (const face of Object.values(cube.faces)) {
      assert.equal(face.texture, 0, "eye cube faces must reference walker.png (index 0)");
    }
  }

  assertAllFaceUvsInBounds(model, "walker");
});

test("TheBack-BetterModel-Sources.zip exists and contains license, credits, and all 3 .bbmodel files", async () => {
  const { readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  assert.ok(fs.existsSync(SOURCES_ZIP), "TheBack-BetterModel-Sources.zip must exist");
  const entries = readZipEntries(SOURCES_ZIP);
  const names = [...entries.keys()].sort();
  assert.deepEqual(names, [
    "CREDITS.txt",
    "LICENSE",
    "skin_walker_disguise.bbmodel",
    "skin_walker_final.bbmodel",
    "walker.bbmodel"
  ]);
  const licenseText = entries.get("LICENSE").toString("utf8");
  assert.match(licenseText, /GNU GENERAL PUBLIC LICENSE/);
  assert.match(licenseText, /Version 3/);
  const creditsText = entries.get("CREDITS.txt").toString("utf8");
  for (const token of ["GPL-3.0", "SpacePotato", "Herr Chaos", "MetaOne"]) {
    assert.ok(creditsText.includes(token), `CREDITS.txt must contain "${token}"`);
  }
  for (const [name, buf] of entries.entries()) {
    if (!name.endsWith(".bbmodel")) continue;
    const parsed = JSON.parse(buf.toString("utf8"));
    assert.equal(parsed.meta?.format_version, "4.10", `${name} in zip must be valid v4.10 bbmodel`);
  }
});

test("buildBetterModelLegacy converts synthetic 1.21.4+ BetterModel zip to 1.21.0-1.21.3 overlay", async () => {
  const { buildBetterModelLegacy, readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "theback-bm-legacy-"));
  try {
    const inputZip = path.join(tmpDir, "input.zip");
    const outputZip = path.join(tmpDir, "BetterModel-Legacy.zip");

    // Build synthetic 1.21.4+ BetterModel zip
    const sentinelPng = new PNG({ width: 2, height: 2, colorType: 6, bitDepth: 8 });
    for (let i = 0; i < sentinelPng.data.length; i += 4) {
      sentinelPng.data[i] = 40;
      sentinelPng.data[i + 1] = 10;
      sentinelPng.data[i + 2] = 254; // SkinWalker head sentinel!
      sentinelPng.data[i + 3] = 255;
    }
    const sentinelBuf = PNG.sync.write(sentinelPng, { colorType: 6, bitDepth: 8 });
    const dummyPng = PNG.sync.write(new PNG({ width: 1, height: 1, colorType: 6, bitDepth: 8 }));

    await new Promise((resolve, reject) => {
      const out = fs.createWriteStream(inputZip);
      const zip = archiver("zip", { zlib: { level: 6 } });
      out.on("close", resolve);
      zip.on("error", reject);
      zip.pipe(out);

      zip.append(
        JSON.stringify({ pack: { pack_format: 46, description: "Synthetic BetterModel" } }),
        { name: "pack.mcmeta" }
      );
      zip.append(
        JSON.stringify({ model: { type: "minecraft:model", model: "theback_models:model/foo" } }),
        { name: "assets/theback_models/items/model/foo.json" }
      );
      zip.append(
        JSON.stringify({ model: { type: "minecraft:model", model: "theback_models:model/bar" } }),
        { name: "assets/theback_models/items/model/bar.json" }
      );
      zip.append(
        JSON.stringify({ elements: [], textures: { "0": "theback_models:item/foo" } }),
        { name: "assets/theback_models/models/model/foo.json" }
      );
      zip.append(
        JSON.stringify({ elements: [], textures: { "0": "theback_models:item/foo" } }),
        { name: "assets/theback_models/models/model/bar.json" }
      );
      zip.append(dummyPng, { name: "assets/theback_models/textures/item/foo.png" });
      zip.append(sentinelBuf, {
        name: "assets/theback_models/textures/entity/skinwalker/final_form_head_texture_s.png"
      });
      zip.finalize();
    });

    const result = await buildBetterModelLegacy({ inputZip, outputZip });
    assert.equal(result.overrideCount, 2, "must emit 2 overrides");
    assert.ok(fs.existsSync(outputZip), "output zip must exist");

    const entries = readZipEntries(outputZip);
    assert.ok(entries.has("pack.mcmeta"), "must contain pack.mcmeta");
    const mcmeta = JSON.parse(entries.get("pack.mcmeta").toString("utf8"));
    assert.equal(mcmeta.pack.pack_format, 34);
    assert.deepEqual(mcmeta.pack.supported_formats, [34, 42]);
    assert.match(mcmeta.pack.description, /GPL-3\.0/);
    assert.match(mcmeta.pack.description, /SpacePotato/);
    assert.match(mcmeta.pack.description, /Herr Chaos/);
    assert.match(mcmeta.pack.description, /MetaOne/);

    const overrideKey = "assets/minecraft/models/item/leather_horse_armor.json";
    assert.ok(entries.has(overrideKey), "must emit leather_horse_armor.json");
    const itemModel = JSON.parse(entries.get(overrideKey).toString("utf8"));
    assert.equal(itemModel.overrides.length, 2);
    assert.equal(itemModel.overrides[0].predicate.custom_model_data, 50000);
    assert.equal(itemModel.overrides[0].model, "theback_models:model/bar");
    assert.equal(itemModel.overrides[1].predicate.custom_model_data, 50001);
    assert.equal(itemModel.overrides[1].model, "theback_models:model/foo");

    assert.ok(entries.has("assets/theback_models/models/model/foo.json"));
    assert.ok(entries.has("assets/theback_models/textures/item/foo.png"));

    const outSentinelKey = "assets/theback_models/textures/entity/skinwalker/final_form_head_texture_s.png";
    assert.ok(entries.has(outSentinelKey), "must preserve *_s.png sentinel texture");
    const decodedSentinel = PNG.sync.read(entries.get(outSentinelKey));
    assert.equal(decodedSentinel.data[2], 254, "SkinWalker head sentinel B=254 must pass through untouched");
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("buildBetterModelLegacy fails closed on 2-child composite model.models", async () => {
  const { buildBetterModelLegacy } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "theback-bm-composite-"));
  try {
    const inputZip = path.join(tmpDir, "composite.zip");
    const outputZip = path.join(tmpDir, "BetterModel-Legacy.zip");

    await new Promise((resolve, reject) => {
      const out = fs.createWriteStream(inputZip);
      const zip = archiver("zip", { zlib: { level: 6 } });
      out.on("close", resolve);
      zip.on("error", reject);
      zip.pipe(out);
      zip.append(
        JSON.stringify({
          model: {
            type: "minecraft:composite",
            models: [
              { type: "minecraft:model", model: "theback_models:model/part_a" },
              { type: "minecraft:model", model: "theback_models:model/part_b" }
            ]
          }
        }),
        { name: "assets/theback_models/items/model/composite.json" }
      );
      zip.finalize();
    });

    await assert.rejects(
      () => buildBetterModelLegacy({ inputZip, outputZip }),
      /Unsupported composite BetterModel item definition with multiple models/
    );
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("export-bettermodel-pack scripts enforce rotation-mode: LEGACY and legacy builder skips multi-model player_limb + strips light_emission", async () => {
  const ps1 = fs.readFileSync(path.join(MODELS_DIR, "export-bettermodel-pack.ps1"), "utf8");
  const sh = fs.readFileSync(path.join(MODELS_DIR, "export-bettermodel-pack.sh"), "utf8");
  assert.match(ps1, /rotation-mode:\s*LEGACY/, "export-bettermodel-pack.ps1 must set rotation-mode: LEGACY");
  assert.match(sh, /rotation-mode:\s*LEGACY/, "export-bettermodel-pack.sh must set rotation-mode: LEGACY");
  assert.doesNotMatch(ps1, /rotation-mode:\s*AUTO/, "export-bettermodel-pack.ps1 must not use rotation-mode: AUTO");
  assert.doesNotMatch(sh, /rotation-mode:\s*AUTO/, "export-bettermodel-pack.sh must not use rotation-mode: AUTO");

  const { buildBetterModelLegacy, readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "theback-bm-m3-"));
  try {
    const inputZip = path.join(tmpDir, "input.zip");
    const outputZip = path.join(tmpDir, "BetterModel-Legacy.zip");
    await new Promise((resolve, reject) => {
      const out = fs.createWriteStream(inputZip);
      const zip = archiver("zip", { zlib: { level: 6 } });
      out.on("close", resolve);
      zip.on("error", reject);
      zip.pipe(out);
      zip.append(
        JSON.stringify({ model: { type: "minecraft:model", model: "theback_models:model/glow" } }),
        { name: "assets/theback_models/items/model/glow.json" }
      );
      zip.append(
        JSON.stringify({
          model: {
            type: "minecraft:condition",
            property: "custom_model_data",
            on_true: {
              type: "minecraft:composite",
              models: [
                { type: "minecraft:model", model: "theback_models:player_limb/part_1" },
                {
                  type: "minecraft:select",
                  cases: [{ when: "a", model: { type: "minecraft:model", model: "theback_models:player_limb/part_2" } }]
                }
              ]
            },
            on_false: { type: "minecraft:empty" }
          }
        }),
        { name: "assets/theback_models/items/player_limb/head.json" }
      );
      zip.append(
        JSON.stringify({
          elements: [{ from: [0, 0, 0], to: [1, 1, 1], light_emission: 15, faces: {} }]
        }),
        { name: "assets/theback_models/models/model/glow.json" }
      );
      zip.finalize();
    });

    const result = await buildBetterModelLegacy({ inputZip, outputZip });
    assert.equal(result.overrideCount, 1, "must emit only representable model/glow");
    assert.equal(result.skippedPlayerLimbCount, 1, "must skip multi-part player_limb composite instead of collapsing");

    const entries = readZipEntries(outputZip);
    const glow = JSON.parse(entries.get("assets/theback_models/models/model/glow.json").toString("utf8"));
    assert.equal(glow.elements[0].light_emission, undefined, "must strip light_emission for pack_format 34");
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("buildBetterModelLegacy splits allowlisted walker_head composite into 3 exact CMD entries", async () => {
  const { buildBetterModelLegacy, readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  const realPack = path.join(MODELS_DIR, "build", "TheBack-BetterModel-Pack.zip");
  assert.ok(fs.existsSync(realPack), "Re-exported TheBack-BetterModel-Pack.zip must exist");

  // Confirm 0 Euler rotations and 0 non-legacy angles in the real re-exported pack
  const validAngles = new Set([-45, -22.5, 0, 22.5, 45]);
  const packEntries = readZipEntries(realPack);
  for (const [name, buf] of packEntries.entries()) {
    if (!name.startsWith("assets/theback_models/models/") || !name.endsWith(".json")) continue;
    const obj = JSON.parse(buf.toString("utf8"));
    for (const el of obj.elements ?? []) {
      if (!el.rotation) continue;
      assert.equal("x" in el.rotation || "y" in el.rotation || "z" in el.rotation, false, `${name}: unexpected Euler rotation`);
      if (el.rotation.angle !== undefined) {
        assert.ok(validAngles.has(el.rotation.angle), `${name}: non-legacy angle ${el.rotation.angle}`);
      }
    }
  }

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "theback-bm-walker-head-"));
  try {
    const outputZip = path.join(tmpDir, "BetterModel-Legacy.zip");
    const result = await buildBetterModelLegacy({ inputZip: realPack, outputZip });
    assert.equal(result.splitCompositeCount, 1, "must split exact 1 allowlisted composite (walker_head)");
    assert.equal(result.skippedPlayerLimbCount, 12, "must skip all 12 unrepresentable player_limb composites");
    for (const i of [1, 2, 3]) {
      const entry = result.cmdMap[`model/walker_head_${i}`];
      assert.ok(entry, `missing split entry model/walker_head_${i}`);
      assert.equal(entry.model, `theback_models:model/walker_head_${i}`);
      assert.equal(entry.compositeParent, "model/walker_head");
    }
    const outEntries = readZipEntries(outputZip);
    for (const [name, buf] of outEntries.entries()) {
      if (!name.startsWith("assets/theback_models/models/") || !name.endsWith(".json")) continue;
      const obj = JSON.parse(buf.toString("utf8"));
      for (const el of obj.elements ?? []) {
        assert.equal(el.light_emission, undefined, `${name}: light_emission must be stripped`);
      }
    }
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
