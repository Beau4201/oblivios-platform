#!/usr/bin/env python3
"""Mutation check of AppSlotGutsRouting: every mutant must make run.sh fail. Usage: mutate.py"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
FILE = pathlib.Path("com/android/systemui/statusbar/phone/AppSlotGutsRouting.java")

MUTANTS = [
    ("every user is a slot", "!appSlot || ", ""),
    ("no slot is a slot", "!appSlot || ", "true || "),
    ("notification page stays in the slot", 'case "android.settings.APP_NOTIFICATION_SETTINGS":\n', ""),
    ("conversation page stays in the slot", 'case "android.settings.CONVERSATION_SETTINGS":\n', ""),
    ("bundle page stays in the slot", 'case "android.settings.NOTIFICATION_BUNDLES":\n', ""),
    ("app info stays in the slot", 'case "android.settings.APPLICATION_DETAILS_SETTINGS":\n', ""),
    ("overlay page stays in the slot", 'case "android.settings.action.MANAGE_OVERLAY_PERMISSION":\n', ""),
    ("the notification pages start nothing", "return parentUserId;", "return NONE;"),
    ("app info opens the owner's copy", "return NONE;", "return parentUserId;"),
    ("the app's own page goes to the owner",
     "default:\n                return appUserId;", "default:\n                return parentUserId;"),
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
