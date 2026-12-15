// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import com.google.android.setupdesign.DividerItemDecoration;
import com.google.android.setupdesign.GlifPreferenceLayout;

/**
 * A page in the look of the platform's setup screens (ADR-456): an icon, a headline and one sentence above the preference
 * rows. The theme gives the fragment a {@link GlifPreferenceLayout} as its list, as Settings does on its own setup pages.
 */
public abstract class SetupPageFragment extends CalmPreferenceFragment {
    @Override
    public RecyclerView onCreateRecyclerView(LayoutInflater inflater, ViewGroup parent, Bundle savedInstanceState) {
        GlifPreferenceLayout page = (GlifPreferenceLayout) parent;
        RecyclerView list = page.onCreateRecyclerView(inflater, parent, savedInstanceState);
        page.setDividerItemDecoration(new DividerItemDecoration());  // the cards of SettingsLib separate the rows
        return list;
    }

    /** The icon and the headline of the page; call from onViewCreated. */
    protected final void header(int icon, int headline) {
        GlifPreferenceLayout page = (GlifPreferenceLayout) requireView();
        page.setIcon(requireContext().getDrawable(icon));
        page.setHeaderText(headline);
    }

    /** The sentence under the headline. */
    protected final void description(int text) {
        if (getView() != null) {
            ((GlifPreferenceLayout) getView()).setDescriptionText(getText(text));
        }
    }
}
