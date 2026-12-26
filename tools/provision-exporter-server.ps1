Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$DepsPath = Join-Path $PSScriptRoot "exporter-deps.json"
$DecisionsPath = Join-Path $RepoRoot "docs\phase-0-decisions.json"
$ServerDir = Join-Path $RepoRoot ".tools\server"
$PluginsDir = Join-Path $ServerDir "plugins"
$LibrariesDir = Join-Path $ServerDir "libraries"
$BmLibsDir = Join-Path $ServerDir "bm-libs"
$FallbackProxy = "http://127.0.0.1:10808"

if (-not (Test-Path -PathType Leaf $DepsPath)) {
    throw "Missing exporter dependency manifest: $DepsPath"
}

$Deps = Get-Content -Raw -Path $DepsPath | ConvertFrom-Json
if (Test-Path -PathType Leaf $DecisionsPath) {
    $Decisions = Get-Content -Raw -Path $DecisionsPath | ConvertFrom-Json
    if ($Decisions.paperTarget -and $Deps.paper.version -ne $Decisions.paperTarget) {
        throw "exporter-deps.json paper.version ($($Deps.paper.version)) does not match phase-0-decisions.json paperTarget ($($Decisions.paperTarget))"
    }
}

New-Item -ItemType Directory -Force -Path $ServerDir, $PluginsDir, $LibrariesDir, $BmLibsDir | Out-Null

function Get-FileSha256([string]$Path) {
    return (Get-FileHash -Algorithm SHA256 -Path $Path).Hash.ToLowerInvariant()
}

function Test-ZipMagic([string]$Path) {
    if (-not (Test-Path -PathType Leaf $Path)) { return $false }
    $fi = Get-Item -Path $Path
    if ($fi.Length -lt 22) { return $false }
    $fs = [System.IO.File]::OpenRead($Path)
    try {
        $buf = New-Object byte[] 4
        $read = $fs.Read($buf, 0, 4)
        return ($read -eq 4 -and $buf[0] -eq 0x50 -and $buf[1] -eq 0x4B)
    } finally {
        $fs.Dispose()
    }
}

function Invoke-DownloadWithFallback([string]$Url, [string]$DestPath, [string]$Label) {
    $tmpPath = "$DestPath.download"
    if (Test-Path $tmpPath) { Remove-Item -Force $tmpPath }

    $curlBin = (Get-Command curl.exe -ErrorAction SilentlyContinue)
    if ($curlBin) {
        $prevNativePref = $PSNativeCommandUseErrorActionPreference
        $PSNativeCommandUseErrorActionPreference = $false
        try {
            Write-Host "Downloading $Label (direct): $Url"
            & $curlBin.Source --fail --location --silent --show-error --connect-timeout 15 --max-time 180 --output $tmpPath $Url
            $directExit = $LASTEXITCODE
            if ($directExit -eq 0 -and (Test-Path -PathType Leaf $tmpPath) -and (Get-Item $tmpPath).Length -gt 0) {
                Move-Item -Force -Path $tmpPath -Destination $DestPath
                return
            }
            if (Test-Path $tmpPath) { Remove-Item -Force $tmpPath }
            Write-Host "Direct download failed for $Label (exit=$directExit); retrying via proxy $FallbackProxy ..."
            & $curlBin.Source --fail --location --silent --show-error --connect-timeout 15 --max-time 240 --proxy $FallbackProxy --output $tmpPath $Url
            $proxyExit = $LASTEXITCODE
            if ($proxyExit -eq 0 -and (Test-Path -PathType Leaf $tmpPath) -and (Get-Item $tmpPath).Length -gt 0) {
                Move-Item -Force -Path $tmpPath -Destination $DestPath
                return
            }
            if (Test-Path $tmpPath) { Remove-Item -Force $tmpPath }
            throw "Failed to download $Label from $Url (direct exit=$directExit, proxy $FallbackProxy exit=$proxyExit)"
        } finally {
            $PSNativeCommandUseErrorActionPreference = $prevNativePref
        }
    }

    try {
        Write-Host "Downloading $Label (direct): $Url"
        Invoke-WebRequest -Uri $Url -OutFile $tmpPath -TimeoutSec 180 -UseBasicParsing
        Move-Item -Force -Path $tmpPath -Destination $DestPath
    } catch {
        if (Test-Path $tmpPath) { Remove-Item -Force $tmpPath }
        Write-Host "Direct download failed for $Label ($($_.Exception.Message)); retrying via proxy $FallbackProxy ..."
        Invoke-WebRequest -Uri $Url -OutFile $tmpPath -Proxy $FallbackProxy -TimeoutSec 240 -UseBasicParsing
        Move-Item -Force -Path $tmpPath -Destination $DestPath
    }
}

