#!/usr/bin/env python3
"""Mutation check of our parts of DeletePackageHelper and ComputerEngine (ADR-534, ADR-462): every mutant must make a test of run.sh fail.
Usage: mutate.py <frameworks/base with the patches>. About 20 s for each mutant."""
import pathlib
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
SOURCE = pathlib.Path(sys.argv[1]).resolve()
PM = pathlib.Path("services/core/java/com/android/server/pm")
DELETE, ENGINE = PM / "DeletePackageHelper.java", PM / "ComputerEngine.java"

#: what is broken, the text, which stands there once, and its replacement
DELETE_MUTANTS = [
    ("a slot keeps the data", "                deleteFlags &= ~(DELETE_KEEP_DATA | PackageManager.DELETE_ARCHIVE);\n", ""),
    ("a request from a slot for all users drops the data of all", "if (removeUser != USER_ALL && keepsNoData(uninstalledPs", "if (keepsNoData(uninstalledPs"),
    ("a request for one user clears every slot", "appSlots = removeUser == USER_ALL\n", "appSlots = true\n"),
    ("all users keep the data in the slots", "? getAppSlotsToClear(uninstalledPs, allUsers, deleteFlags) : EMPTY_INT_ARRAY", "? EMPTY_INT_ARRAY : EMPTY_INT_ARRAY"),
    ("a slot that fails does not stop the others", "            if (returnCode != DELETE_SUCCEEDED) {\n                return returnCode;\n            }\n", ""),
    ("the delete goes on when the app is gone", "if (appSlots.length > 0) {", "if (false) {"),
    ("the delete stops after the slots", "if (mPm.mPackages.get(packageName) == null) {\n                    // No other", "if (true) {\n                    // No other"),
    ("an archive loses its data", "                && ps.readUserState(userId).getArchiveState() != null) {", "                && false) {"),
    ("the flag of an archive is enough", "                && ps.readUserState(userId).getArchiveState() != null) {", "                ) {"),
    ("a stored archive is enough", "(deleteFlags & PackageManager.DELETE_ARCHIVE) != 0\n                && ps.", "ps."),
    ("the caller is told of an archive that is none", "~(DELETE_KEEP_DATA | PackageManager.DELETE_ARCHIVE)", "~DELETE_KEEP_DATA"),
    ("no uninstall is without the choice", "        if ((deleteFlags & DELETE_KEEP_DATA) == 0) {", "        if (true) {"),
    ("every user loses the data", "return user != null && user.isAppSlotProfile();", "return user != null;"),
    ("a space loses the data and a slot keeps it", "return user != null && user.isAppSlotProfile();", "return user != null && user.isPrivateProfile();"),
    ("a system app is taken from the slots apart", "        if (ps.isSystem()) {\n            return slots;", "        if (false) {\n            return slots;"),
    ("data that was left stays", "(state.isInstalled() || state.dataExists())", "(state.isInstalled())"),
    ("data that is not noted stays", "(state.isInstalled() || state.dataExists())", "(state.dataExists())"),
]
ENGINE_MUTANTS = [
    ("another user learns of the copies of the owner", "\n                    && !isCopyOfAnotherOwner(umi, callingUid, id)", ""),
    ("an app of the owner learns of the space", "!umi.hidesProfileFromCaller(callingUid, id)\n                    && ", ""),
    ("another user learns of the slots", "((user.isPrivateProfile() || user.isAppSlotProfile())\n", "((user.isPrivateProfile())\n"),
    ("another user learns of the space", "((user.isPrivateProfile() || user.isAppSlotProfile())\n", "((user.isAppSlotProfile())\n"),
    ("another user learns of no profile", "((user.isPrivateProfile() || user.isAppSlotProfile())\n", "((user.isProfile())\n"),
    ("the owner loses the own copies", "umi.getProfileParentId(userId)\n                        != umi", "-1\n                        != umi"),
    ("a user without a record is told of", "return user == null || (", "return user != null && ("),
    ("the space is told of by an app of the image", " || ps.isSystem()\n", "\n"),
    ("the system loses the copies", "if (isSystemOrRootOrShell(callingUid) || ps.isSystem()", "if (ps.isSystem()"),
    ("an archived app is told of", " || PackageArchiver.isArchived(state)", ""),
    ("kept data is told of", " || state.dataExists();", ";"),
    ("an installed app is told of", "return state.isInstalled() || PackageArchiver", "return PackageArchiver"),
    ("one hidden user hides the app of all", "                return false;\n            }\n            heldByHidden = true;", "                continue;\n            }\n            heldByHidden = true;"),
]
MUTANTS = [(DELETE, *m) for m in DELETE_MUTANTS] + [(ENGINE, *m) for m in ENGINE_MUTANTS]


def run(source):
    return subprocess.run(["bash", str(HERE / "run.sh"), str(source)], capture_output=True, text=True)


if (base := run(SOURCE)).returncode:
    print("BASELINE FAILS, no mutant counts\n" + base.stdout)
    sys.exit(2)

survived = 0
for name, what, old, new in MUTANTS:
    text = (SOURCE / name).read_text()
    if text.count(old) != 1:
        print(f"INVALID MUTANT (pattern count={text.count(old)}): {what}")
        survived += 1
        continue
    with tempfile.TemporaryDirectory() as d:
        copy = pathlib.Path(d)
        (copy / PM).mkdir(parents=True)
        for file in (DELETE, ENGINE):
            (copy / file).write_text((SOURCE / file).read_text())
        (copy / name).write_text(text.replace(old, new))
        result = run(copy)
    if result.returncode == 0:
        print(f"SURVIVED: {what}")
        survived += 1
    elif "does not compile" in result.stdout or " passed" not in result.stdout:
        print(f"INVALID MUTANT (no run): {what}\n{result.stdout[:600]}")
        survived += 1

print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
