#!/bin/bash
# Runs the real WindowManagerLockscreenVisibilityManager in random orders (LockscreenVisibilityWalk.kt): the main thread,
# the background thread and the Binder threads of SystemUI cross each other at each call that the class makes. The classes
# around it are stubs, written below.
# Usage: run-lockscreen-visibility.sh <frameworks/base with the patches> [<number of walks>]
# It needs the Kotlin compiler of an AOSP tree: AOSP_TREE, by default ~/aosp/platform-primary.
set -euo pipefail
T=$(cd "$(dirname "$0")" && pwd)
UI=$(cd "$1" && pwd)/packages/SystemUI/src/com/android/systemui
KOTLINC=${AOSP_TREE:-$HOME/aosp/platform-primary}/external/kotlinc
LIBS=$KOTLINC/lib/kotlin-stdlib.jar:$KOTLINC/lib/kotlinx-coroutines-core-jvm.jar
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
mkdir "$OUT/stub" "$OUT/classes"

# stub <package> <file> <source after the package line>
stub() { echo "package $1; $3" > "$OUT/stub/$1.$2"; }
stub javax.inject Inject.java 'public @interface Inject {}'
stub dagger Lazy.java 'public interface Lazy<T> { T get(); }'
stub com.android.systemui.dagger SysUISingleton.java 'public @interface SysUISingleton {}'
stub com.android.systemui.dagger.qualifiers Main.java 'public @interface Main {}'
stub com.android.systemui.dagger.qualifiers UiBackground.java 'public @interface UiBackground {}'
stub android.util Log.java 'public final class Log { public static int d(String t, String m) { return 0; }
    public static int e(String t, String m, Throwable e) { return 0; } }'
stub android.os RemoteException.java 'public class RemoteException extends Exception {}'
stub android.app IActivityTaskManager.java 'public interface IActivityTaskManager {
    void keyguardGoingAway(int flags) throws android.os.RemoteException;
    void setLockScreenShown(boolean showing, boolean aod) throws android.os.RemoteException; }'
stub android.app.trust TrustManager.java 'public interface TrustManager { void reportKeyguardShowingChanged(); }'
stub com.android.internal.widget LockPatternUtils.java 'public interface LockPatternUtils { boolean isSecure(int userId); }'
stub com.android.systemui Flags.java 'public final class Flags {
    public static boolean moveKeyguardGoingAway() { return true; }
    public static boolean endGoingAwayTransitionOnLockscreenShown() { return true; } }'
stub com.android.window.flags Flags.java 'public final class Flags {
    public static boolean ensureKeyguardDoesTransitionStartingBugFix() { return false; } }'
stub com.android.systemui.scene.shared.flag SceneContainerFlag.kt 'object SceneContainerFlag { val isEnabled = true }'
stub com.android.systemui.deviceentry.domain.interactor DeviceEntryInteractor.kt 'interface DeviceEntryInteractor {
    val isDeviceEntered: kotlinx.coroutines.flow.StateFlow<Boolean>
    fun attemptDeviceEntry(loggingReason: String) }'
stub com.android.systemui.keyguard.domain.interactor KeyguardDismissTransitionInteractor.kt 'interface KeyguardDismissTransitionInteractor {
    fun startDismissKeyguardTransition(reason: String, onAlreadyGone: (() -> Unit)? = null) }'
stub com.android.systemui.keyguard.domain.interactor KeyguardShowWhileAwakeInteractor.kt 'interface KeyguardShowWhileAwakeInteractor {
    fun onSwitchedToSecureUserWhileKeyguardGoingAway() }'
stub com.android.systemui.keyguard.ui.binder KeyguardSurfaceBehindParamsApplier.kt 'interface KeyguardSurfaceBehindParamsApplier {
    fun applyParamsToSurface(surface: com.android.wm.shell.shared.compat.AnimatedSurface)
    fun notifySurfaceReleased() }'
stub com.android.systemui.statusbar NotificationShadeWindowController.java 'public interface NotificationShadeWindowController {
    void setKeyguardGoingAway(boolean goingAway); }'
stub com.android.systemui.statusbar.policy KeyguardStateController.java 'public interface KeyguardStateController {
    void notifyKeyguardGoingAway(boolean goingAway); }'
stub com.android.systemui.user.domain.interactor SelectedUserInteractor.kt 'interface SelectedUserInteractor { fun getSelectedUserId(): Int }'
stub com.android.wm.shell.keyguard KeyguardTransitions.java 'public interface KeyguardTransitions {
    void startKeyguardTransition(boolean keyguard, boolean aod); }'
stub com.android.systemui.keyguard Exit.kt 'object AuthorizedSwitchExit {
    @JvmField var from = -1; @JvmField var to = -1
    fun isActive() = to != -1
    fun isSameExit(requested: Int, current: Int) = requested == current || (isActive() && from == requested && to == current) }
object AuthorizedSwitchStage { @JvmField var covering = false; fun revealShown() {}; fun isCovering() = covering }
object KeyguardViewMediator { const val KEYGUARD_GOING_AWAY_FLAG_DECOY_STAGE_COVERS = 32 }'
stub com.android.wm.shell.shared.compat AnimatedSurface.java 'public final class AnimatedSurface {
    public final int transition; public AnimatedSurface(int transition) { this.transition = transition; } }'
# As SurfaceTransition.Params: without a callback there is nothing to finish.
stub com.android.wm.shell.shared.compat SurfaceTransition.java 'public final class SurfaceTransition {
    public static final class Params {
        public final long startTime, fadeoutDuration; private final AnimatedSurface[] mApps; private final Runnable mFinished;
        public Params(AnimatedSurface[] apps, Runnable finished) {
            startTime = fadeoutDuration = 0; mApps = apps; mFinished = finished; }
        public static Params create(long s, long f, Object token, Object info, Object transaction, Object callback) {
            if (callback != null) throw new AssertionError(); return new Params(null, null); }
        public AnimatedSurface[] getApps() { return mApps; }
        public Object getStartTransaction() { return this; }
        public boolean hasFinishedCallback() { return mFinished != null; }
        public void invokeCallback() { invokeCallback(null); }
        public void invokeCallback(Object transaction) { if (mFinished != null) mFinished.run(); } } }'

# A file per class for javac, which reads the name.
for f in "$OUT"/stub/*.java; do
    n=$(basename "$f" .java); d=$OUT/java/${n//./\/}
    mkdir -p "$(dirname "$d")"; mv "$f" "$d.java"
done
mapfile -t java < <(find "$OUT/java" -name '*.java'; echo "$T/../../../test-support/StateWalk.java")
"$KOTLINC/bin/kotlinc" -nowarn -jvm-target 17 -no-stdlib -no-reflect -classpath "$LIBS" -d "$OUT/classes" \
    "$UI/keyguard/WindowManagerLockscreenVisibilityManager.kt" "$OUT"/stub/*.kt "${java[@]}" "$T/LockscreenVisibilityWalk.kt"
javac --release 17 -nowarn -d "$OUT/classes" -cp "$OUT/classes:$LIBS" "${java[@]}"
java -ea -cp "$OUT/classes:$LIBS" org.oblivios.test.LockscreenVisibilityWalkKt "${@:2}"
