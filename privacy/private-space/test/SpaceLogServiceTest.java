package com.android.server.am;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;

import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManagerInternal;
import android.content.pm.UserInfo;
import android.ext.LogViewerApp;
import android.os.ILogd;
import android.os.RemoteException;
import android.os.UserHandle;

import com.android.internal.os.BackgroundThread;
import com.android.server.LocalServices;
import com.android.server.pm.UserManagerInternal;
import com.android.server.wm.ActivityTaskManagerInternal;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowServiceManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ObliviOS (ADR-544): the clear at the lock of a Private Space, from the call of the system server to
 * the Binder service of logd. Any app can block the command socket of logd (PS-REV-142).
 */
@RunWith(RobolectricTestRunner.class)
public class SpaceLogServiceTest {
    private static final List<Integer> ALL_LOGS = List.of(0, 1, 2, 3, 4, 7);

    private final ActivityTaskManagerInternal mTasks = mock(ActivityTaskManagerInternal.class);
    private final UserManagerInternal mUsers = mock(UserManagerInternal.class);
    private final Map<Integer, List<ApplicationInfo>> mApps = new HashMap<>();
    private final List<Integer> mAsked = new ArrayList<>();
    private int[] mRanges;
    private boolean mAnswer = true;
    private boolean mDies;
    private ShadowLooper mBackground;

    private final class Logd extends ILogd.Stub {
        @Override
        public void approve(int uid, int gid, int pid, int fd) {}

        @Override
        public void decline(int uid, int gid, int pid, int fd) {}

        @Override
        public boolean clearUids(int logId, int[] uidRanges) throws RemoteException {
            mAsked.add(logId);
            mRanges = uidRanges;
            if (mDies) {
                throw new RemoteException();
            }
            return mAnswer;
        }
    }

    @Before
    public void setUp() {
        tearDown();
        final PackageManagerInternal packages = mock(PackageManagerInternal.class);
        when(packages.getInstalledApplicationsCrossUser(anyLong(), anyInt(), anyInt()))
                .thenAnswer(call -> mApps.getOrDefault((int) call.getArgument(1), List.of()));
        for (int user : new int[] {OWNER, SECOND}) {
            when(packages.getDefaultHomeActivity(user))
                    .thenReturn(new ComponentName("app.home", "Home"));
        }
        when(mUsers.getUserInfos()).thenReturn(new UserInfo[] {new UserInfo(OWNER, "", 0)});
        LocalServices.addService(ActivityTaskManagerInternal.class, mTasks);
        LocalServices.addService(PackageManagerInternal.class, packages);
        LocalServices.addService(UserManagerInternal.class, mUsers);
        mBackground = shadowOf(BackgroundThread.get().getLooper());
        ShadowServiceManager.addBinderService("logd", ILogd.class, new Logd());
    }

    @After
    public void tearDown() {
        for (Class<?> service : new Class<?>[] {ActivityTaskManagerInternal.class,
                PackageManagerInternal.class, UserManagerInternal.class}) {
            LocalServices.removeServiceForTest(service);
        }
    }

    private static List<Integer> times(int count) {
        return Collections.nCopies(count, ALL_LOGS).stream().flatMap(List::stream).toList();
    }

    @Test
    public void clearAsksTheServiceOfLogd() {
        SystemLogs.forget(0, 10);
        mBackground.idle();
        assertEquals("the logs that logd was asked to clear", ALL_LOGS, mAsked);
        mBackground.idleFor(Duration.ofSeconds(10));
        assertEquals(times(2), mAsked);
        mBackground.idleFor(Duration.ofMinutes(20));
        assertEquals("a clear that worked is not tried again", times(2), mAsked);
    }

    @Test
    public void clearIsTriedAgainAfterEachFailure() {
        for (boolean dies : new boolean[] {true, false}) {
            mAsked.clear();
            mDies = dies;
            mAnswer = false;
            SystemLogs.forget(0, 10);
            mBackground.idleFor(Duration.ofSeconds(11));
            assertEquals(times(2), mAsked);
            mDies = false;
            mAnswer = true;
            mBackground.idleFor(Duration.ofMinutes(20));
            assertEquals(times(4), mAsked);
        }
    }

