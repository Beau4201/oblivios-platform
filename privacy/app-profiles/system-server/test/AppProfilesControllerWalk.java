// SPDX-License-Identifier: Apache-2.0
package com.android.server.appprofiles;

import com.android.server.appprofiles.AppProfilesController.Ports;
import com.android.server.appprofiles.AppProfilesStore.AppProfileRecord;

import org.oblivios.test.StateWalk;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.CRC32C;

/**
 * Random walks over {@link AppProfilesController} (ADR-524): profiles made and deleted, apps installed and removed inside
 * a slot by someone else, broadcasts that come late, restarts, crashes and each port failing once, in any order.
 *
 * The world knows which installation is which, whose data it holds, what was given to it and what the owner chose. The
 * controller is only asked for what it shows to its callers.
 */
public final class AppProfilesControllerWalk {
    private static final String A = "com.whatsapp";
    private static final String B = "org.signal";

    enum Op {
        CREATE_A, CREATE_B, DELETE_FIRST, DELETE_LAST, OWNER_CHOOSES,
        INSTALL_INSIDE, REMOVE_INSIDE, REMOVE_KEEPING_DATA, REINSTALL_INSIDE, BROADCAST, COMPARTMENTS_BROADCAST,
        RESTART, CRASH, PM_WRITES, STORE_LOST, FROM_OLD_BUILD,
        CRASH_AT_2, CRASH_AT_4, CRASH_AT_5, CRASH_AT_6, CRASH_AT_7,
        FAIL_INSTALL, FAIL_STORAGE, FAIL_CONTACTS, FAIL_COMPARTMENTS, FAIL_DROP, FAIL_ENABLE, FAIL_NOTE, FAIL_UNINSTALL,
        FAIL_PERSIST, FAIL_LIST, FAIL_READ, FAIL_SLOT_REMOVE
    }

    /** system_server dies: no catch of the controller sees it. */
    private static final class Died extends Error {
        private static final long serialVersionUID = 1L;
    }

    /** One installation of a package in a slot, with its data. */
    private static final class App {
        final long id;
        final boolean ours;
        boolean enabled = true;
        boolean storage;
        boolean contacts;
        boolean noted;
        boolean chosen;
        /** The storage is open, and the owner was told that it is: a creation that succeeded asked for it. */
        boolean shared;
        boolean sharedAsked;
        /** Without the mark that the first boot after an old build had to give it: that failed, or is not on disk yet. */
        boolean markNotWritten;

        App(long id, boolean ours) {
            this.id = id;
            this.ours = ours;
        }

        App(App o) {
            this(o.id, o.ours);
            enabled = o.enabled;
            storage = o.storage;
            contacts = o.contacts;
            noted = o.noted;
            chosen = o.chosen;
            shared = o.shared;
            sharedAsked = o.sharedAsked;
            markNotWritten = o.markNotWritten;
        }
    }

    private static final class World implements StateWalk.World<Op>, Ports {
        private final TreeMap<Integer, Boolean> mSlots = new TreeMap<>();
        private TreeMap<String, App> mApps = new TreeMap<>();
        /** What the package manager has on disk: an install is written at once, the rest up to ten seconds later. */
        private TreeMap<String, App> mAppsOnDisk = new TreeMap<>();
        /** The data folder of a package and slot, as the installation that began it; an uninstall can leave it. */
        private final Map<String, Long> mData = new HashMap<>();
        /** The Compartments entry of a package and slot, as the installation it was set for. */
        private final Map<String, Long> mEntries = new HashMap<>();
        private final Map<Long, String> mLabels = new HashMap<>();
        private final Deque<String> mRemovals = new ArrayDeque<>();
        private final Deque<String> mCompartmentsRemovals = new ArrayDeque<>();
        private final EnumSet<Op> mArmed = EnumSet.noneOf(Op.class);
        /** Keys whose handling failed because a port did; the next start makes them right. */
        private final Set<String> mExcused = new HashSet<>();
        private final Set<Integer> mExcusedSlots = new HashSet<>();
        private byte[] mStored;
        private AppProfilesController mController = new AppProfilesController(this);
        private int mNextSlot = 11;
        private long mNextId = 100;
        private long mNextApp = 1;
        private int mLabel;
        private int mCrashIn;
        private boolean mFailed;
        /** The profile that the owner asked to delete, and the installations this event made itself. */
        private String mMayErase;
        private long mNewFrom = Long.MAX_VALUE;
        /** The package that the owner makes a profile for now: its policies are a new choice. */
        private String mCreating;
        private String mBroken;

