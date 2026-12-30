#!/bin/bash
# Runs the real DeviceUnlockedInteractor, AuthorizedSwitchExit and the lock requests of DeviceEntryInteractor in random
# orders (UnlockOrderWalk.kt), on the real coroutines with a main thread that the test steps. The classes around them are
# stubs, written below; the lock requests are cut out of the source of DeviceEntryInteractor, whose other 800 lines are
# the scenes.
# Usage: run-unlock-order.sh <frameworks/base with the patches> [<number of walks>]
# It needs the Kotlin compiler of an AOSP tree: AOSP_TREE, by default ~/aosp/platform-primary. A file that the first
# argument does not hold is read in SOURCES, a frameworks/base of the same release, by default that of the tree.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
FB=$(cd "$1" && pwd)
TREE=${AOSP_TREE:-$HOME/aosp/platform-primary}
KOTLINC=$TREE/external/kotlinc
LIBS=$KOTLINC/lib/kotlin-stdlib.jar:$KOTLINC/lib/kotlinx-coroutines-core-jvm.jar
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir "$OUT/kt" "$OUT/classes"

src() {
    local f=packages/SystemUI/$1
    if [ -f "$FB/$f" ]; then echo "$FB/$f"; else ls "${SOURCES:-$TREE/frameworks/base}/$f"; fi
}
UI=src/com/android/systemui
real=()
for f in $UI/deviceentry/domain/interactor/DeviceUnlockedInteractor.kt \
    $UI/keyguard/domain/interactor/BiometricUnlockInteractor.kt \
    $UI/deviceentry/shared/model/{DeviceUnlockSource,DeviceUnlockStatus,DeviceEntryRestrictionReason}.kt \
    $UI/keyguard/shared/model/{AuthenticationFlags,BiometricUnlockSource,BiometricUnlockModel,LockAfterDelayTimerState}.kt \
    $UI/authentication/shared/model/{UserAuthResult,AuthenticationMethodModel}.kt \
    utils/$UI/utils/coroutines/flow/LatestConflated.kt pods/lifecycle/src/api/ExclusiveActivatable.kt; do
    real+=("$(src "$f")")
done

# java <package> <class> <source after the package line>
java() {
    local dir=$OUT/java/${1//.//}
    mkdir -p "$dir"
    echo "package $1; $3" > "$dir/$2.java"
}
# kt <package> <file> <source after the package line>
kt() { printf 'package %s\n%s\n' "$1" "$3" > "$OUT/kt/$1.$2.kt"; }

java javax.inject Inject 'public @interface Inject {}'
java dagger Lazy 'public interface Lazy<T> { T get(); }'
java android.annotation Nullable 'public @interface Nullable {}'
java android.annotation WorkerThread 'public @interface WorkerThread {}'
java androidx.annotation VisibleForTesting 'public @interface VisibleForTesting {}'
java com.android.systemui.dagger SysUISingleton 'public @interface SysUISingleton {}'
java com.android.systemui.dagger.qualifiers Application 'public @interface Application {}'
java com.android.systemui.scene.domain SceneFrameworkTableLog 'public @interface SceneFrameworkTableLog {}'
java android.util Log 'public final class Log { public static int d(String t, String m) { return 0; }
    public static int i(String t, String m) { return 0; } public static int w(String t, String m) { return 0; }
    public static int w(String t, String m, Throwable e) { return 0; } }'
java android.os Build 'public final class Build { public static final boolean IS_DEBUGGABLE = false; }'
java android.os SystemClock 'public final class SystemClock {
    public static java.util.function.LongSupplier sNow; public static long uptimeMillis() { return sNow.getAsLong(); }
    /** One further at each question, so that a check never begins in the millisecond of an older switch. */
    public static long sElapsed; public static long elapsedRealtime() { return ++sElapsed; } }'
