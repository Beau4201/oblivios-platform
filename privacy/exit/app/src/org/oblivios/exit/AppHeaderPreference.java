// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.preference.Preference;
import androidx.preference.PreferenceViewHolder;

import com.android.settingslib.widget.GroupSectionDividerMixin;

/**
 * The head of the page of one app (ADR-484): the real logo of the app, its name and one line, centred as the head of App info
 * of Settings is. {@code GroupSectionDividerMixin} keeps SettingsLib from putting a card behind it, as it does for
 * {@code TopIntroPreference} and {@code LayoutPreference} (SettingsPreferenceGroupAdapter.isGroupDivider).
 */
final class AppHeaderPreference extends Preference implements GroupSectionDividerMixin {
    private final Drawable logo;
    private final CharSequence name;

    AppHeaderPreference(Context ctx, Drawable logo, CharSequence name, CharSequence line) {
        super(ctx);
        setLayoutResource(R.layout.tripwire_app_header);
        setPersistent(false);
        setSelectable(false);
        this.logo = logo;
        this.name = name;
        setSummary(line);
    }

    @Override
    public void onBindViewHolder(PreferenceViewHolder holder) {
        super.onBindViewHolder(holder);
        ((ImageView) holder.findViewById(R.id.app_header_icon)).setImageDrawable(logo);
        ((TextView) holder.findViewById(R.id.app_header_name)).setText(name);
        TextView line = (TextView) holder.findViewById(R.id.app_header_summary);
        line.setText(getSummary());
        line.setVisibility(getSummary() == null || getSummary().length() == 0 ? android.view.View.GONE : android.view.View.VISIBLE);
    }
}
