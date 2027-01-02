#!/bin/bash
# FrozenLauncherTest.java: the real RealUserQuiescer, and the guard of a home start and the user change of the window
# manager cut out of their sources (DUR-192, DUR-194). The classes around them are stubs, written below.
# Usage: run-frozen-launcher.sh <frameworks/base with the patches>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
S=$1/services/core/java/com/android/server
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# stub <path below the source root> <body>
stub() { mkdir -p "$OUT/src/$(dirname "$1")"; printf '%s\n' "$2" > "$OUT/src/$1"; }
# method <file> <the start of its declaration, a regular expression>: up to the brace that closes it
method() { awk -v start="^    $2" '$0 ~ start { on = 1 } on { print } on && /^    }/ { exit }' "$1"; }

stub android/content/pm/UserInfo.java 'package android.content.pm; public class UserInfo { public int id, profileGroupId;
    public boolean isAppSlotProfile() { return false; } public boolean isPrivateProfile() { return false; } }'
stub android/os/Build.java 'package android.os; public class Build { public static final boolean IS_DEBUGGABLE = false; }'
stub android/os/Process.java 'package android.os; public class Process { public static final int INVALID_UID = -1,
    FIRST_APPLICATION_UID = 10000; }'
stub android/os/UserHandle.java 'package android.os; public class UserHandle { public static final int USER_SYSTEM = 0,
    USER_NULL = -10000; public static int getUserId(int uid) { return uid / 100000; }
    public static int getAppId(int uid) { return uid % 100000; } }'
stub com/android/internal/annotations/GuardedBy.java 'package com.android.internal.annotations; public @interface GuardedBy {
    String[] value(); }'
stub android/os/Handler.java 'package android.os; public class Handler {
    private final java.util.ArrayDeque<Runnable> mQueue = new java.util.ArrayDeque<>(); public long mLastDelay;
    public boolean postDelayed(Runnable r, long ms) { mQueue.add(r); mLastDelay = ms; return true; }
    public void removeCallbacks(Runnable r) { mQueue.removeIf(q -> q == r); }
    public boolean runNext() { Runnable r = mQueue.poll(); if (r == null) return false; r.run(); return true; }
    public void runAll() { while (runNext()) {} } }'
stub android/util/ArraySet.java 'package android.util; public class ArraySet<E> extends java.util.HashSet<E> {}'
stub android/util/ArrayMap.java 'package android.util; public class ArrayMap<K, V> extends java.util.HashMap<K, V> {}'
stub android/util/Slog.java 'package android.util; public class Slog { public static void e(String t, String m, Throwable e) {}
    public static void i(String t, String m) {} }'
stub com/android/server/LocalServices.java 'package com.android.server; public class LocalServices {
    private static final java.util.Map<Class<?>, Object> sServices = new java.util.HashMap<>();
    public static <T> void put(Class<T> c, T s) { sServices.put(c, s); }
    public static <T> T getService(Class<T> c) { return c.cast(sServices.get(c)); } }'
stub com/android/server/SystemServiceManager.java 'package com.android.server; public class SystemServiceManager {
    public boolean isBootCompleted() { return true; } }'
stub com/android/server/StorageManagerInternal.java 'package com.android.server; public interface StorageManagerInternal {
    boolean isExternalStorageService(int uid); }'
stub com/android/server/appprofiles/AppProfilesInternal.java 'package com.android.server.appprofiles;
    public interface AppProfilesInternal { int[] getActiveSlotUserIds(); }'
stub com/android/server/pm/UserManagerInternal.java 'package com.android.server.pm; public interface UserManagerInternal {
    java.util.List<android.content.pm.UserInfo> getUsers(boolean excludeDying); }'
stub com/android/server/wm/WindowManagerInternal.java 'package com.android.server.wm; public interface WindowManagerInternal {
    int getNavigationBarOwnerUid(); }'
