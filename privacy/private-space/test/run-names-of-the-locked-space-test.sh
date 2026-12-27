#!/bin/bash
# Runs the pages and the app lists of the permission app on the host, on a phone that the test makes up (Robolectric).
# Usage: run-names-of-the-locked-space-test.sh <packages/modules/Permission with the patches> [<test method> ...]
# It needs the build output of an emulator tree: AOSP_TREE, by default ~/aosp/platform-primary.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
APP=$(cd "$1" && pwd)/PermissionController/src/com/android/permissioncontroller
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
I=$TREE/out-emulator/soong/.intermediates
LIB=$I/packages/modules/Permission/PermissionController/PermissionController-lib/android_common_apex31
BUILT=$LIB/combined/PermissionController-lib.jar
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
ROBOLECTRIC=$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar
for f in "$BUILT" "$LIB/busybox/R.jar" "$ANDROID" "$ROBOLECTRIC"; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes" "$OUT/sdk"
ln -s "$ANDROID" "$OUT/sdk/android-all-current-robolectric-r0.jar"
# The libraries that the app itself is compiled with come last: they are partly stubs.
LIBS=$(tr ' ' '\n' < "$LIB/kotlinc/classpath.rsp" | grep . | sed "s#^#$TREE/#" | paste -sd:)
CP=$ROBOLECTRIC:$BUILT:$LIB/busybox/R.jar:$ANDROID:$LIBS
failed() {
    grep -A2 'error:' "$1" | head -40
    echo "NamesOfTheLockedSpaceTest: does not compile"
    exit 1
}

# A class that the sources do not have is that of the build.
java=() kotlin=()
for f in "$APP"/{PermissionControllerApplication,PrivateSpacePages,permission/service/LocationAccessCheck}.java \
    "$APP"/permission/data/{Unused,AutoRevoked,Hibernated}PackagesLiveData.kt \
    "$APP"/permission/ui/model/{UnusedApps,ManageStandardPermissions,ManageCustomPermissions,v34/AppDataSharingUpdates}ViewModel.kt \
    "$APP"/permission/service/{PermissionControllerServiceModel,DeviceStateAppFunctionService,v34/SafetyLabelChangesJobService}.kt \
    "$APP"/{DumpableLog,hibernation/HibernationPolicy}.kt; do
    [ -e "$f" ] || continue
    case $f in *.java) java+=("$f") ;; *) kotlin+=("$f") ;; esac
done
"$TREE/external/kotlinc/bin/kotlinc" -J-Xmx3g -nowarn -jvm-target 21 -no-stdlib -no-reflect -Xfriend-paths="$BUILT" \
    -classpath "$CP" -d "$OUT/classes" "${kotlin[@]}" "${java[@]}" "$T/NamesOfTheLockedSpaceTest.kt" > "$OUT/kotlinc.log" 2>&1 \
    || failed "$OUT/kotlinc.log"
javac -nowarn -proc:none -d "$OUT/classes" -cp "$OUT/classes:$CP" "${java[@]}" > "$OUT/javac.log" 2>&1 || failed "$OUT/javac.log"

opens=()
for p in java.lang java.util java.io java.net java.security java.text jdk.internal.access java.nio sun.nio.ch; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
code=0
java -Xmx2g "${opens[@]}" -Djava.io.tmpdir="$OUT" -Drobolectric.offline=true -Drobolectric.dependency.dir="$OUT/sdk" \
    -cp "$OUT/classes:$CP" com.android.permissioncontroller.NamesOfTheLockedSpaceTestKt "${@:2}" > "$OUT/out.txt" 2> "$OUT/err.txt" || code=$?
grep -E '^(FAILED|NamesOfTheLockedSpaceTest)' "$OUT/out.txt" || { cat "$OUT/out.txt"; tail -25 "$OUT/err.txt"; }
[ -z "${VERBOSE:-}" ] || cat "$OUT/err.txt"
exit $code
