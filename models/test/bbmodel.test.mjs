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

function assertLoopingIdleAnimation(model, label, expectedBones) {
  assert.ok(Array.isArray(model.animations), `${label}: animations must be array`);
  const idle = model.animations.find((a) => a.name === "idle");
  assert.ok(idle, `${label}: missing looping 'idle' animation required by BetterModel 3.9.0 modifiers`);
  assert.equal(idle.loop, "loop", `${label}: idle animation loop must be 'loop'`);
  assert.equal(idle.override, false, `${label}: idle animation override must be false`);
  assert.ok(
    idle.length >= 1.0,
    `${label}: idle animation length must be >= 1.0s multi-step ladder (got ${idle.length}) to avoid 50% loop-wrap skips`
  );
  const expectedMinSteps = Math.round(idle.length / 0.05) + 1;
  const animatorsByName = new Map(
    Object.values(idle.animators ?? {})
      .filter((a) => a.type === "bone")
      .map((a) => [a.name, a])
  );
  for (const boneName of expectedBones) {
    const animator = animatorsByName.get(boneName);
    assert.ok(animator, `${label}: idle animation missing animator for bone '${boneName}'`);
    assert.ok(
      Array.isArray(animator.keyframes) && animator.keyframes.length >= expectedMinSteps,
      `${label}: idle bone '${boneName}' must have >= ${expectedMinSteps} 1-tick keyframes (got ${animator.keyframes?.length})`
    );
    const times = animator.keyframes.map((k) => k.time).sort((a, b) => a - b);
    assert.equal(times[0], 0, `${label}: idle bone '${boneName}' must start at t=0`);
    assert.equal(times[times.length - 1], idle.length, `${label}: idle bone '${boneName}' must end at t=${idle.length}`);
    for (let i = 1; i < times.length; i++) {
      const dt = times[i] - times[i - 1];
      assert.ok(
        dt > 0 && dt <= 0.0501,
        `${label}: idle bone '${boneName}' keyframe spacing at index ${i} must be <= 0.05s (got ${dt})`
      );
    }
    for (const kf of animator.keyframes) {
      assert.equal(kf.channel, "rotation");
      assert.deepEqual(
        [Number(kf.data_points[0].x), Number(kf.data_points[0].y), Number(kf.data_points[0].z)],
        [0, 0, 0],
        `${label}: idle bone '${boneName}' keyframe must be zero no-op rotation`
      );
    }
  }
}

test("BetterModel rigs use default startTicks=1 (never .start(0)) on IDLE_MODIFIER", () => {
  const rigPaths = [
    path.join(REPO_ROOT, "theback-plugin", "src", "main", "java", "com", "theback", "entity", "walker", "WalkerBetterModelRig.java"),
    path.join(REPO_ROOT, "theback-plugin", "src", "main", "java", "com", "theback", "entity", "skinwalker", "SkinWalkerBetterModelRig.java")
  ];
  for (const rigPath of rigPaths) {
    const src = fs.readFileSync(rigPath, "utf8");
    const match = src.match(/IDLE_MODIFIER\s*=\s*AnimationModifier\.builder\(\)[\s\S]*?\.build\(\);/);
    assert.ok(match, `${path.basename(rigPath)}: missing IDLE_MODIFIER builder`);
    assert.doesNotMatch(
      match[0],
      /\.start\(\s*0\s*\)/,
      `${path.basename(rigPath)}: IDLE_MODIFIER must NOT call .start(0) (BetterModel skips modifiers when interpolationDuration < 1)`
    );
  }
});

