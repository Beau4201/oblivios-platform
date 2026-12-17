#!/bin/bash
# Wiring check of patches 0020 and 0021 (PS-REV-19, PS-REV-20, PS-REV-21):
# verifies SettingsProvider read permission for SystemUI, AMS isUserRunning hidden-profile gate,
# and UMS ensureCanModifyQuietMode / LocalService.hidesProfileFromCaller.
# usage: run-audit-blockers.sh <frameworks/base directory at 52d1101788db>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: run-audit-blockers.sh <frameworks/base directory>}
S=core/java/android/provider/Settings.java
AMS=services/core/java/com/android/server/am/ActivityManagerService.java
UMI=services/core/java/com/android/server/pm/UserManagerInternal.java
UMS=services/core/java/com/android/server/pm/UserManagerService.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
for f in "$S" "$AMS" "$UMI" "$UMS"; do
  mkdir -p "$OUT/src/$(dirname "$f")"
  cp "$SRC/$f" "$OUT/src/$f"
done
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply "$T"/../patches/frameworks-base/0020-*.patch "$T"/../patches/frameworks-base/0021-*.patch)
fi
cp -r "$OUT/src" "$OUT/patched"
case "${MUTANT:-}" in
  "") ;;
  1) sed -i 's/read = KnownSystemPackage.SYSTEM_UI, //' "$OUT/src/$S" ;; # SystemUI read missing
  2) sed -i 's/!umInternal.hidesProfileFromCaller(callingUid, userId)/true/' "$OUT/src/$AMS" ;; # AMS gate disabled
  3) sed -i 's/umInternal != null/true/' "$OUT/src/$AMS" ;; # AMS fails open on null umInternal
  4) sed -i 's/|| hidesProfile(remote, callingUserId, targetUserId)//' "$OUT/src/$UMS" ;; # UMS quiet-mode oracle open
  5) sed -i '/final boolean remote = HiddenProfileGate.takeRemote();/d' "$OUT/src/$UMS" ;; # remote marker not taken
  6) sed -i 's/callerMayKnowHiddenProfiles(callingUid)/true/' "$OUT/src/$UMS" ;; # hidesProfileFromCaller allows everyone
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi

fail() { echo "FAIL: $1" >&2; exit 1; }
has() {
  perl -0e 'my ($f,$h,$n,$i)=@ARGV; $i//=4; local $/; open F,$f or die; $_=<F>; $h=qr/$h/; $n=qr/$n/; my $e="\n"." " x $i."}\n"; exit(!(/$h(.*?)\Q$e\E/s && $1 =~ $n))' "$1" "$2" "$3" "${4:-4}"
}
perl -0ne 'exit(!/\@Protected\(read = KnownSystemPackage\.SYSTEM_UI, readWrite = KnownSystemPackage\.SETTINGS\)\n\s+public static final String PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY =/)' "$OUT/src/$S" \
  || fail "PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY lacks SYSTEM_UI read permission"
has "$OUT/src/$AMS" 'public boolean isUserRunning\(int userId, int flags\)' 'umInternal != null\s+&& !umInternal\.hidesProfileFromCaller\(callingUid, userId\)' \
  || fail "ActivityManagerService.isUserRunning does not fail-closed gate hidden profiles"
has "$OUT/src/$UMS" 'private void ensureCanModifyQuietMode\(' 'final boolean remote = HiddenProfileGate\.takeRemote\(\);(?s:.*?)!isSameProfileGroupNoChecks\(callingUserId, targetUserId\)\s+\|\| hidesProfile\(remote, callingUserId, targetUserId\)' \
  || fail "UserManagerService.ensureCanModifyQuietMode does not hide hidden profiles"
has "$OUT/src/$UMS" 'public boolean hidesProfileFromCaller\(int callingUid, @UserIdInt int targetUserId\)' 'HiddenProfileGate\.hides\((?s:.*?)callerMayKnowHiddenProfiles\(callingUid\)\)' 8 \
  || fail "UserManagerService.LocalService.hidesProfileFromCaller missing or broken"
grep -q 'public abstract boolean hidesProfileFromCaller(int callingUid, @UserIdInt int targetUserId);' "$OUT/src/$UMI" \
  || fail "UserManagerInternal lacks hidesProfileFromCaller"
echo "audit blockers wiring check: OK (5 points)"
