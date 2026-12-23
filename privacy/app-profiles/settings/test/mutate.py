#!/usr/bin/env python3
"""Mutation check of AppSlotPageRouting and ProfilePageModel: every mutant must make run.sh fail. Usage: mutate.py"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
ROUTING = pathlib.Path("com/android/settings/core/AppSlotPageRouting.java")
MODEL = pathlib.Path("com/android/settings/appprofiles/ProfilePageModel.java")
PAGES = "com.android.settings.notification.app."

MUTANTS = [
    (ROUTING, "every user is a slot", "if (!appSlot) {", "if (false) {"),
    (ROUTING, "no slot is a slot", "if (!appSlot) {", "if (true) {"),
    (ROUTING, "the app page does not open", f'case "{PAGES}AppNotificationSettings":\n', ""),
    (ROUTING, "the channel page does not open", f'case "{PAGES}ChannelNotificationSettings":\n', ""),
    (ROUTING, "the conversation page does not open", f'case "{PAGES}ConversationNotificationSettings":\n', ""),
    (ROUTING, "every page opens in the owner", "return NOTHING;", "return HERE;"),
    (ROUTING, "the notification pages start in the slot", "return HERE;", "return AS_USER;"),
    (MODEL, "the own app counts as a neighbour", "others.remove(own);", ""),
    (MODEL, "a neighbour is listed twice", "new LinkedHashSet<>(packagesInSlot)", "new java.util.ArrayList<>(packagesInSlot)"),
]


def passes(src):
    return subprocess.run(["bash", str(ROOT / "test" / "run.sh"), str(src)],
                          capture_output=True).returncode == 0


if not passes(ROOT / "src"):
    print("BASELINE FAILS, no mutant counts")
    sys.exit(2)

survived = 0
for file, what, old, new in MUTANTS:
    with tempfile.TemporaryDirectory() as d:
        src = pathlib.Path(d) / "src"
        shutil.copytree(ROOT / "src", src)
        text = (src / file).read_text()
        if text.count(old) != 1:
            print(f"INVALID MUTANT (pattern count={text.count(old)}): {what}")
            survived += 1
            continue
        (src / file).write_text(text.replace(old, new, 1))
        if passes(src):
            print(f"SURVIVED: {what}")
            survived += 1

print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