        World() {
            // a phone has started before anybody makes a profile, so a store is there
            mController.reconcileOnBoot();
        }

        private static String key(String pkg, int slot) {
            return pkg + "@" + slot;
        }

        private static int slotOf(String key) {
            return Integer.parseInt(key.substring(key.indexOf('@') + 1));
        }

        private boolean fails(Op op) {
            boolean f = mArmed.remove(op);
            mFailed |= f;
            return f;
        }

        private void throwIf(Op op) {
            if (fails(op)) {
                throw new IllegalStateException(op.name());
            }
        }

        /** Every call that changes something is a place to die. */
        private void change() {
            if (mCrashIn > 0 && --mCrashIn == 0) {
                throw new Died();
            }
        }

        private void broken(String what) {
            if (mBroken == null) {
                mBroken = what;
            }
        }

        private static TreeMap<String, App> copy(TreeMap<String, App> apps) {
            TreeMap<String, App> out = new TreeMap<>();
            apps.forEach((k, v) -> out.put(k, new App(v)));
            return out;
        }

        // ------------------------------------------------------------ events

        @Override
        public boolean step(Op op) {
            mFailed = false;
            mMayErase = null;
            mNewFrom = Long.MAX_VALUE;
            mCreating = null;
            try {
                boolean done = act(op);
                if (mFailed) {
                    // a slot that a failed creation could not remove is in no list; a start decides about it (Google Play)
                    mSlots.keySet().stream().filter(s -> isEmpty(s) || !mController.isAppSlotUser(s))
                            .forEach(mExcusedSlots::add);
                }
                return done;
            } catch (Died e) {
                start(false);
                return true;
            }
        }

        private boolean isEmpty(int slot) {
            return mApps.keySet().stream().noneMatch(k -> slotOf(k) == slot);
        }

