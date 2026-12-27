package com.android.server.pm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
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
import java.util.Random;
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

    // logd does not end with the system server, and the space is locked after it (PS-REV-141).
    @Test
    public void deathOfTheSystemClearsTheLog() throws Exception {
        bootPhase(true);
        assertEquals("without a space", List.of("clear 0 " + UserHandle.USER_NULL), mDone);

        mDone.clear();
        for (int space : new int[] {SPACE, 11}) {
            final UserInfo user = new UserInfo(space, "", null, UserInfo.FLAG_PROFILE,
                    UserManager.USER_TYPE_PROFILE_PRIVATE);
            user.profileGroupId = 0;
            mUsers.putUserInfo(user);
        }
        bootPhase(true);
        assertEquals("with two spaces", List.of("clear 0 10", "clear 0 11"), mDone);
    }

    @Test
    public void startOfThePhoneKeepsTheLog() throws Exception {
        bootPhase(false);
        assertEquals(List.of(), mDone);
    }

    /** A line of the log about an app of a user: from the system or the app, in which start. */
    private record Line(int user, boolean fromSystem, int start) {}

    /**
     * Users come, are marked for removal and go in any order, their apps run, keys cannot be
     * destroyed, the system dies in the middle of a removal or between two steps, and the phone
     * restarts, on the real files of the user manager. The log outlives a death of the system and
     * not a restart of the phone; what the system had still to do is lost in both. The promises
     * are kept here and never asked of the class.
     */
    @Test
    public void anyOrderOfRemovalsLeavesNoAppOfASpaceInTheLog() throws Exception {
        final String[] types = {UserManager.USER_TYPE_PROFILE_PRIVATE,
                UserManager.USER_TYPE_PROFILE_MANAGED, UserManager.USER_TYPE_PROFILE_CLONE,
                UserManager.USER_TYPE_FULL_SECONDARY};
        int spacesGone = 0;
        int deaths = 0;
        int continued = 0;
        int lostClears = 0;
        for (int seed = 0; seed < 100; seed++) {
            final Random random = new Random(seed);
            final TreeMap<Integer, String> present = new TreeMap<>();
            final Set<Integer> marked = new TreeSet<>();
            final Set<Integer> spaces = new TreeSet<>();
            final Set<Integer> gone = new TreeSet<>();
            final List<Line> log = new ArrayList<>();
            // The clears that are asked for and have not run yet, by the space.
            final List<Integer> clears = new ArrayList<>();
            final boolean[] dies = {false};
            final boolean[] startsAfterDeath = {false};
            final int[] start = {0};
            doAnswer(call -> {
                final int user = call.getArgument(1);
                for (int app = 0; app < 2; app++) {
                    mPm.mHandler.post(() -> log.add(new Line(user, true, start[0])));
                }
                return null;
            }).when(mPm).cleanUpUser(any(), anyInt());
            doAnswer(call -> {
                if (random.nextInt(3) == 0) {
                    throw new IllegalStateException("no keys");
                }
                return null;
            }).when(mStorage).destroyUserStorageKeys(anyInt());
            doAnswer(call -> {
                if (dies[0]) {
                    dies[0] = false;
                    throw new Death();
                }
                return null;
            }).when(mPreparer).destroyUserData(anyInt(), anyInt());
            mLogs.when(() -> SystemLogs.forget(anyInt(), anyInt())).thenAnswer(call -> {
                final int space = call.getArgument(1);
                assertEquals("the user whose log viewer closes", 0, (int) call.getArgument(0));
                assertTrue("cleared for user " + space, startsAfterDeath[0]
                        ? space == UserHandle.USER_NULL || spaces.contains(space)
                        : spaces.contains(space) && gone.contains(space));
                return clears.add(space);
            });
            final Runnable clear = () -> {
                final int space = clears.remove(0);
                // As SystemLogs: what an installed app of another user wrote stays.
                log.removeIf(line -> line.fromSystem || line.user == space
                        || !present.containsKey(line.user));
            };
            mPosted.clear();
            start("walk" + seed);

            for (int step = 0; step < 50; step++) {
                final String at = "seed " + seed + " step " + step;
                boolean death = false;
                boolean reboot = false;
                final int event = random.nextInt(13);
                if (event < 3) {
                    final int id = 10 + present.size() + gone.size();
                    final String type = types[random.nextInt(types.length)];
                    final boolean profile = !type.equals(UserManager.USER_TYPE_FULL_SECONDARY);
                    final UserInfo user = new UserInfo(id, "", null,
                            profile ? UserInfo.FLAG_PROFILE : UserInfo.FLAG_FULL, type);
                    user.serialNumber = id;
                    user.profileGroupId = profile ? 0 : UserInfo.NO_PROFILE_GROUP_ID;
                    call("writeUserLP", UserManagerService.UserData.class, mUsers.putUserInfo(user));
                    call("writeUserListLP", null, null);
                    present.put(id, type);
                    if (type.equals(UserManager.USER_TYPE_PROFILE_PRIVATE)) {
                        spaces.add(id);
                    }
                } else if (event < 9 && !present.isEmpty()) {
                    final List<Integer> ids = new ArrayList<>(present.keySet());
                    final int id = ids.get(random.nextInt(ids.size()));
                    if (event < 5) {
                        if (!marked.contains(id)) {
                            log.add(new Line(id, true, start[0]));
                            log.add(new Line(id, false, start[0]));
                        }
                    } else if (marked.add(id)) {
                        // As removeUserUnchecked(), before the stop of the user.
                        mUsers.addRemovingUserId(id);
                        final UserInfo user = known(id);
                        user.partial = true;
                        call("writeUserLP", UserManagerService.UserData.class,
                                mUsers.putUserInfo(user));
                    } else {
                        dies[0] = random.nextInt(4) == 0;
                        try {
                            call("removeUserState", int.class, id);
                            present.remove(id);
                            marked.remove(id);
                            gone.add(id);
                        } catch (InvocationTargetException e) {
                            assertTrue(at, e.getCause() instanceof Death);
                            death = true;
                        }
                        dies[0] = false;
                    }
                } else if (event < 11) {
                    if (!clears.isEmpty() && random.nextBoolean()) {
                        clear.run();
                    } else if (!mPosted.isEmpty()) {
                        mPosted.remove(0).getCallback().run();
                    }
                } else if (event == 11) {
                    death = true;
                } else {
                    reboot = true;
                }
                if (death || reboot) {
                    lostClears += clears.size();
                    mPosted.clear();
                    clears.clear();
                    if (reboot) {
                        log.clear();
                    }
                    start[0]++;
                    continued += marked.size();
                    deaths += death ? 1 : 0;
                    start("walk" + seed);
                    startsAfterDeath[0] = death;
                    bootPhase(death);
                    startsAfterDeath[0] = false;
                    present.keySet().removeAll(marked);
                    gone.addAll(marked);
                    marked.clear();
                }
                for (int id : present.keySet()) {
                    assertNotNull(at + ": user " + id, known(id));
                }
                for (int id : gone) {
                    assertNull(at + ": removed user " + id, known(id));
                }
            }
            while (!mPosted.isEmpty()) {
                mPosted.remove(0).getCallback().run();
            }
            while (!clears.isEmpty()) {
                clear.run();
            }
            // A space is locked at each start, so only its lines since the last one may be there.
            for (Line line : log) {
                assertFalse("seed " + seed + ": left in the log: " + line, spaces.contains(line.user)
                        && (gone.contains(line.user) || line.start < start[0]));
            }
            spaces.retainAll(gone);
            spacesGone += spaces.size();
        }
        // The walk went where it has to go.
        assertTrue(spacesGone + " spaces, " + deaths + " deaths, " + continued + " continued, "
                        + lostClears + " lost clears",
                spacesGone > 50 && deaths > 50 && continued > 20 && lostClears > 10);
    }

    private static final class Death extends RuntimeException {}
}
