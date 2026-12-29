// SPDX-License-Identifier: Apache-2.0
package com.android.bluetooth.btservice;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.android.bluetooth.a2dp.A2dpService;
import com.android.bluetooth.flags.Flags;
import com.android.bluetooth.hfp.HeadsetService;
import com.android.bluetooth.storage.BluetoothStorageManager;

import org.oblivios.test.StateWalk;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Any order of connections, reports of the ears, selections, failures and deaths of the AirPods app on the real
 * ActiveDeviceManager, with the real route tracker, death watch and audio route of AdapterService (REB-138). One pair of
 * AirPods and one speaker, both classic; no LE Audio device or hearing aid.
 *
 * What is worn and what was chosen is kept here. Reports of the app and time come on the handler, after what waits there.
 * A selection comes on a Binder thread, and an event of the kind X_CROSSES is done inside the next call that it makes,
 * where no lock would hold it up. Left out: a selection of AirPods whose connection the class has not handled yet, which
 * counts as no choice (AIR-AUD-23).
 */
public final class DeviceManagerWalk {
    private static final BluetoothDevice PODS = new BluetoothDevice("AA:BB:CC:DD:EE:01");
    private static final BluetoothDevice SPEAKER = new BluetoothDevice("AA:BB:CC:DD:EE:02");

    enum Op {
        A2DP_CONNECTS, HFP_CONNECTS, A2DP_GOES, HFP_GOES, SPEAKER_CONNECTS, SPEAKER_GOES,
        OUT_OF_EARS, IN_EAR, APP_DIES, APP_STARTS, SELECT_PODS, SELECT_PODS_FOR_MUSIC, SELECT_SPEAKER, SELECT_NONE,
        PODS_REFUSE, PODS_REFUSE_A2DP, SPEAKER_REFUSES, HANDLER, TIME, SETTLE,
        HANDLER_CROSSES, IN_EAR_CROSSES, OUT_OF_EARS_CROSSES
    }

    /** Comes right after an event of a connection, and notes here that the class has handled it. */
    private interface Handled extends Runnable {}

    private static final class Token implements IBinder {
        Runnable onDeath;
    }

    /** One of the two classic profiles: what its service holds, and what the class under test has handled. */
    private static final class Profile {
        final int id;
        final List<BluetoothDevice> connected = new ArrayList<>();
        final List<BluetoothDevice> handled = new ArrayList<>();
        BluetoothDevice active;
        /** Whether the sound was taken from the AirPods here and has to come back. */
        boolean owed;

        Profile(int id) {
            this.id = id;
        }
    }

    private static final class Phone implements StateWalk.World<Op>, HeadsetService.Host, AdapterService.Host {
        private final Profile a2dp = new Profile(BluetoothProfile.A2DP);
        private final Profile hfp = new Profile(BluetoothProfile.HEADSET);
        private final BluetoothStorageManager storage = new BluetoothStorageManager();
        private final AdapterService adapter;
        private final ActiveDeviceManager manager;
        private final Handler handler;
        private final Object lock;
        private final Object routeLock;
        private final Deque<Op> crossing = new ArrayDeque<>();

        private Token app = new Token();
        private boolean podsRefuse;
        private boolean podsRefuseA2dp;
        private boolean speakerRefuses;
        private boolean selecting;
        private boolean activated;

        // What is true.
        /** The app has said that they are out of the ears, and nothing has ended that since. */
        private boolean out;
        /** The owner has chosen them. */
        private boolean chosen;
        /** Nothing may hold them: they are worn, chosen or left by the app, for this connection. */
        private boolean free;
        /** They refused when the app let them go: they stay held until it says so again (ADR-372). */
        private boolean stuck;
        /** How often the app or a disconnection has ended a choice, now and when the selection was recorded. */
        private int ends;
        private int endsBefore;
        /** Whether the class knew a connection when the selection was recorded: without one it is no choice (AIR-AUD-23). */
        private boolean counts;
        private String wrong;

