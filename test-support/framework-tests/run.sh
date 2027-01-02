#!/bin/bash
# run.sh <frameworks/base checkout> <test class> [test name regex]
#
# Runs one upstream or added test class of frameworks/base on the host: the changed class is compiled from the checkout
# and laid over the framework jar of the local tree, on Robolectric. Prints "OK <n> tests", "FAILED <name>: <trace>" or
# "does not compile" (exit 3). Run it with TMPDIR=/var/tmp: one run holds up to 2 GB.
# Needs the jars of an emulator build in ~/aosp/platform-primary/out-emulator.
# shortcut: the class under test is named per test below; add a line for a new test class.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=$(cd "$1" && pwd); TEST=$2
T=$HOME/aosp/platform-primary; I=$T/out-emulator/soong/.intermediates; M2=$T/prebuilts/tools/common/m2/repository
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
ROBO=$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar
AGENT=$M2/net/bytebuddy/byte-buddy-agent/1.14.18/byte-buddy-agent-1.14.18.jar
LIBS=$M2/org/mockito/mockito-core/5.14.2/mockito-core-5.14.2.jar:$M2/net/bytebuddy/byte-buddy/1.14.18/byte-buddy-1.14.18.jar:$AGENT
LIBS+=:$I/external/objenesis/objenesis/android_common/javac/objenesis.jar:$I/external/truth/truth/android_common/javac/truth.jar
LIBS+=:$I/external/junit-params/junit-params/android_common/javac/junit-params.jar:$I/external/testng/testng/linux_glibc_common/javac/testng.jar
for a in core ext.junit monitor; do LIBS+=:$I/prebuilts/misc/common/androidx-test/androidx.test.$a-nodeps/android_common/aar/classes.jar; done
for a in flag-util flag-junit flag-junit-base; do LIBS+=:$I/platform_testing/libraries/flag-helpers/junit/$a/android_common/javac/$a.jar; done
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT"/{classes,patched,sdk,config,src,tsrc,tmp}
CP=$LIBS:$ROBO:$ANDROID
compile() {
  javac -nowarn -proc:none "$@" > "$OUT/javac.log" 2>&1 || {
    grep -A2 'error:' "$OUT/javac.log" | head -40; echo "does not compile"; exit 3; }
}

X=; R=services/tests/servicestests/src
case $TEST in
  com.android.server.om.*)
    C=services/core/java/com/android/server/om/OverlayManagerServiceImpl.java
    X=$T/frameworks/base/$R/com/android/server/om/OverlayManagerServiceImplTestsBase.java;;
  android.os.VibratorInfoTest) C=core/java/android/os/VibratorInfo.java; R=core/tests/vibrator/src;;
  com.android.server.datamap.*) C=services/core/java/com/android/server/datamap/DataMapService.java;;
  com.android.server.pm.GosPackageStatePermissionsTest)
    C=services/core/java/com/android/server/pm/GosPackageStatePermissions.java;;
  *) echo "no class under test is named for $TEST"; exit 2;;
esac

# The framework jar holds the flag classes of the boot class path under another package name.
flags() {
  sed -E 's/\b(android\.(content\.res|content\.pm|security|multiuser|os|os\.vibrator))\.Flags\b/com.android.internal.hidden_from_bootclasspath.&/g' "$1" > "$2"
}
flags "$SRC/$C" "$OUT/src/$(basename "$C")"
case $TEST in *VibratorInfoTest) sed -i 's/@VibrationEffect.Preset.PresetType //' "$OUT"/src/*.java;; esac
compile -d "$OUT/patched" -cp "$CP" "$OUT"/src/*.java
for t in "$SRC/$R/${TEST//.//}.java" $X; do flags "$t" "$OUT/tsrc/$(basename "$t")"; done
sed -i -E 's/@RunWith\((JUnitParamsRunner|JUnit4)\.class\)/@RunWith(org.robolectric.RobolectricTestRunner.class)/' "$OUT"/tsrc/*.java
python3 "$HERE/cut.py" "$OUT"/tsrc/*.java
cp "$T"/platform_testing/libraries/annotations/src/android/platform/test/annotations/{Requires,Enable,Disable,Uses}*.java "$HERE/ShadowSm.java" "$OUT/tsrc/"
compile -d "$OUT/classes" -cp "$OUT/patched:$CP" "$OUT"/tsrc/*.java "$HERE/../RunTests.java"

JAR=$OUT/sdk/android-all-current-robolectric-r0.jar
cp "$ANDROID" "$JAR"; chmod u+w "$JAR"; (cd "$OUT/patched" && zip -q -r "$JAR" .)
printf 'sdk=37\napplication=android.app.Application\nshadows=org.oblivios.test.ShadowSm\n' > "$OUT/config/robolectric.properties"
opens=(); for p in java.lang java.lang.reflect java.util java.io java.net java.security java.text jdk.internal.access jdk.internal.ref java.nio sun.nio.ch; do opens+=("--add-opens=java.base/$p=ALL-UNNAMED"); done
cd "$OUT"; code=0
java -Xmx2g "${opens[@]}" -javaagent:"$AGENT" -Djava.io.tmpdir="$OUT/tmp" -Drobolectric.offline=true -Drobolectric.dependency.dir="$OUT/sdk" \
  -cp "$OUT/config:$OUT/classes:$OUT/patched:$CP" org.oblivios.test.RunTests "$TEST" "${3:-.*}" > "$OUT/out.txt" 2> "$OUT/err.txt" || code=$?
grep -vE '^([DIWV]/|INFO:|DEBUG:)|: sdk=|^\s+at (org.junit|java.base|org.robolectric|jdk)' "$OUT/out.txt" | cut -c1-300 | head -"${LINES_MAX:-60}" || true
[ -s "$OUT/out.txt" ] || tail -25 "$OUT/err.txt" | cut -c1-300
exit $code
