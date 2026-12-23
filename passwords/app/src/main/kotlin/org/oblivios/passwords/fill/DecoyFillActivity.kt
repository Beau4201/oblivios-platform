// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.fill

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import org.oblivios.passwords.PasswordsApplication
import org.oblivios.passwords.R
import org.oblivios.passwords.SecureActivity
import org.oblivios.passwords.tripwire.TripwireReport

/**
 * The step between a tap on a decoy login and the fill (ADR-473): the decoy opens nothing, so no unlock is asked; the
 * step exists so that the fill is counted when it happens. It shows nothing and ends at once.
 */
class DecoyFillActivity : SecureActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext as PasswordsApplication
        val decoy = intent.data?.takeIf { it.scheme == SCHEME }?.schemeSpecificPart?.let { app.decoys.of(it) }
        if (decoy == null) {
            setResult(Activity.RESULT_CANCELED)
        } else {
            val label = RemoteViews(packageName, R.layout.pm_dataset).apply {
                setTextViewText(R.id.pm_label, getString(R.string.pm_decoy_label, decoy.username))
            }
            val builder = Dataset.Builder()
            ids(FillAuthActivity.EXTRA_USERNAME_IDS).forEach { DatasetFactory.setField(builder, it, AutofillValue.forText(decoy.username), label, null) }
            ids(FillAuthActivity.EXTRA_PASSWORD_IDS).forEach { DatasetFactory.setField(builder, it, AutofillValue.forText(decoy.password), label, null) }
            setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build()))
            TripwireReport.send(this, decoy.packageName, filled = true)
        }
        finish()
    }

    private fun ids(extra: String): List<AutofillId> = intent.getParcelableArrayListExtra(extra, AutofillId::class.java).orEmpty()

    companion object {
        const val SCHEME = "oblivios-decoy"
    }
}
