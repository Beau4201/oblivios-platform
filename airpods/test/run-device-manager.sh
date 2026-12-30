#!/bin/bash
# Runs the real ActiveDeviceManager, AirPodsRouteTracker, AirPodsDeathWatch and the audio route of AdapterService in
# random orders (DeviceManagerWalk.java). The Android classes and the profile services around them are stubs, written
# below; the audio route is cut out of the source of AdapterService.
# Usage: run-device-manager.sh <packages/modules/Bluetooth with the patches> [<number of walks>]
# A file that the first argument does not hold is read in SOURCES, a packages/modules/Bluetooth of the same release.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
BT=$(cd "$1" && pwd)
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

src() {
    local f=android/app/src/com/android/bluetooth/btservice/$1
    if [ -f "$BT/$f" ]; then echo "$BT/$f"; else ls "${SOURCES:-$HOME/aosp/platform-primary/packages/modules/Bluetooth}/$f"; fi
}

# stub <package> <class> <source after the package line>
stub() {
    local dir=$OUT/stub/${1//.//}
    mkdir -p "$dir"
    echo "package $1; $3" > "$dir/$2.java"
}
D=android.bluetooth.BluetoothDevice
stub android.annotation Nullable 'public @interface Nullable {}'
stub com.android.internal.annotations GuardedBy 'public @interface GuardedBy { String[] value(); }'
stub com.android.internal.annotations VisibleForTesting 'public @interface VisibleForTesting {}'
stub android.bluetooth BluetoothAdapter 'public final class BluetoothAdapter {
    public static final int ACTIVE_DEVICE_AUDIO = 0, ACTIVE_DEVICE_PHONE_CALL = 1, ACTIVE_DEVICE_ALL = 2;
    public @interface ActiveDeviceUse {} }'
stub android.bluetooth BluetoothDevice 'public record BluetoothDevice(String address) {
    public String getAddress() { return address; } }'
stub android.bluetooth BluetoothHearingAid 'public final class BluetoothHearingAid { public static final long HI_SYNC_ID_INVALID = 0; }'
stub android.bluetooth BluetoothLeAudio 'public final class BluetoothLeAudio { public static final int GROUP_ID_INVALID = -1; }'
stub android.bluetooth BluetoothProfile 'public final class BluetoothProfile {
    public static final int HEADSET = 1, A2DP = 2, HEARING_AID = 21, LE_AUDIO = 22, CSIP_SET_COORDINATOR = 25, HAP_CLIENT = 28;
    public static final int STATE_DISCONNECTED = 0, STATE_CONNECTED = 2;
    public static final int CONNECTION_POLICY_ALLOWED = 100, CONNECTION_POLICY_FORBIDDEN = 0;
    public static String getProfileName(int p) { return ""; } public static String getConnectionStateName(int s) { return ""; } }'
stub android.bluetooth BluetoothSinkAudioPolicy 'public final class BluetoothSinkAudioPolicy {
    public static final int POLICY_NOT_ALLOWED = 2; public int getActiveDevicePolicyAfterConnection() { return 0; } }'
stub android.bluetooth State 'public final class State { public static final int ON = 12; }'
stub android.media AudioDeviceCallback 'public abstract class AudioDeviceCallback {
    public void onAudioDevicesAdded(AudioDeviceInfo[] a) {} public void onAudioDevicesRemoved(AudioDeviceInfo[] r) {} }'
stub android.media AudioDeviceInfo 'public final class AudioDeviceInfo {
    public static final int TYPE_BLUETOOTH_SCO = 7, TYPE_BLUETOOTH_A2DP = 8, TYPE_HEARING_AID = 23, TYPE_BLE_HEADSET = 26,
        TYPE_BLE_SPEAKER = 27, TYPE_BLE_HEARING_AID = 37;
    public String getAddress() { return null; } public int getType() { return 0; }
    public boolean isSink() { return false; } public boolean isSource() { return false; } }'