java android.os UserHandle 'public final class UserHandle { public static final int USER_NULL = -10000, USER_SYSTEM = 0; }'
java android.os UserManager 'public interface UserManager { String USER_TYPE_FULL_OBLIVIOS_DECOY = "decoy";
    java.util.List<android.content.pm.UserInfo> getUsers(); }'
java android.content.pm UserInfo 'public final class UserInfo { public final int id; public final String userType;
    public UserInfo(int id, String userType) { this.id = id; this.userType = userType; } }'
java android.content Context 'public interface Context { <T> T getSystemService(Class<T> c); }'
java android.security Flags 'public final class Flags { public static boolean secureLockDevice() { return true; } }'
java android.hardware.biometrics BiometricSourceType 'public enum BiometricSourceType { FINGERPRINT, FACE, IRIS }'
java com.android.systemui Flags 'public final class Flags {
    public static boolean strongAuthRequiredAfterSignOutMessageFix() { return false; }
    public static boolean wakefulnessEventsSharedFlow() { return false; }
    public static boolean playKeyguardSoundsInFlexiglass() { return false; } }'
java com.android.internal.widget LockPatternUtils 'public abstract class LockPatternUtils {
    public static class StrongAuthTracker { public static final int STRONG_AUTH_REQUIRED_AFTER_BOOT = 1,
        STRONG_AUTH_REQUIRED_AFTER_DPM_LOCK_NOW = 2, SOME_AUTH_REQUIRED_AFTER_USER_REQUEST = 4,
        STRONG_AUTH_REQUIRED_AFTER_LOCKOUT = 8, STRONG_AUTH_REQUIRED_AFTER_TIMEOUT = 16,
        STRONG_AUTH_REQUIRED_AFTER_USER_LOCKDOWN = 32, STRONG_AUTH_REQUIRED_FOR_UNATTENDED_UPDATE = 64,
        STRONG_AUTH_REQUIRED_AFTER_NON_STRONG_BIOMETRICS_TIMEOUT = 128,
        SOME_AUTH_REQUIRED_AFTER_TRUSTAGENT_EXPIRED = 256, SOME_AUTH_REQUIRED_AFTER_ADAPTIVE_AUTH_REQUEST = 512,
        PRIMARY_AUTH_REQUIRED_FOR_SECURE_LOCK_DEVICE = 1024,
        STRONG_BIOMETRIC_AUTH_REQUIRED_FOR_SECURE_LOCK_DEVICE = 2048,
        SOME_AUTH_REQUIRED_AFTER_WATCH_DISCONNECTED = 4096; }
    public static final int SWITCH_NOT_AUTHORIZED = 0, SWITCH_GRANTED = 1, SWITCH_REFUSED = 2;
    public abstract int consumeDecoySwitchAuthorizationForBouncerSkip(int userId, long checkStartedAtMillis);
    /** The question as it was before REB-127, so that the code of then can be run as well. */
    public boolean consumeDecoySwitchAuthorizationForBouncerSkip(int userId) {
        return consumeDecoySwitchAuthorizationForBouncerSkip(userId, 0) == SWITCH_GRANTED; }
    public abstract boolean consumeDecoySwitchAuthorizationForActiveDismiss(int userId);
    public int getStrongAuthForUser(int userId) { return 0; }
    public void dropDecoySwitchAuthorizations(long lockedAtMillis) {}
    public void userPresent(int userId) {} }'
java com.android.systemui.statusbar.phone BiometricUnlockController 'public final class BiometricUnlockController {
    public @interface WakeAndUnlockMode {}
    public static final int MODE_NONE = 0, MODE_WAKE_AND_DISMISS = 1, MODE_WAKE_AND_DISMISS_PULSING = 2,
        MODE_SHOW_BOUNCER = 3, MODE_ONLY_WAKE = 4, MODE_DISMISS = 5, MODE_WAKE_AND_DISMISS_FROM_DREAM = 6,
        MODE_DISMISS_BOUNCER = 7, MODE_NONE_UNLOCKED = 8, MODE_ONLY_WAKE_UNLOCKED = 9; }'

