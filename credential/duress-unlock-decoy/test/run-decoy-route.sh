#!/bin/bash
# The route to the decoy (DecoyProfileHelper) and back (ReturnToRealUserHelper) against the locks around it, in random
# orders (REB-184, REB-196). Their methods, those of UserController and the start of a check of LockSettingsService are
# cut out of their sources and run with the real AuthorizedSwitchInFlight; DecoyRouteWalk.java holds the world and the
# promises.
# Usage: run-decoy-route.sh <frameworks/base with the patches> [walks]
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
SERVER=$(cd "$1" && pwd)/services/core/java/com/android/server
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

# cut_method <file> <pattern>: the method or class whose first line matches, up to the brace at the same indent.
cut_method() { awk -v p="$2" '!on && $0 ~ p { on = 1; match($0, /^ */); e = substr($0, 1, RLENGTH) "}" } on { print } on && $0 == e { exit }' "$1"; }
AM=$SERVER/am
ROUTE=$SERVER/locksettings/DecoyProfileHelper.java
LSS=$SERVER/locksettings/LockSettingsService.java
RETURN=$SERVER/locksettings/ReturnToRealUserHelper.java

mkdir -p "$OUT/java/android/app" "$OUT/java/android/os" "$OUT/java/com/android/server"
echo 'package android.app; public record AuthorizedSwitch(int id, int userId) {}' > "$OUT/java/android/app/AuthorizedSwitch.java"
echo 'package android.os; public final class Build { public static final boolean IS_DEBUGGABLE = false; }' \
    > "$OUT/java/android/os/Build.java"
echo 'package android.os; public final class SystemClock { public static long uptimeMillis() { return 0; } }' \
    > "$OUT/java/android/os/SystemClock.java"
for holder in DecoyLookGate DecoyWallpaperHold; do
    echo "package com.android.server; public final class $holder { public static void begin(int id, int user) {} }" \
        > "$OUT/java/com/android/server/$holder.java"
done

{
    echo 'package com.android.server.am;'
    echo 'class UserControllerCut {'
    cat <<'EOF'
    private final Object mLock = new Object();
    private final Injector mInjector = new Injector();
    private boolean isDuressFastEnabled() { return true; }
    private void expireAuthorizedSwitchLater(int id) {}
    private void lockForAuthorizedSwitch(int id) { DecoyRouteWalk.world.lockForSwitch(); }
EOF
    grep -E '^    (private|static final)[^(]*\b(mSwitchAuthorized\w*|mLastSwitchMintAtMillis|m\w*Consumed|mAwaitingAuthorizedSwitch|mSwitchInFlight|mSwitchSequenceNumber|mSwitchCheckStartedAtMillis|mDecoyLockedAtMillis|DECOY_SWITCH_AUTHORIZATION_TIMEOUT_MS)\b.*;' "$AM/UserController.java"
    for name in 'private enum DecoySwitchGrant' 'int authorizeDecoySwitchKeyguardSkip\(' \
            'int authorizeRealUserSwitchKeyguardSkip\(' \
            'boolean consumeDecoySwitchAuthorization\(' 'int consumeDecoySwitchAuthorizationForBouncerSkip\(' \
            'boolean consumeDecoySwitchAuthorizationForActiveDismiss\(' 'private boolean isGrantConsumedLocked' \
            'private void markGrantConsumedLocked' 'private boolean consumeGrantLocked' \
            'private void clearSwitchAuthorizationLocked' 'void dropDecoySwitchAuthorizations\(' \
            'private void dropLockedSwitchLocked' 'void giveUpAuthorizedSwitch\('; do
        cut_method "$AM/UserController.java" "$name"
    done
    echo '}'
} > "$OUT/java/UserControllerCut.java"

{
    cat <<'EOF'
package com.android.server.am;
class LockSettingsServiceCut extends LockSettingsStubs {
EOF
    grep -E '^    private final ThreadLocal<Long> mCheckStartedAtMillis\b' "$LSS" || true
    for name in '^    long getCheckStartedAtMillis\(' '^    private boolean beginCheck\(' '^    private void endCheck\('; do
        cut_method "$LSS" "$name"
    done
    echo '}'
} > "$OUT/java/LockSettingsServiceCut.java"

{
    cat <<'EOF'
package com.android.server.am;
import java.util.concurrent.TimeUnit;
class RouteCut extends RouteStubs {
EOF
    grep -E '^    private volatile HandlerThread mHintThread;' "$ROUTE"
    for name in 'private VerifyCredentialResponse routeToDecoy\(' 'private boolean isHintEnabled\(' \
            'private Handler getHintHandler\(' 'private final class EarlyHint ' 'private void abortHint\(' \
            'boolean routeToDecoyWithCredential\(' 'private VerifyCredentialResponse verifyDecoyCredential\(' \
            'private boolean mintAndSwitch\(' 'private static boolean decoyUserExists\(' 'private Handler getHandler\('; do
        cut_method "$ROUTE" "$name"
    done
    echo '}'
} > "$OUT/java/RouteCut.java"

{
    cat <<'EOF'
package com.android.server.am;
import java.util.concurrent.TimeUnit;
class ReturnCut extends ReturnStubs {
EOF
    grep -E '^    private volatile HandlerThread mHintThread;' "$RETURN"
    for name in 'VerifyCredentialResponse maybeRouteToRealUser\(' 'private boolean mintAndReturn\(' \
            'private boolean isHintEnabled\(' \
            'private Handler getHintHandler\(' 'private final class ReturnHint ' 'private void abortHint\(' \
            'private Handler getHandler\('; do
        cut_method "$RETURN" "$name"
    done
    echo '}'
} > "$OUT/java/ReturnCut.java"

mapfile -t generated < <(find "$OUT/java" -name '*.java')
javac --release 17 -nowarn -Xlint:none -d "$OUT/classes" "${generated[@]}" "$AM/AuthorizedSwitchInFlight.java" \
    "$HERE/DecoyRouteWalk.java" "$HERE/../../../test-support/StateWalk.java"
java -cp "$OUT/classes" com.android.server.am.DecoyRouteWalk "${@:2}"
