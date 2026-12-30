// SPDX-License-Identifier: Apache-2.0
package org.oblivios.test

import android.content.Context
import android.content.pm.UserInfo
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import com.android.internal.widget.LockPatternUtils
import com.android.internal.widget.LockPatternUtils.StrongAuthTracker
import com.android.systemui.authentication.domain.interactor.AuthenticationInteractor
import com.android.systemui.authentication.shared.model.AuthenticationMethodModel
import com.android.systemui.authentication.shared.model.UserAuthResult
import com.android.systemui.deviceentry.data.repository.DeviceEntryRepository
import com.android.systemui.deviceentry.domain.interactor.BiometricSecondFactorInteractor
import com.android.systemui.deviceentry.domain.interactor.DeviceEntryBiometricSettingsInteractor
import com.android.systemui.deviceentry.domain.interactor.DeviceEntryFaceAuthInteractor
import com.android.systemui.deviceentry.domain.interactor.DeviceEntryFingerprintAuthInteractor
import com.android.systemui.deviceentry.domain.interactor.DeviceEntryInteractor
import com.android.systemui.deviceentry.domain.interactor.DeviceUnlockedInteractor
import com.android.systemui.deviceentry.shared.model.DeviceUnlockStatus
import com.android.systemui.flags.SystemPropertiesHelper
import com.android.systemui.keyguard.AuthorizedSwitchExit
import com.android.systemui.keyguard.data.repository.KeyguardRepository
import com.android.systemui.keyguard.domain.interactor.BiometricUnlockInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardEnabledInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardSoundInteractor
import com.android.systemui.keyguard.domain.interactor.LockAfterDelayInteractor
import com.android.systemui.keyguard.domain.interactor.TrustInteractor
import com.android.systemui.keyguard.shared.model.AuthenticationFlags
import com.android.systemui.keyguard.shared.model.BiometricUnlockSource
import com.android.systemui.keyguard.shared.model.LockAfterDelayTimerState
import com.android.systemui.log.table.TableLogBuffer
import com.android.systemui.power.domain.interactor.PowerInteractor
import com.android.systemui.power.domain.interactor.WakefulnessModel
import com.android.systemui.scene.domain.interactor.LegacySceneInteractor
import com.android.systemui.scene.domain.interactor.SceneBackInteractor
import com.android.systemui.scene.domain.interactor.SceneKey
import com.android.systemui.scene.domain.interactor.Scenes
import com.android.systemui.securelockdevice.domain.interactor.SecureLockDeviceInteractor
import com.android.systemui.shared.settings.data.repository.SecureSettingsRepository
import com.android.systemui.statusbar.phone.BiometricUnlockController
import com.android.systemui.user.data.repository.UserSwitcherRepository
import com.android.systemui.user.domain.interactor.SelectedUserInteractor
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Any order of credentials, fingers, user changes and locks on the real DeviceUnlockedInteractor, with the real
 * AuthorizedSwitchExit and lock requests of DeviceEntryInteractor (REB-105, REB-106, REB-115). User 10 is the decoy: the
 * duress credential on the lock screen of the owner opens it, and the credential of the owner opens the owner from there.
 *
 * What was authorized is kept here, from the credentials that were typed; the classes under test are asked only whether
 * the device is open and what they report. An event comes between two tasks of the main thread, and one of the kind
 * X_CROSSES inside a task, at the next call that it makes to the world.
 *
 * The world also is UserController's record of a switch: the three grants of a mint, and the last lock that SystemUI has
 * told it of. A mint whose check the server began before that lock keeps none (REB-183, REB-184).
 */
enum class UnlockOp {
    MAIN, BACKGROUND, BACKGROUND_LAST, OWN_CREDENTIAL, SWITCH_CREDENTIAL, REDEEM, PUBLISH, OWN_FINGER, SWITCH_FINGER, SWITCH_FINGER_WAKES,
    SWITCH_STARTS, USER_CHANGES, SWITCH_COMPLETES, SWITCH_GIVEN_UP, QUESTION_FAILS, ORDINARY_SWITCH, SERVER_LOCKS, SYSTEM_UI_LOCKS, SLEEPS, WAKES,
    LOCKDOWN, SIM_LOCKED, TRUSTED, UNTRUSTED, NO_METHOD, NO_LOCK_SCREEN, SECURE_METHOD, KEYGUARD_DISABLED, KEYGUARD_ENABLED,
    SECURE_LOCK_DEVICE, ENTERS, LEAVES, TIME, SETTLE, WRONG_CREDENTIAL,
    SERVER_LOCKS_CROSSES, REDEEM_CROSSES, SWITCH_CREDENTIAL_CROSSES, OWN_CREDENTIAL_CROSSES,
    SWITCH_CREDENTIAL_SENT, SERVER_ENTERS, SERVER_MINTS, SWITCH_FINGER_CHECKS, SWITCH_FINGER_MINTS, LOCK_IN_REDEEM,
    PRESSED_AGAIN,
}

