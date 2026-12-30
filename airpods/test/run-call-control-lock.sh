#!/usr/bin/env bash
# Runs the real TbsGeneric, TbsGatt and TbsCall with stubs and shows under which locks a request
# of a headset selects a device (REB-212).
# Usage: run-call-control-lock.sh <packages/modules/Bluetooth>
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
src="$1/android/app/src/com/android/bluetooth"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
stub() { mkdir -p "$out/s/$(dirname "$1")"; cat > "$out/s/$1.java"; }

# Who selects a device through AdapterService, and that it holds no lock there. A new caller is
# read for the locks it holds before it gets a line here.
expected="avrcp/AvrcpTargetService.java 1
btservice/AdapterServiceBinder.java 2
tbs/TbsGeneric.java 1"
if [ -d "$src/avrcp" ]; then
    found="$(cd "$src" && grep -rcE '(service|mAdapterService|getAdapterService\(\)|adapterService)\s*\.setActiveDevice\([^;]*(profiles|ACTIVE_DEVICE)' \
        --include=*.java --include=*.kt . | sed 's|^\./||; s|:| |' | grep -v ' 0$' | sort)"
    if [ "$found" != "$expected" ]; then
        echo "PROBLEM: the callers of AdapterService.setActiveDevice changed:"
        diff <(echo "$expected") <(echo "$found") || true
        exit 1
    fi
else
    echo "callers: NOT RUN, not a whole tree"
    [ -n "${PARTIAL:-}" ] || exit 1
fi

