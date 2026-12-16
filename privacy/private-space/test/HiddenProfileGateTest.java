package com.android.server.pm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs the patched HiddenProfileGate itself (PS-18); the service around it is not compiled. */
public class HiddenProfileGateTest {
    private static final int OWNER = 0;
    private static final int SPACE = 10;
    private static final int WORK = 11;

    /** A caller with a set of permissions; counts the role lookups. */
    private static final class FakeCaller implements HiddenProfileGate.Caller {
        final boolean systemOrRoot;
        final Set<String> permissions = new HashSet<>();
        final boolean homeHolder;
        final AtomicInteger roleLookups = new AtomicInteger();

        FakeCaller(boolean systemOrRoot, boolean homeHolder, String... permissions) {
            this.systemOrRoot = systemOrRoot;
            this.homeHolder = homeHolder;
            this.permissions.addAll(Arrays.asList(permissions));
        }

        @Override public boolean isSystemOrRoot() {
            return systemOrRoot;
        }

        @Override public boolean has(String permission) {
            return permissions.contains(permission);
        }

        @Override public boolean isHomeRoleHolder() {
            roleLookups.incrementAndGet();
            return homeHolder;
        }
    }

    public static void main(String[] args) throws Exception {
        markerOutsideTransactionIsFalse();
        markerIsTakenOnce();
        markerIsRestoredAfterNestedTransaction();
        markerIsClearedAfterTransaction();
        markerIsPerThread();
        callerClassesKeepFullList();
        plainAppsAreNotCallerClasses();
        roleLookupIsLast();
        hidesOnlyRemoteHiddenForeign();
        plainAppGetsListWithoutSpace();
        workProfileStaysListed();
        ownIdWhenCallerIsSpace();
        inProcessCallKeepsFullList();
        privilegedCallerKeepsSameArray();
        callerClassAskedOnceAndOnlyForHidden();
        listVariantFollowsTheSameRules();
        System.out.println("HiddenProfileGateTest: OK (16 tests)");
    }

    private static void markerOutsideTransactionIsFalse() {
        check(!HiddenProfileGate.takeRemote(), "no transaction");
    }

    private static void markerIsTakenOnce() {
        boolean before = HiddenProfileGate.enterRemote();
        check(!before, "outermost enter has no previous marker");
        check(HiddenProfileGate.takeRemote(), "first gate sees the transaction");
        check(!HiddenProfileGate.takeRemote(), "a later gate of the same thread does not");
        HiddenProfileGate.exitRemote(before);
    }

    private static void markerIsRestoredAfterNestedTransaction() {
        boolean outer = HiddenProfileGate.enterRemote();
        boolean inner = HiddenProfileGate.enterRemote();
        check(inner, "the inner enter reports the outer marker");
        HiddenProfileGate.exitRemote(inner);
        check(HiddenProfileGate.takeRemote(), "the outer marker survives the inner transaction");
        HiddenProfileGate.exitRemote(outer);
        check(!HiddenProfileGate.takeRemote(), "gone after the outer exit");
    }

    private static void markerIsClearedAfterTransaction() {
        boolean before = HiddenProfileGate.enterRemote();
        HiddenProfileGate.exitRemote(before);
        check(!HiddenProfileGate.takeRemote(), "an untouched marker is cleared at exit");
    }

    private static void markerIsPerThread() throws Exception {
        boolean before = HiddenProfileGate.enterRemote();
        AtomicBoolean other = new AtomicBoolean(true);
        Thread t = new Thread(() -> other.set(HiddenProfileGate.takeRemote()));
        t.start();
        t.join();
        check(!other.get(), "another thread has no marker");
        check(HiddenProfileGate.takeRemote(), "this thread still has it");
        HiddenProfileGate.exitRemote(before);
    }

    private static void callerClassesKeepFullList() {
        check(HiddenProfileGate.mayKnow(new FakeCaller(true, false)), "system or root");
        check(HiddenProfileGate.mayKnow(
                new FakeCaller(false, false, HiddenProfileGate.MANAGE_USERS)), "MANAGE_USERS");
        check(HiddenProfileGate.mayKnow(
                new FakeCaller(false, false, HiddenProfileGate.INTERACT_ACROSS_USERS)),
                "INTERACT_ACROSS_USERS");
        check(HiddenProfileGate.mayKnow(
                new FakeCaller(false, false, HiddenProfileGate.ACCESS_HIDDEN_PROFILES_FULL)),
                "the launcher: ACCESS_HIDDEN_PROFILES_FULL");
        check(HiddenProfileGate.mayKnow(new FakeCaller(false, true,
                HiddenProfileGate.ACCESS_HIDDEN_PROFILES)), "home role holder with the permission");
    }

