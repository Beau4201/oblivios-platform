package org.oblivios.test;

import android.content.pm.UserInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Parcel;
import android.os.Process;
import android.os.UserManager;

/**
 * DUU-04 (ADR-568): what the real parcel writer and the real full string of UserInfo tell of the decoy's type. Entered
 * as a Binder answer is written, with the caller that asks. See run-decoy-type-veil.sh.
 */
public final class DecoyTypeVeilTest {
    private static final String DECOY = UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY;
    private static final String SECONDARY = UserManager.USER_TYPE_FULL_SECONDARY;
    private static final int APP_UID = 10_123;

    public static void main(String[] args) {
        Build.IS_DEBUGGABLE = false;
        check("the shell is told an ordinary secondary user", SECONDARY, answered(DECOY, Process.SHELL_UID));
        check("the Shell app of another user is told the same", SECONDARY, answered(DECOY, 1_000_000 + Process.SHELL_UID));
        check("the system keeps the real type", DECOY, answered(DECOY, Process.SYSTEM_UID));
        check("a system app keeps the real type", DECOY, answered(DECOY, APP_UID));
        check("another type is not changed", UserManager.USER_TYPE_FULL_GUEST,
                answered(UserManager.USER_TYPE_FULL_GUEST, Process.SHELL_UID));

        final UserInfo decoy = decoy();
        Binder.uid = Process.SHELL_UID;
        decoy.writeToParcel(new Parcel(), 0);
        check("the stored record is not changed by an answer", DECOY, decoy.userType);

        Binder.uid = Process.SYSTEM_UID;
        check("the full string of a user build", false, decoy().toFullString().contains(DECOY));
        check("the full string names a secondary user", true, decoy().toFullString().contains(SECONDARY));

        Build.IS_DEBUGGABLE = true;
        check("a debuggable build tells the shell the real type", DECOY, answered(DECOY, Process.SHELL_UID));
        check("a debuggable build writes the real type", true, decoy().toFullString().contains(DECOY));
        System.out.println("DecoyTypeVeilTest: OK");
    }

    private static UserInfo decoy() {
        return new UserInfo(10, "Guest", null, UserInfo.FLAG_FULL, DECOY);
    }

    /** The type that a caller with {@code uid} reads out of the answer. */
    private static String answered(String type, int uid) {
        final Parcel parcel = new Parcel();
        Binder.uid = uid;
        new UserInfo(10, "Guest", null, UserInfo.FLAG_FULL, type).writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        return UserInfo.CREATOR.createFromParcel(parcel).userType;
    }

    private static void check(String what, Object expected, Object got) {
        if (!expected.equals(got)) {
            throw new AssertionError(what + ": expected " + expected + ", got " + got);
        }
    }
}
