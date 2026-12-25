Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

& node (Join-Path $PSScriptRoot "glsl-matrix-check.mjs")
exit $LASTEXITCODE
