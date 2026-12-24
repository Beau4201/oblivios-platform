// SPDX-License-Identifier: Apache-2.0
package org.oblivios.airpods.app

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.oblivios.airpods.ui.AirPodsUiState
import org.oblivios.airpods.ui.EarDetectionPolicy
import org.oblivios.airpods.ui.EarDetectionPolicy.Action

/**
 * Acts on the AirPods' placement report like an iPhone with Automatic Ear Detection on (ADR-125):
 * the rules are in [EarDetectionPolicy]; this class only executes them. Pausing and resuming use
 * the media key, which any app may send; moving the audio to the phone and back uses the one narrow
 * platform call [BluetoothDevice.setAirPodsAudioRoute]. Everything runs on one worker thread, in
 * order. Reports are coalesced to the latest value and batches are at least [MIN_GAP_MS] apart, so a
 * peer that floods reports cannot make the phone flap. One controller per session; [end] restores
 * the route and stops the worker.
 */
internal class EarDetectionController(
    context: Context,
    private val device: BluetoothDevice,
    enabled: Boolean,
    initiallyRoutedAway: Boolean = false,
) : AirPodsStateStore.Listener {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val policy = EarDetectionPolicy(enabled, initiallyRoutedAway)
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "AirPodsEars").apply { isDaemon = true } }
    private val latest = AtomicInteger(NONE)
    private val ended = AtomicBoolean(false)

    // Worker thread only.
    private var lastPlayKeyMs = -PLAY_SETTLE_MS

    // The pods became the active audio device (see EarDetectionPolicy.onAudioActive). The sender is the Bluetooth process.
    private val appContext = context.applicationContext
    private val activeDeviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val changed = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
            if (changed.address == device.address) submit { execute(policy.onAudioActive()) }
        }
    }

    init {
        AirPodsStateStore.addListener(this)
        appContext.registerReceiver(
            activeDeviceReceiver,
            IntentFilter().apply {
                addAction(BluetoothA2dp.ACTION_ACTIVE_DEVICE_CHANGED)
                addAction(BluetoothHeadset.ACTION_ACTIVE_DEVICE_CHANGED)
            },
            Context.RECEIVER_EXPORTED,
        )
        submit { execute(policy.onSessionReady()) }
    }

    /** The number of pods in the ears (0 to 2), from the session thread. */
    fun onEars(inEar: Int) {
        latest.set(inEar)
        submit { drain() }
    }

    /** The user turned the switch on the page on or off. */
    override fun onStateChanged(old: AirPodsUiState, new: AirPodsUiState) {
        if (new.isConnected && new.earDetection != old.earDetection) {
            submit { execute(policy.setEnabled(new.earDetection)) }
        }
    }

    /**
     * "Play sound" starts (ADR-134): the route we removed is put back before the tone, and kept until
     * [endFind]. Waits for the route call, at most [FIND_WAIT_S] seconds; false when it did not finish.
     */
    fun beginFind(): Boolean {
        if (ended.get()) return false
        return try {
            worker.submit(Callable { execute(policy.startFind()); true }).get(FIND_WAIT_S, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (e: ExecutionException) {
            false
        } catch (e: TimeoutException) {
            false
        } catch (e: RejectedExecutionException) {
            false
        }
    }

    /** "Play sound" ended: the route goes away again when both pods are still out and the switch is on. */
    fun endFind() {
        submit { execute(policy.endFind()) }
    }

    /** The session is over: restore a route we removed, then stop. */
    fun end() {
        if (!ended.compareAndSet(false, true)) return
        AirPodsStateStore.removeListener(this)
        try {
            appContext.unregisterReceiver(activeDeviceReceiver)
        } catch (e: IllegalArgumentException) {
            // already unregistered
        }
        try {
            worker.execute { execute(policy.end()) }
        } catch (e: RejectedExecutionException) {
            // already shut down
        }
        worker.shutdown()
    }

    /**
     * The session is closing for an immediate restart (thinCheck): stop without putting out-of-ear
     * pods back on audio, and return whether the stack currently holds a route-away for them.
     */
    fun endForRestart(): Boolean {
        if (!ended.compareAndSet(false, true)) return false
        AirPodsStateStore.removeListener(this)
        try {
            appContext.unregisterReceiver(activeDeviceReceiver)
        } catch (e: IllegalArgumentException) {
            // already unregistered
        }
        worker.shutdownNow()
        // A route call in flight decides whether the stack holds a route-away: let it answer first.
        try {
            worker.awaitTermination(RESTART_WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val wasRouted = policy.isRoutedAway()
        policy.endForRestart()
        return wasRouted
    }

    private fun submit(task: Runnable) {
        if (ended.get()) return
        try {
            worker.execute(task)
        } catch (e: RejectedExecutionException) {
            // ended in the meantime
        }
    }

    private fun drain() {
        val count = latest.getAndSet(NONE)
        if (count == NONE) return
        Log.i(TAG, "pods in ears: $count")
        execute(policy.onEars(count))
        try {
            Thread.sleep(MIN_GAP_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun execute(actions: List<Action>) {
        if (actions.isEmpty()) return
        // Logged on every build (no address, only what was decided): the defects of this controller come rarely and
        // cannot be reproduced on demand, so a user build has to keep the evidence (AIR-205 to AIR-207).
        Log.i(TAG, "actions $actions")
        for (action in actions) {
            when (action) {
                Action.PAUSE_RESUMABLE -> if (pauseIfPlaying()) policy.notePaused()
                Action.PAUSE_FINAL -> {
                    pauseIfPlaying()
                    waitUntilSilent()
                }
                Action.RESUME -> {
                    // The policy returns RESUME only for a pause of ours, so isMusicActive is not a
                    // gate here: an app keeps its stream open for about 12 s after a pause (measured
                    // 2026-10-03), so it still reads "active" and the resume was skipped. A play key
                    // sent to a session that already plays does nothing.
                    lastPlayKeyMs = SystemClock.uptimeMillis()
                    sendKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                }
                Action.ROUTE_AWAY -> route(true)
                Action.ROUTE_BACK -> route(false)
                Action.ROUTE_BACK_IF_LINKED -> {
                    // The link may be dropping right now: wait until its state has settled.
                    try {
                        Thread.sleep(LINK_SETTLE_MS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    if (isLinked()) route(false)
                }
            }
        }
    }

    /**
     * isMusicActive lags behind a play key: the stream turns active about 2 s later (measured), so
     * for [PLAY_SETTLE_MS] after our own play key the music counts as playing.
     */
    private fun isPlaying(): Boolean =
        audio.isMusicActive || SystemClock.uptimeMillis() - lastPlayKeyMs < PLAY_SETTLE_MS

    private fun pauseIfPlaying(): Boolean {
        if (!isPlaying()) return false
        sendKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
        return true
    }

    /**
     * The pause key is asynchronous; give it up to 0.5 s so no sound slips out of the speaker. The players are asked,
     * not isMusicActive: that stays true for about 12 s after a pause. An app without MODIFY_AUDIO_ROUTING is given
     * the active players only.
     */
    private fun waitUntilSilent() {
        repeat(SILENCE_POLLS) {
            if (audio.activePlaybackConfigurations.none { it.audioAttributes.usage in MUSIC_USAGES }) return
            try {
                Thread.sleep(SILENCE_POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun sendKey(code: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    // A refused check counts as linked: failing to restore the route leaves the worn pods silent.
    private fun isLinked(): Boolean =
        try {
            device.isConnected
        } catch (e: SecurityException) {
            true
        }

    private fun route(away: Boolean) {
        val ok = try {
            device.setAirPodsAudioRoute(away)
        } catch (e: SecurityException) {
            false
        }
        if (!ok) {
            Log.w(TAG, "audio route change refused, away=$away")
            if (away) policy.onRouteAwayFailed() else policy.onRouteBackFailed()
        }
    }

    private companion object {
        const val TAG = "AirPodsEars"
        const val NONE = -1
        const val MIN_GAP_MS = 100L
        val MUSIC_USAGES = setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)
        const val SILENCE_POLLS = 20
        const val SILENCE_POLL_MS = 25L
        const val PLAY_SETTLE_MS = 3000L
        // The audio profiles disconnected 37 to 39 ms after the AAP stream ended (two captures); one second is generous.
        const val LINK_SETTLE_MS = 1000L
        const val FIND_WAIT_S = 3L
        const val RESTART_WAIT_MS = 1000L
    }
}
