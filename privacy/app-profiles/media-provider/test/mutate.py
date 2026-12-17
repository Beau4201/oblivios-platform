#!/usr/bin/env python3
"""Mutation check of UserSeparation: every mutant must make run.sh fail. Usage: mutate.py"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
FILE = pathlib.Path("com/android/providers/media/util/UserSeparation.java")

MUTANTS = [
    ("a user is separated from itself", "userA != userB && ", ""),
    ("only the first user counts", " || separated.test(userB)", ""),
    ("only the second user counts", "separated.test(userA) || ", ""),
    ("both users must be slots", "separated.test(userA) || separated.test(userB)",
     "separated.test(userA) && separated.test(userB)"),
    ("a slot gets the owner's condition", "if (callerSeparated) {", "if (false) {"),
    ("no condition for the owner", "if (separatedUsers.isEmpty()) {", "if (true) {"),
    ("an empty list builds a condition", "if (separatedUsers.isEmpty()) {", "if (false) {"),
    ("the owner sees slot rows only", "ifnull(_user_id, 0) NOT IN (", "ifnull(_user_id, 0) IN ("),
    ("drops NULL _user_id rows", "ifnull(_user_id, 0) NOT IN (", "_user_id NOT IN ("),
    ("users are not separated by a comma", 'new StringJoiner(",", ', 'new StringJoiner("", '),
]


def passes(src):
    return subprocess.run(["bash", str(ROOT / "test" / "run.sh"), str(src)],
                          capture_output=True).returncode == 0


if not passes(ROOT / "src"):
    print("BASELINE FAILS, no mutant counts")
    sys.exit(2)

survived = 0
for what, old, new in MUTANTS:
    with tempfile.TemporaryDirectory() as d:
        src = pathlib.Path(d) / "src"
        shutil.copytree(ROOT / "src", src)
        text = (src / FILE).read_text()
        if text.count(old) != 1:
            print(f"INVALID MUTANT (pattern count={text.count(old)}): {what}")
            survived += 1
            continue
        (src / FILE).write_text(text.replace(old, new, 1))
        if passes(src):
            print(f"SURVIVED: {what}")
            survived += 1

print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
