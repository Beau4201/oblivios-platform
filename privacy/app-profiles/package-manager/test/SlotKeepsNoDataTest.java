package com.android.server.pm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.app.ActivityManagerInternal;
import android.app.AppLockInternal;
import android.app.PropertyInvalidatedCache;
import android.content.Context;
import android.content.Intent;
import android.content.pm.IPackageDeleteObserver2;
import android.content.pm.PackageManager;
import android.content.pm.SharedLibraryInfo;
import android.content.pm.UserInfo;
import android.content.pm.VersionedPackage;
import android.os.Handler;
import android.os.Process;
import android.os.UserManager;
import android.util.Pair;

import com.android.internal.pm.parsing.pkg.PackageImpl;
import com.android.server.LocalServices;
import com.android.server.pm.permission.PermissionManagerServiceInternal;
import com.android.server.pm.resolution.ComponentResolver;
import com.android.server.pm.verify.domain.DomainVerificationManagerInternal;
import com.android.server.pm.pkg.ArchiveState;
import com.android.server.utils.WatchedArrayMap;
import com.android.server.wm.ActivityTaskManagerInternal;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

/**
 * AP-AUD-50 (ADR-534): an app slot keeps no data of an app that leaves it, whoever asks for the uninstall and however.
 * DeletePackageHelper, RemovePackageHelper and PackageSetting are the real ones, entered by the call that the uninstall screen,
 * an administrator and "pm uninstall" end in. The test keeps by itself in which users data of the app is on disk.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class, shadows = SlotKeepsNoDataTest.NoCaches.class)
public class SlotKeepsNoDataTest {
    private static final String APP = "org.app";
    private static final int OWNER = 0;
    private static final int SECOND = 10;
    private static final int SPACE = 11;
    private static final int SLOT = 13;
    private static final int OTHER_SLOT = 14;
    private static final int[] USERS = {OWNER, SECOND, SPACE, SLOT, OTHER_SLOT};
    private static final int ALL = PackageManager.DELETE_ALL_USERS;
    private static final int KEEP = PackageManager.DELETE_KEEP_DATA;
    private static final int ARCHIVE = PackageManager.DELETE_ARCHIVE;

    /** The caches of other processes, which the delete invalidates; there are none here. */
    @Implements(PropertyInvalidatedCache.class)
    public static class NoCaches {
        @Implementation
        protected void invalidateCache() {}

        @Implementation
        protected static void invalidateCache(String module, String api) {}
    }

    private static boolean isSlot(int user) {
        return user == SLOT || user == OTHER_SLOT;
    }

    /** One phone with the app. The users of a set are bits, in the order of USERS. */
    private static class Phone {
        final PackageManagerService pm = mock(PackageManagerService.class);
        final Settings settings = mock(Settings.class);
        final Computer computer = mock(Computer.class);
        final UserManagerInternal users = mock(UserManagerInternal.class);
        final PackageImpl code = mock(PackageImpl.class);
        final PackageSetting setting = new PackageSetting(APP, null, new File("/data/app/x"), 0, 0, new UUID(1, 2));
        final WatchedArrayMap<String, com.android.server.pm.pkg.AndroidPackage> packages = new WatchedArrayMap<>();
        /** The users in which data of the app is on disk. */
        final Set<Integer> data = new TreeSet<>();
        /** Every delete that ran, by its user, with the slots that still had data at its start. */
        final List<String> deletes = new ArrayList<>();
        /** The users that are told that the app went, once for each time. */
        final List<Integer> told = new ArrayList<>();
        /** Those of them that are told that the app is archived. */
        final Set<Integer> toldOfArchive = new TreeSet<>();
        final DeletePackageHelper helper;
        /** The package manager no longer has a record of the app. */
        boolean gone;

        Phone(int installed, int leftover, int blocked) {
            LocalServices.removeServiceForTest(AppLockInternal.class);
            LocalServices.addService(AppLockInternal.class, mock(AppLockInternal.class));
            set(pm, "mLock", new PackageManagerTracedLock("mLock"));
            set(pm, "mInstallLock", new PackageManagerTracedLock("mInstallLock"));
            set(pm, "mSettings", settings);
            set(pm, "mPackages", packages);
            set(pm, "mContext", mock(Context.class));
            set(pm, "mAppsFilter", mock(AppsFilterImpl.class));
            set(pm, "mProtectedPackages", mock(ProtectedPackages.class));
            set(pm, "mInstantAppRegistry", mock(InstantAppRegistry.class));
            set(pm, "mPermissionManager", mock(PermissionManagerServiceInternal.class));
            set(pm, "mComponentResolver", mock(ComponentResolver.class));
            set(pm, "mDomainVerificationManager", mock(DomainVerificationManagerInternal.class));
            when(pm.getPackageProperty()).thenReturn(mock(PackageProperty.class));
            final Handler handler = mock(Handler.class);
            when(handler.post(any())).thenAnswer(call -> {
                call.<Runnable>getArgument(0).run();
                return true;
            });
            set(pm, "mHandler", handler);
            final PackageManagerServiceInjector injector = mock(PackageManagerServiceInjector.class);
            set(pm, "mInjector", injector);
            when(injector.getUserManagerInternal()).thenReturn(users);
            when(injector.getBackgroundHandler()).thenReturn(handler);
            when(injector.getLocalService(ActivityTaskManagerInternal.class)).thenReturn(mock(ActivityTaskManagerInternal.class));
            when(injector.getLocalService(ActivityManagerInternal.class)).thenReturn(mock(ActivityManagerInternal.class));
            when(injector.getSharedLibrariesImpl()).thenReturn(mock(SharedLibrariesImpl.class));
            when(injector.getUpdateOwnershipHelper()).thenReturn(mock(UpdateOwnershipHelper.class));
            when(injector.getPermissionManagerServiceInternal()).thenReturn(mock(PermissionManagerServiceInternal.class));

            when(users.getUserIds()).thenReturn(USERS);
            for (int user : USERS) {
                final String type = isSlot(user) ? UserManager.USER_TYPE_PROFILE_APP_SLOT
                        : user == SPACE ? UserManager.USER_TYPE_PROFILE_PRIVATE
                        : user == OWNER ? UserManager.USER_TYPE_FULL_SYSTEM : UserManager.USER_TYPE_FULL_SECONDARY;
                when(users.getUserInfo(user)).thenReturn(new UserInfo(user, "", null, user == OWNER ? UserInfo.FLAG_ADMIN : 0, type));
                when(users.getProfileIds(eq(user), anyBoolean())).thenReturn(new int[] {user});
                when(computer.getBlockUninstallForUser(APP, user)).thenReturn(has(blocked, user));
                setting.setInstalled(has(installed, user), user);
                if (has(installed | leftover, user)) {
                    setting.setCeDataInode(100 + user, user);
                    data.add(user);
                }
            }
            setting.setAppId(10300);
            setting.setPkg(installed == 0 ? null : code);
            when(code.getPackageName()).thenReturn(APP);
            if (installed != 0) packages.put(APP, code);

            when(pm.snapshotComputer()).thenReturn(computer);
            when(computer.resolveInternalPackageName(anyString(), anyLong())).thenReturn(APP);
            // A snapshot does not follow what comes after it.
            when(computer.getPackageStateInternal(APP)).thenAnswer(call -> gone ? null : new PackageSetting(setting, true));
            when(computer.getPackage(APP)).thenAnswer(call -> packages.get(APP));
            when(settings.getKeySetManagerService()).thenReturn(mock(KeySetManagerService.class));
            when(settings.getPackageLPr(APP)).thenAnswer(call -> gone ? null : setting);
            when(settings.removePackageAndAppIdLPw(APP)).thenAnswer(call -> {
                gone = true;
                return true;
            });
            when(pm.freezePackageForDelete(anyString(), anyInt(), anyInt(), anyString(), anyInt())).thenAnswer(call -> {
                final Set<Integer> left = new TreeSet<>(data);
                left.removeIf(user -> !isSlot(user));
                deletes.add(call.getArgument(1) + (left.isEmpty() ? "" : " beside data in " + left));
                return mock(PackageFreezer.class);
            });

            final AppDataHelper disk = mock(AppDataHelper.class);
            doAnswer(call -> {
                final int user = call.getArgument(1);
                data.removeIf(each -> user == android.os.UserHandle.USER_ALL || user == each);
                return null;
            }).when(disk).destroyAppDataLIF(any(), anyInt(), anyInt());
            final BroadcastHelper broadcasts = mock(BroadcastHelper.class);
            doAnswer(call -> {
                final PackageRemovedInfo info = call.getArgument(0);
                for (int user : info.mBroadcastUsers) {
                    told.add(user);
                    if (call.<Boolean>getArgument(4)) toldOfArchive.add(user);
                }
                return null;
            }).when(broadcasts).sendPackageRemovedBroadcasts(any(), any(), anyBoolean(), anyBoolean(), anyBoolean());
            helper = new DeletePackageHelper(pm, new RemovePackageHelper(pm, disk, broadcasts), broadcasts);
        }

        /** The code that the observer gets. */
        int uninstall(int user, int flags) {
            final int[] result = {Integer.MIN_VALUE};
            helper.deletePackageVersionedInternal(new VersionedPackage(APP, PackageManager.VERSION_CODE_HIGHEST),
                    new IPackageDeleteObserver2.Stub() {
                        @Override
                        public void onUserActionRequired(Intent intent) {
                            throw new AssertionError("the delete asks the user");
                        }

                        @Override
                        public void onPackageDeleted(String packageName, int code, String message) {
                            result[0] = code;
                        }
                    }, user, flags, Process.SYSTEM_UID, true);
            return result[0];
        }

        boolean isInstalled(int user) {
            return !gone && setting.getInstalled(user);
        }
    }

    private static boolean has(int set, int user) {
        for (int i = 0; i < USERS.length; i++) {
            if (USERS[i] == user) return (set & (1 << i)) != 0;
        }
        return false;
    }

    private static void set(Object target, String name, Object value) {
        try {
            final Field field = PackageManagerService.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static final int EVERYONE = (1 << USERS.length) - 1;

    /** Uninstalls the app from every phone, that is every set of users that hold it and of users with data that was left. */
    private interface Check {
        void of(Phone phone, int installed, int leftover, int code, String where);
    }

    private static void everyPhone(int user, int flags, int blocked, Check check) {
        for (int installed = 0; installed <= EVERYONE; installed++) {
            for (int leftover : new int[] {0, EVERYONE & ~installed}) {
                if ((installed | leftover) == 0) continue; // There is no such app.
                final Phone phone = new Phone(installed, leftover, blocked);
                final int code = phone.uninstall(user, flags);
                check.of(phone, installed, leftover, code, "user " + user + ", flags " + flags + ", installed "
                        + Integer.toBinaryString(installed) + ", left " + Integer.toBinaryString(leftover)
                        + ", blocked " + Integer.toBinaryString(blocked) + ", deletes " + phone.deletes);
            }
        }
    }

    /** "pm uninstall -k", and an administrator who keeps the data of an uninstall for all users. */
    @Test
    public void uninstallForAllKeepsDataButInASlot() {
        for (int asked : new int[] {OWNER, SLOT}) everyPhone(asked, ALL | KEEP, 0, (phone, installed, leftover, code, where) -> {
            assertEquals("the uninstall fails: " + where, PackageManager.DELETE_SUCCEEDED, code);
            for (int user : USERS) {
                assertFalse("the app stays in user " + user + ": " + where, phone.isInstalled(user));
                assertEquals("data of the app in user " + user + ": " + where,
                        has(installed | leftover, user) && !isSlot(user), phone.data.contains(user));
            }
            assertTrue("data without a record of the app: " + where, phone.data.isEmpty() || !phone.gone);
            // A crash after the delete for the others would leave the data of the slot, with no app to tell of it.
            for (String delete : phone.deletes) {
                assertFalse("the others go before the slots: " + where, delete.startsWith("-1 beside data in"));
            }
            for (int user : USERS) {
                final int times = Collections.frequency(phone.told, user);
                assertTrue("user " + user + " is told " + times + " times: " + where, times <= 1 && (times == 1 || !has(installed, user)));
            }
        });
    }

    /** The package manager did not note that it made the data directory, as after a crash in between. */
    @Test
    public void dataThatIsNotNotedGoesToo() {
        final Phone phone = new Phone(EVERYONE, 0, 0);
        phone.setting.setCeDataInode(0, SLOT);
        assertEquals(PackageManager.DELETE_SUCCEEDED, phone.uninstall(OWNER, ALL | KEEP));
        assertFalse("data stays in a slot: " + phone.data, phone.data.contains(SLOT));
    }

    /** "pm uninstall -k --user": the data of the asked user alone, and only a slot drops it. */
    @Test
    public void uninstallInOneUserKeepsDataButInASlot() {
        for (int asked : USERS) everyPhone(asked, KEEP, 0, (phone, installed, leftover, code, where) -> {
            if (!has(installed, asked)) return; // The shell refuses it, and the screen does not ask it.
            assertEquals("the uninstall fails: " + where, PackageManager.DELETE_SUCCEEDED, code);
            for (int user : USERS) {
                assertEquals("the app in user " + user + ": " + where, has(installed, user) && user != asked, phone.isInstalled(user));
                assertEquals("data of the app in user " + user + ": " + where,
                        has(installed | leftover, user) && !(user == asked && isSlot(user)), phone.data.contains(user));
            }
        });
    }

    /** An administrator of a user can block the uninstall there. The app stays in that user, and so does its data, also in a slot. */
    @Test
    public void blockedUserKeepsAppAndData() {
        for (int blocked = 1; blocked <= EVERYONE; blocked++) {
            final int blocks = blocked;
            everyPhone(OWNER, ALL | KEEP, blocked, (phone, installed, leftover, code, where) -> {
                assertEquals("the block is not told: " + where, PackageManager.DELETE_FAILED_OWNER_BLOCKED, code);
                for (int user : USERS) {
                    assertEquals("the app in user " + user + ": " + where, has(installed & blocks, user), phone.isInstalled(user));
                    assertEquals("data of the app in user " + user + ": " + where,
                            has(installed | leftover, user) && (!isSlot(user) || has(blocks, user)), phone.data.contains(user));
                }
            });
        }
    }

    /** An archived app comes back with its data, in a slot too. */
    @Test
    public void archiveKeepsDataInASlot() {
        for (int asked : new int[] {OWNER, SLOT}) for (int all : new int[] {0, ALL}) {
            final Phone phone = new Phone(EVERYONE, 0, 0);
            for (int user : USERS) phone.setting.modifyUserState(user).setArchiveState(mock(ArchiveState.class));
            assertEquals(PackageManager.DELETE_SUCCEEDED, phone.uninstall(asked, all | KEEP | ARCHIVE));
            assertEquals("an archive loses data", USERS.length, phone.data.size());
        }
    }

    /**
     * AP-AUD-61: an app can ask for an uninstall with the flags of an archive. Only the archive that the package manager stored
     * for the slot keeps the data there, in every mix of slots with and without one.
     */
    @Test
    public void flagsOfAnArchiveKeepNothingInASlotWithoutOne() {
        for (int asked : USERS) for (int all : new int[] {0, ALL}) for (int archive : new int[] {0, ARCHIVE})
                for (int archived = 0; archived <= EVERYONE; archived++) {
            final Phone phone = new Phone(EVERYONE, 0, 0);
            for (int user : USERS) {
                if (has(archived, user)) phone.setting.modifyUserState(user).setArchiveState(mock(ArchiveState.class));
            }
            assertEquals(PackageManager.DELETE_SUCCEEDED, phone.uninstall(asked, all | KEEP | archive));
            for (int user : USERS) {
                final boolean leaves = all != 0 || user == asked;
                final boolean cleared = leaves && isSlot(user) && !(archive != 0 && has(archived, user));
                final String where = "user " + user + ", asked in " + asked + ", flags " + (all | archive) + ", archived "
                        + Integer.toBinaryString(archived) + ", deletes " + phone.deletes;
                assertEquals("the app in " + where, !leaves, phone.isInstalled(user));
                assertEquals("data of the app in " + where, !cleared, phone.data.contains(user));
                assertEquals("an archive is told of in " + where, archive != 0 && leaves && !cleared, phone.toldOfArchive.contains(user));
            }
        }
    }

    /** Without the flag nothing is kept, and it stays one delete. */
    @Test
    public void ordinaryUninstallIsAsBefore() {
        everyPhone(OWNER, ALL, 0, (phone, installed, leftover, code, where) -> {
            assertEquals("the uninstall fails: " + where, PackageManager.DELETE_SUCCEEDED, code);
            assertTrue("data stays in " + phone.data + ": " + where, phone.data.isEmpty());
            assertEquals("the slots are deleted apart: " + where, 1, phone.deletes.size());
        });
    }

    /** An app of the system is no App Profile. Its uninstall for all users takes back an update, once and for all of them. */
    @Test
    public void updateOfASystemAppIsTakenBackOnce() {
        final Phone phone = new Phone(EVERYONE, 0, 0);
        phone.setting.setFlags(android.content.pm.ApplicationInfo.FLAG_SYSTEM);
        phone.uninstall(OWNER, ALL | KEEP);
        for (String delete : phone.deletes) assertTrue("a slot is deleted apart: " + phone.deletes, delete.startsWith("-1"));
    }

    /** Makes the app the host of a library that has a client in a user from the given question about that user on. */
    private static void addClient(Phone phone, int user, int fromQuestion) {
        when(phone.code.getSdkLibraryName()).thenReturn("lib");
        final SharedLibraryInfo library = mock(SharedLibraryInfo.class);
        when(phone.computer.getSharedLibraryInfo(eq("lib"), anyLong())).thenReturn(library);
        final int[] questions = {0};
        when(phone.computer.getPackagesUsingSharedLibrary(eq(library), anyLong(), anyInt(), anyInt())).thenAnswer(call ->
                call.<Integer>getArgument(3) == user && ++questions[0] >= fromQuestion
                        ? new Pair<>(List.of("a client"), List.of(false)) : new Pair<>(List.of(), List.of()));
    }

    /** An uninstall that is refused takes nothing, also not from a slot. */
    @Test
    public void refusedUninstallChangesNothing() {
        for (int user : USERS) {
            final Phone phone = new Phone(EVERYONE, 0, 0);
            addClient(phone, user, 1);
            assertEquals(PackageManager.DELETE_FAILED_USED_SHARED_LIBRARY, phone.uninstall(OWNER, ALL | KEEP));
            for (int each : USERS) {
                assertTrue("user " + each + " loses the app or its data: " + phone.deletes, phone.isInstalled(each) && phone.data.contains(each));
            }
        }
    }

    /** When the app can no longer leave a slot, the others keep it and the caller is told why. */
    @Test
    public void failureInASlotStopsTheUninstall() {
        final Phone phone = new Phone(EVERYONE, 0, 0);
        addClient(phone, OTHER_SLOT, 2);
        assertEquals(PackageManager.DELETE_FAILED_USED_SHARED_LIBRARY, phone.uninstall(OWNER, ALL | KEEP));
        for (int user : new int[] {OWNER, SECOND, SPACE, OTHER_SLOT}) {
            assertTrue("user " + user + " loses the app: " + phone.deletes, phone.isInstalled(user) && phone.data.contains(user));
        }
        assertFalse("the slot that was emptied has the app or data", phone.isInstalled(SLOT) || phone.data.contains(SLOT));
    }
}
