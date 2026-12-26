Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$ServerDir = Join-Path $RepoRoot ".tools\server"
$PaperJar = Join-Path $ServerDir "paper.jar"
$BmJar = Join-Path $ServerDir "plugins\BetterModel.jar"
$LibrariesDir = Join-Path $ServerDir "libraries"
$BmLibsDir = Join-Path $ServerDir "bm-libs"
$ExportRunDir = Join-Path $ServerDir "export-run"
$DepsPath = Join-Path $RepoRoot "tools\exporter-deps.json"
$DecisionsPath = Join-Path $RepoRoot "docs\phase-0-decisions.json"
$SpecPngPath = Join-Path $RepoRoot "resourcepack\build\textures\theback\entity\skinwalker\final_form_head_texture_s.png"
$ModelsBuildDir = Join-Path $RepoRoot "models\build"
$OutZip = Join-Path $ModelsBuildDir "TheBack-BetterModel-Pack.zip"
$OutLegacyZip = Join-Path $ModelsBuildDir "TheBack-BetterModel-Legacy.zip"

$ModelFiles = @(
    "skin_walker_final.bbmodel",
    "skin_walker_disguise.bbmodel",
    "walker.bbmodel"
)

foreach ($req in @($PaperJar, $BmJar, $DepsPath)) {
    if (-not (Test-Path -PathType Leaf $req)) {
        throw "Missing $req. Run tools/provision-exporter-server.ps1 first."
    }
}
if (-not (Test-Path -PathType Container $LibrariesDir)) {
    throw "Missing $LibrariesDir. Run tools/provision-exporter-server.ps1 first."
}
if (-not (Test-Path -PathType Container $BmLibsDir)) {
    throw "Missing $BmLibsDir. Run tools/provision-exporter-server.ps1 first."
}
if (-not (Test-Path -PathType Leaf $SpecPngPath)) {
    throw "Missing SkinWalker specular map $SpecPngPath. Run resourcepack/pack-pbr.mjs first."
}
foreach ($mf in $ModelFiles) {
    $mp = Join-Path $PSScriptRoot $mf
    if (-not (Test-Path -PathType Leaf $mp)) {
        throw "Missing model file $mp"
    }
}

$Decisions = Get-Content -Raw -Path $DecisionsPath | ConvertFrom-Json
$BmLegacyMode = "$($Decisions.betterModelLegacySupport)"

if (Test-Path $ExportRunDir) {
    Remove-Item -Recurse -Force $ExportRunDir
}

$RunPluginsDir = Join-Path $ExportRunDir "plugins"
$RunBmDir = Join-Path $RunPluginsDir "BetterModel"
$RunModelsDir = Join-Path $RunBmDir "models"
$RunLibrariesDir = Join-Path $ExportRunDir "libraries"
New-Item -ItemType Directory -Force -Path $RunPluginsDir, $RunModelsDir, $RunLibrariesDir, $ModelsBuildDir | Out-Null

foreach ($mf in $ModelFiles) {
    Copy-Item -Force -Path (Join-Path $PSScriptRoot $mf) -Destination (Join-Path $RunModelsDir $mf)
}

Set-Content -Path (Join-Path $ExportRunDir "eula.txt") -Value "eula=true`n" -Encoding ascii -NoNewline

$props = @(
    "online-mode=false"
    "server-ip=127.0.0.1"
    "server-port=25598"
    "enable-query=false"
    "enable-rcon=false"
    "spawn-protection=0"
    "enable-command-block=false"
    "generate-structures=false"
    "level-type=minecraft:flat"
    "generator-settings={""layers"":[{""block"":""minecraft:air"",""height"":1}],""biome"":""minecraft:the_void""}"
    "max-players=1"
    "view-distance=2"
    "simulation-distance=2"
    "accepts-transfers=false"
    "enforce-secure-profile=false"
) -join "`n"
Set-Content -Path (Join-Path $ExportRunDir "server.properties") -Value ($props + "`n") -Encoding ascii -NoNewline

