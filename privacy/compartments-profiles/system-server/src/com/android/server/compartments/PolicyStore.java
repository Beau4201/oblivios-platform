// SPDX-License-Identifier: Apache-2.0
package com.android.server.compartments;

import com.android.server.compartments.Profiles.Cls;
import com.android.server.compartments.Profiles.Profile;
import com.android.server.compartments.Profiles.Value;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/**
 * The policy of every app per user: a profile, per-class values and, for an Isolated app, a place, plus the defaults that an
 * app the user has not set follows. Immutable. A store that cannot be read back reads as {@link #EMPTY}, in which every app is
 * Protected.
 */
final class PolicyStore {
    static final int MAX_APPS = 4096;
    /** Largest user id whose ordinary app range fits in a signed 32-bit int. */
    static final int MAX_USER_ID = (Integer.MAX_VALUE - MirrorPlan.LAST_APP_ID) / MirrorPlan.USER_OFFSET;
    /**
     * The size in bytes of the largest store that can be legal (G6): the header, the defaults, the count, and for each of
     * {@link #MAX_APPS} entries a 4-byte user id, a name of 255 characters (two bytes of length) and a policy of ten bytes. The
     * service reads a file up to this size; a smaller limit would turn a full store into "every app is Protected" at the next
     * start.
     */
    static final int MAX_ENCODED_BYTES = 5 + 10 + 4 + MAX_APPS * (4 + 2 + 255 + 10);
    private static final int MAGIC = 0x434D5031;
    /**
     * Version 2 added the location class and the place of an app; version 3 keys each entry by {@code (userId, packageName)}
     * (ADR-371). Version 1 and version 2 files read transparently with {@code userId = 0}.
     */
    private static final int VERSION = 3;
    private static final int VERSION_1_CLASSES = 3;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    /** One package in one Android user. */
    static final class AppKey implements Comparable<AppKey> {
        final int userId;
        final String pkg;

        AppKey(int userId, String pkg) {
            if (!validUserId(userId)) {
                throw new IllegalArgumentException("invalid userId");
            }
            if (!validPackage(pkg)) {
                throw new IllegalArgumentException("not a package name");
            }
            this.userId = userId;
            this.pkg = pkg;
        }

