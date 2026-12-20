#!/bin/bash
# Host test of the notification-listener gate (PS-15): extracts the new file PrivateSpaceListenerGate.java from
# patch 0008 and compiles it with ListenerSpaceVisibilityTest; the wiring in ManagedServices is covered by the
# type-check, not by this test.
# usage: run-listener-visibility.sh
# With PATCH=none no file is extracted (the test then fails to compile: that is the control).
# With MUTANT=<n> the extracted file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=services/core/java/com/android/server/notification/PrivateSpaceListenerGate.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" "$T"/../patches/frameworks-base/0008-*.patch \
    && git apply --include="$F" "$T"/../patches/frameworks-base/0038-*.patch)
fi
if [ -f "$OUT/src/$F" ]; then cp "$OUT/src/$F" "$OUT/patched.java"; fi
case "${MUTANT:-}" in
  "") ;;
  1) # nobody is denied
    sed -i 's/return targetIsPrivate/return false \&\& targetIsPrivate/' "$OUT/src/$F" ;;
  2) # every target is a space
    sed -i 's/return targetIsPrivate/return true/' "$OUT/src/$F" ;;
  3) # the listener's own user is denied too
    sed -i '/\&\& targetUserId != listenerUserId/d' "$OUT/src/$F" ;;
  4) # system services are denied
    sed -i '/\&\& !listenerIsSystem$/d' "$OUT/src/$F" ;;
  5) # SystemUI is denied
    sed -i 's/\&\& !listenerIsSystemUi;/;/' "$OUT/src/$F" ;;
  6) # the system exemption needs SystemUI as well
    sed -i 's/\&\& !listenerIsSystem$/\&\& !(listenerIsSystem \&\& listenerIsSystemUi)/' "$OUT/src/$F" ;;
  7) # only the target user decides, not the listener's
    sed -i 's/targetUserId != listenerUserId/targetUserId != targetUserId/' "$OUT/src/$F" ;;
  8) # either flag exempts only when the listener is also in the main user
    sed -i 's/\&\& !listenerIsSystemUi;/\&\& !(listenerIsSystemUi \&\& listenerUserId == 0);/' "$OUT/src/$F" ;;
  9) # PSP-014: a listener of the space is denied nothing
    sed -i 's/return listenerIsPrivate/return false \&\& listenerIsPrivate/' "$OUT/src/$F" ;;
  10) # PSP-014: every listener is treated as one of a space
    sed -i 's/return listenerIsPrivate/return true/' "$OUT/src/$F" ;;
  11) # PSP-014: only the space's own check of the target user is dropped (both methods lose it)
    sed -i '/\&\& targetUserId != listenerUserId$/d' "$OUT/src/$F" ;;
  12) # PSP-014: a space listener is denied USER_ALL no more
    sed -i '/return listenerIsPrivate/,/;/ s/targetUserId != listenerUserId/(targetUserId != listenerUserId \&\& targetUserId != -1)/' "$OUT/src/$F" ;;
  13) # PSP-014: a system listener of the space is denied
    sed -i '/return listenerIsPrivate/,/;/ s/\&\& !listenerIsSystem$//' "$OUT/src/$F" ;;
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && cmp -s "$OUT/patched.java" "$OUT/src/$F"; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/ListenerSpaceVisibilityTest.java
java -ea -cp "$OUT/classes" com.android.server.notification.ListenerSpaceVisibilityTest
