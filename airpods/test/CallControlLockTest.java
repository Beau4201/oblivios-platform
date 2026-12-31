package com.android.bluetooth.tbs;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothLeCall;
import android.os.Handler;

import com.android.bluetooth.btservice.AdapterService;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A request of a headset (accept, call a number, call an address) selects its device while the
 * thread holds no lock of the call control service: ActiveDeviceManager calls back into it under
 * its own locks (REB-212). The device is selected only for a request that was accepted (REB-228).
 * Each request comes in at once and after a wait for its authorization.
 */
public class CallControlLockTest {
    private static final List<String> sEvents = new ArrayList<>();
    private static int sProblems;
    private static int sChecks;

    private static void check(boolean ok, String what) {
        sChecks++;
        if (!ok) {
            sProblems++;
            System.out.println("PROBLEM: " + what);
        }
    }

    /** Every object the two classes hold, and the two themselves. */
    private static String heldLocks(Object... owners) throws Exception {
        final List<String> held = new ArrayList<>();
        for (Object owner : owners) {
            final String name = owner.getClass().getSimpleName();
            if (Thread.holdsLock(owner)) held.add(name);
            for (Field f : owner.getClass().getDeclaredFields()) {
                if (f.getType().isPrimitive() || Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                final Object value = f.get(owner);
                if (value != null && value != owners[0] && Thread.holdsLock(value)) {
                    held.add(name + "." + f.getName());
                }
            }
        }
        return String.join(", ", held);
    }

    private static void drain() {
        for (Runnable r; (r = Handler.sPosted.poll()) != null; ) r.run();
    }

    private static class Bearer implements TbsService.Callback {
        int mCcid;
        @Override public void onBearerRegistered(int ccid) { mCcid = ccid; }
        @Override public void onAcceptCall(int id, UUID c) { sEvents.add("accept"); }
        @Override public void onTerminateCall(int id, UUID c) { sEvents.add("terminate"); }
        @Override public void onHoldCall(int id, UUID c) { sEvents.add("hold"); }
        @Override public void onUnholdCall(int id, UUID c) { sEvents.add("unhold"); }
        @Override public void onPlaceCall(int id, UUID c, String uri) { sEvents.add("place"); }
        @Override public void onJoinCalls(int id, List<UUID> c) { sEvents.add("join"); }
    }

    private static void request(String name, int state, boolean waits, String events, byte[] value)
            throws Exception {
        final String what = name + (waits ? " after its authorization" : "");
        Handler.sPosted.clear();
        sEvents.clear();
        final AdapterService adapter = new AdapterService();
        final TbsService service = new TbsService();
        final BluetoothGattServerProxy server = new BluetoothGattServerProxy(adapter);
        final TbsGatt gatt = new TbsGatt(adapter, service, server);
        final TbsGeneric tbs = new TbsGeneric(adapter, gatt);
        final Bearer bearer = new Bearer();
        tbs.addBearer("t", bearer, "uci", List.of("tel", "sip"), 0, "p", 4);
        final UUID call = UUID.randomUUID();
        if (state >= 0) {
            tbs.callAdded(bearer.mCcid, new BluetoothLeCall(call, state));
        }
        drain();
        final StringBuilder locks = new StringBuilder();
        adapter.onSelect = () -> {
            sEvents.add("select");
            // The call ends while the device is being selected: a selected device has to be one
            // whose request was accepted (REB-228).
            if (name.endsWith("ends at the selection")) tbs.callRemoved(bearer.mCcid, call, 0);
            try {
                locks.append(heldLocks(tbs, gatt));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        };
        final BluetoothDevice device = new BluetoothDevice();
        final BluetoothGattCharacteristic point =
                server.mService.getCharacteristic(TbsGatt.UUID_CALL_CONTROL_POINT);
        service.mAccess = waits ? BluetoothDevice.ACCESS_UNKNOWN : BluetoothDevice.ACCESS_ALLOWED;
        server.mCallback.onCharacteristicWriteRequest(device, 1, point, false, true, 0, value);
        if (waits) {
            check(sEvents.isEmpty(), what + ": ran before it was allowed: " + sEvents);
            service.mAccess = BluetoothDevice.ACCESS_ALLOWED;
            tbs.onDeviceAuthorizationSet(device);
        }
        drain();
        check(locks.isEmpty(), what + ": selects a device while it holds " + locks);
        check(String.join(" ", sEvents).equals(events),
                what + ": expected [" + events + "], got " + sEvents);
    }

    private static byte[] originate(String uri) {
        return ("\u0004" + uri).getBytes();
    }

    public static void main(String[] args) throws Exception {
        final int none = -1;
        for (boolean waits : new boolean[] {false, true}) {
            request("accept", BluetoothLeCall.STATE_INCOMING, waits, "accept select",
                    new byte[] {0, 1});
            request("accept of a call that ends at the selection", BluetoothLeCall.STATE_INCOMING,
                    waits, "accept select", new byte[] {0, 1});
            request("accept of an active call", BluetoothLeCall.STATE_ACTIVE, waits, "",
                    new byte[] {0, 1});
            request("accept of an unknown call", BluetoothLeCall.STATE_INCOMING, waits, "",
                    new byte[] {0, 9});
            request("accept without a call", BluetoothLeCall.STATE_INCOMING, waits, "",
                    new byte[] {0});
            request("terminate", BluetoothLeCall.STATE_ACTIVE, waits, "terminate",
                    new byte[] {1, 1});
            request("call of a number", none, waits, "select", originate("tel:123"));
            request("call of an address", none, waits, "place select", originate("sip:a@b"));
            request("call of no address", none, waits, "", originate("nothing"));
        }
        System.out.println("CallControlLockTest: " + sChecks + " checks, " + sProblems
                + " problems");
        System.exit(sProblems == 0 ? 0 : 1);
    }
}
