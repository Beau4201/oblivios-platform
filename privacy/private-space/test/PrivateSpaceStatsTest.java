package com.android.server.pm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Host test of {@link PrivateSpaceStats} (PS-19). Run by run-private-stats.sh. */
public class PrivateSpaceStatsTest {
    private static int tests;

    private static void check(boolean ok, String what) {
        tests++;
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    /** A user as the test needs it: an id and whether it is a Private Space. */
    private record U(int id, boolean space) {}

    public static void main(String[] args) {
        U main = new U(0, false);
        U space = new U(10, true);
        U work = new U(11, false);
        U space2 = new U(12, true);

        // a space is not a row, the others stay in their order
        List<U> out = PrivateSpaceStats.withoutPrivate(List.of(main, space, work), U::space);
        check(out.equals(List.of(main, work)), "private user dropped, order kept");

        // nothing to drop: same content
        out = PrivateSpaceStats.withoutPrivate(List.of(main, work), U::space);
        check(out.equals(List.of(main, work)), "no private user: same list");

        // only spaces and the empty list
        check(PrivateSpaceStats.withoutPrivate(List.of(space, space2), U::space).isEmpty(),
                "only private users: empty");
        check(PrivateSpaceStats.withoutPrivate(Collections.<U>emptyList(), U::space).isEmpty(),
                "empty list: empty");

        // the count that decides "more than one user" is the filtered one: a device whose only
        // other user is a space is a one-user device to statsd
        check(PrivateSpaceStats.withoutPrivate(List.of(main, space), U::space).size() == 1,
                "main plus a space counts as one user");
        check(PrivateSpaceStats.withoutPrivate(List.of(main, space, work), U::space).size() == 2,
                "main, a space and a work profile count as two users");

        // the input is not changed and the result is a copy the caller may change
        List<U> in = new ArrayList<>(Arrays.asList(main, space, work));
        out = PrivateSpaceStats.withoutPrivate(in, U::space);
        check(in.size() == 3 && in.get(1) == space, "input list untouched");
        out.add(space2);
        check(in.size() == 3, "result is a separate list");

        // each user is asked once
        AtomicInteger asked = new AtomicInteger();
        PrivateSpaceStats.withoutPrivate(List.of(main, space, work), u -> {
            asked.incrementAndGet();
            return u.space();
        });
        check(asked.get() == 3, "one question per user");

        System.out.println("PrivateSpaceStatsTest: OK (" + tests + " checks)");
    }
}