        private boolean act(Op op) {
            switch (op) {
                case CREATE_A: return create(A);
                case CREATE_B: return create(B);
                case DELETE_FIRST: return delete(0);
                case DELETE_LAST: return delete(Integer.MAX_VALUE);
                case OWNER_CHOOSES: {
                    for (AppProfileRecord r : mController.listProfiles(0)) {
                        App a = mApps.get(key(r.packageName, r.slotUserId));
                        if (a != null && !a.chosen && a.enabled && a.storage && a.contacts) {
                            a.chosen = true;
                            return true;
                        }
                    }
                    return false;
                }
                case INSTALL_INSIDE: {
                    for (int slot : mSlots.keySet()) {
                        if (!mApps.containsKey(key(B, slot))) {
                            install(key(B, slot), false);
                            return true;
                        }
                    }
                    return false;
                }
                case REMOVE_INSIDE:
                case REMOVE_KEEPING_DATA:
                case REINSTALL_INSIDE: {
                    if (mApps.isEmpty()) {
                        return false;
                    }
                    String key = mApps.firstKey();
                    remove(key, op == Op.REMOVE_KEEPING_DATA);
                    if (op == Op.REINSTALL_INSIDE) {
                        install(key, false);
                    }
                    return true;
                }
                case BROADCAST: {
                    String key = mRemovals.poll();
                    if (key == null) {
                        return false;
                    }
                    int slot = slotOf(key);
                    if (mSlots.containsKey(slot)) {
                        try {
                            mController.onPackageRemovedFromSlot(slot, key.substring(0, key.indexOf('@')));
                        } catch (RuntimeException e) {
                            // only what cannot be read may wait; anything else leaves a profile whose app is gone
                            if (Op.FAIL_READ.name().equals(e.getMessage())) {
                                mExcused.add(key);
                                mExcusedSlots.add(slot);
                            }
                        }
                    }
                    return true;
                }
                case COMPARTMENTS_BROADCAST: {
                    String key = mCompartmentsRemovals.poll();
                    if (key != null && !mApps.containsKey(key)) {
                        mEntries.remove(key);
                    }
                    return key != null;
                }
                case RESTART:
                    start(true);
                    return true;
                case CRASH:
                    start(false);
                    return true;
                case PM_WRITES:
                    mAppsOnDisk = copy(mApps);
                    return true;
                case STORE_LOST:
                    if (mStored == null) {
                        return false;
                    }
                    mStored = new byte[] {1, 2, 3};
                    mLabels.clear();
                    start(true);
                    return true;
                case FROM_OLD_BUILD: {
                    // The build before the mark: its store, its apps without a mark. It gave a profile both scopes or none,
                    // and switched no app off.
                    if (mStored == null || mStored.length < 17
                            || mApps.values().stream().anyMatch(a -> !a.enabled || a.storage != a.contacts)) {
                        return false;
                    }
                    AppProfilesStore old = AppProfilesStore.decode(mStored);
                    mApps.forEach((k, a) -> {
                        a.noted = false;
                        // what the old build could not write is lost with it
                        a.chosen &= old.profileFor(k.substring(0, k.indexOf('@')), slotOf(k)) != null;
                    });
                    mStored[4] = 1;
                    CRC32C crc = new CRC32C();
                    crc.update(mStored, 0, mStored.length - 4);
                    ByteBuffer.wrap(mStored).putInt(mStored.length - 4, (int) crc.getValue());
                    start(true);
                    mAppsOnDisk.values().forEach(a -> a.markNotWritten = true);
                    if (mFailed) {
                        mApps.values().forEach(a -> a.markNotWritten = !a.noted);
                    }
                    return true;
                }
                case CRASH_AT_2: return crashIn(2);
                case CRASH_AT_4: return crashIn(4);
                case CRASH_AT_5: return crashIn(5);
                case CRASH_AT_6: return crashIn(6);
                case CRASH_AT_7: return crashIn(7);
                default:
                    return mArmed.add(op);
            }
        }

        private boolean crashIn(int calls) {
            if (mCrashIn > 0) {
                return false;
            }
            mCrashIn = calls;
            return true;
        }

        private boolean create(String pkg) {
            mNewFrom = mNextApp;
            mCreating = pkg;
            boolean shared = mLabel % 2 == 1;
            String label = "Name " + mLabel++;
            AppProfileRecord r;
            try {
                r = mController.createProfile(0, pkg, label, (byte) 0, (byte) 0, false, shared, false, 1);
            } catch (RuntimeException e) {
                return true;
            }
            App a = mApps.get(key(pkg, r.slotUserId));
            if (a == null || !a.enabled) {
                broken("the app of a new profile does not start");
            } else if (a.id >= mNewFrom && mData.get(key(pkg, r.slotUserId)) != a.id) {
                broken("a new profile starts with the data of an earlier one");
            } else {
                mLabels.put(a.id, label);
                a.sharedAsked = shared;
            }
            return true;
        }

        private boolean delete(int at) {
            List<AppProfileRecord> all = mController.listProfiles(0);
            if (all.isEmpty()) {
                return false;
            }
            AppProfileRecord r = all.get(Math.min(at, all.size() - 1));
            mMayErase = key(r.packageName, r.slotUserId);
            boolean wasThere = mApps.containsKey(mMayErase);
            try {
                mController.deleteProfile(0, r.profileId);
            } catch (RuntimeException e) {
                // the owner is told that it failed, so it is judged below
            }
            if (wasThere && !mApps.containsKey(mMayErase)
                    && mController.listProfiles(0).stream().anyMatch(p -> p.profileId == r.profileId)) {
                broken("a deleted profile stays in the list");
            }
            return true;
        }

