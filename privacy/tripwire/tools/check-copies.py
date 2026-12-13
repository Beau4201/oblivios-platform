#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Verify that the Tripwire pure core files inside Patch 0002 match privacy/tripwire/system-server/src/."""
import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "system-server" / "src" / "com" / "android" / "server" / "tripwire"
PATCH = ROOT / "patches" / "frameworks-base" / "0002-tripwire-add-TripwireService-TripwireInternal-and-Sy.patch"
CORE_FILES = (
    "SurfaceCatalog.java",
    "SessionCoalescer.java",
    "DecoyPolicy.java",
    "TripwireStore.java",
    "HistoryCodec.java",
)

def main():
    text = PATCH.read_text(encoding="utf-8")
    mismatches = []
    for name in CORE_FILES:
        marker = f"diff --git a/services/core/java/com/android/server/tripwire/{name} b/services/core/java/com/android/server/tripwire/{name}\n"
        idx = text.find(marker)
        if idx < 0:
            mismatches.append(f"{name}: missing from {PATCH.name}")
            continue
        next_diff = text.find("\ndiff --git ", idx + len(marker))
        hunk = text[idx:next_diff if next_diff >= 0 else len(text)]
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
        patched_content = "\n".join(lines) + "\n"
        src_content = (SRC / name).read_text(encoding="utf-8")
        if patched_content != src_content:
            mismatches.append(f"{name}: differs between patch and system-server/src")
    if mismatches:
        for m in mismatches:
            print("FAIL:", m)
        sys.exit(1)
    print(f"check-copies: OK ({len(CORE_FILES)} core files match byte-for-byte)")

if __name__ == "__main__":
    main()
