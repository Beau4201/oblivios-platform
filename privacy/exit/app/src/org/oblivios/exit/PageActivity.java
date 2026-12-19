// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.view.MenuItem;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;

/**
 * A page of Compartments or Tripwire in the frame of the pages of Settings (ADR-483): the collapsing toolbar with its back arrow
 * and a one-line title. The back arrow of the toolbar reaches the activity as the home item, which the base class leaves to the
 * activity, so it ends the page here once for every page.
 */
abstract class PageActivity extends CollapsingToolbarBaseActivity {
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
