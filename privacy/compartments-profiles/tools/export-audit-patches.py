#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Exports the patches of the Compartments audit fix round (2026-11-30, ADR-374) from the disposable worktrees.

The worktree `.worktrees/audit-fixes` of oblivios-platform holds one small git repository for each patched AOSP project, with
the files that the patch touches and one commit on top of a snapshot of `platform-primary`. This script copies the shared
sources of this package into those repositories (the package line of each copy is rewritten), amends the one commit of each
(a disposable repository, never the build server) and writes the patch with `git format-patch -1`. The build server is not
touched: the patches reach it only through `git am` after the cause cards of `platform-fix` and the owner's yes.

Run it after every change of a shared source or of a file in the worktrees, then `check-copies.py` and `git apply --check`.
"""
import pathlib
import re
import subprocess

PL = pathlib.Path(__file__).resolve().parents[3]
WT = PL / ".worktrees/audit-fixes"
CP = PL / "privacy/compartments-profiles"
EX = PL / "privacy/exit"
PKG_RE = re.compile(r"^package [\w.]+;$", re.M)


def copy_with_pkg(src, dst, pkg=None):
    text = src.read_text(encoding="utf-8")
    if pkg is not None:
        text = PKG_RE.sub(f"package {pkg};", text, count=1)
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text(text, encoding="utf-8")


def sync():
    srv = CP / "system-server/src/com/android/server/compartments"
    copy_with_pkg(CP / "persona-client/framework/PersonaProcess.java",
                  WT / "frameworks/base/core/java/com/android/internal/compartments/PersonaProcess.java")
    for name in ["PersonaFile.java", "CellSubset.java", "Profiles.java", "PolicyStore.java", "MirrorPlan.java", "Places.java",
                 "StandingFix.java"]:
        copy_with_pkg(srv / name, WT / f"frameworks/base/services/core/java/com/android/server/compartments/{name}")
    for name in ["SensorModes.h", "SensorModeSource.h", "SubstituteStream.h"]:
        copy_with_pkg(CP / f"sensor/src/{name}", WT / f"frameworks/native/services/sensorservice/{name}")
    copy_with_pkg(EX / "resolver/src/ExitMaskList.cpp", WT / "packages/modules/DnsResolver/ExitMaskList.cpp")
    for repo, dst, pkg in [
        ("packages/modules/Wifi", "service/java/com/android/server/wifi", "com.android.server.wifi"),
        ("packages/services/Telephony", "src/com/android/phone", "com.android.phone"),
        ("packages/modules/Bluetooth", "android/app/src/com/android/bluetooth/le_scan", "com.android.bluetooth.le_scan"),
        ("packages/modules/Connectivity", "service/src/com/android/server/connectivity", "com.android.server.connectivity"),
        ("packages/modules/Uwb", "service/java/com/android/server/uwb", "com.android.server.uwb"),
    ]:
        copy_with_pkg(srv / "PersonaFile.java", WT / repo / dst / "PersonaFile.java", pkg)
        copy_with_pkg(CP / "persona-client/src/PersonaReader.java", WT / repo / dst / "PersonaReader.java", pkg)
    tel = WT / "packages/services/Telephony/src/com/android/phone"
    copy_with_pkg(srv / "CellSubset.java", tel / "CellSubset.java", "com.android.phone")
    copy_with_pkg(CP / "persona-client/telephony/PersonaCells.java", tel / "PersonaCells.java", "com.android.phone")


P = CP / "patches"
SPECS = [
    ("frameworks/base", P / "frameworks-base/0037-compartments-fix-audit-findings-C1-H1-H6-H8-H9-M2-M4.patch",
     "compartments: fix audit findings C1, H1, H6, H8, H9, M2, M4, M5, M8, L1, L4",
     "Enforces Compartments persona/withheld checks in GeofenceManager (C1) and\n"
     "CompanionDeviceManager (H9), sets native TZ and user.timezone in PersonaProcess\n"
     "(H1), handles placeless personas (H6), hides the persona settings keys from\n"
     "ContentObserver notifications (H8), adds policy.bin.bak fail-closed recovery and\n"
     "unconfigured Isolated+BLOCKED handling (M2), fixes roaming/MNC/small-country/\n"
     "Trusted-loopback default/header/clamps (M4, M5, M8, L1, L4)."),
    ("frameworks/native", P / "frameworks-native/0008-sensorservice-fix-audit-findings-H7-M3-M6.patch",
     "sensorservice: fix audit findings H7, M3, M6",
     "Folds bias for limited-axes uncalibrated sensors (40, 41), drops ADDITIONAL_INFO\n"
     "and derived/vendor-private motion sensors (H7), gives the synthetic streams a\n"
     "phase and frequency per seed, Gaussian noise and a slow barometer (M3), and\n"
     "hardens SensorModeSource (st_ino, st_size, EINTR) and parse() (M6)."),
    ("packages/modules/DnsResolver", EX / "patches/packages-modules-DnsResolver/0003-resolver-fix-audit-findings-C2-C4-H3.patch",
     "resolver: fix audit findings C2, C4, H3",
     "Skips Private DNS for names of the exit mask list unless the mode is strict, so\n"
     "that Masked Destinations take the per-uid port-53 path of exitd (C2), never\n"
     "caches on TorNet and rejects fake-range answers (C4), and accepts underscores\n"
     "in query names (H3)."),
    ("packages/modules/Wifi", P / "packages-modules-wifi/0009-wifi-fix-audit-findings-C3-M1-L1.patch",
     "wifi: fix audit findings C3, M1, L1",
     "Enforces persona checks centrally in checkCallers*LocationPermission, returns\n"
     "persona country in getCountryCode (C3), replaces persona-disclosing exception\n"
     "messages with upstream strings (M1), and syncs PersonaFile/PersonaReader (L1)."),
    ("packages/services/Telephony", P / "packages-services-Telephony/0009-telephony-fix-audit-findings-H6-M4-L1.patch",
     "telephony: fix audit findings H6, M4, L1",
     "Guards ITelephony.getNetworkCountryIsoForPhone server-side (H6), uses per-app\n"
     "seeded cells and differentiated signal strengths (M4), and syncs\n"
     "PersonaFile/PersonaReader (L1)."),
    ("packages/modules/Bluetooth", P / "packages-modules-bluetooth/0008-bluetooth-sync-PersonaFile-and-PersonaReader-L1.patch",
     "bluetooth: sync PersonaFile and PersonaReader (L1)",
     "Drops the unused salt header from PersonaFile and caches fstat metadata in\n"
     "PersonaReader (audit L1)."),
    ("packages/modules/Connectivity", P / "packages-modules-connectivity/0005-connectivity-sync-PersonaFile-and-PersonaReader-L1.patch",
     "connectivity: sync PersonaFile and PersonaReader (L1)",
     "Drops the unused salt header from PersonaFile and caches fstat metadata in\n"
     "PersonaReader (audit L1). The BPF check of the loopback stays as it is (D8)."),
    ("packages/modules/Uwb", P / "packages-modules-uwb/0001-uwb-refuse-ranging-for-persona-apps-H9.patch",
     "uwb: refuse ranging for persona apps (H9)",
     "Refuses UwbServiceImpl.openRanging for callers with a Compartments persona\n"
     "using PersonaReader/PersonaFile (audit H9)."),
]


def main():
    sync()
    for repo, out_patch, subject, body in SPECS:
        d = WT / repo
        subprocess.run(["git", "-C", str(d), "add", "-A"], check=True)
        subprocess.run(["git", "-C", str(d), "commit", "-q", "--amend", "-m", subject, "-m", body], check=True)
        res = subprocess.run(["git", "-C", str(d), "format-patch", "-1", "--stdout"], check=True, capture_output=True, text=True)
        out_patch.parent.mkdir(parents=True, exist_ok=True)
        out_patch.write_text(res.stdout, encoding="utf-8")
        print(f"WROTE {out_patch.relative_to(PL)} ({len(res.stdout)} bytes)")


if __name__ == "__main__":
    main()
