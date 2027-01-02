import android.os.Handler;

import com.android.server.LocalServices;
import com.android.server.am.ActivityManagerService;
import com.android.server.am.CachedAppOptimizer;
import com.android.server.am.ProcessRecord;
import com.android.server.am.QuiescerAccess;
import com.android.server.wm.SwitchAccess;
import com.android.server.wm.WindowManagerInternal;

/**
 * DUR-192, DUR-194: a duress switch leaves the owner of the navigation bar running until its bar is gone, and no home of
 * the incoming user starts before the user change is applied. The stubs are written by run-frozen-launcher.sh.
 */
public class FrozenLauncherTest {
    static final int LAUNCHER = 10100;
    static final int MAIL = 10101;
    static final int DECOY_LAUNCHER = 10 * 100000 + 10100;

    static int sBarUid;
    static ActivityManagerService sAm;
    static CachedAppOptimizer sFreezer;
    static QuiescerAccess sQuiescer;

    static void setUp(int barUid) {
        sBarUid = barUid;
        LocalServices.put(WindowManagerInternal.class, () -> sBarUid);
        sAm = new ActivityManagerService(new Handler());
        sAm.mProcessList.mLru.add(new ProcessRecord(LAUNCHER, "launcher"));
        sAm.mProcessList.mLru.add(new ProcessRecord(MAIL, "mail"));
        sFreezer = new CachedAppOptimizer();
        sQuiescer = new QuiescerAccess(sAm, sFreezer);
    }

    static void check(boolean ok, String message) {
        if (!ok) {
            throw new AssertionError(message);
        }
    }

    static boolean frozen(int uid) {
        return sFreezer.mFrozen.contains(uid);
    }

    public static void main(String[] args) {
        // The owner's launcher holds the bar: it runs until the bar is gone.
        setUp(LAUNCHER);
        sQuiescer.quiesce(0);
        check(frozen(MAIL), "an app without the bar was not frozen at once");
        check(!frozen(LAUNCHER), "the owner of the navigation bar was frozen at once");
        check(sQuiescer.isQuiesced(0) && sQuiescer.holdsFreeze(LAUNCHER), "the spared launcher is not held");
        check(sAm.mHandler.runNext() && !frozen(LAUNCHER), "frozen while it still holds the bar");
        sBarUid = DECOY_LAUNCHER;
        check(sAm.mHandler.runNext() && frozen(LAUNCHER), "not frozen once its bar is gone");
        check(!sAm.mHandler.runNext(), "a check goes on after the freeze");
        check(sFreezer.mRequests == 2, "a process was frozen twice");

        // Nobody of the owner holds the bar: all at once, no check.
        for (int bar : new int[] {DECOY_LAUNCHER, -1, 1000}) {
            setUp(bar);
            sQuiescer.quiesce(0);
            check(frozen(LAUNCHER) && frozen(MAIL), "not all frozen with the bar of uid " + bar);
            check(!sAm.mHandler.runNext(), "a check without a spared uid, bar of uid " + bar);
        }

        // A return before the bar is gone leaves the launcher running.
        setUp(LAUNCHER);
        sQuiescer.quiesce(0);
        sQuiescer.unquiesce(0);
        sBarUid = -1;
        sAm.mHandler.runAll();
        check(!frozen(LAUNCHER), "frozen after the return");

        // A second quiesce replaces the check of the first: the launcher is asked for once.
        setUp(LAUNCHER);
        sQuiescer.quiesce(0);
        sQuiescer.unquiesce(0);
        sQuiescer.quiesce(0);
        sBarUid = -1;
        sAm.mHandler.runAll();
        check(sFreezer.mLauncherRequests == 1, "the launcher was asked for " + sFreezer.mLauncherRequests + " times");

        // A bar that never goes: frozen after 10 s all the same.
        setUp(LAUNCHER);
        sQuiescer.quiesce(0);
        int checks = 0;
        while (sAm.mHandler.runNext()) {
            checks++;
            check(checks <= 100, "the launcher is never frozen");
        }
        check(checks == 100 && sAm.mHandler.mLastDelay == 100 && frozen(LAUNCHER), "not frozen after 10 s: " + checks);

        // The user change.
        SwitchAccess.run(true /* deferHome */);
        SwitchAccess.run(false /* deferHome */);
        System.out.println("FrozenLauncherTest: OK");
    }
}
