#!/bin/bash
# Host test of the call and SMS filter split of the Private Space (PS-10): extracts the new file
# PrivateProfileCallFilters.java from patch 0010, applies the patch to the upstream
# DefaultCrossProfileIntentFiltersUtils.java and reads its three lists as text; the wiring in UserManagerService is
# covered by the type-check, not by this test.
# usage: run-private-filters.sh <frameworks/base directory at the base commit of ../SOURCE.md>
# With PATCH=none nothing is extracted (the test then fails to compile: that is the control).
# With MUTANT=<n> a patched file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: run-private-filters.sh <frameworks/base directory at the base commit of SOURCE.md>}
D=services/core/java/com/android/server/pm
F=$D/PrivateProfileCallFilters.java
U=$D/DefaultCrossProfileIntentFiltersUtils.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$D"
cp "$SRC/$U" "$OUT/src/$U"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" --include="$U" "$T"/../patches/frameworks-base/0010-*.patch)
fi
cp -r "$OUT/src" "$OUT/patched"
case "${MUTANT:-}" in
  "") ;;
  1) # the switch is ignored: the six are always dropped
    sed -i 's/if (allowCallsSms) {/if (false) {/' "$OUT/src/$F" ;;
  2) # the switch is ignored: nothing is ever dropped
    sed -i 's/if (!callsSms.contains(filter)) {/if (true) {/' "$OUT/src/$F" ;;
  3) # the emergency filters are dropped as well
    sed -i 's/if (!callsSms.contains(filter)) {/if (false) {/' "$OUT/src/$F" ;;
  4) # the groups are swapped
    sed -i 's/if (!callsSms.contains(filter)) {/if (callsSms.contains(filter)) {/' "$OUT/src/$F" ;;
  5) # the allowed case hands back the caller's own list
    sed -i 's/return new ArrayList<>(all);/return all;/' "$OUT/src/$F" ;;
  6) # the kept filters come back in another order
    sed -i 's/kept.add(filter);/kept.add(0, filter);/' "$OUT/src/$F" ;;
  7) # the emergency list loses one filter
    perl -0pi -e 's/(getDefaultPrivateProfileEmergencyFilters\(\) \{\s*return Arrays\.asList\(\s*EMERGENCY_CALL_DATA),\s*EMERGENCY_CALL_MIME/$1/' "$OUT/src/$U" ;;
  8) # the calls and SMS list takes an emergency filter
    perl -0pi -e 's/(getDefaultPrivateProfileCallsSmsFilters\(\) \{\s*return Arrays\.asList\(\s*)DIAL_MIME_PRIVATE_PROFILE/$1EMERGENCY_CALL_DATA, DIAL_MIME_PRIVATE_PROFILE/' "$OUT/src/$U" ;;
  9) # the calls and SMS list loses SMS
    perl -0pi -e 's/,\s*SMS_MMS_PRIVATE_PROFILE\s*\);\s*\}\s*public static List<DefaultCrossProfileIntentFilter> getDefaultPrivateProfileFilters/\n        );\n    }\n\n    public static List<DefaultCrossProfileIntentFilter> getDefaultPrivateProfileFilters/' "$OUT/src/$U" ;;
  10) # the upstream default list loses a filter
    perl -0pi -e 's/(getDefaultPrivateProfileFilters\(\) \{\s*return Arrays\.asList\(\s*DIAL_MIME_PRIVATE_PROFILE,)\s*DIAL_DATA_PRIVATE_PROFILE,/$1/' "$OUT/src/$U" ;;
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/PrivateFilterSplitTest.java
java -ea -cp "$OUT/classes" com.android.server.pm.PrivateFilterSplitTest "$OUT/src/$U"
