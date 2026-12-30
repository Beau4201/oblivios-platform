package org.oblivios.test;

import android.content.pm.UserInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Process;
import android.os.UserManager;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The creation of a user, cut out of UserManagerService up to its number (REB-201, REB-179): two creations of the
 * shell at once take no place that the decoy takes in what the shell is told, and the system keeps its full quota.
 */
public final class DecoyCreationQuotaTest {
    private static final String SECONDARY = UserManager.USER_TYPE_FULL_SECONDARY;
    private static int broken;

    private static void check(String what, Object expected, Object answered) {
        if (!expected.equals(answered)) {
            System.out.println("broken: " + what + ": expected " + expected + ", got " + answered);
            broken++;
        }
    }

    /** One place is left for the shell: the system user, one secondary user and the decoy of four. */
    private static Users onePlaceForTheShell() {
        final Users users = new Users();
        users.add(0, UserManager.USER_TYPE_FULL_SYSTEM);
        users.add(10, SECONDARY);
        users.add(11, UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY);
        return users;
    }

    /** How many of two creations pass; with [together] both have asked before either has made a user. */
    private static int twice(Users users, int uid, boolean together) throws Exception {
        Binder.uid = uid;
        Binder.cleared = together ? new CountDownLatch(2) : new CountDownLatch(0);
        final int[] made = new int[1];
        final Runnable creation = () -> {
            try {
                users.create(SECONDARY);
                synchronized (made) {
                    made[0]++;
                }
            } catch (UserManager.CheckedUserOperationException refused) {
                check("the refusal", UserManager.USER_OPERATION_ERROR_MAX_USERS, refused.code);
            }
        };
        final Thread first = new Thread(creation);
        final Thread second = new Thread(creation);
        first.start();
        if (!together) {
            first.join();
        }
        second.start();
        first.join();
        second.join();
        return made[0];
    }

    public static void main(String[] args) throws Exception {
        Build.IS_DEBUGGABLE = false;
        check("two creations of the shell, one after the other", 1, twice(onePlaceForTheShell(), Process.SHELL_UID, false));
        check("two creations of the shell at once", 1, twice(onePlaceForTheShell(), Process.SHELL_UID, true));
        check("the system has the place that the decoy does not take", 2,
                twice(onePlaceForTheShell(), Process.SYSTEM_UID, true));
        Build.IS_DEBUGGABLE = true;
        check("a debuggable shell has it too", 2, twice(onePlaceForTheShell(), Process.SHELL_UID, true));
        System.out.println("DecoyCreationQuotaTest: " + broken + " broken");
        System.exit(broken == 0 ? 0 : 1);
    }
}