stub android/util/Log <<'J'
package android.util;
public class Log {
    public static int v(String t, String m) { return 0; }
    public static int d(String t, String m) { return 0; }
    public static int i(String t, String m) { return 0; }
    public static int w(String t, String m) { return 0; }
    public static int e(String t, String m) { return 0; }
    public static int e(String t, String m, Throwable e) { return 0; }
}
J
stub android/net/Uri <<'J'
package android.net;
public class Uri {
    private final String mText;
    private Uri(String text) { mText = text; }
    public static Uri parse(String text) { return new Uri(text); }
    public static Uri fromParts(String scheme, String part, String fragment) {
        return new Uri(scheme + ":" + part);
    }
    public String getScheme() { return mText.substring(0, mText.indexOf(':')); }
    public String toSafeString() { return "uri"; }
    @Override public String toString() { return mText; }
}
J
stub android/os/Looper <<'J'
package android.os;
public class Looper { public static Looper getMainLooper() { return new Looper(); } }
J
stub android/os/Handler <<'J'
package android.os;
import java.util.ArrayDeque;
public class Handler {
    public static final ArrayDeque<Runnable> sPosted = new ArrayDeque<>();
    public Handler(Looper looper) {}
    public boolean post(Runnable r) { return sPosted.add(r); }
    public void removeCallbacksAndMessages(Object token) { sPosted.clear(); }
}
J
stub android/os/ParcelUuid <<'J'
package android.os;
public record ParcelUuid(java.util.UUID getUuid) {}
J
stub android/content/Context <<'J'
package android.content;
public class Context {}
J
stub android/content/BroadcastReceiver <<'J'
package android.content;
public abstract class BroadcastReceiver { public abstract void onReceive(Context c, Intent i); }
J
stub android/content/Intent <<'J'
package android.content;
public class Intent {
    public static final String ACTION_CALL_PRIVILEGED = "call";
    public static final int FLAG_ACTIVITY_NEW_TASK = 1;
    public Intent(String action, android.net.Uri uri) {}
    public Intent setFlags(int f) { return this; }
    public Intent addFlags(int f) { return this; }
    public String getAction() { return ""; }
    public int getIntExtra(String n, int d) { return d; }
}
J
stub android/content/IntentFilter <<'J'
package android.content;
public class IntentFilter {
    public static final int SYSTEM_HIGH_PRIORITY = 1000;
    public IntentFilter() {}
    public IntentFilter(String a) {}
    public void addAction(String a) {}
    public void setPriority(int p) {}
}
J
stub android/media/AudioManager <<'J'
package android.media;
public class AudioManager {
    public static final String EXTRA_RINGER_MODE = "e";
    public static final String RINGER_MODE_CHANGED_ACTION = "a";
    public static final int RINGER_MODE_NORMAL = 2;
    public int getRingerMode() { return 2; }
}
J
stub android/bluetooth/BluetoothAdapter <<'J'
package android.bluetooth;
public class BluetoothAdapter {
    public static final int ACTIVE_DEVICE_AUDIO = 0;
    public static String nameForState(int s) { return "" + s; }
}
J
stub android/bluetooth/State <<'J'
package android.bluetooth;
public class State { public static final int ON = 12; }
J
stub android/bluetooth/BluetoothProfile <<'J'
package android.bluetooth;
public class BluetoothProfile { public static final int STATE_DISCONNECTED = 0; }
J
stub android/bluetooth/BluetoothDevice <<'J'
package android.bluetooth;
public class BluetoothDevice {
    public static final int METADATA_GTBS_CCCD = 1;
    public static final int ACCESS_UNKNOWN = 0;
    public static final int ACCESS_ALLOWED = 1;
    public static final int ACCESS_REJECTED = 2;
    public String getAddress() { return "00"; }
}
J
stub android/bluetooth/BluetoothGatt <<'J'
package android.bluetooth;
public class BluetoothGatt {
    public static final int GATT_SUCCESS = 0, GATT_READ_NOT_PERMITTED = 2,
            GATT_WRITE_NOT_PERMITTED = 3, GATT_REQUEST_NOT_SUPPORTED = 6, GATT_INVALID_OFFSET = 7,
            GATT_INSUFFICIENT_AUTHORIZATION = 8, GATT_INVALID_ATTRIBUTE_LENGTH = 13,
            GATT_FAILURE = 257;
}
J
stub android/bluetooth/BluetoothGattCharacteristic <<'J'
package android.bluetooth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
public class BluetoothGattCharacteristic {
    public static final int PROPERTY_READ = 2, PROPERTY_WRITE_NO_RESPONSE = 4, PROPERTY_WRITE = 8,
            PROPERTY_NOTIFY = 16, PROPERTY_INDICATE = 32;
    public static final int PERMISSION_READ_ENCRYPTED = 2, PERMISSION_WRITE_ENCRYPTED = 32;
    public static final int FORMAT_UINT8 = 17, FORMAT_UINT16 = 18;
    private final UUID mUuid;
    private final int mProperties;
    private final List<BluetoothGattDescriptor> mDescriptors = new ArrayList<>();
    private byte[] mValue;
    public BluetoothGattCharacteristic(UUID uuid, int properties, int permissions) {
        mUuid = uuid;
        mProperties = properties;
    }
    public UUID getUuid() { return mUuid; }
    public int getProperties() { return mProperties; }
    public byte[] getValue() { return mValue; }
    public Integer getIntValue(int format, int offset) { return (int) mValue[offset]; }
    public boolean setValue(byte[] v) { mValue = v; return true; }
    public boolean setValue(int v, int format, int offset) {
        mValue = new byte[] {(byte) v, (byte) (v >> 8)};
        return true;
    }
    public boolean setValue(String v) { return setValue(v.getBytes()); }
    public boolean addDescriptor(BluetoothGattDescriptor d) {
        d.mCharacteristic = this;
        return mDescriptors.add(d);
    }
    public BluetoothGattDescriptor getDescriptor(UUID uuid) { return mDescriptors.get(0); }
}
J
stub android/bluetooth/BluetoothGattDescriptor <<'J'
package android.bluetooth;
import java.util.UUID;
public class BluetoothGattDescriptor {
    public static final byte[] ENABLE_NOTIFICATION_VALUE = {1, 0};
    public static final byte[] ENABLE_INDICATION_VALUE = {2, 0};
    public static final byte[] DISABLE_NOTIFICATION_VALUE = {0, 0};
    public static final int PERMISSION_READ_ENCRYPTED = 2, PERMISSION_WRITE_ENCRYPTED = 32;
    BluetoothGattCharacteristic mCharacteristic;
    private final UUID mUuid;
    public BluetoothGattDescriptor(UUID uuid, int permissions) { mUuid = uuid; }
    public UUID getUuid() { return mUuid; }
    public BluetoothGattCharacteristic getCharacteristic() { return mCharacteristic; }
    public boolean setValue(byte[] v) { return true; }
    public int getPermissions() { return 34; }
    public byte[] getValue() { return DISABLE_NOTIFICATION_VALUE; }
}
J
stub android/bluetooth/BluetoothGattService <<'J'
package android.bluetooth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
public class BluetoothGattService {
    public static final int SERVICE_TYPE_PRIMARY = 0;
    private final List<BluetoothGattCharacteristic> mList = new ArrayList<>();
    public BluetoothGattService(UUID uuid, int type) {}
    public boolean addCharacteristic(BluetoothGattCharacteristic c) { return mList.add(c); }
    public List<BluetoothGattCharacteristic> getCharacteristics() { return mList; }
    public BluetoothGattCharacteristic getCharacteristic(UUID uuid) {
        return mList.stream().filter(c -> c.getUuid().equals(uuid)).findFirst().orElse(null);
    }
}
J
stub android/bluetooth/BluetoothGattServerCallback <<'J'
package android.bluetooth;
public abstract class BluetoothGattServerCallback {
    public void onConnectionStateChange(BluetoothDevice d, int s, int n) {}
    public void onServiceAdded(int s, BluetoothGattService service) {}
    public void onCharacteristicReadRequest(BluetoothDevice d, int r, int o,
            BluetoothGattCharacteristic c) {}
    public void onCharacteristicWriteRequest(BluetoothDevice d, int r,
            BluetoothGattCharacteristic c, boolean p, boolean n, int o, byte[] v) {}
    public void onDescriptorReadRequest(BluetoothDevice d, int r, int o,
            BluetoothGattDescriptor c) {}
    public void onDescriptorWriteRequest(BluetoothDevice d, int r, BluetoothGattDescriptor c,
            boolean p, boolean n, int o, byte[] v) {}
}
J
stub android/bluetooth/BluetoothLeAudio <<'J'
package android.bluetooth;
public class BluetoothLeAudio {
    public static final int CONTEXT_TYPE_CONVERSATIONAL = 2;
    public static final int GROUP_ID_INVALID = -1;
}
J
stub android/bluetooth/BluetoothLeCall <<'J'
package android.bluetooth;
import java.util.UUID;
public class BluetoothLeCall {
    public static final int STATE_INCOMING = 0, STATE_DIALING = 1, STATE_ALERTING = 2,
            STATE_ACTIVE = 3, STATE_LOCALLY_HELD = 4, STATE_REMOTELY_HELD = 5,
            STATE_LOCALLY_AND_REMOTELY_HELD = 6;
    public static final int FLAG_OUTGOING_CALL = 1, FLAG_WITHHELD_BY_SERVER = 2,
            FLAG_WITHHELD_BY_NETWORK = 4;
    private final UUID mUuid;
    private final int mState;
    public BluetoothLeCall(UUID uuid, int state) { mUuid = uuid; mState = state; }
    public UUID getUuid() { return mUuid; }
    public String getUri() { return "tel:1"; }
    public String getFriendlyName() { return "x"; }
    public int getState() { return mState; }
    public int getCallFlags() { return 0; }
    public boolean isIncomingCall() { return mState == STATE_INCOMING; }
}
J
stub bluetooth/constants/Core <<'J'
package bluetooth.constants;
public class Core { public static final int GATT_MAX_ATTR_LEN = 512; }
J
stub com/google/protobuf/ByteString <<'J'
package com.google.protobuf;
public record ByteString(byte[] toByteArray) {
    public static ByteString copyFrom(byte[] b) { return new ByteString(b.clone()); }
}
J
for a in GuardedBy VisibleForTesting; do
    v='String value() default "";'; [ "$a" = VisibleForTesting ] && v=
    echo "package com.android.internal.annotations; public @interface $a { $v }" \
        | stub "com/android/internal/annotations/$a"