stub android.media AudioManager 'public final class AudioManager {
    public static final int MODE_NORMAL = 0, MODE_RINGTONE = 1, STREAM_MUSIC = 3;
    public int getMode() { return MODE_NORMAL; } public int getStreamVolume(int s) { return 10; }
    public int getStreamMinVolume(int s) { return 0; } public void setStreamVolume(int s, int v, int f) {}
    public void registerAudioDeviceCallback(AudioDeviceCallback c, android.os.Handler h) {}
    public void unregisterAudioDeviceCallback(AudioDeviceCallback c) {} }'
stub android.os IBinder 'public interface IBinder {}'
stub android.os SystemClock 'public final class SystemClock { public static void sleep(long ms) {}
    public static long elapsedRealtime() { return 0; } public static long uptimeMillis() { return 0; } }'
stub android.os Looper 'public final class Looper { public static boolean sOnHandler;
    public boolean isCurrentThread() { return sOnHandler; } }'
stub android.os HandlerThread 'public final class HandlerThread { public HandlerThread(String n) {}
    public void quitSafely() {} public void join(long ms) throws InterruptedException {} }'
stub android.os Handler 'import java.util.*; public final class Handler {
    public static Handler sLast;
    public record Delayed(Runnable work, Object token, long at) {}
    public final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    public final List<Delayed> delayed = new ArrayList<>();
    public long now;
    public Handler(Looper l) { sLast = this; }
    public Looper getLooper() { return new Looper(); }
    public boolean post(Runnable r) { return queue.add(r); }
    public boolean postDelayed(Runnable r, long ms) { return postDelayed(r, null, ms); }
    public boolean postDelayed(Runnable r, Object token, long ms) { return delayed.add(new Delayed(r, token, now + ms)); }
    public void removeCallbacks(Runnable r) { delayed.removeIf(d -> d.work == r); }
    public void removeCallbacksAndMessages(Object token) { delayed.removeIf(d -> d.token == token); } }'
stub android.util ArraySet 'public final class ArraySet<T> extends java.util.LinkedHashSet<T> {}'
stub android.util Log 'public final class Log { public static int v(String t, String m) { return 0; }
    /** The lines stand between the calls of a selection: here another thread can come in between. */
    public static Runnable sBetween = () -> {};
    public static int d(String t, String m) { return 0; } public static int i(String t, String m) { sBetween.run(); return 0; }
    public static int w(String t, String m) { return 0; } public static int e(String t, String m) { return 0; } }'
P=com.android.bluetooth
stub $P BluetoothEventLogger 'public final class BluetoothEventLogger { public BluetoothEventLogger(int n, String t) {}
    public void logi(String t, String m) {} public void dump(StringBuilder s) {} public void dump(java.io.PrintWriter s) {} }'
stub $P BluetoothMethodProxy 'public final class BluetoothMethodProxy {
    public static BluetoothMethodProxy getInstance() { return new BluetoothMethodProxy(); }
    public void threadStart(android.os.HandlerThread t) {}
    public android.os.Looper handlerThreadGetLooper(android.os.HandlerThread t) { return new android.os.Looper(); } }'
stub $P Util "public final class Util { public static final String BT_PREFIX = \"\";
    public static boolean isDualModeAudioEnabled() { return false; }
    public static byte[] getBytesFromAddress(String a) { return null; }
    public static boolean remoteDeviceIsWatch(Object s, $D d) { return false; } }"
stub $P.flags Flags 'public final class Flags { public static boolean sHelpers;
    public static boolean admUseSetActiveDeviceHelpers() { return sHelpers; }
    public static boolean admCentralizeActiveDeviceHandling() { return true; }
    public static boolean admSuspendFallbackDuringChange() { return false; }
    public static boolean admFixFallbackDeviceSearch() { return false; }
    public static boolean admFixLeActiveDeviceFallback() { return true; }
    public static boolean admLeActiveDeviceChangeForbidConnectionPolicies() { return true; } }'
