package org.oblivios.test;

import android.content.Context;
import android.content.pm.UserInfo;
import android.os.UserManager;

import com.android.internal.widget.LockPatternUtils;
import com.android.systemui.keyguard.AuthorizedSwitchExit;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

/**
 * What the real AuthorizedSwitchExit of SystemUI answers to a credential check and to a switch, with the user
 * list and the grants of a stub. Reflection for the calls whose signature the fixes changed, so that the test
 * runs on both; tools/review/fails-before.py shows that it fails without each fix.
 *
 * <p>The tracker of SystemUI has taken in the incoming user before it calls anybody (UserTrackerImpl,
 * REB-88): that the tracker names the user who is left is held by UserTrackerImplTest, not here.
 */
public final class ExitAnswers {
    private static final int OWNER = 0;
    private static final int DECOY = 10;

    private static int sChecks;
    private static int sFailures;
    private static int sCheck;

    /** With the id of a finding as argument only its checks run, for the proof of that finding. */
    public static void main(String[] args) throws Exception {
        final String only = args.length > 0 && args[0].startsWith("REB-") ? args[0] : null;
        if (only == null || only.equals("REB-88")) {
            exitOfASwitch();
        }
        if (only == null || only.equals("REB-89")) {
            answersOfACheck();
        }
        if (only == null || only.equals("REB-91")) {
            endOfAnExit();
        }
        if (only == null || only.equals("REB-106")) {
            unlockAfterALock();
        }
        if (only == null || only.equals("REB-190") || only.equals("REB-191")) {
            reportDuringTheNextCheck();
        }
        if (only == null || only.equals("REB-198")) {
            lockBeforeTheExit();
        }
        if (only == null || only.equals("REB-199")) {
            timeOfALock();
        }
        System.out.println("ExitAnswers: " + sChecks + " checks, " + sFailures + " problems");
        System.exit(sFailures == 0 && sChecks > 0 ? 0 : 1);
    }

    private static void exitOfASwitch() throws Exception {
        final Grants grants = new Grants();
        newCheck();
        grants.minted = true;
        check(redeemForSwitch(grants), "a switch does not get its grant");
        check(AuthorizedSwitchExit.isSameExit(OWNER, DECOY), "an exit of a switch does not begin from the user who is left");
    }

    private static void answersOfACheck() throws Exception {
        final Users users = new Users();
        final Context context = new Context(users);
        final Grants grants = new Grants();

        // The reply has no answer, then the early report of the same check comes.
        newCheck();
        grants.minted = true;
        users.failures = 1;
        check(!redeem(context, grants), "a check with an unreadable user list has an answer");
        check(!redeem(context, grants), "a late early report unlocks a check that was reported as failed");
        check(!AuthorizedSwitchExit.isActive(), "a check without an answer begins an exit");

        // The same report during the next check, which has not matched.
        final int earlier = sCheck;
        users.failures = 0;
        newCheck();
        final int current = sCheck;
        sCheck = earlier;
        check(!redeem(context, grants), "an early report of the check before answers in a newer one");
        sCheck = current;
        check(redeem(context, grants), "the next check has no answer");
        check(AuthorizedSwitchExit.getTargetUserId() == DECOY, "a duress credential begins no exit");
        check(redeem(context, grants), "the reply has another answer than the early report");
        check(AuthorizedSwitchExit.getTargetUserId() == DECOY, "the reply ends the exit");

        // A switch that takes the grant between the two calls of one check, and before the first.
        newCheck();
        grants.minted = true;
        check(redeemForSwitch(grants), "a switch does not get its grant");
        check(redeem(context, grants), "a check whose grant the switch took has no answer");
        check(AuthorizedSwitchExit.credentialOpenedAnotherUser(OWNER), "the owner counts as present");
    }

