// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.zip.CRC32C;

/**
 * Immutable store and binary codec for App Profiles metadata (/data/system/app_profiles.bin).
 * Pure Java with zero Android framework imports so it runs on the host JVM.
 */
public final class AppProfilesStore {
    public static final int MAGIC = 0x41505231; // "APR1"
    /**
     * ObliviOS (ADR-531): 2 has the layout of 1. It says that the build that wrote the store marks an installation when it gives
     * it its initial policies, so a missing mark means something.
     */
    public static final int VERSION = 2;
    private static final int VERSION_BEFORE_MARK = 1;
    public static final int MAX_SLOTS = 8;
    public static final int MAX_PROFILES = 512;
    public static final int MAX_LABEL_CHARS = 24;
    /** Upper bound on encoded store size: 256 KiB comfortably holds MAX_SLOTS + MAX_PROFILES worst-case records (193,145 B). */
    public static final int MAX_ENCODED_BYTES = 262144;
    public static final byte MAX_BADGE_COLOR = 7;
    public static final byte MAX_BADGE_ICON = 11;

    private static final int MIN_ENCODED_BYTES = 4 + 1 + 4 + 4 + 4;
    private static final int MAX_PACKAGE_CHARS = 255;
    private static final Pattern PACKAGE_PATTERN =
            Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    public static final AppProfilesStore EMPTY =
            new AppProfilesStore(new TreeMap<>(), new TreeMap<>());

    /** Metadata for one stripped profile slot user (USER_TYPE_PROFILE_APP_SLOT). */
    public static final class SlotRecord {
        public final int slotUserId;
        public final boolean gmsEnabled;
        public final long createdAtEpochMs;

