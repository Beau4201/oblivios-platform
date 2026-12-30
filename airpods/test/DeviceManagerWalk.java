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
import com.android.bluetooth.hearingaid.HearingAidService;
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
 * AirPods and one speaker, both classic, and a hearing aid that refuses every selection; no LE Audio device.
 *
 * What is worn and what was chosen is kept here. Reports of the app and time come on the handler, after what waits there.
 * A selection comes on a Binder thread, and an event of the kind X_CROSSES is done inside the next call that it makes,
 * where no lock would hold it up. Left out: a selection of AirPods whose connection the class has not handled yet, which
 * counts as no choice (AIR-AUD-23).
 */
public final class DeviceManagerWalk {
    private static final BluetoothDevice PODS = new BluetoothDevice("AA:BB:CC:DD:EE:01");
    private static final BluetoothDevice SPEAKER = new BluetoothDevice("AA:BB:CC:DD:EE:02");
    /** Never connected, so it refuses each selection. */
    private static final BluetoothDevice HEARING_AID = new BluetoothDevice("AA:BB:CC:DD:EE:03");

    enum Op {
        A2DP_CONNECTS, HFP_CONNECTS, A2DP_GOES, HFP_GOES, SPEAKER_CONNECTS, SPEAKER_GOES,
        OUT_OF_EARS, IN_EAR, APP_DIES, APP_STARTS, SELECT_PODS, SELECT_PODS_FOR_MUSIC, SELECT_SPEAKER, SELECT_NONE,
        SELECT_HEARING_AID, SELECT_SPEAKER_FOR_MUSIC, SELECT_SPEAKER_FOR_MUSIC_CROSSES, PODS_REFUSE, PODS_REFUSE_A2DP, SPEAKER_REFUSES, HANDLER, TIME, SETTLE,
        HANDLER_CROSSES, IN_EAR_CROSSES, OUT_OF_EARS_CROSSES, A2DP_CONNECTS_CROSSES, HFP_CONNECTS_CROSSES,
        PODS_REFUSE_CROSSES, SELECT_PODS_CROSSES, SELECT_SPEAKER_CROSSES, SELECT_NONE_CROSSES,
        /** What crosses next comes one call later. */
        LATER_CROSSES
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
        /** The last selection that was done here. */
        int by;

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
        /** The number of the selection that is running, or 0, and how many there have been. */
        private int selection;
        private BluetoothDevice selected;
        private int selections;
        /** The selection that activated last: it decides what was chosen. */
        private int last;

        // What is true.
        /** The app has said that they are out of the ears, and nothing has ended that since. */
        private boolean out;
        /** The owner has chosen them. */
        private boolean chosen;
        /** Nothing may hold them: they are worn, chosen or left by the app, for this connection. */
        private boolean free;
        /** They refused when the app let them go: they stay held until it says so again (ADR-372). */
        private boolean stuck;
        /** How often the app or a disconnection has ended a choice. */
        private int ends;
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
            android.util.Log.sBetween = this::call;
            HearingAidService.sAsked = this::call;
            HearingAidService.sAccepts = () -> false;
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
                // One that stops the others for a device that then refuses is not done.
                if (!Looper.sOnHandler && selection != 0 && Objects.equals(d, selected)) {
                    p.by = last = selection;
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
            call();
            return BluetoothProfile.CONNECTION_POLICY_ALLOWED;
        }

        @Override
        public boolean pods(BluetoothDevice d) {
            return d.equals(PODS);
        }

        /** The selection calls out: here the handler can cross it. */
        @Override
        public void call() {
            if (Looper.sOnHandler || selection == 0 || Thread.holdsLock(lock) || crossing.isEmpty()) {
                return;
            }
            if (crossing.peek() != Op.HANDLER && Thread.holdsLock(routeLock)) {
                return;
            }
            // A refusal that begins or ends comes together with what follows it.
            Op op;
            do {
                op = crossing.remove();
                if (op == Op.LATER_CROSSES) {
                    return;
                }
                // A first connection during a selection: see "Left out" above.
                if ((op != Op.A2DP_CONNECTS && op != Op.HFP_CONNECTS) || known()) {
                    step(op);
                }
            } while (op == Op.PODS_REFUSE && !crossing.isEmpty());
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
            if (calls && a2dp.by == selections && chosen && !podsRefuse && hfp.active == null) {
                wrong = "the calls do not follow a choice for the music";
            }
            return true;
        }

        private boolean known() {
            return a2dp.handled.contains(PODS) || hfp.handled.contains(PODS);
        }

        /**
         * Two selections can cross. The one that activated last decides; an earlier one that still has the music or the
         * calls only lets the AirPods go (REB-166).
         */
        private boolean select(BluetoothDevice d, int profiles) {
            final int outer = selection;
            final int endsBefore = ends;
            final BluetoothDevice selectedOuter = selected;
            final int own = selection = ++selections;
            selected = d;
            manager.setActiveDevice(d, profiles);
            selection = outer;
            selected = selectedOuter;
            if (last == own) {
                // Without a connection that the class knows it is no choice (AIR-AUD-23). One that crossed this one can
                // have chosen them already.
                chosen = d == PODS && (chosen || (known() && endsBefore == ends));
                if (d == PODS) {
                    out = stuck = a2dp.owed = hfp.owed = false;
                    free |= chosen;
                }
            } else if (d == PODS && (a2dp.by == own || hfp.by == own)) {
                out = stuck = a2dp.owed = hfp.owed = false;
                free |= known() && endsBefore == ends;
            }
            if (outer == 0) {
                crossing.clear();
            }
            return true;
        }

