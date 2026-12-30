// SPDX-License-Identifier: Apache-2.0
package com.android.server.pm;

import java.util.List;

/** Which installs and uninstalls reach the security log or statsd (REB-134, REB-154, REB-160). */
public final class PackageFailuresTest {
    private static final UserInfo OWNER = new UserInfo(0, false);
    private static final UserInfo SECONDARY = new UserInfo(10, false);
    private static final UserInfo SPACE = new UserInfo(11, true);
    private static final int REMOVED = 12;

    private static int sFailed;
    /** A user that is being made or removed: the list of users leaves it out. */
    private static int sPartial;

    /** A failed install and uninstall as they are reported, and written after the users have become {@code later}. */
    private static void later(String what, boolean logged, int userId, int installerUid, UserInfo... later) {
        SecurityLog.sWritten = 0;
        InstallRequest.sUserId = userId;
        new PackageMetrics(new InstallRequest(installerUid, null)).onInstallFailed();
        if (installerUid < 100000) PackageMetrics.onUninstallFailed("app", 1L, userId);
        users(later);
        for (Runnable r; (r = BackgroundThread.sPosted.poll()) != null; ) r.run();
        final int expected = !logged ? 0 : installerUid < 100000 ? 2 : 1;
        if (SecurityLog.sWritten != expected) {
            sFailed++;
            System.out.println("FAIL: " + what + (logged ? " is not logged" : " reaches the security log"));
        }
    }

    private static void users(UserInfo... users) {
        LocalServices.sUsers = new UserManagerInternal() {
            @Override
            public UserInfo getUserInfo(int id) {
                return List.of(users).stream().filter(u -> u.id() == id).findFirst().orElse(null);
            }

            @Override
            public List<UserInfo> getUsers(boolean excludeDying) {
                return List.of(users).stream().filter(u -> u.id() != sPartial).toList();
            }

            @Override
            public UserInfo[] getUserInfos() {
                return users;
            }
        };
    }

    private static void check(String what, boolean logged, int userId, int installerUid) throws Exception {
        final var install = PackageMetrics.class.getDeclaredMethod(
                "reportInstallationFailureToSecurityLog", String.class, long.class, int.class);
        final var uninstall = PackageMetrics.class.getDeclaredMethod(
                "reportUninstallationFailureToSecurityLog", String.class, long.class, int.class);
        install.setAccessible(true);
        uninstall.setAccessible(true);
        SecurityLog.sWritten = 0;
        install.invoke(new PackageMetrics(new InstallRequest(installerUid, null)), "app", 1L, userId);
        if (installerUid < 100000) uninstall.invoke(null, "app", 1L, userId);
        final int expected = !logged ? 0 : installerUid < 100000 ? 2 : 1;
        if (SecurityLog.sWritten != expected) {
            sFailed++;
            System.out.println("FAIL: " + what + (logged ? " is not logged" : " reaches the security log"));
        }
    }

    /** An uninstall that succeeded, and the users that its atom names. */
    private static void removed(String what, int userId, int[] removedUsers, int... told) {
        final PackageRemovedInfo info = new PackageRemovedInfo();
        info.mRemovedUsers = removedUsers;
        SecurityLog.sWritten = FrameworkStatsLog.sWritten = 0;
        FrameworkStatsLog.sUsers = new int[0];
        PackageMetrics.onUninstallSucceeded(info, 0, userId, false, 1000);
        final int expected = told.length == 0 ? 0 : 1;
        if (SecurityLog.sWritten != expected || FrameworkStatsLog.sWritten != expected
                || !java.util.Arrays.equals(FrameworkStatsLog.sUsers, told)) {
            sFailed++;
            System.out.println("FAIL: " + what + (expected == 0 ? " is told" : " is not told as it should be"));
        }
    }

    private static void installed(String what, boolean logged, int userId, int installerUid, int... newUsers)
            throws Exception {
        final var method = PackageMetrics.class.getDeclaredMethod("reportInstallationToSecurityLog", int.class);
        method.setAccessible(true);
        SecurityLog.sWritten = 0;
        method.invoke(new PackageMetrics(new InstallRequest(installerUid, newUsers)), userId);
        if (SecurityLog.sWritten != (logged ? 1 : 0)) {
            sFailed++;
            System.out.println("FAIL: " + what + (logged ? " is not logged" : " reaches the security log"));
        }
    }

    public static void main(String[] args) throws Exception {
        final int phone = 10001;
        users(OWNER, SECONDARY, SPACE);
        check("a failure for the owner", true, 0, phone);
        check("a failure for a secondary user", true, 10, phone);
        check("a failure without a known installer", true, 0, -1);
        check("a failure for a Private Space", false, 11, phone);
        check("a failure for all users beside a Private Space", false, UserHandle.USER_ALL, phone);
        check("a failure for a removed user", false, REMOVED, phone);
        check("a failure for a user id that names nobody", false, -10000, phone);
        check("a failure by an installer of a Private Space", false, 0, 11 * 100000 + phone);
        check("a failure by an installer of a removed user", false, 0, REMOVED * 100000 + phone);
        removed("an uninstall for the owner", 0, new int[] {0}, 0);
        removed("an uninstall for a Private Space", 11, new int[] {11});
        removed("an uninstall for a removed user", REMOVED, new int[] {REMOVED});
        removed("an uninstall for all users that took it from a removed one", UserHandle.USER_ALL,
                new int[] {0, 11, REMOVED}, 0);
        installed("an install for the owner", true, 0, phone, 0);
        installed("an install for a Private Space", false, 11, phone, 11);
        installed("an install for a removed user", false, REMOVED, phone, REMOVED);
        installed("an install for all users that reached only a removed one", false, UserHandle.USER_ALL, phone,
                REMOVED);
        installed("an install without a known installer", true, 0, -1, 0);
        sPartial = SPACE.id();
        check("a failure for all users while a space is being made or removed", false, UserHandle.USER_ALL, phone);
        sPartial = 0;
        later("a failure for all users beside a space that is gone before it is written", false, UserHandle.USER_ALL,
                phone, OWNER, SECONDARY);
        users(OWNER, SECONDARY, SPACE);
        later("a failure of a space that is gone before it is written", false, SPACE.id(), phone, OWNER, SECONDARY);
        users(OWNER, SECONDARY, SPACE);
        later("a failure by an installer of a space that is gone before it is written", false, 0,
                11 * 100000 + phone, OWNER, SECONDARY);
        users(OWNER, SECONDARY);
        later("a failure for all users without a space, as it is reported", true, UserHandle.USER_ALL, phone,
                OWNER, SECONDARY);
        check("a failure for all users without a Private Space", true, UserHandle.USER_ALL, phone);
        LocalServices.sUsers = null;
        check("a failure before the user manager is there", false, 0, phone);
        System.out.println(sFailed == 0 ? "OK" : sFailed + " failed");
        System.exit(sFailed == 0 ? 0 : 1);
    }
}
