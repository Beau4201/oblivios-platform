// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Bounded, per-user in-memory store of Tripwire session aggregates and recent events,
 * with history baseline subtraction and retention pruning (ADR-449).
 */
public final class TripwireStore {
    public static final int MAX_PACKAGES_PER_USER = 1024;
    public static final int MAX_RECENT_EVENTS = 512;
    public static final int MIN_RETENTION_DAYS = DecoyPolicy.MIN_RETENTION_DAYS;
    public static final int MAX_RETENTION_DAYS = DecoyPolicy.MAX_RETENTION_DAYS;
    private static final long SECONDS_PER_DAY = 86_400L;

    public static final class ChannelCounters {
        public final int channel;
        public final int fgSessions;
        public final int bgSessions;
        public final int deniedAttempts;
        public final int decoyHits;
        public final int substituteSessions;
        public final long firstSeenSec;
        public final long lastSeenSec;
        public final int label;

        public ChannelCounters(int channel, int fgSessions, int bgSessions, int deniedAttempts,
                int decoyHits, int substituteSessions, long firstSeenSec, long lastSeenSec, int label) {
            if (!SurfaceCatalog.isValidChannel(channel)) {
                throw new IllegalArgumentException("invalid channel: " + channel);
            }
            if (!SurfaceCatalog.isValidLabel(label)) {
                throw new IllegalArgumentException("invalid label: " + label);
            }
            if (fgSessions < 0 || bgSessions < 0 || deniedAttempts < 0
                    || decoyHits < 0 || substituteSessions < 0
                    || firstSeenSec < 0L || lastSeenSec < 0L || firstSeenSec > lastSeenSec) {
                throw new IllegalArgumentException("invalid counter or timestamp");
            }
            this.channel = channel;
            this.fgSessions = fgSessions;
            this.bgSessions = bgSessions;
            this.deniedAttempts = deniedAttempts;
            this.decoyHits = decoyHits;
            this.substituteSessions = substituteSessions;
            this.firstSeenSec = firstSeenSec;
            this.lastSeenSec = lastSeenSec;
            this.label = label;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ChannelCounters)) {
                return false;
            }
            ChannelCounters other = (ChannelCounters) o;
            return channel == other.channel
                    && fgSessions == other.fgSessions
                    && bgSessions == other.bgSessions
                    && deniedAttempts == other.deniedAttempts
                    && decoyHits == other.decoyHits
                    && substituteSessions == other.substituteSessions
                    && firstSeenSec == other.firstSeenSec
                    && lastSeenSec == other.lastSeenSec
                    && label == other.label;
        }

        @Override
        public int hashCode() {
            return Objects.hash(channel, fgSessions, bgSessions, deniedAttempts, decoyHits,
                    substituteSessions, firstSeenSec, lastSeenSec, label);
        }
    }

    public static final class AppSnapshot {
        public final int userId;
        public final String packageName;
        public final long lastSeenSec;
        public final int totalSessions;
        public final int bgSessions;
        public final int decoyHits;
        public final List<ChannelCounters> channels;

        public AppSnapshot(int userId, String packageName, long lastSeenSec, int totalSessions,
                int bgSessions, int decoyHits, List<ChannelCounters> channels) {
            this.userId = userId;
            this.packageName = packageName;
            this.lastSeenSec = lastSeenSec;
            this.totalSessions = totalSessions;
            this.bgSessions = bgSessions;
            this.decoyHits = decoyHits;
            this.channels = Collections.unmodifiableList(new ArrayList<>(channels));
        }
    }

    public static final class RecentEvent {
        public final int userId;
        public final String packageName;
        public final int channel;
        public final boolean isBackground;
        public final boolean wasDenied;
        public final boolean isDecoyHit;
        public final long atSec;

        public RecentEvent(int userId, String packageName, int channel, boolean isBackground,
                boolean wasDenied, boolean isDecoyHit, long atSec) {
            this.userId = userId;
            this.packageName = packageName;
            this.channel = channel;
            this.isBackground = isBackground;
            this.wasDenied = wasDenied;
            this.isDecoyHit = isDecoyHit;
            this.atSec = atSec;
        }
    }

    private static final class MutableCounters {
        int fgSessions;
        int bgSessions;
        int deniedAttempts;
        int decoyHits;
        int substituteSessions;
        long firstSeenSec;
        long lastSeenSec;
        int label = SurfaceCatalog.LABEL_OBSERVED;
        long persistFirstSeenSec = -1L;
        long persistLastSeenSec = -1L;
        int persistLabel = SurfaceCatalog.LABEL_OBSERVED;

        MutableCounters(long nowSec) {
            firstSeenSec = nowSec;
            lastSeenSec = nowSec;
        }

        MutableCounters copy() {
            MutableCounters c = new MutableCounters(firstSeenSec);
            c.fgSessions = fgSessions;
            c.bgSessions = bgSessions;
            c.deniedAttempts = deniedAttempts;
            c.decoyHits = decoyHits;
            c.substituteSessions = substituteSessions;
            c.lastSeenSec = lastSeenSec;
            c.label = label;
            return c;
        }

        ChannelCounters toImmutable(int channel) {
            return new ChannelCounters(channel, fgSessions, bgSessions, deniedAttempts, decoyHits,
                    substituteSessions, firstSeenSec, lastSeenSec, label);
        }
    }

    private static final class AppRecord {
        final String packageName;
        final TreeMap<Integer, MutableCounters> channels = new TreeMap<>();
        long lastSeenSec;

        AppRecord(String packageName, long nowSec) {
            this.packageName = packageName;
            this.lastSeenSec = nowSec;
        }

        int totalDecoyHits() {
            int sum = 0;
            for (MutableCounters c : channels.values()) {
                sum = satAdd(sum, c.decoyHits);
            }
            return sum;
        }

        AppSnapshot toSnapshot(int userId) {
            List<ChannelCounters> out = new ArrayList<>(channels.size());
            int total = 0;
            int bg = 0;
            int decoys = 0;
            long maxSeen = lastSeenSec;
            for (Map.Entry<Integer, MutableCounters> e : channels.entrySet()) {
                MutableCounters c = e.getValue();
                out.add(c.toImmutable(e.getKey()));
                total = satAdd(total, satAdd(c.fgSessions, c.bgSessions));
                bg = satAdd(bg, c.bgSessions);
                decoys = satAdd(decoys, c.decoyHits);
                if (c.lastSeenSec > maxSeen) {
                    maxSeen = c.lastSeenSec;
                }
            }
            return new AppSnapshot(userId, packageName, maxSeen, total, bg, decoys, out);
        }
    }

    private static final class UserState {
        final Map<String, AppRecord> apps = new HashMap<>();
        final ArrayDeque<RecentEvent> recent = new ArrayDeque<>();
        boolean historyEnabled;
        int retentionDays = DecoyPolicy.DEFAULT_RETENTION_DAYS;
        Map<String, Map<Integer, MutableCounters>> baseline = new HashMap<>();
    }

    private final SessionCoalescer mCoalescer = new SessionCoalescer();
    private final Map<Integer, UserState> mUsers = new HashMap<>();

    public synchronized void record(int userId, String packageName, int channel,
            boolean isBackground, boolean wasDenied, boolean isDecoyHit, boolean usedSubstitute,
            long nowMs) {
        if (userId < 0 || !SurfaceCatalog.validPackage(packageName)
                || !SurfaceCatalog.isValidChannel(channel)) {
            return;
        }
        long safeNowMs = Math.max(0L, nowMs);
        long nowSec = safeNowMs / 1000L;
        boolean startSession = mCoalescer.shouldStartNewSession(
                userId, packageName, channel, isBackground, wasDenied, isDecoyHit, safeNowMs);
        recordInternal(userId, packageName, channel, isBackground, wasDenied, isDecoyHit,
                usedSubstitute, startSession, nowSec);
    }

    public synchronized void recordActiveStart(int userId, String packageName, int channel,
            boolean isBackground, boolean usedSubstitute, long nowMs) {
        if (userId < 0 || !SurfaceCatalog.validPackage(packageName)
                || !SurfaceCatalog.isValidChannel(channel)) {
            return;
        }
        long safeNowMs = Math.max(0L, nowMs);
        long nowSec = safeNowMs / 1000L;
        boolean startSession = mCoalescer.consumeActiveStart(
                userId, packageName, channel, isBackground, safeNowMs);
        recordInternal(userId, packageName, channel, isBackground, false, false,
                usedSubstitute, startSession, nowSec);
    }

    public synchronized void recordActiveStop(int userId, String packageName, int channel,
            boolean isBackground, long nowMs) {
        if (userId < 0 || !SurfaceCatalog.validPackage(packageName)
                || !SurfaceCatalog.isValidChannel(channel)) {
            return;
        }
        mCoalescer.onActiveTransition(userId, packageName, channel, false, isBackground,
                Math.max(0L, nowMs));
    }

    private void recordInternal(int userId, String packageName, int channel,
            boolean isBackground, boolean wasDenied, boolean isDecoyHit, boolean usedSubstitute,
            boolean startSession, long nowSec) {
        UserState u = userState(userId);
        AppRecord app = u.apps.get(packageName);
        if (!startSession && (app == null || app.channels.get(channel) == null)) {
            return;
        }
        if (app == null) {
            if (u.apps.size() >= MAX_PACKAGES_PER_USER) {
                evictOne(userId, u);
            }
            app = new AppRecord(packageName, nowSec);
            u.apps.put(packageName, app);
        }
        if (nowSec > app.lastSeenSec) {
            app.lastSeenSec = nowSec;
        }
        MutableCounters c = app.channels.get(channel);
        if (c == null) {
            c = new MutableCounters(nowSec);
            app.channels.put(channel, c);
        }
        if (nowSec < c.firstSeenSec) {
            c.firstSeenSec = nowSec;
        }
        if (nowSec > c.lastSeenSec) {
            c.lastSeenSec = nowSec;
        }
        int lbl = SurfaceCatalog.labelFor(channel, isBackground, isDecoyHit);
        if (lbl == SurfaceCatalog.LABEL_INFERRED) {
            c.label = SurfaceCatalog.LABEL_INFERRED;
        }
        if (u.historyEnabled && (startSession || c.persistFirstSeenSec >= 0L)) {
            if (c.persistFirstSeenSec < 0L || nowSec < c.persistFirstSeenSec) {
                c.persistFirstSeenSec = nowSec;
            }
            if (nowSec > c.persistLastSeenSec) {
                c.persistLastSeenSec = nowSec;
            }
            if (lbl == SurfaceCatalog.LABEL_INFERRED) {
                c.persistLabel = SurfaceCatalog.LABEL_INFERRED;
            }
        }
        if (startSession) {
            if (isBackground) {
                c.bgSessions = satAdd(c.bgSessions, 1);
            } else {
                c.fgSessions = satAdd(c.fgSessions, 1);
            }
            if (wasDenied) {
                c.deniedAttempts = satAdd(c.deniedAttempts, 1);
            }
            if (isDecoyHit) {
                c.decoyHits = satAdd(c.decoyHits, 1);
            }
            if (usedSubstitute) {
                c.substituteSessions = satAdd(c.substituteSessions, 1);
            }
            if (u.recent.size() >= MAX_RECENT_EVENTS) {
                u.recent.removeFirst();
            }
            u.recent.addLast(new RecentEvent(
                    userId, packageName, channel, isBackground, wasDenied, isDecoyHit, nowSec));
        }
    }

    private void evictOne(int userId, UserState u) {
        String victimNoBait = null;
        long victimNoBaitSeen = Long.MAX_VALUE;
        String victimAny = null;
        long victimAnySeen = Long.MAX_VALUE;
        for (AppRecord r : u.apps.values()) {
            if (r.lastSeenSec < victimAnySeen) {
                victimAnySeen = r.lastSeenSec;
                victimAny = r.packageName;
            }
            if (r.totalDecoyHits() == 0 && r.lastSeenSec < victimNoBaitSeen) {
                victimNoBaitSeen = r.lastSeenSec;
                victimNoBait = r.packageName;
            }
        }
        String victim = victimNoBait != null ? victimNoBait : victimAny;
        if (victim != null) {
            u.apps.remove(victim);
            u.baseline.remove(victim);
            mCoalescer.clearApp(userId, victim);
        }
    }

    public synchronized List<AppSnapshot> snapshotForUsers(Set<Integer> userIds) {
        List<AppSnapshot> out = new ArrayList<>();
        if (userIds == null) {
            return out;
        }
        for (Integer uid : userIds) {
            if (uid == null) {
                continue;
            }
            UserState u = mUsers.get(uid);
            if (u == null) {
                continue;
            }
            for (AppRecord r : u.apps.values()) {
                out.add(r.toSnapshot(uid));
            }
        }
        out.sort(Comparator.comparingLong((AppSnapshot a) -> a.lastSeenSec).reversed()
                .thenComparingInt(a -> a.userId)
                .thenComparing(a -> a.packageName));
        return out;
    }

    public synchronized AppSnapshot snapshotApp(int userId, String packageName) {
        UserState u = mUsers.get(userId);
        if (u == null || packageName == null) {
            return null;
        }
        AppRecord r = u.apps.get(packageName);
        return r == null ? null : r.toSnapshot(userId);
    }

    public synchronized List<RecentEvent> recentForUsers(Set<Integer> userIds) {
        List<RecentEvent> out = new ArrayList<>();
        if (userIds == null) {
            return out;
        }
        for (Integer uid : userIds) {
            if (uid == null) {
                continue;
            }
            UserState u = mUsers.get(uid);
            if (u == null) {
                continue;
            }
            out.addAll(u.recent);
        }
        out.sort(Comparator.comparingLong((RecentEvent e) -> e.atSec).reversed());
        return out;
    }

    /**
     * Live history opt-in/opt-out or retention update. Enabling from off snapshots the
     * pre-enable baseline and resets persistable timestamps/labels so pre-opt-in touches
     * never leak to disk (ADR-157, ADR-449). Updating retention while enabled prunes
     * entries outside the new retention window immediately.
     */
    public synchronized void setHistoryEnabled(int userId, boolean enabled, int retentionDays, long nowMs) {
        if (userId < 0) {
            throw new IllegalArgumentException("negative userId: " + userId);
        }
        if (retentionDays < MIN_RETENTION_DAYS || retentionDays > MAX_RETENTION_DAYS) {
            throw new IllegalArgumentException("retentionDays out of range: " + retentionDays);
        }
        UserState u = userState(userId);
        boolean wasEnabled = u.historyEnabled;
        u.historyEnabled = enabled;
        u.retentionDays = retentionDays;
        if (!enabled) {
            u.baseline.clear();
            resetPersistMetadata(u);
            return;
        }
        if (!wasEnabled) {
            // Snapshot pre-enable live memory counts so enabling history never persists
            // counts recorded while history was off (ADR-157, ADR-449).
            u.baseline = snapshotBaseline(u);
            resetPersistMetadata(u);
        } else {
            pruneExpired(userId, u, nowMs);
        }
    }

    /**
     * Restores already-enabled history state when a user unlocks after boot: unlike a
     * live off-to-on toggle, pre-unlock BFU touches arrived while history was already
     * opted in and must not be subtracted into a baseline.
     */
    public synchronized void restoreHistoryEnabledOnUnlock(int userId, int retentionDays, long nowMs) {
        if (userId < 0) {
            throw new IllegalArgumentException("negative userId: " + userId);
        }
        if (retentionDays < MIN_RETENTION_DAYS || retentionDays > MAX_RETENTION_DAYS) {
            throw new IllegalArgumentException("retentionDays out of range: " + retentionDays);
        }
        UserState u = userState(userId);
        u.retentionDays = retentionDays;
        if (u.historyEnabled) {
            // The owner opted in while this profile was not loaded yet: that baseline stands.
            pruneExpired(userId, u, nowMs);
            return;
        }
        u.historyEnabled = true;
        u.baseline.clear();
        for (AppRecord r : u.apps.values()) {
            for (MutableCounters c : r.channels.values()) {
                if (c.persistFirstSeenSec < 0L) {
                    c.persistFirstSeenSec = c.firstSeenSec;
                    c.persistLastSeenSec = c.lastSeenSec;
                    c.persistLabel = c.label;
                }
            }
        }
        pruneExpired(userId, u, nowMs);
    }

    public synchronized Map<String, List<ChannelCounters>> persistableDeltas(int userId, long nowMs) {
        UserState u = mUsers.get(userId);
        if (u == null || !u.historyEnabled) {
            return Collections.emptyMap();
        }
        long cutoffSec = cutoffSec(u.retentionDays, nowMs);
        Map<String, List<ChannelCounters>> out = new TreeMap<>();
        for (AppRecord r : u.apps.values()) {
            Map<Integer, MutableCounters> baseApp = u.baseline.get(r.packageName);
            List<ChannelCounters> list = new ArrayList<>();
            for (Map.Entry<Integer, MutableCounters> e : r.channels.entrySet()) {
                int ch = e.getKey();
                MutableCounters live = e.getValue();
                MutableCounters base = baseApp == null ? null : baseApp.get(ch);
                int fg = Math.max(0, live.fgSessions - (base == null ? 0 : base.fgSessions));
                int bg = Math.max(0, live.bgSessions - (base == null ? 0 : base.bgSessions));
                int den = Math.max(0, live.deniedAttempts - (base == null ? 0 : base.deniedAttempts));
                int dec = Math.max(0, live.decoyHits - (base == null ? 0 : base.decoyHits));
                int sub = Math.max(0, live.substituteSessions - (base == null ? 0 : base.substituteSessions));
                if (fg > 0 || bg > 0 || den > 0 || dec > 0 || sub > 0) {
                    long last = live.persistLastSeenSec >= 0L ? live.persistLastSeenSec : live.lastSeenSec;
                    if (last < cutoffSec) {
                        continue;
                    }
                    long first = live.persistFirstSeenSec >= 0L ? live.persistFirstSeenSec : live.firstSeenSec;
                    if (first > last) {
                        first = last;
                    }
                    list.add(new ChannelCounters(ch, fg, bg, den, dec, sub,
                            first, last, live.persistLabel));
                }
            }
            if (!list.isEmpty()) {
                out.put(r.packageName, list);
            }
        }
        return out;
    }

    /**
     * Merges persisted history loaded on user unlock into live memory, pruning entries
     * older than the configured retention window while leaving pre-unlock counts intact.
     */
    public synchronized void mergePersistedHistory(int userId,
            Map<String, List<ChannelCounters>> loaded, long nowMs) {
        if (userId < 0 || loaded == null || loaded.isEmpty()) {
            return;
        }
        UserState u = userState(userId);
        long cutoffSec = cutoffSec(u.retentionDays, nowMs);
        for (Map.Entry<String, List<ChannelCounters>> e : loaded.entrySet()) {
            String pkg = e.getKey();
            if (!SurfaceCatalog.validPackage(pkg) || e.getValue() == null) {
                continue;
            }
            List<ChannelCounters> kept = new ArrayList<>();
            for (ChannelCounters cc : e.getValue()) {
                if (cc != null && cc.lastSeenSec >= cutoffSec) {
                    kept.add(cc);
                }
            }
            if (kept.isEmpty()) {
                continue;
            }
            AppRecord app = u.apps.get(pkg);
            if (app == null) {
                if (u.apps.size() >= MAX_PACKAGES_PER_USER) {
                    evictOne(userId, u);
                }
                app = new AppRecord(pkg, kept.get(0).lastSeenSec);
                u.apps.put(pkg, app);
            }
            for (ChannelCounters cc : kept) {
                if (cc.lastSeenSec > app.lastSeenSec) {
                    app.lastSeenSec = cc.lastSeenSec;
                }
                MutableCounters cur = app.channels.get(cc.channel);
                if (cur == null) {
                    cur = new MutableCounters(cc.firstSeenSec);
                    cur.lastSeenSec = cc.lastSeenSec;
                    app.channels.put(cc.channel, cur);
                } else {
                    if (cc.firstSeenSec < cur.firstSeenSec) {
                        cur.firstSeenSec = cc.firstSeenSec;
                    }
                    if (cc.lastSeenSec > cur.lastSeenSec) {
                        cur.lastSeenSec = cc.lastSeenSec;
                    }
                }
                cur.fgSessions = satAdd(cur.fgSessions, cc.fgSessions);
                cur.bgSessions = satAdd(cur.bgSessions, cc.bgSessions);
                cur.deniedAttempts = satAdd(cur.deniedAttempts, cc.deniedAttempts);
                cur.decoyHits = satAdd(cur.decoyHits, cc.decoyHits);
                cur.substituteSessions = satAdd(cur.substituteSessions, cc.substituteSessions);
                if (cc.label == SurfaceCatalog.LABEL_INFERRED) {
                    cur.label = SurfaceCatalog.LABEL_INFERRED;
                }
                if (cur.persistFirstSeenSec < 0L || cc.firstSeenSec < cur.persistFirstSeenSec) {
                    cur.persistFirstSeenSec = cc.firstSeenSec;
                }
                if (cc.lastSeenSec > cur.persistLastSeenSec) {
                    cur.persistLastSeenSec = cc.lastSeenSec;
                }
                if (cc.label == SurfaceCatalog.LABEL_INFERRED) {
                    cur.persistLabel = SurfaceCatalog.LABEL_INFERRED;
                }
            }
        }
    }

    private void pruneExpired(int userId, UserState u, long nowMs) {
        long cutoffSec = cutoffSec(u.retentionDays, nowMs);
        Iterator<Map.Entry<String, AppRecord>> appIt = u.apps.entrySet().iterator();
        while (appIt.hasNext()) {
            Map.Entry<String, AppRecord> entry = appIt.next();
            String pkg = entry.getKey();
            AppRecord r = entry.getValue();
            Map<Integer, MutableCounters> baseApp = u.baseline.get(pkg);
            long maxSeen = 0L;
            Iterator<Map.Entry<Integer, MutableCounters>> chIt = r.channels.entrySet().iterator();
            while (chIt.hasNext()) {
                Map.Entry<Integer, MutableCounters> chEntry = chIt.next();
                MutableCounters c = chEntry.getValue();
                if (c.lastSeenSec < cutoffSec) {
                    chIt.remove();
                    if (baseApp != null) {
                        baseApp.remove(chEntry.getKey());
                    }
                } else if (c.lastSeenSec > maxSeen) {
                    maxSeen = c.lastSeenSec;
                }
            }
            if (r.channels.isEmpty()) {
                appIt.remove();
                u.baseline.remove(pkg);
                mCoalescer.clearApp(userId, pkg);
            } else {
                r.lastSeenSec = maxSeen;
                if (baseApp != null && baseApp.isEmpty()) {
                    u.baseline.remove(pkg);
                }
            }
        }
        Iterator<RecentEvent> recIt = u.recent.iterator();
        while (recIt.hasNext()) {
            if (recIt.next().atSec < cutoffSec) {
                recIt.remove();
            }
        }
    }

    private static void resetPersistMetadata(UserState u) {
        for (AppRecord r : u.apps.values()) {
            for (MutableCounters c : r.channels.values()) {
                c.persistFirstSeenSec = -1L;
                c.persistLastSeenSec = -1L;
                c.persistLabel = SurfaceCatalog.LABEL_OBSERVED;
            }
        }
    }

    private static long cutoffSec(int retentionDays, long nowMs) {
        long nowSec = Math.max(0L, nowMs) / 1000L;
        return Math.max(0L, nowSec - (long) retentionDays * SECONDS_PER_DAY);
    }

    public synchronized void clearUser(int userId) {
        UserState u = mUsers.get(userId);
        if (u != null) {
            u.apps.clear();
            u.recent.clear();
            u.baseline.clear();
        }
        mCoalescer.clearUser(userId);
    }

    public synchronized void clearApp(int userId, String packageName) {
        if (packageName == null) {
            return;
        }
        UserState u = mUsers.get(userId);
        if (u != null) {
            u.apps.remove(packageName);
            u.baseline.remove(packageName);
            Iterator<RecentEvent> it = u.recent.iterator();
            while (it.hasNext()) {
                if (it.next().packageName.equals(packageName)) {
                    it.remove();
                }
            }
        }
        mCoalescer.clearApp(userId, packageName);
    }

    private UserState userState(int userId) {
        UserState u = mUsers.get(userId);
        if (u == null) {
            u = new UserState();
            mUsers.put(userId, u);
        }
        return u;
    }

    private static Map<String, Map<Integer, MutableCounters>> snapshotBaseline(UserState u) {
        Map<String, Map<Integer, MutableCounters>> snap = new LinkedHashMap<>();
        for (AppRecord r : u.apps.values()) {
            Map<Integer, MutableCounters> chMap = new HashMap<>();
            for (Map.Entry<Integer, MutableCounters> e : r.channels.entrySet()) {
                chMap.put(e.getKey(), e.getValue().copy());
            }
            snap.put(r.packageName, chMap);
        }
        return snap;
    }

    private static int satAdd(int a, int b) {
        long s = (long) a + (long) b;
        return s > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) s;
    }
}