private class Tasks(private val immediate: Boolean) : CoroutineDispatcher() {
    val queue = ArrayDeque<Runnable>()
    var isCurrent = false

    override fun isDispatchNeeded(context: CoroutineContext) = !(immediate && isCurrent)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.add(block)
    }

    fun on(isThis: Boolean, work: () -> Unit) {
        val was = isCurrent
        isCurrent = isThis
        work()
        isCurrent = was
    }

    fun next(): Boolean {
        val task = queue.poll() ?: return false
        on(true) { task.run() }
        return true
    }
}

private class Match(val userId: Int, val check: Int) {
    /** The server has not authorized its switch yet; [startedAt] is when the server began, -1 before it did. */
    var isAwaited = false
    var startedAt = -1L
}

private class Unlocks(immediate: Boolean) : StateWalk.World<UnlockOp>, LockPatternUtils() {
    private val main = Tasks(immediate)
    private val background = Tasks(false)
    private val scope = CoroutineScope(Job() + main)
    private val crossing = ArrayDeque<UnlockOp>()
    /** Whether the event crosses another one, which may be a lock that goes on after it. */
    private var isInside = false
    private var now = 0L

    // The device
    private val method = MutableStateFlow<AuthenticationMethodModel>(AuthenticationMethodModel.Pin)
    private val enabled = MutableStateFlow(true)
    private var hasLockScreen = true
    private val trusted = MutableStateFlow(false)
    private val flags = MutableStateFlow(AuthenticationFlags(0, 0))
    private val wakefulness = MutableStateFlow(WakefulnessModel(false))
    private val entered = MutableStateFlow(false)
    /** Secure lock device mode: only two factors in a row open the device, which nobody gives here (REB-113). */
    private val secureLock = MutableStateFlow(false)
    private val no = MutableStateFlow(false)
    private val yes = MutableStateFlow(true)

    // Users: the switch under way, its grant, and the matches that are on their way
    private var selected = OWNER
    private var switchTo = NOBODY
    private var switchStarted = false
    private var switchTook = false
    // UserController: the grants of the last mint (bouncer skip, active dismiss, forced lock skip)
    private var grantFor = NOBODY
    private var dismissFor = NOBODY
    private var forcedFor = NOBODY
    private var mintedAt = -1L
    /** When the server began the check of that mint, and the last lock that SystemUI has told it of. */
    private var mintStartedAt = -1L
    private var lockedAtServer = 0L
    /** A duress finger that the server verifies: when it began, or -1, and the selected user then. */
    private var fingerStartedAt = -1L
    private var fingerFrom = NOBODY
    /** A lock was carried out since the last check of a credential or finger began. */
    private var lockedSinceCheck = false
    /** The next call of a redeem on the background thread is crossed by a lock that is carried out (REB-182). */
    private var lockInRedeem = false
    private var isEndingCheck = false
    private val redeemLock =
        AuthorizedSwitchExit::class.java.getDeclaredField("sRedeemLock").apply { isAccessible = true }.get(null)
    /** The next question about a grant gets no answer from the server. */
    private var questionFails = false
    private var match: Match? = null
    /** A credential check is under way: from its start until its report is redeemed. */
    private var isChecking = false
    /** The user whom a credential or finger would open, when a lock came before it was taken (REB-162, REB-176). */
    private var voided = NOBODY
    private var isDropping = false
    private val results = ArrayDeque<UserAuthResult>()
    private val listeners = CopyOnWriteArrayList<(UserAuthResult) -> Unit>()

    // What is true, whatever the classes think
    private val opened = mutableSetOf<Int>()
    /** The user of a switch whose grant is taken, until a lock is carried out. */
    private var exitTo = NOBODY
    private var isFree = false
    private var waitsFor = NOBODY
    private var number = 0
    private var mustLock = false
    /** A lock request that waits until the keyguard is enabled, or 0. */
    private var waitsForKeyguard = 0
    private var carriedOut = 0
    private var wrong: String? = null
        set(value) {
            // WALK_LEAVE_OUT: a part of one check's message, to prove a fix on a commit that lacks the next one.
            val leftOut = System.getenv("WALK_LEAVE_OUT")
            if (leftOut == null || value?.contains(leftOut) != true) field = value
        }

    private val repository = DeviceEntryRepository()
    private val keyguardRepository = KeyguardRepository()
    private val biometrics = BiometricUnlockInteractor(keyguardRepository)

    private val context =
        object : Context {
            @Suppress("UNCHECKED_CAST")
            override fun <T> getSystemService(c: Class<T>): T =
                UserManager {
                    listOf(UserInfo(OWNER, "full"), UserInfo(DECOY, UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY))
                }
                    as T
        }

    private val authentication =
        object : AuthenticationInteractor {
            override val onAuthenticationResult = callbackFlow {
                val listener: (UserAuthResult) -> Unit = { trySend(it) }
                listeners.add(listener)
                awaitClose { listeners.remove(listener) }
            }
            override val authenticationMethod = method
        }

    private val keyguardEnabled =
        object : KeyguardEnabledInteractor {
            override val isKeyguardEnabled = enabled