function Ensure-VerifiedFile([string]$Url, [string]$DestPath, [string]$ExpectedSha256, [string]$Label) {
    $expected = if ($ExpectedSha256) { $ExpectedSha256.ToLowerInvariant() } else { "" }
    if ($expected -notmatch '^[0-9a-f]{64}$') {
        throw "Invalid or missing SHA-256 digest for $Label in exporter-deps.json (must be 64-char lowercase hex)"
    }
    if (Test-Path -PathType Leaf $DestPath) {
        $actual = Get-FileSha256 $DestPath
        if ($actual -eq $expected) {
            Write-Host "OK (cached): $Label ($actual)"
            return
        }
        Write-Host "Cached $Label SHA-256 mismatch (got $actual, expected $expected); re-downloading..."
        Remove-Item -Force $DestPath
    }

    Invoke-DownloadWithFallback -Url $Url -DestPath $DestPath -Label $Label

    if (-not (Test-ZipMagic $DestPath)) {
        Remove-Item -Force $DestPath -ErrorAction SilentlyContinue
        throw "Downloaded file is not a valid JAR/ZIP archive: $Label ($DestPath)"
    }
    $actual = Get-FileSha256 $DestPath
    if ($actual -ne $expected) {
        Remove-Item -Force $DestPath -ErrorAction SilentlyContinue
        throw "SHA-256 verification failed for $Label! Expected $expected, got $actual"
    }
    Write-Host "OK (verified): $Label ($actual)"
}

# 1. Paper server jar
$paperJar = Join-Path $ServerDir "paper.jar"
Ensure-VerifiedFile -Url $Deps.paper.url -DestPath $paperJar -ExpectedSha256 $Deps.paper.sha256 -Label "paper-$($Deps.paper.version)-$($Deps.paper.build).jar"

# 2. BetterModel plugin jar
$bmJar = Join-Path $PluginsDir "BetterModel.jar"
Ensure-VerifiedFile -Url $Deps.betterModel.url -DestPath $bmJar -ExpectedSha256 $Deps.betterModel.sha256 -Label "BetterModel-$($Deps.betterModel.version).jar"

# 3. Pre-seed BetterModel paper-libraries strictly from lockedFiles in exporter-deps.json (SHA-256 verified)
#    from Maven Central because BetterModelLoader's Google Maven mirror returns 403 and Aether requires .pom files.
$SeedLibrariesJs = @'
const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { spawnSync } = require("node:child_process");

const [depsPath, libDir, bmLibDir, fallbackProxy] = process.argv.slice(1);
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

const curlBin = process.platform === "win32" ? "curl.exe" : "curl";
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
    spawnSync(curlBin, ["--fail", "--location", "--silent", "--show-error", "--connect-timeout", "15", "--max-time", "120", ...extraArgs, "--output", tmp, url], { stdio: "pipe" });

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
'@

& node -e $SeedLibrariesJs $DepsPath $LibrariesDir $BmLibsDir $FallbackProxy
if ($LASTEXITCODE -ne 0) {
    throw "Failed to seed BetterModel Maven libraries (exit=$LASTEXITCODE)"
}
$libCount = @($Deps.betterModelPaperLibraries.lockedFiles.PSObject.Properties).Count
$bmLibCount = @($Deps.betterModelLibbyLibraries.lockedFiles.PSObject.Properties).Count

# 4. Write minimal headless EULA and server.properties in .tools/server/
$eulaPath = Join-Path $ServerDir "eula.txt"
Set-Content -Path $eulaPath -Value "eula=true" -Encoding ascii

$propsPath = Join-Path $ServerDir "server.properties"
$propsContent = @(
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
Set-Content -Path $propsPath -Value ($propsContent + "`n") -Encoding ascii -NoNewline

Write-Host "EXPORTER_SERVER_READY: paper=$($Deps.paper.version)-$($Deps.paper.build), betterModel=$($Deps.betterModel.version), libraries=$libCount, bmLibs=$bmLibCount -> $ServerDir"