stub com/android/server/am/ActivityManagerService.java 'package com.android.server.am; public class ActivityManagerService {
    public final Object mProcLock = new Object(); public final ProcessList mProcessList = new ProcessList();
    public final android.os.Handler mHandler; public ActivityManagerService(android.os.Handler h) { mHandler = h; } }'
stub com/android/server/am/ProcessList.java 'package com.android.server.am; public class ProcessList {
    public final java.util.ArrayList<ProcessRecord> mLru = new java.util.ArrayList<>();
    public java.util.ArrayList<ProcessRecord> getLruProcessesLOSP() { return mLru; } }'
stub com/android/server/am/ProcessRecord.java 'package com.android.server.am; public class ProcessRecord {
    public final int uid; public final String processName;
    public ProcessRecord(int u, String n) { uid = u; processName = n; } public boolean isPersistent() { return false; } }'
stub com/android/server/am/CachedAppOptimizer.java 'package com.android.server.am; public class CachedAppOptimizer {
    public static final int UNFREEZE_REASON_SHELL = 1; public final java.util.Set<Integer> mFrozen = new java.util.HashSet<>();
    public int mRequests, mLauncherRequests;
    public void forceFreezeAppAsyncLSP(ProcessRecord p) { mRequests++; if (p.uid == 10100) mLauncherRequests++;
        mFrozen.add(p.uid); }
    public void unfreezeAppLSP(ProcessRecord p, int reason) { mFrozen.remove(p.uid); } }'
stub com/android/server/am/QuiescerAccess.java 'package com.android.server.am; public class QuiescerAccess {
    private final RealUserQuiescer mQ;
    public QuiescerAccess(ActivityManagerService am, CachedAppOptimizer f) {
        mQ = new RealUserQuiescer(am, f, () -> new int[0], uid -> false); }
    public boolean quiesce(int u) { return mQ.quiesce(u); } public void unquiesce(int u) { mQ.unquiesce(u); }
    public boolean isQuiesced(int u) { return mQ.isQuiesced(u); } public boolean holdsFreeze(int uid) { return mQ.holdsFreeze(uid); } }'
mkdir -p "$OUT/src/com/android/server/am" "$OUT/src/com/android/server/wm"
cp "$S/am/RealUserQuiescer.java" "$OUT/src/com/android/server/am/"

