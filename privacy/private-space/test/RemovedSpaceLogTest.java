package com.android.server.pm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import android.app.ActivityManagerInternal;
import android.app.PropertyInvalidatedCache;
import android.app.StatsManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.UserInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Process;
import android.os.SystemProperties;
import android.os.UserHandle;
import android.os.UserManager;

import com.android.server.LocalServices;
import com.android.server.StorageManagerInternal;
import com.android.server.SystemService;
import com.android.server.SystemServiceManager;
import com.android.server.am.SystemLogs;
import com.android.server.locksettings.LockSettingsInternal;
import com.android.server.security.FileIntegrity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.oblivios.test.StateWalk;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowBinder;
import org.robolectric.shadows.ShadowLog;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** ObliviOS (ADR-542): the removal of a Private Space, on the real user manager. */
@RunWith(RobolectricTestRunner.class)
public class RemovedSpaceLogTest {
    private static final int SPACE = 10;

    private final PackageManagerService mPm = mock(PackageManagerService.class);
    private final StorageManagerInternal mStorage = mock(StorageManagerInternal.class);
    private final UserDataPreparer mPreparer = mock(UserDataPreparer.class);
    private final SystemServiceManager mServices = mock(SystemServiceManager.class);
    private final List<Message> mPosted = new ArrayList<>();
    private final List<String> mDone = new ArrayList<>();
    private MockedStatic<FileIntegrity> mVerity;
    private MockedStatic<SystemLogs> mLogs;
    private UserManagerService mUsers;
    private int mWalks;

    @Before
    public void setUp() throws Exception {
        ShadowBinder.setCallingUid(Process.SYSTEM_UID);
        // The reader of the binary format needs ART; the text format of the same files does not.
        SystemProperties.set("persist.sys.binary_xml", "false");
        PropertyInvalidatedCache.disableForTestMode();
        tearDown();
        // The files of this computer have no fs-verity.
        mVerity = mockStatic(FileIntegrity.class);
        LocalServices.addService(ActivityManagerInternal.class, mock(ActivityManagerInternal.class));
        LocalServices.addService(LockSettingsInternal.class, mock(LockSettingsInternal.class));
        LocalServices.addService(StorageManagerInternal.class, mStorage);
        LocalServices.addService(SystemServiceManager.class, mServices);
        final Field handler = PackageManagerService.class.getDeclaredField("mHandler");
        handler.setAccessible(true);
        handler.set(mPm, new Handler(Looper.getMainLooper()) {
            @Override
            public boolean sendMessageAtTime(Message message, long uptimeMillis) {
                return mPosted.add(message);
            }
        });
        // As removeUnusedPackagesLPw(): one posted deletion for each app of the space.
        doAnswer(call -> mPm.mHandler.post(() -> mDone.add("Force stopping org.space.app")))
                .when(mPm).cleanUpUser(any(), anyInt());
        mLogs = mockStatic(SystemLogs.class);
        mLogs.when(() -> SystemLogs.forget(anyInt(), anyInt())).thenAnswer(
                call -> mDone.add("clear " + call.getArgument(0) + " " + call.getArgument(1)));
        start("users");
    }