$bmConfig = @(
    "config-version: 2"
    "debug:"
    "  hitbox: false"
    "  exception: false"
    "  pack: false"
    "  tracker: false"
    "indicator:"
    "  progress_bar: false"
    "module:"
    "  model: true"
    "  player-animation: true"
    "  player-armor: false"
    "pack:"
    "  use-obfuscation: false"
    "  rotation-mode: LEGACY"
    "  display-context:"
    "    fixed: true"
    "    head: false"
    "    gui: false"
    "    ground: false"
    "    firstperson_lefthand: false"
    "    firstperson_righthand: false"
    "    thirdperson_lefthand: false"
    "    thirdperson_righthand: false"
    "    on_shelf: false"
    "metrics: false"
    "sight-trace: true"
    "merge-with-external-resources: false"
    "item: leather_horse_armor"
    "max-sight: -1"
    "min-sight: 5"
    'namespace: "theback_models"'
    "pack-type: zip"
    "build-folder-location: BetterModel/build"
    "follow-mob-invisibility: true"
    "use-purpur-afk: false"
    "version-check: false"
    "default-mount-controller: walk"
    "lerp-frame-time: 3"
    "cancel-player-model-inventory: false"
    "player-hide-delay: 3"
    "enable-strict-loading: false"
) -join "`n"
Set-Content -Path (Join-Path $RunBmDir "config.yml") -Value ($bmConfig + "`n") -Encoding utf8 -NoNewline

$NodeScript = @'
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const zlib = require("node:zlib");
const { spawn } = require("node:child_process");

