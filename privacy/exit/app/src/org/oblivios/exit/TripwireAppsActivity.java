// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.preference.EditTextPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import com.android.internal.tripwire.TripwireAppDetail;
import com.android.internal.tripwire.TripwireChannelRecord;
import com.android.internal.tripwire.TripwireSettings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The apps behind a row of App activity (ADR-484): the apps that touched one kind of data (opened from By data, each row says
 * how many sessions of that kind) or all apps with a record (opened from By app, with a search), the most recent first.
 */
public final class TripwireAppsActivity extends PageActivity {
    /** The kind of data, or {@link #ALL} for the list of all apps. */
    static final String EXTRA_KIND = "org.oblivios.exit.TRIPWIRE_KIND";
    static final int ALL = -1;

    static Intent intentForData(Context ctx, int kind) {
        return new Intent(ctx, TripwireAppsActivity.class).putExtra(EXTRA_KIND, kind);
    }

    static Intent intentForAll(Context ctx) {
        return new Intent(ctx, TripwireAppsActivity.class).putExtra(EXTRA_KIND, ALL);
    }

    /** The name of a kind of data, as the By data row and the title of its page say it. */
    static int dataTitle(int kind) {
        switch (kind) {
            case TripwirePresenter.DATA_LOCATION: return R.string.tripwire_data_location;
            case TripwirePresenter.DATA_PEOPLE: return R.string.tripwire_data_people;
            case TripwirePresenter.DATA_CLIPBOARD: return R.string.tripwire_data_clipboard;
            case TripwirePresenter.DATA_RECORDING: return R.string.tripwire_data_recording;
            case TripwirePresenter.DATA_APPS: return R.string.tripwire_data_apps;
            case TripwirePresenter.DATA_SCANS: return R.string.tripwire_data_scans;
            default: return R.string.tripwire_all_apps_title;
        }
    }

    private static int dataDid(int kind) {
        switch (kind) {
            case TripwirePresenter.DATA_LOCATION: return R.string.tripwire_data_location_did;
            case TripwirePresenter.DATA_PEOPLE: return R.string.tripwire_data_people_did;
            case TripwirePresenter.DATA_CLIPBOARD: return R.string.tripwire_data_clipboard_did;
            case TripwirePresenter.DATA_RECORDING: return R.string.tripwire_data_recording_did;
            case TripwirePresenter.DATA_APPS: return R.string.tripwire_data_apps_did;
            default: return R.string.tripwire_data_scans_did;
        }
    }

    private static int dataIntro(int kind) {
        switch (kind) {
            case TripwirePresenter.DATA_LOCATION: return R.string.tripwire_data_location_intro;
            case TripwirePresenter.DATA_PEOPLE: return R.string.tripwire_data_people_intro;
            case TripwirePresenter.DATA_CLIPBOARD: return R.string.tripwire_data_clipboard_intro;
            case TripwirePresenter.DATA_RECORDING: return R.string.tripwire_data_recording_intro;
            case TripwirePresenter.DATA_APPS: return R.string.tripwire_data_apps_intro;
            case TripwirePresenter.DATA_SCANS: return R.string.tripwire_data_scans_intro;
            default: return R.string.tripwire_all_apps_intro;
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_apps_activity);
    }

    public static final class AppsFragment extends SettingsPageFragment {
        private static final int MAX_LOOKED_UP = 50;

        private TripwireClient tripwire;
        private int kind;
        private String query = "";
        /** What the last read returned, kept so that a search draws again without asking the service. */
        private Loaded loaded;
        private final ProfileClient.Reader<Loaded> reader =
                new ProfileClient.Reader<>(this::read, v -> {
                    loaded = v;
                    render();
                });

        /** What the service reports, read off the main thread (X1, G8). */
        private static final class Loaded {
            final List<TripwireRows.AppRow> apps = new ArrayList<>();
            /** For a kind of data: the sessions of that kind and those in the background, by "user/package". */
            final Map<String, int[]> sessions = new HashMap<>();
            TripwireSettings settings;
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            tripwire = TripwireClient.find();
            kind = requireActivity().getIntent().getIntExtra(EXTRA_KIND, ALL);
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
            title(getText(dataTitle(kind)));
        }

        @Override
        public void onStart() {
            super.onStart();
            reader.run();
        }

