// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Immutable Tripwire configuration: history settings, default invisible-bait toggle,
 * per-(userId, packageName, surface) decoy overrides, and deterministic per-app seed
 * derivation (ADR-449).
 */
public final class DecoyPolicy {
    public static final int DECOY_OFF = 0;
    public static final int DECOY_BAIT = 1;
    public static final int DECOY_SUBSTITUTE = 2;
    public static final int MAX_MODE = DECOY_SUBSTITUTE;

    public static final int MIN_RETENTION_DAYS = 1;
    public static final int MAX_RETENTION_DAYS = 90;
    public static final int DEFAULT_RETENTION_DAYS = 7;
    public static final int MAX_OVERRIDES = 4096;

    public static final DecoyPolicy DEFAULT =
            new DecoyPolicy(false, DEFAULT_RETENTION_DAYS, true, Collections.emptyMap(), false);

    public static final class OverrideKey implements Comparable<OverrideKey> {
        public final int userId;
        public final String packageName;
        public final int surface;

        public OverrideKey(int userId, String packageName, int surface) {
            if (userId < 0) {
                throw new IllegalArgumentException("negative userId: " + userId);
            }
            if (!SurfaceCatalog.validPackage(packageName)) {
                throw new IllegalArgumentException("invalid packageName: " + packageName);
            }
            if (!SurfaceCatalog.isValidSurface(surface)) {
                throw new IllegalArgumentException("invalid surface: " + surface);
            }
            this.userId = userId;
            this.packageName = packageName;
            this.surface = surface;
        }

