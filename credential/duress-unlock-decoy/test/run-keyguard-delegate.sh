#!/bin/bash
# Runs the real KeyguardServiceDelegate in random orders (KeyguardDelegateWalk.java): the threads of system_server cross
# each other at each call that the class makes. The Android classes around it are stubs, written below.
# Usage: run-keyguard-delegate.sh <frameworks/base with the patches> [<number of walks>]
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
S=$(cd "$1" && pwd)/services/core/java/com/android/server
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# stub <package> <class> <source after the package line>
stub() {
    local dir=$OUT/stub/${1//.//}
    mkdir -p "$dir"
    echo "package $1; $3" > "$dir/$2.java"
}
for a in NonNull Nullable UptimeMillisLong UserIdInt; do
    stub android.annotation $a "import java.lang.annotation.*;
        @Target({ElementType.TYPE_USE, ElementType.METHOD, ElementType.PARAMETER, ElementType.FIELD}) public @interface $a {}"
done
stub com.android.internal.annotations GuardedBy 'public @interface GuardedBy { String[] value(); }'
stub android.tracing.changelogging TrackedField 'public @interface TrackedField {
    long proto() default 0; boolean isProtoInlined() default false; }'
stub android.app ActivityManagerInternal 'public interface ActivityManagerInternal {
    AuthorizedSwitch getAuthorizedSwitchInFlight(); int getCurrentUserId();
    boolean onKeyguardLeft(); void releaseKeyguardExitHeldForLock(); }'
stub android.app IActivityTaskManager 'public interface IActivityTaskManager {
    void setLockScreenShown(boolean keyguard, boolean aod) throws android.os.RemoteException; }'
stub android.app ActivityTaskManager 'public final class ActivityTaskManager {
    public static IActivityTaskManager sService;
    public static IActivityTaskManager getService() { return sService; } }'
stub android.app DreamManager 'public final class DreamManager {
    public @interface DreamStartReason {} public @interface DreamStopReason {} }'
stub android.app.trust TrustManager 'public interface TrustManager { void reportKeyguardShowingChanged(); }'
stub android.content ComponentName 'public final class ComponentName {
    public static ComponentName unflattenFromString(String s) { return new ComponentName(); } }'
stub android.content Intent 'public final class Intent {
    public static final int FLAG_DEBUG_TRIAGED_MISSING = 1;
    public void addFlags(int flags) {} public void setComponent(ComponentName c) {} }'
stub android.content ServiceConnection 'public interface ServiceConnection {
    void onServiceConnected(ComponentName name, android.os.IBinder service);
    void onServiceDisconnected(ComponentName name); }'
stub android.content Context 'public interface Context {
    int BIND_AUTO_CREATE = 1;
    default Context getApplicationContext() { return this; }
    default android.content.res.Resources getResources() { return new android.content.res.Resources(); }
    <T> T getSystemService(Class<T> c);
    boolean bindServiceAsUser(Intent i, ServiceConnection c, int flags, android.os.Handler h, android.os.UserHandle u); }'
stub android.content.res Resources 'public final class Resources { public String getString(int id) { return ""; } }'
stub com.android.internal R 'public final class R { public static final class string {
    public static final int config_keyguardComponent = 1; } }'
stub android.os Binder 'public class Binder implements IBinder {
    public static long clearCallingIdentity() { return 0; } public static void restoreCallingIdentity(long t) {} }'
stub android.os IBinder 'public interface IBinder {}'
stub android.os Bundle 'public final class Bundle {}'
stub android.os Handler 'public interface Handler { boolean post(Runnable r); }'
stub android.os PowerManager 'public final class PowerManager {
    public @interface WakeReason {} public @interface GoToSleepReason {} }'
stub android.os RemoteException 'public class RemoteException extends Exception { private static final long serialVersionUID = 1; }'
stub android.os UserHandle 'public final class UserHandle {
    public static final int USER_NULL = -10000; public static final UserHandle SYSTEM = new UserHandle(); }'
stub android.service.dreams DreamManagerInternal 'public interface DreamManagerInternal {
    interface DreamManagerStateListener { void onDreamingStarted(int reason); void onDreamingStopped(int reason); }
    void registerDreamManagerStateListener(DreamManagerStateListener l); }'
stub android.util Log 'public final class Log { public static int v(String tag, String message) { return 0; } }'
stub android.util Slog 'public final class Slog { public static int w(String tag, String message) { return 0; }
    public static int w(String tag, String message, Throwable e) { return 0; } }'
stub android.util.proto ProtoOutputStream 'public final class ProtoOutputStream {
    public long start(long id) { return 0; } public void end(long token) {}
    public void write(long id, boolean v) {} public void write(long id, int v) {} }'
stub com.android.internal.tracing.winscope.protos Windowmanagerservice 'public final class Windowmanagerservice {
    public static final class KeyguardServiceDelegateProto { public static final long
        INTERACTIVE_STATE = 1, OCCLUDED = 2, SCREEN_STATE = 3, SHOWING = 4; } }'
P=com.android.internal.policy
stub $P IKeyguardDismissCallback 'public interface IKeyguardDismissCallback {}'
stub $P IKeyguardDrawnCallback 'public interface IKeyguardDrawnCallback { void onDrawn();
    abstract class Stub implements IKeyguardDrawnCallback {} }'