        Phone() {
            A2dpService.sHost = this;
            HeadsetService.sHost = this;
            adapter = new AdapterService(this, (token, onDeath) -> {
                final Token t = (Token) token;
                t.onDeath = onDeath;
                return () -> t.onDeath = null;
            });
            manager = new ActiveDeviceManager(adapter, storage);
            adapter.mActiveDeviceManager = manager;
            manager.start();
            handler = Handler.sLast;
            lock = field("mLock");
            routeLock = field("mAirPodsRouteChangeLock");
        }

        private Object field(String name) {
            try {
                final Field f = ActiveDeviceManager.class.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(manager);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }

        private Profile of(boolean isA2dp) {
            return isA2dp ? a2dp : hfp;
        }

        // ---- the profile services and AdapterService

        @Override
        public boolean activate(boolean isA2dp, BluetoothDevice d) {
            call();
            final Profile p = of(isA2dp);
            final boolean done = d == null || d.equals(p.active) || (p.connected.contains(d)
                    && !(d == PODS ? podsRefuse || (isA2dp && podsRefuseA2dp) : speakerRefuses));
            if (done) {
                if (d != null && !Looper.sOnHandler && selecting) {
                    activated = true;
                }
                if (!Objects.equals(p.active, d)) {
                    p.active = d;
                    manager.profileActiveDeviceChanged(p.id, d);
                }
            }
            call();
            return done;
        }

        @Override
        public BluetoothDevice active(boolean isA2dp) {
            return of(isA2dp).active;
        }

        @Override
        public BluetoothDevice fallback(boolean isA2dp) {
            final List<BluetoothDevice> candidates = new ArrayList<>(of(isA2dp).connected);
            candidates.removeIf(adapter::isAirPodsGated);
            return storage.getMostRecentlyConnectedDeviceInList(candidates);
        }

        @Override
        public int policy(BluetoothDevice d) {
            // Asked before the class records the selection.
            call();
            endsBefore = ends;
            counts = a2dp.handled.contains(PODS) || hfp.handled.contains(PODS);
            return BluetoothProfile.CONNECTION_POLICY_ALLOWED;
        }

        @Override
        public boolean pods(BluetoothDevice d) {
            return d.equals(PODS);
        }

        /** The selection calls out: here the handler can cross it. */
        @Override
        public void call() {
            if (Looper.sOnHandler || !selecting || Thread.holdsLock(lock) || crossing.isEmpty()) {
                return;
            }
            if (crossing.peek() != Op.HANDLER && Thread.holdsLock(routeLock)) {
                return;
            }
            step(crossing.remove());
        }

        // ---- the events

        private void onHandler(Runnable work) {
            final boolean was = Looper.sOnHandler;
            Looper.sOnHandler = true;
            work.run();
            Looper.sOnHandler = was;
        }

        private void drain() {
            for (Runnable r = handler.queue.poll(); r != null; r = handler.queue.poll()) {
                onHandler(r);
            }
        }

        private boolean connects(Profile p, BluetoothDevice d) {
            if (p.connected.contains(d)) {
                return false;
            }
            p.connected.add(d);
            storage.recent.remove(d);
            storage.recent.add(d);
            manager.profileConnectionStateChanged(
                    p.id, d, BluetoothProfile.STATE_DISCONNECTED, BluetoothProfile.STATE_CONNECTED);
            handler.post((Handled) () -> {
                p.handled.add(d);
                if (d == PODS && out) {
                    p.owed = true;
                }
            });
            return true;
        }

        private boolean goes(Profile p, BluetoothDevice d) {
            if (!p.connected.remove(d)) {
                return false;
            }
            // The service lets go of a device before it tells that it has gone.
            if (d.equals(p.active)) {
                p.active = null;
                manager.profileActiveDeviceChanged(p.id, null);
            }
            manager.profileConnectionStateChanged(
                    p.id, d, BluetoothProfile.STATE_CONNECTED, BluetoothProfile.STATE_DISCONNECTED);
            handler.post((Handled) () -> {
                p.handled.remove(d);
                if (d == PODS) {
                    p.owed = false;
                    if (!a2dp.handled.contains(PODS) && !hfp.handled.contains(PODS)) {
                        ends++;
                        out = chosen = free = stuck = false;
                    }
                }
            });
            return true;
        }

        /** They may play again: what was taken from them comes back where nothing else plays. */
        private void lets(Runnable go) {
            drain();
            final boolean wasOut = out;
            final boolean[] owed = new boolean[2];
            for (Profile p : List.of(a2dp, hfp)) {
                owed[p == a2dp ? 0 : 1] = wasOut && p.owed && p.connected.contains(PODS) && p.active == null;
            }
            onHandler(go);
            final boolean refused = podsRefuse || podsRefuseA2dp;
            for (Profile p : List.of(a2dp, hfp)) {
                // Refused, it is tried again when the app says so; a place that another device has is given up.
                p.owed = owed[p == a2dp ? 0 : 1] && p.active != PODS;
                if (p.owed && !refused) {
                    wrong = "the sound does not come back to AirPods that may play";
                }
            }
            ends++;
            out = chosen = false;
            free = !refused;
            stuck = refused;
        }

        /** A choice for the music only: the calls follow to the same device. */
        private boolean selectForMusic() {
            drain();
            // Upstream leaves out a device that has just made way for another one.
            final boolean calls = hfp.connected.contains(PODS) && hfp.active == null && a2dp.active == null
                    && field("mClassicDeviceToBeActivated") == null && field("mClassicDeviceNotToBeActivated") == null;
            select(PODS, BluetoothAdapter.ACTIVE_DEVICE_AUDIO);
            drain();
            if (calls && activated && chosen && !podsRefuse && hfp.active == null) {
                wrong = "the calls do not follow a choice for the music";
            }
            return true;
        }

        private boolean select(BluetoothDevice d, int profiles) {
            endsBefore = ends;
            selecting = true;
            activated = false;
            manager.setActiveDevice(d, profiles);
            selecting = false;
            crossing.clear();
            if (d == null) {
                chosen = false;
            } else if (activated) {
                chosen = d == PODS && counts && endsBefore == ends;
                if (d == PODS) {
                    out = stuck = a2dp.owed = hfp.owed = false;
                    free |= chosen;
                }
            }
            return true;
        }

        private boolean cross(Op op) {
            return crossing.size() < 3 && crossing.add(op);
        }

        @Override
        public boolean step(Op op) {
            switch (op) {
                case A2DP_CONNECTS:
                    return connects(a2dp, PODS);
                case HFP_CONNECTS:
                    return connects(hfp, PODS);
                case A2DP_GOES:
                    return goes(a2dp, PODS);
                case HFP_GOES:
                    return goes(hfp, PODS);
                case SPEAKER_CONNECTS:
                    return connects(a2dp, SPEAKER) | connects(hfp, SPEAKER);
                case SPEAKER_GOES:
                    return goes(a2dp, SPEAKER) | goes(hfp, SPEAKER);
                case OUT_OF_EARS: {
                    if (app == null) {
                        return false;
                    }
                    drain();
                    final boolean[] played = {a2dp.active == PODS, hfp.active == PODS};
                    final boolean[] done = new boolean[1];
                    onHandler(() -> done[0] = adapter.setAirPodsAudioRoute(PODS, true, app));
                    if (done[0]) {
                        out = true;
                        free = false;
                        a2dp.owed |= played[0];
                        hfp.owed |= played[1];
                    } else if (!manager.isAirPodsManuallySelected(PODS.getAddress())) {
                        wrong = "AirPods that nobody chose cannot be routed away";
                    }
                    return true;
                }
                case IN_EAR:
                    if (app == null) {
                        return false;
                    }
                    lets(() -> adapter.setAirPodsAudioRoute(PODS, false, app));
                    return true;
                case APP_DIES: {
                    if (app == null) {
                        return false;
                    }
                    drain();
                    final Token token = app;
                    app = null;
                    if (out) {
                        if (token.onDeath == null) {
                            wrong = "nobody lets the AirPods go when the app dies";
                            return true;
                        }
                        lets(token.onDeath);
                    } else if (token.onDeath != null) {
                        if (chosen) {
                            wrong = "the death of the app ends a choice of the owner";
                            return true;
                        }
                        lets(token.onDeath);
                    }
                    return true;
                }
                case APP_STARTS:
                    if (app != null) {
                        return false;
                    }
                    app = new Token();
                    return true;
                case SELECT_PODS:
                    return a2dp.connected.contains(PODS) == a2dp.handled.contains(PODS)
                            && hfp.connected.contains(PODS) == hfp.handled.contains(PODS)
                            && select(PODS, BluetoothAdapter.ACTIVE_DEVICE_ALL);
                case SELECT_PODS_FOR_MUSIC:
                    return selectForMusic();
                case SELECT_SPEAKER:
                    return select(SPEAKER, BluetoothAdapter.ACTIVE_DEVICE_ALL);
                case SELECT_NONE:
                    return select(null, BluetoothAdapter.ACTIVE_DEVICE_ALL);
                case PODS_REFUSE:
                    podsRefuse = !podsRefuse;
                    return true;
                case PODS_REFUSE_A2DP:
                    podsRefuseA2dp = !podsRefuseA2dp;
                    return true;
                case SPEAKER_REFUSES:
                    speakerRefuses = !speakerRefuses;
                    return true;
                case HANDLER: {
                    final Runnable r = handler.queue.poll();
                    if (r == null) {
                        return false;
                    }
                    onHandler(r);
                    // What the class has just handled is true from here on, before anything else runs.
                    while (handler.queue.peek() instanceof Handled) {
                        onHandler(handler.queue.poll());
                    }
                    return true;
                }
                case TIME: {
                    drain();
                    handler.now += 6_000;
                    final List<Handler.Delayed> due = new ArrayList<>(handler.delayed);
                    handler.delayed.clear();
                    for (Handler.Delayed d : due) {
                        onHandler(d.work());
                        drain();
                    }
                    stuck |= !out && (podsRefuse || podsRefuseA2dp) && gated();
                    // The app has not said that they are out, and has had its time.
                    if (!out && !stuck && !podsRefuse && !podsRefuseA2dp && gated()) {
                        wrong = "AirPods stay held although the app does not answer";
                    }
                    return true;
                }
                case SETTLE:
                    drain();
                    return true;
                case HANDLER_CROSSES:
                    return cross(Op.HANDLER);
                case IN_EAR_CROSSES:
                    return cross(Op.IN_EAR);
                case OUT_OF_EARS_CROSSES:
                    return cross(Op.OUT_OF_EARS);
                default:
                    throw new AssertionError(op);
            }
        }

        private boolean gated() {
            return adapter.isAirPodsGated(PODS);
        }

        @Override
        public String broken() {
            if (wrong != null) {
                return wrong;
            }
            if (!handler.queue.isEmpty()) {
                return null;
            }
            if (out && !gated()) {
                return "AirPods that are not worn count as worn";
            }
            if (out && (a2dp.active == PODS || hfp.active == PODS)) {
                return "the sound goes to AirPods that are not worn";
            }
            if (free && !podsRefuse && !podsRefuseA2dp && gated()) {
                return "AirPods that may play are held";
            }
            if (chosen != manager.isAirPodsManuallySelected(PODS.getAddress())) {
                return chosen ? "a choice of the owner is forgotten" : "AirPods that nobody chose count as chosen";
            }
            return null;
        }
    }

    private DeviceManagerWalk() {}

    public static void main(String[] args) {
        final int walks = args.length == 0 ? 100_000 : Integer.parseInt(args[0]);
        int problems = 0;
        // The two forms of the profile calls of a selection.
        for (boolean helpers : new boolean[] {false, true}) {
            Flags.sHelpers = helpers;
            problems += StateWalk.run(Phone::new, Arrays.asList(Op.values()), walks, 30, Map.of());
        }
        System.exit(problems == 0 ? 0 : 1);
    }
}
