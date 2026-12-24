// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.tripwire.TripwireSettings;

/**
 * Tripwire settings page inside Compartments (ADR-449): optional history toggle, retention window (1 to 90 days), the switch
 * of the clipboard decoy for all apps (ADR-471; unavailable where the region has no places), the switch of the decoy photo
 * (ADR-510), and clear-all action with confirmation dialog.
 */
public final class TripwireSettingsActivity extends PageActivity {
    private static final int[] RETENTION_CHOICES = {1, 7, 14, 30, 90};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_settings_activity);
    }

    public static final class SettingsFragment extends SettingsPageFragment {
        private TripwireClient tripwire;
        private final ProfileClient.Reader<TripwireSettings> reader =
                new ProfileClient.Reader<>(this::read, this::render);

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            tripwire = TripwireClient.find();
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(ctx));
            intro(R.string.tripwire_settings_intro);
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
            reset(screen);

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

            // The decoy photo (ADR-472, ADR-510): on until the owner turns it off, which removes it.
            SwitchPreferenceCompat photoSwitch = new SwitchPreferenceCompat(ctx);
            photoSwitch.setPersistent(false);
            photoSwitch.setIcon(ChannelIcons.drawable(TripwirePresenter.ICON_FILES));
            photoSwitch.setTitle(R.string.tripwire_decoy_photo_title);
            photoSwitch.setSummary(R.string.tripwire_decoy_photo_summary);
            photoSwitch.setChecked(s.defaultBaitEnabled);
            photoSwitch.setOnPreferenceChangeListener((p, v) -> {
                boolean on = (Boolean) v;
                ProfileClient.write(() -> tripwire.setDefaultBaitEnabled(on), ok -> reader.run());
                return false;
            });
            decoyCat.addPreference(photoSwitch);

            // The explanation, and the one destructive action of the page as a row; a dialog confirms it (ADR-484, pages 16 and 17).
            PreferenceCategory action = group(ctx);
            screen.addPreference(action);
            Preference how = row(ctx, R.drawable.ic_info_24, R.string.tripwire_how_title);
            how.setIntent(new Intent(ctx, TripwireHowActivity.class));
            action.addPreference(how);
            Preference clear = row(ctx, R.drawable.ic_trash_24, R.string.tripwire_clear_all_title);
            clear.setOnPreferenceClickListener(x -> {
                confirmClearAll(ctx);
                return true;
            });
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