    /** Starts the user manager on the files in the directory, as a boot does. */
    private void start(String directory) {
        final Context context = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override
            public Object getSystemService(String name) {
                return Context.STATS_MANAGER.equals(name) ? mock(StatsManager.class)
                        : super.getSystemService(name);
            }
        };
        final File data = new File(context.getCacheDir(), directory);
        data.mkdirs();
        LocalServices.removeServiceForTest(UserManagerInternal.class);
        ShadowLog.reset();
        mUsers = new UserManagerService(context, mPm, mPreparer, new UserJourneyLogger(),
                new Object(), data, null);
        for (ShadowLog.LogItem line : ShadowLog.getLogsForTag("UserManagerService")) {
            assertFalse(line.msg, line.msg.startsWith("Error reading user list"));
        }
    }

    @After
    public void tearDown() {
        for (Class<?> service : new Class<?>[] {ActivityManagerInternal.class,
                LockSettingsInternal.class, StorageManagerInternal.class,
                SystemServiceManager.class, UserManagerInternal.class}) {
            LocalServices.removeServiceForTest(service);
        }
        for (MockedStatic<?> replaced : new MockedStatic<?>[] {mVerity, mLogs}) {
            if (replaced != null) {
                replaced.close();
            }
        }
    }

    private void remove(String userType) throws Exception {
        final UserInfo user = new UserInfo(SPACE, "", null, UserInfo.FLAG_PROFILE, userType);
        user.profileGroupId = 0;
        mUsers.putUserInfo(user);
        // The state of a user whose removal goes on after a restart.
        mUsers.addRemovingUserId(SPACE);
        user.partial = true;
        final Method remove = UserManagerService.class.getDeclaredMethod("removeUserState", int.class);
        remove.setAccessible(true);
        remove.invoke(mUsers, SPACE);
        mPosted.forEach(message -> message.getCallback().run());
    }

    @Test
    public void removedPrivateSpaceClearsTheLogBehindItsDeletions() throws Exception {
        remove(UserManager.USER_TYPE_PROFILE_PRIVATE);
        assertEquals("the log after the removal of a space",
                List.of("Force stopping org.space.app", "clear 0 10"), mDone);
    }

    @Test
    public void removedPrivateSpaceWithoutKeysClearsTheLogToo() throws Exception {
        doThrow(new IllegalStateException()).when(mStorage).destroyUserStorageKeys(eq(SPACE));
        remove(UserManager.USER_TYPE_PROFILE_PRIVATE);
        assertEquals(List.of("Force stopping org.space.app", "clear 0 10"), mDone);
    }

    @Test
    public void removedWorkProfileKeepsTheLog() throws Exception {
        remove(UserManager.USER_TYPE_PROFILE_MANAGED);
        assertEquals(List.of("Force stopping org.space.app"), mDone);
    }

    @Test
    public void removalOfAnUnknownUserIsNoError() throws Exception {
        call("removeUserState", int.class, 99);
        mPosted.forEach(message -> message.getCallback().run());
        assertEquals(List.of("Force stopping org.space.app"), mDone);
    }

    private Object call(String name, Class<?> type, Object argument) throws Exception {
        final Method method = type == null ? UserManagerService.class.getDeclaredMethod(name)
                : UserManagerService.class.getDeclaredMethod(name, type);
        method.setAccessible(true);
        return type == null ? method.invoke(mUsers) : method.invoke(mUsers, argument);
    }

    private UserInfo known(int userId) throws Exception {
        return (UserInfo) call("getUserInfoNoChecks", int.class, userId);
    }

    /** The boot phase in which the user manager goes on with the removals of the last start. */
    private void bootPhase(boolean systemDied) throws Exception {
        when(mServices.isRuntimeRestarted()).thenReturn(systemDied);
        final UserManagerService.LifeCycle lifeCycle =
                new UserManagerService.LifeCycle(RuntimeEnvironment.getApplication());
        final Field users = UserManagerService.LifeCycle.class.getDeclaredField("mUms");
        users.setAccessible(true);
        users.set(lifeCycle, mUsers);
        lifeCycle.onBootPhase(SystemService.PHASE_ACTIVITY_MANAGER_READY);
    }

    // logd does not end with the system server, and the space is locked after it (PS-REV-141). The
    // clear that names no space takes the lines of every home app, so it comes with and without one:
    // no home app learns that another user has a space (PS-REV-152).
    @Test
    public void deathOfTheSystemClearsTheLog() throws Exception {
        final String everyHome = "clear 0 " + UserHandle.USER_NULL;
        bootPhase(true);
        assertEquals("without a space", List.of(everyHome), mDone);

        mDone.clear();
        for (int[] space : new int[][] {{SPACE, 0}, {11, 12}}) {
            final UserInfo user = new UserInfo(space[0], "", null, UserInfo.FLAG_PROFILE,
                    UserManager.USER_TYPE_PROFILE_PRIVATE);
            user.profileGroupId = space[1];
            mUsers.putUserInfo(user);
        }
        bootPhase(true);
        assertEquals("with a space of two users",
                List.of("clear 0 10", "clear 12 11", everyHome), mDone);
    }

    @Test
    public void startOfThePhoneKeepsTheLog() throws Exception {
        bootPhase(false);
        assertEquals(List.of(), mDone);
    }

    private enum Event {
        ADD_SPACE, ADD_WORK_PROFILE, ADD_CLONE, ADD_SECONDARY_USER, APPS_RUN, REMOVE_FIRST,
        REMOVE_LAST, STOPPED, STOPPED_WITHOUT_KEYS, SYSTEM_DIES_IN_REMOVAL, ONE_MESSAGE, ONE_CLEAR,
        ALL_MESSAGES_AND_CLEARS, SYSTEM_DIES, PHONE_RESTARTS
    }

    @Test
    public void anyOrderOfRemovalsLeavesNoAppOfASpaceInTheLog() {
        assertEquals("promises that a walk broke; they are printed", 0,
                StateWalk.run(World::new, List.of(Event.values()), 300, 14, Map.of()));
    }

    /** A line of the log about an app of a user: from the system or the app, in which start. */
    private record Line(int user, boolean fromSystem, int start) {}

    private static final class Death extends RuntimeException {}

    /**
     * The users, the log and what the system still has to do, around the real user manager on its
     * real files. The log outlives a death of the system and not a restart of the phone; what the
     * system had still to do is lost in both.
     */
    private final class World implements StateWalk.World<Event> {
        private final String mDirectory = "walk" + mWalks++;
        private final TreeMap<Integer, String> mPresent = new TreeMap<>();
        private final TreeSet<Integer> mMarked = new TreeSet<>();
        private final Set<Integer> mSpaces = new TreeSet<>();
        private final Set<Integer> mGone = new TreeSet<>();
        private final List<Line> mLog = new ArrayList<>();
        // The clears that are asked for and have not run yet, by the space.
        private final List<Integer> mClears = new ArrayList<>();
        private boolean mHasKeys = true;
        private boolean mDies;
        private boolean mStartsAfterDeath;
        private int mStart;
        private String mWrong;

        World() {
            doAnswer(call -> {
                final int user = call.getArgument(1);
                for (int app = 0; app < 2; app++) {
                    mPm.mHandler.post(() -> mLog.add(new Line(user, true, mStart)));
                }
                return null;
            }).when(mPm).cleanUpUser(any(), anyInt());
            doAnswer(call -> {
                if (!mHasKeys) {
                    throw new IllegalStateException("no keys");
                }
                return null;
            }).when(mStorage).destroyUserStorageKeys(anyInt());
            doAnswer(call -> {
                if (mDies) {
                    throw new Death();
                }
                return null;
            }).when(mPreparer).destroyUserData(anyInt(), anyInt());
            mLogs.when(() -> SystemLogs.forget(anyInt(), anyInt())).thenAnswer(call -> {
                final int space = call.getArgument(1);
                if ((int) call.getArgument(0) != 0) {
                    mWrong = "the log viewer of the owner is closed";
                } else if (!(mStartsAfterDeath
                        ? space == UserHandle.USER_NULL || mSpaces.contains(space)
                        : mSpaces.contains(space) && mGone.contains(space))) {
                    mWrong = "the log is cleared for a space only, and at no start of the phone";
                }
                return mClears.add(space);
            });
            mPosted.clear();
            start(mDirectory);
        }

        @Override
        public boolean step(Event event) throws Exception {
            switch (event) {
                case ADD_SPACE -> add(UserManager.USER_TYPE_PROFILE_PRIVATE);
                case ADD_WORK_PROFILE -> add(UserManager.USER_TYPE_PROFILE_MANAGED);
                case ADD_CLONE -> add(UserManager.USER_TYPE_PROFILE_CLONE);
                case ADD_SECONDARY_USER -> add(UserManager.USER_TYPE_FULL_SECONDARY);
                case APPS_RUN -> {
                    final int lines = mLog.size();
                    for (int id : mPresent.keySet()) {
                        if (!mMarked.contains(id)) {
                            mLog.add(new Line(id, true, mStart));
                            mLog.add(new Line(id, false, mStart));
                        }
                    }
                    return mLog.size() > lines;
                }
                case REMOVE_FIRST -> {
                    return !mPresent.isEmpty() && mark(mPresent.firstKey());
                }
                case REMOVE_LAST -> {
                    return !mPresent.isEmpty() && mark(mPresent.lastKey());
                }
                case STOPPED, STOPPED_WITHOUT_KEYS, SYSTEM_DIES_IN_REMOVAL -> {
                    if (mMarked.isEmpty()) {
                        return false;
                    }
                    mHasKeys = event != Event.STOPPED_WITHOUT_KEYS;
                    mDies = event == Event.SYSTEM_DIES_IN_REMOVAL;
                    final int id = mMarked.first();
                    try {
                        call("removeUserState", int.class, id);
                    } catch (InvocationTargetException e) {
                        if (!(e.getCause() instanceof Death)) {
                            throw e;
                        }
                    }
                    if (mDies) {
                        startAgain(true);
                    } else {
                        gone(id);
                    }
                }
                case ONE_MESSAGE -> {
                    if (mPosted.isEmpty()) {
                        return false;
                    }
                    mPosted.remove(0).getCallback().run();
                }
                case ONE_CLEAR -> {
                    if (mClears.isEmpty()) {
                        return false;
                    }
                    clear();
                }
                case ALL_MESSAGES_AND_CLEARS -> {
                    if (mPosted.isEmpty() && mClears.isEmpty()) {
                        return false;
                    }
                    while (!mPosted.isEmpty()) {
                        mPosted.remove(0).getCallback().run();
                    }
                    while (!mClears.isEmpty()) {
                        clear();
                    }
                }
                case SYSTEM_DIES -> startAgain(true);
                case PHONE_RESTARTS -> startAgain(false);
            }
            return true;
        }

        private void add(String type) throws Exception {
            final int id = 10 + mPresent.size() + mGone.size();
            final boolean profile = !type.equals(UserManager.USER_TYPE_FULL_SECONDARY);
            final UserInfo user = new UserInfo(id, "", null,
                    profile ? UserInfo.FLAG_PROFILE : UserInfo.FLAG_FULL, type);
            user.serialNumber = id;
            user.profileGroupId = profile ? 0 : UserInfo.NO_PROFILE_GROUP_ID;
            call("writeUserLP", UserManagerService.UserData.class, mUsers.putUserInfo(user));
            call("writeUserListLP", null, null);
            mPresent.put(id, type);
            if (type.equals(UserManager.USER_TYPE_PROFILE_PRIVATE)) {
                mSpaces.add(id);
            }
        }

        /** As removeUserUnchecked(), before the stop of the user. */
        private boolean mark(int id) throws Exception {
            if (!mMarked.add(id)) {
                return false;
            }
            mUsers.addRemovingUserId(id);
            final UserInfo user = known(id);
            user.partial = true;
            call("writeUserLP", UserManagerService.UserData.class, mUsers.putUserInfo(user));
            return true;
        }

        private void gone(int id) {
            mPresent.remove(id);
            mMarked.remove(id);
            mGone.add(id);
        }

        /** As SystemLogs: what an installed app of another user wrote stays. */
        private void clear() {
            final int space = mClears.remove(0);
            mLog.removeIf(line -> line.fromSystem || line.user == space
                    || !mPresent.containsKey(line.user));
        }

        private void startAgain(boolean death) throws Exception {
            mPosted.clear();
            mClears.clear();
            if (!death) {
                mLog.clear();
            }
            mStart++;
            mDies = false;
            RemovedSpaceLogTest.this.start(mDirectory);
            mStartsAfterDeath = death;
            bootPhase(death);
            mStartsAfterDeath = false;
            List.copyOf(mMarked).forEach(this::gone);
        }

        @Override
        public String broken() throws Exception {
            if (mWrong != null) {
                return mWrong;
            }
            for (int id : mPresent.keySet()) {
                if (known(id) == null) {
                    return "a user that was not removed is there";
                }
            }
            for (int id : mGone) {
                if (known(id) != null) {
                    return "a removed user is gone";
                }
            }
            // A space is locked at each start, so only its lines since the last one may be there.
            if (mPosted.isEmpty() && mClears.isEmpty()) {
                for (Line line : mLog) {
                    if (mSpaces.contains(line.user)
                            && (mGone.contains(line.user) || line.start < mStart)) {
                        return "the log names no app of a space that is gone or locked";
                    }
                }
            }
            return null;
        }
    }
}
