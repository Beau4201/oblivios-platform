#!/bin/bash
# Runs the methods of PackageMetrics that write an install or uninstall to the security log or to statsd, and the report
# of SessionMetrics, cut out of their source, for every kind of user and installer (PackageFailuresTest.java). The
# classes around them are stubs, written below; PrivateSpaceStats is the real one.
# Usage: run-package-failures.sh <frameworks/base with the patches>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=$1/services/core/java/com/android/server/pm/PackageMetrics.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

PIS=$1/services/core/java/com/android/server/pm/PackageInstallerSession.java
{
    echo 'package com.android.server.pm;
final class PackageInstallerSession {
    static final int INSTALL_SUCCEEDED = 1, INVALID_UID = -1;
    int userId, mInstallerUid; long createdMillis;
    final Pm mPm = new Pm();
    static final class Pm { Pm snapshotComputer() { return this; } int getPackageUid(String p, long f, int u) { return 0; } }
    String getPackageName() { return "app"; } boolean isAdbInstall() { return false; }
    boolean isIncrementalInstallation() { return true; } long getApksSize(String p) { return 0; }'
    awk '/^    private void logDataLoaderInstallationSession\(/ { on = 1 } on { print } /^    }/ { on = 0 }' "$PIS"
    echo '}'
} > "$OUT/PackageInstallerSession.java"

# What reportStats asks before it reads its times; the atom with its 70 fields is one line here.
{
    echo 'package com.android.server.pm;
record SessionMetrics(int mUserId, int mInstallerUid) {'
    awk '/^    private void reportStats\(\) \{/ { on = 1 } on && /final long sessionIdleDurationMillis/ { exit } on { print }' \
        "$1/services/core/java/com/android/server/pm/SessionMetrics.java"
    echo '        FrameworkStatsLog.sNames.add("app");
    }
}'
} > "$OUT/SessionMetrics.java"
grep -q 'void reportStats' "$OUT/SessionMetrics.java"

