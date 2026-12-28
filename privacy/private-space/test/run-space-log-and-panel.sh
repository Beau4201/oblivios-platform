#!/bin/bash
# Runs the JUnit tests of the patched frameworks/base on the host (Robolectric), with the real classes.
# Usage: run-space-log-and-panel.sh <frameworks/base with the patches> <part> [<test method> ...]
#   stop: UserControllerTest   log: SystemLogsTest   service: SpaceLogServiceTest   removed: RemovedSpaceLogTest
#   panel: FgsManagerControllerTest
#   recent: PermissionUsageHelperTest   dialog, dialog-v2: PrivacyDialogControllerTest, PrivacyDialogControllerV2Test
#   dialog-walk: PrivacyDialogWalkTest, both controllers
# It needs the build output of an emulator tree: AOSP_TREE, by default ~/aosp/platform-primary, and for the first four
# parts the logd directory of a system/logging with the patch: LOGD, by default of the repository names-logd here.
# UserControllerTest has races of its own threads: about one run in four fails in one or two tests, another each time,
# also without the patches. Name the methods that count. Of PermissionUsageHelperTest only
# listDoesNotContainAppOfLockedPrivateSpace runs here: the others mock a class that Mockito cannot change on the host.
# The two tests ...ShowsDialogWithView of dialog-v2 fail here: they need the layouts of SystemUI.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
FWB=$(cd "$1" && pwd)
PART=$2
shift 2
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
LOGD=${LOGD:-$T/../../../.worktrees/names-logd/logd}
I=$TREE/out-emulator/soong/.intermediates
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
SERVICES=$I/frameworks/base/services/core/services.core.unboosted/android_common/jarjar/services.core.unboosted.jar
SYSUI=$I/frameworks/base/packages/SystemUI
BB=$TREE/prebuilts/tools/common/m2/repository/net/bytebuddy
P=$I/platform_testing/libraries
X=$I/prebuilts/misc/common/androidx-test
libs=("$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar"
    "$I/external/junit/junit/linux_glibc_common/javac/junit.jar"
    "$I/external/hamcrest/hamcrest-core/hamcrest/linux_glibc_common/javac/hamcrest.jar"
    "$I/external/hamcrest/hamcrest-library/hamcrest-library/linux_glibc_common/javac/hamcrest-library.jar"
    "$I/external/objenesis/objenesis/android_common/javac/objenesis.jar"
    "$BB/byte-buddy/1.14.18/byte-buddy-1.14.18.jar" "$BB/byte-buddy-agent/1.14.18/byte-buddy-agent-1.14.18.jar"
    "$I/external/truth/truth/android_common/javac/truth.jar"
    "$P/flag-helpers/junit/flag-util/android_common/javac/flag-util.jar"
    "$P/flag-helpers/junit/flag-junit/android_common/javac/flag-junit.jar"
    "$P/flag-helpers/junit/flag-junit-base/android_common/javac/flag-junit-base.jar"
    "$P/annotations/platform-test-annotations/android_common/javac/platform-test-annotations.jar"
    "$I/frameworks/base/android.multiuser.flags-aconfig-java/android_common/javac/android.multiuser.flags-aconfig-java.jar"
    "$I/frameworks/base/tests/testables/testables/android_common/javac/testables.jar"
    "$X/androidx.test.monitor-nodeps/android_common/aar/classes.jar"
    "$X/androidx.test.rules-nodeps/android_common/aar/classes.jar")
