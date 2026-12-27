#!/bin/bash
# Host test of the clean-up of package-dex-usage.pb (PSP-006, PS-REV-120): applies art/0001 and art/0002 to the
# upstream file and runs the real DexUseManagerLocal against the jars of a built tree and the stubs in stubs-dex-use/.
# usage: run-dex-use.sh <AOSP tree at the base commit of ../SOURCE.md> [<its output directory, default out-emulator>]
# With PATCH=none or PATCH=0001 only that part is applied (the test then fails: those are the controls).
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
TREE=${1:?usage: run-dex-use.sh <AOSP tree at the base commit of SOURCE.md> [<output directory>]}
I=$TREE/${2:-out-emulator}/soong/.intermediates
F=libartservice/service/java/com/android/server/art/DexUseManagerLocal.java
J=$TREE/prebuilts/jdk/jdk21/linux-x86/bin
CP=$I/frameworks/base/framework-minus-apex/android_common/combined/framework.jar
CP=$CP:$I/art/libartservice/service/service-art.impl/android_common_apex31/combined/service-art.jar
CP=$CP:$I/frameworks/base/services/core/services.core.unboosted/android_common/turbine-combined/services.core.unboosted.jar
CP=$CP:$I/packages/modules/StatsD/framework/framework-statsd.stubs.module_lib/android_common/turbine-combined/framework-statsd.stubs.module_lib.jar
CP=$CP:$I/libcore/core-libart/android_common_apex31/combined/core-libart.jar
CP=$CP:$I/external/auto/value/auto_value_annotations/linux_glibc_common/javac/auto_value_annotations.jar
CP=$CP:$TREE/prebuilts/sdk/current/androidx/m2repository/androidx/annotation/annotation-jvm/1.10.0/annotation-jvm-1.10.0.jar
IFS=: read -ra JARS <<< "$CP"
for jar in "${JARS[@]}"; do [ -f "$jar" ] || { echo "missing: $jar" >&2; exit 2; }; done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/src/$(dirname "$F")" "$OUT/classes"
cp "$TREE/art/$F" "$OUT/src/$F"
case "${PATCH:-all}" in
  none) PATCHES=() ;;
  0001) PATCHES=("$T"/../patches/art/0001-*.patch) ;;
  all) PATCHES=("$T"/../patches/art/0001-*.patch "$T"/../patches/art/0002-*.patch) ;;
  *) echo "unknown PATCH" >&2; exit 2 ;;
esac
for patch in "${PATCHES[@]}"; do (cd "$OUT/src" && git apply --include="$F" "$patch"); done
"$J/javac" -proc:none -nowarn -source 17 -target 17 -cp "$CP" -d "$OUT/classes" \
  "$T"/stubs-dex-use/*.java "$T/DexUseRemovedUserTest.java" "$OUT/src/$F" 2> "$OUT/javac.log" \
  || { cat "$OUT/javac.log" >&2; exit 2; }
"$J/java" -cp "$OUT/classes:$CP" com.android.server.art.DexUseRemovedUserTest
