package com.android.server.am;

import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.oblivios.test.StateWalk;

/**
 * The route of a duress PIN and of the duress finger to the decoy, and of the owner's PIN back, on the real methods of
 * DecoyProfileHelper and ReturnToRealUserHelper, with a lock of the device at each point where one can cross it, and
 * the hint thread running or stalling at each point where it can. A switch that its route made stays unlocked by the
 * hint (REB-197).
 *
 * <p>Not covered: the time between the touch of the finger and the start of its check, the return that reads the decoy
 * session's credential first, a second check while one is under way, the switch itself and the wait for the decoy's
 * storage.
 */
public final class DecoyRouteWalk implements StateWalk.World<DecoyRouteWalk.Op> {
    enum Op {
        TYPED, TYPED_NO_CALLBACK, FINGER, RETURN, LOCK, TICK, REDEEM, HINT_RUNS,
        // armed for the next check
        LOCK_BEFORE_FIRST_STAGE, LOCK_AFTER_FIRST_STAGE, LOCK_AT_UNLOCK_WAIT, LOCK_BEFORE_MINT,
        HINT_AFTER_FIRST_STAGE, HINT_AT_UNLOCK_WAIT, HINT_SLOW, SECOND_STAGE_FAILS, SECOND_STAGE_THROWS,
        // the hint thread stops inside its mint, and goes on at a later HINT_RUNS
        HINT_STALLS_BEFORE_MINT, HINT_STALLS_AFTER_MINT
    }

    static DecoyRouteWalk world;

    long now = 1000;
    private long seq;
    private long lockSeq;
    private long lockAt;
    private long checkSeq;
    /** The check that the running code belongs to; a task of the hint thread belongs to the check that posted it. */
    private final ThreadLocal<long[]> running = new ThreadLocal<>(); // its seq and its time
    private long mintSeq = -1;
    private long mintAt = -1;
    private int mintTarget = 10;
    private boolean redeemed = true;
    private boolean failedCheck;
    private boolean throwingCheck;
    private long mintCheckOfFailedRoute = -1;
    private final java.util.Set<Long> endedChecks = new java.util.HashSet<>();
    /** When the hint thread authorized a switch for a check that was over, as a place in the order of events. */
    private long lateMint;
    /** The newest check start that the route itself counted as locked: it says nothing of checks after it. */
    private long droppedAt;
    private final java.util.Set<Long> routedChecks = new java.util.HashSet<>();
    private final ArrayDeque<Runnable> hintThread = new ArrayDeque<>();
    private final java.util.EnumSet<Op> armed = java.util.EnumSet.noneOf(Op.class);
    private final Thread walker = Thread.currentThread();
    /** The hint thread that stands inside its mint, if one does, and what lets it go on. */
    private Thread stalled;
    private Semaphore resume;
    private boolean ended;
    private final Semaphore atRest = new Semaphore(0);
    private final Throwable[] thrown = new Throwable[1];
    private String broken;

    private final UserControllerCut uc = new UserControllerCut();
    private final LockSettingsServiceCut lss = new LockSettingsServiceCut();
    private final RouteCut route = new RouteCut();
    private final ReturnCut back = new ReturnCut();

    DecoyRouteWalk() {
        if (world != null) {
            world.end(); // a walk can end with its hint thread standing
        }
        world = this;
        lss.mHandler = new Handler(null);
        route.lockSettingsService = lss;
        back.lockSettingsService = lss;
    }

    @Override
    public boolean step(Op op) throws Exception {
        world = this;
        switch (op) {
            case TYPED -> check(op, callback());
            case TYPED_NO_CALLBACK -> check(op, null);
            case FINGER -> check(op, null);
            case RETURN -> check(op, callback());
            case LOCK -> lock();
            case TICK -> now++;
            case REDEEM -> redeem();
            case HINT_RUNS -> {
                return runHint();
            }
            default -> {
                return armed.add(op);
            }
        }
        return true;
    }

    @Override
    public String broken() {
        // A hint thread that stands inside its mint has not had the chance to take it back yet.
        if (broken == null && stalled == null && lateMint > lockSeq) {
            return "a hint authorizes a switch after its route ended";
        }
        return broken;
    }

    private static ICheckCredentialProgressCallback callback() {
        return new ICheckCredentialProgressCallback.Stub() {
            @Override
            public void onCredentialVerified() {}
        };
    }

