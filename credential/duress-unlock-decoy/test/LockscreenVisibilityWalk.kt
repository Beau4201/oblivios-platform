// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test

import android.app.IActivityTaskManager
import android.app.trust.TrustManager
import com.android.internal.widget.LockPatternUtils
import com.android.systemui.deviceentry.domain.interactor.DeviceEntryInteractor
import com.android.systemui.keyguard.AuthorizedSwitchExit
import com.android.systemui.keyguard.AuthorizedSwitchStage
import com.android.systemui.keyguard.WindowManagerLockscreenVisibilityManager
import com.android.systemui.keyguard.domain.interactor.KeyguardDismissTransitionInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardShowWhileAwakeInteractor
import com.android.systemui.keyguard.ui.binder.KeyguardSurfaceBehindParamsApplier
import com.android.systemui.statusbar.NotificationShadeWindowController
import com.android.systemui.statusbar.policy.KeyguardStateController
import com.android.systemui.user.domain.interactor.SelectedUserInteractor
import com.android.wm.shell.keyguard.KeyguardTransitions
import com.android.wm.shell.shared.compat.AnimatedSurface
import com.android.wm.shell.shared.compat.SurfaceTransition
import java.util.ArrayDeque
import java.util.concurrent.Executor
import kotlin.system.exitProcess
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Any order of exits, locks, user changes and transitions of the window manager on the real
 * WindowManagerLockscreenVisibilityManager (REB-54, REB-92, REB-114). The window manager is a model: it starts a transition
 * for an exit that it was asked for or by itself, on a Binder thread, and cancels it when the lock screen shows.
 *
 * Another thread crosses the class at a call that it makes: an event of the kind X_CROSSES is done inside the next such call.
 */
enum class VisibilityOp {
    SURFACE_VISIBLE, SURFACE_INVISIBLE, LOCKSCREEN_SHOWS, LOCKSCREEN_GONE, AOD_ON, AOD_OFF, EXIT_ANIMATED,
    MAIN, BACKGROUND, BINDER, WM_EXITS_BY_ITSELF, NEXT_EXIT_IS_EMPTY, ENTERED, NOT_ENTERED,
    USER_CHANGES, SWITCH_BEGINS, SWITCH_ENDS, STAGE_COVERS, SETTLE,
    MAIN_CROSSES, BACKGROUND_CROSSES, BINDER_CROSSES, EXIT_ANIMATED_CROSSES, LOCKSCREEN_SHOWS_CROSSES,
}

private enum class On { MAIN, BACKGROUND, BINDER }

private class Transition(val id: Int, val empty: Boolean) {
    var started = false
    var cancelled = false
    var finished = 0
}

private class Screen : StateWalk.World<VisibilityOp> {
    private val main = ArrayDeque<Runnable>()
    private val background = ArrayDeque<Runnable>()
    private val binder = ArrayDeque<Runnable>()
    private val running = ArrayDeque<On>()
    private val crossing = ArrayDeque<VisibilityOp>()

    private val transitions = mutableListOf<Transition>()
    private var nextIsEmpty = false
    private var selected = 0

    // The user whose exit it is: the one who is selected when it begins, asked by the thread that begins it.
    private var exitBegins: On? = null
    private var exitOf = 0
    private val entered = MutableStateFlow(false)

    // What was asked for last, and what the window manager was told last.
    private var askedShowing: Boolean? = null
    private var askedAod = false
    private var toldShowing: Boolean? = null
    private var toldAod = false
    private var wrong: String? = null

    /** Whether an exit was under way when the start that runs now began (REB-130). */
    private var startsDuringExit = false

    init {
        AuthorizedSwitchExit.from = -1
        AuthorizedSwitchExit.to = -1
        AuthorizedSwitchStage.covering = false
    }

    private val windowManager =
        object : IActivityTaskManager {
            override fun keyguardGoingAway(flags: Int) {
                call()
                if (toldShowing == true) exit()
            }

            override fun setLockScreenShown(showing: Boolean, aod: Boolean) {
                call()
                toldShowing = showing
                toldAod = aod
                if (showing) {
                    transitions.lastOrNull()?.takeIf { it.finished == 0 && !it.cancelled }?.let { t ->
                        t.cancelled = true
                        if (t.started) {
                            binder.add { manager.onKeyguardGoingAwayRemoteAnimationCancelled() }
                        }
                    }
                }
            }
        }