        /** A new system_server; after a crash the package manager has only what it had written. */
        private void start(boolean clean) {
            for (;;) {
                if (clean) {
                    mAppsOnDisk = copy(mApps);
                } else {
                    TreeMap<String, App> before = mApps;
                    mApps = copy(mAppsOnDisk);
                    mApps.keySet().removeIf(k -> !mSlots.containsKey(slotOf(k)));
                    // a removal that was not written comes back, without the data, the name and the choices of the owner
                    mApps.forEach((k, a) -> {
                        if (!before.containsKey(k)) {
                            a.chosen = false;
                            mLabels.remove(a.id);
                            mData.putIfAbsent(k, a.id);
                        }
                    });
                }
                mRemovals.clear();
                mCompartmentsRemovals.clear();
                mEntries.keySet().removeIf(k -> !mApps.containsKey(k));
                mExcused.clear();
                mExcusedSlots.clear();
                mFailed = false;
                mMayErase = null;
                mNewFrom = Long.MAX_VALUE;
                mCreating = null;
                mController = new AppProfilesController(this);
                try {
                    mController.reconcileOnBoot();
                } catch (Died e) {
                    clean = false;
                    continue;
                } catch (RuntimeException e) {
                    // logged by the service, which goes on
                }
                break;
            }
            if (mFailed) {
                mExcused.addAll(mApps.keySet());
                mController.listProfiles(0).forEach(p -> mExcused.add(key(p.packageName, p.slotUserId)));
                mExcusedSlots.addAll(mSlots.keySet());
                return;
            }
            Set<Integer> used = new HashSet<>();
            for (Map.Entry<String, App> e : mApps.entrySet()) {
                int slot = slotOf(e.getKey());
                used.add(slot);
                if (mController.getProfile(0, e.getKey().substring(0, e.getKey().indexOf('@')), slot) == null) {
                    broken("a start leaves an app without a profile");
                }
                if (!e.getValue().enabled) {
                    broken("a start leaves an app switched off");
                }
            }
            if (!used.containsAll(mSlots.keySet())) {
                broken("a start keeps an empty slot");
            }
        }

        private void install(String key, boolean ours) {
            mApps.put(key, new App(mNextApp++, ours));
            mData.putIfAbsent(key, mApps.get(key).id);
            mAppsOnDisk = copy(mApps);
        }

        private void remove(String key, boolean keepData) {
            mApps.remove(key);
            if (!keepData) {
                mData.remove(key);
            }
            mRemovals.add(key);
            mCompartmentsRemovals.add(key);
        }

        // ------------------------------------------------------------ promises

        @Override
        public String broken() {
            if (mBroken != null) {
                return mBroken;
            }
            Set<String> named = new HashSet<>();
            for (AppProfileRecord r : mController.listProfiles(0)) {
                String key = key(r.packageName, r.slotUserId);
                named.add(key);
                if (mRemovals.contains(key) || mExcused.contains(key)) {
                    continue;
                }
                App a = mApps.get(key);
                if (a == null) {
                    return "a profile stays whose app is gone";
                }
                if (a.enabled && !(a.storage && a.contacts)) {
                    return "the app of a profile runs without its scopes";
                }
                if (a.enabled && a.shared && !a.sharedAsked) {
                    return "an app runs with the files of a creation that failed";
                }
                Long entry = mEntries.get(key);
                if (a.enabled && entry != null && entry != a.id) {
                    return "an app runs with the level of an earlier installation";
                }
                String label = mLabels.get(a.id);
                if (label != null && !label.equals(r.label)) {
                    return "a profile loses its name";
                }
            }
            for (Map.Entry<String, App> e : mApps.entrySet()) {
                App a = e.getValue();
                if (a.ours && a.enabled && !named.contains(e.getKey()) && !mExcused.contains(e.getKey())
                        && !(a.storage && a.contacts)) {
                    return "a creation that failed leaves an app that runs without its scopes";
                }
            }
            for (int slot : mSlots.keySet()) {
                if (isEmpty(slot) && !mExcusedSlots.contains(slot) && mRemovals.stream().noneMatch(k -> slotOf(k) == slot)) {
                    return "a slot stays that holds nothing";
                }
            }
            return null;
        }

