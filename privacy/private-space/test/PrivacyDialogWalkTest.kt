package com.android.systemui.privacy

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.UserInfo
import android.location.LocationManager
import android.os.UserHandle
import android.os.UserManager
import android.permission.PermissionGroupUsage
import android.permission.PermissionManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.internal.logging.UiEventLogger
import com.android.systemui.SysuiTestCase
import com.android.systemui.animation.DialogCuj
import com.android.systemui.animation.DialogTransitionAnimator
import com.android.systemui.animation.Expandable
import com.android.systemui.appops.AppOpsController
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.privacy.logging.PrivacyLogger
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.phone.SystemUIDialog
import com.android.systemui.statusbar.policy.KeyguardStateController
import com.android.systemui.util.concurrency.FakeExecutor
import com.android.systemui.util.mockito.any
import com.android.systemui.util.time.FakeSystemClock
import java.lang.ref.WeakReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.`when`
import org.oblivios.test.StateWalk

/**
 * ObliviOS (ADR-542): the dialog of the privacy chip, in any order of taps, locks and dismissals, in
 * both versions of its controller. The dialogs are stand-ins that behave as DialogTransitionAnimator
 * and Dialog do: a dismissal during the animation of the launch happens at its end, and the delegate
 * holds its listener weakly.
 */
@RunWith(AndroidJUnit4::class)
class PrivacyDialogWalkTest : SysuiTestCase() {

    private companion object {
        const val OWNER = 0
        const val SPACE = 11
    }

    private enum class Event {
        TAP,
        TAP_WITHOUT_CHIP,
        LIST_IS_MADE,
        SCREEN_RUNS,
        OWNER_CLOSES,
        SPACE_LOCKS,
        SPACE_OPENS,
        SPACE_APP_STOPS,
        SPACE_APP_RUNS,
        LAUNCH_ENDS,
        EXIT_ENDS,
    }

    /** Remembers no calls: a mock that does holds the listener that the delegate may lose. */
    private inline fun <reified T> stub(): T =
        Mockito.mock(T::class.java, Mockito.withSettings().stubOnly())

    private class Label(private val label: CharSequence) : ApplicationInfo() {
        override fun loadLabel(pm: PackageManager): CharSequence = label
    }

    private fun usage(userId: Int, group: String): PermissionGroupUsage {
        val usage = stub<PermissionGroupUsage>()
        `when`(usage.packageName).thenReturn("app of $userId")
        `when`(usage.uid).thenReturn(UserHandle.getUid(userId, 10123))
        `when`(usage.permissionGroupName).thenReturn(group)
        `when`(usage.isActive).thenReturn(true)
        return usage
    }

    private val ownerUsage = usage(OWNER, android.Manifest.permission_group.CAMERA)
    private val spaceUsage = usage(SPACE, android.Manifest.permission_group.MICROPHONE)

