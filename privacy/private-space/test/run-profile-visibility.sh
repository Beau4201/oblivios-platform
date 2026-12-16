#!/bin/bash
# Host test of the hidden-profile gate (PS-18): extracts the new file HiddenProfileGate.java from patch 0006 and
# compiles it with HiddenProfileGateTest; the service around it is covered by the type-check, not by this test.
# usage: run-profile-visibility.sh
# With PATCH=none no file is extracted (the test then fails to compile: that is the control).
# With MUTANT=<n> the extracted file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=services/core/java/com/android/server/pm/HiddenProfileGate.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" "$T"/../patches/frameworks-base/0006-*.patch)
fi
if [ -f "$OUT/src/$F" ]; then cp "$OUT/src/$F" "$OUT/patched.java"; fi
case "${MUTANT:-}" in
  "") ;;
  1) # a call from inside the process is filtered too
    sed -i 's/return remote \&\& targetHidden/return targetHidden/' "$OUT/src/$F" ;;
  2) # the caller's own id is hidden from it
    sed -i 's/callerUserId != targetUserId/true/' "$OUT/src/$F" ;;
  3) # every profile counts as hidden
    sed -i 's/remote \&\& targetHidden \&\& callerUserId/remote \&\& true \&\& callerUserId/' "$OUT/src/$F" ;;
  4) # no caller class is exempt
    perl -0pi -e 's/\n\s+&& !callerMayKnow.getAsBoolean\(\)//' "$OUT/src/$F" ;;
  5) # system and root lose the full list
    sed -i 's/return c.isSystemOrRoot()/return false/' "$OUT/src/$F" ;;
  6) # MANAGE_USERS loses it
    sed -i 's/|| c.has(MANAGE_USERS)/|| false/' "$OUT/src/$F" ;;
  7) # INTERACT_ACROSS_USERS loses it
    sed -i 's/|| c.has(INTERACT_ACROSS_USERS)/|| false/' "$OUT/src/$F" ;;
  8) # the launcher (ACCESS_HIDDEN_PROFILES_FULL) loses it
    sed -i 's/|| c.has(ACCESS_HIDDEN_PROFILES_FULL)/|| false/' "$OUT/src/$F" ;;
  9) # the normal permission alone is enough
    sed -i 's/(c.has(ACCESS_HIDDEN_PROFILES) \&\& c.isHomeRoleHolder())/c.has(ACCESS_HIDDEN_PROFILES)/' "$OUT/src/$F" ;;
  10) # the home role alone is enough
    sed -i 's/(c.has(ACCESS_HIDDEN_PROFILES) \&\& c.isHomeRoleHolder())/c.isHomeRoleHolder()/' "$OUT/src/$F" ;;
  11) # the costly role lookup comes first
    sed -i 's/(c.has(ACCESS_HIDDEN_PROFILES) \&\& c.isHomeRoleHolder())/(c.isHomeRoleHolder() \&\& c.has(ACCESS_HIDDEN_PROFILES))/' "$OUT/src/$F" ;;
  12) # the first gate leaves the marker standing
    sed -i '/sRemote.set(Boolean.FALSE);/d' "$OUT/src/$F" ;;
  13) # a nested transaction does not give the outer marker back
    sed -i 's/if (previous) {/if (false) {/' "$OUT/src/$F" ;;
  14) # an untouched marker outlives the transaction
    sed -i 's/sRemote.remove();/sRemote.set(Boolean.TRUE);/' "$OUT/src/$F" ;;
  15) # enter does not report the outer marker
    sed -i 's/return previous;/return false;/' "$OUT/src/$F" ;;
  16) # the marker leaks into threads started by the transaction thread
    sed -i 's/new ThreadLocal<>()/new InheritableThreadLocal<>()/' "$OUT/src/$F" ;;
  17) # filterIds filters an in-process call
    sed -i '0,/if (!remote) {/s//if (false) {/' "$OUT/src/$F" ;;
  18) # filterList filters an in-process call
    sed -i '/static <T> List<T> filterList/,$ s/if (!remote) {/if (false) {/' "$OUT/src/$F" ;;
  19) # filterIds asks the caller for every hidden id
    sed -i '0,/if (known\[0\] == null) {/s//if (true) {/' "$OUT/src/$F" ;;
  20) # filterIds hands back a copy even when nothing is dropped
    sed -i 's/return kept == ids.length ? ids : java.util.Arrays.copyOf(out, kept);/return java.util.Arrays.copyOf(out, kept);/' "$OUT/src/$F" ;;
  21) # filterIds drops nothing
    sed -i '0,/hides(true, hidden.test(id), callerUserId, id, once)/s//hides(true, false, callerUserId, id, once)/' "$OUT/src/$F" ;;
  22) # filterList drops nothing
    sed -i '/static <T> List<T> filterList/,$ s/hides(true, hidden.test(id), callerUserId, id, once)/hides(true, false, callerUserId, id, once)/' "$OUT/src/$F" ;;
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && cmp -s "$OUT/patched.java" "$OUT/src/$F"; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/HiddenProfileGateTest.java
java -ea -cp "$OUT/classes" com.android.server.pm.HiddenProfileGateTest
