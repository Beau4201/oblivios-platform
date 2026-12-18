// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.fragment.app.FragmentActivity;
import androidx.preference.ListPreference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.tripwire.TripwireSettings;
import com.android.settingslib.widget.ActionButtonsPreference;

/**
 * Tripwire settings page inside Compartments (ADR-449, Slice 1): optional history toggle,
 * retention window (1 to 90 days), the switch of the clipboard decoy for all apps (Slice 2, ADR-471; unavailable
 * where the region has no places), and clear-all action with confirmation dialog.
 * Invisible bait controls appear only once Slice 3 MediaProvider bait lands (TW-04).
 */
public final class TripwireSettingsActivity extends FragmentActivity {
    private static final int[] RETENTION_CHOICES = {1, 7, 14, 30, 90};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_settings_activity);
    }

    public static final class SettingsFragment extends SetupPageFragment {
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
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            header(R.drawable.ic_clock_24, R.string.tripwire_settings_title);
            description(R.string.tripwire_settings_intro);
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
            fallback.clipboardDecoyGlobal = false;
            return fallback;
        }

        private void render(TripwireSettings s) {
            Context ctx = getContext();
            if (ctx == null) {
                return;
            }
            PreferenceScreen screen = getPreferenceScreen();
            screen.removeAll();

            PreferenceCategory histCat = group(ctx);
            screen.addPreference(histCat);

            SwitchPreferenceCompat histSwitch = new SwitchPreferenceCompat(ctx);
            histSwitch.setPersistent(false);
            histSwitch.setIcon(R.drawable.ic_clock_24);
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
                daysPref.setIcon(R.drawable.ic_clock_24);
                daysPref.setTitle(R.string.tripwire_retention_title);
                daysPref.setDialogTitle(R.string.tripwire_retention_title);
                CharSequence[] entries = new CharSequence[RETENTION_CHOICES.length];
                CharSequence[] values = new CharSequence[RETENTION_CHOICES.length];
                for (int i = 0; i < RETENTION_CHOICES.length; i++) {
                    int d = RETENTION_CHOICES[i];
                    entries[i] = getResources().getQuantityString(R.plurals.tripwire_retention_days, d, d);
                    values[i] = Integer.toString(d);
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

            // The clipboard decoy for all apps: off until the owner turns it on; a region without places shows it as unavailable
            // (ADR-471). A row of one app writes its own mode over it (TripwireAppActivity).
            int state = TripwirePresenter.globalClipboardRowState(
                    TripwirePresenter.decoyRegionAvailable(AndroidPlatform.decoyCountry(ctx)), s.clipboardDecoyGlobal);
            PreferenceCategory decoyCat = group(ctx);
            decoyCat.setTitle(R.string.tripwire_decoys_settings_title);
            screen.addPreference(decoyCat);
            SwitchPreferenceCompat clipSwitch = new SwitchPreferenceCompat(ctx);
            clipSwitch.setPersistent(false);
            clipSwitch.setIcon(ChannelIcons.drawable(TripwirePresenter.ICON_CLIPBOARD));
            clipSwitch.setTitle(R.string.tripwire_clipboard_global_title);
            clipSwitch.setSummary(state == TripwirePresenter.ROW_UNAVAILABLE
                    ? R.string.tripwire_clipboard_global_unavailable_summary : R.string.tripwire_clipboard_global_summary);
            clipSwitch.setChecked(state == TripwirePresenter.ROW_ON);
            clipSwitch.setEnabled(state != TripwirePresenter.ROW_UNAVAILABLE);
            clipSwitch.setOnPreferenceChangeListener((p, v) -> {
                boolean on = (Boolean) v;
                ProfileClient.write(() -> tripwire.setClipboardDecoyGlobal(on), ok -> reader.run());
                return false;
            });
            decoyCat.addPreference(clipSwitch);

            // The one destructive action of the page is the button row of Settings; the theme's dialog confirms it.
            ActionButtonsPreference clear = new ActionButtonsPreference(ctx);
            clear.setPersistent(false);
            clear.setButton1Text(R.string.tripwire_clear_all_title);
            clear.setButton1Icon(R.drawable.ic_trash_24);
            clear.setButton1OnClickListener(v -> confirmClearAll(ctx));
            clear.setButton1Visible(true);
            PreferenceCategory action = group(ctx);
            screen.addPreference(action);
            action.addPreference(clear);
        }

        private void confirmClearAll(Context ctx) {
            new AlertDialog.Builder(ctx)
                    .setTitle(R.string.tripwire_clear_all_dialog_title)
                    .setMessage(R.string.tripwire_clear_all_dialog_message)
                    .setPositiveButton(R.string.tripwire_clear_all_confirm, (d, which) ->
                            ProfileClient.write(() -> tripwire.clearAll(), ok -> {
                                Context c = getContext();
                                if (c != null && ok) {
                                    Toast.makeText(c, R.string.tripwire_cleared_toast, Toast.LENGTH_SHORT).show();
                                }
                                reader.run();
                            }))
                    .setNegativeButton(R.string.tripwire_clear_all_cancel, null)
                    .show();
        }
    }
}
