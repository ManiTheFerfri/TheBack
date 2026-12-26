#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$REPO_ROOT"

BM_LEGACY_MODE="$(node -e 'const fs=require("node:fs");console.log(JSON.parse(fs.readFileSync(process.argv[1],"utf8")).betterModelLegacySupport);' "$REPO_ROOT/docs/phase-0-decisions.json")"
if [[ "$BM_LEGACY_MODE" != "GENERATED_LEGACY_OVERLAY" && "$BM_LEGACY_MODE" != "NATIVE_BETTERMODEL" ]]; then
  echo "Unsupported betterModelLegacySupport mode: $BM_LEGACY_MODE" >&2
  exit 1
fi

sha256_lower() {
  local file="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$file" | awk '{print tolower($1)}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$file" | awk '{print tolower($1)}'
  else
    node -e 'const fs=require("node:fs"),c=require("node:crypto");console.log(c.createHash("sha256").update(fs.readFileSync(process.argv[1])).digest("hex"))' "$file"
  fi
}

sha1_lower() {
  local file="$1"
  if command -v sha1sum >/dev/null 2>&1; then
    sha1sum "$file" | awk '{print tolower($1)}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 1 "$file" | awk '{print tolower($1)}'
  else
    node -e 'const fs=require("node:fs"),c=require("node:crypto");console.log(c.createHash("sha1").update(fs.readFileSync(process.argv[1])).digest("hex"))' "$file"
  fi
}

echo "==> [1/12] check-env"
"$REPO_ROOT/tools/check-env.sh"

echo "==> [2/12] provision-exporter-server"
"$REPO_ROOT/tools/provision-exporter-server.sh"

