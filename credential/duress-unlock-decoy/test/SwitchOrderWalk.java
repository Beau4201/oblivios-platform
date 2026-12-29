// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test;

import android.app.AuthorizedSwitch;

import com.android.server.am.AuthorizedSwitchInFlight;
import com.android.server.policy.keyguard.KeyguardReportOrder;
import com.android.server.policy.keyguard.OrderedCalls;
import com.android.server.wm.HeldExit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Any order of switches, locks, reports and deaths of SystemUI on the real AuthorizedSwitchInFlight and
 * KeyguardReportOrder (REB-82 to REB-85). SystemUI is a model: it carries lock requests out one by one, reports from two
 * sources that nothing orders between them, and leaves the lock screen for an authorized switch before the user changes.
 *
 * The world keeps by itself which user opened the device after which lock. It never asks the two classes for that.
 */
public final class SwitchOrderWalk {
    private static final int OWNER = 0;
    private static final int DECOY = 10;
    private static final int OTHER = 11;
    private static final int USER_NULL = -10000;

    enum Op {
        SWITCH_TO_DECOY, SWITCH_TO_OWNER, UI_LEAVES_EARLY, UI_SELECTS, START, PREPARE, FOREGROUND,
        GIVE_UP_LAST, GIVE_UP_FIRST, GIVE_UP_WITH_REPORT, TIME_RUNS_OUT, LOCK_TIMEOUT, SEND_LOCK, UI_LOCKS, UI_FALLS_ASLEEP,
        OWN_CREDENTIAL, FIRST_SOURCE, SECOND_SOURCE, SECOND_SOURCE_LOOKS, RECHECK, UI_DIES, UI_CONNECTS, WINDOWS,
        HOLD_RUNS_OUT, OTHER_USER_ARRIVES, LATE_REPORT, TELL, SETTLE
    }

    private static final List<Op> UNDER_WAY = List.of(Op.SEND_LOCK, Op.UI_LOCKS, Op.FIRST_SOURCE, Op.SECOND_SOURCE_LOOKS,
            Op.SECOND_SOURCE, Op.WINDOWS, Op.TELL, Op.START, Op.PREPARE, Op.UI_SELECTS, Op.FOREGROUND);

    private record Report(boolean showing, int userId, int lock) {}

    /**
     * What SystemUI tells the window manager, in its order: the lock screen is in front or gone, after that lock.
     * {@code opener} is the user whose own credential opened it, or USER_NULL when it left for a switch.
     */
    private record Front(boolean showing, boolean goesAway, int lock, int opener) {}

    private static final class Switch {
        final AuthorizedSwitch made;
        final int locksOfUi;
        boolean over;
        boolean arrived;

        Switch(AuthorizedSwitch made, int locksOfUi) {
            this.made = made;
            this.locksOfUi = locksOfUi;
        }
    }

    private static final class Phone implements StateWalk.World<Op> {
        private final AuthorizedSwitchInFlight inFlight = new AuthorizedSwitchInFlight();
        private final KeyguardReportOrder order = new KeyguardReportOrder(() -> {
            final AuthorizedSwitch s = inFlight.get();
            return s == null ? USER_NULL : s.userId();
        });

        // system_server
        private int current = OWNER;
        private int foreground = OWNER;
        private int starting = USER_NULL;
        private boolean lockPosted;
        private final List<Switch> switches = new ArrayList<>();

        // SystemUI
        private boolean connected = true;
        // A lock that is asked for while there is no SystemUI: the next one gets it when it connects.
        private boolean lockAtConnect;
        private int selected = OWNER;
        private boolean left;
        private boolean unlocked;
        private int answered;
        private int locksOfUi;
        private final Deque<Integer> requests = new ArrayDeque<>();
        private final Deque<Report> first = new ArrayDeque<>();
        private final Deque<Report> second = new ArrayDeque<>();
        // What a SystemUI that has died had sent: nothing orders it against the reports of the next one.
        private final Deque<Report> late = new ArrayDeque<>();
        private Report lastFirst;
        private Report lastSecond;

        // What the receivers (auto reboot, the USB ports, grab detection) are still to be told, after the decision.
        private final OrderedCalls tells = new OrderedCalls();
        private int untold;
        private boolean toldShowing = true;

        // What is true: the last request that a lock was asked with, and per user the request after which it was opened.
        private int sent;
        private int needed;
        private int locksAskedFor;
        private final Map<Integer, Integer> openedAfter = new HashMap<>();
        // The request after which a credential at the lock screen opened SystemUI, or -1. Its unlock state names no
        // user, so an authorized switch that lands on a device which was opened again after a lock lands open.
        private int credentialAfter = -1;
        // A device that was open when a lock was asked for stays so until the request goes out, as without a switch.
        private boolean openUntilSent;
        // Already counted as open when the user changed: a lock of SystemUI itself has no number, so an older report
        // of the other source can count until its own "showing" arrives. No report of the switch opened it.
        private boolean openBeforeChange;
        private String wrong;

