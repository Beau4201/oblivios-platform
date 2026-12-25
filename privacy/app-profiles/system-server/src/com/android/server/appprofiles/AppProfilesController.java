// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import com.android.server.appprofiles.AppProfilesStore.AppProfileRecord;
import com.android.server.appprofiles.AppProfilesStore.SlotRecord;
import com.android.server.appprofiles.SlotAllocator.Allocation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure orchestration core for {@code AppProfilesService}, isolated behind {@link Ports}
 * so rollback, permission/user-0 gates, platform-signed exclusions, and boot reconciliation
 * run deterministically on the host JVM.
 */
public final class AppProfilesController {
    public static final int RESULT_OK = 0;
    public static final int ERROR_GMS_NOT_INSTALLED = -1;
    public static final int ERROR_SLOTS_FULL = -2;
    public static final int ERROR_SLOT_CREATE_FAILED = -3;
    public static final int ERROR_INSTALL_FAILED = -4;
    public static final int ERROR_GMS_INSTALL_FAILED = -5;
    public static final int ERROR_NOT_FOUND = -6;
    public static final int ERROR_PROFILES_FULL = -7;
    public static final int ERROR_UNINSTALL_FAILED = -8;
    public static final int ERROR_GMS_UNINSTALL_FAILED = -9;

    /** Typed service error returned across the controller boundary without mutating state. */
    public static final class ServiceException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        public final int errorCode;

