import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const MODELS_DIR = path.resolve(__dirname, "..", "..");
const REPO_ROOT = path.resolve(MODELS_DIR, "..");

test("buildBetterModelLegacy splits allowlisted walker_head composite into 3 exact CMD entries", async () => {
  const { buildBetterModelLegacy, readZipEntries } = await import(
    pathToFileURL(path.join(REPO_ROOT, "resourcepack", "build-bettermodel-legacy.mjs")).href
  );
  const realPack = path.join(MODELS_DIR, "build", "TheBack-BetterModel-Pack.zip");
  assert.ok(fs.existsSync(realPack), `Re-exported TheBack-BetterModel-Pack.zip must exist at ${realPack}`);

  // Confirm 0 Euler rotations and 0 non-legacy angles in the real re-exported pack
  const validAngles = new Set([-45, -22.5, 0, 22.5, 45]);
  const packEntries = readZipEntries(realPack);
  for (const [name, buf] of packEntries.entries()) {
    if (!name.startsWith("assets/theback_models/models/") || !name.endsWith(".json")) continue;
    const obj = JSON.parse(buf.toString("utf8"));
    for (const el of obj.elements ?? []) {
      if (!el.rotation) continue;
      assert.equal(
        "x" in el.rotation || "y" in el.rotation || "z" in el.rotation,
        false,
        `${name}: unexpected Euler rotation`
      );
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
    assert.equal(result.skippedPlayerLimbCount, 13, "must skip all 13 unrepresentable player_limb entries (incl. cape)");
    assert.equal(result.cmdMap["player_limb/player/skin/cape"], undefined, "cape.json uses 1.21.4+ custom_model_data tint array and must be skipped");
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
