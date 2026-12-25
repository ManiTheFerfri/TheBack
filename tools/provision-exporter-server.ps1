Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$DepsPath = Join-Path $PSScriptRoot "exporter-deps.json"
$DecisionsPath = Join-Path $RepoRoot "docs\phase-0-decisions.json"
$ServerDir = Join-Path $RepoRoot ".tools\server"
$PluginsDir = Join-Path $ServerDir "plugins"
$LibrariesDir = Join-Path $ServerDir "libraries"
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

New-Item -ItemType Directory -Force -Path $ServerDir, $PluginsDir, $LibrariesDir | Out-Null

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
    if (Test-Path -PathType Leaf $DestPath) {
        if ($expected) {
            $actual = Get-FileSha256 $DestPath
            if ($actual -eq $expected) {
                Write-Host "OK (cached): $Label ($actual)"
                return
            }
            Write-Host "Cached $Label SHA-256 mismatch (got $actual, expected $expected); re-downloading..."
            Remove-Item -Force $DestPath
        } elseif (Test-ZipMagic $DestPath) {
            Write-Host "OK (cached): $Label"
            return
        } else {
            Remove-Item -Force $DestPath
        }
    }

    Invoke-DownloadWithFallback -Url $Url -DestPath $DestPath -Label $Label

    if ($expected) {
        $actual = Get-FileSha256 $DestPath
        if ($actual -ne $expected) {
            Remove-Item -Force $DestPath -ErrorAction SilentlyContinue
            throw "SHA-256 verification failed for $Label! Expected $expected, got $actual"
        }
        Write-Host "OK (verified): $Label ($actual)"
    } else {
        if (-not (Test-ZipMagic $DestPath)) {
            Remove-Item -Force $DestPath -ErrorAction SilentlyContinue
            throw "Downloaded file is not a valid JAR/ZIP archive: $Label ($DestPath)"
        }
        Write-Host "OK (downloaded): $Label"
    }
}

# 1. Paper server jar
$paperJar = Join-Path $ServerDir "paper.jar"
Ensure-VerifiedFile -Url $Deps.paper.url -DestPath $paperJar -ExpectedSha256 $Deps.paper.sha256 -Label "paper-$($Deps.paper.version)-$($Deps.paper.build).jar"

# 2. BetterModel plugin jar
$bmJar = Join-Path $PluginsDir "BetterModel.jar"
Ensure-VerifiedFile -Url $Deps.betterModel.url -DestPath $bmJar -ExpectedSha256 $Deps.betterModel.sha256 -Label "BetterModel-$($Deps.betterModel.version).jar"

# 3. Pre-seed BetterModel paper-libraries (JARs + POMs + transitive compile/runtime deps + parent POMs)
#    from Maven Central because BetterModelLoader's Google Maven mirror returns 403 and Aether requires .pom files.
$SeedLibrariesJs = @'
const fs = require("node:fs");
const path = require("node:path");
const { spawnSync } = require("node:child_process");

const [depsPath, libDir, fallbackProxy] = process.argv.slice(1);
const deps = JSON.parse(fs.readFileSync(depsPath, "utf8"));
const mirror = deps.betterModelPaperLibraries.mavenCentralMirror.replace(/\/+$/, "");
const curlBin = process.platform === "win32" ? "curl.exe" : "curl";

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
    spawnSync(curlBin, ["--fail", "--location", "--silent", "--show-error", "--connect-timeout", "15", "--max-time", "120", ...extraArgs, "--output", tmp, url], { stdio: "pipe" });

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
const crypto = require("node:crypto");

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
'@

& node -e $SeedLibrariesJs $DepsPath $LibrariesDir $FallbackProxy
if ($LASTEXITCODE -ne 0) {
    throw "Failed to seed BetterModel Maven libraries (exit=$LASTEXITCODE)"
}
$libCount = @($Deps.betterModelPaperLibraries.artifacts).Count

# 4. Write minimal headless EULA and server.properties in .tools/server/
$eulaPath = Join-Path $ServerDir "eula.txt"
Set-Content -Path $eulaPath -Value "eula=true" -Encoding ascii

$propsPath = Join-Path $ServerDir "server.properties"
$propsContent = @(
    "online-mode=false"
    "server-port=25598"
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

Write-Host "EXPORTER_SERVER_READY: paper=$($Deps.paper.version)-$($Deps.paper.build), betterModel=$($Deps.betterModel.version), libraries=$libCount -> $ServerDir"