    /** The window manager starts a transition; one that it still had is over then. */
    private fun exit() {
        transitions.forEach { it.cancelled = true }
        val t = Transition(transitions.size, nextIsEmpty)
        nextIsEmpty = false
        transitions.add(t)
        binder.add {
            if (t.cancelled) return@add
            t.started = true
            val params =
                SurfaceTransition.Params(if (t.empty) null else arrayOf(AnimatedSurface(t.id))) {
                    call()
                    if (++t.finished > 1) wrong = "a transition is finished twice"
                }
            val outer = startsDuringExit
            startsDuringExit = manager.isKeyguardGoingAway
            val exit = manager.onKeyguardGoingAwayRemoteAnimationStart(params)
            startsDuringExit = outer
            if (exit === params && t.empty) {
                wrong = "the caller gets an exit without apps to finish"
            }
        }
    }

    private val manager: WindowManagerLockscreenVisibilityManager =
        WindowManagerLockscreenVisibilityManager(
            executor = Executor { main.add(it) },
            uiBgExecutor = Executor { background.add(it) },
            activityTaskManagerService = windowManager,
            keyguardStateController =
                KeyguardStateController {
                    call()
                    exitBegins = if (it) running.peek() else null
                },
            keyguardSurfaceBehindAnimator =
                object : KeyguardSurfaceBehindParamsApplier {
                    override fun applyParamsToSurface(surface: AnimatedSurface) {
                        if (transitions[surface.transition].finished > 0) {
                            wrong = "the surface of a finished transition is animated"
                        }
                        call()
                    }

                    override fun notifySurfaceReleased() = call()
                },
            keyguardDismissTransitionInteractor =
                object : KeyguardDismissTransitionInteractor {
                    override fun startDismissKeyguardTransition(reason: String, onAlreadyGone: (() -> Unit)?) =
                        throw AssertionError("the old lock screen")
                },
            keyguardTransitions = KeyguardTransitions { _, _ -> throw AssertionError("the shell path") },
            selectedUserInteractor =
                object : SelectedUserInteractor {
                    override fun getSelectedUserId(): Int {
                        call()
                        if (exitBegins != null && exitBegins == running.peek()) {
                            exitOf = selected
                            exitBegins = null
                        }
                        return selected
                    }
                },
            lockPatternUtils = LockPatternUtils { true },
            keyguardShowWhileAwakeInteractor =
                object : KeyguardShowWhileAwakeInteractor {
                    override fun onSwitchedToSecureUserWhileKeyguardGoingAway() {
                        if (AuthorizedSwitchExit.isActive() && AuthorizedSwitchExit.isSameExit(exitOf, selected)) {
                            wrong = "the user change of an authorized switch ends its exit"
                        }
                        call()
                    }
                },
            deviceEntryInteractor = {
                object : DeviceEntryInteractor {
                    override val isDeviceEntered = entered

                    override fun attemptDeviceEntry(loggingReason: String) {
                        // The same call for a user change names another reason.
                        if (startsDuringExit && loggingReason == "onKeyguardGoingAwayRemoteAnimationStart") {
                            wrong = "an exit that ends during its start asks for an entry"
                        }
                        call()
                    }
                }
            },
            trustManager = TrustManager { call() },
            notificationShadeWindowController = { NotificationShadeWindowController { call() } },
        )

    init {
        manager.onKeyguardServiceSystemReady()
    }

    private fun on(thread: On, work: () -> Unit): Boolean {
        // A Binder call can come beside another; the other two are one thread each.
        if (thread != On.BINDER && thread in running) return false
        running.push(thread)
        work()
        running.pop()
        return true
    }

    private fun next(thread: On, queue: ArrayDeque<Runnable>): Boolean =
        queue.isNotEmpty() && on(thread) { queue.poll().run() }

    /** The class calls out: here another thread can cross it. */
    private fun call() {
        val op = crossing.poll() ?: return
        if (!step(op)) crossing.push(op)
    }

    /** A crossing thread can be crossed itself. */
    private fun cross(op: VisibilityOp): Boolean = crossing.size < 3 && crossing.add(op)

