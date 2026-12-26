// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What each app had been recorded doing before its last update, and what the new version newly
 * asks (design 5.6, ADR-449). The difference is computed from the live counters when read.
 */
public final class UpdateLog {
    /** Above the number of permissions the platform lets the user grant, so none of those is cut. */
    public static final int MAX_PERMISSIONS = 256;
    public static final int MAX_PERMISSION_BYTES = 255;

    /**
     * One update of one app. The masks hold one bit per channel: the seen ones for the page, the
     * stored ones for the file, which may hold no more than the history file does.
     */
    public static final class Entry {
        public final long oldVersion;
        public final long newVersion;
        public final long updatedSec;
        public final List<String> newPermissions;
        public final int seenFg;
        public final int seenBg;
        public final int storedFg;
        public final int storedBg;
        /** False for an entry made or kept while history is off: it is never written. */
        public final boolean persistable;
        /** What the file may hold of {@link #newPermissions}: those of updates made with history on. */
        public final List<String> storedPermissions;

        public Entry(long oldVersion, long newVersion, long updatedSec, List<String> newPermissions,
                int seenFg, int seenBg, int storedFg, int storedBg, boolean persistable) {
            this(oldVersion, newVersion, updatedSec, newPermissions, seenFg, seenBg, storedFg,
                    storedBg, persistable, persistable ? newPermissions : Collections.emptyList());
        }

        Entry(long oldVersion, long newVersion, long updatedSec, List<String> newPermissions,
                int seenFg, int seenBg, int storedFg, int storedBg, boolean persistable,
                List<String> storedPermissions) {
            this.storedPermissions =
                    Collections.unmodifiableList(new ArrayList<>(storedPermissions));
            this.oldVersion = oldVersion;
            this.newVersion = newVersion;
            this.updatedSec = updatedSec;
            this.newPermissions = Collections.unmodifiableList(new ArrayList<>(newPermissions));
            this.seenFg = seenFg;
            this.seenBg = seenBg;
            this.storedFg = storedFg;
            this.storedBg = storedBg;
            this.persistable = persistable;
        }

        /** Channels touched now and never recorded before the update. */
        public int[] newChannels(List<TripwireStore.ChannelCounters> now) {
            int before = seenFg | seenBg;
            // nothing recorded before the update: there is nothing to compare with
            if (before == 0) {
                return new int[0];
            }
            return channels(mask(now, true) | mask(now, false), ~before);
        }

        /** Channels recorded only in the foreground before the update and now in the background. */
        public int[] newBackgroundChannels(List<TripwireStore.ChannelCounters> now) {
            return channels(mask(now, false), seenFg & ~seenBg);
        }
    }

    private final Map<Integer, Map<String, Entry>> mByUser = new HashMap<>();

    /** {@code persisted} is the part of {@code before} that the history file holds. */
    public static Entry entry(long oldVersion, long newVersion, long nowSec,
            Set<String> oldPermissions, Set<String> newPermissions,
            List<TripwireStore.ChannelCounters> before,
            List<TripwireStore.ChannelCounters> persisted) {
        TreeSet<String> added = new TreeSet<>(newPermissions);
        added.removeAll(oldPermissions);
        // a name the decoder refuses would make the whole file unreadable
        added.removeIf(name -> name.isEmpty()
                || name.getBytes(StandardCharsets.UTF_8).length > MAX_PERMISSION_BYTES);
        return new Entry(oldVersion, newVersion, nowSec, capped(added), mask(before, true),
                mask(before, false), mask(persisted, true), mask(persisted, false), true);
    }

    /**
     * History turned off: the channels and permissions of an entry stay in memory and are not written. A later update
     * writes the entry with its own, and keeps the old version number it started from. As the start of the comparison it
     * writes those of its channels that the old start had too, so the file tells which of them that were; if the old
     * start had none of them, it writes all that history holds (see add).
     */
    public synchronized void forgetStored(int userId) {
        Map<String, Entry> apps = mByUser.get(userId);
        if (apps != null) {
            apps.replaceAll((pkg, e) -> new Entry(e.oldVersion, e.newVersion, e.updatedSec,
                    e.newPermissions, e.seenFg, e.seenBg, 0, 0, false));
        }
    }

