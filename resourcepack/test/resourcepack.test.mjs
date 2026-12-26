import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import crypto from "node:crypto";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";
import archiver from "archiver";
import { writeZip } from "../generate.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const RP_DIR = path.resolve(__dirname, "..");
const REPO_ROOT = path.resolve(RP_DIR, "..");
const BUILD_DIR = path.join(RP_DIR, "build");

const MAX_ZIP_BYTES = 150 * 1024 * 1024;
const ZIP_VARIANTS = {
  v1_21_9_plus: "TheBack-RP-v1_21_9_plus.zip",
  v1_21_4_to_8: "TheBack-RP-v1_21_4_to_8.zip",
  Legacy: "TheBack-RP-Legacy.zip"
};

const LOOPING_TRACKS = [
  "ambience",
  "water_pipe",
  "gas_pipe",
  "level2_warp_creaking_loop",
  "poolrooms_ambience_noon",
  "poolrooms_ambience_sunset",
  "smiler_laugh",
  "smiler_glitch",
  "infinite_grass_ambience",
  "wind_tunnel_ambience",
  "fluorescent_light",
  "fluorescent_light2",
  "emergency_light_alarm",
  "skinwalker_chase",
  "falling"
];

const UNREFERENCED_OGG = [
  "level324/tunnel_abience",
  "level324/walker-start-screech",
  "walker/footstep/walker-step1",
  "walker/footstep/walker-step2"
];

const NON_MUTED_WOOD_COPPER_EVENTS = [
  "minecraft:block.nether_wood.step",
  "minecraft:block.bamboo_wood.step",
  "minecraft:block.cherry_wood.step",
  "minecraft:block.bamboo.step",
  "minecraft:block.azalea.step",
  "minecraft:block.azalea_leaves.step",
  "minecraft:block.flowering_azalea.step",
  "minecraft:block.cherry_leaves.step",
  "minecraft:block.cherry_sapling.step",
  "minecraft:block.mangrove_roots.step",
  "minecraft:block.muddy_mangrove_roots.step",
  "minecraft:block.nether_sprouts.step",
  "minecraft:block.hanging_roots.step",
  "minecraft:block.roots.step",
  "minecraft:block.moss.step",
  "minecraft:block.moss_carpet.step",
  "minecraft:block.chiseled_bookshelf.step",
  "minecraft:block.hanging_sign.step",
  "minecraft:block.copper_bulb.step",
  "minecraft:block.copper_grate.step",
  "minecraft:block.copper_golem_statue.step",
  "minecraft:block.shelf.step",
  "minecraft:block.bamboo_wood_hanging_sign.step",
  "minecraft:block.cherry_wood_hanging_sign.step",
  "minecraft:block.nether_wood_hanging_sign.step"
];

const STANDARD_INSTRUMENTS_1_21 = [
  "harp",
  "basedrum",
  "snare",
  "hat",
  "bass",
  "flute",
  "bell",
  "guitar",
  "chime",
  "xylophone",
  "iron_xylophone",
  "cow_bell",
  "didgeridoo",
  "bit",
  "banjo",
  "pling",
  "zombie",
  "skeleton",
  "creeper",
  "dragon",
  "wither_skeleton",
  "piglin",
  "custom_head"
];

const TRUMPET_INSTRUMENTS_26_1 = [
  "trumpet",
  "trumpet_exposed",
  "trumpet_weathered",
  "trumpet_oxidized"
];

const LEGACY_ALLOWED_ANGLES = new Set([-45, -22.5, 0, 22.5, 45]);

/**
 * Pure-Node ZIP reader parsing the central directory (supports stored & deflated entries).
 */
function openZip(zipPath) {
  const buf = fs.readFileSync(zipPath);
  const minEocdOffset = Math.max(0, buf.length - 65557);
  let eocdOffset = -1;
  for (let i = buf.length - 22; i >= minEocdOffset; i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) {
      eocdOffset = i;
      break;
    }
  }
  assert.notEqual(eocdOffset, -1, `Could not find EOCD in ${zipPath}`);

  const totalEntries = buf.readUInt16LE(eocdOffset + 10);
  const cdOffset = buf.readUInt32LE(eocdOffset + 16);
  const entries = new Map();

  let offset = cdOffset;
  for (let i = 0; i < totalEntries; i++) {
    assert.equal(buf.readUInt32LE(offset), 0x02014b50, `Bad central dir signature in ${zipPath}`);
    const method = buf.readUInt16LE(offset + 10);
    const compressedSize = buf.readUInt32LE(offset + 20);
    const uncompressedSize = buf.readUInt32LE(offset + 24);
    const nameLen = buf.readUInt16LE(offset + 28);
    const extraLen = buf.readUInt16LE(offset + 30);
    const commentLen = buf.readUInt16LE(offset + 32);
    const localHeaderOffset = buf.readUInt32LE(offset + 42);
    const name = buf.toString("utf8", offset + 46, offset + 46 + nameLen);
    entries.set(name, { method, compressedSize, uncompressedSize, localHeaderOffset });
    offset += 46 + nameLen + extraLen + commentLen;
  }

  return {
    buf,
    entries,
    has(name) {
      return entries.has(name);
    },
    readBuffer(name) {
      const e = entries.get(name);
      assert.ok(e, `Missing zip entry '${name}' in ${path.basename(zipPath)}`);
      const lho = e.localHeaderOffset;
      assert.equal(buf.readUInt32LE(lho), 0x04034b50, `Bad local header for ${name}`);
      const fnLen = buf.readUInt16LE(lho + 26);
      const exLen = buf.readUInt16LE(lho + 28);
      const dataStart = lho + 30 + fnLen + exLen;
      const comp = buf.subarray(dataStart, dataStart + e.compressedSize);
      if (e.method === 0) return Buffer.from(comp);
      if (e.method === 8) return zlib.inflateRawSync(comp);
      throw new Error(`Unsupported compression method ${e.method} for ${name}`);
    },
    readJson(name) {
      return JSON.parse(this.readBuffer(name).toString("utf8"));
    },
    readText(name) {
      return this.readBuffer(name).toString("utf8");
    }
  };
}

