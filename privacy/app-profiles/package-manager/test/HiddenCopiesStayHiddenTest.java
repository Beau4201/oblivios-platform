package com.android.server.pm;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.pm.UserInfo;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;

import com.android.server.pm.pkg.ArchiveState;
import com.android.server.utils.WatchedArrayMap;

import java.io.File;
import java.lang.reflect.Field;
import java.util.UUID;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * AP-AUD-53 (ADR-534): a program that runs for one user learns of no app that only a Private Space or an App Profile of another
 * owner holds. ComputerEngine is the real one, entered by the check that every question about a package passes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 37, application = android.app.Application.class)
public class HiddenCopiesStayHiddenTest {
    private static final int OWNER = 0;
    private static final int SECOND = 10;
    private static final int SPACE = 11;
    private static final int WORK = 12;
    private static final int SLOT = 13;
    /** The app slot of the second user. The platform makes none today, and the rule is not to rest on that. */
    private static final int SLOT_OF_SECOND = 14;
    private static final int[] USERS = {OWNER, SECOND, SPACE, WORK, SLOT, SLOT_OF_SECOND};
    /** A user that is removed while the question is answered: its id is still listed and it has no record. */
    private static final int GONE = 15;

    private static final int PLAIN_APP = 10200;
    /** Holds a permission by which it may know that a hidden profile exists (ADR-462), as the installer and SystemUI do. */
    private static final int PRIVILEGED_APP = 10300;

    private static int parentOf(int user) {
        return user == SECOND || user == SLOT_OF_SECOND ? SECOND : user == GONE ? GONE : OWNER;
    }

    private static boolean isSpaceOrSlot(int user) {
        return user == SPACE || user == SLOT || user == SLOT_OF_SECOND;
    }

    private static boolean mayKnowOfProfiles(int uid) {
        return UserHandle.getAppId(uid) != PLAIN_APP;
    }

    /** The answer that the promises ask for, from the users that hold the app. */
    private static boolean isAbsentFor(int uid, int asked, int holders) {
        if (uid == Process.SYSTEM_UID || uid == Process.ROOT_UID || uid == Process.SHELL_UID) return false;
        if (holders == 0 || has(holders, asked)) return false;
        final int own = UserHandle.getUserId(uid);
        for (int user : USERS) {
            final boolean ofAnotherOwner = isSpaceOrSlot(user) && parentOf(user) != parentOf(own);
            final boolean unknownSpace = user == SPACE && own != SPACE && !mayKnowOfProfiles(uid);
            if (has(holders, user) && !ofAnotherOwner && !unknownSpace) return false;
        }
        return true;
    }

    private static boolean has(int set, int user) {
        for (int i = 0; i < USERS.length; i++) {
            if (USERS[i] == user) return (set & (1 << i)) != 0;
        }
        return false;
    }

    private static ComputerEngine engine(int... listed) {
        final ComputerEngine engine = mock(ComputerEngine.class, CALLS_REAL_METHODS);
        final UserManagerInternal users = mock(UserManagerInternal.class);
        for (int user : USERS) {
            final String type = user == SPACE ? UserManager.USER_TYPE_PROFILE_PRIVATE
                    : user == SLOT || user == SLOT_OF_SECOND ? UserManager.USER_TYPE_PROFILE_APP_SLOT
                    : user == WORK ? UserManager.USER_TYPE_PROFILE_MANAGED
                    : user == OWNER ? UserManager.USER_TYPE_FULL_SYSTEM : UserManager.USER_TYPE_FULL_SECONDARY;
            when(users.getUserInfo(user)).thenReturn(new UserInfo(user, "", null, 0, type));
        }
        when(users.getProfileParentId(anyInt())).thenAnswer(call -> parentOf(call.getArgument(0)));
        // As UserManagerService answers, read there: HiddenProfileGate.hides.
        when(users.hidesProfileFromCaller(anyInt(), anyInt())).thenAnswer(call -> call.<Integer>getArgument(1) == SPACE
                && UserHandle.getUserId(call.getArgument(0)) != SPACE && !mayKnowOfProfiles(call.getArgument(0)));
        final PackageManagerServiceInjector injector = mock(PackageManagerServiceInjector.class);
        when(injector.getUserManagerInternal()).thenReturn(users);
        final UserManagerService userManager = mock(UserManagerService.class);
        when(userManager.getUserIds()).thenReturn(listed);
        set(engine, "mInjector", injector);
        set(engine, "mUserManager", userManager);
        set(engine, "mPackages", new WatchedArrayMap<>());
        set(engine, "mSettings", mock(field("mSettings").getType()));
        set(engine, "mAppsFilter", mock(field("mAppsFilter").getType()));
        return engine;
    }

