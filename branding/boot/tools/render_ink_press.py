#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Deterministic Ink Press A1 boot and shutdown animation generator (ADR-450).

Rasterizes the verbatim ObliviOS logo-dark.svg and wordmark-dark.svg vectors
once via headless Chromium, composites all 60 fps (or 30 fps fallback) Ink
Press A1 frames with ImageMagick 7, crops each frame to its tight trim.txt
bounding box on #000000, and packs stored-only deterministic ZIP archives.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import dataclasses
import hashlib
import math
import os
import re
import struct
import subprocess
import tempfile
import zipfile
import zlib
from pathlib import Path
from typing import Callable

CANVAS_W = 452
CANVAS_H = 646

# Optical placement inside the 452x646 animation box (maps to 1080x2400 at +314+877).
MARK_W = 448
MARK_H = 271
MARK_CX = 226
MARK_CY = 138
MARK_SCALE_VIEWBOX = 1.82

WORD_W = 312
WORD_H = 73
WORD_CX = 226
WORD_CY = 389

# Wordmark reveal of the approved reference, in wordmark viewBox units: the clip rect is 80 tall and its bottom
# stays at y=15, so the word grows from the baseline up.
WORD_VB_Y = -54.46
WORD_VB_H = 59.16
WORD_CLIP_BOTTOM = 15.0
WORD_CLIP_H = 80.0

# Pre-warm charcoal colour (ADR-450).
MARK_MUTED_RGB = (138, 130, 127)

# Sheen rectangle in 246x149 logo viewBox units (scaled by 1.82 onto canvas).
SHEEN_VB_W = 180.0
SHEEN_VB_H = 190.0
SHEEN_VB_Y = -20.0

# Fixed ZIP timestamp for byte-reproducible builds.
FIXED_ZIP_TIME = (1980, 1, 1, 0, 0, 0)
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
TRIM_LINE_RE = re.compile(r"^(\d+)x(\d+)\+(\d+)\+(\d+)$")


@dataclasses.dataclass(frozen=True)
class BootFrameState:
    mark_opacity: float
    mark_scale: float
    mark_ty: float
    mark_blur: float
    warm_mix: float
    word_opacity: float
    word_ty: float
    word_clip_frac: float
    sheen_x: float | None
    sheen_opacity: float


def cubic_bezier(x1: float, y1: float, x2: float, y2: float) -> Callable[[float], float]:
    """Return a CSS cubic-bezier easing function solved with 6 Newton-Raphson iterations."""

    def sx(t: float) -> float:
        return ((1.0 - 3.0 * x2 + 3.0 * x1) * t + (3.0 * x2 - 6.0 * x1)) * t * t + 3.0 * x1 * t

    def sy(t: float) -> float:
        return ((1.0 - 3.0 * y2 + 3.0 * y1) * t + (3.0 * y2 - 6.0 * y1)) * t * t + 3.0 * y1 * t

    def dx(t: float) -> float:
        return (
            3.0 * (1.0 - 3.0 * x2 + 3.0 * x1) * t * t
            + 2.0 * (3.0 * x2 - 6.0 * x1) * t
            + 3.0 * x1
        )

    def solve(x: float) -> float:
        if x <= 0.0:
            return 0.0
        if x >= 1.0:
            return 1.0
        t = x
        for _ in range(6):
            slope = dx(t)
            if abs(slope) < 1e-6:
                break
            t = min(1.0, max(0.0, t - (sx(t) - x) / slope))
        return sy(t)

    return solve


EASE_OUT = cubic_bezier(0.23, 1.0, 0.32, 1.0)
EASE_IN_OUT = cubic_bezier(0.77, 0.0, 0.175, 1.0)


def _clamp01(value: float) -> float:
    if value <= 0.0:
        return 0.0
    if value >= 1.0:
        return 1.0
    return value


def _lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def _prog(t_ms: float, start_ms: float, dur_ms: float) -> float:
    return _clamp01((t_ms - start_ms) / dur_ms)


def evaluate_boot_frame(t_ms: float) -> BootFrameState:
    """Evaluate Ink Press A1 boot choreography at time t_ms (milliseconds)."""
    p_mark = EASE_OUT(_prog(t_ms, 80.0, 600.0))
    p_warm = EASE_OUT(_prog(t_ms, 160.0, 620.0))
    p_word = EASE_OUT(_prog(t_ms, 240.0, 500.0))

    sheen_x: float | None = None
    sheen_opacity = 0.0
    if t_ms >= 840.0:
        loop_t = (t_ms - 840.0) % 2350.0
        if loop_t <= 1350.0:
            u = loop_t / 1350.0
            s_op = math.sin(math.pi * u)
            if s_op > 1e-6:
                sheen_x = _lerp(-190.0, 265.0, EASE_IN_OUT(u))
                sheen_opacity = s_op

    return BootFrameState(
        mark_opacity=p_mark,
        mark_scale=_lerp(0.95, 1.0, p_mark),
        mark_ty=_lerp(16.0, 0.0, p_mark),
        mark_blur=_lerp(6.0, 0.0, p_mark),
        warm_mix=p_warm,
        word_opacity=p_word,
        word_ty=_lerp(12.0, 0.0, p_word),
        word_clip_frac=p_word,
        sheen_x=sheen_x,
        sheen_opacity=sheen_opacity,
    )


