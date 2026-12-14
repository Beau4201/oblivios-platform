#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Unit, archive, reproducibility and mutation tests for the Ink Press A1 boot generator."""

import hashlib
import shutil
import struct
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

BOOT_ROOT = Path(__file__).resolve().parents[1]
TOOLS_DIR = BOOT_ROOT / "tools"
SOURCE_DIR = BOOT_ROOT / "source"
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from generate_fallback_assets import generate_fallback_pngs  # noqa: E402
from render_ink_press import (  # noqa: E402
    BootFrameState,
    build_boot_archives,
    cubic_bezier,
    evaluate_boot_frame,
    evaluate_shutdown_frame,
    simulate_bootanimation_frame,
    verify_archive_structure,
)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def png_chunk_types(data: bytes) -> list[bytes]:
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    pos = 8
    chunks: list[bytes] = []
    while pos + 8 <= len(data):
        length = struct.unpack(">I", data[pos : pos + 4])[0]
        ctype = data[pos + 4 : pos + 8]
        chunks.append(ctype)
        pos += 12 + length
    return chunks


class TestRenderInkPress(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls._tmp = tempfile.TemporaryDirectory()
        cls.run1_dir = Path(cls._tmp.name) / "run1"
        cls.boot_zip, cls.shut_zip = build_boot_archives(SOURCE_DIR, cls.run1_dir, fps=60)

    @classmethod
    def tearDownClass(cls) -> None:
        cls._tmp.cleanup()

    def test_cubic_bezier_endpoints_and_monotonicity(self) -> None:
        ease_out = cubic_bezier(0.23, 1.0, 0.32, 1.0)
        ease_in_out = cubic_bezier(0.77, 0.0, 0.175, 1.0)
        for fn in (ease_out, ease_in_out):
            self.assertEqual(fn(-0.1), 0.0)
            self.assertEqual(fn(0.0), 0.0)
            self.assertEqual(fn(1.0), 1.0)
            self.assertEqual(fn(1.2), 1.0)
            vals = [fn(i / 20.0) for i in range(21)]
            self.assertEqual(vals, sorted(vals))
        self.assertGreater(ease_out(0.25), 0.6)
        # Quartic ease-in-out (0.77, 0, 0.175, 1): slow start/end, asymmetric midpoint ~0.596
        self.assertLess(ease_in_out(0.1), 0.05)
        self.assertGreater(ease_in_out(0.9), 0.95)
        self.assertAlmostEqual(ease_in_out(0.5), 0.596, delta=0.005)

    def test_boot_timeline_key_moments(self) -> None:
        # Pre-beat (0..80ms): completely dark
        s0 = evaluate_boot_frame(0.0)
        self.assertIsInstance(s0, BootFrameState)
        self.assertEqual((s0.mark_opacity, s0.word_opacity), (0.0, 0.0))
        self.assertEqual(s0.sheen_opacity, 0.0)
        self.assertIsNone(s0.sheen_x)

        # Mark starts at 80ms from scale 0.95, ty 16, blur 6.0 (never scale 0)
        s80 = evaluate_boot_frame(80.0)
        self.assertAlmostEqual(s80.mark_scale, 0.95, places=4)
        self.assertAlmostEqual(s80.mark_ty, 16.0, places=4)
        self.assertAlmostEqual(s80.mark_blur, 6.0, places=4)

        # Mid-intro (400ms): mark and wordmark overlapping, never stalled
        s400 = evaluate_boot_frame(400.0)
        self.assertTrue(0.5 < s400.mark_opacity < 1.0)
        self.assertTrue(0.3 < s400.word_opacity < 1.0)
        self.assertTrue(0.95 < s400.mark_scale < 1.0)
        self.assertTrue(0.0 < s400.mark_blur < 6.0)
        self.assertTrue(0.0 < s400.warm_mix < 1.0)
        self.assertTrue(0.0 < s400.word_clip_frac < 1.0)

        # Settle (800ms): full resting lockup, no sheen yet
        s800 = evaluate_boot_frame(800.0)
        self.assertEqual((s800.mark_opacity, s800.word_opacity, s800.sheen_opacity), (1.0, 1.0, 0.0))
        self.assertEqual((s800.mark_scale, s800.mark_ty, s800.mark_blur, s800.warm_mix), (1.0, 0.0, 0.0, 1.0))
        self.assertEqual((s800.word_ty, s800.word_clip_frac), (0.0, 1.0))
        self.assertIsNone(s800.sheen_x)

        # Peak sheen (840 + 675 = 1515ms): sheen active across mark
        s1515 = evaluate_boot_frame(1515.0)
        self.assertGreater(s1515.sheen_opacity, 0.95)
        self.assertIsNotNone(s1515.sheen_x)

        # Silent pause (840 + 1500 = 2340ms): sheen inactive
        s2340 = evaluate_boot_frame(2340.0)
        self.assertEqual(s2340.sheen_opacity, 0.0)
        self.assertIsNone(s2340.sheen_x)

    def test_shutdown_timeline_key_moments(self) -> None:
        # Anchored hold (150ms): visible; reverse exit (440ms): cooling and blurring; end (700ms): 0
        s150 = evaluate_shutdown_frame(150.0)
        self.assertEqual(s150.mark_opacity, 1.0)
        self.assertEqual(s150.word_opacity, 1.0)
        self.assertEqual(s150.sheen_opacity, 0.0)

        mid = evaluate_shutdown_frame(440.0)
        self.assertTrue(0.965 < mid.mark_scale < 1.0)
        self.assertGreater(mid.mark_blur, 0.0)
        self.assertTrue(0.35 < mid.warm_mix < 1.0)
        self.assertLess(mid.word_opacity, mid.mark_opacity)

        end = evaluate_shutdown_frame(700.0)
        self.assertEqual(end.mark_opacity, 0.0)
        self.assertEqual(end.word_opacity, 0.0)

    def test_zip_stored_only_and_deterministic(self) -> None:
        for zp in (self.boot_zip, self.shut_zip):
            with zipfile.ZipFile(zp, "r") as zf:
                infos = zf.infolist()
                self.assertTrue(all(i.compress_type == zipfile.ZIP_STORED for i in infos))
                self.assertTrue(all(i.date_time == (1980, 1, 1, 0, 0, 0) for i in infos))
                self.assertTrue(all(i.extra == b"" for i in infos))
                # Verify no PNG carries tIME or text timestamp metadata
                for info in infos:
                    if info.filename.endswith(".png"):
                        chunks = png_chunk_types(zf.read(info.filename))
                        self.assertNotIn(b"tIME", chunks)
                        self.assertNotIn(b"tEXt", chunks)
                        self.assertNotIn(b"iTXt", chunks)

        with zipfile.ZipFile(self.boot_zip) as zf:
            self.assertEqual(
                zf.read("desc.txt").decode("ascii"),
                "452 646 60\nc 1 0 part0 #000000\nf 0 60 part1 18 #000000\n",
            )
        with zipfile.ZipFile(self.shut_zip) as zf:
            self.assertEqual(
                zf.read("desc.txt").decode("ascii"),
                "452 646 60\np 1 0 part0 #000000\np 0 60 part1 #000000\n",
            )

    def test_trim_txt_matches_every_frame_and_bounds(self) -> None:
        boot_stats = verify_archive_structure(
            self.boot_zip, expected_parts={"part0": 50, "part1": 81}, canvas=(452, 646)
        )
        shut_stats = verify_archive_structure(
            self.shut_zip, expected_parts={"part0": 42, "part1": 1}, canvas=(452, 646)
        )
        # ADR-450 spec GPU budget: part1 loop <= 63 MB RGBA8888, part0 single slot <= 0.8 MB
        self.assertLessEqual(boot_stats["part1"]["gpu_bytes_total"], 63 * 1024 * 1024)
        self.assertLessEqual(boot_stats["part0"]["gpu_bytes_max_frame"], 800_000)
        self.assertLessEqual(shut_stats["part0"]["gpu_bytes_max_frame"], 800_000)
        self.assertEqual(shut_stats["part1"]["gpu_bytes_total"], 16 * 16 * 4)

    def test_reproducible_two_runs_identical_sha256(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            b2, s2 = build_boot_archives(SOURCE_DIR, Path(td) / "run2", fps=60)
            self.assertEqual(sha256_file(self.boot_zip), sha256_file(b2))
            self.assertEqual(sha256_file(self.shut_zip), sha256_file(s2))

    def test_fps_30_fallback_produces_valid_half_rate_archives(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            boot_zip, shut_zip = build_boot_archives(SOURCE_DIR, Path(td), fps=30)
            boot_stats = verify_archive_structure(
                boot_zip, expected_parts={"part0": 25, "part1": 41}, canvas=(452, 646)
            )
            verify_archive_structure(
                shut_zip, expected_parts={"part0": 21, "part1": 1}, canvas=(452, 646)
            )
            self.assertLessEqual(boot_stats["part1"]["gpu_bytes_total"], 33 * 1024 * 1024)
            with zipfile.ZipFile(boot_zip) as zf:
                self.assertEqual(
                    zf.read("desc.txt").decode("ascii"),
                    "452 646 30\nc 1 0 part0 #000000\nf 0 30 part1 9 #000000\n",
                )
            with zipfile.ZipFile(shut_zip) as zf:
                self.assertEqual(
                    zf.read("desc.txt").decode("ascii"),
                    "452 646 30\np 1 0 part0 #000000\np 0 30 part1 #000000\n",
                )

    def test_mid_intro_and_shutdown_frames_render_visible_mark(self) -> None:
        # Regression check: blended+blurred mark (0 < warm_mix < 1 and mark_blur > 0) must remain visible.
        import subprocess

        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            for zp, part, idx in ((self.boot_zip, "part0", 18), (self.shut_zip, "part0", 15)):
                with zipfile.ZipFile(zp, "r") as zf:
                    trim = zf.read(f"{part}/trim.txt").decode("ascii").splitlines()[idx]
                    dims, rest = trim.split("+", 1)
                    tx, ty = (int(v) for v in rest.split("+"))
                    frame_png = td_path / f"{part}_{idx}.png"
                    frame_png.write_bytes(zf.read(f"{part}/{idx:04d}.png"))
                # Mark region sits in y=0..275 of canvas; trim box must reach into the mark region.
                self.assertLess(ty, 100, f"{zp.name} {part}/{idx:04d} missing mark (trim={trim})")
                res = subprocess.run(
                    ["magick", str(frame_png), "-crop", "452x260+0+0", "+repage", "-alpha", "off", "-format", "%[fx:maxima]", "info:"],
                    capture_output=True,
                    text=True,
                    check=True,
                )
                self.assertGreater(float(res.stdout.strip()), 0.2, f"{zp.name} {part}/{idx:04d} mark is dark")

    def test_wordmark_reveals_from_the_baseline_up(self) -> None:
        # The approved reference (bootscreen-2026-12-14.html) keeps the clip rect's bottom fixed and moves its top up.
        import subprocess

        idx = next(i for i in range(50) if 0.4 <= evaluate_boot_frame(i * 1000.0 / 60).word_clip_frac <= 0.7)
        with tempfile.TemporaryDirectory() as td:
            screen = Path(td) / "screen.png"
            screen.write_bytes(simulate_bootanimation_frame(self.boot_zip, "part0", idx, (452, 646)))
            # Wordmark band: resting rows 352..425, up to 12 px lower while it rises.
            box = subprocess.run(
                ["magick", str(screen), "-crop", "312x90+70+350", "+repage", "-alpha", "off",
                 "-threshold", "10%", "-format", "%@", "info:"],
                capture_output=True, text=True, check=True,
            ).stdout.strip()
        size, _x, y = box.split("+")
        top, height = int(y), int(size.split("x")[1])
        self.assertGreater(top, 25, f"top of the wordmark is visible first (frame {idx}, box {box})")
        self.assertGreater(top + height, 60, f"baseline is not visible (frame {idx}, box {box})")

    def test_mutations_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)

            # Mutation 1: deflate one entry -> must fail
            m1 = td_path / "m_deflated.zip"
            with zipfile.ZipFile(self.boot_zip, "r") as src, zipfile.ZipFile(m1, "w") as dst:
                for info in src.infolist():
                    data = src.read(info.filename)
                    zi = zipfile.ZipInfo(info.filename, date_time=(1980, 1, 1, 0, 0, 0))
                    zi.compress_type = (
                        zipfile.ZIP_DEFLATED if info.filename == "part0/0000.png" else zipfile.ZIP_STORED
                    )
                    dst.writestr(zi, data)
            with self.assertRaisesRegex(ValueError, "ZIP_STORED"):
                verify_archive_structure(m1, expected_parts={"part0": 50, "part1": 81}, canvas=(452, 646))

            # Mutation 2: drop one trim.txt line -> must fail
            m2 = td_path / "m_short_trim.zip"
            with zipfile.ZipFile(self.boot_zip, "r") as src, zipfile.ZipFile(m2, "w") as dst:
                for info in src.infolist():
                    data = src.read(info.filename)
                    if info.filename == "part0/trim.txt":
                        lines = data.decode("ascii").splitlines()[:-1]
                        data = ("\n".join(lines) + "\n").encode("ascii")
                    zi = zipfile.ZipInfo(info.filename, date_time=(1980, 1, 1, 0, 0, 0))
                    zi.compress_type = zipfile.ZIP_STORED
                    dst.writestr(zi, data)
            with self.assertRaisesRegex(ValueError, "trim.txt"):
                verify_archive_structure(m2, expected_parts={"part0": 50, "part1": 81}, canvas=(452, 646))

            # Mutation 3: shift trimY past canvas height 646 -> must fail
            m3 = td_path / "m_oob_trim.zip"
            with zipfile.ZipFile(self.boot_zip, "r") as src, zipfile.ZipFile(m3, "w") as dst:
                for info in src.infolist():
                    data = src.read(info.filename)
                    if info.filename == "part1/trim.txt":
                        lines = data.decode("ascii").splitlines()
                        first = lines[0]
                        dims, rest = first.split("+", 1)
                        x_str, _y_str = rest.split("+", 1)
                        lines[0] = f"{dims}+{x_str}+640"
                        data = ("\n".join(lines) + "\n").encode("ascii")
                    zi = zipfile.ZipInfo(info.filename, date_time=(1980, 1, 1, 0, 0, 0))
                    zi.compress_type = zipfile.ZIP_STORED
                    dst.writestr(zi, data)
            with self.assertRaisesRegex(ValueError, "bounds"):
                verify_archive_structure(m3, expected_parts={"part0": 50, "part1": 81}, canvas=(452, 646))

            # Mutation 4: copy archive and corrupt PNG IHDR mismatch vs trim.txt -> must fail
            m4 = td_path / "m_dim_mismatch.zip"
            with zipfile.ZipFile(self.boot_zip, "r") as src, zipfile.ZipFile(m4, "w") as dst:
                for info in src.infolist():
                    data = src.read(info.filename)
                    if info.filename == "part0/trim.txt":
                        lines = data.decode("ascii").splitlines()
                        # Change 16x16+... to 15x16+...
                        dims, rest = lines[0].split("+", 1)
                        w_s, h_s = dims.split("x")
                        lines[0] = f"{max(1, int(w_s) - 1)}x{h_s}+{rest}"
                        data = ("\n".join(lines) + "\n").encode("ascii")
                    zi = zipfile.ZipInfo(info.filename, date_time=(1980, 1, 1, 0, 0, 0))
                    zi.compress_type = zipfile.ZIP_STORED
                    dst.writestr(zi, data)
            with self.assertRaisesRegex(ValueError, "dimension|match"):
                verify_archive_structure(m4, expected_parts={"part0": 50, "part1": 81}, canvas=(452, 646))


    def test_renderer_composition_matches_spec_geometry(self) -> None:
        import subprocess

        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)

            # Simulate BootAnimation.cpp:1600-1623 on lynx (1080x2400)
            lynx_rest = td_path / "lynx_rest.png"
            lynx_rest.write_bytes(
                simulate_bootanimation_frame(self.boot_zip, "part0", 49, (1080, 2400))
            )
            lynx_sheen = td_path / "lynx_sheen.png"
            lynx_sheen.write_bytes(
                simulate_bootanimation_frame(self.boot_zip, "part1", 40, (1080, 2400))
            )
            lynx_loop_rest = td_path / "lynx_loop_rest.png"
            lynx_loop_rest.write_bytes(
                simulate_bootanimation_frame(self.boot_zip, "part1", 80, (1080, 2400))
            )

            # Top and bottom rows must be pure #000000
            for crop in ("1080x1+0+0", "1080x1+0+2399"):
                val = subprocess.run(
                    ["magick", str(lynx_rest), "-crop", crop, "+repage", "-alpha", "off", "-format", "%[fx:maxima]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
                self.assertEqual(float(val), 0.0, f"non-black border in {crop}")

            # Brick-red mark pixel present near server tower (x=500..580, y=975..1055)
            brick_frac = float(
                subprocess.run(
                    [
                        "magick", str(lynx_rest), "-crop", "80x80+500+975", "+repage",
                        "-fx", "(u.r>0.70 && u.g<0.50 && u.b<0.45) ? 1 : 0",
                        "-format", "%[fx:mean]", "info:",
                    ],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertGreater(brick_frac, 0.05, f"brick-red server tower missing (frac={brick_frac})")

            # Off-white #F2EDED pixel present in wordmark band (x=390..690, y=1235..1295)
            word_frac = float(
                subprocess.run(
                    [
                        "magick", str(lynx_rest), "-crop", "300x60+390+1235", "+repage",
                        "-fx", "(u.r>0.85 && u.g>0.85 && u.b>0.85) ? 1 : 0",
                        "-format", "%[fx:mean]", "info:",
                    ],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertGreater(word_frac, 0.05, f"off-white wordmark missing (frac={word_frac})")

            # Peak sheen frame (part1 idx 40) must have higher max luminance inside mark than rest frame (part1 idx 80)
            sheen_max = float(
                subprocess.run(
                    ["magick", str(lynx_sheen), "-crop", "448x271+316+879", "+repage", "-alpha", "off", "-colorspace", "Gray", "-format", "%[fx:maxima]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            rest_max = float(
                subprocess.run(
                    ["magick", str(lynx_loop_rest), "-crop", "448x271+316+879", "+repage", "-alpha", "off", "-colorspace", "Gray", "-format", "%[fx:maxima]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertGreater(sheen_max, rest_max + 0.1, f"sheen not brighter: {sheen_max} vs {rest_max}")

            # Stallion (1080x2424): features shift by +12 px with #000000 top/bottom borders
            stallion_rest = td_path / "stallion_rest.png"
            stallion_rest.write_bytes(
                simulate_bootanimation_frame(self.boot_zip, "part0", 49, (1080, 2424))
            )
            for crop in ("1080x12+0+0", "1080x12+0+2412"):
                val = subprocess.run(
                    ["magick", str(stallion_rest), "-crop", crop, "+repage", "-alpha", "off", "-format", "%[fx:maxima]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
                self.assertEqual(float(val), 0.0, f"stallion non-black border in {crop}")
            stallion_word_frac = float(
                subprocess.run(
                    [
                        "magick", str(stallion_rest), "-crop", "300x60+390+1247", "+repage",
                        "-fx", "(u.r>0.85 && u.g>0.85 && u.b>0.85) ? 1 : 0",
                        "-format", "%[fx:mean]", "info:",
                    ],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertGreater(stallion_word_frac, 0.05, "stallion wordmark not shifted +12px")

    def test_fallback_assets_contain_oblivios_and_no_lighthouse(self) -> None:
        import subprocess

        with tempfile.TemporaryDirectory() as td:
            mask_png, shine_png = generate_fallback_pngs(SOURCE_DIR, Path(td))
            mask_data = mask_png.read_bytes()
            shine_data = shine_png.read_bytes()

            # Dimensions: 452x428 mask, 16x16 shine
            self.assertEqual(struct.unpack(">II", mask_data[16:24]), (452, 428))
            self.assertEqual(struct.unpack(">II", shine_data[16:24]), (16, 16))
            # No timestamp chunks
            for data in (mask_data, shine_data):
                chunks = png_chunk_types(data)
                self.assertNotIn(b"tIME", chunks)
                self.assertNotIn(b"tEXt", chunks)

            # Pure #000000 opaque corners, zero transparent loading-bar window (min alpha == 1.0)
            min_alpha = float(
                subprocess.run(
                    ["magick", str(mask_png), "-format", "%[fx:minima.a]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertEqual(min_alpha, 1.0, "fallback mask must be completely opaque (no transparent cutout)")
            for cx, cy in ((0, 0), (451, 0), (0, 427), (451, 427)):
                px = subprocess.run(
                    ["magick", str(mask_png), "-format", f"%[hex:p{{{cx},{cy}}}]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
                self.assertEqual(px.upper(), "000000FF", f"corner ({cx},{cy}) is {px}")

            # Brick-red mark present, #F2EDED wordmark present, zero mint #4FD1B0 lighthouse pixels
            brick = float(
                subprocess.run(
                    ["magick", str(mask_png), "-crop", "120x120+166+78", "+repage", "-fx", "(u.r>0.70 && u.g<0.50 && u.b<0.45) ? 1 : 0", "-format", "%[fx:mean]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertGreater(brick, 0.05)
            word = float(
                subprocess.run(
                    ["magick", str(mask_png), "-crop", "312x73+70+352", "+repage", "-fx", "(u.r>0.85 && u.g>0.85 && u.b>0.85) ? 1 : 0", "-format", "%[fx:mean]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertGreater(word, 0.05)
            mint = float(
                subprocess.run(
                    ["magick", str(mask_png), "-fx", "(u.g>0.55 && u.r<0.40 && u.b>0.50) ? 1 : 0", "-format", "%[fx:mean]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertEqual(mint, 0.0, "old SovereignOS mint lighthouse pixels found")

            # Shine is 16x16 pure #000000 opaque
            shine_max = float(
                subprocess.run(
                    ["magick", str(shine_png), "-alpha", "off", "-format", "%[fx:maxima]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            shine_alpha = float(
                subprocess.run(
                    ["magick", str(shine_png), "-format", "%[fx:minima.a]", "info:"],
                    capture_output=True, text=True, check=True,
                ).stdout.strip()
            )
            self.assertEqual(shine_max, 0.0)
            self.assertEqual(shine_alpha, 1.0)


if __name__ == "__main__":
    unittest.main()
