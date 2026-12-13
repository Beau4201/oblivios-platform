#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Verify byte-for-byte parity for Tripwire duplicated sources:
1. The 5 pure core Java files in system-server/src/ vs Patch 0002.
2. The 6 AIDL files in privacy/exit/app/src/com/android/internal/tripwire/ vs Patch 0001.
"""
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "system-server" / "src" / "com" / "android" / "server" / "tripwire"
EXIT_AIDL = ROOT.parent / "exit" / "app" / "src" / "com" / "android" / "internal" / "tripwire"
PATCH_0001 = ROOT / "patches" / "frameworks-base" / "0001-tripwire-add-Binder-interface-permissions-and-EventL.patch"
PATCH_0002 = ROOT / "patches" / "frameworks-base" / "0002-tripwire-add-TripwireService-TripwireInternal-and-Sy.patch"

CORE_FILES = (
    "SurfaceCatalog.java",
    "SessionCoalescer.java",
    "DecoyPolicy.java",
    "TripwireStore.java",
    "HistoryCodec.java",
    "PendingWipes.java",
)

AIDL_FILES = (
    "ITripwireService.aidl",
    "TripwireAppDetail.aidl",
    "TripwireAppSummary.aidl",
    "TripwireChannelRecord.aidl",
    "TripwireDecoyConfig.aidl",
    "TripwireSettings.aidl",
)


def extract_added_file(patch_text, rel_path):
    marker = f"diff --git a/{rel_path} b/{rel_path}\n"
    idx = patch_text.find(marker)
    if idx < 0:
        return None
    next_diff = patch_text.find("\ndiff --git ", idx + len(marker))
    hunk = patch_text[idx:next_diff if next_diff >= 0 else len(patch_text)]
    lines = []
    in_body = False
    for line in hunk.splitlines():
        if line.startswith("@@ "):
            in_body = True
            continue
        if not in_body:
            continue
        if line.startswith("+"):
            lines.append(line[1:])
        elif line.startswith("-- "):
            break
    return "\n".join(lines) + "\n"


def main():
    mismatches = []

    p2_text = PATCH_0002.read_text(encoding="utf-8")
    for name in CORE_FILES:
        patched = extract_added_file(p2_text, f"services/core/java/com/android/server/tripwire/{name}")
        if patched is None:
            mismatches.append(f"{name}: missing from {PATCH_0002.name}")
            continue
        src_content = (SRC / name).read_text(encoding="utf-8")
        if patched != src_content:
            mismatches.append(f"{name}: differs between {PATCH_0002.name} and system-server/src")

    p1_text = PATCH_0001.read_text(encoding="utf-8")
    for name in AIDL_FILES:
        patched = extract_added_file(p1_text, f"core/java/com/android/internal/tripwire/{name}")
        if patched is None:
            mismatches.append(f"{name}: missing from {PATCH_0001.name}")
            continue
        exit_content = (EXIT_AIDL / name).read_text(encoding="utf-8")
        if patched != exit_content:
            mismatches.append(f"{name}: differs between {PATCH_0001.name} and privacy/exit/app/src")

    if mismatches:
        for m in mismatches:
            print("FAIL:", m)
        sys.exit(1)
    print(f"check-copies: OK ({len(CORE_FILES)} core files + {len(AIDL_FILES)} ExitApp AIDL files match byte-for-byte)")


if __name__ == "__main__":
    main()
