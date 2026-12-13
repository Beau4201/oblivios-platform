// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Coalesces burst API/AppOp events into sessions (60 s quiet window) so Tripwire
 * counts sessions rather than individual samples (ADR-311, ADR-449).
 */
public final class SessionCoalescer {
    public static final long SESSION_WINDOW_MS = 60_000L;
    public static final int MAX_KEYS = 8192;

    private static final class DiscreteKey {
        final int userId;
        final String packageName;
        final int channel;
        final boolean isBackground;
        final boolean wasDenied;
        final boolean isDecoyHit;

        DiscreteKey(int userId, String packageName, int channel,
                boolean isBackground, boolean wasDenied, boolean isDecoyHit) {
            this.userId = userId;
            this.packageName = packageName;
            this.channel = channel;
            this.isBackground = isBackground;
            this.wasDenied = wasDenied;
            this.isDecoyHit = isDecoyHit;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof DiscreteKey)) {
                return false;
            }
            DiscreteKey other = (DiscreteKey) o;
            return userId == other.userId
                    && channel == other.channel
                    && isBackground == other.isBackground
                    && wasDenied == other.wasDenied
                    && isDecoyHit == other.isDecoyHit
                    && packageName.equals(other.packageName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, packageName, channel, isBackground, wasDenied, isDecoyHit);
        }
    }

    private static final class ActiveKey {
        final int userId;
        final String packageName;
        final int channel;
        final boolean isBackground;

        ActiveKey(int userId, String packageName, int channel, boolean isBackground) {
            this.userId = userId;
            this.packageName = packageName;
            this.channel = channel;
            this.isBackground = isBackground;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ActiveKey)) {
                return false;
            }
            ActiveKey other = (ActiveKey) o;
            return userId == other.userId
                    && channel == other.channel
                    && isBackground == other.isBackground
                    && packageName.equals(other.packageName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, packageName, channel, isBackground);
        }
    }

    private static final class ActiveState {
        boolean active;
        long lastFinishMs = -1L;
    }

    private final LinkedHashMap<DiscreteKey, Long> mDiscreteLastMs =
            new LinkedHashMap<>(64, 0.75f, true);
    private final LinkedHashMap<ActiveKey, ActiveState> mActiveStates =
            new LinkedHashMap<>(32, 0.75f, true);

    /**
     * Returns true if this discrete event begins a new session, false if it falls
     * within {@link #SESSION_WINDOW_MS} of the previous event with the same tuple.
     */
    public boolean shouldStartNewSession(int userId, String packageName, int channel,
            boolean isBackground, boolean wasDenied, boolean isDecoyHit, long nowMs) {
        DiscreteKey key = new DiscreteKey(userId, packageName, channel, isBackground, wasDenied, isDecoyHit);
        Long prev = mDiscreteLastMs.get(key);
        boolean isNew = prev == null || nowMs < prev || (nowMs - prev) >= SESSION_WINDOW_MS;
        if (isNew && !wasDenied && !isDecoyHit) {
            ActiveState act = mActiveStates.get(new ActiveKey(userId, packageName, channel, isBackground));
            if (act != null && (act.active || (act.lastFinishMs >= 0L
                    && nowMs >= act.lastFinishMs && (nowMs - act.lastFinishMs) < SESSION_WINDOW_MS))) {
                isNew = false;
            }
        }
        if (prev == null && mDiscreteLastMs.size() >= MAX_KEYS) {
            Iterator<DiscreteKey> it = mDiscreteLastMs.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        mDiscreteLastMs.put(key, nowMs);
        return isNew;
    }

    /**
     * Records an active-op start/finish transition (microphone, camera, location).
     * A stray stop with no prior active state is ignored so it cannot suppress the first start.
     */
    public void onActiveTransition(int userId, String packageName, int channel,
            boolean active, boolean isBackground, long nowMs) {
        ActiveKey key = new ActiveKey(userId, packageName, channel, isBackground);
        if (!active) {
            // An app may start in foreground and finish in background (or vice versa):
            // clear active state across both keys so a finished op cannot stay stuck active.
            ActiveKey otherKey = new ActiveKey(userId, packageName, channel, !isBackground);
            ActiveState other = mActiveStates.get(otherKey);
            if (other != null && other.active) {
                other.active = false;
                other.lastFinishMs = nowMs;
            }
            ActiveState st = mActiveStates.get(key);
            if (st != null && st.active) {
                st.active = false;
                st.lastFinishMs = nowMs;
            }
            return;
        }
        ActiveState st = mActiveStates.get(key);
        if (st == null) {
            if (mActiveStates.size() >= MAX_KEYS) {
                Iterator<ActiveKey> it = mActiveStates.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            st = new ActiveState();
            mActiveStates.put(key, st);
        }
        st.active = true;
    }

    /**
     * Marks a continuous op active and returns true if this starts a new session
     * (i.e. not already active, not within {@link #SESSION_WINDOW_MS} of a recent
     * discrete session on the same channel, and at least {@link #SESSION_WINDOW_MS}
     * after the previous finish).
     */
    public boolean consumeActiveStart(int userId, String packageName, int channel,
            boolean isBackground, long nowMs) {
        ActiveKey key = new ActiveKey(userId, packageName, channel, isBackground);
        ActiveState st = mActiveStates.get(key);
        Long prevDiscrete = mDiscreteLastMs.get(
                new DiscreteKey(userId, packageName, channel, isBackground, false, false));
        boolean recentDiscrete = prevDiscrete != null && nowMs >= prevDiscrete
                && (nowMs - prevDiscrete) < SESSION_WINDOW_MS;
        if (st == null) {
            if (mActiveStates.size() >= MAX_KEYS) {
                Iterator<ActiveKey> it = mActiveStates.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            st = new ActiveState();
            st.active = true;
            mActiveStates.put(key, st);
            return !recentDiscrete;
        }
        if (st.active) {
            return false;
        }
        boolean isNew = !recentDiscrete && (st.lastFinishMs < 0L || nowMs < st.lastFinishMs
                || (nowMs - st.lastFinishMs) >= SESSION_WINDOW_MS);
        st.active = true;
        return isNew;
    }

    public void clearUser(int userId) {
        Iterator<Map.Entry<DiscreteKey, Long>> dit = mDiscreteLastMs.entrySet().iterator();
        while (dit.hasNext()) {
            if (dit.next().getKey().userId == userId) {
                dit.remove();
            }
        }
        Iterator<Map.Entry<ActiveKey, ActiveState>> ait = mActiveStates.entrySet().iterator();
        while (ait.hasNext()) {
            if (ait.next().getKey().userId == userId) {
                ait.remove();
            }
        }
    }

    public void clearApp(int userId, String packageName) {
        Iterator<Map.Entry<DiscreteKey, Long>> dit = mDiscreteLastMs.entrySet().iterator();
        while (dit.hasNext()) {
            DiscreteKey k = dit.next().getKey();
            if (k.userId == userId && k.packageName.equals(packageName)) {
                dit.remove();
            }
        }
        Iterator<Map.Entry<ActiveKey, ActiveState>> ait = mActiveStates.entrySet().iterator();
        while (ait.hasNext()) {
            ActiveKey k = ait.next().getKey();
            if (k.userId == userId && k.packageName.equals(packageName)) {
                ait.remove();
            }
        }
    }
}