const zipCache = new Map();
function getZip(variant) {
  if (!zipCache.has(variant)) {
    const p = path.join(BUILD_DIR, ZIP_VARIANTS[variant]);
    assert.ok(fs.existsSync(p), `Missing built zip: ${p}`);
    zipCache.set(variant, openZip(p));
  }
  return zipCache.get(variant);
}

const manifest = JSON.parse(fs.readFileSync(path.join(RP_DIR, "carrier-manifest.json"), "utf8"));
const upstreamSounds = JSON.parse(
  fs.readFileSync(
    path.join(REPO_ROOT, "upstream/src/main/resources/assets/spb-revamped/sounds.json"),
    "utf8"
  )
);
const stepMuteMap = JSON.parse(
  fs.readFileSync(path.join(REPO_ROOT, "docs/step-sound-mute-map.json"), "utf8")
);

test("1. All 3 protocol-targeted zips exist, fit <= 150 MB, and match checksums.json", () => {
  const checksumsPath = path.join(BUILD_DIR, "checksums.json");
  assert.ok(fs.existsSync(checksumsPath), "Missing resourcepack/build/checksums.json");
  const checksums = JSON.parse(fs.readFileSync(checksumsPath, "utf8"));
  const seenUuids = new Set();

  for (const [variant, fileName] of Object.entries(ZIP_VARIANTS)) {
    const zipPath = path.join(BUILD_DIR, fileName);
    assert.ok(fs.existsSync(zipPath), `Missing ${zipPath}`);
    const data = fs.readFileSync(zipPath);
    assert.ok(data.length > 0 && data.length <= MAX_ZIP_BYTES, `${fileName} size ${data.length} exceeds 150 MB`);
    const sha1 = crypto.createHash("sha1").update(data).digest("hex");
    const entry = checksums[variant];
    assert.ok(entry, `checksums.json missing entry for ${variant}`);
    assert.equal(entry.file, fileName);
    assert.equal(entry.sizeBytes, data.length);
    assert.match(entry.sha1, /^[0-9a-f]{40}$/);
    assert.equal(entry.sha1, sha1);
    assert.match(entry.uuid, /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/);
    assert.ok(!seenUuids.has(entry.uuid), `Duplicate UUID across variants: ${entry.uuid}`);
    seenUuids.add(entry.uuid);
  }
});

test("2. pack.mcmeta formats, overlays, and GPL-3.0 + upstream attributions match verbatim", () => {
  const mNew = getZip("v1_21_9_plus").readJson("pack.mcmeta");
  assert.deepEqual(mNew.pack.min_format, [69, 0]);
  assert.deepEqual(mNew.pack.max_format, [120, 0]);
  assert.ok(Array.isArray(mNew.overlays?.entries), "v1_21_9_plus must declare overlays.entries");
  const v26Overlay = mNew.overlays.entries.find((e) => e.directory === "v26_1_plus");
  assert.ok(v26Overlay, "v1_21_9_plus must declare v26_1_plus overlay");
  assert.deepEqual(v26Overlay.min_format, [84, 0]);
  assert.deepEqual(v26Overlay.max_format, [120, 0]);

  const mMid = getZip("v1_21_4_to_8").readJson("pack.mcmeta");
  assert.equal(mMid.pack.pack_format, 64);
  assert.deepEqual(mMid.pack.supported_formats, [46, 64]);

  const mOld = getZip("Legacy").readJson("pack.mcmeta");
  assert.equal(mOld.pack.pack_format, 34);
  assert.deepEqual(mOld.pack.supported_formats, [34, 42]);

  for (const [variant, meta] of [
    ["v1_21_9_plus", mNew],
    ["v1_21_4_to_8", mMid],
    ["Legacy", mOld]
  ]) {
    const desc = String(meta.pack.description ?? "");
    assert.ok(desc.includes("GPL-3.0"), `${variant} missing GPL-3.0 attribution`);
    assert.ok(/SpacePotato(ee)?/.test(desc), `${variant} missing SpacePotato attribution`);
    assert.ok(desc.includes("Herr Chaos"), `${variant} missing Herr Chaos attribution`);
    assert.ok(desc.includes("MetaOne"), `${variant} missing MetaOne attribution`);
  }
});