    // logd registers its service when the service manager runs.
    @Test
    public void clearWaitsForTheServiceOfLogd() {
        ShadowServiceManager.setServiceAvailability("logd", false);
        SystemLogs.forget(0, 10);
        mBackground.idleFor(Duration.ofSeconds(11));
        assertEquals(List.of(), mAsked);
        ShadowServiceManager.setServiceAvailability("logd", true);
        mBackground.idleFor(Duration.ofMinutes(20));
        assertEquals(times(2), mAsked);
    }

    private static final int OWNER = 0;
    private static final int SPACE = 10;
    private static final int WORK = 11;
    private static final int SECOND = 12;
    private static final int CLONE = 13;

    private void addApp(int userId, String name, int appId, int flags) {
        final ApplicationInfo app = new ApplicationInfo();
        app.packageName = name;
        app.uid = UserHandle.getUid(userId, appId);
        app.flags = flags;
        mApps.computeIfAbsent(userId, id -> new ArrayList<>()).add(app);
    }

    private boolean isCleared(int uid) {
        for (int i = 0; i < mRanges.length; i += 2) {
            if (Integer.compareUnsigned(mRanges[i], uid) <= 0
                    && Integer.compareUnsigned(uid, mRanges[i + 1]) <= 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every kind of user and app, for a space of the owner, of a secondary user and one that is gone:
     * whose lines go, and whose page of the log viewer closes.
     */
    @Test
    public void everyUserAndEveryKindOfApp() {
        final StringBuilder wrong = new StringBuilder();
        for (int parent : new int[] {OWNER, SECOND}) {
            for (boolean gone : new boolean[] {false, true}) {
                if (gone && parent != OWNER) {
                    continue;
                }
                final List<Integer> users = new ArrayList<>(List.of(OWNER, WORK, SECOND, CLONE));
                if (!gone) {
                    users.add(SPACE);
                }
                when(mUsers.getUserInfos()).thenReturn(
                        users.stream().map(id -> new UserInfo(id, "", 0)).toArray(UserInfo[]::new));
                mApps.clear();
                for (int user : users) {
                    addApp(user, "android", 1000, ApplicationInfo.FLAG_SYSTEM);
                    addApp(user, "app.system", 10050, ApplicationInfo.FLAG_SYSTEM);
                    addApp(user, "app.updated", 10051, ApplicationInfo.FLAG_UPDATED_SYSTEM_APP);
                    addApp(user, "app.home", 10100, 0);
                    addApp(user, "app.installed", 10123, 0);
                }
                clearInvocations(mTasks);
                SystemLogs.forget(parent, gone ? UserHandle.USER_NULL : SPACE);
                mBackground.idleFor(Duration.ofSeconds(11));

                final String where = gone ? " (no space)" : " (space of " + parent + ")";
                for (int user : new int[] {OWNER, WORK, SECOND, CLONE, SPACE}) {
                    final boolean other = user != SPACE;
                    // The home app that shows the space writes its names; which one is not known when
                    // the space is gone. Profiles have no home app of their own.
                    final boolean home = gone ? user == OWNER || user == SECOND : user == parent;
                    for (int[] app : new int[][] {{1000, 0}, {10050, 0}, {10051, 0},
                            {10100, other && !home ? 1 : 0}, {10123, other ? 1 : 0}, {10124, 0},
                            {20123, other ? 1 : 0}, {99001, other ? 1 : 0}}) {
                        final int uid = UserHandle.getUid(user, app[0]);
                        if (isCleared(uid) == (app[1] == 1)) {
                            wrong.append("uid ").append(uid)
                                    .append(app[1] == 1 ? " loses its lines" : " keeps its lines")
                                    .append(where).append("; ");
                        }
                    }
                }
                // Only user 0 can open the whole log, and a page of the parent may name the space.
                for (int user : new int[] {OWNER, WORK, SECOND, CLONE, SPACE}) {
                    final long closed = mockingDetails(mTasks).getInvocations().stream()
                            .filter(call -> call.getArgument(0).equals(LogViewerApp.getPackageName())
                                    && call.getArgument(1).equals(user)).count();
                    if (closed != (user == OWNER || user == parent ? 2 : 0)) {
                        wrong.append("log viewer of user ").append(user).append(" closed ")
                                .append(closed).append(" times").append(where).append("; ");
                    }
                }
            }
        }
        assertEquals("", wrong.toString());
    }
}
