// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import com.android.server.appprofiles.AppProfilesStore.SlotRecord;

import java.util.Objects;

/**
 * Pure slot-pooling allocator for App Profiles.
 * Reuses the lowest-ID slot matching {@code wantsGms} that does not yet contain
 * {@code packageName}; otherwise allocates a new slot up to {@link AppProfilesStore#MAX_SLOTS}.
 */
public final class SlotAllocator {
    private SlotAllocator() {}

    public static final class Allocation {
        public enum Kind {
            REUSE,
            CREATE_NEW,
            SLOTS_FULL
        }

        public final Kind kind;
        public final int slotUserId;

        private Allocation(Kind kind, int slotUserId) {
            this.kind = kind;
            this.slotUserId = slotUserId;
        }

        public static Allocation reuse(int slotUserId) {
            if (slotUserId <= 0) {
                throw new IllegalArgumentException("slotUserId must be positive: " + slotUserId);
            }
            return new Allocation(Kind.REUSE, slotUserId);
        }

        public static Allocation createNew() {
            return new Allocation(Kind.CREATE_NEW, -1);
        }

        public static Allocation slotsFull() {
            return new Allocation(Kind.SLOTS_FULL, -1);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Allocation)) return false;
            Allocation that = (Allocation) o;
            return kind == that.kind && slotUserId == that.slotUserId;
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, slotUserId);
        }

        @Override
        public String toString() {
            return kind == Kind.REUSE ? "REUSE(" + slotUserId + ")" : kind.name();
        }
    }

    public static Allocation pickSlot(AppProfilesStore store, String packageName, boolean wantsGms) {
        if (store == null) {
            throw new IllegalArgumentException("store must not be null");
        }
        if (!AppProfilesStore.validPackage(packageName)) {
            throw new IllegalArgumentException("invalid packageName: " + packageName);
        }
        // AppProfilesStore.slots() iterates in ascending slotUserId order (TreeMap).
        for (SlotRecord slot : store.slots()) {
            if (slot.gmsEnabled == wantsGms && store.profileFor(packageName, slot.slotUserId) == null) {
                return Allocation.reuse(slot.slotUserId);
            }
        }
        if (store.slotCount() >= AppProfilesStore.MAX_SLOTS) {
            return Allocation.slotsFull();
        }
        return Allocation.createNew();
    }
}
