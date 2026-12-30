#!/bin/bash
# Six tests on the real classes that decide an authorized switch: what its exit answers in SystemUI
# (ExitAnswers.java), a lock at each of its steps (LockCrossing.java), the names of its hold and its look (HoldNames.java), the order in which receivers are
# told of a lock (TellOrder.java), late reports of a SystemUI that has died (DeadReports.java), then random
# orders of switches, locks and reports (SwitchOrderWalk.java). The Android classes around them are stubs,
# written below.
# Usage: run.sh <frameworks/base with the patches> [<number of walks>]
#        TESTS="ExitAnswers" run.sh <frameworks/base>    only the named tests
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
FB=$(cd "$1" && pwd)
UI=$FB/packages/SystemUI/src/com/android/systemui
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# stub <package> <class> <source after the package line>
stub() {
    local dir=$OUT/stub/${1//.//}
    mkdir -p "$dir"
    echo "package $1; $3" > "$dir/$2.java"
}
stub android.annotation Nullable 'public @interface Nullable {}'
stub android.annotation WorkerThread 'public @interface WorkerThread {}'
stub android.os SystemClock 'public final class SystemClock {
    public static volatile Runnable onRead;
    public static long elapsedRealtime() {
        final Runnable r = onRead;
        if (r != null) { onRead = null; r.run(); }
        return 1000L; }
    public static long uptimeMillis() { return 1000L; } }'
stub android.os UserHandle 'public final class UserHandle {
    public static final int USER_NULL = -10000;
    public static final int USER_SYSTEM = 0; }'
stub android.os UserManager 'public abstract class UserManager {
    public static final String USER_TYPE_FULL_OBLIVIOS_DECOY = "decoy";
    public abstract java.util.List<android.content.pm.UserInfo> getUsers(); }'
stub android.content.pm UserInfo 'public final class UserInfo {
    public final int id; public final String userType;
    public UserInfo(int id, String userType) { this.id = id; this.userType = userType; } }'
stub android.content Context 'public final class Context {
    private final Object mService;
    public Context(Object service) { mService = service; }
    public <T> T getSystemService(Class<T> c) { return c.cast(mService); } }'
stub android.util Log 'public final class Log {
    public static int w(String tag, String message, Throwable e) { return 0; } }'
stub com.android.internal.widget LockPatternUtils 'public class LockPatternUtils {
    public static final class StrongAuthTracker {
        public static final int PRIMARY_AUTH_REQUIRED_FOR_SECURE_LOCK_DEVICE = 1;
        public static final int STRONG_BIOMETRIC_AUTH_REQUIRED_FOR_SECURE_LOCK_DEVICE = 2; }
    public static final int SWITCH_GRANTED = 0;
    public static final int SWITCH_NOT_AUTHORIZED = 1;
    public static final int SWITCH_REFUSED = 2;
    public int consumeDecoySwitchAuthorizationForBouncerSkip(int userId, long checkStartedAtMillis) {
        return SWITCH_NOT_AUTHORIZED; }
    public void dropDecoySwitchAuthorizations(long lockedAtMillis) {}
    public boolean consumeDecoySwitchAuthorizationForActiveDismiss(int userId) { return false; }
    public int getStrongAuthForUser(int userId) { return 0; }
    public void userPresent(int userId) {} }'
stub com.android.systemui.scene.shared.flag SceneContainerFlag 'public final class SceneContainerFlag {
    public static boolean isEnabled() { return true; } }'
stub com.android.systemui.statusbar.phone BiometricUnlockController 'public final class BiometricUnlockController {
    public static final int MODE_NONE = 0; }'

