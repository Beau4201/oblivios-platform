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

        System.out.println("PrivateSpaceA11yGateTest: OK (" + tests + " checks)");
    }
}
