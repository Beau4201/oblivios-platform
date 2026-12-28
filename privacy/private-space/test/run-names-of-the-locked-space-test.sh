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
MOCK=$I/frameworks/base/test-mock/android.test.mock.impl/android_common/package-check/android.test.mock.jar
for f in "$BUILT" "$LIB/busybox/R.jar" "$ANDROID" "$ROBOLECTRIC" "$MOCK"; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes" "$OUT/sdk"
ln -s "$ANDROID" "$OUT/sdk/android-all-current-robolectric-r0.jar"
# The libraries that the app itself is compiled with come last: they are partly stubs.
LIBS=$(tr ' ' '\n' < "$LIB/kotlinc/classpath.rsp" | grep . | sed "s#^#$TREE/#" | paste -sd:)
CP=$ROBOLECTRIC:$BUILT:$LIB/busybox/R.jar:$ANDROID:$MOCK:$LIBS
failed() {
    grep -A2 'error:' "$1" | head -40
    echo "NamesOfTheLockedSpaceTest: does not compile"
    exit 1
}

# A class that the sources do not have is that of the build.
java=("$T/../../../test-support/StateWalk.java") kotlin=()
for f in "$APP"/{PermissionControllerApplication,PrivateSpacePages,permission/service/LocationAccessCheck}.java \
    "$APP"/permission/ui/GrantPermissionsActivity.java "$APP"/permission/utils/v34/SafetyLabelUtils.kt \
    "$APP"/permission/data/{Unused,AutoRevoked,Hibernated}PackagesLiveData.kt \
    "$APP"/permission/data/{LightPackageInfo,v34/LightInstallSourceInfo,PermState,UserSensitivity}LiveData.kt \
    "$APP"/permission/data/{LightAppPermGroup,AppPermGroupUiInfo,UsageStats}LiveData.kt \
    "$APP"/permission/ui/model/{UnusedApps,ManageStandardPermissions,ManageCustomPermissions,GrantPermissions,v34/AppDataSharingUpdates}ViewModel.kt \
    "$APP"/permission/service/{PermissionControllerServiceModel,DeviceStateAppFunctionService,v34/SafetyLabelChangesJobService}.kt \
    "$APP"/{DumpableLog,hibernation/HibernationPolicy}.kt \
    "$APP"/permission/utils/{Utils,v31/AdminRestrictedPermissionsUtils}.java "$APP"/role/utils/UserUtils.java \
    "$APP"/../../../../role-controller/java/com/android/role/controller/util/UserUtils.java \
    "$APP"/permission/{service/PermissionControllerServiceImpl,ui/AutoGrantPermissionsNotifier}.java \
    "$APP"/safetycenter/ui/StaticSafetyEntryPreference.java "$APP"/safetycenter/ui/SafetySubpageEntryPreference.kt \
    "$APP"/safetycenter/service/SafetyCenterSearchIndexablesProvider.kt "$APP"/safetylabel/SafetyLabelChangedBroadcastReceiver.kt \
    "$APP"/permission/{utils/KotlinUtils,model/livedatatypes/LightPackageInfo,service/ExemptRestrictedPermission}.kt \
    "$APP"/permission/data/{AttributionLabel,v34/SafetyLabelInfo}LiveData.kt "$APP"/hibernation/v31/HibernationController.kt \
    "$APP"/user/data/repository/v31/UserRepository.kt "$APP"/{ecm/EnhancedConfirmationDialogActivity,pm/data/repository/v31/PackageRepository,privacysources/WorkPolicyInfo}.kt; do
    [ -e "$f" ] || continue
    case $f in *.java) java+=("$f") ;; *) kotlin+=("$f") ;; esac
done
"$TREE/external/kotlinc/bin/kotlinc" -J-Xmx3g -nowarn -jvm-target 21 -no-stdlib -no-reflect -Xfriend-paths="$BUILT" \
    -classpath "$CP" -d "$OUT/classes" "${kotlin[@]}" "${java[@]}" "$T"/{NamesOfTheLockedSpace,PermissionAppWalk}Test.kt > "$OUT/kotlinc.log" 2>&1 \
    || failed "$OUT/kotlinc.log"
javac -nowarn -proc:none -d "$OUT/classes" -cp "$OUT/classes:$CP" "${java[@]}" > "$OUT/javac.log" 2>&1 || failed "$OUT/javac.log"

opens=()
for p in java.lang java.util java.io java.net java.security java.text jdk.internal.access java.nio sun.nio.ch; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
run() { # <part> [<test> ...]: each part has a process and a folder of its own, so that they can run side by side
    mkdir "$OUT/$1"
    java -Xmx1g "${opens[@]}" -Djava.io.tmpdir="$OUT/$1" -Drobolectric.offline=true -Drobolectric.dependency.dir="$OUT/sdk" \
        -cp "$OUT/classes:$CP" com.android.permissioncontroller.NamesOfTheLockedSpaceTestKt "${@:2}" \
        > "$OUT/$1/out.txt" 2> "$OUT/$1/err.txt"
}
parts=(chosen)
if [ $# -gt 1 ]; then
    run chosen "${@:2}" & pids=($!)
else
    parts=(names pages others)
    run names NamesOfTheLockedSpaceTest & pids=($!)
    run pages aLockAnswersNoRequest & pids+=($!)
    run others dialogOfARequestStaysAndThatOfAPageCloses noMarkOfTheOwnerIsLost jobNamesNoAppThatGoesWhileItRuns \
        jobNamesNoUserThatGoesWhileItRuns permissionStateOfAUserThatGoesIsThatOfAMissingApp \
        sensitivityOfAUserThatGoesIsThatOfAMissingApp groupOfAUserThatGoesIsNoSpecialOne \
        storageOfAUserThatGoesIsNotGranted hibernatedAppsOfTheOtherUsersStayWhenOneGoes \
        useOfTheOtherUsersStaysWhenOneGoes aUserThatGoesIsAskedInVain aUserThatGoesGetsNothing \
        aUserThatWasSeenAndGoesGetsNothing aUserThatIsGoneIsNotShown marksOfTheOwnerStayWhenAUserGoes & pids+=($!)
fi
code=0
for i in "${!parts[@]}"; do
    wait "${pids[$i]}" || code=1
    out=$OUT/${parts[$i]}
    grep -E '^(FAILED|BROKEN|NEVER|STALE|StateWalk|NamesOfTheLockedSpaceTest)' "$out/out.txt" || { cat "$out/out.txt"; tail -25 "$out/err.txt"; }
    [ -z "${VERBOSE:-}" ] || cat "$out/err.txt"
done
exit $code