const [runDir, specPngPath, outZip, outLegacyZip, bmLegacyMode, depsPath, paperJarSrc, bmJarSrc, librariesSrcDir, bmLibsSrcDir] = process.argv.slice(1);
function validateLockedRelPath(relPath) {
  if (typeof relPath !== "string" || relPath.length === 0) {
    throw new Error(`Invalid lockedFiles path: ${String(relPath)}`);
  }
  if (relPath.includes("\0") || relPath.includes("\\") || relPath.includes(":")) {
    throw new Error(`Unsafe lockedFiles path (forbidden character): ${relPath}`);
  }
  if (relPath.startsWith("/") || relPath.endsWith("/")) {
    throw new Error(`Unsafe lockedFiles path (leading/trailing slash): ${relPath}`);
  }
  const segs = relPath.split("/");
  for (const seg of segs) {
    if (!seg || seg === "." || seg === "..") {
      throw new Error(`Unsafe lockedFiles path (invalid segment): ${relPath}`);
    }
  }
  return segs;
}
function resolveContained(rootDir, segs, label) {
  const dest = path.resolve(rootDir, ...segs);
  const rel = path.relative(rootDir, dest);
  if (!rel || rel === "." || rel === ".." || rel.startsWith(".." + path.sep) || path.isAbsolute(rel)) {
    throw new Error(`Path escapes directory: ${label}`);
  }
  return dest;
}
function assertNotSymlinkDir(dirPath, label = dirPath) {
  let lst;
  try {
    lst = fs.lstatSync(dirPath);
  } catch (err) {
    if (err && err.code === "ENOENT") return;
    throw err;
  }
  if (lst.isSymbolicLink()) {
    throw new Error(`Refusing symlink root directory: ${label} (${dirPath})`);
  }
}
function assertNoSymlinkAncestors(rootDir, targetPath) {
  assertNotSymlinkDir(rootDir, rootDir);
  const rel = path.relative(rootDir, targetPath);
  if (!rel || rel === ".") return;
  if (rel === ".." || rel.startsWith(".." + path.sep) || path.isAbsolute(rel)) {
    throw new Error(`Path escapes directory: ${targetPath}`);
  }
  const segs = rel.split(path.sep);
  let cur = rootDir;
  for (let i = 0; i < segs.length - 1; i++) {
    cur = path.join(cur, segs[i]);
    let lst;
    try {
      lst = fs.lstatSync(cur);
    } catch (err) {
      if (err && err.code === "ENOENT") return;
      throw err;
    }
    if (lst.isSymbolicLink()) {
      throw new Error(`Refusing symlink ancestor directory: ${cur}`);
    }
  }
}
function isZipBuffer(buf) {
  return buf.length >= 22 && buf[0] === 0x50 && buf[1] === 0x4b;
}
function stageVerifiedFile(srcPath, dstPath, expectedSha256, label, expectZip, srcRoot, dstRoot) {
  if (typeof expectedSha256 !== "string" || !/^[0-9a-f]{64}$/.test(expectedSha256)) {
    throw new Error(`Invalid SHA-256 digest for ${label}: must be 64-char lowercase hex`);
  }
  assertNoSymlinkAncestors(srcRoot, path.resolve(srcPath));
  if (!fs.existsSync(srcPath)) {
    throw new Error(`Missing required file: ${label} (${srcPath})`);
  }
  const lst = fs.lstatSync(srcPath);
  if (!lst.isFile() || lst.isSymbolicLink()) {
    throw new Error(`Refusing non-regular file: ${label} (${srcPath})`);
  }
  const buf = fs.readFileSync(srcPath);
  if (expectZip && !isZipBuffer(buf)) {
    throw new Error(`Invalid JAR/ZIP archive: ${label} (${srcPath})`);
  }
  const actual = crypto.createHash("sha256").update(buf).digest("hex");
  if (actual !== expectedSha256) {
    throw new Error(`SHA-256 mismatch for ${label}: expected ${expectedSha256}, got ${actual}`);
  }
  assertNoSymlinkAncestors(dstRoot, path.resolve(dstPath));
  fs.mkdirSync(path.dirname(dstPath), { recursive: true });
  fs.writeFileSync(dstPath, buf);
}
function stageVerifiedRuntime() {
  const deps = JSON.parse(fs.readFileSync(depsPath, "utf8"));
  const runRoot = path.resolve(runDir);
  const paperSrcDir = path.resolve(path.dirname(paperJarSrc));
  const bmSrcDir = path.resolve(path.dirname(bmJarSrc));
  const bmSrcParent = path.resolve(bmSrcDir, "..");
  const srcRoot = path.resolve(librariesSrcDir);
  const dstRoot = path.resolve(runDir, "libraries");
  const bmSrcRoot = path.resolve(bmLibsSrcDir);
  const bmDstRoot = path.resolve(runDir, "plugins", "BetterModel", ".libs");
  assertNotSymlinkDir(paperSrcDir, "paper.jar dir");
  assertNotSymlinkDir(bmSrcDir, "BetterModel.jar dir");
  assertNotSymlinkDir(bmSrcParent, "BetterModel.jar parent dir");
  assertNotSymlinkDir(runRoot, "export-run dir");
  assertNotSymlinkDir(srcRoot, "librariesSrcDir");
  assertNotSymlinkDir(dstRoot, "destination libraries dir");
  assertNotSymlinkDir(bmSrcRoot, "bmLibsSrcDir");
  assertNotSymlinkDir(bmDstRoot, "destination .libs dir");
  stageVerifiedFile(paperJarSrc, path.join(runDir, "paper.jar"), String(deps?.paper?.sha256 || "").toLowerCase(), "paper.jar", true, paperSrcDir, runRoot);
  stageVerifiedFile(bmJarSrc, path.join(runDir, "plugins", "BetterModel.jar"), String(deps?.betterModel?.sha256 || "").toLowerCase(), "BetterModel.jar", true, bmSrcParent, runRoot);
  const lockedFiles = deps?.betterModelPaperLibraries?.lockedFiles;
  if (!lockedFiles || typeof lockedFiles !== "object" || Array.isArray(lockedFiles)) {
    throw new Error("betterModelPaperLibraries.lockedFiles must be a non-empty plain object");
  }
  const entries = Object.entries(lockedFiles).sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
  if (entries.length === 0) {
    throw new Error("betterModelPaperLibraries.lockedFiles must not be empty");
  }
  for (const [relPath, expectedSha256] of entries) {
    const segs = validateLockedRelPath(relPath);
    const src = resolveContained(srcRoot, segs, relPath);
    const dst = resolveContained(dstRoot, segs, relPath);
    stageVerifiedFile(src, dst, expectedSha256, `libraries/${relPath}`, relPath.toLowerCase().endsWith(".jar"), srcRoot, dstRoot);
  }
  const bmLocked = deps?.betterModelLibbyLibraries?.lockedFiles;
  if (!bmLocked || typeof bmLocked !== "object" || Array.isArray(bmLocked)) {
    throw new Error("betterModelLibbyLibraries.lockedFiles must be a non-empty plain object");
  }
  const bmEntries = Object.entries(bmLocked).sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
  if (bmEntries.length === 0) {
    throw new Error("betterModelLibbyLibraries.lockedFiles must not be empty");
  }
  for (const [relPath, spec] of bmEntries) {
    const segs = validateLockedRelPath(relPath);
    const expectedSha256 = String(spec?.sha256 || "").toLowerCase();
    const src = resolveContained(bmSrcRoot, segs, relPath);
    const dst = resolveContained(bmDstRoot, segs, relPath);
    stageVerifiedFile(src, dst, expectedSha256, `bm-libs/${relPath}`, true, bmSrcRoot, bmDstRoot);
  }
  console.log(`STAGING_VERIFIED: paper.jar, BetterModel.jar, ${entries.length} locked Maven files, ${bmEntries.length} locked Libby JARs`);
}
stageVerifiedRuntime();
const ATTRIBUTION = "TheBack BetterModel Pack | GPL-3.0 | Credits: SpacePotato (SpacePotatoee), Herr Chaos, MetaOne";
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
function readZipEntries(zipPath) {
  const buf = fs.readFileSync(zipPath);
  const minOff = Math.max(0, buf.length - 65557);
  let eocd = -1;
  for (let i = buf.length - 22; i >= minOff; i--) {
    if (buf.readUInt32LE(i) === 0x06054b50 && i + 22 + buf.readUInt16LE(i + 20) === buf.length) {
      eocd = i;
      break;
    }
  }
  if (eocd === -1) throw new Error(`Invalid ZIP (missing EOCD): ${zipPath}`);
  const count = buf.readUInt16LE(eocd + 10);
  let ptr = buf.readUInt32LE(eocd + 16);
  const map = new Map();
  for (let i = 0; i < count; i++) {
    const method = buf.readUInt16LE(ptr + 10);
    const compSize = buf.readUInt32LE(ptr + 20);
    const uncompSize = buf.readUInt32LE(ptr + 24);
    const nameLen = buf.readUInt16LE(ptr + 28);
    const extraLen = buf.readUInt16LE(ptr + 30);
    const commentLen = buf.readUInt16LE(ptr + 32);
    const localOff = buf.readUInt32LE(ptr + 42);
    const name = buf.toString("utf8", ptr + 46, ptr + 46 + nameLen).replaceAll("\\", "/");
    ptr += 46 + nameLen + extraLen + commentLen;
    if (name.endsWith("/")) continue;
    const lNameLen = buf.readUInt16LE(localOff + 26);
    const lExtraLen = buf.readUInt16LE(localOff + 28);
    const start = localOff + 30 + lNameLen + lExtraLen;
    const comp = buf.subarray(start, start + compSize);
    const raw = method === 0 ? Buffer.from(comp) : method === 8 ? zlib.inflateRawSync(comp) : (() => { throw new Error(`Unsupported ZIP method ${method}`); })();
    if (raw.length !== uncompSize) throw new Error(`Size mismatch for ${name}`);
    map.set(name, raw);
  }
  return map;
}
function readDirEntries(dir, base = dir, map = new Map()) {
  for (const ent of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    const full = path.join(dir, ent.name);
    if (ent.isDirectory()) readDirEntries(full, base, map);
    else if (ent.isFile()) map.set(path.relative(base, full).replaceAll(path.sep, "/"), fs.readFileSync(full));
  }
  return map;
}
function writeZip(outPath, map) {
  const names = [...map.keys()].sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
  const localParts = [];
  const centralParts = [];
  let offset = 0;
  const dosDate = ((2026 - 1980) << 9) | (1 << 5) | 1;
  for (const name of names) {
    const nameBuf = Buffer.from(name, "utf8");
    const raw = map.get(name);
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
    lh.writeUInt16LE(0, 10);
    lh.writeUInt16LE(dosDate, 12);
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
    ch.writeUInt16LE(0, 12);
    ch.writeUInt16LE(dosDate, 14);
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
function postProcess(srcPath, dstPath, specBuf, isLegacy = false) {
  const entries = fs.statSync(srcPath).isDirectory() ? readDirEntries(srcPath) : readZipEntries(srcPath);
  const keys = [...entries.keys()];
  const hasNs = keys.some((k) => k.startsWith("assets/theback_models/"));
  if (!hasNs) {
    throw new Error(`Exported BetterModel pack missing assets/theback_models/ (entries=${keys.length}, sample=${keys.slice(0, 10).join(", ")})`);
  }

  let mcmeta = { pack: { pack_format: isLegacy ? 34 : 75, description: ATTRIBUTION } };
  if (entries.has("pack.mcmeta")) {
    mcmeta = JSON.parse(entries.get("pack.mcmeta").toString("utf8"));
  }
  if (!mcmeta.pack || typeof mcmeta.pack !== "object") mcmeta.pack = {};
  if (!isLegacy) {
    // Ensure headroom past Minecraft 26.4 / 26.4.1 (pack format 104.0), matching TheBack-RP-v1_21_9_plus.zip ([120, 0]).
    mcmeta.pack.min_format = 46;
    mcmeta.pack.max_format = 120;
    mcmeta.pack.supported_formats = [46, 120];
  }
  const existingDesc = typeof mcmeta.pack.description === "string" ? mcmeta.pack.description.trim() : "";
  mcmeta.pack.description = existingDesc ? `${existingDesc} | ${ATTRIBUTION}` : ATTRIBUTION;
  entries.set("pack.mcmeta", Buffer.from(JSON.stringify(mcmeta, null, 2) + "\n", "utf8"));

  const headCandidates = keys.filter(
    (k) => k.startsWith("assets/") && k.includes("final_form_head") && k.endsWith(".png") && !k.endsWith("_s.png") && !k.endsWith("_n.png")
  );
  if (headCandidates.length === 0) {
    const texSample = keys.filter((k) => k.endsWith(".png")).slice(0, 20).join(", ");
    throw new Error(`Could not locate SkinWalker head diffuse PNG (*final_form_head*.png) in BetterModel pack. PNGs found: ${texSample}`);
  }
  const injected = [];
  for (const diffPath of headCandidates) {
    const specDst = diffPath.replace(/\.png$/, "_s.png");
    entries.set(specDst, specBuf);
    injected.push(specDst);
  }

  const texPropsPath = "assets/minecraft/optifine/texture.properties";
  if (!entries.has(texPropsPath)) {
    entries.set(texPropsPath, Buffer.from("format=lab-pbr/1.3\n", "utf8"));
  }

  writeZip(dstPath, entries);
  const size = fs.statSync(dstPath).size;
  console.log(`PACK_EXPORTED: ${dstPath} (${size} bytes, entries=${entries.size}, injected=${injected.join(", ")})`);
}

function findPackOutput() {
  const candidates = [
    path.join(runDir, "BetterModel", "build.zip"),
    path.join(runDir, "plugins", "BetterModel", "build.zip"),
    path.join(runDir, "BetterModel", "build"),
    path.join(runDir, "plugins", "BetterModel", "build"),
  ];
  for (const c of candidates) {
    if (!fs.existsSync(c)) continue;
    const st = fs.statSync(c);
    if (st.isFile() && st.size > 22) return c;
    if (st.isDirectory()) {
      const files = fs.readdirSync(c);
      if (files.length > 0) return c;
    }
  }
  return null;
}

function findLegacyPackOutput() {
  const candidates = [
    path.join(runDir, "BetterModel", "build-legacy.zip"),
    path.join(runDir, "BetterModel", "legacy.zip"),
    path.join(runDir, "plugins", "BetterModel", "build-legacy.zip"),
    path.join(runDir, "plugins", "BetterModel", "legacy.zip"),
  ];
  for (const c of candidates) {
    if (fs.existsSync(c) && fs.statSync(c).size > 22) return c;
  }
  return null;
}

const logPath = path.join(runDir, "export.log");
const logStream = fs.createWriteStream(logPath, { flags: "a" });
const tailLines = [];
let serverDone = false;
let stopSent = false;
let partialLine = "";

function recordOutput(chunk) {
  const text = chunk.toString("utf8");
  logStream.write(text);
  const combined = partialLine + text;
  const lines = combined.split(/\r?\n/);
  partialLine = lines.pop() ?? "";
  for (const line of lines) {
    if (!line) continue;
    tailLines.push(line);
    if (tailLines.length > 60) tailLines.shift();
    if (/\bDone \(/.test(line) && !serverDone) {
      serverDone = true;
      console.log(`Server ready: ${line.trim()}`);
    }
    if (/BetterModel/i.test(line) && /(pack|build|reload|load|error|warn)/i.test(line)) {
      console.log(`  [BM] ${line.trim()}`);
    }
  }
}

function buildJvmProxyArgs() {
  const args = [];
  const httpsRaw = process.env.HTTPS_PROXY || process.env.https_proxy || "";
  const httpRaw = process.env.HTTP_PROXY || process.env.http_proxy || "";
  let socksConfigured = false;
  const warnedCredentials = new Set();
  const addProxy = (proto, raw) => {
    if (!raw) return;
    const envLabel = `${proto.toUpperCase()}_PROXY`;
    let u;
    try {
      u = new URL(raw.includes("://") ? raw : `http://${raw}`);
    } catch {
      console.warn(`Ignoring invalid ${envLabel} URL`);
      return;
    }
    const scheme = u.protocol.toLowerCase();
    const isSocks = scheme === "socks:" || scheme === "socks4:" || scheme === "socks5:";
    if (!isSocks && scheme !== "http:" && scheme !== "https:") {
      console.warn(`Ignoring unsupported ${envLabel} scheme: ${scheme}`);
      return;
    }
    const host = u.hostname.replace(/^\[|\]$/g, "");
    if (!host) return;
    if ((u.username || u.password) && !warnedCredentials.has(raw)) {
      warnedCredentials.add(raw);
      console.warn(`Warning: ${envLabel} contains user:pass credentials; JVM proxy flags omit credentials.`);
    }
    if (isSocks) {
      if (!socksConfigured) {
        socksConfigured = true;
        args.push(`-DsocksProxyHost=${host}`);
        args.push(`-DsocksProxyPort=${u.port || "1080"}`);
        if (scheme === "socks4:") {
          args.push("-DsocksProxyVersion=4");
        }
      }
      return;
    }
    const defaultPort = scheme === "https:" ? "443" : "80";
    args.push(`-D${proto}.proxyHost=${host}`);
    args.push(`-D${proto}.proxyPort=${u.port || defaultPort}`);
  };
  addProxy("https", httpsRaw || httpRaw);
  addProxy("http", httpRaw || httpsRaw);
  return args;
}

const jvmArgs = ["-Xms512M", "-Xmx2G", ...buildJvmProxyArgs(), "-jar", "paper.jar", "--nogui"];
console.log(`Starting headless Paper + BetterModel exporter in ${runDir} ...`);
const child = spawn("java", jvmArgs, {
  cwd: runDir,
  stdio: ["pipe", "pipe", "pipe"],
});

if (child.stdin) child.stdin.on("error", () => {});
child.stdout.on("data", recordOutput);
child.stderr.on("data", recordOutput);

let packStableTicks = 0;
let lastPackSig = "";
let doneWaitTicks = 0;
const startedAt = Date.now();
const TIMEOUT_MS = 180000;
const STOP_GRACE_MS = 15000;
let timer = null;
let stopGraceTimer = null;
let childKilled = false;
let childExited = false;

function clearTimers() {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
  if (stopGraceTimer) {
    clearTimeout(stopGraceTimer);
    stopGraceTimer = null;
  }
}

function killChild() {
  if (childKilled || childExited) return;
  if (child.exitCode !== null || child.signalCode !== null) {
    childExited = true;
    return;
  }
  childKilled = true;
  try { child.kill("SIGKILL"); } catch {}
}

function sendStop(reason) {
  stopSent = true;
  console.log(reason);
  try { child.stdin.write("stop\n"); child.stdin.end(); } catch {}
  if (!stopGraceTimer) {
    stopGraceTimer = setTimeout(() => {
      stopGraceTimer = null;
      if (!childExited && child.exitCode === null && child.signalCode === null) {
        console.error(`Paper exporter did not exit within ${STOP_GRACE_MS / 1000}s after stop; sending SIGKILL.`);
        killChild();
      }
    }, STOP_GRACE_MS);
  }
}

process.on("SIGINT", () => {
  clearTimers();
  console.error("Received SIGINT; terminating Paper exporter.");
  killChild();
  process.exit(130);
});
process.on("SIGTERM", () => {
  clearTimers();
  console.error("Received SIGTERM; terminating Paper exporter.");
  killChild();
  process.exit(143);
});
process.on("SIGHUP", () => {
  clearTimers();
  console.error("Received SIGHUP; terminating Paper exporter.");
  killChild();
  process.exit(129);
});
process.on("uncaughtException", (err) => {
  clearTimers();
  console.error(`Uncaught exception in exporter runner: ${err && err.stack ? err.stack : err}`);
  killChild();
  process.exit(1);
});
process.on("exit", () => {
  clearTimers();
  killChild();
});

timer = setInterval(() => {
  if (Date.now() - startedAt > TIMEOUT_MS) {
    clearTimers();
    console.error("Timed out waiting for Paper/BetterModel export. Log tail:");
    for (const l of tailLines) console.error("  " + l);
    killChild();
    process.exit(1);
  }
  if (!serverDone || stopSent) return;
  doneWaitTicks++;
  const found = findPackOutput();
  if (found) {
    const st = fs.statSync(found);
    const sig = st.isFile() ? `f:${st.size}` : `d:${fs.readdirSync(found).length}`;
    if (sig === lastPackSig) packStableTicks++;
    else { lastPackSig = sig; packStableTicks = 0; }
    if (packStableTicks >= 3) {
      sendStop(`Detected stable BetterModel output (${found}); sending stop ...`);
    }
  } else if (doneWaitTicks >= 20) {
    // Fallback: give Paper/BetterModel a moment, then trigger stop if still absent
    sendStop("No pack detected after Done; triggering stop ...");
  }
}, 1000);

child.on("error", (err) => {
  childExited = true;
  clearTimers();
  console.error(`Failed to spawn java: ${err.message}`);
  process.exit(1);
});

child.on("close", (code) => {
  childExited = true;
  clearTimers();
  logStream.end();
  if (code !== 0) {
    console.error(`Paper exporter exited with code ${code}. Log tail:`);
    for (const l of tailLines) console.error("  " + l);
    process.exit(code || 1);
  }
  const found = findPackOutput();
  if (!found) {
    console.error("BetterModel did not produce a resource pack! Log tail:");
    for (const l of tailLines) console.error("  " + l);
    process.exit(1);
  }
  const specBuf = fs.readFileSync(specPngPath);
  postProcess(found, outZip, specBuf, false);

  if (bmLegacyMode === "NATIVE_BETTERMODEL") {
    const legacyFound = findLegacyPackOutput();
    if (!legacyFound) {
      throw new Error("betterModelLegacySupport=NATIVE_BETTERMODEL but no native legacy pack found in export-run/");
    }
    postProcess(legacyFound, outLegacyZip, specBuf, true);
  }
});
'@

try {
    & node -e $NodeScript $ExportRunDir $SpecPngPath $OutZip $OutLegacyZip $BmLegacyMode $DepsPath $PaperJar $BmJar $LibrariesDir $BmLibsDir
    if ($LASTEXITCODE -ne 0) {
        throw "BetterModel export failed with exit code $LASTEXITCODE"
    }
} finally {
    if (Test-Path $ExportRunDir) {
        $removed = $false
        $lastErr = $null
        for ($attempt = 1; $attempt -le 5; $attempt++) {
            try {
                Remove-Item -Recurse -Force $ExportRunDir -ErrorAction Stop
                $removed = $true
                break
            } catch {
                $lastErr = $_
                if ($attempt -lt 5) {
                    Start-Sleep -Milliseconds 300
                }
            }
        }
        if (-not $removed -and (Test-Path $ExportRunDir)) {
            Write-Warning "Failed to remove $ExportRunDir after 5 attempts: $($lastErr.Exception.Message)"
        }
    }
}
