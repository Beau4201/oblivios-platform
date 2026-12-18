// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * What the user chose per {@code (userId, packageName)} (ADR-186, ADR-188, ADR-371): which apps use Tor, which apps are never
 * hidden from, and for which companies an app may show its real address (the answer to the "cannot reach host Y while it is
 * hidden" notification). An app that is in none of the lists is Direct for Tor and Masked for the default tier
 * ({@link Choice#DIRECT}). Stored as a versioned text file in device-protected storage:
 *
 * <pre>
 * exit-choices TAB 1
 * tor TAB key
 * open TAB key
 * show TAB key TAB company id
 * </pre>
 *
 * Where {@code key} is {@code package} for user 0 (backward-compatible with existing files; {@code 0/package} also reads as
 * user 0) and {@code userId/package} for non-zero users (such as {@code APP_SLOT} profiles). {@link #parse} never throws: a
 * file it cannot fully read gives the lines it could read and sets {@link #damaged()}. Pure Java.
 */
public final class Choices {
    /** DIRECT: the default, masked destinations. TOR: every connection through Tor. OPEN: never masked. */
    public enum Choice { DIRECT, TOR, OPEN }

    public static final String HEADER = "exit-choices\t1";
    /** Bounds per user (for Tor and Open) and global (for overrides and file size). */
    public static final int MAX_TOR_APPS = 48;
    public static final int MAX_OPEN_APPS = 24;
    public static final int MAX_SHOWN = 256;
    public static final int MAX_FILE_CHARS = 64 * 1024;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern USER_ID = Pattern.compile("0|[1-9][0-9]{0,5}");

    private final Set<String> tor = new TreeSet<>();
    private final Set<String> open = new TreeSet<>();
    /** canonical app key -> companies whose hosts may see this app's real address. */
    private final Map<String, Set<Integer>> shown = new TreeMap<>();
    private boolean damaged;

    public static boolean validUserId(int userId) {
        return userId >= 0 && userId <= UidRanges.MAX_USER;
    }

    public static boolean validPackage(String name) {
        return name != null && name.length() <= 255 && PACKAGE.matcher(name).matches();
    }

    /** Canonical storage key: {@code pkg} for user 0, {@code userId/pkg} for non-zero users; null when invalid. */
    public static String keyOf(int userId, String pkg) {
        if (!validUserId(userId) || !validPackage(pkg)) {
            return null;
        }
        return userId == 0 ? pkg : userId + "/" + pkg;
    }

    /** Normalizes a stored key ({@code pkg}, {@code 0/pkg}, or {@code userId/pkg}); null when invalid. */
    public static String normalizeKey(String raw) {
        if (raw == null) {
            return null;
        }
        int slash = raw.indexOf('/');
        if (slash < 0) {
            return validPackage(raw) ? raw : null;
        }
        String u = raw.substring(0, slash);
        String pkg = raw.substring(slash + 1);
        if (!USER_ID.matcher(u).matches()) {
            return null;
        }
        return keyOf(Integer.parseInt(u), pkg);
    }

    /** Extracts the userId from a canonical key ({@code 0} for bare {@code pkg}). */
    public static int userIdOfKey(String canonicalKey) {
        int slash = canonicalKey.indexOf('/');
        return slash < 0 ? 0 : Integer.parseInt(canonicalKey.substring(0, slash));
    }

    /** Extracts the package from a canonical key. */
    public static String packageOfKey(String canonicalKey) {
        return canonicalKey.substring(canonicalKey.indexOf('/') + 1);
    }

    private static int countForUser(Set<String> keys, int userId) {
        return ofUser(keys, userId).size();
    }

    public Choice choiceOf(int userId, String pkg) {
        String key = keyOf(userId, pkg);
        return key == null ? Choice.DIRECT : choiceOfKey(key);
    }

    public Choice choiceOf(String pkg) {
        return choiceOf(0, pkg);
    }

    private Choice choiceOfKey(String key) {
        return tor.contains(key) ? Choice.TOR : open.contains(key) ? Choice.OPEN : Choice.DIRECT;
    }

    /** Whether {@link #set} would take the choice: bad user/package, 49th Tor app or 25th Open app in that user are refused. */
    public boolean accepts(int userId, String pkg, Choice choice) {
        String key = keyOf(userId, pkg);
        if (key == null) {
            return false;
        }
        return acceptsKey(key, userId, choice);
    }

    public boolean accepts(String pkg, Choice choice) {
        return accepts(0, pkg, choice);
    }

    private boolean acceptsKey(String key, int userId, Choice choice) {
        switch (choice) {
            case TOR:
                return tor.contains(key) || countForUser(tor, userId) < MAX_TOR_APPS;
            case OPEN:
                return open.contains(key) || countForUser(open, userId) < MAX_OPEN_APPS;
            default:
                return true; // Direct is always taken
        }
    }

    /** False when the choice was not taken (see {@link #accepts}); then nothing changed. */
    public boolean set(int userId, String pkg, Choice choice) {
        String key = keyOf(userId, pkg);
        if (key == null) {
            return false;
        }
        return setKey(key, userId, choice);
    }

    public boolean set(String pkg, Choice choice) {
        return set(0, pkg, choice);
    }

    private boolean setKey(String key, int userId, Choice choice) {
        if (!acceptsKey(key, userId, choice)) {
            return false;
        }
        tor.remove(key);
        open.remove(key);
        if (choice == Choice.TOR) {
            tor.add(key);
        } else if (choice == Choice.OPEN) {
            open.add(key);
        }
        return true;
    }

    public Set<String> torApps() {
        return Collections.unmodifiableSet(tor);
    }

    public Set<String> torApps(int userId) {
        return ofUser(tor, userId);
    }

    public Set<String> openApps(int userId) {
        return ofUser(open, userId);
    }

    private static Set<String> ofUser(Set<String> keys, int userId) {
        Set<String> out = new TreeSet<>();
        for (String k : keys) {
            if (userIdOfKey(k) == userId) {
                out.add(k);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /** ObliviOS (PS-24): the choices of a removed user go with it; true when there was one. Never for user 0. */
    public boolean forgetUser(int userId) {
        if (userId <= 0) {
            throw new IllegalArgumentException("only a removed user is forgotten");
        }
        return tor.removeIf(k -> userIdOfKey(k) == userId)
                | open.removeIf(k -> userIdOfKey(k) == userId)
                | shown.keySet().removeIf(k -> userIdOfKey(k) == userId);
    }

    /**
     * ObliviOS (AP-07): forgets Tor/Open/override choices for one uninstalled {@code (userId, pkg)} copy. Never for user 0
     * (AP-REV-16): a recycled user id exists only above 0, and the choice of an owner app must survive an uninstall and a
     * reinstall, or an app set to Tor would take the default exit without a notice.
     */
    public boolean forgetApp(int userId, String pkg) {
        if (userId <= 0) {
            return false;
        }
        String key = keyOf(userId, pkg);
        if (key == null) {
            return false;
        }
        boolean removed = tor.remove(key);
        removed |= open.remove(key);
        removed |= shown.remove(key) != null;
        return removed;
    }

    /** The apps that are never masked. */
    public Set<String> openApps() {
        return Collections.unmodifiableSet(open);
    }

    public boolean showsAddress(int userId, String pkg, int company) {
        String key = keyOf(userId, pkg);
        return key != null && showsAddressKey(key, company);
    }

    public boolean showsAddress(String pkg, int company) {
        return showsAddress(0, pkg, company);
    }

    private boolean showsAddressKey(String key, int company) {
        Set<Integer> s = shown.get(key);
        return s != null && s.contains(company);
    }

    /** False when the choice was not taken (bad user/package, company below 1, or the table is full). */
    public boolean setShowsAddress(int userId, String pkg, int company, boolean show) {
        String key = keyOf(userId, pkg);
        if (key == null) {
            return false;
        }
        return setShowsAddressKey(key, company, show);
    }

    public boolean setShowsAddress(String pkg, int company, boolean show) {
        return setShowsAddress(0, pkg, company, show);
    }

    private boolean setShowsAddressKey(String key, int company, boolean show) {
        if (company < 1) {
            return false;
        }
        if (!show) {
            Set<Integer> s = shown.get(key);
            if (s != null) {
                s.remove(company);
                if (s.isEmpty()) {
                    shown.remove(key);
                }
            }
            return true;
        }
        if (!showsAddressKey(key, company) && shownCount() >= MAX_SHOWN) {
            return false;
        }
        shown.computeIfAbsent(key, k -> new TreeSet<>()).add(company);
        return true;
    }

    /** The companies an app in {@code userId} may show its address to, sorted; the list that goes to the daemon in SetOverrides. */
    public int[] shownCompanies(int userId, String pkg) {
        String key = keyOf(userId, pkg);
        Set<Integer> s = key == null ? null : shown.get(key);
        if (s == null) {
            return new int[0];
        }
        int[] out = new int[s.size()];
        int i = 0;
        for (int c : s) {
            out[i++] = c;
        }
        return out;
    }

    public int[] shownCompanies(String pkg) {
        return shownCompanies(0, pkg);
    }

    /** The keys that have a "show the address" choice. */
    public Set<String> packagesWithOverrides() {
        return Collections.unmodifiableSet(shown.keySet());
    }

    /** ObliviOS (PS-24): packages in {@code userId} that have a "show the address" choice, as bare package names. */
    public Set<String> packagesWithOverrides(int userId) {
        Set<String> out = new TreeSet<>();
        for (String k : shown.keySet()) {
            if (userIdOfKey(k) == userId) {
                int slash = k.indexOf('/');
                out.add(slash < 0 ? k : k.substring(slash + 1));
            }
        }
        return Collections.unmodifiableSet(out);
    }

    private int shownCount() {
        int n = 0;
        for (Set<Integer> s : shown.values()) {
            n += s.size();
        }
        return n;
    }

    /** True when the file this was read from was not read whole. */
    public boolean damaged() {
        return damaged;
    }

    public String serialize() {
        StringBuilder b = new StringBuilder(HEADER).append('\n');
        for (String p : tor) {
            b.append("tor\t").append(p).append('\n');
        }
        for (String p : open) {
            b.append("open\t").append(p).append('\n');
        }
        for (Map.Entry<String, Set<Integer>> e : shown.entrySet()) {
            for (int c : e.getValue()) {
                b.append("show\t").append(e.getKey()).append('\t').append(c).append('\n');
            }
        }
        return b.toString();
    }

    public static Choices parse(String text) {
        Choices c = new Choices();
        if (text == null || text.isEmpty()) {
            return c; // no file yet: the defaults, nothing was lost
        }
        List<String> lines = new ArrayList<>();
        if (text.length() > MAX_FILE_CHARS) {
            c.damaged = true;
            return c;
        }
        for (String l : text.split("\n", -1)) {
            lines.add(l);
        }
        if (!HEADER.equals(lines.get(0))) {
            c.damaged = true;
            return c;
        }
        for (String line : lines.subList(1, lines.size())) {
            if (line.isEmpty()) {
                continue;
            }
            String[] f = line.split("\t", -1);
            boolean ok = false;
            if (f.length == 2 && f[0].equals("tor")) {
                String key = normalizeKey(f[1]);
                // An app on a tor line and an open line is a damaged file: the later line would silently replace the earlier.
                ok = key != null && c.choiceOfKey(key) != Choice.OPEN && c.setKey(key, userIdOfKey(key), Choice.TOR);
            } else if (f.length == 2 && f[0].equals("open")) {
                String key = normalizeKey(f[1]);
                ok = key != null && c.choiceOfKey(key) != Choice.TOR && c.setKey(key, userIdOfKey(key), Choice.OPEN);
            } else if (f.length == 3 && f[0].equals("show") && f[2].matches("[0-9]{1,9}")) {
                String key = normalizeKey(f[1]);
                ok = key != null && c.setShowsAddressKey(key, Integer.parseInt(f[2]), true);
            }
            if (!ok) {
                c.damaged = true;
            }
        }
        return c;
    }
}
