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

function findFirstModelString(node) {
  if (!node || typeof node !== "object") return null;
  if (typeof node.model === "string") return node.model;
  if (node.on_true) {
    const found = findFirstModelString(node.on_true);
    if (found) return found;
  }
  if (Array.isArray(node.models)) {
    for (const entry of node.models) {
      const found = findFirstModelString(entry);
      if (found) return found;
    }
  }
  return null;
}

function extractModelRef(itemJson, entryPath) {
  if (typeof itemJson?.model?.model === "string") {
    return itemJson.model.model;
  }
  // BetterModel 3.9.0 player_limb definitions wrap composite models inside condition nodes.
  if (/^assets\/[^/]+\/items\/player_limb\//.test(entryPath)) {
    const found = findFirstModelString(itemJson?.model);
    if (found) return found;
    // Armor-overlay-only composite entry with no direct base model string
    return null;
  }
  if (Array.isArray(itemJson?.model?.models)) {
    if (itemJson.model.models.length > 1) {
      throw new Error(
        `Unsupported composite BetterModel item definition with multiple models: ${entryPath}`
      );
    }
    if (itemJson.model.models.length === 1) {
      const only = itemJson.model.models[0];
      if (typeof only?.model === "string") return only.model;
    }
  }
  // Fallback: assets/<ns>/items/<subpath>.json -> <ns>:<subpath>
  const match = entryPath.match(/^assets\/([^/]+)\/items\/(.+)\.json$/);
  if (match) {
    return `${match[1]}:${match[2]}`;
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
  for (const entryPath of itemPaths) {
    const itemDef = JSON.parse(entries.get(entryPath).toString("utf8"));
    const modelRef = extractModelRef(itemDef, entryPath);
    if (modelRef === null) {
      continue;
    }
    const cmd = BASE_CMD + overrides.length;
    overrides.push({
      predicate: { custom_model_data: cmd },
      model: modelRef
    });
    const relKey = entryPath
      .replace(/^assets\/theback_models\/items\//, "")
      .replace(/\.json$/, "");
    cmdMap[relKey] = {
      custom_model_data: cmd,
      model: modelRef,
      source: entryPath
    };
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

  // Copy all assets/theback_models/models/** and assets/theback_models/textures/** byte-for-byte
  const copiedPaths = [...entries.keys()]
    .filter((name) =>
      /^assets\/theback_models\/(models|textures)\/.+/.test(name)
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
      zip.append(entries.get(entryPath), { name: entryPath });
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
      `${result.copiedAssetCount} copied model/texture assets.`
  );
}
