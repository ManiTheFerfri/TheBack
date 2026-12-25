#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(CDPATH='' cd -- "$SCRIPT_DIR/.." && pwd)"
DEPS_PATH="$SCRIPT_DIR/exporter-deps.json"
DECISIONS_PATH="$REPO_ROOT/docs/phase-0-decisions.json"
SERVER_DIR="$REPO_ROOT/.tools/server"
PLUGINS_DIR="$SERVER_DIR/plugins"
LIBRARIES_DIR="$SERVER_DIR/libraries"
FALLBACK_PROXY="http://127.0.0.1:10808"

if [[ ! -f "$DEPS_PATH" ]]; then
  echo "Missing exporter dependency manifest: $DEPS_PATH" >&2
  exit 1
fi

mkdir -p "$SERVER_DIR" "$PLUGINS_DIR" "$LIBRARIES_DIR"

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

  if [[ -f "$dest" ]]; then
    if [[ -n "$expected_sha256" ]]; then
      local actual
      actual="$(sha256_file "$dest")"
      if [[ "$actual" == "$expected_sha256" ]]; then
        echo "OK (cached): $label ($actual)"
        return 0
      fi
      echo "Cached $label SHA-256 mismatch (got $actual, expected $expected_sha256); re-downloading..."
      rm -f "$dest"
    elif check_zip_magic "$dest"; then
      echo "OK (cached): $label"
      return 0
    else
      rm -f "$dest"
    fi
  fi

  download_with_fallback "$url" "$dest" "$label"

  if [[ -n "$expected_sha256" ]]; then
    local actual
    actual="$(sha256_file "$dest")"
    if [[ "$actual" != "$expected_sha256" ]]; then
      rm -f "$dest"
      echo "SHA-256 verification failed for $label! Expected $expected_sha256, got $actual" >&2
      return 1
    fi
    echo "OK (verified): $label ($actual)"
  else
    if ! check_zip_magic "$dest"; then
      rm -f "$dest"
      echo "Downloaded file is not a valid JAR/ZIP archive: $label ($dest)" >&2
      return 1
    fi
    echo "OK (downloaded): $label"
  fi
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
const mirror = deps.betterModelPaperLibraries.mavenCentralMirror.replace(/\/+$/, "");
for (const entry of deps.betterModelPaperLibraries.artifacts) {
  const coords = typeof entry === "string" ? entry : entry.coords;
  const sha = typeof entry === "string" ? "" : (entry.sha256 || "");
  const [g, a, v] = coords.split(":");
  if (!g || !a || !v) throw new Error(`Invalid Maven coords: ${coords}`);
  const rel = `${g.replaceAll(".", "/")}/${a}/${v}/${a}-${v}.jar`;
  console.log(["LIB", `${mirror}/${rel}`, sha, `${coords}|${rel}`].join("|"));
}
' "$DEPS_PATH" "$DECISIONS_PATH")"

paper_label=""
bm_label=""
lib_count=0

while IFS='|' read -r kind url sha rest rel_path; do
  case "$kind" in
    PAPER)
      paper_label="$rest"
      ensure_verified_file "$url" "$SERVER_DIR/paper.jar" "$sha" "paper-${rest}.jar"
      ;;
    BM)
      bm_label="$rest"
      ensure_verified_file "$url" "$PLUGINS_DIR/BetterModel.jar" "$sha" "BetterModel-${rest}.jar"
      ;;
    LIB)
      lib_count=$((lib_count + 1))
      ;;
  esac
done <<< "$parsed_lines"

# 3. Pre-seed BetterModel paper-libraries (JARs + POMs + transitive compile/runtime deps + parent POMs)
#    from Maven Central because BetterModelLoader's Google Maven mirror returns 403 and Aether requires .pom files.
node - "$DEPS_PATH" "$LIBRARIES_DIR" "$FALLBACK_PROXY" <<'NODE_EOF'
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { spawnSync } = require("node:child_process");

const [depsPath, libDir, fallbackProxy] = process.argv.slice(1);
const deps = JSON.parse(fs.readFileSync(depsPath, "utf8"));
const mirror = deps.betterModelPaperLibraries.mavenCentralMirror.replace(/\/+$/, "");