            override suspend fun isKeyguardEnabledRightNow() =
                withContext(background) { enabled.value && hasLockScreen }
        }

    private val interactor: DeviceUnlockedInteractor =
        DeviceUnlockedInteractor(
            authentication,
            repository,
            object : TrustInteractor {
                override val isEnrolledAndEnabled = yes
                override val isTrustAgentCurrentlyAllowed = yes
                override val isTrusted = trusted
            },
            object : DeviceEntryFaceAuthInteractor {
                override val isLockedOut = no

                override fun isFaceAuthStrong() = false
            },
            object : DeviceEntryFingerprintAuthInteractor {
                override val isLockedOut = no
            },
            object : PowerInteractor {
                override val detailedWakefulness = wakefulness
                override val detailedWakefulnessEvents = wakefulness
            },
            object : DeviceEntryBiometricSettingsInteractor {
                override val isFaceAuthEnrolledAndEnabled = no
                override val isFingerprintAuthEnrolledAndEnabled = yes
                override val authenticationFlags = flags
                override val isNonStrongBiometricExplicitlyDisallowed = no
            },
            {
                object : SecureLockDeviceInteractor {
                    override val isSecureLockDeviceEnabled = secureLock
                    override val isFullyUnlockedAndReadyToDismiss = emptyFlow<Boolean>()
                }
            },
            object : SystemPropertiesHelper {
                override fun get(name: String) = ""
            },
            object : SecureSettingsRepository {},
            object : KeyguardInteractor {},
            object : SelectedUserInteractor {
                override fun getSelectedUserId(): Int {
                    call()
                    return selected
                }

                override val isUserSwitching = no
            },
            object : TableLogBuffer {},
            biometrics,
            keyguardEnabled,
            object : LockAfterDelayInteractor {
                override val lockAfterDelayState = MutableStateFlow(LockAfterDelayTimerState.entries.first())

                override fun determineLockActionOnSleep(reason: Int, gesture: Boolean, fromEntered: Boolean) =
                    LockAfterDelayInteractor.LockActionOnSleep(
                        LockAfterDelayInteractor.LockType.LOCK_IMMEDIATELY,
                        "sleep",
                    )
            },
            object : UserSwitcherRepository {
                override val isUserSwitchingMustGoThroughLoginScreen = false
            },
            {
                object : KeyguardSoundInteractor {
                    override fun playLockSound() {}
                }
            },
            object : BiometricSecondFactorInteractor {
                override fun isEnabled() = false

                override val unlockRequests = emptyFlow<Unit>()

                override suspend fun onDeviceUnlockStatusChanged(status: DeviceUnlockStatus) {}
            },
        )

    private val entry =
        DeviceEntryInteractor(
            scope,
            entered,
            { authentication },
            {
                object : LegacySceneInteractor {
                    override fun resolveSceneFamilyOrNull(s: SceneKey) = MutableStateFlow(Scenes.Gone)

                    // The scene has changed only after its transition.
                    override fun changeScene(toScene: SceneKey, loggingReason: String) {
                        main.queue.add(Runnable { leaves() })
                    }
                }
            },
            { object : SceneBackInteractor { override fun addLockscreenToBackStack(reason: String) {} } },
            { interactor },
            { keyguardEnabled },
        )

    init {
        AuthorizedSwitchExit.setUnlockListener(null)
        AuthorizedSwitchExit.setLockListener(null)
        AuthorizedSwitchExit.setListener(null)
        endCheck(AuthorizedSwitchExit.newCredentialCheck())
        AuthorizedSwitchExit.leaving(NOBODY)
        AuthorizedSwitchExit.setLockListener(
            lockListener {
                carriedOut = number
                // A lock takes back what a credential or finger has opened for another user.
                opened.remove(exitTo)
                exitTo = NOBODY
                call()
                // The device is locked after this, so a request that has just crossed is carried out too.
                carriedOut = number
            })
        SystemClock.sNow = java.util.function.LongSupplier {
            call()
            now
        }
        scope.launch { interactor.activate() }
        // Another thread can cross where the mode of a finger is set.
        CoroutineScope(Dispatchers.Unconfined).launch { keyguardRepository.biometricUnlockState.collect { call() } }
        while (main.next()) {}
    }

    // UserController.consumeDecoySwitchAuthorizationForBouncerSkip
    override fun consumeDecoySwitchAuthorizationForBouncerSkip(userId: Int, checkStartedAtMillis: Long): Int {
        if (isDropping) {
            if (grantFor == userId) grantFor = NOBODY
            return SWITCH_NOT_AUTHORIZED
        }
        if (questionFails) {
            questionFails = false
            cutOff()
            return SWITCH_REFUSED
        }
        if (grantFor == userId) {
            grantFor = NOBODY
            exitTo = userId
            return SWITCH_GRANTED
        }
        return if (mintedAt >= checkStartedAtMillis) SWITCH_REFUSED else SWITCH_NOT_AUTHORIZED
    }

