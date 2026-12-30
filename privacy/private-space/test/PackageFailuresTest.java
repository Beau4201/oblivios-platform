// SPDX-License-Identifier: Apache-2.0
package com.android.server.pm;

import java.util.List;

/** Which installs and uninstalls reach the security log or statsd (REB-134, REB-154, REB-160, REB-206, REB-207). */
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
        if (installerUid < 100000) {
            try {
                uninstallFailed(userId, 0);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }
        become(later);
        for (Runnable r; (r = BackgroundThread.sPosted.poll()) != null; ) r.run();
        final int expected = !logged ? 0 : installerUid < 100000 ? 2 : 1;
        if (SecurityLog.sWritten != expected) {
            sFailed++;
            System.out.println("FAIL: " + what + (logged ? " is not logged" : " reaches the security log"));
        }
    }

    /** A device that starts with these users. */
    private static void users(UserInfo... users) {
        try {
            final var seen = PrivateSpaceStats.class.getDeclaredField("sSeen");
            seen.setAccessible(true);
            seen.setBoolean(null, false);
            final var register = PrivateSpaceStats.class.getDeclaredMethod("onUserRegistered", boolean.class);
            for (UserInfo user : users) register.invoke(null, user.isPrivateProfile());
        } catch (ReflectiveOperationException e) {
            // Before REB-206 the list of users was asked.
        }
        become(users);
    }

    /** The list of users changes, on a device that keeps running. */
    private static void become(UserInfo... users) {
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
        removedBy(what, 1000, told.length != 0, userId, removedUsers, told);
    }

    private static void removedBy(String what, int callingUid, boolean logged, int userId, int[] removedUsers,
            int... told) {
        final PackageRemovedInfo info = new PackageRemovedInfo();
        info.mRemovedUsers = removedUsers;
        SecurityLog.sWritten = FrameworkStatsLog.sWritten = 0;
        FrameworkStatsLog.sUsers = new int[0];
        PackageMetrics.onUninstallSucceeded(info, 0, userId, false, callingUid);
        final int expected = told.length == 0 ? 0 : 1;
        if (SecurityLog.sWritten != (logged ? 1 : 0) || FrameworkStatsLog.sWritten != expected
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

    /** As DeletePackageHelper reports it; with the flags where the source takes them. */
    private static void uninstallFailed(int userId, int deleteFlags) throws Exception {
        for (var method : PackageMetrics.class.getDeclaredMethods()) {
            if (method.getName().equals("onUninstallFailed")) {
                method.setAccessible(true);
                method.invoke(null, java.util.Arrays.copyOf(new Object[] {"app", 1L, userId, deleteFlags},
                        method.getParameterCount()));
            }
        }
    }

    private static void deleted(String what, boolean logged, int userId, int deleteFlags) throws Exception {
        SecurityLog.sWritten = 0;
        uninstallFailed(userId, deleteFlags);
        for (Runnable r; (r = BackgroundThread.sPosted.poll()) != null; ) r.run();
        if (SecurityLog.sWritten != (logged ? 1 : 0)) {
            sFailed++;
            System.out.println("FAIL: " + what + (logged ? " is not logged" : " reaches the security log"));
        }
    }

    /** A removal of one user that the uninstall for all users makes (DeletePackageHelper), where it fails. */
    private static void part(String what, Runnable removal) {
        SecurityLog.sWritten = 0;
        removal.run();
        for (Runnable r; (r = BackgroundThread.sPosted.poll()) != null; ) r.run();
        if (SecurityLog.sWritten != 0) {
            sFailed++;
            System.out.println("FAIL: " + what + " reaches the security log");
        }
    }

    /** The two statsd atoms of an install that failed for {@code userId}: whether they name the package. */
    private static void stats(String what, boolean named, int userId) throws Exception {
        final var stats = PackageMetrics.class.getDeclaredMethod("reportInstallationStats", boolean.class);
        final var session = new PackageInstallerSession();
        final var loader = PackageInstallerSession.class.getDeclaredMethod("logDataLoaderInstallationSession",
                int.class);
        stats.setAccessible(true);
        loader.setAccessible(true);
        InstallRequest.sUserId = userId;
        session.userId = userId;
        session.mInstallerUid = 10001;
        FrameworkStatsLog.sNames.clear();
        stats.invoke(new PackageMetrics(new InstallRequest(10001, null)), false);
        loader.invoke(session, -1);
        final var expected = java.util.Arrays.asList(named ? "app" : null, named ? "app" : null);
        if (FrameworkStatsLog.sNames.size() != 2
                || FrameworkStatsLog.sNames.stream().anyMatch(n -> named ? n == null : n != null && !n.isEmpty())) {
            sFailed++;
            System.out.println("FAIL: " + what + (named ? " is not named " : " is named ") + FrameworkStatsLog.sNames
                    + " for " + expected);
        }
    }

    /** The atom of a session, which names its user, its installer and the app. */
    private static void session(String what, boolean told, int userId, int installerUid) throws Exception {
        final var report = SessionMetrics.class.getDeclaredMethod("reportStats");
        report.setAccessible(true);
        FrameworkStatsLog.sNames.clear();
        report.invoke(new SessionMetrics(userId, installerUid));
        told(what, told, FrameworkStatsLog.sNames.size());
    }

    /** The atom of a component that is switched on or off, which names the app and the caller by their uids. */
    private static void component(String what, boolean told, int uid, int callingUid) {
        FrameworkStatsLog.sStates = 0;
        PackageMetrics.reportComponentStateChanged(null,
                List.of(new PackageMetrics.ComponentStateMetrics(uid, callingUid)), UserHandle.getUserId(uid));
        told(what, told, FrameworkStatsLog.sStates);
    }

    private static void told(String what, boolean told, int written) {
        if (written != (told ? 1 : 0)) {
            sFailed++;
            System.out.println("FAIL: " + what + (told ? " is not told" : " is told"));
        }
    }

    public static void main(String[] args) throws Exception {
        final int phone = 10001;
        final int inSpace = 11 * 100000 + phone;
        users(OWNER, SECONDARY, SPACE);
        check("a failure for the owner", true, 0, phone);
        check("a failure for a secondary user", true, 10, phone);
        check("a failure without a known installer", true, 0, -1);
        check("a failure for a Private Space", false, 11, phone);
        check("a failure for all users beside a Private Space", false, UserHandle.USER_ALL, phone);
        check("a failure for a removed user", false, REMOVED, phone);
        check("a failure for a user id that names nobody", false, -10000, phone);
        check("a failure by an installer of a Private Space", false, 0, inSpace);
        check("a failure by an installer of a removed user", false, 0, REMOVED * 100000 + phone);
        removed("an uninstall for the owner", 0, new int[] {0}, 0);
        removed("an uninstall for a Private Space", 11, new int[] {11});
        removed("an uninstall for a removed user", REMOVED, new int[] {REMOVED});
        removedBy("an uninstall for the owner that an app of a Private Space asks for", inSpace, false, 0,
                new int[] {0});
        removed("an uninstall for all users that took it from a removed one", UserHandle.USER_ALL,
                new int[] {0, 11, REMOVED}, 0);
        installed("an install for the owner", true, 0, phone, 0);
        installed("an install for a Private Space", false, 11, phone, 11);
        installed("an install for a removed user", false, REMOVED, phone, REMOVED);
        installed("an install for all users that reached only a removed one", false, UserHandle.USER_ALL, phone,
                REMOVED);
        installed("an install without a known installer", true, 0, -1, 0);
        session("a session of the owner", true, 0, phone);
        session("a session of a secondary user", true, 10, 10 * 100000 + phone);
        session("a session of a Private Space", false, 11, inSpace);
        session("a session of a removed user", false, REMOVED, phone);
        session("a session of the owner by an installer of a Private Space", false, 0, inSpace);
        session("a session for all users beside a Private Space", false, UserHandle.USER_ALL, phone);
        component("a component of the owner", true, phone, phone);
        component("a component of a Private Space", false, inSpace, inSpace);
        component("a component of the owner that an app of a Private Space switches", false, phone, inSpace);
        sPartial = SPACE.id();
        check("a failure for all users while a space is being made or removed", false, UserHandle.USER_ALL, phone);
        sPartial = 0;
        later("a failure for all users beside a space that is gone before it is written", false, UserHandle.USER_ALL,
                phone, OWNER, SECONDARY);
        deleted("a delete for all users that is only reported when the space is gone", false, 0,
                PackageManager.DELETE_ALL_USERS);
        check("a failure for all users that is only checked when the space is gone", false, UserHandle.USER_ALL, phone);
        session("a session for all users that ends when the space is gone", false, UserHandle.USER_ALL, phone);
        deleted("a delete for the owner alone after a space", true, 0, 0);
        users(OWNER, SECONDARY, SPACE);
        later("a failure of a space that is gone before it is written", false, SPACE.id(), phone, OWNER, SECONDARY);
        users(OWNER, SECONDARY, SPACE);
        later("a failure by an installer of a space that is gone before it is written", false, 0, inSpace, OWNER,
                SECONDARY);
        users(OWNER, SECONDARY);
        later("a failure for all users without a space, as it is reported", true, UserHandle.USER_ALL, phone,
                OWNER, SECONDARY);
        check("a failure for all users without a Private Space", true, UserHandle.USER_ALL, phone);
        session("a session for all users without a space", true, UserHandle.USER_ALL, phone);
        deleted("a delete for all users that fails with the owner's id, without a space", true, 0,
                PackageManager.DELETE_ALL_USERS);
        stats("a failed install for all users without a space", true, UserHandle.USER_ALL);
        users(OWNER, SECONDARY, SPACE);
        deleted("a delete for all users that fails with the owner's id beside a space", false, 0,
                PackageManager.DELETE_ALL_USERS);
        deleted("a delete for all users that fails with another user's id beside a space", false, 10,
                PackageManager.DELETE_ALL_USERS);
        deleted("a delete for the owner alone beside a space", true, 0, 0);
        part("the removal from a slot that is a part of a delete for all users beside a space",
                () -> new DeletePackageHelper().slots(new int[] {10}, PackageManager.DELETE_ALL_USERS));
        part("the removal of one user where another blocks a delete for all users beside a space",
                () -> new DeletePackageHelper().blocked(new int[] {0, 10}, new int[] {10}, PackageManager.DELETE_ALL_USERS));
        stats("a failed install for the owner beside a space", true, 0);
        stats("a failed install for all users beside a space", false, UserHandle.USER_ALL);
        LocalServices.sUsers = null;
        check("a failure before the user manager is there", false, 0, phone);
        session("a session before the user manager is there", false, 0, phone);
        component("a component before the user manager is there", false, phone, phone);
        System.out.println(sFailed == 0 ? "OK" : sFailed + " failed");
        System.exit(sFailed == 0 ? 0 : 1);
    }
}