for f in "${libs[@]}" "$ANDROID" "$SERVICES" "$SYSUI/SystemUI/android_common/withres/SystemUI.jar"; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes" "$OUT/sdk" "$OUT/mockito" "$OUT/src"
join() { local IFS=:; echo "$*"; }
LIBS=$OUT/mockito:$(join "${libs[@]}")
compile() { # <log> <class path> <sources>: javac, which stops at the first class with an error
    printf -- '-cp\n%s\n' "$2" > "$OUT/$1.args"
    javac -nowarn -proc:none -d "$OUT/classes" @"$OUT/$1.args" "${@:3}" > "$OUT/$1.log" 2>&1 \
        || { grep -A2 'error:' "$OUT/$1.log" | head -40; echo "run-space-log-and-panel: does not compile"; exit 1; }
}
kotlin() { # <sources>
    printf -- '-classpath\n%s\n' "$OUT/classes:$COMPILE" > "$OUT/kotlinc.args"
    "$TREE/external/kotlinc/bin/kotlinc" -J-Xmx3g -nowarn -jvm-target 21 -no-stdlib -no-reflect \
        -Xfriend-paths="$core/kotlin/SystemUI-core.jar" @"$OUT/kotlinc.args" -d "$OUT/classes" "$@" > "$OUT/kotlinc.log" 2>&1 \
        || { grep 'error:' "$OUT/kotlinc.log" | head; echo "run-space-log-and-panel: does not compile"; exit 1; }
}
moved() { # <source>: prints a copy with the flags in the package that the build moves them to (jarjar)
    sed -E 's/(^|[^.a-zA-Z])(android\.[a-z.]+\.Flags)\b/\1com.android.internal.hidden_from_bootclasspath.\2/g' "$1" \
        > "$OUT/src/${1##*/}"
    echo "$OUT/src/${1##*/}"
}
logd_interface() { # the Binder interface of the patched logd, as the build makes it, in $src
    "$TREE/prebuilts/build-tools/linux-x86/bin/aidl" --lang=java -I "$LOGD/binder" -o "$OUT/aidl" \
        "$LOGD/binder/android/os/ILogd.aidl"
    src=("$OUT/aidl/android/os/ILogd.java")
}

# The Mockito of the build runs on a device only, so its sources are compiled for the host.
find "$TREE/external/mockito/src/main/java" -name '*.java' > "$OUT/mockito.files"
javac -nowarn -proc:none -d "$OUT/mockito" -cp "$LIBS" @"$OUT/mockito.files" > "$OUT/mockito.log" 2>&1
cp -r "$TREE/external/mockito/subprojects/inline/src/main/resources/." "$OUT/mockito/"
inject=$OUT/mockito/org/mockito/internal/creation/bytebuddy/inject
mv "$inject/MockMethodDispatcher.class" "$inject/MockMethodDispatcher.raw"

ln -s "$ANDROID" "$OUT/sdk/android-all-current-robolectric-r0.jar"
KTEST=() # tests in Kotlin, which are compiled after the Java sources
case $PART in
stop | log | service)
    am=services/core/java/com/android/server/am
    tests=$FWB/services/tests/servicestests/src/com/android/server/am
    COMPILE=$LIBS:$SERVICES:$ANDROID
    RUN=$COMPILE
    logd_interface
    src+=("$FWB/$am/UserController.java")
    [ ! -e "$FWB/$am/SystemLogs.java" ] || src+=("$FWB/$am/SystemLogs.java")
    # What the start gate of an app slot asks (AP-REV-36), where the repository has it.
    slots=$FWB/services/core/java/com/android/server/appprofiles/AppProfilesInternal.java
    [ ! -e "$slots" ] || src+=("$slots")
    case $PART in stop) CLASS=UserControllerTest ;; log) CLASS=SystemLogsTest ;; service) CLASS=SpaceLogServiceTest ;; esac
    [ "$PART" != service ] || tests=$T
    src+=("$tests/$CLASS.java")
    CLASS=com.android.server.am.$CLASS
    ;;
removed)
    COMPILE=$LIBS:$SERVICES:$ANDROID
    RUN=$COMPILE
    server=$FWB/services/core/java/com/android/server
    logd_interface
    src+=("$server/pm/UserManagerService.java" "$server/am/SystemLogs.java" "$T/RemovedSpaceLogTest.java"
        "$T/../../../test-support/StateWalk.java")
    # What 0112 to 0115 add for the removal, where the repository has it.
    for f in DropBoxManagerInternal criticalevents/CriticalEventLog os/NativeTombstoneManager am/StackTracesDumpHelper; do
        [ ! -e "$server/$f.java" ] || src+=("$server/$f.java")
    done
    CLASS=com.android.server.pm.RemovedSpaceLogTest
    ;;
