// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import com.android.server.appprofiles.AppProfilesStore.AppProfileRecord;
import com.android.server.appprofiles.AppProfilesStore.SlotRecord;
import com.android.server.appprofiles.SlotAllocator.Allocation;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Host tests for {@link AppProfilesStore} and {@link SlotAllocator}. */
public final class AppProfilesStoreTest {
    private static int passed;

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
        passed++;
    }

    private static void checkThrows(Class<? extends Throwable> type, Runnable r, String msg) {
        try {
            r.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) {
                passed++;
                return;
            }
            throw new AssertionError("FAIL: " + msg + " (expected " + type.getSimpleName()
                    + ", got " + t + ")", t);
        }
        throw new AssertionError("FAIL: " + msg + " (expected " + type.getSimpleName() + ", none thrown)");
    }

    private static void roundTripPreservesSlotsAndProfiles() {
        AppProfilesStore store = AppProfilesStore.EMPTY
                .withSlot(new SlotRecord(11, false, 1000L))
                .withSlot(new SlotRecord(12, true, 2000L))
                .withProfile(new AppProfileRecord(101L, "com.whatsapp", 11, "Work", (byte) 2, (byte) 3, 1010L))
                .withProfile(new AppProfileRecord(102L, "com.whatsapp", 12, "Club", (byte) 7, (byte) 11, 2020L))
                .withProfile(new AppProfileRecord(103L, "org.signal", 11, "Work", (byte) 0, (byte) 0, 1030L));

        byte[] encoded = store.encode();
        check(encoded.length > 17 && encoded.length <= AppProfilesStore.MAX_ENCODED_BYTES, "encoded bounds");

        AppProfilesStore decoded = AppProfilesStore.decode(encoded);
        check(decoded.slotCount() == 2, "slot count");
        check(decoded.profileCount() == 3, "profile count");

        SlotRecord s11 = decoded.slot(11);
        SlotRecord s12 = decoded.slot(12);
        check(s11 != null && !s11.gmsEnabled && s11.createdAtEpochMs == 1000L, "slot 11 fields");
        check(s12 != null && s12.gmsEnabled && s12.createdAtEpochMs == 2000L, "slot 12 fields");

        AppProfileRecord p1 = decoded.profile(101L);
        AppProfileRecord p2 = decoded.profile(102L);
        AppProfileRecord p3 = decoded.profile(103L);
        check(p1 != null && p1.packageName.equals("com.whatsapp") && p1.slotUserId == 11
                && p1.label.equals("Work") && p1.badgeColor == 2 && p1.badgeIcon == 3
                && p1.createdAtEpochMs == 1010L, "profile 101 fields");
        check(p2 != null && p2.packageName.equals("com.whatsapp") && p2.slotUserId == 12
                && p2.label.equals("Club") && p2.badgeColor == 7 && p2.badgeIcon == 11
                && p2.createdAtEpochMs == 2020L, "profile 102 fields");
        check(p3 != null && p3.packageName.equals("org.signal") && p3.slotUserId == 11
                && p3.label.equals("Work") && p3.badgeColor == 0 && p3.badgeIcon == 0
                && p3.createdAtEpochMs == 1030L, "profile 103 fields");

        // Re-encoding produces identical bytes (deterministic TreeMap ordering).
        check(Arrays.equals(encoded, decoded.encode()), "deterministic re-encode");

        // Empty store also round-trips cleanly.
        byte[] emptyBytes = AppProfilesStore.EMPTY.encode();
        check(emptyBytes.length == 17, "empty encoded length");
        AppProfilesStore decodedEmpty = AppProfilesStore.decode(emptyBytes);
        check(decodedEmpty.slotCount() == 0 && decodedEmpty.profileCount() == 0, "empty round-trip");
    }

    private static void corruptStoreReturnsEmpty() {
        AppProfilesStore store = AppProfilesStore.EMPTY
                .withSlot(new SlotRecord(11, false, 1000L))
                .withProfile(new AppProfileRecord(101L, "com.whatsapp", 11, "Work", (byte) 1, (byte) 2, 1010L));
        byte[] valid = store.encode();

        // Null and too short.
        check(AppProfilesStore.decode(null) == AppProfilesStore.EMPTY, "null bytes");
        check(AppProfilesStore.decode(new byte[0]) == AppProfilesStore.EMPTY, "empty bytes");
        check(AppProfilesStore.decode(new byte[16]) == AppProfilesStore.EMPTY, "too short bytes");

        // Flip magic byte.
        byte[] badMagic = valid.clone();
        badMagic[0] ^= 0x01;
        check(AppProfilesStore.decode(badMagic) == AppProfilesStore.EMPTY, "bad magic");

        for (int version : new int[] {0, 3, 255}) {
            byte[] badVersion = valid.clone();
            badVersion[4] = (byte) version;
            recomputeCrc(badVersion);
            check(AppProfilesStore.decode(badVersion) == AppProfilesStore.EMPTY, "bad version with valid crc");
        }

        // AP-AUD-35: version 1 has the same layout, from a build before the mark of the initial policies.
        byte[] earlier = valid.clone();
        earlier[4] = 1;
        recomputeCrc(earlier);
        check(java.util.Arrays.equals(AppProfilesStore.decode(earlier).encode(), valid),
                "a store of version 1 is read and written as the present one");

        byte[] badMagicCrc = valid.clone();
        badMagicCrc[3] ^= 0x01;
        recomputeCrc(badMagicCrc);
        check(AppProfilesStore.decode(badMagicCrc) == AppProfilesStore.EMPTY, "bad magic with valid crc");

        // Flip CRC byte.
        byte[] badCrc = valid.clone();
        badCrc[badCrc.length - 1] ^= (byte) 0x80;
        check(AppProfilesStore.decode(badCrc) == AppProfilesStore.EMPTY, "bad crc");

        // Truncated buffer.
        byte[] truncated = Arrays.copyOf(valid, valid.length - 5);
        check(AppProfilesStore.decode(truncated) == AppProfilesStore.EMPTY, "truncated buffer");

        // Trailing extra byte before CRC.
        byte[] trailing = new byte[valid.length + 1];
        System.arraycopy(valid, 0, trailing, 0, valid.length - 4);
        trailing[valid.length - 4] = 0x55;
        recomputeCrc(trailing);
        check(AppProfilesStore.decode(trailing) == AppProfilesStore.EMPTY, "trailing byte rejected");

        // Oversize buffer with a valid CRC (exceeds MAX_ENCODED_BYTES = 262144). AP-REV-09: no valid store reaches that
        // size (193145 B is the most the per-field bounds allow), so the payload is the valid store padded with zeros and
        // the trailing-byte check rejects it as well as the length guard: this proves the rejection, not the guard alone.
        {
            byte[] oversize = new byte[AppProfilesStore.MAX_ENCODED_BYTES + 1];
            System.arraycopy(valid, 0, oversize, 0, valid.length - 4);
            recomputeCrc(oversize);
            check(oversize.length > AppProfilesStore.MAX_ENCODED_BYTES, "zero-padded oversize payload");
            check(AppProfilesStore.decode(oversize) == AppProfilesStore.EMPTY, "valid oversize buffer rejected");
        }

        // Valid CRC but invalid slot count > MAX_SLOTS.
        byte[] tooManySlots = AppProfilesStore.EMPTY.encode();
        tooManySlots[8] = (byte) (AppProfilesStore.MAX_SLOTS + 1);
        recomputeCrc(tooManySlots);
        check(AppProfilesStore.decode(tooManySlots) == AppProfilesStore.EMPTY, "slot count > MAX_SLOTS");

        // Valid CRC but negative slot count.
        byte[] negSlots = AppProfilesStore.EMPTY.encode();
        negSlots[5] = (byte) 0xFF;
        recomputeCrc(negSlots);
        check(AppProfilesStore.decode(negSlots) == AppProfilesStore.EMPTY, "negative slot count");

        // Valid CRC but profile count > MAX_PROFILES.
        byte[] tooManyProfiles = AppProfilesStore.EMPTY.encode();
        tooManyProfiles[11] = (byte) ((AppProfilesStore.MAX_PROFILES + 1) >> 8);
        tooManyProfiles[12] = (byte) ((AppProfilesStore.MAX_PROFILES + 1) & 0xFF);
        recomputeCrc(tooManyProfiles);
        check(AppProfilesStore.decode(tooManyProfiles) == AppProfilesStore.EMPTY, "profile count > MAX_PROFILES");

        // Valid CRC but negative profile count.
        byte[] negProfiles = AppProfilesStore.EMPTY.encode();
        negProfiles[9] = (byte) 0xFF;
        recomputeCrc(negProfiles);
        check(AppProfilesStore.decode(negProfiles) == AppProfilesStore.EMPTY, "negative profile count");

        // Valid CRC but invalid gmsEnabled byte (2 instead of 0/1).
        byte[] badBool = valid.clone();
        badBool[13] = 2; // slotUserId is bytes 9..12, gmsEnabled is byte 13
        recomputeCrc(badBool);
        check(AppProfilesStore.decode(badBool) == AppProfilesStore.EMPTY, "invalid boolean byte");

        // Valid CRC but corrupt profile referencing non-existent slot.
        byte[] orphanSlot = valid.clone();
        // Profile starts after: 4 magic + 1 ver + 4 slotCount + 13 slot + 4 profCount = 26.
        // profileId(8)=26..33, pkgLen(2)=34..35, "com.whatsapp"(12)=36..47, slotUserId(4)=48..51.
        orphanSlot[51] = 99;
        recomputeCrc(orphanSlot);
        check(AppProfilesStore.decode(orphanSlot) == AppProfilesStore.EMPTY, "profile with unknown slot");
    }

    private static void recomputeCrc(byte[] buf) {
        java.util.zip.CRC32C crc = new java.util.zip.CRC32C();
        crc.update(buf, 0, buf.length - 4);
        int v = (int) crc.getValue();
        buf[buf.length - 4] = (byte) (v >>> 24);
        buf[buf.length - 3] = (byte) (v >>> 16);
        buf[buf.length - 2] = (byte) (v >>> 8);
        buf[buf.length - 1] = (byte) v;
    }

    private static void labelAndPackageValidation() {
        // Sanitize trims cleanly and accepts 24 code points (including non-ASCII).
        check(AppProfilesStore.sanitizeLabel("  Work  ").equals("Work"), "trim label");
        String maxLabel = "123456789012345678901234";
        check(AppProfilesStore.sanitizeLabel(maxLabel).equals(maxLabel), "24-char label accepted");
        check(AppProfilesStore.sanitizeLabel("A").equals("A"), "1-char label accepted");

        checkThrows(IllegalArgumentException.class, () -> AppProfilesStore.sanitizeLabel(null), "null label");
        checkThrows(IllegalArgumentException.class, () -> AppProfilesStore.sanitizeLabel(""), "empty label");
        checkThrows(IllegalArgumentException.class, () -> AppProfilesStore.sanitizeLabel("   "), "blank label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("1234567890123456789012345"), "25-char label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\nTwo"), "newline in label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\rTwo"), "CR in label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\u0000Two"), "NUL in label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\u007fTwo"), "DEL in label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\u2028Two"), "line sep in label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\u2029Two"), "paragraph sep in label");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("\u00A0"), "nbsp-only label rejected");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("\u3000\u2002"), "ideographic/en space blank rejected");
        check(AppProfilesStore.sanitizeLabel("\u00A0Work\u00A0").equals("Work"), "unicode non-breaking spaces trimmed");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\u202E"), "bidi override rejected");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\u2066Two"), "bidi isolate rejected");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\u200BTwo"), "zero-width space rejected");
        checkThrows(IllegalArgumentException.class,
                () -> AppProfilesStore.sanitizeLabel("Work\uD800Two"), "unpaired surrogate rejected");

        // Package validation.
        check(AppProfilesStore.validPackage("com.whatsapp"), "valid 2-segment pkg");
        check(AppProfilesStore.validPackage("org.example.sub_1.App2"), "valid multi-segment pkg");
        check(!AppProfilesStore.validPackage(null), "null pkg");
        check(!AppProfilesStore.validPackage(""), "empty pkg");
        check(!AppProfilesStore.validPackage("whatsapp"), "single-segment pkg");
        check(!AppProfilesStore.validPackage("com..whatsapp"), "empty segment pkg");
        check(!AppProfilesStore.validPackage("1com.whatsapp"), "digit-leading pkg");
        check(!AppProfilesStore.validPackage("com.what-sapp"), "hyphen in pkg");
        StringBuilder longPkg = new StringBuilder("com.");
        while (longPkg.length() < 255) {
            longPkg.append('a');
        }
        check(AppProfilesStore.validPackage(longPkg.toString()), "255-char pkg valid");
        check(!AppProfilesStore.validPackage(longPkg.toString() + "a"), "256-char pkg invalid");

        // Badge bounds and record invariants.
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) -1, (byte) 0, 1L), "color -1");
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) 8, (byte) 0, 1L), "color 8");
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) 0, (byte) -1, 1L), "icon -1");
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) 0, (byte) 12, 1L), "icon 12");
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(1L, "whatsapp", 11, "Work", (byte) 0, (byte) 0, 1L), "invalid pkg in record");
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(0L, "com.whatsapp", 11, "Work", (byte) 0, (byte) 0, 1L), "zero profileId");
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(1L, "com.whatsapp", 0, "Work", (byte) 0, (byte) 0, 1L), "slot 0");
        checkThrows(IllegalArgumentException.class,
                () -> new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) 0, (byte) 0, -1L), "neg timestamp");
        checkThrows(IllegalArgumentException.class,
                () -> new SlotRecord(0, false, 1L), "slot record user 0");
        checkThrows(IllegalArgumentException.class,
                () -> new SlotRecord(11, false, -1L), "slot record neg timestamp");

        // Duplicate label for same package (including case-insensitive), duplicate (pkg, slot), missing slot.
        AppProfilesStore base = AppProfilesStore.EMPTY
                .withSlot(new SlotRecord(11, false, 100L))
                .withSlot(new SlotRecord(12, false, 200L))
                .withProfile(new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) 0, (byte) 0, 100L));

        checkThrows(IllegalArgumentException.class,
                () -> base.withProfile(new AppProfileRecord(2L, "com.whatsapp", 12, "Work", (byte) 0, (byte) 0, 200L)),
                "duplicate label same package");
        checkThrows(IllegalArgumentException.class,
                () -> base.withProfile(new AppProfileRecord(2L, "com.whatsapp", 12, "work", (byte) 0, (byte) 0, 200L)),
                "case-insensitive duplicate label same package");
        checkThrows(IllegalArgumentException.class,
                () -> base.withProfile(new AppProfileRecord(2L, "com.whatsapp", 11, "Other", (byte) 0, (byte) 0, 200L)),
                "duplicate (pkg, slot)");
        checkThrows(IllegalArgumentException.class,
                () -> base.withProfile(new AppProfileRecord(1L, "org.signal", 12, "Other", (byte) 0, (byte) 0, 200L)),
                "duplicate profileId");
        checkThrows(IllegalArgumentException.class,
                () -> base.withProfile(new AppProfileRecord(2L, "org.signal", 99, "Other", (byte) 0, (byte) 0, 200L)),
                "unknown slot");

        // Update metadata: same label with new badge succeeds; colliding with sibling fails; unknown id fails.
        AppProfilesStore two = base.withProfile(
                new AppProfileRecord(2L, "com.whatsapp", 12, "Club", (byte) 1, (byte) 1, 200L));
        AppProfilesStore updated = two.withUpdatedMetadata(1L, "Work", (byte) 5, (byte) 6);
        check(updated.profile(1L).badgeColor == 5 && updated.profile(1L).badgeIcon == 6, "self metadata update");
        AppProfilesStore renamed = two.withUpdatedMetadata(1L, "Office", (byte) 4, (byte) 7);
        check(renamed.profile(1L).label.equals("Office"), "rename succeeds");
        checkThrows(IllegalArgumentException.class,
                () -> two.withUpdatedMetadata(1L, "club", (byte) 0, (byte) 0), "rename to sibling label fails");
        checkThrows(IllegalArgumentException.class,
                () -> two.withUpdatedMetadata(999L, "New", (byte) 0, (byte) 0), "update unknown profile fails");

        // Removing non-empty slot throws; removing profile then slot succeeds.
        checkThrows(IllegalStateException.class, () -> base.withoutSlot(11), "remove non-empty slot throws");
        AppProfilesStore empty11 = base.withoutProfile(1L).withoutSlot(11);
        check(empty11.slot(11) == null && empty11.slot(12) != null, "remove empty slot succeeds");
        check(base.withoutProfile(999L) == base, "withoutProfile unknown returns this");
    }

    private static void slotPoolingReusesLowestEligibleSlotAndSeparatesGms() {
        AppProfilesStore store = AppProfilesStore.EMPTY
                .withSlot(new SlotRecord(15, false, 100L))
                .withSlot(new SlotRecord(11, false, 200L))
                .withProfile(new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) 0, (byte) 0, 200L));

        // Lowest eligible non-GMS slot without telegram is 11 (not 15).
        Allocation a1 = SlotAllocator.pickSlot(store, "org.telegram.messenger", false);
        check(a1.kind == Allocation.Kind.REUSE && a1.slotUserId == 11, "reuses lowest slot 11");

        // WhatsApp already in 11, so it reuses 15 (the other non-GMS slot).
        Allocation a2 = SlotAllocator.pickSlot(store, "com.whatsapp", false);
        check(a2.kind == Allocation.Kind.REUSE && a2.slotUserId == 15, "whatsapp reuses 15");

        // When WhatsApp is also in 15, requesting another non-GMS slot creates a new one.
        AppProfilesStore both = store.withProfile(
                new AppProfileRecord(2L, "com.whatsapp", 15, "Club", (byte) 0, (byte) 0, 300L));
        Allocation a3 = SlotAllocator.pickSlot(both, "com.whatsapp", false);
        check(a3.kind == Allocation.Kind.CREATE_NEW && a3.slotUserId == -1, "whatsapp creates new slot");

        // Requesting GMS separates from non-GMS slots even when 11 has no telegram.
        Allocation a4 = SlotAllocator.pickSlot(store, "org.telegram.messenger", true);
        check(a4.kind == Allocation.Kind.CREATE_NEW, "gms request does not reuse non-gms slot");

        // When a GMS slot exists, non-GMS request never reuses it, and GMS request does.
        AppProfilesStore withGms = both.withSlot(new SlotRecord(12, true, 400L));
        Allocation a5 = SlotAllocator.pickSlot(withGms, "com.whatsapp", false);
        check(a5.kind == Allocation.Kind.CREATE_NEW, "non-gms does not reuse gms slot");
        Allocation a6 = SlotAllocator.pickSlot(withGms, "org.telegram.messenger", true);
        check(a6.kind == Allocation.Kind.REUSE && a6.slotUserId == 12, "gms reuses gms slot 12");

        // With MAX_SLOTS (8) full, requesting a new slot returns SLOTS_FULL.
        AppProfilesStore full = AppProfilesStore.EMPTY;
        for (int i = 0; i < AppProfilesStore.MAX_SLOTS; i++) {
            int uid = 11 + i;
            full = full.withSlot(new SlotRecord(uid, false, 100L + i))
                    .withProfile(new AppProfileRecord(100L + i, "com.whatsapp", uid, "P" + i, (byte) 0, (byte) 0, 100L + i));
        }
        Allocation fullAlloc = SlotAllocator.pickSlot(full, "com.whatsapp", false);
        check(fullAlloc.kind == Allocation.Kind.SLOTS_FULL, "8 slots full returns SLOTS_FULL");
        // Another package can still reuse lowest slot even when 8 slots exist!
        Allocation reuseWhenFull = SlotAllocator.pickSlot(full, "org.signal", false);
        check(reuseWhenFull.kind == Allocation.Kind.REUSE && reuseWhenFull.slotUserId == 11,
                "other package still reuses slot when MAX_SLOTS reached");
        // Requesting GMS when 8 non-GMS slots exist returns SLOTS_FULL.
        Allocation gmsWhenFull = SlotAllocator.pickSlot(full, "org.signal", true);
        check(gmsWhenFull.kind == Allocation.Kind.SLOTS_FULL, "gms request when 8 non-gms slots exist is SLOTS_FULL");

        // Adding a 9th slot directly throws IllegalStateException.
        final AppProfilesStore fullRef = full;
        checkThrows(IllegalStateException.class,
                () -> fullRef.withSlot(new SlotRecord(20, false, 999L)), "9th slot throws");

        // Updating an existing slot when MAX_SLOTS reached succeeds (e.g. toggling gmsEnabled).
        AppProfilesStore toggled = full.withSlot(new SlotRecord(11, true, 100L));
        check(toggled.slot(11).gmsEnabled && toggled.slotCount() == AppProfilesStore.MAX_SLOTS,
                "updating existing slot at MAX_SLOTS succeeds");

        checkThrows(IllegalArgumentException.class,
                () -> SlotAllocator.pickSlot(store, "invalid", false), "invalid pkg in pickSlot");
    }

    private static void reconcileReconstructsOrphanedProfilesWithoutDataLoss() {
        AtomicLong ids = new AtomicLong(0); // first call returns 0 to verify zero-id skip!
        Map<Integer, Boolean> liveSlots = new LinkedHashMap<>();
        liveSlots.put(11, false);
        liveSlots.put(12, true);

        Map<Integer, Set<String>> installed = new LinkedHashMap<>();
        installed.put(11, new LinkedHashSet<>(Arrays.asList("com.whatsapp", "org.signal")));
        installed.put(12, new LinkedHashSet<>(Collections.singletonList("com.whatsapp")));

        // Corrupt/missing disk store (EMPTY) reconstructs both slots and all 3 profiles.
        AppProfilesStore rebuilt = AppProfilesStore.reconcile(
                AppProfilesStore.EMPTY, liveSlots, installed, ids::getAndIncrement, 5000L);
        check(rebuilt.slotCount() == 2, "rebuilt 2 slots");
        check(!rebuilt.slot(11).gmsEnabled && rebuilt.slot(12).gmsEnabled, "rebuilt gms flags");
        check(rebuilt.profileCount() == 3, "rebuilt 3 profiles");

        AppProfileRecord wa11 = rebuilt.profileFor("com.whatsapp", 11);
        AppProfileRecord wa12 = rebuilt.profileFor("com.whatsapp", 12);
        AppProfileRecord sig11 = rebuilt.profileFor("org.signal", 11);
        check(wa11 != null && wa11.profileId != 0L && wa11.label.equals("Profile 2"), "wa11 fallback Profile 2");
        check(wa12 != null && wa12.profileId != 0L && wa12.label.equals("Profile 3"), "wa12 fallback Profile 3");
        check(sig11 != null && sig11.profileId != 0L && sig11.label.equals("Profile 2"), "sig11 fallback Profile 2");

        // Reconcile preserves existing metadata, updates gmsEnabled from live, and prunes uninstalled/dead slots.
        AppProfilesStore loaded = AppProfilesStore.EMPTY
                .withSlot(new SlotRecord(11, false, 1000L))
                .withSlot(new SlotRecord(13, false, 1500L)) // slot 13 gone from UserManager
                .withProfile(new AppProfileRecord(50L, "com.whatsapp", 11, "Work", (byte) 3, (byte) 4, 1000L))
                .withProfile(new AppProfileRecord(51L, "org.removed.app", 11, "Gone", (byte) 1, (byte) 1, 1000L))
                .withProfile(new AppProfileRecord(52L, "com.whatsapp", 13, "DeadSlot", (byte) 1, (byte) 1, 1500L));

        Map<Integer, Boolean> live2 = new LinkedHashMap<>();
        live2.put(11, true); // GMS enabled on live slot 11
        Map<Integer, Set<String>> inst2 = new LinkedHashMap<>();
        inst2.put(11, new LinkedHashSet<>(Arrays.asList("com.whatsapp", "org.telegram.messenger")));

        AppProfilesStore merged = AppProfilesStore.reconcile(
                loaded, live2, inst2, () -> 99L, 8000L);
        check(merged.slotCount() == 1 && merged.slot(11).gmsEnabled
                && merged.slot(11).createdAtEpochMs == 1000L, "preserved slot createdAt and updated gms");
        check(merged.profileCount() == 2, "pruned stale + kept surviving + added orphan");
        check(merged.profile(50L).label.equals("Work") && merged.profile(50L).badgeColor == 3,
                "existing profile metadata preserved");
        check(merged.profile(51L) == null && merged.profile(52L) == null, "stale records pruned");
        AppProfileRecord tg = merged.profileFor("org.telegram.messenger", 11);
        check(tg != null && tg.profileId == 99L && tg.label.equals("Profile 2"), "new orphan added");

        // AP-REV-18: a slot that is missing from the installed map could not be listed: unknown, not empty, so its
        // profiles stay. A slot that is listed without the package still loses that profile.
        AppProfilesStore loaded3 = AppProfilesStore.EMPTY
                .withSlot(new SlotRecord(11, false, 1000L))
                .withSlot(new SlotRecord(12, false, 1000L))
                .withProfile(new AppProfileRecord(60L, "com.whatsapp", 11, "Work", (byte) 0, (byte) 0, 1000L))
                .withProfile(new AppProfileRecord(61L, "com.whatsapp", 12, "Club", (byte) 0, (byte) 0, 1000L));
        Map<Integer, Boolean> live3 = new LinkedHashMap<>();
        live3.put(11, false);
        live3.put(12, false);
        Map<Integer, Set<String>> inst3 = new LinkedHashMap<>();
        inst3.put(12, new LinkedHashSet<>(Collections.singletonList("com.whatsapp")));
        AppProfilesStore kept = AppProfilesStore.reconcile(loaded3, live3, inst3, () -> 99L, 8000L);
        check(kept.profile(60L) != null && kept.profile(61L) != null,
                "a slot missing from the installed map keeps its profiles");
        inst3.put(11, new LinkedHashSet<>());
        AppProfilesStore pruned = AppProfilesStore.reconcile(loaded3, live3, inst3, () -> 99L, 8000L);
        check(pruned.profile(60L) == null && pruned.profile(61L) != null,
                "a slot listed without the package loses the profile");
    }

    private static void queryHelpersAndLimits() {
        AppProfilesStore s = AppProfilesStore.EMPTY
                .withSlot(new SlotRecord(11, false, 100L))
                .withSlot(new SlotRecord(12, false, 200L))
                .withProfile(new AppProfileRecord(1L, "com.whatsapp", 11, "Work", (byte) 0, (byte) 0, 100L))
                .withProfile(new AppProfileRecord(2L, "com.whatsapp", 12, "Club", (byte) 1, (byte) 1, 200L))
                .withProfile(new AppProfileRecord(3L, "org.signal", 11, "Work", (byte) 2, (byte) 2, 300L));
        check(s.profilesForPackage("com.whatsapp").size() == 2, "profilesForPackage count");
        check(s.profilesInSlot(11).size() == 2, "profilesInSlot 11 count");
        check(s.profilesInSlot(12).size() == 1, "profilesInSlot 12 count");
        check(s.profilesInSlot(99).isEmpty(), "profilesInSlot empty");
        check(s.profileFor("com.whatsapp", 11).profileId == 1L, "profileFor hit");
        check(s.profileFor("com.whatsapp", 99) == null, "profileFor miss");

        // MAX_PROFILES (512) limit enforced and encode() rejects > MAX_ENCODED_BYTES.
        AppProfilesStore many = AppProfilesStore.EMPTY.withSlot(new SlotRecord(11, false, 1L));
        for (int i = 0; i < AppProfilesStore.MAX_PROFILES; i++) {
            many = many.withProfile(new AppProfileRecord(
                    1000L + i, "com.app" + i + ".pkg", 11, "Work", (byte) 0, (byte) 0, 1L));
        }
        check(many.profileCount() == AppProfilesStore.MAX_PROFILES, "512 profiles allowed");
        final AppProfilesStore manyRef = many;
        checkThrows(IllegalStateException.class,
                () -> manyRef.withProfile(new AppProfileRecord(
                        9999L, "com.overflow.pkg", 11, "Work", (byte) 0, (byte) 0, 1L)),
                "513th profile throws");

        // Worst-case 512 profiles (max 255-byte package + 24 4-byte UTF-8 code points) + 8 slots
        // MUST fit within MAX_ENCODED_BYTES and round-trip cleanly (AP-10).
        AppProfilesStore big = AppProfilesStore.EMPTY;
        for (int slotIdx = 0; slotIdx < AppProfilesStore.MAX_SLOTS; slotIdx++) {
            big = big.withSlot(new SlotRecord(11 + slotIdx, (slotIdx & 1) == 1, 1L + slotIdx));
        }
        StringBuilder maxLabelSb = new StringBuilder();
        for (int c = 0; c < AppProfilesStore.MAX_LABEL_CHARS; c++) {
            maxLabelSb.append("\uD83D\uDE80"); // 4-byte UTF-8 code point
        }
        String maxUtf8Label = maxLabelSb.toString();
        for (int i = 0; i < AppProfilesStore.MAX_PROFILES; i++) {
            String prefix = "com.p" + i + ".";
            StringBuilder pkg = new StringBuilder(prefix);
            while (pkg.length() < 255) {
                pkg.append('a');
            }
            big = big.withProfile(new AppProfileRecord(
                    2000L + i, pkg.toString(), 11 + (i % AppProfilesStore.MAX_SLOTS),
                    maxUtf8Label, (byte) 7, (byte) 11, 1L));
        }
        byte[] bigEncoded = big.encode();
        check(bigEncoded.length <= AppProfilesStore.MAX_ENCODED_BYTES, "512 max-size profiles fit in MAX_ENCODED_BYTES");
        AppProfilesStore bigDecoded = AppProfilesStore.decode(bigEncoded);
        check(bigDecoded.slotCount() == AppProfilesStore.MAX_SLOTS
                && bigDecoded.profileCount() == AppProfilesStore.MAX_PROFILES,
                "512 max-size profiles round-trip cleanly");
    }

    public static void main(String[] args) {
        roundTripPreservesSlotsAndProfiles();
        corruptStoreReturnsEmpty();
        labelAndPackageValidation();
        slotPoolingReusesLowestEligibleSlotAndSeparatesGms();
        reconcileReconstructsOrphanedProfilesWithoutDataLoss();
        queryHelpersAndLimits();
        System.out.println("AppProfilesStoreTest: " + passed + " checks passed");
    }
}
