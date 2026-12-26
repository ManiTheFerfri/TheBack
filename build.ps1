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
    $postExportTests = @(Get-TestFiles (Join-Path $RepoRoot "models\test\post-export"))
    Invoke-Checked "models/test/post-export" { & node --test @postExportTests }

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
        Invoke-Checked "gradle" { & .\gradlew.bat clean test shadowJar verifyJarBudget --no-daemon }
    } finally {
        Pop-Location
    }

    Write-Host "==> [10/12] snapshot-diff"
    Invoke-Checked "snapshot-diff" { & node tools/snapshot-diff.mjs }

    Write-Host "==> [11/12] Stage dist/ + checksums (atomic promote after audit)"
    $distDir = Join-Path $RepoRoot "dist"
    $stagingDir = Join-Path $RepoRoot "dist.staging-$PID"
    $prevDir = Join-Path $RepoRoot "dist.prev-$PID"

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
    }

    if (Test-Path $stagingDir) { Remove-Item -Recurse -Force $stagingDir }
    if (Test-Path $prevDir) { Remove-Item -Recurse -Force $prevDir }

    $movedPrev = $false
    $promoted = $false
    try {
        New-Item -ItemType Directory -Force -Path $stagingDir | Out-Null

        foreach ($item in $copies) {
            Copy-Item -Force -Path $item.Src -Destination (Join-Path $stagingDir $item.DstName)
        }

        $names = [string[]]($copies.DstName)
        [System.Array]::Sort($names, [System.StringComparer]::Ordinal)
        $sha256Lines = foreach ($name in $names) {
            $hash = Get-FileSha256Lower (Join-Path $stagingDir $name)
            "$hash  $name"
        }
        Set-Content -Path (Join-Path $stagingDir "SHA256SUMS.txt") -Value (($sha256Lines -join "`n") + "`n") -Encoding ascii -NoNewline

        $rpSha1 = [ordered]@{
            v1_21_9_plus       = Get-FileSha1Lower (Join-Path $stagingDir "TheBack-RP-v1_21_9_plus.zip")
            v1_21_4_to_8       = Get-FileSha1Lower (Join-Path $stagingDir "TheBack-RP-v1_21_4_to_8.zip")
            legacy             = Get-FileSha1Lower (Join-Path $stagingDir "TheBack-RP-Legacy.zip")
            bettermodel        = Get-FileSha1Lower (Join-Path $stagingDir "TheBack-BetterModel-Pack.zip")
            bettermodel_legacy = Get-FileSha1Lower (Join-Path $stagingDir "TheBack-BetterModel-Legacy.zip")
        }
        Set-Content -Path (Join-Path $stagingDir "RP-SHA1SUMS.json") -Value (($rpSha1 | ConvertTo-Json).Replace("`r`n", "`n") + "`n") -Encoding utf8 -NoNewline

        Write-Host "==> [12/12] audit-release (staging)"
        Invoke-Checked "audit-release" { & node tools/audit-release.mjs --dist $stagingDir }

        if (Test-Path -LiteralPath $distDir) {
            Move-Item -LiteralPath $distDir -Destination $prevDir
            $movedPrev = $true
        }
        try {
            Move-Item -LiteralPath $stagingDir -Destination $distDir
            $promoted = $true
        } catch {
            if ($movedPrev -and (Test-Path -LiteralPath $prevDir) -and -not (Test-Path -LiteralPath $distDir)) {
                try {
                    Move-Item -LiteralPath $prevDir -Destination $distDir -ErrorAction Stop
                } catch {
                    Write-Warning "CRITICAL: failed to roll back $prevDir to ${distDir}: $($_.Exception.Message)"
                }
            }
            throw
        }
        if ($movedPrev -and (Test-Path -LiteralPath $prevDir)) {
            try {
                Remove-Item -LiteralPath $prevDir -Recurse -Force -ErrorAction Stop
            } catch {
                Write-Warning "Could not remove previous dist backup at ${prevDir}: $($_.Exception.Message)"
            }
        }
    } finally {
        if ($movedPrev -and -not $promoted -and (Test-Path -LiteralPath $prevDir) -and -not (Test-Path -LiteralPath $distDir)) {
            try {
                Move-Item -LiteralPath $prevDir -Destination $distDir -ErrorAction Stop
            } catch {
                Write-Warning "CRITICAL: failed to roll back $prevDir to ${distDir}: $($_.Exception.Message)"
            }
        }
        if (Test-Path -LiteralPath $stagingDir) {
            try {
                Remove-Item -LiteralPath $stagingDir -Recurse -Force -ErrorAction Stop
            } catch {
                Write-Warning "Failed to remove staging directory ${stagingDir}: $($_.Exception.Message)"
            }
        }
    }
    Write-Host "BUILD_COMPLETE: dist/ promoted and verified."
} finally {
    Pop-Location
}
