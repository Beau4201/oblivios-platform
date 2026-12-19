// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.text.format.DateUtils;

import androidx.preference.Preference;

import java.util.ArrayList;
import java.util.List;

/** The rows of the Tripwire lists (ADR-484): one app with its real logo and a line of what it touched. */
final class TripwireRows {
    private TripwireRows() {}

    /** The most kinds of data that the line of an app names before it stops. */
    private static final int MAX_NAMED = 3;

    /** One app of a list with the logo and the name its row draws; read off the main thread, as the package manager is slow. */
    static final class AppRow {
        final TripwirePresenter.OverviewItem item;
        final CharSequence title;
        /** The app's own logo, or null when the package cannot be resolved. */
        final Drawable icon;

        AppRow(TripwirePresenter.OverviewItem item, CharSequence title, Drawable icon) {
            this.item = item;
            this.title = title;
            this.icon = icon;
        }
    }

    /** Resolves the name and the logo of an app of its own user, named as Android names a work app when it has a profile. */
    static AppRow resolve(Context ctx, TripwirePresenter.OverviewItem item) {
        PackageManager pm = TripwireAppActivity.packageManagerForUser(ctx, item.userId);
        CharSequence label = item.packageName;
        Drawable icon = null;
        try {
            ApplicationInfo info = pm.getApplicationInfo(item.packageName, 0);
            label = pm.getApplicationLabel(info);
            icon = pm.getApplicationIcon(info);
        } catch (PackageManager.NameNotFoundException ignored) {
            // Keep the package name when the app cannot be resolved.
        }
        CharSequence title = label;
        if (item.userId > 0) {
            title = item.profileLabel != null && !item.profileLabel.isEmpty()
                    ? ctx.getString(R.string.tripwire_profile_badge_label, label, item.profileLabel)
                    : ctx.getString(R.string.tripwire_profile_label, label, item.userId);
        }
        return new AppRow(item, title, icon);
    }

    /** A row of an app that opens its Tripwire page. */
    static Preference row(Context ctx, AppRow r, CharSequence summary) {
        Preference p = new Preference(ctx);
        p.setPersistent(false);
        p.setTitle(r.title);
        if (r.icon != null) {
            p.setIcon(r.icon);
        }
        p.setSummary(summary);
        p.setIntent(TripwireAppActivity.intentFor(ctx, r.item.userId, r.item.packageName));
        return p;
    }

    /** "5 min ago"; empty when the app has no time. */
    static CharSequence ago(long lastSeenSec) {
        return lastSeenSec > 0L
                ? DateUtils.getRelativeTimeSpanString(lastSeenSec * 1000L, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                : "";
    }

    /** What an app touched, by the names of the data, then when: "Contacts, Messages, 6 min ago". */
    static CharSequence touched(Context ctx, TripwirePresenter.OverviewItem item) {
        List<CharSequence> parts = new ArrayList<>(MAX_NAMED + 1);
        List<Integer> seen = new ArrayList<>(MAX_NAMED);
        for (int channel : item.channels) {
            int title = TripwireAppActivity.channelTitleRes(channel);
            if (parts.size() < MAX_NAMED && !seen.contains(title)) {
                seen.add(title);
                parts.add(ctx.getString(title));
            }
        }
        CharSequence ago = ago(item.lastSeenSec);
        if (ago.length() > 0) {
            parts.add(ago);
        }
        return parts.isEmpty() ? ctx.getString(R.string.tripwire_app_row_empty)
                : TextUtils.join(ctx.getString(R.string.list_separator), parts);
    }
}
