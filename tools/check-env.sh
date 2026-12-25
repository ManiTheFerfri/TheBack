#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(CDPATH='' cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
EXPECTED_UPSTREAM_HEAD="0c46c8301fc512c318ac93e23b669355b7d4b180"

if ! java_out="$(java -version 2>&1)"; then
  echo "Expected Java 25 (java -version failed): $java_out" >&2
  exit 1
fi
java_ver=""
while IFS= read -r line; do
  line="${line%$'\r'}"
  if [[ "$line" == "Picked up "* || "$line" == "NOTE: Picked up "* ]]; then
    continue
  fi
  java_ver="$line"
  break
done <<< "$java_out"
if [[ ! "$java_ver" =~ version\ \"25\. ]]; then
  echo "Expected Java 25, got: $java_ver" >&2
  exit 1
fi

if ! node_out="$(node -v 2>&1)"; then
  echo "Expected Node v24.x (node -v failed): $node_out" >&2
  exit 1
fi
node_ver="${node_out%%$'\n'*}"
node_ver="${node_ver%$'\r'}"
if [[ ! "$node_ver" =~ ^v24\. ]]; then
  echo "Expected Node v24.x, got: $node_ver" >&2
  exit 1
fi

if glslang_bin="$(command -v glslangValidator 2>/dev/null)"; then
  :
elif [[ -f "$SCRIPT_DIR/../.tools/glslangValidator.exe" && -x "$SCRIPT_DIR/../.tools/glslangValidator.exe" ]]; then
  glslang_bin="$SCRIPT_DIR/../.tools/glslangValidator.exe"
elif [[ -f "$SCRIPT_DIR/../.tools/glslangValidator" && -x "$SCRIPT_DIR/../.tools/glslangValidator" ]]; then
  glslang_bin="$SCRIPT_DIR/../.tools/glslangValidator"
else
  echo "Missing glslangValidator (checked PATH and $SCRIPT_DIR/../.tools/)" >&2
  exit 1
fi

if ! glsl_out="$("$glslang_bin" --version 2>&1)"; then
  echo "glslangValidator --version failed: $glsl_out" >&2
  exit 1
fi
glsl_ver="${glsl_out%%$'\n'*}"
glsl_ver="${glsl_ver%$'\r'}"
if [[ -z "${glsl_ver//[[:space:]]/}" ]]; then
  echo "glslangValidator --version returned empty output" >&2
  exit 1
fi

if ! upstream_out="$(git -C "$SCRIPT_DIR/../upstream" rev-parse HEAD 2>&1)"; then
  echo "Failed to read upstream HEAD: $upstream_out" >&2
  exit 1
fi
upstream_head="${upstream_out%%$'\n'*}"
upstream_head="${upstream_head%$'\r'}"
if [[ "$upstream_head" != "$EXPECTED_UPSTREAM_HEAD" ]]; then
  echo "Unexpected upstream HEAD: $upstream_head" >&2
  exit 1
fi

echo "ENV_OK: $java_ver | Node $node_ver | $glsl_ver | upstream=$upstream_head"