echo "==> [3/12] resourcepack"
node resourcepack/build-manifest.mjs
node resourcepack/pack-pbr.mjs
node resourcepack/generate.mjs
node --test resourcepack/test/*.test.mjs

echo "==> [4/12] models"
node models/build-bbmodels.mjs
node --test models/test/*.test.mjs

echo "==> [5/12] models/export-bettermodel-pack"
"$REPO_ROOT/models/export-bettermodel-pack.sh"
node --test models/test/post-export/*.test.mjs

echo "==> [6/12] BetterModel legacy overlay ($BM_LEGACY_MODE)"
if [[ "$BM_LEGACY_MODE" == "GENERATED_LEGACY_OVERLAY" ]]; then
  node resourcepack/build-bettermodel-legacy.mjs
else
  echo "    Skipped generator (using NATIVE_BETTERMODEL export from step 5)."
fi

echo "==> [7/12] shaderpack"
node shaderpack/build-shaders.mjs
node --test shaderpack/test/*.test.mjs

echo "==> [8/12] glsl-matrix-check"
node tools/glsl-matrix-check.mjs

echo "==> [9/12] Gradle clean test shadowJar verifyJarBudget"
(
  cd "$REPO_ROOT/theback-plugin"
  ./gradlew clean test shadowJar verifyJarBudget --no-daemon
)

echo "==> [10/12] snapshot-diff"
node tools/snapshot-diff.mjs

echo "==> [11/12] Stage dist/ + checksums (atomic promote after audit)"
DIST_DIR="$REPO_ROOT/dist"
STAGING_DIR="$REPO_ROOT/dist.staging-$$"
PREV_DIR="$REPO_ROOT/dist.prev-$$"

shopt -s nullglob
plugin_candidates=()
for candidate in "$REPO_ROOT"/theback-plugin/build/libs/TheBack-plugin-*.jar; do
  if [[ "$candidate" != *-thin.jar ]]; then
    plugin_candidates+=("$candidate")
  fi
done
shopt -u nullglob

if [[ "${#plugin_candidates[@]}" -ne 1 ]]; then
  echo "Expected exactly 1 shaded TheBack-plugin-*.jar (excluding *-thin.jar), found ${#plugin_candidates[@]}: ${plugin_candidates[*]:-}" >&2
  exit 1
fi
PLUGIN_JAR="${plugin_candidates[0]}"
PLUGIN_JAR_NAME="$(basename "$PLUGIN_JAR")"

if [[ "$BM_LEGACY_MODE" == "NATIVE_BETTERMODEL" ]]; then
  BM_LEGACY_SRC="$REPO_ROOT/models/build/TheBack-BetterModel-Legacy.zip"
else
  BM_LEGACY_SRC="$REPO_ROOT/resourcepack/build/BetterModel-Legacy.zip"
fi

declare -a DEST_NAMES=(
  "$PLUGIN_JAR_NAME"
  "TheBack-RP-v1_21_9_plus.zip"
  "TheBack-RP-v1_21_4_to_8.zip"
  "TheBack-RP-Legacy.zip"
  "TheBack-BetterModel-Sources.zip"
  "TheBack-BetterModel-Pack.zip"
  "TheBack-BetterModel-Legacy.zip"
  "TheBack-Shaders-Cinema-GL43.zip"
  "TheBack-Shaders-Compat-GL41.zip"
)
declare -a SRC_PATHS=(
  "$PLUGIN_JAR"
  "$REPO_ROOT/resourcepack/build/TheBack-RP-v1_21_9_plus.zip"
  "$REPO_ROOT/resourcepack/build/TheBack-RP-v1_21_4_to_8.zip"
  "$REPO_ROOT/resourcepack/build/TheBack-RP-Legacy.zip"
  "$REPO_ROOT/models/build/TheBack-BetterModel-Sources.zip"
  "$REPO_ROOT/models/build/TheBack-BetterModel-Pack.zip"
  "$BM_LEGACY_SRC"
  "$REPO_ROOT/shaderpack/build/TheBack-Shaders-Cinema-GL43.zip"
  "$REPO_ROOT/shaderpack/build/TheBack-Shaders-Compat-GL41.zip"
)

for i in "${!SRC_PATHS[@]}"; do
  if [[ ! -f "${SRC_PATHS[$i]}" ]]; then
    echo "Missing build artifact for dist/: ${SRC_PATHS[$i]}" >&2
    exit 1
  fi
done

MOVED_PREV=0
PROMOTED=0

cleanup_staging() {
  local exit_code=$?
  trap - EXIT INT TERM HUP
  if [[ "$MOVED_PREV" -eq 1 && "$PROMOTED" -eq 0 && -e "$PREV_DIR" && ! -e "$DIST_DIR" && ! -L "$DIST_DIR" ]]; then
    mv "$PREV_DIR" "$DIST_DIR" || echo "CRITICAL: failed to roll back $PREV_DIR to $DIST_DIR" >&2
  fi
  if [[ -e "$STAGING_DIR" ]]; then
    rm -rf "$STAGING_DIR" || echo "Warning: failed to remove staging directory $STAGING_DIR" >&2
  fi
  exit "$exit_code"
}
trap cleanup_staging EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
trap 'exit 129' HUP

rm -rf "$STAGING_DIR" "$PREV_DIR"
mkdir -p "$STAGING_DIR"

for i in "${!SRC_PATHS[@]}"; do
  cp -f "${SRC_PATHS[$i]}" "$STAGING_DIR/${DEST_NAMES[$i]}"
done

SORTED_NAMES=()
while IFS= read -r line; do
  SORTED_NAMES+=("$line")
done < <(printf '%s\n' "${DEST_NAMES[@]}" | LC_ALL=C sort)
: > "$STAGING_DIR/SHA256SUMS.txt"
for name in "${SORTED_NAMES[@]}"; do
  hash="$(sha256_lower "$STAGING_DIR/$name")"
  printf '%s  %s\n' "$hash" "$name" >> "$STAGING_DIR/SHA256SUMS.txt"
done

cat > "$STAGING_DIR/RP-SHA1SUMS.json" <<EOF
{
  "v1_21_9_plus": "$(sha1_lower "$STAGING_DIR/TheBack-RP-v1_21_9_plus.zip")",
  "v1_21_4_to_8": "$(sha1_lower "$STAGING_DIR/TheBack-RP-v1_21_4_to_8.zip")",
  "legacy": "$(sha1_lower "$STAGING_DIR/TheBack-RP-Legacy.zip")",
  "bettermodel": "$(sha1_lower "$STAGING_DIR/TheBack-BetterModel-Pack.zip")",
  "bettermodel_legacy": "$(sha1_lower "$STAGING_DIR/TheBack-BetterModel-Legacy.zip")"
}
EOF

echo "==> [12/12] audit-release (staging)"
node tools/audit-release.mjs --dist "$STAGING_DIR"

if [[ -e "$DIST_DIR" || -L "$DIST_DIR" ]]; then
  mv "$DIST_DIR" "$PREV_DIR"
  MOVED_PREV=1
fi
if ! mv "$STAGING_DIR" "$DIST_DIR"; then
  if [[ "$MOVED_PREV" -eq 1 && -e "$PREV_DIR" && ! -e "$DIST_DIR" && ! -L "$DIST_DIR" ]]; then
    mv "$PREV_DIR" "$DIST_DIR" || echo "CRITICAL: failed to roll back $PREV_DIR to $DIST_DIR" >&2
  fi
  echo "Failed to promote $STAGING_DIR to $DIST_DIR" >&2
  exit 1
fi
PROMOTED=1
if [[ "$MOVED_PREV" -eq 1 && -e "$PREV_DIR" ]]; then
  rm -rf "$PREV_DIR" || echo "Warning: could not remove previous dist backup at $PREV_DIR" >&2
fi
echo "BUILD_COMPLETE: dist/ promoted and verified."