    /** One check of a credential, as its caller in LockSettingsService runs it. */
    private void check(Op op, ICheckCredentialProgressCallback callback) throws Exception {
        checkSeq = ++seq;
        running.set(new long[] {checkSeq, now});
        failedCheck = armed.remove(Op.SECOND_STAGE_FAILS);
        throwingCheck = armed.remove(Op.SECOND_STAGE_THROWS);
        final Object began = call(lss, "beginCheck");
        try {
            final boolean routed = switch (op) {
                case FINGER -> (boolean) call(route, "routeToDecoyWithCredential", new LockscreenCredential());
                case RETURN -> call(back, "maybeRouteToRealUser", new LockscreenCredential(), 10, callback) != null;
                default -> call(route, "routeToDecoy", new LockscreenCredential(), callback, true) != null;
            };
            if (routed) {
                routedChecks.add(checkSeq);
            }
            if ((failedCheck || throwingCheck) && routed) {
                broken = "a check that failed routes";
            }
        } catch (InvocationTargetException e) {
            // the caller gets the error of the check, and no switch
            if (!(throwingCheck && e.getCause() instanceof CheckError)) {
                throw e;
            }
        } finally {
            if (began != null) {
                call(lss, "endCheck", began);
            }
        }
        endedChecks.add(checkSeq);
        if (failedCheck || throwingCheck) {
            mintCheckOfFailedRoute = checkSeq;
        }
        armed.clear();
    }

    /** SystemUI takes what it can of the switch. */
    private void redeem() throws Exception {
        final String got = (uc.consumeDecoySwitchAuthorization(mintTarget) ? "F" : "")
                + ((int) call(uc, "consumeDecoySwitchAuthorizationForBouncerSkip", mintTarget, Long.MAX_VALUE) == 1
                        ? "B" : "")
                + (uc.consumeDecoySwitchAuthorizationForActiveDismiss(mintTarget) ? "D" : "");
        if (mintSeq >= 0) {
            if (!got.isEmpty() && mintSeq < lockSeq) {
                broken = "a check from before a lock opens the keyguard";
            } else if (!got.isEmpty() && mintSeq == mintCheckOfFailedRoute) {
                broken = mintTarget == 10 ? "a route that failed leaves a grant" : "a return that failed leaves a grant";
            } else if (!redeemed && mintAt > Math.max(lockAt, droppedAt) && mintSeq != mintCheckOfFailedRoute
                    && !got.equals("FBD")) {
                broken = "a check that began after the last lock does not open";
            }
        }
        redeemed = true;
    }

