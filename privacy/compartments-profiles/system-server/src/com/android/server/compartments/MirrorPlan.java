// SPDX-License-Identifier: Apache-2.0
package com.android.server.compartments;

import com.android.server.compartments.PolicyStore.AppKey;
import com.android.server.compartments.Profiles.Cls;
import com.android.server.compartments.Profiles.SensorMode;
import com.android.server.compartments.Profiles.Value;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** What the enforcement points are told, computed from a store. Pure: the service applies the results. */
final class MirrorPlan {
    private MirrorPlan() {}

    /** Resolves installed packages, platform packages, and full Linux uids across all Android users (ADR-371, audit H2). */
    interface UidResolver {
        /** The uid of a package in user 0, or -1 when not installed there. */
        int uidOf(String pkg);

        /** The uid of a package in {@code userId}, or -1 when not installed there. */
        default int uidOf(int userId, String pkg) {
            return userId == 0 ? uidOf(pkg) : -1;
        }

        /** The packages installed in user 0; overridden by {@link #installedApps()} for multi-user callers. */
        default Collection<String> installedPackages() {
            return Collections.emptySet();
        }

        /**
         * The installed packages signed with the platform key in user 0; overridden by {@link #platformApps()} for multi-user
         * callers. Platform-signed packages follow no defaults (ADR-211); an explicit entry is still honoured.
         */
        default Collection<String> platformPackages() {
            return Collections.emptySet();
        }

        /** Every installed {@code (userId, packageName)} across all users on the device (H2 + ADR-371). */
        default Collection<AppKey> installedApps() {
            List<AppKey> out = new ArrayList<>();
            for (String pkg : installedPackages()) {
                if (PolicyStore.validPackage(pkg)) {
                    out.add(new AppKey(0, pkg));
                }
            }
            return out;
        }

        /** Every platform-signed {@code (userId, packageName)} across all users on the device (ADR-211 + H2). */
        default Collection<AppKey> platformApps() {
            List<AppKey> out = new ArrayList<>();
            for (String pkg : platformPackages()) {
                if (PolicyStore.validPackage(pkg)) {
                    out.add(new AppKey(0, pkg));
                }
            }
            return out;
        }
    }

    static final int USER_OFFSET = 100000;
    static final int FIRST_APP_ID = 10000;
    static final int LAST_APP_ID = 19999;

    /**
     * The value of the global setting that lists the packages allowed to read every settings key (ADR-175, ADR-371).
     * User-0 entries are written as {@code pkg}; non-zero users are written as {@code userId/pkg}, sorted lexicographically.
     */
    static String settingsRealPackages(PolicyStore s) {
        Set<String> tokens = new TreeSet<>();
        for (AppKey k : s.configuredApps()) {
            if (s.value(k.userId, k.pkg, Cls.SETTINGS) == Value.REAL) {
                tokens.add(k.toString());
            }
        }
        StringBuilder out = new StringBuilder();
        for (String token : tokens) {
            out.append(out.length() == 0 ? "" : ",").append(token);
        }
        return out.toString();
    }

    /** The {@code (userId, pkg)} apps that hold the loopback permission: only those the user set; the default is blocked. */
    static Set<AppKey> loopbackAllowedApps(PolicyStore s) {
        Set<AppKey> out = new TreeSet<>();
        for (AppKey k : s.configuredApps()) {
            if (s.value(k.userId, k.pkg, Cls.LOOPBACK) == Value.REAL) {
                out.add(k);
            }
        }
        return out;
    }

    /** User-0 packages that hold the loopback permission. */
    static Set<String> loopbackAllowed(PolicyStore s) {
        Set<String> out = new TreeSet<>();
        for (AppKey k : loopbackAllowedApps(s)) {
            if (k.userId == 0) {
                out.add(k.pkg);
            }
        }
        return out;
    }

    /**
     * The value of the global setting that lists the ordinary app uids allowed on the loopback interface, for the connectivity
     * module: the apps of {@link #loopbackAllowedApps} that are installed in their user and are ordinary apps.
     */
    static String loopbackAppIds(PolicyStore s, UidResolver r) {
        Set<Integer> ids = new TreeSet<>();
        for (AppKey k : loopbackAllowedApps(s)) {
            int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
            if (uid >= 0) {
                ids.add(uid);
            }
        }
        return LoopbackAppIds.format(ids);
    }

    /** The more protective of two modes: RAW, FOLDED, SUBSTITUTE, BLOCKED in that order. */
    static SensorMode stricter(SensorMode a, SensorMode b) {
        return rank(a) >= rank(b) ? a : b;
    }

