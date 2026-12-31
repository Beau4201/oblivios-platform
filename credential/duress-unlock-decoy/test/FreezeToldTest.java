package org.oblivios.test;

import java.util.ArrayList;

/** Who is told of a freeze (ADR-568): no shell and no app on a user build, the system and a debuggable build all. */
public final class FreezeToldTest {
    private static final int UID = 10057;
    private static int sFailed;

    private static void check(boolean ok, String what) {
        if (!ok) {
            System.out.println("FAIL: " + what);
            sFailed++;
        }
    }

    private static void caller(boolean debuggable, int uid, String name, boolean told) {
        Build.IS_DEBUGGABLE = debuggable;
        Binder.uid = uid;
        final Am am = new Am();
        am.mProcessList.mActiveUids.put(UID, new UidRecord());
        final ArrayList<int[]> heard = new ArrayList<>();
        am.registerUidFrozenStateChangedCallback((uids, states) -> heard.add(states));
        am.reportUidFrozenStateChanged(new int[] {UID}, new int[] {Am.UID_FROZEN_STATE_FROZEN});
        final String build = debuggable ? "debuggable" : "user";
        check(heard.isEmpty() != told, name + (told ? " is not told" : " is told") + " of a freeze by the listener, "
                + build + " build");
        check((am.getUidFrozenState(new int[] {UID})[0] == Am.UID_FROZEN_STATE_FROZEN) == told,
                name + (told ? " is not told" : " is told") + " of a freeze by getUidFrozenState, " + build + " build");
        check(am.isProcessFrozen(1) == told,
                name + (told ? " is not told" : " is told") + " of a freeze by isProcessFrozen, " + build + " build");
    }

    public static void main(String[] args) {
        caller(false, 10057, "an app", false);
        caller(false, 1010057, "an app of the decoy", false);
        caller(false, 2000, "a shell", false);
        caller(false, 1000, "the system", true);
        caller(false, 1002, "Bluetooth", true);
        caller(true, 10057, "an app", true);
        caller(true, 2000, "a shell", true);
        System.out.println(sFailed == 0 ? "FreezeToldTest: OK" : "FreezeToldTest: " + sFailed + " failed");
        System.exit(sFailed == 0 ? 0 : 1);
    }
}
