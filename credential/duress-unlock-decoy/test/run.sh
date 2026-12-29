#!/bin/bash
# Five tests on the real classes that decide an authorized switch: what its exit answers in SystemUI
# (ExitAnswers.java), the names of its hold and its look (HoldNames.java), the order in which receivers are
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
    public static long elapsedRealtime() { return 1000L; }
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
    public boolean consumeDecoySwitchAuthorizationForBouncerSkip(int userId) { return false; }
    public boolean consumeDecoySwitchAuthorizationForActiveDismiss(int userId) { return false; }
    public int getStrongAuthForUser(int userId) { return 0; }
    public void userPresent(int userId) {} }'
stub com.android.systemui.scene.shared.flag SceneContainerFlag 'public final class SceneContainerFlag {
    public static boolean isEnabled() { return true; } }'
stub com.android.systemui.statusbar.phone BiometricUnlockController 'public final class BiometricUnlockController {
    public static final int MODE_NONE = 0; }'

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
    "$T/ExitAnswers.java" "$T/HoldNames.java" "$T/TellOrder.java" "$T/DeadReports.java" "$T/SwitchOrderWalk.java"
for test in ${TESTS:-ExitAnswers HoldNames TellOrder DeadReports SwitchOrderWalk}; do
    java -ea -cp "$OUT" "org.oblivios.test.$test" "${@:2}"
done