    private static int rank(SensorMode m) {
        switch (m) {
            case RAW:
                return 0;
            case FOLDED:
                return 1;
            case SUBSTITUTE:
                return 2;
            default:
                return 3;
        }
    }

    /**
     * The file that the sensor service reads: "s SALT" (16 hex digits, the per-phone salt of the invented streams), "d MODE"
     * for every app without a line of its own, then "a UID MODE" for each configured app whose mode differs from that default,
     * in uid order. A line holds a full ordinary app uid ({@code userId * 100000 + appId}), so two profiles of the same package
     * in different users hold independent sensor modes (and each user's SDK sandbox maps back to its host uid in that user).
     */
    static String sensorModeFile(PolicyStore s, UidResolver r, long salt) {
        return sensorModeFile(s, r, salt, ActivityEstimator.Activity.STILL);
    }

    /**
     * The same file with what the phone is doing, for the invented streams: a line "t ACTIVITY" after the default when the
     * activity is not STILL (a file without the line reads as STILL).
     */
    static String sensorModeFile(PolicyStore s, UidResolver r, long salt, ActivityEstimator.Activity activity) {
        return sensorModeFile(s, r, salt, activity, null, null);
    }

    /**
     * The same file with per-uid hemisphere lines ({@code h UID S}) for Isolated apps whose persona place lies in the
     * southern hemisphere (audit M3: magnetic inclination points upward south of the equator).
     */
    static String sensorModeFile(PolicyStore s, UidResolver r, long salt, ActivityEstimator.Activity activity,
            PersonaFile persona, Places places) {
        SensorMode dflt = mode(s.defaults.profile, s.defaults.value(Cls.SENSORS));
        Map<Integer, SensorMode> perUid = new TreeMap<>();
        for (AppKey k : s.configuredApps()) {
            int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
            if (uid >= 0) {
                perUid.merge(uid, mode(s.policyOf(k.userId, k.pkg).profile, s.value(k.userId, k.pkg, Cls.SENSORS)),
                        MirrorPlan::stricter);
            }
        }
        Collection<AppKey> system = r.platformApps();
        // ObliviOS (ADR-462): an app of a space without an entry has the sensors of its space, not those of the "d" line
        Set<AppKey> platform = new TreeSet<>(system);
        for (AppKey k : r.installedApps()) {
            if (s.isSpace(k.userId) && !platform.contains(k)) {
                int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
                if (uid >= 0) {
                    perUid.merge(uid, mode(s.policyOf(k.userId, k.pkg).profile, s.value(k.userId, k.pkg, Cls.SENSORS)),
                            MirrorPlan::stricter);
                }
            }
        }
        // part of the system: the sensors of the Protected baseline (real motion, the bias folded), unless an entry (put above) says otherwise
        SensorMode baseline = mode(Profiles.Profile.PROTECTED, Value.REAL);
        for (AppKey k : system) {
            int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
            if (uid >= 0) {
                perUid.putIfAbsent(uid, baseline);
            }
        }
        Set<Integer> southern = new TreeSet<>();
        if (persona != null && places != null) {
            for (AppKey k : locationApps(s, r, places)) {
                int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
                if (uid >= 0) {
                    int placeId = persona.placeOf(uid);
                    if (placeId > 0) {
                        Places.Place p = places.byId(placeId);
                        if (p != null && p.lat < 0.0) {
                            southern.add(uid);
                        }
                    }
                }
            }
        }
        StringBuilder out = new StringBuilder(String.format("s %016x\n", salt)).append("d ").append(dflt).append('\n');
        if (activity != ActivityEstimator.Activity.STILL) {
            out.append("t ").append(activity).append('\n');
        }
        for (Map.Entry<Integer, SensorMode> e : perUid.entrySet()) {
            if (e.getValue() != dflt) {
                out.append("a ").append(e.getKey()).append(' ').append(e.getValue()).append('\n');
            }
        }
        for (Integer uid : southern) {
            out.append("h ").append(uid).append(" S\n");
        }
        return out.toString();
    }

    /** The {@code (userId, pkg)} apps whose location is blocked: configured apps plus unconfigured apps under Isolated+BLOCKED default (audit M2). */
    static Set<AppKey> locationBlockedApps(PolicyStore s) {
        return locationBlockedApps(s, null);
    }

