// SPDX-License-Identifier: Apache-2.0
package org.oblivios.airpods.app

import android.app.Application
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process

/**
 * Build.IS_DEBUGGABLE is @hide (@UnsupportedAppUsage) and not in the system API stubs, which the
 * first compile of this code showed. Build.TYPE is public and is "user" on a release build.
 */
internal fun isDebuggableBuild(): Boolean = Build.TYPE != "user"

/**
 * The app works only for the system user (the owner). The default grant of BLUETOOTH_CONNECT reaches every user, and
 * the Duress decoy user must not show or drive the owner's AirPods.
 */
internal fun runsInThisUser(): Boolean = Process.myUserHandle().isSystem

/** Wires the process once: the metadata writer, and the debug input in debuggable builds only. */
object AirPodsRuntime {
    private const val ADDRESS_CHARS = 17
    private var writer: AirPodsMetadataWriter? = null

    @Synchronized
    fun start(context: Context) {
        if (!runsInThisUser() || writer != null) return
        val app = context.applicationContext
        writer = AirPodsMetadataWriter(app).also { AirPodsStateStore.addListener(it) }
        AirPodsStateStore.addListener(CaseBatteryRecorder(app))
        // ADR-277: no connection sheet. A new task over the app in use sent a fullscreen video to picture-in-picture.
        registerBondReceiver(app)
        if (isDebuggableBuild()) DebugStateObserver(app).start()
        // A process that starts while the AirPods are connected (it was killed, or Settings bound us)
        // has to find the link itself: no connection event will come for a link that is already up.
        Handler(Looper.getMainLooper()).post {
            forgetUnbonded(app)
            AirPodsSessionHost.resume(app)
        }
    }

    /**
     * A bond removed while this process was not running sent its broadcast to nobody: forget every stored address
     * that is no longer bonded. Only with Bluetooth on, which is when the list of bonds is complete.
     */
    private fun forgetUnbonded(app: Context) {
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val bonded = try {
            if (adapter.state != BluetoothAdapter.STATE_ON) return
            adapter.bondedDevices.mapTo(HashSet()) { it.address.uppercase() }
        } catch (e: SecurityException) {
            return
        }
        // Every per-device key starts with the address.
        val stored = listOf(CaseBatteryStore.FILE, ControlStore.FILE, EarDetectionStore.FILE, PressAndHoldStore.FILE)
            .flatMap { app.getSharedPreferences(it, Context.MODE_PRIVATE).all.keys }
            .mapTo(HashSet()) { it.take(ADDRESS_CHARS) }
        for (address in stored - bonded) {
            if (BluetoothAdapter.checkBluetoothAddress(address)) onUnbonded(app, address)
        }
        // Settings' icon grant can exist for a pair that never had a stored value.
        synchronized(this) { writer?.revokeWithoutPair() }
    }

    @Synchronized
    fun onRestartAbandoned(address: String) {
        writer?.dropBattery(address)
    }

    /** A connection or bond event: repeat any metadata write that did not succeed before. */
    @Synchronized
    fun onConnectionEvent() {
        writer?.retry()
    }

    /**
     * The bond of this address is gone: the metadata the platform held for it is gone too, and the stored values never
     * outlive the bond. Called from [registerBondReceiver] on the main thread.
     */
    @Synchronized
    private fun onUnbonded(app: Context, address: String) {
        AirPodsSessionHost.onLinkDown(address)
        writer?.forget(address)
        CaseBatteryStore.forget(app, address)
        PressAndHoldStore.forget(app, address)
        ControlStore.forget(app, address)
        EarDetectionStore.forget(app, address)
    }

    /**
     * BOND_STATE_CHANGED cannot go to the manifest receiver: the system skips it for an app in the background
     * ("Background execution not allowed", seen in `dumpsys activity broadcasts` on `lynx`, while the ACL and the audio
     * profile broadcasts are delivered). A receiver registered by the running process is not subject to that. It is
     * the same protected broadcast the Bluetooth process sends with the BLUETOOTH_CONNECT receiver permission.
     */
    private fun registerBondReceiver(app: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // The process may have started with Bluetooth off, when the bonds were not known.
                if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                    if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_ON) {
                        forgetUnbonded(app)
                    }
                    return
                }
                val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                if (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR) == BluetoothDevice.BOND_NONE) {
                    onUnbonded(app, device.address)
                }
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
    }
}

class AirPodsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AirPodsRuntime.start(this)
    }
}

/**
 * Starts our process and the session when a bonded AirPods' Bluetooth link comes up or goes away.
 * All of them are protected broadcasts that only the system can send, and the Bluetooth process
 * sends the link and profile ones as its own uid, so the receiver has to be exported. Only the BR/EDR link counts: the
 * AirPods also have an LE link that comes and goes on its own.
 */
class ConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!runsInThisUser()) return
        // The receiver is exported (the Bluetooth process sends as its own uid); an explicit broadcast of any other
        // action from another app must not run binder calls on the main thread.
        if (intent.action !in HANDLED_ACTIONS) return
        AirPodsRuntime.start(context)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            AirPodsSessionHost.resume(context.applicationContext)
            AirPodsRuntime.onConnectionEvent()
            return
        }
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED ->
                if (isBredr(intent)) {
                    AirPodsSessionHost.onLinkUp(context.applicationContext, device)
                    AirPodsRuntime.onConnectionEvent()
                }
            BluetoothDevice.ACTION_ACL_DISCONNECTED ->
                if (isBredr(intent)) AirPodsSessionHost.onLinkDown(device.address)
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED ->
                if (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED) == BluetoothProfile.STATE_CONNECTED) {
                    AirPodsSessionHost.onAudioConnected(context.applicationContext, device)
                    AirPodsRuntime.onConnectionEvent()
                }
        }
    }

    private companion object {
        val HANDLED_ACTIONS = setOf(
            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
        )
    }

    private fun isBredr(intent: Intent): Boolean =
        intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO) == BluetoothDevice.TRANSPORT_BREDR
}