    override fun consumeDecoySwitchAuthorizationForActiveDismiss(userId: Int): Boolean {
        if (dismissFor == userId) dismissFor = NOBODY
        if (!isDropping) crossByLock()
        return false
    }

    override fun getStrongAuthForUser(userId: Int): Int {
        crossByLock()
        return 0
    }

    // UserController.dropDecoySwitchAuthorizations
    override fun dropDecoySwitchAuthorizations(lockedAtMillis: Long) {
        judgeDrop()
        lockedAtServer = maxOf(lockedAtServer, minOf(lockedAtMillis, SystemClock.sElapsed))
        if (mintStartedAt <= lockedAtServer) dropRecord()
    }

    private fun dropRecord() {
        grantFor = NOBODY
        dismissFor = NOBODY
        forcedFor = NOBODY
    }

    /** The end of a check asks the server outside the redeem lock, which the main thread takes (REB-185). */
    private fun judgeDrop() {
        if (isEndingCheck && Thread.holdsLock(redeemLock)) wrong = "the end of a check asks the server under the redeem lock"
    }

    /** The lock is carried out by the main thread while the call of the redeem is away. */
    private fun crossByLock() {
        if (!lockInRedeem || main.isCurrent) return
        lockInRedeem = false
        serverLocks()
        while (main.next()) {}
    }

    // It clears a lockdown of the user, so not once a lock has taken back what the credential opened (REB-152).
    override fun userPresent(userId: Int) {
        if (userId !in opened) wrong = "a user is reported present after the lock that ended its switch"
        if (userId == voided) wrong = "a user is reported present after a lock during the check of the credential"
    }

    /** What both callers of a check do when it is over; by name, so that the code of before REB-162 runs as well. */
    private fun endCheck(check: Int) {
        isChecking = false
        isEndingCheck = true
        drop("endCredentialCheck", check)
        isEndingCheck = false
    }

    /** A call that only takes grants away: it opens nobody, and the failed question is not spent on it. */
    private fun drop(name: String, vararg more: Any) {
        val method = AuthorizedSwitchExit::class.java.methods.firstOrNull { it.name == name } ?: return
        isDropping = true
        method.invoke(null, *arguments(method, *more))
        isDropping = false
    }

    /** The code of before REB-183 takes the context first, as it looks for the decoy itself. */
    private fun arguments(method: java.lang.reflect.Method, vararg more: Any): Array<Any> =
        if (method.parameterTypes[0] == Context::class.java) arrayOf(context, this, *more) else arrayOf(this, *more)

    /** The lock listener of KeyguardViewMediator; by name, so that the code of before REB-176 runs as well. */
    private fun lockListener(then: Runnable): Runnable {
        val method = AuthorizedSwitchExit::class.java.methods.firstOrNull { it.name == "lockListener" }
        val after = Runnable {
            isDropping = false
            if (grantFor != NOBODY || dismissFor != NOBODY || forcedFor != NOBODY) {
                wrong = "a lock leaves a grant of a switch"
            }
            then.run()
        }
        val real = method?.invoke(null, *arguments(method, after)) as Runnable?
        return Runnable {
            // It takes back what a check under way or a grant not yet taken would open as well (REB-162, REB-176).
            if (switchTo != NOBODY && (isChecking || grantFor == switchTo)) voided = switchTo
            lockedSinceCheck = true
            if (real == null) {
                then.run()
            } else {
                isDropping = true
                real.run()
            }
        }
    }

    /** A wrong credential: a check that is redeemed by nobody, after which a finger still counts. */
    private fun mistype(): Boolean {
        if (isOpen || !isSecure || method.value == AuthenticationMethodModel.Sim || switchTo != NOBODY || match != null) {
            return false
        }
        voided = NOBODY
        exitTo = NOBODY
        isChecking = true
        endCheck(AuthorizedSwitchExit.newCredentialCheck())
        return true
    }

    /**
     * OK pressed again before the report of a duress credential has reached the main thread: a check that
     * matches nothing while the switch is under way (REB-190). It ends the exit, so no unlock is waited for.
     */
    private fun pressAgain(): Boolean {
        if (results.isEmpty() || match != null || isOpen || switchTo == NOBODY || switchStarted) return false
        cutOff()
        exitTo = NOBODY
        isChecking = true
        endCheck(AuthorizedSwitchExit.newCredentialCheck())
        return true
    }

    private val isSecure
        get() = method.value.isSecure && enabled.value

    private val isOpen
        get() = repository.deviceUnlockStatus.value.isUnlocked

    /** The class asks the world: here another thread can cross it. */
    private fun call() {
        val op = crossing.poll() ?: return
        val was = isInside
        isInside = true
        main.on(false) { if (!step(op)) crossing.push(op) }
        isInside = was
    }

    private fun cross(op: UnlockOp) = crossing.size < 2 && crossing.add(op)

    private fun onMain(work: () -> Unit): Boolean {
        main.on(true, work)
        return true
    }

    /** What makes the wait for the last unlock void. */
    private fun cutOff() {
        waitsFor = NOBODY
    }

