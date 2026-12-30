package com.android.server.am;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.oblivios.test.StateWalk;

/**
 * The route of a duress PIN and of the duress finger to the decoy, on the real methods of DecoyProfileHelper, with a
 * lock of the device at each point where one can cross it, and the hint thread running at each point where it can.
 *
 * <p>Not covered: the time between the touch of the finger and the start of its check, the return route, a second
 * check while one is under way, the switch itself and the wait for the decoy's storage.
 */
public final class DecoyRouteWalk implements StateWalk.World<DecoyRouteWalk.Op> {
    enum Op {
        TYPED, TYPED_NO_CALLBACK, FINGER, LOCK, TICK, REDEEM, HINT_RUNS,
        // armed for the next check
        LOCK_BEFORE_FIRST_STAGE, LOCK_AFTER_FIRST_STAGE, LOCK_AT_UNLOCK_WAIT, LOCK_BEFORE_MINT,
        HINT_AFTER_FIRST_STAGE, HINT_AT_UNLOCK_WAIT, HINT_SLOW, SECOND_STAGE_FAILS
    }

    static DecoyRouteWalk world;

    long now = 1000;
    private long seq;
    private long lockSeq;
    private long lockAt;
    private long checkSeq;
    private long checkAt;
    /** The check that the running code belongs to; a task of the hint thread belongs to the check that posted it. */
    private long runningSeq;
    private long runningAt;
    private long mintSeq = -1;
    private long mintAt = -1;
    private boolean redeemed = true;
    private boolean failedCheck;
    private long mintCheckOfFailedRoute = -1;
    private final ArrayDeque<Runnable> hintThread = new ArrayDeque<>();
    private final java.util.EnumSet<Op> armed = java.util.EnumSet.noneOf(Op.class);
    private String broken;

    private final UserControllerCut uc = new UserControllerCut();
    private final LockSettingsServiceCut lss = new LockSettingsServiceCut();
    private final RouteCut route = new RouteCut();

    DecoyRouteWalk() {
        world = this;
        lss.mHandler = new Handler(null);
        route.lockSettingsService = lss;
    }

    @Override
    public boolean step(Op op) throws Exception {
        world = this;
        switch (op) {
            case TYPED -> check(true, new ICheckCredentialProgressCallback.Stub() {
                @Override
                public void onCredentialVerified() {}
            });
            case TYPED_NO_CALLBACK -> check(true, null);
            case FINGER -> check(false, null);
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
        return broken;
    }

    /** One check of the decoy credential, as its caller in LockSettingsService runs it. */
    private void check(boolean typed, ICheckCredentialProgressCallback callback) throws Exception {
        checkSeq = runningSeq = ++seq;
        checkAt = runningAt = now;
        failedCheck = armed.remove(Op.SECOND_STAGE_FAILS);
        final Object began = call(lss, "beginCheck");
        try {
            final boolean routed = typed
                    ? call(route, "routeToDecoy", new LockscreenCredential(), callback, true) != null
                    : (boolean) call(route, "routeToDecoyWithCredential", new LockscreenCredential());
            if (failedCheck && routed) {
                broken = "a check that failed routes to the decoy";
            }
        } finally {
            if (began != null) {
                call(lss, "endCheck", began);
            }
        }
        if (failedCheck) {
            mintCheckOfFailedRoute = checkSeq;
        }
        armed.clear();
    }

    /** SystemUI takes what it can of the switch. */
    private void redeem() throws Exception {
        final String got = (uc.consumeDecoySwitchAuthorization(10) ? "F" : "")
                + ((int) call(uc, "consumeDecoySwitchAuthorizationForBouncerSkip", 10, Long.MAX_VALUE) == 1 ? "B" : "")
                + (uc.consumeDecoySwitchAuthorizationForActiveDismiss(10) ? "D" : "");
        if (mintSeq >= 0) {
            if (!got.isEmpty() && mintSeq < lockSeq) {
                broken = "a check from before a lock opens the keyguard";
            } else if (!got.isEmpty() && mintSeq == mintCheckOfFailedRoute) {
                broken = "a route that failed leaves a grant";
            } else if (!redeemed && mintAt > lockAt && mintSeq != mintCheckOfFailedRoute && !got.equals("FBD")) {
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

    /** The hint thread runs its posted task, on a thread of its own: it has no check of its own there. */
    private boolean runHint() {
        final Runnable task = hintThread.poll();
        if (task == null) {
            return false;
        }
        final Thread thread = new Thread(task);
        final Throwable[] thrown = new Throwable[1];
        thread.setUncaughtExceptionHandler((t, e) -> thrown[0] = e);
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        if (thrown[0] != null) {
            throw new AssertionError(thrown[0]);
        }
        return true;
    }

    void post(Handler handler, Runnable task) {
        if (handler.queue == null) {
            return; // the switch itself, on the lock settings handler
        }
        final long ofSeq = runningSeq;
        final long ofAt = runningAt;
        handler.queue.add(() -> {
            final long backSeq = runningSeq;
            final long backAt = runningAt;
            runningSeq = ofSeq;
            runningAt = ofAt;
            try {
                task.run();
            } finally {
                runningSeq = backSeq;
                runningAt = backAt;
            }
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
        return new VerifyCredentialResponse(!failedCheck);
    }

    void unlockWait() {
        cross(Op.LOCK_AT_UNLOCK_WAIT, Op.HINT_AT_UNLOCK_WAIT);
    }

    void hintAwait() {
        if (!armed.contains(Op.HINT_SLOW)) {
            runHint();
        }
    }

    int mint(int target, Object[] args) {
        cross(Op.LOCK_BEFORE_MINT, null);
        mintSeq = runningSeq;
        mintAt = runningAt;
        redeemed = false;
        try {
            final Object[] all = new Object[1 + args.length];
            all[0] = target;
            System.arraycopy(args, 0, all, 1, args.length);
            return (int) call(uc, "authorizeDecoySwitchKeyguardSkip", all);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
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
        // Open: a hint thread that is more than the wait of awaitMinted late mints after the route gave up.
        final Map<String, String> known = Map.of("a route that failed leaves a grant", "REB-196");
        System.exit(StateWalk.run(DecoyRouteWalk::new, List.of(Op.values()), walks, 16, known) == 0 ? 0 : 1);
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
        return DecoyRouteWalk.world.mint(target, new Object[0]);
    }

    int authorizeDecoySwitchKeyguardSkip(int target, long checkStartedAtMillis) {
        return DecoyRouteWalk.world.mint(target, new Object[] {checkStartedAtMillis});
    }

    void giveUpAuthorizedSwitch(int switchId) {
        DecoyRouteWalk.world.giveUp(switchId);
    }
}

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
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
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
