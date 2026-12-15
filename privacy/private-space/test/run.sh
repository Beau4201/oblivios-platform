#!/bin/bash
# Host test of the per-user default of BoolSetting (PS-01): applies patch 0002 to the upstream file
# and compiles the result against the stubs in stubs/.
# usage: run.sh <frameworks/base directory at the base commit of ../SOURCE.md>
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
F=core/java/android/ext/settings/BoolSetting.java
SRC=${1:?usage: run.sh <frameworks/base directory at the base commit of SOURCE.md>}
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$(dirname "$F")"
cp "$SRC/$F" "$OUT/src/$F"
(cd "$OUT/src" && git apply --include="$F" "$T"/../patches/frameworks-base/0002-*.patch)
javac -d "$OUT/classes" "$OUT/src/$F" "$T"/stubs/*.java "$T"/BoolSettingDefaultTest.java
java -ea -cp "$OUT/classes" android.ext.settings.BoolSettingDefaultTest