    private inner class World(private val v2: Boolean) : StateWalk.World<Event> {
        private val background = FakeExecutor(FakeSystemClock())
        private val screen = FakeExecutor(FakeSystemClock())
        private val dialogs = mutableListOf<Shown>()
        private lateinit var profilesCallback: UserTracker.Callback
        private val showDialog: () -> Unit
        private var showWithoutChip: () -> Unit = {}
        private var open = true
        private var spaceAppRuns = true
        private var closed = 0
        private var logged = 0
        private var wrong: String? = null

        private inner class Shown(val namesSpace: Boolean) {
            /** The animator shows it, and holds it until its closing has ended. */
            var animated = false
            var launching = false
            var toDismiss = false
            var exiting = false
            var showing = false
            var listener = WeakReference<Any>(null)

            val visible
                get() = showing && !toDismiss && !exiting

            fun dismiss() {
                if (!showing || exiting) {
                    return
                }
                when {
                    launching -> toDismiss = true
                    animated -> exiting = true
                    else -> close()
                }
            }

            fun close() {
                showing = false
                animated = false
                exiting = false
                closed++
                when (val it = listener.get()) {
                    is PrivacyDialogDelegate.OnDialogDismissed -> it.onDialogDismissed()
                    is PrivacyDialogDelegateV2.OnDialogDismissed -> it.onDialogDismissed()
                }
            }
        }

        private val stands = mutableMapOf<Any, Shown>()
        private var made: Shown? = null

        /** As DialogTransitionAnimator: a second dialog from the chip while the first is up or closing. */
        private fun animate(dialog: Dialog): Boolean {
            val opened = dialogs.firstOrNull { it.animated }
            if (opened != null && opened.exiting) {
                return false
            }
            dialog.show()
            if (opened == null) {
                stands.getValue(dialog).animated = true
                stands.getValue(dialog).launching = true
            }
            return true
        }

        private fun chip(): OngoingPrivacyChip {
            val controller = stub<DialogTransitionAnimator.Controller>()
            val expandable = stub<Expandable>()
            `when`(expandable.dialogTransitionController(Mockito.any())).thenReturn(controller)
            val chip = stub<OngoingPrivacyChip>()
            `when`(chip.expandable).thenReturn(expandable)
            return chip
        }

        private fun animator(): DialogTransitionAnimator {
            val animator = stub<DialogTransitionAnimator>()
            doAnswer { animate(it.getArgument(0)) }
                .`when`(animator)
                .show(any<Dialog>(), any<DialogTransitionAnimator.Controller>(), anyBoolean())
            doAnswer { animate(it.getArgument(0)) }
                .`when`(animator)
                .show(
                    any<Dialog>(),
                    any<(DialogCuj?) -> DialogTransitionAnimator.Controller?>(),
                    // Null, which a matcher of a class would not take.
                    Mockito.any<DialogCuj?>(),
                    anyBoolean(),
                )
            return animator
        }

        private fun dialog(shown: Shown): SystemUIDialog {
            val dialog = stub<SystemUIDialog>()
            stands[dialog] = shown
            made = shown
            doAnswer {
                    shown.showing = true
                    dialogs.add(shown)
                    null
                }
                .`when`(dialog)
                .show()
            doAnswer {
                    shown.dismiss()
                    null
                }
                .`when`(dialog)
                .dismiss()
            return dialog
        }

        private fun profiles(): List<UserInfo> {
            val quiet = if (open) 0 else UserInfo.FLAG_QUIET_MODE
            return listOf(
                UserInfo(OWNER, "", 0),
                UserInfo(
                    SPACE,
                    "",
                    null,
                    UserInfo.FLAG_PROFILE or quiet,
                    UserManager.USER_TYPE_PROFILE_PRIVATE,
                ),
            )
        }

        init {
            val permissions = stub<PermissionManager>()
            // As PermissionUsageHelper: it leaves out the apps of a locked space (PS-REV-132).
            `when`(permissions.getIndicatorAppOpUsageData(anyBoolean())).thenAnswer {
                if (open && spaceAppRuns) listOf(ownerUsage, spaceUsage) else listOf(ownerUsage)
            }
            val packages = stub<PackageManager>()
            `when`(packages.getApplicationInfoAsUser(anyString(), anyInt(), anyInt())).thenAnswer {
                Label(it.getArgument(0))
            }
            val items = stub<PrivacyItemController>()
            `when`(items.micCameraAvailable).thenReturn(true)
            val users = stub<UserTracker>()
            `when`(users.userProfiles).thenAnswer { profiles() }
            doAnswer {
                    profilesCallback = it.getArgument(0)
                    null
                }
                .`when`(users)
                .addCallback(any(), any())
            val logger = stub<PrivacyLogger>()
            doAnswer {
                    logged++
                    null
                }
                .`when`(logger)
                .logPrivacyDialogDismissed()

            if (v2) {
                val factory =
                    object : PrivacyDialogDelegateV2.Factory {
                        override fun create(
                            context: Context,
                            list: List<PrivacyDialogDelegateV2.PrivacyElement>,
                            manageApp: (String, Int, Intent) -> Unit,
                            closeApp: (String, Int) -> Unit,
                            openPrivacyDashboard: () -> Unit,
                        ): PrivacyDialogDelegateV2 {
                            val shown = Shown(list.any { it.userId == SPACE })
                            val dialog = dialog(shown)
                            val delegate = stub<PrivacyDialogDelegateV2>()
                            `when`(delegate.createDialog()).thenReturn(dialog)
                            doAnswer {
                                    shown.listener = WeakReference(it.getArgument(0))
                                    null
                                }
                                .`when`(delegate)
                                .addOnDismissListener(any())
                            return delegate
                        }
                    }
                val controller =
                    PrivacyDialogControllerV2(
                        permissions,
                        packages,
                        stub<LocationManager>(),
                        items,
                        users,
                        stub<ActivityStarter>(),
                        background,
                        screen,
                        logger,
                        stub<KeyguardStateController>(),
                        stub<AppOpsController>(),
                        stub<UiEventLogger>(),
                        animator(),
                        factory,
                    )
                val chip = chip()
                showDialog = { controller.showDialog(context, chip) }
                showWithoutChip = { controller.showDialog(context) }
            } else {
                val factory =
                    object : PrivacyDialogDelegate.Factory {
                        override fun create(
                            context: Context,
                            list: List<PrivacyDialogDelegate.PrivacyElement>,
                            activityStarter: (String, Int, CharSequence?, Intent?) -> Unit,
                        ): PrivacyDialogDelegate {
                            val shown = Shown(list.any { it.userId == SPACE })
                            val dialog = dialog(shown)
                            val delegate = stub<PrivacyDialogDelegate>()
                            `when`(delegate.createDialog()).thenReturn(dialog)
                            doAnswer {
                                    shown.listener = WeakReference(it.getArgument(0))
                                    null
                                }
                                .`when`(delegate)
                                .addOnDismissListener(any())
                            return delegate
                        }
                    }
                val controller =
                    PrivacyDialogController(
                        permissions,
                        packages,
                        stub<LocationManager>(),
                        items,
                        users,
                        stub<ActivityStarter>(),
                        background,
                        screen,
                        logger,
                        stub<KeyguardStateController>(),
                        stub<AppOpsController>(),
                        stub<UiEventLogger>(),
                        factory,
                    )
                showDialog = { controller.showDialog(context) }
            }
        }

        override fun step(event: Event): Boolean {
            when (event) {
                Event.TAP -> showDialog()
                Event.TAP_WITHOUT_CHIP -> showWithoutChip()
                Event.LIST_IS_MADE -> return background.runNextReady()
                Event.SCREEN_RUNS -> {
                    made = null
                    val ran = screen.runNextReady()
                    if (made?.showing == false) {
                        wrong = "a dialog that a tap made is shown"
                    }
                    return ran
                }
                Event.EXIT_ENDS -> (dialogs.firstOrNull { it.exiting } ?: return false).close()
                Event.OWNER_CLOSES -> (dialogs.lastOrNull { it.visible } ?: return false).dismiss()
                Event.SPACE_LOCKS -> return changes(false)
                Event.SPACE_OPENS -> return changes(true)
                Event.SPACE_APP_STOPS -> {
                    if (!spaceAppRuns) {
                        return false
                    }
                    spaceAppRuns = false
                }
                Event.SPACE_APP_RUNS -> {
                    if (spaceAppRuns) {
                        return false
                    }
                    spaceAppRuns = true
                }
                Event.LAUNCH_ENDS -> {
                    val dialog = dialogs.firstOrNull { it.showing && it.launching } ?: return false
                    dialog.launching = false
                    if (dialog.toDismiss) {
                        dialog.dismiss()
                    }
                }
            }
            return true
        }

        private fun changes(nowOpen: Boolean): Boolean {
            if (open == nowOpen) {
                return false
            }
            open = nowOpen
            screen.execute {
                val others = dialogs.filter { it.visible && !it.namesSpace }
                profilesCallback.onProfilesChanged(profiles())
                if (others.any { !it.visible }) {
                    wrong = "a dialog without an app of the space stays at the lock"
                }
            }
            return true
        }

        override fun broken(): String? {
            val visible = dialogs.filter { it.visible }
            return when {
                wrong != null -> wrong
                visible.size > 1 -> "one dialog is on the screen"
                screen.numPending() == 0 && !open && visible.any { it.namesSpace } ->
                    "no dialog names an app of a space that is locked"
                closed != logged -> "each dismissal is counted once"
                else -> null
            }
        }
    }