    private fun leaves() {
        entered.value = false
        AuthorizedSwitchExit.endIfOpened()
    }

    private val canCheck
        get() = !isOpen && isSecure && method.value != AuthenticationMethodModel.Sim && switchTo == NOBODY && match == null

    private fun beginCheck() {
        voided = NOBODY
        lockedSinceCheck = false
        // As in an ordinary check: a lock from before takes back only what the exit before it has opened.
        exitTo = NOBODY
    }

    /** [isAwaited]: the server authorizes the switch later, so that a lock can come in between. */
    private fun type(isSwitch: Boolean, isAwaited: Boolean = false): Boolean {
        if (!canCheck) return false
        // The check itself runs on a background thread.
        beginCheck()
        val typed = Match(selected, AuthorizedSwitchExit.newCredentialCheck())
        match = typed
        isChecking = true
        if (isAwaited) {
            typed.isAwaited = true
            return true
        }
        if (isSwitch) mint(SystemClock.elapsedRealtime()) else opened.add(selected)
        waitForUnlock(if (isSwitch) switchTo else selected)
        return true
    }

    /** UserController.authorize*KeyguardSkip for a check that the server began at [startedAt]. */
    private fun mint(startedAt: Long) {
        switchTo = if (selected == OWNER) DECOY else OWNER
        mintedAt = SystemClock.elapsedRealtime()
        mintStartedAt = startedAt
        grantFor = switchTo
        dismissFor = switchTo
        forcedFor = switchTo
        // A credential or finger from before a lock opens nobody (DUU-05).
        if (lockedSinceCheck) voided = switchTo else opened.add(switchTo)
        if (startedAt <= lockedAtServer) dropRecord()
    }

    private fun finger(wakes: Boolean): Boolean {
        if (!canCheck || wakes != wakefulness.value.asleep) return false
        beginCheck()
        mint(SystemClock.elapsedRealtime())
        waitForUnlock(switchTo)
        return true
    }

    private fun serverEnters(): Boolean {
        val typed = match?.takeIf { it.isAwaited && it.startedAt < 0 } ?: return false
        typed.startedAt = SystemClock.elapsedRealtime()
        return true
    }

    private fun serverMints(): Boolean {
        val typed = match?.takeIf { it.isAwaited && it.startedAt >= 0 } ?: return false
        typed.isAwaited = false
        if (switchTo == NOBODY) {
            mint(typed.startedAt)
            if (!lockedSinceCheck) waitForUnlock(switchTo)
        }
        return true
    }

    /** A lock that is under way may still come first. */
    private fun waitForUnlock(userId: Int) {
        if (secureLock.value) return
        if (!isInside && main.queue.isEmpty() && background.queue.isEmpty() && crossing.isEmpty()) waitsFor = userId
    }

    private fun dismiss() {
        if (AuthorizedSwitchExit.isActive()) {
            if (wakefulness.value.asleep) {
                val unlocks = AuthorizedSwitchExit.requestUnlock(BiometricUnlockController.MODE_WAKE_AND_DISMISS)
                if (unlocks) wakefulness.value = WakefulnessModel(false)
            } else {
                AuthorizedSwitchExit.requestUnlock()
            }
        }
    }

    private fun serverLocks() {
        number++
        mustLock = isSecure && !trusted.value
        // Not while a change of the method is under way: the state from before it may still answer.
        val waits = method.value.isSecure && method.value != AuthenticationMethodModel.Sim && !enabled.value
        waitsForKeyguard = if (waits && isOpen && !trusted.value && main.queue.isEmpty()) number else 0
        cutOff()
        main.on(false) { entry.tryLockNow("server", overrideTrustState = false, lockRequest = number) }
    }

    private fun change(method: AuthenticationMethodModel, hasLockScreen: Boolean): Boolean {
        if (this.method.value == method && this.hasLockScreen == hasLockScreen) return false
        // A device whose method changes is open, or its SIM card is locked or unlocked.
        if (method != AuthenticationMethodModel.Sim && this.method.value != AuthenticationMethodModel.Sim && !isOpen) {
            return false
        }
        cutOff()
        waitsForKeyguard = 0
        this.hasLockScreen = hasLockScreen
        if (!method.isSecure) isFree = true
        return onMain { this.method.value = method }
    }