function coordToRel(g, a, v, ext) {
  return `${g.replaceAll(".", "/")}/${a}/${v}/${a}-${v}.${ext}`;
}
function isValidZip(fp) {
  if (!fs.existsSync(fp)) return false;
  if (fs.statSync(fp).size < 22) return false;
  const fd = fs.openSync(fp, "r");
  const buf = Buffer.alloc(2);
  fs.readSync(fd, buf, 0, 2, 0);
  fs.closeSync(fd);
  return buf[0] === 0x50 && buf[1] === 0x4b;
}
function downloadWithFallback(url, dest, { expectZip = false, optional = false } = {}) {
  if (fs.existsSync(dest)) {
    if (!expectZip || isValidZip(dest)) {
      return { ok: true, cached: true };
    }
    fs.rmSync(dest, { force: true });
  }
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  const tmp = `${dest}.download`;
  const runCurl = (extraArgs) =>
    spawnSync("curl", ["--fail", "--location", "--silent", "--show-error", "--connect-timeout", "15", "--max-time", "120", ...extraArgs, "--output", tmp, url], { stdio: "pipe" });

  let res = runCurl([]);
  if (res.status !== 0 || !fs.existsSync(tmp) || fs.statSync(tmp).size === 0) {
    if (fs.existsSync(tmp)) fs.rmSync(tmp, { force: true });
    res = runCurl(["--proxy", fallbackProxy]);
  }
  if (res.status !== 0 || !fs.existsSync(tmp) || fs.statSync(tmp).size === 0) {
    if (fs.existsSync(tmp)) fs.rmSync(tmp, { force: true });
    if (optional) return { ok: false, cached: false };
    throw new Error(`Failed to download ${url} (direct and proxy ${fallbackProxy} failed): ${(res.stderr || "").toString("utf8").trim()}`);
  }
  if (expectZip && !isValidZip(tmp)) {
    fs.rmSync(tmp, { force: true });
    if (optional) return { ok: false, cached: false };
    throw new Error(`Downloaded file is not a valid JAR/ZIP: ${url}`);
  }
  fs.renameSync(tmp, dest);
  return { ok: true, cached: false };
}
function extractTag(xml, tag) {
  const m = xml.match(new RegExp(`<${tag}>([^<]+)</${tag}>`));
  return m ? m[1].trim() : null;
}
function parseParent(pomXml) {
  const m = pomXml.match(/<parent>([\s\S]*?)<\/parent>/);
  if (!m) return null;
  const g = extractTag(m[1], "groupId");
  const a = extractTag(m[1], "artifactId");
  const v = extractTag(m[1], "version");
  return g && a && v ? [g, a, v] : null;
}
function parseRuntimeDeps(pomXml) {
  const clean = pomXml
    .replace(/<!--[\s\S]*?-->/g, "")
    .replace(/<build>[\s\S]*?<\/build>/g, "")
    .replace(/<profiles>[\s\S]*?<\/profiles>/g, "")
    .replace(/<reporting>[\s\S]*?<\/reporting>/g, "")
    .replace(/<dependencyManagement>[\s\S]*?<\/dependencyManagement>/g, "");
  const out = [];
  const re = /<dependency>([\s\S]*?)<\/dependency>/g;
  let m;
  while ((m = re.exec(clean))) {
    const block = m[1];
    const scope = (extractTag(block, "scope") || "compile").toLowerCase();
    const opt = (extractTag(block, "optional") || "false").toLowerCase() === "true";
    if (opt || scope === "test" || scope === "provided" || scope === "system") continue;
    const g = extractTag(block, "groupId");
    const a = extractTag(block, "artifactId");
    const v = extractTag(block, "version");
    if (g && a && v && !v.includes("${")) out.push([g, a, v]);
  }
  return out;
}

const visitedJar = new Set();
const visitedParent = new Set();
const jarQueue = deps.betterModelPaperLibraries.artifacts.map((entry) => {
  const coords = typeof entry === "string" ? entry : entry.coords;
  const parts = coords.split(":");
  if (parts.length !== 3) throw new Error(`Invalid Maven coords: ${coords}`);
  return { coords, parts, sha256: typeof entry === "object" && entry.sha256 ? String(entry.sha256).toLowerCase() : "" };
});
const parentQueue = [];

while (jarQueue.length > 0) {
  const item = jarQueue.shift();
  const [g, a, v] = item.parts;
  const key = `${g}:${a}:${v}`;
  if (visitedJar.has(key)) continue;
  visitedJar.add(key);

  const pomRel = coordToRel(g, a, v, "pom");
  const jarRel = coordToRel(g, a, v, "jar");
  const pomDest = path.join(libDir, pomRel);
  const jarDest = path.join(libDir, jarRel);

  const pomRes = downloadWithFallback(`${mirror}/${pomRel}`, pomDest, { expectZip: false });
  const jarRes = downloadWithFallback(`${mirror}/${jarRel}`, jarDest, { expectZip: true });
  if (item.sha256) {
    const actual = crypto.createHash("sha256").update(fs.readFileSync(jarDest)).digest("hex");
    if (actual !== item.sha256) {
      fs.rmSync(jarDest, { force: true });
      throw new Error(`SHA-256 mismatch for ${key}: expected ${item.sha256}, got ${actual}`);
    }
  }
  console.log(`OK (${jarRes.cached && pomRes.cached ? "cached" : "seeded"}): lib:${key} (jar+pom)`);

  const xml = fs.readFileSync(pomDest, "utf8");
  const p = parseParent(xml);
  if (p) parentQueue.push(p);
  for (const d of parseRuntimeDeps(xml)) {
    jarQueue.push({ coords: d.join(":"), parts: d, sha256: "" });
  }
}

while (parentQueue.length > 0) {
  const [g, a, v] = parentQueue.shift();
  const key = `${g}:${a}:${v}`;
  if (visitedParent.has(key)) continue;
  visitedParent.add(key);
  const pomRel = coordToRel(g, a, v, "pom");
  const pomDest = path.join(libDir, pomRel);
  const pomRes = downloadWithFallback(`${mirror}/${pomRel}`, pomDest, { expectZip: false, optional: true });
  if (pomRes.ok) {
    console.log(`OK (${pomRes.cached ? "cached" : "seeded"}): parent-pom:${key}`);
    const p = parseParent(fs.readFileSync(pomDest, "utf8"));
    if (p) parentQueue.push(p);
  }
}

console.log(`LIBRARIES_SEEDED: ${visitedJar.size} jars, ${visitedParent.size} parent poms`);
NODE_EOF

cat > "$SERVER_DIR/eula.txt" <<'EOF'
eula=true
EOF

cat > "$SERVER_DIR/server.properties" <<'EOF'
online-mode=false
server-port=25598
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

echo "EXPORTER_SERVER_READY: paper=$paper_label, betterModel=$bm_label, libraries=$lib_count -> $SERVER_DIR"