    /**
     * The entry of a new update. One that was not dismissed stays: the comparison still starts
     * before it, and what it added and the app still asks stays listed, so that a second update
     * cannot take a finding off the page.
     */
    public synchronized void add(int userId, String packageName, Entry next,
            Set<String> requested) {
        Entry old = get(userId, packageName);
        if (old == null) {
            put(userId, packageName, next);
            return;
        }
        TreeSet<String> added = new TreeSet<>(old.newPermissions);
        added.retainAll(requested);
        added.addAll(next.newPermissions);
        // with nothing recorded before the first of them, the comparison starts at this one
        Entry from = (old.seenFg | old.seenBg) == 0 ? next : old;
        int storedFg = from.storedFg;
        int storedBg = from.storedBg;
        if (from == old && (storedFg | storedBg) == 0) {
            // ObliviOS (ADR-449): forgotten with history off. The start is what history holds again and the old start
            // had, else what it holds: without one, the findings would be gone after a restart
            storedFg = next.storedFg & old.seenFg;
            storedBg = next.storedBg & old.seenBg;
            if ((storedFg | storedBg) == 0) {
                storedFg = next.storedFg;
                storedBg = next.storedBg;
            }
        }
        // whether the entry is written follows this update; what of it may be written does not
        // take back what an update with history off added
        TreeSet<String> stored = new TreeSet<>(old.storedPermissions);
        stored.retainAll(requested);
        stored.addAll(next.storedPermissions);
        put(userId, packageName, new Entry(old.oldVersion, next.newVersion, next.updatedSec,
                capped(added), from.seenFg, from.seenBg, storedFg, storedBg,
                next.persistable, capped(stored)));
    }

    public synchronized void put(int userId, String packageName, Entry entry) {
        Map<String, Entry> apps = mByUser.computeIfAbsent(userId, u -> new HashMap<>());
        if (apps.containsKey(packageName) || apps.size() < TripwireStore.MAX_PACKAGES_PER_USER) {
            apps.put(packageName, entry);
        }
    }

    public synchronized Entry get(int userId, String packageName) {
        Map<String, Entry> apps = mByUser.get(userId);
        return apps == null ? null : apps.get(packageName);
    }

    public synchronized void remove(int userId, String packageName) {
        Map<String, Entry> apps = mByUser.get(userId);
        if (apps != null) {
            apps.remove(packageName);
        }
    }

    public synchronized void removeUser(int userId) {
        mByUser.remove(userId);
    }

    /**
     * The entries the file may hold, each with no channel that the history file does not hold
     * now ({@code held}): a channel that history has pruned or cleared is not written again.
     */
    public synchronized Map<String, Entry> snapshot(int userId,
            Map<String, List<TripwireStore.ChannelCounters>> held) {
        Map<String, Entry> out = new HashMap<>();
        Map<String, Entry> apps = mByUser.get(userId);
        if (apps != null) {
            apps.forEach((pkg, e) -> {
                if (e.persistable) {
                    List<TripwireStore.ChannelCounters> kept =
                            held.getOrDefault(pkg, Collections.emptyList());
                    out.put(pkg, new Entry(e.oldVersion, e.newVersion, e.updatedSec,
                            e.storedPermissions, e.seenFg, e.seenBg,
                            e.storedFg & mask(kept, true), e.storedBg & mask(kept, false), true));
                }
            });
        }
        return out;
    }

    /** Adds stored entries; one made since the boot is newer and stays. */
    public synchronized void restore(int userId, Map<String, Entry> stored) {
        for (Map.Entry<String, Entry> e : stored.entrySet()) {
            if (get(userId, e.getKey()) == null) {
                put(userId, e.getKey(), e.getValue());
            }
        }
    }

    public synchronized void prune(int userId, long oldestSec) {
        Map<String, Entry> apps = mByUser.get(userId);
        if (apps != null) {
            apps.values().removeIf(e -> e.updatedSec < oldestSec);
        }
    }

    /** At most the number the file holds; the names of the platform first, so that other names
     * cannot push them past it. */
    private static List<String> capped(TreeSet<String> names) {
        List<String> kept = new ArrayList<>(names);
        kept.sort(Comparator.comparing((String name) -> !name.startsWith("android.")));
        return kept.size() > MAX_PERMISSIONS ? kept.subList(0, MAX_PERMISSIONS) : kept;
    }

    private static int mask(List<TripwireStore.ChannelCounters> counters, boolean foreground) {
        int mask = 0;
        for (TripwireStore.ChannelCounters c : counters) {
            if ((foreground ? c.fgSessions : c.bgSessions) > 0) {
                mask |= 1 << c.channel;
            }
        }
        return mask;
    }

    private static int[] channels(int mask, int allowed) {
        int bits = mask & allowed;
        int[] out = new int[Integer.bitCount(bits)];
        for (int ch = 0, i = 0; ch < SurfaceCatalog.CHANNEL_COUNT; ch++) {
            if ((bits & (1 << ch)) != 0) {
                out[i++] = ch;
            }
        }
        return out;
    }
}
