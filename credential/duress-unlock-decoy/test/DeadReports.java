package org.oblivios.test;

import com.android.server.policy.keyguard.KeyguardReportOrder;

/**
 * What the real KeyguardReportOrder makes of a report that a SystemUI sent before it died and that arrives after
 * the next one has reported (REB-111, REB-112). SwitchOrderWalk has these orders too, about one in a million walks.
 */
public final class DeadReports {
    private static final int USER_NULL = -10000;
    private static final int OWNER = 0;
    private static final int DECOY = 10;

    private static int sChecks;
    private static int sFailures;

    /** With the id of a finding as argument only its checks run, for the proof of that finding. */
    public static void main(String[] args) {
        final String only = args.length > 0 && args[0].startsWith("REB-") ? args[0] : null;
        if (only == null || only.equals("REB-111")) {
            lateHide();
        }
        if (only == null || only.equals("REB-112")) {
            lateShowing();
        }
        System.out.println("DeadReports: " + sChecks + " checks, " + sFailures + " problems");
        System.exit(sFailures == 0 && sChecks > 0 ? 0 : 1);
    }

    private static void lateHide() {
        final int[] incoming = {USER_NULL};
        final KeyguardReportOrder order = new KeyguardReportOrder(() -> incoming[0]);
        order.setUser(OWNER);
        final int before = order.lockRequested(true);
        order.disconnected();
        final int now = order.connected();
        incoming[0] = DECOY;
        check(!order.report(false, DECOY, now), "a hide counts while its switch is under way");
        check(!order.report(false, OWNER, before), "a late hide of a dead SystemUI counts");
        incoming[0] = USER_NULL;
        order.setUser(DECOY);
        check(order.recheck() && !order.isShowing(), "a late hide of a dead SystemUI takes the place of a kept one");
    }

    private static void lateShowing() {
        final KeyguardReportOrder order = new KeyguardReportOrder(() -> USER_NULL);
        order.setUser(OWNER);
        final int before = order.lockRequested(true);
        order.disconnected();
        // The first report of the next process, before it has a number: the receivers are told of it.
        check(order.report(true, OWNER, 0), "the first report of a new SystemUI is told to nobody");
        check(!order.report(true, DECOY, 0), "a report about another user is told");
        final int now = order.connected();
        check(order.report(false, OWNER, now), "the hide of the new SystemUI does not count");
        check(!order.report(true, OWNER, before), "a late showing of a dead SystemUI counts");
        check(!order.isShowing(), "a late showing of a dead SystemUI locks an open device");
        // The living one still locks, with the number that it names.
        check(order.report(true, OWNER, now) && order.isShowing(), "a showing of the living SystemUI does not count");
    }

    private DeadReports() {}

    private static void check(boolean holds, String problem) {
        sChecks++;
        if (!holds) {
            sFailures++;
            System.out.println("PROBLEM: " + problem);
        }
    }
}
