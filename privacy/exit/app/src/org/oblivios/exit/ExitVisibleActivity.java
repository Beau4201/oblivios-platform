// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.os.Bundle;
import android.view.View;

import androidx.fragment.app.FragmentActivity;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

/**
 * "What stays visible" (ADR-206, ADR-208): what an app can still learn about this phone, as read-only icon rows. The page reads
 * no state and calls no service; the texts are fixed and a row is removed in the change that closes it.
 */
public final class ExitVisibleActivity extends FragmentActivity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.visible_activity);
    }

    public static final class VisibleFragment extends SetupPageFragment {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(ctx);
            setPreferenceScreen(screen);
            int[][] rows = {
                {R.drawable.ic_globe_24, R.string.identity_visible_address_title, R.string.identity_visible_address_summary},
                {R.drawable.ic_device_24, R.string.identity_visible_model_title, R.string.identity_visible_model_summary},
                {R.drawable.ic_apps_24, R.string.identity_visible_installed_title, R.string.identity_visible_installed_summary},
                {R.drawable.ic_play_24, R.string.identity_visible_processes_title, R.string.identity_visible_processes_summary},
                {R.drawable.ic_clock_24, R.string.identity_visible_uptime_title, R.string.identity_visible_uptime_summary},
                {R.drawable.ic_folder_24, R.string.identity_visible_downloads_title, R.string.identity_visible_downloads_summary},
                {R.drawable.ic_edit_24, R.string.identity_visible_input_title, R.string.identity_visible_input_summary},
            };
            PreferenceCategory group = group(ctx);
            screen.addPreference(group);
            for (int[] r : rows) {
                group.addPreference(ExitSettingsActivity.note(ctx, r[0], r[1], r[2]));
            }
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            header(R.drawable.ic_eye_24, R.string.identity_visible_title);
            description(R.string.identity_visible_intro);
        }
    }
}
