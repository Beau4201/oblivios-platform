// SPDX-License-Identifier: Apache-2.0
package com.android.server.compartments;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The file that tells the processes which place an Isolated app is in (ADR-208, ADR-371). The system server writes it; the
 * telephony, Wi-Fi, Bluetooth and connectivity code read it, each with its own copy of this class, because they are other class
 * loaders or processes (a check of the package keeps the copies equal). Pure Java, no import beyond {@code java.util}.
 *
 * <p>Format: {@code s} and the 16 lower-case hex digits of the salt, then one line {@code p UID PLACE} for each ordinary app
 * uid that has a persona, in uid order, then one line {@code n UID} for each Isolated app uid that has a persona but no place
 * (no place data, or no country to choose a place in), in uid order, every line ended by a newline, at most 8192 lines. A uid
 * belongs to an ordinary app of some user ({@code uid % 100000} in 10000..19999) and a place is a positive number of
 * {@link Places}. A uid is on one line only. A reader that gets anything else refuses the whole file. An {@code n} uid is given
 * nothing of the real radio, scans or network names, as a uid with a place is, but no place to take the invented data from.
 */
final class PersonaFile {
    static final int MAX_LINES = 8192;
    private static final int FIRST_APP_ID = 10000;
    private static final int LAST_APP_ID = 19999;
    private static final int USER_OFFSET = 100000;
    private static final int SANDBOX_OFFSET = 10000;
    private static final Pattern SALT = Pattern.compile("s [0-9a-f]{16}");
    private static final Pattern LINE = Pattern.compile("p (0|[1-9][0-9]{0,9}) (0|[1-9][0-9]{0,9})");
    private static final Pattern NONE_LINE = Pattern.compile("n (0|[1-9][0-9]{0,9})");

    private final long salt;
    private final Map<Integer, Integer> places;
    private final Set<Integer> noPlace;

    private PersonaFile(long salt, Map<Integer, Integer> places, Set<Integer> noPlace) {
        this.salt = salt;
        this.places = places;
        this.noPlace = noPlace;
    }

    /** True when {@code uid} is an ordinary host app uid in some non-negative Android user. */
    static boolean isOrdinaryAppUid(long uid) {
        if (uid < FIRST_APP_ID || uid > Integer.MAX_VALUE) {
            return false;
        }
        long appId = uid % USER_OFFSET;
        return appId >= FIRST_APP_ID && appId <= LAST_APP_ID;
    }

    /** The text of the file for the app uids that have a place. */
    static String format(long salt, Map<Integer, Integer> uidToPlace) {
        return format(salt, uidToPlace, new TreeSet<>());
    }

    /** The text of the file for the app uids that have a place and the app uids that have a persona without one. */
    static String format(long salt, Map<Integer, Integer> uidToPlace, Set<Integer> uidsWithoutPlace) {
        if (uidToPlace == null || uidsWithoutPlace == null || uidToPlace.size() + uidsWithoutPlace.size() > MAX_LINES - 1) {
            throw new IllegalArgumentException("too many apps");
        }
        Set<Integer> none = new TreeSet<>();
        for (Integer uid : uidsWithoutPlace) {
            if (uid == null || !isOrdinaryAppUid(uid) || uidToPlace.containsKey(uid)) {
                throw new IllegalArgumentException("a uid is out of range or has a place as well");
            }
            none.add(uid);
        }
        Map<Integer, Integer> sorted = new TreeMap<>();
        for (Map.Entry<Integer, Integer> e : uidToPlace.entrySet()) {
            Integer uid = e.getKey();
            Integer place = e.getValue();
            if (uid == null || place == null || !isOrdinaryAppUid(uid) || place < 1) {
                throw new IllegalArgumentException("a uid or a place is out of range");
            }
            sorted.put(uid, place);
        }
        // Sixteen hex digits, padded with zeros: String.format is refused by the Bluetooth build (AndroidFrameworkEfficientStrings).
        String hex = Long.toHexString(salt);
        StringBuilder b = new StringBuilder("s ");
        for (int i = hex.length(); i < 16; i++) {
            b.append('0');
        }
        b.append(hex).append('\n');
        for (Map.Entry<Integer, Integer> e : sorted.entrySet()) {
            b.append("p ").append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        }
        for (Integer uid : none) {
            b.append("n ").append(uid).append('\n');
        }
        return b.toString();
    }

    /** @throws IllegalArgumentException for any text that is not exactly a file of the format */
    static PersonaFile parse(String text) {
        if (text == null || text.isEmpty() || text.charAt(text.length() - 1) != '\n') {
            throw new IllegalArgumentException("not a persona file");
        }
        Map<Integer, Integer> out = new HashMap<>();
        Set<Integer> none = new HashSet<>();
        long salt = 0;
        int start = 0;
        int lines = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            String line = text.substring(start, end);
            start = end + 1;
            if (++lines > MAX_LINES) {
                throw new IllegalArgumentException("too many lines");
            }
            if (lines == 1) {
                if (!SALT.matcher(line).matches()) {
                    throw new IllegalArgumentException("the salt line must come first");
                }
                salt = Long.parseUnsignedLong(line.substring(2), 16);
                continue;
            }
            if (NONE_LINE.matcher(line).matches()) {
                long uid = Long.parseLong(line.substring(2));
                if (!isOrdinaryAppUid(uid)) {
                    throw new IllegalArgumentException("a uid is out of range");
                }
                if (out.containsKey((int) uid) || !none.add((int) uid)) {
                    throw new IllegalArgumentException("a uid is repeated");
                }
                continue;
            }
            if (!LINE.matcher(line).matches()) {
                throw new IllegalArgumentException("not a place line");
            }
            int space = line.indexOf(' ', 2);
            long uid = Long.parseLong(line.substring(2, space));
            long place = Long.parseLong(line.substring(space + 1));
            if (!isOrdinaryAppUid(uid) || place < 1 || place > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("a uid or a place is out of range");
            }
            if (none.contains((int) uid) || out.put((int) uid, (int) place) != null) {
                throw new IllegalArgumentException("a uid is repeated");
            }
        }
        return new PersonaFile(salt, Collections.unmodifiableMap(out), Collections.unmodifiableSet(none));
    }

    long salt() {
        return salt;
    }

    /**
     * The place of this uid (and its SDK sandbox in the same user, app id 20000 to 29999, which answers for the host app 10000
     * below it), or 0 when the uid has no persona.
     */
    int placeOf(int uid) {
        Integer place = places.get(hostUidOf(uid));
        return place == null ? 0 : place;
    }

    /**
     * Whether this uid has a persona: a place, or a line {@code n} (a persona without a place). The checks of the Wi-Fi,
     * Bluetooth, connectivity and telephony code ask this, not {@link #placeOf}, which is 0 for both an app without a persona
     * and an app with one that has no place.
     */
    boolean hasPersona(int uid) {
        int hostUid = hostUidOf(uid);
        return places.containsKey(hostUid) || noPlace.contains(hostUid);
    }

    /** The host app uid in the same user, the SDK sandbox answering for the app 10000 below it; -1 for a negative uid. */
    private static int hostUidOf(int uid) {
        if (uid < 0) {
            return -1;
        }
        int appId = uid % USER_OFFSET;
        if (appId >= FIRST_APP_ID + SANDBOX_OFFSET && appId <= LAST_APP_ID + SANDBOX_OFFSET) {
            return uid - SANDBOX_OFFSET;
        }
        return uid;
    }
}