        private void erase(String key, String how) {
            App a = mApps.get(key);
            if (a != null && !key.equals(mMayErase) && a.id < mNewFrom) {
                broken(how + " erases an app that nobody asked to delete");
            }
        }

        private App app(String pkg, int slot) {
            App a = mApps.get(key(pkg, slot));
            if (a == null) {
                throw new IllegalStateException("not installed");
            }
            return a;
        }

        // ------------------------------------------------------------ ports

        @Override public boolean isInstalledInUser0(String pkg) { return true; }
        @Override public boolean isPlatformSigned(String pkg) { return false; }
        @Override public boolean isSystemOrGmsPackage(String pkg) { return false; }
        @Override public boolean isGmsInstalledInUser0() { return false; }
        @Override public boolean installGmsInSlot(int slot) { return false; }
        @Override public boolean uninstallGmsFromSlot(int slot) { return false; }
        @Override public boolean startAndUnlockSlotUser(int slot) { return mSlots.containsKey(slot); }
        @Override public void notifyProfilesChanged() { }
        @Override public long nextProfileId() { return mNextId++; }
        @Override public long nowMs() { return 1_000L; }
        @Override public byte[] loadStore() { return mStored; }

        @Override
        public int createAppSlotUser(String name) {
            change();
            int slot = mNextSlot++;
            mSlots.put(slot, false);
            return slot;
        }

        @Override
        public boolean stopAndRemoveSlotUser(int slot) {
            change();
            if (fails(Op.FAIL_SLOT_REMOVE)) {
                return false;
            }
            for (String key : new ArrayList<>(mApps.keySet())) {
                if (slotOf(key) == slot) {
                    erase(key, "the removal of a slot");
                    mApps.remove(key);
                }
            }
            mAppsOnDisk.keySet().removeIf(k -> slotOf(k) == slot);
            mEntries.keySet().removeIf(k -> slotOf(k) == slot);
            mData.keySet().removeIf(k -> slotOf(k) == slot); // kept data goes with its slot (ADR-527)
            mSlots.remove(slot);
            return true;
        }

        @Override
        public boolean installExistingPackageInSlot(String pkg, int slot) {
            change();
            if (fails(Op.FAIL_INSTALL)) {
                return false;
            }
            if (!mApps.containsKey(key(pkg, slot))) {
                install(key(pkg, slot), true);
            }
            return true;
        }

        @Override
        public boolean uninstallPackageFromSlot(String pkg, int slot) {
            if (!mApps.containsKey(key(pkg, slot)) && !mData.containsKey(key(pkg, slot))) {
                return true;
            }
            change();
            if (fails(Op.FAIL_UNINSTALL)) {
                return false;
            }
            erase(key(pkg, slot), "an uninstall");
            remove(key(pkg, slot), false);
            return true;
        }

        @Override
        public void applyInitialStoragePolicy(String pkg, int slot, boolean sharedFiles) {
            change();
            throwIf(Op.FAIL_STORAGE);
            App a = app(pkg, slot);
            // ADR-531 accepts this after an old build, when the mark cannot be set or a crash comes before it is on disk
            if (a.chosen && !pkg.equals(mCreating) && !mFailed && !a.markNotWritten) {
                broken("what the owner chose for a profile is reset");
            }
            a.chosen = false;
            a.storage = true;
            a.shared = sharedFiles;
        }

