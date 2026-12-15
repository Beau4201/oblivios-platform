// SPDX-License-Identifier: Apache-2.0
package org.oblivios.exit;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.util.TypedValue;

/**
 * The icons of the data that an app touched (ADR-456). The presenter names a kind of data; this class draws it. The icons are the
 * app's own vectors: the {@code perm_group_*} drawables of the framework are not public, and the app is built against the SDK.
 */
final class ChannelIcons {
    private ChannelIcons() {}

    /** What a channel is called, for the screen reader that reads the icon. */
    interface Names {
        CharSequence of(int channel);
    }

    /** The size of an icon in a row, as in the reference. */
    private static final int ROW_ICON_DP = 17;

    static int drawable(int kind) {
        switch (kind) {
            case TripwirePresenter.ICON_LOCATION:
                return R.drawable.ic_location_24;
            case TripwirePresenter.ICON_NEARBY:
                return R.drawable.ic_nearby_24;
            case TripwirePresenter.ICON_APPS:
                return R.drawable.ic_apps_24;
            case TripwirePresenter.ICON_MICROPHONE:
                return R.drawable.ic_microphone_24;
            case TripwirePresenter.ICON_CAMERA:
                return R.drawable.ic_camera_24;
            case TripwirePresenter.ICON_SCREEN:
                return R.drawable.ic_device_24;
            case TripwirePresenter.ICON_CONTACTS:
                return R.drawable.ic_contacts_24;
            case TripwirePresenter.ICON_CALL_LOG:
                return R.drawable.ic_call_24;
            case TripwirePresenter.ICON_MESSAGES:
                return R.drawable.ic_message_24;
            case TripwirePresenter.ICON_CALENDAR:
                return R.drawable.ic_calendar_24;
            case TripwirePresenter.ICON_CLIPBOARD:
                return R.drawable.ic_clipboard_24;
            case TripwirePresenter.ICON_PASSWORDS:
                return R.drawable.ic_key_24;
            case TripwirePresenter.ICON_MEDIA:
                return R.drawable.ic_image_24;
            case TripwirePresenter.ICON_FILES:
                return R.drawable.ic_folder_24;
            default:
                return R.drawable.ic_info_24;
        }
    }

    /**
     * One icon for each kind of data among {@code channels}, in a line of text. Each icon is an image span over the name of
     * its channel, so a screen reader reads the name where the picture is.
     */
    static CharSequence chips(Context ctx, int[] channels, Names names) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        int size = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, ROW_ICON_DP,
                ctx.getResources().getDisplayMetrics()));
        for (int kind : TripwirePresenter.iconKinds(channels)) {
            int channel = firstChannelOf(kind, channels);
            Drawable icon = ctx.getDrawable(drawable(kind)).mutate();
            icon.setBounds(0, 0, size, size);
            if (out.length() > 0) {
                out.append(' ');
            }
            int start = out.length();
            out.append(names.of(channel));
            out.setSpan(new ImageSpan(icon, ImageSpan.ALIGN_BOTTOM), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    private static int firstChannelOf(int kind, int[] channels) {
        for (int channel : channels) {
            if (TripwirePresenter.channelIcon(channel) == kind) {
                return channel;
            }
        }
        throw new IllegalArgumentException("no channel of kind " + kind);
    }
}
