#!/bin/bash
# Walks the real AppProfilesService on the host, on a phone that the test makes up (Robolectric).
# Usage: run.sh <folder with the sources of com.android.server.appprofiles> [<expression for the names of the tests>]
# It needs the build output of an emulator tree: AOSP_TREE, by default ~/aosp/platform-primary.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=$(cd "$1" && pwd)
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
I=$TREE/out-emulator/soong/.intermediates
M2=$TREE/prebuilts/tools/common/m2/repository/net/bytebuddy
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
ROBOLECTRIC=$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar
SERVICES=$I/frameworks/base/services/core/services.core.unboosted/android_common/combined/services.core.unboosted.jar
MOCKITO=$TREE/prebuilts/tools/common/m2/repository/org/mockito/mockito-core/5.14.2/mockito-core-5.14.2.jar:$I/external/objenesis/objenesis/android_common/javac/objenesis.jar
BUDDY=$M2/byte-buddy/1.14.18/byte-buddy-1.14.18.jar:$M2/byte-buddy-agent/1.14.18/byte-buddy-agent-1.14.18.jar
for f in "$ANDROID" "$ROBOLECTRIC" "$SERVICES"; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes" "$OUT/sdk" "$OUT/tmp"
# Robolectric takes a class that the Android jar has from that jar: its App Profiles are those of the build, so they go.
SDK=$OUT/sdk/android-all-current-robolectric-r0.jar
cp "$ANDROID" "$SDK"
zip -q -d "$SDK" 'com/android/server/appprofiles/*' >/dev/null || [ $? -eq 12 ]
CP=$ROBOLECTRIC:$SERVICES:$SDK:$MOCKITO:$BUDDY
# The build can be older than the newest constants of the tree: compile their source along.
javac -nowarn -proc:none -d "$OUT/classes" -cp "$CP" "$SRC"/*.java "$T/AppProfilesServiceWalk.java" \
    "$TREE/frameworks/base/core/java/android/content/pm/GosPackageStateFlag.java" \
    "$T"/../../../../test-support/{StateWalk,RunTests}.java
opens=()
for p in java.lang java.util java.io java.net java.security java.text jdk.internal.access java.nio sun.nio.ch; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
java -Xmx2g "${opens[@]}" -Djava.io.tmpdir="$OUT/tmp" -Drobolectric.offline=true -Drobolectric.dependency.dir="$OUT/sdk" \
    -Drobolectric.logging=false -cp "$OUT/classes:$CP" org.oblivios.test.RunTests \
    com.android.server.appprofiles.AppProfilesServiceWalk "${@:2}" 2>"$OUT/err.txt" || { grep -m40 -E 'Exception|^\s+at ' "$OUT/err.txt"; exit 1; }