    override fun step(op: UnlockOp): Boolean =
        when (op) {
            UnlockOp.MAIN -> !main.isCurrent && main.next()
            UnlockOp.BACKGROUND -> background.next()
            // The background is a pool of threads: a later question can be answered first (REB-129).
            UnlockOp.BACKGROUND_LAST ->
                (background.queue.size > 1).also {
                    if (it) {
                        background.queue.push(background.queue.removeLast())
                        background.next()
                    }
                }
            UnlockOp.OWN_CREDENTIAL -> type(isSwitch = false)
            UnlockOp.SWITCH_CREDENTIAL -> type(isSwitch = true)
            UnlockOp.WRONG_CREDENTIAL -> mistype()
            UnlockOp.PRESSED_AGAIN -> pressAgain()
            UnlockOp.SWITCH_CREDENTIAL_SENT -> type(isSwitch = true, isAwaited = true)
            UnlockOp.SERVER_ENTERS -> serverEnters()
            UnlockOp.SERVER_MINTS -> serverMints()
            UnlockOp.SWITCH_FINGER_CHECKS ->
                (canCheck && fingerStartedAt < 0).also {
                    if (it) {
                        beginCheck()
                        fingerStartedAt = SystemClock.elapsedRealtime()
                        fingerFrom = selected
                    }
                }
            UnlockOp.SWITCH_FINGER_MINTS ->
                (fingerStartedAt >= 0).also {
                    if (it) {
                        val startedAt = fingerStartedAt
                        fingerStartedAt = -1
                        if (canCheck && selected == fingerFrom) {
                            mint(startedAt)
                            if (!lockedSinceCheck) waitForUnlock(switchTo)
                        }
                    }
                }
            UnlockOp.LOCK_IN_REDEEM -> !lockInRedeem.also { lockInRedeem = true }
            UnlockOp.REDEEM ->
                match?.takeIf { !it.isAwaited }?.let {
                    match = null
                    if (AuthorizedSwitchExit.redeem(context, this, it.userId, it.check)) {
                        results.add(UserAuthResult(true, it.userId))
                    }
                    endCheck(it.check)
                    true
                } ?: false
            UnlockOp.PUBLISH -> results.poll()?.let { r -> onMain { listeners.forEach { it(r) } } } ?: false
            UnlockOp.OWN_FINGER -> {
                if (isOpen || !isSecure || method.value == AuthenticationMethodModel.Sim || switchTo != NOBODY) {
                    false
                } else {
                    opened.add(selected)
                    voided = NOBODY
                    // It opens the user for itself: a lock takes back only what the switch has opened.
                    if (exitTo == selected) exitTo = NOBODY
                    // Upstream: a mode that is still there from a finger before is not told a second time.
                    if (biometrics.unlockState.value.source == null) waitForUnlock(selected)
                    onMain {
                        biometrics.setBiometricUnlockState(
                            BiometricUnlockController.MODE_NONE, null, UserHandle.USER_NULL)
                        biometrics.setBiometricUnlockState(
                            BiometricUnlockController.MODE_DISMISS, BiometricUnlockSource.FINGERPRINT_SENSOR, selected)
                    }
                }
            }
            UnlockOp.SWITCH_FINGER -> finger(wakes = false)
            UnlockOp.SWITCH_FINGER_WAKES -> finger(wakes = true)
            UnlockOp.SWITCH_STARTS -> {
                if (switchTo == NOBODY || switchStarted) {
                    false
                } else {
                    switchStarted = true
                    // KeyguardViewMediator.handleBeforeUserSwitching
                    onMain {
                        switchTook = AuthorizedSwitchExit.redeemForSwitch(this, switchTo)
                        if (!switchTook && AuthorizedSwitchExit.getTargetUserId() != switchTo) {
                            AuthorizedSwitchExit.end()
                        }
                        if (switchTook) main.queue.add(Runnable { dismiss() })
                    }
                }
            }
            UnlockOp.USER_CHANGES -> {
                if (!switchStarted || selected == switchTo) {
                    false
                } else {
                    AuthorizedSwitchExit.leaving(selected)
                    // The server locks for a switch without a grant.
                    val skipsTheLock = forcedFor == switchTo
                    forcedFor = NOBODY
                    if (!skipsTheLock) serverLocks()
                    selected = switchTo
                    true
                }
            }
            UnlockOp.SWITCH_COMPLETES -> {
                if (!switchStarted || selected != switchTo) {
                    false
                } else {
                    val user = switchTo
                    val took = switchTook
                    switchTo = NOBODY
                    switchStarted = false
                    switchTook = false
                    main.queue.add(
                        Runnable {
                            if (took && !isOpen) dismiss()
                            AuthorizedSwitchExit.opened(user)
                        })
                    true
                }
            }
            // UserController.lockForAuthorizedSwitch: the grant goes, then the device locks (REB-127).
            UnlockOp.SWITCH_GIVEN_UP -> {
                if (switchTo == NOBODY || switchStarted || switchTo !in opened) {
                    false
                } else {
                    dropRecord()
                    opened.remove(switchTo)
                    switchTo = NOBODY
                    serverLocks()
                    true
                }
            }
            UnlockOp.QUESTION_FAILS -> !questionFails.also { questionFails = true }
            UnlockOp.ORDINARY_SWITCH -> {
                if (switchTo != NOBODY || match != null || results.isNotEmpty()) {
                    false
                } else {
                    cutOff()
                    voided = NOBODY
                    switchTo = if (selected == OWNER) DECOY else OWNER
                    opened.remove(switchTo)
                    // A switch of another kind leaves an older mint without its grants (its sequence number).
                    dropRecord()
                    true
                }
            }
            UnlockOp.SERVER_LOCKS -> {
                serverLocks()
                true
            }
            UnlockOp.SYSTEM_UI_LOCKS -> {
                cutOff()
                onMain { entry.tryLockNow("SystemUI") }
            }
            UnlockOp.SLEEPS -> {
                if (wakefulness.value.asleep) {
                    false
                } else {
                    cutOff()
                    onMain {
                        biometrics.setBiometricUnlockState(
                            BiometricUnlockController.MODE_NONE, null, UserHandle.USER_NULL)
                        wakefulness.value = WakefulnessModel(true)
                    }
                }
            }
            UnlockOp.WAKES -> wakefulness.value.asleep.also { if (it) wakefulness.value = WakefulnessModel(false) }
            UnlockOp.LOCKDOWN -> {
                cutOff()
                val on = flags.value.flag == 0
                flags.value =
                    AuthenticationFlags(0, if (on) StrongAuthTracker.STRONG_AUTH_REQUIRED_AFTER_USER_LOCKDOWN else 0)
                true
            }
            UnlockOp.SIM_LOCKED -> change(AuthenticationMethodModel.Sim, true)
            UnlockOp.NO_METHOD -> change(AuthenticationMethodModel.None, true)
            UnlockOp.NO_LOCK_SCREEN -> change(AuthenticationMethodModel.None, false)
            UnlockOp.SECURE_METHOD -> change(AuthenticationMethodModel.Pin, true)
            UnlockOp.TRUSTED ->
                !trusted.value.also {
                    cutOff()
                    isFree = true
                    waitsForKeyguard = 0
                    trusted.value = true
                }
            UnlockOp.UNTRUSTED ->
                trusted.value.also {
                    trusted.value = false
                    // SharedSceneContainerStartableInteractor.lockWhenDeviceBecomesUntrusted
                    if (it && !entered.value) {
                        cutOff()
                        onMain { entry.tryLockNow("untrusted") }
                    }
                }
            UnlockOp.KEYGUARD_DISABLED ->
                enabled.value.also {
                    cutOff()
                    isFree = true
                    enabled.value = false
                }
            UnlockOp.KEYGUARD_ENABLED ->
                !enabled.value.also {
                    waitsForKeyguard = 0
                    enabled.value = true
                }
            // SecureLockDeviceService locks first and tells SystemUI of the mode after it. Limit: the mode begins only
            // while nothing is under way, since that lock is no part of this event. An unlock that crosses the start
            // of the mode is therefore not judged here.
            UnlockOp.SECURE_LOCK_DEVICE ->
                (secureLock.value || !isOpen && main.queue.isEmpty()).also {
                    if (it) {
                        cutOff()
                        secureLock.value = !secureLock.value
                    }
                }
            // A change of the scene as well: it reaches the state over tasks of the main thread.
            UnlockOp.ENTERS ->
                (isOpen && !entered.value).also {
                    if (it) main.queue.add(Runnable { if (isOpen) entered.value = true })
                }
            UnlockOp.LEAVES -> (!isOpen && entered.value).also { if (it) onMain { leaves() } }
            UnlockOp.TIME -> {
                cutOff()
                now += 600
                true
            }
            UnlockOp.SETTLE -> (!main.isCurrent).also { if (it) settle() }
            UnlockOp.SERVER_LOCKS_CROSSES -> cross(UnlockOp.SERVER_LOCKS)
            UnlockOp.REDEEM_CROSSES -> cross(UnlockOp.REDEEM)
            UnlockOp.SWITCH_CREDENTIAL_CROSSES -> cross(UnlockOp.SWITCH_CREDENTIAL)
            UnlockOp.OWN_CREDENTIAL_CROSSES -> cross(UnlockOp.OWN_CREDENTIAL)
        }

