package com.android.server.accessibility;

import java.util.concurrent.atomic.AtomicInteger;

/** Host test of {@link PrivateSpaceA11yGate} (PS-16). Run by run-a11y-gate.sh. */
public class PrivateSpaceA11yGateTest {
    private static final int MAIN = 0;
    private static final int WORK = 11;
    private static final int SPACE = 10;

    private static int tests;

    private static void check(boolean ok, String what) {
        tests++;
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        // a service of the main user must not see an unopened space
        check(PrivateSpaceA11yGate.blocks(MAIN, SPACE, () -> true, () -> false),
                "main service is blocked from the space");
        // the owner's switch opens it
        check(!PrivateSpaceA11yGate.blocks(MAIN, SPACE, () -> true, () -> true),
                "switch on lets the main service in");
        // a service inside the space sees its own space, switch off or not
        check(!PrivateSpaceA11yGate.blocks(SPACE, SPACE, () -> true, () -> false),
                "service inside the space sees the space");
        // windows of the main user and of a work profile are never touched
        check(!PrivateSpaceA11yGate.blocks(MAIN, MAIN, () -> false, () -> false),
                "main user window is not blocked");
        check(!PrivateSpaceA11yGate.blocks(MAIN, WORK, () -> false, () -> false),
                "work profile window is not blocked");
        // a service inside the space still sees the main user
        check(!PrivateSpaceA11yGate.blocks(SPACE, MAIN, () -> false, () -> false),
                "space service sees the main user");
        // another space is another owner: it is blocked for this one too
        check(PrivateSpaceA11yGate.blocks(SPACE, 12, () -> true, () -> false),
                "service of one space is blocked from another space");

        // the answers are asked only when they are needed (this runs for every event)
        AtomicInteger typeAsked = new AtomicInteger();
        AtomicInteger switchAsked = new AtomicInteger();
        PrivateSpaceA11yGate.blocks(SPACE, SPACE,
                () -> { typeAsked.incrementAndGet(); return true; },
                () -> { switchAsked.incrementAndGet(); return false; });
        check(typeAsked.get() == 0 && switchAsked.get() == 0, "own user asks nothing");
        PrivateSpaceA11yGate.blocks(MAIN, WORK,
                () -> { typeAsked.incrementAndGet(); return false; },
                () -> { switchAsked.incrementAndGet(); return false; });
        check(typeAsked.get() == 1 && switchAsked.get() == 0, "non-space owner asks no switch");
        PrivateSpaceA11yGate.blocks(MAIN, SPACE,
                () -> { typeAsked.incrementAndGet(); return true; },
                () -> { switchAsked.incrementAndGet(); return false; });
        check(typeAsked.get() == 2 && switchAsked.get() == 1, "space owner asks the switch once");

        // PS-21: with a closed space on screen, the actions that send a key into the focused window
        AtomicInteger visibleAsked = new AtomicInteger();
        java.util.function.BooleanSupplier visible = () -> { visibleAsked.incrementAndGet(); return true; };
        for (int action : new int[] {9 /* screenshot */, 10 /* headset hook */, 16, 17, 18, 19, 20 /* dpad */, 21 /* menu */, 22 /* media */}) {
            check(PrivateSpaceA11yGate.closesGlobalAction(action, visible), "closes action " + action);
            check(!PrivateSpaceA11yGate.closesGlobalAction(action, () -> false),
                    "no space on screen keeps action " + action);
        }
        visibleAsked.set(0);
        for (int action : new int[] {1 /* back */, 2 /* home */, 3, 4, 5, 6, 8, 15}) {
            check(!PrivateSpaceA11yGate.closesGlobalAction(action, visible), "keeps action " + action);
        }
        check(visibleAsked.get() == 0, "a kept action asks the window manager nothing");

        // PS-23: one answer per gesture, taken where the gesture starts
        PrivateSpaceA11yGate.GestureLatch latch = new PrivateSpaceA11yGate.GestureLatch();
        check(!latch.closed(true, () -> false), "gesture starts open");
        check(!latch.closed(false, () -> true), "a space that appears mid-gesture cuts nothing");
        check(latch.closed(true, () -> true), "the next gesture is closed");
        check(latch.closed(false, () -> false), "it stays closed to its end");
        visibleAsked.set(0);
        latch.closed(false, visible);
        check(visibleAsked.get() == 0, "a running gesture asks nothing");
        check(!latch.closed(true, () -> false), "open again at the next start");

        System.out.println("PrivateSpaceA11yGateTest: OK (" + tests + " checks)");
    }
}
