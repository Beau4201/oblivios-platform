#!/bin/bash
# Host test of the Compartments row of the Private Space settings (PS-11): extracts the new file
# PsCompartmentsPrefController.java from Settings patch 0004 and compiles it with PsCompartmentsRowTest and the stubs.
# The XML and the strings of patches 0004 and 0005 have no host test: the module build is their check.
# usage: run-compartments-row.sh
# With PATCH=none no file is extracted (the test then fails to compile: that is the control).
# With MUTANT=<n> the extracted file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=src/com/android/settings/privatespace/PsCompartmentsPrefController.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" "$T"/../patches/packages-apps-Settings/0004-*.patch)
fi
if [ -f "$OUT/src/$F" ]; then cp "$OUT/src/$F" "$OUT/patched.java"; fi
case "${MUTANT:-}" in
  "") ;;
  1) sed -i 's/return privateProfile() != null$/return true/' "$OUT/src/$F" ;; # a row without a space
  2) sed -i 's/PackageManager.MATCH_SYSTEM_ONLY) != null/0) != null/' "$OUT/src/$F" ;; # any app of that name
  3) sed -i 's/\&\& mContext.getPackageManager().*MATCH_SYSTEM_ONLY) != null$/\&\& true/' "$OUT/src/$F" ;; # no page needed
  4) sed -i 's/"org.oblivios.exit.USER_ID"/"userId"/' "$OUT/src/$F" ;; # another extra
  5) sed -i 's/space.getIdentifier()/0/' "$OUT/src/$F" ;; # the apps of the owner
  6) sed -i 's/if (!getPreferenceKey().equals(preference.getKey())) {/if (false) {/' "$OUT/src/$F" ;; # every row
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && cmp -s "$OUT/patched.java" "$OUT/src/$F"; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" $( [ -f "$OUT/src/$F" ] && echo "$OUT/src/$F" ) "$T"/stubs-compartments-row/*.java "$T"/PsCompartmentsRowTest.java
java -ea -cp "$OUT/classes" com.android.settings.privatespace.PsCompartmentsRowTest