done
stub com/android/bluetooth/BluetoothEventLogger <<'J'
package com.android.bluetooth;
public class BluetoothEventLogger {
    public BluetoothEventLogger(int n, String t) {}
    public void add(String m) {}
    public void logd(String t, String m) {}
    public void logw(String t, String m) {}
    public void loge(String t, String m) {}
    public void dump(StringBuilder sb) {}
}
J
stub com/android/bluetooth/Util <<'J'
package com.android.bluetooth;
import android.os.ParcelUuid;
import java.util.List;
public class Util {
    public static ParcelUuid[] byteArrayToUuid(byte[] b) { return new ParcelUuid[0]; }
    public static byte[] uuidsToByteArray(ParcelUuid[] u) { return new byte[0]; }
    public static byte[] uuidsToByteArray(List<ParcelUuid> u) { return new byte[0]; }
    public static String cccIntToStr(Short v) { return "" + v; }
}
J
stub com/android/bluetooth/flags/Flags <<'J'
package com.android.bluetooth.flags;
public class Flags { public static boolean tbsImproveCccHandling() { return true; } }
J
stub com/android/bluetooth/telephony/BluetoothInCallService <<'J'
package com.android.bluetooth.telephony;
public class BluetoothInCallService {
    public static final int BEARER_TECHNOLOGY_GSM = 4;
    public static class Capability {
        public static final int HOLD_CALL = 1, JOIN_CALLS = 2;
    }
    public static class Result {
        public static final int SUCCESS = 0, ERROR_UNKNOWN_CALL_ID = 1,
                ERROR_INVALID_URI = 2, ERROR_APPLICATION = 3;
    }
}
J
stub com/android/bluetooth/le_audio/ContentControlIdKeeper <<'J'
package com.android.bluetooth.le_audio;
public class ContentControlIdKeeper {
    public static final int CCID_INVALID = 0;
    private static int sNext = 1;
    public static int acquireCcid(android.content.Context x, android.os.ParcelUuid u, int context) { return sNext++; }
    public static void releaseCcid(android.content.Context x, int c) {}
}
J
stub com/android/bluetooth/le_audio/LeAudioService <<'J'
package com.android.bluetooth.le_audio;
import android.bluetooth.BluetoothDevice;
public class LeAudioService {
    public int getGroupId(BluetoothDevice d) { return 1; }
    public int getActiveGroupId() { return 1; }
    public boolean isInbandRingtoneEnabled(int g) { return true; }
    public java.util.Set<BluetoothDevice> getLocalBroadcastReceivers() {
        return java.util.Set.of();
    }
    public boolean isPrimaryDevice(BluetoothDevice d) { return true; }
    public void setInCall(boolean b) {}
}
J
stub com/android/bluetooth/btservice/AdapterService <<'J'
package com.android.bluetooth.btservice;
import android.bluetooth.BluetoothDevice;
import com.android.bluetooth.le_audio.LeAudioService;
import java.util.Optional;
import java.util.concurrent.Executor;
public class AdapterService extends android.content.Context {
    public interface BluetoothStateCallback { void onBluetoothStateChange(int p, int n); }
    public static class Profiles {
        public Optional<LeAudioService> getLeAudio() { return Optional.of(new LeAudioService()); }
    }
    public Runnable onSelect = () -> {};
    public Profiles getProfileManager() { return new Profiles(); }
    public boolean setActiveDevice(BluetoothDevice d, int p) { onSelect.run(); return true; }
    public void startActivity(android.content.Intent i) {}
    public <T> T getSystemService(Class<T> c) {
        return c.cast(new android.media.AudioManager());
    }
    public Object registerReceiver(android.content.BroadcastReceiver r,
            android.content.IntentFilter f) { return null; }
    public void unregisterReceiver(android.content.BroadcastReceiver r) {}
    public Executor getMainExecutor() { return Runnable::run; }
    public void registerBluetoothStateCallback(Executor e, BluetoothStateCallback c) {}
    public void unregisterBluetoothStateCallback(BluetoothStateCallback c) {}
    public BluetoothDevice[] getBondedDevices() { return new BluetoothDevice[0]; }
    public byte[] getMetadata(BluetoothDevice d, int k) { return null; }
    public boolean setMetadata(BluetoothDevice d, int k, byte[] v) { return true; }
}
J
stub com/android/bluetooth/tbs/TbsService <<'J'
package com.android.bluetooth.tbs;
import android.bluetooth.BluetoothDevice;
import java.util.List;
import java.util.UUID;
public class TbsService {
    public interface Callback {
        void onBearerRegistered(int ccid);
        void onAcceptCall(int requestId, UUID uuid);
        void onTerminateCall(int requestId, UUID uuid);
        void onHoldCall(int requestId, UUID uuid);
        void onUnholdCall(int requestId, UUID uuid);
        void onPlaceCall(int requestId, UUID uuid, String uri);
        void onJoinCalls(int requestId, List<UUID> uuids);
    }
    int mAccess = BluetoothDevice.ACCESS_ALLOWED;
    public void onDeviceUnauthorized(BluetoothDevice d) {}
    public int getDeviceAuthorization(BluetoothDevice d) { return mAccess; }
}
J
stub com/android/bluetooth/tbs/BluetoothGattServerProxy <<'J'
package com.android.bluetooth.tbs;
import android.bluetooth.*;
import java.util.List;
import java.util.UUID;
public class BluetoothGattServerProxy {
    BluetoothGattServerCallback mCallback;
    BluetoothGattService mService;
    public BluetoothGattServerProxy(android.content.Context c) {}
    public boolean open(BluetoothGattServerCallback c) { mCallback = c; return true; }
    public void close() {}
    public boolean addService(BluetoothGattService s) { mService = s; return true; }
    public BluetoothGattService getService(UUID u) { return mService; }
    public boolean sendResponse(BluetoothDevice d, int r, int s, int o, byte[] v) { return true; }
    public int notifyCharacteristicChanged(BluetoothDevice d, BluetoothGattCharacteristic c,
            boolean f, byte[] v) { return 0; }
    public boolean notifyCharacteristicChanged(BluetoothDevice d, BluetoothGattCharacteristic c,
            boolean f) { return true; }
    public List<BluetoothDevice> getConnectedDevices() { return List.of(); }
}
J
mkdir "$out/c"
javac --release 21 -nowarn -d "$out/c" $(find "$out/s" -name '*.java') "$src"/tbs/{TbsGeneric,TbsGatt,TbsCall}.java \
    "$src/mcp/GattOpContext.java" "$here/CallControlLockTest.java"
java -cp "$out/c" com.android.bluetooth.tbs.CallControlLockTest