    /** Everything that is under way arrives. */
    private fun settle() {
        crossing.clear()
        do {
            var more = main.next() || background.next()
            more = more || step(UnlockOp.SERVER_ENTERS) || step(UnlockOp.SERVER_MINTS)
            more = more || step(UnlockOp.SWITCH_FINGER_MINTS)
            more = more || step(UnlockOp.REDEEM) || step(UnlockOp.PUBLISH) || step(UnlockOp.SWITCH_STARTS)
            more = more || step(UnlockOp.USER_CHANGES) || step(UnlockOp.SWITCH_COMPLETES) || step(UnlockOp.LEAVES)
        } while (more)
    }

    override fun broken(): String? {
        if (wrong != null) return wrong
        val report = interactor.toKeyguardReport(isLockscreenVisible = false, userId = selected)
        if (!report.isShowing && !isFree && mustLock && report.lockRequest == number && carriedOut < number) {
            return "an open device answers a lock that is still to come"
        }
        if (waitsForKeyguard > carriedOut && report.lockRequest >= waitsForKeyguard) {
            return "a lock is answered that waits until the keyguard is enabled"
        }
        // The exit is what a switch unlocks by. The state of the device would blame it for an own finger as well.
        if (voided != NOBODY && AuthorizedSwitchExit.getTargetUserId() == voided) {
            return "a switch begins its exit after a lock that came before its grant was taken"
        }
        if (main.queue.isNotEmpty() || background.queue.isNotEmpty() || match != null || results.isNotEmpty()) return null
        // During an authorized switch the device is open while the user who is left is still selected, but only
        // by its exit.
        if (isOpen && !isFree && selected !in opened && (switchTo !in opened || !AuthorizedSwitchExit.isActive())) {
            return if (switchTo != NOBODY && selected != switchTo) "a lock leaves the user open whom a switch leaves"
            else "the device is open for a user whom nobody opened"
        }
        if (switchTo != NOBODY) return null
        if (waitsFor != NOBODY && !isOpen) {
            return "an unlock is lost"
        }
        if (interactor.answeredLockRequest.value != number && !(method.value.isSecure && !enabled.value)) {
            return if (method.value.isSecure) "a lock request has no answer"
            else "a lock request has no answer from a user without a lock screen"
        }
        if (biometrics.unlockState.value.isPictureOnly && !AuthorizedSwitchExit.isActive()) {
            return "the picture of a finger outlives its exit"
        }
        if (biometrics.unlockState.value.isPictureOnly && !isOpen) {
            return "the picture of a finger stays on a device that stays locked"
        }
        if (isOpen) {
            cutOff()
        } else {
            // Upstream: a finger counts for its user until its mode is taken back, also after a SIM lock.
            val finger = biometrics.unlockState.value.takeIf { it.source != null && !it.isPictureOnly }?.userId
            opened.retainAll { it == finger }
            isFree = trusted.value || !isSecure
        }
        return null
    }