test("3. sounds.json events, light_blink dedup, exact wood/copper mute set, and Ogg inventory", () => {
  const upstreamKeys = Object.keys(upstreamSounds);
  assert.equal(upstreamKeys.length, 65);

  const referencedOggs = new Set();
  for (const v of Object.values(upstreamSounds)) {
    for (const s of v.sounds) {
      referencedOggs.add((typeof s === "string" ? s : s.name).replace(/^spb-revamped:/, ""));
    }
  }
  assert.equal(referencedOggs.size, 139);

  // Verify step-sound-mute-map invariants: 1,166 blocks, 109 block.*.step events, 25 non-muted wood/copper-family events
  const muteEntries = Object.entries(stepMuteMap);
  assert.equal(muteEntries.length, 1166);
  const distinctEvents = new Set(muteEntries.map(([, v]) => v));
  assert.equal(distinctEvents.size, 110);
  const stepEvents = [...distinctEvents].filter((v) => v.startsWith("minecraft:block.") && v.endsWith(".step"));
  assert.equal(stepEvents.length, 109);
  assert.equal(NON_MUTED_WOOD_COPPER_EVENTS.length, 25);

  const mutedSet = new Set(["minecraft:block.wood.step", "minecraft:block.copper.step"]);
  for (const ev of NON_MUTED_WOOD_COPPER_EVENTS) {
    assert.ok(distinctEvents.has(ev), `Expected ${ev} in docs/step-sound-mute-map.json`);
    assert.ok(!mutedSet.has(ev), `Non-muted event ${ev} must NOT enter muted/replay set`);
  }
  const replayMaterials = muteEntries.filter(([, v]) => mutedSet.has(v));
  assert.equal(replayMaterials.length, 290, "Expected 210 wood + 80 copper blocks in replay set");
  for (const [mat, ev] of muteEntries) {
    assert.equal(
      mutedSet.has(ev),
      ev === "minecraft:block.wood.step" || ev === "minecraft:block.copper.step",
      `Mismatch for ${mat} -> ${ev}`
    );
  }

  for (const variant of Object.keys(ZIP_VARIANTS)) {
    const zip = getZip(variant);
    const thebackSounds = zip.readJson("assets/theback/sounds.json");
    for (const k of upstreamKeys) {
      assert.ok(k in thebackSounds, `${variant}: missing upstream sound key '${k}'`);
    }
    assert.deepEqual(thebackSounds.vanilla_wood_step.sounds, [
      "minecraft:step/wood1",
      "minecraft:step/wood2",
      "minecraft:step/wood3",
      "minecraft:step/wood4",
      "minecraft:step/wood5",
      "minecraft:step/wood6"
    ]);
    assert.deepEqual(thebackSounds.vanilla_copper_step.sounds, [
      "minecraft:block/copper/step1",
      "minecraft:block/copper/step2",
      "minecraft:block/copper/step3",
      "minecraft:block/copper/step4",
      "minecraft:block/copper/step5",
      "minecraft:block/copper/step6"
    ]);
    assert.deepEqual(thebackSounds.vanilla_stone_step.sounds, [
      "minecraft:step/stone1",
      "minecraft:step/stone2",
      "minecraft:step/stone3",
      "minecraft:step/stone4",
      "minecraft:step/stone5",
      "minecraft:step/stone6"
    ]);
    assert.equal(Object.keys(thebackSounds).length, 68);

    // Deduplicated light_blink: 8 unique entries, light_blink8 has weight: 3
    const blink = thebackSounds.light_blink.sounds;
    assert.equal(blink.length, 8, `${variant}: light_blink must have 8 unique entries`);
    const blinkNames = blink.map((s) => (typeof s === "string" ? s : s.name));
    assert.equal(new Set(blinkNames).size, 8, `${variant}: light_blink contains duplicate sound names`);
    const lb8 = blink.find((s) => typeof s === "object" && s.name === "theback:light_blink/light_blink8");
    assert.deepEqual(lb8, { name: "theback:light_blink/light_blink8", weight: 3 });

    // assets/minecraft/sounds.json silences EXACTLY AND ONLY block.wood.step and block.copper.step
    const mcSounds = zip.readJson("assets/minecraft/sounds.json");
    assert.deepEqual(Object.keys(mcSounds).sort(), ["block.copper.step", "block.wood.step"]);
    for (const key of ["block.wood.step", "block.copper.step"]) {
      assert.deepEqual(mcSounds[key], {
        replace: true,
        sounds: [{ name: "theback:silence", volume: 0.0 }]
      });
    }

    // All 139 referenced .ogg files present, zero of the 4 unreferenced .ogg files present
    for (const rel of referencedOggs) {
      assert.ok(zip.has(`assets/theback/sounds/${rel}.ogg`), `${variant}: missing ogg ${rel}.ogg`);
    }
    for (const rel of UNREFERENCED_OGG) {
      assert.ok(!zip.has(`assets/theback/sounds/${rel}.ogg`), `${variant}: unexpected unreferenced ogg ${rel}.ogg`);
    }
  }
});

