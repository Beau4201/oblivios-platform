#!/usr/bin/env python3
"""Mutation check for DecoyFile: every mutant must make DecoyFileTest fail."""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = "src/com/android/providers/media/DecoyFile.java"

MUTANTS = [
    ("no mounted check", "if (!disk.mounted()) {", "if (false) {"),
    ("Android/data walked", "directory.equals(data) || ", ""),
    ("Android/obb walked", " || directory.equals(obb)", ""),
    ("no locked folder stops the walk", "unlisted[0] = e;", ""),
    ("any file at the stored path", "(identity == null || there.number", "(true || there.number"),
    ("the stored number is not enough", "|| there.number == identity.number\n", "|| false\n"),
    ("stored digest not compared", "&& identity.sha256.equals(disk.sha256(stored))", ""),
    ("number not compared", "stat.number == mIdentity.number && ", ""),
    ("size not compared", "&& stat.size == mIdentity.size", ""),
    ("digest not compared", "&& mIdentity.sha256.equals(mDisk.sha256(path))", ""),
    ("an unreadable candidate counts as absent", "unread = e;\n                return false;", "return false;"),
    ("an unlisted part of the volume counts as empty", "search.unread = e;", ""),
    ("walk before hints", "for (String path : hints) {",
     "disk.ofSize(identity.size, new ArrayList<>());\n        for (String path : hints) {"),
]


def main():
    survived = []
    with tempfile.TemporaryDirectory(prefix="decoyfile-mutants-") as td:
        for name, old, new in MUTANTS:
            work = pathlib.Path(td) / str(len(survived)) / name.replace(" ", "-")
            shutil.copytree(ROOT, work)
            source = work / SOURCE
            text = source.read_text(encoding="utf-8")
            if text.count(old) != 1:
                print(f"ERROR {name}: expected 1 match, found {text.count(old)}")
                sys.exit(2)
            source.write_text(text.replace(old, new, 1), encoding="utf-8")
            run = subprocess.run(["bash", str(work / "test" / "run.sh")], capture_output=True, text=True, timeout=120)
            if run.returncode == 0:
                survived.append(name)
                print(f"SURVIVED: {name}")
    print(f"DecoyFile mutation check: {len(MUTANTS) - len(survived)}/{len(MUTANTS)} mutants killed")
    if survived:
        sys.exit(1)


if __name__ == "__main__":
    main()
