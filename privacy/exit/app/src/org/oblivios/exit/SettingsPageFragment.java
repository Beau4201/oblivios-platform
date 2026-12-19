// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import com.android.settingslib.widget.FooterPreference;
import com.android.settingslib.widget.TopIntroPreference;

/**
 * A page that looks like the other pages of Settings (ADR-483, ADR-484): the title in the collapsing toolbar of the activity,
 * one intro line at the top of the list, preference cards in groups, and the long explanation as a footer at the end. The
 * activity is a {@link com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity} on {@code Theme.SubSettingsBase},
 * so the background, the row height and the grey icons come from SettingsLib and nothing is drawn here.
 */
public abstract class SettingsPageFragment extends CalmPreferenceFragment {
    private static final String INTRO_KEY = "intro";

    /** What the intro line says; it is put back by {@link #reset} because a page builds its rows again from nothing. */
    private CharSequence introText;

    /** A card group without a heading. */
    protected static PreferenceCategory group(Context ctx) {
        PreferenceCategory c = new PreferenceCategory(ctx);
        c.setPersistent(false);
        return c;
    }

    /** A card group under a heading. */
    protected static PreferenceCategory group(Context ctx, int title) {
        PreferenceCategory c = group(ctx);
        c.setTitle(title);
        return c;
    }

    /** A row with an icon and a title; the caller adds the summary and what a tap does. */
    protected static Preference row(Context ctx, int icon, int title) {
        Preference p = new Preference(ctx);
        p.setPersistent(false);
        p.setIcon(icon);
        p.setTitle(title);
        return p;
    }

    /** A footer: the explanation at the end of the list, with the info icon of Settings. */
    protected static FooterPreference footer(Context ctx, CharSequence text) {
        FooterPreference f = new FooterPreference(ctx);
        f.setSummary(text);
        return f;
    }

    /** The title of the toolbar, for a page whose title is not the label of its activity. */
    protected final void title(CharSequence title) {
        requireActivity().setTitle(title);
    }

    /** The intro line at the top of the list; null or empty leaves none. */
    protected final void intro(int text) {
        intro(getText(text));
    }

    protected final void intro(CharSequence text) {
        introText = text == null || text.length() == 0 ? null : text;
        PreferenceScreen screen = getPreferenceScreen();
        if (screen == null) {
            return;
        }
        Preference shown = screen.findPreference(INTRO_KEY);
        if (introText == null) {
            if (shown != null) {
                screen.removePreference(shown);
            }
        } else if (shown != null) {
            shown.setTitle(introText);
        } else {
            screen.addPreference(introPreference(screen.getContext()));
        }
    }

    /** Empties the list for a page that builds its rows again, and puts the intro line back first. */
    protected final void reset(PreferenceScreen screen) {
        screen.removeAll();
        if (introText != null) {
            screen.addPreference(introPreference(screen.getContext()));
        }
    }

    private Preference introPreference(Context ctx) {
        TopIntroPreference p = new TopIntroPreference(ctx);
        p.setKey(INTRO_KEY);
        p.setTitle(introText);  // the widget shows its title, as in the XML pages of Settings
        p.setOrder(-1);        // before every row, whatever was added first
        return p;
    }
}
