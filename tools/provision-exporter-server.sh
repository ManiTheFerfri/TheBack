#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(CDPATH='' cd -- "$SCRIPT_DIR/.." && pwd)"
DEPS_PATH="$SCRIPT_DIR/exporter-deps.json"
DECISIONS_PATH="$REPO_ROOT/docs/phase-0-decisions.json"
SERVER_DIR="$REPO_ROOT/.tools/server"
PLUGINS_DIR="$SERVER_DIR/plugins"
LIBRARIES_DIR="$SERVER_DIR/libraries"
BM_LIBS_DIR="$SERVER_DIR/bm-libs"
FALLBACK_PROXY="http://127.0.0.1:10808"

if [[ ! -f "$DEPS_PATH" ]]; then
  echo "Missing exporter dependency manifest: $DEPS_PATH" >&2
  exit 1
fi

mkdir -p "$SERVER_DIR" "$PLUGINS_DIR" "$LIBRARIES_DIR" "$BM_LIBS_DIR"

sha256_file() {
  local file="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$file" | awk '{print tolower($1)}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$file" | awk '{print tolower($1)}'
  else
    node -e 'const fs=require("node:fs"),c=require("node:crypto");console.log(c.createHash("sha256").update(fs.readFileSync(process.argv[1])).digest("hex"))' "$file"
  fi
}

check_zip_magic() {
  local file="$1"
  node -e 'const fs=require("node:fs");const p=process.argv[1];if(!fs.existsSync(p))process.exit(1);const st=fs.statSync(p);if(st.size<22)process.exit(1);const fd=fs.openSync(p,"r");const b=Buffer.alloc(2);fs.readSync(fd,b,0,2,0);fs.closeSync(fd);process.exit(b[0]===0x50&&b[1]===0x4b?0:1);' "$file"
}

download_with_fallback() {
  local url="$1"
  local dest="$2"
  local label="$3"
  local tmp="${dest}.download"
  rm -f "$tmp"

  echo "Downloading $label (direct): $url"
  if curl --fail --location --silent --show-error --connect-timeout 15 --max-time 180 --output "$tmp" "$url" && [[ -s "$tmp" ]]; then
    mv -f "$tmp" "$dest"
    return 0
  fi
  rm -f "$tmp"
  echo "Direct download failed for $label; retrying via proxy $FALLBACK_PROXY ..."
  if curl --fail --location --silent --show-error --connect-timeout 15 --max-time 240 --proxy "$FALLBACK_PROXY" --output "$tmp" "$url" && [[ -s "$tmp" ]]; then
    mv -f "$tmp" "$dest"
    return 0
  fi
  rm -f "$tmp"
  echo "Failed to download $label from $url (direct and proxy $FALLBACK_PROXY both failed)" >&2
  return 1
}

ensure_verified_file() {
  local url="$1"
  local dest="$2"
  local expected_sha256
  expected_sha256="$(printf '%s' "$3" | tr '[:upper:]' '[:lower:]')"
  local label="$4"

  if [[ ! "$expected_sha256" =~ ^[0-9a-f]{64}$ ]]; then
    echo "Invalid or missing SHA-256 digest for $label in exporter-deps.json (must be 64-char lowercase hex)" >&2
    return 1
  fi

  if [[ -f "$dest" ]]; then
    local actual
    actual="$(sha256_file "$dest")"
    if [[ "$actual" == "$expected_sha256" ]]; then
      echo "OK (cached): $label ($actual)"
      return 0
    fi
    echo "Cached $label SHA-256 mismatch (got $actual, expected $expected_sha256); re-downloading..."
    rm -f "$dest"
  fi

  download_with_fallback "$url" "$dest" "$label"

  if ! check_zip_magic "$dest"; then
    rm -f "$dest"
    echo "Downloaded file is not a valid JAR/ZIP archive: $label ($dest)" >&2
    return 1
  fi
  local actual
  actual="$(sha256_file "$dest")"
  if [[ "$actual" != "$expected_sha256" ]]; then
    rm -f "$dest"
    echo "SHA-256 verification failed for $label! Expected $expected_sha256, got $actual" >&2
    return 1
  fi
  echo "OK (verified): $label ($actual)"
}

