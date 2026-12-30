#!/bin/bash
# Runs the app lists, the app count, App Info and its menus of Settings on the host, on a phone that the test makes up (Robolectric).
# Usage: run.sh <packages/apps/Settings with the patches> <frameworks/base with the patches> [name of the tests, a regular expression]
# It needs the build output of an emulator tree: AOSP_TREE, by default ~/aosp/platform-primary.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
APP=$(cd "$1" && pwd)/src/com/android/settings
LIB=$(cd "$2" && pwd)/packages/SettingsLib
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
I=$TREE/out-emulator/soong/.intermediates
SETTINGS=$I/packages/apps/Settings/Settings/android_common/withres/Settings.jar
ANDROID=$I/external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar
ROBOLECTRIC=$I/external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar
OBJENESIS=$I/external/objenesis/objenesis/android_common/javac/objenesis.jar
COMPOSE=$TREE/external/kotlinc/lib/compose-compiler-plugin.jar
for f in "$SETTINGS" "$ANDROID" "$ROBOLECTRIC" "$OBJENESIS" "$COMPOSE"; do
    [ -e "$f" ] || { echo "no build output at $f"; exit 2; }
done
# Without the name of a test: first every place that asks for profiles, against the list of decisions.
[ $# -gt 2 ] || python3 "$T/profile_sites.py" "$TREE" "$1" "$2"
# For mutate.py: KEEP=<empty directory> leaves the classes there, and BUILT=<that directory> compiles only the sources that differ.
OUT=${KEEP:-$(mktemp -d)}
[ -n "${KEEP:-}" ] || trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/patched" "$OUT/sdk" "$OUT/src"
ln -s "$ANDROID" "$OUT/sdk/android-all-current-robolectric-r0.jar"
CP=${BUILT:+$BUILT/classes:$BUILT/patched:}$ROBOLECTRIC:$OBJENESIS:$SETTINGS:$ANDROID
failed() {
    grep -A2 'error:' "$1" | head -40
    echo "AppsOfHiddenUsersTest: does not compile"
    exit 1
}

# The build moves the flags to another package (jarjar), and so does this. A class that the sources do not have is that of the build.
java=() kotlin=()
for f in "$APP"/{Utils.java,applications/{AppCounter.java,appinfo/AppInfoDashboardFragment.java,intentpicker/AppLaunchApiScreen.kt}} \
    "$APP"/{applications/appinfo/AppButtonsPreferenceController.java,network/VpnPreferenceController.java} \
    "$APP"/{applications/RunningState.java,deviceinfo/StorageWizardMoveConfirm.java,deviceinfo/StorageWizardMigrateConfirm.java} \
    "$APP"/wifi/{WifiUtils.java,WifiEntryPreference.java,WifiConfigController2.java,details2/WifiDetailPreferenceController2.java} \
    "$APP"/{MainClear.java,TrustedCredentialsFragment.java,accounts/AccountPreferenceController.java,users/AutoSync{,Personal}DataPreferenceController.java} \
    "$APP"/{datausage/lib/AppDataUsageRepository.kt,applications/{ProcStatsData.java,appops/AppOpsState.java}} \
    "$APP"/{fuelgauge/batterytip/BatteryTipUtils.java,nfc/PaymentBackend.java,dashboard/profileselector/UserAdapter.java} \
    "$APP"/{language/OnDeviceRecognition,privacy/EnableContentCaptureWithServiceSettings,development/MockLocationApp}PreferenceController.java \
    "$APP"/notification/{{Bundle,Summarization}ManageApps,modes/ZenModePrioritySenders}PreferenceController.java \
    "$APP"/{SettingsApplication.java,privatespace/PrivateSpacePages.java,notification/history/NotificationStation.java} \
    "$APP"/notification/app/NotificationSettings.java \
    "$APP"/spa/app/appinfo/{PackageInfoPresenter.kt,AppInfoSettingsMoreOptions.kt} \
    "$LIB"/src/com/android/settingslib/{RestrictedLockUtilsInternal.java,applications/{ApplicationsState.java,HiddenUsers.java}} \
    "$LIB"/SpaPrivileged/src/com/android/settingslib/spaprivileged/model/app/AppListRepository.kt \
    "$LIB"/../../core/java/android/content/pm/DecoyWorld.java; do
    [ -e "$f" ] || continue
    to=$OUT/src/${f##*/}
    # The Java of the host has no Inet4Address.ANY.
    sed -E -e 's/(^|[^.a-zA-Z])(android\.[a-z.]+\.Flags)\b/\1com.android.internal.hidden_from_bootclasspath.\2/g' \
        -e 's/\bInet4Address\.ANY\b/android.net.InetAddresses.parseNumericAddress("0.0.0.0")/' "$f" > "$to"
    [ -z "${BUILT:-}" ] || ! cmp -s "$to" "$BUILT/src/${f##*/}" || continue
    case $f in *.java) java+=("$to") ;; *) kotlin+=("$to") ;; esac
done
if [ ${#java[@]} -gt 0 ]; then
    javac -nowarn -proc:none -d "$OUT/patched" -cp "$CP" "${java[@]}" > "$OUT/javac.log" 2>&1 || failed "$OUT/javac.log"
fi
[ -n "${BUILT:-}" ] || kotlin+=("$T"/{{Apps,Pages}OfHiddenUsers,PagesAfterTheLock}Test.kt)
if [ ${#kotlin[@]} -gt 0 ]; then
    "$TREE/external/kotlinc/bin/kotlinc" -J-Xmx2g -nowarn -jvm-target 21 -no-stdlib -no-reflect -Xplugin="$COMPOSE" \
        ${BUILT:+-Xfriend-paths="$BUILT/classes"} -classpath "$OUT/patched:$CP" -d "$OUT/classes" "${kotlin[@]}" > "$OUT/kotlinc.log" 2>&1 \
        || failed "$OUT/kotlinc.log"
fi

opens=()
for p in java.lang java.util java.io java.net java.security java.text jdk.internal.access java.nio sun.nio.ch; do
    opens+=("--add-opens=java.base/$p=ALL-UNNAMED")
done
cd "$OUT"
code=0
java -Xmx2g "${opens[@]}" -Djava.io.tmpdir="$OUT" -Drobolectric.offline=true -Drobolectric.dependency.dir="$OUT/sdk" \
    -cp "$OUT/classes:$OUT/patched:$CP" com.android.settings.AppsOfHiddenUsersTestKt "${3:-.*}" > "$OUT/out.txt" 2> "$OUT/err.txt" || code=$?
grep -E '^(FAILED|    at |AppsOfHiddenUsersTest)' "$OUT/out.txt" || { cat "$OUT/out.txt"; tail -25 "$OUT/err.txt"; }
exit $code
