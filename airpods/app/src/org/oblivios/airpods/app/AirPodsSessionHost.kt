// SPDX-License-Identifier: Apache-2.0
package org.oblivios.airpods.app

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import org.oblivios.airpods.ui.AirPodsRecognition
import org.oblivios.airpods.ui.AirPodsUiState
import org.oblivios.airpods.ui.Backoff
import org.oblivios.airpods.ui.SessionSeed

/**
 * Owns the one AirPods session of the process. Every field is touched on the main thread only: the
 * receiver, the service and the session's callbacks (posted) all arrive there. The foreground
 * service exists to keep the process out of the frozen cached state (a cached app does not run);
 * it lives exactly as long as the Bluetooth link to the recognised AirPods.
 */
internal object AirPodsSessionHost {
    private const val TAG = "AirPodsHost"
    private const val SETTLE_MS = 300L

    /** A session that ran this long counts as a working link: the next retry starts at the shortest delay again. */
    private const val STABLE_SESSION_MS = 30_000L
    private const val THIN_CHECK_MS = 10_000L

    private val main = Handler(Looper.getMainLooper())
    private val seedIo = Executors.newSingleThreadExecutor { r -> Thread(r, "AirPodsSeed").apply { isDaemon = true } }
    private val opener: AirPodsSocketOpener = HiddenL2capOpener

    private var appContext: Context? = null
    private var service: AirPodsSessionService? = null
    private var target: BluetoothDevice? = null
    private var connecting: BluetoothDevice? = null
    private var session: AirPodsSession? = null
    private var attempt = 0
    @Volatile private var publishedAt = 0L
    private var audioRestartDone = false
    private var restartingForThin = false
    private var pendingRoutedAway = false
    /** The current session was started with a route-away taken over from the one before it. */
    private var carriedRoute = false
    /** The pair whose battery values and route-away are kept for a restart that is still to report. */
    private var restarting: BluetoothDevice? = null
    private var sinkBeforeSession: AirPodsCommandSink? = null
    private var ears: EarDetectionController? = null
    private var duck: ConversationDuckController? = null
    private var find: FindSoundController? = null
    private val retry = Runnable { connect() }

    /** True while a published session exists. The debug input stays quiet then. */
    @Volatile
    var live = false
        private set

