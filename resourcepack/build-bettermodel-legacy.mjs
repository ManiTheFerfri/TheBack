import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";
import { createRequire } from "node:module";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..");
const require = createRequire(import.meta.url);
const archiver = require(path.join(__dirname, "node_modules", "archiver"));

export const DEFAULT_INPUT_ZIP = path.join(REPO_ROOT, "models", "build", "TheBack-BetterModel-Pack.zip");
export const DEFAULT_OUTPUT_ZIP = path.join(__dirname, "build", "BetterModel-Legacy.zip");
export const BASE_CMD = 50000;

/**
 * Pure-Node ZIP reader supporting stored (method 0) and deflated (method 8) entries.
 * Returns Map<string, Buffer> keyed by normalized POSIX entry path.
 */
export function readZipEntries(zipPath) {
  const buf = fs.readFileSync(zipPath);
  // Locate End of Central Directory record (signature 0x06054b50)
  const minOffset = Math.max(0, buf.length - 65557);
  let eocdOffset = -1;
  for (let i = buf.length - 22; i >= minOffset; i--) {
    if (
      buf.readUInt32LE(i) === 0x06054b50 &&
      i + 22 + buf.readUInt16LE(i + 20) === buf.length
    ) {
      eocdOffset = i;
      break;
    }
  }
  if (eocdOffset === -1) {
    throw new Error(`Invalid ZIP (missing EOCD signature): ${zipPath}`);
  }

  const totalEntries = buf.readUInt16LE(eocdOffset + 10);
  const centralDirOffset = buf.readUInt32LE(eocdOffset + 16);
  if (totalEntries === 0xffff || centralDirOffset === 0xffffffff) {
    throw new Error(`ZIP64 archives are not supported: ${zipPath}`);
  }

  const entries = new Map();
  let ptr = centralDirOffset;
  for (let i = 0; i < totalEntries; i++) {
    if (ptr + 46 > buf.length) {
      throw new Error(`Truncated ZIP central directory entry at offset ${ptr} in ${zipPath}`);
    }
    if (buf.readUInt32LE(ptr) !== 0x02014b50) {
      throw new Error(`Invalid ZIP central directory header at offset ${ptr} in ${zipPath}`);
    }
    const method = buf.readUInt16LE(ptr + 10);
    const compSize = buf.readUInt32LE(ptr + 20);
    const uncompSize = buf.readUInt32LE(ptr + 24);
    const nameLen = buf.readUInt16LE(ptr + 28);
    const extraLen = buf.readUInt16LE(ptr + 30);
    const commentLen = buf.readUInt16LE(ptr + 32);
    const localHeaderOffset = buf.readUInt32LE(ptr + 42);
    if (ptr + 46 + nameLen + extraLen + commentLen > buf.length) {
      throw new Error(`Truncated ZIP central directory metadata at offset ${ptr} in ${zipPath}`);
    }

    const name = buf.toString("utf8", ptr + 46, ptr + 46 + nameLen).replace(/\\/g, "/");
    ptr += 46 + nameLen + extraLen + commentLen;

    // Skip directory entries
    if (name.endsWith("/")) continue;

    if (localHeaderOffset + 30 > buf.length) {
      throw new Error(`Truncated ZIP local header at offset ${localHeaderOffset} for ${name}`);
    }
    if (buf.readUInt32LE(localHeaderOffset) !== 0x04034b50) {
      throw new Error(`Invalid ZIP local header at offset ${localHeaderOffset} for ${name}`);
    }
    const localNameLen = buf.readUInt16LE(localHeaderOffset + 26);
    const localExtraLen = buf.readUInt16LE(localHeaderOffset + 28);
    const dataStart = localHeaderOffset + 30 + localNameLen + localExtraLen;
    if (dataStart + compSize > buf.length) {
      throw new Error(`Truncated ZIP entry payload for ${name} (offset=${dataStart}, size=${compSize})`);
    }
    const compData = buf.subarray(dataStart, dataStart + compSize);

    let rawData;
    if (method === 0) {
      rawData = Buffer.from(compData);
    } else if (method === 8) {
      rawData = zlib.inflateRawSync(compData);
    } else {
      throw new Error(`Unsupported ZIP compression method ${method} for entry ${name}`);
    }
    if (rawData.length !== uncompSize) {
      throw new Error(`ZIP entry size mismatch for ${name}: got ${rawData.length}, expected ${uncompSize}`);
    }
    entries.set(name, rawData);
  }

  return entries;
}

function collectModelStrings(node, out = new Set()) {
  if (!node || typeof node !== "object") return out;
  if (Array.isArray(node)) {
    for (const item of node) collectModelStrings(item, out);
    return out;
  }
  if (typeof node.model === "string") {
    out.add(node.model);
  }
  for (const val of Object.values(node)) {
    if (val && typeof val === "object") {
      collectModelStrings(val, out);
    }
  }
  return out;
}