    private static Field field(String name) {
        try {
            final Field field = ComputerEngine.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void set(ComputerEngine engine, String name, Object value) {
        try {
            field(name).set(engine, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private enum Held { INSTALLED, DATA_LEFT, ARCHIVED }

    private static PackageSetting app(Held how, int holders) {
        final PackageSetting app = new PackageSetting("org.app", null, new File("/data/app/x"), 0, 0, new UUID(1, 2));
        app.setAppId(10400);
        for (int user : USERS) {
            final boolean holds = has(holders, user);
            app.setInstalled(holds && how == Held.INSTALLED, user);
            if (holds && how == Held.DATA_LEFT) app.setCeDataInode(100 + user, user);
            if (holds && how == Held.ARCHIVED) app.modifyUserState(user).setArchiveState(mock(ArchiveState.class));
        }
        return app;
    }

    /**
     * AP-AUD-57: an app of the system image is answered for when nobody holds it, so a hidden copy that holds it changes nothing.
     * The app com.android.privatespace is only installed in a Private Space.
     */
    @Test
    public void appOfTheImageTellsNothingOfAHiddenCopy() {
        final ComputerEngine engine = engine(USERS);
        for (int own : USERS) {
            for (int app : new int[] {Process.SYSTEM_UID, PRIVILEGED_APP, PLAIN_APP}) {
                final int uid = UserHandle.getUid(own, app);
                for (int holders = 0; holders < 1 << USERS.length; holders++) {
                    final PackageSetting ofTheImage = app(Held.INSTALLED, holders);
                    ofTheImage.setFlags(android.content.pm.ApplicationInfo.FLAG_SYSTEM);
                    assertEquals("uid " + uid + " asks about an app of the image that is in the users "
                                    + Integer.toBinaryString(holders) + ": absent", false,
                            engine.shouldFilterApplication(ofTheImage, uid, own));
                }
            }
        }
    }

    @Test
    public void appOfAHiddenCopyIsAbsentForAnotherUser() {
        final ComputerEngine engine = engine(USERS);
        for (int own : USERS) {
            for (int app : new int[] {Process.SYSTEM_UID, PRIVILEGED_APP, PLAIN_APP, Process.SHELL_UID, Process.ROOT_UID}) {
                final int uid = UserHandle.getUid(own, app);
                for (int holders = 0; holders < 1 << USERS.length; holders++) {
                    for (Held how : Held.values()) {
                        assertEquals("uid " + uid + " asks about an app that is " + how + " in the users "
                                        + Integer.toBinaryString(holders) + ": absent",
                                isAbsentFor(uid, own, holders),
                                engine.shouldFilterApplication(app(how, holders), uid, own));
                    }
                }
            }
        }
    }

    /** Not known is closed: a holder without a record is no reason to tell of the app. */
    @Test
    public void userThatIsBeingRemovedTellsNothing() {
        final ComputerEngine engine = engine(OWNER, SECOND, GONE);
        final PackageSetting app = app(Held.INSTALLED, 0);
        app.setInstalled(true, GONE);
        assertEquals("an app of a user that goes", true,
                engine.shouldFilterApplication(app, UserHandle.getUid(SECOND, Process.SYSTEM_UID), SECOND));
    }
}
