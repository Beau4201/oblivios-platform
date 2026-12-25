#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Verify byte-for-byte parity for Tripwire duplicated sources:
1. The pure core Java files in system-server/src/ vs patches 0002 to 0010 applied.
2. The 6 AIDL files in privacy/exit/app/src/com/android/internal/tripwire/ vs patches 0001, 0007 and 0009 applied.
3. DecoyFile.java in media-bait/src/ vs the MediaProvider patches that hold it.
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
PATCH_0006 = ROOT / "patches" / "frameworks-base" / "0006-return-a-decoy-clip-on-a-silent-denied-read.patch"
PATCH_0007 = ROOT / "patches" / "frameworks-base" / "0007-clipboard-decoy-switch-for-all-apps.patch"
PATCH_0009 = ROOT / "patches" / "frameworks-base" / "0009-compare-app-with-last-update.patch"
PATCH_0010 = ROOT / "patches" / "frameworks-base" / "0010-keep-update-file-within-history.patch"
PATCH_0011 = ROOT / "patches" / "frameworks-base" / "0011-never-write-an-update-made-with-history-off.patch"
PATCH_0012 = ROOT / "patches" / "frameworks-base" / "0012-keep-platform-permissions-in-the-update-list.patch"
PATCH_0013 = ROOT / "patches" / "frameworks-base" / "0013-keep-findings-until-dismissed.patch"
PATCH_0014 = ROOT / "patches" / "frameworks-base" / "0014-close-three-gaps-of-the-merged-update-entry.patch"
PATCH_0024 = ROOT / "patches" / "frameworks-base" / "0024-serve-one-decoy-answer-per-shared-uid.patch"
PATCH_0025 = ROOT / "patches" / "frameworks-base" / "0025-skip-a-name-without-an-override-key.patch"
PATCH_0026 = ROOT / "patches" / "frameworks-base" / "0026-keep-what-history-off-added-out-of-the-file.patch"
PATCH_0027 = ROOT / "patches" / "frameworks-base" / "0027-keep-a-dismiss-of-a-closed-profile.patch"
PATCH_0036 = ROOT / "patches" / "frameworks-base" / "0036-write-a-start-again-after-history-was-off.patch"
PATCH_0037 = ROOT / "patches" / "frameworks-base" / "0037-drop-dismiss-marks-with-a-wiped-history.patch"
PATCH_0041 = ROOT / "patches" / "frameworks-base" / "0041-drop-clear-marks-with-a-wiped-history.patch"
PATCH_0043 = ROOT / "patches" / "frameworks-base" / "0043-say-what-is-written-of-a-forgotten-start.patch"
PATCH_0050 = ROOT / "patches" / "frameworks-base" / "0050-mark-no-app-of-a-user-marked-for-a-wipe.patch"
PATCH_0052 = ROOT / "patches" / "frameworks-base" / "0052-say-what-is-written-when-no-channel-was-there.patch"
PATCH_0029 = ROOT / "patches" / "frameworks-base" / "0029-plant-the-decoy-photo-from-its-own-call.patch"
PATCH_0031 = ROOT / "patches" / "frameworks-base" / "0031-tell-the-app-page-about-contact-scopes.patch"
DECOY_REL = "src/com/android/providers/media/DecoyFile.java"
DECOY_SRC = ROOT / "media-bait" / DECOY_REL
PATCHES_MP = ROOT / "patches" / "packages-providers-mediaprovider"
DECOY_PATCHES = ("0016-find-the-decoy-photo-as-a-file.patch", "0017-follow-a-moved-decoy-photo.patch",
                 "0020-take-only-the-photo-at-its-path.patch", "0021-move-the-volume-walk-into-decoyfile.patch",
                 "0022-let-no-app-folder-stop-the-walk.patch", "0023-leave-the-app-folders-out-of-the-walk.patch")
CORE_REL = "services/core/java/com/android/server/tripwire"
AIDL_REL = "core/java/com/android/internal/tripwire"

CORE_FILES = (
    "SurfaceCatalog.java",
    "SessionCoalescer.java",
    "DecoyPolicy.java",
    "TripwireStore.java",
    "HistoryCodec.java",
    "PendingWipes.java",
    "ClipDecoy.java",
    "ClipDecoyPlaces.java",
    "UpdateLog.java",
)

AIDL_FILES = (
    "ITripwireService.aidl",
    "TripwireAppDetail.aidl",
    "TripwireAppSummary.aidl",
    "TripwireChannelRecord.aidl",
    "TripwireDecoyConfig.aidl",
    "TripwireSettings.aidl",
)


def main():
    mismatches = []

    # 0002 adds the core files, 0004, 0009 and 0010 change them and 0006 and 0009 add more: the copy to compare is the
    # result of applying them in order. Only the core files: patches of other packages change TripwireService too.
    includes = [f"--include={CORE_REL}/{name}" for name in CORE_FILES]
    with tempfile.TemporaryDirectory(prefix="tripwire-copies-") as td:
        for patch in (PATCH_0002, PATCH_0004, PATCH_0006, PATCH_0009, PATCH_0010,
                      PATCH_0011, PATCH_0012, PATCH_0013,
                      PATCH_0014, PATCH_0024, PATCH_0025, PATCH_0026, PATCH_0027, PATCH_0036,
                      PATCH_0037, PATCH_0041, PATCH_0043, PATCH_0050, PATCH_0052):
            subprocess.run(["git", "apply", *includes, str(patch)], cwd=td, check=True)
        for name in CORE_FILES:
            patched = pathlib.Path(td) / CORE_REL / name
            if not patched.is_file():
                mismatches.append(f"{name}: missing from {PATCH_0002.name}")
            elif patched.read_bytes() != (SRC / name).read_bytes():
                mismatches.append(f"{name}: differs between the frameworks-base patches and system-server/src")

    # 0001 adds the AIDL files and 0007 appends the clipboard switch to two of them
    with tempfile.TemporaryDirectory(prefix="tripwire-copies-aidl-") as td:
        for patch in (PATCH_0001, PATCH_0007, PATCH_0009, PATCH_0029, PATCH_0031):
            subprocess.run(["git", "apply", f"--include={AIDL_REL}/*", str(patch)], cwd=td, check=True)
        for name in AIDL_FILES:
            patched = pathlib.Path(td) / AIDL_REL / name
            if not patched.is_file():
                mismatches.append(f"{name}: missing from {PATCH_0001.name}")
            elif patched.read_bytes() != (EXIT_AIDL / name).read_bytes():
                mismatches.append(f"{name}: differs between the frameworks-base patches and privacy/exit/app/src")

    # 0016 adds the finding method and the later ones change it
    with tempfile.TemporaryDirectory(prefix="tripwire-copies-media-") as td:
        for name in DECOY_PATCHES:
            subprocess.run(["git", "apply", f"--include={DECOY_REL}", str(PATCHES_MP / name)], cwd=td, check=True)
        patched = pathlib.Path(td) / DECOY_REL
        if not patched.is_file():
            mismatches.append(f"DecoyFile.java: missing from {DECOY_PATCHES[0]}")
        elif patched.read_bytes() != DECOY_SRC.read_bytes():
            mismatches.append("DecoyFile.java: differs between the MediaProvider patches and media-bait/src")

    if mismatches:
        for m in mismatches:
            print("FAIL:", m)
        sys.exit(1)
    print(f"check-copies: OK ({len(CORE_FILES)} core files + {len(AIDL_FILES)} ExitApp AIDL files + DecoyFile match byte-for-byte)")


if __name__ == "__main__":
    main()