        private boolean cross(Op op) {
            return crossing.size() < 8 && crossing.add(op);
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
                case SELECT_HEARING_AID:
                    return select(HEARING_AID, BluetoothAdapter.ACTIVE_DEVICE_ALL);
                case SELECT_SPEAKER_FOR_MUSIC:
                    return select(SPEAKER, BluetoothAdapter.ACTIVE_DEVICE_AUDIO);
                case SELECT_SPEAKER_FOR_MUSIC_CROSSES:
                    return cross(Op.SELECT_SPEAKER_FOR_MUSIC);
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
                case A2DP_CONNECTS_CROSSES:
                    return cross(Op.A2DP_CONNECTS);
                case HFP_CONNECTS_CROSSES:
                    return cross(Op.HFP_CONNECTS);
                case PODS_REFUSE_CROSSES:
                    return cross(Op.PODS_REFUSE);
                case SELECT_PODS_CROSSES:
                    return cross(Op.SELECT_PODS);
                case SELECT_SPEAKER_CROSSES:
                    return cross(Op.SELECT_SPEAKER);
                case SELECT_NONE_CROSSES:
                    return cross(Op.SELECT_NONE);
                case LATER_CROSSES:
                    return cross(op);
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

    /** A phone with a speaker that plays and AirPods that are held since they connected. */
    private static Phone held() {
        final Phone p = new Phone();
        for (Op op : new Op[] {Op.SPEAKER_CONNECTS, Op.A2DP_CONNECTS, Op.HFP_CONNECTS, Op.SETTLE}) {
            p.step(op);
        }
        expect("the AirPods are held at their connection", p.gated() && p.a2dp.active == SPEAKER);
        return p;
    }

    private static int sFailed;

    private static void expect(String what, boolean holds) {
        if (!holds) {
            sFailed++;
            System.out.println("FAIL (helpers " + Flags.sHelpers + "): " + what);
        }
    }

    /** Orders that a finding names, each at the one place where it goes wrong (REB-166, REB-167). */
    private static void orders() {
        // A choice for the music comes before an earlier one of the AirPods for both is over.
        Phone p = held();
        final Phone q = p;
        HearingAidService.sAsked = () -> {
            HearingAidService.sAsked = () -> {};
            q.select(SPEAKER, BluetoothAdapter.ACTIVE_DEVICE_AUDIO);
        };
        p.select(PODS, BluetoothAdapter.ACTIVE_DEVICE_ALL);
        p.drain();
        expect("an earlier choice ends a later one",
                p.manager.isAirPodsManuallySelected(SPEAKER.getAddress())
                        && !p.manager.isAirPodsManuallySelected(PODS.getAddress()));
        expect("AirPods that have the calls stay held", !p.gated());

        // The calls follow a choice of the AirPods on the handler, after a later choice for the music.
        p = held();
        // The handler sees the calls move while the AirPods are still held, so that only what follows the choice is left.
        for (int i = 0; i < 8; i++) {
            p.crossing.add(Op.HANDLER);
        }
        p.select(PODS, BluetoothAdapter.ACTIVE_DEVICE_PHONE_CALL);
        p.select(SPEAKER, BluetoothAdapter.ACTIVE_DEVICE_AUDIO);
        p.drain();
        expect("what follows an earlier choice takes the music of a later one", p.a2dp.active == SPEAKER);

        // The AirPods are selected while a hearing aid, which accepts, is being activated.
        p = held();
        final Phone r = p;
        final boolean[] waits = new boolean[1];
        HearingAidService.sAccepts = () -> {
            HearingAidService.sAccepts = () -> false;
            if (Thread.holdsLock(r.lock) || Thread.holdsLock(r.routeLock)) {
                waits[0] = true;
            } else {
                r.select(PODS, BluetoothAdapter.ACTIVE_DEVICE_ALL);
            }
            return true;
        };
        p.select(HEARING_AID, BluetoothAdapter.ACTIVE_DEVICE_ALL);
        if (waits[0]) {
            p.select(PODS, BluetoothAdapter.ACTIVE_DEVICE_ALL);
        }
        p.drain();
        expect("a later choice of the AirPods is ended by an earlier one of a hearing aid",
                p.manager.isAirPodsManuallySelected(PODS.getAddress()) && !p.gated());
    }

    public static void main(String[] args) {
        final int walks = args.length == 0 ? 100_000 : Integer.parseInt(args[0]);
        int problems = 0;
        // The two forms of the profile calls of a selection.
        for (boolean helpers : new boolean[] {false, true}) {
            Flags.sHelpers = helpers;
            orders();
            problems += StateWalk.run(Phone::new, Arrays.asList(Op.values()), walks, 30, Map.of());
        }
        System.exit(problems == 0 && sFailed == 0 ? 0 : 1);
    }
}
