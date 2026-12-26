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
    ("a NULL _user_id is dropped", '"ifnull(_user_id, " + self + ") IN ("', '"_user_id IN ("'),
    ("the provider's user is not named", "ids.add(Integer.toString(self));", ""),
    ("shared profiles are not named", "ids.add(Integer.toString(user));", ""),
    ("users are not separated by a comma", 'new StringJoiner(",", ', 'new StringJoiner("", '),
    ("a group is not filtered", '" IN (SELECT " + filesColumn + " FROM files WHERE " + rows + ")"', '" IN (SELECT " + filesColumn + " FROM files)"'),
    ("no caller reaches its own item", "return owner == caller\n", "return false\n"),
    ("a slot reaches what the owner reaches", "!callerSeparated && (", "("),
    ("the provider's user's item is out of reach", "owner == self || ", ""),
    ("a clone's item is out of reach", " || sharedProfiles.contains(owner)", ""),
    ("every item is within reach", "(owner == self || sharedProfiles.contains(owner));", "true;"),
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
