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

        check("_user_id=10".equals(UserSeparation.rowClause(10, true, 0, List.of())),
                "a slot sees its own rows only");
        // AP-AUD-04: the users that may be seen are named, so the rows of a removed slot are hidden with no list of it.
        check("ifnull(_user_id, 0) IN (0)".equals(UserSeparation.rowClause(0, false, 0, List.of())),
                "no other user's rows, also not those of a removed slot, and a NULL _user_id is our own");
        check("ifnull(_user_id, 0) IN (0,12)".equals(UserSeparation.rowClause(0, false, 0, List.of(12))),
                "a clone keeps the stock sharing in the rows");
        check("ifnull(_user_id, 10) IN (10)".equals(UserSeparation.rowClause(0, false, 10, List.of())),
                "the provider of another user serves its own rows");

        // AP-AUD-02: an aggregate audio view keeps only the groups that a visible row belongs to.
        check("_id IN (SELECT artist_id FROM files WHERE ifnull(_user_id, 0) IN (0))".equals(
                        UserSeparation.groupClause("_id", "artist_id", "ifnull(_user_id, 0) IN (0)")),
                "artists of slot files alone are left out");

        // AP-AUD-11: an item is reached by naming who may, as the rows are; 13 is a removed slot that nothing lists.
        check(!UserSeparation.mayReach(13, 0, false, 0, List.of(12)), "a removed slot's item is out of reach");
        check(!UserSeparation.mayReach(10, 0, false, 0, List.of()), "nor is a live slot's item within reach");
        check(UserSeparation.mayReach(0, 0, false, 0, List.of()), "user 0 reaches its own item");
        check(UserSeparation.mayReach(12, 0, false, 0, List.of(12)), "a clone keeps the stock sharing of items");
        check(UserSeparation.mayReach(0, 12, false, 0, List.of(12)), "the clone reaches user 0's item");
        check(UserSeparation.mayReach(10, 0, false, 10, List.of()), "the provider of another user serves its own");
        check(UserSeparation.mayReach(14, 14, false, 0, List.of()), "a caller reaches its own item");
        check(UserSeparation.mayReach(10, 10, true, 0, List.of()), "a slot reaches its own item");
        check(!UserSeparation.mayReach(0, 10, true, 0, List.of()), "a slot does not reach user 0's item");
        check(!UserSeparation.mayReach(12, 10, true, 0, List.of(12)), "a slot does not reach a clone's item");

        System.out.println("UserSeparationTest: " + passed + " checks passed");
    }
}
