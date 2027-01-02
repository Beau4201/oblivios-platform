#!/bin/bash
# The duress finger is answered for no user (DUR-195): the keyguard unlocks nothing and reports it apart, so that it
# vibrates like an accepted finger. handleFingerprintAuthenticated is cut out of KeyguardUpdateMonitor and run against
# stubs; that the haptics collect the report is shown by the type-check and on a device only.
# Usage: run-routed-finger-haptic.sh <frameworks/base with the patches>
set -euo pipefail
F=$1/packages/SystemUI/src/com/android/keyguard/KeyguardUpdateMonitor.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

{
    cat <<'EOF'
import java.util.*;
import java.lang.ref.WeakReference;
class UserHandle { static final int USER_NULL = -10000; }
class Trace { static void beginSection(String s) {} static void endSection() {} }
class Handler { boolean hasCallbacks(Runnable r) { return false; } void removeCallbacks(Runnable r) {} }
class Logger { void d(String s) {} void logFingerprintAuthForWrongUser(int u) {} void logFingerprintDisabledForUser(int u) {} }
class Selected { int getSelectedUserId() { return 0; } }
class KeyguardUpdateMonitorCallback { int forNoUser;
    public void onFingerprintAcceptedForNoUser() { forNoUser++; } }
public class T {
    static final int BIOMETRIC_STATE_STOPPED = 0;
    final Runnable mFpCancelNotReceived = () -> {};
    final Handler mHandler = new Handler();
    final Logger mLogger = new Logger();
    final Selected mSelectedUserInteractor = new Selected();
    final ArrayList<WeakReference<KeyguardUpdateMonitorCallback>> mCallbacks = new ArrayList<>();
    final List<Integer> authenticated = new ArrayList<>();
    boolean isFingerprintDisabled(int user) { return false; }
    void onFingerprintAuthenticated(int user, boolean strong) { authenticated.add(user); }
    void setFingerprintRunningState(int state) {}
EOF
    awk '!on && /^    private void handleFingerprintAuthenticated\(/ { on = 1; found = 1 } on { print }
        on && /^    }$/ { exit } END { exit !found }' "$F"
    cat <<'EOF'
    static int failed;
    static void check(int authUserId, int reported, List<Integer> unlocked) {
        final T monitor = new T();
        final KeyguardUpdateMonitorCallback callback = new KeyguardUpdateMonitorCallback();
        monitor.mCallbacks.add(new WeakReference<>(callback));
        monitor.handleFingerprintAuthenticated(authUserId, true);
        if (callback.forNoUser != reported || !monitor.authenticated.equals(unlocked)) {
            failed++;
            System.out.println("FAIL: a match for user " + authUserId + ": reported " + callback.forNoUser
                    + " time(s), unlocked " + monitor.authenticated);
        }
    }
    public static void main(String[] args) {
        check(UserHandle.USER_NULL, 1, List.of());
        check(10, 0, List.of());
        check(0, 0, List.of(0));
        System.out.println(failed == 0 ? "RoutedFingerHaptic: OK" : "RoutedFingerHaptic: " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
EOF
} > "$OUT/T.java"

javac --release 17 -nowarn -d "$OUT/classes" "$OUT/T.java"
java -ea -cp "$OUT/classes" T
