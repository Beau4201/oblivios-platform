#!/bin/bash
# Host test of the removal methods of DomainVerificationLegacySettings (PS-13): applies patch 0003 to the
# upstream file and compiles the result against the stubs in stubs/.
# usage: run-legacy-settings.sh <frameworks/base directory at the base commit of ../SOURCE.md>
# With PATCH=none the unpatched file is compiled instead (the test then fails to compile: that is the control).
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=services/core/java/com/android/server/pm/verify/domain/DomainVerificationLegacySettings.java
SRC=${1:?usage: run-legacy-settings.sh <frameworks/base directory at the base commit of SOURCE.md>}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$(dirname "$F")"
cp "$SRC/$F" "$OUT/src/$F"
if [ "${PATCH:-}" != none ]; then
  (cd "$OUT/src" && git apply --include="$F" "$T"/../patches/frameworks-base/0003-*.patch)
fi
javac -d "$OUT/classes" "$OUT/src/$F" "$T"/stubs/*.java "$T"/DomainVerificationLegacySettingsTest.java
java -ea -cp "$OUT/classes" com.android.server.pm.verify.domain.DomainVerificationLegacySettingsTest
