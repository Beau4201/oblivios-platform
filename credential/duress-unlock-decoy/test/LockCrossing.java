package org.oblivios.test;

import android.content.Context;
import android.content.pm.UserInfo;
import android.os.SystemClock;
import android.os.UserManager;

import com.android.internal.widget.LockPatternUtils;
import com.android.systemui.keyguard.AuthorizedSwitchExit;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

/**
 * REB-208: a lock at every point of the real AuthorizedSwitchExit where another thread can come between. run.sh
 * compiles a copy of the class that calls {@code sCrossing} before each use of its state, so a step that is added
 * later is crossed as well. A lock takes no lock of the class, so it can come from the same thread. After it no exit
 * is active, at no later step and not at the end, the stamp of what waits stands still and the credential opens nobody.
 */
public final class LockCrossing {
    private static final int OWNER = 0;
    private static final int DECOY = 10;

    private static int sChecks;
    private static int sFailures;
    private static int sCheck;
    private static int sSteps;
    private static int sLockAt;
    private static boolean sLocked;
    private static int sStamp;
    private static String sName;

    private interface Steps {
        boolean run(LockPatternUtils grants) throws Exception;
    }

    public static void main(String[] args) throws Exception {
        crossed("a credential", false, LockCrossing::redeem);
        crossed("a switch", false, LockCrossing::redeemForSwitch);
        crossed("a switch, then its credential", false,
                grants -> redeemForSwitch(grants) & redeem(grants));
        crossed("a check that begins, then its credential", true, grants -> {
            newCheck();
            return redeem(grants);
        });
        crossed("the return with the early match", false, grants -> {
            final boolean redeemed = redeem(grants);
            return leaveFrom() && redeemed;
        });
        System.out.println("LockCrossing: " + sChecks + " checks, " + sFailures + " problems");
        System.exit(sFailures == 0 && sChecks > 0 ? 0 : 1);
    }

    /** The steps without a lock, which open the user, then once with a lock at each of their crossings. */
    private static void crossed(String name, boolean beginsCheck, Steps steps) throws Exception {
        sName = name;
        final int count = run(steps, Integer.MAX_VALUE, false);
        check(count > 1, "is not crossed: " + count);
        // A lock at the first step of a check that begins came before that check: it is no part of it.
        for (int at = beginsCheck ? 1 : 0; at < count; at++) {
            run(steps, at, false);
        }
        if (beginsCheck) {
            run(steps, Integer.MAX_VALUE, true);
        }
    }

    private static int run(Steps steps, int lockAt, boolean atTheClock) throws Exception {
        AuthorizedSwitchExit.end();
        newCheck();
        final Grants grants = new Grants();
        sSteps = 0;
        sLockAt = lockAt;
        sLocked = false;
        SystemClock.onRead = atTheClock ? LockCrossing::lock : null;
        crossing(LockCrossing::step);
        final boolean opens = steps.run(grants);
        crossing(null);
        SystemClock.onRead = null;
        final String lock = atTheClock ? "a lock while the check begins" : "a lock at step " + lockAt;
        if (sLocked) {
            stillLocked("at the end");
            check(!opens, "opens somebody after " + lock);
        } else {
            check(opens && AuthorizedSwitchExit.getTargetUserId() == DECOY, "opens nobody without a lock");
        }
        AuthorizedSwitchExit.endCredentialCheck(grants, sCheck);
        return sSteps;
    }

    private static void step() {
        crossing(null);
        if (sLocked) {
            stillLocked("at step " + sSteps);
        }
        if (sSteps++ == sLockAt) {
            lock();
        }
        crossing(LockCrossing::step);
    }

    private static void lock() {
        crossing(null);
        AuthorizedSwitchExit.endForLock();
        sLocked = true;
        sStamp = AuthorizedSwitchExit.waitingStamp();
        crossing(LockCrossing::step);
    }

    private static void stillLocked(String when) {
        check(!AuthorizedSwitchExit.isActive(), "has an active exit after a lock, " + when);
        check(AuthorizedSwitchExit.waitingStamp() == sStamp, "began an exit after a lock, " + when);
    }

    private static void crossing(Runnable r) {
        try {
            AuthorizedSwitchExit.class.getField("sCrossing").set(null, r);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("run.sh made no crossed copy", e);
        }
    }

    private static final class Grants extends LockPatternUtils {
        private boolean mMinted = true;

        @Override
        public int consumeDecoySwitchAuthorizationForBouncerSkip(int userId, long checkStartedAtMillis) {
            final boolean taken = mMinted && userId == DECOY;
            mMinted &= !taken;
            return taken ? SWITCH_GRANTED : SWITCH_NOT_AUTHORIZED;
        }
    }

    private static final class Users extends UserManager {
        @Override
        public List<UserInfo> getUsers() {
            return List.of(new UserInfo(OWNER, ""), new UserInfo(DECOY, USER_TYPE_FULL_OBLIVIOS_DECOY));
        }
    }

    private static void newCheck() {
        sCheck = AuthorizedSwitchExit.newCredentialCheck();
    }

    private static boolean redeem(LockPatternUtils grants) {
        return AuthorizedSwitchExit.redeem(new Context(new Users()), grants, OWNER, sCheck);
    }

    private static boolean redeemForSwitch(LockPatternUtils grants) {
        AuthorizedSwitchExit.leaving(OWNER);
        return AuthorizedSwitchExit.redeemForSwitch(grants, DECOY);
    }

    /** As KeyguardViewMediator at the return from the decoy; before REB-208 it began the exit again. */
    private static boolean leaveFrom() throws Exception {
        final Method m;
        try {
            m = AuthorizedSwitchExit.class.getMethod("leaveFrom", int.class, int.class);
        } catch (NoSuchMethodException e) {
            AuthorizedSwitchExit.begin(OWNER, DECOY);
            return true;
        }
        try {
            return (boolean) m.invoke(null, OWNER, DECOY);
        } catch (InvocationTargetException e) {
            throw new AssertionError(e.getCause());
        }
    }

    private static void check(boolean holds, String problem) {
        sChecks++;
        if (!holds) {
            sFailures++;
            System.out.println("PROBLEM: " + sName + ": " + problem);
        }
    }
}
