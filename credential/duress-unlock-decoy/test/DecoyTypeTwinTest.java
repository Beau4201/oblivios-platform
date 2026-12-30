package org.oblivios.test;

import android.content.pm.UserInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Process;
import android.os.UserManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * DUU-04 (ADR-568): the same questions to two devices, one with an ordinary secondary user and one with the decoy,
 * asked by the shell. Every answer of a user build is the same. The methods asked are the real ones of
 * UserManagerService, cut into the class Users. See run-decoy-type-veil.sh.
 */
public final class DecoyTypeTwinTest {
    private static final String DECOY = UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY;
    private static final String SECONDARY = UserManager.USER_TYPE_FULL_SECONDARY;

    public static void main(String[] args) {
        Build.IS_DEBUGGABLE = false;
        Binder.uid = Process.SHELL_UID;
        same("the answers to the shell, the other user in front", answers(SECONDARY, 10), answers(DECOY, 10));
        same("the answers to the shell, the owner in front", answers(SECONDARY, 0), answers(DECOY, 0));
        // The limit of switchable users is what decides here, not the maximum of the type.
        Users.maxSwitchable = 3;
        same("the answers to the shell at a low limit", answers(SECONDARY, 10), answers(DECOY, 10));
        Users.maxSwitchable = 4;

        Binder.uid = Process.SYSTEM_UID;
        final Users decoy = device(DECOY, 10);
        same("the system knows the decoy", true, decoy.isUserOfType(10, DECOY));
        same("the system shows the decoy itself only", 1, decoy.getUsersForUiDisplay(false).size());
        same("the system offers no switcher in the decoy", false, decoy.isUserSwitcherEnabled(10));
        same("the system shows the decoy as the main user", true, decoy.isMainForUiDisplay(10));
        same("the system makes no second decoy", 0, decoy.getRemainingCreatableUserCount(DECOY));
        same("the decoy takes no place of a secondary user", 3, decoy.getRemainingCreatableUserCount(SECONDARY));
        System.out.println("DecoyTypeTwinTest: OK");
    }

    private static Users device(String type, int current) {
        final Users users = new Users();
        users.add(0, UserManager.USER_TYPE_FULL_SYSTEM);
        users.add(10, type);
        users.current = current;
        return users;
    }

    private static List<Object> answers(String type, int current) {
        final Users users = device(type, current);
        final List<Object> answers = new ArrayList<>();
        answers.add("users for display " + users.getUsersForUiDisplay(false).size());
        answers.add("switcher " + users.isUserSwitcherEnabled(10));
        answers.add("main for display " + users.isMainForUiDisplay(10));
        for (String asked : new String[] {SECONDARY, DECOY}) {
            answers.add("is " + asked + " " + users.isUserOfType(10, asked));
            answers.add("remaining " + users.getRemainingCreatableUserCount(asked));
            answers.add("allowed " + users.getCurrentAllowedNumberOfUsers(asked));
            answers.add("can add " + users.canAddMoreUsersOfType(asked));
        }
        return answers;
    }

    private static void same(String what, Object expected, Object got) {
        if (!Objects.equals(expected, got)) {
            throw new AssertionError(what + ": expected " + expected + ", got " + got);
        }
    }
}