# Parse exporter-deps.json via node (zero jq dependency)
parsed_lines="$(node -e '
const fs = require("node:fs");
const deps = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
if (fs.existsSync(process.argv[2])) {
  const dec = JSON.parse(fs.readFileSync(process.argv[2], "utf8"));
  if (dec.paperTarget && deps.paper.version !== dec.paperTarget) {
    throw new Error(`paper.version (${deps.paper.version}) != paperTarget (${dec.paperTarget})`);
  }
}
console.log(["PAPER", deps.paper.url, deps.paper.sha256, `${deps.paper.version}-${deps.paper.build}`].join("|"));
console.log(["BM", deps.betterModel.url, deps.betterModel.sha256, deps.betterModel.version].join("|"));
const locked = deps?.betterModelPaperLibraries?.lockedFiles;
if (!locked || typeof locked !== "object" || Array.isArray(locked) || Object.keys(locked).length === 0) {
  throw new Error("betterModelPaperLibraries.lockedFiles must be a non-empty plain object");
}
console.log(["LIBCOUNT", String(Object.keys(locked).length)].join("|"));
const bmLocked = deps?.betterModelLibbyLibraries?.lockedFiles;
if (!bmLocked || typeof bmLocked !== "object" || Array.isArray(bmLocked) || Object.keys(bmLocked).length === 0) {
  throw new Error("betterModelLibbyLibraries.lockedFiles must be a non-empty plain object");
}
console.log(["BMLIBCOUNT", String(Object.keys(bmLocked).length)].join("|"));
' "$DEPS_PATH" "$DECISIONS_PATH")"

paper_label=""
bm_label=""
lib_count=0
bm_lib_count=0

while IFS='|' read -r kind url sha rest; do
  case "$kind" in
    PAPER)
      paper_label="$rest"
      ensure_verified_file "$url" "$SERVER_DIR/paper.jar" "$sha" "paper-${rest}.jar"
      ;;
    BM)
      bm_label="$rest"
      ensure_verified_file "$url" "$PLUGINS_DIR/BetterModel.jar" "$sha" "BetterModel-${rest}.jar"
      ;;
    LIBCOUNT)
      lib_count="$url"
      ;;
    BMLIBCOUNT)
      bm_lib_count="$url"
      ;;
  esac
done <<< "$parsed_lines"

# 3. Pre-seed BetterModel paper-libraries strictly from lockedFiles in exporter-deps.json (SHA-256 verified)
#    from Maven Central because BetterModelLoader's Google Maven mirror returns 403 and Aether requires .pom files.
node - "$DEPS_PATH" "$LIBRARIES_DIR" "$BM_LIBS_DIR" "$FALLBACK_PROXY" <<'NODE_EOF'
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { spawnSync } = require("node:child_process");

const [depsPath, libDir, bmLibDir, fallbackProxy] = process.argv.slice(2);
const deps = JSON.parse(fs.readFileSync(depsPath, "utf8"));
const rawMirror = deps?.betterModelPaperLibraries?.mavenCentralMirror;
if (typeof rawMirror !== "string" || !/^https:\/\//i.test(rawMirror.trim())) {
  throw new Error("betterModelPaperLibraries.mavenCentralMirror must be an https:// URL");
}
const mirror = rawMirror.trim().replace(/\/+$/, "");
const lockedFiles = deps?.betterModelPaperLibraries?.lockedFiles;
if (!lockedFiles || typeof lockedFiles !== "object" || Array.isArray(lockedFiles)) {
  throw new Error("betterModelPaperLibraries.lockedFiles must be a non-empty plain object");
}
const entries = Object.entries(lockedFiles).sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
if (entries.length === 0) {
  throw new Error("betterModelPaperLibraries.lockedFiles must not be empty");
}

const libRoot = path.resolve(libDir);
assertNotSymlinkDir(libRoot, "libraries");
fs.mkdirSync(libRoot, { recursive: true });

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
    throw new Error(`Path escapes libraries directory: ${label}`);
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
    throw new Error(`Path escapes libraries directory: ${targetPath}`);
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

function sha256File(fp) {
  return crypto.createHash("sha256").update(fs.readFileSync(fp)).digest("hex");
}

function isValidZip(fp) {
  if (!fs.existsSync(fp)) return false;
  if (fs.statSync(fp).size < 22) return false;
  const fd = fs.openSync(fp, "r");
  const buf = Buffer.alloc(2);
  try {
    fs.readSync(fd, buf, 0, 2, 0);
  } finally {
    fs.closeSync(fd);
  }
  return buf[0] === 0x50 && buf[1] === 0x4b;
}

