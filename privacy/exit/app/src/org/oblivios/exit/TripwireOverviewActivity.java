// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import com.android.internal.tripwire.TripwireAppDetail;
import com.android.internal.tripwire.TripwireChannelRecord;
import com.android.internal.tripwire.TripwireSettings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * App activity (ADR-449, ADR-484): one page with three lenses on what the apps touched, across User 0 and its APP_SLOT profiles.
 * Needs a look lists the bait hits (Observed) and the off-screen use of the microphone or camera that Tripwire inferred
 * (Inferred); By data lists the kinds of data, each opening the apps that touched it; By app lists the most recent apps and
 * opens all of them. Tripwire never blocks an app.
 */
public final class TripwireOverviewActivity extends PageActivity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_overview_activity);
    }

    public static final class OverviewFragment extends SettingsPageFragment {
        /** The most apps whose record is read one by one to find an inferred use; each read is one call to the service. */
        private static final int MAX_LOOKED_UP = 20;
        /** The apps that By app lists before the row of all of them. */
        private static final int RECENT_APPS = 3;

        private TripwireClient tripwire;
        private final ProfileClient.Reader<Loaded> reader =
                new ProfileClient.Reader<>(this::read, this::render);

        /** An off-screen use of one app that Tripwire inferred from a pattern. */
        private static final class Look {
            final TripwirePresenter.OverviewItem item;
            final int channel;
            final long lastSeenSec;

            Look(TripwirePresenter.OverviewItem item, int channel, long lastSeenSec) {
                this.item = item;
                this.channel = channel;
                this.lastSeenSec = lastSeenSec;
            }
        }

        /** What the service reports, read off the main thread (X1, G8). */
        private static final class Loaded {
            List<TripwirePresenter.OverviewItem> items = new ArrayList<>();
            final List<Look> looks = new ArrayList<>();
            /** The rows of the apps that the page draws, by "user/package". */
            final Map<String, TripwireRows.AppRow> apps = new HashMap<>();
            TripwireSettings settings;
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            tripwire = TripwireClient.find();
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
        }

        @Override
        public void onStart() {
            super.onStart();
            reader.run();
        }

        private static String keyOf(TripwirePresenter.OverviewItem item) {
            return item.userId + "/" + item.packageName;
        }

        /** Runs on the worker thread. */
        private Loaded read() {
            Loaded l = new Loaded();
            // This page states the decoy photo at its foot, so it alone plants it (ADR-509).
            tripwire.armDecoyPhoto();
            l.items = tripwire.getOverview();
            l.settings = tripwire.getSettings();
            Context ctx = getContext();
            if (ctx == null) {
                return l;
            }
            TripwirePresenter.OverviewPartition part = TripwirePresenter.partitionOverview(l.items);
            List<TripwirePresenter.OverviewItem> byApp = TripwirePresenter.appsByRecency(l.items);
            // An inferred use is in the record of one app, not in the overview: only an app that ran in the background
            // and touched the microphone, the camera or the screen can have one, and only a few are read.
            int read = 0;
            for (TripwirePresenter.OverviewItem item : byApp) {
                if (read >= MAX_LOOKED_UP) {
                    break;
                }
                if (item.bgSessions <= 0 || !touchesOffScreen(item.channels)) {
                    continue;
                }
                read++;
                TripwireAppDetail d = tripwire.getAppDetail(item.userId, item.packageName);
                if (d == null || d.channels == null) {
                    continue;
                }
                for (TripwireChannelRecord rec : d.channels) {
                    if (TripwirePresenter.isOffScreenChannel(rec.channel) && TripwirePresenter.isInferred(rec.label)) {
                        l.looks.add(new Look(item, rec.channel, rec.lastSeenSec));
                    }
                }
            }
            List<TripwirePresenter.OverviewItem> drawn = new ArrayList<>(part.baitHits);
            for (Look look : l.looks) {
                drawn.add(look.item);
            }
            drawn.addAll(byApp.subList(0, Math.min(RECENT_APPS, byApp.size())));
            for (TripwirePresenter.OverviewItem item : drawn) {
                if (!l.apps.containsKey(keyOf(item))) {
                    l.apps.put(keyOf(item), TripwireRows.resolve(ctx, item));
                }
            }
            return l;
        }

        private static boolean touchesOffScreen(int[] channels) {
            for (int c : channels) {
                if (TripwirePresenter.isOffScreenChannel(c)) {
                    return true;
                }
            }
            return false;
        }

        private void render(Loaded l) {
            Context ctx = getContext();
            if (ctx == null) {
                return;
            }
            PreferenceScreen screen = getPreferenceScreen();
            reset(screen);
            intro(introText(l.settings));

            TripwirePresenter.OverviewPartition part = TripwirePresenter.partitionOverview(l.items);
            List<TripwirePresenter.OverviewItem> byApp = TripwirePresenter.appsByRecency(l.items);

            if (!part.baitHits.isEmpty() || !l.looks.isEmpty()) {
                PreferenceCategory needs = group(ctx, R.string.tripwire_needs_title);
                screen.addPreference(needs);
                for (TripwirePresenter.OverviewItem item : part.baitHits) {
                    String what = getResources().getQuantityString(R.plurals.tripwire_bait_hits, item.decoyHits, item.decoyHits);
                    needs.addPreference(TripwireRows.row(ctx, l.apps.get(keyOf(item)), getString(
                            R.string.tripwire_observed_summary, join(what, TripwireRows.ago(item.lastSeenSec)))));
                }
                for (Look look : l.looks) {
                    String data = getString(TripwireAppActivity.channelTitleRes(look.channel))
                            .toLowerCase(getResources().getConfiguration().getLocales().get(0));
                    needs.addPreference(TripwireRows.row(ctx, l.apps.get(keyOf(look.item)), getString(
                            R.string.tripwire_look_inferred, data, TripwireRows.ago(look.lastSeenSec))));
                }
            }

            PreferenceCategory byData = group(ctx, R.string.tripwire_by_data_title);
            screen.addPreference(byData);
            for (int kind = 0; kind < TripwirePresenter.DATA_COUNT; kind++) {
                int apps = TripwirePresenter.appsOfData(l.items, kind).size();
                if (apps == 0) {
                    continue;
                }
                Preference p = new Preference(ctx);
                p.setPersistent(false);
                p.setIcon(ChannelIcons.drawable(TripwirePresenter.dataIcon(kind)));
                p.setTitle(TripwireAppsActivity.dataTitle(kind));
                p.setSummary(getResources().getQuantityString(R.plurals.tripwire_apps, apps, apps));
                p.setIntent(TripwireAppsActivity.intentForData(ctx, kind));
                byData.addPreference(p);
            }
            if (byData.getPreferenceCount() == 0) {
                byData.addPreference(ExitSettingsActivity.note(ctx, null, getString(R.string.tripwire_no_activity)));
            }

            PreferenceCategory byAppCat = group(ctx, R.string.tripwire_by_app_title);
            screen.addPreference(byAppCat);
            if (byApp.isEmpty()) {
                byAppCat.addPreference(ExitSettingsActivity.note(ctx, null, getString(R.string.tripwire_no_activity)));
            } else {
                for (TripwirePresenter.OverviewItem item : byApp.subList(0, Math.min(RECENT_APPS, byApp.size()))) {
                    byAppCat.addPreference(TripwireRows.row(ctx, l.apps.get(keyOf(item)), TripwireRows.touched(ctx, item)));
                }
                Preference all = row(ctx, R.drawable.ic_apps_24, R.string.tripwire_all_apps_title);
                all.setSummary(getResources().getQuantityString(R.plurals.tripwire_apps, byApp.size(), byApp.size()));
                all.setIntent(TripwireAppsActivity.intentForAll(ctx));
                byAppCat.addPreference(all);
            }

            PreferenceCategory how = group(ctx);
            screen.addPreference(how);
            Preference works = row(ctx, R.drawable.ic_info_24, R.string.tripwire_how_title);
            works.setSummary(R.string.tripwire_how_summary);
            works.setIntent(new Intent(ctx, TripwireHowActivity.class));
            how.addPreference(works);
            // Opening this page plants the decoy photo, so the page states what it is (ADR-472).
            if (l.settings == null || l.settings.defaultBaitEnabled) {
                screen.addPreference(footer(ctx, getText(R.string.tripwire_decoy_file_footer)));
            }
        }

        private CharSequence join(CharSequence a, CharSequence b) {
            return b.length() == 0 ? a : a + getString(R.string.list_separator) + b;
        }

        /** "Since it started" is true only while the counts are in memory; with the history on, the page says how far back it reaches. */
        private CharSequence introText(TripwireSettings s) {
            if (s != null && s.historyEnabled) {
                String days = getResources().getQuantityString(R.plurals.tripwire_retention_days, s.retentionDays, s.retentionDays);
                return getString(R.string.tripwire_overview_intro_history, days);
            }
            return getText(R.string.tripwire_overview_intro);
        }
    }
}