def evaluate_shutdown_frame(t_ms: float) -> BootFrameState:
    """Evaluate Ink Press A1 reverse shutdown choreography at time t_ms (milliseconds)."""
    p_in = EASE_OUT(_prog(t_ms, 0.0, 120.0))
    p_out = EASE_OUT(_prog(t_ms, 180.0, 520.0))
    root_alpha = p_in * (1.0 - p_out)

    return BootFrameState(
        mark_opacity=root_alpha,
        mark_scale=_lerp(1.0, 0.965, p_out),
        mark_ty=_lerp(0.0, 8.0, p_out),
        mark_blur=_lerp(0.0, 3.5, p_out),
        warm_mix=1.0 - p_out * 0.65,
        word_opacity=root_alpha * max(0.0, 1.0 - p_out * 1.15),
        word_ty=_lerp(0.0, 4.8, p_out),
        word_clip_frac=1.0,
        sheen_x=None,
        sheen_opacity=0.0,
    )


def _run(cmd: list[str], env: dict[str, str] | None = None) -> subprocess.CompletedProcess[str]:
    proc = subprocess.run(cmd, env=env, capture_output=True, text=True)
    if proc.returncode != 0:
        raise RuntimeError(
            f"command failed ({proc.returncode}): {' '.join(cmd)}\nstdout: {proc.stdout}\nstderr: {proc.stderr}"
        )
    return proc


def _chromium_binary() -> str:
    for candidate in ("chromium", "chromium-browser", "google-chrome"):
        res = subprocess.run(["which", candidate], capture_output=True, text=True)
        if res.returncode == 0 and res.stdout.strip():
            return res.stdout.strip()
    raise RuntimeError("headless chromium binary not found on PATH")


def _rasterize_svg_chromium(svg_path: Path, width: int, height: int, out_png: Path) -> None:
    """Rasterize a self-contained SVG to a transparent RGBA PNG via headless Chromium."""
    svg_text = svg_path.read_text(encoding="utf-8")
    chromium = _chromium_binary()
    with tempfile.TemporaryDirectory() as td:
        td_path = Path(td)
        html_path = td_path / "render.html"
        raw_png = td_path / "raw.png"
        prof_dir = td_path / "profile"
        prof_dir.mkdir()
        (td_path / "cfg").mkdir()
        (td_path / "cache").mkdir()

        html = (
            "<!doctype html><html><head><meta charset='utf-8'><style>"
            f"html,body{{margin:0;padding:0;width:{width}px;height:{height}px;"
            "overflow:hidden;background:transparent}"
            f"svg{{display:block;width:{width}px;height:{height}px}}"
            f"</style></head><body>{svg_text}</body></html>"
        )
        html_path.write_text(html, encoding="utf-8")

        env = {
            **os.environ,
            "HOME": str(td_path),
            "XDG_CONFIG_HOME": str(td_path / "cfg"),
            "XDG_CACHE_HOME": str(td_path / "cache"),
        }
        _run(
            [
                chromium,
                "--headless=new",
                "--no-sandbox",
                "--disable-gpu",
                "--disable-dev-shm-usage",
                "--disable-crash-reporter",
                "--hide-scrollbars",
                "--force-device-scale-factor=1",
                "--default-background-color=00000000",
                f"--user-data-dir={prof_dir}",
                f"--window-size={width},{height}",
                f"--screenshot={raw_png}",
                f"file://{html_path}",
            ],
            env=env,
        )
        # Normalize to stripped deterministic PNG32 with exact dimensions.
        _run(
            [
                "magick",
                str(raw_png),
                "-strip",
                "-define",
                "png:exclude-chunk=all",
                f"PNG32:{out_png}",
            ]
        )