        // The window manager: the exit that ActivityTaskManagerService holds is its own code, cut out by run.sh.
        private final Deque<Front> fronts = new ArrayDeque<>();
        private Front exiting;
        private final HeldExit windows = new HeldExit(new HeldExit.Am() {
            @Override
            public AuthorizedSwitch getAuthorizedSwitchToAwait(boolean covered) {
                return inFlight.awaited(covered);
            }

            @Override
            public AuthorizedSwitch getAuthorizedSwitchInFlight() {
                return inFlight.get();
            }

            @Override
            public void onDecoySwitchApplied(int userId) {
                inFlight.applied(userId);
            }

            @Override
            public void giveUpAuthorizedSwitch(int id) {
                if (last().made.id() == id) {
                    last().over = true;
                }
                inFlight.giveUp(id, Phone.this::lockForSwitch);
            }
        }) {
            @Override
            protected void uncovered(boolean hidden) {
                if (hidden && !wentAway) {
                    wrong = "the lock screen is hidden without its going-away";
                }
                wentAway = !hidden;
                exit(exiting);
            }
        };
        private boolean wentAway;
        // The request that the lock of a given-up switch takes: an exit from before it shows the wrong user (REB-101).
        private int gaveUpAt = -1;

        Phone() {
            order.setUser(OWNER);
            reportFirst();
        }

        private void exit(Front front) {
            // An unlock with the own credential shows that user as without a switch, a lock that crosses it included.
            if (front.opener != foreground && front.lock < gaveUpAt
                    && openedAfter.getOrDefault(foreground, -1) < gaveUpAt) {
                wrong = "the windows of a user show after the lock of a switch that was given up";
            }
            final AuthorizedSwitch running = inFlight.get();
            if (running != null && running.userId() != foreground && front.opener != foreground) {
                wrong = "the windows of a user show whom a switch is leaving";
            }
        }

        /** The keyguard counts as gone or as showing; the receivers hear of it later. */
        private void counted(boolean showing) {
            final boolean exitWaited = !showing && inFlight.left();
            untold++;
            tells.add(() -> {
                untold--;
                toldShowing = showing;
                if (exitWaited) {
                    windows.releaseKeyguardExitHeldForLock();
                }
            });
        }

        private void recheck() {
            if (order.recheck()) {
                counted(false);
            }
        }

        private void lockForSwitch() {
            askForLock();
            // An older switch can be given up after a newer one has arrived, or after the user in front opened the device
            // with the own credential. That is a lock of an open user, whose windows an exit under way can still show for
            // a moment, as at any lock.
            final boolean openByOwner = unlocked && credentialAfter >= 0 && selected == foreground;
            if (!last().arrived && !openByOwner) {
                gaveUpAt = needed;
            }
        }

        private Switch last() {
            return switches.isEmpty() ? null : switches.get(switches.size() - 1);
        }

        private Report state() {
            return new Report(!left || !unlocked, selected, answered);
        }

        /** SystemUI has left the lock screen, or shows it. */
        private void uiMoved() {
            final int opener = left && credentialAfter >= 0 ? selected : USER_NULL;
            if (left) {
                fronts.add(new Front(false, true, answered, opener));
            }
            fronts.add(new Front(!left, false, answered, opener));
            reportFirst();
        }

        private void reportFirst() {
            if (connected && !state().equals(lastFirst)) {
                lastFirst = state();
                first.add(lastFirst);
            }
        }

        private boolean deliver(Deque<Report> source) {
            final Report r = source.poll();
            if (r != null) {
                final boolean counts = order.report(r.showing, r.userId, r.lock);
                order.reportInputRestricted(r.showing);
                if (counts) {
                    counted(r.showing);
                }
            }
            return r != null;
        }

        private void opened(int userId, int lock) {
            openedAfter.merge(userId, lock, Math::max);
        }

        private void select(int userId) {
            if (selected != userId && unlocked && credentialAfter >= 0) {
                opened(userId, credentialAfter);
            }
            selected = userId;
        }

        private void askForLock() {
            openUntilSent = !order.isShowing();
            order.lockWanted();
            lockPosted = true;
            needed = sent + 1;
            locksAskedFor++;
        }

        private void send() {
            if (!connected) {
                lockAtConnect = true;
                lockPosted = false;
                needed = sent + 1;
                return;
            }
            requests.add(order.lockRequested(true));
            counted(true);
            sent++;
            needed = sent;
            lockPosted = false;
            openUntilSent = false;
        }

