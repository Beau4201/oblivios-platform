#!/bin/bash
# Runs the methods of PackageMetrics that write an install or uninstall to the security log or to statsd, cut out of its
# source, for every kind of user and installer (PackageFailuresTest.java). The classes around them are stubs, written below.
# Usage: run-package-failures.sh <frameworks/base with the patches>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=$1/services/core/java/com/android/server/pm/PackageMetrics.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

{
    echo 'package com.android.server.pm;
import java.util.*;
@interface Nullable {}
record UserInfo(int id, boolean isPrivateProfile) {}
final class UserHandle { static final int USER_ALL = -1; static int getUserId(int uid) { return uid / 100000; }
    static int getUid(int user, int app) { return user * 100000 + app; } }
final class ActivityManager { static int getCurrentUser() { return 0; } }
interface UserManagerInternal { UserInfo getUserInfo(int id); List<UserInfo> getUsers(boolean excludeDying);
    UserInfo[] getUserInfos(); default int[] getUserTypesForStatsd(int[] users) { return null; } }
final class BackgroundThread { static final ArrayDeque<Runnable> sPosted = new ArrayDeque<>(); static BackgroundThread getHandler() {
    return new BackgroundThread(); } void post(Runnable r) { sPosted.add(r); } }
record Pkg(String getPackageName, long getLongVersionCode) {}
record PackageLite(String getPackageName, long getVersionCode) {}
final class LocalServices { static UserManagerInternal sUsers; static <T> T getService(Class<T> c) { return c.cast(sUsers); } }
final class SecurityLog { static final int TAG_PACKAGE_UNINSTALL_FAILED = 1, TAG_PACKAGE_INSTALL_FAILED = 2,
        TAG_PACKAGE_UNINSTALLED = 3, TAG_PACKAGE_INSTALLED = 4, TAG_PACKAGE_UPDATED = 5; static int sWritten;
    static boolean isLoggingEnabled() { return true; } static void writeEvent(int tag, Object... o) { sWritten++; } }
final class FrameworkStatsLog { static final int PACKAGE_UNINSTALLATION_REPORTED = 1; static int sWritten; static int[] sUsers;
    static void write(int atom, int uid, int[] users, Object... o) { sWritten++; sUsers = users; } }
final class PackageManager { static final int DELETE_SUCCEEDED = 1; }
final class PackageRemovedInfo { boolean mIsUpdate, mIsRemovedPackageSystemUpdate, mRemovedForAllUsers; int mUid = 10001;
    int[] mRemovedUsers, mOrigUsers; String mRemovedPackage = "app"; long mRemovedPackageVersionCode; }
record PackageSetting(String getPackageName, long getVersionCode) {}
final class PackageDetails {}
final class PackageDetailsCodec { static byte[] encode(PackageDetails d) { return null; } }
final class PackageMetricsHelper {
    static PackageDetails getPackageDetailsForUninstallFailed(String p, long v, int u) { return null; }
    static PackageDetails getPackageDetailsForInstallFailed(InstallRequest r, String p, long v, int u) { return null; } }
record InstallRequest(int getInstallerPackageUid, int[] getNewUsers) { boolean isInstallReplace() { return false; }
    static int sUserId; int getUserId() { return sUserId; } String getName() { return "app"; }
    Pkg getPkg() { return null; } Pkg getParsedPackage() { return null; } PackageLite getPackageLite() { return null; }
    PackageSetting getScannedPackageSetting() { return new PackageSetting("app", 1); } }
final class PackageMetrics {
    private final InstallRequest mInstallRequest;
    PackageMetrics(InstallRequest r) { mInstallRequest = r; }
    private void reportInstallationStats(boolean success) {}'
    awk '/^    (public |private )?(static )?(void|boolean|int|int\[\]) (isPrivateProfileUser|mayFailInPrivateSpace|withoutPrivateProfileUsers|getUid|onInstallFailed|onUninstallFailed|onUninstallSucceeded|report(Uni|I)nstallation(Failure)?ToSecurityLog)\(/ { on = 1 }
        on { print } /^    }/ { on = 0 }' "$SRC" |
        sed 's/android\.app\.admin\.flags\.Flags\.packageFailureSecurityLoggingEnabled()/true/'
    echo '}'
} > "$OUT/PackageMetrics.java"
[ "$(grep -cE '^    (public |private )?(static )?[a-z\[]+\]? [A-Za-z]+\(' "$OUT/PackageMetrics.java")" -ge 11 ]

javac --release 17 -nowarn -d "$OUT" "$OUT/PackageMetrics.java" "$T/PackageFailuresTest.java"
java -ea -cp "$OUT" com.android.server.pm.PackageFailuresTest