{
    echo 'package com.android.server.pm;
import java.util.*;
@interface Nullable {}
@interface NonNull {}
@interface UserIdInt {}
record UserInfo(int id, boolean isPrivateProfile) {}
final class UserHandle { static final int USER_ALL = -1; static int getUserId(int uid) { return uid / 100000; }
    static int getUid(int user, int app) { return user * 100000 + app; } }
final class ActivityManager { static int getCurrentUser() { return 0; } }
interface UserManagerInternal { UserInfo getUserInfo(int id); List<UserInfo> getUsers(boolean excludeDying);
    UserInfo[] getUserInfos(); default int[] getUserTypesForStatsd(int[] users) { return null; } }
final class BackgroundThread { static final ArrayDeque<Runnable> sPosted = new ArrayDeque<>(); static BackgroundThread getHandler() {
    return new BackgroundThread(); } void post(Runnable r) { sPosted.add(r); } }
record Pkg(String getPackageName, long getLongVersionCode) { String getPath() { return "/"; } }
record PackageLite(String getPackageName, long getVersionCode) {}
final class Computer {}
final class Pair<A, B> { final A first; final B second; Pair(A a, B b) { first = a; second = b; } }
final class SigningDetails { boolean isPqcSigned() { return false; } }
final class LocalServices { static UserManagerInternal sUsers; static <T> T getService(Class<T> c) { return c.cast(sUsers); } }
final class SecurityLog { static final int TAG_PACKAGE_UNINSTALL_FAILED = 1, TAG_PACKAGE_INSTALL_FAILED = 2,
        TAG_PACKAGE_UNINSTALLED = 3, TAG_PACKAGE_INSTALLED = 4, TAG_PACKAGE_UPDATED = 5; static int sWritten;
    static boolean isLoggingEnabled() { return true; } static void writeEvent(int tag, Object... o) { sWritten++; } }
final class FrameworkStatsLog { static final int PACKAGE_UNINSTALLATION_REPORTED = 1,
        PACKAGE_INSTALLATION_SESSION_REPORTED = 2, PACKAGE_INSTALLER_V2_REPORTED = 3, COMPONENT_STATE_CHANGED_REPORTED = 4;
    static int sWritten, sStates; static int[] sUsers;
    /** The package name of each atom of an install. */
    static final List<String> sNames = new ArrayList<>();
    static void write(int atom, int uid, int[] users, Object... o) { sWritten++; sUsers = users; }
    static void write(int atom, int session, String name, Object... o) { sNames.add(name); }
    static void write(int atom, boolean incremental, String name, Object... o) { sNames.add(name); }
    static void write(int atom, int uid, int was, int is, boolean launcher, boolean app, int caller) { sStates++; } }
final class PackageManager { static final int DELETE_SUCCEEDED = 1, DELETE_ALL_USERS = 2, DELETE_FAILED_OWNER_BLOCKED = -4; }
final class Slog { static void w(String tag, String message) {} static void d(String tag, String message) {} }
final class ArrayUtils { static boolean contains(int[] all, int one) { return Arrays.stream(all).anyMatch(i -> i == one); } }
final class PackageRemovedInfo { boolean mIsUpdate, mIsRemovedPackageSystemUpdate, mRemovedForAllUsers; int mUid = 10001;
    int[] mRemovedUsers, mOrigUsers; String mRemovedPackage = "app"; long mRemovedPackageVersionCode; }
record PackageSetting(String getPackageName, long getVersionCode) { java.io.File getPath() { return null; } }
final class PackageDetails {}
final class PackageDetailsCodec { static byte[] encode(PackageDetails d) { return null; } }
final class PackageMetricsHelper {
    static PackageDetails getPackageDetailsForUninstallFailed(String p, long v, int u) { return null; }
    static PackageDetails getPackageDetailsForInstallFailed(InstallRequest r, String p, long v, int u) { return null; } }
record InstallRequest(int getInstallerPackageUid, int[] getNewUsers) { boolean isInstallReplace() { return false; }
    static int sUserId; int getUserId() { return sUserId; } String getName() { return "app"; }
    Pkg getPkg() { return null; } Pkg getParsedPackage() { return null; } PackageLite getPackageLite() { return null; }
    PackageSetting getScannedPackageSetting() { return new PackageSetting("app", 1); }
    int[] getOriginUsers() { return null; } boolean isInstallFromAdb() { return false; } boolean isInstallForUsers() { return false; }
    SigningDetails getSigningDetails() { return null; } int getSessionId() { return 1; } int getAppId() { return 10001; }
    int getReturnCode() { return -1; } int getInternalErrorCode() { return 0; } int getInstallFlags() { return 0; }
    int getDataLoaderType() { return 0; } int getRequireUserAction() { return 0; } boolean isInstantInstall() { return false; }
    boolean isInstallSystem() { return false; } boolean isInstallInherit() { return false; }
    boolean isInstallMove() { return false; } int getAppImportance() { return 0; } }
final class PackageMetrics {
    private final InstallRequest mInstallRequest;
    private static final String TAG = "";
    private final long mInstallStartTimestampMillis = 0;
    PackageMetrics(InstallRequest r) { mInstallRequest = r; }
    private Pair<int[], long[]> getInstallStepDurations() { return new Pair<>(null, null); }
    private long getApksSize(java.io.File f) { return 0; }
    record ComponentStateMetrics(int mUid, int mCallingUid) {
        static final int mComponentOldState = 0, mComponentNewState = 1; static final boolean mIsForWholeApp = true;
        boolean isLauncherActivity(Computer c, int userId) { return false; } }'
    awk '/^    (public |private )?(static )?(void|boolean|int|int\[\]) (isPrivateProfileUser|mayFailInPrivateSpace|mayTellOfPrivateSpace(Uid)?|withoutPrivateProfileUsers|getUid|onInstallFailed|onUninstallFailed|onUninstallSucceeded|report(Uni|I)nstallation(Failure)?ToSecurityLog|reportInstallationStats|reportComponentStateChanged)\(/ { on = 1 }
        on { print } /^    }/ { on = 0 }' "$SRC" |
        sed -e 's/android\.app\.admin\.flags\.Flags\.packageFailureSecurityLoggingEnabled()/true/' \
            -e 's/android\.security\.Flags\.apkPqcHybridSigning()/false/' -e 's/new File(pkg\.getPath())/new java.io.File(pkg.getPath())/' -e 's/AndroidPackage pkg/Pkg pkg/'
    echo '}'
} > "$OUT/PackageMetrics.java"
[ "$(grep -cE '^    (public |private )?(static )?[a-z\[]+\]? [A-Za-z]+\(' "$OUT/PackageMetrics.java")" -ge 13 ]

