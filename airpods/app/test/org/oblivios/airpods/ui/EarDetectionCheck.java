// SPDX-License-Identifier: Apache-2.0
package org.oblivios.airpods.ui;

import java.util.List;
import org.oblivios.airpods.ui.EarDetectionPolicy.Action;

/** Host-runnable check: javac + java -ea with airpods-core.jar on the class path. */
public final class EarDetectionCheck {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void is(List<Action> got, String what, Action... want) {
        check(got.equals(List.of(want)), what + ": got " + got + ", wanted " + List.of(want));
    }

    public static void main(String[] args) {
        // One pod out pauses (resumable); back resumes only what we paused.
        // Baseline with pods in ears releases any stack-side connect-gate immediately.
        EarDetectionPolicy p = new EarDetectionPolicy(true);
        is(p.onSessionReady(), "enabled policy waits for first ear report");
        is(p.onEars(2), "baseline with both in releases connect gate", Action.ROUTE_BACK);
        is(p.onEars(1), "one out pauses", Action.PAUSE_RESUMABLE);
        p.notePaused();
        is(p.onEars(2), "back resumes", Action.RESUME);
        is(p.onEars(2), "same count again does nothing");

        // Nothing playing: the executor does not call notePaused, so nothing is resumed.
        p = new EarDetectionPolicy(true);
        p.onEars(2);
        is(p.onEars(1), "one out", Action.PAUSE_RESUMABLE);
        is(p.onEars(2), "back without our pause does not resume");

        // Repeated in and out keeps resuming what was paused each time.
        p = new EarDetectionPolicy(true);
        p.onEars(2);
        for (int i = 0; i < 3; i++) {
            is(p.onEars(1), "flap out " + i, Action.PAUSE_RESUMABLE);
            p.notePaused();
            is(p.onEars(2), "flap in " + i, Action.RESUME);
        }

        // Both out: final pause and route away, never a resume; one back routes back, no resume.
        p = new EarDetectionPolicy(true);
        p.onEars(2);
        is(p.onEars(0), "both out", Action.PAUSE_FINAL, Action.ROUTE_AWAY);
        is(p.onEars(0), "still both out does nothing");
        is(p.onEars(1), "one back routes back", Action.ROUTE_BACK);
        is(p.onEars(2), "second back does nothing");

        // One out (paused by us), then the other out: the pause is final, so no resume later.
        p = new EarDetectionPolicy(true);
        p.onEars(2);
        p.onEars(1);
        p.notePaused();
        is(p.onEars(0), "second pod out", Action.PAUSE_FINAL, Action.ROUTE_AWAY);
        is(p.onEars(1), "one back", Action.ROUTE_BACK);
        is(p.onEars(2), "both back does not resume what became final");

        // Baseline with no pod in the ear routes away at once; putting one in routes back.
        p = new EarDetectionPolicy(true);
        is(p.onEars(0), "baseline both out", Action.ROUTE_AWAY);
        is(p.onEars(0), "repeat does nothing");
        is(p.onEars(2), "both in", Action.ROUTE_BACK);

        // The pods become the active audio device after the first report (the session opens before the audio
        // profiles connect, so the route-away of the baseline removed nothing): route away again, every time.
        p = new EarDetectionPolicy(true);
        is(p.onEars(0), "baseline both out", Action.ROUTE_AWAY);
        is(p.onAudioActive(), "active again while both out", Action.ROUTE_AWAY);
        is(p.onAudioActive(), "and again after another reconnect", Action.ROUTE_AWAY);
        is(p.onEars(1), "one back routes back", Action.ROUTE_BACK);
        is(p.onAudioActive(), "active with a pod in the ear does nothing");
        p = new EarDetectionPolicy(true);
        is(p.onAudioActive(), "active before the first report does nothing");
        p.onEars(2);
        is(p.onAudioActive(), "active with both in does nothing");
        p = new EarDetectionPolicy(false);
        p.onEars(0);
        is(p.onAudioActive(), "active with the switch off does nothing");
        p = new EarDetectionPolicy(true);
        p.onEars(0);
        p.startFind();
        is(p.onAudioActive(), "active during Play sound does nothing");
        p.endFind();
        is(p.end(), "a route away that went through onAudioActive is restored at the end", Action.ROUTE_BACK_IF_LINKED);

        // A baseline with a pod in the ear releases any stack-side connect gate immediately.
        p = new EarDetectionPolicy(true);
        is(p.onEars(1), "baseline one in releases connect gate", Action.ROUTE_BACK);

        // Pods swapping places (same count) do nothing.
        p = new EarDetectionPolicy(true);
        p.onEars(1);
        is(p.onEars(1), "same count");

        // Switch off: session start releases connect gate immediately; ear reports do nothing.
        p = new EarDetectionPolicy(false);
        is(p.onSessionReady(), "switch off releases connect gate at start", Action.ROUTE_BACK);
        is(p.onEars(2), "off, both in");
        is(p.onEars(1), "off, one out");
        is(p.onEars(0), "off, both out");
        is(p.setEnabled(true), "turning on while both out routes away", Action.ROUTE_AWAY);
        is(p.setEnabled(true), "turning on again does nothing");
        is(p.setEnabled(false), "turning off routes back", Action.ROUTE_BACK);
        is(p.setEnabled(false), "turning off again does nothing");
        is(p.onEars(2), "off again, pods in");

        // Turning on while the pods are in the ears does nothing.
        p = new EarDetectionPolicy(false);
        p.onEars(2);
        is(p.setEnabled(true), "turning on with pods in");

        // Turning the switch off or on forgets a pause we made.
        p = new EarDetectionPolicy(true);
        p.onEars(2);
        p.onEars(1);
        p.notePaused();
        is(p.setEnabled(false), "off while paused by us");
        is(p.setEnabled(true), "on again with one pod out");
        is(p.onEars(2), "back after toggling does not resume");

        // End of session: restore a route we removed, once.
        p = new EarDetectionPolicy(true);
        p.onEars(0);
        is(p.end(), "end while routed away", Action.ROUTE_BACK_IF_LINKED);
        is(p.end(), "second end does nothing");
        p = new EarDetectionPolicy(true);
        p.onEars(2);
        is(p.end(), "end when not routed away");

        // Restarting a session (thinCheck) must not emit ROUTE_BACK_IF_LINKED for out-of-ear pods,
        // and the replacement policy must remember that the stack is still holding the route away.
        p = new EarDetectionPolicy(true);
        is(p.onEars(0), "out of ear before restart", Action.ROUTE_AWAY);
        check(p.isRoutedAway(), "routedAway set before restart");
        is(p.endForRestart(), "endForRestart keeps pods off audio");
        check(!p.isRoutedAway(), "old policy cleared on restart");
        EarDetectionPolicy restarted = new EarDetectionPolicy(true, true);
        check(restarted.isRoutedAway(), "restarted policy carries routedAway");
        is(restarted.onEars(0), "still out after restart does not re-emit");
        is(restarted.onAudioActive(), "active audio while still out re-routes away", Action.ROUTE_AWAY);
        is(restarted.onEars(1), "pod put in after restart routes back", Action.ROUTE_BACK);
        EarDetectionPolicy restartedToEar = new EarDetectionPolicy(true, true);
        is(restartedToEar.onEars(1), "baseline pod in ear after restart routes back", Action.ROUTE_BACK);
        EarDetectionPolicy restartedThenEnded = new EarDetectionPolicy(true, true);
        is(restartedThenEnded.end(), "normal end after restart restores route if linked", Action.ROUTE_BACK_IF_LINKED);

        // Route failures roll back routedAway so the next event can retry.
        p = new EarDetectionPolicy(true);
        is(p.onEars(0), "route away requested", Action.ROUTE_AWAY);
        p.onRouteAwayFailed();
        check(!p.isRoutedAway(), "failed route away clears routedAway");
        is(p.setEnabled(false), "disabling after failed route away does not route back");
        is(p.setEnabled(true), "re-enabling while still out retries route away", Action.ROUTE_AWAY);
        is(p.onEars(1), "route back requested", Action.ROUTE_BACK);
        p.onRouteBackFailed();
        check(p.isRoutedAway(), "failed route back keeps routedAway so end retries");
        is(p.end(), "end retries failed route back", Action.ROUTE_BACK_IF_LINKED);

        // Manual Output Switcher override: onAudioActive's ROUTE_AWAY is refused (onRouteAwayFailed),
        // then putting a pod in ear still emits ROUTE_BACK to clear the stack-side manual override.
        p = new EarDetectionPolicy(true);
        is(p.onEars(0), "out of ear", Action.ROUTE_AWAY);
        is(p.onAudioActive(), "manual select triggers onAudioActive", Action.ROUTE_AWAY);
        p.onRouteAwayFailed();
        check(!p.isRoutedAway(), "manual override refusal clears routedAway");
        is(p.onEars(1), "pod in ear clears stack manual override", Action.ROUTE_BACK);
        // Failed connect-gate release when never routed away must not set routedAway.
        p = new EarDetectionPolicy(true);
        is(p.onEars(2), "baseline both in", Action.ROUTE_BACK);
        p.onRouteBackFailed();
        check(!p.isRoutedAway(), "failed gate release does not mark routedAway");

        // Out of range counts are a programming error, not input to act on.
        for (int bad : new int[] {-1, 3}) {
            boolean threw = false;
            try {
                new EarDetectionPolicy(true).onEars(bad);
            } catch (IllegalArgumentException e) {
                threw = true;
            }
            check(threw, "count " + bad + " is refused");
        }
        System.out.println("EarDetectionCheck OK");
    }
}