        private boolean begin(int userId) {
            if (foreground == userId || unlocked) {
                return false;
            }
            for (Switch s : switches) {
                s.over = true;
            }
            switches.add(new Switch(inFlight.begin(userId), locksOfUi));
            // The credential of that user matched now, after every lock so far.
            opened(userId, needed);
            return true;
        }

        private boolean giveUp(Switch s, Runnable lock) {
            final Switch last = last();
            final boolean lastLives = !last.over;
            final int before = locksAskedFor;
            inFlight.giveUp(s.made.id(), lock);
            if (s != last && locksAskedFor != before) {
                wrong = "giving up an older switch locks";
            }
            if (s == last) {
                s.over = true;
            } else if (lastLives && !last.made.equals(inFlight.get())) {
                wrong = "giving up a switch ends a newer one";
            }
            return true;
        }

        @Override
        public boolean step(Op op) {
            final Switch last = last();
            switch (op) {
                case SWITCH_TO_DECOY:
                    return begin(DECOY);
                case SWITCH_TO_OWNER:
                    return begin(OWNER);
                case UI_LEAVES_EARLY:
                    // SystemUI drops the exit at any lock that it has carried out since.
                    if (last == null || last.locksOfUi != locksOfUi || unlocked || !connected) {
                        return false;
                    }
                    left = unlocked = true;
                    credentialAfter = -1;
                    uiMoved();
                    return true;
                case UI_SELECTS:
                    if (starting == USER_NULL || selected == starting || !connected) {
                        return false;
                    }
                    select(starting);
                    reportFirst();
                    return true;
                case START:
                    if (last == null || last.over || starting != USER_NULL) {
                        return false;
                    }
                    starting = last.made.userId();
                    return true;
                case PREPARE:
                    if (starting == USER_NULL || current == starting) {
                        return false;
                    }
                    current = starting;
                    openBeforeChange = !order.isShowing();
                    order.setUser(current);
                    recheck();
                    return true;
                case FOREGROUND:
                    if (starting == USER_NULL || current != starting) {
                        return false;
                    }
                    foreground = current;
                    select(current);
                    starting = USER_NULL;
                    reportFirst();
                    windows.arrives(foreground);
                    if (last.made.userId() == foreground) {
                        last.arrived |= !last.over;
                        last.over = true;
                    }
                    recheck();
                    return true;
                case GIVE_UP_LAST:
                    return last != null && !last.over && giveUp(last, this::lockForSwitch);
                case GIVE_UP_FIRST:
                    return switches.size() > 1 && giveUp(switches.get(0), this::lockForSwitch);
                case GIVE_UP_WITH_REPORT:
                    // A report arrives between the two halves of giving up.
                    return last != null && !last.over && !first.isEmpty() && giveUp(last, () -> {
                        deliver(first);
                        lockForSwitch();
                    });
                case TIME_RUNS_OUT: {
                    if (last == null) {
                        return false;
                    }
                    final int before = locksAskedFor;
                    for (Switch s : switches) {
                        inFlight.expire(s.made.id(), this::lockForSwitch);
                    }
                    if (!last.over && locksAskedFor == before) {
                        wrong = "a switch that ran out does not lock";
                    }
                    if (last.over && locksAskedFor != before) {
                        wrong = "a switch that is over locks when its time runs out";
                    }
                    last.over = true;
                    return true;
                }
                case LOCK_TIMEOUT:
                    send();
                    return true;
                case SEND_LOCK:
                    if (!lockPosted) {
                        return false;
                    }
                    send();
                    return true;
                case UI_LOCKS:
                    if (requests.isEmpty()) {
                        return false;
                    }
                    left = unlocked = false;
                    answered = requests.poll();
                    locksOfUi++;
                    uiMoved();
                    return true;
                case UI_FALLS_ASLEEP:
                    if (!unlocked) {
                        return false;
                    }
                    left = unlocked = false;
                    locksOfUi++;
                    uiMoved();
                    return true;
                case OWN_CREDENTIAL:
                    if (unlocked || starting != USER_NULL || !connected) {
                        return false;
                    }
                    left = unlocked = true;
                    credentialAfter = answered;
                    opened(selected, answered);
                    uiMoved();
                    return true;
                case FIRST_SOURCE:
                    return deliver(first);
                case SECOND_SOURCE:
                    return deliver(second);
                case SECOND_SOURCE_LOOKS:
                    if (!connected || state().equals(lastSecond)) {
                        return false;
                    }
                    lastSecond = state();
                    second.add(lastSecond);
                    return true;
                case LATE_REPORT:
                    return deliver(late);
                case TELL:
                    tells.run();
                    return true;
                case RECHECK:
                    recheck();
                    return true;
                case UI_DIES:
                    if (!connected) {
                        return false;
                    }
                    // Its last calls can still be on their way.
                    late.addAll(first);
                    late.addAll(second);
                    first.clear();
                    second.clear();
                    requests.clear();
                    connected = left = unlocked = false;
                    locksOfUi++;
                    order.disconnected();
                    lastFirst = lastSecond = null;
                    fronts.add(new Front(true, false, answered, USER_NULL));
                    return true;
                case UI_CONNECTS:
                    if (connected) {
                        return false;
                    }
                    connected = true;
                    // The new process knows no exit of the one before. A lock that goes out answers each asked for so far.
                    locksOfUi++;
                    lockPosted &= !lockAtConnect;
                    answered = sent = lockAtConnect ? order.lockRequested(true) : order.connected();
                    lockAtConnect = false;
                    needed = lockPosted ? sent + 1 : sent;
                    uiMoved();
                    return true;
                case OTHER_USER_ARRIVES: {
                    // The window manager tells of every user that comes to the front, not only of an authorized one.
                    final AuthorizedSwitch before = inFlight.get();
                    windows.arrives(OTHER);
                    if (before != null && !before.equals(inFlight.get())) {
                        wrong = "the arrival of another user ends the switch";
                    }
                    return before != null;
                }
                case WINDOWS: {
                    final Front front = fronts.poll();
                    if (front == null) {
                        return false;
                    }
                    // SystemUI starts the going-away once, and hides the lock screen in a call of its own after it.
                    if (!front.showing) {
                        exiting = front;
                    }
                    if (front.goesAway && windows.isInFront()) {
                        windows.keyguardGoingAway(0);
                    } else if (!front.goesAway) {
                        windows.shows(front.showing);
                    }
                    return true;
                }
                case HOLD_RUNS_OUT:
                    if (!windows.runsOut()) {
                        return false;
                    }
                    if (!windows.holds() && !last.over) {
                        wrong = "a switch goes on although its exit was dropped";
                    }
                    // The going-away was dropped, and the hide of that exit can still come, before the lock.
                    wentAway |= !windows.holds();
                    return true;
                case SETTLE: {
                    // Everything that is under way is carried out; no new event.
                    boolean moved = false;
                    for (boolean again = true; again && wrong == null; moved |= again) {
                        again = false;
                        for (Op next : UNDER_WAY) {
                            again |= (next != Op.TELL || untold > 0) && step(next);
                        }
                    }
                    return moved;
                }
                default:
                    throw new AssertionError(op);
            }
        }