test("skin_walker_final.bbmodel: 4 textures, clamped UVs, BoneTags player limbs, looping idle, baked 11.0s transition", () => {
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

  // Exact bone & cube counts: 37 - 5 overlays + 11 p*_* sub-limbs = 43 bones; 28 - 10 + 11 = 29 cubes
  const bones = flattenBones(model.outliner);
  assert.equal(bones.length, 43, "must have 43 bones (11 BetterModel PlayerLimb sub-bones, 0 duplicate overlays)");
  assert.equal(model.elements.length, 29, "must have 29 cubes (11 PlayerLimb + 16 spider legs + head + headwear)");
  const boneByName = new Map(bones.map((b) => [b.node.name, b.node]));
  for (const required of ["legs", "body", "head", "headwear", "base_leg1", "base_leg2", "base_leg3", "base_leg4"]) {
    assert.ok(boneByName.has(required), `missing bone ${required}`);
  }
  for (const overlay of ["jacket", "left_sleeve", "right_sleeve", "left_pants", "right_pants"]) {
    assert.ok(!boneByName.has(overlay), `duplicate opaque overlay bone '${overlay}' must be removed`);
  }
  const finalPlayerLimbBones = [
    "pc_skin_chest", "pw_skin_waist", "phip_skin_hip",
    "pra_skin_rarm", "prfa_skin_rforearm",
    "pla_skin_larm", "plfa_skin_lforearm",
    "prl_skin_rleg", "prfl_skin_rforeleg",
    "pll_skin_lleg", "plfl_skin_lforeleg"
  ];
  for (const b of finalPlayerLimbBones) {
    assert.ok(boneByName.has(b), `missing BetterModel PlayerLimb bone ${b}`);
  }
  assert.ok(!boneByName.has("ph_skin_head"), "final form must NOT replace custom head with PlayerLimb.HEAD");
  for (const pivot of ["body", "left_arm", "right_arm", "left_leg", "right_leg"]) {
    assert.equal(collectElementIds(boneByName.get(pivot)).length, 0, `pivot bone '${pivot}' must have no static placeholder cube`);
  }
  const spiderLegBones = [];
  for (let l = 1; l <= 4; l++) {
    for (let s = 1; s <= 4; s++) {
      assert.ok(boneByName.has(`seg${s}_leg${l}`), `missing spider leg bone seg${s}_leg${l}`);
      spiderLegBones.push(`seg${s}_leg${l}`);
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

  for (const b of finalPlayerLimbBones) {
    assert.ok(getTexNamesForBone(b).every((n) => n.includes("player_placeholder")), `${b} must use player_placeholder`);
  }
  for (const b of spiderLegBones) {
    assert.ok(
      getTexNamesForBone(b).every((n) => n.includes("skinwalker_legs_texture")),
      `${b} must use skinwalker_legs_texture`
    );
  }
  assert.ok(getTexNamesForBone("head").every((n) => n.includes("final_form_head_texture")), "head must use final_form_head_texture");
  assert.ok(getTexNamesForBone("headwear").every((n) => n.includes("skinwalker_eyes")), "headwear must use skinwalker_eyes");

  // Confirm headwear fullbright Brightness(15, 15) metadata tag
  const headwearNode = boneByName.get("headwear");
  assert.equal(headwearNode.emissive, true, "headwear bone must be tagged emissive");
  assert.deepEqual(headwearNode.brightness, [15, 15], "headwear bone must specify brightness [15, 15]");

  assertAllFaceUvsInBounds(model, "skin_walker_final");
  assertLoopingIdleAnimation(model, "skin_walker_final", ["body", "head", ...spiderLegBones]);
  assertBakedTransitionAnimation(model, "skin_walker_final");
});

test("skin_walker_disguise.bbmodel: v4.10, BoneTags player limbs, looping idle, baked 11.0s transition", () => {
  const filePath = path.join(MODELS_DIR, "skin_walker_disguise.bbmodel");
  assert.ok(fs.existsSync(filePath), "skin_walker_disguise.bbmodel must exist");
  const model = readJson(filePath);
  assertValidBbmodelMeta(model, "skin_walker_disguise");

  assert.equal(model.textures.length, 1, "must have 1 texture (player_placeholder)");
  assert.ok(model.textures[0].name.includes("player_placeholder"));
  assert.equal(model.textures[0].uv_width, 64);
  assert.equal(model.textures[0].uv_height, 64);

  // 13 - 6 overlays + 12 p*_* sub-limbs = 19 bones; 12 PlayerLimb cubes
  const bones = flattenBones(model.outliner);
  assert.equal(bones.length, 19, "must have 19 bones (6 pivot + default + 12 BetterModel PlayerLimb sub-bones)");
  assert.equal(model.elements.length, 12, "must have 12 PlayerLimb cubes (0 duplicate opaque overlays)");
  const boneByName = new Map(bones.map((b) => [b.node.name, b.node]));
  for (const required of ["body", "left_arm", "right_arm", "left_leg", "right_leg", "head", "default"]) {
    assert.ok(boneByName.has(required), `missing bone ${required}`);
  }
  for (const overlay of ["jacket", "left_sleeve", "right_sleeve", "left_pants", "right_pants", "headwear"]) {
    assert.ok(!boneByName.has(overlay), `duplicate opaque overlay bone '${overlay}' must be removed from disguise`);
  }
  const disguisePlayerLimbBones = [
    "pc_skin_chest", "pw_skin_waist", "phip_skin_hip",
    "pra_skin_rarm", "prfa_skin_rforearm",
    "pla_skin_larm", "plfa_skin_lforearm",
    "prl_skin_rleg", "prfl_skin_rforeleg",
    "pll_skin_lleg", "plfl_skin_lforeleg",
    "ph_skin_head"
  ];
  for (const b of disguisePlayerLimbBones) {
    assert.ok(boneByName.has(b), `missing BetterModel PlayerLimb bone ${b}`);
  }
  for (const pivot of ["body", "left_arm", "right_arm", "left_leg", "right_leg", "head"]) {
    assert.equal(collectElementIds(boneByName.get(pivot)).length, 0, `pivot bone '${pivot}' must have no static placeholder cube`);
  }

  assertAllFaceUvsInBounds(model, "skin_walker_disguise");
  assertLoopingIdleAnimation(model, "skin_walker_disguise", ["body", "head"]);
  assertBakedTransitionAnimation(model, "skin_walker_disguise");

  // Fix 2: Blockbench native coordinates preserved on parent pivot bones & sub-limb X bounds
  const leftArmBone = boneByName.get("left_arm");
  assert.equal(leftArmBone.origin[0], -4.6875, "left_arm bone pivot X must be negated");
  const leftArmSubEl = model.elements.find((e) => e.name === "pla_skin_larm");
  assert.ok(leftArmSubEl, "missing pla_skin_larm element");
  assert.deepEqual([leftArmSubEl.from[0], leftArmSubEl.to[0]], [-7.5, -3.75], "left_arm X bounds must be [-7.5, -3.75]");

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
  const walkerIdleBones = ["root"];
  for (let l = 1; l <= 6; l++) {
    const segCount = l <= 2 ? 5 : 6;
    for (let s = 1; s <= segCount; s++) {
      walkerIdleBones.push(`segment${s}_leg${l}`);
    }
  }
  assertLoopingIdleAnimation(model, "walker", walkerIdleBones);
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
