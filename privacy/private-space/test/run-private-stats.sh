#!/bin/bash
# Host test and wiring check of patch 0012 (PS-19): the new file PrivateSpaceStats.java is extracted from the patch and
# compiled with PrivateSpaceStatsTest; the two call sites (the USER_INFO pull atom in UserManagerService and the
# boot-completed atom in BroadcastQueueImpl) are read as text from the two patched files. The behaviour on an image
# is row PSP-012.
# usage: run-private-stats.sh <frameworks/base directory at the base commit of ../SOURCE.md>
# With PATCH=none nothing is applied (the test then fails to compile: that is the control).
# With MUTANT=<n> one deliberate defect is made (1 to 6 in the class, 7 to 10 in the call sites); the run must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: run-private-stats.sh <frameworks/base directory at the base commit of SOURCE.md>}
PM=services/core/java/com/android/server/pm
AM=services/core/java/com/android/server/am
F=$PM/PrivateSpaceStats.java
U=$PM/UserManagerService.java
B=$AM/BroadcastQueueImpl.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$PM" "$OUT/src/$AM"
cp "$SRC/$U" "$OUT/src/$U"
cp "$SRC/$B" "$OUT/src/$B"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply "$T"/../patches/frameworks-base/0012-*.patch)
fi
cp -r "$OUT/src" "$OUT/patched"
case "${MUTANT:-}" in
  "") ;;
  1) sed -i 's/if (!isPrivate.test(user)) {/if (isPrivate.test(user)) {/' "$OUT/src/$F" ;; # inverted
  2) sed -i 's/if (!isPrivate.test(user)) {/if (true) {/' "$OUT/src/$F" ;; # nothing dropped
  3) sed -i 's/if (!isPrivate.test(user)) {/if (false) {/' "$OUT/src/$F" ;; # everything dropped
  4) sed -i 's/kept.add(user);/kept.add(0, user);/' "$OUT/src/$F" ;; # order reversed
  5) sed -i 's/return kept;/return users;/' "$OUT/src/$F" ;; # the input is handed back
  6) sed -i 's/if (!isPrivate.test(user)) {/if (!isPrivate.test(user) \&\& !isPrivate.test(user)) {/' "$OUT/src/$F" ;; # asked twice
  7) sed -i '/users = PrivateSpaceStats.withoutPrivate(users, UserInfo::isPrivateProfile);/d' "$OUT/src/$U" ;; # the atom lists the space
  8) sed -i 's/PrivateSpaceStats.withoutPrivate(users, UserInfo::isPrivateProfile)/PrivateSpaceStats.withoutPrivate(users, u -> false)/' "$OUT/src/$U" ;; # nothing counted as private
  9) sed -i 's/if (userInfo != null \&\& userInfo.isPrivateProfile()) {/if (false) {/' "$OUT/src/$B" ;; # boot atom written for a space
  10) perl -0pi -e 's/(isPrivateProfile\(\)\) \{\n\s+)return;/$1;/' "$OUT/src/$B" ;; # the guard does nothing
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi

fail() { echo "FAIL: $1" >&2; exit 1; }
has_any() { perl -0ne 'exit(!/'"$2"'/s)' "$1"; }
has_any "$OUT/src/$U" 'users = PrivateSpaceStats\.withoutPrivate\(users, UserInfo::isPrivateProfile\);\s+final int size = users\.size\(\);' \
  || fail "the USER_INFO pull atom does not filter the spaces before it counts the users"
has_any "$OUT/src/$B" 'userInfo != null && userInfo\.isPrivateProfile\(\)\) \{\s+return;\s+\}\s+Slog\.i\(TAG, "BOOT_COMPLETED_BROADCAST_COMPLETION_LATENCY_REPORTED action:"' \
  || fail "the boot-completed atom and its log line are not skipped for a space before the log line"

javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/PrivateSpaceStatsTest.java
java -ea -cp "$OUT/classes" com.android.server.pm.PrivateSpaceStatsTest
echo "wiring: OK (2 call sites)"
