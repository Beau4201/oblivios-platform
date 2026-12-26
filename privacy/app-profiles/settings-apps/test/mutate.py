#!/usr/bin/env python3
"""Mutation check of the rule for hidden users in Settings and SettingsLib (ADR-534): every mutant must make a test of run.sh fail.
Usage: mutate.py <packages/apps/Settings with the patches> <frameworks/base with the patches>. About 20 s for each mutant.
AppLaunchApiScreen, WifiConfigController2 and WifiDetailPreferenceController2 are compiled by run.sh and not run, so they have no mutant."""
import pathlib
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
SOURCES = [pathlib.Path(p).resolve() for p in sys.argv[1:3]]
APP, LIB = "src/com/android/settings/", "packages/SettingsLib/"
RULE = LIB + "src/com/android/settingslib/applications/HiddenUsers.java"
OLD = LIB + "src/com/android/settingslib/applications/ApplicationsState.java"
NEW = LIB + "SpaPrivileged/src/com/android/settingslib/spaprivileged/model/app/AppListRepository.kt"

#: the file, what is broken, the text, which stands there once, and its replacement
MUTANTS = [
    (RULE, "a locked space is shown", "== UserProperties.SHOW_IN_QUIET_MODE_HIDDEN", "== -1"),
    (RULE, "an open space is hidden", "um.isQuietModeEnabled(user) && um.", "um."),
    (RULE, "every quiet profile is hidden", " && um.getUserProperties(user).getShowInQuietMode()\n                    == UserProperties.SHOW_IN_QUIET_MODE_HIDDEN", ""),
    (RULE, "a user that goes is shown", "return true; // removed", "return false; // removed"),
    (RULE, "a user without a record fails", "info != null && (", "("),
    (RULE, "a space of another owner is shown", "(info.isPrivateProfile() || info.isAppSlotProfile())", "info.isAppSlotProfile()"),
    (RULE, "a slot of another owner is shown", "(info.isPrivateProfile() || info.isAppSlotProfile())", "info.isPrivateProfile()"),
    (RULE, "a work profile of another owner is hidden", "(info.isPrivateProfile() || info.isAppSlotProfile())", "info.isProfile()"),
    (RULE, "the own slots and space are hidden", "\n                && !um.isSameProfileGroup(UserHandle.myUserId(), info.id)", ""),
    (RULE, "an app that a shown user has too is hidden", " && !isWithAny(mShown, packageName)", ""),
    (RULE, "a name that nobody has is hidden", "isWithAny(mHidden, packageName) && ", ""),
    (RULE, "kept data and archived apps are not found", "PackageManager.MATCH_UNINSTALLED_PACKAGES", "0"),
    (OLD, "the old list has a hidden user", "if (hiddenUsers.hides(user.id)) {", "if (false) {"),
    (OLD, "the old list has the app of a hidden user", "|| !hiddenUsers.hidesApp(info.packageName)", "|| true"),
    (OLD, "an app that comes to a hidden user is taken in", "hiddenUsers.hides(userId) || hiddenUsers.hidesApp(pkgName)", "hiddenUsers.hidesApp(pkgName)"),
    (OLD, "an app that only a hidden user has is taken in", "hiddenUsers.hides(userId) || hiddenUsers.hidesApp(pkgName)", "hiddenUsers.hides(userId)"),
    (NEW, "a hidden user takes an app out of the list", " && !hiddenUsers.hides(it)", ""),
    (NEW, "the list has the app of a hidden user", " &&\n                        !hiddenUsers.hidesApp(it.packageName)", ""),
    (NEW, "a shown profile takes no app out of the list", "it.packageName !in packageNamesInChildProfiles", "true"),
    (APP + "Utils.java", "the menu asks nothing", "return HiddenUsers.isHidden(userManager, userHandle);", "return false;"),
    (APP + "applications/appinfo/AppInfoDashboardFragment.java", "the old menu counts all", "if (Utils.shouldHideUser(userInfo.getUserHandle(), mUserManager)) {", "if (false) {"),
    (APP + "spa/app/appinfo/PackageInfoPresenter.kt", "App Info of the app of a hidden user", ".hidesApp(packageName)", ".hides(-1)"),
    (APP + "applications/AppCounter.java", "a hidden user counts", "if (hiddenUsers.hides(user.id)) {", "if (false) {"),
    (APP + "applications/AppCounter.java", "an app of a profile counts twice", "!counted.contains(info.packageName) && ", ""),
    (APP + "applications/AppCounter.java", "an app of a hidden user counts", " && !hiddenUsers.hidesApp(info.packageName)", ""),
    (APP + "applications/AppCounter.java", "an app of others counts at once", "ofOthers.add(info);\n                    continue;", ""),
    (APP + "applications/AppCounter.java", "an app of others never counts", "ofOthers.add(info);\n", ""),
    (RULE, "a hidden user is in the number of users", "!user.isProfile() || !isHidden(um, user.getUserHandle())", "true"),
    (RULE, "no profile is in the number of users", "!user.isProfile() || !isHidden(um, user.getUserHandle())", "!user.isProfile()"),
    (RULE, "the decoy is told of the owner", "um.getUsersForUiDisplay(true /* excludeDying */)", "um.getAliveUsers()"),
    (APP + "Utils.java", "an account app is told of an open space", "!user.isPrivateProfile() && ", ""),
    (APP + "Utils.java", "an account app is told of a slot", " && !user.isAppSlotProfile()", ""),
    (APP + "Utils.java", "an account app is told of the decoy",
     "\n                        && !UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY.equals(user.userType)", ""),
    (APP + "applications/appinfo/AppButtonsPreferenceController.java", "the uninstall button counts all",
     "HiddenUsers.getShownUsers(mUserManager)", "mUserManager.getUsers()"),
    (APP + "applications/appinfo/AppInfoDashboardFragment.java", "the old menu of an archived app counts all",
     "HiddenUsers.getShownUsers(mUserManager)", "mUserManager.getUsers()"),
    (APP + "network/VpnPreferenceController.java", "the VPN of a hidden user counts",
     "HiddenUsers.getShownUsers(userManager)", "userManager.getUsers()"),
    (APP + "wifi/WifiEntryPreference.java", "the shared badge counts all",
     "HiddenUsers.getShownUsers(userManager)", "userManager.getUsersForUiDisplay(true)"),
    (APP + "wifi/WifiUtils.java", "the owner of a network counts all",
     "HiddenUsers.getShownUsers(userManager)", "userManager.getUsersForUiDisplay(true)"),
    (APP + "deviceinfo/StorageWizardMoveConfirm.java", "the move of an app asks for a hidden user",
     "HiddenUsers.isHidden(userManager, user.getUserHandle())", "false"),
    (APP + "deviceinfo/StorageWizardMoveConfirm.java", "the move of an app asks for nobody",
     "HiddenUsers.isHidden(userManager, user.getUserHandle())", "true"),
    (APP + "deviceinfo/StorageWizardMigrateConfirm.java", "the move of all data asks for a hidden user",
     "HiddenUsers.isHidden(userManager, user.getUserHandle())", "false"),
    (APP + "deviceinfo/StorageWizardMigrateConfirm.java", "the move of all data asks for nobody",
     "HiddenUsers.isHidden(userManager, user.getUserHandle())", "true"),
    (APP + "applications/RunningState.java", "the running services list every user",
     "HiddenUsers.getShownUsers(mUm)", "mUm.getUsers()"),
    (APP + "applications/RunningState.java", "a service of a hidden user is listed",
     "!shownUsers.contains(UserHandle.getUserId(si.uid))", "false"),
    (APP + "applications/RunningState.java", "a process of a hidden user counts",
     "shownUsers.contains(UserHandle.getUserId(pi.uid))", "true"),
]


def run(sources):
    return subprocess.run(["bash", str(HERE / "run.sh"), *map(str, sources)], capture_output=True, text=True)


if (base := run(SOURCES)).returncode:
    print("BASELINE FAILS, no mutant counts\n" + base.stdout)
    sys.exit(2)

survived = 0
for name, what, old, new in MUTANTS:
    which = 0 if (SOURCES[0] / name).exists() else 1
    text = (SOURCES[which] / name).read_text()
    if text.count(old) != 1:
        print(f"INVALID MUTANT (pattern count={text.count(old)}): {what}")
        survived += 1
        continue
    with tempfile.TemporaryDirectory() as d:
        copy = pathlib.Path(d) / "copy"
        shutil.copytree(SOURCES[which], copy, ignore=shutil.ignore_patterns(".git"))
        (copy / name).write_text(text.replace(old, new))
        result = run([copy if i == which else s for i, s in enumerate(SOURCES)])
    if result.returncode == 0:
        print(f"SURVIVED: {what}")
        survived += 1
    elif "does not compile" in result.stdout or " passed" not in result.stdout:
        print(f"INVALID MUTANT (no run): {what}\n{result.stdout[:600]}")
        survived += 1

print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
