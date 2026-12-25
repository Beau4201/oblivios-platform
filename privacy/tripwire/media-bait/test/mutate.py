#!/usr/bin/env python3
"""Mutation check for DecoyFile and TripwireBait: every mutant must make DecoyFileTest or TripwireBaitTest fail."""
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
from concurrent.futures import ThreadPoolExecutor

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCES = "src/com/android/providers/media"

DECOY_FILE = [
    ("no mounted check", "if (!disk.mounted()) {", "if (false) {"),
    ("Android/data is no app folder", "\"Android/data/\", ", ""),
    ("Android/obb is no app folder", ", \"Android/obb/\"", ""),
    ("the case of an app folder counts", "regionMatches(true, 0, prefix", "regionMatches(false, 0, prefix"),
    ("a locked app folder stops the walk", " && !isInAppFolder(root, file)", ""),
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

TRIPWIRE_BAIT = [
    ("a lost photo keeps its path", "sPath = null;\n        // The row of a photo", "// The row of a photo"),
    ("a lost photo keeps its row", "if (row == null || row.equalsIgnoreCase(stale)) {", "if (false) {"),
    ("a lost photo that was edited loses its row", "if (row == null || row.equalsIgnoreCase(stale)) {", "if (true) {"),
    ("a file that took the path waits for the lookup", "} else if (path.equalsIgnoreCase(sPath) && !isPictureAt(path)) {",
     "} else if (false) {"),
    ("any row at the path drops it", "path.equalsIgnoreCase(sPath) && !isPictureAt(path)",
     "path.equalsIgnoreCase(sPath)"),
    ("the row of a file that took the path stays", "if (id == sRowId) {\n                sRowId = -1;\n            }", ""),
    ("what cannot be read at the path is no photo", "} catch (IOException e) {\n            return true;\n        }",
     "} catch (IOException e) {\n            return false;\n        }"),
    ("each open at the path is counted", "if (isPictureAt(path)) {", "if (true) {"),
    ("a file that took the path is not looked up", "} else {\n            BackgroundThread.getHandler().post(() -> follow(null));",
     "} else if (false) {\n            BackgroundThread.getHandler().post(() -> follow(null));"),
    ("a lost photo is not removed", "if (stored == null && mIdentity == null) {\n            return true;",
     "if (stored == null) {\n            return true;"),
    ("a lost photo is not looked for", "if (stored == null && mIdentity == null) {\n            return null;",
     "if (stored == null) {\n            return null;"),
    ("an unreadable file of an app stops the search", "if (isInAppFolder(path)) {\n                    return null;\n                }",
     ""),
    ("a locked folder of an app stops the search", " || isInAppFolder(path)) {", ") {"),
]


def run_mutant(folder, mutant):
    """None when a test failed, else what went wrong; a mutant that does not compile proves nothing."""
    name, what, old, new = mutant
    shutil.copytree(ROOT, folder)
    source = folder / SOURCES / f"{name}.java"
    text = source.read_text(encoding="utf-8")
    if text.count(old) != 1:
        return f"ERROR {name}, {what}: expected 1 match, found {text.count(old)}"
    source.write_text(text.replace(old, new, 1), encoding="utf-8")
    run = subprocess.run(["bash", str(folder / "test" / "run.sh")], capture_output=True, text=True, timeout=300)
    if run.returncode == 0:
        return f"SURVIVED: {name}, {what}"
    if "Exception in thread" not in run.stderr:
        return f"ERROR {name}, {what}: no test failed\n{run.stderr[-600:]}"
    return None


def main():
    mutants = [("DecoyFile", *m) for m in DECOY_FILE] + [("TripwireBait", *m) for m in TRIPWIRE_BAIT]
    workers = min(6, os.cpu_count() or 1)  # each runs two compilers and two tests: memory is the limit
    with tempfile.TemporaryDirectory(prefix="bait-mutants-") as td, ThreadPoolExecutor(workers) as pool:
        folders = [pathlib.Path(td) / str(number) for number in range(len(mutants))]
        wrong = [result for result in pool.map(run_mutant, folders, mutants) if result]
    for result in wrong:
        print(result)
    print(f"bait mutation check: {len(mutants) - len(wrong)}/{len(mutants)} mutants killed")
    if wrong:
        sys.exit(1)

if __name__ == "__main__":
    main()
