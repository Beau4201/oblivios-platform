// SPDX-License-Identifier: Apache-2.0
package com.android.server.compartments;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * The app uids that may use the loopback interface although they do not hold USE_LOOPBACK_INTERFACE (ADR-208, ADR-371). That
 * permission is a runtime permission, and a runtime grant needs the app to declare it, which almost no app does: a Trusted app
 * that does not declare it stayed refused (CMP-005). The policy service writes the exact uids of the Trusted apps into a global
 * setting with {@link #format}, and the connectivity module reads them with {@link #parse} and adds the bit to those uids (and
 * their SDK sandboxes in the same user). One copy of this file lives in each of the two trees (see tools/check-copies.py). Pure
 * Java.
 *
 * <p>Format: decimal ordinary app uids ({@code uid % 100000} in 10000..19999) in strictly ascending order, separated by a comma,
 * no space, no leading zero.
 */
final class LoopbackAppIds {
    static final int FIRST_APP_ID = 10000;
    static final int LAST_APP_ID = 19999;
    static final int USER_OFFSET = 100000;
    static final int MAX_IDS = 4096;

    private LoopbackAppIds() {
    }

    static boolean isOrdinaryAppUid(long uid) {
        if (uid < FIRST_APP_ID || uid > Integer.MAX_VALUE) {
            return false;
        }
        long appId = uid % USER_OFFSET;
        return appId >= FIRST_APP_ID && appId <= LAST_APP_ID;
    }

    /** The text for {@code uids}: ids outside the ordinary app uid ranges are left out, and at most {@link #MAX_IDS} are written. */
    static String format(Set<Integer> uids) {
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer id : uids) {
            if (id != null && isOrdinaryAppUid(id)) {
                sorted.add(id);
            }
        }
        StringBuilder out = new StringBuilder();
        int written = 0;
        for (int id : sorted) {
            if (written++ >= MAX_IDS) {
                break;
            }
            out.append(written == 1 ? "" : ",").append(id);
        }
        return out.toString();
    }

    /** The uids in {@code text}; none for null, for the empty text and for any text that {@link #format} could not have written. */
    static Set<Integer> parse(String text) {
        if (text == null || text.isEmpty()) {
            return Collections.emptySet();
        }
        TreeSet<Integer> out = new TreeSet<>();
        int p = 0;
        int last = -1;
        while (true) {
            int start = p;
            long id = 0;
            char c;
            if (p < text.length() && text.charAt(p) == '0') {
                return Collections.emptySet();
            }
            while (p < text.length() && (c = text.charAt(p)) >= '0' && c <= '9') {
                if (p - start >= 10) {
                    return Collections.emptySet();
                }
                id = id * 10 + (c - '0');
                p++;
            }
            if (p == start || !isOrdinaryAppUid(id) || id <= last || out.size() >= MAX_IDS) {
                return Collections.emptySet();
            }
            out.add((int) id);
            last = (int) id;
            if (p == text.length()) {
                return out;
            }
            if (text.charAt(p) != ',') {
                return Collections.emptySet();
            }
            p++;
        }
    }
}
