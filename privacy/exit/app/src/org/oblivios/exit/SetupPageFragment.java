// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.setupdesign.GlifPreferenceLayout;

/**
 * A page in the look of the platform's setup screens (ADR-456): an icon, a headline and one sentence above the preference
 * rows. The theme gives the fragment a {@link GlifPreferenceLayout} as its list, as Settings does on its own setup pages.
 */
public abstract class SetupPageFragment extends CalmPreferenceFragment {
    @Override
    public RecyclerView onCreateRecyclerView(LayoutInflater inflater, ViewGroup parent, Bundle savedInstanceState) {
        GlifPreferenceLayout page = (GlifPreferenceLayout) parent;
        // No setDividerItemDecoration here: new DividerItemDecoration() has no divider drawable, and RecyclerMixin.updateDivider
        // then wraps null and throws on the first layout. Stock Settings leaves the default in the expressive style too.
        return page.onCreateRecyclerView(inflater, parent, savedInstanceState);
    }

    /** A card group without a heading. */
    protected static PreferenceCategory group(Context ctx) {
        PreferenceCategory c = new PreferenceCategory(ctx);
        c.setPersistent(false);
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

    /** The icon and the headline of the page; call from onViewCreated. */
    protected final void header(int icon, int headline) {
        GlifPreferenceLayout page = (GlifPreferenceLayout) requireView();
        page.setIcon(requireContext().getDrawable(icon));
        page.setHeaderText(headline);
    }

    /** The icon and the headline of a page whose icon is an app's own and whose headline names it. */
    protected final void header(Drawable icon, CharSequence headline) {
        GlifPreferenceLayout page = (GlifPreferenceLayout) requireView();
        page.setIcon(icon);
        page.setHeaderText(headline);
    }

    /** The sentence under the headline. */
    protected final void description(int text) {
        description(getText(text));
    }

    /** The sentence under the headline; null or empty leaves none. */
    protected final void description(CharSequence text) {
        if (getView() != null) {
            ((GlifPreferenceLayout) getView()).setDescriptionText(text == null ? "" : text);
        }
    }
}