    private fun walk(v2: Boolean) {
        // A dialog takes three events to open, so these come more often.
        val opens = listOf(Event.TAP, Event.LIST_IS_MADE, Event.SCREEN_RUNS)
        // Only the second version animates its dialog from the chip.
        val animates = listOf(Event.TAP_WITHOUT_CHIP, Event.LAUNCH_ENDS, Event.EXIT_ENDS)
        val events = Event.values().filter { v2 || it !in animates } + opens + opens
        assertEquals(
            "promises that a walk broke; they are printed",
            0,
            StateWalk.run({ World(v2) }, events, 1000, 40, mapOf()),
        )
    }

    @Test fun anyOrderOfTapsAndLocks() = walk(v2 = false)

    @Test fun anyOrderOfTapsAndLocksV2() = walk(v2 = true)

    // The delegate holds the listener weakly, so the controller has to hold it.
    @Test
    fun theListenerOfADialogOutlivesAGarbageCollection() {
        for (v2 in listOf(false, true)) {
            val world = World(v2)
            for (event in listOf(Event.TAP, Event.LIST_IS_MADE, Event.SCREEN_RUNS)) {
                assertTrue(world.step(event))
            }
            val garbage = WeakReference(Any())
            while (garbage.get() != null) {
                System.gc()
            }
            assertEquals(v2, world.step(Event.LAUNCH_ENDS))
            assertTrue(world.step(Event.OWNER_CLOSES))
            assertEquals(v2, world.step(Event.EXIT_ENDS))
            assertNull(world.broken())
        }
    }
}