        public ServiceException(int errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }
    }

    /** Injectable platform boundary implemented by {@code AppProfilesService}. */
    public interface Ports {
        boolean isInstalledInUser0(String packageName);
        boolean isPlatformSigned(String packageName);
        boolean isSystemOrGmsPackage(String packageName);
        boolean isGmsInstalledInUser0();
        int createAppSlotUser(String name);
        boolean startAndUnlockSlotUser(int slotUserId);
        boolean stopAndRemoveSlotUser(int slotUserId);
        boolean installExistingPackageInSlot(String packageName, int slotUserId);
        boolean uninstallPackageFromSlot(String packageName, int slotUserId);
        boolean installGmsInSlot(int slotUserId);
        boolean uninstallGmsFromSlot(int slotUserId);
        void applyInitialStoragePolicy(String packageName, int slotUserId, boolean sharedFiles);
        void applyInitialContactsPolicy(String packageName, int slotUserId);
        void applyInitialCompartmentsPolicy(String packageName, int slotUserId, int compartmentsProfile);
        void removeCompartmentsPolicy(String packageName, int slotUserId);
        void setPackageEnabledInSlot(String packageName, int slotUserId, boolean enabled);
        /** Throws when it cannot be read: nothing is changed on a guess. */
        boolean isPackageInstalledInSlot(String packageName, int slotUserId);
        void persistStore(byte[] encoded);
        byte[] loadStore();
        Map<Integer, Boolean> listLiveSlotsGms();
        Map<Integer, Set<String>> listInstalledThirdPartyBySlot();
        void notifyProfilesChanged();
        long nextProfileId();
        long nowMs();
    }

    private final Ports mPorts;
    /**
     * ObliviOS (AP-REV-13): written only under the monitor of this object, read without it. The store is immutable,
     * so a reader takes one snapshot. A read must not wait for a create or delete, which holds the monitor for
     * as long as the package manager takes (up to 15 s per package): readers are the binder thread of an app that
     * posts a notification, the Duress quiescing and the Settings and Launcher3 calls.
     */
    private volatile AppProfilesStore mStore = AppProfilesStore.EMPTY;
    private int mNextSlotNumber = 1;
    /**
     * ObliviOS (AP-AUD-10): the uninstalls started here whose broadcast has not come in, as "package@slot". A list, as
     * two of one package can be waiting (AP-AUD-14).
     */
    private final List<String> mOwnRemovals = new ArrayList<>();

    public AppProfilesController(Ports ports) {
        if (ports == null) {
            throw new IllegalArgumentException("ports must not be null");
        }
        mPorts = ports;
    }

    private static void enforceSystemUser(int callingUserId) {
        if (callingUserId != 0) {
            throw new SecurityException("App Profiles operations require user 0; caller=" + callingUserId);
        }
    }

    public synchronized void reconcileOnBoot() {
        byte[] raw = mPorts.loadStore();
        AppProfilesStore loaded = AppProfilesStore.decode(raw);
        Map<Integer, Set<String>> installed = mPorts.listInstalledThirdPartyBySlot();
        AppProfilesStore reconciled = AppProfilesStore.reconcile(
                loaded,
                mPorts.listLiveSlotsGms(),
                installed,
                mPorts::nextProfileId,
                mPorts.nowMs());

        for (SlotRecord slot : new ArrayList<>(reconciled.slots())) {
            if (!slot.gmsEnabled && reconciled.profilesInSlot(slot.slotUserId).isEmpty()
                    && holdsNoApp(installed, slot.slotUserId) && mPorts.stopAndRemoveSlotUser(slot.slotUserId)) {
                reconciled = reconciled.withoutSlot(slot.slotUserId);
            }
        }

        // ObliviOS (ADR-371): a package that a readable store does not name was never given its policies, a creation that a
        // restart cut off or an install inside the slot: it is closed before it is taken in, and left out until that holds.
        // With a lost store nothing is changed, so that the owner's choices stay. An empty store can decode to EMPTY too.
        if (loaded != AppProfilesStore.EMPTY || Arrays.equals(raw, AppProfilesStore.EMPTY.encode())) {
            for (AppProfileRecord rec : new ArrayList<>(reconciled.profiles())) {
                if (loaded.profileFor(rec.packageName, rec.slotUserId) != null) {
                    continue;
                }
                if (!closeInSlot(rec, false)) {
                    reconciled = reconciled.withoutProfile(rec.profileId);
                }
            }
        }

        byte[] encoded = reconciled.encode();
        mPorts.persistStore(encoded);
        mStore = reconciled;
        if (mStore.slotCount() >= mNextSlotNumber) {
            mNextSlotNumber = mStore.slotCount() + 1;
        }
        mPorts.notifyProfilesChanged();
    }

    /** ObliviOS (ADR-371): gives a package of a slot the closed defaults and enables it. False leaves it disabled. */
    private boolean closeInSlot(AppProfileRecord rec, boolean wasRemoved) {
        try {
            // AP-AUD-14: Compartments keeps the entry of a package that is back before it saw the removal. With no
            // removal seen, an entry was set for this installation and stays; without one the app follows the
            // defaults, which are never Trusted.
            if (wasRemoved) {
                mPorts.removeCompartmentsPolicy(rec.packageName, rec.slotUserId);
            }
            mPorts.applyInitialStoragePolicy(rec.packageName, rec.slotUserId, false);
            mPorts.applyInitialContactsPolicy(rec.packageName, rec.slotUserId);
            mPorts.setPackageEnabledInSlot(rec.packageName, rec.slotUserId, true);
            return true;
        } catch (RuntimeException e) {
            switchOff(rec.packageName, rec.slotUserId); // it stays out of the store, so the next boot tries again
            return false;
        }
    }

    /** The port logs a failure; there is nothing else left to close the app with. */
    private void switchOff(String packageName, int slotUserId) {
        try {
            mPorts.setPackageEnabledInSlot(packageName, slotUserId, false);
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * Starts every slot once user 0 is unlocked. The framework starts only initialized profiles, so a
     * slot whose initialization a reboot cut off would otherwise never start again.
     */
    public synchronized void startSlots() {
        for (SlotRecord slot : mStore.slots()) {
            mPorts.startAndUnlockSlotUser(slot.slotUserId);
        }
    }

    /**
     * {@code allowContacts} is not used here (AP-REV-20): every profile starts with empty Contact Scopes, whatever it is, and the
     * owner picks the contacts in Step 4 of the Settings flow, which reads the flag itself. It stays a parameter of the AIDL method.
     */
    public synchronized AppProfileRecord createProfile(
            int callingUserId,
            String packageName,
            String label,
            byte badgeColor,
            byte badgeIcon,
            boolean wantsGms,
            boolean sharedFiles,
            boolean allowContacts,
            int compartmentsProfile) {
        enforceSystemUser(callingUserId);
        if (!AppProfilesStore.validPackage(packageName)) {
            throw new IllegalArgumentException("Invalid package name: " + packageName);
        }
        String cleanLabel = AppProfilesStore.sanitizeLabel(label);
        if (badgeColor < 0 || badgeColor > AppProfilesStore.MAX_BADGE_COLOR) {
            throw new IllegalArgumentException("badgeColor out of range: " + badgeColor);
        }
        if (badgeIcon < 0 || badgeIcon > AppProfilesStore.MAX_BADGE_ICON) {
            throw new IllegalArgumentException("badgeIcon out of range: " + badgeIcon);
        }
        if (!mPorts.isInstalledInUser0(packageName)) {
            throw new IllegalArgumentException("Package is not installed in user 0: " + packageName);
        }
        if (mPorts.isPlatformSigned(packageName)) {
            throw new IllegalArgumentException("Platform-signed packages cannot be profiled: " + packageName);
        }
        if (mPorts.isSystemOrGmsPackage(packageName)) {
            throw new IllegalArgumentException("System or Google Play packages cannot be profiled: " + packageName);
        }
        if (mStore.profileCount() >= AppProfilesStore.MAX_PROFILES) {
            throw new ServiceException(ERROR_PROFILES_FULL,
                    "Maximum number of app profiles reached: " + AppProfilesStore.MAX_PROFILES);
        }
        String labelLower = cleanLabel.toLowerCase(Locale.ROOT);
        for (AppProfileRecord existing : mStore.profilesForPackage(packageName)) {
            if (existing.label.toLowerCase(Locale.ROOT).equals(labelLower)) {
                throw new IllegalArgumentException("Duplicate profile label for " + packageName + ": " + cleanLabel);
            }
        }
        if (wantsGms && !mPorts.isGmsInstalledInUser0()) {
            throw new ServiceException(ERROR_GMS_NOT_INSTALLED,
                    "Sandboxed Google Play must be installed in user 0 first");
        }

        Allocation alloc = SlotAllocator.pickSlot(mStore, packageName, wantsGms);
        if (alloc.kind == Allocation.Kind.SLOTS_FULL) {
            throw new ServiceException(ERROR_SLOTS_FULL, "Maximum number of profile slots reached");
        }

        int slotUserId;
        boolean createdSlot = false;
        long now = mPorts.nowMs();
        if (alloc.kind == Allocation.Kind.CREATE_NEW) {
            int slotNumber = mNextSlotNumber++;
            slotUserId = mPorts.createAppSlotUser("App Slot " + slotNumber);
            if (slotUserId <= 0) {
                throw new ServiceException(ERROR_SLOT_CREATE_FAILED, "Failed to create APP_SLOT user");
            }
            createdSlot = true;
            if (!mPorts.startAndUnlockSlotUser(slotUserId)) {
                mPorts.stopAndRemoveSlotUser(slotUserId);
                throw new ServiceException(ERROR_SLOT_CREATE_FAILED, "Failed to start APP_SLOT user " + slotUserId);
            }
            if (wantsGms && !mPorts.installGmsInSlot(slotUserId)) {
                mPorts.stopAndRemoveSlotUser(slotUserId);
                throw new ServiceException(ERROR_GMS_INSTALL_FAILED, "Failed to install Sandboxed Google Play in slot");
            }
        } else {
            slotUserId = alloc.slotUserId;
            if (!mPorts.startAndUnlockSlotUser(slotUserId)) {
                throw new ServiceException(ERROR_SLOT_CREATE_FAILED,
                        "Failed to start reused APP_SLOT user " + slotUserId);
            }
        }

        // An app that was installed inside the slot since the boot has no profile yet, but it has data.
        boolean wasThere = !createdSlot && mPorts.isPackageInstalledInSlot(packageName, slotUserId);
        if (!mPorts.installExistingPackageInSlot(packageName, slotUserId)) {
            if (createdSlot) {
                mPorts.stopAndRemoveSlotUser(slotUserId);
            }
            throw new ServiceException(ERROR_INSTALL_FAILED,
                    "Failed to install " + packageName + " into slot " + slotUserId);
        }

        // Apply initial isolation defaults, build store, encode, and persist BEFORE mutating mStore.
        // Any failure rolls back the installed package, Compartments policy, and freshly created slot.
        AppProfileRecord record;
        AppProfilesStore next;
        try {
            mPorts.applyInitialStoragePolicy(packageName, slotUserId, sharedFiles);
            mPorts.applyInitialContactsPolicy(packageName, slotUserId);
            mPorts.applyInitialCompartmentsPolicy(packageName, slotUserId, compartmentsProfile);
            // AP-AUD-17: an earlier creation that failed can have switched it off, and an install does not switch it on.
            mPorts.setPackageEnabledInSlot(packageName, slotUserId, true);

            long profileId = nextUniqueId();
            record = new AppProfileRecord(
                    profileId, packageName, slotUserId, cleanLabel, badgeColor, badgeIcon, now);
            next = createdSlot
                    ? mStore.withSlot(new SlotRecord(slotUserId, wantsGms, now))
                    : mStore;
            next = next.withProfile(record);
            byte[] encoded = next.encode();
            mPorts.persistStore(encoded);
        } catch (RuntimeException e) {
            rollbackInstalledProfile(packageName, slotUserId, createdSlot, wasThere);
            throw e;
        }
        mStore = next;
        mPorts.notifyProfilesChanged();
        return record;
    }

    /** Takes the installation back; one that was there before, or that cannot be removed, keeps its data and is switched off. */
    private void rollbackInstalledProfile(String packageName, int slotUserId, boolean createdSlot, boolean wasThere) {
        try {
            mPorts.removeCompartmentsPolicy(packageName, slotUserId);
        } catch (RuntimeException ignored) {
        }
        boolean gone = false;
        try {
            gone = !wasThere && uninstallOwn(packageName, slotUserId);
        } catch (RuntimeException ignored) {
        }
        if (!gone) {
            switchOff(packageName, slotUserId);
        }
        if (createdSlot) {
            try {
                mPorts.stopAndRemoveSlotUser(slotUserId);
            } catch (RuntimeException ignored) {
            }
        }
    }

    public synchronized AppProfileRecord updateProfileMetadata(
            int callingUserId, long profileId, String label, byte badgeColor, byte badgeIcon) {
        enforceSystemUser(callingUserId);
        AppProfilesStore next = mStore.withUpdatedMetadata(profileId, label, badgeColor, badgeIcon);
        byte[] encoded = next.encode();
        mPorts.persistStore(encoded);
        mStore = next;
        mPorts.notifyProfilesChanged();
        return mStore.profile(profileId);
    }

    public synchronized void deleteProfile(int callingUserId, long profileId) {
        enforceSystemUser(callingUserId);
        AppProfileRecord rec = mStore.profile(profileId);
        if (rec == null) {
            throw new ServiceException(ERROR_NOT_FOUND, "Unknown profileId: " + profileId);
        }
        if (!uninstallOwn(rec.packageName, rec.slotUserId)) {
            throw new ServiceException(ERROR_UNINSTALL_FAILED,
                    "Failed to uninstall " + rec.packageName + " from slot " + rec.slotUserId);
        }
        mPorts.removeCompartmentsPolicy(rec.packageName, rec.slotUserId);

        AppProfilesStore next = mStore.withoutProfile(profileId);
        if (next.profilesInSlot(rec.slotUserId).isEmpty()
                && holdsNoApp(mPorts.listInstalledThirdPartyBySlot(), rec.slotUserId)
                && mPorts.stopAndRemoveSlotUser(rec.slotUserId)) {
            next = next.withoutSlot(rec.slotUserId);
        }
        byte[] encoded = next.encode();
        mPorts.persistStore(encoded);
        mStore = next;
        mPorts.notifyProfilesChanged();
    }

    /**
     * AP-AUD-18: whether the slot is known to hold no app. One that has no profile, because it was installed inside the
     * slot or could not be listed at boot, has its data there, which removing the slot user would erase.
     */
    private static boolean holdsNoApp(Map<Integer, Set<String>> installed, int slotUserId) {
        Set<String> apps = installed.get(slotUserId);
        return apps != null && apps.isEmpty();
    }

    /** Uninstalls, and notes that the broadcast of this removal is ours (AP-AUD-10). */
    private boolean uninstallOwn(String packageName, int slotUserId) {
        String key = packageName + "@" + slotUserId;
        mOwnRemovals.add(key);
        boolean done = false;
        try {
            done = mPorts.uninstallPackageFromSlot(packageName, slotUserId);
        } finally {
            if (!done) {
                mOwnRemovals.remove(key);
            }
        }
        return done;
    }

    /**
     * Synchronizes store and empty-slot teardown when a package is uninstalled from an APP_SLOT
     * user outside {@link #deleteProfile} (for example Launcher uninstall or {@code pm uninstall}).
     */
    public synchronized boolean onPackageRemovedFromSlot(int slotUserId, String packageName) {
        if (slotUserId <= 0 || packageName == null) {
            return false;
        }
        // AP-AUD-10: this can be handled after the package has been added there again. What is installed decides what
        // happens to the profile; the note only tells our own installation, which has its policies, from another.
        boolean ours = mOwnRemovals.remove(packageName + "@" + slotUserId);
        AppProfileRecord rec = mStore.profileFor(packageName, slotUserId);
        if (rec == null) {
            return false;
        }
        if (mPorts.isPackageInstalledInSlot(packageName, slotUserId)) {
            if (ours || closeInSlot(rec, true)) {
                return false;
            }
            // Left out of the store like a package the boot cannot close: the next boot takes it in again.
            AppProfilesStore without = mStore.withoutProfile(rec.profileId);
            mPorts.persistStore(without.encode());
            mStore = without;
            mPorts.notifyProfilesChanged();
            return true;
        }
        mPorts.removeCompartmentsPolicy(rec.packageName, rec.slotUserId);
        AppProfilesStore next = mStore.withoutProfile(rec.profileId);
        if (next.profilesInSlot(slotUserId).isEmpty()
                && holdsNoApp(mPorts.listInstalledThirdPartyBySlot(), slotUserId)
                && mPorts.stopAndRemoveSlotUser(slotUserId)) {
            next = next.withoutSlot(slotUserId);
        }
        byte[] encoded = next.encode();
        mPorts.persistStore(encoded);
        mStore = next;
        mPorts.notifyProfilesChanged();
        return true;
    }

    public synchronized int setSlotGmsEnabled(int callingUserId, int slotUserId, boolean enabled) {
        enforceSystemUser(callingUserId);
        SlotRecord slot = mStore.slot(slotUserId);
        if (slot == null) {
            return ERROR_NOT_FOUND;
        }
        if (slot.gmsEnabled == enabled) {
            return RESULT_OK;
        }
        if (enabled) {
            if (!mPorts.isGmsInstalledInUser0()) {
                return ERROR_GMS_NOT_INSTALLED;
            }
            if (!mPorts.installGmsInSlot(slotUserId)) {
                return ERROR_GMS_INSTALL_FAILED;
            }
        } else {
            if (!mPorts.uninstallGmsFromSlot(slotUserId)) {
                return ERROR_GMS_UNINSTALL_FAILED;
            }
        }
        AppProfilesStore next = mStore.withSlot(new SlotRecord(slotUserId, enabled, slot.createdAtEpochMs));
        byte[] encoded = next.encode();
        mPorts.persistStore(encoded);
        mStore = next;
        mPorts.notifyProfilesChanged();
        return RESULT_OK;
    }

    public List<AppProfileRecord> listProfiles(int callingUserId) {
        enforceSystemUser(callingUserId);
        return new ArrayList<>(mStore.profiles());
    }

    public List<AppProfileRecord> listProfilesForPackage(int callingUserId, String packageName) {
        enforceSystemUser(callingUserId);
        return mStore.profilesForPackage(packageName);
    }

    public AppProfileRecord getProfile(int callingUserId, String packageName, int slotUserId) {
        enforceSystemUser(callingUserId);
        return mStore.profileFor(packageName, slotUserId);
    }

    public List<SlotRecord> listSlots(int callingUserId) {
        enforceSystemUser(callingUserId);
        return new ArrayList<>(mStore.slots());
    }

    /** In-process lookup for {@code AppProfilesInternal} (system_server callers only). */
    public int[] getActiveSlotUserIds() {
        final AppProfilesStore store = mStore;
        int[] ids = new int[store.slotCount()];
        int i = 0;
        for (SlotRecord slot : store.slots()) {
            ids[i++] = slot.slotUserId;
        }
        return ids;
    }

    public boolean isAppSlotUser(int userId) {
        return userId > 0 && mStore.slot(userId) != null;
    }

    public AppProfileRecord getProfileInternal(String packageName, int slotUserId) {
        return mStore.profileFor(packageName, slotUserId);
    }

    private long nextUniqueId() {
        for (int attempt = 0; attempt < 1024; attempt++) {
            long candidate = mPorts.nextProfileId();
            if (candidate != 0L && mStore.profile(candidate) == null) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to generate unique profileId");
    }
}
