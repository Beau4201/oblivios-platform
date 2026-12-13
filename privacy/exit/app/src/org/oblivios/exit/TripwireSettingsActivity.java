// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.tripwire.TripwireSettings;
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.widget.FooterPreference;

/**
 * Tripwire settings page inside Compartments (ADR-449): optional history toggle,
 * retention window (1 to 90 days), default invisible bait toggle, and clear-all action.
 */
public final class TripwireSettingsActivity extends CollapsingToolbarBaseActivity {
    private static final int[] RETENTION_CHOICES = {1, 7, 14, 30, 90};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_settings_activity);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static final class SettingsFragment extends CalmPreferenceFragment {
        private TripwireClient tripwire;
        private final ProfileClient.Reader<TripwireSettings> reader =
                new ProfileClient.Reader<>(this::read, this::render);

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            tripwire = TripwireClient.find();
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(ctx));
        }

        @Override
        public void onStart() {
            super.onStart();
            reader.run();
        }

        private TripwireSettings read() {
            TripwireSettings s = tripwire.getSettings();
            if (s != null) {
                return s;
            }
            TripwireSettings fallback = new TripwireSettings();
            fallback.historyEnabled = false;
            fallback.retentionDays = 7;
            fallback.defaultBaitEnabled = true;
            return fallback;
        }

        private void render(TripwireSettings s) {
            Context ctx = getContext();
            if (ctx == null) {
                return;
            }
            PreferenceScreen screen = getPreferenceScreen();
            screen.removeAll();

            PreferenceCategory histCat = category(ctx, R.string.tripwire_history_category);
            screen.addPreference(histCat);

            SwitchPreferenceCompat histSwitch = new SwitchPreferenceCompat(ctx);
            histSwitch.setPersistent(false);
            histSwitch.setTitle(R.string.tripwire_history_title);
            histSwitch.setSummary(R.string.tripwire_history_summary);
            histSwitch.setChecked(s.historyEnabled);
            histSwitch.setOnPreferenceChangeListener((p, v) -> {
                boolean on = (Boolean) v;
                ProfileClient.write(() -> tripwire.setHistory(on, s.retentionDays), ok -> reader.run());
                return false;
            });
            histCat.addPreference(histSwitch);

            if (s.historyEnabled) {
                ListPreference daysPref = new ListPreference(ctx);
                daysPref.setPersistent(false);
                daysPref.setKey("tripwire_retention_days");
                daysPref.setTitle(R.string.tripwire_retention_title);
                daysPref.setDialogTitle(R.string.tripwire_retention_title);
                CharSequence[] entries = new CharSequence[RETENTION_CHOICES.length];
                CharSequence[] values = new CharSequence[RETENTION_CHOICES.length];
                for (int i = 0; i < RETENTION_CHOICES.length; i++) {
                    entries[i] = getString(R.string.tripwire_retention_days, RETENTION_CHOICES[i]);
                    values[i] = Integer.toString(RETENTION_CHOICES[i]);
                }
                daysPref.setEntries(entries);
                daysPref.setEntryValues(values);
                daysPref.setValue(Integer.toString(s.retentionDays));
                daysPref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
                daysPref.setOnPreferenceChangeListener((p, v) -> {
                    int days = Integer.parseInt((String) v);
                    ProfileClient.write(() -> tripwire.setHistory(true, days), ok -> reader.run());
                    return false;
                });
                histCat.addPreference(daysPref);
            }

            PreferenceCategory baitCat = category(ctx, R.string.tripwire_decoys_category);
            screen.addPreference(baitCat);

            SwitchPreferenceCompat baitSwitch = new SwitchPreferenceCompat(ctx);
            baitSwitch.setPersistent(false);
            baitSwitch.setTitle(R.string.tripwire_default_bait_title);
            baitSwitch.setSummary(R.string.tripwire_default_bait_summary);
            baitSwitch.setChecked(s.defaultBaitEnabled);
            baitSwitch.setOnPreferenceChangeListener((p, v) -> {
                boolean on = (Boolean) v;
                ProfileClient.write(() -> tripwire.setDefaultBaitEnabled(on), ok -> reader.run());
                return false;
            });
            baitCat.addPreference(baitSwitch);

            Preference clear = new Preference(ctx);
            clear.setPersistent(false);
            clear.setTitle(R.string.tripwire_clear_all_title);
            clear.setSummary(R.string.tripwire_clear_all_summary);
            clear.setOnPreferenceClickListener(x -> {
                ProfileClient.write(() -> tripwire.clearAll(), ok -> {
                    Context c = getContext();
                    if (c != null && ok) {
                        Toast.makeText(c, R.string.tripwire_cleared_toast, Toast.LENGTH_SHORT).show();
                    }
                    reader.run();
                });
                return true;
            });
            screen.addPreference(clear);

            FooterPreference footer = new FooterPreference(ctx);
            footer.setSummary(R.string.tripwire_settings_footer);
            screen.addPreference(footer);
        }

        private static PreferenceCategory category(Context ctx, int title) {
            PreferenceCategory c = new PreferenceCategory(ctx);
            c.setPersistent(false);
            c.setTitle(title);
            return c;
        }
    }
}
