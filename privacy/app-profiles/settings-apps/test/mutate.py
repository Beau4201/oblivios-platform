#!/usr/bin/env python3
"""Mutation check of the rule for hidden users in Settings and SettingsLib (ADR-534): every mutant must make a test of run.sh fail.
Usage: mutate.py <packages/apps/Settings with the patches> <frameworks/base with the patches> [a regular expression for "file: what"].
AppLaunchApiScreen, WifiConfigController2 and WifiDetailPreferenceController2 are compiled by run.sh and not run, so they have no mutant.
The empty list that a load gives a profile without an answer has none either: every reader takes null for empty."""
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
SOURCES = [pathlib.Path(p).resolve() for p in sys.argv[1:3]]
APP, LIB = "src/com/android/settings/", "packages/SettingsLib/"
RULE = LIB + "src/com/android/settingslib/applications/HiddenUsers.java"
LOCK = LIB + "src/com/android/settingslib/RestrictedLockUtilsInternal.java"
PAGES = APP + "privatespace/PrivateSpacePages.java"
OLD = LIB + "src/com/android/settingslib/applications/ApplicationsState.java"
NEW = LIB + "SpaPrivileged/src/com/android/settingslib/spaprivileged/model/app/AppListRepository.kt"

#: the file, what is broken, the text, which stands there once, and its replacement
MUTANTS = [
    (RULE, "a locked space is shown", "== UserProperties.SHOW_IN_QUIET_MODE_HIDDEN", "== -1"),
    (RULE, "an open space is hidden", "um.isQuietModeEnabled(user) && um.", "um."),
    (RULE, "every quiet profile is hidden", " && um.getUserProperties(user).getShowInQuietMode()\n                    == UserProperties.SHOW_IN_QUIET_MODE_HIDDEN", ""),
    (RULE, "a user that goes is shown", "return true; // removed", "return false; // removed"),
    (RULE, "a user without a record fails", "info == null || (", "("),
    (RULE, "an id that no user has is shown", "info == null || (", "info != null && ("),
    (RULE, "the decoy hides nobody", "!isUnknown && !isHidden(", "!isHidden("),
    (RULE, "a user behind the decoy loses its profiles", "\n                    && !um.isSameProfileGroup(UserHandle.myUserId(), user.id)", ""),
    (RULE, "a user that is being removed is told of", "for (UserInfo user : um.getUsers()) {", "for (UserInfo user : um.getUsersForUiDisplay(true)) {"),
    (RULE, "a hidden profile counts", "shown.removeIf(user -> isHidden(um, user.getUserHandle()));", ""),
    (RULE, "a hidden user is shown", "!isUnknown && !isHidden(um, user.getUserHandle())", "!isUnknown"),
    (RULE, "nobody is hidden by the id", "userId >= 0 && !mShown.contains(userId)", "false"),
    (RULE, "what is for all users is hidden", "userId >= 0 && ", ""),
    (LOCK, "the admin of a hidden profile is named", "if (HiddenUsers.isHidden(UserManager.get(context), user)) {", "if (false) {"),
    (LOCK, "a rule that only a hidden admin has opens the setting", "isAdminHidden = true;", ""),
    (LOCK, "an admin beside a hidden one is not named", "enforcedAdmin == null && isAdminHidden", "isAdminHidden"),
    (LOCK, "the owner of a hidden profile is named", "if (!HiddenUsers.isHidden(UserManager.get(context), user)) {", "if (true) {"),
    (LOCK, "a complexity that only a hidden owner has crashes", "isOwnerHidden = true;", ""),
    (APP + "applications/ProcStatsData.java", "Memory has a process of a hidden user",
     "!shownUsers.contains(UserHandle.getUserId(pkgUids.keyAt(iu)))", "false"),
    (APP + "accounts/AccountPreferenceController.java", "the title of the accounts counts a hidden profile",
     "HiddenUsers.getShownProfiles(mUm)", "mUm.getProfiles(UserHandle.myUserId())"),
    (APP + "users/AutoSyncDataPreferenceController.java", "the one switch for sync counts a hidden profile",
     "HiddenUsers.getShownProfiles(mUserManager)", "mUserManager.getProfiles(UserHandle.myUserId())"),
    (APP + "users/AutoSyncPersonalDataPreferenceController.java", "the personal switch for sync counts a hidden profile",
     "HiddenUsers.getShownProfiles(mUserManager)", "mUserManager.getProfiles(android.os.UserHandle.myUserId())"),
    (APP + "MainClear.java", "the headings of the reset count a hidden profile",
     "HiddenUsers.getShownProfiles(um)", "um.getProfiles(UserHandle.myUserId())"),
    (APP + "MainClear.java", "the warning of the reset counts a hidden user",
     "HiddenUsers.getShownUsers(um)", "um.getUsersForUiDisplay(true)"),
    (APP + "datausage/lib/AppDataUsageRepository.kt", "data use without traffic lists a hidden user",
     "if (hiddenUsers.hides(UserHandle.getUserId(uid))) continue", ""),
    (APP + "datausage/lib/AppDataUsageRepository.kt", "data use names a hidden user",
     "uid >= Process.FIRST_APPLICATION_UID && hiddenUsers.hides(userId)", "false"),
    (APP + "datausage/lib/AppDataUsageRepository.kt", "data use of a removed user is lost",
     "isHidden && context.userManager.getUserInfo(userId) != null", "isHidden"),
    (APP + "datausage/lib/AppDataUsageRepository.kt", "data use names a profile that went a moment ago",
     "userId in profileIds && !isHidden", "userId in profileIds"),
    (APP + "applications/appops/AppOpsState.java", "the background check has an app of a hidden user",
     "hiddenUsers.hides(UserHandle.getUserId(pkgOps.getUid()))", "false"),
    (APP + "language/OnDeviceRecognitionPreferenceController.java", "speech asks for a hidden profile",
     "userHandles.removeIf(user -> HiddenUsers.isHidden(userManager, user));", ""),
    (APP + "privacy/EnableContentCaptureWithServiceSettingsPreferenceController.java", "content capture asks for a hidden profile",
     "userHandles.removeIf(user -> HiddenUsers.isHidden(userManager, user));", ""),
    (APP + "notification/modes/ZenModePrioritySendersPreferenceController.java", "contacts ask for a hidden profile",
     "userProfiles.removeIf(user -> HiddenUsers.isHidden(mUserManager, user));", ""),
    (APP + "fuelgauge/batterytip/BatteryTipUtils.java", "a restricted app of a hidden profile counts",
     "userHandles.removeIf(user -> HiddenUsers.isHidden(userManager, user));", ""),
    (APP + "nfc/PaymentBackend.java", "a payment app of a hidden profile is listed",
     "userHandles.removeIf(user -> HiddenUsers.isHidden(um, user));", ""),
    (APP + "notification/BundleManageAppsPreferenceController.java", "the summary of bundles counts a hidden profile",
     "HiddenUsers.isHidden(mUserManager, userHandle)", "false"),
    (APP + "notification/SummarizationManageAppsPreferenceController.java", "the summary of summaries counts a hidden profile",
     "HiddenUsers.isHidden(mUserManager, userHandle)", "false"),
    (APP + "notification/history/NotificationStation.java", "the log has a notification of a hidden user",
     "hiddenUsers.hides(sbn.getUserId())", "false"),
    (APP + "development/MockLocationAppPreferenceController.java", "the mock location app of a hidden user is named",
     "\n                        && !hiddenUsers.hides(UserHandle.getUserId(packageOp.getUid()))", ""),
    (APP + "TrustedCredentialsFragment.java", "a hidden profile has a group of certificates",
     "if (Utils.shouldHideUser(profile, mUserManager)) {", "if (false) {"),
    (APP + "TrustedCredentialsFragment.java", "a load that fails takes the sections away",
     "int n = mCertHoldersByUserId.size();",
     "if (certHolders.size() == 0) mCertHoldersByUserId.clear();\n                int n = mCertHoldersByUserId.size();"),
    (APP + "TrustedCredentialsFragment.java", "a load takes the certificates by position",
     "certHolders.get(\n                            mCertHoldersByUserId.keyAt(i), new ArrayList<>())", "i < certHolders.size() ? certHolders.valueAt(i) : new ArrayList<>()"),
    (APP + "notification/app/NotificationSettings.java", "the notification page opens for a hidden user",
     "new HiddenUsers(mPm, UserManager.get(mContext)).hides(UserHandle.getUserId(uid))", "false"),
    (APP + "spa/app/appinfo/PackageInfoPresenter.kt", "App Info opens for a hidden user", "hiddenUsers.hides(userId) || ", ""),
    (RULE, "a space of another owner is shown", "(info.isPrivateProfile() || info.isAppSlotProfile())", "info.isAppSlotProfile()"),
    (RULE, "a slot of another owner is shown", "(info.isPrivateProfile() || info.isAppSlotProfile())", "info.isPrivateProfile()"),
    (RULE, "a work profile of another owner is hidden", "(info.isPrivateProfile() || info.isAppSlotProfile())", "info.isProfile()"),
    (RULE, "the own slots and space are hidden", "\n                && !um.isSameProfileGroup(UserHandle.myUserId(), info.id)", ""),
    (RULE, "an app that a shown user has too is hidden", "for (int user : mShown) {", "for (int user : new ArrayList<Integer>()) {"),
    (RULE, "an app that only the user itself lacks is hidden", "// the next user", "return true;"),
    (RULE, "no app is hidden", "        return true;\n    }\n}", "        return false;\n    }\n}"),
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
    (RULE, "the decoy is told of the owner", "um.getUsersForUiDisplay(true /* excludeDying */)) {\n            if (", "um.getAliveUsers()) {\n            if ("),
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
    (APP + "SettingsApplication.java", "nobody watches the pages",
     "com.android.settings.privatespace.PrivateSpacePages.watch(this);", ""),
    (PAGES, "a page stays after the lock", "List.copyOf(mSawSpace).forEach(Activity::finishAndRemoveTask);", ""),
    (PAGES, "a page from before the space opened stays", "mOnScreen.forEach(this::seesSpace);", ""),
    (PAGES, "a page that comes back stays", "} else if (mSawSpace.contains(activity)) {", "} else if (false) {"),
    (PAGES, "every page closes", "} else if (mSawSpace.contains(activity)) {", "} else {"),
    (PAGES, "a page that is made again stays", "savedInstanceState != null && savedInstanceState.getBoolean(SAW_SPACE)", "false"),
    (PAGES, "every page that is made again closes", " && savedInstanceState.getBoolean(SAW_SPACE)", ""),
    (PAGES, "a page does not say in its state that it saw the space", "outState.putBoolean(SAW_SPACE, true);", ""),
    (PAGES, "every page says in its state that it saw the space", "if (mSawSpace.contains(activity)) {\n            outState", "if (true) {\n            outState"),
    (PAGES, "a page that was left counts as seen", "mOnScreen.remove(activity);", ""),
    (PAGES, "recent apps have a picture", "activity.setRecentsScreenshotEnabled(false);", ""),
    (PAGES, "the setup closes itself", "!(activity instanceof PrivateSpaceSetupActivity) && ", ""),
    (PAGES, "every own profile counts as the space", ".anyMatch(UserInfo::isPrivateProfile)", ".count() > 0"),
    (PAGES, "a locked space counts as open", "HiddenUsers.getShownProfiles(mUserManager)", "mUserManager.getProfiles(android.os.UserHandle.myUserId())"),
    (PAGES, "the lock is not heard", "new IntentFilter(Intent.ACTION_PROFILE_UNAVAILABLE)", "new IntentFilter()"),
    (PAGES, "the opening is not heard", "filter.addAction(Intent.ACTION_PROFILE_AVAILABLE);", ""),
    (PAGES, "the removal is not heard", "filter.addAction(Intent.ACTION_PROFILE_REMOVED);", ""),
]
if len(sys.argv) > 3:
    MUTANTS = [m for m in MUTANTS if re.search(sys.argv[3], f"{m[0]}: {m[1]}")]


def run(sources, **env):
    # With ".*" run.sh leaves out the list of the places, which would see the text of a mutant and not what it does.
    return subprocess.run(["bash", str(HERE / "run.sh"), *map(str, sources), ".*"], capture_output=True, text=True,
                          env=os.environ | env)


BUILT = tempfile.TemporaryDirectory()
if (base := run(SOURCES, KEEP=BUILT.name)).returncode:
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
        result = run([copy if i == which else s for i, s in enumerate(SOURCES)], BUILT=BUILT.name)
    if result.returncode == 0:
        print(f"SURVIVED: {what}")
        survived += 1
    elif "does not compile" in result.stdout or " passed" not in result.stdout:
        print(f"INVALID MUTANT (no run): {what}\n{result.stdout[:600]}")
        survived += 1

print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