    private static void plainAppsAreNotCallerClasses() {
        check(!HiddenProfileGate.mayKnow(new FakeCaller(false, false)), "plain app");
        // ACCESS_HIDDEN_PROFILES is a normal permission: any app can declare it.
        check(!HiddenProfileGate.mayKnow(new FakeCaller(false, false,
                HiddenProfileGate.ACCESS_HIDDEN_PROFILES)), "the permission without the role");
        check(!HiddenProfileGate.mayKnow(new FakeCaller(false, true)),
                "the role without the permission");
    }

    private static void roleLookupIsLast() {
        FakeCaller cheap = new FakeCaller(false, true, HiddenProfileGate.MANAGE_USERS,
                HiddenProfileGate.ACCESS_HIDDEN_PROFILES);
        check(HiddenProfileGate.mayKnow(cheap), "cheap class");
        check(cheap.roleLookups.get() == 0, "no role lookup when a cheap class matches");
        FakeCaller none = new FakeCaller(false, true);
        HiddenProfileGate.mayKnow(none);
        check(none.roleLookups.get() == 0, "no role lookup without the permission");
    }

    private static void hidesOnlyRemoteHiddenForeign() {
        check(HiddenProfileGate.hides(true, true, OWNER, SPACE, () -> false), "plain app");
        check(!HiddenProfileGate.hides(false, true, OWNER, SPACE, () -> false),
                "an in-process call is never filtered");
        check(!HiddenProfileGate.hides(true, false, OWNER, WORK, () -> false),
                "a profile that is not hidden");
        check(!HiddenProfileGate.hides(true, true, SPACE, SPACE, () -> false), "own id");
        check(!HiddenProfileGate.hides(true, true, OWNER, SPACE, () -> true), "caller class");
    }

    private static void plainAppGetsListWithoutSpace() {
        int[] got = HiddenProfileGate.filterIds(true, new int[] {OWNER, SPACE}, id -> id == SPACE,
                OWNER, () -> false);
        check(Arrays.equals(got, new int[] {OWNER}), "list without the space: " + Arrays.toString(got));
    }

    private static void workProfileStaysListed() {
        int[] got = HiddenProfileGate.filterIds(true, new int[] {OWNER, WORK, SPACE},
                id -> id == SPACE, OWNER, () -> false);
        check(Arrays.equals(got, new int[] {OWNER, WORK}), "work profile kept: " + Arrays.toString(got));
    }

    private static void ownIdWhenCallerIsSpace() {
        int[] got = HiddenProfileGate.filterIds(true, new int[] {OWNER, SPACE}, id -> id == SPACE,
                SPACE, () -> false);
        check(Arrays.equals(got, new int[] {OWNER, SPACE}), "the space sees itself");
    }

    private static void inProcessCallKeepsFullList() {
        int[] all = {OWNER, SPACE};
        check(HiddenProfileGate.filterIds(false, all, id -> id == SPACE, OWNER, () -> false) == all,
                "in-process call returns the list unchanged");
    }

    private static void privilegedCallerKeepsSameArray() {
        int[] all = {OWNER, SPACE};
        check(HiddenProfileGate.filterIds(true, all, id -> id == SPACE, OWNER, () -> true) == all,
                "caller class gets the very array back");
    }

    private static void callerClassAskedOnceAndOnlyForHidden() {
        AtomicInteger asked = new AtomicInteger();
        HiddenProfileGate.filterIds(true, new int[] {OWNER, WORK}, id -> false, OWNER, () -> {
            asked.incrementAndGet();
            return false;
        });
        check(asked.get() == 0, "no hidden profile in the list: the caller is not looked up");
        HiddenProfileGate.filterIds(true, new int[] {OWNER, SPACE, 12, 13}, id -> id >= SPACE,
                OWNER, () -> {
                    asked.incrementAndGet();
                    return false;
                });
        check(asked.get() == 1, "asked once for three hidden profiles: " + asked.get());
    }

    private static void listVariantFollowsTheSameRules() {
        List<int[]> rows = new ArrayList<>();
        rows.add(new int[] {OWNER});
        rows.add(new int[] {SPACE});
        rows.add(new int[] {WORK});
        List<int[]> got = HiddenProfileGate.filterList(true, rows, r -> r[0], id -> id == SPACE,
                OWNER, () -> false);
        check(got.size() == 2 && got.get(0)[0] == OWNER && got.get(1)[0] == WORK, "plain app");
        check(HiddenProfileGate.filterList(false, rows, r -> r[0], id -> id == SPACE, OWNER,
                () -> false) == rows, "in-process call returns the list itself");
        check(HiddenProfileGate.filterList(true, rows, r -> r[0], id -> id == SPACE, SPACE,
                () -> false).size() == 3, "the space sees itself");
        check(HiddenProfileGate.filterList(true, rows, r -> r[0], id -> id == SPACE, OWNER,
                () -> true).size() == 3, "caller class");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