S=com.android.systemui
F='import kotlinx.coroutines.flow.*'
kt $S CoreStartable 'interface CoreStartable { fun start() }'
kt $S.lifecycle Activatable 'interface Activatable { suspend fun activate(): Nothing }'
kt $S.scene.shared.flag Flag 'object SceneContainerFlag { @JvmStatic val isEnabled: Boolean get() = true }'
kt $S.log.table Log "$F
interface TableLogBuffer
interface TableRowLogger { fun logChange(columnName: String, value: String?) }
interface Diffable<T> { fun logDiffs(prevVal: T, row: TableRowLogger) }
fun Flow<Boolean>.logDiffsForTable(tableLogBuffer: TableLogBuffer, columnName: String, initialValue: Boolean) = this"
kt $S.flags Flags 'interface SystemPropertiesHelper { fun get(name: String): String }'
kt $S.shared.settings.data.repository Settings 'interface SecureSettingsRepository'
kt $S.securelockdevice.domain.interactor Secure "$F
interface SecureLockDeviceInteractor { val isSecureLockDeviceEnabled: StateFlow<Boolean>
    val isFullyUnlockedAndReadyToDismiss: Flow<Boolean> }"
kt $S.authentication.domain.interactor Authentication "$F
import $S.authentication.shared.model.*
interface AuthenticationInteractor { val onAuthenticationResult: Flow<UserAuthResult>
    val authenticationMethod: StateFlow<AuthenticationMethodModel> }"
kt $S.deviceentry.data.repository Entry "$F
import $S.deviceentry.shared.model.*
class DeviceEntryRepository { val deviceUnlockStatus = MutableStateFlow(DeviceUnlockStatus(false, null)) }"
kt $S.deviceentry.domain.interactor Interactors "$F
import $S.deviceentry.shared.model.*
import $S.keyguard.shared.model.AuthenticationFlags
interface DeviceEntryFaceAuthInteractor { val isLockedOut: StateFlow<Boolean>
    fun isFaceAuthStrong(): Boolean }
interface DeviceEntryFingerprintAuthInteractor { val isLockedOut: StateFlow<Boolean> }
interface DeviceEntryBiometricSettingsInteractor { val isFaceAuthEnrolledAndEnabled: StateFlow<Boolean>
    val isFingerprintAuthEnrolledAndEnabled: StateFlow<Boolean>
    val authenticationFlags: StateFlow<AuthenticationFlags>
    val isNonStrongBiometricExplicitlyDisallowed: StateFlow<Boolean> }
interface BiometricSecondFactorInteractor { fun isEnabled(): Boolean
    val unlockRequests: Flow<Unit>
    suspend fun onDeviceUnlockStatusChanged(status: DeviceUnlockStatus) }"
kt $S.keyguard.data.repository Keyguard "$F
import $S.keyguard.shared.model.*
class KeyguardRepository {
    val biometricUnlockState = MutableStateFlow(BiometricUnlockModel(BiometricUnlockMode.NONE, null, 0))
    fun setBiometricUnlockState(m: BiometricUnlockMode, s: BiometricUnlockSource?, u: Int, p: Boolean) {
        biometricUnlockState.value = BiometricUnlockModel(m, s, u, p) } }"
kt $S.keyguard.domain.interactor Interactors "$F
import $S.keyguard.shared.model.LockAfterDelayTimerState
interface KeyguardInteractor
interface KeyguardSoundInteractor { fun playLockSound() }
interface KeyguardEnabledInteractor { val isKeyguardEnabled: StateFlow<Boolean>
    suspend fun isKeyguardEnabledRightNow(): Boolean }
interface TrustInteractor { val isEnrolledAndEnabled: StateFlow<Boolean>
    val isTrustAgentCurrentlyAllowed: StateFlow<Boolean>
    val isTrusted: StateFlow<Boolean> }