function downloadLockedFile(url, dest, expectedSha256, relPath, expectZip) {
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  const tmp = `${dest}.download`;
  fs.rmSync(tmp, { force: true });
  const runCurl = (extraArgs) =>
    spawnSync("curl", ["--fail", "--location", "--silent", "--show-error", "--connect-timeout", "15", "--max-time", "120", ...extraArgs, "--output", tmp, url], { stdio: "pipe" });

  let res = runCurl([]);
  if (res.error || res.status !== 0 || !fs.existsSync(tmp) || fs.statSync(tmp).size === 0) {
    fs.rmSync(tmp, { force: true });
    res = runCurl(["--proxy", fallbackProxy]);
  }
  if (res.error || res.status !== 0 || !fs.existsSync(tmp) || fs.statSync(tmp).size === 0) {
    fs.rmSync(tmp, { force: true });
    const detail = res.error ? res.error.message : (res.stderr || "").toString("utf8").trim();
    throw new Error(`Failed to download ${url} (direct and proxy ${fallbackProxy} failed): ${detail}`);
  }
  if (expectZip && !isValidZip(tmp)) {
    fs.rmSync(tmp, { force: true });
    fs.rmSync(dest, { force: true });
    throw new Error(`Downloaded file is not a valid JAR/ZIP: ${relPath}`);
  }
  const actual = sha256File(tmp);
  if (actual !== expectedSha256) {
    fs.rmSync(tmp, { force: true });
    fs.rmSync(dest, { force: true });
    throw new Error(`SHA-256 verification failed for ${relPath}: expected ${expectedSha256}, got ${actual}`);
  }
  fs.renameSync(tmp, dest);
  return actual;
}

const expectedSet = new Set();
const expectedLowerSet = new Set();
let cachedCount = 0;
let downloadedCount = 0;

for (const [relPath, expectedSha256] of entries) {
  const segs = validateLockedRelPath(relPath);
  if (typeof expectedSha256 !== "string" || !/^[0-9a-f]{64}$/.test(expectedSha256)) {
    throw new Error(`Invalid SHA-256 digest for ${relPath}: must be 64-char lowercase hex`);
  }
  const dest = resolveContained(libRoot, segs, relPath);
  assertNoSymlinkAncestors(libRoot, dest);
  const expectZip = relPath.toLowerCase().endsWith(".jar");
  expectedSet.add(relPath);
  expectedLowerSet.add(relPath.toLowerCase());

  if (fs.existsSync(dest)) {
    const lst = fs.lstatSync(dest);
    if (!lst.isFile() || lst.isSymbolicLink()) {
      fs.rmSync(dest, { recursive: true, force: true });
    } else {
      const actual = sha256File(dest);
      if (actual === expectedSha256 && (!expectZip || isValidZip(dest))) {
        console.log(`OK (cached): ${relPath} (${actual})`);
        cachedCount++;
        continue;
      }
      console.log(`Cached ${relPath} failed verification (sha256=${actual}, expected=${expectedSha256}); re-downloading...`);
      fs.rmSync(dest, { force: true });
    }
  }

  const actual = downloadLockedFile(`${mirror}/${relPath}`, dest, expectedSha256, relPath, expectZip);
  console.log(`OK (verified): ${relPath} (${actual})`);
  downloadedCount++;
}

function isExpectedRel(rel) {
  return process.platform === "win32" ? expectedLowerSet.has(rel.toLowerCase()) : expectedSet.has(rel);
}

let prunedCount = 0;
function pruneUntracked(dir) {
  for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, ent.name);
    const rel = path.relative(libRoot, full).split(path.sep).join("/");
    if (ent.isSymbolicLink()) {
      fs.rmSync(full, { recursive: true, force: true });
      console.log(`PRUNED (symlink): ${rel}`);
      prunedCount++;
    } else if (ent.isDirectory()) {
      pruneUntracked(full);
      if (fs.readdirSync(full).length === 0) {
        fs.rmdirSync(full);
      }
    } else if (!isExpectedRel(rel)) {
      fs.rmSync(full, { force: true });
      console.log(`PRUNED (untracked): ${rel}`);
      prunedCount++;
    }
  }
}
pruneUntracked(libRoot);

console.log(`LIBRARIES_VERIFIED: ${entries.length} locked files (${cachedCount} cached, ${downloadedCount} downloaded, ${prunedCount} pruned)`);