test("4. resourcepack/sound-durations.json covers all 65 keys, 139 referenced Oggs, and 15 looping tracks", () => {
  const durationsPath = path.join(RP_DIR, "sound-durations.json");
  assert.ok(fs.existsSync(durationsPath), "Missing resourcepack/sound-durations.json");
  const sd = JSON.parse(fs.readFileSync(durationsPath, "utf8"));

  assert.deepEqual([...sd.unreferencedFiles].sort(), [...UNREFERENCED_OGG].sort());
  assert.equal(Object.keys(sd.sounds).length, 139);
  assert.equal(Object.keys(sd.events).length, 65);

  for (const [ogg, info] of Object.entries(sd.sounds)) {
    assert.ok(
      Number.isFinite(info.durationMs) && info.durationMs > 0,
      `sound '${ogg}' has invalid durationMs=${info.durationMs}`
    );
  }
  for (const track of LOOPING_TRACKS) {
    const ev = sd.events[track];
    assert.ok(ev, `Missing looping track '${track}' in sound-durations.json`);
    assert.ok(ev.durationMs > 0, `Looping track '${track}' durationMs must be > 0`);
  }
});

test("5. Modern zips have standalone assets/theback/items/*.json, PBR-rewritten models, power_pole, and 30 smilers", () => {
  const itemIds = Object.keys(manifest.items);
  assert.equal(itemIds.length, 101);

  for (const variant of ["v1_21_9_plus", "v1_21_4_to_8"]) {
    const zip = getZip(variant);
    // ZERO collision with assets/minecraft/items/*
    const mcItemEntries = [...zip.entries.keys()].filter((k) => k.startsWith("assets/minecraft/items/"));
    assert.equal(mcItemEntries.length, 0, `${variant}: must not emit assets/minecraft/items/*`);

    for (const id of itemIds) {
      const shortName = id.replace(/^theback:/, "");
      const itemPath = `assets/theback/items/${shortName}.json`;
      assert.ok(zip.has(itemPath), `${variant}: missing ${itemPath}`);
      const itemDef = zip.readJson(itemPath);
      assert.equal(itemDef.model?.type, "minecraft:model");
      assert.equal(itemDef.model?.model, manifest.items[id].model);
    }
  }

  for (const variant of Object.keys(ZIP_VARIANTS)) {
    const zip = getZip(variant);
    // Orphan pallet.json excluded
    assert.ok(!zip.has("assets/theback/models/block/pallet.json"), `${variant}: pallet.json must be excluded`);

    // Required generated / rewritten models
    assert.ok(zip.has("assets/theback/models/block/pool_sky.json"));
    assert.ok(zip.has("assets/theback/models/block/fluorescent_light_on.json"));
    assert.ok(zip.has("assets/theback/models/block/thin_fluorescent_light_on.json"));
    assert.ok(zip.has("assets/theback/models/block/tiny_fluorescent_light_on.json"));

    const pillar = zip.readJson("assets/theback/models/block/pillar.json");
    for (const v of Object.values(pillar.textures)) {
      assert.equal(v, "theback:block/pillar");
    }
    const emLight = zip.readJson("assets/theback/models/block/emergency_light.json");
    for (const v of Object.values(emLight.textures)) {
      assert.equal(v, "theback:block/emergency_light_red");
    }

    // power_pole cylinder with only Legacy-safe rotation angles
    const pole = zip.readJson("assets/theback/models/block/power_pole.json");
    assert.ok(Array.isArray(pole.elements) && pole.elements.length >= 8, "power_pole must be smooth multi-element cylinder");
    for (const el of pole.elements) {
      if (el.rotation) {
        assert.ok(
          LEGACY_ALLOWED_ANGLES.has(el.rotation.angle),
          `power_pole rotation angle ${el.rotation.angle} is not Legacy-safe`
        );
      }
    }

    // All 30 Smiler alpha-prebaked billboard models + textures + _s.png emissive maps
    for (const v of [1, 2, 3]) {
      for (let f = 1; f <= 10; f++) {
        const ff = String(f).padStart(2, "0");
        const model = zip.readJson(`assets/theback/models/item/smiler_${v}_a${ff}.json`);
        assert.equal(model.parent, "minecraft:item/generated");
        assert.equal(model.textures.layer0, `theback:item/smiler_${v}_a${ff}`);
        assert.ok(zip.has(`assets/theback/textures/item/smiler_${v}_a${ff}.png`));
        assert.ok(zip.has(`assets/theback/textures/item/smiler_${v}_a${ff}_s.png`));
      }
    }

    // No model JSON in any zip may contain block/pbr/ or _color in textures values, and no spb-revamped: leftovers
    for (const name of zip.entries.keys()) {
      if (!name.startsWith("assets/theback/models/") || !name.endsWith(".json")) continue;
      const obj = zip.readJson(name);
      if (typeof obj.parent === "string") {
        assert.ok(!obj.parent.includes("spb-revamped:"), `${variant} ${name}: unrewritten parent ${obj.parent}`);
      }
      for (const [tk, tv] of Object.entries(obj.textures || {})) {
        if (typeof tv !== "string") continue;
        assert.ok(!tv.includes("block/pbr/"), `${variant} ${name}: textures.${tk} still references block/pbr/ (${tv})`);
        assert.ok(!tv.includes("_color"), `${variant} ${name}: textures.${tk} still references _color (${tv})`);
        assert.ok(!tv.includes("spb-revamped:"), `${variant} ${name}: textures.${tk} still references spb-revamped: (${tv})`);
      }
    }
  }
});

