// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.os.Bundle;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

/**
 * How Tripwire works (ADR-484, page 15): what it watches, what Observed and Inferred mean, that it never blocks, and what it
 * cannot see. Opened from App activity, from Tripwire settings and from the menu of the page of one app. The page reads no
 * state and calls no service; it says only what exists: the sentence about invisible bait is not here because no bait is
 * planted on this image (slice 3 of the plan, ADR-472).
 */
public final class TripwireHowActivity extends PageActivity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.tripwire_how_activity);
    }

    public static final class HowFragment extends SettingsPageFragment {
        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            Context ctx = requireContext();
            PreferenceScreen screen = getPreferenceManager().createPreferenceScreen(ctx);
            setPreferenceScreen(screen);

            Preference hero = new Preference(ctx);
            hero.setLayoutResource(R.layout.tripwire_how_hero);
            hero.setPersistent(false);
            hero.setSelectable(false);
            hero.setOrder(-2);  // above the intro line, as the reference shows it
            screen.addPreference(hero);
            intro(R.string.tripwire_how_intro);

            PreferenceCategory what = group(ctx);
            screen.addPreference(what);
            what.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_eye_24,
                    R.string.tripwire_how_watches_title, R.string.tripwire_how_watches_text));
            what.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_check_24,
                    R.string.tripwire_how_knows_title, R.string.tripwire_how_knows_text));
            what.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_shield_24,
                    R.string.tripwire_how_blocks_title, R.string.tripwire_how_blocks_text));

            PreferenceCategory good = group(ctx, R.string.tripwire_how_good_title);
            screen.addPreference(good);
            good.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_info_24,
                    R.string.tripwire_how_cannot_title, R.string.tripwire_how_cannot_text));
            good.addPreference(ExitSettingsActivity.note(ctx, R.drawable.ic_clock_24,
                    R.string.tripwire_how_kept_title, R.string.tripwire_how_kept_text));
        }
    }
}
