Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

$RepoRoot = Resolve-Path $PSScriptRoot

function Invoke-Checked([string]$Label, [scriptblock]$Cmd) {
    $global:LASTEXITCODE = 0
    & $Cmd
    if ($LASTEXITCODE -ne 0) {
        throw "Build step failed ($Label): exit code $LASTEXITCODE"
    }
}

function Get-TestFiles([string]$GlobDir) {
    $files = @(Get-ChildItem -Path $GlobDir -Filter "*.test.mjs" -File | Sort-Object Name | ForEach-Object { $_.FullName })
    if ($files.Count -eq 0) {
        throw "No *.test.mjs files found under $GlobDir"
    }
    return $files
}

function Get-FileSha256Lower([string]$Path) {
    return (Get-FileHash -Algorithm SHA256 -Path $Path).Hash.ToLowerInvariant()
}

function Get-FileSha1Lower([string]$Path) {
    return (Get-FileHash -Algorithm SHA1 -Path $Path).Hash.ToLowerInvariant()
}

Push-Location $RepoRoot
try {
    $decisionsPath = Join-Path $RepoRoot "docs\phase-0-decisions.json"
    $decisions = Get-Content -Raw -Path $decisionsPath | ConvertFrom-Json
    $bmLegacyMode = "$($decisions.betterModelLegacySupport)"
    if ($bmLegacyMode -ne "GENERATED_LEGACY_OVERLAY" -and $bmLegacyMode -ne "NATIVE_BETTERMODEL") {
        throw "Unsupported betterModelLegacySupport mode: $bmLegacyMode"
    }

    Write-Host "==> [1/12] check-env"
    Invoke-Checked "check-env" { & pwsh -NoProfile -File (Join-Path $RepoRoot "tools\check-env.ps1") }

    Write-Host "==> [2/12] provision-exporter-server"
    Invoke-Checked "provision-exporter-server" { & pwsh -NoProfile -File (Join-Path $RepoRoot "tools\provision-exporter-server.ps1") }

    Write-Host "==> [3/12] resourcepack"
    Invoke-Checked "resourcepack/build-manifest" { & node resourcepack/build-manifest.mjs }
    Invoke-Checked "resourcepack/pack-pbr" { & node resourcepack/pack-pbr.mjs }
    Invoke-Checked "resourcepack/generate" { & node resourcepack/generate.mjs }
    $rpTests = @(Get-TestFiles (Join-Path $RepoRoot "resourcepack\test"))
    Invoke-Checked "resourcepack/test" { & node --test @rpTests }

    Write-Host "==> [4/12] models"
    Invoke-Checked "models/build-bbmodels" { & node models/build-bbmodels.mjs }
    $modelTests = @(Get-TestFiles (Join-Path $RepoRoot "models\test"))
    Invoke-Checked "models/test" { & node --test @modelTests }

    Write-Host "==> [5/12] models/export-bettermodel-pack"
    Invoke-Checked "models/export-bettermodel-pack" { & pwsh -NoProfile -File (Join-Path $RepoRoot "models\export-bettermodel-pack.ps1") }

    Write-Host "==> [6/12] BetterModel legacy overlay ($bmLegacyMode)"
    if ($bmLegacyMode -eq "GENERATED_LEGACY_OVERLAY") {
        Invoke-Checked "resourcepack/build-bettermodel-legacy" { & node resourcepack/build-bettermodel-legacy.mjs }
    } else {
        Write-Host "    Skipped generator (using NATIVE_BETTERMODEL export from step 5)."
    }

    Write-Host "==> [7/12] shaderpack"
    Invoke-Checked "shaderpack/build-shaders" { & node shaderpack/build-shaders.mjs }
    $shaderTests = @(Get-TestFiles (Join-Path $RepoRoot "shaderpack\test"))
    Invoke-Checked "shaderpack/test" { & node --test @shaderTests }

    Write-Host "==> [8/12] glsl-matrix-check"
    Invoke-Checked "glsl-matrix-check" { & node tools/glsl-matrix-check.mjs }

    Write-Host "==> [9/12] Gradle clean test shadowJar verifyJarBudget"
    Push-Location (Join-Path $RepoRoot "theback-plugin")
    try {
        Invoke-Checked "gradle" { & .\gradlew.bat clean test shadowJar verifyJarBudget }
    } finally {
        Pop-Location
    }

    Write-Host "==> [10/12] snapshot-diff"
    Invoke-Checked "snapshot-diff" { & node tools/snapshot-diff.mjs }

    Write-Host "==> [11/12] Assemble clean dist/ + checksums"
    $distDir = Join-Path $RepoRoot "dist"
    if (Test-Path $distDir) {
        Remove-Item -Recurse -Force $distDir
    }
    New-Item -ItemType Directory -Force -Path $distDir | Out-Null

    $pluginLibs = Join-Path $RepoRoot "theback-plugin\build\libs"
    $jarMatches = @(
        Get-ChildItem -Path $pluginLibs -Filter "TheBack-plugin-*.jar" -File |
            Where-Object { $_.Name -notlike "*-thin.jar" }
    )
    if ($jarMatches.Count -ne 1) {
        throw "Expected exactly 1 shaded TheBack-plugin-*.jar (excluding *-thin.jar) in $pluginLibs, found $($jarMatches.Count): $($jarMatches.Name -join ', ')"
    }
    $pluginJar = $jarMatches[0]

    $bmLegacySrc = if ($bmLegacyMode -eq "NATIVE_BETTERMODEL") {
        Join-Path $RepoRoot "models\build\TheBack-BetterModel-Legacy.zip"
    } else {
        Join-Path $RepoRoot "resourcepack\build\BetterModel-Legacy.zip"
    }

    $copies = @(
        @{ Src = $pluginJar.FullName; DstName = $pluginJar.Name },
        @{ Src = (Join-Path $RepoRoot "resourcepack\build\TheBack-RP-v1_21_9_plus.zip"); DstName = "TheBack-RP-v1_21_9_plus.zip" },
        @{ Src = (Join-Path $RepoRoot "resourcepack\build\TheBack-RP-v1_21_4_to_8.zip"); DstName = "TheBack-RP-v1_21_4_to_8.zip" },
        @{ Src = (Join-Path $RepoRoot "resourcepack\build\TheBack-RP-Legacy.zip"); DstName = "TheBack-RP-Legacy.zip" },
        @{ Src = (Join-Path $RepoRoot "models\build\TheBack-BetterModel-Sources.zip"); DstName = "TheBack-BetterModel-Sources.zip" },
        @{ Src = (Join-Path $RepoRoot "models\build\TheBack-BetterModel-Pack.zip"); DstName = "TheBack-BetterModel-Pack.zip" },
        @{ Src = $bmLegacySrc; DstName = "TheBack-BetterModel-Legacy.zip" },
        @{ Src = (Join-Path $RepoRoot "shaderpack\build\TheBack-Shaders-Cinema-GL43.zip"); DstName = "TheBack-Shaders-Cinema-GL43.zip" },
        @{ Src = (Join-Path $RepoRoot "shaderpack\build\TheBack-Shaders-Compat-GL41.zip"); DstName = "TheBack-Shaders-Compat-GL41.zip" }
    )

    foreach ($item in $copies) {
        if (-not (Test-Path -PathType Leaf $item.Src)) {
            throw "Missing build artifact for dist/: $($item.Src)"
        }
        Copy-Item -Force -Path $item.Src -Destination (Join-Path $distDir $item.DstName)
    }

    $sha256Lines = foreach ($name in ($copies.DstName | Sort-Object)) {
        $hash = Get-FileSha256Lower (Join-Path $distDir $name)
        "$hash  $name"
    }
    Set-Content -Path (Join-Path $distDir "SHA256SUMS.txt") -Value (($sha256Lines -join "`n") + "`n") -Encoding ascii -NoNewline

    $rpSha1 = [ordered]@{
        v1_21_9_plus       = Get-FileSha1Lower (Join-Path $distDir "TheBack-RP-v1_21_9_plus.zip")
        v1_21_4_to_8       = Get-FileSha1Lower (Join-Path $distDir "TheBack-RP-v1_21_4_to_8.zip")
        legacy             = Get-FileSha1Lower (Join-Path $distDir "TheBack-RP-Legacy.zip")
        bettermodel        = Get-FileSha1Lower (Join-Path $distDir "TheBack-BetterModel-Pack.zip")
        bettermodel_legacy = Get-FileSha1Lower (Join-Path $distDir "TheBack-BetterModel-Legacy.zip")
    }
    Set-Content -Path (Join-Path $distDir "RP-SHA1SUMS.json") -Value (($rpSha1 | ConvertTo-Json) + "`n") -Encoding utf8 -NoNewline

    Write-Host "==> [12/12] audit-release"
    Invoke-Checked "audit-release" { & node tools/audit-release.mjs }
} finally {
    Pop-Location
}