test("6. Legacy zip maps custom_model_data overrides ascending and strictly < 50000", () => {
  const zip = getZip("Legacy");
  const expectedByMat = {
    CARROT_ON_A_STICK: "carrot_on_a_stick",
    WARPED_FUNGUS_ON_A_STICK: "warped_fungus_on_a_stick",
    PAPER: "paper",
    MUSHROOM_STEW: "mushroom_stew",
    COOKED_BEEF: "cooked_beef"
  };

  for (const [mat, fileBase] of Object.entries(expectedByMat)) {
    const modelPath = `assets/minecraft/models/item/${fileBase}.json`;
    assert.ok(zip.has(modelPath), `Legacy missing ${modelPath}`);
    const obj = zip.readJson(modelPath);
    const expected = Object.values(manifest.items)
      .filter((it) => it.baseMaterial === mat)
      .sort((a, b) => a.legacyCmd - b.legacyCmd);
    assert.equal(obj.overrides.length, expected.length, `${fileBase} override count mismatch`);

    let prev = -1;
    for (let i = 0; i < expected.length; i++) {
      const ov = obj.overrides[i];
      const cmd = ov.predicate.custom_model_data;
      assert.ok(cmd > prev, `${fileBase} overrides not strictly ascending at index ${i}`);
      assert.ok(cmd < 50000, `${fileBase} cmd ${cmd} must be < 50000`);
      assert.equal(cmd, expected[i].legacyCmd);
      assert.equal(ov.model, expected[i].model);
      prev = cmd;
    }
  }
});

test("7. Font overlays define private-use glyphs \\uE000..\\uE003 and 17 stamina frames \\uE010..\\uE020", () => {
  for (const variant of Object.keys(ZIP_VARIANTS)) {
    const zip = getZip(variant);
    const font = zip.readJson("assets/theback/font/overlays.json");
    assert.ok(Array.isArray(font.providers) && font.providers.length > 0);
    const glyphToFile = new Map();
    for (const p of font.providers) {
      assert.equal(p.type, "bitmap");
      assert.ok(Array.isArray(p.chars) && p.chars.length === 1 && p.chars[0].length === 1);
      glyphToFile.set(p.chars[0].codePointAt(0), p.file);
      const texPath = `assets/theback/textures/${p.file.replace(/^theback:/, "")}`;
      assert.ok(zip.has(texPath), `${variant}: missing font texture ${texPath}`);
    }

    assert.equal(glyphToFile.get(0xe000), "theback:font/black_screen.png");
    assert.equal(glyphToFile.get(0xe001), "theback:font/you_cant_escape.png");
    assert.equal(glyphToFile.get(0xe002), "theback:font/creepy_face1.png");
    assert.equal(glyphToFile.get(0xe003), "theback:font/creepy_face2.png");
    for (let f = 0; f <= 16; f++) {
      const ff = String(f).padStart(2, "0");
      assert.equal(glyphToFile.get(0xe010 + f), `theback:font/stamina_${ff}.png`);
    }
  }
});