        @Override
        public void applyInitialContactsPolicy(String pkg, int slot) {
            change();
            throwIf(Op.FAIL_CONTACTS);
            app(pkg, slot).contacts = true;
        }

        @Override
        public void applyInitialCompartmentsPolicy(String pkg, int slot, int level) {
            change();
            throwIf(Op.FAIL_COMPARTMENTS);
            app(pkg, slot);
            // Compartments keeps the place of an entry that is there (PolicyStore.withProfile)
            mEntries.putIfAbsent(key(pkg, slot), mApps.get(key(pkg, slot)).id);
        }

        @Override
        public void removeCompartmentsPolicy(String pkg, int slot) {
            change();
            throwIf(Op.FAIL_DROP);
            mEntries.remove(key(pkg, slot));
        }

        @Override
        public void setPackageEnabledInSlot(String pkg, int slot, boolean enabled) {
            change();
            if (enabled) {
                throwIf(Op.FAIL_ENABLE);
            }
            app(pkg, slot).enabled = enabled;
        }

        @Override
        public boolean isPackageInstalledInSlot(String pkg, int slot) {
            throwIf(Op.FAIL_READ);
            return mApps.containsKey(key(pkg, slot));
        }

        // No @Override on the next four: the walk also runs on the controller of before them.
        public boolean hasInitialPolicies(String pkg, int slot) {
            throwIf(Op.FAIL_READ);
            App a = mApps.get(key(pkg, slot));
            return a != null && a.noted;
        }

        public void noteInitialPolicies(String pkg, int slot) {
            change();
            throwIf(Op.FAIL_NOTE);
            app(pkg, slot).noted = true; // on disk with the scopes at the next PM_WRITES, so a crash can lose both
            app(pkg, slot).markNotWritten = false;
        }

        public boolean hasPoliciesOfEarlierBuild(String pkg, int slot) {
            throwIf(Op.FAIL_READ);
            App a = app(pkg, slot);
            return a.enabled && (a.storage && !a.shared || a.contacts);
        }

        public void forgetInitialPolicies(String pkg, int slot) {
            change();
            throwIf(Op.FAIL_NOTE);
            App a = app(pkg, slot);
            if (a.chosen && !pkg.equals(mCreating)) {
                broken("what the owner chose for a profile is reset");
            }
            a.chosen = false; // the owner asks for a new profile, which replaces what was chosen for one that is lost
            a.noted = false;
        }

        @Override
        public void persistStore(byte[] encoded) {
            change();
            throwIf(Op.FAIL_PERSIST);
            mStored = encoded.clone();
        }

        @Override
        public Map<Integer, Boolean> listLiveSlotsGms() {
            return new LinkedHashMap<>(mSlots);
        }

        @Override
        public Map<Integer, Set<String>> listInstalledThirdPartyBySlot() {
            Map<Integer, Set<String>> out = new LinkedHashMap<>();
            mSlots.keySet().forEach(s -> out.put(s, new HashSet<>()));
            mApps.keySet().forEach(k -> out.get(slotOf(k)).add(k.substring(0, k.indexOf('@'))));
            if (!out.isEmpty() && fails(Op.FAIL_LIST)) {
                out.remove(mSlots.firstKey());
            }
            return out;
        }
    }

    public static void main(String[] args) {
        int walks = args.length > 0 ? Integer.parseInt(args[0]) : 20_000;
        // the everyday events more often than the failures, or a walk seldom has an app for a failure to hit
        List<Op> events = new ArrayList<>(List.of(Op.values()));
        for (int i = 0; i < 3; i++) {
            events.addAll(List.of(Op.CREATE_A, Op.CREATE_B, Op.INSTALL_INSIDE, Op.OWNER_CHOOSES, Op.BROADCAST, Op.RESTART));
        }
        int problems = StateWalk.run(World::new, events, walks, 14, Map.of());
        if (problems > 0) {
            System.exit(1);
        }
    }
}