// Also pre-seed BetterModel Libby runtime JARs (11 IS_PAPER libs + 3 RelocationHelper JARs) into bm-libs/.
const bmLibby = deps?.betterModelLibbyLibraries;
const bmRepos = bmLibby?.repositories;
const bmLocked = bmLibby?.lockedFiles;
if (!bmRepos || typeof bmRepos !== "object" || Array.isArray(bmRepos)) {
  throw new Error("betterModelLibbyLibraries.repositories must be a plain object");
}
const repoUrls = new Map();
for (const [repoKey, repoUrl] of Object.entries(bmRepos)) {
  if (typeof repoUrl !== "string" || !/^https:\/\//i.test(repoUrl.trim())) {
    throw new Error(`betterModelLibbyLibraries.repositories.${repoKey} must be an https:// URL`);
  }
  repoUrls.set(repoKey, repoUrl.trim().replace(/\/+$/, ""));
}
if (!bmLocked || typeof bmLocked !== "object" || Array.isArray(bmLocked)) {
  throw new Error("betterModelLibbyLibraries.lockedFiles must be a non-empty plain object");
}
const bmEntries = Object.entries(bmLocked).sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
if (bmEntries.length === 0) {
  throw new Error("betterModelLibbyLibraries.lockedFiles must not be empty");
}
const bmRoot = path.resolve(bmLibDir);
assertNotSymlinkDir(bmRoot, "bm-libs");
fs.mkdirSync(bmRoot, { recursive: true });
const bmExpectedSet = new Set();
const bmExpectedLowerSet = new Set();
let bmCachedCount = 0;
let bmDownloadedCount = 0;

for (const [relPath, spec] of bmEntries) {
  const segs = validateLockedRelPath(relPath);
  const repoKey = spec?.repo;
  const expectedSha256 = spec?.sha256;
  const baseUrl = repoUrls.get(repoKey);
  if (!baseUrl) {
    throw new Error(`Unknown repository "${String(repoKey)}" for betterModelLibbyLibraries/${relPath}`);
  }
  if (typeof expectedSha256 !== "string" || !/^[0-9a-f]{64}$/.test(expectedSha256)) {
    throw new Error(`Invalid SHA-256 digest for bm-libs/${relPath}: must be 64-char lowercase hex`);
  }
  const dest = resolveContained(bmRoot, segs, relPath);
  assertNoSymlinkAncestors(bmRoot, dest);
  bmExpectedSet.add(relPath);
  bmExpectedLowerSet.add(relPath.toLowerCase());

  if (fs.existsSync(dest)) {
    const lst = fs.lstatSync(dest);
    if (!lst.isFile() || lst.isSymbolicLink()) {
      fs.rmSync(dest, { recursive: true, force: true });
    } else {
      const actual = sha256File(dest);
      if (actual === expectedSha256 && isValidZip(dest)) {
        console.log(`OK (cached): bm-libs/${relPath} (${actual})`);
        bmCachedCount++;
        continue;
      }
      console.log(`Cached bm-libs/${relPath} failed verification (sha256=${actual}, expected=${expectedSha256}); re-downloading...`);
      fs.rmSync(dest, { force: true });
    }
  }

  const actual = downloadLockedFile(`${baseUrl}/${relPath}`, dest, expectedSha256, `bm-libs/${relPath}`, true);
  console.log(`OK (verified): bm-libs/${relPath} (${actual})`);
  bmDownloadedCount++;
}

let bmPrunedCount = 0;
function pruneUntrackedBm(dir) {
  for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, ent.name);
    const rel = path.relative(bmRoot, full).split(path.sep).join("/");
    if (ent.isSymbolicLink()) {
      fs.rmSync(full, { recursive: true, force: true });
      console.log(`PRUNED (symlink): bm-libs/${rel}`);
      bmPrunedCount++;
    } else if (ent.isDirectory()) {
      pruneUntrackedBm(full);
      if (fs.readdirSync(full).length === 0) {
        fs.rmdirSync(full);
      }
    } else {
      const keep = process.platform === "win32" ? bmExpectedLowerSet.has(rel.toLowerCase()) : bmExpectedSet.has(rel);
      if (!keep) {
        fs.rmSync(full, { force: true });
        console.log(`PRUNED (untracked): bm-libs/${rel}`);
        bmPrunedCount++;
      }
    }
  }
}
pruneUntrackedBm(bmRoot);

console.log(`BM_LIBBY_VERIFIED: ${bmEntries.length} locked JARs (${bmCachedCount} cached, ${bmDownloadedCount} downloaded, ${bmPrunedCount} pruned)`);
NODE_EOF

cat > "$SERVER_DIR/eula.txt" <<'EOF'
eula=true
EOF

cat > "$SERVER_DIR/server.properties" <<'EOF'
online-mode=false
server-ip=127.0.0.1
server-port=25598
enable-query=false
enable-rcon=false
spawn-protection=0
enable-command-block=false
generate-structures=false
level-type=minecraft:flat
generator-settings={"layers":[{"block":"minecraft:air","height":1}],"biome":"minecraft:the_void"}
max-players=1
view-distance=2
simulation-distance=2
accepts-transfers=false
enforce-secure-profile=false
EOF

echo "EXPORTER_SERVER_READY: paper=$paper_label, betterModel=$bm_label, libraries=$lib_count, bmLibs=$bm_lib_count -> $SERVER_DIR"
