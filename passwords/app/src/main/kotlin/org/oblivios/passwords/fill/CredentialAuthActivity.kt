// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.fill

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.credentials.GetCredentialResponse
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.PendingIntentHandler
import org.oblivios.passwords.PasswordsApplication
import org.oblivios.passwords.SecureActivity
import org.oblivios.passwords.tripwire.TripwireReport

/**
 * The step of the Credential Manager between a tap and the answer. Without an entry id it only opens the vault and
 * answers with the list of accounts; with one it opens the vault and answers with that account's password credential.
 */
class CredentialAuthActivity : SecureActivity() {
    private val app get() = applicationContext as PasswordsApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A decoy login opens nothing, so it is answered without an unlock (ADR-473).
        if (intent.data?.scheme == DecoyFillActivity.SCHEME) return answerDecoy()
        UnlockFlow.run(this, app.session, forFill = true, onOpened = ::answer, onCancel = ::cancel)
    }

    /** The decoy of the app that asks, as the system names it, never of the one the intent names. */
    private fun answerDecoy() {
        val caller = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)?.callingAppInfo?.packageName
        val decoy = caller?.let { app.decoys.of(it) } ?: return cancel()
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PasswordCredential(decoy.username, decoy.password)))
        TripwireReport.send(this, decoy.packageName, filled = true)
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun answer() {
        val result = Intent()
        val entryId = intent.getStringExtra(EXTRA_ENTRY)?.let(::unhex)
        if (entryId != null) {
            val entry = app.repository.get(entryId)
            if (entry == null) {
                PendingIntentHandler.setGetCredentialException(result, GetCredentialUnknownException())
            } else {
                try {
                    PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PasswordCredential(entry.username, String(entry.password))))
                    app.repository.markFilled(entryId, System.currentTimeMillis())
                } finally {
                    entry.wipe()
                }
            }
        } else {
            val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) ?: return cancel()
            val option = request.beginGetCredentialOptions.filterIsInstance<BeginGetPasswordOption>().firstOrNull() ?: return cancel()
            val pkg = request.callingAppInfo?.packageName ?: return cancel()
            val origin = app.originPolicy.resolve(pkg, null) as? Origin.App ?: return cancel() // a browser is never an app (P-04)
            val response = BeginGetCredentialResponse.Builder()
            app.repository.accounts(null, origin.packageName).orEmpty().forEach { a ->
                val hex = a.entryId.joinToString("") { "%02x".format(it) }
                // The entry id is also the data of the intent: PendingIntents are told apart by data and never by extras, so two
                // ids with the same 32-bit hash (the request code) cannot share one and answer with each other's password.
                val pending = android.app.PendingIntent.getActivity(
                    this, a.entryId.contentHashCode(),
                    Intent(this, CredentialAuthActivity::class.java).setData(android.net.Uri.fromParts("oblivios-entry", hex, null)).putExtra(EXTRA_ENTRY, hex),
                    android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
                )
                response.addCredentialEntry(PasswordCredentialEntry.Builder(this, a.username.ifEmpty { getString(org.oblivios.passwords.R.string.pm_chip_generic) }, pending, option).build())
            }
            PendingIntentHandler.setBeginGetCredentialResponse(result, response.build())
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    private fun cancel() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    private fun unhex(s: String): ByteArray? =
        if (s.length == 32 && s.all { it in '0'..'9' || it in 'a'..'f' }) ByteArray(16) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() } else null

    companion object {
        const val EXTRA_ENTRY = "org.oblivios.passwords.extra.ENTRY"
    }
}
