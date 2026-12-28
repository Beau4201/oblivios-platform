#!/bin/bash
# Runs AppSlotSettingsPagesTest of the patched frameworks/base on the host, on the real Intent (Robolectric).
# Usage: run-settings-pages.sh <frameworks/base with the patches>
# It needs the build output of an emulator tree: AOSP_TREE, by default ~/aosp/platform-primary.
set -euo pipefail
FWB=$(cd "$1" && pwd)
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
I=$TREE/out-emulator/soong/.intermediates
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
ROBOLECTRIC=$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar
SERVICES=$I/frameworks/base/services/core/services.core.unboosted/android_common/combined/services.core.unboosted.jar
for f in "$ANDROID" "$ROBOLECTRIC" "$SERVICES"; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes" "$OUT/sdk" "$OUT/tmp" "$OUT/src/android/platform/test/annotations"
# Robolectric takes a class that the Android jar has from that jar: the one of the build goes, so that the patch is tested.
SDK=$OUT/sdk/android-all-current-robolectric-r0.jar
cp "$ANDROID" "$SDK"
zip -q -d "$SDK" 'com/android/server/wm/AppSlotSettingsPages*' >/dev/null || [ $? -eq 12 ]
# The mark for the presubmit run has no meaning here.
echo 'package android.platform.test.annotations; public @interface Presubmit {}' \
    > "$OUT/src/android/platform/test/annotations/Presubmit.java"
# On a phone the test runs without a runner of its own; here it needs Robolectric's.
TEST=com.android.server.wm.AppSlotSettingsPagesTest
sed 's/^public class AppSlotSettingsPagesTest/@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)\n@org.robolectric.annotation.Config(sdk = 37, manifest = org.robolectric.annotation.Config.NONE)\n&/' \
    "$FWB/services/tests/wmtests/src/${TEST//.//}.java" > "$OUT/src/AppSlotSettingsPagesTest.java"
CP=$ROBOLECTRIC:$SERVICES:$SDK
javac -nowarn -proc:none -d "$OUT/classes" -cp "$CP" "$OUT/src/AppSlotSettingsPagesTest.java" \
    "$OUT/src/android/platform/test/annotations/Presubmit.java" \
    "$FWB/services/core/java/com/android/server/wm/AppSlotSettingsPages.java"
opens=()
for p in java.lang java.util java.io java.net java.security java.text jdk.internal.access java.nio sun.nio.ch; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
java -Xmx2g "${opens[@]}" -Djava.io.tmpdir="$OUT/tmp" -Drobolectric.offline=true -Drobolectric.dependency.dir="$OUT/sdk" \
    -Drobolectric.logging=false -cp "$OUT/classes:$CP" org.junit.runner.JUnitCore "$TEST" 2>"$OUT/err.txt" \
    || { grep -m20 -E 'Exception|^\s+at ' "$OUT/err.txt"; exit 1; }
