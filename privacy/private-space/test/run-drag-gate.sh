#!/bin/bash
# Host test of the drag and drop gate (PS-14): extracts the new file CrossUserDragGate.java from patch 0015 and compiles
# it with CrossUserDragGateTest; the wiring in DragState is covered by the type-check, not by this test.
# usage: run-drag-gate.sh
# With PATCH=none no file is extracted (the test then fails to compile: that is the control).
# With MUTANT=<n> the extracted file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=services/core/java/com/android/server/wm/CrossUserDragGate.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" "$T"/../patches/frameworks-base/0015-*.patch)
fi
if [ -f "$OUT/src/$F" ]; then cp "$OUT/src/$F" "$OUT/patched.java"; fi
case "${MUTANT:-}" in
  "") ;;
  1) sed -i 's/\&\& importAllowed.test(targetUserId)/\&\& true/' "$OUT/src/$F" ;; # the import side is ignored
  2) sed -i 's/crossProfileCopyAllowed \&\& importAllowed/importAllowed/' "$OUT/src/$F" ;; # the export side is ignored
  3) sed -i 's/importAllowed.test(targetUserId)/importAllowed.test(sourceUserId)/' "$OUT/src/$F" ;; # the wrong user is asked
  4) sed -i 's/return sourceUserId == targetUserId$/return false/' "$OUT/src/$F" ;; # no drag inside a user
  5) sed -i 's/crossProfileCopyAllowed \&\& importAllowed/crossProfileCopyAllowed || importAllowed/' "$OUT/src/$F" ;; # one side is enough
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && cmp -s "$OUT/patched.java" "$OUT/src/$F"; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/CrossUserDragGateTest.java
java -ea -cp "$OUT/classes" com.android.server.wm.CrossUserDragGateTest
