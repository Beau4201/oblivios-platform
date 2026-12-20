package com.android.server.notification;

/** Runs PrivateSpaceListenerGate itself (extracted from patch 0008); it has no dependency. */
public class ListenerSpaceVisibilityTest {
    private static final int MAIN = 0;
    private static final int PRIVATE = 10;
    private static final int WORK = 11;
    private static final int USER_ALL = -1;

    public static void main(String[] args) {
        thirdPartyMainListenerDeniedForSpace();
        systemUiStillSeesSpace();
        systemServiceStillSeesSpace();
        listenerInsideSpaceStillSeesSpace();
        mainListenerStillSeesMainAndWork();
        everyFlagCombinationOfAThirdPartyListenerIsDenied();
        listenerOfAllUsersThatIsNotSystemIsDeniedForSpace();
        anotherSpaceIsDeniedToo();
        listenerOfTheSpaceReadsOnlyTheSpace();
        systemListenerOfTheSpaceStillReadsAll();
        listenerOutsideTheSpaceIsNotTouchedByTheSpaceRule();
        System.out.println("ListenerSpaceVisibilityTest: OK (11 tests)");
    }

    // PSP-014: the copy of a listener inside the space saw user 0 and USER_ALL
    private static void listenerOfTheSpaceReadsOnlyTheSpace() {
        check(PrivateSpaceListenerGate.deniesPrivateListener(false, false, PRIVATE, MAIN, true), "space listener, main");
        check(PrivateSpaceListenerGate.deniesPrivateListener(false, false, PRIVATE, USER_ALL, true), "space listener, USER_ALL");
        check(PrivateSpaceListenerGate.deniesPrivateListener(false, false, PRIVATE, WORK, true), "space listener, work");
        check(!PrivateSpaceListenerGate.deniesPrivateListener(false, false, PRIVATE, PRIVATE, true), "space listener, own space");
    }

    private static void systemListenerOfTheSpaceStillReadsAll() {
        check(!PrivateSpaceListenerGate.deniesPrivateListener(true, false, PRIVATE, MAIN, true), "system, main");
        check(!PrivateSpaceListenerGate.deniesPrivateListener(false, true, PRIVATE, USER_ALL, true), "SystemUI, USER_ALL");
    }

    private static void listenerOutsideTheSpaceIsNotTouchedByTheSpaceRule() {
        check(!PrivateSpaceListenerGate.deniesPrivateListener(false, false, MAIN, USER_ALL, false), "main, USER_ALL");
        check(!PrivateSpaceListenerGate.deniesPrivateListener(false, false, WORK, MAIN, false), "work, main");
    }

    private static void thirdPartyMainListenerDeniedForSpace() {
        check(PrivateSpaceListenerGate.denies(false, false, MAIN, PRIVATE, true), "main listener, space");
    }

    private static void systemUiStillSeesSpace() {
        check(!PrivateSpaceListenerGate.denies(false, true, MAIN, PRIVATE, true), "SystemUI, space");
        // SystemUI is registered for the current user or for all users, not only for user 0
        check(!PrivateSpaceListenerGate.denies(false, true, WORK, PRIVATE, true), "SystemUI of the work profile");
        check(!PrivateSpaceListenerGate.denies(false, true, USER_ALL, PRIVATE, true), "SystemUI of all users");
    }

    private static void systemServiceStillSeesSpace() {
        check(!PrivateSpaceListenerGate.denies(true, false, MAIN, PRIVATE, true), "system service, space");
        check(!PrivateSpaceListenerGate.denies(true, true, MAIN, PRIVATE, true), "system and SystemUI, space");
    }

    private static void listenerInsideSpaceStillSeesSpace() {
        check(!PrivateSpaceListenerGate.denies(false, false, PRIVATE, PRIVATE, true), "listener of the space");
    }

    private static void mainListenerStillSeesMainAndWork() {
        check(!PrivateSpaceListenerGate.denies(false, false, MAIN, MAIN, false), "main, main");
        check(!PrivateSpaceListenerGate.denies(false, false, MAIN, WORK, false), "main, work profile");
        check(!PrivateSpaceListenerGate.denies(false, false, WORK, MAIN, false), "work, main");
    }

    private static void everyFlagCombinationOfAThirdPartyListenerIsDenied() {
        // a plain app is neither flag; only the two flags exempt, nothing else about the listener does
        for (int listener : new int[] {MAIN, WORK}) {
            check(PrivateSpaceListenerGate.denies(false, false, listener, PRIVATE, true), "listener of " + listener);
        }
    }

    private static void listenerOfAllUsersThatIsNotSystemIsDeniedForSpace() {
        check(PrivateSpaceListenerGate.denies(false, false, USER_ALL, PRIVATE, true), "USER_ALL, space");
        check(!PrivateSpaceListenerGate.denies(false, false, USER_ALL, MAIN, false), "USER_ALL, main");
    }

    private static void anotherSpaceIsDeniedToo() {
        check(PrivateSpaceListenerGate.denies(false, false, PRIVATE, PRIVATE + 1, true), "space listener, other space");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