stub $P.storage BluetoothStorageManager "import java.util.*; public final class BluetoothStorageManager {
    /** The last one to connect comes last. */
    public final List<$D> recent = new ArrayList<>();
    public $D getMostRecentlyConnectedDeviceInList(List<$D> l) {
        $D last = null; for ($D d : recent) if (l.contains(d)) last = d; return last; }
    public List<$D> getMostRecentlyConnectedDevices() { return recent; }
    public int getAvrcpVolume($D d, int v) { return v; } public void setAvrcpVolume($D d, int v) {} }"
SERVICE="public interface Host { boolean activate(boolean a2dp, $D d); $D active(boolean a2dp); $D fallback(boolean a2dp); int policy($D d); }
    public static Host sHost;
    public $D getActiveDevice() { return sHost.active(A2DP); }
    public $D getFallbackDevice() { return sHost.fallback(A2DP); }
    public int getConnectionPolicy($D d) { return sHost.policy(d); }
    public boolean setConnectionPolicy($D d, int p) { return true; }
    public boolean setActiveDevice($D d) { return sHost.activate(A2DP, d); }"
stub $P.a2dp A2dpService "public final class A2dpService { private static final boolean A2DP = true; $SERVICE
    public boolean removeActiveDevice(boolean stop) { return sHost.activate(true, null); }
    public boolean handleAudioDeviceAdded($D d) { return false; } public void handleAudioDeviceRemoved() {} }"
stub $P.hfp HeadsetService "public final class HeadsetService { private static final boolean A2DP = false;
    ${SERVICE//interface Host/interface Host extends com.android.bluetooth.a2dp.A2dpService.Host}
    public android.bluetooth.BluetoothSinkAudioPolicy getHfpCallAudioPolicy($D d) { return null; }
    public boolean isInbandRingingEnabled() { return true; }
    public boolean handleAudioDeviceAdded($D d) { return false; } public void handleAudioDeviceRemoved($D d) {} }"
# The one hearing aid is allowed and refuses, unless a scenario lets it accept; LE Audio is not on this phone.
stub $P.hearingaid HearingAidService "public final class HearingAidService { public long getHiSyncId($D d) { return 7; }
    public static Runnable sAsked = () -> {};
    public static java.util.function.BooleanSupplier sAccepts = () -> false;
    public java.util.List<$D> getConnectedPeerDevices(long id) { return java.util.List.of(); } public java.util.List<$D> getActiveDevices() { return null; }
    public int getConnectionPolicy($D d) { sAsked.run(); return d.getAddress().endsWith(\"03\") ? 100 : 0; }
    public boolean setActiveDevice($D d) { return sAccepts.getAsBoolean(); } public boolean setConnectionPolicy($D d, int p) { return true; }
    public boolean removeActiveDevice(boolean s) { return true; } public $D getActiveDevice() { return null; }
    public boolean handleAudioDeviceAdded() { return false; } public boolean handleAudioDeviceRemoved() { return false; } }"
stub $P.le_audio LeAudioService "public final class LeAudioService { public java.util.List<$D> getActiveDevices() { return null; }
    public void deviceConnected($D d) {} public void deviceDisconnected($D d, boolean f) {} public int getConnectionPolicy($D d) { return 0; }
    public boolean setConnectionPolicy($D d, int p) { return true; }
    public java.util.List<$D> getGroupDevices(int g) { return null; } public java.util.List<$D> getGroupDevices($D g) { return null; }
    public int getGroupId($D d) { return 0; } public $D getLeadDevice($D d) { return null; }
    public boolean isBroadcastStarted() { return false; } public boolean isGroupAvailableForStream(int g) { return false; }
    public boolean removeActiveDevice(boolean s) { return false; } public boolean setActiveDevice($D d) { return false; }
    public boolean handleAudioDeviceAdded($D d, int t, boolean a, boolean b) { return false; }
    public void handleAudioDeviceRemoved($D d, int t, boolean a, boolean b) {} }"

