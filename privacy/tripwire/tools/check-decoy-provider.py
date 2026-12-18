#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Text checks of the provider decoy library: it opens no file and no socket, its only database is in memory, it cannot
throw while asking for the mode, and the numbers it repeats from system_server are the ones system_server uses.
An argument names another source directory, to see the check fail on a planted error."""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "decoy-provider" / "src"
SERVER = ROOT / "system-server" / "src" / "com" / "android" / "server" / "tripwire"

FORBIDDEN = re.compile(
    r"java\.io\.|java\.nio\.file|java\.net\.|LocalSocket|openOrCreateDatabase|openDatabase\(|openFileOutput|getDatabasePath")
# constant of TripwireDecoy -> the file of system_server that defines it
MIRRORED = {
    "SURFACE_PEOPLE": "SurfaceCatalog.java",
    "CHANNEL_CONTACTS": "SurfaceCatalog.java",
    "CHANNEL_CALL_LOG": "SurfaceCatalog.java",
    "CHANNEL_MESSAGES": "SurfaceCatalog.java",
    "CHANNEL_CALENDAR": "SurfaceCatalog.java",
    "DECOY_OFF": "DecoyPolicy.java",
    "DECOY_SUBSTITUTE": "DecoyPolicy.java",
}


def constant(path, name):
    found = re.search(rf"\bint {name} = (\d+);", path.read_text(encoding="utf-8"))
    return found.group(1) if found else None


def main():
    errors = []
    sources = sorted(SRC.rglob("*.java"))
    if not sources:
        errors.append(f"no sources in {SRC}")
    client = ""
    for path in sources:
        text = path.read_text(encoding="utf-8")
        for hit in sorted(set(FORBIDDEN.findall(text))):
            errors.append(f"{path.name}: opens a file or a socket ({hit})")
        if path.name == "TripwireDecoy.java":
            client = text
    for name, source in MIRRORED.items():
        here = re.search(rf"\bint {name} = (\d+);", client)
        there = constant(SERVER / source, name)
        if not here or here.group(1) != there:
            errors.append(f"{name}: {here.group(1) if here else 'missing'} here, {there} in {source}")
    body = client.partition("public static TripwireDecoyConfig configFor(")[2].partition("\n    }\n")[0]
    if "catch (RemoteException | RuntimeException e)" not in body:
        errors.append("configFor must catch RemoteException and RuntimeException")
    if errors:
        for error in errors:
            print("FAIL:", error)
        sys.exit(1)
    print(f"check-decoy-provider: OK ({len(sources)} sources, {len(MIRRORED)} mirrored constants)")


if __name__ == "__main__":
    main()