stub $P IKeyguardExitCallback 'public interface IKeyguardExitCallback { void onKeyguardExitResult(boolean success);
    abstract class Stub implements IKeyguardExitCallback {} }'
stub $P IKeyguardStateCallback 'public interface IKeyguardStateCallback {
    void onShowingStateChanged(boolean showing, int userId, int lockRequest); void onSimSecureStateChanged(boolean s);
    void onInputRestrictedStateChanged(boolean r); void onTrustedChanged(boolean t);
    abstract class Stub implements IKeyguardStateCallback {} }'
stub $P IKeyguardService 'import android.os.*; public interface IKeyguardService extends IBinder {
    abstract class Stub { public static IKeyguardService asInterface(IBinder b) { return (IKeyguardService) b; } }
    void restoreKeyguardState(KeyguardState s, IKeyguardStateCallback c, IKeyguardDrawnCallback d, boolean timeout,
        Bundle options, int lockRequest) throws RemoteException;
    void doKeyguardTimeout(Bundle options, int lockRequest) throws RemoteException;
    void setCurrentUser(int userId) throws RemoteException;
    default void verifyUnlock(IKeyguardExitCallback c) throws RemoteException {}
    default void setOccluded(boolean o) throws RemoteException {}
    default void dismiss(IKeyguardDismissCallback c, CharSequence m) throws RemoteException {}
    default void onDreamingStarted(int reason) throws RemoteException {}
    default void onDreamingStopped() throws RemoteException {}
    default void onStartedWakingUp(int reason, boolean gesture) throws RemoteException {}
    default void onFinishedWakingUp() throws RemoteException {}
    default void onScreenTurningOff() throws RemoteException {}
    default void onScreenTurnedOff() throws RemoteException {}
    default void onScreenTurningOn(int reason, IKeyguardDrawnCallback c) throws RemoteException {}
    default void onScreenTurnedOn() throws RemoteException {}
    default void onStartedGoingToSleep(int reason) throws RemoteException {}
    default void onFinishedGoingToSleep(int reason, boolean gesture) throws RemoteException {}
    default void setKeyguardEnabled(boolean e) throws RemoteException {}
    default void onSystemReady() throws RemoteException {}
    default void showDismissibleKeyguard() throws RemoteException {}
    default void startKeyguardExitAnimation(long start, long fade) throws RemoteException {}
    default void onBootCompleted() throws RemoteException {}
    default void onShortPowerPressedGoHome() throws RemoteException {}
    default void dismissKeyguardToLaunch(android.content.Intent i) throws RemoteException {}
    default void onSystemKeyPressed(int key) throws RemoteException {} }'
stub $P KeyguardState 'public final class KeyguardState {
    public static final int INTERACTIVE_STATE_SLEEP = 0, INTERACTIVE_STATE_WAKING = 1, INTERACTIVE_STATE_AWAKE = 2,
        INTERACTIVE_STATE_GOING_TO_SLEEP = 3, SCREEN_STATE_OFF = 0, SCREEN_STATE_TURNING_ON = 1, SCREEN_STATE_ON = 2,
        SCREEN_STATE_TURNING_OFF = 3;
    public int userId, screenState, interactiveState;
    public boolean occluded, dreaming, systemReady, enabled, bootCompleted; }'
stub com.android.internal.widget LockPatternUtils 'public final class LockPatternUtils {
    public static java.util.function.IntPredicate sSecure;
    public LockPatternUtils(android.content.Context c) {} public boolean isSecure(int userId) { return sSecure.test(userId); } }'
stub com.android.server LocalServices 'public final class LocalServices {
    public static final java.util.Map<Class<?>, Object> SERVICES = new java.util.HashMap<>();
    public static <T> T getService(Class<T> c) { return c.cast(SERVICES.get(c)); } }'
stub com.android.server.grab GrabDetectionService 'public interface GrabDetectionService { void onKeyguardShowingChanged(boolean s); }'
stub com.android.server.wm EventLogTags 'public final class EventLogTags {
    public static void writeWmSetKeyguardOccluded(int o, int a, int t, String r) {} }'
for c in AutoReboot UsbPortSecurityHooks; do
    stub com.android.server.policy.keyguard $c "public final class $c {
        public interface Told { void told(boolean showing, int userId); }
        public static Told sTold;
        static void onKeyguardShowingStateChanged(android.content.Context c, boolean showing, int userId) {
            sTold.told(showing, userId); } }"
done

mapfile -t STUBS < <(find "$OUT/stub" -name '*.java')
FB=$(cd "$1" && pwd)
javac --release 17 -nowarn -d "$OUT" "${STUBS[@]}" "$FB/core/java/android/app/AuthorizedSwitch.java" \
    "$S/am/AuthorizedSwitchInFlight.java" \
    "$S/policy/keyguard/"{KeyguardReportOrder,OrderedCalls,KeyguardServiceDelegate}.java \
    "$T/../../../test-support/StateWalk.java" "$T/KeyguardDelegateWalk.java" 2>&1 | { grep -v '^Note:' || true; }
# The class collects garbage at each lock, which would take the time of the walks.
java -ea -XX:+DisableExplicitGC --finalization=disabled -cp "$OUT" org.oblivios.test.KeyguardDelegateWalk "${@:2}"
