// SPDX-License-Identifier: Apache-2.0
package com.android.providers.media.util;

import java.util.List;
import java.util.function.IntPredicate;

/** Host test of {@link UserSeparation}; run.sh. */
public final class UserSeparationTest {
    private static int passed;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
        passed++;
    }

    public static void main(String[] args) {
        final IntPredicate slot = user -> user == 10 || user == 11;

        check(UserSeparation.isSeparated(10, 0, slot), "a slot does not reach user 0");
        check(UserSeparation.isSeparated(0, 10, slot), "user 0 does not reach a slot");
        check(UserSeparation.isSeparated(10, 11, slot), "two slots are apart");
        check(!UserSeparation.isSeparated(10, 10, slot), "a slot reaches itself");
        check(!UserSeparation.isSeparated(0, 0, slot), "user 0 reaches itself");
        check(!UserSeparation.isSeparated(0, 12, slot), "a clone keeps the stock sharing");

        check("_user_id=10".equals(UserSeparation.rowClause(10, true, List.of(10, 11))),
                "a slot sees its own rows only");
        check("ifnull(_user_id, 0) NOT IN (10,11)".equals(UserSeparation.rowClause(0, false, List.of(10, 11))),
                "another user sees no slot row and preserves NULL _user_id rows");
        check("ifnull(_user_id, 0) NOT IN (10)".equals(UserSeparation.rowClause(0, false, List.of(10))),
                "one slot");
        check(UserSeparation.rowClause(0, false, List.of()) == null, "no slot, no condition");

        System.out.println("UserSeparationTest: " + passed + " checks passed");
    }
}
