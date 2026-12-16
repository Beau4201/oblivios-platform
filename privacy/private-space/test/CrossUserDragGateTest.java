// SPDX-License-Identifier: Apache-2.0
package com.android.server.wm;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/** The user check of a drag and drop (PS-14): a drag of one user reaches another only when both sides allow it. */
public final class CrossUserDragGateTest {
    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        IntPredicate none = u -> false;
        IntPredicate all = u -> true;
        check(CrossUserDragGate.allows(0, 0, false, none), "a drag inside the main user");
        check(CrossUserDragGate.allows(11, 11, false, none), "a drag inside the space");
        check(!CrossUserDragGate.allows(0, 11, true, none), "not into a space that does not import");
        check(CrossUserDragGate.allows(0, 11, true, all), "into a user that imports");
        check(!CrossUserDragGate.allows(0, 11, false, all), "not when the source does not export");

        List<Integer> asked = new ArrayList<>();
        check(CrossUserDragGate.allows(10, 11, true, u -> asked.add(u)) && asked.equals(List.of(11)),
                "the import side of the target is asked, not of the source");
        System.out.println("private-space drag gate: OK");
    }
}
