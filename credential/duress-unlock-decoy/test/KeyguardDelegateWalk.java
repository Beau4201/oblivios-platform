// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test;

import android.app.ActivityManagerInternal;
import android.app.ActivityTaskManager;
import android.app.AuthorizedSwitch;
import android.app.trust.TrustManager;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.UserHandle;

import com.android.internal.policy.IKeyguardDrawnCallback;
import com.android.internal.policy.IKeyguardService;
import com.android.internal.policy.IKeyguardStateCallback;
import com.android.internal.policy.KeyguardState;
import com.android.internal.widget.LockPatternUtils;
import com.android.server.LocalServices;
import com.android.server.am.AuthorizedSwitchInFlight;
import com.android.server.grab.GrabDetectionService;
import com.android.server.policy.keyguard.AutoReboot;
import com.android.server.policy.keyguard.KeyguardServiceDelegate;
import com.android.server.policy.keyguard.UsbPortSecurityHooks;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Any order of locks, reports, switches and deaths of SystemUI on the real KeyguardServiceDelegate, with the real
 * KeyguardReportOrder, OrderedCalls and AuthorizedSwitchInFlight below it (REB-107, REB-108). SwitchOrderWalk judges those
 * three with a delegate of its own; this one judges the wiring.
 *
 * Another thread crosses the class at a call that it makes: an event of the kind X_CROSSES is done inside the next such
 * call. It is left out where that thread would wait for a lock of the one that it crosses.
 */
public final class KeyguardDelegateWalk {
    private static final int OWNER = 0;
    private static final int DECOY = 10;
    private static final int USER_NULL = -10000;

    enum Op {
        LOCK_NOW, TIMEOUT, HANDLER, UI_LOCKS, UI_LOCKS_ITSELF, OWN_CREDENTIAL, UI_LEAVES_FOR_SWITCH, REPORT, LATE_REPORT, WINDOWS,
        SWITCH, USER_CHANGES, FOREGROUND, GIVE_UP, UI_DIES, UI_CONNECTS, UNSECURED, SECURED,
        REPORT_CROSSES, LATE_REPORT_CROSSES, HANDLER_CROSSES, LOCK_NOW_CROSSES, GIVE_UP_CROSSES, UI_LOCKS_CROSSES
    }

    private record Report(boolean showing, int userId, int lock) {}

    /** What SystemUI tells the window manager; {@code opener} is the user whose own credential opened it. */
    private record Front(boolean showing, int lock, int opener) {}

    /** A thread of system_server and the locks that others hold it up with. */
    private static final class Runner {
        final boolean isHandler;
        boolean holdsTimeout;

        Runner(boolean isHandler) {
            this.isHandler = isHandler;
        }
    }