        public SlotRecord(int slotUserId, boolean gmsEnabled, long createdAtEpochMs) {
            if (slotUserId <= 0) {
                throw new IllegalArgumentException("slotUserId must be positive: " + slotUserId);
            }
            if (createdAtEpochMs < 0) {
                throw new IllegalArgumentException("createdAtEpochMs must be non-negative");
            }
            this.slotUserId = slotUserId;
            this.gmsEnabled = gmsEnabled;
            this.createdAtEpochMs = createdAtEpochMs;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof SlotRecord)) return false;
            SlotRecord that = (SlotRecord) o;
            return slotUserId == that.slotUserId
                    && gmsEnabled == that.gmsEnabled
                    && createdAtEpochMs == that.createdAtEpochMs;
        }

        @Override
        public int hashCode() {
            return Objects.hash(slotUserId, gmsEnabled, createdAtEpochMs);
        }
    }

    /** Metadata for one per-app profile instance installed in an APP_SLOT user. */
    public static final class AppProfileRecord {
        public final long profileId;
        public final String packageName;
        public final int slotUserId;
        public final String label;
        public final byte badgeColor;
        public final byte badgeIcon;
        public final long createdAtEpochMs;

        public AppProfileRecord(long profileId, String packageName, int slotUserId,
                String label, byte badgeColor, byte badgeIcon, long createdAtEpochMs) {
            if (profileId == 0L) {
                throw new IllegalArgumentException("profileId must be non-zero");
            }
            if (!validPackage(packageName)) {
                throw new IllegalArgumentException("invalid packageName: " + packageName);
            }
            if (slotUserId <= 0) {
                throw new IllegalArgumentException("slotUserId must be positive: " + slotUserId);
            }
            String cleanLabel = sanitizeLabel(label);
            if (badgeColor < 0 || badgeColor > MAX_BADGE_COLOR) {
                throw new IllegalArgumentException("badgeColor out of range: " + badgeColor);
            }
            if (badgeIcon < 0 || badgeIcon > MAX_BADGE_ICON) {
                throw new IllegalArgumentException("badgeIcon out of range: " + badgeIcon);
            }
            if (createdAtEpochMs < 0) {
                throw new IllegalArgumentException("createdAtEpochMs must be non-negative");
            }
            this.profileId = profileId;
            this.packageName = packageName;
            this.slotUserId = slotUserId;
            this.label = cleanLabel;
            this.badgeColor = badgeColor;
            this.badgeIcon = badgeIcon;
            this.createdAtEpochMs = createdAtEpochMs;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof AppProfileRecord)) return false;
            AppProfileRecord that = (AppProfileRecord) o;
            return profileId == that.profileId
                    && slotUserId == that.slotUserId
                    && badgeColor == that.badgeColor
                    && badgeIcon == that.badgeIcon
                    && createdAtEpochMs == that.createdAtEpochMs
                    && packageName.equals(that.packageName)
                    && label.equals(that.label);
        }

        @Override
        public int hashCode() {
            return Objects.hash(profileId, packageName, slotUserId, label,
                    badgeColor, badgeIcon, createdAtEpochMs);
        }
    }

    private final TreeMap<Integer, SlotRecord> slots;
    private final TreeMap<Long, AppProfileRecord> profiles;

    private AppProfilesStore(TreeMap<Integer, SlotRecord> slots,
            TreeMap<Long, AppProfileRecord> profiles) {
        this.slots = slots;
        this.profiles = profiles;
    }

    /**
     * Trims ASCII and Unicode whitespace from a profile label and rejects empty, over-length,
     * control, line/paragraph separator, surrogate, or format/Bidi characters.
     */
    public static String sanitizeLabel(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("label must not be null");
        }
        String trimmed = stripAllWhitespace(raw);
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("label must not be blank");
        }
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (codePoints > MAX_LABEL_CHARS) {
            throw new IllegalArgumentException("label exceeds " + MAX_LABEL_CHARS + " code points");
        }
        for (int i = 0; i < trimmed.length(); ) {
            int cp = trimmed.codePointAt(i);
            int type = Character.getType(cp);
            if (Character.isISOControl(cp)
                    || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.FORMAT
                    || type == Character.SURROGATE) {
                throw new IllegalArgumentException("label contains forbidden control character");
            }
            i += Character.charCount(cp);
        }
        return trimmed;
    }

    private static String stripAllWhitespace(String s) {
        int start = 0;
        int end = s.length();
        while (start < end) {
            int cp = s.codePointAt(start);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) {
                break;
            }
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = s.codePointBefore(end);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) {
                break;
            }
            end -= Character.charCount(cp);
        }
        return s.substring(start, end);
    }

    /** Returns true iff {@code pkg} is a valid Android application package name. */
    public static boolean validPackage(String pkg) {
        return pkg != null
                && pkg.length() <= MAX_PACKAGE_CHARS
                && PACKAGE_PATTERN.matcher(pkg).matches();
    }

    private static String labelKey(String label) {
        return label.toLowerCase(Locale.ROOT);
    }

    public int slotCount() {
        return slots.size();
    }

    public int profileCount() {
        return profiles.size();
    }

    public Collection<SlotRecord> slots() {
        return Collections.unmodifiableCollection(slots.values());
    }

    public SlotRecord slot(int slotUserId) {
        return slots.get(slotUserId);
    }

    public Collection<AppProfileRecord> profiles() {
        return Collections.unmodifiableCollection(profiles.values());
    }

    public AppProfileRecord profile(long profileId) {
        return profiles.get(profileId);
    }

    public AppProfileRecord profileFor(String packageName, int slotUserId) {
        for (AppProfileRecord rec : profiles.values()) {
            if (rec.slotUserId == slotUserId && rec.packageName.equals(packageName)) {
                return rec;
            }
        }
        return null;
    }

    public List<AppProfileRecord> profilesForPackage(String packageName) {
        List<AppProfileRecord> out = new ArrayList<>();
        for (AppProfileRecord rec : profiles.values()) {
            if (rec.packageName.equals(packageName)) {
                out.add(rec);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public List<AppProfileRecord> profilesInSlot(int slotUserId) {
        List<AppProfileRecord> out = new ArrayList<>();
        for (AppProfileRecord rec : profiles.values()) {
            if (rec.slotUserId == slotUserId) {
                out.add(rec);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** Adds a new slot (enforcing {@link #MAX_SLOTS}) or replaces an existing slot record. */
    public AppProfilesStore withSlot(SlotRecord slot) {
        if (slot == null) {
            throw new IllegalArgumentException("slot must not be null");
        }
        if (!slots.containsKey(slot.slotUserId) && slots.size() >= MAX_SLOTS) {
            throw new IllegalStateException("slot limit reached: " + MAX_SLOTS);
        }
        TreeMap<Integer, SlotRecord> nextSlots = new TreeMap<>(slots);
        nextSlots.put(slot.slotUserId, slot);
        return new AppProfilesStore(nextSlots, new TreeMap<>(profiles));
    }

    /** Removes an empty slot. Throws {@link IllegalStateException} if profiles still reference it. */
    public AppProfilesStore withoutSlot(int slotUserId) {
        for (AppProfileRecord rec : profiles.values()) {
            if (rec.slotUserId == slotUserId) {
                throw new IllegalStateException("slot still has profiles: " + slotUserId);
            }
        }
        if (!slots.containsKey(slotUserId)) {
            return this;
        }
        TreeMap<Integer, SlotRecord> nextSlots = new TreeMap<>(slots);
        nextSlots.remove(slotUserId);
        return new AppProfilesStore(nextSlots, new TreeMap<>(profiles));
    }

    /** Adds a new profile record, enforcing slot presence, capacity, and uniqueness invariants. */
    public AppProfilesStore withProfile(AppProfileRecord rec) {
        if (rec == null) {
            throw new IllegalArgumentException("profile record must not be null");
        }
        if (!slots.containsKey(rec.slotUserId)) {
            throw new IllegalArgumentException("unknown slotUserId: " + rec.slotUserId);
        }
        if (profiles.size() >= MAX_PROFILES) {
            throw new IllegalStateException("profile limit reached: " + MAX_PROFILES);
        }
        if (profiles.containsKey(rec.profileId)) {
            throw new IllegalArgumentException("duplicate profileId: " + rec.profileId);
        }
        String key = labelKey(rec.label);
        for (AppProfileRecord existing : profiles.values()) {
            if (existing.packageName.equals(rec.packageName)) {
                if (existing.slotUserId == rec.slotUserId) {
                    throw new IllegalArgumentException("package already exists in slot " + rec.slotUserId);
                }
                if (labelKey(existing.label).equals(key)) {
                    throw new IllegalArgumentException("duplicate label for package: " + rec.label);
                }
            }
        }
        TreeMap<Long, AppProfileRecord> nextProfiles = new TreeMap<>(profiles);
        nextProfiles.put(rec.profileId, rec);
        return new AppProfilesStore(new TreeMap<>(slots), nextProfiles);
    }

    /** Updates label and badge metadata for an existing profile without changing its slot. */
    public AppProfilesStore withUpdatedMetadata(long profileId, String label,
            byte badgeColor, byte badgeIcon) {
        AppProfileRecord current = profiles.get(profileId);
        if (current == null) {
            throw new IllegalArgumentException("unknown profileId: " + profileId);
        }
        AppProfileRecord updated = new AppProfileRecord(
                current.profileId, current.packageName, current.slotUserId,
                label, badgeColor, badgeIcon, current.createdAtEpochMs);
        String key = labelKey(updated.label);
        for (AppProfileRecord existing : profiles.values()) {
            if (existing.profileId != profileId
                    && existing.packageName.equals(current.packageName)
                    && labelKey(existing.label).equals(key)) {
                throw new IllegalArgumentException("duplicate label for package: " + updated.label);
            }
        }
        TreeMap<Long, AppProfileRecord> nextProfiles = new TreeMap<>(profiles);
        nextProfiles.put(profileId, updated);
        return new AppProfilesStore(new TreeMap<>(slots), nextProfiles);
    }

    /** Removes a profile by id, returning {@code this} if absent. */
    public AppProfilesStore withoutProfile(long profileId) {
        if (!profiles.containsKey(profileId)) {
            return this;
        }
        TreeMap<Long, AppProfileRecord> nextProfiles = new TreeMap<>(profiles);
        nextProfiles.remove(profileId);
        return new AppProfilesStore(new TreeMap<>(slots), nextProfiles);
    }

    /** Serializes the store in deterministic order with a trailing CRC-32C checksum. */
    public byte[] encode() {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeInt(slots.size());
            for (SlotRecord s : slots.values()) {
                out.writeInt(s.slotUserId);
                out.writeByte(s.gmsEnabled ? 1 : 0);
                out.writeLong(s.createdAtEpochMs);
            }
            out.writeInt(profiles.size());
            for (AppProfileRecord p : profiles.values()) {
                out.writeLong(p.profileId);
                writeUtf8(out, p.packageName);
                out.writeInt(p.slotUserId);
                writeUtf8(out, p.label);
                out.writeByte(p.badgeColor);
                out.writeByte(p.badgeIcon);
                out.writeLong(p.createdAtEpochMs);
            }
            out.flush();
            byte[] payload = baos.toByteArray();
            if (payload.length + 4 > MAX_ENCODED_BYTES) {
                throw new IllegalStateException("encoded store exceeds " + MAX_ENCODED_BYTES + " bytes");
            }
            CRC32C crc = new CRC32C();
            crc.update(payload, 0, payload.length);
            int checksum = (int) crc.getValue();
            byte[] result = new byte[payload.length + 4];
            System.arraycopy(payload, 0, result, 0, payload.length);
            result[payload.length] = (byte) (checksum >>> 24);
            result[payload.length + 1] = (byte) (checksum >>> 16);
            result[payload.length + 2] = (byte) (checksum >>> 8);
            result[payload.length + 3] = (byte) checksum;
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("unexpected ByteArrayOutputStream error", e);
        }
    }

    private static void writeUtf8(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    /** Whether a build before the mark wrote this image. Only {@link #decode} says whether the image is sound. */
    static boolean isBeforeMark(byte[] bytes) {
        return bytes != null && bytes.length >= MIN_ENCODED_BYTES && bytes[4] == VERSION_BEFORE_MARK;
    }

    /** Decodes a store image; returns {@link #EMPTY} on any corruption or invariant violation. */
    public static AppProfilesStore decode(byte[] bytes) {
        if (bytes == null || bytes.length < MIN_ENCODED_BYTES || bytes.length > MAX_ENCODED_BYTES) {
            return EMPTY;
        }
        int payloadLen = bytes.length - 4;
        CRC32C crc = new CRC32C();
        crc.update(bytes, 0, payloadLen);
        int expectedCrc = ((bytes[payloadLen] & 0xFF) << 24)
                | ((bytes[payloadLen + 1] & 0xFF) << 16)
                | ((bytes[payloadLen + 2] & 0xFF) << 8)
                | (bytes[payloadLen + 3] & 0xFF);
        if ((int) crc.getValue() != expectedCrc) {
            return EMPTY;
        }

        try {
            ByteArrayInputStream bais = new ByteArrayInputStream(bytes, 0, payloadLen);
            DataInputStream in = new DataInputStream(bais);
            int magic = in.readInt();
            if (magic != MAGIC) {
                return EMPTY;
            }
            int version = in.readUnsignedByte();
            if (version != VERSION && version != VERSION_BEFORE_MARK) {
                return EMPTY;
            }
            int slotCount = in.readInt();
            if (slotCount < 0 || slotCount > MAX_SLOTS) {
                return EMPTY;
            }
            AppProfilesStore store = EMPTY;
            for (int i = 0; i < slotCount; i++) {
                int slotUserId = in.readInt();
                int gmsByte = in.readUnsignedByte();
                if (gmsByte != 0 && gmsByte != 1) {
                    return EMPTY;
                }
                long createdAt = in.readLong();
                if (store.slot(slotUserId) != null) {
                    return EMPTY;
                }
                store = store.withSlot(new SlotRecord(slotUserId, gmsByte == 1, createdAt));
            }
            int profileCount = in.readInt();
            if (profileCount < 0 || profileCount > MAX_PROFILES) {
                return EMPTY;
            }
            for (int i = 0; i < profileCount; i++) {
                long profileId = in.readLong();
                String pkg = readUtf8(in, bais.available());
                int slotUserId = in.readInt();
                String label = readUtf8(in, bais.available());
                byte badgeColor = in.readByte();
                byte badgeIcon = in.readByte();
                long createdAt = in.readLong();
                store = store.withProfile(new AppProfileRecord(
                        profileId, pkg, slotUserId, label, badgeColor, badgeIcon, createdAt));
            }
            if (bais.available() != 0) {
                return EMPTY;
            }
            return store;
        } catch (Exception e) {
            return EMPTY;
        }
    }

    private static String readUtf8(DataInputStream in, int maxRemaining) throws IOException {
        int len = in.readUnsignedShort();
        if (len > maxRemaining - 2) {
            throw new IOException("string length exceeds payload");
        }
        byte[] buf = new byte[len];
        in.readFully(buf);
        return new String(buf, StandardCharsets.UTF_8);
    }

    /**
     * Reconciles a loaded (or empty/corrupt) store against live APP_SLOT users and installed
     * third-party packages. Prunes stale records and reconstructs orphaned installs with
     * deterministic fallback labels ("Profile 2", "Profile 3", ...) without deleting user data.
     */
    public static AppProfilesStore reconcile(
            AppProfilesStore loaded,
            Map<Integer, Boolean> liveSlotsGms,
            Map<Integer, Set<String>> installedThirdPartyBySlot,
            LongSupplier idGenerator,
            long nowMs) {
        AppProfilesStore base = loaded != null ? loaded : EMPTY;
        long safeNow = Math.max(0L, nowMs);

        // 1. Rebuild surviving slots in ascending slotUserId order.
        TreeMap<Integer, Boolean> sortedLive = new TreeMap<>();
        if (liveSlotsGms != null) {
            for (Map.Entry<Integer, Boolean> e : liveSlotsGms.entrySet()) {
                if (e.getKey() != null && e.getKey() > 0 && e.getValue() != null) {
                    sortedLive.put(e.getKey(), e.getValue());
                }
            }
        }
        AppProfilesStore result = EMPTY;
        for (Map.Entry<Integer, Boolean> e : sortedLive.entrySet()) {
            if (result.slotCount() >= MAX_SLOTS) {
                break;
            }
            int slotId = e.getKey();
            SlotRecord prev = base.slot(slotId);
            long createdAt = prev != null ? prev.createdAtEpochMs : safeNow;
            result = result.withSlot(new SlotRecord(slotId, e.getValue(), createdAt));
        }

        // 2. Keep surviving profiles whose slot is live and whose package is still installed there.
        Set<Long> usedIds = new HashSet<>();
        for (AppProfileRecord rec : base.profiles()) {
            if (result.slot(rec.slotUserId) == null) {
                continue;
            }
            Set<String> pkgs = installedThirdPartyBySlot != null
                    ? installedThirdPartyBySlot.get(rec.slotUserId)
                    : null;
            // ObliviOS (AP-REV-18): a slot that is missing from the map could not be listed: unknown, not empty. Its
            // profiles stay, or an empty slot would be removed with its data.
            if (pkgs != null && !pkgs.contains(rec.packageName)) {
                continue;
            }
            result = result.withProfile(rec);
            usedIds.add(rec.profileId);
        }

        // 3. Reconstruct any installed third-party package in a live slot missing from the store.
        for (SlotRecord slot : result.slots()) {
            Set<String> pkgs = installedThirdPartyBySlot != null
                    ? installedThirdPartyBySlot.get(slot.slotUserId)
                    : null;
            if (pkgs == null || pkgs.isEmpty()) {
                continue;
            }
            TreeSet<String> sortedPkgs = new TreeSet<>(pkgs);
            for (String pkg : sortedPkgs) {
                if (result.profileCount() >= MAX_PROFILES) {
                    break;
                }
                if (!validPackage(pkg) || result.profileFor(pkg, slot.slotUserId) != null) {
                    continue;
                }
                long id = nextUniqueId(idGenerator, usedIds);
                String label = nextFallbackLabel(result, pkg);
                result = result.withProfile(new AppProfileRecord(
                        id, pkg, slot.slotUserId, label, (byte) 0, (byte) 0, safeNow));
                usedIds.add(id);
            }
        }
        return result;
    }

    private static long nextUniqueId(LongSupplier idGenerator, Set<Long> usedIds) {
        for (int attempt = 0; attempt < 1024; attempt++) {
            long candidate = idGenerator.getAsLong();
            if (candidate != 0L && !usedIds.contains(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("idGenerator failed to yield a unique non-zero id");
    }

    private static String nextFallbackLabel(AppProfilesStore store, String pkg) {
        Set<String> existing = new HashSet<>();
        for (AppProfileRecord rec : store.profilesForPackage(pkg)) {
            existing.add(labelKey(rec.label));
        }
        for (int n = 2; ; n++) {
            String candidate = "Profile " + n;
            if (!existing.contains(labelKey(candidate))) {
                return candidate;
            }
        }
    }
}