test("8. Blockstates map exactly 28 allocated note_block states, keep rest vanilla, and swap stair facing", () => {
  const allocated = new Map();
  for (const block of Object.values(manifest.blocks)) {
    for (const st of block.states) {
      if (st.carrierBlock === "minecraft:note_block") {
        const key = `instrument=${st.carrierProps.instrument},note=${st.carrierProps.note},powered=${st.carrierProps.powered}`;
        allocated.set(key, st.model);
      }
    }
  }
  assert.equal(allocated.size, 28);

  const checkNoteBlock = (nb, instruments, label) => {
    const expectedCount = instruments.length * 25 * 2;
    assert.equal(Object.keys(nb.variants).length, expectedCount, `${label} note_block variant count`);
    let customCount = 0;
    for (const inst of instruments) {
      for (let note = 0; note <= 24; note++) {
        for (const powered of ["false", "true"]) {
          const key = `instrument=${inst},note=${note},powered=${powered}`;
          const v = nb.variants[key];
          assert.ok(v, `${label}: missing note_block variant ${key}`);
          if (allocated.has(key)) {
            assert.equal(v.model, allocated.get(key), `${label}: wrong model for ${key}`);
            customCount++;
          } else {
            assert.equal(v.model, "minecraft:block/note_block", `${label}: ${key} must remain vanilla`);
          }
        }
      }
    }
    assert.equal(customCount, 28, `${label}: must map exactly 28 custom note_block states`);
  };

  for (const variant of Object.keys(ZIP_VARIANTS)) {
    const zip = getZip(variant);
    checkNoteBlock(zip.readJson("assets/minecraft/blockstates/note_block.json"), STANDARD_INSTRUMENTS_1_21, variant);

    assert.equal(
      zip.readJson("assets/minecraft/blockstates/tinted_glass.json").variants[""].model,
      "theback:block/pool_sky"
    );

    const slab = zip.readJson("assets/minecraft/blockstates/waxed_oxidized_cut_copper_slab.json").variants;
    assert.equal(slab["type=bottom"].model, "theback:block/concrete9slab");
    assert.equal(slab["type=top"].model, "theback:block/concrete9slab_top");
    assert.equal(slab["type=double"].model, "theback:block/concrete9");

    const slopeBs = zip.readJson("assets/minecraft/blockstates/waxed_weathered_cut_copper_stairs.json").variants;
    const stairsBs = zip.readJson("assets/minecraft/blockstates/waxed_exposed_cut_copper_stairs.json").variants;
    const shapes = ["straight", "inner_left", "inner_right", "outer_left", "outer_right"];
    const opposite = { north: "south", south: "north", east: "west", west: "east" };

    for (const st of manifest.blocks["spb-revamped:slope"].states) {
      assert.equal(st.carrierProps.facing, opposite[st.when.facing]);
      for (const shape of shapes) {
        const key = `facing=${st.carrierProps.facing},half=${st.carrierProps.half},shape=${shape}`;
        assert.equal(slopeBs[key].model, "theback:block/slope");
        assert.equal(slopeBs[key].y || 0, st.yRot || 0);
        assert.equal(slopeBs[key].x || 0, st.xRot || 0);
      }
    }
    for (const st of manifest.blocks["spb-revamped:new_stairs"].states) {
      assert.equal(st.carrierProps.facing, opposite[st.when.facing]);
      for (const half of ["bottom", "top"]) {
        for (const shape of shapes) {
          const key = `facing=${st.carrierProps.facing},half=${half},shape=${shape}`;
          assert.equal(stairsBs[key].model, "theback:block/new_stairs");
          assert.equal(stairsBs[key].y || 0, st.yRot || 0);
          assert.equal(stairsBs[key].x || 0, st.xRot || 0);
        }
      }
    }
  }

  // v26_1_plus overlay includes trumpet* instruments safely mapped to vanilla note_block
  checkNoteBlock(
    getZip("v1_21_9_plus").readJson("v26_1_plus/assets/minecraft/blockstates/note_block.json"),
    [...STANDARD_INSTRUMENTS_1_21, ...TRUMPET_INSTRUMENTS_26_1],
    "v26_1_plus"
  );
});

test("9. LabPBR 1.3 texture.properties and remapped en_us.json exist in ALL 3 zips", () => {
  for (const variant of Object.keys(ZIP_VARIANTS)) {
    const zip = getZip(variant);
    const texProps = zip.readText("assets/minecraft/optifine/texture.properties");
    assert.equal(texProps.trim(), "format=lab-pbr/1.3", `${variant}: invalid texture.properties`);

    const lang = zip.readJson("assets/theback/lang/en_us.json");
    for (const k of Object.keys(lang)) {
      assert.ok(!k.includes("spb-revamped"), `${variant}: lang key still contains spb-revamped: ${k}`);
      assert.ok(!k.includes("spbrevamped"), `${variant}: lang key still contains spbrevamped: ${k}`);
    }
    assert.equal(lang["death.attack.acid"], "%1$s burned in Acid!");
    assert.equal(lang["death.attack.smiler"], "%1$s was killed by a Smiler!");
    assert.equal(lang["death.attack.skin_walker"], "%1$s was killed by a Skin Walker!");
    assert.ok("skinwalker.flavor-text.leave" in lang);
  }
});

test("10. power_pole.json end caps cover the full cross-section at y=0 and y=16", () => {
  const pole = getZip("Legacy").readJson("assets/theback/models/block/power_pole.json");
  const isPointInRotatedElement = (el, [px, py, pz]) => {
    let lx = px;
    let ly = py;
    let lz = pz;
    if (el.rotation && el.rotation.axis === "y") {
      const [ox, , oz] = el.rotation.origin;
      const rad = (el.rotation.angle * Math.PI) / 180;
      const wx = px - ox;
      const wz = pz - oz;
      // Inverse of Minecraft Y-axis rotation: x' = dx*cos + dz*sin, z' = -dx*sin + dz*cos
      lx = ox + wx * Math.cos(rad) - wz * Math.sin(rad);
      lz = oz + wx * Math.sin(rad) + wz * Math.cos(rad);
    }
    const eps = 1e-4;
    return (
      lx >= el.from[0] - eps &&
      lx <= el.to[0] + eps &&
      ly >= el.from[1] - eps &&
      ly <= el.to[1] + eps &&
      lz >= el.from[2] - eps &&
      lz <= el.to[2] + eps
    );
  };

  const testPointsTop = [
    [8, 16, 8],
    [9, 16, 8],
    [8, 16, 10],
    [10.5, 16, 8]
  ];
  const testPointsBottom = testPointsTop.map(([x, , z]) => [x, 0, z]);

  for (const pt of testPointsTop) {
    assert.ok(
      pole.elements.some((el) => el.faces?.up && isPointInRotatedElement(el, pt)),
      `Top point ${JSON.stringify(pt)} must be covered by an up-capped power_pole element`
    );
  }
  for (const pt of testPointsBottom) {
    assert.ok(
      pole.elements.some((el) => el.faces?.down && isPointInRotatedElement(el, pt)),
      `Bottom point ${JSON.stringify(pt)} must be covered by a down-capped power_pole element`
    );
  }
});