    private static final class Phone implements StateWalk.World<Op>, Context, ActivityManagerInternal, Handler,
            KeyguardServiceDelegate.StateCallback {
        private final AuthorizedSwitchInFlight inFlight = new AuthorizedSwitchInFlight();
        private final KeyguardServiceDelegate delegate;
        private final Object reportOrder;
        private ServiceConnection connection;

        // system_server
        private final Deque<Runnable> handler = new ArrayDeque<>();
        private final Deque<Runner> runners = new ArrayDeque<>();
        private final Deque<Op> crossing = new ArrayDeque<>();
        private boolean lockPosted;
        private boolean lockUnsent;
        private int current = OWNER;
        private int foreground = OWNER;
        private AuthorizedSwitch last;
        private boolean lastOver = true;
        private boolean ownerIsSecure = true;

        // SystemUI
        private Ui ui;
        private IKeyguardStateCallback callback;
        private boolean unlocked;
        private int opener = USER_NULL;
        private int answered;
        private int exitLocks;
        private int locksOfUi;
        private final Deque<Integer> requests = new ArrayDeque<>();
        private final Deque<Report> reports = new ArrayDeque<>();
        private final Deque<Report> late = new ArrayDeque<>();

        // The window manager
        private final Deque<Front> fronts = new ArrayDeque<>();
        private boolean inFront = true;
        private Front held;
        private int gaveUpAt = -1;

        // What the receivers have been told last: the window policy, auto reboot, grab detection, the USB ports.
        private final boolean[] told = {true, true, true, true};
        private int tells;
        private boolean owedToNextUi;
        private int lastNumber;
        private int needed;
        private boolean openUntilSent;
        private boolean openBeforeChange;
        private final Map<Integer, Integer> openedAfter = new HashMap<>();
        private String wrong;

        Phone() {
            LocalServices.SERVICES.put(ActivityManagerInternal.class, this);
            LocalServices.SERVICES.put(GrabDetectionService.class, (GrabDetectionService) s -> tell(2, s));
            AutoReboot.sTold = (s, user) -> tell(1, s);
            UsbPortSecurityHooks.sTold = (s, user) -> tell(3, s);
            LockPatternUtils.sSecure = user -> {
                call();
                return ownerIsSecure || user != OWNER;
            };
            ActivityTaskManager.sService = (keyguard, aod) -> fronts.add(new Front(keyguard, answered, USER_NULL));
            delegate = new KeyguardServiceDelegate(this, this);
            try {
                final Field order = KeyguardServiceDelegate.class.getDeclaredField("mReportOrder");
                order.setAccessible(true);
                reportOrder = order.get(delegate);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            delegate.bindService(this, this);
            as(true, this::connect);
        }

        // ---- the threads

        private void as(boolean isHandler, Runnable work) {
            runners.push(new Runner(isHandler));
            work.run();
            runners.pop();
        }

        private boolean timeoutIsHeld() {
            return runners.stream().anyMatch(r -> r.holdsTimeout);
        }

        /** The class calls out: here another thread can cross it. */
        private void call() {
            if (crossing.isEmpty() || Thread.holdsLock(reportOrder)) {
                return;
            }
            final Op op = crossing.peek();
            final boolean fits = switch (op) {
                case HANDLER -> runners.stream().noneMatch(r -> r.isHandler);
                case LOCK_NOW, GIVE_UP -> !timeoutIsHeld();
                default -> true;
            };
            if (fits) {
                crossing.remove();
                step(op);
            }
        }

        // ---- what the class calls

        private void tell(int receiver, boolean showing) {
            if (Thread.holdsLock(reportOrder) || runners.peek().holdsTimeout) {
                wrong = "a receiver is called under a lock";
            }
            call();
            told[receiver] = showing;
            tells++;
            call();
        }

        @Override
        public void onShowingChanged() {
            // It looks for itself, and not at what it is told.
            tell(0, delegate.isShowing());
        }

        @Override
        public void onTrustedChanged() {}

        @Override
        public void onDrawn() {}

        @Override
        public void onKeyguardServiceConnected() {
            call();
        }

        @Override
        public AuthorizedSwitch getAuthorizedSwitchInFlight() {
            return inFlight.get();
        }

        @Override
        public int getCurrentUserId() {
            return current;
        }

        @Override
        public boolean onKeyguardLeft() {
            return inFlight.left();
        }

        @Override
        public void releaseKeyguardExitHeldForLock() {
            call();
            release();
        }

        @Override
        public <T> T getSystemService(Class<T> c) {
            return c.cast((TrustManager) this::call);
        }

        @Override
        public boolean bindServiceAsUser(Intent i, ServiceConnection c, int flags, Handler h, UserHandle u) {
            connection = c;
            return true;
        }

        @Override
        public boolean post(Runnable r) {
            return handler.add(r);
        }

        /** One process of SystemUI. */
        private final class Ui implements IKeyguardService {
            @Override
            public void restoreKeyguardState(KeyguardState s, IKeyguardStateCallback c, IKeyguardDrawnCallback d,
                    boolean timeout, Bundle options, int lockRequest) {
                if (owedToNextUi && !timeout) {
                    wrong = "a lock from while there was no SystemUI is forgotten";
                }
                owedToNextUi = false;
                number(lockRequest, timeout);
                call();
                callback = c;
                answered = lockRequest;
                if (timeout) {
                    answered = 0;
                    requests.add(lockRequest);
                }
                moved();
            }

            @Override
            public void doKeyguardTimeout(Bundle options, int lockRequest) {
                number(lockRequest, true);
                call();
                if (ui == this) {
                    requests.add(lockRequest);
                }
            }

            @Override
            public void setCurrentUser(int userId) {
                call();
            }
        }

        private void number(int lockRequest, boolean locks) {
            if (lockRequest <= lastNumber) {
                wrong = "a lock request has the number of an earlier one";
            }
            lastNumber = lockRequest;
            // A lock that goes out answers each that was asked for so far, also one whose runnable still follows.
            lockUnsent &= !locks;
            needed = lockUnsent ? lockRequest + 1 : lockRequest;
            openUntilSent = false;
        }

        // ---- the window manager

        private void exit(Front front) {
            if (front.opener != foreground && front.lock < gaveUpAt
                    && openedAfter.getOrDefault(foreground, -1) < gaveUpAt) {
                wrong = "the windows of a user show after the lock of a switch that was given up";
            }
            inFront = false;
        }

        private void release() {
            if (held != null && inFlight.awaited(false) == null) {
                final Front front = held;
                held = null;
                exit(front);
            }
        }

        // ---- SystemUI

        private void moved() {
            fronts.add(new Front(!unlocked, answered, unlocked ? opener : USER_NULL));
            reports.add(new Report(!unlocked, current, answered));
        }

        private void connect() {
            ui = new Ui();
            unlocked = false;
            locksOfUi++;
            connection.onServiceConnected(null, ui);
        }

        private void deliver(Deque<Report> from) {
            final Report r = from.poll();
            as(false, () -> {
                try {
                    callback.onShowingStateChanged(r.showing, r.userId, r.lock);
                    callback.onInputRestrictedStateChanged(r.showing);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        }

        private void lockNow() {
            as(false, () -> {
                runners.peek().holdsTimeout = true;
                openUntilSent = !delegate.isShowing();
                delegate.onLockWanted();
                lockUnsent = true;
                needed = lastNumber + 1;
                if (!lockPosted) {
                    lockPosted = true;
                    handler.add(this::timeout);
                }
                runners.peek().holdsTimeout = false;
            });
        }

        /** On the handler, under the lock of the timeout, as PhoneWindowManager.ScreenLockTimeout. */
        private void timeout() {
            runners.peek().holdsTimeout = true;
            // From here on another lock that is asked for waits for this one.
            lockPosted = false;
            delegate.doKeyguardTimeout(null);
            if (ui == null) {
                // The next SystemUI gets it when it connects.
                owedToNextUi = true;
                needed = lastNumber + 1;
            }
            runners.peek().holdsTimeout = false;
        }

        @Override
        public boolean step(Op op) {
            switch (op) {
                case REPORT_CROSSES:
                    return cross(Op.REPORT);
                case LATE_REPORT_CROSSES:
                    return cross(Op.LATE_REPORT);
                case HANDLER_CROSSES:
                    return cross(Op.HANDLER);
                case LOCK_NOW_CROSSES:
                    return cross(Op.LOCK_NOW);
                case GIVE_UP_CROSSES:
                    return cross(Op.GIVE_UP);
                case UI_LOCKS_CROSSES:
                    return cross(Op.UI_LOCKS);
                case LOCK_NOW:
                    lockNow();
                    return true;
                case TIMEOUT:
                    if (lockPosted || runners.size() > 0) {
                        return false;
                    }
                    as(true, this::timeout);
                    return true;
                case HANDLER: {
                    final Runnable r = handler.poll();
                    if (r == null) {
                        return false;
                    }
                    as(true, r);
                    return true;
                }
                case UI_LOCKS:
                    if (ui == null || requests.isEmpty()) {
                        return false;
                    }
                    answered = requests.poll();
                    // fall through
                case UI_LOCKS_ITSELF:
                    if (ui == null) {
                        return false;
                    }
                    unlocked = false;
                    opener = USER_NULL;
                    locksOfUi++;
                    moved();
                    return true;
                case OWN_CREDENTIAL:
                    if (ui == null || unlocked || current != foreground || inFlight.get() != null) {
                        return false;
                    }
                    unlocked = true;
                    opener = current;
                    openedAfter.merge(current, answered, Math::max);
                    moved();
                    return true;
                case SWITCH:
                    if (unlocked || current != foreground) {
                        return false;
                    }
                    last = inFlight.begin(current == OWNER ? DECOY : OWNER);
                    lastOver = false;
                    exitLocks = locksOfUi;
                    openedAfter.merge(last.userId(), needed, Math::max);
                    return true;
                case UI_LEAVES_FOR_SWITCH:
                    if (ui == null || last == null || unlocked || exitLocks != locksOfUi || last.userId() == current) {
                        return false;
                    }
                    unlocked = true;
                    opener = USER_NULL;
                    moved();
                    return true;
                case USER_CHANGES:
                    if (lastOver || current != foreground) {
                        return false;
                    }
                    openBeforeChange = !delegate.isShowing();
                    current = last.userId();
                    as(false, () -> delegate.setCurrentUser(current));
                    if (ui != null) {
                        reports.add(new Report(!unlocked, current, answered));
                    }
                    return true;
                case FOREGROUND:
                    if (current == foreground) {
                        return false;
                    }
                    foreground = current;
                    inFlight.applied(current);
                    release();
                    if (last.userId() == current) {
                        lastOver = true;
                    }
                    as(false, delegate::onUserInForeground);
                    return true;
                case GIVE_UP:
                    // Another user change under way goes on; this walk gives up only what has not begun to change.
                    if (lastOver || current != foreground) {
                        return false;
                    }
                    lastOver = true;
                    inFlight.giveUp(last.id(), () -> {
                        lockNow();
                        if (!(unlocked && opener == foreground)) {
                            gaveUpAt = needed;
                        }
                    });
                    return true;
                case REPORT:
                    if (reports.isEmpty()) {
                        return false;
                    }
                    deliver(reports);
                    return true;
                case LATE_REPORT:
                    if (late.isEmpty()) {
                        return false;
                    }
                    deliver(late);
                    return true;
                case UI_DIES:
                    if (ui == null || runners.size() > 0) {
                        return false;
                    }
                    late.addAll(reports);
                    reports.clear();
                    requests.clear();
                    ui = null;
                    unlocked = false;
                    locksOfUi++;
                    final boolean wasLocked = delegate.isShowing() && handler.isEmpty() && crossing.isEmpty();
                    tells = 0;
                    as(true, () -> connection.onServiceDisconnected(null));
                    if (wasLocked && tells > 0) {
                        wrong = "a death of SystemUI starts the time of Auto-Reboot again";
                    }
                    needed = lastNumber + 1;
                    return true;
                case UI_CONNECTS:
                    if (ui != null) {
                        return false;
                    }
                    as(true, this::connect);
                    return true;
                case UNSECURED:
                    if (!ownerIsSecure) {
                        return false;
                    }
                    ownerIsSecure = false;
                    return true;
                case SECURED:
                    if (ownerIsSecure) {
                        return false;
                    }
                    ownerIsSecure = true;
                    return true;
                case WINDOWS: {
                    final Front front = fronts.poll();
                    if (front == null) {
                        return false;
                    }
                    if (front.showing) {
                        held = null;
                        inFront = true;
                    } else if (inFront) {
                        if (inFlight.awaited(false) == null) {
                            exit(front);
                        } else {
                            held = front;
                        }
                    }
                    return true;
                }
                default:
                    throw new AssertionError(op);
            }
        }

        private boolean cross(Op op) {
            // A crossing thread can be crossed itself.
            return crossing.size() < 3 && crossing.add(op);
        }

        @Override
        public String broken() {
            if (wrong != null) {
                return wrong;
            }
            final boolean showing = delegate.isShowing();
            if (showing) {
                openUntilSent = openBeforeChange = false;
            } else {
                if (ui == null) {
                    return "the keyguard counts as gone while there is no SystemUI";
                }
                if (foreground != current && !openBeforeChange) {
                    return "the keyguard counts as gone before the user is in front";
                }
                if (openedAfter.getOrDefault(current, -1) < needed && !openUntilSent && ownerIsSecure) {
                    return "a user counts as open after a lock";
                }
            }
            if (showing && !delegate.isInputRestricted()) {
                return "input is free while the keyguard shows";
            }
            final boolean quiet = ui != null && reports.isEmpty() && handler.isEmpty() && requests.isEmpty();
            // A lock is told as soon as it goes out, before SystemUI has reported it, and so is its death (REB-128).
            if (quiet || (showing && handler.isEmpty())) {
                for (boolean t : told) {
                    if (t != showing) {
                        return showing ? "a receiver takes a locked device for an open one"
                                : "a receiver takes an open device for a locked one";
                    }
                }
            }
            if (quiet && !unlocked && !showing) {
                return "a lock of SystemUI itself does not count";
            }
            if (quiet && lastOver && current == foreground && unlocked && showing
                    && openedAfter.getOrDefault(current, -1) >= needed) {
                return "an open user keeps counting as locked";
            }
            if (quiet && fronts.isEmpty() && held != null && !showing) {
                return "an exit waits for a lock that is carried out";
            }
            return null;
        }
    }

    private KeyguardDelegateWalk() {}

    public static void main(String[] args) {
        final int walks = args.length == 0 ? 200_000 : Integer.parseInt(args[0]);
        final int problems = StateWalk.run(Phone::new, Arrays.asList(Op.values()), walks, 30, Map.of());
        System.exit(problems == 0 ? 0 : 1);
    }
}
