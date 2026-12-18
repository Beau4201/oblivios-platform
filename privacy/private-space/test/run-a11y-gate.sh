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
  # 0016 (PS-21, PS-23) and 0022 (PS-REV-22) add/update the action list and gesture latch
  for p in "$T"/../patches/frameworks-base/0016-*.patch "$T"/../patches/frameworks-base/0022-*.patch; do
    if [ -f "$p" ]; then (cd "$OUT/src" && git apply --include="$F" "$p"); fi
  done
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
  8) # the menu key still goes through
    sed -i '/case AccessibilityService.GLOBAL_ACTION_MENU:/d' "$OUT/src/$F" ;;
  9) # the headset hook still goes through
    sed -i '/case AccessibilityService.GLOBAL_ACTION_KEYCODE_HEADSETHOOK:/d' "$OUT/src/$F" ;;
  10) # key actions are closed with no space on screen
    sed -i 's/return spaceVisible.getAsBoolean();/return true;/' "$OUT/src/$F" ;;
  11) # no action is closed
    sed -i 's/return spaceVisible.getAsBoolean();/return false;/' "$OUT/src/$F" ;;
  12) # every action asks the window manager and is closed with a space on screen
    sed -i 's/switch (action) {/if (spaceVisible.getAsBoolean()) return true;\n        switch (action) {/' "$OUT/src/$F" ;;
  13) # the latch asks on every event: a space that appears mid-gesture cuts it
    sed -i 's/if (startsGesture) {/if (true) {/' "$OUT/src/$F" ;;
  14) # the latch never asks
    sed -i 's/if (startsGesture) {/if (false) {/' "$OUT/src/$F" ;;
  15) # screenshot global action still goes through
    sed -i '/case AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT:/d' "$OUT/src/$F" ;;
  16) # media play/pause global action still goes through
    sed -i '/case AccessibilityService.GLOBAL_ACTION_MEDIA_PLAY_PAUSE:/d' "$OUT/src/$F" ;;
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && cmp -s "$OUT/patched.java" "$OUT/src/$F"; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/PrivateSpaceA11yGateTest.java "$T"/stubs/AccessibilityService.java
java -ea -cp "$OUT/classes" com.android.server.accessibility.PrivateSpaceA11yGateTest
