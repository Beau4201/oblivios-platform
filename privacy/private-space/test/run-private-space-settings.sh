#!/bin/bash
# Check of the two Private Space switches of patch 0009 (PS-10, PS-16): the patch only declares two keys, so there
# is no logic to run; this reads the patched files and asserts what the consumers (0010, 0011) rely on: each key is
# declared once, protected for Settings only, per user, off by default, with the key string the ExtSettings entry uses.
# usage: run-private-space-settings.sh <frameworks/base directory at the base commit of ../SOURCE.md>
# With PATCH=none the patch is not applied (the check then fails: that is the control).
# With MUTANT=<n> the patched files are changed by one deliberate defect; the check must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=${1:?usage: run-private-space-settings.sh <frameworks/base directory at the base commit of SOURCE.md>}
S=core/java/android/provider/Settings.java
E=core/java/android/ext/settings/ExtSettings.java
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$(dirname "$S")" "$OUT/src/$(dirname "$E")"
cp "$SRC/$S" "$OUT/src/$S"
cp "$SRC/$E" "$OUT/src/$E"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$S" --include="$E" "$T"/../patches/frameworks-base/0009-*.patch)
fi
cp -r "$OUT/src" "$OUT/patched"
case "${MUTANT:-}" in
  "") ;;
  1) sed -i 's/"private_space_allow_cross_profile_calls_sms"/"private_space_allow_calls_sms"/' "$OUT/src/$S" ;; # key string differs
  2) perl -0pi -e 's/\@Protected\(readWrite = KnownSystemPackage.SETTINGS\)\n(\s+public static final String PRIVATE_SPACE_ALLOW_MAIN)/$1/' "$OUT/src/$S" ;; # not protected
  3) sed -i 's/Settings.Secure.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY, false/Settings.Secure.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY, true/' "$OUT/src/$E" ;; # on by default
  4) sed -i 's/Setting.Scope.PER_USER, Settings.Secure.PRIVATE_SPACE_ALLOW_CROSS_PROFILE_CALLS_SMS/Setting.Scope.GLOBAL, Settings.Secure.PRIVATE_SPACE_ALLOW_CROSS_PROFILE_CALLS_SMS/' "$OUT/src/$E" ;; # not per user
  5) perl -0pi -e 's/\@Protected\(readWrite = KnownSystemPackage.SETTINGS\)\n(\s+public static final String PRIVATE_SPACE_ALLOW_CROSS)/\@Protected(readWrite = KnownSystemPackage.SYSTEM_UI)\n$1/' "$OUT/src/$S" ;; # protected for another package
  6) perl -0pi -e 's/public static final BoolSetting PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY = new BoolSetting\(\n\s+Setting.Scope.PER_USER, Settings.Secure.PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY, false\);//' "$OUT/src/$E" ;; # entry missing
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi

fail() { echo "FAIL: $1" >&2; exit 1; }
for pair in "PRIVATE_SPACE_ALLOW_CROSS_PROFILE_CALLS_SMS private_space_allow_cross_profile_calls_sms" \
            "PRIVATE_SPACE_ALLOW_MAIN_ACCESSIBILITY private_space_allow_main_accessibility"; do
  set -- $pair
  name=$1; key=$2
  n=$(grep -c "public static final String $name =" "$OUT/src/$S" || true)
  [ "$n" = 1 ] || fail "$name declared $n times in Settings.java"
  perl -0ne 'exit(!/\@Protected\(readWrite = KnownSystemPackage\.SETTINGS\)\n\s+public static final String '"$name"' =\n?\s*"'"$key"'";/)' "$OUT/src/$S" \
    || fail "$name not protected for Settings only, or the key string is not $key"
  [ "$(grep -c "\"$key\"" "$OUT/src/$S")" = 1 ] || fail "key $key not unique in Settings.java"
  perl -0ne 'exit(!/public static final BoolSetting '"$name"' = new BoolSetting\(\n\s+Setting\.Scope\.PER_USER, Settings\.Secure\.'"$name"', false\);/)' "$OUT/src/$E" \
    || fail "ExtSettings entry of $name is not a per-user BoolSetting of Secure.$name, default false"
done
echo "private-space settings check: OK (2 keys)"