    static Set<AppKey> locationBlockedApps(PolicyStore s, UidResolver r) {
        Set<AppKey> out = new TreeSet<>();
        for (AppKey k : s.configuredApps()) {
            if (s.value(k.userId, k.pkg, Cls.LOCATION) == Value.BLOCKED) {
                out.add(k);
            }
        }
        if (r != null) {
            Set<AppKey> platform = new TreeSet<>(r.platformApps());
            Set<AppKey> configured = s.configuredApps();
            for (AppKey k : r.installedApps()) {
                PolicyStore.AppPolicy d = s.defaultsFor(k.userId);
                if (d.profile == Profiles.Profile.ISOLATED && d.value(Cls.LOCATION) == Value.BLOCKED
                        && !platform.contains(k) && !configured.contains(k)) {
                    out.add(k);
                }
            }
        }
        return out;
    }

    /** User-0 packages whose location is blocked. */
    static Set<String> locationBlocked(PolicyStore s) {
        Set<String> out = new TreeSet<>();
        for (AppKey k : locationBlockedApps(s)) {
            if (k.userId == 0) {
                out.add(k.pkg);
            }
        }
        return out;
    }

    /**
     * The {@code (userId, pkg)} apps that the persona plan covers: those with an entry, and, when the defaults are Isolated and
     * the image has place data, every installed app across every user (D5, H2, ADR-371). Platform-signed packages
     * ({@link UidResolver#platformApps}) are excluded unless they have an explicit entry (ADR-211).
     */
    static Set<AppKey> locationApps(PolicyStore s, UidResolver r, Places places) {
        Set<AppKey> out = new TreeSet<>(s.configuredApps());
        if (places != null) {
            Set<AppKey> platform = new TreeSet<>(r.platformApps());
            for (AppKey k : r.installedApps()) {
                if (s.defaultsFor(k.userId).profile == Profiles.Profile.ISOLATED && !platform.contains(k)) {
                    out.add(k);
                }
            }
        }
        return out;
    }

    /** User-0 packages that the persona plan covers. */
    static Set<String> locationPackages(PolicyStore s, UidResolver r, Places places) {
        Set<String> out = new TreeSet<>();
        for (AppKey k : locationApps(s, r, places)) {
            if (k.userId == 0) {
                out.add(k.pkg);
            }
        }
        return out;
    }

    /** The seed of the Automatic place of one app uid on this phone: stable per uid, distinct across users/profiles and phones. */
    static long personaSeed(long salt, int uid) {
        return salt ^ (uid * 0x9E3779B97F4A7C15L);
    }

    /**
     * The place of a substituted app: the one the user chose when {@code places} knows it, else the one chosen for the app in
     * the real country; 0 when there is none (no place data, no country, a country without a place, an unknown chosen place).
     */
    private static int placeOf(PolicyStore.AppPolicy p, int uid, long salt, Places places, String country, double lat, double lon,
            int kept) {
        if (places == null) {
            return 0;
        }
        if (p.place != 0) {
            return places.byId(p.place) != null ? p.place : 0;
        }
        return kept > 0 ? kept : places.automaticFor(country, lat, lon, personaSeed(salt, uid));
    }

    /**
     * The place that an Automatic app keeps (design 4.1: chosen once per app uid and kept): the one the table of the last run
     * gave it, when the app was Automatic and substituted then as well and the place is still in the data.
     */
    private static int keptPlace(PolicyStore before, PersonaFile table, AppKey k, int uid, Places places) {
        if (before == null || table == null || places == null) {
            return 0;
        }
        if (before.policyOf(k.userId, k.pkg).place != 0 || before.value(k.userId, k.pkg, Cls.LOCATION) != Value.SUBSTITUTE) {
            return 0;
        }
        int kept = table.placeOf(uid);
        return kept > 0 && places.byId(kept) != null ? kept : 0;
    }

    /**
     * The {@code (userId, pkg)} apps that must start again when the store changes from {@code before} to {@code after}.
     * Only the affected user's instance is stopped; another profile of the same package is untouched.
     */
    static Set<AppKey> restartNeededApps(PolicyStore before, PolicyStore after) {
        Set<AppKey> all = new TreeSet<>(before.configuredApps());
        all.addAll(after.configuredApps());
        Set<AppKey> out = new TreeSet<>();
        for (AppKey k : all) {
            PolicyStore.AppPolicy a = before.policyOf(k.userId, k.pkg);
            PolicyStore.AppPolicy b = after.policyOf(k.userId, k.pkg);
            if (a.profile != b.profile || before.value(k.userId, k.pkg, Cls.SENSORS) != after.value(k.userId, k.pkg, Cls.SENSORS)
                    || before.value(k.userId, k.pkg, Cls.LOCATION) != after.value(k.userId, k.pkg, Cls.LOCATION)
                    || a.place != b.place) {
                out.add(k);
            }
        }
        return out;
    }