    /** An unlock is applied later than its check: with a duress credential it opens nobody after a lock. */
    private static void unlockAfterALock() throws Exception {
        final Context context = new Context(new Users());
        final Grants grants = new Grants();
        newCheck();
        check(redeem(context, grants), "an ordinary check has no answer");
        AuthorizedSwitchExit.endForLock();
        check(!cutOff(), "an ordinary credential is cut off");

        newCheck();
        grants.minted = true;
        check(redeem(context, grants), "a duress credential has no answer");
        check(!cutOff(), "a duress credential is cut off while its exit runs");
        AuthorizedSwitchExit.opened(DECOY);
        check(!cutOff(), "a duress credential is cut off once its user is there");
        AuthorizedSwitchExit.endForLock();
        check(cutOff(), "a duress credential opens its lock screen's user after a lock");
        newCheck();
        check(redeem(context, grants), "an ordinary check has no answer");
        check(!cutOff(), "the next credential is cut off");

        // The switch came first and took the grant.
        newCheck();
        grants.minted = true;
        check(redeemForSwitch(grants), "a switch does not get its grant");
        check(redeem(context, grants), "a check whose grant the switch took has no answer");
        AuthorizedSwitchExit.endForLock();
        check(cutOff(), "a duress credential whose switch came first opens after a lock");
        newCheck();
    }

    /**
     * REB-190, REB-191: the unlock of a duress credential can still be on its way when the next check
     * begins, matches nothing or gets no answer. Only a credential that opens somebody says more.
     */
    private static void reportDuringTheNextCheck() throws Exception {
        final Users users = new Users();
        final Context context = new Context(users);
        final Grants grants = new Grants();
        newCheck();
        grants.minted = true;
        check(redeem(context, grants), "a duress credential has no answer");
        AuthorizedSwitchExit.endForLock();

        newCheck();
        check(cutOff(), "the next check lets the unlock of a duress credential through");
        check(AuthorizedSwitchExit.credentialOpenedAnotherUser(OWNER), "the owner counts as present at the next check");
        users.failures = 1;
        check(!redeem(context, grants), "a check with an unreadable user list has an answer");
        check(cutOff(), "a check without an answer lets the unlock of a duress credential through");

        newCheck();
        grants.refuses = true;
        check(!redeem(context, grants), "a refused credential unlocks");
        check(cutOff(), "a refused credential lets the unlock of a duress credential through");
        grants.refuses = false;

        newCheck();
        check(redeem(context, grants), "an ordinary check has no answer");
        check(!cutOff(), "an ordinary credential is cut off after a duress one");
        check(!AuthorizedSwitchExit.credentialOpenedAnotherUser(OWNER), "the owner stays absent for an own credential");

        newCheck();
        grants.minted = true;
        check(redeem(context, grants), "a duress credential has no answer");
        AuthorizedSwitchExit.endForLock();
        users.noDecoy = true;
        newCheck();
        check(redeem(context, grants), "a check without a decoy has no answer");
        check(!cutOff(), "a credential is cut off without a decoy");
    }

    /** REB-198: a redeem that has seen a lock begins no exit, not even for a moment. */
    private static void lockBeforeTheExit() throws Exception {
        final Context context = new Context(new Users());
        final Grants grants = new Grants();
        final int[] stamp = {0};
        newCheck();
        grants.minted = true;
        grants.duringStrongAuth = () -> {
            AuthorizedSwitchExit.endForLock();
            stamp[0] = AuthorizedSwitchExit.waitingStamp();
        };
        check(!redeem(context, grants), "a credential whose check was locked unlocks");
        check(AuthorizedSwitchExit.waitingStamp() == stamp[0], "a redeem that saw a lock begins an exit");
    }

