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

    /**
     * AP-AUD-11: whether the caller may reach an item of {@code owner}. The users that may are named, as in
     * {@link #rowClause}: a removed slot is in no list, so its item is out of reach with nothing remembering it.
     */
    public static boolean mayReach(int owner, int caller, boolean callerSeparated, int self,
            List<Integer> sharedProfiles) {
        return owner == caller
                || !callerSeparated && (owner == self || sharedProfiles.contains(owner));
    }

    /**
     * AP-AUD-02: the condition that keeps only the entries whose group (an album, for its art) holds a row the caller
     * may see. {@code rows} is {@link #rowClause}.
     */
    public static String groupClause(String viewColumn, String filesColumn, String rows) {
        return viewColumn + " IN (SELECT " + filesColumn + " FROM files WHERE " + rows + ")";
    }

    /**
     * The condition on the files table for the rows a caller may see. {@code self} is the user of this provider,
     * {@code sharedProfiles} the profiles that share its rows and are no slot.
     */
    public static String rowClause(int caller, boolean callerSeparated, int self,
            List<Integer> sharedProfiles) {
        if (callerSeparated) {
            return "_user_id=" + caller;
        }
        // AP-AUD-04: the ids that may be seen are named, not those that may not, so a removed slot whose rows are still
        // there is hidden without anything remembering it. A row with SQL NULL _user_id counts as our own (AP-09).
        final StringJoiner ids = new StringJoiner(",", "ifnull(_user_id, " + self + ") IN (", ")");
        ids.add(Integer.toString(self));
        for (int user : sharedProfiles) {
            ids.add(Integer.toString(user));
        }
        return ids.toString();
    }
}