    /** User-0 packages that must start again when the store changes from {@code before} to {@code after}. */
    static Set<String> restartNeeded(PolicyStore before, PolicyStore after) {
        Set<String> out = new TreeSet<>();
        for (AppKey k : restartNeededApps(before, after)) {
            if (k.userId == 0) {
                out.add(k.pkg);
            }
        }
        return out;
    }

    static final int RETRY_FIRST_MS = 10_000;
    static final int RETRY_MAX_MS = 300_000;

    /** The wait before the next try to write the mirrors again: 10 seconds, then twice as long, at most 5 minutes. */
    static int nextRetryMs(int previousMs) {
        return previousMs <= 0 ? RETRY_FIRST_MS : (int) Math.min(2L * previousMs, RETRY_MAX_MS);
    }

    /** The full uid when it belongs to an ordinary app in some non-negative user; -1 for anything else (platform/sandbox/isolated/-1). */
    private static int ordinaryAppUid(int uid) {
        if (uid < FIRST_APP_ID) {
            return -1;
        }
        int appId = uid % USER_OFFSET;
        return appId >= FIRST_APP_ID && appId <= LAST_APP_ID ? uid : -1;
    }

    /**
     * The persona file ({@link PersonaFile}): a place line for each ordinary app uid whose location is substituted and that has
     * a place (see {@link #placeOf}), and a line without a place for each uid that has none (see {@link #personaLessAppIds}).
     */
    static String personaFile(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat, double lon) {
        return personaFile(s, r, salt, places, country, lat, lon, null, null);
    }

    /** The same file, where an Automatic app keeps the place that {@code table} (made for {@code before}) gave it, see {@link #keptPlace}. */
    static String personaFile(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat, double lon,
            PolicyStore before, PersonaFile table) {
        Map<Integer, Integer> perUid = new TreeMap<>();
        for (AppKey k : locationApps(s, r, places)) {
            int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
            if (uid < 0 || s.value(k.userId, k.pkg, Cls.LOCATION) != Value.SUBSTITUTE) {
                continue;
            }
            int place = placeOf(s.policyOf(k.userId, k.pkg), uid, salt, places, country, lat, lon,
                    keptPlace(before, table, k, uid, places));
            if (place > 0) {
                perUid.merge(uid, place, Math::min);
            }
        }
        Set<Integer> noPlace = personaLessAppIds(s, r, salt, places, country, lat, lon, before, table);
        noPlace.removeAll(perUid.keySet());  // one package of a shared uid has a place: the uid has a persona with it
        return PersonaFile.format(salt, perUid, noPlace);
    }

    /** The installed {@code (userId, pkg)} apps whose location is substituted but for which no persona can be made. */
    static Set<AppKey> locationUnresolvedApps(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon, PolicyStore before, PersonaFile table) {
        Set<AppKey> out = new TreeSet<>();
        for (AppKey k : locationApps(s, r, places)) {
            int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
            if (uid >= 0 && s.value(k.userId, k.pkg, Cls.LOCATION) == Value.SUBSTITUTE
                    && placeOf(s.policyOf(k.userId, k.pkg), uid, salt, places, country, lat, lon,
                            keptPlace(before, table, k, uid, places)) == 0) {
                out.add(k);
            }
        }
        return out;
    }

    /** User-0 installed packages whose location is substituted but for which no persona can be made. */
    static Set<String> locationUnresolved(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon) {
        return locationUnresolved(s, r, salt, places, country, lat, lon, null, null);
    }

    /** User-0 installed packages whose location is substituted but for which no persona can be made. */
    static Set<String> locationUnresolved(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon, PolicyStore before, PersonaFile table) {
        Set<String> out = new TreeSet<>();
        for (AppKey k : locationUnresolvedApps(s, r, salt, places, country, lat, lon, before, table)) {
            if (k.userId == 0) {
                out.add(k.pkg);
            }
        }
        return out;
    }

    /**
     * The full ordinary app uids that are given no position at delivery: {@link #locationBlockedApps} and
     * {@link #personaLessApps}.
     */
    static Set<Integer> locationWithheldAppIds(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon, PolicyStore before, PersonaFile table) {
        return uidsOf(locationDeniedApps(s, r, salt, places, country, lat, lon, before, table), r);
    }

    /**
     * The {@code (userId, pkg)} apps that lose their location permissions and are given no position at delivery: one set for
     * both, because {@code ACCESS_MEDIA_LOCATION} has no gate but the permission.
     */
    static Set<AppKey> locationDeniedApps(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon, PolicyStore before, PersonaFile table) {
        Set<AppKey> apps = new TreeSet<>(locationBlockedApps(s, r));
        for (AppKey k : personaLessApps(s, r, salt, places, country, lat, lon, before, table)) {
            if (ordinaryAppUid(r.uidOf(k.userId, k.pkg)) >= 0) {
                apps.add(k);  // never a system uid: its permissions are not an app's to lose
            }
        }
        return apps;
    }

