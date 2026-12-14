#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Render the Ink Press A1 boot/shutdown archives and static fallback PNGs deterministically (ADR-450).
set -euo pipefail

if [[ $# -lt 1 || $# -gt 3 ]]; then
  echo "usage: $0 OUTPUT_DIRECTORY [--fps 60|30]" >&2
  exit 64
fi

out="$1"
shift
fps_args=("$@")

for tool in python3 magick sha256sum; do
  command -v "$tool" >/dev/null 2>&1 || { echo "$tool is required" >&2; exit 69; }
done
if ! command -v chromium >/dev/null 2>&1 && ! command -v chromium-browser >/dev/null 2>&1 && ! command -v google-chrome >/dev/null 2>&1; then
  echo "chromium (headless) is required" >&2
  exit 69
fi

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "$out"

python3 "$root_dir/tools/render_ink_press.py" --source "$root_dir/source" --out "$out" "${fps_args[@]}" >/dev/null
python3 "$root_dir/tools/generate_fallback_assets.py" --source "$root_dir/source" --out "$out" >/dev/null

( cd "$out" && sha256sum bootanimation.zip shutdownanimation.zip android-logo-mask.png android-logo-shine.png )