    void lock() {
        lockSeq = ++seq;
        lockAt = now;
        try {
            call(uc, "dropDecoySwitchAuthorizations", now);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private void cross(Op lockOp, Op hintOp) {
        if (lockOp != null && armed.remove(lockOp)) {
            lock();
        }
        if (hintOp != null && armed.remove(hintOp)) {
            runHint();
        }
    }

    /**
     * The hint thread goes on, on a thread of its own: it has no check of its own there. It comes back here when its
     * task ends or stands inside its mint. While one stands, the thread does nothing else.
     */
    private boolean runHint() {
        if (stalled != null) {
            resume.release();
        } else {
            final Runnable task = hintThread.poll();
            if (task == null) {
                return false;
            }
            final Thread thread = new Thread(() -> {
                try {
                    task.run();
                } catch (Throwable e) {
                    thrown[0] = e;
                } finally {
                    if (stalled == Thread.currentThread()) {
                        stalled = null;
                    }
                    atRest.release();
                }
            });
            thread.start();
        }
        atRest.acquireUninterruptibly();
        if (thrown[0] != null) {
            throw new AssertionError(thrown[0]);
        }
        return true;
    }

    private void stall(Op op) {
        if (Thread.currentThread() != walker && armed.remove(op)) {
            stalled = Thread.currentThread();
            resume = new Semaphore(0);
            atRest.release();
            resume.acquireUninterruptibly();
            if (ended) {
                throw new CheckError(); // the walk is over: the thread goes no further
            }
        }
    }

    private void end() {
        ended = true;
        if (stalled != null) {
            resume.release();
            atRest.acquireUninterruptibly();
        }
    }

    void post(Handler handler, Runnable task) {
        if (handler.queue == null) {
            return; // the switch itself, on the lock settings handler
        }
        final long[] of = running.get();
        handler.queue.add(() -> {
            running.set(of);
            task.run();
        });
    }

    ArrayDeque<Runnable> hintThread() {
        return hintThread;
    }

    VerifyCredentialResponse verify(ICheckCredentialProgressCallback callback) throws Exception {
        cross(Op.LOCK_BEFORE_FIRST_STAGE, null);
        if (callback != null) {
            callback.onCredentialVerified();
        }
        cross(Op.LOCK_AFTER_FIRST_STAGE, Op.HINT_AFTER_FIRST_STAGE);
        if (throwingCheck) {
            throw new CheckError();
        }
        return new VerifyCredentialResponse(!failedCheck);
    }

    void unlockWait() {
        cross(Op.LOCK_AT_UNLOCK_WAIT, Op.HINT_AT_UNLOCK_WAIT);
    }

    /** The route waits for the hint thread: it gets there, stands in its mint, or is too late. */
    void hintAwait() {
        if (!armed.contains(Op.HINT_SLOW)) {
            runHint();
        }
        // A thread that stands inside a monitor is waited for, however slow: the route would block on it.
        while (stalled != null && holdsMonitor(stalled)) {
            runHint();
        }
    }

    private static boolean holdsMonitor(Thread thread) {
        return ManagementFactory.getThreadMXBean()
                .getThreadInfo(new long[] {thread.getId()}, true, false)[0].getLockedMonitors().length > 0;
    }

    int mint(String method, int user, int target, Object[] args) {
        cross(Op.LOCK_BEFORE_MINT, null);
        final long[] of = running.get();
        // It would take the place of the switch that the route has made since, and lock the device.
        if (Thread.currentThread() != walker && endedChecks.contains(of[0])) {
            broken = "a hint that starts after its route ended still authorizes";
        }
        stall(Op.HINT_STALLS_BEFORE_MINT);
        mintSeq = of[0];
        mintAt = of[1];
        mintTarget = target;
        redeemed = false;
        final int id;
        try {
            final Object[] all = new Object[1 + args.length];
            all[0] = user;
            System.arraycopy(args, 0, all, 1, args.length);
            id = (int) call(uc, method, all);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        // A newer authorization takes the place of a late one.
        lateMint = Thread.currentThread() != walker && endedChecks.contains(of[0]) ? ++seq : 0;
        stall(Op.HINT_STALLS_AFTER_MINT);
        return id;
    }

    void drop(long checkStartedAtMillis) {
        droppedAt = Math.max(droppedAt, checkStartedAtMillis);
        try {
            call(uc, "dropDecoySwitchAuthorizations", checkStartedAtMillis);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** The lock of a switch that is given up. */
    void lockForSwitch() {
        if (Thread.currentThread() != walker && routedChecks.contains(running.get()[0])) {
            broken = "a hint locks the device under a switch that its route made";
        }
        lock();
    }

    void giveUp(int switchId) {
        uc.giveUpAuthorizedSwitch(switchId);
    }

    /** Calls a cut method by its name, with as many arguments as it takes; null when the source has none. */
    static Object call(Object on, String name, Object... args) throws Exception {
        for (Method m : on.getClass().getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                m.setAccessible(true);
                return m.invoke(on, Arrays.copyOf(args, m.getParameterCount()));
            }
        }
        return null;
    }

    public static void main(String[] args) {
        final int walks = args.length > 0 ? Integer.parseInt(args[0]) : 20000;
        System.exit(StateWalk.run(DecoyRouteWalk::new, List.of(Op.values()), walks, 16, Map.of()) == 0 ? 0 : 1);
    }
}

// The world that the cut methods see. Each stub holds a signature and hands the event to the walk.

@interface GuardedBy {
    String value();
}

@interface VisibleForTesting {}

@interface UserIdInt {}

@interface Nullable {}

final class UserHandle {
    static final int USER_NULL = -10000, USER_SYSTEM = 0;
}

final class UserInfo {
    final String userType = "decoy";
    final boolean partial = false;
}

final class UserManager {
    static final String USER_TYPE_FULL_OBLIVIOS_DECOY = "decoy";
}

class UserManagerInternal {
    UserInfo getUserInfo(int id) {
        return new UserInfo();
    }
}

final class LockPatternUtils {
    static final int SWITCH_NOT_AUTHORIZED = 0, SWITCH_GRANTED = 1, SWITCH_REFUSED = 2;
    static final int USER_DURESS_DUMMY = -1;
}

final class Injector {
    long elapsedRealtime() {
        return DecoyRouteWalk.world.now;
    }

    UserManagerInternal getUserManagerInternal() {
        return new UserManagerInternal();
    }
}

final class SystemClock {
    static long elapsedRealtime() {
        return DecoyRouteWalk.world.now;
    }
}

final class Binder {
    static long clearCallingIdentity() {
        return 0;
    }

    static void restoreCallingIdentity(long token) {}
}

final class RemoteException extends Exception {}

final class ActivityManager {
    static int getCurrentUser() {
        return 0;
    }
}

final class ActivityManagerInternal {
    int authorizeDecoySwitchKeyguardSkip(int target) {
        return DecoyRouteWalk.world.mint("authorizeDecoySwitchKeyguardSkip", target, target, new Object[0]);
    }

    int authorizeDecoySwitchKeyguardSkip(int target, long checkStartedAtMillis) {
        return DecoyRouteWalk.world.mint("authorizeDecoySwitchKeyguardSkip", target, target,
                new Object[] {checkStartedAtMillis});
    }

    int authorizeRealUserSwitchKeyguardSkip(int caller) {
        return DecoyRouteWalk.world.mint("authorizeRealUserSwitchKeyguardSkip", caller, 0, new Object[0]);
    }

    int authorizeRealUserSwitchKeyguardSkip(int caller, long checkStartedAtMillis) {
        return DecoyRouteWalk.world.mint("authorizeRealUserSwitchKeyguardSkip", caller, 0,
                new Object[] {checkStartedAtMillis});
    }

    void giveUpAuthorizedSwitch(int switchId) {
        DecoyRouteWalk.world.giveUp(switchId);
    }

    void dropDecoySwitchAuthorizations(long lockedAtMillis) {
        DecoyRouteWalk.world.drop(lockedAtMillis);
    }
}

/** The error of a check that fails halfway. */
final class CheckError extends RuntimeException {}

final class LocalServices {
    static <T> T getService(Class<T> type) {
        return type.cast(type == ActivityManagerInternal.class ? new ActivityManagerInternal()
                : new UserManagerInternal());
    }
}

final class Process {
    static final int THREAD_PRIORITY_FOREGROUND = -2;
}

final class Handler {
    final ArrayDeque<Runnable> queue;

    Handler(ArrayDeque<Runnable> queue) {
        this.queue = queue;
    }

    void post(Runnable task) {
        DecoyRouteWalk.world.post(this, task);
    }
}

final class HandlerThread {
    HandlerThread(String name, int priority) {}

    void start() {}

    Handler getThreadHandler() {
        return new Handler(DecoyRouteWalk.world.hintThread());
    }
}

final class CountDownLatch {
    CountDownLatch(int count) {}

    void countDown() {}

    boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        DecoyRouteWalk.world.hintAwait();
        return true;
    }
}

final class Slog {
    static void d(String tag, String message) {}

    static void w(String tag, String message) {}

    static void w(String tag, String message, Throwable cause) {}
}

final class Settings {
    static final class Global {
        static int getInt(Object resolver, String name, int def) {
            return def;
        }
    }
}

final class Context {
    Object getContentResolver() {
        return null;
    }
}

interface ICheckCredentialProgressCallback {
    void onCredentialVerified() throws RemoteException;

    abstract class Stub implements ICheckCredentialProgressCallback {}
}

final class LockscreenCredential {}

final class VerifyCredentialResponse {
    static final VerifyCredentialResponse OK = new VerifyCredentialResponse(true);
    private final boolean matched;

    VerifyCredentialResponse(boolean matched) {
        this.matched = matched;
    }

    boolean isMatched() {
        return matched;
    }
}

final class DecoyProfileState {
    final int decoyUserId = 10;

    static DecoyProfileState maybeGet(Object storage) {
        return new DecoyProfileState();
    }
}

final class SpManager {
    void verifySpecialUserCredential(int user, Object gateKeeper, LockscreenCredential credential, Object callback) {}
}

/** What LockSettingsService offers the route, beside the cut methods. */
class LockSettingsStubs {
    Handler mHandler;
    final ThreadLocal<Boolean> mDecoyUnlockDoesNotWait = new ThreadLocal<>();
    final ThreadLocal<Boolean> mDecoyCheckWithoutReturnRoute = new ThreadLocal<>();

    Object getGateKeeperService() {
        return null;
    }

    VerifyCredentialResponse doVerifyCredentialInner(LockscreenCredential credential, int userId,
            ICheckCredentialProgressCallback callback, int flags) {
        try {
            return DecoyRouteWalk.world.verify(callback);
        } catch (CheckError e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    VerifyCredentialResponse verifyPrimaryCredentialNoRouting(LockscreenCredential credential, int userId,
            ICheckCredentialProgressCallback callback) {
        return doVerifyCredentialInner(credential, userId, callback, 0);
    }
}

/** What ReturnToRealUserHelper offers its cut methods. */
class ReturnStubs {
    static final String TAG = "return";
    LockSettingsServiceCut lockSettingsService;
    final Object lockSettingsStorage = null;
    final Context context = new Context();

    void performRealUserSwitch(int switchId) {}
}

/** What DecoyProfileHelper offers its cut methods. */
class RouteStubs {
    static final String TAG = "route";
    LockSettingsServiceCut lockSettingsService;
    final Object lockSettingsStorage = null;
    final SpManager spManager = new SpManager();
    final Context context = new Context();

    static void warnRoute(String message) {}

    static void warnRoute(String message, Throwable cause) {}

    static void awaitDecoyUnlocked(int decoyUserId) {
        DecoyRouteWalk.world.unlockWait();
    }

    void applyOwnerLookToDecoy(int decoyUserId, int switchId) {}

    void performDecoySwitch(int decoyUserId, int realUserId, int switchId) {}
}