    /**
     * The {@code (userId, pkg)} apps whose location is substituted but that have no place: {@link #locationUnresolvedApps}, and,
     * when the defaults are Isolated and the image has no place data, every installed non-platform app without an entry across
     * every user (D5, H2, ADR-371).
     */
    static Set<AppKey> personaLessApps(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon, PolicyStore before, PersonaFile table) {
        Set<AppKey> apps = new TreeSet<>(locationUnresolvedApps(s, r, salt, places, country, lat, lon, before, table));
        if (places == null) {
            Set<AppKey> platform = new TreeSet<>(r.platformApps());
            for (AppKey k : r.installedApps()) {
                if (s.defaultsFor(k.userId).profile == Profiles.Profile.ISOLATED && !s.hasEntry(k.userId, k.pkg)
                        && !platform.contains(k)) {
                    apps.add(k);
                }
            }
        }
        return apps;
    }

    /**
     * The {@code (userId, pkg)} apps whose rule substitutes the location, as far as that is known without place data: the apps
     * with an entry, and those without one under an Isolated default.
     */
    static Set<AppKey> locationSubstitutedApps(PolicyStore s, UidResolver r) {
        Set<AppKey> apps = personaLessApps(s, r, 0L, null, "", Double.NaN, Double.NaN, null, null);
        apps.removeIf(k -> s.value(k.userId, k.pkg, Cls.LOCATION) != Value.SUBSTITUTE);
        return apps;
    }

    /**
     * The substituted ordinary apps that {@code table} gives no place: all of them without a table. A line without a place
     * does not count: such an app gets no position and so loses the permission, as in an apply (ADR-371). Never a system uid:
     * its permissions are not an app's to lose.
     */
    static Set<AppKey> uncoveredApps(PolicyStore s, UidResolver r, PersonaFile table) {
        Set<AppKey> apps = locationSubstitutedApps(s, r);
        apps.removeIf(k -> {
            int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
            return uid < 0 || table != null && table.placeOf(uid) > 0;
        });
        return apps;
    }

    /**
     * The persona file that holds the substituted apps until an apply writes their table: the text {@code written}, or an empty
     * table without one, and a line without a place for each ordinary app uid that is substituted and that it lacks. Null when
     * it lacks none. It needs no place data or country. Throws when the readers would refuse the result: they keep the file
     * that they have then.
     */
    static String holdingFile(PolicyStore s, UidResolver r, String written) {
        PersonaFile table = written == null ? null : PersonaFile.parse(written);
        Set<Integer> lacking = uidsOf(locationSubstitutedApps(s, r), r);
        lacking.removeIf(uid -> table != null && table.hasPersona(uid));
        if (lacking.isEmpty()) {
            return null;
        }
        StringBuilder file = new StringBuilder(
                written != null ? written : PersonaFile.format(0L, Collections.emptyMap()));
        for (int uid : lacking) {
            file.append("n ").append(uid).append('\n');
        }
        String made = file.toString();
        PersonaFile.parse(made);
        return made;
    }

    /** User-0 packages whose location is substituted but that have no place. */
    static Set<String> personaLessPackages(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon, PolicyStore before, PersonaFile table) {
        Set<String> out = new TreeSet<>();
        for (AppKey k : personaLessApps(s, r, salt, places, country, lat, lon, before, table)) {
            if (k.userId == 0) {
                out.add(k.pkg);
            }
        }
        return out;
    }

    /** The full ordinary app uids of {@link #personaLessApps}: the apps that have a persona without a place. */
    static Set<Integer> personaLessAppIds(PolicyStore s, UidResolver r, long salt, Places places, String country, double lat,
            double lon, PolicyStore before, PersonaFile table) {
        return uidsOf(personaLessApps(s, r, salt, places, country, lat, lon, before, table), r);
    }

    static Set<Integer> uidsOf(Set<AppKey> apps, UidResolver r) {
        Set<Integer> out = new TreeSet<>();
        for (AppKey k : apps) {
            int uid = ordinaryAppUid(r.uidOf(k.userId, k.pkg));
            if (uid >= 0) {
                out.add(uid);
            }
        }
        return out;
    }

    private static SensorMode mode(Profiles.Profile p, Value v) {
        return Profiles.sensorMode(p, v);
    }
}