    private fun showing(showing: Boolean): Boolean =
        on(On.MAIN) {
            askedShowing = showing
            manager.setLockscreenShowing(showing)
        }

    private fun drain() {
        while (next(On.MAIN, main) || next(On.BACKGROUND, background) || next(On.BINDER, binder)) {}
    }

    override fun step(op: VisibilityOp): Boolean =
        when (op) {
            VisibilityOp.MAIN_CROSSES -> cross(VisibilityOp.MAIN)
            VisibilityOp.BACKGROUND_CROSSES -> cross(VisibilityOp.BACKGROUND)
            VisibilityOp.BINDER_CROSSES -> cross(VisibilityOp.BINDER)
            VisibilityOp.EXIT_ANIMATED_CROSSES -> cross(VisibilityOp.EXIT_ANIMATED)
            VisibilityOp.LOCKSCREEN_SHOWS_CROSSES -> cross(VisibilityOp.LOCKSCREEN_SHOWS)
            VisibilityOp.SURFACE_VISIBLE -> on(On.MAIN) { manager.setSurfaceBehindVisibility(true) }
            VisibilityOp.SURFACE_INVISIBLE -> on(On.MAIN) { manager.setSurfaceBehindVisibility(false) }
            VisibilityOp.LOCKSCREEN_SHOWS -> showing(true)
            VisibilityOp.LOCKSCREEN_GONE -> showing(false)
            VisibilityOp.AOD_ON -> on(On.MAIN) { askedAod = true; manager.setAodVisible(true) }
            VisibilityOp.AOD_OFF -> on(On.MAIN) { askedAod = false; manager.setAodVisible(false) }
            VisibilityOp.EXIT_ANIMATED -> on(On.MAIN) { manager.setUsingGoingAwayRemoteAnimation(false) }
            VisibilityOp.MAIN -> next(On.MAIN, main)
            VisibilityOp.BACKGROUND -> next(On.BACKGROUND, background)
            VisibilityOp.BINDER -> next(On.BINDER, binder)
            VisibilityOp.WM_EXITS_BY_ITSELF -> (toldShowing == true).also { if (it) exit() }
            VisibilityOp.NEXT_EXIT_IS_EMPTY -> !nextIsEmpty.also { nextIsEmpty = true }
            VisibilityOp.ENTERED -> !entered.value.also { entered.value = true }
            VisibilityOp.NOT_ENTERED -> entered.value.also { entered.value = false }
            VisibilityOp.USER_CHANGES -> {
                selected = if (AuthorizedSwitchExit.isActive()) AuthorizedSwitchExit.to else 10 - selected
                true
            }
            VisibilityOp.SWITCH_BEGINS -> {
                AuthorizedSwitchExit.to = 10 - selected
                AuthorizedSwitchExit.from = selected
                true
            }
            VisibilityOp.SWITCH_ENDS -> AuthorizedSwitchExit.isActive().also { AuthorizedSwitchExit.to = -1 }
            VisibilityOp.STAGE_COVERS -> {
                AuthorizedSwitchStage.covering = !AuthorizedSwitchStage.covering
                true
            }
            VisibilityOp.SETTLE -> running.isEmpty().also { if (it) settle() }
        }

    /** Everything that is on its way arrives, and SystemUI is done with the animation. */
    private fun settle() {
        crossing.clear()
        drain()
        step(VisibilityOp.EXIT_ANIMATED)
        drain()
        if (manager.isKeyguardGoingAway) {
            wrong = "the keyguard stays going away after its animation"
        }
        // Also one that was cancelled or replaced: the shell plays the next one when it is finished.
        if (transitions.any { it.started && it.finished == 0 }) {
            wrong = "a transition is never finished"
        }
        if (askedShowing != null && (toldShowing != askedShowing || toldAod != askedAod)) {
            wrong = "the window manager has another lock screen than SystemUI"
        }
    }

    override fun broken(): String? = wrong
}

fun main(args: Array<String>) {
    val walks = args.firstOrNull()?.toInt() ?: 200_000
    val problems = StateWalk.run({ Screen() }, VisibilityOp.entries, walks, 30, mapOf())
    exitProcess(if (problems == 0) 0 else 1)
}
