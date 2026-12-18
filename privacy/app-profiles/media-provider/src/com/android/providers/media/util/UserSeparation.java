// SPDX-License-Identifier: Apache-2.0
package com.android.providers.media.util;

import java.util.List;
import java.util.StringJoiner;
import java.util.function.IntPredicate;

/**
 * ObliviOS (PRF-004, ADR-442): an app profile slot shares user 0's MediaProvider and nothing else:
 * neither side reaches the other's files. The decisions, free of Android classes.
 */
public final class UserSeparation {
    private UserSeparation() {}

    /** Whether the two users may not reach each other's files. */
    public static boolean isSeparated(int userA, int userB, IntPredicate separated) {
        return userA != userB && (separated.test(userA) || separated.test(userB));
    }

    /** The condition on the files table for the rows a caller may see, or null for none. */
    public static String rowClause(int caller, boolean callerSeparated,
            List<Integer> separatedUsers) {
        if (callerSeparated) {
            return "_user_id=" + caller;
        }
        if (separatedUsers.isEmpty()) {
            return null;
        }
        // Use ifnull(_user_id, 0) so rows with SQL NULL _user_id are not dropped by NOT IN (AP-09).
        final StringJoiner ids = new StringJoiner(",", "ifnull(_user_id, 0) NOT IN (", ")");
        for (int user : separatedUsers) {
            ids.add(Integer.toString(user));
        }
        return ids.toString();
    }
}
