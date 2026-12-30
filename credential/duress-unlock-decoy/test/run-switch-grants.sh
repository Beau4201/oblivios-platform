#!/bin/bash
# The grants of an authorized switch against the locks around it (REB-183, REB-184). The methods of UserController are
# cut out of its source and run against the stubs below, with the real AuthorizedSwitchInFlight. A source without
# dropDecoySwitchAuthorizations is told of a lock as SystemUI told it before: it takes two of the three grants.
# Usage: run-switch-grants.sh <frameworks/base with the patches> [lock (REB-183) | start (REB-184)]
set -euo pipefail
AM=$(cd "$1" && pwd)/services/core/java/com/android/server/am
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# The method or enum of the file whose first line matches, up to the brace at the same indent.
cut_method() { awk -v p="$1" '!on && $0 ~ p { on = 1; match($0, /^ */); e = substr($0, 1, RLENGTH) "}" } on { print } on && $0 == e { exit }' "$AM/UserController.java"; }
# java <package> <class> <source after the package line>
java_stub() { mkdir -p "$OUT/java/${1//.//}"; echo "package $1; $3" > "$OUT/java/${1//.//}/$2.java"; }

java_stub android.app AuthorizedSwitch 'public record AuthorizedSwitch(int id, int userId) {}'
for holder in DecoyLookGate DecoyWallpaperHold; do
    java_stub com.android.server "$holder" "public final class $holder { public static void begin(int id, int user) {} }"
done