    /** A bonded device that lists the accessory-protocol service. Only a candidate test. */
    fun recognised(device: BluetoothDevice): Boolean =
        try {
            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                false
            } else {
                val uuids = device.uuids?.map { it.toString() }
                AirPodsRecognition.matches(uuids)
            }
        } catch (e: SecurityException) {
            false
        }

    private fun safeIsConnected(device: BluetoothDevice): Boolean =
        try {
            device.isConnected
        } catch (e: SecurityException) {
            false
        }

    /** True when the address is a bonded AirPods (the candidate test of [recognised]); false for anything else or without the grant. */
    fun recognisedAddress(context: Context, address: String): Boolean {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
        return try {
            recognised(adapter.getRemoteDevice(address))
        } catch (e: IllegalArgumentException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /**
     * For the binder thread that answers Settings' request for the page: Settings reads the list of
     * items once, so if the AirPods are connected but the session has not reported the listening mode
     * yet (the process was just started, or the link just came up), wait for it, at most
     * [timeoutMs]. Based on the real link state, not on a flag that could race with the process start.
     */
    fun awaitFirstControls(context: Context, address: String, timeoutMs: Long) {
        if (AirPodsUiState.Feature.LISTENING_MODE in AirPodsStateStore.state.supported) return
        // A session that has reported for this long and still has no listening mode has none to report.
        if (live && SystemClock.elapsedRealtime() - publishedAt >= THIN_CHECK_MS) return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            return
        }
        // A revoked BLUETOOTH_CONNECT makes both calls throw. The exception would travel through Binder to Settings
        // and crash it (found on the device 2026-10-05, AIR-156 d): no grant, nothing to wait for.
        val ready = try {
            device.isConnected && recognised(device)
        } catch (e: SecurityException) {
            false
        }
        if (!ready) return
        val latch = java.util.concurrent.CountDownLatch(1)
        val listener = AirPodsStateStore.Listener { _, new ->
            if (AirPodsUiState.Feature.LISTENING_MODE in new.supported) latch.countDown()
        }
        AirPodsStateStore.addListener(listener)
        try {
            if (AirPodsUiState.Feature.LISTENING_MODE !in AirPodsStateStore.state.supported &&
                latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            ) {
                // The settings arrive as one burst a few milliseconds apart; let the rest of it land
                // (a page laid out between the mode and the conversation awareness frame lacks a row).
                Thread.sleep(SETTLE_MS)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            AirPodsStateStore.removeListener(listener)
        }
    }

    /** The BR/EDR link of a bonded device came up (receiver). */
    fun onLinkUp(context: Context, device: BluetoothDevice, resetRestart: Boolean = true) {
        appContext = context.applicationContext
        if (!recognised(device)) return
        val current = target
        if (current != null && !current.address.equals(device.address, ignoreCase = true)) {
            if (session != null || connecting != null || safeIsConnected(current)) {
                Log.i(TAG, "link up ignored: another pair is active")
                return
            }
        }
        Log.i(TAG, "link up, session " + (if (session != null) "exists" else "none"))
        val previous = target
        target = device
        if (restarting != null && !keepsValuesFor(device.address)) abandonRestart()
        attempt = 0
        if (resetRestart) audioRestartDone = false
        if (!startForegroundHost(context.applicationContext) && session == null && connecting == null) {
            target = previous
        }
    }

    private fun startForegroundHost(context: Context): Boolean =
        try {
            context.startForegroundService(Intent(context, AirPodsSessionService::class.java))
            true
        } catch (e: RuntimeException) {
            // For example the foreground-service start rule or a missing BLUETOOTH_CONNECT grant.
            Log.w(TAG, "foreground service not started: " + e.javaClass.simpleName)
            false
        }

    /**
     * An audio profile (A2DP or hands-free) of this address connected (receiver). The pair sends its full settings
     * burst only while the phone holds it as an audio device (protocol facts, "When the pair reports its settings"),
     * and re-requesting notifications resends none of it. A session that started before the audio connected got
     * the thin burst (no listening mode, no conversation awareness) and would show a page without them until the
     * link drops: restart it once, now that the audio is connected. The burst of a session that started just before
     * the audio connected can still be full, so the check waits [THIN_CHECK_MS] (the settings arrived 4 to 9 s
     * after the start on `lynx`) and restarts only when the listening mode is still missing.
     */
    fun onAudioConnected(context: Context, device: BluetoothDevice) {
        if (session == null) {
            // A first pairing: the bond completes before the service discovery has delivered the UUIDs, so the link-up
            // of that moment did not recognise the pair. The audio profiles connect after the discovery.
            if (target == null) onLinkUp(context, device, resetRestart = false)
            return
        }
        val t = target ?: return
        if (audioRestartDone || !t.address.equals(device.address, ignoreCase = true)) return
        main.removeCallbacks(thinCheck)
        main.postDelayed(thinCheck, THIN_CHECK_MS)
    }

    private val thinCheck = Runnable {
        val s = session ?: return@Runnable
        val state = AirPodsStateStore.state
        if (audioRestartDone || !state.isConnected || AirPodsUiState.Feature.LISTENING_MODE in state.supported) {
            return@Runnable
        }
        audioRestartDone = true
        restartingForThin = true
        Log.i(TAG, "audio connected, the session still has no settings: restarting it")
        s.close()
    }

    /** The link or the bond of this address is gone (receiver). */
    fun onLinkDown(address: String) {
        val t = target ?: return
        if (!t.address.equals(address, ignoreCase = true)) return
        Log.i(TAG, "link down, session " + (if (session != null) "open, closing" else "none"))
        target = null
        connecting = null
        restartingForThin = false
        abandonRestart()
        main.removeCallbacks(retry)
        main.removeCallbacks(thinCheck)
        val s = session
        if (s != null) s.close() else stopService()
    }

    /** A process start finds the AirPods already connected (for example after the process was killed). */
    fun resume(context: Context) {
        appContext = context.applicationContext
        if (target != null || session != null || connecting != null) return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val bonded = try {
            adapter.bondedDevices
        } catch (e: SecurityException) {
            return
        }
        for (device in bonded) {
            if (safeIsConnected(device)) {
                onLinkUp(context, device)
                if (target != null) break
            }
        }
    }

    fun onServiceStarted(svc: AirPodsSessionService) {
        appContext = svc.applicationContext
        service = svc
        connect()
    }

    fun onServiceStartFailed() {
        if (session == null && connecting == null) {
            target = null
            restartingForThin = false
            abandonRestart()
            main.removeCallbacks(retry)
            main.removeCallbacks(thinCheck)
        }
    }

    fun onServiceStopped(svc: AirPodsSessionService) {
        if (service === svc) service = null
    }

    // ObliviOS (ADR-372): every broadcast carries its own BluetoothDevice object, so the pair is compared by address.
    private fun isTarget(device: BluetoothDevice): Boolean =
        target?.address?.equals(device.address, ignoreCase = true) == true

    private fun connect() {
        val device = target
        if (device == null) {
            stopService()
            return
        }
        if (session != null || connecting != null) return
        val svc = service
        if (svc == null) {
            // Never start a session without controllers: re-request the foreground service first.
            val ctx = appContext
            if (ctx == null || !startForegroundHost(ctx)) {
                target = null
                abandonRestart()
            }
            return
        }
        val ctx = svc.applicationContext
        val address = device.address.uppercase()
        connecting = device
        seedIo.execute {
            // Register the identity and read the five SharedPreferences files off the main thread.
            val registered = try {
                device.setAirPodsIdentity(true)
            } catch (e: SecurityException) {
                main.post {
                    if (connecting === device) connecting = null
                    if (isTarget(device)) {
                        Log.w(TAG, "identity registration not allowed")
                        target = null
                        abandonRestart()
                        stopService()
                    }
                }
                return@execute
            }
            if (!registered) {
                main.post {
                    if (connecting === device) connecting = null
                    if (isTarget(device)) retryOrStop(device)
                }
                return@execute
            }
            val earDetection = EarDetectionStore.read(ctx, address)
            val case = CaseBatteryStore.read(ctx, address)
            val seed = SessionSeed(
                earDetection,
                DuckLevelStore.read(ctx),
                case.first,
                case.second,
                PressAndHoldStore.read(ctx, address),
                ControlStore.readAll(ctx, address),
            )
            main.post {
                if (connecting !== device) return@post
                connecting = null
                if (!isTarget(device) || session != null) return@post
                val liveSvc = service
                if (liveSvc == null) {
                    if (!startForegroundHost(ctx)) {
                        target = null
                        abandonRestart()
                    }
                    return@post
                }
                val appCtx = liveSvc.applicationContext
                if (isDebuggableBuild()) Log.d(TAG, "seeded controls " + seed.controls())
                val s = AirPodsSession(device, address, opener, seed, listener)
                session = s
                val carryRoute = pendingRoutedAway
                pendingRoutedAway = false
                carriedRoute = carryRoute
                ears = EarDetectionController(appCtx, device, earDetection, carryRoute)
                // The conversation awareness switch value arrives with the AirPods' first reports; the controller
                // follows the state store from then on, so it starts with the switch off.
                duck = ConversationDuckController(appCtx, device, false)
                find = FindSoundController(appCtx, device.address, ears)
                s.start()
            }
        }
    }

    private val listener = object : AirPodsSession.Listener {
        override fun onPublished(session: AirPodsSession) {
            main.post {
                if (this@AirPodsSessionHost.session !== session) return@post
                // The backoff is not reset here: a peer that sends one frame and closes would be retried every 2 s
                // for as long as the link is up. ended() resets it after a session that lasted (STABLE_SESSION_MS).
                publishedAt = SystemClock.elapsedRealtime()
                live = true
                restarting = null
                sinkBeforeSession = AirPodsCommands.sink
                AirPodsCommands.sink = SessionCommandSink(session, appContext, find)
            }
        }

        override fun onEars(session: AirPodsSession, inEar: Int) {
            main.post {
                if (this@AirPodsSessionHost.session === session) {
                    ears?.onEars(inEar)
                    find?.onEars(inEar)
                    if (inEar == 0) duck?.onPodsOut()
                }
            }
        }

        override fun onConversation(session: AirPodsSession, level: Int) {
            main.post {
                if (this@AirPodsSessionHost.session === session) duck?.onLevel(level)
            }
        }

        override fun onEnded(session: AirPodsSession, reason: AirPodsSession.Reason) {
            main.post { ended(session, reason) }
        }
    }

    private fun ended(ended: AirPodsSession, reason: AirPodsSession.Reason) {
        if (session !== ended) return
        main.removeCallbacks(thinCheck)
        main.removeCallbacks(retry)
        if (live && SystemClock.elapsedRealtime() - publishedAt >= STABLE_SESSION_MS) attempt = 0
        val device = target
        val thinRestart = restartingForThin && reason == AirPodsSession.Reason.CLOSED_BY_US
        // A restart that failed before its first report: the pods may still lie in the case, so the route-away
        // stays while another try follows. The last try gives the route back.
        val failedRestart = carriedRoute && !live && device != null && safeIsConnected(device) &&
            Backoff.canRetry(attempt) && reason != AirPodsSession.Reason.CLOSED_BY_US &&
            reason != AirPodsSession.Reason.UNSUPPORTED && reason != AirPodsSession.Reason.PEER_MISBEHAVED
        val preserveRoute = device != null && (thinRestart || failedRestart)
        restartingForThin = false
        carriedRoute = false
        if (preserveRoute) {
            restarting = device
            pendingRoutedAway = ears?.endForRestart() ?: false
        } else {
            abandonRestart()
            ears?.end()
        }
        ears = null
        duck?.end()
        duck = null
        find?.end()
        find = null
        session = null
        if (live) {
            live = false
            AirPodsCommands.sink = sinkBeforeSession ?: AirPodsCommands.sink
        }
        AirPodsStateStore.update(AirPodsUiState.DISCONNECTED)
        Log.i(TAG, "session ended: $reason")
        when (reason) {
            // We closed it because the link went down or thinCheck restarted it; if target is still set, reconnect.
            AirPodsSession.Reason.CLOSED_BY_US -> if (device == null) stopService() else connect()
            AirPodsSession.Reason.UNSUPPORTED,
            AirPodsSession.Reason.PEER_MISBEHAVED -> {
                target = null
                pendingRoutedAway = false
                stopService()
            }
            AirPodsSession.Reason.CONNECT_FAILED,
            AirPodsSession.Reason.NO_FRAME,
            AirPodsSession.Reason.STREAM_ENDED -> if (device == null) stopService() else retryOrStop(device)
        }
    }

    /** Retries with a growing delay while the link is still up; otherwise the service stops. */
    private fun retryOrStop(device: BluetoothDevice) {
        val connected = try {
            device.isConnected
        } catch (e: SecurityException) {
            false
        }
        if (!connected) {
            target = null
            abandonRestart()
            stopService()
            return
        }
        if (!Backoff.canRetry(attempt)) {
            Log.w(TAG, "giving up retries on this link after $attempt attempts")
            target = null
            abandonRestart()
            stopService()
            return
        }
        main.postDelayed(retry, Backoff.delayMs(attempt++))
    }

    /** True while a restart of this pair's session is pending: its battery values stay on show. */
    fun keepsValuesFor(address: String): Boolean = restarting?.address?.equals(address, ignoreCase = true) == true

    /** The restart will not come: clear the kept values and give the pods their route back. */
    private fun abandonRestart() {
        val device = restarting ?: return
        restarting = null
        AirPodsRuntime.onRestartAbandoned(device.address)
        if (!pendingRoutedAway) return
        pendingRoutedAway = false
        seedIo.execute {
            try {
                device.setAirPodsAudioRoute(false)
            } catch (e: SecurityException) {
                Log.w(TAG, "the route could not be given back")
            }
        }
    }

    private fun stopService() {
        val svc = service ?: return
        service = null
        svc.stopSelf()
    }
}
