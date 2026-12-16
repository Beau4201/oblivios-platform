#!/bin/bash
# Host test of the accessibility gate (PS-16): extracts the new file PrivateSpaceA11yGate.java from patch 0011 and
# compiles it with PrivateSpaceA11yGateTest. The wiring (which call sites ask the gate) is checked by
# run-a11y-wiring.sh, the types by the type-check.
# usage: run-a11y-gate.sh
# With PATCH=none no file is extracted (the test then fails to compile: that is the control).
# With MUTANT=<n> the extracted file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=services/accessibility/java/com/android/server/accessibility/PrivateSpaceA11yGate.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" "$T"/../patches/frameworks-base/0011-*.patch)
fi
if [ -f "$OUT/src/$F" ]; then cp "$OUT/src/$F" "$OUT/patched.java"; fi
case "${MUTANT:-}" in
  "") ;;
  1) # nobody is blocked
    sed -i 's/return !ownerAllows.getAsBoolean();/return false;/' "$OUT/src/$F" ;;
  2) # everybody else is blocked
    sed -i 's/return !ownerAllows.getAsBoolean();/return true;/' "$OUT/src/$F" ;;
  3) # the switch is ignored
    sed -i 's/return !ownerAllows.getAsBoolean();/return ownerAllows.getAsBoolean();/' "$OUT/src/$F" ;;
  4) # the owner's own services are blocked too
    sed -i 's/ownerUserId == serviceUserId || //' "$OUT/src/$F" ;;
  5) # the owner type is ignored: every other user is blocked
    sed -i 's/!ownerIsPrivateSpace.getAsBoolean()/false/' "$OUT/src/$F" ;;
  6) # the owner type is asked first, also for the owner's own user
    sed -i 's/ownerUserId == serviceUserId || !ownerIsPrivateSpace.getAsBoolean()/!ownerIsPrivateSpace.getAsBoolean() || ownerUserId == serviceUserId/' "$OUT/src/$F" ;;
  7) # the switch is read before the type is known
    sed -i 's/return !ownerAllows.getAsBoolean();/return !ownerAllows.getAsBoolean() \&\& ownerIsPrivateSpace.getAsBoolean();/; s/if (ownerUserId == serviceUserId || !ownerIsPrivateSpace.getAsBoolean()) {/final boolean allows = ownerAllows.getAsBoolean();\n        if (ownerUserId == serviceUserId || !ownerIsPrivateSpace.getAsBoolean()) {/' "$OUT/src/$F" ;;
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && cmp -s "$OUT/patched.java" "$OUT/src/$F"; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/PrivateSpaceA11yGateTest.java
java -ea -cp "$OUT/classes" com.android.server.accessibility.PrivateSpaceA11yGateTest