test("11. writeZip fails closed on missing source file (archiver warning)", async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "theback-zip-warn-"));
  try {
    const outZip = path.join(tmpDir, "bad.zip");
    const missingFile = path.join(tmpDir, "does-not-exist.png");
    await assert.rejects(
      () =>
        writeZip(
          outZip,
          new Map([["pack.mcmeta", Buffer.from("{}")]]),
          new Map([["assets/theback/textures/missing.png", missingFile]])
        ),
      (err) => err && (err.code === "ENOENT" || /ENOENT|no such file/i.test(String(err.message)))
    );
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("12. RP model integrity: ceiling tiny_fluorescent_light, UVs in [0,16], zero broken refs, pruned item models, 64x16 black_screen", async () => {
  const { decodePng } = await import("../pack-pbr.mjs");
  const expectedItemModels = new Set(
    Object.values(manifest.items)
      .map((it) => it.model)
      .filter((m) => typeof m === "string" && m.startsWith("theback:item/"))
      .map((m) => `assets/theback/models/${m.slice("theback:".length)}.json`)
  );
  assert.equal(expectedItemModels.size, 34);

  for (const variant of Object.keys(ZIP_VARIANTS)) {
    const zip = getZip(variant);

    // M-2: tiny_fluorescent_light must mount flush to ceiling (y=14..16), not floor (y=0..2)
    for (const modelKey of [
      "assets/theback/models/block/tiny_fluorescent_light.json",
      "assets/theback/models/block/tiny_fluorescent_light_on.json"
    ]) {
      const m = zip.readJson(modelKey);
      assert.deepEqual(m.elements[0].from, [6, 14, 6], `${variant} ${modelKey} must start at y=14`);
      assert.deepEqual(m.elements[0].to, [10, 16, 10], `${variant} ${modelKey} must end at y=16`);
    }

    // m-1 & m-6: broken/orphan/unreferenced item models and unused flashlight_wand.png excluded
    assert.ok(!zip.has("assets/theback/models/item/staircase.json"), `${variant}: broken item/staircase.json must be excluded`);
    assert.ok(!zip.has("assets/theback/models/item/poolrooms_window.json"), `${variant}: orphan item/poolrooms_window.json must be excluded`);
    assert.ok(!zip.has("assets/theback/textures/item/flashlight_wand.png"), `${variant}: unused flashlight_wand.png must be excluded`);

    const shippedItemModels = [...zip.entries.keys()].filter(
      (k) => k.startsWith("assets/theback/models/item/") && k.endsWith(".json")
    );
    assert.deepEqual(
      shippedItemModels.sort(),
      [...expectedItemModels].sort(),
      `${variant}: models/item/ must contain exactly the 34 manifest-referenced item models`
    );

    // M-4 & m-1: every model UV coordinate strictly in [0, 16], zero broken parents, zero missing theback: textures
    for (const name of zip.entries.keys()) {
      if (!name.startsWith("assets/theback/models/") || !name.endsWith(".json")) continue;
      const obj = zip.readJson(name);

      if (typeof obj.parent === "string" && obj.parent.startsWith("theback:")) {
        const parentPath = `assets/theback/models/${obj.parent.slice("theback:".length)}.json`;
        assert.ok(zip.has(parentPath), `${variant} ${name}: broken parent ${obj.parent}`);
      }
      for (const [tk, tv] of Object.entries(obj.textures || {})) {
        if (typeof tv === "string" && tv.startsWith("theback:")) {
          const texPath = `assets/theback/textures/${tv.slice("theback:".length)}.png`;
          assert.ok(zip.has(texPath), `${variant} ${name}: missing texture ${tk} -> ${tv}`);
        }
      }
      for (const [ei, el] of (obj.elements || []).entries()) {
        for (const [fn, face] of Object.entries(el.faces || {})) {
          if (!Array.isArray(face.uv)) continue;
          for (const coord of face.uv) {
            assert.ok(
              Number.isFinite(coord) && coord >= 0 && coord <= 16,
              `${variant} ${name}[${ei}].${fn} UV out of [0,16]: ${JSON.stringify(face.uv)}`
            );
          }
        }
      }
    }

    // M-4 regression: preserve exact texel spans on uniform metal3 pipes, wrap whole-tile slope overflow,
    // and clamp boundary-straddling stuff1 sprite atlas UVs without shifting onto darker adjacent sprites
    for (const [modelKey, checks] of [
      [
        "assets/theback/models/block/big_pipe.json",
        [
          [0, "north", 6, 6],
          [12, "up", 6, 16],
          [14, "down", 6, 16]
        ]
      ],
      [
        "assets/theback/models/block/big_pipe_middle.json",
        [
          [0, "north", 6, 6],
          [2, "up", 6, 16],
          [4, "down", 6, 16]
        ]
      ]
    ]) {
      const m = zip.readJson(modelKey);
      for (const [elIdx, faceName, expDu, expDv] of checks) {
        const uv = m.elements[elIdx].faces[faceName].uv;
        assert.equal(Math.abs(uv[2] - uv[0]), expDu, `${variant} ${modelKey}[${elIdx}].${faceName} dU mismatch: ${JSON.stringify(uv)}`);
        assert.equal(Math.abs(uv[3] - uv[1]), expDv, `${variant} ${modelKey}[${elIdx}].${faceName} dV mismatch: ${JSON.stringify(uv)}`);
      }
    }

    const stuff1Model = zip.readJson("assets/theback/models/block/double_sided_shelf_stuff1.json");
    assert.deepEqual(
      stuff1Model.elements[6].faces.south.uv,
      [14.5, 12, 16, 13],
      `${variant}: stuff1 boundary-straddling UV must clamp without shifting onto maroon pixels`
    );
    const slopeModel = zip.readJson("assets/theback/models/block/slope.json");
    assert.deepEqual(
      slopeModel.elements[1].faces.east.uv,
      [8, 3.5, 8.04688, 14.79688],
      `${variant}: slope whole-tile overflow UV must wrap mod 16 to avoid transparent edge pixels`
    );

    // m-4: black_screen.png is widescreen 64x16 (4:1)
    const bsPng = decodePng(zip.readBuffer("assets/theback/textures/font/black_screen.png"), "black_screen.png");
    assert.equal(bsPng.width, 64, `${variant}: black_screen.png width must be 64`);
    assert.equal(bsPng.height, 16, `${variant}: black_screen.png height must be 16`);
  }
});

test("13. buildBetterModelLegacy skips player_limb/cape.json with per-pixel custom_model_data tints", async () => {
  const { buildBetterModelLegacy, readZipEntries } = await import("../build-bettermodel-legacy.mjs");
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "theback-bm-cape-"));
  try {
    const inputZip = path.join(tmpDir, "input.zip");
    const outputZip = path.join(tmpDir, "BetterModel-Legacy.zip");
    await new Promise((resolve, reject) => {
      const out = fs.createWriteStream(inputZip);
      const zip = archiver("zip", { zlib: { level: 6 } });
      out.on("close", resolve);
      out.on("error", reject);
      zip.on("error", reject);
      zip.pipe(out);
      zip.append(
        JSON.stringify({
          model: {
            type: "model",
            model: "theback_models:item/player_limb/player/cape_hash",
            tints: [{ type: "custom_model_data", index: 0, default: 16777215 }]
          }
        }),
        { name: "assets/theback_models/items/player_limb/player/skin/cape.json" }
      );
      zip.append(
        JSON.stringify({
          model: {
            type: "model",
            model: "theback_models:model/walker_body_1",
            tints: [{ type: "custom_model_data", default: 16777215 }]
          }
        }),
        { name: "assets/theback_models/items/model/walker_body.json" }
      );
      zip.append(JSON.stringify({ elements: [] }), { name: "assets/theback_models/models/model/walker_body_1.json" });
      zip.finalize();
    });

    const result = await buildBetterModelLegacy({ inputZip, outputZip });
    assert.equal(result.overrideCount, 1, "must keep model/walker_body and skip player_limb/cape");
    assert.equal(result.skippedPlayerLimbCount, 1, "must count cape.json as skipped player_limb");
    const cmdMap = JSON.parse(readZipEntries(outputZip).get("models-cmd-map.json").toString("utf8"));
    assert.equal(cmdMap.entries["player_limb/player/skin/cape"], undefined);
    assert.equal(cmdMap.entries["model/walker_body"].custom_model_data, 50000);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }

  // Also verify the real BetterModel-Legacy.zip artifact when present
  const realLegacyZip = path.join(BUILD_DIR, "BetterModel-Legacy.zip");
  if (fs.existsSync(realLegacyZip)) {
    const cmdMap = JSON.parse(readZipEntries(realLegacyZip).get("models-cmd-map.json").toString("utf8"));
    assert.equal(
      cmdMap.entries["player_limb/player/skin/cape"],
      undefined,
      "Real BetterModel-Legacy.zip must not ship player_limb/player/skin/cape"
    );
    assert.equal(
      cmdMap.override_count,
      80,
      "Real BetterModel-Legacy.zip must contain only the 80 model/ overrides (CMD 50000..50079)"
    );
  }
});