interface LockAfterDelayInteractor { val lockAfterDelayState: StateFlow<LockAfterDelayTimerState>
    fun determineLockActionOnSleep(reason: Int, gesture: Boolean, fromEntered: Boolean): LockActionOnSleep
    data class LockActionOnSleep(val type: LockType, val reason: String)
    enum class LockType { LOCK_IMMEDIATELY, LOCK_AFTER_DELAY, DO_NOT_LOCK } }"
kt $S.power.domain.interactor Power "$F
data class WakefulnessModel(val asleep: Boolean) { val lastSleepReason = 0
    val powerButtonLaunchGestureTriggered = false
    fun isAsleep() = asleep
    fun asleepFromPreviouslyEnteredDevice() = false }
interface PowerInteractor { val detailedWakefulness: StateFlow<WakefulnessModel>
    val detailedWakefulnessEvents: Flow<WakefulnessModel> }"
kt $S.user.data.repository User 'interface UserSwitcherRepository { val isUserSwitchingMustGoThroughLoginScreen: Boolean }'
kt $S.user.domain.interactor User "$F
interface SelectedUserInteractor { fun getSelectedUserId(): Int
    val isUserSwitching: StateFlow<Boolean> }"
kt $S.scene.domain.interactor Scenes "$F
class SceneKey
object Scenes { val Gone = SceneKey(); val Lockscreen = SceneKey() }
object SceneFamilies { val Home = SceneKey() }
interface LegacySceneInteractor { fun resolveSceneFamilyOrNull(s: SceneKey): StateFlow<SceneKey>?
    fun changeScene(toScene: SceneKey, loggingReason: String) }
interface SceneBackInteractor { fun addLockscreenToBackStack(reason: String) }"

{
    echo "package $S.deviceentry.domain.interactor
import $S.authentication.domain.interactor.AuthenticationInteractor
import $S.keyguard.domain.interactor.KeyguardEnabledInteractor
import $S.scene.domain.interactor.*
import dagger.Lazy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
class DeviceEntryInteractor(private val applicationScope: CoroutineScope, val isDeviceEntered: StateFlow<Boolean>,
    private val authenticationInteractor: Lazy<AuthenticationInteractor>,
    private val sceneInteractor: Lazy<LegacySceneInteractor>, private val sceneBackInteractor: Lazy<SceneBackInteractor>,
    private val deviceUnlockedInteractor: Lazy<DeviceUnlockedInteractor>,
    private val keyguardEnabledInteractor: Lazy<KeyguardEnabledInteractor>) {"
    awk '/^    fun isAuthenticationRequired/ { on = 1 } on { print } /^    fun onKeyguardServiceRestored/ { last = 1 }
        last && /^    }/ { exit }' "$(src $UI/deviceentry/domain/interactor/DeviceEntryInteractor.kt)"
    echo "}"
} > "$OUT/kt/DeviceEntryInteractor.kt"
grep -q 'fun onKeyguardServiceRestored' "$OUT/kt/DeviceEntryInteractor.kt"

mapfile -t java < <(find "$OUT/java" -name '*.java')
java+=("$(src $UI/keyguard/AuthorizedSwitchExit.java)" "$T/../../../test-support/StateWalk.java")
"$KOTLINC/bin/kotlinc" -nowarn -jvm-target 17 -no-stdlib -no-reflect -classpath "$LIBS" -d "$OUT/classes" \
    "${real[@]}" "$OUT"/kt/*.kt "${java[@]}" "$T/UnlockOrderWalk.kt"
javac --release 17 -nowarn -d "$OUT/classes" -cp "$OUT/classes:$LIBS" "${java[@]}"
command java -ea -cp "$OUT/classes:$LIBS" org.oblivios.test.UnlockOrderWalkKt "${@:2}"