function stripLightEmission(buf) {
  const parsed = JSON.parse(buf.toString("utf8"));
  let changed = false;
  if (Array.isArray(parsed.elements)) {
    for (const el of parsed.elements) {
      if (el && Object.prototype.hasOwnProperty.call(el, "light_emission")) {
        delete el.light_emission;
        changed = true;
      }
    }
  }
  return changed ? Buffer.from(JSON.stringify(parsed), "utf8") : buf;
}

// BetterModel rotation-mode: LEGACY splits bones whose cubes have distinct display.fixed.rotation
// angles into composite item definitions. Allowlist only known upstream flat-leaf composites so
// every sub-model (including walker_head's ±12.5° mandibles) keeps an exact legacy CMD entry while
// unexpected composites still fail closed.
const LEGACY_SPLIT_COMPOSITES = new Set([
  "assets/theback_models/items/model/walker_head.json"
]);

function hasCustomModelDataTint(node) {
  if (!node || typeof node !== "object") return false;
  if (Array.isArray(node)) return node.some(hasCustomModelDataTint);
  if (
    Array.isArray(node.tints) &&
    node.tints.some(
      (t) => t?.type === "custom_model_data" || t?.type === "minecraft:custom_model_data"
    )
  ) {
    return true;
  }
  return Object.values(node).some((val) => val && typeof val === "object" && hasCustomModelDataTint(val));
}

