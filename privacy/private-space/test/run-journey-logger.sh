#!/bin/bash
# Host test of the Private Space gate of UserJourneyLogger (PS-07): applies patch 0005 to the upstream file
# and compiles the result against the stubs in stubs/.
# usage: run-journey-logger.sh <frameworks/base directory at the base commit of ../SOURCE.md>
# With PATCH=none the unpatched file is compiled instead (the test then fails to compile: that is the control).
# With MUTANT=<n> the patched file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=services/core/java/com/android/server/pm/UserJourneyLogger.java
SRC=${1:?usage: run-journey-logger.sh <frameworks/base directory at the base commit of SOURCE.md>}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$(dirname "$F")"
cp "$SRC/$F" "$OUT/src/$F"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" "$T"/../patches/frameworks-base/0005-*.patch)
fi
cp "$OUT/src/$F" "$OUT/patched.java"
case "${MUTANT:-}" in
  "") ;;
  1) # the report gate looks at the id only, not at the type
    sed -i 's/if (userType == FrameworkStatsLog.USER_LIFECYCLE_JOURNEY_REPORTED__USER_TYPE__PROFILE_PRIVATE/if (false/' "$OUT/src/$F" ;;
  2) # the report gate looks at the type only, not at the id
    sed -i '0,/|| isPrivateSpace(targetUserId)) {/s//) {/' "$OUT/src/$F" ;;
  3) # the event gate is gone
    sed -i '0,/if (isPrivateSpace(targetUserId)) {/s//if (false) {/' "$OUT/src/$F" ;;
  4) # setPrivateSpace(id, false) keeps the id
    sed -i 's/mPrivateSpaceIds.delete(userId);/mPrivateSpaceIds.put(userId, true);/' "$OUT/src/$F" ;;
  5) # the create begin ignores the type
    perl -0pi -e 's/if \(!isPrivateSpaceType\(targetUserType\)\) \{(\s+logUserLifecycleEventOccurred\(\s+userJourneySession)/if (true) {$1/' "$OUT/src/$F" ;;
  6) # the null-user error writes its event
    perl -0pi -e 's/if \(!isPrivateSpaceType\(targetUserType\)\) \{(\s+logUserLifecycleEventOccurred\(\s+session)/if (true) {$1/' "$OUT/src/$F" ;;
  7) # every id is private
    sed -i 's/return mPrivateSpaceIds.get(userId);/return userId >= 0;/' "$OUT/src/$F" ;;
  8) # the set is never filled
    perl -0pi -e 's/if \(isPrivateSpace\) \{\s+mPrivateSpaceIds.put\(userId, true\);/if (false) {\n                mPrivateSpaceIds.put(userId, true);/' "$OUT/src/$F" ;;
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && cmp -s "$OUT/patched.java" "$OUT/src/$F"; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" "$OUT/src/$F" "$T"/stubs/*.java "$T"/UserJourneyLoggerPrivateSpaceTest.java
java -ea -cp "$OUT/classes" com.android.server.pm.UserJourneyLoggerPrivateSpaceTest