{
    echo 'package com.android.server.wm;
import com.android.server.LocalServices;
import com.android.server.SystemServiceManager;
import android.util.Slog;
record AuthorizedSwitch(int id, int userId) {}
class UserState {}
interface ActivityManagerInternal { AuthorizedSwitch getAuthorizedSwitchInFlight(); void onDecoySwitchApplied(int u);
    boolean consumeDecoyHomeDeferral(int u); }
public class SwitchAccess {
    static final String TAG_WM = "";
    static final int TARGET = 10;
    final java.util.List<String> events = new java.util.ArrayList<>();
    AuthorizedSwitch inFlight = new AuthorizedSwitch(1, TARGET);
    boolean deferHome;
    final Wm mWmService = new Wm();
    final Atm mService = new Atm();
    final Atm mAtmService = mService;
    final Policy mPolicy = new Policy();
    class Wm { boolean isDecoyHomeDeferred(int u) { return false; } }
    class Policy { void onUserInForeground() {} }
    class Atm {
        final ActivityManagerInternal mAmInternal = new ActivityManagerInternal() {
            public AuthorizedSwitch getAuthorizedSwitchInFlight() { return inFlight; }
            public void onDecoySwitchApplied(int u) { if (inFlight != null && inFlight.userId() == u) inFlight = null; }
            public boolean consumeDecoyHomeDeferral(int u) { return deferHome; } };
        final Internal mInternal = new Internal();
        void releaseHeldKeyguardExit(int u) {}
    }
    class Internal {
        boolean switchUser(int u, UserState s) { return SwitchAccess.this.switchUser(u, s); }
        void startHomeActivity(int u, String why) { if (startHome(u, false)) events.add("home"); }
        void resumeTopActivities(boolean idle) {}
    }
    // Around switchUser of RootWindowContainer. A task that it restores resumes the home of the incoming user.
    static final int INVALID_TASK_ID = -1, WINDOWING_MODE_PINNED = 2;
    class Task { int getRootTaskId() { return 1; } void switchUser(int u) {} }
    Task getTopDisplayFocusedRootTask() { return null; }
    void removeRootTasksInWindowingModes(int... modes) {}
    void forAllRootTasks(java.util.function.Consumer<Task> c) { c.accept(new Task()); }
    class Supervisor { void markUserSwitchToFinishWhenActivityIdle(UserState s) {}
        void finishUserSwitchIfActivityIdleDuringBoot() {} }
    class Restoration {
        void saveUserVisibleTasks(int u) {}
        void persistAlwaysVisibleUserTaskIfNeeded(Task t, int id) {}
        // Nothing to restore: it asks for the home itself, and answers true only when that home came to the front.
        boolean restoreUserVisibleTasks(int u) {
            if (!startHome(u, false)) return false;
            events.add("home inside the switch");
            return true;
        }
    }
    final Supervisor mTaskSupervisor = new Supervisor();
    final Restoration mTaskRestorationController = new Restoration();
    int mCurrentUser, mAppliedUser;
    boolean mHomeRefused;
    void deferDecoyHomeStart(int u, String why) { events.add("deferred"); }

    // The guard at the head of startHomeOnTaskDisplayArea, then the start that it did not refuse.
    boolean startHome(int userId, boolean fromHomeKey) {'
    awk '/boolean startHomeOnTaskDisplayArea\(int userId/ { m = 1 } m && /^        if \(!fromHomeKey/ { on = 1 }
        on { print } on && /^        }/ { exit }' "$S/wm/RootWindowContainer.java"
    echo '        return true;
    }'
    method "$S/wm/RootWindowContainer.java" 'private boolean isSwitchingTo\('
    method "$S/wm/RootWindowContainer.java" 'boolean switchUser\\('
    method "$S/wm/WindowManagerService.java" 'public void moveUserToForeground\\('
    method "$S/wm/WindowManagerService.java" 'private void onUserChangeApplied\('
    echo '    public static void run(boolean deferHome) {
        LocalServices.put(SystemServiceManager.class, new SystemServiceManager());
        SwitchAccess w = new SwitchAccess();
        w.deferHome = deferHome;
        if (w.startHome(TARGET, false)) throw new AssertionError("a home of the incoming user starts before the change");
        if (!w.startHome(TARGET, true)) throw new AssertionError("the Home key is held back");
        if (!w.startHome(0, false)) throw new AssertionError("the home of another user is held back");
        w.moveUserToForeground(TARGET, new UserState(), "test");
        java.util.List<String> want = java.util.List.of(deferHome ? "deferred" : "home");
        if (!w.events.equals(want)) throw new AssertionError("the user change did " + w.events + ", not " + want);
        w.inFlight = new AuthorizedSwitch(2, 0);
        if (w.startHome(0, false)) throw new AssertionError("a home of the owner starts before the return");
        w.moveUserToForeground(0, new UserState(), "test");
        w.inFlight = new AuthorizedSwitch(3, TARGET);
        if (w.startHome(TARGET, false)) throw new AssertionError("a second switch lets the home start early");
    }
}'
} > "$OUT/src/com/android/server/wm/SwitchAccess.java"
sed -i 's/@UserIdInt //g' "$OUT/src/com/android/server/wm/SwitchAccess.java"
[ "$(grep -cE '(moveUserToForeground|onUserChangeApplied)\(' "$OUT/src/com/android/server/wm/SwitchAccess.java")" -ge 4 ]

javac --release 17 -nowarn -d "$OUT/classes" $(find "$OUT/src" -name '*.java') "$T/FrozenLauncherTest.java"
java -ea -cp "$OUT/classes" FrozenLauncherTest
