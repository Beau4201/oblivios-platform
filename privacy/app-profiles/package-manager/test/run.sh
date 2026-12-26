#!/bin/bash
# Runs the real uninstall of the package manager on the host (Robolectric and Mockito), on a phone that the test makes up.
# Usage: run.sh <frameworks/base with the patches> [name of the tests, a regular expression]
# It needs the build output of an emulator tree: AOSP_TREE, by default ~/aosp/platform-primary.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
SRC=$(cd "$1" && pwd)
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
I=$TREE/out-emulator/soong/.intermediates
M2=$TREE/prebuilts/tools/common/m2/repository
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
ROBOLECTRIC=$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar
AGENT=$M2/net/bytebuddy/byte-buddy-agent/1.14.18/byte-buddy-agent-1.14.18.jar
MOCKITO=$M2/org/mockito/mockito-core/5.14.2/mockito-core-5.14.2.jar:$M2/net/bytebuddy/byte-buddy/1.14.18/byte-buddy-1.14.18.jar
MOCKITO=$MOCKITO:$AGENT:$I/external/objenesis/objenesis/android_common/javac/objenesis.jar
ART=$I/art/libartservice/service/service-art.impl/android_common_apex31/combined/service-art.jar
PERMISSION=$I/packages/modules/Permission/service/service-permission.impl/android_common_apex31/combined/service-permission.jar
for f in "$ANDROID" "$ROBOLECTRIC" "$ART" "$PERMISSION" ${MOCKITO//:/ }; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes" "$OUT/patched" "$OUT/sdk" "$OUT/config"

CP=$MOCKITO:$ROBOLECTRIC:$ANDROID:$ART:$PERMISSION
compile() {
    javac -nowarn -proc:none "$@" > "$OUT/javac.log" 2>&1 \
        || { grep -A2 'error:' "$OUT/javac.log" | head -40; echo "PackageManagerTests: does not compile"; exit 1; }
}
# The build moves the flags to another package (jarjar), and so does this. A class that the source does not have is that of the build.
mkdir "$OUT/src"
for f in DeletePackageHelper ComputerEngine; do
    [ -e "$SRC/services/core/java/com/android/server/pm/$f.java" ] || continue
    sed -E 's/\bandroid\.(content\.pm|security|multiuser|permission\.flags|companion\.virtualdevice\.flags)\.Flags\b/com.android.internal.hidden_from_bootclasspath.&/g' \
        "$SRC/services/core/java/com/android/server/pm/$f.java" > "$OUT/src/$f.java"
done
compile -d "$OUT/patched" -cp "$CP" "$OUT"/src/*.java
compile -d "$OUT/classes" -cp "$OUT/patched:$CP" "$T"/*.java

# Robolectric takes a class of the system from this jar and not from the class path, so the patched one goes into it.
JAR=$OUT/sdk/android-all-current-robolectric-r0.jar
cp "$ANDROID" "$JAR"
chmod u+w "$JAR"
(cd "$OUT/patched" && zip -q -r "$JAR" .)

opens=()
for p in java.lang java.lang.reflect java.util java.io java.net java.security java.text jdk.internal.access jdk.internal.ref java.nio sun.nio.ch; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
code=0
java -Xmx2g "${opens[@]}" -javaagent:"$AGENT" -Djava.io.tmpdir="$OUT" -Drobolectric.offline=true \
    -Drobolectric.dependency.dir="$OUT/sdk" -cp "$OUT/config:$OUT/classes:$CP" \
    com.android.server.pm.PackageManagerTests "${2:-.*}" > "$OUT/out.txt" 2> "$OUT/err.txt" || code=$?
grep -E '^(FAILED|    at |PackageManagerTests)' "$OUT/out.txt" || { cat "$OUT/out.txt"; tail -25 "$OUT/err.txt"; }
exit $code