        @Override
        public String broken() {
            if (wrong != null) {
                return wrong;
            }
            if (order.isShowing()) {
                openUntilSent = openBeforeChange = false;
            } else {
                if (!connected) {
                    return "the keyguard counts as gone while there is no SystemUI";
                }
                if (foreground != current && !openBeforeChange) {
                    return "the keyguard counts as gone before the user is in front";
                }
                final Integer after = openedAfter.get(current);
                if (after == null) {
                    return "a user that nobody opened counts as open";
                }
                if (after < needed && !openUntilSent) {
                    return "a user counts as open after a lock";
                }
            }
            if (order.isShowing() && !order.isInputRestricted()) {
                return "input is free while the keyguard shows";
            }
            // The end of SystemUI is told to nobody: the first report of the next process about the current user is.
            if (connected && first.isEmpty() && untold == 0 && selected == current && order.isShowing() && !toldShowing) {
                return "the receivers take a locked device for an open one";
            }
            final Switch last = last();
            final boolean quiet = connected && first.isEmpty() && second.isEmpty() && requests.isEmpty() && !lockPosted
                    && untold == 0 && starting == USER_NULL && (last == null || last.over);
            if (quiet && state().equals(lastSecond) && order.isShowing() && left && unlocked && selected == foreground
                    && openedAfter.getOrDefault(foreground, -1) >= needed) {
                return "an open user keeps counting as locked";
            }
            if (quiet && fronts.isEmpty() && !windows.holds() && left && unlocked && windows.isInFront()) {
                return "the lock screen stays in front although SystemUI has left it";
            }
            if (quiet && windows.holds() && !order.isShowing()) {
                return "an exit waits for a lock that is carried out";
            }
            return null;
        }
    }

    private SwitchOrderWalk() {}

    public static void main(String[] args) {
        final int walks = args.length == 0 ? 200_000 : Integer.parseInt(args[0]);
        final int problems = StateWalk.run(Phone::new, Arrays.asList(Op.values()), walks, 30, Map.of());
        System.exit(problems == 0 ? 0 : 1);
    }
}
