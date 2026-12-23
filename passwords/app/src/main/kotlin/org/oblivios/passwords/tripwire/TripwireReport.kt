// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.tripwire

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent

/**
 * Tells Tripwire that a decoy login was offered to or filled into an app. The app holds no privilege (ADR-185): the
 * broadcast goes to the system only and carries the identity of the sender, which the receiver checks. It names the
 * app and nothing of the login.
 */
object TripwireReport {
    private const val ACTION = "org.oblivios.action.TRIPWIRE_PASSWORDS_DECOY"
    private const val EXTRA_PACKAGE = "org.oblivios.extra.TARGET_PACKAGE"
    private const val EXTRA_FILLED = "org.oblivios.extra.FILLED"

    fun send(context: Context, targetPackage: String, filled: Boolean) {
        val intent = Intent(ACTION)
            .setPackage("android")
            .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
            .putExtra(EXTRA_PACKAGE, targetPackage)
            .putExtra(EXTRA_FILLED, filled)
        context.sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
    }
}