def rasterize_base_layers(source_dir: Path, cache_dir: Path) -> tuple[Path, Path, Path]:
    """Rasterize 2x supersampled mark_color.png, mark_muted.png and wordmark.png."""
    source_dir = Path(source_dir)
    cache_dir = Path(cache_dir)
    cache_dir.mkdir(parents=True, exist_ok=True)

    logo_svg = source_dir / "logo-dark.svg"
    word_svg = source_dir / "wordmark-dark.svg"
    if not logo_svg.is_file() or not word_svg.is_file():
        raise FileNotFoundError(f"missing brand SVGs in {source_dir}")

    mark_color = cache_dir / "mark_color.png"
    mark_muted = cache_dir / "mark_muted.png"
    wordmark = cache_dir / "wordmark.png"

    mark_2x_w, mark_2x_h = MARK_W * 2, MARK_H * 2
    word_2x_w, word_2x_h = WORD_W * 2, WORD_H * 2

    if not mark_color.is_file():
        _rasterize_svg_chromium(logo_svg, mark_2x_w, mark_2x_h, mark_color)

    if not mark_muted.is_file():
        r, g, b = MARK_MUTED_RGB
        _run(
            [
                "magick",
                "-size",
                f"{mark_2x_w}x{mark_2x_h}",
                f"xc:rgb({r},{g},{b})",
                "(",
                str(mark_color),
                "-alpha",
                "extract",
                ")",
                "-alpha",
                "off",
                "-compose",
                "CopyOpacity",
                "-composite",
                "-strip",
                "-define",
                "png:exclude-chunk=all",
                f"PNG32:{mark_muted}",
            ]
        )

    if not wordmark.is_file():
        _rasterize_svg_chromium(word_svg, word_2x_w, word_2x_h, wordmark)

    return mark_color, mark_muted, wordmark


