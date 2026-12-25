#!/usr/bin/env python3
"""Mutation check of our part of UninstallRepository: every mutant must make a test of run.sh fail.
Usage: mutate.py <frameworks/base with the patches>. About 20 s for each mutant."""
import pathlib
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
SOURCE = pathlib.Path(sys.argv[1]).resolve()
PACKAGE = pathlib.Path("packages/PackageInstaller")
MODEL = PACKAGE / "src/com/android/packageinstaller/v2/model"
FILES = [MODEL / "UninstallRepository.kt", MODEL / "UninstallStages.kt", PACKAGE / "res/values/strings_app_profiles.xml"]

#: what is broken, the text, how many times it stands there, which of them is changed, and its replacement
MUTANTS = [
    ("the target is not checked", "targetAppInfo == null || !mayNameTarget()", 1, 0, "targetAppInfo == null"),
    ("a named locked space is asked", " || isLockedPrivateSpace(asked)", 1, 0, ""),
    ("a user that is no profile is asked", "!isProfileOfOrSame(userManager!!, Process.myUserHandle(), asked) || ", 1, 0,
     "userManager!!.let { false } || "),
    ("a locked space counts for all users", "!isLockedSpace && (", 1, 0, "("),
    ("an open space counts as locked for its owner", "it.isPrivateProfile && it.isQuietModeEnabled", 1, 0, "it.isPrivateProfile"),
    ("a slot in quiet mode does not count", "it.isPrivateProfile && it.isQuietModeEnabled", 1, 0, "it.isQuietModeEnabled"),
    ("a space of another user counts for all users", "it.isPrivateProfile || it.isAppSlotProfile", 1, 0, "it.isAppSlotProfile"),
    ("a slot of another user counts for all users", "it.isPrivateProfile || it.isAppSlotProfile", 1, 0, "it.isPrivateProfile"),
    ("a space or slot of the own user does not count", "(!isForItsOwner || userManager.isSameProfileGroup(Process.myUserHandle(), it.userHandle))",
     1, 0, "!isForItsOwner"),
    ("the words count every user", "val userCount = shownUsers().size", 1, 0, "val userCount = userManager!!.getUsersForUiDisplay(true).size"),
    ("the words never count another user", "val userCount = shownUsers().size", 1, 0, "val userCount = 1"),
    ("a failure tells of a hidden user", "if (isCausedByHiddenUser(legacyStatus)) {", 1, 0, "if (false) {"),
    ("a failure in one user loses its reason", "Boolean = uninstallFromAllUsers && when", 1, 0, "Boolean = when"),
    ("a failure of a hidden device admin is told", "shownUsers().none { isDeviceAdminIn(it, targetPackageName!!) }", 1, 0, "false"),
    ("a failure of a shown device admin is not told", "shownUsers().none { isDeviceAdminIn(it, targetPackageName!!) }", 1, 0, "true"),
    ("a failure of a hidden block is told", "findBlockingUser(targetPackageName!!) == null", 1, 0, "false"),
    ("a failure of a shown block is not told", "findBlockingUser(targetPackageName!!) == null", 1, 0, "true"),
    ("the app reads the message of the platform", "plain, PackageManager.deleteStatusToString(plain), serviceId", 1, 0,
     "plain, message, serviceId"),
    ("the size is of every user", "val userHandles = shownUsers()", 1, 0, "val userHandles = userManager!!.getUserHandles(true)"),
    ("the offer looks for a slot in one user", "usersOfUninstall().any { isAppSlot(it)", 1, 0,
     "listOf(uninstalledUser!!).any { isAppSlot(it)"),
    ("the offer looks for a slot in every user", "usersOfUninstall().any { isAppSlot(it)", 1, 0,
     "userManager!!.getUserHandles(true).any { isAppSlot(it)"),
    ("the profile is not read again", "require(profileInSlot()?.profileId == appProfile!!.profileId)", 1, 0, "require(true)"),
    ("a profile that is gone is deleted", "profileInSlot()?.profileId == appProfile!!.profileId", 1, 0,
     "(profileInSlot()?.profileId ?: appProfile!!.profileId) == appProfile!!.profileId"),
    ("an open space counts as locked", " && userManager!!.isQuietModeEnabled(userHandle)", 1, 0, ""),
    ("all users needs no administrator", "EXTRA_UNINSTALL_ALL_USERS, false) && userManager.isAdminUser", 1, 0,
     "EXTRA_UNINSTALL_ALL_USERS, false)"),
    ("all users are all of the device", "userManager!!.getUsersForUiDisplay(true).filter {", 1, 0,
     "userManager!!.getUserHandles(true).map { userManager.getUserInfo(it.identifier)!! }.filter {"),
    ("a slot gets the stock question", "if (isAppSlot(uninstalledUser!!)) {", 1, 0, "if (false) {"),
    ("all users is one profile", "!uninstallFromAllUsers && callback == null", 1, 0, "callback == null"),
    ("a callback is taken", "!uninstallFromAllUsers && callback == null", 1, 0, "!uninstallFromAllUsers"),
    ("an archive is taken", "&& (deleteFlags and PackageManager.DELETE_ARCHIVE) == 0\n        val profile", 1, 0,
     "\n        val profile"),
    ("the profile is not named", ".unicodeWrap(appLabel), profile.label", 1, 0, '.unicodeWrap(appLabel), ""'),
    ("the owner's app is removed", "targetUser.identifier\n                )", 1, 0, "0\n                )"),
    ("the data of a copy is kept", "&& removesFromAppSlot()\n        ) {", 1, 0, "&& false\n        ) {"),
    ("the app learns of a failure", "val keepsProfile = appProfile != null", 1, 0, "val keepsProfile = false"),
    ("the app does not learn that the copy is gone", "appProfile != null && status != PackageInstaller.STATUS_SUCCESS", 1, 0,
     "appProfile != null"),
    ("a failure is looked for in every user", "if (uninstallFromAllUsers) shownUsers() else listOf(uninstalledUser!!)", 1, 0,
     "shownUsers()"),
]


def run(source):
    return subprocess.run(["bash", str(HERE / "run.sh"), str(source)], capture_output=True, text=True)


if (base := run(SOURCE)).returncode:
    print("BASELINE FAILS, no mutant counts\n" + base.stdout)
    sys.exit(2)

survived = 0
for what, old, count, which, new in MUTANTS:
    with tempfile.TemporaryDirectory() as d:
        copy = pathlib.Path(d)
        for file in FILES:
            (copy / file).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(SOURCE / file, copy / file)
        text = (copy / FILES[0]).read_text()
        parts = text.split(old)
        if len(parts) - 1 != count:
            print(f"INVALID MUTANT (pattern count={len(parts) - 1}): {what}")
            survived += 1
            continue
        (copy / FILES[0]).write_text(old.join(parts[:which + 1]) + new + old.join(parts[which + 1:]))
        result = run(copy)
        if result.returncode == 0:
            print(f"SURVIVED: {what}")
            survived += 1
        elif "does not compile" in result.stdout or " passed" not in result.stdout:
            print(f"INVALID MUTANT (no run): {what}\n{result.stdout[:600]}")
            survived += 1

print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