        @Override
        public int compareTo(OverrideKey o) {
            int c = Integer.compare(userId, o.userId);
            if (c != 0) {
                return c;
            }
            c = packageName.compareTo(o.packageName);
            if (c != 0) {
                return c;
            }
            return Integer.compare(surface, o.surface);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof OverrideKey)) {
                return false;
            }
            OverrideKey other = (OverrideKey) o;
            return userId == other.userId
                    && surface == other.surface
                    && packageName.equals(other.packageName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, packageName, surface);
        }
    }

    private final boolean mHistoryEnabled;
    private final int mRetentionDays;
    private final boolean mDefaultBaitEnabled;
    private final Map<OverrideKey, Integer> mOverrides;

    private final boolean mClipboardDecoyGlobal;

    DecoyPolicy(boolean historyEnabled, int retentionDays, boolean defaultBaitEnabled,
            Map<OverrideKey, Integer> overrides, boolean clipboardDecoyGlobal) {
        if (retentionDays < MIN_RETENTION_DAYS || retentionDays > MAX_RETENTION_DAYS) {
            throw new IllegalArgumentException("retentionDays out of range: " + retentionDays);
        }
        if (overrides.size() > MAX_OVERRIDES) {
            throw new IllegalArgumentException("too many overrides: " + overrides.size());
        }
        TreeMap<OverrideKey, Integer> copy = new TreeMap<>();
        for (Map.Entry<OverrideKey, Integer> e : overrides.entrySet()) {
            int mode = e.getValue();
            if (!isValidMode(mode)) {
                throw new IllegalArgumentException("invalid decoy mode: " + mode);
            }
            copy.put(e.getKey(), mode);
        }
        mHistoryEnabled = historyEnabled;
        mRetentionDays = retentionDays;
        mDefaultBaitEnabled = defaultBaitEnabled;
        mOverrides = Collections.unmodifiableMap(copy);
        mClipboardDecoyGlobal = clipboardDecoyGlobal;
    }

    public boolean clipboardDecoyGlobal() {
        return mClipboardDecoyGlobal;
    }

    public static boolean isValidMode(int mode) {
        return mode >= DECOY_OFF && mode <= MAX_MODE;
    }

    public boolean historyEnabled() {
        return mHistoryEnabled;
    }

    public int retentionDays() {
        return mRetentionDays;
    }

    public boolean defaultBaitEnabled() {
        return mDefaultBaitEnabled;
    }

    public Map<OverrideKey, Integer> overrides() {
        return mOverrides;
    }

    public int modeFor(int userId, String packageName, int surface) {
        return modeFor(userId, packageName, surface, false);
    }

    /**
     * Effective decoy mode for {@code (userId, packageName, surface)}.
     * Identified apps ({@code Profile.TRUSTED}) never receive {@link #DECOY_BAIT}
     * (neither by default nor from a stale override, ADR-449).
     */
    public int modeFor(int userId, String packageName, int surface, boolean isIdentified) {
        return modeFor(userId, packageName, surface, isIdentified, false);
    }

    /**
     * People and Secrets have no bait: they are substituted or off. An override decides; without one, People follows the
     * app being Substituted in Compartments (ADR-470) and Secrets, the clipboard decoy, only the global switch (ADR-471).
     */
    public int modeFor(int userId, String packageName, int surface, boolean isIdentified, boolean isSubstituted) {
        OverrideKey key = new OverrideKey(userId, packageName, surface);
        Integer explicit = mOverrides.get(key);
        if (surface == SurfaceCatalog.SURFACE_PEOPLE || surface == SurfaceCatalog.SURFACE_SECRETS) {
            boolean unset = surface == SurfaceCatalog.SURFACE_PEOPLE ? isSubstituted : mClipboardDecoyGlobal;
            boolean on = explicit != null ? explicit == DECOY_SUBSTITUTE : unset;
            return on ? DECOY_SUBSTITUTE : DECOY_OFF;
        }
        if (explicit != null) {
            return (isIdentified && explicit == DECOY_BAIT) ? DECOY_OFF : explicit;
        }
        if (!isIdentified && mDefaultBaitEnabled && surface == SurfaceCatalog.SURFACE_FILES_MEDIA) {
            return DECOY_BAIT;
        }
        return DECOY_OFF;
    }

    /** The strongest mode of the packages of one uid: they share a sandbox, so what one is served the others can read. */
    public int modeForUid(int userId, String[] packageNames, int surface, boolean isIdentified, boolean isSubstituted) {
        int mode = DECOY_OFF;
        for (String packageName : packageNames) {
            // a name without an override key has no override: it must not end the decision for the others
            if (SurfaceCatalog.validPackage(packageName)) {
                mode = Math.max(mode, modeFor(userId, packageName, surface, isIdentified, isSubstituted));
            }
        }
        return mode;
    }

    public DecoyPolicy withHistory(boolean enabled, int retentionDays) {
        return new DecoyPolicy(enabled, retentionDays, mDefaultBaitEnabled, mOverrides, mClipboardDecoyGlobal);
    }

    public DecoyPolicy withDefaultBait(boolean enabled) {
        return new DecoyPolicy(mHistoryEnabled, mRetentionDays, enabled, mOverrides, mClipboardDecoyGlobal);
    }

    public DecoyPolicy withClipboardDecoyGlobal(boolean enabled) {
        return new DecoyPolicy(mHistoryEnabled, mRetentionDays, mDefaultBaitEnabled, mOverrides, enabled);
    }

    public DecoyPolicy withAppOverride(int userId, String packageName, int surface, int mode) {
        if (!isValidMode(mode)) {
            throw new IllegalArgumentException("invalid decoy mode: " + mode);
        }
        OverrideKey key = new OverrideKey(userId, packageName, surface);
        TreeMap<OverrideKey, Integer> next = new TreeMap<>(mOverrides);
        if (!next.containsKey(key) && next.size() >= MAX_OVERRIDES) {
            throw new IllegalStateException("override limit reached: " + MAX_OVERRIDES);
        }
        next.put(key, mode);
        return new DecoyPolicy(mHistoryEnabled, mRetentionDays, mDefaultBaitEnabled, next, mClipboardDecoyGlobal);
    }

    public DecoyPolicy withoutApp(int userId, String packageName) {
        TreeMap<OverrideKey, Integer> next = new TreeMap<>();
        for (Map.Entry<OverrideKey, Integer> e : mOverrides.entrySet()) {
            OverrideKey k = e.getKey();
            if (k.userId != userId || !k.packageName.equals(packageName)) {
                next.put(k, e.getValue());
            }
        }
        return new DecoyPolicy(mHistoryEnabled, mRetentionDays, mDefaultBaitEnabled, next, mClipboardDecoyGlobal);
    }

    public DecoyPolicy withoutUser(int userId) {
        TreeMap<OverrideKey, Integer> next = new TreeMap<>();
        for (Map.Entry<OverrideKey, Integer> e : mOverrides.entrySet()) {
            if (e.getKey().userId != userId) {
                next.put(e.getKey(), e.getValue());
            }
        }
        return new DecoyPolicy(mHistoryEnabled, mRetentionDays, mDefaultBaitEnabled, next, mClipboardDecoyGlobal);
    }

    /**
     * Derives a deterministic, isolated 64-bit seed per (deviceSalt, userId, packageName)
     * so decoy personas stay stable across sessions and never collide across profiles.
     */
    public static long seedFor(long deviceSalt, int userId, String packageName) {
        if (userId < 0) {
            throw new IllegalArgumentException("negative userId: " + userId);
        }
        if (!SurfaceCatalog.validPackage(packageName)) {
            throw new IllegalArgumentException("invalid packageName: " + packageName);
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update("tripwire-seed-v1:".getBytes(StandardCharsets.UTF_8));
            ByteBuffer bb = ByteBuffer.allocate(12);
            bb.putLong(deviceSalt);
            bb.putInt(userId);
            md.update(bb.array());
            md.update(packageName.getBytes(StandardCharsets.UTF_8));
            byte[] digest = md.digest();
            return ByteBuffer.wrap(digest, 0, 8).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DecoyPolicy)) {
            return false;
        }
        DecoyPolicy other = (DecoyPolicy) o;
        return mHistoryEnabled == other.mHistoryEnabled
                && mRetentionDays == other.mRetentionDays
                && mDefaultBaitEnabled == other.mDefaultBaitEnabled
                && mOverrides.equals(other.mOverrides)
                && mClipboardDecoyGlobal == other.mClipboardDecoyGlobal;
    }

    @Override
    public int hashCode() {
        return Objects.hash(mHistoryEnabled, mRetentionDays, mDefaultBaitEnabled, mOverrides, mClipboardDecoyGlobal);
    }
}
