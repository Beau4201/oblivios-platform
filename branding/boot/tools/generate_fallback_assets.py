#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Generate deterministic static ObliviOS fallback boot PNGs for framework-res.apk (ADR-450).

Reuses rasterize_base_layers() from render_ink_press.py so the static fallback
matches the Ink Press A1 resting lockup identically, with zero transparent
loading-bar cutout window and #000000 edges matching stock glClearColor(0,0,0,1).
"""

from __future__ import annotations

import argparse
import hashlib
import subprocess
import tempfile
from pathlib import Path

from render_ink_press import (
    MARK_CX,
    MARK_CY,
    MARK_H,
    MARK_W,
    WORD_CX,
    WORD_CY,
    WORD_H,
    WORD_W,
    _write_solid_black_png,
    rasterize_base_layers,
)

FALLBACK_W = 452
FALLBACK_H = 428


def _run(cmd: list[str]) -> None:
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0:
        raise RuntimeError(
            f"command failed ({proc.returncode}): {' '.join(cmd)}\nstdout: {proc.stdout}\nstderr: {proc.stderr}"
        )


def generate_fallback_pngs(source_dir: Path, out_dir: Path) -> tuple[Path, Path]:
    """Write deterministic android-logo-mask.png (452x428) and android-logo-shine.png (16x16)."""
    source_dir = Path(source_dir)
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    mask_png = out_dir / "android-logo-mask.png"
    shine_png = out_dir / "android-logo-shine.png"

    with tempfile.TemporaryDirectory() as td:
        td_path = Path(td)
        mark_color_2x, _mark_muted_2x, wordmark_2x = rasterize_base_layers(
            source_dir, td_path / "cache"
        )
        mark_1x = td_path / "mark_1x.png"
        word_1x = td_path / "word_1x.png"

        _run(
            [
                "magick",
                str(mark_color_2x),
                "-filter",
                "Lanczos",
                "-resize",
                f"{MARK_W}x{MARK_H}!",
                f"PNG32:{mark_1x}",
            ]
        )
        _run(
            [
                "magick",
                str(wordmark_2x),
                "-filter",
                "Lanczos",
                "-resize",
                f"{WORD_W}x{WORD_H}!",
                f"PNG32:{word_1x}",
            ]
        )

        mark_x = MARK_CX - MARK_W // 2
        mark_y = MARK_CY - MARK_H // 2
        word_x = WORD_CX - WORD_W // 2
        word_y = WORD_CY - WORD_H // 2

        _run(
            [
                "magick",
                "-size",
                f"{FALLBACK_W}x{FALLBACK_H}",
                "xc:#000000",
                str(mark_1x),
                "-gravity",
                "NorthWest",
                "-geometry",
                f"+{mark_x}+{mark_y}",
                "-compose",
                "Over",
                "-composite",
                str(word_1x),
                "-gravity",
                "NorthWest",
                "-geometry",
                f"+{word_x}+{word_y}",
                "-compose",
                "Over",
                "-composite",
                "-alpha",
                "opaque",
                "-strip",
                "-define",
                "png:exclude-chunk=all",
                f"PNG32:{mask_png}",
            ]
        )

    _write_solid_black_png(16, 16, shine_png)
    return mask_png, shine_png


def _sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Build deterministic static ObliviOS boot fallback PNGs.")
    parser.add_argument("--source", type=Path, required=True, help="Directory holding logo-dark.svg and wordmark-dark.svg")
    parser.add_argument("--out", type=Path, required=True, help="Output directory for fallback PNGs")
    args = parser.parse_args(argv)

    mask_png, shine_png = generate_fallback_pngs(args.source, args.out)
    for p in (mask_png, shine_png):
        print(f"{_sha256(p)}  {p.name} ({p.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