def _encode_png_rgba(width: int, height: int, rgba_rows: list[bytes]) -> bytes:
    """Encode raw RGBA scanlines into a stripped deterministic PNG32 byte stream."""

    def chunk(ctype: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(ctype + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + ctype + payload + struct.pack(">I", crc)

    raw = b"".join(b"\x00" + row for row in rgba_rows)
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    idat = zlib.compress(raw, level=9)
    return PNG_SIGNATURE + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def _write_solid_black_png(width: int, height: int, out_path: Path) -> None:
    row = bytes([0, 0, 0, 255]) * width
    out_path.write_bytes(_encode_png_rgba(width, height, [row] * height))


def _write_sheen_band_png(out_path: Path) -> tuple[int, int]:
    """Generate the diagonal sheen gradient matching SVG g-sheen (x1=0, y1=0, x2=1, y2=0.22)."""
    width = round(SHEEN_VB_W * MARK_SCALE_VIEWBOX)
    height = round(SHEEN_VB_H * MARK_SCALE_VIEWBOX)

    # Exact SVG gradient stops: (offset, r, g, b, alpha)
    stops = [
        (0.00, 255, 245, 242, 0.00),
        (0.32, 247, 222, 218, 0.15),
        (0.50, 255, 244, 241, 0.58),
        (0.68, 227, 124, 115, 0.20),
        (1.00, 255, 245, 242, 0.00),
    ]

    # Projection along vector (dx=1.0, dy=0.22) in objectBoundingBox coordinates.
    vx, vy = 1.0, 0.22
    v_len_sq = vx * vx + vy * vy

    rows: list[bytes] = []
    for y in range(height):
        yn = (y + 0.5) / height
        row = bytearray(width * 4)
        for x in range(width):
            xn = (x + 0.5) / width
            t = _clamp01((xn * vx + yn * vy) / v_len_sq)
            # Locate stop interval
            r = g = b = 0
            a = 0.0
            for idx in range(len(stops) - 1):
                t0, r0, g0, b0, a0 = stops[idx]
                t1, r1, g1, b1, a1 = stops[idx + 1]
                if t0 <= t <= t1:
                    f = (t - t0) / (t1 - t0) if t1 > t0 else 0.0
                    r = round(_lerp(r0, r1, f))
                    g = round(_lerp(g0, g1, f))
                    b = round(_lerp(b0, b1, f))
                    a = _lerp(a0, a1, f)
                    break
            off = x * 4
            row[off] = r
            row[off + 1] = g
            row[off + 2] = b
            row[off + 3] = round(a * 255.0)
        rows.append(bytes(row))

    out_path.write_bytes(_encode_png_rgba(width, height, rows))
    return width, height


def _trim_and_save_frame(full_frame: Path, out_png: Path) -> str:
    """Compute tight non-black bounding box inside 452x646, crop, strip and return trim.txt line."""
    # Check if frame has any non-black pixels.
    max_res = _run(["magick", str(full_frame), "-alpha", "off", "-format", "%[fx:maxima]", "info:"])
    if float(max_res.stdout.strip() or "0") <= 0.0:
        _write_solid_black_png(16, 16, out_png)
        return "16x16+0+0"

    trim_res = _run(
        ["magick", str(full_frame), "-fuzz", "0", "-trim", "-format", "%wx%h%X%Y", "info:"]
    )
    m = TRIM_LINE_RE.match(trim_res.stdout.strip())
    if not m:
        raise RuntimeError(f"unexpected trim output: {trim_res.stdout!r}")
    w, h, x, y = (int(m.group(i)) for i in range(1, 5))

    # Clamp minimum 16x16 and ensure strict containment in 452x646.
    w = min(CANVAS_W, max(16, w))
    h = min(CANVAS_H, max(16, h))
    x = max(0, min(x, CANVAS_W - w))
    y = max(0, min(y, CANVAS_H - h))

    _run(
        [
            "magick",
            str(full_frame),
            "-crop",
            f"{w}x{h}+{x}+{y}",
            "+repage",
            "-alpha",
            "opaque",
            "-strip",
            "-define",
            "png:exclude-chunk=all",
            f"PNG32:{out_png}",
        ]
    )
    return f"{w}x{h}+{x}+{y}"


def _prepare_1x_assets(
    mark_color_2x: Path, mark_muted_2x: Path, wordmark_2x: Path, work_dir: Path
) -> dict[str, Path]:
    """Precompute 1x layers, alpha mask, sheen band, resting full frame and trimmed resting frame."""
    mark_color_1x = work_dir / "mark_color_1x.png"
    mark_alpha_1x = work_dir / "mark_alpha_1x.png"
    wordmark_1x = work_dir / "wordmark_1x.png"
    sheen_band = work_dir / "sheen_band.png"
    rest_full = work_dir / "rest_full.png"
    rest_trimmed = work_dir / "rest_trimmed.png"
    black_16 = work_dir / "black_16.png"

    _run(
        [
            "magick",
            str(mark_color_2x),
            "-filter",
            "Lanczos",
            "-resize",
            f"{MARK_W}x{MARK_H}!",
            "-strip",
            "-define",
            "png:exclude-chunk=all",
            f"PNG32:{mark_color_1x}",
        ]
    )
    _run(
        [
            "magick",
            str(mark_color_1x),
            "-alpha",
            "extract",
            "-strip",
            "-define",
            "png:exclude-chunk=all",
            f"PNG:{mark_alpha_1x}",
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
            "-strip",
            "-define",
            "png:exclude-chunk=all",
            f"PNG32:{wordmark_1x}",
        ]
    )
    _write_sheen_band_png(sheen_band)
    _write_solid_black_png(16, 16, black_16)

    mark_x = MARK_CX - MARK_W // 2
    mark_y = MARK_CY - MARK_H // 2
    word_x = WORD_CX - WORD_W // 2
    word_y = WORD_CY - WORD_H // 2

    _run(
        [
            "magick",
            "-size",
            f"{CANVAS_W}x{CANVAS_H}",
            "xc:#000000",
            str(mark_color_1x),
            "-gravity",
            "NorthWest",
            "-geometry",
            f"+{mark_x}+{mark_y}",
            "-compose",
            "Over",
            "-composite",
            str(wordmark_1x),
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
            f"PNG32:{rest_full}",
        ]
    )
    rest_trim = _trim_and_save_frame(rest_full, rest_trimmed)
    (work_dir / "rest_trim.txt").write_text(rest_trim, encoding="ascii")

    return {
        "mark_color_2x": mark_color_2x,
        "mark_muted_2x": mark_muted_2x,
        "wordmark_2x": wordmark_2x,
        "mark_color_1x": mark_color_1x,
        "mark_alpha_1x": mark_alpha_1x,
        "wordmark_1x": wordmark_1x,
        "sheen_band": sheen_band,
        "rest_full": rest_full,
        "rest_trimmed": rest_trimmed,
        "black_16": black_16,
    }


def _render_single_frame(
    state: BootFrameState,
    assets: dict[str, Path],
    rest_trim: str,
    out_png: Path,
    scratch_dir: Path,
) -> str:
    """Render one composited, trimmed PNG frame for the given BootFrameState."""
    # Pure-black frame fast path
    if state.mark_opacity <= 1e-4 and state.word_opacity <= 1e-4:
        out_png.write_bytes(assets["black_16"].read_bytes())
        return "16x16+0+0"

    is_resting = (
        abs(state.mark_opacity - 1.0) <= 1e-4
        and abs(state.mark_scale - 1.0) <= 1e-4
        and abs(state.mark_ty) <= 1e-3
        and state.mark_blur <= 1e-3
        and abs(state.warm_mix - 1.0) <= 1e-4
        and abs(state.word_opacity - 1.0) <= 1e-4
        and abs(state.word_ty) <= 1e-3
        and abs(state.word_clip_frac - 1.0) <= 1e-4
    )

    # Pure resting frame fast path (no sheen)
    if is_resting and (state.sheen_opacity <= 1e-4 or state.sheen_x is None):
        out_png.write_bytes(assets["rest_trimmed"].read_bytes())
        return rest_trim

    full_frame = scratch_dir / f"{out_png.stem}_full.png"

    # Resting lockup + diagonal sheen masked strictly to mark alpha
    if is_resting and state.sheen_x is not None and state.sheen_opacity > 1e-4:
        return _render_sheen_frame(state, assets, out_png, scratch_dir)

    # Animated intro / shutdown frame
    cmd: list[str] = ["magick", "-size", f"{CANVAS_W}x{CANVAS_H}", "xc:#000000"]

    if state.mark_opacity > 1e-4:
        mw = max(1, round(MARK_W * state.mark_scale))
        mh = max(1, round(MARK_H * state.mark_scale))
        pad = math.ceil(state.mark_blur * 4.0) if state.mark_blur > 0.05 else 0
        bw = mw + 2 * pad
        bh = mh + 2 * pad
        mx = MARK_CX - bw // 2
        my = MARK_CY + round(state.mark_ty) - bh // 2
        m_geo = f"{mx:+d}{my:+d}"

        cmd.append("(")
        if state.warm_mix >= 0.9999:
            cmd.append(str(assets["mark_color_2x"]))
        elif state.warm_mix <= 0.0001:
            cmd.append(str(assets["mark_muted_2x"]))
        else:
            cmd.extend(
                [
                    str(assets["mark_muted_2x"]),
                    "(",
                    str(assets["mark_color_2x"]),
                    "-channel",
                    "A",
                    "-evaluate",
                    "Multiply",
                    f"{state.warm_mix:.6f}",
                    "+channel",
                    ")",
                    "-compose",
                    "Atop",
                    "-composite",
                    "-compose",
                    "Over",
                ]
            )
        cmd.extend(["-filter", "Lanczos", "-resize", f"{mw}x{mh}!"])
        if pad > 0:
            cmd.extend(
                [
                    "-bordercolor",
                    "none",
                    "-border",
                    str(pad),
                    "-channel",
                    "RGBA",
                    "-blur",
                    f"0x{state.mark_blur:.4f}",
                    "+channel",
                ]
            )
        if state.mark_opacity < 0.9999:
            cmd.extend(
                [
                    "-channel",
                    "A",
                    "-evaluate",
                    "Multiply",
                    f"{state.mark_opacity:.6f}",
                    "+channel",
                ]
            )
        cmd.extend(
            [
                ")",
                "-gravity",
                "NorthWest",
                "-geometry",
                m_geo,
                "-compose",
                "Over",
                "-composite",
            ]
        )

    visible_from = WORD_CLIP_BOTTOM - WORD_CLIP_H * state.word_clip_frac
    clip_top = max(0, round((visible_from - WORD_VB_Y) * WORD_H / WORD_VB_H))
    if state.word_opacity > 1e-4 and clip_top < WORD_H:
        wx = WORD_CX - WORD_W // 2
        wy = WORD_CY - WORD_H // 2 + round(state.word_ty) + clip_top
        w_geo = f"{wx:+d}{wy:+d}"

        cmd.extend(["(", str(assets["wordmark_1x"])])
        if clip_top > 0:
            cmd.extend(["-crop", f"{WORD_W}x{WORD_H - clip_top}+0+{clip_top}", "+repage"])
        if state.word_opacity < 0.9999:
            cmd.extend(
                [
                    "-channel",
                    "A",
                    "-evaluate",
                    "Multiply",
                    f"{state.word_opacity:.6f}",
                    "+channel",
                ]
            )
        cmd.extend(
            [
                ")",
                "-gravity",
                "NorthWest",
                "-geometry",
                w_geo,
                "-compose",
                "Over",
                "-composite",
            ]
        )

    cmd.extend(["-alpha", "opaque", f"PNG32:{full_frame}"])
    _run(cmd)
    return _trim_and_save_frame(full_frame, out_png)


def _render_sheen_frame(
    state: BootFrameState,
    assets: dict[str, Path],
    out_png: Path,
    scratch_dir: Path,
) -> str:
    """Render a resting lockup frame with the diagonal sheen masked strictly by mark alpha."""
    assert state.sheen_x is not None
    full_frame = scratch_dir / f"{out_png.stem}_full.png"
    mark_x = MARK_CX - MARK_W // 2
    mark_y = MARK_CY - MARK_H // 2
    sx = round(state.sheen_x * MARK_SCALE_VIEWBOX)
    sy = round(SHEEN_VB_Y * MARK_SCALE_VIEWBOX)
    sx_geo = f"{sx:+d}{sy:+d}"

    _run(
        [
            "magick",
            str(assets["rest_full"]),
            "(",
            "-size",
            f"{MARK_W}x{MARK_H}",
            "xc:none",
            "(",
            str(assets["sheen_band"]),
            "-channel",
            "A",
            "-evaluate",
            "Multiply",
            f"{state.sheen_opacity:.6f}",
            "+channel",
            ")",
            "-gravity",
            "NorthWest",
            "-geometry",
            sx_geo,
            "-compose",
            "Over",
            "-composite",
            str(assets["mark_color_1x"]),
            "-compose",
            "DstIn",
            "-composite",
            ")",
            "-gravity",
            "NorthWest",
            "-geometry",
            f"+{mark_x}+{mark_y}",
            "-compose",
            "Over",
            "-composite",
            "-alpha",
            "opaque",
            f"PNG32:{full_frame}",
        ]
    )
    return _trim_and_save_frame(full_frame, out_png)


def _render_part_frames(
    states: list[BootFrameState],
    assets: dict[str, Path],
    rest_trim: str,
    part_dir: Path,
    scratch_dir: Path,
) -> None:
    part_dir.mkdir(parents=True, exist_ok=True)
    scratch_dir.mkdir(parents=True, exist_ok=True)

    def render_idx(idx: int) -> tuple[int, str]:
        st = states[idx]
        out_png = part_dir / f"{idx:04d}.png"
        is_resting_sheen = (
            abs(st.mark_opacity - 1.0) <= 1e-4
            and abs(st.mark_scale - 1.0) <= 1e-4
            and abs(st.mark_ty) <= 1e-3
            and st.mark_blur <= 1e-3
            and abs(st.warm_mix - 1.0) <= 1e-4
            and abs(st.word_opacity - 1.0) <= 1e-4
            and abs(st.word_ty) <= 1e-3
            and abs(st.word_clip_frac - 1.0) <= 1e-4
            and st.sheen_x is not None
            and st.sheen_opacity > 1e-4
        )
        if is_resting_sheen:
            trim = _render_sheen_frame(st, assets, out_png, scratch_dir)
        else:
            trim = _render_single_frame(st, assets, rest_trim, out_png, scratch_dir)
        return idx, trim

    workers = max(1, min(os.cpu_count() or 4, 8))
    results: dict[int, str] = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
        futs = [pool.submit(render_idx, i) for i in range(len(states))]
        for fut in concurrent.futures.as_completed(futs):
            idx, trim = fut.result()
            results[idx] = trim

    trim_lines = [results[i] for i in range(len(states))]
    (part_dir / "trim.txt").write_text("\n".join(trim_lines) + "\n", encoding="ascii")


def build_deterministic_zip(stage_dir: Path, out_zip: Path) -> None:
    """Pack desc.txt and part* directories into a stored-only deterministic ZIP."""
    out_zip.parent.mkdir(parents=True, exist_ok=True)
    entries: list[tuple[str, Path]] = [("desc.txt", stage_dir / "desc.txt")]
    part_dirs = sorted(p for p in stage_dir.iterdir() if p.is_dir())
    for pdir in part_dirs:
        trim_file = pdir / "trim.txt"
        if trim_file.is_file():
            entries.append((f"{pdir.name}/trim.txt", trim_file))
        for png in sorted(pdir.glob("*.png")):
            entries.append((f"{pdir.name}/{png.name}", png))

    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_STORED) as zf:
        for arcname, path in entries:
            zi = zipfile.ZipInfo(filename=arcname, date_time=FIXED_ZIP_TIME)
            zi.compress_type = zipfile.ZIP_STORED
            zi.create_system = 3  # Unix
            zi.external_attr = 0o100644 << 16
            zi.extra = b""
            zf.writestr(zi, path.read_bytes())


def build_boot_archives(source_dir: Path, out_dir: Path, fps: int = 60) -> tuple[Path, Path]:
    """Generate deterministic bootanimation.zip and shutdownanimation.zip for fps in {60, 30}."""
    if fps not in (60, 30):
        raise ValueError(f"unsupported fps {fps}; expected 60 or 30")

    source_dir = Path(source_dir)
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    if fps == 60:
        n_boot_part0 = 50
        n_boot_part1 = 81
        pause_frames = 60
        fade_frames = 18
        n_shut_part0 = 42
    else:
        n_boot_part0 = 25
        n_boot_part1 = 41
        pause_frames = 30
        fade_frames = 9
        n_shut_part0 = 21

    with tempfile.TemporaryDirectory() as td:
        td_path = Path(td)
        cache_dir = td_path / "cache"
        work_dir = td_path / "work"
        work_dir.mkdir()

        mark_color_2x, mark_muted_2x, wordmark_2x = rasterize_base_layers(source_dir, cache_dir)
        assets = _prepare_1x_assets(mark_color_2x, mark_muted_2x, wordmark_2x, work_dir)
        rest_trim = (work_dir / "rest_trim.txt").read_text(encoding="ascii").strip()

        # Boot animation staging
        boot_stage = td_path / "boot_stage"
        boot_stage.mkdir()
        (boot_stage / "desc.txt").write_text(
            f"{CANVAS_W} {CANVAS_H} {fps}\n"
            "c 1 0 part0 #000000\n"
            f"f 0 {pause_frames} part1 {fade_frames} #000000\n",
            encoding="ascii",
        )
        boot_p0_states = [evaluate_boot_frame(i * (1000.0 / fps)) for i in range(n_boot_part0)]
        boot_p1_states = [
            evaluate_boot_frame(840.0 + (i / (n_boot_part1 - 1)) * 1350.0)
            for i in range(n_boot_part1)
        ]
        _render_part_frames(boot_p0_states, assets, rest_trim, boot_stage / "part0", td_path / "s_bp0")
        _render_part_frames(boot_p1_states, assets, rest_trim, boot_stage / "part1", td_path / "s_bp1")

        boot_zip = out_dir / "bootanimation.zip"
        build_deterministic_zip(boot_stage, boot_zip)

        # Shutdown animation staging
        shut_stage = td_path / "shut_stage"
        shut_stage.mkdir()
        (shut_stage / "desc.txt").write_text(
            f"{CANVAS_W} {CANVAS_H} {fps}\n"
            "p 1 0 part0 #000000\n"
            f"p 0 {pause_frames} part1 #000000\n",
            encoding="ascii",
        )
        shut_p0_states = [
            evaluate_shutdown_frame((i / (n_shut_part0 - 1)) * 700.0)
            for i in range(n_shut_part0)
        ]
        _render_part_frames(shut_p0_states, assets, rest_trim, shut_stage / "part0", td_path / "s_sp0")

        # Shutdown part1: single 16x16 #000000 dark hold frame
        shut_p1 = shut_stage / "part1"
        shut_p1.mkdir()
        (shut_p1 / "0000.png").write_bytes(assets["black_16"].read_bytes())
        (shut_p1 / "trim.txt").write_text("16x16+0+0\n", encoding="ascii")

        shut_zip = out_dir / "shutdownanimation.zip"
        build_deterministic_zip(shut_stage, shut_zip)

    return boot_zip, shut_zip


def _png_dimensions(data: bytes) -> tuple[int, int]:
    if len(data) < 24 or data[:8] != PNG_SIGNATURE or data[12:16] != b"IHDR":
        raise ValueError("invalid PNG header")
    return struct.unpack(">II", data[16:24])


def verify_archive_structure(
    zip_path: Path, expected_parts: dict[str, int], canvas: tuple[int, int] = (CANVAS_W, CANVAS_H)
) -> dict[str, dict[str, int]]:
    """Verify BootAnimation.cpp invariants: ZIP_STORED, desc.txt, trim.txt count/order/IHDR/bounds."""
    cw, ch = canvas
    stats: dict[str, dict[str, int]] = {}

    with zipfile.ZipFile(zip_path, "r") as zf:
        infos = zf.infolist()
        for info in infos:
            if info.compress_type != zipfile.ZIP_STORED:
                raise ValueError(f"entry {info.filename} is not ZIP_STORED (got {info.compress_type})")

        names = set(zf.namelist())
        if "desc.txt" not in names:
            raise ValueError("missing desc.txt")
        first_line = zf.read("desc.txt").decode("ascii").splitlines()[0]
        parts_hdr = first_line.split()
        if len(parts_hdr) < 3 or int(parts_hdr[0]) != cw or int(parts_hdr[1]) != ch:
            raise ValueError(f"desc.txt header {first_line!r} does not match canvas {cw}x{ch}")

        for part_name, expected_count in expected_parts.items():
            pngs = sorted(
                n for n in names if n.startswith(f"{part_name}/") and n.endswith(".png")
            )
            if len(pngs) != expected_count:
                raise ValueError(
                    f"{part_name}: expected {expected_count} PNG frames, found {len(pngs)}"
                )
            trim_name = f"{part_name}/trim.txt"
            if trim_name not in names:
                raise ValueError(f"missing {trim_name}")
            trim_lines = zf.read(trim_name).decode("ascii").splitlines()
            if len(trim_lines) != len(pngs):
                raise ValueError(
                    f"{trim_name}: line count {len(trim_lines)} != PNG count {len(pngs)}"
                )

            gpu_total = 0
            gpu_max = 0
            for png_name, line in zip(pngs, trim_lines):
                m = TRIM_LINE_RE.match(line)
                if not m:
                    raise ValueError(f"{trim_name}: malformed line {line!r}")
                tw, th, tx, ty = (int(m.group(i)) for i in range(1, 5))
                pw, ph = _png_dimensions(zf.read(png_name))
                if (tw, th) != (pw, ph):
                    raise ValueError(
                        f"{png_name}: trim.txt dimension {tw}x{th} does not match PNG IHDR {pw}x{ph}"
                    )
                if tx < 0 or ty < 0 or tx + tw > cw or ty + th > ch:
                    raise ValueError(
                        f"{png_name}: trim box {tw}x{th}+{tx}+{ty} exceeds canvas bounds {cw}x{ch}"
                    )
                frame_bytes = pw * ph * 4
                gpu_total += frame_bytes
                if frame_bytes > gpu_max:
                    gpu_max = frame_bytes

            stats[part_name] = {
                "frames": len(pngs),
                "gpu_bytes_total": gpu_total,
                "gpu_bytes_max_frame": gpu_max,
            }

    return stats


def simulate_bootanimation_frame(
    zip_path: Path, part: str, frame_idx: int, display_size: tuple[int, int]
) -> bytes:
    """Simulate BootAnimation.cpp:1600-1623 composition (including GL y-flip) onto display_size."""
    display_w, display_h = display_size
    with zipfile.ZipFile(zip_path, "r") as zf:
        desc_hdr = zf.read("desc.txt").decode("ascii").splitlines()[0].split()
        anim_w, anim_h = int(desc_hdr[0]), int(desc_hdr[1])

        trim_lines = zf.read(f"{part}/trim.txt").decode("ascii").splitlines()
        if frame_idx < 0 or frame_idx >= len(trim_lines):
            raise IndexError(f"frame_idx {frame_idx} out of range for {part} ({len(trim_lines)} frames)")
        m = TRIM_LINE_RE.match(trim_lines[frame_idx])
        if not m:
            raise ValueError(f"malformed trim.txt line: {trim_lines[frame_idx]!r}")
        trim_w, trim_h, trim_x, trim_y = (int(m.group(i)) for i in range(1, 5))

        pngs = sorted(
            n for n in zf.namelist() if n.startswith(f"{part}/") and n.endswith(".png")
        )
        frame_bytes = zf.read(pngs[frame_idx])
        pw, ph = _png_dimensions(frame_bytes)
        if (pw, ph) != (trim_w, trim_h):
            raise ValueError(f"trim.txt {trim_w}x{trim_h} != PNG {pw}x{ph}")

    # Exact BootAnimation.cpp:1600-1623 placement math:
    #   animationX = (display.width - animation.width) / 2
    #   animationY = (display.height - animation.height) / 2
    #   xc = animationX + frame.trimX
    #   yc = animationY + frame.trimY
    #   GL bottom-left origin y: gl_y = display.height - (yc + frame.trimHeight)
    animation_x = (display_w - anim_w) // 2
    animation_y = (display_h - anim_h) // 2
    xc = animation_x + trim_x
    yc = animation_y + trim_y
    gl_bottom_y = display_h - (yc + trim_h)
    if gl_bottom_y < 0 or gl_bottom_y + trim_h > display_h or xc < 0 or xc + trim_w > display_w:
        raise ValueError(
            f"frame out of display bounds {display_w}x{display_h}: xc={xc}, yc={yc}, gl_y={gl_bottom_y}"
        )
    # Convert GL y-up bottom edge back to top-down screen y for PNG output.
    screen_top_y = display_h - (gl_bottom_y + trim_h)

    with tempfile.TemporaryDirectory() as td:
        td_path = Path(td)
        frame_path = td_path / "frame.png"
        out_path = td_path / "screen.png"
        frame_path.write_bytes(frame_bytes)
        _run(
            [
                "magick",
                "-size",
                f"{display_w}x{display_h}",
                "xc:#000000",
                str(frame_path),
                "-gravity",
                "NorthWest",
                "-geometry",
                f"+{xc}+{screen_top_y}",
                "-compose",
                "Over",
                "-composite",
                "-alpha",
                "opaque",
                "-strip",
                "-define",
                "png:exclude-chunk=all",
                f"PNG32:{out_path}",
            ]
        )
        return out_path.read_bytes()


def _sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Build deterministic Ink Press A1 boot archives.")
    parser.add_argument("--source", type=Path, required=True, help="Directory holding logo-dark.svg and wordmark-dark.svg")
    parser.add_argument("--out", type=Path, required=True, help="Output directory for bootanimation.zip and shutdownanimation.zip")
    parser.add_argument("--fps", type=int, default=60, choices=(60, 30), help="Animation framerate (default: 60)")
    args = parser.parse_args(argv)

    boot_zip, shut_zip = build_boot_archives(args.source, args.out, fps=args.fps)
    for zp in (boot_zip, shut_zip):
        print(f"{_sha256(zp)}  {zp.name} ({zp.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