    private companion object {
        const val OWNER = 0
        const val DECOY = 10
        const val NOBODY = UserHandle.USER_NULL
    }
}

fun main(args: Array<String>) {
    val walks = args.firstOrNull()?.toInt() ?: 100_000
    // One event is several tasks of the main thread; without more of these most walks end before a lock does.
    val tasks = List(12) { UnlockOp.MAIN } + List(4) { UnlockOp.BACKGROUND }
    // An unlock that crosses a lock and nothing else: in all events together these orders are rare.
    val crossing =
        listOf(
            UnlockOp.OWN_CREDENTIAL, UnlockOp.SWITCH_CREDENTIAL, UnlockOp.REDEEM, UnlockOp.PUBLISH, UnlockOp.SWITCH_FINGER,
            UnlockOp.SWITCH_STARTS, UnlockOp.USER_CHANGES, UnlockOp.SERVER_LOCKS, UnlockOp.SERVER_LOCKS,
            UnlockOp.SWITCH_GIVEN_UP, UnlockOp.QUESTION_FAILS, UnlockOp.WRONG_CREDENTIAL, UnlockOp.PRESSED_AGAIN,
        )
    // A check that takes long, with a lock between its start, its mint, its switch and the calls of its redeem.
    val slow =
        listOf(
            UnlockOp.SWITCH_CREDENTIAL_SENT, UnlockOp.SERVER_ENTERS, UnlockOp.SERVER_MINTS, UnlockOp.SWITCH_CREDENTIAL,
            UnlockOp.REDEEM, UnlockOp.PUBLISH, UnlockOp.SWITCH_FINGER_CHECKS, UnlockOp.SWITCH_FINGER_MINTS,
            UnlockOp.SWITCH_STARTS, UnlockOp.USER_CHANGES, UnlockOp.SWITCH_COMPLETES, UnlockOp.SERVER_LOCKS,
            UnlockOp.LOCK_IN_REDEEM,
        ) + List(6) { UnlockOp.MAIN }
    // Requests of the server that a device which stays open has to answer, and that overtake each other (REB-129).
    val requests =
        listOf(UnlockOp.TRUSTED, UnlockOp.ENTERS, UnlockOp.ENTERS) +
            List(3) { UnlockOp.SERVER_LOCKS } + List(3) { UnlockOp.BACKGROUND_LAST } +
            List(2) { UnlockOp.BACKGROUND } + List(6) { UnlockOp.MAIN }
    // The finger of a switch from a dark display, whose unlock nobody takes or takes too late (REB-113).
    val wakes =
        listOf(
            UnlockOp.SLEEPS, UnlockOp.SWITCH_FINGER_WAKES, UnlockOp.SWITCH_STARTS, UnlockOp.USER_CHANGES,
            UnlockOp.SWITCH_COMPLETES, UnlockOp.SECURE_LOCK_DEVICE, UnlockOp.TIME, UnlockOp.TIME, UnlockOp.SERVER_LOCKS,
        ) + List(6) { UnlockOp.MAIN }
    // Dispatchers.Main.immediate, and the setting that turns its immediate runs off.
    val problems =
        listOf(true, false).sumOf { immediate ->
            listOf(UnlockOp.entries + tasks, crossing + tasks, requests, wakes, slow).sumOf {
                StateWalk.run({ Unlocks(immediate) }, it, walks, 30, mapOf())
            }
        }
    exitProcess(if (problems == 0) 0 else 1)
}