# The exit that the window manager holds, cut out of ActivityTaskManagerService: what comes after the hold is a stub.
WM=$FB/services/core/java/com/android/server/wm/ActivityTaskManagerService.java
mkdir -p "$OUT/stub/com/android/server/wm"
{
    echo 'package com.android.server.wm;
import android.app.AuthorizedSwitch;
import android.os.SystemClock;
public abstract class HeldExit {
    @interface GuardedBy { String value(); }
    @interface VisibleForTesting {}
    public interface Am {
        AuthorizedSwitch getAuthorizedSwitchToAwait(boolean covered);
        AuthorizedSwitch getAuthorizedSwitchInFlight();
        void onDecoySwitchApplied(int userId);
        void giveUpAuthorizedSwitch(int id); }
    static final class Clock {
        Runnable next;
        void removeCallbacks(Runnable r) { next = null; }
        void postDelayed(Runnable r, long ms) { next = r; } }
    static final class Aod { boolean isAodShowing(int display) { return false; } }
    static final class Slog { static void i(String tag, String message) {} }
    private static final String TAG = "walk";
    private static final int DEFAULT_DISPLAY = 0;
    private final Object mGlobalLock = new Object();
    private final Clock mH = new Clock();
    private final Aod mKeyguardController = new Aod();
    private final Am mAmInternal;
    private boolean mKeyguardShown = true;
    protected HeldExit(Am am) { mAmInternal = am; }
    /** The windows behind the lock screen show: it goes away, or it is hidden. */
    protected abstract void uncovered(boolean hidden);
    public boolean isInFront() { return mKeyguardShown; }
    public boolean holds() { return mKeyguardGoingAwayHeld || mLockScreenHideHeld; }
    public void arrives(int userId) { releaseHeldKeyguardExit(userId); }
    public void shows(boolean showing) { synchronized (mGlobalLock) { setLockScreenShownLocked(showing, false); } }
    public boolean runsOut() {
        final Runnable r = mH.next;
        mH.next = null;
        if (r != null) r.run();
        return r != null; }'
    sed -n '/^    void setLockScreenShownLocked(/,/^        if (mKeyguardShown != keyguardShowing) {/p' "$WM" | head -n -1
    echo '        final boolean hidden = mKeyguardShown && !keyguardShowing;
        mKeyguardShown = keyguardShowing;
        if (hidden) uncovered(true); }'
    sed -n '/^    private boolean mKeyguardGoingAwayHeld;/,/^    public void keyguardGoingAway(int flags)/p' "$WM" | head -n -2
    echo '    public void keyguardGoingAway(int flags) { synchronized (mGlobalLock) {'
    sed -n '/^                final boolean stageCovers =/,/^                boolean isPowerModePreApplied/p' "$WM" | head -n -1
    echo '        uncovered(false); } } }'
} > "$OUT/stub/com/android/server/wm/HeldExit.java"
stub android.os Build 'public final class Build { public static final boolean IS_DEBUGGABLE = false; }'

mapfile -t STUBS < <(find "$OUT/stub" -name '*.java')
javac --release 17 -Xlint:all -Werror -d "$OUT" "${STUBS[@]}" \
    "$FB/services/core/java/com/android/server/DecoyLookGate.java" \
    "$FB/services/core/java/com/android/server/DecoyWallpaperHold.java" \
    "$FB/core/java/android/app/AuthorizedSwitch.java" \
    "$FB/services/core/java/com/android/server/am/AuthorizedSwitchInFlight.java" \
    "$FB/services/core/java/com/android/server/policy/keyguard/KeyguardReportOrder.java" \
    "$FB/services/core/java/com/android/server/policy/keyguard/OrderedCalls.java" \
    "$UI/keyguard/AuthorizedSwitchExit.java" \
    "$T/../../../test-support/StateWalk.java" \
    "$T/ExitAnswers.java" "$T/LockCrossing.java" "$T/HoldNames.java" "$T/TellOrder.java" "$T/DeadReports.java" \
    "$T/SwitchOrderWalk.java"
# A copy of the exit that a lock can cross before each use of its state (LockCrossing.java).
mkdir "$OUT/crossed"
sed -e 's/\bsState\./crossed(sState)./' -e '$d' "$UI/keyguard/AuthorizedSwitchExit.java" \
    > "$OUT/crossed/AuthorizedSwitchExit.java"
echo '    public static Runnable sCrossing;
    private static <T> T crossed(T state) {
        final Runnable r = sCrossing;
        if (r != null) { r.run(); }
        return state; } }' >> "$OUT/crossed/AuthorizedSwitchExit.java"
javac --release 17 -d "$OUT/crossed" -cp "$OUT" "$OUT/crossed/AuthorizedSwitchExit.java"
# Only a test begins an exit without a condition (REB-208).
if grep -rnE '\bAuthorizedSwitchExit\.(Companion\.)?begin\(|import .*AuthorizedSwitchExit\.(begin|\*)' \
    "$FB/packages/SystemUI/src"; then
    echo 'PROBLEM: SystemUI begins an exit that no lock can refuse (REB-208)'
    exit 1
fi
for test in ${TESTS:-ExitAnswers LockCrossing HoldNames TellOrder DeadReports SwitchOrderWalk}; do
    java -ea -cp "$([ "$test" != LockCrossing ] || echo "$OUT/crossed:")$OUT" "org.oblivios.test.$test" "${@:2}"
done