        /** Runs on the worker thread. */
        private Loaded read() {
            Loaded l = new Loaded();
            l.settings = tripwire.getSettings();
            Context ctx = getContext();
            if (ctx == null) {
                return l;
            }
            List<TripwirePresenter.OverviewItem> items = tripwire.getOverview();
            List<TripwirePresenter.OverviewItem> listed = kind == ALL
                    ? TripwirePresenter.appsByRecency(items) : TripwirePresenter.appsOfData(items, kind);
            int[] wanted = TripwirePresenter.dataChannels(kind);
            int looked = 0;
            for (TripwirePresenter.OverviewItem item : listed) {
                l.apps.add(TripwireRows.resolve(ctx, item));
                // shortcut: the sessions of a kind are read for the first MAX_LOOKED_UP apps only (one service call each); the
                // rest show when they were last seen. Upgrade when the overview carries the count per channel.
                if (kind == ALL || looked++ >= MAX_LOOKED_UP) {
                    continue;
                }
                // The overview counts sessions of every kind together; the record of the app counts them per channel.
                TripwireAppDetail d = tripwire.getAppDetail(item.userId, item.packageName);
                int total = 0;
                int background = 0;
                if (d != null && d.channels != null) {
                    for (TripwireChannelRecord rec : d.channels) {
                        for (int w : wanted) {
                            if (rec.channel == w) {
                                total += Math.max(0, rec.fgSessions) + Math.max(0, rec.bgSessions);
                                background += Math.max(0, rec.bgSessions);
                            }
                        }
                    }
                }
                l.sessions.put(item.userId + "/" + item.packageName, new int[] {total, background});
            }
            return l;
        }

        private Preference searchRow(Context ctx) {
            EditTextPreference p = new EditTextPreference(ctx);
            p.setKey("tripwire_apps_search");
            p.setPersistent(false);
            p.setIcon(R.drawable.ic_search_24dp);
            p.setTitle(R.string.apps_search_hint);
            p.setDialogTitle(R.string.apps_search_hint);
            p.setText(query);
            if (!query.isEmpty()) {
                p.setSummary(query);
            }
            p.setOnPreferenceChangeListener((x, v) -> {
                query = v == null ? "" : ((String) v).trim();
                render();
                return false;
            });
            return p;
        }

        private void render() {
            Context ctx = getContext();
            if (ctx == null || loaded == null) {
                return;
            }
            PreferenceScreen screen = getPreferenceScreen();
            reset(screen);
            // "Since the phone started" is true only while the counts are in memory; with the history on, the page says how far back it reaches.
            TripwireSettings s = loaded.settings;
            String period = s != null && s.historyEnabled
                    ? getString(R.string.tripwire_period_history,
                            getResources().getQuantityString(R.plurals.tripwire_retention_days, s.retentionDays, s.retentionDays))
                    : getString(R.string.tripwire_period_memory);
            intro(getString(dataIntro(kind), period));
            if (kind == ALL) {
                PreferenceCategory search = group(ctx);
                search.setOrder(-2);  // the search sits above the intro line, as the reference shows it
                screen.addPreference(search);
                search.addPreference(searchRow(ctx));
            }
            PreferenceCategory apps = group(ctx);
            screen.addPreference(apps);
            String needle = query.toLowerCase(Locale.getDefault());
            for (TripwireRows.AppRow r : loaded.apps) {
                if (!needle.isEmpty() && !r.title.toString().toLowerCase(Locale.getDefault()).contains(needle)) {
                    continue;
                }
                apps.addPreference(TripwireRows.row(ctx, r, summaryOf(ctx, r)));
            }
            if (apps.getPreferenceCount() == 0) {
                screen.removePreference(apps);
                screen.addPreference(footer(ctx, getText(R.string.tripwire_no_activity)));
            } else if (kind != ALL) {
                screen.addPreference(footer(ctx, getString(R.string.tripwire_data_footer, getString(dataDid(kind)))));
            }
        }

        private CharSequence summaryOf(Context ctx, TripwireRows.AppRow r) {
            if (kind == ALL) {
                return TripwireRows.touched(ctx, r.item);
            }
            int[] s = loaded.sessions.get(r.item.userId + "/" + r.item.packageName);
            CharSequence ago = TripwireRows.ago(r.item.lastSeenSec);
            List<CharSequence> parts = new ArrayList<>(3);
            if (s != null && s[0] > 0) {
                String sessions = getResources().getQuantityString(R.plurals.tripwire_sessions, s[0], s[0]);
                parts.add(s[1] > 0 ? getString(R.string.tripwire_app_row_summary_bg, sessions, s[1]) : sessions);
            }
            if (ago.length() > 0) {
                parts.add(ago);
            }
            return parts.isEmpty() ? getString(R.string.tripwire_app_row_empty)
                    : android.text.TextUtils.join(getString(R.string.list_separator), parts);
        }
    }
}
