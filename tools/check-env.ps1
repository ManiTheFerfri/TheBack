Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $false

$javaLines = @(& java -version 2>&1)
$javaExit = $LASTEXITCODE
$javaVer = "$($javaLines | Where-Object { "$_" -notmatch '^(NOTE:\s+)?Picked up ' } | Select-Object -First 1)".Trim()
if ($javaExit -ne 0 -or $javaVer -notmatch 'version "25\.') { throw "Expected Java 25 (exit=$javaExit), got: $javaVer" }

$nodeVer = (& node -v)
if ($LASTEXITCODE -ne 0 -or $nodeVer -notmatch '^v24\.') { throw "Expected Node v24.x (exit=$LASTEXITCODE), got: $nodeVer" }

$glslang = Join-Path $PSScriptRoot "..\.tools\glslangValidator.exe"
if (-not (Test-Path -PathType Leaf $glslang)) {
    $cmd = Get-Command glslangValidator -CommandType Application -ErrorAction SilentlyContinue
    if ($null -eq $cmd) { throw "Missing $glslang (and glslangValidator not found on PATH)" }
    $glslang = $cmd.Source
}
$glslLines = & $glslang --version 2>&1
$glslExit = $LASTEXITCODE
$glslVer = "$($glslLines | Select-Object -First 1)".Trim()
if ($glslExit -ne 0 -or [string]::IsNullOrWhiteSpace($glslVer)) {
    throw "glslangValidator --version failed (exit=$glslExit, output='$glslVer')"
}

$upstreamRaw = & git -C (Join-Path $PSScriptRoot "..\upstream") rev-parse HEAD
$upstreamExit = $LASTEXITCODE
$upstreamHead = "$upstreamRaw".Trim()
if ($upstreamExit -ne 0 -or $upstreamHead -ne "0c46c8301fc512c318ac93e23b669355b7d4b180") {
    throw "Unexpected upstream HEAD (exit=$upstreamExit): $upstreamHead"
}

Write-Host "ENV_OK: $javaVer | Node $nodeVer | $glslVer | upstream=$upstreamHead"
