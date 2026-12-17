#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Verify byte-for-byte parity for Tripwire duplicated sources:
1. The 8 pure core Java files in system-server/src/ vs patches 0002 to 0006 applied.
2. The 6 AIDL files in privacy/exit/app/src/com/android/internal/tripwire/ vs Patch 0001.
"""
import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "system-server" / "src" / "com" / "android" / "server" / "tripwire"
EXIT_AIDL = ROOT.parent / "exit" / "app" / "src" / "com" / "android" / "internal" / "tripwire"
PATCH_0001 = ROOT / "patches" / "frameworks-base" / "0001-binder-interface-permissions-event-log.patch"
PATCH_0002 = ROOT / "patches" / "frameworks-base" / "0002-service-internal-and-registration.patch"
PATCH_0004 = ROOT / "patches" / "frameworks-base" / "0004-decoy-mode-people-clipboard.patch"
PATCH_0005 = ROOT / "patches" / "frameworks-base" / "0005-keep-own-apps-out-of-substituted.patch"
PATCH_0006 = ROOT / "patches" / "frameworks-base" / "0006-return-a-decoy-clip-on-a-silent-denied-read.patch"
CORE_REL = "services/core/java/com/android/server/tripwire"

CORE_FILES = (
    "SurfaceCatalog.java",
    "SessionCoalescer.java",
    "DecoyPolicy.java",
    "TripwireStore.java",
    "HistoryCodec.java",
    "PendingWipes.java",
    "ClipDecoy.java",
    "ClipDecoyPlaces.java",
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

    # 0002 adds the core files, 0004 changes them and 0006 adds two more; 0005 changes TripwireService, which 0006
    # changes after it, so the copy to compare is the result of applying them in order
    with tempfile.TemporaryDirectory(prefix="tripwire-copies-") as td:
        for patch in (PATCH_0002, PATCH_0004, PATCH_0005, PATCH_0006):
            subprocess.run(["git", "apply", f"--include={CORE_REL}/*", str(patch)], cwd=td, check=True)
        for name in CORE_FILES:
            patched = pathlib.Path(td) / CORE_REL / name
            if not patched.is_file():
                mismatches.append(f"{name}: missing from {PATCH_0002.name}")
            elif patched.read_bytes() != (SRC / name).read_bytes():
                mismatches.append(f"{name}: differs between the frameworks-base patches and system-server/src")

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