S=$OUT/stub/com/android/bluetooth/btservice
mkdir -p "$S"
{
    echo "package $P.btservice;
import android.bluetooth.BluetoothDevice; import android.os.IBinder; import android.util.Log; import java.util.Optional;
import java.util.function.BooleanSupplier;
public final class AdapterService {
    public interface BluetoothStateCallback { void onBluetoothStateChange(int from, int to); }
    public interface Host { void call(); boolean pods(BluetoothDevice d); }
    static final class Identity { boolean isRegistered(String a, BooleanSupplier bonded) { return bonded.getAsBoolean(); } }
    public static final class ProfileManager {
        public Optional<$P.a2dp.A2dpService> getA2dp() { return Optional.of(new $P.a2dp.A2dpService()); }
        public Optional<$P.hfp.HeadsetService> getHeadset() { return Optional.of(new $P.hfp.HeadsetService()); }
        public Optional<$P.le_audio.LeAudioService> getLeAudio() { return Optional.empty(); }
        public Optional<$P.hearingaid.HearingAidService> getHearingAid() {
            return Optional.of(new $P.hearingaid.HearingAidService()); } }
    private static final String TAG = \"\"; private static final int BOND_BONDED = 12;
    private final Identity mAirPodsIdentity = new Identity();
    private final AirPodsDeathWatch<IBinder> mAirPodsDeathWatch;
    private final Host mHost;
    ActiveDeviceManager mActiveDeviceManager;
    AdapterService(Host host, AirPodsDeathWatch.Linker<IBinder> linker) {
        mHost = host; mAirPodsDeathWatch = new AirPodsDeathWatch<>(linker); }
    private int getBondState(BluetoothDevice d) { return BOND_BONDED; }
    ProfileManager getProfileManager() { return new ProfileManager(); }
    boolean shouldGateAirPodsConnect(BluetoothDevice d) { return mHost.pods(d); }
    int getProfileConnectionPolicy(BluetoothDevice d, int p) { return 100; }
    boolean isProfileSupported(BluetoothDevice d, int p) { return p == 1 || p == 2; }
    boolean isAllSupportedClassicAudioProfilesActive(BluetoothDevice d) { return false; }
    <T> T getSystemService(Class<T> c) { return c.cast(new android.media.AudioManager()); }
    boolean isAvailable() { return true; }
    BluetoothDevice getDeviceFromByte(byte[] a) { return null; }
    String getRemoteName(BluetoothDevice d) { return null; }
    void registerBluetoothStateCallback(java.util.concurrent.Executor e, BluetoothStateCallback c) {}
    void unregisterBluetoothStateCallback(BluetoothStateCallback c) {}"
    awk '/^    public boolean setAirPodsAudioRoute\(/ { on = 1 } on { print } /^    void clearAirPodsWatches\(/ { last = 1 }
        last && /^    }/ { exit }' "$(src AdapterService.java)" |
        sed 's/^    void unwatchAirPodsRoute(String address) {/&\n        mHost.call();/'
    echo "}"
} > "$S/AdapterService.java"
grep -q 'void clearAirPodsWatches' "$S/AdapterService.java"
grep -q 'mHost.call();' "$S/AdapterService.java"

mapfile -t STUBS < <(find "$OUT/stub" -name '*.java')
javac --release 17 -nowarn -d "$OUT" "${STUBS[@]}" \
    "$(src ActiveDeviceManager.java)" "$(src AirPodsRouteTracker.java)" "$(src AirPodsDuckTracker.java)" \
    "$(src AirPodsDeathWatch.java)" "$T/../../test-support/StateWalk.java" "$T/DeviceManagerWalk.java" 2>&1 |
    { grep -v '^Note:' || true; }
java -ea -cp "$OUT" com.android.bluetooth.btservice.DeviceManagerWalk "${@:2}"