        @Override
        public int compareTo(AppKey o) {
            int c = Integer.compare(userId, o.userId);
            return c != 0 ? c : pkg.compareTo(o.pkg);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof AppKey)) {
                return false;
            }
            AppKey other = (AppKey) o;
            return userId == other.userId && pkg.equals(other.pkg);
        }

        @Override
        public int hashCode() {
            return userId * 31 + pkg.hashCode();
        }

        @Override
        public String toString() {
            return userId == 0 ? pkg : userId + "/" + pkg;
        }
    }

    /** A profile, the classes the user set on top of it and the place of the persona (0 is Automatic). */
    static final class AppPolicy {
        static final AppPolicy PROTECTED = new AppPolicy(Profile.PROTECTED, new Value[Cls.values().length], 0);

        final Profile profile;
        /** The id of a place of {@link Places}, or 0 for the place that is chosen for the app (Automatic). */
        final int place;
        private final Value[] overrides;

        AppPolicy(Profile profile, Value[] overrides, int place) {
            if (place < 0) {
                throw new IllegalArgumentException("a place is positive, or 0 for Automatic");
            }
            Value[] copy = new Value[Cls.values().length];
            System.arraycopy(overrides, 0, copy, 0, Math.min(overrides.length, copy.length));
            this.profile = profile;
            this.overrides = copy;
            this.place = place;
        }

        Value value(Cls c) {
            Value o = overrides[c.ordinal()];
            return o != null ? o : Profiles.defaultValue(profile, c);
        }

        /** True when the user set a class to a value its profile does not give: the identity then reads Custom (ADR-209). */
        boolean isCustom() {
            for (Value o : overrides) {
                if (o != null) {
                    return true;
                }
            }
            return false;
        }

        /** A new profile clears what the user set per class, and the place unless the app stays Isolated. */
        AppPolicy withProfile(Profile p) {
            return new AppPolicy(p, new Value[Cls.values().length], profile == Profile.ISOLATED && p == Profile.ISOLATED ? place : 0);
        }

        AppPolicy withPlace(int id) {
            return new AppPolicy(profile, overrides, id);
        }

        /** A value equal to the profile's own default is kept as no override. */
        AppPolicy withValue(Cls c, Value v) {
            if (!Profiles.isValid(c, v)) {
                throw new IllegalArgumentException(c + " cannot be " + v);
            }
            Value[] next = overrides.clone();
            next[c.ordinal()] = v == Profiles.defaultValue(profile, c) ? null : v;
            return new AppPolicy(profile, next, place);
        }
    }

    /** ObliviOS (ADR-462): what an app of a Private Space follows without an entry of its own (ADR-466). */
    private static final AppPolicy SPACE_DEFAULTS = new AppPolicy(Profile.ISOLATED, new Value[Cls.values().length], 0);
    private static final IntPredicate NO_SPACE = userId -> false;

    static final PolicyStore EMPTY = new PolicyStore(AppPolicy.PROTECTED, new TreeMap<>(), NO_SPACE);

    final AppPolicy defaults;
    private final TreeMap<AppKey, AppPolicy> apps;
    /** ObliviOS (ADR-462): the users that are a Private Space; the service says which, the file never holds it. */
    private final IntPredicate isSpace;

    private PolicyStore(AppPolicy defaults, TreeMap<AppKey, AppPolicy> apps, IntPredicate isSpace) {
        this.defaults = defaults;
        this.apps = apps;
        this.isSpace = isSpace;
    }

    /** The same store, told which users are a Private Space; every copy made from it keeps that. */
    PolicyStore withSpaces(IntPredicate spaces) {
        return new PolicyStore(defaults, apps, spaces);
    }

    boolean isSpace(int userId) {
        return isSpace.test(userId);
    }

    /** What an app of {@code userId} without an entry follows: its own constant in a space, else {@link #defaults}. */
    AppPolicy defaultsFor(int userId) {
        return isSpace(userId) ? SPACE_DEFAULTS : defaults;
    }

    static boolean validUserId(int userId) {
        return userId >= 0 && userId <= MAX_USER_ID;
    }

    static boolean validPackage(String name) {
        return name != null && name.length() <= 255 && PACKAGE.matcher(name).matches();
    }

    /**
     * What an app without an entry of its own follows may be Protected or Isolated, with its sensors set; never more. It has no
     * place: a persona is made for an app that has an entry.
     */
    static boolean validDefaults(AppPolicy d) {
        return d.profile != Profile.TRUSTED
                && d.place == 0
                && d.value(Cls.LOOPBACK) == Profiles.defaultValue(d.profile, Cls.LOOPBACK)
                && d.value(Cls.SETTINGS) == Profiles.defaultValue(d.profile, Cls.SETTINGS);
    }

    private AppPolicy lookup(int userId, String pkg) {
        if (!validUserId(userId) || !validPackage(pkg)) {
            return null;
        }
        return apps.get(new AppKey(userId, pkg));
    }

    AppPolicy policyOf(int userId, String pkg) {
        AppPolicy p = lookup(userId, pkg);
        return p != null ? p : defaultsFor(userId);
    }

    AppPolicy policyOf(String pkg) {
        return policyOf(0, pkg);
    }

    /** What is enforced for the app in {@code userId}: its own value, or what an app without an entry gets. */
    Value value(int userId, String pkg, Cls c) {
        AppPolicy p = lookup(userId, pkg);
        return p != null ? p.value(c) : valueWithoutEntry(userId, c);
    }

    Value value(String pkg, Cls c) {
        return value(0, pkg, c);
    }

    /**
     * The value of a class for an app that has no entry. The defaults give it; only Isolated defaults reach its location
     * (D5): {@link MirrorPlan#locationApps} then lists every installed app, so each gets a persona of its own, and Protected
     * defaults leave the location real.
     */
    Value valueWithoutEntry(Cls c) {
        return valueWithoutEntry(0, c);
    }

    private Value valueWithoutEntry(int userId, Cls c) {
        AppPolicy d = defaultsFor(userId);
        return c == Cls.LOCATION && d.profile != Profile.ISOLATED ? Value.REAL : d.value(c);
    }

    boolean hasEntry(int userId, String pkg) {
        return lookup(userId, pkg) != null;
    }

    boolean hasEntry(String pkg) {
        return hasEntry(0, pkg);
    }

    /** All configured {@code (userId, packageName)} entries across every user. */
    Set<AppKey> configuredApps() {
        return Collections.unmodifiableSet(apps.keySet());
    }

    /** Configured package names in {@code userId}. */
    Set<String> configuredForUser(int userId) {
        Set<String> out = new TreeSet<>();
        for (AppKey key : apps.keySet()) {
            if (key.userId == userId) {
                out.add(key.pkg);
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /** Configured package names in user 0. */
    Set<String> configured() {
        return configuredForUser(0);
    }

    PolicyStore withDefaults(AppPolicy d) {
        if (!validDefaults(d)) {
            throw new IllegalArgumentException("defaults may be Protected or Isolated with their own loopback and settings");
        }
        return new PolicyStore(d, apps, isSpace);
    }

    PolicyStore withApp(int userId, String pkg, AppPolicy p) {
        AppKey key = new AppKey(userId, pkg);
        if (!apps.containsKey(key) && apps.size() >= MAX_APPS) {
            throw new IllegalStateException("too many configured apps");
        }
        TreeMap<AppKey, AppPolicy> next = new TreeMap<>(apps);
        next.put(key, p);
        return new PolicyStore(defaults, next, isSpace);
    }

    PolicyStore withApp(String pkg, AppPolicy p) {
        return withApp(0, pkg, p);
    }

    /**
     * ObliviOS (ADR-208): the place of an app whose location is substituted in this store. Checked here, on the store that is
     * changed, so that a profile changed in between cannot be left with a place.
     */
    PolicyStore withPlaceOf(int userId, String pkg, int placeId) {
        if (value(userId, pkg, Cls.LOCATION) != Value.SUBSTITUTE) {
            throw new IllegalStateException("the location of this app is not substituted");
        }
        return withApp(userId, pkg, policyOf(userId, pkg).withPlace(placeId));
    }

    /** The app in {@code userId} follows the defaults again. */
    PolicyStore without(int userId, String pkg) {
        if (!hasEntry(userId, pkg)) {
            return this;
        }
        TreeMap<AppKey, AppPolicy> next = new TreeMap<>(apps);
        next.remove(new AppKey(userId, pkg));
        return new PolicyStore(defaults, next, isSpace);
    }

    PolicyStore without(String pkg) {
        return without(0, pkg);
    }

    /** Removes every entry belonging to {@code userId}, leaving all other users untouched. */
    PolicyStore withoutUser(int userId) {
        TreeMap<AppKey, AppPolicy> next = null;
        for (AppKey key : apps.keySet()) {
            if (key.userId == userId) {
                if (next == null) {
                    next = new TreeMap<>(apps);
                }
                next.remove(key);
            }
        }
        return next == null ? this : new PolicyStore(defaults, next, isSpace);
    }

    byte[] encode() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            writePolicy(out, defaults);
            out.writeInt(apps.size());
            for (Map.Entry<AppKey, AppPolicy> e : apps.entrySet()) {
                out.writeInt(e.getKey().userId);
                out.writeUTF(e.getKey().pkg);
                writePolicy(out, e.getValue());
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The store that {@code data} holds, or {@link #EMPTY} for anything that is not a valid v1, v2 or v3 store. */
    static PolicyStore decode(byte[] data) {
        PolicyStore s = decodeStrict(data);
        return s != null ? s : EMPTY;
    }

    /** The store that {@code data} holds, or {@code null} on any corruption/format error (audit M2). */
    static PolicyStore decodeStrict(byte[] data) {
        if (data == null) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != MAGIC) {
                return null;
            }
            int version = in.readByte();
            if (version != 1 && version != 2 && version != VERSION) {
                return null;
            }
            AppPolicy d = readPolicy(in, version);
            if (d == null || !validDefaults(d)) {
                return null;
            }
            int n = in.readInt();
            if (n < 0 || n > MAX_APPS) {
                return null;
            }
            TreeMap<AppKey, AppPolicy> apps = new TreeMap<>();
            for (int i = 0; i < n; i++) {
                int userId = version >= 3 ? in.readInt() : 0;
                String pkg = in.readUTF();
                AppPolicy p = readPolicy(in, version);
                if (p == null || !validUserId(userId) || !validPackage(pkg)) {
                    return null;
                }
                AppKey key = new AppKey(userId, pkg);
                if (apps.put(key, p) != null) {
                    return null;
                }
            }
            return in.read() == -1 ? new PolicyStore(d, apps, NO_SPACE) : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static void writePolicy(DataOutputStream out, AppPolicy p) throws IOException {
        out.writeByte(p.profile.ordinal());
        out.writeByte(Cls.values().length);
        for (Cls c : Cls.values()) {
            Value o = p.overrides[c.ordinal()];
            out.writeByte(o == null ? -1 : o.ordinal());
        }
        out.writeInt(p.place);
    }

    /**
     * Null for a value that is not valid; a file written with fewer classes reads with the rest at their defaults. A version 1
     * policy has three classes at most and no place.
     */
    private static AppPolicy readPolicy(DataInputStream in, int version) throws IOException {
        int profile = in.readUnsignedByte();
        int classes = in.readUnsignedByte();
        if (profile >= Profile.values().length || classes > (version == 1 ? VERSION_1_CLASSES : Cls.values().length)) {
            return null;
        }
        Value[] overrides = new Value[Cls.values().length];
        for (int i = 0; i < classes; i++) {
            int v = in.readByte();
            if (v == -1) {
                continue;
            }
            if (v < 0 || v >= Value.values().length || !Profiles.isValid(Cls.values()[i], Value.values()[v])) {
                return null;
            }
            overrides[i] = Value.values()[v];
        }
        int place = version == 1 ? 0 : in.readInt();
        return place < 0 ? null : new AppPolicy(Profile.values()[profile], overrides, place);
    }
}