    /** REB-199: the lock that ends a locked check is dated before the next check can begin. */
    private static void timeOfALock() throws Exception {
        final LockPatternUtils grants = new Grants();
        newCheck();
        final int locked = sCheck;
        AuthorizedSwitchExit.endForLock();
        final boolean[] nextBegan = {false};
        final Thread next = new Thread(() -> {
            try {
                newCheck();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        android.os.SystemClock.onRead = () -> {
            next.start();
            try {
                next.join(500);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            nextBegan[0] = !next.isAlive();
        };
        AuthorizedSwitchExit.endCredentialCheck(grants, locked);
        next.join();
        check(android.os.SystemClock.onRead == null, "a locked check ends without telling the time");
        check(!nextBegan[0], "the time of a lock is read after the next check can begin");
    }

    private static boolean cutOff() throws Exception {
        return (boolean) method("isCredentialCutOff").invoke(null);
    }

    /** The mode of the wake lives as long as its exit: each end of one is told, once. */
    private static void endOfAnExit() throws Exception {
        AuthorizedSwitchExit.end();
        final int[] ended = {0};
        final Class<?> listener = AuthorizedSwitchExit.UnlockListener.class;
        method("setUnlockListener").invoke(null, Proxy.newProxyInstance(listener.getClassLoader(),
                new Class<?>[] {listener}, (proxy, m, args) -> {
                    ended[0] += m.getName().equals("onExitEnded") ? 1 : 0;
                    return m.getReturnType() == boolean.class ? true : null;
                }));
        AuthorizedSwitchExit.end();
        check(ended[0] == 0, "an end without an exit is told");
        AuthorizedSwitchExit.begin(OWNER, DECOY);
        AuthorizedSwitchExit.endIfOpened();
        check(ended[0] == 0, "an exit that goes on is told as ended");
        AuthorizedSwitchExit.opened(DECOY);
        AuthorizedSwitchExit.endIfOpened();
        check(ended[0] == 1, "the end of an exit whose user has left is not told once");
        AuthorizedSwitchExit.begin(OWNER, DECOY);
        AuthorizedSwitchExit.begin(DECOY, OWNER);
        check(ended[0] == 2, "an exit that another one replaces is not told once");
        newCheck();
        check(ended[0] == 3, "an exit that a new check ends is not told once");
        AuthorizedSwitchExit.begin(OWNER, DECOY);
        AuthorizedSwitchExit.endForLock();
        check(ended[0] == 4, "an exit that a lock ends is not told once");
        AuthorizedSwitchExit.setUnlockListener(null);
    }

    private static final class Users extends UserManager {
        int failures;
        boolean noDecoy;

        @Override
        public List<UserInfo> getUsers() {
            if (failures > 0) {
                failures--;
                throw new IllegalStateException("user list not readable");
            }
            if (noDecoy) {
                return List.of(new UserInfo(OWNER, ""));
            }
            return List.of(new UserInfo(OWNER, ""), new UserInfo(DECOY, USER_TYPE_FULL_OBLIVIOS_DECOY));
        }
    }

    private static final class Grants extends LockPatternUtils {
        boolean minted;
        boolean refuses;
        Runnable duringStrongAuth = () -> {};

        @Override
        public int getStrongAuthForUser(int userId) {
            duringStrongAuth.run();
            return 0;
        }

        @Override
        public int consumeDecoySwitchAuthorizationForBouncerSkip(int userId, long checkStartedAtMillis) {
            if (refuses) {
                return SWITCH_REFUSED;
            }
            final boolean taken = minted && userId == DECOY;
            minted &= !taken;
            return taken ? SWITCH_GRANTED : SWITCH_NOT_AUTHORIZED;
        }
    }

    private static void newCheck() throws Exception {
        final Object number = method("newCredentialCheck").invoke(null);
        sCheck = number != null ? (int) number : 0;
    }

    private static boolean redeem(Context context, LockPatternUtils grants) throws Exception {
        final Method m = method("redeem");
        return (boolean) (m.getParameterCount() == 4
                ? m.invoke(null, context, grants, OWNER, sCheck)
                : m.invoke(null, context, grants, OWNER));
    }

    /** The callback of a switch from the owner to the decoy, after the tracker has changed the user. */
    private static boolean redeemForSwitch(LockPatternUtils grants) throws Exception {
        final Method m = method("redeemForSwitch");
        if (m.getParameterCount() == 3) {
            return (boolean) m.invoke(null, grants, DECOY /* the selected user by now */, DECOY);
        }
        method("leaving").invoke(null, OWNER);
        return (boolean) m.invoke(null, grants, DECOY);
    }

    private static Method method(String name) {
        for (Method m : AuthorizedSwitchExit.class.getMethods()) {
            if (m.getName().equals(name)) {
                return m;
            }
        }
        throw new AssertionError("AuthorizedSwitchExit has no " + name);
    }

    private static void check(boolean holds, String problem) {
        sChecks++;
        if (!holds) {
            sFailures++;
            System.out.println("PROBLEM: " + problem);
        }
    }
}
