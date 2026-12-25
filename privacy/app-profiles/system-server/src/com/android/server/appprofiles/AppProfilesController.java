// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import com.android.server.appprofiles.AppProfilesStore.AppProfileRecord;
import com.android.server.appprofiles.AppProfilesStore.SlotRecord;
import com.android.server.appprofiles.SlotAllocator.Allocation;

import java.util.ArrayList;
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
        /** {@code true} takes back a switch-off of this class only: an app that the owner disabled stays disabled. */
        void setPackageEnabledInSlot(String packageName, int slotUserId, boolean enabled);
        /** An archived app counts: its data is there. Throws when it cannot be read: nothing is changed on a guess. */
        boolean isPackageInstalledInSlot(String packageName, int slotUserId);
        /**
         * Whether this installation was given its initial policies. The mark goes with an uninstall and is stored together
         * with the scopes, so a new installation and scopes that a crash lost both read as false. Throws when it cannot be read.
         */
        boolean hasInitialPolicies(String packageName, int slotUserId);
        /** Sets that mark and has it written with the scopes; the last step, after everything that can fail. */
        void noteInitialPolicies(String packageName, int slotUserId);
        /** Takes that mark away and has it written, before the policies of an installation that was there are replaced. */
        void forgetInitialPolicies(String packageName, int slotUserId);
        /**
         * Whether an installation without the mark has the policies of a build before it: one of the two scopes is on, and this
         * class did not switch the app off, which that build never did. Throws when it cannot be read.
         */
        boolean hasPoliciesOfEarlierBuild(String packageName, int slotUserId);
        void persistStore(byte[] encoded);
        byte[] loadStore();
        Map<Integer, Boolean> listLiveSlotsGms();
        /** Archived apps are listed too. A slot that cannot be listed is left out. */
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
        Map<Integer, Set<String>> installed = mPorts.listInstalledThirdPartyBySlot();
        byte[] stored = mPorts.loadStore();
        AppProfilesStore loaded = AppProfilesStore.decode(stored);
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

        boolean beforeMark = AppProfilesStore.isBeforeMark(stored);
        for (AppProfileRecord rec : reconciled.profiles()) {
            if (beforeMark && loaded.profileFor(rec.packageName, rec.slotUserId) != null) {
                takeOver(rec.packageName, rec.slotUserId);
            }
            startWithPolicies(rec.packageName, rec.slotUserId);
        }

        follow(reconciled);
        if (mStore.slotCount() >= mNextSlotNumber) {
            mNextSlotNumber = mStore.slotCount() + 1;
        }
    }

    /**
     * ObliviOS (ADR-531): marks a profile that a build before the mark made, so that it keeps the files, the contacts and the
     * level that its owner chose. That build also named an app that was installed inside the slot, which has no policies. A
     * profile whose owner switched both scopes off looks like such an app and is closed too (AP-AUD-44), as is one that cannot
     * be read or marked.
     */
    private void takeOver(String packageName, int slotUserId) {
        try {
            if (mPorts.hasPoliciesOfEarlierBuild(packageName, slotUserId)) {
                mPorts.noteInitialPolicies(packageName, slotUserId);
            }
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * ObliviOS (ADR-371): an app of a slot without the mark gets the closed defaults before it is started: a creation that was
     * cut off, an install inside the slot, or scopes that a crash lost. When a step fails, or the mark cannot be read, the app
     * is switched off and keeps its profile, data and scopes; the next boot tries again.
     *
     * AP-AUD-40: this runs at a boot, and for a removal that is handled after the app is back. An app that is installed inside
     * the slot runs without the closed defaults until one of them, or until createProfile makes a profile of it (AP-AUD-45).
     */
    private void startWithPolicies(String packageName, int slotUserId) {
        try {
            boolean given = mPorts.hasInitialPolicies(packageName, slotUserId);
            if (!given) {
                // AP-AUD-14: Compartments keeps the entry of a package that is back before it saw the removal. Without one
                // the app follows the defaults, which are never Trusted.
                mPorts.removeCompartmentsPolicy(packageName, slotUserId);
                mPorts.applyInitialStoragePolicy(packageName, slotUserId, false);
                mPorts.applyInitialContactsPolicy(packageName, slotUserId);
            }
            mPorts.setPackageEnabledInSlot(packageName, slotUserId, true);
            if (!given) {
                mPorts.noteInitialPolicies(packageName, slotUserId);
            }
        } catch (RuntimeException e) {
            switchOff(packageName, slotUserId);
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
        // ObliviOS (ADR-527): data without its app, as `pm uninstall -k` left it before ADR-534, is of a profile that is gone.
        // An install would hand it to this one, which joins two identities. The port does nothing when there is none.
        if (!createdSlot && !wasThere && !mPorts.uninstallPackageFromSlot(packageName, slotUserId)) {
            throw new ServiceException(ERROR_INSTALL_FAILED,
                    "Failed to erase the data left of " + packageName + " in slot " + slotUserId);
        }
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
            if (wasThere) {
                // AP-AUD-38: until the last step the next boot must close the app, not start it with what this creation gave it.
                mPorts.forgetInitialPolicies(packageName, slotUserId);
            }
            mPorts.applyInitialStoragePolicy(packageName, slotUserId, sharedFiles);
            mPorts.applyInitialContactsPolicy(packageName, slotUserId);
            // AP-AUD-37: a new level keeps the place of an entry that is left of an earlier installation.
            mPorts.removeCompartmentsPolicy(packageName, slotUserId);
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
            mPorts.noteInitialPolicies(packageName, slotUserId);
        } catch (RuntimeException e) {
            rollbackInstalledProfile(packageName, slotUserId, createdSlot, wasThere);
            follow(mStore); // the written store can name the profile already
            throw e;
        }
        mStore = next;
        mPorts.notifyProfilesChanged();
        return record;
    }

    /** Takes the installation back; one that was there before, or that cannot be removed, keeps its data and is switched off. */
    private void rollbackInstalledProfile(String packageName, int slotUserId, boolean createdSlot, boolean wasThere) {
        dropCompartmentsPolicy(packageName, slotUserId);
        boolean gone = false;
        try {
            gone = !wasThere && mPorts.uninstallPackageFromSlot(packageName, slotUserId);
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
        if (!mPorts.uninstallPackageFromSlot(rec.packageName, rec.slotUserId)) {
            throw new ServiceException(ERROR_UNINSTALL_FAILED,
                    "Failed to uninstall " + rec.packageName + " from slot " + rec.slotUserId);
        }
        dropCompartmentsPolicy(rec.packageName, rec.slotUserId);
        forget(rec);
    }

    /**
     * AP-AUD-37: for an app that is gone or switched off. A write that fails must not keep its profile. The port logs it, and
     * what is left of the entry goes before the app is given policies again.
     */
    private void dropCompartmentsPolicy(String packageName, int slotUserId) {
        try {
            mPorts.removeCompartmentsPolicy(packageName, slotUserId);
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * AP-AUD-25: takes over what is already so on the device, whether or not it can be written. The port logs a failure, and
     * a store that stays old is made right at the next boot.
     */
    private void follow(AppProfilesStore next) {
        mStore = next;
        mPorts.notifyProfilesChanged();
        try {
            mPorts.persistStore(next.encode());
        } catch (RuntimeException ignored) {
        }
    }

    /** Takes the profile of an app that is gone out of the store, with its slot when that holds no other app. */
    private void forget(AppProfileRecord rec) {
        follow(withoutEmptySlot(mStore.withoutProfile(rec.profileId), rec.slotUserId));
    }

    /** Removes the slot user when nothing is left in it, and gives the store without it; the same store when it stays. */
    private AppProfilesStore withoutEmptySlot(AppProfilesStore store, int slotUserId) {
        if (store.profilesInSlot(slotUserId).isEmpty()
                && holdsNoApp(mPorts.listInstalledThirdPartyBySlot(), slotUserId)
                && mPorts.stopAndRemoveSlotUser(slotUserId)) {
            return store.withoutSlot(slotUserId);
        }
        return store;
    }

    /**
     * AP-AUD-18: whether the slot is known to hold no app. One that has no profile, because it was installed inside the
     * slot or could not be listed at boot, has its data there, which removing the slot user would erase.
     */
    private static boolean holdsNoApp(Map<Integer, Set<String>> installed, int slotUserId) {
        Set<String> apps = installed.get(slotUserId);
        return apps != null && apps.isEmpty();
    }

    /**
     * Synchronizes store and empty-slot teardown when a package is uninstalled from an APP_SLOT
     * user outside {@link #deleteProfile} (for example Launcher uninstall or {@code pm uninstall}).
     *
     * @return true when the app is gone and its profile with it
     */
    public synchronized boolean onPackageRemovedFromSlot(int slotUserId, String packageName) {
        if (slotUserId <= 0 || packageName == null) {
            return false;
        }
        AppProfileRecord rec = mStore.profileFor(packageName, slotUserId);
        if (rec == null) {
            // AP-AUD-39: the last app that leaves a slot can be one that no profile names. As at boot, Google Play keeps a slot.
            SlotRecord slot = mStore.slot(slotUserId);
            AppProfilesStore next = slot == null || slot.gmsEnabled ? mStore : withoutEmptySlot(mStore, slotUserId);
            if (next != mStore) {
                follow(next);
            }
            return false;
        }
        // AP-AUD-10: this can be handled after the package has been added there again. What is installed decides, and its
        // mark tells an installation that was given its policies, ours, from one made inside the slot.
        if (mPorts.isPackageInstalledInSlot(packageName, slotUserId)) {
            startWithPolicies(packageName, slotUserId);
            return false;
        }
        dropCompartmentsPolicy(rec.packageName, rec.slotUserId);
        forget(rec);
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
        follow(mStore.withSlot(new SlotRecord(slotUserId, enabled, slot.createdAtEpochMs)));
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
