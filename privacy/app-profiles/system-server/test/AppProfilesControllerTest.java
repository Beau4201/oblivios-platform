// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import com.android.server.appprofiles.AppProfilesController.Ports;
import com.android.server.appprofiles.AppProfilesController.ServiceException;
import com.android.server.appprofiles.AppProfilesStore.AppProfileRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Host unit tests for {@link AppProfilesController}. */
public final class AppProfilesControllerTest {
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
        throw new AssertionError("FAIL: " + msg + " (none thrown)");
    }

    private static final class FakePorts implements Ports {
        final Set<String> user0Installed = new HashSet<>();
        final Set<String> platformSigned = new HashSet<>();
        final Set<String> systemOrGms = new HashSet<>();
        final Map<Integer, Boolean> liveSlots = new LinkedHashMap<>();
        final Map<Integer, Set<String>> slotApps = new LinkedHashMap<>();
        final List<String> events = new ArrayList<>();
        final List<String> createdSlotNames = new ArrayList<>();
        final Set<Integer> unlistedSlots = new HashSet<>();
        boolean gmsInUser0 = false;
        boolean failSlotCreate = false;
        boolean failSlotStart = false;
        boolean failSlotRemove = false;
        boolean failInstall = false;
        boolean failUninstall = false;
        boolean failGmsInstall = false;
        boolean failGmsUninstall = false;
        boolean failStoragePolicy = false;
        boolean failContactsPolicy = false;
        boolean failCompartmentsPolicy = false;
        boolean failCompartmentsRemoval = false;
        boolean failPersist = false;
        boolean failEnable = false;
        volatile CountDownLatch uninstallEntered;
        volatile CountDownLatch uninstallRelease;
        int nextSlotId = 11;
        long nextId = 100L;
        long clock = 10_000L;
        byte[] persisted;
        int notifyCount;

        @Override public boolean isInstalledInUser0(String pkg) { return user0Installed.contains(pkg); }
        @Override public boolean isPlatformSigned(String pkg) { return platformSigned.contains(pkg); }
        @Override public boolean isSystemOrGmsPackage(String pkg) { return systemOrGms.contains(pkg); }
        @Override public boolean isGmsInstalledInUser0() { return gmsInUser0; }

        @Override public int createAppSlotUser(String name) {
            if (failSlotCreate) return -1;
            int id = nextSlotId++;
            liveSlots.put(id, false);
            slotApps.put(id, new HashSet<>());
            createdSlotNames.add(name);
            events.add("createSlot:" + id);
            return id;
        }

        @Override public boolean startAndUnlockSlotUser(int slotUserId) {
            events.add("startSlot:" + slotUserId);
            return !failSlotStart;
        }

        @Override public boolean stopAndRemoveSlotUser(int slotUserId) {
            events.add("removeSlot:" + slotUserId);
            if (failSlotRemove) return false;
            liveSlots.remove(slotUserId);
            slotApps.remove(slotUserId);
            return true;
        }

        @Override public boolean installExistingPackageInSlot(String pkg, int slotUserId) {
            events.add("install:" + pkg + "@" + slotUserId);
            if (failInstall) return false;
            slotApps.computeIfAbsent(slotUserId, k -> new HashSet<>()).add(pkg);
            return true;
        }

        @Override public boolean uninstallPackageFromSlot(String pkg, int slotUserId) {
            events.add("uninstall:" + pkg + "@" + slotUserId);
            if (uninstallRelease != null) {
                uninstallEntered.countDown();
                try {
                    uninstallRelease.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failUninstall) return false;
            Set<String> s = slotApps.get(slotUserId);
            if (s != null) s.remove(pkg);
            return true;
        }

        @Override public boolean installGmsInSlot(int slotUserId) {
            events.add("installGms:" + slotUserId);
            if (failGmsInstall) return false;
            liveSlots.put(slotUserId, true);
            return true;
        }

        @Override public boolean uninstallGmsFromSlot(int slotUserId) {
            events.add("uninstallGms:" + slotUserId);
            if (failGmsUninstall) return false;
            liveSlots.put(slotUserId, false);
            return true;
        }

        @Override public void applyInitialStoragePolicy(String pkg, int slotUserId, boolean sharedFiles) {
            events.add("storage:" + pkg + "@" + slotUserId + ":" + sharedFiles);
            if (failStoragePolicy) throw new IllegalStateException("storage policy failed");
        }

        @Override public void applyInitialContactsPolicy(String pkg, int slotUserId) {
            events.add("contacts:" + pkg + "@" + slotUserId);
            if (failContactsPolicy) throw new IllegalStateException("contacts policy failed");
        }

        @Override public void applyInitialCompartmentsPolicy(String pkg, int slotUserId, int compartmentsProfile) {
            events.add("compartments:" + pkg + "@" + slotUserId + ":" + compartmentsProfile);
            if (failCompartmentsPolicy) throw new IllegalStateException("compartments policy failed");
        }

        @Override public void setPackageEnabledInSlot(String pkg, int slotUserId, boolean enabled) {
            events.add("enabled:" + pkg + "@" + slotUserId + ":" + enabled);
            if (enabled && failEnable) throw new IllegalStateException("enable failed");
        }

        @Override public boolean isPackageInstalledInSlot(String pkg, int slotUserId) {
            Set<String> s = slotApps.get(slotUserId);
            return s != null && s.contains(pkg);
        }

        @Override public void removeCompartmentsPolicy(String pkg, int slotUserId) {
            events.add("removeCompartments:" + pkg + "@" + slotUserId);
            if (failCompartmentsRemoval) throw new IllegalStateException("compartments removal failed");
        }

        @Override public void persistStore(byte[] encoded) {
            if (failPersist) throw new IllegalStateException("persist failed");
            persisted = encoded.clone();
        }
        @Override public byte[] loadStore() { return persisted; }
        @Override public Map<Integer, Boolean> listLiveSlotsGms() { return new LinkedHashMap<>(liveSlots); }
        @Override public Map<Integer, Set<String>> listInstalledThirdPartyBySlot() {
            Map<Integer, Set<String>> copy = new LinkedHashMap<>();
            for (Map.Entry<Integer, Set<String>> e : slotApps.entrySet()) {
                if (unlistedSlots.contains(e.getKey())) continue;
                copy.put(e.getKey(), new HashSet<>(e.getValue()));
            }
            return copy;
        }
        @Override public void notifyProfilesChanged() { notifyCount++; }
        @Override public long nextProfileId() { return nextId++; }
        @Override public long nowMs() { return clock; }
    }

    private static void rejectsNonSystemCaller() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        AppProfilesController ctrl = new AppProfilesController(ports);

        checkThrows(SecurityException.class,
                () -> ctrl.createProfile(10, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                "createProfile rejects user 10");
        checkThrows(SecurityException.class,
                () -> ctrl.updateProfileMetadata(10, 1L, "Work", (byte) 0, (byte) 0),
                "updateProfileMetadata rejects user 10");
        checkThrows(SecurityException.class,
                () -> ctrl.deleteProfile(10, 1L),
                "deleteProfile rejects user 10");
        checkThrows(SecurityException.class,
                () -> ctrl.setSlotGmsEnabled(10, 11, true),
                "setSlotGmsEnabled rejects user 10");
        checkThrows(SecurityException.class,
                () -> ctrl.listProfiles(10),
                "listProfiles rejects user 10");
        checkThrows(SecurityException.class,
                () -> ctrl.listProfilesForPackage(10, "com.whatsapp"),
                "listProfilesForPackage rejects user 10");
        checkThrows(SecurityException.class,
                () -> ctrl.getProfile(10, "com.whatsapp", 11),
                "getProfile rejects user 10");
        checkThrows(SecurityException.class,
                () -> ctrl.listSlots(10),
                "listSlots rejects user 10");
    }

    private static void rejectsPlatformSignedAndUninstalledPackage() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.android.settings");
        ports.platformSigned.add("com.android.settings");
        AppProfilesController ctrl = new AppProfilesController(ports);

        checkThrows(IllegalArgumentException.class,
                () -> ctrl.createProfile(0, "com.android.settings", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                "rejects platform-signed package");
        checkThrows(IllegalArgumentException.class,
                () -> ctrl.createProfile(0, "com.not.installed", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                "rejects uninstalled package");
        check(ports.liveSlots.isEmpty() && ctrl.listSlots(0).isEmpty(), "no slot created on rejection");
    }

    private static void rollsBackSlotWhenInstallFails() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        ports.failInstall = true;
        AppProfilesController ctrl = new AppProfilesController(ports);

        ServiceException ex = null;
        try {
            ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 1, (byte) 2, false, false, false, 1);
        } catch (ServiceException e) {
            ex = e;
        }
        check(ex != null && ex.errorCode == AppProfilesController.ERROR_INSTALL_FAILED, "install error code");
        check(ports.liveSlots.isEmpty(), "fresh slot rolled back and removed");
        check(ports.events.contains("removeSlot:11"), "removeSlot called on rollback");
        check(ctrl.listSlots(0).isEmpty() && ctrl.listProfiles(0).isEmpty(), "store unchanged on rollback");
        check(ports.persisted == null && ports.notifyCount == 0, "not persisted or notified on failure");

        // Also verify rollback when startAndUnlockSlotUser fails.
        FakePorts p2 = new FakePorts();
        p2.user0Installed.add("com.whatsapp");
        p2.failSlotStart = true;
        AppProfilesController c2 = new AppProfilesController(p2);
        ServiceException ex2 = null;
        try {
            c2.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        } catch (ServiceException e) {
            ex2 = e;
        }
        check(ex2 != null && ex2.errorCode == AppProfilesController.ERROR_SLOT_CREATE_FAILED, "start fail code");
        check(p2.liveSlots.isEmpty() && p2.events.contains("removeSlot:11"), "slot rolled back on start failure");

        // Also verify rollback when GMS install fails on new slot.
        FakePorts p3 = new FakePorts();
        p3.user0Installed.add("com.whatsapp");
        p3.gmsInUser0 = true;
        p3.failGmsInstall = true;
        AppProfilesController c3 = new AppProfilesController(p3);
        ServiceException ex3 = null;
        try {
            c3.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, true, false, false, 1);
        } catch (ServiceException e) {
            ex3 = e;
        }
        check(ex3 != null && ex3.errorCode == AppProfilesController.ERROR_GMS_INSTALL_FAILED, "gms fail code");
        check(p3.liveSlots.isEmpty() && p3.events.contains("removeSlot:11"), "slot rolled back on gms failure");

        // When reusing an existing slot and install fails, existing slot MUST NOT be removed!
        FakePorts p4 = new FakePorts();
        p4.user0Installed.add("com.whatsapp");
        p4.user0Installed.add("org.signal");
        AppProfilesController c4 = new AppProfilesController(p4);
        c4.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        p4.failInstall = true;
        checkThrows(ServiceException.class,
                () -> c4.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                "second app install fails");
        check(p4.liveSlots.containsKey(11) && !p4.events.contains("removeSlot:11"),
                "reused slot not removed on install failure");
    }

    private static void removesEmptySlotOnLastProfileDelete() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        ports.user0Installed.add("org.signal");
        AppProfilesController ctrl = new AppProfilesController(ports);

        AppProfileRecord wa = ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 2, (byte) 4, false, false, false, 1);
        AppProfileRecord sig = ctrl.createProfile(0, "org.signal", "Work", (byte) 3, (byte) 5, false, true, true, 2);
        check(wa.slotUserId == 11 && sig.slotUserId == 11, "both share slot 11");
        check(ports.events.contains("storage:com.whatsapp@11:false"), "storage default applied");
        check(ports.events.contains("contacts:com.whatsapp@11"), "contacts default applied");
        check(ports.events.contains("compartments:com.whatsapp@11:1"), "compartments default applied");
        check(ports.events.contains("storage:org.signal@11:true"), "sharedFiles true applied");
        check(ports.events.contains("contacts:org.signal@11"), "the same empty scopes when allowContacts is true");
        check(ports.events.contains("compartments:org.signal@11:2"), "compartments isolated applied");

        // Delete 1 of 2 profiles -> slot 11 stays intact.
        ctrl.deleteProfile(0, wa.profileId);
        check(ports.events.contains("uninstall:com.whatsapp@11"), "wa uninstalled");
        check(ports.events.contains("removeCompartments:com.whatsapp@11"), "wa compartments cleared");
        check(ports.liveSlots.containsKey(11) && ctrl.listSlots(0).size() == 1, "slot 11 stays alive");
        check(ctrl.listProfiles(0).size() == 1, "1 profile left");

        // Delete last profile in slot 11 -> slot 11 removed.
        ctrl.deleteProfile(0, sig.profileId);
        check(ports.events.contains("removeSlot:11"), "empty slot 11 removed");
        check(ports.liveSlots.isEmpty() && ctrl.listSlots(0).isEmpty() && ctrl.listProfiles(0).isEmpty(),
                "slot 11 and all profiles gone");

        // Deleting unknown profile throws NOT_FOUND.
        ServiceException nf = null;
        try {
            ctrl.deleteProfile(0, 9999L);
        } catch (ServiceException e) {
            nf = e;
        }
        check(nf != null && nf.errorCode == AppProfilesController.ERROR_NOT_FOUND, "delete unknown throws NOT_FOUND");
    }

    private static void setSlotGmsEnabledFailsWhenUser0LacksGms() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        ports.gmsInUser0 = false;
        AppProfilesController ctrl = new AppProfilesController(ports);

        // Creating with wantsGms=true fails cleanly without creating a slot.
        ServiceException ce = null;
        try {
            ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, true, false, false, 1);
        } catch (ServiceException e) {
            ce = e;
        }
        check(ce != null && ce.errorCode == AppProfilesController.ERROR_GMS_NOT_INSTALLED, "create wantsGms fails");
        check(ports.liveSlots.isEmpty(), "no slot created when user 0 lacks gms");

        // Create non-GMS profile, then attempt to enable GMS on slot 11 while user 0 lacks GMS.
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        int rc = ctrl.setSlotGmsEnabled(0, 11, true);
        check(rc == AppProfilesController.ERROR_GMS_NOT_INSTALLED, "setSlotGmsEnabled returns ERROR_GMS_NOT_INSTALLED");
        check(!ctrl.listSlots(0).get(0).gmsEnabled, "slot gmsEnabled remains false");

        // Once user 0 has GMS, toggling on succeeds and toggling off uninstalls GMS.
        ports.gmsInUser0 = true;
        check(ctrl.setSlotGmsEnabled(0, 11, true) == AppProfilesController.RESULT_OK, "enable gms ok");
        check(ctrl.listSlots(0).get(0).gmsEnabled && ports.events.contains("installGms:11"), "gms installed");
        check(ctrl.setSlotGmsEnabled(0, 11, true) == AppProfilesController.RESULT_OK, "enable gms idempotent");
        check(ctrl.setSlotGmsEnabled(0, 11, false) == AppProfilesController.RESULT_OK, "disable gms ok");
        check(!ctrl.listSlots(0).get(0).gmsEnabled && ports.events.contains("uninstallGms:11"), "gms uninstalled");
        check(ctrl.setSlotGmsEnabled(0, 99, true) == AppProfilesController.ERROR_NOT_FOUND, "unknown slot returns NOT_FOUND");
    }

    private static void metadataUpdateAndBootReconcile() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        AppProfilesController ctrl = new AppProfilesController(ports);
        AppProfileRecord wa = ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 1, (byte) 2, false, false, false, 1);
        AppProfileRecord renamed = ctrl.updateProfileMetadata(0, wa.profileId, "Office", (byte) 6, (byte) 9);
        check(renamed.label.equals("Office") && renamed.badgeColor == 6 && renamed.badgeIcon == 9, "metadata updated");
        check(ctrl.getProfile(0, "com.whatsapp", 11).label.equals("Office"), "getProfile reflects update");
        check(ctrl.isAppSlotUser(11) && !ctrl.isAppSlotUser(0), "isAppSlotUser check");
        check(ctrl.getActiveSlotUserIds().length == 1 && ctrl.getActiveSlotUserIds()[0] == 11, "active slot ids");

        // Simulate reboot with corrupt persisted bytes and an extra empty non-GMS slot 12.
        ports.persisted = new byte[] { 1, 2, 3 };
        ports.liveSlots.put(12, false);
        ports.slotApps.put(12, new HashSet<>());
        AppProfilesController afterBoot = new AppProfilesController(ports);
        afterBoot.reconcileOnBoot();
        check(afterBoot.listSlots(0).size() == 1 && afterBoot.isAppSlotUser(11), "empty non-gms slot 12 pruned");
        check(!ports.liveSlots.containsKey(12), "slot 12 removed from UserManager");
        check(afterBoot.getProfile(0, "com.whatsapp", 11).label.equals("Profile 2"), "reconstructed fallback label");

        // Duplicate label fails BEFORE creating a new slot.
        FakePorts p2 = new FakePorts();
        p2.user0Installed.add("com.whatsapp");
        AppProfilesController c2 = new AppProfilesController(p2);
        c2.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        p2.events.clear();
        checkThrows(IllegalArgumentException.class,
                () -> c2.createProfile(0, "com.whatsapp", "work", (byte) 0, (byte) 0, false, false, false, 1),
                "duplicate label rejected early");
        check(p2.liveSlots.size() == 1 && p2.events.isEmpty(), "no second slot created on duplicate label");
    }

    private static void startSlotsStartsEverySlotAfterBoot() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        AppProfilesController ctrl = new AppProfilesController(ports);
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        ctrl.createProfile(0, "com.whatsapp", "Second", (byte) 0, (byte) 0, false, false, false, 1);

        AppProfilesController afterBoot = new AppProfilesController(ports);
        ports.events.clear();
        afterBoot.reconcileOnBoot();
        check(ports.events.isEmpty(), "reconcile starts no slot: user 0 is still locked");
        afterBoot.startSlots();
        check(ports.events.equals(java.util.List.of("startSlot:11", "startSlot:12")), "every slot started");

        ports.failSlotStart = true;
        ports.events.clear();
        afterBoot.startSlots();
        check(ports.events.equals(java.util.List.of("startSlot:11", "startSlot:12")),
                "a slot that does not start does not stop the others");
        check(ports.liveSlots.size() == 2, "a slot that does not start is kept");
    }

    /**
     * AP-REV-13: the package manager is waited on inside deleteProfile, which holds the write monitor. Every read
     * (the notification path, the Duress quiescing, Settings) must still answer while that wait lasts.
     */
    private static void readsDoNotWaitForAWrite() throws Exception {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        AppProfilesController ctrl = new AppProfilesController(ports);
        AppProfileRecord wa = ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);

        ports.uninstallEntered = new CountDownLatch(1);
        ports.uninstallRelease = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> delete = pool.submit(() -> ctrl.deleteProfile(0, wa.profileId));
            check(ports.uninstallEntered.await(5, TimeUnit.SECONDS), "delete is inside the package manager wait");
            Future<Boolean> reads = pool.submit(() -> {
                return ctrl.getProfileInternal("com.whatsapp", 11) != null
                        && ctrl.isAppSlotUser(11)
                        && ctrl.getActiveSlotUserIds().length == 1
                        && ctrl.listProfiles(0).size() == 1
                        && ctrl.listProfilesForPackage(0, "com.whatsapp").size() == 1
                        && ctrl.getProfile(0, "com.whatsapp", 11) != null
                        && ctrl.listSlots(0).size() == 1;
            });
            Boolean answered = null;
            try {
                answered = reads.get(2, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                // fall through: the reads waited for the write
            }
            check(answered != null, "reads answer while a delete waits for the package manager");
            check(Boolean.TRUE.equals(answered), "reads show the profile until the delete has finished");
            ports.uninstallRelease.countDown();
            delete.get(5, TimeUnit.SECONDS);
            check(ctrl.listProfiles(0).isEmpty() && !ctrl.isAppSlotUser(11), "delete finished after the release");
        } finally {
            ports.uninstallRelease.countDown();
            pool.shutdownNow();
        }
    }

    /** AP-REV-18: a slot whose packages could not be listed at boot is kept with its profiles, and not removed as empty. */
    private static void bootKeepsASlotThatCouldNotBeListed() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        new AppProfilesController(ports).createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        ports.unlistedSlots.add(11);
        ports.events.clear();
        AppProfilesController afterBoot = new AppProfilesController(ports);
        afterBoot.reconcileOnBoot();
        check(!ports.events.contains("removeSlot:11") && ports.liveSlots.containsKey(11),
                "a slot that could not be listed is not removed at boot");
        check(afterBoot.getProfile(0, "com.whatsapp", 11) != null, "its profile is kept");
    }

    /**
     * AP-AUD-01: a restart between the install and the write of the store leaves a package in a slot that no record names.
     * It gets the initial policies before it is taken in; with a lost store the owner's choices are left alone.
     */
    // AP-AUD-10: a removal broadcast can be handled after the package was added to the slot again, by us or from outside.
    private static void removalHandledAfterReinstall() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        ports.user0Installed.add("org.signal");
        ports.gmsInUser0 = true;
        AppProfilesController ctrl = new AppProfilesController(ports);
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, true, false, false, 1);
        ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, true, false, false, 1);
        ctrl.deleteProfile(0, ctrl.getProfile(0, "com.whatsapp", 11).profileId);
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, true, true, false, 1);
        // AP-AUD-14: two of our own uninstalls can wait for their broadcast
        ctrl.deleteProfile(0, ctrl.getProfile(0, "com.whatsapp", 11).profileId);
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, true, true, false, 1);

        ports.events.clear();
        check(!ctrl.onPackageRemovedFromSlot(11, "com.whatsapp"), "the late broadcast of our uninstall changes nothing");
        check(!ctrl.onPackageRemovedFromSlot(11, "com.whatsapp"), "and so does the second one");
        check(ports.events.isEmpty(), "and our new installation keeps the choices it was made with");

        check(!ctrl.onPackageRemovedFromSlot(11, "com.whatsapp"), "a reinstall from outside keeps the profile");
        check(ports.events.contains("storage:com.whatsapp@11:false") && ports.events.contains("contacts:com.whatsapp@11"),
                "and is closed again");
        int dropped = ports.events.indexOf("removeCompartments:com.whatsapp@11");
        check(dropped >= 0 && dropped < ports.events.indexOf("enabled:com.whatsapp@11:true"),
                "without the level of the installation that was removed");

        ports.failCompartmentsRemoval = true;
        ports.events.clear();
        check(ctrl.onPackageRemovedFromSlot(11, "org.signal"), "a level that cannot be dropped leaves the app out");
        check(ports.events.contains("enabled:org.signal@11:false")
                && !ports.events.contains("enabled:org.signal@11:true"), "disabled");
        ports.failCompartmentsRemoval = false;
        ctrl.createProfile(0, "org.signal", "Other", (byte) 0, (byte) 0, true, false, false, 1);

        ports.failStoragePolicy = true;
        ports.events.clear();
        check(ctrl.onPackageRemovedFromSlot(11, "com.whatsapp"), "one that cannot be closed is left out");
        check(ports.events.contains("enabled:com.whatsapp@11:false"), "and is disabled");
        check(ctrl.getProfile(0, "com.whatsapp", 11) == null, "until a restart closes it");
        ports.failStoragePolicy = false;

        ports.slotApps.get(11).remove("org.signal");
        check(ctrl.onPackageRemovedFromSlot(11, "org.signal"), "a removal that happened is synced");
        check(ports.events.contains("removeCompartments:org.signal@11"), "with its compartments entry");
    }

    private static void bootClosesAPackageThatCreationLeftOpen() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        AppProfilesController ctrl = new AppProfilesController(ports);
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, true, false, 1);
        ports.slotApps.get(11).add("org.signal");

        ports.events.clear();
        ports.failContactsPolicy = true;
        AppProfilesController afterBoot = new AppProfilesController(ports);
        afterBoot.reconcileOnBoot();
        check(afterBoot.getProfile(0, "org.signal", 11) == null, "a package without its policies is not taken in");
        check(ports.events.contains("enabled:org.signal@11:false"), "and cannot run meanwhile");
        check(!ports.events.contains("removeSlot:11"), "its slot stays");

        ports.events.clear();
        ports.failContactsPolicy = false;
        ports.failEnable = true;
        afterBoot = new AppProfilesController(ports);
        afterBoot.reconcileOnBoot();
        check(afterBoot.getProfile(0, "org.signal", 11) == null, "a package that stays disabled is tried again");

        ports.events.clear();
        ports.failEnable = false;
        afterBoot = new AppProfilesController(ports);
        afterBoot.reconcileOnBoot();
        check(ports.events.contains("storage:org.signal@11:false"), "the taken in package gets closed storage");
        check(ports.events.contains("contacts:org.signal@11"), "and no contacts");
        check(!ports.events.toString().contains("com.whatsapp"), "a recorded profile is left as the owner set it");
        check(!ports.events.toString().contains("removeCompartments"), "and the entry of this installation stays");
        check(afterBoot.getProfile(0, "org.signal", 11) != null, "and is then taken in");
        check(ports.events.contains("enabled:org.signal@11:true"), "and runs again");

        ports.events.clear();
        ports.persisted = new byte[] { 1, 2, 3 };
        new AppProfilesController(ports).reconcileOnBoot();
        check(ports.events.isEmpty(), "a lost store changes no policy");
    }

    /** Slot 11 with a profile of com.whatsapp, and org.signal installed there but left out: it could not be closed. */
    private static AppProfilesController leftOutPackage(FakePorts ports) {
        ports.user0Installed.add("com.whatsapp");
        ports.user0Installed.add("org.signal");
        new AppProfilesController(ports).createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, true,
                false, 1);
        ports.slotApps.get(11).add("org.signal");
        ports.failContactsPolicy = true;
        AppProfilesController ctrl = new AppProfilesController(ports);
        ctrl.reconcileOnBoot();
        ports.failContactsPolicy = false;
        ports.events.clear();
        return ctrl;
    }

    // AP-AUD-17: a left-out package is disabled; the profile made for it must run.
    private static void aProfileForALeftOutPackageStartsIt() {
        FakePorts ports = new FakePorts();
        leftOutPackage(ports).createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        check(ports.events.contains("enabled:org.signal@11:true"), "a profile made for a left-out package starts it");
    }

    // AP-AUD-18: removing the slot user of a left-out package would erase its data.
    private static void aSlotWithALeftOutPackageIsKept() {
        FakePorts ports = new FakePorts();
        AppProfilesController ctrl = leftOutPackage(ports);
        ctrl.deleteProfile(0, ctrl.getProfile(0, "com.whatsapp", 11).profileId);
        check(!ports.events.contains("removeSlot:11"), "a delete keeps a slot that holds a left-out package");

        ports = new FakePorts();
        ctrl = leftOutPackage(ports);
        ports.slotApps.get(11).remove("com.whatsapp");
        ctrl.onPackageRemovedFromSlot(11, "com.whatsapp");
        check(!ports.events.contains("removeSlot:11"), "and so does a removal from outside");

        ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        ctrl = new AppProfilesController(ports);
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, true, false, 1);
        ports.unlistedSlots.add(11);
        ctrl.deleteProfile(0, ctrl.getProfile(0, "com.whatsapp", 11).profileId);
        check(!ports.events.contains("removeSlot:11"), "a slot that cannot be listed is not removed either");
        new AppProfilesController(ports).reconcileOnBoot();
        check(!ports.events.contains("removeSlot:11"), "and not at the next boot, when no profile names it");
        ports.unlistedSlots.clear();
        new AppProfilesController(ports).reconcileOnBoot();
        check(ports.events.contains("removeSlot:11"), "one that is listed and empty is");
    }

    // AP-AUD-24: a creation that fails takes back its own installation, never one that was there with its data.
    private static void aFailedCreationKeepsAnAppThatWasThere() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        ports.user0Installed.add("org.signal");
        AppProfilesController ctrl = new AppProfilesController(ports);
        ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        ports.slotApps.get(11).add("org.signal");
        ports.failStoragePolicy = true;
        ports.events.clear();
        checkThrows(IllegalStateException.class,
                () -> ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                "a creation for an app that is in the slot already can fail");
        check(!ports.events.contains("uninstall:org.signal@11"), "it does not erase the data of that app");
        check(ports.events.contains("enabled:org.signal@11:false"), "but the app cannot run without its policies");

        ports.slotApps.get(11).remove("org.signal");
        ports.failUninstall = true;
        ports.events.clear();
        checkThrows(IllegalStateException.class,
                () -> ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                "a creation can fail with an uninstall that fails too");
        check(ports.events.contains("enabled:org.signal@11:false"), "what stays installed cannot run either");
        ports.failStoragePolicy = false;
        ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        check(ports.events.contains("enabled:org.signal@11:true"), "until a profile is made for it");
    }

    // AP-AUD-25: what is already so on the device is taken over when the store cannot be written.
    private static void theDeviceIsFollowedWithoutAWrite() {
        FakePorts ports = new FakePorts();
        ports.user0Installed.add("com.whatsapp");
        ports.user0Installed.add("org.signal");
        new AppProfilesController(ports).createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        ports.failPersist = true;
        AppProfilesController ctrl = new AppProfilesController(ports);
        try {
            ctrl.reconcileOnBoot();
        } catch (IllegalStateException e) {
            // the check below says what is missing
        }
        AppProfileRecord wa = ctrl.getProfile(0, "com.whatsapp", 11);
        check(wa != null && wa.label.equals("Work"), "a boot that cannot write knows the profiles");

        ports.failPersist = false;
        ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1);
        check(AppProfilesStore.decode(ports.persisted).profileFor("com.whatsapp", 11).label.equals("Work"),
                "so the next write does not lose them");

        ports.failPersist = true;
        ctrl.deleteProfile(0, wa.profileId);
        check(ctrl.getProfile(0, "com.whatsapp", 11) == null, "a deleted profile is gone");
        ctrl.deleteProfile(0, ctrl.getProfile(0, "org.signal", 11).profileId);
        check(!ctrl.isAppSlotUser(11), "and so is its slot");
        ports.failPersist = false;
        check(ctrl.createProfile(0, "com.whatsapp", "New", (byte) 0, (byte) 0, false, false, false, 1).slotUserId == 12,
                "and no profile is made in a slot that is gone");
    }

    public static void main(String[] args) throws Exception {
        theDeviceIsFollowedWithoutAWrite();
        aFailedCreationKeepsAnAppThatWasThere();
        aSlotWithALeftOutPackageIsKept();
        aProfileForALeftOutPackageStartsIt();
        bootClosesAPackageThatCreationLeftOpen();
        removalHandledAfterReinstall();
        bootKeepsASlotThatCouldNotBeListed();
        readsDoNotWaitForAWrite();
        startSlotsStartsEverySlotAfterBoot();
        rejectsNonSystemCaller();
        rejectsPlatformSignedAndUninstalledPackage();
        rollsBackSlotWhenInstallFails();
        removesEmptySlotOnLastProfileDelete();
        setSlotGmsEnabledFailsWhenUser0LacksGms();
        metadataUpdateAndBootReconcile();
        auditFixesCoreBehavior();
        System.out.println("AppProfilesControllerTest: " + passed + " checks passed");
    }

    private static void auditFixesCoreBehavior() {
        // AP-08: rejects non-platform-signed system and Sandboxed Google Play packages.
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.android.vending");
            ports.systemOrGms.add("com.android.vending");
            AppProfilesController ctrl = new AppProfilesController(ports);
            checkThrows(IllegalArgumentException.class,
                    () -> ctrl.createProfile(0, "com.android.vending", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                    "rejects system/GMS package");
            check(ports.liveSlots.isEmpty(), "no slot created for system/GMS package");
        }

        // AP-10: rollback on policy failure (new slot and reused slot) and on persist failure.
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.whatsapp");
            ports.failStoragePolicy = true;
            AppProfilesController ctrl = new AppProfilesController(ports);
            checkThrows(IllegalStateException.class,
                    () -> ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                    "storage policy failure propagates");
            check(ports.events.contains("removeCompartments:com.whatsapp@11"), "rollback clears compartments");
            check(ports.events.contains("uninstall:com.whatsapp@11"), "rollback uninstalls package");
            check(ports.events.contains("removeSlot:11"), "rollback removes newly created slot");
            check(ctrl.listProfiles(0).isEmpty() && ctrl.listSlots(0).isEmpty(), "store unchanged on policy rollback");
        }
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.whatsapp");
            ports.user0Installed.add("org.signal");
            AppProfilesController ctrl = new AppProfilesController(ports);
            ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            ports.failPersist = true;
            checkThrows(IllegalStateException.class,
                    () -> ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1),
                    "persist failure propagates on reused slot");
            check(ports.events.contains("uninstall:org.signal@11"), "reused slot rollback uninstalls failed pkg");
            check(!ports.events.contains("removeSlot:11"), "reused slot NOT removed on rollback");
            check(ctrl.listProfiles(0).size() == 1, "mStore unchanged when persist fails");

            // updateProfileMetadata and setSlotGmsEnabled also leave mStore intact if persist fails.
            long waId = ctrl.listProfiles(0).get(0).profileId;
            checkThrows(IllegalStateException.class,
                    () -> ctrl.updateProfileMetadata(0, waId, "Office", (byte) 1, (byte) 1),
                    "updateProfileMetadata persist failure propagates");
            check(ctrl.getProfile(0, "com.whatsapp", 11).label.equals("Work"), "label unchanged on persist failure");

            ports.gmsInUser0 = true;
            check(ctrl.setSlotGmsEnabled(0, 11, true) == AppProfilesController.RESULT_OK
                    && ctrl.listSlots(0).get(0).gmsEnabled, "a slot that has Google Play is known as one");
        }

        // AP-10: MAX_PROFILES checked upfront before creating/reusing any slot.
        {
            FakePorts ports = new FakePorts();
            AppProfilesController ctrl = new AppProfilesController(ports);
            for (int i = 0; i < AppProfilesStore.MAX_PROFILES; i++) {
                String pkg = "com.app" + i + ".pkg";
                ports.user0Installed.add(pkg);
                ctrl.createProfile(0, pkg, "Work", (byte) 0, (byte) 0, false, false, false, 1);
            }
            ports.user0Installed.add("com.overflow.pkg");
            ports.events.clear();
            ServiceException ex = null;
            try {
                ctrl.createProfile(0, "com.overflow.pkg", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            } catch (ServiceException e) {
                ex = e;
            }
            check(ex != null && ex.errorCode == AppProfilesController.ERROR_PROFILES_FULL, "MAX_PROFILES error code");
            check(ports.events.isEmpty(), "no install/slot side effects when MAX_PROFILES reached");
        }

        // AP-10: setSlotGmsEnabled(false) returns error and keeps gmsEnabled=true when uninstallGmsFromSlot fails.
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.whatsapp");
            ports.gmsInUser0 = true;
            AppProfilesController ctrl = new AppProfilesController(ports);
            ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, true, false, false, 1);
            ports.failGmsUninstall = true;
            int rc = ctrl.setSlotGmsEnabled(0, 11, false);
            check(rc == AppProfilesController.ERROR_GMS_UNINSTALL_FAILED, "gms uninstall fail returns error");
            check(ctrl.listSlots(0).get(0).gmsEnabled, "gmsEnabled stays true when uninstall fails");
        }

        // AP-07: deleteProfile checks uninstallPackageFromSlot and stopAndRemoveSlotUser; onPackageRemovedFromSlot syncs.
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.whatsapp");
            AppProfilesController ctrl = new AppProfilesController(ports);
            AppProfileRecord wa = ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            ports.failUninstall = true;
            ServiceException ex = null;
            try {
                ctrl.deleteProfile(0, wa.profileId);
            } catch (ServiceException e) {
                ex = e;
            }
            check(ex != null && ex.errorCode == AppProfilesController.ERROR_UNINSTALL_FAILED, "delete fail error code");
            check(ctrl.listProfiles(0).size() == 1 && ctrl.isAppSlotUser(11), "profile kept when uninstall fails");

            ports.failUninstall = false;
            ports.failSlotRemove = true;
            ctrl.deleteProfile(0, wa.profileId);
            check(ctrl.listProfiles(0).isEmpty(), "profile removed after uninstall succeeds");
            check(ctrl.isAppSlotUser(11), "slot kept in store when stopAndRemoveSlotUser fails");
        }
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.whatsapp");
            ports.user0Installed.add("org.signal");
            AppProfilesController ctrl = new AppProfilesController(ports);
            ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            check(!ctrl.onPackageRemovedFromSlot(11, "com.unknown.pkg"), "unknown pkg returns false");
            check(!ctrl.onPackageRemovedFromSlot(0, "com.whatsapp"), "slot 0 returns false");
            ports.slotApps.get(11).remove("com.whatsapp");
            check(ctrl.onPackageRemovedFromSlot(11, "com.whatsapp"), "external uninstall synced");
            check(ports.events.contains("removeCompartments:com.whatsapp@11"), "external uninstall clears compartments");
            check(ctrl.isAppSlotUser(11) && ctrl.listProfiles(0).size() == 1, "slot stays alive with remaining app");
            ports.slotApps.get(11).remove("org.signal");
            check(ctrl.onPackageRemovedFromSlot(11, "org.signal"), "last external uninstall removes slot");
            check(!ctrl.isAppSlotUser(11) && ctrl.listProfiles(0).isEmpty(), "empty slot removed on external uninstall");
        }

        // AP-18: REUSE slot calls startAndUnlockSlotUser before install; failure does not remove reused slot.
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.whatsapp");
            ports.user0Installed.add("org.signal");
            AppProfilesController ctrl = new AppProfilesController(ports);
            ctrl.createProfile(0, "com.whatsapp", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            ports.events.clear();
            ctrl.createProfile(0, "org.signal", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            check(ports.events.indexOf("startSlot:11") >= 0
                    && ports.events.indexOf("startSlot:11") < ports.events.indexOf("install:org.signal@11"),
                    "REUSE starts slot before install");

            ports.user0Installed.add("org.telegram.messenger");
            ports.failSlotStart = true;
            ports.events.clear();
            ServiceException ex = null;
            try {
                ctrl.createProfile(0, "org.telegram.messenger", "Work", (byte) 0, (byte) 0, false, false, false, 1);
            } catch (ServiceException e) {
                ex = e;
            }
            check(ex != null && ex.errorCode == AppProfilesController.ERROR_SLOT_CREATE_FAILED, "REUSE start fail code");
            check(!ports.events.contains("removeSlot:11"), "REUSE start fail does not remove slot");
        }

        // AP-23: unique monotonic slot names after deleting an earlier slot.
        {
            FakePorts ports = new FakePorts();
            ports.user0Installed.add("com.whatsapp");
            AppProfilesController ctrl = new AppProfilesController(ports);
            AppProfileRecord p1 = ctrl.createProfile(0, "com.whatsapp", "One", (byte) 0, (byte) 0, false, false, false, 1);
            ctrl.createProfile(0, "com.whatsapp", "Two", (byte) 0, (byte) 0, false, false, false, 1);
            ctrl.deleteProfile(0, p1.profileId);
            ctrl.createProfile(0, "com.whatsapp", "Three", (byte) 0, (byte) 0, false, false, false, 1);
            check(ports.createdSlotNames.equals(java.util.List.of("App Slot 1", "App Slot 2", "App Slot 3")),
                    "slot names are unique after deletion: " + ports.createdSlotNames);
        }
    }
}