function extractLegacyModelRefs(itemJson, entryPath) {
  // BetterModel 3.9.0 player_limb definitions are multi-hundred-model composite/condition trees
  // or per-pixel custom_model_data tint models (e.g. cape.json) that 1.21.0-1.21.3
  // leather_horse_armor cannot represent faithfully as a single legacy override.
  if (/^assets\/[^/]+\/items\/player_limb\//.test(entryPath)) {
    if (hasCustomModelDataTint(itemJson?.model)) {
      return [];
    }
    const refs = collectModelStrings(itemJson?.model);
    if (refs.size === 1) {
      return [{ key: null, model: [...refs][0], compositeParent: null }];
    }
    return [];
  }
  if (typeof itemJson?.model?.model === "string") {
    return [{ key: null, model: itemJson.model.model, compositeParent: null }];
  }
  if (Array.isArray(itemJson?.model?.models)) {
    if (itemJson.model.models.length > 1) {
      if (LEGACY_SPLIT_COMPOSITES.has(entryPath)) {
        const parentKey = entryPath
          .replace(/^assets\/theback_models\/items\//, "")
          .replace(/\.json$/, "");
        return itemJson.model.models.map((child, idx) => {
          if (typeof child?.model !== "string") {
            throw new Error(
              `Expected flat model leaf at index ${idx} in allowlisted composite ${entryPath}`
            );
          }
          const subKey = child.model.replace(/^theback_models:/, "");
          return { key: subKey, model: child.model, compositeParent: parentKey };
        });
      }
      throw new Error(
        `Unsupported composite BetterModel item definition with multiple models: ${entryPath}`
      );
    }
    if (itemJson.model.models.length === 1) {
      const only = itemJson.model.models[0];
      if (typeof only?.model === "string") {
        return [{ key: null, model: only.model, compositeParent: null }];
      }
    }
  }
  // Fallback: assets/<ns>/items/<subpath>.json -> <ns>:<subpath>
  const match = entryPath.match(/^assets\/([^/]+)\/items\/(.+)\.json$/);
  if (match) {
    return [{ key: null, model: `${match[1]}:${match[2]}`, compositeParent: null }];
  }
  throw new Error(`Cannot determine model reference from item definition: ${entryPath}`);
}

export async function buildBetterModelLegacy({
  inputZip = DEFAULT_INPUT_ZIP,
  outputZip = DEFAULT_OUTPUT_ZIP,
  cmdMapPath = null
} = {}) {
  const entries = readZipEntries(inputZip);

  // Collect BetterModel 1.21.4+ item definitions under model/ and player_limb/
  const itemPaths = [...entries.keys()]
    .filter((name) =>
      /^assets\/theback_models\/items\/(model|player_limb)\/.+\.json$/.test(name)
    )
    .sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));

  const overrides = [];
  const cmdMap = {};
  let skippedPlayerLimbCount = 0;
  let splitCompositeCount = 0;
  for (const entryPath of itemPaths) {
    const itemDef = JSON.parse(entries.get(entryPath).toString("utf8"));
    const refs = extractLegacyModelRefs(itemDef, entryPath);
    if (refs.length === 0) {
      if (/^assets\/[^/]+\/items\/player_limb\//.test(entryPath)) {
        skippedPlayerLimbCount++;
      }
      continue;
    }
    if (refs.length > 1) {
      splitCompositeCount++;
    }
    const defaultRelKey = entryPath
      .replace(/^assets\/theback_models\/items\//, "")
      .replace(/\.json$/, "");
    for (const ref of refs) {
      const cmd = BASE_CMD + overrides.length;
      overrides.push({
        predicate: { custom_model_data: cmd },
        model: ref.model
      });
      const relKey = ref.key ?? defaultRelKey;
      if (Object.prototype.hasOwnProperty.call(cmdMap, relKey)) {
        throw new Error(`Duplicate legacy CMD map key '${relKey}' from ${entryPath}`);
      }
      const mapEntry = {
        custom_model_data: cmd,
        model: ref.model,
        source: entryPath
      };
      if (ref.compositeParent) {
        mapEntry.compositeParent = ref.compositeParent;
      }
      cmdMap[relKey] = mapEntry;
    }
  }

  // Sort overrides strictly ascending by custom_model_data
  overrides.sort((a, b) => a.predicate.custom_model_data - b.predicate.custom_model_data);

  const mcmeta = {
    pack: {
      pack_format: 34,
      supported_formats: [34, 42],
      description:
        "TheBack BetterModel Legacy Overlay (1.21.0-1.21.3) | GPL-3.0 | Credits: SpacePotato (SpacePotatoee), Herr Chaos, MetaOne"
    }
  };

  const leatherHorseArmor = {
    parent: "minecraft:item/generated",
    textures: {
      layer0: "minecraft:item/leather_horse_armor"
    },
    overrides
  };

  const cmdMapJson = JSON.stringify(
    {
      base_custom_model_data: BASE_CMD,
      override_count: overrides.length,
      entries: cmdMap
    },
    null,
    2
  );

  // Copy all assets/theback_models/models/**, assets/theback_models/textures/**, and LabPBR texture.properties if present
  const copiedPaths = [...entries.keys()]
    .filter(
      (name) =>
        /^assets\/theback_models\/(models|textures)\/.+/.test(name) ||
        name === "assets/minecraft/optifine/texture.properties"
    )
    .sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));

  fs.mkdirSync(path.dirname(outputZip), { recursive: true });
  await new Promise((resolve, reject) => {
    const outStream = fs.createWriteStream(outputZip);
    const zip = archiver("zip", { zlib: { level: 6 } });
    outStream.on("close", resolve);
    outStream.on("error", reject);
    zip.on("error", reject);
    zip.pipe(outStream);

    zip.append(JSON.stringify(mcmeta, null, 2), { name: "pack.mcmeta" });
    zip.append(JSON.stringify(leatherHorseArmor, null, 2), {
      name: "assets/minecraft/models/item/leather_horse_armor.json"
    });
    zip.append(cmdMapJson, { name: "models-cmd-map.json" });

    for (const entryPath of copiedPaths) {
      let data = entries.get(entryPath);
      // MC 1.21.0-1.21.1 (pack_format 34) does not support element.light_emission (added in 1.21.2 / format 42)
      if (/^assets\/theback_models\/models\/.+\.json$/.test(entryPath)) {
        data = stripLightEmission(data);
      }
      zip.append(data, { name: entryPath });
    }
    zip.finalize();
  });

  if (cmdMapPath) {
    fs.mkdirSync(path.dirname(cmdMapPath), { recursive: true });
    fs.writeFileSync(cmdMapPath, cmdMapJson, "utf8");
  }

  return {
    inputZip,
    outputZip,
    overrideCount: overrides.length,
    skippedPlayerLimbCount,
    splitCompositeCount,
    copiedAssetCount: copiedPaths.length,
    cmdMap
  };
}

function parseCliArgs(argv) {
  const opts = {
    inputZip: DEFAULT_INPUT_ZIP,
    outputZip: DEFAULT_OUTPUT_ZIP,
    cmdMapPath: null
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--input" && argv[i + 1]) {
      opts.inputZip = path.resolve(argv[++i]);
    } else if (arg === "--output" && argv[i + 1]) {
      opts.outputZip = path.resolve(argv[++i]);
    } else if (arg === "--cmd-map" && argv[i + 1]) {
      opts.cmdMapPath = path.resolve(argv[++i]);
    }
  }
  return opts;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const opts = parseCliArgs(process.argv.slice(2));
  const result = await buildBetterModelLegacy(opts);
  console.log(
    `Built legacy overlay ${result.outputZip}: ${result.overrideCount} overrides (CMD ${BASE_CMD}..${BASE_CMD + Math.max(0, result.overrideCount - 1)}), ` +
      `${result.splitCompositeCount} allowlisted composite(s) split, ` +
      `${result.skippedPlayerLimbCount} unrepresentable player_limb composites skipped, ` +
      `${result.copiedAssetCount} copied model/texture assets.`
  );
}