panel | recent | dialog | dialog-v2 | dialog-walk)
    core=$SYSUI/SystemUI-core/android_common
    deps=$(tr ' ' '\n' < "$core/kotlinc/classpath.rsp" | grep . | grep -v 'mockito\|/junit' | sed "s#^#$TREE/#" | paste -sd:)
    own=$LIBS:$core/kotlin/SystemUI-core.jar:$core/javac/SystemUI-core.jar:$ANDROID
    COMPILE=$own:$deps
    # Some libraries that the app is compiled with are headers only; the whole app has their code.
    RUN=$own:$SYSUI/SystemUI/android_common/withres/SystemUI.jar:$deps
    tests=$FWB/packages/SystemUI/multivalentTests/src/com/android/systemui
    src=("$T"/on-host/{com/android/systemui/SysuiTestCase,androidx/test/ext/junit/runners/AndroidJUnit4}.java)
    if [ "$PART" = panel ]; then
        kotlin "$FWB/packages/SystemUI/src/com/android/systemui/qs/FgsManagerController.kt"
        fakes=$TREE/frameworks/base/packages/SystemUI/tests/utils/src/com/android/systemui/util
        src+=("$tests/qs/FgsManagerControllerTest.java"
            "$fakes"/{DeviceConfigProxyFake,concurrency/FakeExecutor,time/FakeSystemClock}.java)
        CLASS=com.android.systemui.qs.FgsManagerControllerTest
    elif [[ $PART = dialog* ]]; then
        version=
        [ "$PART" != dialog-v2 ] || version=V2
        kotlin "$FWB"/packages/SystemUI/src/com/android/systemui/privacy/PrivacyDialogController{,V2}.kt
        fakes=$TREE/frameworks/base/packages/SystemUI/tests/utils/src/com/android/systemui/util
        src+=("$fakes"/{concurrency/FakeExecutor,time/FakeSystemClock}.java)
        CLASS=com.android.systemui.privacy.PrivacyDialogController${version}Test
        KTEST=("$fakes/mockito/KotlinMockitoHelpers.kt" "$tests/privacy/PrivacyDialogController${version}Test.kt")
        if [ "$PART" = dialog-walk ]; then
            src+=("$T/../../../test-support/StateWalk.java")
            CLASS=com.android.systemui.privacy.PrivacyDialogWalkTest
            KTEST=("$fakes/mockito/KotlinMockitoHelpers.kt" "$T/PrivacyDialogWalkTest.kt")
        fi
        own=$I/external/mockito-kotlin/mockito-kotlin2/android_common/kotlin/mockito-kotlin2.jar
        COMPILE=$COMPILE:$own
        RUN=$RUN:$own
    else
        src+=("$FWB/core/java/android/permission/PermissionUsageHelper.java")
        CLASS=com.android.systemui.privacy.PermissionUsageHelperTest
        KTEST=("$tests/privacy/PermissionUsageHelperTest.kt")
    fi
    ;;
*)
    echo "unknown part: $PART"
    exit 2
    ;;
esac
to=("$T/on-host/HostTests.java")
for f in "${src[@]}"; do
    to+=("$(moved "$f")")
done
compile javac "$OUT/classes:$COMPILE" "${to[@]}"
for f in "${KTEST[@]}"; do
    kotlin "$(moved "$f")"
done
if [[ $PART != panel && $PART != dialog* ]]; then
    # Robolectric takes a class that its Android jar has from there, so the patched ones go into a copy of that jar.
    jar=$OUT/sdk/android-all-current-robolectric-r0.jar
    rm "$jar"
    cp "$ANDROID" "$jar"
    chmod u+w "$jar"
    mkdir "$OUT/services"
    [ "$PART" = recent ] || (cd "$OUT/services" && unzip -qo "$SERVICES" 'com/android/server/*' && zip -qr "$jar" com)
    (cd "$OUT/classes" && find . \( -path './com/android/server/*' -o -path './android/*' \) -name '*.class' ! -name '*Test*' \
        | sed 's#^\./##' | zip -q "$jar" -@)
fi
printf 'sdk=37\nmanifest=--none\napplication=android.app.Application\n' > "$OUT/classes/robolectric.properties"
printf -- '-cp\n%s\n' "$OUT/classes:$RUN" > "$OUT/run.args"
opens=()
for p in java.lang java.util java.io java.net java.security java.text jdk.internal.access java.nio sun.nio.ch java.lang.reflect; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
code=0
java -Xmx2g "${opens[@]}" -XX:+EnableDynamicAgentLoading -Djava.io.tmpdir="$OUT" -Drobolectric.offline=true \
    -Drobolectric.dependency.dir="$OUT/sdk" @"$OUT/run.args" HostTests "$CLASS" "$@" > out.txt 2> err.txt || code=$?
grep -E '^(FAILED|BROKEN|NEVER|STALE|StateWalk)|^[A-Za-z0-9]+Test: ' out.txt || { cat out.txt; tail -25 err.txt; }
[ -z "${VERBOSE:-}" ] || cat err.txt
exit $code