grep -q 'void logDataLoaderInstallationSession' "$OUT/PackageInstallerSession.java"

# The two places that make a delete for all users out of removals of one user, cut out of DeletePackageHelper.
DPH=$1/services/core/java/com/android/server/pm/DeletePackageHelper.java
{
    echo 'package com.android.server.pm;
final class DeletePackageHelper {
    private static final int DELETE_SUCCEEDED = PackageManager.DELETE_SUCCEEDED;
    private static final String TAG = "";
    // As the source: the public call reports as its own flags, the private one as those of the request.
    int deletePackageX(String p, long v, int userId, int flags, boolean bySystem, int uid) {
        return deletePackageX(p, v, userId, flags, bySystem, uid, flags);
    }
    int deletePackageX(String p, long v, int userId, int flags, boolean bySystem, int uid, int requestFlags) {
        PackageMetrics.onUninstallFailed(p, v, userId, requestFlags);
        return 0;
    }
    int slots(int[] appSlots, int deleteFlags) {
        final int requestFlags = deleteFlags, callingUid = 0;
        final boolean removedBySystem = false;
        final String packageName = "app";
        final long versionCode = 1;'
    awk '/^        for \(int appSlot : appSlots\) \{/ { on = 1 } on { print } on && /^        }/ { exit }' "$DPH"
    echo '        return DELETE_SUCCEEDED;
    }
    int blocked(int[] users, int[] blockUninstallUserIds, int deleteFlags) {
        final int callingUid = 0;
        int returnCode = 0;
        final String internalPackageName = "app";
        final long versionCode = 1;'
    awk '/final int userFlags = / { on = 1 } on { print } on && /DELETE_FAILED_OWNER_BLOCKED;/ { exit }' "$DPH"
    echo '        return returnCode;
    }
}'
} > "$OUT/DeletePackageHelper.java"
grep -q 'int appSlot : appSlots' "$OUT/DeletePackageHelper.java"
grep -q 'final int userFlags' "$OUT/DeletePackageHelper.java"

javac --release 17 -nowarn -d "$OUT" "$OUT/PackageMetrics.java" "$OUT/PackageInstallerSession.java" \
    "$OUT/SessionMetrics.java" "$1/services/core/java/com/android/server/pm/PrivateSpaceStats.java" \
    "$OUT/DeletePackageHelper.java" "$T/PackageFailuresTest.java"
java -ea -cp "$OUT" com.android.server.pm.PackageFailuresTest
# The stubs above stand for the two calls; here the source is held to them: all five reports of deletePackageX are
# those of the request.
[ "$(awk '/^    private int deletePackageX\(/ { on = 1 } on { print } on && /^    }/ { exit }' "$DPH" | tr '\n' ' ' |
    grep -o 'onUninstallFailed([^;]*;' | grep -c 'requestFlags)')" = 5 ] ||
    { echo 'FAIL: deletePackageX does not report as the request'; exit 1; }
