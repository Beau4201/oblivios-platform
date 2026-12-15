// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.format.DateUtils;
import android.view.View;

import androidx.fragment.app.FragmentActivity;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import java.util.List;

/**
 * Tripwire overview page inside Compartments (ADR-449): lists bait hits first,
 * followed by recent app activity across User 0 and its APP_SLOT profiles. A row shows the icons of what the app touched.
 */
public final class TripwireOverviewActivity extends FragmentActivity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_overview_activity);
    }

    public static final class OverviewFragment extends SetupPageFragment {
        private TripwireClient tripwire;
        private final ProfileClient.Reader<Loaded> reader =
                new ProfileClient.Reader<>(this::read, this::render);

        private static final class Loaded {
            List<TripwirePresenter.OverviewItem> items;
        }

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            tripwire = TripwireClient.find();
            setPreferenceScreen(getPreferenceManager().createPreferenceScreen(ctx));
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            header(R.drawable.ic_eye_24, R.string.tripwire_overview_title);
            description(R.string.tripwire_overview_intro);
        }

        @Override
        public void onStart() {
            super.onStart();
            reader.run();
        }

        private Loaded read() {
            Loaded l = new Loaded();
            l.items = tripwire.getOverview();
            return l;
        }

        private void render(Loaded l) {
            Context ctx = getContext();
            if (ctx == null) {
                return;
            }
            PreferenceScreen screen = getPreferenceScreen();
            screen.removeAll();

            TripwirePresenter.OverviewPartition part = TripwirePresenter.partitionOverview(l.items);

            if (!part.baitHits.isEmpty()) {
                PreferenceCategory baitGroup = category(ctx, R.string.tripwire_bait_hits_title);
                screen.addPreference(baitGroup);
                for (TripwirePresenter.OverviewItem item : part.baitHits) {
                    baitGroup.addPreference(appRow(ctx, item, true));
                }
            }

            // Bait-hit apps are not repeated under Recent; say "no activity" only when both groups are empty.
            if (!part.recent.isEmpty() || part.baitHits.isEmpty()) {
                PreferenceCategory recentGroup = category(ctx, R.string.tripwire_recent_title);
                screen.addPreference(recentGroup);
                if (part.recent.isEmpty()) {
                    recentGroup.addPreference(ExitSettingsActivity.note(
                            ctx, null, getString(R.string.tripwire_no_activity)));
                } else {
                    for (TripwirePresenter.OverviewItem item : part.recent) {
                        recentGroup.addPreference(appRow(ctx, item, false));
                    }
                }
            }
        }

        private Preference appRow(Context ctx, TripwirePresenter.OverviewItem item, boolean emphasizeBait) {
            Preference p = new Preference(ctx);
            p.setPersistent(false);
            PackageManager pm = TripwireAppActivity.packageManagerForUser(ctx, item.userId);
            CharSequence label = item.packageName;
            try {
                ApplicationInfo info = pm.getApplicationInfo(item.packageName, 0);
                label = pm.getApplicationLabel(info);
                p.setIcon(pm.getApplicationIcon(info));
            } catch (PackageManager.NameNotFoundException ignored) {
                // Keep package name when app icon cannot be resolved.
            }
            if (item.userId > 0) {
                if (item.profileLabel != null && !item.profileLabel.isEmpty()) {
                    p.setTitle(getString(R.string.tripwire_profile_badge_label, label, item.profileLabel));
                } else {
                    p.setTitle(getString(R.string.tripwire_profile_label, label, item.userId));
                }
            } else {
                p.setTitle(label);
            }
            CharSequence ago = item.lastSeenSec > 0L
                    ? DateUtils.getRelativeTimeSpanString(item.lastSeenSec * 1000L,
                            System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    : "";
            // The age, the bait hits when there are any, then one icon for each kind of data the app touched.
            SpannableStringBuilder summary = new SpannableStringBuilder();
            if (emphasizeBait) {
                summary.append(getResources().getQuantityString(
                        R.plurals.tripwire_bait_hits, item.decoyHits, item.decoyHits)).append(getString(R.string.list_separator));
            }
            summary.append(ago).append("  ").append(ChannelIcons.chips(ctx, item.channels,
                    c -> getString(TripwireAppActivity.channelTitleRes(c))));
            p.setSummary(summary);
            p.setIntent(TripwireAppActivity.intentFor(ctx, item.userId, item.packageName));
            return p;
        }

        private static PreferenceCategory category(Context ctx, int title) {
            PreferenceCategory c = new PreferenceCategory(ctx);
            c.setPersistent(false);
            c.setTitle(title);
            return c;
        }
    }
}
