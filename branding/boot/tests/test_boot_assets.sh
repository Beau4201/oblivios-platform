#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Host verification suite for ObliviOS Ink Press A1 boot assets (ADR-450).
set -euo pipefail

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
fail() { echo "FAIL: $*" >&2; exit 1; }

# Sources must be self-contained vector art: no live text, no embedded or linked images.
if grep -Eq '<text\b|<image\b|href=|xlink:' "$root_dir"/source/*.svg; then
  fail "sources must not contain text, images or links"
fi

# Run Python unit, archive, renderer-simulation, 30 fps fallback, reproducibility and mutation suite.
python3 -m unittest discover -s "$root_dir/tests" -p 'test_render_ink_press.py' -v

# Generate all four 60 fps assets through the CLI entry point and verify recorded SHA-256 hashes.
"$root_dir/tools/generate_boot_assets.sh" "$work/out60" >/dev/null
( cd "$work/out60" && sha256sum --check "$root_dir/expected-assets.sha256" )

# Smoke-check 30 fps CLI entry point.
"$root_dir/tools/generate_boot_assets.sh" "$work/out30" --fps 30 >/dev/null
python3 - "$work/out30/bootanimation.zip" "$work/out30/shutdownanimation.zip" "$root_dir/tools" <<'PY'
import pathlib, sys
sys.path.insert(0, sys.argv[3])
from render_ink_press import verify_archive_structure
verify_archive_structure(pathlib.Path(sys.argv[1]), {"part0": 25, "part1": 41}, canvas=(452, 646))
verify_archive_structure(pathlib.Path(sys.argv[2]), {"part0": 21, "part1": 1}, canvas=(452, 646))
PY

echo "all boot-asset checks passed"
