#!/bin/bash
# Host test of the per-user default of IntSetting and the Private Space default of the cross-profile clipboard
# setting (PS-14): applies patch 0007 to the two upstream files and compiles the result with the stubs of
# stubs/ and stubs-clipboard/. ExtSettings is a stub here; its change (visibility) is covered by the type-check.
# usage: run-clipboard-default.sh <frameworks/base directory at the base commit of ../SOURCE.md>
# With PATCH=none the patch is not applied (the test then fails: that is the control).
# With MUTANT=<n> the patched file is changed by one deliberate defect (see the case below); the test must fail.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
D=core/java/android/ext/settings
SRC=${1:?usage: run-clipboard-default.sh <frameworks/base directory at the base commit of SOURCE.md>}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$D"
cp "$SRC/$D/IntSetting.java" "$SRC/$D/CrossProfileClipboardAccessSettings.java" "$OUT/src/$D/"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$D/IntSetting.java" --include="$D/CrossProfileClipboardAccessSettings.java" \
    "$T"/../patches/frameworks-base/0007-*.patch)
  if [ "${PATCH:-}" != no13 ]; then
    (cd "$OUT/src" && git apply --include="$D/CrossProfileClipboardAccessSettings.java" \
      "$T"/../patches/frameworks-base/0013-*.patch)
  fi
fi
cp -r "$OUT/src" "$OUT/patched"
I=$OUT/src/$D/IntSetting.java
C=$OUT/src/$D/CrossProfileClipboardAccessSettings.java
case "${MUTANT:-}" in
  "") ;;
  1) # the default of a Private Space is not BLOCK
    sed -i 's/isPrivateProfileUser(ctx, userId) ? BLOCK : FOLLOW_DEFAULT/isPrivateProfileUser(ctx, userId) ? FOLLOW_DEFAULT : FOLLOW_DEFAULT/' "$C" ;;
  2) # every user gets BLOCK
    sed -i 's/ExtSettings.isPrivateProfileUser(ctx, userId) ? BLOCK : FOLLOW_DEFAULT/BLOCK/' "$C" ;;
  3) # the type check is inverted
    sed -i 's/ExtSettings.isPrivateProfileUser(ctx, userId) ? BLOCK/!ExtSettings.isPrivateProfileUser(ctx, userId) ? BLOCK/' "$C" ;;
  4) # the default of the owner is not FOLLOW_DEFAULT
    sed -i 's/isPrivateProfileUser(ctx, userId) ? BLOCK : FOLLOW_DEFAULT/isPrivateProfileUser(ctx, userId) ? BLOCK : ALLOW_IMPORT_DEFAULTS_ONLY/' "$C" ;;
  5) # the user asked for is replaced by the user of the context
    sed -i 's/return perUserDefault.applyAsInt(ctx, userId);/return perUserDefault.applyAsInt(ctx, ctx.getUserId());/' "$I" ;;
  6) # a missing value no longer asks the per-user default
    perl -0pi -e 's/if \(valueStr == null\) \{\n\s+return getDefaultValue\(ctx, userId\);/if (valueStr == null) {\n            return getDefaultValue(ctx);/' "$I" ;;
  7) # an unparsable value no longer asks the per-user default
    perl -0pi -e 's/(NumberFormatException e\) \{\n\s+e.printStackTrace\(\);\n\s+return )getDefaultValue\(ctx, userId\)/$1getDefaultValue(ctx)/' "$I" ;;
  8) # an invalid value no longer asks the per-user default
    perl -0pi -e 's/(validateValue\(value\)\) \{\n\s+return )getDefaultValue\(ctx, userId\)/$1getDefaultValue(ctx)/' "$I" ;;
  9) # the per-user default is cached after the first read
    sed -i 's/return perUserDefault.applyAsInt(ctx, userId);/int v = perUserDefault.applyAsInt(ctx, userId); setDefaultValue(v); perUserDefault = null; return v;/; s/@Nullable private final ToIntBiFunction/@Nullable private ToIntBiFunction/' "$I" ;;
  10) # the per-user default is ignored
    sed -i 's/if (perUserDefault != null) {/if (false) {/' "$I" ;;
  11) # the factory drops the valid values
    sed -i 's/return new IntSetting(scope, key, validValues, Objects.requireNonNull(perUserDefault));/return new IntSetting(scope, key, (int[]) null, Objects.requireNonNull(perUserDefault));/' "$I" ;;
  12) # the supplier constructors lose their cache
    sed -i 's/defaultValueSupplier = null;/defaultValueSupplier = defaultValueSupplier;/' "$I" ;;
  13) # a stored FOLLOW_DEFAULT of the space is read as unset
    perl -0pi -e 's/return value;\n    \}/return value == 0 ? getDefaultValue(ctx, userId) : value;\n    }/' "$I" ;;
  14) # BLOCK stops blocking the export
    sed -i 's/return curSetting == FOLLOW_DEFAULT || curSetting == ALLOW_EXPORT_DEFAULTS_ONLY;/return curSetting != ALLOW_IMPORT_DEFAULTS_ONLY;/' "$C" ;;
  15) # BLOCK stops blocking the import
    sed -i 's/return curSetting == FOLLOW_DEFAULT || curSetting == ALLOW_IMPORT_DEFAULTS_ONLY;/return curSetting != ALLOW_EXPORT_DEFAULTS_ONLY;/' "$C" ;;
  16) # the setting is read under the identity of the calling app
    sed -i 's/final long token = Binder.clearCallingIdentity();/final long token = 1;/' "$C" ;;
  17) # the identity of the app is not restored
    sed -i 's/Binder.restoreCallingIdentity(token);/Binder.restoreCallingIdentity(0);/' "$C" ;;
  *) echo "unknown MUTANT" >&2; exit 2 ;;
esac
if [ -n "${MUTANT:-}" ] && diff -rq "$OUT/patched" "$OUT/src" >/dev/null; then echo "mutant changed nothing" >&2; exit 2; fi
javac -d "$OUT/classes" "$I" "$C" "$T"/stubs/*.java $(find "$T"/stubs-clipboard -name '*.java') \
  "$T"/CrossProfileClipboardDefaultTest.java
java -ea -cp "$OUT/classes" android.ext.settings.CrossProfileClipboardDefaultTest