{
    cat <<'EOF'
package com.android.server.am;
import java.lang.reflect.Method;
@interface GuardedBy { String value(); } @interface VisibleForTesting {} @interface UserIdInt {}
final class UserHandle { static final int USER_NULL = -10000, USER_SYSTEM = 0; }
final class UserInfo { final String userType; UserInfo(String userType) { this.userType = userType; } }
final class UserManager { static final String USER_TYPE_FULL_OBLIVIOS_DECOY = "decoy"; }
final class UserManagerInternal { UserInfo getUserInfo(int id) { return new UserInfo(id == 10 ? "decoy" : "full"); } }
final class LockPatternUtils { static final int SWITCH_NOT_AUTHORIZED = 0, SWITCH_GRANTED = 1, SWITCH_REFUSED = 2; }
final class Injector {
    long now;
    long elapsedRealtime() { return now; }
    UserManagerInternal getUserManagerInternal() { return new UserManagerInternal(); }
}
public class SwitchGrants {
    private final Object mLock = new Object();
    private final Injector mInjector = new Injector();
    private boolean isDuressFastEnabled() { return true; }
    private void expireAuthorizedSwitchLater(int id) {}
EOF
    grep -E '^    (private|static final)[^(]*\b(mSwitchAuthorized\w*|mLastSwitchMintAtMillis|m\w*Consumed|mAwaitingAuthorizedSwitch|mSwitchInFlight|mSwitchSequenceNumber|mSwitchCheckStartedAtMillis|mDecoyLockedAtMillis|DECOY_SWITCH_AUTHORIZATION_TIMEOUT_MS)\b.*;' "$AM/UserController.java"
    for name in 'private enum DecoySwitchGrant' 'int authorizeDecoySwitchKeyguardSkip\(' \
            'int authorizeRealUserSwitchKeyguardSkip\(' 'boolean consumeDecoySwitchAuthorization\(' \
            'int consumeDecoySwitchAuthorizationForBouncerSkip\(' \
            'boolean consumeDecoySwitchAuthorizationForActiveDismiss\(' 'private boolean isGrantConsumedLocked' \
            'private void markGrantConsumedLocked' 'private boolean consumeGrantLocked' \
            'private void clearSwitchAuthorizationLocked' 'void dropDecoySwitchAuthorizations\(' \
            'private void dropLockedSwitchLocked'; do
        cut_method "$name"
    done
    cat <<'EOF'

    private Object call(String name, Object... args) throws Exception {
        for (Method m : SwitchGrants.class.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                return m.invoke(this, java.util.Arrays.copyOf(args, m.getParameterCount()));
            }
        }
        return null;
    }

    private static boolean has(String name) {
        return java.util.Arrays.stream(SwitchGrants.class.getDeclaredMethods()).anyMatch(m -> m.getName().equals(name));
    }

    /** A check that began at startedAt on the server authorizes its switch now. */
    private void mint(int target, long startedAt) throws Exception {
        if (target == 10) call("authorizeDecoySwitchKeyguardSkip", 10, startedAt);
        else call("authorizeRealUserSwitchKeyguardSkip", 10, startedAt);
    }

    private void lock(long lockedAt) throws Exception {
        if (has("dropDecoySwitchAuthorizations")) {
            call("dropDecoySwitchAuthorizations", lockedAt);
            return;
        }
        for (int user : new int[] {0, 10}) {
            consumeDecoySwitchAuthorizationForBouncerSkip(user, 0);
            consumeDecoySwitchAuthorizationForActiveDismiss(user);
        }
    }

    private String grants(int target) {
        return (consumeDecoySwitchAuthorization(target) ? "F" : "")
                + (consumeDecoySwitchAuthorizationForBouncerSkip(target, Long.MAX_VALUE)
                        == LockPatternUtils.SWITCH_GRANTED ? "B" : "")
                + (consumeDecoySwitchAuthorizationForActiveDismiss(target) ? "D" : "");
    }

    static int failed;
    static String only;
    static final java.util.List<String> OF_THE_LOCK = java.util.List.of("a lock leaves a grant of the mint before it",
            "a late report of an older lock takes a newer mint", "a time in the future refuses what comes after it");
    static void check(String what, int target, String got, String want) {
        if (only != null && OF_THE_LOCK.contains(what) != only.equals("lock")) return;
        if (!got.equals(want)) {
            failed++;
            System.out.println("FAIL: " + what + " (to user " + target + "): \"" + got + "\"");
        }
    }

    public static void main(String[] args) throws Exception {
        only = args.length > 0 ? args[0] : null;
        for (int target : new int[] {10, 0}) {
            SwitchGrants c = new SwitchGrants();
            c.mInjector.now = 1000; c.mint(target, 900); c.mInjector.now = 1100; c.lock(1100);
            check("a lock leaves a grant of the mint before it", target, c.grants(target), "");
            c = new SwitchGrants();
            c.mInjector.now = 1000; c.lock(1000); c.mInjector.now = 1500; c.mint(target, 900);
            check("a check that began before a lock gets a grant", target, c.grants(target), "");
            c = new SwitchGrants();
            c.mInjector.now = 1000; c.lock(1000); c.mInjector.now = 1500; c.mint(target, 900);
            check("a redeem of a check that a lock crossed is not refused", target,
                    "" + c.consumeDecoySwitchAuthorizationForBouncerSkip(target, 900), "2");
            c = new SwitchGrants();
            c.mInjector.now = 1000; c.lock(1000); c.mint(target, 1000);
            check("a check that began in the millisecond of a lock gets a grant", target, c.grants(target), "");
            c = new SwitchGrants();
            c.mInjector.now = 1000; c.mint(target, 0);
            check("a mint without the time of its check gets a grant", target, c.grants(target), "");
            c = new SwitchGrants();
            c.mInjector.now = 2000; c.lock(2000); c.lock(1000); c.mint(target, 1500);
            check("a late report of an older lock forgets a newer one", target, c.grants(target), "");
            c = new SwitchGrants();
            c.mInjector.now = 1000; c.lock(1000); c.mInjector.now = 1500; c.mint(target, 1001);
            check("a check that began after a lock opens nothing", target, c.grants(target), "FBD");
            c = new SwitchGrants();
            c.mInjector.now = 1000; c.mint(target, 950); c.lock(900);
            check("a late report of an older lock takes a newer mint", target, c.grants(target), "FBD");
            c = new SwitchGrants();
            c.mInjector.now = 1000; c.lock(Long.MAX_VALUE); c.mInjector.now = 1002; c.mint(target, 1001);
            check("a time in the future refuses what comes after it", target, c.grants(target), "FBD");
        }
        System.out.println(failed == 0 ? "OK" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
EOF
} > "$OUT/SwitchGrants.java"

mapfile -t stubs < <(find "$OUT/java" -name '*.java')
javac --release 17 -nowarn -d "$OUT/classes" "${stubs[@]}" "$AM/AuthorizedSwitchInFlight.java" "$OUT/SwitchGrants.java"
java -ea -cp "$OUT/classes" com.android.server.am.SwitchGrants "${@:2}"
